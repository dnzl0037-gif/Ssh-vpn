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
    fun edgeSshLegacyWebSocketSettingIsForcedToHttpConnectWithoutUpgrade() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val received = java.util.concurrent.atomic.AtomicReference<List<String>>(emptyList())
        val serverThread = Thread {
            server.accept().use { accepted ->
                val reader = java.io.BufferedReader(
                    java.io.InputStreamReader(accepted.getInputStream(), Charsets.US_ASCII)
                )
                val lines = mutableListOf<String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    lines += line
                    if (line.isEmpty()) break
                }
                received.set(lines)
                accepted.getOutputStream().apply {
                    write("HTTP/1.1 200 Connection established\\r\\n\\r\\n".toByteArray(Charsets.US_ASCII))
                    flush()
                }
            }
        }
        serverThread.start()

        try {
            val factory = ProtectedSocketFactory(
                config = SshProfileConfig(
                    host = "aedrjournal.org",
                    port = 443,
                    tlsEnabled = false,
                    wsHostHeader = "scdn.onessh.net",
                    connectionMode = ConnectionMode.EDGE_SSH.wireType,
                    connectionMethod = SshConnectionMethod.WEBSOCKET.wireType,
                    proxyHost = "127.0.0.1",
                    proxyPort = server.localPort,
                    sshUsername = "test",
                    sshPassword = "pw"
                ),
                protectSocket = { true },
                isLocked = false
            )

            factory.createSocket("aedrjournal.org", 443).close()
            serverThread.join(3000)

            val request = received.get()
            assertTrue(request.firstOrNull() == "CONNECT aedrjournal.org:443 HTTP/1.1")
            assertTrue(request.any { it == "Host: scdn.onessh.net" })
            assertFalse(request.any { it.startsWith("Upgrade:", ignoreCase = true) })
            assertFalse(request.any { it.contains("websocket", ignoreCase = true) })
        } finally {
            server.close()
            serverThread.join(1000)
        }
    }

    @Test
    fun edgeSshKeepsTlsSniAndHttpHostIndependent() {
        val config = SshProfileConfig(
            host = "aedrjournal.org",
            port = 443,
            tlsEnabled = true,
            tlsServerName = "aedrjournal.org",
            wsHostHeader = "scdn.onessh.net",
            separateSniHost = true,
            connectionMode = ConnectionMode.EDGE_SSH.wireType,
            connectionMethod = SshConnectionMethod.TLS_PROXY.wireType,
            sshUsername = "test",
            sshPassword = "pw"
        )

        val (httpHost, _) =
            ProtectedSocketFactory.resolveWsHostAndPath(config, config.host)
        val tlsSni =
            ProtectedSocketFactory.resolveSniHost(config, config.host, httpHost)

        assertEquals("scdn.onessh.net", httpHost)
        assertEquals("aedrjournal.org", tlsSni)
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
                while (true) {
                    val line = reader.readLine() ?: break
                    if (firstLine == null) firstLine = line
                    if (line.isEmpty()) break
                }
                receivedRequest.set(firstLine == "CONNECT 127.0.0.1:${server.localPort} HTTP/1.1")
                accepted.getOutputStream().apply {
                    write("HTTP/1.1 200 Connection established\\r\\n\\r\\n".toByteArray(Charsets.US_ASCII))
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

}
