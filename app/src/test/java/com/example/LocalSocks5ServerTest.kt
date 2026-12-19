package com.example

import com.example.tunnel.LocalSocks5Server
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

class LocalSocks5ServerTest {
    @Test
    fun connectForwardsDomainAndCountsBytes() {
        val dl = AtomicLong(0)
        val ul = AtomicLong(0)
        val capturedDest = StringBuilder()
        val capturedUpload = ByteArrayOutputStream()
        val mockReply = "HELLO_TUNNEL".toByteArray(Charsets.US_ASCII)

        val server = LocalSocks5Server(
            openUpstreamChannel = { host, port ->
                capturedDest.append("$host:$port")
                ByteArrayInputStream(mockReply) to capturedUpload
            },
            onBytesDownloaded = { dl.addAndGet(it) },
            onBytesUploaded = { ul.addAndGet(it) }
        )

        val port = server.start()
        try {
            Socket("127.0.0.1", port).use { client ->
                val out = client.getOutputStream()
                val inp = DataInputStream(client.getInputStream())

                // Greeting: SOCKS5, 1 method, NO_AUTH
                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()
                assertEquals(0x05, inp.readUnsignedByte())
                assertEquals(0x00, inp.readUnsignedByte())

                // CONNECT domain "example.com:443"
                val domain = "example.com".toByteArray(Charsets.US_ASCII)
                out.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, domain.size.toByte()))
                out.write(domain)
                out.write(byteArrayOf(0x01, 0xBB.toByte()))
                out.flush()

                assertEquals(0x05, inp.readUnsignedByte())
                assertEquals(0x00, inp.readUnsignedByte()) // SUCCEEDED
                inp.readFully(ByteArray(8)) // RSV + ATYP + BND.ADDR + BND.PORT

                val reqBytes = "PING".toByteArray(Charsets.US_ASCII)
                out.write(reqBytes)
                out.flush()

                val respBuf = ByteArray(mockReply.size)
                inp.readFully(respBuf)
                assertArrayEquals(mockReply, respBuf)
                assertEquals("example.com:443", capturedDest.toString())
                val deadlineMs = System.currentTimeMillis() + 2_000L
                while (dl.get() < mockReply.size.toLong() && System.currentTimeMillis() < deadlineMs) {
                    Thread.sleep(10)
                }
                assertTrue(
                    "Expected downloaded bytes >= ${mockReply.size}, got ${dl.get()}",
                    dl.get() >= mockReply.size.toLong()
                )
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun udpAssociateReturnsCommandNotSupported() {
        val server = LocalSocks5Server(
            openUpstreamChannel = { _, _ -> null },
            onBytesDownloaded = {},
            onBytesUploaded = {}
        )
        val port = server.start()
        try {
            Socket("127.0.0.1", port).use { client ->
                val out = client.getOutputStream()
                val inp = DataInputStream(client.getInputStream())

                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()
                assertEquals(0x05, inp.readUnsignedByte())
                assertEquals(0x00, inp.readUnsignedByte())

                // UDP ASSOCIATE (CMD=0x03)
                out.write(byteArrayOf(0x05, 0x03, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                out.flush()

                assertEquals(0x05, inp.readUnsignedByte())
                assertEquals(LocalSocks5Server.REP_COMMAND_NOT_SUPPORTED, inp.readUnsignedByte())
            }
        } finally {
            server.close()
        }
    }
}
