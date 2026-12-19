package com.example.tunnel

import com.example.logging.AppLogger
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

data class HealthCheckResult(
    val ok: Boolean,
    val latencyMs: Long,
    val statusCode: Int? = null,
    val message: String
)

/**
 * Runs an HTTPS-only health check strictly through the local loopback SOCKS5 bridge
 * (never over the direct network) with standard TLS certificate & hostname validation.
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

        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))
        val client = OkHttpClient.Builder()
            .proxy(proxy)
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
