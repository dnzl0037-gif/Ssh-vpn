package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.cloud.CloudConfigCode
import com.example.cloud.CloudConfigRecord
import com.example.cloud.CloudExportResult
import com.example.config.ConfigLockField
import com.example.config.StoredProfile
import com.example.storage.HardwareId
import com.example.ui.FormatUtils
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun ImportProfileDialog(
    selectedFileName: String?,
    vpsBaseUrl: String,
    cloudBusy: Boolean,
    cloudPassphrasePromptLabel: String?,
    onSaveVpsConfig: (String, String) -> Unit,
    onPickSshFile: () -> Unit,
    onImportSshFile: (String) -> Unit,
    onImportCloudCode: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var importTab by remember { mutableStateOf(0) } // 0 = .ssh File, 1 = Cloud Config
    var filePassphrase by remember { mutableStateOf("") }
    var cloudCodeInput by remember { mutableStateOf("") }
    var cloudPassphrase by remember { mutableStateOf("") }

    val vpsConfigured = vpsBaseUrl.isNotBlank()
    val (charCount, emojiCount) = remember(cloudCodeInput) { CloudConfigCode.countParts(cloudCodeInput) }
    val parsedCloudCode = remember(cloudCodeInput) { CloudConfigCode.parse(cloudCodeInput) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Profile") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = importTab == 0,
                        onClick = { importTab = 0 },
                        leadingIcon = { Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(".ssh File") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("import_tab_file")
                    )
                    FilterChip(
                        selected = importTab == 1,
                        onClick = { importTab = 1 },
                        leadingIcon = { Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Cloud Config") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("import_tab_cloud")
                    )
                }

                if (importTab == 0) {
                    Text(
                        "Open an encrypted .ssh configuration file from your device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onPickSshFile,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("choose_ssh_file_button")
                    ) {
                        Icon(
                            imageVector = if (selectedFileName != null) Icons.Rounded.CheckCircle else Icons.Rounded.FileOpen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = selectedFileName ?: "Choose .ssh File",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedTextField(
                        value = filePassphrase,
                        onValueChange = { filePassphrase = it },
                        label = { Text("File Passphrase") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("import_file_passphrase")
                    )
                } else {
                    Text(
                        "Enter the 6-character + 8-emoji Cloud Config code from your VPS — no login required.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!vpsConfigured) {
                        VpsServerSetupCard(
                            description = "Link your VPS Cloud Config HTTPS endpoint to fetch configs without Google login.",
                            onSave = onSaveVpsConfig
                        )
                    } else {
                        OutlinedTextField(
                            value = cloudCodeInput,
                            onValueChange = { cloudCodeInput = it },
                            label = { Text("Cloud Config Code") },
                            placeholder = { Text("AB3K9P • 🔥🚀🛡⚡🌐🔑💎🛰") },
                            singleLine = false,
                            maxLines = 2,
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val pasted = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                        if (!pasted.isNullOrBlank()) cloudCodeInput = pasted.trim()
                                    }
                                ) {
                                    Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste code")
                                }
                            },
                            supportingText = {
                                val status = if (parsedCloudCode != null) {
                                    "Valid code: 6/6 text • 8/8 emojis"
                                } else {
                                    "$charCount/6 text • $emojiCount/8 emojis"
                                }
                                Text(
                                    text = status,
                                    color = if (parsedCloudCode != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("import_cloud_code_input")
                        )

                        if (cloudPassphrasePromptLabel != null) {
                            Text(
                                text = "\"$cloudPassphrasePromptLabel\" requires an extra passphrase.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        OutlinedTextField(
                            value = cloudPassphrase,
                            onValueChange = { cloudPassphrase = it },
                            label = { Text("Passphrase (if required)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("import_cloud_passphrase")
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (importTab == 0) {
                Button(
                    onClick = { onImportSshFile(filePassphrase) },
                    enabled = selectedFileName != null && filePassphrase.isNotEmpty(),
                    modifier = Modifier.testTag("import_file_confirm")
                ) {
                    Text("Decrypt & Import")
                }
            } else if (vpsConfigured) {
                Button(
                    onClick = { onImportCloudCode(cloudCodeInput, cloudPassphrase) },
                    enabled = !cloudBusy && parsedCloudCode != null,
                    modifier = Modifier.testTag("import_cloud_confirm")
                ) {
                    if (cloudBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text("Fetch & Import")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun ExportProfileDialog(
    profile: StoredProfile,
    vpsBaseUrl: String,
    cloudBusy: Boolean,
    cloudExportResult: CloudExportResult?,
    onSaveVpsConfig: (String, String) -> Unit,
    onExportCloud: (String, Boolean, List<String>, String, Long?, Boolean, String?) -> Unit,
    onExportSshFile: (String, Boolean, List<String>, Boolean, Long?, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var exportTab by remember { mutableStateOf(0) } // 0 = Cloud Export, 1 = .ssh File
    var lockExport by remember { mutableStateOf(false) }
    val selectedLockFields = remember {
        mutableStateListOf(
            ConfigLockField.SERVER_HOST_PORT.wireKey,
            ConfigLockField.CREDENTIALS.wireKey,
            ConfigLockField.RE_EXPORT.wireKey
        )
    }

    var cloudLabel by remember { mutableStateOf(profile.displayTitle().take(40)) }
    var useExtraPassphrase by remember { mutableStateOf(false) }
    var extraPassphrase by remember { mutableStateOf("") }
    var filePassphrase by remember { mutableStateOf("") }
    // Hardware ID binding mode: 0 = Any app, 1 = This app, 2 = Specific recipient Hardware ID
    var hwBindMode by remember { mutableStateOf(0) }
    var targetHardwareId by remember { mutableStateOf("") }
    var expiryDays by remember { mutableStateOf("") }

    val vpsConfigured = vpsBaseUrl.isNotBlank()
    val targetHwValid = remember(hwBindMode, targetHardwareId) {
        hwBindMode != 2 || HardwareId.isValid(targetHardwareId)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export Config") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (cloudExportResult != null) {
                    CloudExportSuccessCard(
                        result = cloudExportResult,
                        onCopy = {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("Cloud Config Code", cloudExportResult.displayCode))
                        },
                        onShare = {
                            val shareText = buildString {
                                append("SSH VPN Cloud Config: ${cloudExportResult.label}\n")
                                append("Code: ${cloudExportResult.displayCode}\n")
                                if (cloudExportResult.lockEnabled) {
                                    append("Mode: Locked (${cloudExportResult.lockedFields.size} features locked)\n")
                                } else {
                                    append("Mode: Unlocked\n")
                                }
                                if (cloudExportResult.isDeviceBound) {
                                    append("Locked to specific App Hardware ID\n")
                                }
                                if (cloudExportResult.passphraseProtected) {
                                    append("Note: Requires the creator's passphrase.")
                                }
                            }
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, shareText)
                            }
                            context.startActivity(Intent.createChooser(intent, "Share Cloud Config Code"))
                        }
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = exportTab == 0,
                            onClick = { exportTab = 0 },
                            leadingIcon = { Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Cloud Export") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("export_tab_cloud")
                        )
                        FilterChip(
                            selected = exportTab == 1,
                            onClick = { exportTab = 1 },
                            leadingIcon = { Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(".ssh File") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("export_tab_file")
                        )
                    }

                    // Lock mode selector (shared by both Cloud Export and .ssh File)
                    Text("Export Protection", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !lockExport,
                            onClick = { lockExport = false },
                            leadingIcon = { Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Unlocked") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("export_mode_unlocked")
                        )
                        FilterChip(
                            selected = lockExport,
                            onClick = { lockExport = true },
                            leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Locked") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("export_mode_locked")
                        )
                    }

                    if (lockExport) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Select features to lock",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(
                                            onClick = {
                                                selectedLockFields.clear()
                                                selectedLockFields.addAll(ConfigLockField.ALL_LIST)
                                            }
                                        ) { Text("All") }
                                        TextButton(onClick = { selectedLockFields.clear() }) { Text("Clear") }
                                    }
                                }
                                ConfigLockField.entries.forEach { field ->
                                    val checked = field.wireKey in selectedLockFields
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { isChecked ->
                                                if (isChecked) {
                                                    if (field.wireKey !in selectedLockFields) selectedLockFields.add(field.wireKey)
                                                } else {
                                                    selectedLockFields.remove(field.wireKey)
                                                }
                                            },
                                            modifier = Modifier.testTag("lock_field_${field.wireKey}")
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(field.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                            Text(
                                                field.description,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Hardware ID binding selector (shared by both Cloud Export and .ssh File)
                    Text("Hardware ID Lock (Optional)", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = hwBindMode == 0,
                            onClick = { hwBindMode = 0 },
                            label = { Text("Any App", maxLines = 1) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hw_bind_any")
                        )
                        FilterChip(
                            selected = hwBindMode == 1,
                            onClick = { hwBindMode = 1 },
                            label = { Text("This App", maxLines = 1) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hw_bind_self")
                        )
                        FilterChip(
                            selected = hwBindMode == 2,
                            onClick = { hwBindMode = 2 },
                            label = { Text("Target ID", maxLines = 1) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hw_bind_target")
                        )
                    }
                    if (hwBindMode == 1) {
                        Text(
                            "Only this app installation will be able to import this config.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (hwBindMode == 2) {
                        OutlinedTextField(
                            value = targetHardwareId,
                            onValueChange = { targetHardwareId = it },
                            label = { Text("Recipient Hardware ID") },
                            placeholder = { Text("Paste ID from recipient's app") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(Icons.Rounded.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val pasted = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                        if (!pasted.isNullOrBlank()) targetHardwareId = pasted.trim()
                                    }
                                ) {
                                    Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste Hardware ID")
                                }
                            },
                            isError = targetHardwareId.isNotBlank() && !targetHwValid,
                            supportingText = {
                                val text = when {
                                    targetHardwareId.isBlank() -> "Locked exclusively to this recipient's app install."
                                    targetHwValid -> "Valid Hardware ID — only this recipient can import."
                                    else -> "Invalid format. Paste the full ID copied from their app."
                                }
                                Text(
                                    text = text,
                                    color = if (targetHwValid && targetHardwareId.isNotBlank()) {
                                        MaterialTheme.colorScheme.primary
                                    } else if (!targetHwValid) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("export_target_hardware_id_input")
                        )
                    }

                    if (exportTab == 0) {
                        if (!vpsConfigured) {
                            VpsServerSetupCard(
                                description = "Link your VPS Cloud Config HTTPS endpoint to publish configs and receive a share code — no Google login.",
                                onSave = onSaveVpsConfig
                            )
                        } else {
                            Text(
                                "Encrypts locally with AES-256-GCM, uploads to your VPS, and returns a 6-character + 8-emoji share code.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = cloudLabel,
                                onValueChange = { cloudLabel = it.take(80) },
                                label = { Text("Config Label") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Require extra passphrase", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                    Text(
                                        "Optional second lock on top of the share code.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(checked = useExtraPassphrase, onCheckedChange = { useExtraPassphrase = it })
                            }
                            if (useExtraPassphrase) {
                                OutlinedTextField(
                                    value = extraPassphrase,
                                    onValueChange = { extraPassphrase = it },
                                    label = { Text("Extra Passphrase (min 4 chars)") },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            OutlinedTextField(
                                value = expiryDays,
                                onValueChange = { expiryDays = it.filter(Char::isDigit).take(4) },
                                label = { Text("Expires in days (optional)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    } else {
                        OutlinedTextField(
                            value = filePassphrase,
                            onValueChange = { filePassphrase = it },
                            label = { Text("Strong Passphrase (min 8 chars)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = expiryDays,
                            onValueChange = { expiryDays = it.filter(Char::isDigit).take(4) },
                            label = { Text("Expires in days (optional)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (cloudExportResult != null) {
                Button(onClick = onDismiss) { Text("Done") }
            } else if (exportTab == 0) {
                if (vpsConfigured) {
                    Button(
                        enabled = !cloudBusy && (!lockExport || selectedLockFields.isNotEmpty()) && targetHwValid,
                        onClick = {
                            val expMs = expiryDays.toLongOrNull()?.takeIf { it > 0 }?.let {
                                System.currentTimeMillis() + it * 86_400_000L
                            }
                            onExportCloud(
                                cloudLabel,
                                lockExport,
                                if (lockExport) selectedLockFields.toList() else emptyList(),
                                if (useExtraPassphrase) extraPassphrase else "",
                                expMs,
                                hwBindMode == 1,
                                if (hwBindMode == 2) targetHardwareId.trim() else null
                            )
                        },
                        modifier = Modifier.testTag("export_cloud_confirm")
                    ) {
                        if (cloudBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text("Generate & Export")
                        }
                    }
                }
            } else {
                Button(
                    enabled = filePassphrase.length >= 8 && (!lockExport || selectedLockFields.isNotEmpty()) && targetHwValid,
                    onClick = {
                        val expMs = expiryDays.toLongOrNull()?.takeIf { it > 0 }?.let {
                            System.currentTimeMillis() + it * 86_400_000L
                        }
                        onExportSshFile(
                            filePassphrase,
                            lockExport,
                            if (lockExport) selectedLockFields.toList() else emptyList(),
                            hwBindMode == 1,
                            expMs,
                            if (hwBindMode == 2) targetHardwareId.trim() else null
                        )
                    },
                    modifier = Modifier.testTag("export_file_confirm")
                ) {
                    Text("Save .ssh File")
                }
            }
        },
        dismissButton = {
            if (cloudExportResult == null) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun VpsServerSetupCard(
    description: String,
    onSave: (String, String) -> Unit
) {
    var urlDraft by remember { mutableStateOf("") }
    var tokenDraft by remember { mutableStateOf("") }
    val validUrl = urlDraft.trim().startsWith("https://", ignoreCase = true)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Dns,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "VPS Cloud Config Endpoint",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = urlDraft,
                onValueChange = { urlDraft = it },
                label = { Text("VPS HTTPS URL") },
                placeholder = { Text("https://your-vps.example.com/api/cloud-configs") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vps_inline_url_input")
            )
            OutlinedTextField(
                value = tokenDraft,
                onValueChange = { tokenDraft = it },
                label = { Text("API Token (optional)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vps_inline_token_input")
            )
            Button(
                onClick = { onSave(urlDraft.trim(), tokenDraft.trim()) },
                enabled = validUrl,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vps_inline_save_button")
            ) {
                Text("Save VPS Endpoint")
            }
        }
    }
}

@Composable
private fun CloudExportSuccessCard(
    result: CloudExportResult,
    onCopy: () -> Unit,
    onShare: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Rounded.CloudDone,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(40.dp)
        )
        Text("Cloud Config Published", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            text = buildString {
                append(
                    if (result.lockEnabled) "Locked (${result.lockedFields.size} feature(s) locked)"
                    else "Unlocked config"
                )
                if (result.isDeviceBound) append(" • Hardware-ID locked")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val usingLocalFormat = result.displayCode == result.code.display
                if (usingLocalFormat) {
                    Text(
                        text = result.code.textPart,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            letterSpacing = 4.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = result.code.emojis.joinToString(""),
                        fontSize = 24.sp,
                        textAlign = TextAlign.Center
                    )
                } else {
                    Text(
                        text = result.displayCode,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onCopy, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy")
            }
            Button(onClick = onShare, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Share")
            }
        }
    }
}

@Composable
fun MyCloudExportsDialog(
    vpsBaseUrl: String,
    exports: List<CloudConfigRecord>,
    onSaveVpsConfig: (String, String) -> Unit,
    onDeleteExport: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("My Cloud Exports") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (vpsBaseUrl.isBlank()) {
                    VpsServerSetupCard(
                        description = "Set your VPS Cloud Config endpoint in order to publish or revoke Cloud Configs — no Google account needed.",
                        onSave = onSaveVpsConfig
                    )
                } else {
                    Text(
                        text = "VPS: $vpsBaseUrl",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (exports.isEmpty()) {
                    Text(
                        "You haven't published any Cloud Configs from this device yet. Tap Share on any profile and pick Cloud Export.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    exports.forEach { rec ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = rec.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cb.setPrimaryClip(ClipData.newPlainText("Cloud Config Code", rec.displayCode))
                                        }
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy code", modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(onClick = { onDeleteExport(rec.id) }) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "Revoke cloud export",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = rec.displayCode,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
                                )
                                val lockLabel = if (rec.lockEnabled) "Locked (${rec.lockedFields.size})" else "Unlocked"
                                val expLabel = rec.expiresAtMs?.let { " • Exp ${FormatUtils.formatDateTime(it)}" }.orEmpty()
                                Text(
                                    text = "$lockLabel • ${rec.mode.uppercase()}$expLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Close") }
        }
    )
}
