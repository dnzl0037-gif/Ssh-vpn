package com.example

import com.example.config.ConnectionMode
import com.example.config.ProtocolType
import com.example.config.SshConnectionMethod
import com.example.config.SshProfileConfig
import com.example.tunnel.ProtectedSocketFactory
import com.example.tunnel.WebSocketRejectedException
import com.example.tunnel.WebSocketTunnelSocket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Executors

class WebSocketTunnelSocketTest {

    @Test
    fun upgradesAndEchoesMaskedBinaryFrames() {
        val executor = Executors.newSingleThreadExecutor()
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val port = server.localPort
        var receivedHostHeader = ""
        var receivedPath = ""

        val serverFuture = executor.submit {
            server.accept().use { client ->
                val input = client.getInputStream()
                val headerText = readHeaders(input)
                val lines = headerText.split("\r\n")
                receivedPath = lines.first().split(" ")[1]
                receivedHostHeader = lines.first { it.startsWith("Host:", ignoreCase = true) }
                    .substringAfter(":").trim()
                val userAgent = lines.firstOrNull { it.startsWith("User-Agent:", ignoreCase = true) }
                    ?.substringAfter(":")?.trim().orEmpty()
                assertTrue(userAgent.isNotEmpty())
                val key = lines.first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                    .substringAfter(":").trim()
                val accept = computeAccept(key)
                val resp = "HTTP/1.1 101 Switching Protocols\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: $accept\r\n\r\n"
                val out = client.getOutputStream()
                out.write(resp.toByteArray(StandardCharsets.US_ASCII))
                out.flush()

                // Read one masked binary frame from client and echo unmasked back
                val h0 = input.read()
                val h1 = input.read()
                assertTrue((h1 and 0x80) != 0) // Client frames MUST be masked per RFC 6455
                val len = h1 and 0x7F
                val mask = ByteArray(4).also { readFully(input, it) }
                val payload = ByteArray(len).also { readFully(input, it) }
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
                out.write(byteArrayOf(h0.toByte(), len.toByte()))
                out.write(payload)
                out.flush()
            }
        }

        try {
            val raw = Socket(InetAddress.getLoopbackAddress(), port)
            val ws = WebSocketTunnelSocket.upgrade(raw, "/ssh-ws", "cdn.example.com")
            val msg = "SSH-2.0-TestClient\r\n".toByteArray(StandardCharsets.US_ASCII)
            ws.getOutputStream().write(msg)
            ws.getOutputStream().flush()

            val reply = ByteArray(msg.size)
            readFully(ws.getInputStream(), reply)
            ws.close()
            serverFuture.get()

            assertEquals("/ssh-ws", receivedPath)
            assertEquals("cdn.example.com", receivedHostHeader)
            assertArrayEquals(msg, reply)
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun throwsTypedNotFoundExceptionWithHostAndPath() {
        val executor = Executors.newSingleThreadExecutor()
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val port = server.localPort
        val serverFuture = executor.submit {
            server.accept().use { client ->
                readHeaders(client.getInputStream())
                client.getOutputStream().write(
                    "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n"
                        .toByteArray(StandardCharsets.US_ASCII)
                )
                client.getOutputStream().flush()
            }
        }

        try {
            Socket(InetAddress.getLoopbackAddress(), port).use { raw ->
                try {
                    WebSocketTunnelSocket.upgrade(raw, "/", "edge.example.com")
                    fail("Expected WebSocketRejectedException")
                } catch (e: WebSocketRejectedException) {
                    assertTrue(e.isNotFound)
                    assertEquals("/", e.path)
                    assertEquals("edge.example.com", e.hostHeader)
                    assertTrue(e.message!!.contains("edge.example.com"))
                    assertTrue(e.message!!.contains("path=/"))
                }
            }
            serverFuture.get()
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun detectsRawSshBannerOnWebSocketUpgrade() {
        val executor = Executors.newSingleThreadExecutor()
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val port = server.localPort
        val serverFuture = executor.submit {
            server.accept().use { client ->
                client.getOutputStream().write(
                    "SSH-2.0-OpenSSH_9.6\r\n".toByteArray(StandardCharsets.US_ASCII)
                )
                client.getOutputStream().flush()
            }
        }

        try {
            Socket(InetAddress.getLoopbackAddress(), port).use { raw ->
                try {
                    WebSocketTunnelSocket.upgrade(raw, "/", "edge.example.com")
                    fail("Expected WebSocketRejectedException")
                } catch (e: WebSocketRejectedException) {
                    assertFalse(e.isNotFound)
                    assertTrue(e.message!!.contains("raw SSH banner"))
                }
            }
            serverFuture.get()
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun edgeSshFallsBackFromRoot404ToWsPath() {
        val executor = Executors.newSingleThreadExecutor()
        val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val port = server.localPort
        val requestedPaths = mutableListOf<String>()
        val requestedHosts = mutableListOf<String>()

        val serverFuture = executor.submit {
            // Connection 1: / -> 404
            server.accept().use { client ->
                val headerText = readHeaders(client.getInputStream())
                val lines = headerText.split("\r\n")
                requestedPaths += lines.first().split(" ")[1]
                requestedHosts += lines.first { it.startsWith("Host:", ignoreCase = true) }
                    .substringAfter(":").trim()
                client.getOutputStream().write(
                    "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n"
                        .toByteArray(StandardCharsets.US_ASCII)
                )
                client.getOutputStream().flush()
            }
            // Connection 2: /ws -> 101
            server.accept().use { client ->
                val headerText = readHeaders(client.getInputStream())
                val lines = headerText.split("\r\n")
                requestedPaths += lines.first().split(" ")[1]
                requestedHosts += lines.first { it.startsWith("Host:", ignoreCase = true) }
                    .substringAfter(":").trim()
                val key = lines.first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                    .substringAfter(":").trim()
                val resp = "HTTP/1.1 101 Switching Protocols\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: ${computeAccept(key)}\r\n\r\n"
                client.getOutputStream().write(resp.toByteArray(StandardCharsets.US_ASCII))
                client.getOutputStream().flush()
            }
        }

        try {
            val config = SshProfileConfig(
                type = ProtocolType.SSH_TCP.wireType,
                connectionMode = ConnectionMode.EDGE_SSH.wireType,
                connectionMethod = SshConnectionMethod.WEBSOCKET.wireType,
                host = "127.0.0.1",
                port = port,
                sshUsername = "user",
                sshPassword = "pw",
                tlsEnabled = false,
                wsPath = "/",
                wsHostHeader = "edge.example.com"
            )
            val factory = ProtectedSocketFactory(
                config = config,
                protectSocket = { true },
                isLocked = false
            )
            val socket = factory.createSocket("127.0.0.1", port)
            socket.close()
            serverFuture.get()

            assertEquals(listOf("/", "/ws"), requestedPaths)
            assertEquals(listOf("edge.example.com", "edge.example.com"), requestedHosts)
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun normalizesEdgeHostAndSniAlignment() {
        // Bug host IP + SNI filled, Host blank -> Host falls back to SNI even with Bypass on
        val ipWithSni = SshProfileConfig(
            type = ProtocolType.SSH_TLS.wireType,
            connectionMode = ConnectionMode.EDGE_SSH.wireType,
            connectionMethod = SshConnectionMethod.WEBSOCKET_TLS.wireType,
            host = "104.21.1.2",
            port = 443,
            tlsEnabled = true,
            tlsServerName = "HTTPS://vpn.example.com/",
            wsHostHeader = null,
            separateSniHost = true
        )
        val (resolvedHost, embeddedPath) = ProtectedSocketFactory.resolveWsHostAndPath(ipWithSni, "104.21.1.2")
        assertEquals("vpn.example.com", resolvedHost)
        assertEquals(null, embeddedPath)

        // Scheme + embedded path in Host field extracted cleanly
        val withPathInHost = ipWithSni.copy(
            wsHostHeader = "https://cdn.example.com/custom-ws",
            tlsServerName = null,
            separateSniHost = false
        )
        val (host2, path2) = ProtectedSocketFactory.resolveWsHostAndPath(withPathInHost, "104.21.1.2")
        assertEquals("cdn.example.com", host2)
        assertEquals("/custom-ws", path2)
        assertEquals("cdn.example.com", ProtectedSocketFactory.resolveSniHost(withPathInHost, "104.21.1.2", host2))
        assertEquals(
            listOf("/custom-ws", "/", "/ws", "/ssh", "/ssh-ws", "/wss", "/sshws", "/edge", "/websocket"),
            ProtectedSocketFactory.resolveCandidateWsPaths(withPathInHost, path2)
        )

        // Bypass ON preserves separation when SNI is blank
        val bypassOn = withPathInHost.copy(separateSniHost = true)
        assertEquals("104.21.1.2", ProtectedSocketFactory.resolveSniHost(bypassOn, "104.21.1.2", host2))
    }

    @Test
    fun edgeSshStopsRetryingWhenWafBlocksWebSocketUpgrade() {
        val executor = Executors.newSingleThreadExecutor()
        val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val port = server.localPort
        val hitCount = java.util.concurrent.atomic.AtomicInteger(0)

        val serverFuture = executor.submit {
            server.accept().use { client ->
                hitCount.incrementAndGet()
                readHeaders(client.getInputStream())
                val body = "<html><head><title>WebSite Firewall - Not Configured</title></head></html>"
                val resp = "HTTP/1.1 404 Not Found\r\n" +
                    "Server: ExampleEdge/1.0\r\n" +
                    "Content-Length: ${body.length}\r\n\r\n" +
                    body
                client.getOutputStream().write(resp.toByteArray(StandardCharsets.US_ASCII))
                client.getOutputStream().flush()
            }
        }

        try {
            val config = SshProfileConfig(
                type = ProtocolType.SSH_TCP.wireType,
                connectionMode = ConnectionMode.EDGE_SSH.wireType,
                connectionMethod = SshConnectionMethod.WEBSOCKET.wireType,
                host = "127.0.0.1",
                port = port,
                sshUsername = "user",
                sshPassword = "pw",
                tlsEnabled = false,
                wsPath = "/",
                wsHostHeader = "edge.example.com"
            )
            val factory = ProtectedSocketFactory(
                config = config,
                protectSocket = { true },
                isLocked = false
            )
            try {
                factory.createSocket("127.0.0.1", port)
                fail("Expected WebSocketRejectedException")
            } catch (e: WebSocketRejectedException) {
                assertTrue(e.isWafUpgradeBlock)
                assertEquals("ExampleEdge/1.0", e.serverHeader)
                assertTrue(e.message!!.contains("ExampleEdge/1.0"))
                assertTrue(e.message!!.contains("blocks WebSocket upgrades"))
            }
            serverFuture.get()
            assertEquals("Must fail fast on WAF block instead of trying 8 paths", 1, hitCount.get())
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }

    private fun computeAccept(key: String): String =
        Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1")
                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.US_ASCII))
        )

    private fun readHeaders(input: InputStream): String {
        val baos = ByteArrayOutputStream()
        var p3 = 0; var p2 = 0; var p1 = 0
        while (true) {
            val b = input.read()
            if (b == -1) break
            baos.write(b)
            if (p3 == '\r'.code && p2 == '\n'.code && p1 == '\r'.code && b == '\n'.code) break
            p3 = p2; p2 = p1; p1 = b
        }
        return baos.toString(StandardCharsets.US_ASCII.name())
    }

    private fun readFully(input: InputStream, buf: ByteArray) {
        var pos = 0
        while (pos < buf.size) {
            val n = input.read(buf, pos, buf.size - pos)
            if (n == -1) throw IllegalStateException("Unexpected EOF")
            pos += n
        }
    }
}
