package com.example

import com.example.config.SshProfileConfig
import com.example.tunnel.ProtectedSocketFactory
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
}
