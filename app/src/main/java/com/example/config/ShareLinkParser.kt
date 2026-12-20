package com.example.config

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

data class ParsedShareLink(
    val remarks: String,
    val config: V2RayConfig
)

sealed class ShareLinkResult {
    data class Success(val value: ParsedShareLink) : ShareLinkResult()
    data class Error(val message: String) : ShareLinkResult()
}

/**
 * Bounded, pure-Kotlin parser for V2Ray/Xray share URIs:
 * - vless://uuid@host:port?params#remark
 * - vmess://<base64-json>
 * - trojan://password@host:port?params#remark
 * - ss://<base64-userinfo>@host:port#remark  or  ss://<base64(method:password@host:port)>#remark
 *
 * Security invariants:
 * - Never echoes credentials, UUIDs, passwords, or raw tokens in error messages.
 * - Rejects oversized input, control characters, and invalid ports.
 */
object ShareLinkParser {
    private const val MAX_LINK_LENGTH = 8 * 1024
    private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val mapAdapter = moshi.adapter(Map::class.java)

    fun parse(rawInput: String): ShareLinkResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return ShareLinkResult.Error("Paste a vmess://, vless://, trojan://, or ss:// link.")
        }
        if (trimmed.length > MAX_LINK_LENGTH) {
            return ShareLinkResult.Error("Link exceeds maximum allowed length.")
        }
        if (trimmed.any { it == '\u0000' || it == '\r' || it == '\n' }) {
            return ShareLinkResult.Error("Link contains invalid control characters.")
        }

        val lower = trimmed.lowercase()
        return when {
            lower.startsWith("vless://") -> parseVlessOrTrojan(trimmed, V2RayProtocol.VLESS)
            lower.startsWith("trojan://") -> parseVlessOrTrojan(trimmed, V2RayProtocol.TROJAN)
            lower.startsWith("vmess://") -> parseVmess(trimmed.substring(8))
            lower.startsWith("ss://") -> parseShadowsocks(trimmed)
            else -> ShareLinkResult.Error("Unsupported scheme. Expected vmess://, vless://, trojan://, or ss://.")
        }
    }

    private fun parseVlessOrTrojan(link: String, protocol: V2RayProtocol): ShareLinkResult {
        val uri = try {
            URI(link)
        } catch (_: Exception) {
            return ShareLinkResult.Error("Malformed ${protocol.displayName} link syntax.")
        }
        val host = uri.host?.trim().orEmpty()
        val port = uri.port
        val userInfo = uri.rawUserInfo?.let { decodeComponent(it) }.orEmpty()
        if (host.isEmpty() || !ProfileValidator.isValidEndpointHost(host)) {
            return ShareLinkResult.Error("${protocol.displayName} link has a missing or invalid server host.")
        }
        if (port !in 1..65535) {
            return ShareLinkResult.Error("${protocol.displayName} link has a missing or invalid port.")
        }
        if (userInfo.isBlank()) {
            return ShareLinkResult.Error("${protocol.displayName} link is missing its user ID or password.")
        }

        val params = parseQuery(uri.rawQuery)
        val remark = uri.rawFragment?.let { decodeComponent(it) }.orEmpty().take(ProfileValidator.MAX_REMARKS_LENGTH)
        val securityParam = params["security"]?.lowercase()
            ?: if (protocol == V2RayProtocol.TROJAN) "tls" else "none"
        val networkParam = params["type"] ?: "tcp"
        val headerType = params["headerType"] ?: "none"
        val pin = params["pinnedPeerCertificateSha256"] ?: params["pinSHA256"] ?: ""

        val cfg = V2RayConfig(
            protocol = protocol.wireType,
            address = host,
            port = port,
            userId = userInfo,
            flow = params["flow"].orEmpty(),
            encryption = params["encryption"]?.ifBlank { "none" } ?: "none",
            network = V2RayNetwork.fromWireType(networkParam).wireType,
            headerType = V2RayHeaderType.fromWireType(headerType).wireType,
            security = V2RaySecurity.fromWireType(securityParam).wireType,
            sni = params["sni"] ?: params["peer"] ?: "",
            fingerprint = params["fp"].orEmpty(),
            alpn = params["alpn"].orEmpty(),
            wsPath = params["path"]?.ifBlank { "/" } ?: "/",
            hostHeader = params["host"].orEmpty(),
            grpcServiceName = params["serviceName"].orEmpty(),
            realityPublicKey = params["pbk"].orEmpty(),
            realityShortId = params["sid"].orEmpty(),
            certPinSha256 = pin,
            allowInsecureWithPin = (params["allowInsecure"] == "1" || params["insecure"] == "1") && pin.isNotBlank()
        )
        return ShareLinkResult.Success(ParsedShareLink(remarks = remark, config = cfg))
    }

    private fun parseVmess(encodedBody: String): ShareLinkResult {
        val decoded = decodeFlexibleBase64(encodedBody)
            ?: return ShareLinkResult.Error("VMess link body is not valid Base64.")
        val json = String(decoded, StandardCharsets.UTF_8)
        val map = try {
            @Suppress("UNCHECKED_CAST")
            mapAdapter.fromJson(json) as? Map<String, Any?>
        } catch (_: Exception) {
            return ShareLinkResult.Error("VMess link JSON is malformed.")
        } ?: return ShareLinkResult.Error("VMess link JSON must be an object.")

        val address = map["add"]?.toString()?.trim().orEmpty()
        val port = when (val p = map["port"]) {
            is Number -> p.toInt()
            is String -> p.trim().toIntOrNull() ?: 0
            else -> 0
        }
        val userId = map["id"]?.toString()?.trim().orEmpty()
        if (address.isEmpty() || !ProfileValidator.isValidEndpointHost(address)) {
            return ShareLinkResult.Error("VMess link has a missing or invalid server address.")
        }
        if (port !in 1..65535) {
            return ShareLinkResult.Error("VMess link has an invalid port.")
        }
        if (userId.isEmpty()) {
            return ShareLinkResult.Error("VMess link is missing its UUID.")
        }

        val net = map["net"]?.toString().orEmpty()
        val tls = map["tls"]?.toString().orEmpty()
        val remark = map["ps"]?.toString().orEmpty().take(ProfileValidator.MAX_REMARKS_LENGTH)
        val cfg = V2RayConfig(
            protocol = V2RayProtocol.VMESS.wireType,
            address = address,
            port = port,
            userId = userId,
            encryption = map["scy"]?.toString()?.ifBlank { "auto" } ?: "auto",
            network = V2RayNetwork.fromWireType(net).wireType,
            headerType = V2RayHeaderType.fromWireType(map["type"]?.toString()).wireType,
            security = if (tls.equals("tls", ignoreCase = true)) V2RaySecurity.TLS.wireType else V2RaySecurity.NONE.wireType,
            sni = map["sni"]?.toString().orEmpty(),
            fingerprint = map["fp"]?.toString().orEmpty(),
            alpn = map["alpn"]?.toString().orEmpty(),
            wsPath = map["path"]?.toString()?.ifBlank { "/" } ?: "/",
            hostHeader = map["host"]?.toString().orEmpty()
        )
        return ShareLinkResult.Success(ParsedShareLink(remarks = remark, config = cfg))
    }

    private fun parseShadowsocks(link: String): ShareLinkResult {
        val withoutScheme = link.substring(5)
        val hashIdx = withoutScheme.indexOf('#')
        val remark = if (hashIdx >= 0) {
            decodeComponent(withoutScheme.substring(hashIdx + 1)).take(ProfileValidator.MAX_REMARKS_LENGTH)
        } else ""
        val mainPart = if (hashIdx >= 0) withoutScheme.substring(0, hashIdx) else withoutScheme
        val cleanedMain = mainPart.substringBefore('?')

        val atIdx = cleanedMain.lastIndexOf('@')
        val (method, password, host, port) = if (atIdx > 0) {
            // SIP002: ss://base64(method:password)@host:port
            val userPart = cleanedMain.substring(0, atIdx)
            val hostPort = cleanedMain.substring(atIdx + 1)
            val decodedUser = decodeFlexibleBase64(userPart)?.let { String(it, StandardCharsets.UTF_8) }
                ?: decodeComponent(userPart)
            val colon = decodedUser.indexOf(':')
            if (colon <= 0) return ShareLinkResult.Error("Shadowsocks link is missing cipher method or password.")
            val hpColon = hostPort.lastIndexOf(':')
            if (hpColon <= 0) return ShareLinkResult.Error("Shadowsocks link is missing port.")
            ShadowsocksParts(
                method = decodedUser.substring(0, colon),
                password = decodedUser.substring(colon + 1),
                host = hostPort.substring(0, hpColon).trim('[', ']'),
                port = hostPort.substring(hpColon + 1).toIntOrNull() ?: 0
            )
        } else {
            // Legacy: ss://base64(method:password@host:port)
            val decoded = decodeFlexibleBase64(cleanedMain)?.let { String(it, StandardCharsets.UTF_8) }
                ?: return ShareLinkResult.Error("Shadowsocks link Base64 could not be decoded.")
            val decAt = decoded.lastIndexOf('@')
            if (decAt <= 0) return ShareLinkResult.Error("Malformed legacy Shadowsocks link.")
            val userPart = decoded.substring(0, decAt)
            val hostPort = decoded.substring(decAt + 1)
            val colon = userPart.indexOf(':')
            val hpColon = hostPort.lastIndexOf(':')
            if (colon <= 0 || hpColon <= 0) return ShareLinkResult.Error("Malformed Shadowsocks server details.")
            ShadowsocksParts(
                method = userPart.substring(0, colon),
                password = userPart.substring(colon + 1),
                host = hostPort.substring(0, hpColon).trim('[', ']'),
                port = hostPort.substring(hpColon + 1).toIntOrNull() ?: 0
            )
        }

        if (host.isEmpty() || !ProfileValidator.isValidEndpointHost(host)) {
            return ShareLinkResult.Error("Shadowsocks link has an invalid server host.")
        }
        if (port !in 1..65535) {
            return ShareLinkResult.Error("Shadowsocks link has an invalid port.")
        }
        if (method.isBlank() || password.isBlank()) {
            return ShareLinkResult.Error("Shadowsocks link is missing method or password.")
        }

        return ShareLinkResult.Success(
            ParsedShareLink(
                remarks = remark,
                config = V2RayConfig(
                    protocol = V2RayProtocol.SHADOWSOCKS.wireType,
                    address = host,
                    port = port,
                    userId = password,
                    encryption = method,
                    security = V2RaySecurity.NONE.wireType,
                    network = V2RayNetwork.TCP.wireType
                )
            )
        )
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = mutableMapOf<String, String>()
        rawQuery.split('&').forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val key = decodeComponent(pair.substring(0, eq))
                val value = decodeComponent(pair.substring(eq + 1))
                if (key.isNotBlank()) result[key] = value
            }
        }
        return result
    }

    private fun decodeComponent(value: String): String {
        return runCatching {
            URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrDefault(value)
    }

    private fun decodeFlexibleBase64(input: String): ByteArray? {
        val cleaned = input.trim().replace("\n", "").replace("\r", "")
        val padded = when (cleaned.length % 4) {
            2 -> "$cleaned=="
            3 -> "$cleaned="
            else -> cleaned
        }
        return runCatching { Base64.getDecoder().decode(padded) }
            .recoverCatching { Base64.getUrlDecoder().decode(padded) }
            .getOrNull()
    }

    private data class ShadowsocksParts(
        val method: String,
        val password: String,
        val host: String,
        val port: Int
    )
}
