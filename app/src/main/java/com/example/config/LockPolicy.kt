package com.example.config

/**
 * Granular features/fields that a config creator can selectively lock when
 * exporting a locked .ssh file or Cloud Config.
 */
enum class ConfigLockField(
    val wireKey: String,
    val label: String,
    val description: String
) {
    SERVER_HOST_PORT(
        wireKey = "SERVER_HOST_PORT",
        label = "Server Host & Port",
        description = "Hides and locks server host, port, and proxy host/port."
    ),
    CREDENTIALS(
        wireKey = "CREDENTIALS",
        label = "Account & Credentials",
        description = "Hides and locks username, password, UUID, and auth secrets."
    ),
    CONNECTION_MODE(
        wireKey = "CONNECTION_MODE",
        label = "Mode & Transport Method",
        description = "Locks connection mode (SSH/Edge/Xray) and method (Direct/WS/TLS)."
    ),
    PAYLOAD_SNI_HOST(
        wireKey = "PAYLOAD_SNI_HOST",
        label = "Payload, SNI & Host Header",
        description = "Hides and locks custom payload, SNI server name, Host header, and WS path."
    ),
    TLS_SECURITY(
        wireKey = "TLS_SECURITY",
        label = "TLS, ALPN & Cert Pins",
        description = "Locks TLS toggle, version, ALPN, certificate pin, and SSH host-key pin."
    ),
    TUNNEL_DNS(
        wireKey = "TUNNEL_DNS",
        label = "DNS, MTU & Keep-Alive",
        description = "Locks remote DNS, MTU, keep-alive interval, and app bypass settings."
    ),
    RE_EXPORT(
        wireKey = "RE_EXPORT",
        label = "Prevent Re-Export & Duplicate",
        description = "Blocks recipients from duplicating or re-sharing this config."
    );

    companion object {
        val ALL_KEYS: Set<String> = entries.map { it.wireKey }.toSet()
        val ALL_LIST: List<String> = entries.map { it.wireKey }

        fun fromWireKey(key: String?): ConfigLockField? =
            entries.firstOrNull { it.wireKey.equals(key?.trim(), ignoreCase = true) }

        fun sanitize(keys: Collection<String>): List<String> =
            keys.mapNotNull { fromWireKey(it)?.wireKey }.distinct()

        /**
         * Returns true when a legacy fully-locked profile (isLocked = true with no
         * granular lockedFields list) or a profile locking every field is encountered.
         */
        fun isFieldLocked(
            field: ConfigLockField,
            isLocked: Boolean,
            lockedFields: List<String>
        ): Boolean {
            if (!isLocked && lockedFields.isEmpty()) return false
            if (isLocked && lockedFields.isEmpty()) return true // legacy full lock
            return lockedFields.any { it.equals(field.wireKey, ignoreCase = true) }
        }

        fun isFullyLocked(isLocked: Boolean, lockedFields: List<String>): Boolean {
            if (isLocked && lockedFields.isEmpty()) return true
            val editableFields = entries.filter { it != RE_EXPORT }
            return editableFields.all { isFieldLocked(it, isLocked, lockedFields) }
        }

        /**
         * Re-applies locked fields from [original] onto [edited] so recipients can
         * never overwrite locked creator settings via the editor form.
         */
        fun preserveLockedFields(
            original: SshProfileConfig,
            edited: SshProfileConfig,
            isLocked: Boolean,
            lockedFields: List<String>
        ): SshProfileConfig {
            if (!isLocked && lockedFields.isEmpty()) return edited
            var result = edited.copy(lockedFields = sanitize(lockedFields.ifEmpty { original.lockedFields }))
            if (isFieldLocked(SERVER_HOST_PORT, isLocked, lockedFields)) {
                result = result.copy(
                    host = original.host,
                    port = original.port,
                    proxyHost = original.proxyHost,
                    proxyPort = original.proxyPort
                )
            }
            if (isFieldLocked(CREDENTIALS, isLocked, lockedFields)) {
                result = result.copy(
                    sshUsername = original.sshUsername,
                    sshPassword = original.sshPassword,
                    v2rayConfig = original.v2rayConfig?.let { origV ->
                        result.v2rayConfig?.copy(userId = origV.userId) ?: origV
                    },
                    eclipseConfig = original.eclipseConfig?.let { origE ->
                        result.eclipseConfig?.copy(passphrase = origE.passphrase) ?: origE
                    }
                )
            }
            if (isFieldLocked(CONNECTION_MODE, isLocked, lockedFields)) {
                result = result.copy(
                    type = original.type,
                    connectionMode = original.connectionMode,
                    connectionMethod = original.connectionMethod
                )
            }
            if (isFieldLocked(PAYLOAD_SNI_HOST, isLocked, lockedFields)) {
                result = result.copy(
                    payloadHost = original.payloadHost,
                    customPayloadEnabled = original.customPayloadEnabled,
                    tlsServerName = original.tlsServerName,
                    wsHostHeader = original.wsHostHeader,
                    wsPath = original.wsPath,
                    separateSniHost = original.separateSniHost,
                    edgeFakeSni = original.edgeFakeSni
                )
            }
            if (isFieldLocked(TLS_SECURITY, isLocked, lockedFields)) {
                result = result.copy(
                    tlsEnabled = original.tlsEnabled,
                    tlsVersion = original.tlsVersion,
                    alpn = original.alpn,
                    certPinSha256 = original.certPinSha256,
                    allowInsecureWithPin = original.allowInsecureWithPin,
                    pinnedHostKeySha256 = original.pinnedHostKeySha256,
                    edgeFakeTtl = original.edgeFakeTtl
                )
            }
            if (isFieldLocked(TUNNEL_DNS, isLocked, lockedFields)) {
                result = result.copy(
                    remoteDnsHost = original.remoteDnsHost,
                    mtu = original.mtu,
                    keepAliveIntervalSeconds = original.keepAliveIntervalSeconds,
                    disallowedPackages = original.disallowedPackages
                )
            }
            return result
        }
    }
}
