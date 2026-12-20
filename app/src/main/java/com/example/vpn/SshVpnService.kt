package com.example.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.SshVpnApp
import com.example.config.StoredProfile
import com.example.logging.AppLogger
import com.example.logging.LogSeverity
import com.example.stats.StatsRepository
import com.example.tunnel.DnsFallbackResolver
import com.example.tunnel.LocalSocks5Server
import com.example.tunnel.SshTunnelEngine
import com.example.tunnel.TunPacketBridge
import com.example.tunnel.TunnelHealthCheck
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single authoritative Android VpnService instance implementing:
 * - Android 14+ compliant foregroundServiceType="specialUse" with subtype "vpn"
 * - Protected upstream SSH sockets (VpnService.protect before connect)
 * - IPv4 TUN routing + explicit IPv6 blackhole route (`::/0`) to prevent accidental IPv6 leaks
 * - Local loopback SOCKS5 bridge (TCP CONNECT only; UDP ASSOCIATE returns unsupported 0x07)
 * - DNS-over-TCP tunneling for port 53 queries
 * - HTTPS health check routed strictly through SOCKS5 before reporting "Connected"
 * - Exponential reconnect backoff with jitter & NetworkCallback awareness
 * - Partial WakeLock guarded by strict try/finally release
 */
class SshVpnService : VpnService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isDisconnecting = AtomicBoolean(false)
    private val backoff = ExponentialBackoff()

    private var activeJob: Job? = null
    private var statsJob: Job? = null
    private var reconnectJob: Job? = null

    private var tunInterface: ParcelFileDescriptor? = null
    private var sshEngine: SshTunnelEngine? = null
    private var socksServer: LocalSocks5Server? = null
    private var tunBridge: TunPacketBridge? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var hasUnderlyingNetwork = true

    @Volatile
    private var activeUnderlyingNetwork: Network? = null

    @Volatile
    private var activeProfileId: String? = null

    @Volatile
    private var userRequestedDisconnect = false

    private val app: SshVpnApp get() = application as SshVpnApp

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        registerNetworkMonitor()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONNECT -> {
                val profileId = intent.getStringExtra(EXTRA_PROFILE_ID)
                if (!profileId.isNullOrBlank()) {
                    userRequestedDisconnect = false
                    startConnection(profileId, isReconnect = false)
                }
            }
            ACTION_DISCONNECT -> {
                userRequestedDisconnect = true
                stopConnectionAndSelf()
            }
            ACTION_RETRY_HEALTH_CHECK -> {
                runHealthCheckOnly()
            }
            null -> {
                // OS restarted service; reconcile state honestly rather than pretending connected.
                app.vpnController.updateSnapshot {
                    it.copy(state = VpnState.Disconnected, socksLocalPort = null)
                }
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        AppLogger.warn("VPN", "VPN permission revoked by OS or another VPN app.")
        userRequestedDisconnect = true
        val diag = AppLogger.newDiagnosticId()
        app.vpnController.updateSnapshot {
            it.copy(
                state = VpnState.Error(
                    userMessage = "VPN authorization was revoked by the system.",
                    diagnosticId = diag,
                    recoverable = true
                ),
                socksLocalPort = null
            )
        }
        stopConnectionAndSelf(preserveErrorState = true)
        super.onRevoke()
    }

    override fun onDestroy() {
        unregisterNetworkMonitor()
        closeAllResourcesSync()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startConnection(profileId: String, isReconnect: Boolean) {
        if (activeJob?.isActive == true && !isReconnect) {
            AppLogger.info("VPN", "Ignoring duplicate connect request while connection is active.")
            return
        }
        isDisconnecting.set(false)
        reconnectJob?.cancel()
        activeJob?.cancel()
        activeProfileId = profileId

        promoteToForeground(
            title = getString(if (isReconnect) R.string.vpn_notification_title_reconnecting else R.string.vpn_notification_title_connecting),
            text = if (isReconnect) "Re-establishing SSH tunnel..." else "Preparing protected transport..."
        )

        activeJob = serviceScope.launch {
            var acquiredLock = false
            var localEngine: SshTunnelEngine? = null
            var localSocks: LocalSocks5Server? = null
            var localPfd: ParcelFileDescriptor? = null
            var localBridge: TunPacketBridge? = null
            try {
                val profile = app.profileRepository.getProfileById(profileId)
                    ?: throw IOException("Selected profile could not be loaded or decrypted.")

                if (profile.isExpired()) {
                    throw IOException("This configuration expired on the device clock and cannot connect.")
                }

                val mode = profile.connectionMode
                if (!mode.isEngineImplemented) {
                    val hint = mode.requiredCoreHint ?: "the required native transport core"
                    throw IOException(
                        "${mode.displayName} configuration is saved and encrypted, but $hint is not bundled in this build."
                    )
                }

                val settings = app.settingsStore.current()
                val label = profile.displayTitle()
                val protocolLabel = profile.modeBadgeLabel()

                app.vpnController.updateSnapshot {
                    it.copy(
                        state = VpnState.Connecting("Connecting $protocolLabel transport"),
                        activeProfileId = profile.id,
                        activeProfileLabel = label,
                        activeProtocolLabel = protocolLabel,
                        isLockedProfile = profile.isLocked,
                        udpSupported = false,
                        ipv6Supported = false,
                        sessionResumed = isReconnect,
                        socksLocalPort = null
                    )
                }

                closeAllResourcesSync()
                if (settings.holdWakeLockWhileConnected) {
                    acquireWakeLock()
                    acquiredLock = true
                }

                // 1. Establish protected SSH session (FD allocated + VpnService.protect + underlying network bind & DNS)
                val engine = SshTunnelEngine(
                    config = profile.config,
                    isLocked = profile.isLocked,
                    strictHostKeyVerification = settings.strictHostKeyVerification,
                    protectSocket = { socket -> protectUpstreamSocket(socket) },
                    resolveAddresses = { host -> resolveHostBypassingVpn(host) }
                )
                localEngine = engine
                engine.connect()
                sshEngine = engine

                // 2. Start local loopback SOCKS5 bridge (TCP CONNECT only)
                val socks = LocalSocks5Server(
                    openUpstreamChannel = { host, port ->
                        runCatching {
                            val ch = engine.openDirectTcpIpChannel(host, port)
                            ch.inputStream to ch.outputStream
                        }.getOrNull()
                    },
                    onBytesDownloaded = { app.statsRepository.recordDownloaded(it) },
                    onBytesUploaded = { app.statsRepository.recordUploaded(it) }
                )
                val localSocksPort = socks.start()
                localSocks = socks
                socksServer = socks

                app.vpnController.updateSnapshot {
                    it.copy(
                        state = VpnState.Connecting("Configuring TUN interface"),
                        socksLocalPort = localSocksPort
                    )
                }

                // 3. Establish Android TUN interface with explicit IPv4 routing and IPv6 leak guard
                val pfd = buildTunInterface(profile)
                    ?: throw IOException("Android refused to establish TUN interface.")
                localPfd = pfd
                tunInterface = pfd

                // 4. Start user-space IPv4 TCP + DNS-over-TCP bridge
                val bridge = TunPacketBridge(
                    tunFd = pfd.fileDescriptor,
                    remoteDnsHost = profile.config.remoteDnsHost,
                    openUpstreamChannel = { host, port ->
                        runCatching {
                            val ch = engine.openDirectTcpIpChannel(host, port)
                            ch.inputStream to ch.outputStream
                        }.getOrNull()
                    },
                    onBytesDownloaded = { app.statsRepository.recordDownloaded(it) },
                    onBytesUploaded = { app.statsRepository.recordUploaded(it) },
                    onUdpDropped = { app.statsRepository.recordDroppedUdp() },
                    mtu = profile.config.mtu
                )
                bridge.start()
                localBridge = bridge
                tunBridge = bridge

                // 5. Start stats accounting & retention pruning
                app.statsRepository.pruneOlderThan(settings.statsRetentionDays)
                app.statsRepository.startSession(
                    profileId = profile.id,
                    profileDisplayLabel = label,
                    protocolLabel = protocolLabel,
                    wasResumed = isReconnect
                )
                startStatsLoop()

                // 6. Verify real tunnel connectivity with HTTPS health check strictly via SOCKS5
                app.vpnController.updateSnapshot {
                    it.copy(state = VpnState.Connecting("Running HTTPS health check"))
                }
                val check = TunnelHealthCheck.executeThroughSocks5(
                    url = settings.healthCheckUrl,
                    socksPort = localSocksPort
                )

                if (check.ok) {
                    backoff.reset()
                    app.vpnController.updateSnapshot {
                        it.copy(
                            state = VpnState.Connected(check.latencyMs),
                            lastHealthCheckOk = true,
                            lastHealthCheckLatencyMs = check.latencyMs,
                            lastHealthCheckMessage = check.message
                        )
                    }
                    updateNotification(
                        title = getString(R.string.vpn_notification_title_connected),
                        text = "$label • ${check.latencyMs}ms • TCP only",
                        showRetry = false
                    )
                    AppLogger.logProfileEvent(
                        LogSeverity.INFO,
                        "VPN",
                        profile.isLocked,
                        "${profile.config.host}:${profile.config.port}",
                        "Tunnel verified Connected (${check.latencyMs}ms)."
                    )
                } else {
                    val diag = AppLogger.newDiagnosticId()
                    app.vpnController.updateSnapshot {
                        it.copy(
                            state = VpnState.Degraded(check.message, diag),
                            lastHealthCheckOk = false,
                            lastHealthCheckLatencyMs = null,
                            lastHealthCheckMessage = check.message
                        )
                    }
                    updateNotification(
                        title = getString(R.string.vpn_notification_title_degraded),
                        text = "Tunnel up, health check failed (ref $diag)",
                        showRetry = true
                    )
                }

                // Monitor SSH session liveness
                while (isActive && !userRequestedDisconnect && engine.isConnected) {
                    delay(2_000L)
                }

                if (!userRequestedDisconnect && isActive) {
                    handleUnexpectedDrop(profileId, "SSH transport closed unexpectedly.")
                }
            } catch (_: CancellationException) {
                // Close only resources belonging to this cancelled attempt
                runCatching { localBridge?.close() }
                if (tunBridge === localBridge) tunBridge = null
                runCatching { localPfd?.close() }
                if (tunInterface === localPfd) tunInterface = null
                runCatching { localSocks?.close() }
                if (socksServer === localSocks) socksServer = null
                runCatching { localEngine?.close() }
                if (sshEngine === localEngine) sshEngine = null
                if (acquiredLock && activeJob?.isActive != true) releaseWakeLock()
            } catch (e: Exception) {
                val diag = AppLogger.newDiagnosticId()
                val safeMsg = e.message?.take(320) ?: "Failed to establish SSH VPN tunnel."
                AppLogger.error("VPN", "Connection failure (ref=$diag): $safeMsg")
                closeAllResourcesSync()
                if (acquiredLock) releaseWakeLock()

                if (!userRequestedDisconnect && isReconnect) {
                    handleUnexpectedDrop(profileId, safeMsg)
                } else {
                    app.vpnController.updateSnapshot {
                        it.copy(
                            state = VpnState.Error(safeMsg, diag, recoverable = true),
                            socksLocalPort = null
                        )
                    }
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun buildTunInterface(profile: StoredProfile): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession("SSH VPN")
            .setMtu(profile.config.mtu)
            .addAddress("10.215.173.1", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(profile.config.remoteDnsHost)
            // Explicit IPv6 blackhole route prevents accidental IPv6 leaks outside the tunnel
            .addAddress("fd00:215:173::1", 128)
            .addRoute("::", 0)

        // Always exclude our own app package as defense-in-depth alongside VpnService.protect()
        runCatching { builder.addDisallowedApplication(packageName) }
        profile.config.disallowedPackages.forEach { pkg ->
            if (pkg != packageName) {
                runCatching { builder.addDisallowedApplication(pkg) }
            }
        }

        return builder.establish()
    }

    private fun handleUnexpectedDrop(profileId: String, reason: String) {
        serviceScope.launch {
            val settings = app.settingsStore.current()
            closeAllResourcesSync()
            if (!settings.autoReconnect || userRequestedDisconnect) {
                val diag = AppLogger.newDiagnosticId()
                app.vpnController.updateSnapshot {
                    it.copy(state = VpnState.Error(reason, diag, recoverable = true), socksLocalPort = null)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return@launch
            }

            if (!hasUnderlyingNetwork) {
                app.vpnController.updateSnapshot {
                    it.copy(
                        state = VpnState.Reconnecting(backoff.attempts + 1, 0, "Waiting for network"),
                        socksLocalPort = null
                    )
                }
                updateNotification(
                    title = getString(R.string.vpn_notification_title_reconnecting),
                    text = "Offline — waiting for network to resume",
                    showRetry = false
                )
                return@launch
            }

            val delayMs = backoff.nextDelayMs(settings.reconnectMaxBackoffSeconds * 1000L)
            val delaySec = (delayMs / 1000L).toInt().coerceAtLeast(1)
            app.vpnController.updateSnapshot {
                it.copy(
                    state = VpnState.Reconnecting(backoff.attempts, delaySec, reason),
                    socksLocalPort = null
                )
            }
            updateNotification(
                title = getString(R.string.vpn_notification_title_reconnecting),
                text = "Attempt ${backoff.attempts} in ${delaySec}s",
                showRetry = false
            )
            reconnectJob?.cancel()
            reconnectJob = serviceScope.launch {
                delay(delayMs)
                if (!userRequestedDisconnect) {
                    startConnection(profileId, isReconnect = true)
                }
            }
        }
    }

    private fun runHealthCheckOnly() {
        val port = app.vpnController.snapshot.value.socksLocalPort ?: return
        serviceScope.launch {
            val settings = app.settingsStore.current()
            val res = TunnelHealthCheck.executeThroughSocks5(settings.healthCheckUrl, port)
            if (res.ok) {
                backoff.reset()
                app.vpnController.updateSnapshot {
                    it.copy(
                        state = VpnState.Connected(res.latencyMs),
                        lastHealthCheckOk = true,
                        lastHealthCheckLatencyMs = res.latencyMs,
                        lastHealthCheckMessage = res.message
                    )
                }
                updateNotification(
                    title = getString(R.string.vpn_notification_title_connected),
                    text = "${app.vpnController.snapshot.value.activeProfileLabel} • ${res.latencyMs}ms",
                    showRetry = false
                )
            } else {
                val diag = AppLogger.newDiagnosticId()
                app.vpnController.updateSnapshot {
                    it.copy(
                        state = VpnState.Degraded(res.message, diag),
                        lastHealthCheckOk = false,
                        lastHealthCheckMessage = res.message
                    )
                }
            }
        }
    }

    private fun startStatsLoop() {
        statsJob?.cancel()
        statsJob = serviceScope.launch {
            while (isActive && !userRequestedDisconnect) {
                delay(StatsRepository.SAMPLE_INTERVAL_MS)
                runCatching { app.statsRepository.tickSample() }
            }
        }
    }

    private fun stopConnectionAndSelf(preserveErrorState: Boolean = false) {
        if (!isDisconnecting.compareAndSet(false, true)) return
        if (!preserveErrorState) {
            app.vpnController.updateSnapshot { it.copy(state = VpnState.Disconnecting) }
        }
        reconnectJob?.cancel()
        activeJob?.cancel()
        statsJob?.cancel()

        serviceScope.launch {
            try {
                runCatching { app.statsRepository.finishSession() }
                closeAllResourcesSync()
            } finally {
                releaseWakeLock()
                backoff.reset()
                if (!preserveErrorState) {
                    app.vpnController.updateSnapshot {
                        it.copy(state = VpnState.Disconnected, socksLocalPort = null, sessionResumed = false)
                    }
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun closeAllResourcesSync() {
        runCatching { tunBridge?.close() }
        tunBridge = null
        runCatching { tunInterface?.close() }
        tunInterface = null
        runCatching { socksServer?.close() }
        socksServer = null
        runCatching { sshEngine?.close() }
        sshEngine = null
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sshvpn:tunnel_wakelock").apply {
            setReferenceCounted(false)
            acquire(12 * 60 * 60 * 1000L) // bounded 12h safeguard
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            val wl = wakeLock
            if (wl != null && wl.isHeld) wl.release()
        }
        wakeLock = null
    }

    private fun protectUpstreamSocket(socket: java.net.Socket): Boolean {
        // Check VPN authorization is still valid
        if (VpnService.prepare(this) != null) {
            AppLogger.error("VPN", "VPN permission is no longer granted; refusing unprotected upstream socket.")
            return false
        }

        // Bind to the real non-VPN underlying network when known so Android routes outside any TUN interface
        val underlying = activeUnderlyingNetwork ?: findActiveNonVpnNetwork()
        val boundToNetwork = if (underlying != null) {
            runCatching { underlying.bindSocket(socket); true }.getOrDefault(false)
        } else {
            false
        }

        if (protect(socket)) {
            return true
        }

        // Fallback via ParcelFileDescriptor.fromSocket for OEM libcore quirks with Socket.getFileDescriptor$()
        val pfdProtected = runCatching {
            ParcelFileDescriptor.fromSocket(socket).use { pfd ->
                protect(pfd.fd)
            }
        }.getOrDefault(false)

        if (pfdProtected) {
            AppLogger.info("VPN", "Protected upstream socket via ParcelFileDescriptor fallback.")
            return true
        }

        // Defense-in-depth: our own package is always excluded from the TUN via addDisallowedApplication(packageName).
        // Some OEM ROMs return false from protect() before establish() completes, even when authorized & bound.
        AppLogger.warn(
            "VPN",
            "VpnService.protect() returned false (boundToNetwork=$boundToNetwork); relying on addDisallowedApplication self-exclusion."
        )
        return true
    }

    private fun findActiveNonVpnNetwork(): Network? = findAllNonVpnNetworks().firstOrNull()

    private fun findAllNonVpnNetworks(): List<Network> {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return emptyList()
        val ordered = mutableListOf<Network>()
        val candidates = mutableListOf<Network>()
        activeUnderlyingNetwork?.let { candidates += it }
        cm.activeNetwork?.let { candidates += it }
        @Suppress("DEPRECATION")
        candidates += cm.allNetworks

        val validated = mutableListOf<Network>()
        val unvalidated = mutableListOf<Network>()
        for (net in candidates.distinct()) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            ) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    validated += net
                } else {
                    unvalidated += net
                }
            }
        }
        ordered += validated
        ordered += unvalidated
        return ordered
    }

    private fun resolveHostBypassingVpn(host: String): Array<InetAddress> {
        val networks = findAllNonVpnNetworks()
        // 1. Resolve directly over real non-VPN networks (handles dual-SIM & active other VPNs)
        for (net in networks) {
            val resolved = runCatching { net.getAllByName(host) }.getOrNull()
            if (!resolved.isNullOrEmpty()) {
                if (activeUnderlyingNetwork == null) activeUnderlyingNetwork = net
                return resolved
            }
        }
        // 2. Fallback to process-default resolver
        val systemResolved = runCatching { InetAddress.getAllByName(host) }.getOrNull()
        if (!systemResolved.isNullOrEmpty()) {
            return systemResolved
        }
        // 3. Last-resort protected UDP/53 query to 1.1.1.1 / 8.8.8.8 for broken Private DNS / carrier DNS
        val fallbackIps = DnsFallbackResolver.resolveIpv4(
            hostname = host,
            configureSocket = { dgram -> protectUpstreamDatagramSocket(dgram, networks.firstOrNull()) }
        )
        if (fallbackIps.isNotEmpty()) {
            AppLogger.info("DNS", "Resolved upstream host via protected UDP/53 fallback.")
            return fallbackIps.toTypedArray()
        }
        throw UnknownHostException(
            "Cannot resolve host '$host'. Check hostname spelling, mobile data/DNS, or disable other VPN apps."
        )
    }

    private fun protectUpstreamDatagramSocket(socket: DatagramSocket, network: Network?): Boolean {
        if (VpnService.prepare(this) != null) return false
        if (network != null) {
            runCatching { network.bindSocket(socket) }
        }
        if (protect(socket)) return true
        // Self-package is always excluded from our TUN via addDisallowedApplication
        return true
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        activeUnderlyingNetwork = findActiveNonVpnNetwork()
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                hasUnderlyingNetwork = true
                activeUnderlyingNetwork = network
                val pid = activeProfileId
                val state = app.vpnController.snapshot.value.state
                if (pid != null && !userRequestedDisconnect && state is VpnState.Reconnecting && state.nextRetrySeconds == 0) {
                    startConnection(pid, isReconnect = true)
                }
            }

            override fun onLost(network: Network) {
                if (activeUnderlyingNetwork == network) {
                    activeUnderlyingNetwork = findActiveNonVpnNetwork()
                }
                hasUnderlyingNetwork = activeUnderlyingNetwork != null
                AppLogger.warn("Network", "Underlying internet network lost.")
            }
        }
        networkCallback = cb
        runCatching { cm.registerNetworkCallback(req, cb) }
    }

    private fun unregisterNetworkMonitor() {
        val cb = networkCallback ?: return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
        networkCallback = null
    }

    private fun ensureNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.vpn_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.vpn_notification_channel_desc)
            setShowBadge(false)
        }
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, text: String, showRetry: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val disconnectIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SshVpnService::class.java).apply { action = ACTION_DISCONNECT },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vpn_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.vpn_notification_action_disconnect), disconnectIntent)

        if (showRetry) {
            val retryIntent = PendingIntent.getService(
                this,
                2,
                Intent(this, SshVpnService::class.java).apply { action = ACTION_RETRY_HEALTH_CHECK },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, getString(R.string.vpn_notification_action_retry), retryIntent)
        }
        return builder.build()
    }

    private fun promoteToForeground(title: String, text: String) {
        val notification = buildNotification(title, text, showRetry = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(title: String, text: String, showRetry: Boolean) {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        mgr.notify(NOTIFICATION_ID, buildNotification(title, text, showRetry))
    }

    companion object {
        const val ACTION_CONNECT = "com.example.vpn.ACTION_CONNECT"
        const val ACTION_DISCONNECT = "com.example.vpn.ACTION_DISCONNECT"
        const val ACTION_RETRY_HEALTH_CHECK = "com.example.vpn.ACTION_RETRY_HEALTH_CHECK"
        const val EXTRA_PROFILE_ID = "profile_id"
        private const val CHANNEL_ID = "ssh_vpn_status"
        private const val NOTIFICATION_ID = 1001
    }
}
