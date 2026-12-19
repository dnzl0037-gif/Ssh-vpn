package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.config.AlpnOption
import com.example.config.ConfigLockField
import com.example.config.ConnectionMode
import com.example.config.ProfileValidator
import com.example.config.ProtocolType
import com.example.config.SshConnectionMethod
import com.example.config.SshProfileConfig
import com.example.config.StoredProfile
import com.example.config.TlsVersionOption
import com.example.config.ValidationResult
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun SshEditorScreen(
    mode: ConnectionMode,
    initial: StoredProfile?,
    onSaveForm: (String?, SshProfileConfig, Boolean, Long?, () -> Unit) -> Unit,
    onSaveJson: (String?, String, Boolean, Long?, () -> Unit) -> Unit,
    onSwitchMode: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    SecureScreenFlag()

    val isEdge = mode == ConnectionMode.EDGE_SSH
    val initCfg = initial?.config
    val lockHostPort = initial?.isFieldLocked(ConfigLockField.SERVER_HOST_PORT) == true
    val lockCredentials = initial?.isFieldLocked(ConfigLockField.CREDENTIALS) == true
    val lockMode = initial?.isFieldLocked(ConfigLockField.CONNECTION_MODE) == true
    val lockPayloadSni = initial?.isFieldLocked(ConfigLockField.PAYLOAD_SNI_HOST) == true
    val lockTls = initial?.isFieldLocked(ConfigLockField.TLS_SECURITY) == true
    val lockTunnel = initial?.isFieldLocked(ConfigLockField.TUNNEL_DNS) == true
    val hasPartialLocks = initial?.isLocked == true && !initial.isFullyLocked

    var jsonMode by remember { mutableStateOf(false) }
    var remarks by remember { mutableStateOf(initCfg?.remarks.orEmpty()) }
    var host by remember { mutableStateOf(initCfg?.host.orEmpty()) }
    var port by remember {
        mutableStateOf((initCfg?.port ?: if (isEdge) 443 else 22).toString())
    }
    var username by remember { mutableStateOf(initCfg?.sshUsername.orEmpty()) }
    var password by remember { mutableStateOf(initCfg?.sshPassword.orEmpty()) }

    var method by remember {
        mutableStateOf(
            initCfg?.resolvedMethod ?: if (isEdge) SshConnectionMethod.WEBSOCKET_TLS else SshConnectionMethod.DIRECT
        )
    }
    var tlsEnabled by remember {
        mutableStateOf(initCfg?.tlsEnabled ?: (isEdge || method.usesTls))
    }
    var separateSniHost by remember { mutableStateOf(initCfg?.separateSniHost ?: isEdge) }
    var sniHost by remember { mutableStateOf(initCfg?.tlsServerName.orEmpty()) }
    var wsHostHeader by remember { mutableStateOf(initCfg?.wsHostHeader.orEmpty()) }
    var wsPath by remember { mutableStateOf(initCfg?.wsPath ?: "/") }
    var proxyHost by remember { mutableStateOf(initCfg?.proxyHost.orEmpty()) }
    var proxyPort by remember { mutableStateOf((initCfg?.proxyPort ?: 8080).toString()) }

    var tlsVersion by remember { mutableStateOf(TlsVersionOption.fromWireType(initCfg?.tlsVersion)) }
    var alpn by remember { mutableStateOf(AlpnOption.fromWireType(initCfg?.alpn)) }
    var certPin by remember { mutableStateOf(initCfg?.certPinSha256.orEmpty()) }
    var allowInsecureWithPin by remember { mutableStateOf(initCfg?.allowInsecureWithPin ?: false) }
    var hostKeyPin by remember { mutableStateOf(initCfg?.pinnedHostKeySha256.orEmpty()) }

    var customPayloadEnabled by remember {
        mutableStateOf(initCfg?.customPayloadEnabled ?: !initCfg?.payloadHost.isNullOrBlank())
    }
    var payloadHost by remember { mutableStateOf(initCfg?.payloadHost.orEmpty()) }
    var remoteDns by remember { mutableStateOf(initCfg?.remoteDnsHost ?: "1.1.1.1") }
    var mtuText by remember { mutableStateOf((initCfg?.mtu ?: 1400).toString()) }
    var keepAliveText by remember { mutableStateOf((initCfg?.keepAliveIntervalSeconds ?: 25).toString()) }
    var showAdvanced by remember { mutableStateOf(false) }
    var lockOnSave by remember { mutableStateOf(initial?.isLocked ?: false) }
    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }

    fun buildConfig(): SshProfileConfig {
        val effectiveTls = tlsEnabled || method.usesTls
        val raw = SshProfileConfig(
            type = if (effectiveTls) ProtocolType.SSH_TLS.wireType else ProtocolType.SSH_TCP.wireType,
            connectionMode = mode.wireType,
            remarks = remarks,
            host = host,
            port = port.toIntOrNull() ?: 0,
            sshUsername = username,
            sshPassword = password,
            payloadHost = payloadHost.takeIf { it.isNotBlank() && customPayloadEnabled },
            tlsEnabled = effectiveTls,
            tlsServerName = sniHost.takeIf { effectiveTls && it.isNotBlank() },
            pinnedHostKeySha256 = hostKeyPin.takeIf { it.isNotBlank() },
            remoteDnsHost = remoteDns,
            keepAliveIntervalSeconds = keepAliveText.toIntOrNull() ?: 25,
            mtu = mtuText.toIntOrNull() ?: 1400,
            connectionMethod = method.wireType,
            proxyHost = proxyHost.takeIf { method.usesProxy && it.isNotBlank() },
            proxyPort = if (method.usesProxy) proxyPort.toIntOrNull() else null,
            wsPath = wsPath.takeIf { method.usesWebSocket && it.isNotBlank() },
            wsHostHeader = wsHostHeader.takeIf { (method.usesWebSocket || method.usesProxy) && it.isNotBlank() },
            tlsVersion = tlsVersion.wireType,
            alpn = alpn.wireType,
            certPinSha256 = certPin.takeIf { effectiveTls && it.isNotBlank() },
            allowInsecureWithPin = effectiveTls && allowInsecureWithPin,
            separateSniHost = separateSniHost,
            customPayloadEnabled = customPayloadEnabled,
            lockedFields = initial?.lockedFields.orEmpty()
        )
        return if (initial != null && initial.isLocked) {
            ConfigLockField.preserveLockedFields(
                original = initial.config,
                edited = raw,
                isLocked = initial.isLocked,
                lockedFields = initial.lockedFields
            )
        } else {
            raw
        }
    }

    var rawJson by remember { mutableStateOf(ProfileValidator.toJson(buildConfig())) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 600.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("ssh_editor_back")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isEdge) "Edge SSH" else "SSH Profile",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = if (isEdge) "CDN WebSocket / TLS • Live Engine" else "Direct, Proxy, TLS, or WebSocket • Live Engine",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                FilterChip(
                    selected = false,
                    onClick = onSwitchMode,
                    label = { Text("Mode") },
                    modifier = Modifier.testTag("ssh_editor_switch_mode")
                )
            }

            // Form / JSON toggle (hide raw JSON if any field is locked so creator secrets stay masked)
            if (initial?.isLocked != true) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !jsonMode,
                        onClick = { jsonMode = false },
                        label = { Text("Form") }
                    )
                    FilterChip(
                        selected = jsonMode,
                        onClick = {
                            rawJson = ProfileValidator.toJson(buildConfig())
                            jsonMode = true
                        },
                        label = { Text("JSON") }
                    )
                }
            } else if (hasPartialLocks) {
                Text(
                    text = "Some fields are locked by the creator and shown masked. You can still edit unlocked settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (jsonMode) {
                OutlinedTextField(
                    value = rawJson,
                    onValueChange = { rawJson = it },
                    label = { Text("Profile JSON (schemaVersion: 2)") },
                    textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    minLines = 14,
                    maxLines = 22,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                // Profile Card
                SectionCard(title = "PROFILE") {
                    OutlinedTextField(
                        value = remarks,
                        onValueChange = { remarks = it },
                        label = { Text("Profile name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Connection Method chips
                SectionCard(title = "CONNECTION METHOD") {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        SshConnectionMethod.entries.forEach { opt ->
                            FilterChip(
                                selected = method == opt,
                                enabled = !lockMode,
                                onClick = {
                                    method = opt
                                    tlsEnabled = opt.usesTls
                                    if (opt == SshConnectionMethod.WEBSOCKET_TLS && (port == "22" || port == "80")) {
                                        port = "443"
                                    } else if (opt == SshConnectionMethod.WEBSOCKET && (port == "22" || port == "443")) {
                                        port = "80"
                                    }
                                },
                                label = { Text(opt.displayName) },
                                modifier = Modifier.testTag("ssh_method_${opt.wireType}")
                            )
                        }
                    }
                }

                // Server / Edge Server Card
                SectionCard(title = if (isEdge) "EDGE SERVER" else "SSH SERVER") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = if (lockHostPort) "•••••••• (Locked)" else host,
                            onValueChange = { if (!lockHostPort) host = it },
                            enabled = !lockHostPort,
                            label = { Text(if (isEdge) "Server / CDN host *" else "Host / IPv4 *") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(2f)
                                .testTag("profile_host_input")
                        )
                        OutlinedTextField(
                            value = if (lockHostPort) "•••" else port,
                            onValueChange = { if (!lockHostPort) port = it.filter(Char::isDigit).take(5) },
                            enabled = !lockHostPort,
                            label = { Text("Port *") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (method.usesProxy) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = if (lockHostPort) "•••• (Locked)" else proxyHost,
                                onValueChange = { if (!lockHostPort) proxyHost = it },
                                enabled = !lockHostPort,
                                label = { Text("Proxy host") },
                                singleLine = true,
                                modifier = Modifier.weight(2f)
                            )
                            OutlinedTextField(
                                value = if (lockHostPort) "•••" else proxyPort,
                                onValueChange = { if (!lockHostPort) proxyPort = it.filter(Char::isDigit).take(5) },
                                enabled = !lockHostPort,
                                label = { Text("Port") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    if (method.usesWebSocket || isEdge) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Separate SNI & Host", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    "Lets TLS SNI and HTTP Host header differ on CDN endpoints.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = separateSniHost, enabled = !lockPayloadSni, onCheckedChange = { separateSniHost = it })
                        }
                        OutlinedTextField(
                            value = if (lockPayloadSni) "•••• (Locked)" else wsHostHeader,
                            onValueChange = { if (!lockPayloadSni) wsHostHeader = it },
                            enabled = !lockPayloadSni,
                            label = { Text("HTTP Host header") },
                            placeholder = { Text("Defaults to server host") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = if (lockPayloadSni) "•••• (Locked)" else wsPath,
                            onValueChange = { if (!lockPayloadSni) wsPath = it },
                            enabled = !lockPayloadSni,
                            label = { Text("WebSocket path") },
                            placeholder = { Text("/") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // TLS & Security Card
                SectionCard(title = if (isEdge) "EDGE TLS & SECURITY" else "TLS & SECURITY") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("TLS", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                if (tlsEnabled) "Encrypted TLS transport (strict verification)" else "Off = plain TCP/HTTP (no SNI)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = tlsEnabled || method.usesTls,
                            enabled = !lockTls,
                            onCheckedChange = { checked ->
                                tlsEnabled = checked
                                if (!checked && method == SshConnectionMethod.WEBSOCKET_TLS) {
                                    method = SshConnectionMethod.WEBSOCKET
                                } else if (!checked && method == SshConnectionMethod.TLS_STUNNEL) {
                                    method = SshConnectionMethod.DIRECT
                                } else if (!checked && method == SshConnectionMethod.TLS_PROXY) {
                                    method = SshConnectionMethod.HTTP_PROXY
                                }
                            }
                        )
                    }

                    if (tlsEnabled || method.usesTls) {
                        OutlinedTextField(
                            value = if (lockPayloadSni) "•••• (Locked)" else sniHost,
                            onValueChange = { if (!lockPayloadSni) sniHost = it },
                            enabled = !lockPayloadSni,
                            label = { Text("SNI (server name)") },
                            supportingText = { Text("Routing name only; certificate validation remains active.") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("TLS version", style = MaterialTheme.typography.labelLarge)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            TlsVersionOption.entries.forEach { opt ->
                                FilterChip(
                                    selected = tlsVersion == opt,
                                    enabled = !lockTls,
                                    onClick = { tlsVersion = opt },
                                    label = { Text(opt.displayName) }
                                )
                            }
                        }
                        Text("ALPN", style = MaterialTheme.typography.labelLarge)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            AlpnOption.entries.forEach { opt ->
                                FilterChip(
                                    selected = alpn == opt,
                                    enabled = !lockTls,
                                    onClick = { alpn = opt },
                                    label = { Text(opt.displayName) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = if (lockTls) "•••• (Locked)" else certPin,
                            onValueChange = { if (!lockTls) certPin = it },
                            enabled = !lockTls,
                            label = { Text("Certificate SHA-256 pin (optional)") },
                            placeholder = { Text("SHA256:... or 64-char hex") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Allow self-signed (pinned only)", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Requires a verified SHA-256 certificate pin above.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = allowInsecureWithPin, enabled = !lockTls, onCheckedChange = { allowInsecureWithPin = it })
                        }
                    }

                    OutlinedTextField(
                        value = if (lockTls) "•••• (Locked)" else hostKeyPin,
                        onValueChange = { if (!lockTls) hostKeyPin = it },
                        enabled = !lockTls,
                        label = { Text("SSH Host Key SHA-256 pin (optional)") },
                        placeholder = { Text("SHA256:...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // SSH Account Card
                SectionCard(title = "SSH ACCOUNT") {
                    OutlinedTextField(
                        value = if (lockCredentials) "•••• (Locked)" else username,
                        onValueChange = { if (!lockCredentials) username = it },
                        enabled = !lockCredentials,
                        label = { Text("Username *") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_username_input")
                    )
                    OutlinedTextField(
                        value = if (lockCredentials) "••••••••" else password,
                        onValueChange = { if (!lockCredentials) password = it },
                        enabled = !lockCredentials,
                        label = { Text("Password *") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_password_input")
                    )
                }

                // Custom Payload Prelude Card
                SectionCard(title = "CUSTOM PAYLOAD") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Send custom HTTP prelude", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Bounded template tokens: [host] [port] [crlf] [lf].",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = customPayloadEnabled, enabled = !lockPayloadSni, onCheckedChange = { customPayloadEnabled = it })
                    }
                    if (customPayloadEnabled) {
                        OutlinedTextField(
                            value = if (lockPayloadSni) "•••• (Locked by creator)" else payloadHost,
                            onValueChange = { if (!lockPayloadSni) payloadHost = it },
                            enabled = !lockPayloadSni,
                            label = { Text("Prelude template") },
                            placeholder = { Text("GET / HTTP/1.1[crlf]Host: [host][crlf][crlf]") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Collapsible Advanced
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAdvanced = !showAdvanced }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Advanced (DNS, MTU, Keep-alive)", style = MaterialTheme.typography.titleSmall)
                        Icon(if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
                    }
                }
                AnimatedVisibility(visible = showAdvanced) {
                    SectionCard(title = "TUNNEL PARAMETERS") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = remoteDns,
                                onValueChange = { if (!lockTunnel) remoteDns = it },
                                enabled = !lockTunnel,
                                label = { Text("Remote DNS") },
                                singleLine = true,
                                modifier = Modifier.weight(1.4f)
                            )
                            OutlinedTextField(
                                value = mtuText,
                                onValueChange = { if (!lockTunnel) mtuText = it.filter(Char::isDigit).take(4) },
                                enabled = !lockTunnel,
                                label = { Text("MTU") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        OutlinedTextField(
                            value = keepAliveText,
                            onValueChange = { if (!lockTunnel) keepAliveText = it.filter(Char::isDigit).take(3) },
                            enabled = !lockTunnel,
                            label = { Text("Keep-alive interval (seconds)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "Note: Raw IP packet spoofing (fake TTL) is not supported on non-root Android Java sockets and is intentionally omitted.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = lockOnSave,
                    enabled = initial?.isLocked != true,
                    onCheckedChange = { lockOnSave = it }
                )
                Text(
                    if (initial?.isLocked == true) "Creator lock policy preserved" else "Lock profile in UI (hides fields; not root-proof)",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            ValidationErrorBox(validationErrors)

            Button(
                onClick = {
                    if (jsonMode) {
                        when (val res = ProfileValidator.parseAndValidateJson(rawJson)) {
                            is ValidationResult.Invalid -> validationErrors = res.issues.map { "${it.fieldPath}: ${it.message}" }
                            is ValidationResult.Valid -> {
                                validationErrors = emptyList()
                                onSaveJson(initial?.id, rawJson, lockOnSave, initial?.expiresAtUtcEpochMs, onBack)
                            }
                        }
                    } else {
                        val candidate = buildConfig()
                        when (val res = ProfileValidator.validate(candidate)) {
                            is ValidationResult.Invalid -> validationErrors = res.issues.map { "${it.fieldPath}: ${it.message}" }
                            is ValidationResult.Valid -> {
                                validationErrors = emptyList()
                                onSaveForm(initial?.id, res.value, lockOnSave, initial?.expiresAtUtcEpochMs, onBack)
                            }
                        }
                    }
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_profile_button")
            ) {
                Text("Save Profile", fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.Bold
            )
            content()
        }
    }
}
