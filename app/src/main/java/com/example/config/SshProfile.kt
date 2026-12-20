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
    val connectionMode: String = ConnectionMode.SSH.wireType,
    val remarks: String = "",
    val host: String = "",
    val port: Int = 22,
    // Edge SSH separates the public TLS endpoint from the SSH service destination.
    val sshHost: String? = null,
    val sshPort: Int = 22,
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
    val disallowedPackages: List<String> = emptyList(),
    // Expanded SSH transport options (schema v2; all defaulted for v0/v1 backward compatibility)
    val connectionMethod: String = SshConnectionMethod.DIRECT.wireType,
    val proxyHost: String? = null,
    val proxyPort: Int? = null,
    val wsPath: String? = null,
    val wsHostHeader: String? = null,
    val tlsVersion: String = TlsVersionOption.BOTH.wireType,
    val alpn: String = AlpnOption.DEFAULT.wireType,
    val certPinSha256: String? = null,
    val allowInsecureWithPin: Boolean = false,
    val separateSniHost: Boolean = false,
    val customPayloadEnabled: Boolean = false,
    // Config-ready sub-schemas for multi-protocol modes (never fake-connected)
    val v2rayConfig: V2RayConfig? = null,
    val slowDnsConfig: SlowDnsConfig? = null,
    val eclipseConfig: EclipseConfig? = null,
    val rawConfigText: String? = null,
    // Granular lock policy (empty list with isLocked=true means legacy full lock)
    val lockedFields: List<String> = emptyList(),
    // Optional Edge SSH metadata fields (stored only; raw packet spoofing is not active on non-root sockets)
    val edgeFakeSni: String? = null,
    val edgeFakeTtl: Int? = null
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
    }

    val resolvedMode: ConnectionMode
        get() = ConnectionMode.fromWireType(connectionMode) ?: ConnectionMode.SSH

    val resolvedMethod: SshConnectionMethod
        get() = SshConnectionMethod.fromWireType(connectionMethod)

    val effectiveTlsEnabled: Boolean
        get() = if (resolvedMode == ConnectionMode.EDGE_SSH) {
            // Edge SSH TLS is controlled by its own TLS setting/type.
            // Ignore legacy WebSocket-TLS method values on imported profiles.
            tlsEnabled || type.equals(ProtocolType.SSH_TLS.wireType, ignoreCase = true)
        } else {
            tlsEnabled ||
                type.equals(ProtocolType.SSH_TLS.wireType, ignoreCase = true) ||
                resolvedMethod.usesTls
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
    val connectionMode: ConnectionMode
        get() = config.resolvedMode

    val protocolType: ProtocolType
        get() = if (config.effectiveTlsEnabled) {
            ProtocolType.SSH_TLS
        } else {
            ProtocolType.SSH_TCP
        }

    fun modeBadgeLabel(): String = when (connectionMode) {
        ConnectionMode.SSH -> when (config.resolvedMethod) {
            SshConnectionMethod.DIRECT -> if (config.tlsEnabled) "SSH + TLS" else "SSH"
            SshConnectionMethod.HTTP_PROXY -> "SSH + HTTP Proxy"
            SshConnectionMethod.TLS_PROXY -> "SSH + TLS Proxy"
            SshConnectionMethod.TLS_STUNNEL -> "SSH + TLS (stunnel)"
            SshConnectionMethod.WEBSOCKET -> "SSH + WS"
            SshConnectionMethod.WEBSOCKET_TLS -> "SSH + WS/TLS"
        }
        else -> connectionMode.displayName
    }

    val lockedFields: List<String>
        get() = config.lockedFields

    fun isFieldLocked(field: ConfigLockField): Boolean =
        ConfigLockField.isFieldLocked(field, isLocked, config.lockedFields)

    val isFullyLocked: Boolean
        get() = ConfigLockField.isFullyLocked(isLocked, config.lockedFields)

    val isReExportBlocked: Boolean
        get() = isLocked && (
            config.lockedFields.isEmpty() ||
                ConfigLockField.isFieldLocked(ConfigLockField.RE_EXPORT, isLocked, config.lockedFields)
            )

    fun displayTitle(): String = if (isFullyLocked) {
        "Locked configuration"
    } else {
        val fallback = when (connectionMode) {
            ConnectionMode.XRAY -> {
                val v = config.v2rayConfig
                if (v != null && v.address.isNotBlank()) "${v.address}:${v.port}" else "Xray Profile"
            }
            ConnectionMode.ECLIPSE -> {
                val e = config.eclipseConfig
                if (e != null && e.address.isNotBlank()) "${e.address}:${e.port}" else "ECLIPSE Profile"
            }
            ConnectionMode.SLOW_DNS -> {
                val s = config.slowDnsConfig
                if (s != null && s.tunnelDomain.isNotBlank()) s.tunnelDomain else "SlowDNS Profile"
            }
            else -> if (config.host.isNotBlank()) "${config.host}:${config.port}" else connectionMode.displayName
        }
        config.remarks.ifBlank { fallback }
    }

    fun displaySubtitle(): String = if (isFullyLocked) {
        "${modeBadgeLabel()} • Protected metadata"
    } else if (isFieldLocked(ConfigLockField.SERVER_HOST_PORT) || isFieldLocked(ConfigLockField.CREDENTIALS)) {
        val lockedCount = config.lockedFields.size
        "${modeBadgeLabel()} • $lockedCount feature(s) locked by creator"
    } else {
        when (connectionMode) {
            ConnectionMode.XRAY -> {
                val v = config.v2rayConfig
                val proto = V2RayProtocol.fromWireType(v?.protocol).displayName
                val net = V2RayNetwork.fromWireType(v?.network).displayName
                "$proto • $net • Config ready (core not bundled)"
            }
            ConnectionMode.SLOW_DNS -> {
                val s = config.slowDnsConfig
                val eng = SlowDnsEngine.fromWireType(s?.engine).displayName
                val res = SlowDnsResolverType.fromWireType(s?.resolverType).displayName
                "SlowDNS ($eng / $res) • Config ready"
            }
            ConnectionMode.ECLIPSE -> {
                val e = config.eclipseConfig
                val transport = if (e?.useTls != false) "WS/TLS" else "WS"
                "${e?.address.orEmpty().ifBlank { "unconfigured" }}:${e?.port ?: 443} • $transport"
            }
            ConnectionMode.OPENVPN, ConnectionMode.WIREGUARD, ConnectionMode.AMNEZIA_WG -> {
                val lines = config.rawConfigText?.lines()?.count { it.isNotBlank() } ?: 0
                "${connectionMode.displayName} • $lines config lines • Config ready"
            }
            ConnectionMode.SSH, ConnectionMode.EDGE_SSH -> {
                "${modeBadgeLabel()} • ${config.sshUsername}@${config.host}:${config.port}"
            }
            else -> {
                val endpoint = if (config.host.isNotBlank()) "${config.host}:${config.port}" else "Not configured"
                "${connectionMode.displayName} • $endpoint • Config ready"
            }
        }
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
            protocol = "SSH Direct / HTTP Proxy / TLS Proxy",
            tcp = "Supported",
            udp = "Unsupported",
            ipv4 = "Supported",
            ipv6 = "Blocked (leak guard)",
            dns = "DNS-over-TCP (port 53)",
            status = "Implemented",
            notes = "Pure-Java JSch 2.28.9 over VpnService-protected sockets. Supports HTTP CONNECT proxy handshakes and bounded prelude templates."
        ),
        CapabilityRow(
            protocol = "SSH over TLS (stunnel) + Pinning",
            tcp = "Supported",
            udp = "Unsupported",
            ipv4 = "Supported",
            ipv6 = "Blocked (leak guard)",
            dns = "DNS-over-TCP (port 53)",
            status = "Implemented",
            notes = "Strict platform TLS verification with selectable TLS version (1.2/1.3), ALPN (h2/http/1.1), SNI routing name, and optional SHA-256 leaf-cert pin."
        ),
        CapabilityRow(
            protocol = "SSH over WebSocket, Edge SSH & ECLIPSE (WS/TLS)",
            tcp = "Supported",
            udp = "Unsupported",
            ipv4 = "Supported",
            ipv6 = "Blocked (leak guard)",
            dns = "DNS-over-TCP (port 53)",
            status = "Implemented",
            notes = "RFC 6455 binary WebSocket client framing SSH over protected TCP or TLS sockets, supporting distinct SNI and HTTP Host headers plus custom paths."
        ),
        CapabilityRow(
            protocol = "Xray (VLESS / VMess / Trojan / Shadowsocks)",
            tcp = "Config only",
            udp = "Config only",
            ipv4 = "Config only",
            ipv6 = "Config only",
            dns = "Config only",
            status = "Core not bundled",
            notes = "Full encrypted editor and share-link parser (vless://, vmess://, trojan://, ss://) included. Requires an ABI-audited Xray-core binary before live connections."
        ),
        CapabilityRow(
            protocol = "OpenVPN / WireGuard / AmneziaWG",
            tcp = "Config only",
            udp = "Config only",
            ipv4 = "Config only",
            ipv6 = "Config only",
            dns = "Config only",
            status = "Core not bundled",
            notes = "Stores encrypted .ovpn and .conf profiles. Live tunneling requires bundling their respective native engines."
        ),
        CapabilityRow(
            protocol = "SlowDNS / UDP Custom / QUICStorm / XHTTP / Stripe / EtherNova",
            tcp = "Config only",
            udp = "Config only",
            ipv4 = "Config only",
            ipv6 = "Config only",
            dns = "Config only",
            status = "Core not bundled",
            notes = "Configuration screens and Keystore-encrypted storage are available; native transport binaries are not bundled in this build."
        )
    )
}
