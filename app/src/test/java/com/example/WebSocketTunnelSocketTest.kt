package com.example

import com.example.tunnel.WebSocketTunnelSocket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
                val key = lines.first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                    .substringAfter(":").trim()
                val accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1")
                        .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.US_ASCII))
                )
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
