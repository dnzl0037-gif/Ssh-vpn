package com.example

import com.example.cloud.CloudConfigCode
import com.example.cloud.VpsCloudConfigRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class CloudConfigCodeTest {
    @Test
    fun generatesSixCharsAndEightEmojis() {
        val code = CloudConfigCode.generate(SecureRandom())
        assertEquals(6, code.textPart.length)
        assertEquals(8, code.emojis.size)
        assertTrue(code.idHash.length == 64)
    }

    @Test
    fun parsesFormattedAndNoisyInputIdentically() {
        val generated = CloudConfigCode.generate()
        val messyInput = "  ${generated.textPart.lowercase()} • ${generated.emojis.joinToString(" \uFE0F ")}\n"
        val parsed = CloudConfigCode.parse(messyInput)
        assertNotNull(parsed)
        assertEquals(generated.canonical, parsed!!.canonical)
        assertEquals(generated.idHash, parsed.idHash)
    }

    @Test
    fun rejectsMalformedCodesAndGeneratesDistinctValues() {
        assertNull(CloudConfigCode.parse("ABC • 🔥🚀🛡⚡🌐🔑💎🛰"))
        assertNull(CloudConfigCode.parse("ABCDEF • 🔥🚀🛡"))
        assertNull(CloudConfigCode.parse("ABCDEFGH • 🔥🚀🛡⚡🌐🔑💎🛰"))

        val first = CloudConfigCode.generate()
        val second = CloudConfigCode.generate()
        assertNotEquals(first.idHash, second.idHash)
    }

    @Test
    fun normalizesVpsBaseUrlAndRequiresHttps() {
        assertNull(VpsCloudConfigRepository.normalizeBaseUrl(""))
        assertNull(VpsCloudConfigRepository.normalizeBaseUrl("http://insecure.example/api"))
        assertEquals(
            "https://my-vps.example/api/cloud-configs",
            VpsCloudConfigRepository.normalizeBaseUrl("  https://my-vps.example/api/cloud-configs/  ")
        )
    }
}
