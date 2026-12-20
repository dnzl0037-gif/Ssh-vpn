package com.example.tunnel

import android.os.Build
import com.example.config.AlpnOption
import com.example.config.ConnectionMode
import com.example.config.ProfileValidator
import com.example.config.SshConnectionMethod
import com.example.config.SshProfileConfig
import com.example.config.TlsVersionOption
import com.example.logging.AppLogger
import com.example.logging.LogSeverity
import com.jcraft.jsch.SocketFactory
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Creates upstream transport sockets for JSch.
 * ALWAYS invokes [protectSocket] (VpnService.protect) BEFORE connecting to prevent routing loops.
 *
 * Supported genuine transports:
 * - DIRECT (TCP)
 * - HTTP_PROXY (protected TCP + HTTP CONNECT or bounded prelude)
 * - TLS_PROXY (protected TLS + HTTP CONNECT or bounded prelude)
 * - TLS_STUNNEL (protected TLS with TLS version, ALPN, SNI, optional SHA-256 cert pinning)
 * - WEBSOCKET / WEBSOCKET_TLS (RFC 6455 binary framing with separate SNI vs Host header)
 *
 * Security invariant: Never disables TLS verification without an explicit verified SHA-256 pin.
 */
class ProtectedSocketFactory(
    private val config: SshProfileConfig,
    private val protectSocket: (Socket) -> Boolean,
    private val isLocked: Boolean,
    private val resolveAddresses: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
) : SocketFactory {

    override fun createSocket(host: String, port: Int): Socket {
        val timeoutMs = config.connectTimeoutSeconds * 1000
        val method = resolveEffectiveMethod()
        val connectHost = if (method.usesProxy && !config.proxyHost.isNullOrBlank()) {
            config.proxyHost.trim()
        } else {
            host.trim()
        }
        val connectPort = if (method.usesProxy && config.proxyPort != null && config.proxyPort in 1..65535) {
            config.proxyPort
        } else {
            port
        }

        val (wsHost, embeddedPath) = resolveWsHostAndPath(config, connectHost)
        val sniHost = resolveSniHost(config, connectHost, wsHost)

        if (!method.usesWebSocket) {
            val transportSocket = openProtectedTransport(connectHost, connectPort, host, port, method, sniHost, timeoutMs)
            transportSocket.soTimeout = 0
            return transportSocket
        }

        val candidatePaths = resolveCandidateWsPaths(config, embeddedPath)
        val attemptedPaths = mutableListOf<String>()
        var lastNotFound: WebSocketRejectedException? = null

        for (candidatePath in candidatePaths) {
            attemptedPaths += candidatePath
            val transportSocket = openProtectedTransport(connectHost, connectPort, host, port, method, sniHost, timeoutMs)
            try {
                val wsSocket = WebSocketTunnelSocket.upgrade(transportSocket, candidatePath, wsHost)
                wsSocket.soTimeout = 0
                val fallbackNote = if (attemptedPaths.size > 1) " (after 404 on ${attemptedPaths.dropLast(1).joinToString()})" else ""
                AppLogger.logProfileEvent(
                    LogSeverity.INFO,
                    "WS",
                    isLocked,
                    "$connectHost:$connectPort",
                    "WebSocket upgrade completed (path=$candidatePath, host=$wsHost)$fallbackNote."
                )
                return wsSocket
            } catch (e: WebSocketRejectedException) {
                runCatching { transportSocket.close() }
                if (e.isWafUpgradeBlock) {
                    throw e
                }
                if (e.isNotFound && candidatePath != candidatePaths.last()) {
                    lastNotFound = e
                    AppLogger.logProfileEvent(
                        LogSeverity.WARN,
                        "WS",
                        isLocked,
                        "$connectHost:$connectPort",
                        "WebSocket path $candidatePath returned 404 for Host=$wsHost; trying next fallback path."
                    )
                    continue
                }
                if (e.isNotFound) {
                    val tried = attemptedPaths.joinToString(", ")
                    val serverLabel = e.serverHeader?.takeIf { it.isNotEmpty() }?.let { " [$it]" }.orEmpty()
                    val hint = if (!wsHost.equals(sniHost, ignoreCase = true)) {
                        "Verify SNI=$sniHost routes $wsHost, set a custom path (e.g. $wsHost/path), or confirm the server uses WebSocket rather than a custom HTTP upload/download transport."
                    } else {
                        "Verify Edge Host/SNI, set a custom path (e.g. $wsHost/path), or confirm the server uses WebSocket rather than a custom HTTP upload/download transport."
                    }
                    throw WebSocketRejectedException(
                        statusLine = e.statusLine,
                        path = candidatePath,
                        hostHeader = wsHost,
                        message = "WebSocket upgrade rejected (${e.statusLine})$serverLabel for Host=$wsHost, SNI=$sniHost (tried $tried). $hint",
                        serverHeader = e.serverHeader,
                        isWafUpgradeBlock = e.isWafUpgradeBlock
                    )
                }
                throw e
            } catch (e: Exception) {
                runCatching { transportSocket.close() }
                if (e is IOException) throw e
                throw IOException("Failed to establish protected WebSocket socket: ${e.message}", e)
            }
        }

        val fallback = lastNotFound
        val hint = if (!wsHost.equals(sniHost, ignoreCase = true)) {
            "Verify SNI=$sniHost routes $wsHost, or append a custom path (e.g. $wsHost/path) in Host."
        } else {
            "Verify Edge Host/SNI or append a custom path (e.g. $wsHost/path) in Host."
        }
        throw WebSocketRejectedException(
            statusLine = fallback?.statusLine ?: "HTTP/1.1 404 Not Found",
            path = attemptedPaths.lastOrNull() ?: "/",
            hostHeader = wsHost,
            message = "WebSocket upgrade rejected (HTTP/1.1 404 Not Found) for Host=$wsHost, SNI=$sniHost (tried ${attemptedPaths.joinToString(", ")}). $hint"
        )
    }

    private fun openProtectedTransport(
        connectHost: String,
        connectPort: Int,
        originalHost: String,
        originalPort: Int,
        method: SshConnectionMethod,
        sniHost: String,
        timeoutMs: Int
    ): Socket {
        val targets = resolveOrderedTargets(connectHost, connectPort)
        var lastConnectError: Exception? = null

        for ((index, target) in targets.withIndex()) {
            val rawSocket = Socket()
            try {
                // Allocate the underlying OS socket FD before calling VpnService.protect().
                // Unbound java.net.Socket() instances have no native FD on Android, causing protect() to return false.
                runCatching { rawSocket.bind(null) }.onFailure { rawSocket.bind(InetSocketAddress(0)) }
                rawSocket.tcpNoDelay = true
                rawSocket.keepAlive = true
                runCatching { rawSocket.receiveBufferSize = 512 * 1024 }
                runCatching { rawSocket.sendBufferSize = 512 * 1024 }
                // Favor low latency and high bandwidth over connection setup time
                runCatching { rawSocket.setPerformancePreferences(0, 2, 1) }
                rawSocket.soTimeout = timeoutMs

                if (!protectSocket(rawSocket)) {
                    throw IOException("OS refused to protect upstream transport socket (loop prevention aborted).")
                }
                rawSocket.connect(target, timeoutMs)

                val transportSocket: Socket = if (config.effectiveTlsEnabled || method.usesTls) {
                    wrapWithTls(rawSocket, connectHost, connectPort, sniHost, method.usesWebSocket)
                } else {
                    rawSocket
                }

                if (method.usesProxy) {
                    performHttpProxyHandshake(transportSocket, originalHost, originalPort)
                } else if (config.customPayloadEnabled && !config.payloadHost.isNullOrEmpty()) {
                    sendBoundedPrelude(transportSocket, config.payloadHost, originalHost, originalPort)
                } else if (!config.payloadHost.isNullOrEmpty() && !method.usesWebSocket) {
                    sendBoundedPrelude(transportSocket, config.payloadHost, originalHost, originalPort)
                }

                return transportSocket
            } catch (e: Exception) {
                runCatching { rawSocket.close() }
                lastConnectError = e
                val canRetryNextIp = index < targets.lastIndex &&
                    e is IOException &&
                    e !is WebSocketRejectedException &&
                    e !is javax.net.ssl.SSLException
                if (canRetryNextIp) {
                    AppLogger.logProfileEvent(
                        LogSeverity.WARN,
                        "NET",
                        isLocked,
                        "$connectHost:$connectPort",
                        "Connect failed on address ${index + 1}/${targets.size}; trying next resolved IP."
                    )
                    continue
                }
                if (e is IOException) throw e
                throw IOException("Failed to establish protected upstream socket: ${e.message}", e)
            }
        }

        val err = lastConnectError
        if (err is IOException) throw err
        throw IOException("Failed to establish protected upstream socket: ${err?.message ?: "unknown error"}", err)
    }

    private fun resolveOrderedTargets(connectHost: String, connectPort: Int): List<InetSocketAddress> {
        if (ProfileValidator.isValidIpv4(connectHost)) {
            return listOf(InetSocketAddress(connectHost, connectPort))
        }
        val resolved = try {
            resolveAddresses(connectHost)
        } catch (e: UnknownHostException) {
            val detail = e.message?.takeIf { it.startsWith("Cannot resolve") }
                ?: "Cannot resolve host '$connectHost'. Check hostname spelling, mobile data/DNS, or disable other VPN apps."
            throw UnknownHostException(detail)
        }
        if (resolved.isEmpty()) {
            throw UnknownHostException(
                "Cannot resolve host '$connectHost'. Check hostname spelling, mobile data/DNS, or disable other VPN apps."
            )
        }
        // Prefer IPv4 first because mobile carriers often advertise unreachable IPv6 routes
        val ordered = resolved.sortedBy { if (it is Inet4Address) 0 else 1 }.take(3)
        return ordered.map { InetSocketAddress(it, connectPort) }
    }

    private fun resolveEffectiveMethod(): SshConnectionMethod {
        val explicit = config.resolvedMethod
        val isEdgeLike = config.resolvedMode == ConnectionMode.EDGE_SSH || config.resolvedMode == ConnectionMode.ECLIPSE
        if (isEdgeLike && !explicit.usesWebSocket) {
            return if (config.effectiveTlsEnabled) SshConnectionMethod.WEBSOCKET_TLS else SshConnectionMethod.WEBSOCKET
        }
        return explicit
    }

    private fun wrapWithTls(
        rawSocket: Socket,
        host: String,
        port: Int,
        sniHost: String,
        requiresHttp11ForWs: Boolean = false
    ): SSLSocket {
        val certPin = config.certPinSha256?.trim()?.takeIf { it.isNotEmpty() }
        val tlsVersion = TlsVersionOption.fromWireType(config.tlsVersion)
        val alpn = AlpnOption.fromWireType(config.alpn)

        val factory: SSLSocketFactory = buildSslSocketFactory(certPin, config.allowInsecureWithPin)
        val sslSocket = factory.createSocket(rawSocket, sniHost, port, true) as SSLSocket
        sslSocket.soTimeout = config.connectTimeoutSeconds * 1000

        // Restrict enabled protocols if requested & supported by platform
        val supported = sslSocket.supportedProtocols.toSet()
        val desired = tlsVersion.protocols.filter { it in supported }
        if (desired.isNotEmpty()) {
            sslSocket.enabledProtocols = desired.toTypedArray()
        }

        val effectiveAlpnProtocols = when {
            requiresHttp11ForWs && (alpn == AlpnOption.DEFAULT || alpn == AlpnOption.H2_HTTP_1_1) ->
                arrayOf("http/1.1")
            else -> alpn.protocols
        }

        val params = SSLParameters().apply {
            // Only skip hostname matching when explicitly pinned by SHA-256 certificate digest
            if (!(config.allowInsecureWithPin && certPin != null)) {
                endpointIdentificationAlgorithm = "HTTPS"
            }
            if (!ProfileValidator.isValidIpv4(sniHost)) {
                serverNames = listOf(SNIHostName(sniHost))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && effectiveAlpnProtocols.isNotEmpty()) {
                applicationProtocols = effectiveAlpnProtocols
            }
        }
        sslSocket.sslParameters = params
        sslSocket.startHandshake()

        if (requiresHttp11ForWs && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val negotiated = runCatching { sslSocket.applicationProtocol }.getOrNull()
            if (negotiated == "h2") {
                runCatching { sslSocket.close() }
                throw IOException(
                    "Server negotiated HTTP/2 (ALPN=h2), which cannot carry an HTTP/1.1 WebSocket upgrade. Switch ALPN to http/1.1 or Default."
                )
            }
        }

        // Defense-in-depth: verify SHA-256 leaf pin even when platform trust also passed
        if (certPin != null) {
            val certs = sslSocket.session.peerCertificates
            val leaf = certs.firstOrNull() as? X509Certificate
                ?: throw IOException("TLS server did not present an X.509 certificate for pinning.")
            verifyCertPin(leaf, certPin)
        }

        AppLogger.logProfileEvent(
            LogSeverity.INFO,
            "TLS",
            isLocked,
            "$host:$port",
            "TLS handshake completed (${sslSocket.session.protocol}${if (certPin != null) ", pinned" else ""})."
        )
        return sslSocket
    }

    companion object {
        internal val EDGE_WS_FALLBACK_PATHS = listOf(
            "/", "/ws", "/ssh", "/ssh-ws", "/wss", "/sshws", "/edge", "/websocket"
        )

        private val SCHEME_PREFIX_REGEX = Regex("^(https?|wss?)://", RegexOption.IGNORE_CASE)
        private val TRAILING_PORT_REGEX = Regex(":\\d{1,5}$")

        internal fun normalizeHostEntry(raw: String?): Pair<String?, String?> {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null to null
            val withoutScheme = SCHEME_PREFIX_REGEX.replace(trimmed, "")
            val slashIdx = withoutScheme.indexOf('/')
            val hostPart = (if (slashIdx >= 0) withoutScheme.substring(0, slashIdx) else withoutScheme).trim()
            val pathPart = if (slashIdx >= 0) {
                withoutScheme.substring(slashIdx).trim().takeIf { it.length > 1 && it.startsWith("/") }
            } else {
                null
            }
            return hostPart.takeIf { it.isNotEmpty() } to pathPart
        }

        internal fun withEffectiveModeConfig(config: SshProfileConfig): SshProfileConfig {
            if (config.resolvedMode != ConnectionMode.ECLIPSE) return config
            val e = config.eclipseConfig ?: return config
            val method = if (e.useTls) {
                SshConnectionMethod.WEBSOCKET_TLS
            } else {
                SshConnectionMethod.WEBSOCKET
            }
            val cleanHost = e.address.trim()
            val cleanSni = e.sni.trim().takeIf { it.isNotEmpty() }
            val cleanHostHeader = e.hostHeader.trim().takeIf { it.isNotEmpty() }
            val cleanPath = e.wsPath.trim().takeIf { it.isNotEmpty() }
            val cleanPin = e.certPinSha256.trim().takeIf { it.isNotEmpty() }
            return config.copy(
                host = cleanHost.ifEmpty { config.host },
                port = if (e.port in 1..65535) e.port else config.port,
                tlsEnabled = e.useTls,
                tlsServerName = cleanSni,
                wsHostHeader = cleanHostHeader,
                wsPath = cleanPath,
                tlsVersion = e.tlsVersion,
                alpn = e.alpn,
                certPinSha256 = cleanPin,
                connectionMethod = method.wireType,
                separateSniHost = cleanHostHeader != null && cleanSni != null
            )
        }

        internal fun resolveWsHostAndPath(config: SshProfileConfig, connectHost: String): Pair<String, String?> {
            val isEdgeLike = config.resolvedMode == ConnectionMode.EDGE_SSH || config.resolvedMode == ConnectionMode.ECLIPSE
            val (explicitHost, embeddedPath) = normalizeHostEntry(config.wsHostHeader)
            if (explicitHost != null) {
                return explicitHost to embeddedPath
            }
            val (normalizedSni, _) = normalizeHostEntry(config.tlsServerName)
            return if (normalizedSni != null &&
                isEdgeLike &&
                (!config.separateSniHost || ProfileValidator.isValidIpv4(connectHost))
            ) {
                normalizedSni to null
            } else {
                connectHost to null
            }
        }

        internal fun resolveSniHost(config: SshProfileConfig, connectHost: String, wsHost: String): String {
            val isEdgeLike = config.resolvedMode == ConnectionMode.EDGE_SSH || config.resolvedMode == ConnectionMode.ECLIPSE
            val (explicitSni, _) = normalizeHostEntry(config.tlsServerName)
            if (explicitSni != null) return TRAILING_PORT_REGEX.replace(explicitSni, "")
            val cleanWsHost = TRAILING_PORT_REGEX.replace(wsHost, "")
            if (isEdgeLike &&
                !config.separateSniHost &&
                ProfileValidator.isValidEndpointHost(cleanWsHost)
            ) {
                return cleanWsHost
            }
            return TRAILING_PORT_REGEX.replace(connectHost, "")
        }

        internal fun resolveCandidateWsPaths(config: SshProfileConfig, embeddedPath: String?): List<String> {
            val isEdgeLike = config.resolvedMode == ConnectionMode.EDGE_SSH || config.resolvedMode == ConnectionMode.ECLIPSE
            val configuredPath = config.wsPath?.trim()?.takeIf { it.isNotEmpty() }?.let {
                if (it.startsWith("/")) it else "/$it"
            }
            if (configuredPath != null && configuredPath != "/") {
                return listOf(configuredPath)
            }
            if (isEdgeLike) {
                val ordered = ArrayList<String>(EDGE_WS_FALLBACK_PATHS.size + 1)
                if (embeddedPath != null) ordered += embeddedPath
                ordered += EDGE_WS_FALLBACK_PATHS
                return ordered.distinct()
            }
            return listOfNotNull(embeddedPath, configuredPath ?: "/").distinct().take(1)
        }
    }

    private fun buildSslSocketFactory(certPin: String?, allowInsecureWithPin: Boolean): SSLSocketFactory {
        if (certPin == null) {
            return SSLSocketFactory.getDefault() as SSLSocketFactory
        }
        val trustManager: X509TrustManager = if (allowInsecureWithPin) {
            // Pin-only verification (never trust-all: rejects any cert whose SHA-256 doesn't match)
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    val leaf = chain?.firstOrNull()
                        ?: throw CertificateException("Empty server certificate chain.")
                    verifyCertPin(leaf, certPin)
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        } else {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as java.security.KeyStore?)
            val systemTm = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    systemTm.checkClientTrusted(chain, authType)
                }
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    systemTm.checkServerTrusted(chain, authType)
                    val leaf = chain?.firstOrNull()
                        ?: throw CertificateException("Empty server certificate chain.")
                    verifyCertPin(leaf, certPin)
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = systemTm.acceptedIssuers
            }
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        return ctx.socketFactory
    }

    private fun verifyCertPin(cert: X509Certificate, expectedPin: String) {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        val expectedBytes = parsePinToBytes(expectedPin)
            ?: throw CertificateException("Configured SHA-256 certificate pin has invalid format.")
        if (!MessageDigest.isEqual(digest, expectedBytes)) {
            throw CertificateException("Server certificate SHA-256 pin mismatch.")
        }
    }

    private fun parsePinToBytes(pin: String): ByteArray? {
        val trimmed = pin.trim()
        return if (trimmed.startsWith("SHA256:", ignoreCase = false)) {
            val b64 = trimmed.removePrefix("SHA256:")
            val padded = when (b64.length % 4) {
                2 -> "$b64=="
                3 -> "$b64="
                else -> b64
            }
            runCatching { Base64.getDecoder().decode(padded) }.getOrNull()
        } else {
            val hex = trimmed.replace(":", "")
            if (hex.length != 64) return null
            runCatching {
                ByteArray(32) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            }.getOrNull()
        }
    }

    private fun performHttpProxyHandshake(socket: Socket, targetHost: String, targetPort: Int) {
        val template = config.payloadHost?.takeIf { config.customPayloadEnabled && it.isNotBlank() }
        val requestBytes = if (template != null) {
            ProfileValidator.expandPayloadTemplate(template, targetHost, targetPort)
        } else {
            val hostHeader = config.wsHostHeader?.takeIf { it.isNotBlank() } ?: "$targetHost:$targetPort"
            "CONNECT $targetHost:$targetPort HTTP/1.1\r\nHost: $hostHeader\r\n\r\n"
                .toByteArray(StandardCharsets.US_ASCII)
        }
        val out = socket.getOutputStream()
        out.write(requestBytes)
        out.flush()

        val response = drainHttpHeaderBlock(socket.getInputStream(), maxBytes = 4096)
        val statusLine = response.substringBefore("\r\n").trim().ifEmpty { "empty response" }
        if (!response.contains(" 200") && !response.contains(" 101")) {
            AppLogger.logProfileEvent(
                LogSeverity.ERROR,
                "Proxy",
                isLocked,
                "$targetHost:$targetPort",
                "CONNECT rejected: $statusLine"
            )
            val detail = if (statusLine.contains(" 405")) {
                "HTTP proxy rejected CONNECT ($statusLine). CDN/Edge servers do not accept HTTP CONNECT — switch connection method to WebSocket / TLS."
            } else {
                "HTTP proxy rejected tunnel request ($statusLine)."
            }
            throw IOException(detail)
        }
        AppLogger.info("Proxy", "HTTP proxy accepted CONNECT tunnel.")
    }

    private fun sendBoundedPrelude(socket: Socket, template: String, host: String, port: Int) {
        val preludeBytes = ProfileValidator.expandPayloadTemplate(template, host, port)
        val out = socket.getOutputStream()
        out.write(preludeBytes)
        out.flush()

        val input = socket.getInputStream()
        if (input.markSupported()) {
            input.mark(64)
            val probe = ByteArray(5)
            val read = input.read(probe)
            if (read == 5 && String(probe, Charsets.US_ASCII) == "HTTP/") {
                val response = drainHttpHeaderBlock(input, maxBytes = 4096)
                if (!response.contains(" 101") && !response.contains(" 200")) {
                    throw IOException("Prelude proxy rejected upgrade request.")
                }
                AppLogger.info("Prelude", "Compatible HTTP proxy accepted prelude upgrade.")
            } else {
                input.reset()
            }
        } else {
            AppLogger.info("Prelude", "Sent bounded HTTP prelude (${preludeBytes.size} bytes).")
        }
    }

    private fun drainHttpHeaderBlock(input: InputStream, maxBytes: Int): String {
        val sb = StringBuilder()
        var prev3 = 0
        var prev2 = 0
        var prev1 = 0
        var count = 0
        while (count < maxBytes) {
            val b = input.read()
            if (b == -1) break
            count++
            if (sb.length < 128) sb.append(b.toChar())
            if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                break
            }
            prev3 = prev2
            prev2 = prev1
            prev1 = b
        }
        return sb.toString()
    }

    override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()

    override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
}
