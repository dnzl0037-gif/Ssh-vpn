package com.example.tunnel

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom

/**
 * Pure-Kotlin RFC 1035 UDP A-record DNS fallback resolver used ONLY when OS/network
 * DNS (`Network.getAllByName` and `InetAddress.getAllByName`) fails — e.g. when a carrier
 * or broken Private DNS returns UnknownHostException instantaneously on startup.
 */
object DnsFallbackResolver {
    private val DEFAULT_SERVERS = listOf("1.1.1.1", "8.8.8.8")
    private val rng = SecureRandom()

    fun resolveIpv4(
        hostname: String,
        servers: List<String> = DEFAULT_SERVERS,
        timeoutMs: Int = 1_500,
        configureSocket: (DatagramSocket) -> Boolean = { true }
    ): List<InetAddress> {
        val cleanHost = hostname.trim().trimEnd('.')
        if (cleanHost.isEmpty() || cleanHost.length > 253) return emptyList()
        val txId = rng.nextInt(0x10000)
        val query = buildAQuery(cleanHost, txId) ?: return emptyList()

        for (serverIp in servers) {
            val socket = try {
                DatagramSocket().apply { soTimeout = timeoutMs }
            } catch (_: Exception) {
                continue
            }
            socket.use { sock ->
                if (!runCatching { configureSocket(sock) }.getOrDefault(false)) {
                    return@use
                }
                val serverAddr = runCatching { InetAddress.getByName(serverIp) }.getOrNull() ?: return@use
                runCatching {
                    sock.send(DatagramPacket(query, query.size, serverAddr, 53))
                    val buf = ByteArray(1500)
                    val reply = DatagramPacket(buf, buf.size)
                    sock.receive(reply)
                    val ips = parseAResponse(buf, reply.length, txId, cleanHost)
                    if (ips.isNotEmpty()) return ips
                }
            }
        }
        return emptyList()
    }

    internal fun buildAQuery(hostname: String, txId: Int): ByteArray? {
        val labels = hostname.split('.')
        if (labels.isEmpty() || labels.any { it.isEmpty() || it.length > 63 }) return null
        val out = ByteArrayOutputStream(64)
        // Header (12 bytes): ID, Flags (RD=1), QDCOUNT=1, AN/NS/AR=0
        out.write((txId ushr 8) and 0xFF)
        out.write(txId and 0xFF)
        out.write(0x01)
        out.write(0x00)
        out.write(0x00)
        out.write(0x01)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)

        for (label in labels) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            if (bytes.size > 63) return null
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0x00) // Root label
        out.write(0x00); out.write(0x01) // QTYPE = A
        out.write(0x00); out.write(0x01) // QCLASS = IN
        return out.toByteArray()
    }

    internal fun parseAResponse(
        data: ByteArray,
        length: Int,
        expectedTxId: Int,
        originalHostname: String
    ): List<InetAddress> {
        if (length < 12) return emptyList()
        val rxId = readU16(data, 0)
        if (rxId != (expectedTxId and 0xFFFF)) return emptyList()
        val flags = readU16(data, 2)
        val isResponse = (flags and 0x8000) != 0
        val rcode = flags and 0x000F
        if (!isResponse || rcode != 0) return emptyList()

        val qdCount = readU16(data, 4)
        val anCount = readU16(data, 6)
        var offset = 12

        repeat(qdCount) {
            offset = skipName(data, length, offset) ?: return emptyList()
            offset += 4
            if (offset > length) return emptyList()
        }

        val results = mutableListOf<InetAddress>()
        repeat(anCount) {
            offset = skipName(data, length, offset) ?: return results
            if (offset + 10 > length) return results
            val type = readU16(data, offset)
            val clazz = readU16(data, offset + 2)
            val rdLength = readU16(data, offset + 8)
            offset += 10
            if (offset + rdLength > length) return results
            if (type == 1 && clazz == 1 && rdLength == 4) {
                val ipBytes = data.copyOfRange(offset, offset + 4)
                runCatching { InetAddress.getByAddress(originalHostname, ipBytes) }
                    .getOrNull()
                    ?.let { results += it }
            }
            offset += rdLength
        }
        return results
    }

    private fun skipName(data: ByteArray, length: Int, start: Int): Int? {
        var idx = start
        var steps = 0
        while (idx < length && steps < 64) {
            val len = data[idx].toInt() and 0xFF
            if (len == 0) return idx + 1
            if ((len and 0xC0) == 0xC0) {
                return if (idx + 2 <= length) idx + 2 else null
            }
            if ((len and 0xC0) != 0) return null
            idx += 1 + len
            steps++
        }
        return null
    }

    private fun readU16(data: ByteArray, off: Int): Int =
        ((data[off].toInt() and 0xFF) shl 8) or (data[off + 1].toInt() and 0xFF)
}
