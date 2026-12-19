package com.example

import com.example.cloud.CloudConfigCode
import com.example.config.ConfigLockField
import com.example.config.SshProfileConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class CloudConfigCodeTest {

    @Test
    fun generatedCodeHasTwentyAlphanumericCharsAndValidSha256Hash() {
        val code = CloudConfigCode.generate(SecureRandom())
        assertEquals(20, code.textPart.length)
        assertTrue(code.emojis.isEmpty())
        assertTrue(code.textPart.all { it in 'A'..'Z' || it in '2'..'9' })
        assertTrue(code.codeHash.matches(Regex("^[a-f0-9]{64}$")))
    }

    @Test
    fun parseRoundTripsWithSeparatorsWhitespaceAndCase() {
        val generated = CloudConfigCode.generate()
        val messyInput = "  " + generated.textPart.lowercase().chunked(5).joinToString(" - ") + "  "
        val parsed = CloudConfigCode.parse(messyInput)
        assertNotNull(parsed)
        assertEquals(generated.canonical, parsed!!.canonical)
        assertEquals(generated.codeHash, parsed.codeHash)
    }

    @Test
    fun parseRejectsWrongCountsAndProducesDistinctRandomCodes() {
        assertNull(CloudConfigCode.parse("ABC123"))
        assertNull(CloudConfigCode.parse("ABCDEFGHIJKLMNOPQRSTU"))
        assertNull(CloudConfigCode.parse("ABCDEFGHIJKLMNOPQRS0"))

        val first = CloudConfigCode.generate()
        val second = CloudConfigCode.generate()
        assertNotEquals(first.canonical, second.canonical)
    }

    @Test
    fun lockPolicyPreservesLockedFieldsWhileAllowingUnlockedEdits() {
        val original = SshProfileConfig(
            remarks = "Creator",
            host = "edge.example.com",
            port = 443,
            sshUsername = "alice",
            sshPassword = "secret",
            remoteDnsHost = "1.1.1.1",
            mtu = 1400,
            lockedFields = listOf(
                ConfigLockField.SERVER_HOST_PORT.wireKey,
                ConfigLockField.CREDENTIALS.wireKey
            )
        )
        val tampered = original.copy(
            host = "evil.example.com",
            port = 22,
            sshUsername = "mallory",
            sshPassword = "hacked",
            remoteDnsHost = "8.8.8.8",
            mtu = 1350
        )
        val preserved = ConfigLockField.preserveLockedFields(
            original = original,
            edited = tampered,
            isLocked = true,
            lockedFields = original.lockedFields
        )
        assertEquals("edge.example.com", preserved.host)
        assertEquals(443, preserved.port)
        assertEquals("alice", preserved.sshUsername)
        assertEquals("secret", preserved.sshPassword)
        // Unlocked fields keep the recipient's edits
        assertEquals("8.8.8.8", preserved.remoteDnsHost)
        assertEquals(1350, preserved.mtu)
        assertFalse(ConfigLockField.isFullyLocked(true, original.lockedFields))
        assertTrue(ConfigLockField.isFieldLocked(ConfigLockField.SERVER_HOST_PORT, true, original.lockedFields))
    }

    @Test
    fun hardwareIdNormalizesValidatesAndLocksToExactRecipient() {
        val idA = "550e8400-e29b-41d4-a716-446655440000"
        val idB = "6ba7b810-9dad-11d1-80b4-00c04fd430c8"
        val messyA = "  HWID:550E8400 E29B-41D4-A716-446655440000  "

        assertEquals(idA, com.example.storage.HardwareId.normalize(messyA))
        assertEquals(idA.uppercase(), com.example.storage.HardwareId.formatForDisplay(messyA))
        assertTrue(com.example.storage.HardwareId.isValid(messyA))
        assertFalse(com.example.storage.HardwareId.isValid("not-a-hardware-id"))
        assertFalse(com.example.storage.HardwareId.isValid("550e8400"))

        val lockedHash = com.example.storage.HardwareId.hash(messyA)
        assertTrue(com.example.storage.HardwareId.matchesHash(idA, lockedHash))
        assertFalse(com.example.storage.HardwareId.matchesHash(idB, lockedHash))
        assertFalse(com.example.storage.HardwareId.matchesHash(idA, null))
    }

    @Test
    fun dnsCacheHelpersExtractKeyAndClampTtl() {
        // Minimal DNS query for example.com A IN
        val query = byteArrayOf(
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            7, 'e'.code.toByte(), 'x'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte(),
            'p'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
            3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0,
            0x00, 0x01, // QTYPE = A
            0x00, 0x01  // QCLASS = IN
        )
        assertEquals("example.com|1|1", com.example.tunnel.TunPacketBridge.extractDnsCacheKey(query))

        // Response with 1 answer (compression pointer 0xC00C), TTL = 60s, IPv4 RDLENGTH = 4
        val response = query.copyOf(query.size + 16).apply {
            this[7] = 1 // ANCOUNT = 1
            val ans = query.size
            this[ans] = 0xC0.toByte()
            this[ans + 1] = 0x0C
            this[ans + 2] = 0x00
            this[ans + 3] = 0x01 // TYPE A
            this[ans + 4] = 0x00
            this[ans + 5] = 0x01 // CLASS IN
            this[ans + 6] = 0x00
            this[ans + 7] = 0x00
            this[ans + 8] = 0x00
            this[ans + 9] = 60 // TTL = 60s
            this[ans + 10] = 0x00
            this[ans + 11] = 0x04 // RDLENGTH = 4
            this[ans + 12] = 93
            this[ans + 13] = 184.toByte()
            this[ans + 14] = 216.toByte()
            this[ans + 15] = 34
        }
        assertEquals(60_000L, com.example.tunnel.TunPacketBridge.parseMinDnsTtlMs(response))
    }
}
