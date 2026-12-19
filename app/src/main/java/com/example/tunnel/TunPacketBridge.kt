package com.example.tunnel

import com.example.logging.AppLogger
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Pure-Kotlin user-space IPv4 TUN packet bridge for SSH TCP tunneling:
 * - Intercepts IPv4 TCP streams and bridges them over SSH direct-tcpip channels.
 * - Intercepts IPv4 DNS (UDP port 53) and relays queries as RFC 1035 DNS-over-TCP
 *   through the SSH tunnel to [remoteDnsHost]:53 (preventing local DNS leaks).
 * - Drops non-DNS UDP packets explicitly and invokes [onUdpDropped] for honest stats.
 * - Drops IPv6 packets captured by the blackhole route (`::/0`) to prevent leaks.
 */
class TunPacketBridge(
    private val tunFd: FileDescriptor,
    private val remoteDnsHost: String,
    private val openUpstreamChannel: (destHost: String, destPort: Int) -> Pair<InputStream, OutputStream>?,
    private val onBytesDownloaded: (Long) -> Unit,
    private val onBytesUploaded: (Long) -> Unit,
    private val onUdpDropped: () -> Unit,
    private val maxActiveFlows: Int = 64,
    private val mtu: Int = 1400
) : Closeable {

    private data class FlowKey(
        val srcIp: Int,
        val srcPort: Int,
        val dstIp: Int,
        val dstPort: Int
    )

    private class TcpFlow(
        val key: FlowKey,
        @Volatile var clientNextSeq: Long,
        @Volatile var serverNextSeq: Long,
        val remoteIn: InputStream,
        val remoteOut: OutputStream,
        val closed: AtomicBoolean = AtomicBoolean(false),
        @Volatile var clientFinSent: Boolean = false
    ) {
        fun closeQuietly() {
            if (closed.compareAndSet(false, true)) {
                runCatching { remoteIn.close() }
                runCatching { remoteOut.close() }
            }
        }
    }

    private val running = AtomicBoolean(false)
    private val writeLock = Any()
    private val flows = ConcurrentHashMap<FlowKey, TcpFlow>()
    private val executor = Executors.newCachedThreadPool()
    private val inputStream = FileInputStream(tunFd)
    private val outputStream = FileOutputStream(tunFd)
    private val ipIdCounter = AtomicLong(1L)

    fun start() {
        check(running.compareAndSet(false, true)) { "TUN bridge already started." }
        executor.submit { readLoop() }
        AppLogger.info("TUN", "IPv4 TCP + DNS-over-TCP packet bridge started (MTU $mtu).")
    }

    private fun readLoop() {
        val packet = ByteArray(mtu.coerceAtLeast(1500) + 64)
        while (running.get()) {
            val length = try {
                inputStream.read(packet)
            } catch (_: IOException) {
                break
            }
            if (length <= 0) continue

            val version = (packet[0].toInt() ushr 4) and 0x0F
            when (version) {
                6 -> {
                    // Blackhole route captured IPv6 packet; drop explicitly so it cannot leak.
                    onUdpDropped()
                }
                4 -> handleIpv4Packet(packet, length)
            }
        }
    }

    private fun handleIpv4Packet(pkt: ByteArray, len: Int) {
        if (len < 20) return
        val ihl = (pkt[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl) return
        val protocol = pkt[9].toInt() and 0xFF
        val srcIp = readInt(pkt, 12)
        val dstIp = readInt(pkt, 16)

        when (protocol) {
            PROTO_TCP -> handleTcpPacket(pkt, ihl, len, srcIp, dstIp)
            PROTO_UDP -> handleUdpPacket(pkt, ihl, len, srcIp, dstIp)
            else -> Unit // Ignore non-TCP/UDP protocols (e.g., ICMP) silently on TUN
        }
    }

    private fun handleUdpPacket(pkt: ByteArray, ihl: Int, len: Int, srcIp: Int, dstIp: Int) {
        if (len < ihl + 8) return
        val srcPort = readUnsignedShort(pkt, ihl)
        val dstPort = readUnsignedShort(pkt, ihl + 2)
        val udpLen = readUnsignedShort(pkt, ihl + 4)
        val payloadOffset = ihl + 8
        val payloadLen = (udpLen - 8).coerceAtLeast(0).coerceAtMost(len - payloadOffset)

        if (dstPort == 53 && payloadLen >= 12) {
            val query = pkt.copyOfRange(payloadOffset, payloadOffset + payloadLen)
            executor.submit { relayDnsOverTcp(srcIp, srcPort, dstIp, dstPort, query) }
        } else {
            // Non-DNS UDP is unsupported in standard SSH direct-tcpip mode; count & drop explicitly.
            onUdpDropped()
        }
    }

    private fun relayDnsOverTcp(srcIp: Int, srcPort: Int, dstIp: Int, dstPort: Int, query: ByteArray) {
        val upstream = openUpstreamChannel(remoteDnsHost, 53) ?: return
        val (upIn, upOut) = upstream
        try {
            onBytesUploaded(query.size.toLong())
            val dos = DataOutputStream(upOut)
            dos.writeShort(query.size)
            dos.write(query)
            dos.flush()

            val dis = DataInputStream(upIn)
            val respLen = dis.readUnsignedShort()
            if (respLen <= 0 || respLen > 4096) return
            val response = ByteArray(respLen)
            dis.readFully(response)
            onBytesDownloaded(response.size.toLong())

            val replyPacket = buildIpv4UdpPacket(
                srcIp = dstIp,
                dstIp = srcIp,
                srcPort = dstPort,
                dstPort = srcPort,
                payload = response
            )
            writeToTun(replyPacket)
        } catch (_: IOException) {
            // DNS query timed out or channel closed
        } finally {
            runCatching { upIn.close() }
            runCatching { upOut.close() }
        }
    }

    private fun handleTcpPacket(pkt: ByteArray, ihl: Int, len: Int, srcIp: Int, dstIp: Int) {
        if (len < ihl + 20) return
        val srcPort = readUnsignedShort(pkt, ihl)
        val dstPort = readUnsignedShort(pkt, ihl + 2)
        val seq = readUnsignedInt(pkt, ihl + 4)
        val dataOffset = ((pkt[ihl + 12].toInt() ushr 4) and 0x0F) * 4
        if (dataOffset < 20 || len < ihl + dataOffset) return
        val flags = pkt[ihl + 13].toInt() and 0xFF
        val isSyn = (flags and FLAG_SYN) != 0
        val isAck = (flags and FLAG_ACK) != 0
        val isFin = (flags and FLAG_FIN) != 0
        val isRst = (flags and FLAG_RST) != 0

        val payloadOffset = ihl + dataOffset
        val payloadLen = (len - payloadOffset).coerceAtLeast(0)
        val key = FlowKey(srcIp, srcPort, dstIp, dstPort)

        if (isRst) {
            flows.remove(key)?.closeQuietly()
            return
        }

        if (isSyn && !isAck) {
            if (flows.containsKey(key)) return
            if (flows.size >= maxActiveFlows) {
                sendTcpControl(key, seq = 0L, ack = seq + 1, flags = FLAG_RST or FLAG_ACK)
                return
            }
            val destIpStr = ipv4ToString(dstIp)
            executor.submit { openAndServeTcpFlow(key, destIpStr, dstPort, clientIsn = seq) }
            return
        }

        val flow = flows[key] ?: run {
            if (payloadLen > 0 || isFin) {
                sendTcpControl(key, seq = 0L, ack = seq + payloadLen + if (isFin) 1 else 0, flags = FLAG_RST or FLAG_ACK)
            }
            return
        }

        if (payloadLen > 0) {
            val expectedSeq = flow.clientNextSeq
            if (seq == expectedSeq) {
                try {
                    flow.remoteOut.write(pkt, payloadOffset, payloadLen)
                    flow.remoteOut.flush()
                    flow.clientNextSeq = (expectedSeq + payloadLen) and 0xFFFFFFFFL
                    onBytesUploaded(payloadLen.toLong())
                    sendTcpControl(key, seq = flow.serverNextSeq, ack = flow.clientNextSeq, flags = FLAG_ACK)
                } catch (_: IOException) {
                    closeFlowWithRst(flow)
                }
            } else {
                // Re-ACK expected sequence for simple in-order TCP retransmission
                sendTcpControl(key, seq = flow.serverNextSeq, ack = expectedSeq, flags = FLAG_ACK)
            }
        }

        if (isFin) {
            flow.clientNextSeq = (flow.clientNextSeq + 1) and 0xFFFFFFFFL
            flow.clientFinSent = true
            sendTcpControl(key, seq = flow.serverNextSeq, ack = flow.clientNextSeq, flags = FLAG_ACK)
            runCatching { flow.remoteOut.flush(); flow.remoteOut.close() }
        }
    }

    private fun openAndServeTcpFlow(key: FlowKey, destHost: String, destPort: Int, clientIsn: Long) {
        val upstream = openUpstreamChannel(destHost, destPort)
        if (upstream == null) {
            sendTcpControl(key, seq = 0L, ack = (clientIsn + 1) and 0xFFFFFFFFL, flags = FLAG_RST or FLAG_ACK)
            return
        }
        val (upIn, upOut) = upstream
        val serverIsn = Random.nextLong(1_000_000L, 2_000_000_000L)
        val flow = TcpFlow(
            key = key,
            clientNextSeq = (clientIsn + 1) and 0xFFFFFFFFL,
            serverNextSeq = (serverIsn + 1) and 0xFFFFFFFFL,
            remoteIn = upIn,
            remoteOut = upOut
        )
        flows[key] = flow

        // Send SYN-ACK to complete client's TCP handshake
        sendTcpControl(key, seq = serverIsn, ack = flow.clientNextSeq, flags = FLAG_SYN or FLAG_ACK)

        val maxSegment = (mtu - 60).coerceIn(512, 1340)
        val buffer = ByteArray(maxSegment)
        try {
            while (running.get() && !flow.closed.get()) {
                val read = upIn.read(buffer)
                if (read <= 0) break
                val segment = buildIpv4TcpPacket(
                    srcIp = key.dstIp,
                    dstIp = key.srcIp,
                    srcPort = key.dstPort,
                    dstPort = key.srcPort,
                    seq = flow.serverNextSeq,
                    ack = flow.clientNextSeq,
                    flags = FLAG_ACK or FLAG_PSH,
                    payload = buffer,
                    payloadLen = read
                )
                writeToTun(segment)
                flow.serverNextSeq = (flow.serverNextSeq + read) and 0xFFFFFFFFL
                onBytesDownloaded(read.toLong())
            }
            if (!flow.closed.get()) {
                sendTcpControl(key, seq = flow.serverNextSeq, ack = flow.clientNextSeq, flags = FLAG_FIN or FLAG_ACK)
                flow.serverNextSeq = (flow.serverNextSeq + 1) and 0xFFFFFFFFL
            }
        } catch (_: IOException) {
            if (!flow.closed.get()) {
                sendTcpControl(key, seq = flow.serverNextSeq, ack = flow.clientNextSeq, flags = FLAG_RST or FLAG_ACK)
            }
        } finally {
            flows.remove(key)
            flow.closeQuietly()
        }
    }

    private fun closeFlowWithRst(flow: TcpFlow) {
        flows.remove(flow.key)
        sendTcpControl(flow.key, seq = flow.serverNextSeq, ack = flow.clientNextSeq, flags = FLAG_RST or FLAG_ACK)
        flow.closeQuietly()
    }

    private fun sendTcpControl(key: FlowKey, seq: Long, ack: Long, flags: Int) {
        val pkt = buildIpv4TcpPacket(
            srcIp = key.dstIp,
            dstIp = key.srcIp,
            srcPort = key.dstPort,
            dstPort = key.srcPort,
            seq = seq,
            ack = ack,
            flags = flags,
            payload = EMPTY_BYTES,
            payloadLen = 0
        )
        writeToTun(pkt)
    }

    private fun writeToTun(packet: ByteArray) {
        if (!running.get()) return
        synchronized(writeLock) {
            runCatching { outputStream.write(packet) }
        }
    }

    private fun buildIpv4TcpPacket(
        srcIp: Int,
        dstIp: Int,
        srcPort: Int,
        dstPort: Int,
        seq: Long,
        ack: Long,
        flags: Int,
        payload: ByteArray,
        payloadLen: Int
    ): ByteArray {
        val totalLen = 20 + 20 + payloadLen
        val pkt = ByteArray(totalLen)
        // IPv4 header
        pkt[0] = 0x45
        writeShort(pkt, 2, totalLen)
        writeShort(pkt, 4, (ipIdCounter.getAndIncrement() and 0xFFFFL).toInt())
        pkt[6] = 0x40 // Don't fragment
        pkt[8] = 64 // TTL
        pkt[9] = PROTO_TCP.toByte()
        writeInt(pkt, 12, srcIp)
        writeInt(pkt, 16, dstIp)
        writeShort(pkt, 10, ipv4HeaderChecksum(pkt, 0, 20))

        // TCP header
        writeShort(pkt, 20, srcPort)
        writeShort(pkt, 22, dstPort)
        writeInt(pkt, 24, seq.toInt())
        writeInt(pkt, 28, ack.toInt())
        pkt[32] = 0x50 // Data offset = 5 (20 bytes)
        pkt[33] = flags.toByte()
        writeShort(pkt, 34, 65535) // Window size
        if (payloadLen > 0) {
            System.arraycopy(payload, 0, pkt, 40, payloadLen)
        }
        val tcpChecksum = transportChecksum(srcIp, dstIp, PROTO_TCP, pkt, 20, 20 + payloadLen)
        writeShort(pkt, 36, tcpChecksum)
        return pkt
    }

    private fun buildIpv4UdpPacket(
        srcIp: Int,
        dstIp: Int,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val udpLen = 8 + payload.size
        val totalLen = 20 + udpLen
        val pkt = ByteArray(totalLen)
        pkt[0] = 0x45
        writeShort(pkt, 2, totalLen)
        writeShort(pkt, 4, (ipIdCounter.getAndIncrement() and 0xFFFFL).toInt())
        pkt[8] = 64
        pkt[9] = PROTO_UDP.toByte()
        writeInt(pkt, 12, srcIp)
        writeInt(pkt, 16, dstIp)
        writeShort(pkt, 10, ipv4HeaderChecksum(pkt, 0, 20))

        writeShort(pkt, 20, srcPort)
        writeShort(pkt, 22, dstPort)
        writeShort(pkt, 24, udpLen)
        System.arraycopy(payload, 0, pkt, 28, payload.size)
        val udpChecksum = transportChecksum(srcIp, dstIp, PROTO_UDP, pkt, 20, udpLen)
        writeShort(pkt, 26, if (udpChecksum == 0) 0xFFFF else udpChecksum)
        return pkt
    }

    private fun ipv4HeaderChecksum(buf: ByteArray, offset: Int, length: Int): Int {
        var sum = 0
        var i = offset
        while (i < offset + length) {
            val word = ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
            sum += word
            i += 2
        }
        while ((sum ushr 16) != 0) sum = (sum and 0xFFFF) + (sum ushr 16)
        return sum.inv() and 0xFFFF
    }

    private fun transportChecksum(
        srcIp: Int,
        dstIp: Int,
        protocol: Int,
        buf: ByteArray,
        offset: Int,
        length: Int
    ): Int {
        var sum = 0
        sum += (srcIp ushr 16) and 0xFFFF
        sum += srcIp and 0xFFFF
        sum += (dstIp ushr 16) and 0xFFFF
        sum += dstIp and 0xFFFF
        sum += protocol and 0xFF
        sum += length and 0xFFFF

        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            val word = ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
            sum += word
            i += 2
        }
        if (i < end) {
            sum += (buf[i].toInt() and 0xFF) shl 8
        }
        while ((sum ushr 16) != 0) sum = (sum and 0xFFFF) + (sum ushr 16)
        return sum.inv() and 0xFFFF
    }

    override fun close() {
        if (running.compareAndSet(true, false)) {
            flows.values.forEach { it.closeQuietly() }
            flows.clear()
            runCatching { inputStream.close() }
            runCatching { outputStream.close() }
            executor.shutdownNow()
            runCatching { executor.awaitTermination(2, TimeUnit.SECONDS) }
            AppLogger.info("TUN", "Packet bridge closed.")
        }
    }

    companion object {
        private const val PROTO_TCP = 6
        private const val PROTO_UDP = 17
        private const val FLAG_FIN = 0x01
        private const val FLAG_SYN = 0x02
        private const val FLAG_RST = 0x04
        private const val FLAG_PSH = 0x08
        private const val FLAG_ACK = 0x10
        private val EMPTY_BYTES = ByteArray(0)

        private fun readUnsignedShort(b: ByteArray, off: Int): Int =
            ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

        private fun readInt(b: ByteArray, off: Int): Int =
            ((b[off].toInt() and 0xFF) shl 24) or
                ((b[off + 1].toInt() and 0xFF) shl 16) or
                ((b[off + 2].toInt() and 0xFF) shl 8) or
                (b[off + 3].toInt() and 0xFF)

        private fun readUnsignedInt(b: ByteArray, off: Int): Long = readInt(b, off).toLong() and 0xFFFFFFFFL

        private fun writeShort(b: ByteArray, off: Int, value: Int) {
            b[off] = ((value ushr 8) and 0xFF).toByte()
            b[off + 1] = (value and 0xFF).toByte()
        }

        private fun writeInt(b: ByteArray, off: Int, value: Int) {
            b[off] = ((value ushr 24) and 0xFF).toByte()
            b[off + 1] = ((value ushr 16) and 0xFF).toByte()
            b[off + 2] = ((value ushr 8) and 0xFF).toByte()
            b[off + 3] = (value and 0xFF).toByte()
        }

        private fun ipv4ToString(ip: Int): String =
            "${(ip ushr 24) and 0xFF}.${(ip ushr 16) and 0xFF}.${(ip ushr 8) and 0xFF}.${ip and 0xFF}"
    }
}
