package com.example

import com.example.logging.AppLogger
import com.example.logging.LogSeverity
import com.example.vpn.ExponentialBackoff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class VpnStateAndLoggerTest {
    @Test
    fun exponentialBackoffRespectsCapAndResets() {
        val backoff = ExponentialBackoff(
            initialDelayMs = 2_000L,
            maxDelayMs = 10_000L,
            jitterFraction = 0.0,
            random = Random(42)
        )
        assertEquals(2_000L, backoff.nextDelayMs())
        assertEquals(4_000L, backoff.nextDelayMs())
        assertEquals(8_000L, backoff.nextDelayMs())
        assertEquals(10_000L, backoff.nextDelayMs())
        assertEquals(4, backoff.attempts)
        backoff.reset()
        assertEquals(0, backoff.attempts)
        assertEquals(2_000L, backoff.nextDelayMs())
    }

    @Test
    fun loggerBoundsRingBufferAndRedactsLockedMetadata() {
        AppLogger.clear()
        AppLogger.logProfileEvent(
            severity = LogSeverity.INFO,
            tag = "SSH",
            isLocked = true,
            unlockedEndpointLabel = "secret.host.internal:2222",
            eventDescription = "Connecting password=TopSecretValue"
        )
        val logged = AppLogger.entries.value.last().message
        assertFalse(logged.contains("secret.host.internal"))
        assertFalse(logged.contains("TopSecretValue"))
        assertTrue(logged.contains("Locked configuration"))
        assertTrue(logged.contains("[REDACTED]"))

        repeat(AppLogger.MAX_ENTRIES + 50) { i ->
            AppLogger.debug("Stress", "entry $i")
        }
        assertEquals(AppLogger.MAX_ENTRIES, AppLogger.entries.value.size)
        AppLogger.clear()
    }
}
