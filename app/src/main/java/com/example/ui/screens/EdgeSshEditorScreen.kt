package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.config.ConfigLockField
import com.example.config.ConnectionMode
import com.example.config.ProfileValidator
import com.example.config.ProtocolType
import com.example.config.SshConnectionMethod
import com.example.config.SshProfileConfig
import com.example.config.StoredProfile
import com.example.config.ValidationResult

/**
 * Clean dedicated Edge SSH editor matching the exact 4-card layout:
 * PROFILE, EDGE SERVER, EDGE ADVANCED, and SSH ACCOUNT.
 */
@Composable
fun EdgeSshEditorScreen(
    initial: StoredProfile?,
    onSave: (String?, SshProfileConfig, Boolean, Long?, () -> Unit) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    SecureScreenFlag()

    val initCfg = initial?.config
    val lockHostPort = initial?.isFieldLocked(ConfigLockField.SERVER_HOST_PORT) == true
    val lockCredentials = initial?.isFieldLocked(ConfigLockField.CREDENTIALS) == true
    val lockPayloadSni = initial?.isFieldLocked(ConfigLockField.PAYLOAD_SNI_HOST) == true
    val lockTls = initial?.isFieldLocked(ConfigLockField.TLS_SECURITY) == true

    var profileName by remember { mutableStateOf(initCfg?.remarks.orEmpty()) }
    var serverHost by remember { mutableStateOf(initCfg?.host.orEmpty()) }
    var port by remember { mutableStateOf((initCfg?.port ?: 443).toString()) }
    var bypass by remember { mutableStateOf(initCfg?.separateSniHost ?: false) }
    var sni by remember { mutableStateOf(initCfg?.tlsServerName.orEmpty()) }
    var hostHeader by remember { mutableStateOf(initCfg?.wsHostHeader.orEmpty()) }
    var wsPath by remember { mutableStateOf(initCfg?.wsPath.orEmpty()) }
    var tlsEnabled by remember { mutableStateOf(initCfg?.tlsEnabled ?: true) }
    var fakeSni by remember { mutableStateOf(initCfg?.edgeFakeSni.orEmpty()) }
    var fakeTtl by remember { mutableStateOf((initCfg?.edgeFakeTtl ?: 8).toString()) }
    var username by remember { mutableStateOf(initCfg?.sshUsername.orEmpty()) }
    var password by remember { mutableStateOf(initCfg?.sshPassword.orEmpty()) }
    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }

    fun buildConfig(): SshProfileConfig {
        val method = if (tlsEnabled) SshConnectionMethod.WEBSOCKET_TLS else SshConnectionMethod.WEBSOCKET
        val raw = (initCfg ?: SshProfileConfig()).copy(
            schemaVersion = SshProfileConfig.CURRENT_SCHEMA_VERSION,
            type = if (tlsEnabled) ProtocolType.SSH_TLS.wireType else ProtocolType.SSH_TCP.wireType,
            connectionMode = ConnectionMode.EDGE_SSH.wireType,
            remarks = profileName,
            host = serverHost,
            port = port.toIntOrNull() ?: 0,
            sshUsername = username,
            sshPassword = password,
            tlsEnabled = tlsEnabled,
            tlsServerName = sni.takeIf { tlsEnabled && it.isNotBlank() },
            wsHostHeader = hostHeader.takeIf { it.isNotBlank() },
            wsPath = wsPath.trim().takeIf { it.isNotEmpty() },
            connectionMethod = method.wireType,
            separateSniHost = bypass,
            remoteDnsHost = initCfg?.remoteDnsHost ?: "1.1.1.1",
            connectTimeoutSeconds = initCfg?.connectTimeoutSeconds ?: 15,
            keepAliveIntervalSeconds = initCfg?.keepAliveIntervalSeconds ?: 25,
            mtu = initCfg?.mtu ?: 1400,
            disallowedPackages = initCfg?.disallowedPackages.orEmpty(),
            lockedFields = initial?.lockedFields.orEmpty(),
            edgeFakeSni = fakeSni.takeIf { it.isNotBlank() },
            edgeFakeTtl = fakeTtl.toIntOrNull()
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

    val accent = MaterialTheme.colorScheme.secondary

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 600.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header row: Back + Title + Pill Save button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("edge_editor_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = if (initial == null) "New Edge SSH profile" else "Edit Edge SSH profile",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        val candidate = buildConfig()
                        when (val res = ProfileValidator.validate(candidate)) {
                            is ValidationResult.Invalid -> {
                                validationErrors = res.issues.map { "${it.fieldPath}: ${it.message}" }
                            }
                            is ValidationResult.Valid -> {
                                validationErrors = emptyList()
                                onSave(
                                    initial?.id,
                                    res.value,
                                    initial?.isLocked ?: false,
                                    initial?.expiresAtUtcEpochMs,
                                    onBack
                                )
                            }
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = MaterialTheme.colorScheme.onSecondary
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("save_profile_button")
                ) {
                    Text("Save", fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
                }
            }

            ValidationErrorBox(validationErrors)

            // 1. PROFILE
            EdgeSectionCard(title = "PROFILE", accent = accent) {
                Text(
                    text = "Profile name",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = profileName,
                    onValueChange = { profileName = it },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edge_profile_name_input")
                )
            }

            // 2. EDGE SERVER
            EdgeSectionCard(title = "EDGE SERVER", accent = accent) {
                Text(
                    text = "Server / bug host",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = if (lockHostPort) "•••••••• (Locked)" else serverHost,
                    onValueChange = { if (!lockHostPort) serverHost = it },
                    enabled = !lockHostPort,
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_host_input")
                )

                Text(
                    text = "Port",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = if (lockHostPort) "•••" else port,
                    onValueChange = { if (!lockHostPort) port = it.filter(Char::isDigit).take(5) },
                    enabled = !lockHostPort,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edge_port_input")
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Bypass",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Enable when your provider requires different TLS SNI and HTTP Host values.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = bypass,
                        enabled = !lockPayloadSni,
                        onCheckedChange = { bypass = it },
                        modifier = Modifier.testTag("edge_bypass_switch")
                    )
                }

                Text(
                    text = "SNI",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = if (lockPayloadSni) "•••• (Locked)" else sni,
                    onValueChange = { if (!lockPayloadSni) sni = it },
                    enabled = !lockPayloadSni && tlsEnabled,
                    placeholder = { Text(if (tlsEnabled) "Optional TLS SNI host" else "Disabled when TLS is off") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edge_sni_input")
                )

                Text(
                    text = "Host",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = if (lockPayloadSni) "•••• (Locked)" else hostHeader,
                    onValueChange = { if (!lockPayloadSni) hostHeader = it },
                    enabled = !lockPayloadSni,
                    placeholder = { Text("HTTP Host header (optional)") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edge_host_header_input")
                )
            }

            // 3. EDGE ADVANCED
            EdgeSectionCard(title = "EDGE ADVANCED", accent = accent) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "TLS",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Off = plain HTTP on port 80 (no SNI).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = tlsEnabled,
                        enabled = !lockTls,
                        onCheckedChange = { checked ->
                            tlsEnabled = checked
                            if (!lockHostPort) {
                                if (!checked && port == "443") port = "80"
                                else if (checked && port == "80") port = "443"
                            }
                        },
                        modifier = Modifier.testTag("edge_tls_switch")
                    )
                }

                Text(
                    text = "WebSocket path (optional)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = if (lockPayloadSni) "•••• (Locked)" else wsPath,
                    onValueChange = { if (!lockPayloadSni) wsPath = it },
                    enabled = !lockPayloadSni,
                    placeholder = { Text("auto (/, /ws, /ssh, ...)") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edge_ws_path_input")
                )

                Text(
                    text = "Fake SNI (TCP mode only)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = if (lockPayloadSni) "•••• (Locked)" else fakeSni,
                    onValueChange = { if (!lockPayloadSni) fakeSni = it },
                    enabled = !lockPayloadSni,
                    placeholder = { Text("empty = off") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edge_fake_sni_input")
                )

                Text(
                    text = "Fake TTL",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = if (lockTls) "••" else fakeTtl,
                    onValueChange = { if (!lockTls) fakeTtl = it.filter(Char::isDigit).take(3) },
                    enabled = !lockTls,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edge_fake_ttl_input")
                )
                Text(
                    text = "Saved as profile metadata only. Raw TTL/SNI packet modification is not available on non-root Android sockets.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 4. SSH ACCOUNT
            EdgeSectionCard(title = "SSH ACCOUNT", accent = accent) {
                Text(
                    text = "Username",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = if (lockCredentials) "•••• (Locked)" else username,
                    onValueChange = { if (!lockCredentials) username = it },
                    enabled = !lockCredentials,
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_username_input")
                )

                Text(
                    text = "Password",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = if (lockCredentials) "••••••••" else password,
                    onValueChange = { if (!lockCredentials) password = it },
                    enabled = !lockCredentials,
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_password_input")
                )
            }

            if (initial?.isLocked != true) {
                androidx.compose.material3.TextButton(
                    onClick = {
                        profileName = ""
                        serverHost = ""
                        port = "443"
                        bypass = false
                        sni = ""
                        hostHeader = ""
                        wsPath = ""
                        tlsEnabled = true
                        fakeSni = ""
                        fakeTtl = "8"
                        username = ""
                        password = ""
                        validationErrors = emptyList()
                    },
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .testTag("edge_clear_fields_button")
                ) {
                    Text("Clear profile fields", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Text(
                text = "SSH VPN · Edge SSH protocol",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun EdgeSectionCard(
    title: String,
    accent: androidx.compose.ui.graphics.Color,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.2.sp),
                color = accent,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}
