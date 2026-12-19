package com.example.config

import com.squareup.moshi.JsonClass

/**
 * All VPN connection modes presented in the Connection Mode selector.
 * `isEngineImplemented` accurately reflects whether a real, verified runtime
 * engine is bundled in this build (never fake-connects unbundled native cores).
 */
enum class ConnectionMode(
    val wireType: String,
    val displayName: String,
    val subtitle: String,
    val isEngineImplemented: Boolean,
    val engineBadge: String,
    val requiredCoreHint: String? = null
) {
    SSH(
        wireType = "ssh",
        displayName = "SSH",
        subtitle = "Secure Shell tunneling (Direct, Proxy, TLS, WebSocket)",
        isEngineImplemented = true,
        engineBadge = "Live Engine"
    ),
    EDGE_SSH(
        wireType = "edge-ssh",
        displayName = "Edge SSH",
        subtitle = "SSH over HTTP CONNECT with optional TLS and independent SNI & HTTP Host",
        isEngineImplemented = true,
        engineBadge = "Live Engine"
    ),
    XRAY(
        wireType = "xray",
        displayName = "Xray",
        subtitle = "VLESS, VMess, Trojan and Shadowsocks",
        isEngineImplemented = false,
        engineBadge = "Config Ready",
        requiredCoreHint = "Xray-core native binary"
    ),
    OPENVPN(
        wireType = "openvpn",
        displayName = "OpenVPN",
        subtitle = "Import and manage .ovpn profiles",
        isEngineImplemented = false,
        engineBadge = "Config Ready",
        requiredCoreHint = "OpenVPN native core"
    ),
    WIREGUARD(
        wireType = "wireguard",
        displayName = "WireGuard",
        subtitle = "Import a WireGuard .conf tunnel",
        isEngineImplemented = false,
        engineBadge = "Config Ready",
        requiredCoreHint = "wireguard-go native library"
    ),
    AMNEZIA_WG(
        wireType = "amneziawg",
        displayName = "AmneziaWG",
        subtitle = "Import an obfuscated AmneziaWG .conf tunnel",
        isEngineImplemented = false,
        engineBadge = "Config Ready",
        requiredCoreHint = "AmneziaWG native library"
    ),
    UDP_CUSTOM(
        wireType = "udp-custom",
        displayName = "UDP Custom",
        subtitle = "SSH over a UDP tunnel (udp_custom server)",
        isEngineImplemented = false,
        engineBadge = "Config Ready",
        requiredCoreHint = "udp_custom native client"
    ),
    QUIC_STORM(
        wireType = "quicstorm",
        displayName = "QUICStorm",
        subtitle = "QUIC over DNS tunneling",
        isEngineImplemented = false,
        engineBadge = "Config Ready",
        requiredCoreHint = "QUICStorm native core"
    ),
    SSH_XHTTP(
        wireType = "ssh-xhttp",
        displayName = "SSH over XHTTP",
        subtitle = "SSH through CDNs without WebSocket",
        isEngineImplemented = false,
        engineBadge = "Config Ready",
        requiredCoreHint = "XHTTP framing core"
    ),
    ECLIPSE(
        wireType = "eclipse",
        displayName = "ECLIPSE",
        subtitle = "SSH over ECLIPSE",
        isEngineImplemented = false,
        engineBadge = "Config Ready",
        requiredCoreHint = "ECLIPSE native transport"
    ),
    SSH_STRIPE(
        wireType = "ssh-stripe",
        displayName = "SSH Stripe",
        subtitle = "SSH over rotating striped WebSockets",
        isEngineImplemented = false,
        engineBadge = "Config Ready",
        requiredCoreHint = "Striped WS mux engine"
    ),
    ETHERNOVA(
        wireType = "ethernova",
        displayName = "EtherNova",
        subtitle = "ethernova-compatible VPN tunneling",
        isEngineImplemented = false,
        engineBadge = "Config Ready",
        requiredCoreHint = "EtherNova native core"
    ),
    SLOW_DNS(
        wireType = "slowdns",
        displayName = "SlowDNS",
        subtitle = "DNS tunneling with SSH or Xray",
        isEngineImplemented = false,
        engineBadge = "Config Ready",
        requiredCoreHint = "dnstt native DNS tunnel core"
    );

    companion object {
        fun fromWireType(value: String?): ConnectionMode? {
            return entries.firstOrNull { it.wireType.equals(value?.trim(), ignoreCase = true) }
        }
    }
}

enum class SshConnectionMethod(
    val wireType: String,
    val displayName: String,
    val usesTls: Boolean,
    val usesProxy: Boolean,
    val usesWebSocket: Boolean
) {
    DIRECT("direct", "Direct", usesTls = false, usesProxy = false, usesWebSocket = false),
    HTTP_PROXY("http-proxy", "HTTP proxy", usesTls = false, usesProxy = true, usesWebSocket = false),
    TLS_PROXY("tls-proxy", "TLS proxy", usesTls = true, usesProxy = true, usesWebSocket = false),
    TLS_STUNNEL("tls-stunnel", "TLS (stunnel)", usesTls = true, usesProxy = false, usesWebSocket = false),
    WEBSOCKET("websocket", "WebSocket", usesTls = false, usesProxy = false, usesWebSocket = true),
    WEBSOCKET_TLS("websocket-tls", "WebSocket (TLS)", usesTls = true, usesProxy = false, usesWebSocket = true);

    companion object {
        fun fromWireType(value: String?): SshConnectionMethod {
            return entries.firstOrNull { it.wireType.equals(value?.trim(), ignoreCase = true) } ?: DIRECT
        }
    }
}

enum class TlsVersionOption(
    val wireType: String,
    val displayName: String,
    val protocols: Array<String>
) {
    BOTH("both", "Both (default)", arrayOf("TLSv1.3", "TLSv1.2")),
    TLS_1_2("tls1.2", "TLS 1.2", arrayOf("TLSv1.2")),
    TLS_1_3("tls1.3", "TLS 1.3", arrayOf("TLSv1.3"));

    companion object {
        fun fromWireType(value: String?): TlsVersionOption {
            return entries.firstOrNull { it.wireType.equals(value?.trim(), ignoreCase = true) } ?: BOTH
        }
    }
}

enum class AlpnOption(
    val wireType: String,
    val displayName: String,
    val protocols: Array<String>
) {
    DEFAULT("default", "Default", emptyArray()),
    H2("h2", "h2", arrayOf("h2")),
    HTTP_1_1("http/1.1", "http/1.1", arrayOf("http/1.1")),
    H2_HTTP_1_1("h2,http/1.1", "h2, http/1.1", arrayOf("h2", "http/1.1"));

    companion object {
        fun fromWireType(value: String?): AlpnOption {
            return entries.firstOrNull { it.wireType.equals(value?.trim(), ignoreCase = true) } ?: DEFAULT
        }
    }
}

enum class V2RayProtocol(val wireType: String, val displayName: String) {
    VLESS("vless", "VLESS"),
    VMESS("vmess", "VMess"),
    TROJAN("trojan", "Trojan"),
    SHADOWSOCKS("shadowsocks", "Shadowsocks");

    companion object {
        fun fromWireType(value: String?): V2RayProtocol {
            return entries.firstOrNull { it.wireType.equals(value?.trim(), ignoreCase = true) } ?: VLESS
        }
    }
}

enum class V2RayNetwork(val wireType: String, val displayName: String) {
    TCP("tcp", "TCP"),
    WEBSOCKET("ws", "WebSocket"),
    GRPC("grpc", "gRPC"),
    HTTP_UPGRADE("httpupgrade", "HTTPUpgrade"),
    XHTTP("xhttp", "XHTTP");

    companion object {
        fun fromWireType(value: String?): V2RayNetwork {
            val normalized = value?.trim()?.lowercase()
            return when (normalized) {
                "websocket", "ws" -> WEBSOCKET
                "grpc" -> GRPC
                "httpupgrade", "http-upgrade" -> HTTP_UPGRADE
                "xhttp", "splithttp" -> XHTTP
                else -> TCP
            }
        }
    }
}

enum class V2RayHeaderType(val wireType: String, val displayName: String) {
    NONE("none", "None"),
    HTTP("http", "HTTP");

    companion object {
        fun fromWireType(value: String?): V2RayHeaderType {
            return if (value?.trim().equals("http", ignoreCase = true)) HTTP else NONE
        }
    }
}

enum class V2RaySecurity(val wireType: String, val displayName: String) {
    NONE("none", "No TLS"),
    TLS("tls", "TLS"),
    REALITY("reality", "Reality");

    companion object {
        fun fromWireType(value: String?): V2RaySecurity {
            return when (value?.trim()?.lowercase()) {
                "tls" -> TLS
                "reality" -> REALITY
                else -> NONE
            }
        }
    }
}

@JsonClass(generateAdapter = true)
data class V2RayConfig(
    val protocol: String = V2RayProtocol.VLESS.wireType,
    val address: String = "",
    val port: Int = 443,
    val userId: String = "",
    val flow: String = "",
    val encryption: String = "none",
    val network: String = V2RayNetwork.TCP.wireType,
    val headerType: String = V2RayHeaderType.NONE.wireType,
    val security: String = V2RaySecurity.TLS.wireType,
    val sni: String = "",
    val fingerprint: String = "",
    val alpn: String = "",
    val wsPath: String = "/",
    val hostHeader: String = "",
    val grpcServiceName: String = "",
    val realityPublicKey: String = "",
    val realityShortId: String = "",
    val allowInsecureWithPin: Boolean = false,
    val certPinSha256: String = "",
    val connectionMethod: String = SshConnectionMethod.DIRECT.wireType,
    val customPayloadEnabled: Boolean = false,
    val customPayloadTemplate: String = ""
)

enum class SlowDnsEngine(val wireType: String, val displayName: String) {
    SSH("ssh", "SSH"),
    XRAY("xray", "Xray (V2Ray)");

    companion object {
        fun fromWireType(value: String?): SlowDnsEngine {
            return if (value?.trim().equals("xray", ignoreCase = true)) XRAY else SSH
        }
    }
}

enum class SlowDnsResolverType(val wireType: String, val displayName: String, val hint: String) {
    UDP("udp", "UDP", "Enter a DNS IPv4 address (e.g., 1.1.1.1 or 8.8.8.8)."),
    DOT("dot", "DoT", "Enter a TLS resolver hostname or IP (port 853). Example: dns.google"),
    DOH("doh", "DoH", "Enter a full HTTPS URL. Example: https://dns.google/dns-query");

    companion object {
        fun fromWireType(value: String?): SlowDnsResolverType {
            return entries.firstOrNull { it.wireType.equals(value?.trim(), ignoreCase = true) } ?: DOH
        }
    }
}

@JsonClass(generateAdapter = true)
data class SlowDnsConfig(
    val engine: String = SlowDnsEngine.SSH.wireType,
    val resolverType: String = SlowDnsResolverType.DOH.wireType,
    val dnsResolver: String = "",
    val tunnelDomain: String = "",
    val serverPublicKey: String = ""
)

@JsonClass(generateAdapter = true)
data class EclipseConfig(
    val address: String = "",
    val port: Int = 443,
    val passphrase: String = "",
    val hostHeader: String = "",
    val useTls: Boolean = true,
    val sni: String = "",
    val tlsVersion: String = TlsVersionOption.BOTH.wireType,
    val alpn: String = AlpnOption.DEFAULT.wireType,
    val wsPath: String = "/",
    val certPinSha256: String = ""
)
