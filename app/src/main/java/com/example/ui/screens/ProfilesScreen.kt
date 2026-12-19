package com.example.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.config.ProfileValidator
import com.example.config.ProtocolType
import com.example.config.SshProfileConfig
import com.example.config.StoredProfile
import com.example.config.ValidationResult
import com.example.ui.FormatUtils
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalVpnColors

@Composable
fun ProfilesScreen(
    profiles: List<StoredProfile>,
    selectedProfileId: String?,
    exportedBundleText: String?,
    pendingImportText: String?,
    onSelect: (String) -> Unit,
    onConnectProfile: (String) -> Unit,
    onSaveForm: (String?, SshProfileConfig, Boolean, Long?, () -> Unit) -> Unit,
    onSaveJson: (String?, String, Boolean, Long?, () -> Unit) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onExport: (String, String, Boolean, Boolean, Long?) -> Unit,
    onClearExported: () -> Unit,
    onImportBundle: (String, String, () -> Unit) -> Unit,
    onPickImportFile: () -> Unit,
    onClearPendingImport: () -> Unit,
    modifier: Modifier = Modifier
) {
    val vpnColors = LocalVpnColors.current
    var editorTarget by remember { mutableStateOf<StoredProfile?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var showImport by remember(pendingImportText) { mutableStateOf(pendingImportText != null) }
    var exportTarget by remember { mutableStateOf<StoredProfile?>(null) }
    var deleteTarget by remember { mutableStateOf<StoredProfile?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(modifier = Modifier.widthIn(max = 600.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Profiles",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Encrypted at rest via Android Keystore (AES-256-GCM)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = { showImport = true },
                        modifier = Modifier.testTag("import_profile_button")
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import")
                    }
                }

                Spacer(Modifier.height(12.dp))

                if (profiles.isEmpty()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SettingsEthernet,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(44.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text("No SSH profiles yet", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Add an authorized SSH server or import an encrypted .sshvpn bundle to get started.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(16.dp))
                            Button(
                                onClick = {
                                    editorTarget = null
                                    showEditor = true
                                },
                                modifier = Modifier.testTag("empty_add_profile_button")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Add SSH Profile")
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(profiles, key = { it.id }) { profile ->
                            val isSelected = profile.id == selectedProfileId
                            val isExpired = profile.isExpired()
                            ProfileCard(
                                profile = profile,
                                isSelected = isSelected,
                                isExpired = isExpired,
                                expiredColor = vpnColors.error,
                                onSelect = { onSelect(profile.id) },
                                onConnect = {
                                    onSelect(profile.id)
                                    onConnectProfile(profile.id)
                                },
                                onEdit = {
                                    editorTarget = profile
                                    showEditor = true
                                },
                                onDuplicate = { onDuplicate(profile.id) },
                                onExport = { exportTarget = profile },
                                onDelete = { deleteTarget = profile }
                            )
                        }
                        item { Spacer(Modifier.height(80.dp)) }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                editorTarget = null
                showEditor = true
            },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("add_profile_fab")
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "Add SSH profile")
        }
    }

    if (showEditor) {
        ProfileEditorDialog(
            initial = editorTarget,
            onDismiss = { showEditor = false },
            onSaveForm = { cfg, locked, expiry ->
                onSaveForm(editorTarget?.id, cfg, locked, expiry) { showEditor = false }
            },
            onSaveJson = { raw, locked, expiry ->
                onSaveJson(editorTarget?.id, raw, locked, expiry) { showEditor = false }
            }
        )
    }

    if (showImport) {
        ImportBundleDialog(
            initialText = pendingImportText.orEmpty(),
            onPickFile = onPickImportFile,
            onDismiss = {
                showImport = false
                onClearPendingImport()
            },
            onImport = { text, pass ->
                onImportBundle(text, pass) { showImport = false }
            }
        )
    }

    exportTarget?.let { target ->
        ExportBundleDialog(
            profile = target,
            exportedText = exportedBundleText,
            onDismiss = {
                exportTarget = null
                onClearExported()
            },
            onExport = { pass, lockExport, bindDevice, exp ->
                onExport(target.id, pass, lockExport, bindDevice, exp)
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete Profile?") },
            text = { Text("Permanently remove \"${target.displayTitle()}\" from this device?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(target.id)
                        deleteTarget = null
                    },
                    modifier = Modifier.testTag("confirm_delete_profile_button")
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ProfileCard(
    profile: StoredProfile,
    isSelected: Boolean,
    isExpired: Boolean,
    expiredColor: androidx.compose.ui.graphics.Color,
    onSelect: () -> Unit,
    onConnect: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (profile.isLocked) Icons.Rounded.Lock else Icons.Rounded.SettingsEthernet,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = profile.displayTitle(),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isSelected) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Selected profile",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Text(
                        text = profile.displaySubtitle(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (profile.isLocked || profile.isDeviceBound || profile.expiresAtUtcEpochMs != null) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (profile.isLocked) {
                        SmallTag("LOCKED", MaterialTheme.colorScheme.primary)
                    }
                    if (profile.isDeviceBound) {
                        SmallTag("DEVICE-BOUND", MaterialTheme.colorScheme.secondary)
                    }
                    profile.expiresAtUtcEpochMs?.let { exp ->
                        SmallTag(
                            text = if (isExpired) "EXPIRED" else "EXP ${FormatUtils.formatDateTime(exp)}",
                            color = if (isExpired) expiredColor else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!profile.isLocked) {
                        IconButton(onClick = onEdit, modifier = Modifier.testTag("edit_profile_button")) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Edit profile", modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = onDuplicate) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Duplicate profile", modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = onExport) {
                            Icon(Icons.Rounded.Share, contentDescription = "Export encrypted bundle", modifier = Modifier.size(20.dp))
                        }
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_profile_button")) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete profile",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                OutlinedButton(
                    onClick = onConnect,
                    enabled = !isExpired
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Connect")
                }
            }
        }
    }
}

@Composable
private fun SmallTag(text: String, color: androidx.compose.ui.graphics.Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.14f)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun ProfileEditorDialog(
    initial: StoredProfile?,
    onDismiss: () -> Unit,
    onSaveForm: (SshProfileConfig, Boolean, Long?) -> Unit,
    onSaveJson: (String, Boolean, Long?) -> Unit
) {
    // Deterrent screenshot protection while sensitive credentials are visible
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    var jsonMode by remember { mutableStateOf(false) }
    var remarks by remember { mutableStateOf(initial?.config?.remarks.orEmpty()) }
    var host by remember { mutableStateOf(initial?.config?.host.orEmpty()) }
    var port by remember { mutableStateOf((initial?.config?.port ?: 22).toString()) }
    var username by remember { mutableStateOf(initial?.config?.sshUsername.orEmpty()) }
    var password by remember { mutableStateOf(initial?.config?.sshPassword.orEmpty()) }
    var tlsEnabled by remember { mutableStateOf(initial?.config?.tlsEnabled ?: false) }
    var sniHost by remember { mutableStateOf(initial?.config?.tlsServerName.orEmpty()) }
    var payloadHost by remember { mutableStateOf(initial?.config?.payloadHost.orEmpty()) }
    var hostKeyPin by remember { mutableStateOf(initial?.config?.pinnedHostKeySha256.orEmpty()) }
    var remoteDns by remember { mutableStateOf(initial?.config?.remoteDnsHost ?: "1.1.1.1") }
    var mtuText by remember { mutableStateOf((initial?.config?.mtu ?: 1400).toString()) }
    var rawJson by remember {
        mutableStateOf(ProfileValidator.toJson(initial?.config ?: SshProfileConfig()))
    }
    var lockOnSave by remember { mutableStateOf(initial?.isLocked ?: false) }
    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add SSH Profile" else "Edit SSH Profile") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !jsonMode,
                        onClick = { jsonMode = false },
                        label = { Text("Form") }
                    )
                    FilterChip(
                        selected = jsonMode,
                        onClick = {
                            val built = SshProfileConfig(
                                type = if (tlsEnabled) ProtocolType.SSH_TLS.wireType else ProtocolType.SSH_TCP.wireType,
                                remarks = remarks,
                                host = host,
                                port = port.toIntOrNull() ?: 22,
                                sshUsername = username,
                                sshPassword = password,
                                payloadHost = payloadHost.takeIf { it.isNotBlank() },
                                tlsEnabled = tlsEnabled,
                                tlsServerName = sniHost.takeIf { it.isNotBlank() },
                                pinnedHostKeySha256 = hostKeyPin.takeIf { it.isNotBlank() },
                                remoteDnsHost = remoteDns,
                                mtu = mtuText.toIntOrNull() ?: 1400
                            )
                            rawJson = ProfileValidator.toJson(built)
                            jsonMode = true
                        },
                        label = { Text("JSON") }
                    )
                }

                if (jsonMode) {
                    OutlinedTextField(
                        value = rawJson,
                        onValueChange = { rawJson = it },
                        label = { Text("SSH Profile JSON (schemaVersion: 1)") },
                        textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        minLines = 10,
                        maxLines = 14,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = remarks,
                        onValueChange = { remarks = it },
                        label = { Text("Remarks / Label") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it },
                            label = { Text("Host / IPv4 *") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(2f)
                                .testTag("profile_host_input")
                        )
                        OutlinedTextField(
                            value = port,
                            onValueChange = { port = it.filter(Char::isDigit).take(5) },
                            label = { Text("Port *") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("SSH Username *") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_username_input")
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("SSH Password *") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_password_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("SSH over TLS (opt-in)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Requires a server endpoint that terminates TLS before SSH.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = tlsEnabled, onCheckedChange = { tlsEnabled = it })
                    }
                    if (tlsEnabled) {
                        OutlinedTextField(
                            value = sniHost,
                            onValueChange = { sniHost = it },
                            label = { Text("TLS Server Name / SNI (optional)") },
                            supportingText = { Text("Routing name only; certificate validation stays ON.") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = payloadHost,
                        onValueChange = { payloadHost = it },
                        label = { Text("HTTP Prelude Template (optional)") },
                        supportingText = { Text("Tokens: [host] [port] [crlf] [lf]. Requires proxy path.") },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = hostKeyPin,
                        onValueChange = { hostKeyPin = it },
                        label = { Text("Host Key SHA-256 Pin (optional)") },
                        placeholder = { Text("SHA256:...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = remoteDns,
                            onValueChange = { remoteDns = it },
                            label = { Text("Remote DNS") },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f)
                        )
                        OutlinedTextField(
                            value = mtuText,
                            onValueChange = { mtuText = it.filter(Char::isDigit).take(4) },
                            label = { Text("MTU") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = lockOnSave, onCheckedChange = { lockOnSave = it })
                    Text(
                        "Lock profile in UI (hides fields; not root-proof)",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (validationErrors.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            validationErrors.forEach { err ->
                                Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (jsonMode) {
                        when (val res = ProfileValidator.parseAndValidateJson(rawJson)) {
                            is ValidationResult.Invalid -> validationErrors = res.issues.map { "${it.fieldPath}: ${it.message}" }
                            is ValidationResult.Valid -> {
                                validationErrors = emptyList()
                                onSaveJson(rawJson, lockOnSave, initial?.expiresAtUtcEpochMs)
                            }
                        }
                    } else {
                        val candidate = SshProfileConfig(
                            type = if (tlsEnabled) ProtocolType.SSH_TLS.wireType else ProtocolType.SSH_TCP.wireType,
                            remarks = remarks,
                            host = host,
                            port = port.toIntOrNull() ?: 0,
                            sshUsername = username,
                            sshPassword = password,
                            payloadHost = payloadHost.takeIf { it.isNotBlank() },
                            tlsEnabled = tlsEnabled,
                            tlsServerName = sniHost.takeIf { it.isNotBlank() },
                            pinnedHostKeySha256 = hostKeyPin.takeIf { it.isNotBlank() },
                            remoteDnsHost = remoteDns,
                            mtu = mtuText.toIntOrNull() ?: 1400
                        )
                        when (val res = ProfileValidator.validate(candidate)) {
                            is ValidationResult.Invalid -> validationErrors = res.issues.map { "${it.fieldPath}: ${it.message}" }
                            is ValidationResult.Valid -> {
                                validationErrors = emptyList()
                                onSaveForm(res.value, lockOnSave, initial?.expiresAtUtcEpochMs)
                            }
                        }
                    }
                },
                modifier = Modifier.testTag("save_profile_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ImportBundleDialog(
    initialText: String,
    onPickFile: () -> Unit,
    onDismiss: () -> Unit,
    onImport: (String, String) -> Unit
) {
    var bundleText by remember(initialText) { mutableStateOf(initialText) }
    var passphrase by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Encrypted Bundle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Paste a versioned SVPN (.sshvpn) Base64 bundle or open one via the Android Document Picker.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = onPickFile, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Choose Bundle File")
                }
                OutlinedTextField(
                    value = bundleText,
                    onValueChange = { bundleText = it },
                    label = { Text("Bundle Text") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Passphrase") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onImport(bundleText, passphrase) }) { Text("Decrypt & Import") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ExportBundleDialog(
    profile: StoredProfile,
    exportedText: String?,
    onDismiss: () -> Unit,
    onExport: (String, Boolean, Boolean, Long?) -> Unit
) {
    val context = LocalContext.current
    var passphrase by remember { mutableStateOf("") }
    var lockExport by remember { mutableStateOf(false) }
    var bindDevice by remember { mutableStateOf(false) }
    var expiryDays by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export Encrypted Bundle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Anyone with the passphrase can decrypt a portable bundle. Passphrases are never stored or transmitted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (exportedText == null) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Strong Passphrase (min 8 chars)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = lockExport, onCheckedChange = { lockExport = it })
                        Text("Lock profile in recipient UI", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = bindDevice, onCheckedChange = { bindDevice = it })
                        Text("Bind to this install only (non-portable)", style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(
                        value = expiryDays,
                        onValueChange = { expiryDays = it.filter(Char::isDigit).take(4) },
                        label = { Text("Expires in days (optional, device clock)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = exportedText,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("SVPN v1 Encrypted Bundle (${profile.displayTitle()})") },
                        textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        minLines = 4,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("SSH VPN Bundle", exportedText))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Encrypted Bundle")
                    }
                }
            }
        },
        confirmButton = {
            if (exportedText == null) {
                Button(onClick = {
                    val expMs = expiryDays.toLongOrNull()?.takeIf { it > 0 }?.let {
                        System.currentTimeMillis() + it * 86_400_000L
                    }
                    onExport(passphrase, lockExport, bindDevice, expMs)
                }) { Text("Encrypt") }
            } else {
                Button(onClick = onDismiss) { Text("Done") }
            }
        },
        dismissButton = {
            if (exportedText == null) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
