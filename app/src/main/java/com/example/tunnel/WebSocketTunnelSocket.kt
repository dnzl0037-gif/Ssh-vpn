package com.example.tunnel

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Random

/**
 * High-throughput RFC 6455 client WebSocket adapter wrapping an already-connected
 * TCP or TLS [Socket] so JSch can run SSH directly inside binary WebSocket frames.
 *
 * Performance design for Edge SSH:
 * - 64 KB BufferedInputStream on the underlying socket to minimize read syscalls.
 * - Single-frame fast path avoids ByteArrayOutputStream allocation on unfragmented frames.
 * - Single contiguous frame buffer write per outgoing frame eliminates triple TLS records
 *   and halves per-packet heap allocations.
 * - 64 KB max outgoing frame size reduces framing overhead on bulk downloads/uploads.
 * - Thread-local fast masking PRNG seeded from SecureRandom once per socket connection.
 */
class WebSocketTunnelSocket(
    private val underlying: Socket,
    private val bufferedIn: BufferedInputStream
) : Socket() {

    private val writeLock = Any()
    private val maskRng = Random(SecureRandom().nextLong())
    private val rawOut: OutputStream = underlying.getOutputStream()

    private val wsInputStream = object : InputStream() {
        private var currentPayload = EMPTY_BYTES
        private var offset = 0
        private var closed = false

        override fun read(): Int {
            val single = ByteArray(1)
            val n = read(single, 0, 1)
            return if (n == -1) -1 else single[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (offset >= currentPayload.size) {
                if (closed) return -1
                val frame = readNextDataFrame() ?: run {
                    closed = true
                    return -1
                }
                currentPayload = frame
                offset = 0
            }
            val toCopy = minOf(len, currentPayload.size - offset)
            System.arraycopy(currentPayload, offset, b, off, toCopy)
            offset += toCopy
            return toCopy
        }

        override fun available(): Int = (currentPayload.size - offset).coerceAtLeast(0)

        override fun close() {
            closed = true
            this@WebSocketTunnelSocket.close()
        }

        private fun readNextDataFrame(): ByteArray? {
            var assembled: ByteArrayOutputStream? = null
            while (true) {
                val h0 = bufferedIn.read()
                if (h0 == -1) return assembled?.takeIf { it.size() > 0 }?.toByteArray()
                val h1 = bufferedIn.read()
                if (h1 == -1) return null

                val fin = (h0 and 0x80) != 0
                val opcode = h0 and 0x0F
                val masked = (h1 and 0x80) != 0
                var length = (h1 and 0x7F).toLong()

                when (length) {
                    126L -> {
                        val b0 = readByteRequired()
                        val b1 = readByteRequired()
                        length = ((b0 shl 8) or b1).toLong()
                    }
                    127L -> {
                        var v = 0L
                        repeat(8) { v = (v shl 8) or readByteRequired().toLong() }
                        length = v
                    }
                }
                if (length < 0 || length > MAX_FRAME_BYTES) {
                    throw IOException("WebSocket frame exceeds maximum safe size.")
                }

                val maskKey = if (masked) readFully(4) else null
                val payload = readFully(length.toInt())
                if (maskKey != null) {
                    val m0 = maskKey[0].toInt()
                    val m1 = maskKey[1].toInt()
                    val m2 = maskKey[2].toInt()
                    val m3 = maskKey[3].toInt()
                    var i = 0
                    val end = payload.size
                    while (i + 3 < end) {
                        payload[i] = (payload[i].toInt() xor m0).toByte()
                        payload[i + 1] = (payload[i + 1].toInt() xor m1).toByte()
                        payload[i + 2] = (payload[i + 2].toInt() xor m2).toByte()
                        payload[i + 3] = (payload[i + 3].toInt() xor m3).toByte()
                        i += 4
                    }
                    while (i < end) {
                        payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                        i++
                    }
                }

                when (opcode) {
                    0x08 -> { // Close
                        return assembled?.takeIf { it.size() > 0 }?.toByteArray()
                    }
                    0x09 -> { // Ping -> reply with Pong
                        sendFrame(0x0A, payload, 0, payload.size)
                    }
                    0x0A -> { // Pong -> ignore
                    }
                    0x00, 0x01, 0x02 -> { // Continuation / Text / Binary
                        if (assembled == null && fin) {
                            if (payload.isNotEmpty()) return payload
                        } else {
                            val out = assembled ?: ByteArrayOutputStream(payload.size.coerceAtLeast(256)).also {
                                assembled = it
                            }
                            out.write(payload)
                            if (fin && out.size() > 0) {
                                return out.toByteArray()
                            }
                        }
                    }
                    else -> {
                        // Ignore unknown control/reserved opcodes
                    }
                }
            }
        }

        private fun readByteRequired(): Int {
            val v = bufferedIn.read()
            if (v == -1) throw EOFException("Unexpected EOF inside WebSocket frame.")
            return v
        }

        private fun readFully(count: Int): ByteArray {
            if (count == 0) return EMPTY_BYTES
            val buf = ByteArray(count)
            var pos = 0
            while (pos < count) {
                val n = bufferedIn.read(buf, pos, count - pos)
                if (n == -1) throw EOFException("Unexpected EOF reading WebSocket payload.")
                pos += n
            }
            return buf
        }
    }

    private val wsOutputStream = object : OutputStream() {
        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            var pos = off
            var remaining = len
            while (remaining > 0) {
                val chunk = minOf(remaining, MAX_OUT_CHUNK_BYTES)
                sendFrame(0x02, b, pos, chunk) // Binary frame, zero intermediate slice copy
                pos += chunk
                remaining -= chunk
            }
        }

        override fun flush() {
            synchronized(writeLock) { rawOut.flush() }
        }

        override fun close() {
            runCatching { sendFrame(0x08, EMPTY_BYTES, 0, 0) }
            this@WebSocketTunnelSocket.close()
        }
    }

    private fun sendFrame(opcode: Int, payload: ByteArray, srcOffset: Int, len: Int) {
        val headerLen = when {
            len <= 125 -> 2
            len <= 65535 -> 4
            else -> 10
        }
        val frame = ByteArray(headerLen + 4 + len)
        frame[0] = (0x80 or opcode).toByte()
        when (headerLen) {
            2 -> frame[1] = (0x80 or len).toByte()
            4 -> {
                frame[1] = (0x80 or 126).toByte()
                frame[2] = ((len ushr 8) and 0xFF).toByte()
                frame[3] = (len and 0xFF).toByte()
            }
            else -> {
                val l = len.toLong()
                frame[1] = (0x80 or 127).toByte()
                frame[2] = ((l ushr 56) and 0xFF).toByte()
                frame[3] = ((l ushr 48) and 0xFF).toByte()
                frame[4] = ((l ushr 40) and 0xFF).toByte()
                frame[5] = ((l ushr 32) and 0xFF).toByte()
                frame[6] = ((l ushr 24) and 0xFF).toByte()
                frame[7] = ((l ushr 16) and 0xFF).toByte()
                frame[8] = ((l ushr 8) and 0xFF).toByte()
                frame[9] = (l and 0xFF).toByte()
            }
        }

        synchronized(writeLock) {
            val maskBits = maskRng.nextInt()
            val m0 = (maskBits ushr 24) and 0xFF
            val m1 = (maskBits ushr 16) and 0xFF
            val m2 = (maskBits ushr 8) and 0xFF
            val m3 = maskBits and 0xFF
            frame[headerLen] = m0.toByte()
            frame[headerLen + 1] = m1.toByte()
            frame[headerLen + 2] = m2.toByte()
            frame[headerLen + 3] = m3.toByte()

            val dstStart = headerLen + 4
            var i = 0
            while (i + 3 < len) {
                frame[dstStart + i] = (payload[srcOffset + i].toInt() xor m0).toByte()
                frame[dstStart + i + 1] = (payload[srcOffset + i + 1].toInt() xor m1).toByte()
                frame[dstStart + i + 2] = (payload[srcOffset + i + 2].toInt() xor m2).toByte()
                frame[dstStart + i + 3] = (payload[srcOffset + i + 3].toInt() xor m3).toByte()
                i += 4
            }
            while (i < len) {
                val m = when (i and 3) {
                    0 -> m0
                    1 -> m1
                    2 -> m2
                    else -> m3
                }
                frame[dstStart + i] = (payload[srcOffset + i].toInt() xor m).toByte()
                i++
            }
            rawOut.write(frame)
            rawOut.flush()
        }
    }

    override fun getInputStream(): InputStream = wsInputStream
    override fun getOutputStream(): OutputStream = wsOutputStream
    override fun isConnected(): Boolean = underlying.isConnected
    override fun isClosed(): Boolean = underlying.isClosed
    override fun setSoTimeout(timeout: Int) {
        underlying.soTimeout = timeout
    }
    override fun close() {
        runCatching { underlying.close() }
    }

    companion object {
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val MAX_HEADER_BYTES = 8 * 1024
        private const val MAX_FRAME_BYTES = 4 * 1024 * 1024
        private const val MAX_OUT_CHUNK_BYTES = 64 * 1024
        private const val SOCKET_READ_BUFFER_BYTES = 64 * 1024
        private val EMPTY_BYTES = ByteArray(0)

        @Throws(IOException::class)
        fun upgrade(
            socket: Socket,
            path: String,
            hostHeader: String
        ): WebSocketTunnelSocket {
            val safePath = if (path.startsWith("/")) path else "/$path"
            require(!safePath.any { it == '\r' || it == '\n' }) { "Invalid WebSocket path." }
            require(!hostHeader.any { it == '\r' || it == '\n' }) { "Invalid Host header." }

            val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val wsKey = Base64.getEncoder().encodeToString(keyBytes)
            val expectedAccept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1")
                    .digest((wsKey + WS_GUID).toByteArray(StandardCharsets.US_ASCII))
            )

            val req = buildString {
                append("GET ").append(safePath).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                append("User-Agent: Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36\r\n")
                append("Cache-Control: no-cache\r\n")
                append("Pragma: no-cache\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
                append("Sec-WebSocket-Version: 13\r\n")
                append("\r\n")
            }

            val out = socket.getOutputStream()
            out.write(req.toByteArray(StandardCharsets.US_ASCII))
            out.flush()

            val bufferedIn = BufferedInputStream(socket.getInputStream(), SOCKET_READ_BUFFER_BYTES)
            val headerBytes = ByteArrayOutputStream()
            var prev3 = 0
            var prev2 = 0
            var prev1 = 0
            while (headerBytes.size() < MAX_HEADER_BYTES) {
                val b = bufferedIn.read()
                if (b == -1) {
                    val partial = headerBytes.toString(StandardCharsets.US_ASCII.name())
                        .substringBefore("\r\n")
                        .trim()
                    if (partial.startsWith("SSH-")) {
                        throw WebSocketRejectedException(
                            statusLine = partial,
                            path = safePath,
                            hostHeader = hostHeader,
                            message = "Server answered with raw SSH banner ($partial) instead of WebSocket HTTP 101 for Host=$hostHeader path=$safePath."
                        )
                    }
                    throw IOException("Server closed connection during WebSocket upgrade.")
                }
                headerBytes.write(b)
                if (prev1 == '\r'.code && b == '\n'.code) {
                    val current = headerBytes.toString(StandardCharsets.US_ASCII.name())
                    if (current.startsWith("SSH-")) {
                        val banner = current.substringBefore("\r\n").trim()
                        throw WebSocketRejectedException(
                            statusLine = banner,
                            path = safePath,
                            hostHeader = hostHeader,
                            message = "Server answered with raw SSH banner ($banner) instead of WebSocket HTTP 101 for Host=$hostHeader path=$safePath."
                        )
                    }
                    if (prev3 == '\r'.code && prev2 == '\n'.code) {
                        break
                    }
                }
                prev3 = prev2
                prev2 = prev1
                prev1 = b
            }

            val headerText = headerBytes.toString(StandardCharsets.US_ASCII.name())
            val lines = headerText.split("\r\n").filter { it.isNotEmpty() }
            val statusLine = lines.firstOrNull() ?: throw IOException("Empty WebSocket upgrade response.")
            if (!statusLine.contains(" 101")) {
                val serverHeader = lines.drop(1)
                    .firstOrNull { it.startsWith("server:", ignoreCase = true) }
                    ?.substringAfter(':')
                    ?.trim()
                val contentLength = lines.drop(1)
                    .firstOrNull { it.startsWith("content-length:", ignoreCase = true) }
                    ?.substringAfter(':')
                    ?.trim()
                    ?.toIntOrNull()
                val bodySnippet = readRejectionSnippet(bufferedIn, contentLength, maxBytes = 512)
                val wafBlockedUpgrade = isWafWebSocketBlock(statusLine, serverHeader, bodySnippet)
                val serverLabel = serverHeader?.takeIf { it.isNotEmpty() }?.let { " [$it]" }.orEmpty()
                val message = when {
                    statusLine.startsWith("SSH-") ->
                        "Server answered with raw SSH banner ($statusLine) instead of WebSocket HTTP 101 for Host=$hostHeader path=$safePath."
                    wafBlockedUpgrade ->
                        "Edge firewall$serverLabel rejected WebSocket Upgrade ($statusLine) for Host=$hostHeader before reaching the backend. This server/CDN blocks WebSocket upgrades and requires a WebSocket-enabled endpoint or a matching non-WebSocket HTTP tunnel server."
                    statusLine.contains(" 403") ->
                        "WebSocket upgrade rejected ($statusLine)$serverLabel for Host=$hostHeader, path=$safePath. CDN/WAF blocked the request — check Host/SNI pairing, retry if rate-limited, or verify the server uses WebSocket rather than XHTTP/SplitHTTP."
                    else ->
                        "WebSocket upgrade rejected: $statusLine$serverLabel (Host=$hostHeader, path=$safePath)"
                }
                throw WebSocketRejectedException(
                    statusLine = statusLine,
                    path = safePath,
                    hostHeader = hostHeader,
                    message = message,
                    serverHeader = serverHeader,
                    isWafUpgradeBlock = wafBlockedUpgrade
                )
            }

            val acceptHeader = lines.drop(1)
                .firstOrNull { it.startsWith("sec-websocket-accept:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()

            if (acceptHeader != expectedAccept) {
                throw IOException("WebSocket upgrade failed Sec-WebSocket-Accept verification.")
            }

            return WebSocketTunnelSocket(socket, bufferedIn)
        }

        private fun readRejectionSnippet(input: BufferedInputStream, contentLength: Int?, maxBytes: Int): String {
            val target = when {
                contentLength != null && contentLength <= 0 -> return ""
                contentLength != null -> minOf(contentLength, maxBytes)
                else -> maxBytes
            }
            val buf = ByteArray(target)
            var total = 0
            runCatching {
                while (total < target) {
                    val avail = input.available()
                    if (total > 0 && avail == 0) break
                    val n = input.read(buf, total, target - total)
                    if (n <= 0) break
                    total += n
                }
            }
            return if (total > 0) String(buf, 0, total, StandardCharsets.US_ASCII) else ""
        }

        private fun isWafWebSocketBlock(statusLine: String, serverHeader: String?, bodySnippet: String): Boolean {
            if (!statusLine.contains(" 404") && !statusLine.contains(" 403") && !statusLine.contains(" 400")) {
                return false
            }
            val lowerBody = bodySnippet.lowercase()
            if (lowerBody.contains("firewall - not configured") || lowerBody.contains("websocket is not supported")) {
                return true
            }
            val lowerServer = serverHeader?.lowercase().orEmpty()
            return lowerServer.contains("cloudproxy") && lowerBody.contains("not configured")
        }
    }
}

class WebSocketRejectedException(
    val statusLine: String,
    val path: String,
    val hostHeader: String,
    message: String,
    val serverHeader: String? = null,
    val isWafUpgradeBlock: Boolean = false
) : IOException(message) {
    val isNotFound: Boolean
        get() = statusLine.contains(" 404") || statusLine.startsWith("404")
}
