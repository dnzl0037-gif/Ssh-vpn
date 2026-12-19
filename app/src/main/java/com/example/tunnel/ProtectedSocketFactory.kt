package com.example.tunnel

import com.example.config.ProfileValidator
import com.example.config.SshProfileConfig
import com.example.logging.AppLogger
import com.jcraft.jsch.SocketFactory
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Creates upstream transport sockets for JSch.
 * ALWAYS invokes [protectSocket] (VpnService.protect) BEFORE connecting to prevent routing loops.
 * Supports opt-in strict TLS (default certificate & hostname verification, never trust-all)
 * and opt-in bounded HTTP prelude injection for compatible proxy endpoints.
 */
class ProtectedSocketFactory(
    private val config: SshProfileConfig,
    private val protectSocket: (Socket) -> Boolean,
    private val isLocked: Boolean
) : SocketFactory {

    override fun createSocket(host: String, port: Int): Socket {
        val timeoutMs = config.connectTimeoutSeconds * 1000
        val rawSocket = Socket()
        try {
            if (!protectSocket(rawSocket)) {
                throw IOException("OS refused to protect upstream transport socket (loop prevention aborted).")
            }
            rawSocket.tcpNoDelay = true
            rawSocket.soTimeout = timeoutMs
            rawSocket.connect(InetSocketAddress(host, port), timeoutMs)

            val transportSocket: Socket = if (config.tlsEnabled) {
                wrapWithStrictTls(rawSocket, host, port)
            } else {
                rawSocket
            }

            val preludeTemplate = config.payloadHost
            if (!preludeTemplate.isNullOrEmpty()) {
                sendBoundedPrelude(transportSocket, preludeTemplate, host, port)
            }

            // Reset read timeout to infinite/long after handshake so idle SSH keep-alives govern
            transportSocket.soTimeout = 0
            return transportSocket
        } catch (e: Exception) {
            runCatching { rawSocket.close() }
            if (e is IOException) throw e
            throw IOException("Failed to establish protected upstream socket: ${e.message}", e)
        }
    }

    private fun wrapWithStrictTls(rawSocket: Socket, host: String, port: Int): SSLSocket {
        val sniHost = config.tlsServerName?.takeIf { it.isNotBlank() } ?: host
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val sslSocket = factory.createSocket(rawSocket, sniHost, port, true) as SSLSocket
        sslSocket.soTimeout = config.connectTimeoutSeconds * 1000

        // Strict HTTPS-style endpoint hostname identification (uses platform trust store; never trust-all)
        val params = SSLParameters().apply {
            endpointIdentificationAlgorithm = "HTTPS"
            if (!ProfileValidator.isValidIpv4(sniHost)) {
                serverNames = listOf(SNIHostName(sniHost))
            }
        }
        sslSocket.sslParameters = params
        sslSocket.startHandshake()

        AppLogger.logProfileEvent(
            com.example.logging.LogSeverity.INFO,
            "TLS",
            isLocked,
            "$host:$port",
            "TLS handshake completed (${sslSocket.session.protocol})."
        )
        return sslSocket
    }

    private fun sendBoundedPrelude(socket: Socket, template: String, host: String, port: Int) {
        val preludeBytes = ProfileValidator.expandPayloadTemplate(template, host, port)
        val out = socket.getOutputStream()
        out.write(preludeBytes)
        out.flush()

        // Consume optional HTTP status header block (bounded) only if server replies with HTTP/1.x
        val input = socket.getInputStream()
        if (input.markSupported()) {
            input.mark(64)
            val probe = ByteArray(5)
            val read = input.read(probe)
            if (read == 5 && String(probe, Charsets.US_ASCII) == "HTTP/") {
                val response = drainHttpHeaderBlock(input, maxBytes = 4096)
                if (!response.contains(" 101") && !response.contains(" 200")) {
                    throw IOException("Prelude proxy rejected upgrade request.")
                }
                AppLogger.info("Prelude", "Compatible HTTP proxy accepted prelude upgrade.")
            } else {
                input.reset()
            }
        } else {
            AppLogger.info("Prelude", "Sent bounded HTTP prelude (${preludeBytes.size} bytes).")
        }
    }

    private fun drainHttpHeaderBlock(input: InputStream, maxBytes: Int): String {
        val sb = StringBuilder()
        var prev3 = 0
        var prev2 = 0
        var prev1 = 0
        var count = 0
        while (count < maxBytes) {
            val b = input.read()
            if (b == -1) break
            count++
            if (sb.length < 128) sb.append(b.toChar())
            if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                break
            }
            prev3 = prev2
            prev2 = prev1
            prev1 = b
        }
        return sb.toString()
    }

    override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()

    override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
}
