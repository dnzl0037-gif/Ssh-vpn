package com.example.tunnel

import android.os.Build
import com.example.config.AlpnOption
import com.example.config.ConnectionMode
import com.example.config.ProfileValidator
import com.example.config.SshConnectionMethod
import com.example.config.SshProfileConfig
import com.example.config.TlsVersionOption
import com.example.logging.AppLogger
import com.example.logging.LogSeverity
import com.jcraft.jsch.SocketFactory
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Creates upstream transport sockets for JSch.
 * ALWAYS invokes [protectSocket] (VpnService.protect) BEFORE connecting to prevent routing loops.
 *
 * Supported genuine transports:
 * - DIRECT (TCP)
 * - HTTP_PROXY (protected TCP + HTTP CONNECT or bounded prelude)
 * - TLS_PROXY (protected TLS + HTTP CONNECT or bounded prelude)
 * - TLS_STUNNEL (protected TLS with TLS version, ALPN, SNI, optional SHA-256 cert pinning)
 * - WEBSOCKET / WEBSOCKET_TLS (RFC 6455 binary framing with separate SNI vs Host header)
 *
 * Security invariant: Never disables TLS verification without an explicit verified SHA-256 pin.
 */
class ProtectedSocketFactory(
    private val config: SshProfileConfig,
    private val protectSocket: (Socket) -> Boolean,
    private val isLocked: Boolean
) : SocketFactory {

    override fun createSocket(host: String, port: Int): Socket {
        val timeoutMs = config.connectTimeoutSeconds * 1000
        val method = resolveEffectiveMethod()
        val connectHost = if (method.usesProxy && !config.proxyHost.isNullOrBlank()) {
            config.proxyHost.trim()
        } else {
            host
        }
        val connectPort = if (method.usesProxy && config.proxyPort != null && config.proxyPort in 1..65535) {
            config.proxyPort
        } else {
            port
        }

        val rawSocket = Socket()
        try {
            // Allocate the underlying OS socket FD before calling VpnService.protect().
            // Unbound java.net.Socket() instances have no native FD on Android, causing protect() to return false.
            runCatching { rawSocket.bind(null) }.onFailure { rawSocket.bind(InetSocketAddress(0)) }
            rawSocket.tcpNoDelay = true
            rawSocket.keepAlive = true
            runCatching { rawSocket.receiveBufferSize = 512 * 1024 }
            runCatching { rawSocket.sendBufferSize = 512 * 1024 }
            // Favor low latency and high bandwidth over connection setup time
            runCatching { rawSocket.setPerformancePreferences(0, 2, 1) }
            rawSocket.soTimeout = timeoutMs

            if (!protectSocket(rawSocket)) {
                throw IOException("OS refused to protect upstream transport socket (loop prevention aborted).")
            }
            rawSocket.connect(InetSocketAddress(connectHost, connectPort), timeoutMs)

            var transportSocket: Socket = if (config.effectiveTlsEnabled || method.usesTls) {
                wrapWithTls(rawSocket, connectHost, connectPort)
            } else {
                rawSocket
            }

            if (method.usesProxy) {
                performHttpProxyHandshake(transportSocket, host, port)
            } else if (config.customPayloadEnabled && !config.payloadHost.isNullOrEmpty()) {
                sendBoundedPrelude(transportSocket, config.payloadHost, host, port)
            } else if (!config.payloadHost.isNullOrEmpty() && !method.usesWebSocket) {
                sendBoundedPrelude(transportSocket, config.payloadHost, host, port)
            }

            if (method.usesWebSocket) {
                val wsPath = config.wsPath?.takeIf { it.isNotBlank() } ?: "/"
                val wsHost = config.wsHostHeader?.takeIf { it.isNotBlank() } ?: host
                transportSocket = WebSocketTunnelSocket.upgrade(transportSocket, wsPath, wsHost)
                AppLogger.logProfileEvent(
                    LogSeverity.INFO,
                    "WS",
                    isLocked,
                    "$connectHost:$connectPort",
                    "WebSocket upgrade completed (path=$wsPath)."
                )
            }

            // Reset read timeout so idle SSH keep-alives govern
            transportSocket.soTimeout = 0
            return transportSocket
        } catch (e: Exception) {
            runCatching { rawSocket.close() }
            if (e is IOException) throw e
            throw IOException("Failed to establish protected upstream socket: ${e.message}", e)
        }
    }

    private fun resolveEffectiveMethod(): SshConnectionMethod {
        val explicit = config.resolvedMethod
        if (config.resolvedMode == ConnectionMode.EDGE_SSH && explicit == SshConnectionMethod.DIRECT) {
            return if (config.tlsEnabled) SshConnectionMethod.WEBSOCKET_TLS else SshConnectionMethod.WEBSOCKET
        }
        return explicit
    }

    private fun wrapWithTls(rawSocket: Socket, host: String, port: Int): SSLSocket {
        val sniHost = config.tlsServerName?.takeIf { it.isNotBlank() } ?: host
        val certPin = config.certPinSha256?.trim()?.takeIf { it.isNotEmpty() }
        val tlsVersion = TlsVersionOption.fromWireType(config.tlsVersion)
        val alpn = AlpnOption.fromWireType(config.alpn)

        val factory: SSLSocketFactory = buildSslSocketFactory(certPin, config.allowInsecureWithPin)
        val sslSocket = factory.createSocket(rawSocket, sniHost, port, true) as SSLSocket
        sslSocket.soTimeout = config.connectTimeoutSeconds * 1000

        // Restrict enabled protocols if requested & supported by platform
        val supported = sslSocket.supportedProtocols.toSet()
        val desired = tlsVersion.protocols.filter { it in supported }
        if (desired.isNotEmpty()) {
            sslSocket.enabledProtocols = desired.toTypedArray()
        }

        val params = SSLParameters().apply {
            // Only skip hostname matching when explicitly pinned by SHA-256 certificate digest
            if (!(config.allowInsecureWithPin && certPin != null)) {
                endpointIdentificationAlgorithm = "HTTPS"
            }
            if (!ProfileValidator.isValidIpv4(sniHost)) {
                serverNames = listOf(SNIHostName(sniHost))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && alpn.protocols.isNotEmpty()) {
                applicationProtocols = alpn.protocols
            }
        }
        sslSocket.sslParameters = params
        sslSocket.startHandshake()

        // Defense-in-depth: verify SHA-256 leaf pin even when platform trust also passed
        if (certPin != null) {
            val certs = sslSocket.session.peerCertificates
            val leaf = certs.firstOrNull() as? X509Certificate
                ?: throw IOException("TLS server did not present an X.509 certificate for pinning.")
            verifyCertPin(leaf, certPin)
        }

        AppLogger.logProfileEvent(
            LogSeverity.INFO,
            "TLS",
            isLocked,
            "$host:$port",
            "TLS handshake completed (${sslSocket.session.protocol}${if (certPin != null) ", pinned" else ""})."
        )
        return sslSocket
    }

    private fun buildSslSocketFactory(certPin: String?, allowInsecureWithPin: Boolean): SSLSocketFactory {
        if (certPin == null) {
            return SSLSocketFactory.getDefault() as SSLSocketFactory
        }
        val trustManager: X509TrustManager = if (allowInsecureWithPin) {
            // Pin-only verification (never trust-all: rejects any cert whose SHA-256 doesn't match)
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    val leaf = chain?.firstOrNull()
                        ?: throw CertificateException("Empty server certificate chain.")
                    verifyCertPin(leaf, certPin)
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        } else {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as java.security.KeyStore?)
            val systemTm = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    systemTm.checkClientTrusted(chain, authType)
                }
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    systemTm.checkServerTrusted(chain, authType)
                    val leaf = chain?.firstOrNull()
                        ?: throw CertificateException("Empty server certificate chain.")
                    verifyCertPin(leaf, certPin)
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = systemTm.acceptedIssuers
            }
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        return ctx.socketFactory
    }

    private fun verifyCertPin(cert: X509Certificate, expectedPin: String) {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        val expectedBytes = parsePinToBytes(expectedPin)
            ?: throw CertificateException("Configured SHA-256 certificate pin has invalid format.")
        if (!MessageDigest.isEqual(digest, expectedBytes)) {
            throw CertificateException("Server certificate SHA-256 pin mismatch.")
        }
    }

    private fun parsePinToBytes(pin: String): ByteArray? {
        val trimmed = pin.trim()
        return if (trimmed.startsWith("SHA256:", ignoreCase = false)) {
            val b64 = trimmed.removePrefix("SHA256:")
            val padded = when (b64.length % 4) {
                2 -> "$b64=="
                3 -> "$b64="
                else -> b64
            }
            runCatching { Base64.getDecoder().decode(padded) }.getOrNull()
        } else {
            val hex = trimmed.replace(":", "")
            if (hex.length != 64) return null
            runCatching {
                ByteArray(32) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            }.getOrNull()
        }
    }

    private fun performHttpProxyHandshake(socket: Socket, targetHost: String, targetPort: Int) {
        val template = config.payloadHost?.takeIf { config.customPayloadEnabled && it.isNotBlank() }
        val requestBytes = if (template != null) {
            ProfileValidator.expandPayloadTemplate(template, targetHost, targetPort)
        } else {
            val hostHeader = config.wsHostHeader?.takeIf { it.isNotBlank() } ?: "$targetHost:$targetPort"
            "CONNECT $targetHost:$targetPort HTTP/1.1\r\nHost: $hostHeader\r\n\r\n"
                .toByteArray(StandardCharsets.US_ASCII)
        }
        val out = socket.getOutputStream()
        out.write(requestBytes)
        out.flush()

        val response = drainHttpHeaderBlock(socket.getInputStream(), maxBytes = 4096)
        if (!response.contains(" 200") && !response.contains(" 101")) {
            throw IOException("HTTP proxy rejected tunnel request.")
        }
        AppLogger.info("Proxy", "HTTP proxy accepted CONNECT tunnel.")
    }

    private fun sendBoundedPrelude(socket: Socket, template: String, host: String, port: Int) {
        val preludeBytes = ProfileValidator.expandPayloadTemplate(template, host, port)
        val out = socket.getOutputStream()
        out.write(preludeBytes)
        out.flush()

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
