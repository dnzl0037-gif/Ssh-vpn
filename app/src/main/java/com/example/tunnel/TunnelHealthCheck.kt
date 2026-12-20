package com.example.tunnel

import com.example.logging.AppLogger
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

data class HealthCheckResult(
    val ok: Boolean,
    val latencyMs: Long,
    val statusCode: Int? = null,
    val message: String
)

/**
 * Runs an HTTPS-only health check strictly through the local loopback SOCKS5 bridge
 * (never over the direct network) with standard TLS certificate & hostname validation.
 * Uses remote DNS resolution via SOCKS5 ATYP_DOMAIN so zero-rated networks without local
 * DNS still pass health checks cleanly.
 */
object TunnelHealthCheck {
    fun executeThroughSocks5(
        url: String,
        socksPort: Int,
        timeoutSeconds: Long = 8L,
        maxRetries: Int = 2
    ): HealthCheckResult {
        if (!url.startsWith("https://", ignoreCase = true)) {
            return HealthCheckResult(
                ok = false,
                latencyMs = 0L,
                message = "Health-check URL must use HTTPS."
            )
        }
        if (socksPort !in 1..65535) {
            return HealthCheckResult(
                ok = false,
                latencyMs = 0L,
                message = "Local SOCKS5 bridge is not active."
            )
        }

        val socksSocketFactory = Socks5DomainSocketFactory(socksPort)
        val remoteOnlyDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                // Defer actual DNS lookup to the SSH server via SOCKS5 ATYP_DOMAIN
                listOf(InetAddress.getByAddress(hostname, byteArrayOf(127, 0, 0, 1)))
        }
        val client = OkHttpClient.Builder()
            .dns(remoteOnlyDns)
            .socketFactory(socksSocketFactory)
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .callTimeout(timeoutSeconds + 2, TimeUnit.SECONDS)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", "SSH-VPN-HealthCheck/1.0")
            .build()

        var lastError = "Health check failed."
        repeat(maxRetries.coerceAtLeast(1)) { attempt ->
            val startNs = System.nanoTime()
            try {
                client.newCall(request).execute().use { response ->
                    val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
                    val ok = response.code in 200..399
                    val msg = if (ok) {
                        "HTTP ${response.code} in ${elapsedMs}ms via SOCKS5 tunnel."
                    } else {
                        "Unexpected HTTP ${response.code} via tunnel."
                    }
                    AppLogger.info("HealthCheck", "Attempt ${attempt + 1}: $msg")
                    return HealthCheckResult(ok, elapsedMs, response.code, msg)
                }
            } catch (e: IOException) {
                lastError = e.message ?: "Tunnel health check timed out."
                AppLogger.warn("HealthCheck", "Attempt ${attempt + 1} failed: $lastError")
            }
        }
        return HealthCheckResult(ok = false, latencyMs = 0L, message = lastError)
    }
}

/**
 * SocketFactory that tunnels every connection through the local loopback SOCKS5 server
 * using ATYP_DOMAIN (0x03) so the remote SSH server resolves DNS instead of the local OS.
 * Never connects directly to the target host.
 */
internal class Socks5DomainSocketFactory(
    private val socksPort: Int
) : SocketFactory() {

    override fun createSocket(): Socket = Socks5TunnelSocket(socksPort)

    override fun createSocket(host: String, port: Int): Socket =
        Socks5TunnelSocket(socksPort).apply {
            connect(InetSocketAddress.createUnresolved(host, port), DEFAULT_CONNECT_TIMEOUT_MS)
        }

    override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        createSocket(host, port)

    override fun createSocket(host: InetAddress, port: Int): Socket =
        Socks5TunnelSocket(socksPort).apply {
            connect(InetSocketAddress(host, port), DEFAULT_CONNECT_TIMEOUT_MS)
        }

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        createSocket(address, port)

    companion object {
        private const val DEFAULT_CONNECT_TIMEOUT_MS = 8_000
    }
}

private class Socks5TunnelSocket(
    private val socksPort: Int
) : Socket() {

    override fun connect(endpoint: SocketAddress) {
        connect(endpoint, 8_000)
    }

    override fun connect(endpoint: SocketAddress, timeout: Int) {
        val target = endpoint as? InetSocketAddress
            ?: throw IOException("Unsupported endpoint address for SOCKS5 tunnel.")
        val targetHost = target.hostString
            ?: throw IOException("Missing hostname for SOCKS5 tunnel.")
        val targetPort = target.port
        val hostBytes = targetHost.toByteArray(StandardCharsets.US_ASCII)
        if (hostBytes.isEmpty() || hostBytes.size > 255) {
            throw IOException("Invalid hostname length for SOCKS5 tunnel.")
        }

        val effectiveTimeout = if (timeout > 0) timeout else 8_000
        super.connect(InetSocketAddress("127.0.0.1", socksPort), effectiveTimeout)
        soTimeout = effectiveTimeout

        val out = getOutputStream()
        val input = getInputStream()

        // Greeting: VER=5, NMETHODS=1, NO AUTH (0x00)
        out.write(byteArrayOf(0x05, 0x01, 0x00))
        out.flush()
        val greeting = readFully(input, 2)
        if ((greeting[0].toInt() and 0xFF) != 0x05 || (greeting[1].toInt() and 0xFF) != 0x00) {
            throw IOException("Local SOCKS5 bridge rejected handshake.")
        }

        // CONNECT with ATYP_DOMAIN (0x03)
        val req = ByteArray(7 + hostBytes.size)
        req[0] = 0x05
        req[1] = 0x01 // CONNECT
        req[2] = 0x00 // RSV
        req[3] = 0x03 // ATYP_DOMAIN
        req[4] = hostBytes.size.toByte()
        System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
        req[5 + hostBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
        req[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
        out.write(req)
        out.flush()

        val header = readFully(input, 4)
        if ((header[0].toInt() and 0xFF) != 0x05) {
            throw IOException("Invalid SOCKS5 reply version.")
        }
        val rep = header[1].toInt() and 0xFF
        if (rep != 0x00) {
            throw IOException("SOCKS5 CONNECT failed (reply=0x${rep.toString(16)}).")
        }
        when (header[3].toInt() and 0xFF) {
            0x01 -> readFully(input, 6) // IPv4 (4) + port (2)
            0x03 -> {
                val len = input.read()
                if (len < 0) throw IOException("Truncated SOCKS5 domain reply.")
                readFully(input, len + 2)
            }
            0x04 -> readFully(input, 18) // IPv6 (16) + port (2)
            else -> throw IOException("Unsupported SOCKS5 reply address type.")
        }
    }

    private fun readFully(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var pos = 0
        while (pos < count) {
            val n = input.read(buf, pos, count - pos)
            if (n == -1) throw IOException("Unexpected EOF during SOCKS5 handshake.")
            pos += n
        }
        return buf
    }
}

