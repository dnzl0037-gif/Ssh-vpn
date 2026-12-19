package com.example.vpn

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.logging.AppLogger
import com.example.tunnel.HealthCheckResult
import com.example.tunnel.TunnelHealthCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * Single authoritative in-process state coordinator shared between SshVpnService and UI.
 * Enforces rapid-tap debouncing and safe state transitions.
 */
class VpnController {
    private val _snapshot = MutableStateFlow(VpnRuntimeSnapshot())
    val snapshot: StateFlow<VpnRuntimeSnapshot> = _snapshot.asStateFlow()

    private val lastActionMs = AtomicLong(0L)

    fun updateSnapshot(transform: (VpnRuntimeSnapshot) -> VpnRuntimeSnapshot) {
        _snapshot.value = transform(_snapshot.value)
    }

    fun markPreparingPermission(profileId: String, profileLabel: String, protocolLabel: String, isLocked: Boolean) {
        updateSnapshot {
            it.copy(
                state = VpnState.PreparingPermission,
                activeProfileId = profileId,
                activeProfileLabel = profileLabel,
                activeProtocolLabel = protocolLabel,
                isLockedProfile = isLocked
            )
        }
    }

    fun markPermissionDenied() {
        val diag = AppLogger.newDiagnosticId()
        AppLogger.warn("VPN", "VPN permission denied by user (ref=$diag).")
        updateSnapshot {
            it.copy(
                state = VpnState.Error(
                    userMessage = "VPN permission was denied. Grant access in the system dialog to connect.",
                    diagnosticId = diag,
                    recoverable = true
                )
            )
        }
    }

    fun requestConnect(context: Context, profileId: String): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastActionMs.get() < DEBOUNCE_MS) return false
        lastActionMs.set(now)

        val current = _snapshot.value.state
        if (current is VpnState.Connecting || current is VpnState.Connected || current is VpnState.Disconnecting) {
            return false
        }

        val intent = Intent(context, SshVpnService::class.java).apply {
            action = SshVpnService.ACTION_CONNECT
            putExtra(SshVpnService.EXTRA_PROFILE_ID, profileId)
        }
        return try {
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (e: Exception) {
            val diag = AppLogger.newDiagnosticId()
            AppLogger.error("VPN", "Unable to start foreground VPN service (ref=$diag): ${e.message}")
            updateSnapshot {
                it.copy(
                    state = VpnState.Error(
                        userMessage = "Android blocked starting the VPN service. Open the app and try again.",
                        diagnosticId = diag,
                        recoverable = true
                    )
                )
            }
            false
        }
    }

    fun requestDisconnect(context: Context) {
        val now = System.currentTimeMillis()
        if (now - lastActionMs.get() < DEBOUNCE_MS / 2) return
        lastActionMs.set(now)

        val intent = Intent(context, SshVpnService::class.java).apply {
            action = SshVpnService.ACTION_DISCONNECT
        }
        runCatching { context.startService(intent) }
    }

    fun requestHealthCheckRetry(context: Context) {
        val intent = Intent(context, SshVpnService::class.java).apply {
            action = SshVpnService.ACTION_RETRY_HEALTH_CHECK
        }
        runCatching { context.startService(intent) }
    }

    suspend fun runManualHealthCheck(url: String): HealthCheckResult = withContext(Dispatchers.IO) {
        val port = _snapshot.value.socksLocalPort
        if (port == null) {
            return@withContext HealthCheckResult(
                ok = false,
                latencyMs = 0L,
                message = "Connect the SSH VPN tunnel before running a tunnel-routed health check."
            )
        }
        val res = TunnelHealthCheck.executeThroughSocks5(url, port)
        updateSnapshot {
            it.copy(
                lastHealthCheckOk = res.ok,
                lastHealthCheckLatencyMs = res.latencyMs,
                lastHealthCheckMessage = res.message
            )
        }
        res
    }

    companion object {
        private const val DEBOUNCE_MS = 600L
    }
}
