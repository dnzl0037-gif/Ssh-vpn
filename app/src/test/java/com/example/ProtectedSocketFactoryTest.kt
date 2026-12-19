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
    fun edgeSshKeepsTlsSniAndHttpHostIndependent() {
        val config = SshProfileConfig(
            host = "aedrjournal.org",
            port = 443,
            tlsEnabled = true,
            tlsServerName = "aedrjournal.org",
            wsHostHeader = "scdn.onessh.net",
            wsPath = "/edge",
            separateSniHost = true,
            connectionMode = ConnectionMode.EDGE_SSH.wireType,
            connectionMethod = SshConnectionMethod.WEBSOCKET_TLS.wireType,
            sshUsername = "test",
            sshPassword = "pw"
        )

        val (httpHost, embeddedPath) =
            ProtectedSocketFactory.resolveWsHostAndPath(config, config.host)
        val tlsSni =
            ProtectedSocketFactory.resolveSniHost(config, config.host, httpHost)
        val paths = ProtectedSocketFactory.resolveCandidateWsPaths(config, embeddedPath)

        assertEquals("scdn.onessh.net", httpHost)
        assertEquals("aedrjournal.org", tlsSni)
        assertEquals(listOf("/edge"), paths)
    }

    @Test
    fun edgeSshHonorsExplicitHostAndSniEvenWhenBypassSwitchIsOff() {
        val config = SshProfileConfig(
            host = "aedrjournal.org",
            port = 443,
            tlsEnabled = true,
            tlsServerName = "aedrjournal.org",
            wsHostHeader = "scdn.onessh.net",
            separateSniHost = false,
            connectionMode = ConnectionMode.EDGE_SSH.wireType,
            connectionMethod = SshConnectionMethod.WEBSOCKET_TLS.wireType,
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

}
