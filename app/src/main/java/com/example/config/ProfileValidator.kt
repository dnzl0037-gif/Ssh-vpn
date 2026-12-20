package com.example.config

import com.squareup.moshi.JsonDataException
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.IOException
import java.nio.charset.StandardCharsets

data class ValidationIssue(
    val fieldPath: String,
    val message: String
)

sealed class ValidationResult<out T> {
    data class Valid<T>(val value: T) : ValidationResult<T>()
    data class Invalid(val issues: List<ValidationIssue>) : ValidationResult<Nothing>()
}

object ProfileValidator {
    const val MAX_CONFIG_JSON_BYTES = 48 * 1024
    const val MAX_SAVED_PROFILES = 100
    const val MAX_HOST_LENGTH = 253
    const val MAX_REMARKS_LENGTH = 80
    const val MAX_USERNAME_LENGTH = 128
    const val MAX_PASSWORD_LENGTH = 512
    const val MAX_PAYLOAD_TEMPLATE_LENGTH = 1024
    const val MAX_PAYLOAD_EXPANDED_BYTES = 2048
    const val MAX_RAW_CONFIG_CHARS = 32 * 1024
    const val MIN_MTU = 1280
    const val MAX_MTU = 1500
    const val MIN_TIMEOUT_SECONDS = 5
    const val MAX_TIMEOUT_SECONDS = 60

    private val allowedFields = setOf(
        "schemaVersion", "type", "connectionMode", "remarks", "host", "port",
        "sshHost", "sshPort",
        "sshUsername", "sshPassword", "payloadHost", "tlsEnabled",
        "tlsServerName", "pinnedHostKeySha256", "remoteDnsHost",
        "connectTimeoutSeconds", "keepAliveIntervalSeconds", "mtu",
        "disallowedPackages",
        // v2 SSH transport options
        "connectionMethod", "proxyHost", "proxyPort", "wsPath", "wsHostHeader",
        "tlsVersion", "alpn", "certPinSha256", "allowInsecureWithPin",
        "separateSniHost", "customPayloadEnabled",
        // v2 config-only mode payloads
        "v2rayConfig", "slowDnsConfig", "eclipseConfig", "rawConfigText",
        // granular export lock policy
        "lockedFields",
        // optional Edge SSH metadata
        "edgeFakeSni", "edgeFakeTtl"
    )

    private val allowedTokens = setOf("[host]", "[port]", "[crlf]", "[lf]")
    private val tokenRegex = Regex("""\[[a-zA-Z0-9_]+]""")
    private val hostnameRegex = Regex("""^[a-zA-Z0-9]([a-zA-Z0-9\-]{0,61}[a-zA-Z0-9])?(\.[a-zA-Z0-9]([a-zA-Z0-9\-]{0,61}[a-zA-Z0-9])?)*$""")
    private val ipv4Regex = Regex("""^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$""")
    private val sshSha256PinRegex = Regex("""^SHA256:[A-Za-z0-9+/=]{43,44}$""")
    private val certSha256HexRegex = Regex("""^([0-9a-fA-F]{2}:){31}[0-9a-fA-F]{2}$|^[0-9a-fA-F]{64}$""")
    private val packageNameRegex = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$""")

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val configAdapter = moshi.adapter(SshProfileConfig::class.java)
    private val mapAdapter = moshi.adapter(Map::class.java)

    fun toJson(config: SshProfileConfig): String {
        return configAdapter.indent("  ").toJson(config)
    }

    /**
     * Parses and validates a profile JSON string.
     * Supports explicit migration from legacy schemaVersion 0 (missing) and 1 -> 2.
     * Never echoes secret values in error messages.
     */
    fun parseAndValidateJson(rawJson: String): ValidationResult<SshProfileConfig> {
        val bytes = rawJson.toByteArray(StandardCharsets.UTF_8)
        if (bytes.isEmpty()) {
            return ValidationResult.Invalid(listOf(ValidationIssue("$", "Configuration JSON is empty.")))
        }
        if (bytes.size > MAX_CONFIG_JSON_BYTES) {
            return ValidationResult.Invalid(
                listOf(ValidationIssue("$", "Configuration exceeds maximum allowed size ($MAX_CONFIG_JSON_BYTES bytes)."))
            )
        }

        val rawMap = try {
            @Suppress("UNCHECKED_CAST")
            mapAdapter.fromJson(rawJson) as? Map<String, Any?>
        } catch (e: JsonDataException) {
            return ValidationResult.Invalid(listOf(ValidationIssue("$", "Invalid JSON structure.")))
        } catch (e: IOException) {
            return ValidationResult.Invalid(listOf(ValidationIssue("$", "Malformed JSON syntax.")))
        } ?: return ValidationResult.Invalid(listOf(ValidationIssue("$", "JSON root must be an object.")))

        val unknownKeys = rawMap.keys - allowedFields
        if (unknownKeys.isNotEmpty()) {
            return ValidationResult.Invalid(
                unknownKeys.sorted().map { key ->
                    ValidationIssue("$.$key", "Unknown or unsupported field rejected for safety.")
                }
            )
        }

        val rawVersion = when (val v = rawMap["schemaVersion"]) {
            null -> 0
            is Double -> v.toInt()
            is Int -> v
            else -> return ValidationResult.Invalid(
                listOf(ValidationIssue("$.schemaVersion", "Must be an integer."))
            )
        }

        if (rawVersion !in 0..SshProfileConfig.CURRENT_SCHEMA_VERSION) {
            return ValidationResult.Invalid(
                listOf(
                    ValidationIssue(
                        "$.schemaVersion",
                        "Unsupported schema version $rawVersion (expected 1 or ${SshProfileConfig.CURRENT_SCHEMA_VERSION})."
                    )
                )
            )
        }

        val parsed = try {
            configAdapter.fromJson(rawJson)?.copy(schemaVersion = SshProfileConfig.CURRENT_SCHEMA_VERSION)
        } catch (e: Exception) {
            return ValidationResult.Invalid(
                listOf(ValidationIssue("$", "Field types do not match profile schema."))
            )
        } ?: return ValidationResult.Invalid(listOf(ValidationIssue("$", "Unable to parse profile JSON.")))

        return validate(parsed)
    }

    fun validate(config: SshProfileConfig): ValidationResult<SshProfileConfig> {
        val issues = mutableListOf<ValidationIssue>()

        if (config.schemaVersion !in 1..SshProfileConfig.CURRENT_SCHEMA_VERSION) {
            issues += ValidationIssue(
                "$.schemaVersion",
                "Unsupported schema version (expected ${SshProfileConfig.CURRENT_SCHEMA_VERSION})."
            )
        }

        val mode = ConnectionMode.fromWireType(config.connectionMode)
        if (mode == null) {
            issues += ValidationIssue("$.connectionMode", "Unsupported connection mode.")
            return ValidationResult.Invalid(issues)
        }

        val protocol = ProtocolType.fromWireType(config.type)
        if (protocol == null) {
            issues += ValidationIssue(
                "$.type",
                "Unsupported protocol type. Supported values: ssh, ssh-tls."
            )
        }

        if (config.remarks.length > MAX_REMARKS_LENGTH) {
            issues += ValidationIssue("$.remarks", "Must be $MAX_REMARKS_LENGTH characters or fewer.")
        }

        // Common bounds
        val dnsHost = config.remoteDnsHost.trim()
        if (!isValidIpv4(dnsHost)) {
            issues += ValidationIssue("$.remoteDnsHost", "Remote DNS server must be a valid IPv4 address.")
        }
        if (config.connectTimeoutSeconds !in MIN_TIMEOUT_SECONDS..MAX_TIMEOUT_SECONDS) {
            issues += ValidationIssue(
                "$.connectTimeoutSeconds",
                "Must be between $MIN_TIMEOUT_SECONDS and $MAX_TIMEOUT_SECONDS seconds."
            )
        }
        if (config.keepAliveIntervalSeconds !in 0..120) {
            issues += ValidationIssue("$.keepAliveIntervalSeconds", "Must be between 0 and 120 seconds.")
        }
        if (config.mtu !in MIN_MTU..MAX_MTU) {
            issues += ValidationIssue("$.mtu", "MTU must be between $MIN_MTU and $MAX_MTU bytes.")
        }
        config.disallowedPackages.forEachIndexed { idx, pkg ->
            if (!packageNameRegex.matches(pkg.trim())) {
                issues += ValidationIssue("$.disallowedPackages[$idx]", "Invalid Android package name.")
            }
        }

        when (mode) {
            ConnectionMode.SSH, ConnectionMode.EDGE_SSH -> validateSshFields(config, protocol, issues)
            ConnectionMode.XRAY -> validateV2RayConfig(config.v2rayConfig, issues)
            ConnectionMode.SLOW_DNS -> validateSlowDnsConfig(config, issues)
            ConnectionMode.ECLIPSE -> validateEclipseConfig(config.eclipseConfig, issues)
            ConnectionMode.OPENVPN, ConnectionMode.WIREGUARD, ConnectionMode.AMNEZIA_WG -> {
                val raw = config.rawConfigText.orEmpty()
                if (raw.isBlank()) {
                    issues += ValidationIssue("$.rawConfigText", "Paste or import a ${mode.displayName} configuration file.")
                } else if (raw.length > MAX_RAW_CONFIG_CHARS) {
                    issues += ValidationIssue("$.rawConfigText", "Config exceeds maximum allowed size ($MAX_RAW_CONFIG_CHARS characters).")
                }
            }
            else -> {
                // Config-ready secondary modes (UDP Custom, QUICStorm, SSH over XHTTP, SSH Stripe, EtherNova)
                val host = config.host.trim()
                if (host.isEmpty() || !isValidEndpointHost(host)) {
                    issues += ValidationIssue("$.host", "A valid server host or IPv4 address is required.")
                }
                if (config.port !in 1..65535) {
                    issues += ValidationIssue("$.port", "Port must be between 1 and 65535.")
                }
            }
        }

        return if (issues.isEmpty()) {
            val normalizedMethod = SshConnectionMethod.fromWireType(config.connectionMethod)
            val effectiveTls = config.tlsEnabled || protocol == ProtocolType.SSH_TLS || normalizedMethod.usesTls
            val cleanHost = sanitizeEndpointHost(config.host)
            val cleanSni = sanitizeSniHost(config.tlsServerName)
            val cleanWsPath = config.wsPath?.trim()?.takeIf { it.isNotEmpty() }?.let {
                if (it.startsWith("/")) it else "/$it"
            }
            val cleanEclipse = config.eclipseConfig?.let { e ->
                e.copy(
                    address = sanitizeEndpointHost(e.address),
                    sni = sanitizeSniHost(e.sni).orEmpty(),
                    hostHeader = e.hostHeader.trim(),
                    wsPath = e.wsPath.trim().takeIf { it.isNotEmpty() }?.let {
                        if (it.startsWith("/")) it else "/$it"
                    } ?: "/",
                    certPinSha256 = e.certPinSha256.trim(),
                    passphrase = e.passphrase.trim()
                )
            }
            ValidationResult.Valid(
                config.copy(
                    schemaVersion = SshProfileConfig.CURRENT_SCHEMA_VERSION,
                    connectionMode = mode.wireType,
                    connectionMethod = normalizedMethod.wireType,
                    host = if (mode == ConnectionMode.ECLIPSE && cleanEclipse != null) cleanEclipse.address else cleanHost,
                    port = if (mode == ConnectionMode.ECLIPSE && cleanEclipse != null && cleanEclipse.port in 1..65535) cleanEclipse.port else config.port,
                    sshUsername = config.sshUsername.trim(),
                    remarks = config.remarks.trim(),
                    tlsEnabled = if (mode == ConnectionMode.ECLIPSE && cleanEclipse != null) cleanEclipse.useTls else effectiveTls,
                    tlsServerName = cleanSni,
                    payloadHost = config.payloadHost?.takeIf { it.isNotEmpty() },
                    pinnedHostKeySha256 = config.pinnedHostKeySha256?.trim()?.takeIf { it.isNotEmpty() },
                    proxyHost = config.proxyHost?.trim()?.takeIf { it.isNotEmpty() }?.let { sanitizeEndpointHost(it) },
                    wsPath = cleanWsPath,
                    wsHostHeader = config.wsHostHeader?.trim()?.takeIf { it.isNotEmpty() },
                    certPinSha256 = config.certPinSha256?.trim()?.takeIf { it.isNotEmpty() },
                    eclipseConfig = cleanEclipse,
                    remoteDnsHost = dnsHost,
                    disallowedPackages = config.disallowedPackages.map { it.trim() }.distinct()
                )
            )
        } else {
            ValidationResult.Invalid(issues)
        }
    }

    private fun validateSshFields(
        config: SshProfileConfig,
        protocol: ProtocolType?,
        issues: MutableList<ValidationIssue>
    ) {
        val host = sanitizeEndpointHost(config.host)
        if (host.isEmpty()) {
            issues += ValidationIssue("$.host", "Server host or IPv4 address is required.")
        } else if (!isValidEndpointHost(host)) {
            issues += ValidationIssue("$.host", "Must be a valid hostname or IPv4 address.")
        }

        if (config.port !in 1..65535) {
            issues += ValidationIssue("$.port", "Port must be between 1 and 65535.")
        }

        val username = config.sshUsername.trim()
        if (username.isEmpty()) {
            issues += ValidationIssue("$.sshUsername", "SSH username is required.")
        } else if (username.length > MAX_USERNAME_LENGTH) {
            issues += ValidationIssue("$.sshUsername", "Must be $MAX_USERNAME_LENGTH characters or fewer.")
        } else if (hasControlChars(username)) {
            issues += ValidationIssue("$.sshUsername", "Contains invalid control characters.")
        }

        if (config.sshPassword.isEmpty()) {
            issues += ValidationIssue("$.sshPassword", "SSH password is required.")
        } else if (config.sshPassword.length > MAX_PASSWORD_LENGTH) {
            issues += ValidationIssue("$.sshPassword", "Password exceeds maximum allowed length ($MAX_PASSWORD_LENGTH).")
        }

        val method = SshConnectionMethod.fromWireType(config.connectionMethod)
        val effectiveTls = config.tlsEnabled || protocol == ProtocolType.SSH_TLS || method.usesTls
        val sni = sanitizeSniHost(config.tlsServerName)
        if (!effectiveTls && sni != null) {
            issues += ValidationIssue(
                "$.tlsServerName",
                "TLS server name (SNI) cannot be set when TLS mode is disabled."
            )
        }
        if (sni != null && !isValidEndpointHost(sni)) {
            issues += ValidationIssue("$.tlsServerName", "Must be a valid DNS hostname or IPv4 address.")
        }

        if (method.usesProxy) {
            val pHost = sanitizeEndpointHost(config.proxyHost.orEmpty())
            if (pHost.isNotEmpty() && !isValidEndpointHost(pHost)) {
                issues += ValidationIssue("$.proxyHost", "Proxy host must be a valid hostname or IPv4 address.")
            }
            val pPort = config.proxyPort
            if (pPort != null && pPort !in 1..65535) {
                issues += ValidationIssue("$.proxyPort", "Proxy port must be between 1 and 65535.")
            }
        }

        val wsPath = config.wsPath?.trim()?.takeIf { it.isNotEmpty() }?.let {
            if (it.startsWith("/")) it else "/$it"
        }
        if (wsPath != null && (hasControlChars(wsPath) || wsPath.contains(' '))) {
            issues += ValidationIssue("$.wsPath", "WebSocket path must contain no spaces or control characters.")
        }

        val wsHost = config.wsHostHeader?.trim()?.takeIf { it.isNotEmpty() }
        if (wsHost != null && (wsHost.length > MAX_HOST_LENGTH || hasControlChars(wsHost) || wsHost.contains(' '))) {
            issues += ValidationIssue("$.wsHostHeader", "Host header contains invalid characters.")
        }

        val certPin = config.certPinSha256?.trim()?.takeIf { it.isNotEmpty() }
        if (certPin != null && !isValidCertSha256Pin(certPin)) {
            issues += ValidationIssue(
                "$.certPinSha256",
                "Certificate pin must be SHA-256 hex (64 chars or colon-separated) or SHA256:<base64>."
            )
        }
        if (config.allowInsecureWithPin && certPin == null) {
            issues += ValidationIssue(
                "$.allowInsecureWithPin",
                "Self-signed / insecure cert bypass requires a verified certificate SHA-256 pin."
            )
        }

        val payload = config.payloadHost
        if (!payload.isNullOrEmpty()) {
            validatePayloadTemplate(payload, host.ifEmpty { "example.com" }, config.port, issues)
        }

        val hostKeyPin = config.pinnedHostKeySha256?.trim()?.takeIf { it.isNotEmpty() }
        if (hostKeyPin != null && !sshSha256PinRegex.matches(hostKeyPin)) {
            issues += ValidationIssue(
                "$.pinnedHostKeySha256",
                "Must match OpenSSH fingerprint format SHA256:<base64>."
            )
        }

        val fakeSni = config.edgeFakeSni?.trim()?.takeIf { it.isNotEmpty() }
        if (fakeSni != null && (fakeSni.length > MAX_HOST_LENGTH || hasControlChars(fakeSni) || fakeSni.contains(' '))) {
            issues += ValidationIssue("$.edgeFakeSni", "Invalid Fake SNI value.")
        }
        val fakeTtl = config.edgeFakeTtl
        if (fakeTtl != null && fakeTtl !in 1..255) {
            issues += ValidationIssue("$.edgeFakeTtl", "TTL must be between 1 and 255.")
        }
    }

    private fun validateV2RayConfig(v: V2RayConfig?, issues: MutableList<ValidationIssue>) {
        if (v == null) {
            issues += ValidationIssue("$.v2rayConfig", "Xray / V2Ray configuration is required.")
            return
        }
        val addr = v.address.trim()
        if (addr.isEmpty() || !isValidEndpointHost(addr)) {
            issues += ValidationIssue("$.v2rayConfig.address", "Valid server address is required.")
        }
        if (v.port !in 1..65535) {
            issues += ValidationIssue("$.v2rayConfig.port", "Port must be between 1 and 65535.")
        }
        if (v.userId.isBlank()) {
            issues += ValidationIssue("$.v2rayConfig.userId", "User ID / password is required.")
        } else if (hasControlChars(v.userId)) {
            issues += ValidationIssue("$.v2rayConfig.userId", "Contains invalid control characters.")
        }
        if (v.sni.isNotBlank() && !isValidEndpointHost(v.sni.trim())) {
            issues += ValidationIssue("$.v2rayConfig.sni", "SNI must be a valid hostname or IPv4 address.")
        }
        val pin = v.certPinSha256.trim()
        if (pin.isNotEmpty() && !isValidCertSha256Pin(pin)) {
            issues += ValidationIssue(
                "$.v2rayConfig.certPinSha256",
                "Certificate pin must be SHA-256 hex or SHA256:<base64>."
            )
        }
        if (v.allowInsecureWithPin && pin.isEmpty()) {
            issues += ValidationIssue(
                "$.v2rayConfig.allowInsecureWithPin",
                "Allow insecure certificate requires an independently verified SHA-256 pin."
            )
        }
        if (v.customPayloadEnabled && v.customPayloadTemplate.isNotBlank()) {
            validatePayloadTemplate(v.customPayloadTemplate, addr.ifEmpty { "example.com" }, v.port, issues)
        }
    }

    private fun validateSlowDnsConfig(config: SshProfileConfig, issues: MutableList<ValidationIssue>) {
        val s = config.slowDnsConfig
        if (s == null) {
            issues += ValidationIssue("$.slowDnsConfig", "SlowDNS configuration is required.")
            return
        }
        val resolver = s.dnsResolver.trim()
        when (SlowDnsResolverType.fromWireType(s.resolverType)) {
            SlowDnsResolverType.UDP -> {
                if (!isValidIpv4(resolver)) {
                    issues += ValidationIssue("$.slowDnsConfig.dnsResolver", "Enter a valid IPv4 DNS resolver address.")
                }
            }
            SlowDnsResolverType.DOT -> {
                if (resolver.isEmpty() || !isValidEndpointHost(resolver)) {
                    issues += ValidationIssue("$.slowDnsConfig.dnsResolver", "Enter a valid DoT hostname or IPv4 address.")
                }
            }
            SlowDnsResolverType.DOH -> {
                if (!resolver.startsWith("https://", ignoreCase = true) || hasControlChars(resolver) || resolver.contains(' ')) {
                    issues += ValidationIssue("$.slowDnsConfig.dnsResolver", "DoH resolver must be a full https:// URL.")
                }
            }
        }
        val domain = s.tunnelDomain.trim()
        if (domain.isEmpty() || !isValidHostname(domain)) {
            issues += ValidationIssue("$.slowDnsConfig.tunnelDomain", "Valid tunnel domain is required.")
        }
        if (s.serverPublicKey.trim().length < 16 || hasControlChars(s.serverPublicKey)) {
            issues += ValidationIssue("$.slowDnsConfig.serverPublicKey", "Enter the server's public key.")
        }
    }

    private fun validateEclipseConfig(e: EclipseConfig?, issues: MutableList<ValidationIssue>) {
        if (e == null) {
            issues += ValidationIssue("$.eclipseConfig", "ECLIPSE configuration is required.")
            return
        }
        val addr = sanitizeEndpointHost(e.address)
        if (addr.isEmpty() || !isValidEndpointHost(addr)) {
            issues += ValidationIssue("$.eclipseConfig.address", "Valid server address is required.")
        }
        if (e.port !in 1..65535) {
            issues += ValidationIssue("$.eclipseConfig.port", "Port must be between 1 and 65535.")
        }
        val sni = sanitizeSniHost(e.sni)
        if (sni != null && !isValidEndpointHost(sni)) {
            issues += ValidationIssue("$.eclipseConfig.sni", "SNI must be a valid hostname or IPv4 address.")
        }
        val wsPath = e.wsPath.trim().takeIf { it.isNotEmpty() }?.let {
            if (it.startsWith("/")) it else "/$it"
        }
        if (wsPath != null && (hasControlChars(wsPath) || wsPath.contains(' '))) {
            issues += ValidationIssue("$.eclipseConfig.wsPath", "Transport path must contain no spaces or control characters.")
        }
        if (e.certPinSha256.isNotBlank() && !isValidCertSha256Pin(e.certPinSha256.trim())) {
            issues += ValidationIssue("$.eclipseConfig.certPinSha256", "Certificate pin must be SHA-256 hex or SHA256:<base64>.")
        }
    }

    /**
     * Exact bounded template grammar for optional HTTP prelude.
     * Allowed placeholders: [host], [port], [crlf], [lf].
     */
    fun expandPayloadTemplate(template: String, host: String, port: Int): ByteArray {
        require(template.length <= MAX_PAYLOAD_TEMPLATE_LENGTH) {
            "Payload template exceeds $MAX_PAYLOAD_TEMPLATE_LENGTH chars."
        }
        val expanded = template
            .replace("[host]", host)
            .replace("[port]", port.toString())
            .replace("[crlf]", "\r\n")
            .replace("[lf]", "\n")
        val bytes = expanded.toByteArray(StandardCharsets.US_ASCII)
        require(bytes.size <= MAX_PAYLOAD_EXPANDED_BYTES) {
            "Expanded prelude exceeds $MAX_PAYLOAD_EXPANDED_BYTES bytes."
        }
        return bytes
    }

    private fun validatePayloadTemplate(
        template: String,
        sampleHost: String,
        samplePort: Int,
        issues: MutableList<ValidationIssue>
    ) {
        if (template.length > MAX_PAYLOAD_TEMPLATE_LENGTH) {
            issues += ValidationIssue(
                "$.payloadHost",
                "Prelude template exceeds $MAX_PAYLOAD_TEMPLATE_LENGTH characters."
            )
            return
        }
        if (template.any { it.code < 0x20 || it.code > 0x7E }) {
            issues += ValidationIssue(
                "$.payloadHost",
                "Template must use printable ASCII; use [crlf] or [lf] for line endings."
            )
        }
        val unknownTokens = tokenRegex.findAll(template)
            .map { it.value }
            .filterNot { it in allowedTokens }
            .distinct()
            .toList()
        if (unknownTokens.isNotEmpty()) {
            issues += ValidationIssue(
                "$.payloadHost",
                "Unsupported tokens: ${unknownTokens.joinToString()}. Allowed: [host], [port], [crlf], [lf]."
            )
            return
        }
        val expanded = template
            .replace("[host]", sampleHost)
            .replace("[port]", samplePort.toString())
            .replace("[crlf]", "\r\n")
            .replace("[lf]", "\n")
        val bytes = expanded.toByteArray(StandardCharsets.US_ASCII)
        if (bytes.size > MAX_PAYLOAD_EXPANDED_BYTES) {
            issues += ValidationIssue(
                "$.payloadHost",
                "Expanded prelude exceeds $MAX_PAYLOAD_EXPANDED_BYTES bytes."
            )
        }
    }

    private val schemePrefixRegex = Regex("""^(https?|wss?)://""", RegexOption.IGNORE_CASE)
    private val trailingPortRegex = Regex(""":\d{1,5}$""")

    fun sanitizeEndpointHost(raw: String): String {
        val withoutScheme = schemePrefixRegex.replace(raw.trim(), "")
        return withoutScheme.substringBefore('/').substringBefore('?').trim()
    }

    fun sanitizeSniHost(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val cleaned = trailingPortRegex.replace(sanitizeEndpointHost(trimmed), "")
        return cleaned.takeIf { it.isNotEmpty() }
    }

    fun isValidIpv4(value: String): Boolean = ipv4Regex.matches(value)

    fun isValidHostname(value: String): Boolean = value.length <= MAX_HOST_LENGTH && hostnameRegex.matches(value)

    fun isValidEndpointHost(value: String): Boolean = isValidIpv4(value) || isValidHostname(value)

    fun isValidCertSha256Pin(value: String): Boolean =
        sshSha256PinRegex.matches(value) || certSha256HexRegex.matches(value)

    private fun hasControlChars(value: String): Boolean =
        value.any { it == '\n' || it == '\r' || it == '\u0000' }
}
