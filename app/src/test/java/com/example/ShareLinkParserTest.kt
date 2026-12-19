package com.example

import com.example.config.ShareLinkParser
import com.example.config.ShareLinkResult
import com.example.config.V2RayNetwork
import com.example.config.V2RayProtocol
import com.example.config.V2RaySecurity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class ShareLinkParserTest {

    @Test
    fun parsesValidVlessRealityLink() {
        val link = "vless://11111111-2222-3333-4444-555555555555@edge.example.com:443" +
            "?encryption=none&flow=xtls-rprx-vision&security=reality&sni=cdn.example.com&fp=chrome&pbk=abc123&sid=01#Edge%20Node"
        val res = ShareLinkParser.parse(link)
        assertTrue(res is ShareLinkResult.Success)
        val parsed = (res as ShareLinkResult.Success).value
        assertEquals("Edge Node", parsed.remarks)
        assertEquals(V2RayProtocol.VLESS.wireType, parsed.config.protocol)
        assertEquals("edge.example.com", parsed.config.address)
        assertEquals(443, parsed.config.port)
        assertEquals("xtls-rprx-vision", parsed.config.flow)
        assertEquals(V2RaySecurity.REALITY.wireType, parsed.config.security)
        assertEquals("cdn.example.com", parsed.config.sni)
        assertEquals("chrome", parsed.config.fingerprint)
        assertEquals("abc123", parsed.config.realityPublicKey)
        assertEquals("01", parsed.config.realityShortId)
    }

    @Test
    fun parsesValidVmessBase64JsonLink() {
        val json = """
            {"v":"2","ps":"Lab VMess","add":"198.51.100.20","port":"443","id":"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee","net":"ws","type":"none","host":"ws.example.com","path":"/tunnel","tls":"tls","sni":"ws.example.com"}
        """.trimIndent()
        val encoded = Base64.getEncoder().encodeToString(json.toByteArray(StandardCharsets.UTF_8))
        val res = ShareLinkParser.parse("vmess://$encoded")
        assertTrue(res is ShareLinkResult.Success)
        val parsed = (res as ShareLinkResult.Success).value
        assertEquals("Lab VMess", parsed.remarks)
        assertEquals(V2RayProtocol.VMESS.wireType, parsed.config.protocol)
        assertEquals("198.51.100.20", parsed.config.address)
        assertEquals(V2RayNetwork.WEBSOCKET.wireType, parsed.config.network)
        assertEquals("/tunnel", parsed.config.wsPath)
        assertEquals("ws.example.com", parsed.config.hostHeader)
        assertEquals(V2RaySecurity.TLS.wireType, parsed.config.security)
    }

    @Test
    fun parsesValidTrojanLink() {
        val link = "trojan://secretpass@trojan.example.com:8443?type=grpc&serviceName=svc&sni=trojan.example.com#Trojan1"
        val res = ShareLinkParser.parse(link)
        assertTrue(res is ShareLinkResult.Success)
        val parsed = (res as ShareLinkResult.Success).value
        assertEquals("Trojan1", parsed.remarks)
        assertEquals(V2RayProtocol.TROJAN.wireType, parsed.config.protocol)
        assertEquals(8443, parsed.config.port)
        assertEquals(V2RayNetwork.GRPC.wireType, parsed.config.network)
        assertEquals("svc", parsed.config.grpcServiceName)
        assertEquals(V2RaySecurity.TLS.wireType, parsed.config.security)
    }

    @Test
    fun parsesValidShadowsocksSip002AndLegacy() {
        val userInfo = Base64.getEncoder().withoutPadding()
            .encodeToString("chacha20-ietf-poly1305:mysecretpw".toByteArray(StandardCharsets.UTF_8))
        val sip002 = "ss://$userInfo@203.0.113.5:8388#SSNode"
        val r1 = ShareLinkParser.parse(sip002)
        assertTrue(r1 is ShareLinkResult.Success)
        val p1 = (r1 as ShareLinkResult.Success).value
        assertEquals(V2RayProtocol.SHADOWSOCKS.wireType, p1.config.protocol)
        assertEquals("chacha20-ietf-poly1305", p1.config.encryption)
        assertEquals("203.0.113.5", p1.config.address)
        assertEquals(8388, p1.config.port)

        val legacyBody = Base64.getEncoder().withoutPadding()
            .encodeToString("aes-256-gcm:legacypw@203.0.113.9:9000".toByteArray(StandardCharsets.UTF_8))
        val r2 = ShareLinkParser.parse("ss://$legacyBody#Legacy")
        assertTrue(r2 is ShareLinkResult.Success)
        val p2 = (r2 as ShareLinkResult.Success).value
        assertEquals("aes-256-gcm", p2.config.encryption)
        assertEquals(9000, p2.config.port)
    }

    @Test
    fun errorMessagesNeverEchoSecrets() {
        val secret = "DoNotLeakThisSecretUUID999"
        val bad = "vless://$secret@invalid host:99999"
        val res = ShareLinkParser.parse(bad)
        assertTrue(res is ShareLinkResult.Error)
        assertFalse((res as ShareLinkResult.Error).message.contains(secret))
    }

    @Test
    fun rejectsUnsupportedScheme() {
        val res = ShareLinkParser.parse("http://example.com")
        assertTrue(res is ShareLinkResult.Error)
    }
}
