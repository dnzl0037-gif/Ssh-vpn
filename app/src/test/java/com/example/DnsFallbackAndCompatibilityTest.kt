package com.example

import com.example.config.ConfigLockField
import com.example.config.ConnectionMode
import com.example.config.ProfileValidator
import com.example.config.ProtocolType
import com.example.config.ShareLinkParser
import com.example.config.ShareLinkResult
import com.example.config.SshConnectionMethod
import com.example.config.SshProfileConfig
import com.example.config.ValidationResult
import com.example.tunnel.DnsFallbackResolver
import com.example.tunnel.ProtectedSocketFactory
import com.example.tunnel.Socks5DomainSocketFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

class DnsFallbackAndCompatibilityTest {

    @Test
    fun dnsFallbackResolverEncodesAndDecodesAResponseOverUdp() {
        val executor = Executors.newSingleThreadExecutor()
        val server = DatagramSocket(0, InetAddress.getLoopbackAddress())
        val port = server.localPort
        // Override is unnecessary since we test buildAQuery + parseAResponse directly over UDP
        val future = executor.submit {
            val buf = ByteArray(512)
            val req = DatagramPacket(buf, buf.size)
            server.receive(req)
            // Build minimal RFC 1035 A response returning 203.0.113.42
            val resp = ByteArrayOutputStream()
            resp.write(buf[0].toInt() and 0xFF)
            resp.write(buf[1].toInt() and 0xFF)
            resp.write(0x81); resp.write(0x80) // Response, recursion available, NOERROR
            resp.write(0x00); resp.write(0x01) // QDCOUNT=1
            resp.write(0x00); resp.write(0x01) // ANCOUNT=1
            resp.write(0x00); resp.write(0x00) // NSCOUNT=0
            resp.write(0x00); resp.write(0x00) // ARCOUNT=0
            // Echo question section
            resp.write(buf, 12, req.length - 12)
            // Answer: pointer to offset 12, A, IN, TTL=60, RDLENGTH=4, 203.0.113.42
            resp.write(0xC0); resp.write(0x0C)
            resp.write(0x00); resp.write(0x01)
            resp.write(0x00); resp.write(0x01)
            resp.write(0x00); resp.write(0x00); resp.write(0x00); resp.write(60)
            resp.write(0x00); resp.write(0x04)
            resp.write(203); resp.write(0); resp.write(113); resp.write(42)
            val respBytes = resp.toByteArray()
            server.send(DatagramPacket(respBytes, respBytes.size, req.address, req.port))
        }

        try {
            val txId = 0x42A1
            val query = DnsFallbackResolver.buildAQuery("edge.example.org", txId)!!
            DatagramSocket().use { client ->
                client.soTimeout = 2_000
                client.send(DatagramPacket(query, query.size, InetAddress.getLoopbackAddress(), port))
                val replyBuf = ByteArray(512)
                val reply = DatagramPacket(replyBuf, replyBuf.size)
                client.receive(reply)
                val ips = DnsFallbackResolver.parseAResponse(replyBuf, reply.length, txId, "edge.example.org")
                assertEquals(1, ips.size)
                assertEquals("edge.example.org", ips[0].hostName)
                assertEquals("203.0.113.42", ips[0].hostAddress)
            }
            future.get()
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun protectedSocketFactoryGivesActionableDnsErrorMessage() {
        val cfg = SshProfileConfig(
            type = ProtocolType.SSH_TCP.wireType,
            connectionMode = ConnectionMode.EDGE_SSH.wireType,
            connectionMethod = SshConnectionMethod.DIRECT.wireType,
            host = "missing.example.invalid",
            port = 443,
            sshUsername = "user",
            sshPassword = "pw",
            tlsEnabled = false
        )
        val factory = ProtectedSocketFactory(
            config = cfg,
            protectSocket = { true },
            isLocked = false,
            resolveAddresses = { throw UnknownHostException("missing.example.invalid") }
        )
        try {
            factory.createSocket("missing.example.invalid", 443)
            fail("Expected UnknownHostException")
        } catch (e: UnknownHostException) {
            assertTrue(e.message!!.contains("Cannot resolve host 'missing.example.invalid'"))
            assertTrue(e.message!!.contains("other VPN apps"))
        }
    }

    @Test
    fun protectedSocketFactoryFallsBackFromUnreachableIpToWorkingIpv4() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val closedTemp = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val port = server.localPort
        closedTemp.close()
        val executor = Executors.newSingleThreadExecutor()
        val accepted = executor.submit<Boolean> {
            server.accept().use { true }
        }
        try {
            val cfg = SshProfileConfig(
                type = ProtocolType.SSH_TCP.wireType,
                connectionMode = ConnectionMode.SSH.wireType,
                connectionMethod = SshConnectionMethod.DIRECT.wireType,
                host = "dualstack.example.org",
                port = port,
                sshUsername = "u",
                sshPassword = "p",
                tlsEnabled = false,
                connectTimeoutSeconds = 5
            )
            val unreachableV6 = InetAddress.getByAddress("dualstack.example.org", ByteArray(16).apply { this[15] = 1 })
            val workingV4 = InetAddress.getByAddress("dualstack.example.org", byteArrayOf(127, 0, 0, 1))
            val factory = ProtectedSocketFactory(
                config = cfg,
                protectSocket = { true },
                isLocked = false,
                resolveAddresses = { arrayOf(unreachableV6, workingV4) }
            )
            factory.createSocket("dualstack.example.org", port).use { sock ->
                assertTrue(sock.isConnected)
            }
            assertTrue(accepted.get())
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun socks5DomainSocketFactorySendsAtypDomain() {
        val executor = Executors.newSingleThreadExecutor()
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val port = server.localPort
        var receivedAtyp = -1
        var receivedHost = ""
        var receivedPort = -1

        val future = executor.submit {
            server.accept().use { client ->
                val inp = client.getInputStream()
                val out = client.getOutputStream()
                val greeting = readExact(inp, 3)
                assertEquals(0x05, greeting[0].toInt() and 0xFF)
                out.write(byteArrayOf(0x05, 0x00))
                out.flush()

                val hdr = readExact(inp, 5)
                receivedAtyp = hdr[3].toInt() and 0xFF
                val hostLen = hdr[4].toInt() and 0xFF
                receivedHost = String(readExact(inp, hostLen), StandardCharsets.US_ASCII)
                val portBytes = readExact(inp, 2)
                receivedPort = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)

                out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                out.flush()
            }
        }

        try {
            val sf = Socks5DomainSocketFactory(port)
            val sock = sf.createSocket()
            sock.connect(InetSocketAddress(InetAddress.getByAddress("connectivitycheck.gstatic.com", byteArrayOf(127, 0, 0, 1)), 443), 2_000)
            sock.close()
            future.get()
            assertEquals(0x03, receivedAtyp)
            assertEquals("connectivitycheck.gstatic.com", receivedHost)
            assertEquals(443, receivedPort)
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun validatorSanitizesSchemesPortsAndWsPathPrefix() {
        val cfg = SshProfileConfig(
            type = ProtocolType.SSH_TLS.wireType,
            connectionMode = ConnectionMode.EDGE_SSH.wireType,
            connectionMethod = SshConnectionMethod.WEBSOCKET_TLS.wireType,
            host = "HTTPS://edge.example.com/",
            port = 443,
            sshUsername = "user",
            sshPassword = "pw",
            tlsEnabled = true,
            tlsServerName = "https://sni.example.com:443/path",
            wsPath = "ssh-ws"
        )
        val res = ProfileValidator.validate(cfg)
        assertTrue(res is ValidationResult.Valid)
        val clean = (res as ValidationResult.Valid).value
        assertEquals("edge.example.com", clean.host)
        assertEquals("sni.example.com", clean.tlsServerName)
        assertEquals("/ssh-ws", clean.wsPath)
    }

    @Test
    fun lockPolicyPreservesEdgeFakeSniAndFakeTtl() {
        val orig = SshProfileConfig(
            host = "a.example.com",
            port = 443,
            sshUsername = "u",
            sshPassword = "p",
            edgeFakeSni = "fake.example.com",
            edgeFakeTtl = 16
        )
        val edited = orig.copy(edgeFakeSni = "changed.example.com", edgeFakeTtl = 64)
        val preserved = ConfigLockField.preserveLockedFields(
            original = orig,
            edited = edited,
            isLocked = true,
            lockedFields = listOf(ConfigLockField.PAYLOAD_SNI_HOST.wireKey, ConfigLockField.TLS_SECURITY.wireKey)
        )
        assertEquals("fake.example.com", preserved.edgeFakeSni)
        assertEquals(16, preserved.edgeFakeTtl)
    }

    @Test
    fun shareLinkParserPreservesLiteralPlusInRemarksAndPassword() {
        val res = ShareLinkParser.parse("trojan://pw+123@example.com:443?security=tls&sni=example.com#SG+VIP")
        assertTrue(res is ShareLinkResult.Success)
        val parsed = (res as ShareLinkResult.Success).value
        assertEquals("pw+123", parsed.config.userId)
        assertEquals("SG+VIP", parsed.remarks)
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var pos = 0
        while (pos < count) {
            val n = input.read(buf, pos, count - pos)
            if (n == -1) throw IllegalStateException("Unexpected EOF")
            pos += n
        }
        return buf
    }
}
