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
    const val MAX_CONFIG_JSON_BYTES = 16 * 1024
    const val MAX_SAVED_PROFILES = 100
    const val MAX_HOST_LENGTH = 253
    const val MAX_REMARKS_LENGTH = 80
    const val MAX_USERNAME_LENGTH = 128
    const val MAX_PASSWORD_LENGTH = 512
    const val MAX_PAYLOAD_TEMPLATE_LENGTH = 1024
    const val MAX_PAYLOAD_EXPANDED_BYTES = 2048
    const val MIN_MTU = 1280
    const val MAX_MTU = 1500
    const val MIN_TIMEOUT_SECONDS = 5
    const val MAX_TIMEOUT_SECONDS = 60

    private val allowedFields = setOf(
        "schemaVersion", "type", "remarks", "host", "port",
        "sshUsername", "sshPassword", "payloadHost", "tlsEnabled",
        "tlsServerName", "pinnedHostKeySha256", "remoteDnsHost",
        "connectTimeoutSeconds", "keepAliveIntervalSeconds", "mtu",
        "disallowedPackages"
    )

    private val allowedTokens = setOf("[host]", "[port]", "[crlf]", "[lf]")
    private val tokenRegex = Regex("""\[[a-zA-Z0-9_]+]""")
    private val hostnameRegex = Regex("""^[a-zA-Z0-9]([a-zA-Z0-9\-]{0,61}[a-zA-Z0-9])?(\.[a-zA-Z0-9]([a-zA-Z0-9\-]{0,61}[a-zA-Z0-9])?)*$""")
    private val ipv4Regex = Regex("""^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$""")
    private val sha256PinRegex = Regex("""^SHA256:[A-Za-z0-9+/=]{43,44}$""")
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
     * Parses and validates an SSH profile JSON string.
     * Supports explicit migration from legacy schemaVersion 0 (missing schemaVersion field).
     * Never echoes secret values (sshPassword, etc.) in error messages.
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

        // Explicit legacy migration: accept missing schemaVersion as v0 -> v1
        val migratedVersion = when (val v = rawMap["schemaVersion"]) {
            null -> SshProfileConfig.CURRENT_SCHEMA_VERSION
            is Double -> v.toInt()
            is Int -> v
            else -> return ValidationResult.Invalid(
                listOf(ValidationIssue("$.schemaVersion", "Must be an integer."))
            )
        }

        if (migratedVersion != SshProfileConfig.CURRENT_SCHEMA_VERSION) {
            return ValidationResult.Invalid(
                listOf(
                    ValidationIssue(
                        "$.schemaVersion",
                        "Unsupported schema version $migratedVersion (expected ${SshProfileConfig.CURRENT_SCHEMA_VERSION})."
                    )
                )
            )
        }

        val parsed = try {
            configAdapter.fromJson(rawJson)?.copy(schemaVersion = SshProfileConfig.CURRENT_SCHEMA_VERSION)
        } catch (e: Exception) {
            return ValidationResult.Invalid(
                listOf(ValidationIssue("$", "Field types do not match SSH profile schema."))
            )
        } ?: return ValidationResult.Invalid(listOf(ValidationIssue("$", "Unable to parse profile JSON.")))

        return validate(parsed)
    }

    fun validate(config: SshProfileConfig): ValidationResult<SshProfileConfig> {
        val issues = mutableListOf<ValidationIssue>()

        if (config.schemaVersion != SshProfileConfig.CURRENT_SCHEMA_VERSION) {
            issues += ValidationIssue(
                "$.schemaVersion",
                "Unsupported schema version (expected ${SshProfileConfig.CURRENT_SCHEMA_VERSION})."
            )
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

        val host = config.host.trim()
        if (host.isEmpty()) {
            issues += ValidationIssue("$.host", "Server host or IPv4 address is required.")
        } else if (host.length > MAX_HOST_LENGTH || (!isValidIpv4(host) && !isValidHostname(host))) {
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
        } else if (username.any { it == '\n' || it == '\r' || it == '\u0000' }) {
            issues += ValidationIssue("$.sshUsername", "Contains invalid control characters.")
        }

        if (config.sshPassword.isEmpty()) {
            issues += ValidationIssue("$.sshPassword", "SSH password is required.")
        } else if (config.sshPassword.length > MAX_PASSWORD_LENGTH) {
            issues += ValidationIssue("$.sshPassword", "Password exceeds maximum allowed length ($MAX_PASSWORD_LENGTH).")
        }

        val effectiveTls = config.tlsEnabled || protocol == ProtocolType.SSH_TLS
        val sni = config.tlsServerName?.trim()?.takeIf { it.isNotEmpty() }
        if (!effectiveTls && sni != null) {
            issues += ValidationIssue(
                "$.tlsServerName",
                "TLS server name (SNI) cannot be set when TLS mode is disabled."
            )
        }
        if (sni != null && (sni.length > MAX_HOST_LENGTH || (!isValidHostname(sni) && !isValidIpv4(sni)))) {
            issues += ValidationIssue("$.tlsServerName", "Must be a valid DNS hostname or IPv4 address.")
        }

        val payload = config.payloadHost
        if (!payload.isNullOrEmpty()) {
            validatePayloadTemplate(payload, host.ifEmpty { "example.com" }, config.port, issues)
        }

        val pin = config.pinnedHostKeySha256?.trim()?.takeIf { it.isNotEmpty() }
        if (pin != null && !sha256PinRegex.matches(pin)) {
            issues += ValidationIssue(
                "$.pinnedHostKeySha256",
                "Must match OpenSSH fingerprint format SHA256:<base64>."
            )
        }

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

        return if (issues.isEmpty()) {
            ValidationResult.Valid(
                config.copy(
                    host = host,
                    sshUsername = username,
                    remarks = config.remarks.trim(),
                    tlsEnabled = effectiveTls,
                    tlsServerName = sni,
                    payloadHost = payload?.takeIf { it.isNotEmpty() },
                    pinnedHostKeySha256 = pin,
                    remoteDnsHost = dnsHost,
                    disallowedPackages = config.disallowedPackages.map { it.trim() }.distinct()
                )
            )
        } else {
            ValidationResult.Invalid(issues)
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

    fun isValidIpv4(value: String): Boolean = ipv4Regex.matches(value)

    fun isValidHostname(value: String): Boolean = hostnameRegex.matches(value)
}
