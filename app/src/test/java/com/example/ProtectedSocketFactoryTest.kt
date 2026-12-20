package com.example

import com.example.config.ConnectionMode
import com.example.config.SshConnectionMethod
import com.example.config.SshProfileConfig
import com.example.tunnel.ProtectedSocketFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean

class ProtectedSocketFactoryTest {

    @Test
    fun allocatesAndBindsSocketFdBeforeCallingProtect() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val wasBoundWhenProtected = AtomicBoolean(false)
        val wasConnectedWhenProtected = AtomicBoolean(true)
        var localPortWhenProtected = -1

        try {
            val factory = ProtectedSocketFactory(
                config = SshProfileConfig(
                    host = "127.0.0.1",
                    port = server.localPort,
                    sshUsername = "test",
                    sshPassword = "pw",
                    connectTimeoutSeconds = 5
                ),
                protectSocket = { socket ->
                    wasBoundWhenProtected.set(socket.isBound)
                    wasConnectedWhenProtected.set(socket.isConnected)
                    localPortWhenProtected = socket.localPort
                    true
                },
                isLocked = false
            )

            val socket = factory.createSocket("127.0.0.1", server.localPort)
            socket.close()

            assertTrue("Socket must be bound (native FD allocated) before protect()", wasBoundWhenProtected.get())
            assertTrue("Bound ephemeral port must be > 0", localPortWhenProtected > 0)
            assertFalse("Socket must NOT be connected yet when protect() is called", wasConnectedWhenProtected.get())
        } finally {
            server.close()
        }
    }
    @Test
    fun edgeSshUsesWebSocketUpgradeWithSeparateHostHeader() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val received = java.util.concurrent.atomic.AtomicReference<List<String>>(emptyList())
        val serverThread = Thread {
            server.accept().use { accepted ->
                val reader = java.io.BufferedReader(
                    java.io.InputStreamReader(accepted.getInputStream(), Charsets.US_ASCII)
                )
                val lines = mutableListOf<String>()
                var wsKey = ""
                while (true) {
                    val line = reader.readLine() ?: break
                    lines += line
                    if (line.startsWith("Sec-WebSocket-Key:", ignoreCase = true)) {
                        wsKey = line.substringAfter(":").trim()
                    }
                    if (line.isEmpty()) break
                }
                received.set(lines)
                val accept = computeWsAccept(wsKey)
                accepted.getOutputStream().apply {
                    write(
                        (
                            "HTTP/1.1 101 Switching Protocols\r\n" +
                                "Upgrade: websocket\r\n" +
                                "Connection: Upgrade\r\n" +
                                "Sec-WebSocket-Accept: $accept\r\n\r\n"
                            ).toByteArray(Charsets.US_ASCII)
                    )
                    flush()
                }
            }
        }
        serverThread.start()

        try {
            val factory = ProtectedSocketFactory(
                config = SshProfileConfig(
                    host = "127.0.0.1",
                    port = server.localPort,
                    tlsEnabled = false,
                    wsHostHeader = "cdn.example.com",
                    connectionMode = ConnectionMode.EDGE_SSH.wireType,
                    connectionMethod = SshConnectionMethod.HTTP_PROXY.wireType,
                    proxyHost = "",
                    proxyPort = 80,
                    sshUsername = "test",
                    sshPassword = "pw"
                ),
                protectSocket = { true },
                isLocked = false
            )

            factory.createSocket("127.0.0.1", server.localPort).close()
            serverThread.join(3000)

            val request = received.get()
            assertEquals("GET / HTTP/1.1", request.firstOrNull())
            assertTrue(request.any { it.equals("Host: cdn.example.com", ignoreCase = true) })
            assertTrue(request.any { it.equals("Upgrade: websocket", ignoreCase = true) })
        } finally {
            server.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun edgeSshKeepsTlsSniAndHttpHostIndependent() {
        val config = SshProfileConfig(
            host = "edge.example.com",
            port = 443,
            tlsEnabled = true,
            tlsServerName = "sni.example.com",
            wsHostHeader = "cdn.example.com",
            separateSniHost = true,
            connectionMode = ConnectionMode.EDGE_SSH.wireType,
            connectionMethod = SshConnectionMethod.WEBSOCKET_TLS.wireType,
            sshUsername = "test",
            sshPassword = "pw"
        )

        val (httpHost, _) =
            ProtectedSocketFactory.resolveWsHostAndPath(config, config.host)
        val tlsSni =
            ProtectedSocketFactory.resolveSniHost(config, config.host, httpHost)

        assertEquals("cdn.example.com", httpHost)
        assertEquals("sni.example.com", tlsSni)
    }

    @Test
    fun edgeSshDoesNotUseProxyPortWhenProxyHostIsBlank() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val receivedRequest = AtomicBoolean(false)
        val serverThread = Thread {
            server.accept().use { accepted ->
                val reader = java.io.BufferedReader(
                    java.io.InputStreamReader(accepted.getInputStream(), Charsets.US_ASCII)
                )
                var firstLine: String? = null
                var wsKey = ""
                while (true) {
                    val line = reader.readLine() ?: break
                    if (firstLine == null) firstLine = line
                    if (line.startsWith("Sec-WebSocket-Key:", ignoreCase = true)) {
                        wsKey = line.substringAfter(":").trim()
                    }
                    if (line.isEmpty()) break
                }
                receivedRequest.set(firstLine == "GET / HTTP/1.1")
                val accept = computeWsAccept(wsKey)
                accepted.getOutputStream().apply {
                    write(
                        (
                            "HTTP/1.1 101 Switching Protocols\r\n" +
                                "Upgrade: websocket\r\n" +
                                "Connection: Upgrade\r\n" +
                                "Sec-WebSocket-Accept: $accept\r\n\r\n"
                            ).toByteArray(Charsets.US_ASCII)
                    )
                    flush()
                }
            }
        }
        serverThread.start()

        try {
            val factory = ProtectedSocketFactory(
                config = SshProfileConfig(
                    host = "127.0.0.1",
                    port = server.localPort,
                    tlsEnabled = false,
                    connectionMode = ConnectionMode.EDGE_SSH.wireType,
                    connectionMethod = SshConnectionMethod.WEBSOCKET.wireType,
                    proxyHost = "",
                    proxyPort = 80,
                    sshUsername = "test",
                    sshPassword = "pw"
                ),
                protectSocket = { true },
                isLocked = false
            )

            factory.createSocket("127.0.0.1", server.localPort).close()
            serverThread.join(3000)
            assertTrue("Blank proxy host must fall back to the Edge server port", receivedRequest.get())
        } finally {
            server.close()
            serverThread.join(1000)
        }
    }

    private fun computeWsAccept(key: String): String =
        java.util.Base64.getEncoder().encodeToString(
            java.security.MessageDigest.getInstance("SHA-1")
                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
        )
}
