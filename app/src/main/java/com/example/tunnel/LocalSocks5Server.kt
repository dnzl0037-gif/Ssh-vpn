package com.example.tunnel

import com.example.logging.AppLogger
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local loopback SOCKS5 server (RFC 1928) forwarding TCP CONNECT over SSH direct-tcpip channels.
 * - Supports IPv4 (0x01), Domain Name (0x03), and IPv6 (0x04) destination addresses.
 * - Explicitly returns REP=0x07 (Command Not Supported) for UDP ASSOCIATE (0x03) and BIND (0x02).
 * - Uses bounded concurrency, bounded copy buffers, half-close handling, and clean shutdown.
 */
class LocalSocks5Server(
    private val openUpstreamChannel: (destHost: String, destPort: Int) -> Pair<InputStream, OutputStream>?,
    private val onBytesDownloaded: (Long) -> Unit,
    private val onBytesUploaded: (Long) -> Unit,
    private val maxConcurrentClients: Int = 192
) : Closeable {

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val executor = Executors.newCachedThreadPool()
    private val clientPermits = Semaphore(maxConcurrentClients)

    val localPort: Int
        get() = serverSocket?.localPort ?: -1

    @Throws(IOException::class)
    fun start(): Int {
        check(running.compareAndSet(false, true)) { "SOCKS5 server already started." }
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 64)
        serverSocket = ss
        val boundPort = ss.localPort

        executor.submit { acceptLoop(ss) }
        AppLogger.info("SOCKS5", "Local loopback bridge listening on 127.0.0.1:$boundPort (TCP only).")
        return boundPort
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get() && !ss.isClosed) {
            val client = try {
                ss.accept()
            } catch (_: IOException) {
                if (!running.get() || ss.isClosed) break
                continue
            }

            if (!clientPermits.tryAcquire()) {
                runCatching { client.close() }
                continue
            }

            executor.submit {
                try {
                    handleClient(client)
                } finally {
                    clientPermits.release()
                    runCatching { client.close() }
                }
            }
        }
    }

    private fun handleClient(client: Socket) {
        try {
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            client.tcpNoDelay = true
            runCatching { client.receiveBufferSize = 256 * 1024 }
            runCatching { client.sendBufferSize = 256 * 1024 }
            val input = DataInputStream(client.getInputStream())
            val output = client.getOutputStream()

            // 1. Greeting: VER | NMETHODS | METHODS...
            val version = input.readUnsignedByte()
            if (version != SOCKS_VERSION) return
            val nMethods = input.readUnsignedByte()
            if (nMethods == 0) return
            val methods = ByteArray(nMethods)
            input.readFully(methods)

            if (!methods.contains(AUTH_NONE.toByte())) {
                output.write(byteArrayOf(SOCKS_VERSION.toByte(), AUTH_NO_ACCEPTABLE.toByte()))
                output.flush()
                return
            }
            output.write(byteArrayOf(SOCKS_VERSION.toByte(), AUTH_NONE.toByte()))
            output.flush()

            // 2. Request: VER | CMD | RSV | ATYP | DST.ADDR | DST.PORT
            val reqVer = input.readUnsignedByte()
            if (reqVer != SOCKS_VERSION) return
            val cmd = input.readUnsignedByte()
            input.readUnsignedByte() // RSV
            val atyp = input.readUnsignedByte()

            val destHost = when (atyp) {
                ATYP_IPV4 -> {
                    val addr = ByteArray(4)
                    input.readFully(addr)
                    Inet4Address.getByAddress(addr).hostAddress ?: return
                }
                ATYP_DOMAIN -> {
                    val len = input.readUnsignedByte()
                    if (len == 0 || len > 255) {
                        sendReply(output, REP_GENERAL_FAILURE)
                        return
                    }
                    val domain = ByteArray(len)
                    input.readFully(domain)
                    String(domain, Charsets.US_ASCII)
                }
                ATYP_IPV6 -> {
                    val addr = ByteArray(16)
                    input.readFully(addr)
                    Inet6Address.getByAddress(addr).hostAddress ?: return
                }
                else -> {
                    sendReply(output, REP_ADDRESS_TYPE_NOT_SUPPORTED)
                    return
                }
            }
            val destPort = input.readUnsignedShort()
            if (cmd != CMD_CONNECT) {
                // Explicitly refuse UDP ASSOCIATE (0x03) and BIND (0x02) even when DST.PORT is 0 (RFC 1928)
                sendReply(output, REP_COMMAND_NOT_SUPPORTED)
                return
            }
            if (destPort !in 1..65535) {
                sendReply(output, REP_GENERAL_FAILURE)
                return
            }

            val upstream = openUpstreamChannel(destHost, destPort)
            if (upstream == null) {
                sendReply(output, REP_HOST_UNREACHABLE)
                return
            }

            val (upIn, upOut) = upstream
            client.soTimeout = 0
            sendReply(output, REP_SUCCEEDED)

            // Bidirectional relay with bounded buffers and half-close handling
            val uploadFuture = executor.submit {
                pump(
                    source = client.getInputStream(),
                    dest = upOut,
                    onBytes = onBytesUploaded,
                    onEof = { runCatching { upOut.flush(); upOut.close() } }
                )
            }
            val downloadFuture = executor.submit {
                pump(
                    source = upIn,
                    dest = client.getOutputStream(),
                    onBytes = onBytesDownloaded,
                    onEof = { runCatching { client.shutdownOutput() } }
                )
            }

            runCatching { uploadFuture.get() }
            runCatching { downloadFuture.get() }
            runCatching { upIn.close() }
            runCatching { upOut.close() }
        } catch (_: EOFException) {
            // Client closed early
        } catch (_: IOException) {
            // Network/channel teardown
        }
    }

    private fun pump(
        source: InputStream,
        dest: OutputStream,
        onBytes: (Long) -> Unit,
        onEof: () -> Unit
    ) {
        val buffer = ByteArray(RELAY_BUFFER_SIZE)
        try {
            while (running.get()) {
                val read = source.read(buffer)
                if (read <= 0) break
                dest.write(buffer, 0, read)
                onBytes(read.toLong())
                if (source.available() == 0) {
                    dest.flush()
                }
            }
        } catch (_: IOException) {
            // Normal teardown or reset
        } finally {
            onEof()
        }
    }

    private fun sendReply(output: OutputStream, rep: Int) {
        val reply = byteArrayOf(
            SOCKS_VERSION.toByte(),
            rep.toByte(),
            0x00,
            ATYP_IPV4.toByte(),
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x00
        )
        runCatching {
            output.write(reply)
            output.flush()
        }
    }

    override fun close() {
        if (running.compareAndSet(true, false)) {
            runCatching { serverSocket?.close() }
            serverSocket = null
            executor.shutdownNow()
            runCatching { executor.awaitTermination(2, TimeUnit.SECONDS) }
            AppLogger.info("SOCKS5", "Local loopback bridge stopped.")
        }
    }

    companion object {
        const val SOCKS_VERSION = 0x05
        const val AUTH_NONE = 0x00
        const val AUTH_NO_ACCEPTABLE = 0xFF
        const val CMD_CONNECT = 0x01
        const val CMD_UDP_ASSOCIATE = 0x03
        const val ATYP_IPV4 = 0x01
        const val ATYP_DOMAIN = 0x03
        const val ATYP_IPV6 = 0x04
        const val REP_SUCCEEDED = 0x00
        const val REP_GENERAL_FAILURE = 0x01
        const val REP_HOST_UNREACHABLE = 0x04
        const val REP_COMMAND_NOT_SUPPORTED = 0x07
        const val REP_ADDRESS_TYPE_NOT_SUPPORTED = 0x08
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val RELAY_BUFFER_SIZE = 64 * 1024
    }
}
