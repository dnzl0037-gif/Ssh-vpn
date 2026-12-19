package com.example

import com.example.config.SshProfileConfig
import com.example.storage.BundleDecodeException
import com.example.storage.BundlePayload
import com.example.storage.PortableBundleCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortableBundleCryptoTest {
    private val sampleConfig = SshProfileConfig(
        remarks = "Office Gateway",
        host = "198.51.100.42",
        port = 22,
        sshUsername = "ops",
        sshPassword = "VeryStrongPassword!42"
    )

    @Test
    fun roundTripPreservesConfigAndMetadata() {
        val payload = BundlePayload(
            config = sampleConfig,
            isLocked = true,
            isDeviceBound = false,
            expiresAtUtcEpochMs = 1_900_000_000_000L
        )
        val pass = "CorrectHorseBatteryStaple".toCharArray()
        val bytes = PortableBundleCrypto.exportToBytes(payload, pass, iterations = 100_000)
        val decoded = PortableBundleCrypto.importFromBytes(bytes, pass)
        assertEquals(sampleConfig.host, decoded.config.host)
        assertEquals(sampleConfig.sshPassword, decoded.config.sshPassword)
        assertTrue(decoded.isLocked)
        assertEquals(1_900_000_000_000L, decoded.expiresAtUtcEpochMs)
    }

    @Test(expected = BundleDecodeException.AuthenticationFailed::class)
    fun wrongPassphraseFailsAuthentication() {
        val payload = BundlePayload(config = sampleConfig)
        val bytes = PortableBundleCrypto.exportToBytes(payload, "RightPass123".toCharArray(), iterations = 100_000)
        PortableBundleCrypto.importFromBytes(bytes, "WrongPass123".toCharArray())
    }

    @Test(expected = BundleDecodeException.AuthenticationFailed::class)
    fun tamperedCiphertextFailsAuthentication() {
        val payload = BundlePayload(config = sampleConfig)
        val bytes = PortableBundleCrypto.exportToBytes(payload, "RightPass123".toCharArray(), iterations = 100_000)
        bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0xFF).toByte()
        PortableBundleCrypto.importFromBytes(bytes, "RightPass123".toCharArray())
    }

    @Test(expected = BundleDecodeException.BadFormat::class)
    fun truncatedBundleIsRejected() {
        val payload = BundlePayload(config = sampleConfig)
        val bytes = PortableBundleCrypto.exportToBytes(payload, "RightPass123".toCharArray(), iterations = 100_000)
        PortableBundleCrypto.importFromBytes(bytes.copyOfRange(0, bytes.size - 10), "RightPass123".toCharArray())
    }

    @Test(expected = BundleDecodeException.UnsupportedVersion::class)
    fun unsupportedVersionIsRejected() {
        val payload = BundlePayload(config = sampleConfig)
        val bytes = PortableBundleCrypto.exportToBytes(payload, "RightPass123".toCharArray(), iterations = 100_000)
        bytes[4] = 99
        PortableBundleCrypto.importFromBytes(bytes, "RightPass123".toCharArray())
    }

    @Test(expected = BundleDecodeException.Oversized::class)
    fun oversizedBundleIsRejectedBeforeAllocation() {
        val oversized = ByteArray(PortableBundleCrypto.MAX_BUNDLE_BYTES + 1)
        PortableBundleCrypto.importFromBytes(oversized, "RightPass123".toCharArray())
    }
}
