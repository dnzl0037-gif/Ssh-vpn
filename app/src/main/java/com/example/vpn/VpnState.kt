package com.example.vpn

import kotlin.math.min
import kotlin.random.Random

/**
 * Single authoritative VPN connection state machine.
 */
sealed class VpnState(
    val displayLabel: String,
    val contentDescription: String
) {
    data object Disconnected : VpnState(
        displayLabel = "Disconnected",
        contentDescription = "VPN is disconnected. Double tap to connect."
    )

    data object PreparingPermission : VpnState(
        displayLabel = "Preparing",
        contentDescription = "Preparing VPN permission request."
    )

    data class Connecting(val stage: String = "Establishing tunnel") : VpnState(
        displayLabel = "Connecting",
        contentDescription = "VPN is connecting: $stage"
    )

    data class Connected(val latencyMs: Long? = null) : VpnState(
        displayLabel = "Connected",
        contentDescription = "VPN is connected and health check passed."
    )

    data class Degraded(val reason: String, val diagnosticId: String) : VpnState(
        displayLabel = "Degraded",
        contentDescription = "VPN tunnel established but health check failed: $reason"
    )

    data class Reconnecting(val attempt: Int, val nextRetrySeconds: Int, val reason: String) : VpnState(
        displayLabel = "Reconnecting",
        contentDescription = "Reconnecting attempt $attempt in $nextRetrySeconds seconds."
    )

    data object Disconnecting : VpnState(
        displayLabel = "Disconnecting",
        contentDescription = "VPN is disconnecting and closing resources."
    )

    data class Error(
        val userMessage: String,
        val diagnosticId: String,
        val recoverable: Boolean = true
    ) : VpnState(
        displayLabel = "Error",
        contentDescription = "VPN connection error: $userMessage. Reference ID $diagnosticId."
    )
}

data class VpnRuntimeSnapshot(
    val state: VpnState = VpnState.Disconnected,
    val activeProfileId: String? = null,
    val activeProfileLabel: String = "No profile selected",
    val activeProtocolLabel: String = "SSH (TCP)",
    val isLockedProfile: Boolean = false,
    val udpSupported: Boolean = false,
    val ipv6Supported: Boolean = false,
    val sessionResumed: Boolean = false,
    val lastHealthCheckOk: Boolean? = null,
    val lastHealthCheckLatencyMs: Long? = null,
    val lastHealthCheckMessage: String? = null,
    val socksLocalPort: Int? = null
)

/**
 * Exponential reconnect backoff with jitter and configurable cap.
 * Resets only after a stable successful connection.
 */
class ExponentialBackoff(
    private val initialDelayMs: Long = 2_000L,
    private val maxDelayMs: Long = 60_000L,
    private val jitterFraction: Double = 0.25,
    private val random: Random = Random.Default
) {
    private var attemptCount = 0

    val attempts: Int get() = attemptCount

    fun nextDelayMs(capOverrideMs: Long = maxDelayMs): Long {
        attemptCount++
        val shift = (attemptCount - 1).coerceAtMost(10)
        val raw = initialDelayMs * (1L shl shift)
        val capped = min(raw, capOverrideMs.coerceAtLeast(initialDelayMs))
        val jitter = if (jitterFraction > 0.0) {
            val jitterRange = (capped * jitterFraction).toLong().coerceAtLeast(1L)
            random.nextLong(-jitterRange, jitterRange + 1L)
        } else 0L
        return (capped + jitter).coerceIn(1_000L, capOverrideMs.coerceAtLeast(1_000L))
    }

    fun reset() {
        attemptCount = 0
    }
}
