package com.example.config

import com.squareup.moshi.JsonClass

enum class ProtocolType(
    val wireType: String,
    val displayName: String,
    val isImplemented: Boolean
) {
    SSH_TCP("ssh", "SSH (TCP)", true),
    SSH_TLS("ssh-tls", "SSH over TLS (TCP)", true);

    companion object {
        fun fromWireType(value: String?): ProtocolType? {
            return entries.firstOrNull { it.wireType.equals(value?.trim(), ignoreCase = true) }
        }
    }
}

@JsonClass(generateAdapter = true)
data class SshProfileConfig(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val type: String = ProtocolType.SSH_TCP.wireType,
    val remarks: String = "",
    val host: String = "",
    val port: Int = 22,
    val sshUsername: String = "",
    val sshPassword: String = "",
    val payloadHost: String? = null,
    val tlsEnabled: Boolean = false,
    val tlsServerName: String? = null,
    val pinnedHostKeySha256: String? = null,
    val remoteDnsHost: String = "1.1.1.1",
    val connectTimeoutSeconds: Int = 15,
    val keepAliveIntervalSeconds: Int = 25,
    val mtu: Int = 1400,
    val disallowedPackages: List<String> = emptyList()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

/**
 * Persisted metadata wrapper separating access-control metadata from sensitive fields.
 * For locked profiles, sensitive fields remain masked in normal UI flows.
 */
data class StoredProfile(
    val id: String,
    val config: SshProfileConfig,
    val isLocked: Boolean = false,
    val isDeviceBound: Boolean = false,
    val expiresAtUtcEpochMs: Long? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val updatedAtEpochMs: Long = System.currentTimeMillis()
) {
    val protocolType: ProtocolType
        get() = if (config.tlsEnabled || config.type == ProtocolType.SSH_TLS.wireType) {
            ProtocolType.SSH_TLS
        } else {
            ProtocolType.SSH_TCP
        }

    fun displayTitle(): String = if (isLocked) {
        "Locked configuration"
    } else {
        config.remarks.ifBlank { "${config.host}:${config.port}" }
    }

    fun displaySubtitle(): String = if (isLocked) {
        "${protocolType.displayName} • Protected metadata"
    } else {
        "${config.sshUsername}@${config.host}:${config.port}"
    }

    fun isExpired(nowEpochMs: Long = System.currentTimeMillis()): Boolean {
        val exp = expiresAtUtcEpochMs ?: return false
        return nowEpochMs >= exp
    }
}

data class CapabilityRow(
    val protocol: String,
    val tcp: String,
    val udp: String,
    val ipv4: String,
    val ipv6: String,
    val dns: String,
    val status: String,
    val notes: String
)

object ProtocolCapabilities {
    val matrix: List<CapabilityRow> = listOf(
        CapabilityRow(
            protocol = "SSH TCP (direct-tcpip)",
            tcp = "Supported",
            udp = "Unsupported",
            ipv4 = "Supported",
            ipv6 = "Blocked (leak guard)",
            dns = "DNS-over-TCP (port 53)",
            status = "Implemented",
            notes = "Pure-Java JSch 2.28.9 + local SOCKS5 bridge. SOCKS5 UDP ASSOCIATE returns unsupported (0x07). Non-DNS UDP is dropped and counted."
        ),
        CapabilityRow(
            protocol = "SSH over TLS",
            tcp = "Supported",
            udp = "Unsupported",
            ipv4 = "Supported",
            ipv6 = "Blocked (leak guard)",
            dns = "DNS-over-TCP (port 53)",
            status = "Implemented (opt-in)",
            notes = "Requires a server endpoint that terminates TLS and forwards raw SSH. Strict certificate and hostname validation enabled by default."
        ),
        CapabilityRow(
            protocol = "SSH + HTTP Prelude",
            tcp = "Supported",
            udp = "Unsupported",
            ipv4 = "Supported",
            ipv6 = "Blocked (leak guard)",
            dns = "DNS-over-TCP (port 53)",
            status = "Implemented (opt-in)",
            notes = "Bounded template grammar ([host], [port], [crlf], [lf]). Requires a compatible HTTP-upgrading proxy before the SSH daemon."
        ),
        CapabilityRow(
            protocol = "VMess / VLESS / Trojan / Shadowsocks",
            tcp = "Not bundled",
            udp = "Not bundled",
            ipv4 = "Not bundled",
            ipv6 = "Not bundled",
            dns = "Not bundled",
            status = "Deferred",
            notes = "No unverified native Xray/sing-box binary is bundled. Requires a reproducibly built, ABI-audited native core before enabling."
        )
    )
}
