package com.example.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cloud.CloudConfigRecord
import com.example.cloud.CloudExportResult
import com.example.config.StoredProfile
import com.example.ui.FormatUtils
import com.example.ui.theme.LocalVpnColors

@Composable
fun ProfilesScreen(
    profiles: List<StoredProfile>,
    selectedProfileId: String?,
    pendingImportFileName: String?,
    cloudSignedIn: Boolean,
    cloudBusy: Boolean,
    cloudExportResult: CloudExportResult?,
    cloudPassphrasePromptLabel: String?,
    cloudExports: List<CloudConfigRecord>,
    hardwareId: String,
    onCopyHardwareId: (String) -> Unit,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    onSignOutCloud: () -> Unit,
    onSelect: (String) -> Unit,
    onConnectProfile: (String) -> Unit,
    onOpenModePicker: () -> Unit,
    onEditProfile: (StoredProfile) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onClearAllProfiles: () -> Unit,
    onExportCloud: (String, String, Boolean, List<String>, String, Long?, Boolean, String?) -> Unit,
    onExportSshFile: (String, String, Boolean, List<String>, Boolean, Long?, String?) -> Unit,
    onClearExported: () -> Unit,
    onPickSshFile: () -> Unit,
    onImportSshFile: (String, () -> Unit) -> Unit,
    onImportCloudCode: (String, String, () -> Unit) -> Unit,
    onDeleteCloudExport: (String) -> Unit,
    onClearPendingImport: () -> Unit,
    modifier: Modifier = Modifier
) {
    val vpnColors = LocalVpnColors.current
    var showImport by remember(pendingImportFileName) { mutableStateOf(pendingImportFileName != null) }
    var showMyCloud by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Profiles",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Keystore encrypted • .ssh & Cloud Config",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = onOpenModePicker,
                            modifier = Modifier.testTag("open_modes_button")
                        ) {
                            Text("Modes")
                        }
                        OutlinedButton(
                            onClick = { showImport = true },
                            modifier = Modifier.testTag("import_profile_button")
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Import")
                        }
                        Box {
                            IconButton(
                                onClick = { showMenu = true },
                                modifier = Modifier.testTag("profiles_more_menu_button")
                            ) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = "More profile options")
                            }
                            DropdownMenu(
                                expanded = showMenu,
                                onDismissRequest = { showMenu = false }
                            ) {
                                val exportable = profiles.firstOrNull { it.id == selectedProfileId && !it.isReExportBlocked }
                                    ?: profiles.firstOrNull { !it.isReExportBlocked }
                                DropdownMenuItem(
                                    text = { Text("Export Config") },
                                    leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                                    enabled = exportable != null,
                                    onClick = {
                                        showMenu = false
                                        exportTarget = exportable
                                    },
                                    modifier = Modifier.testTag("menu_export_config")
                                )
                                DropdownMenuItem(
                                    text = { Text("My Cloud Exports") },
                                    leadingIcon = { Icon(Icons.Rounded.Cloud, contentDescription = null) },
                                    onClick = {
                                        showMenu = false
                                        showMyCloud = true
                                    },
                                    modifier = Modifier.testTag("menu_my_cloud_exports")
                                )
                                DropdownMenuItem(
                                    text = { Text("Copy My Hardware ID") },
                                    leadingIcon = { Icon(Icons.Rounded.Fingerprint, contentDescription = null) },
                                    enabled = hardwareId.isNotBlank(),
                                    onClick = {
                                        showMenu = false
                                        onCopyHardwareId(hardwareId)
                                    },
                                    modifier = Modifier.testTag("menu_copy_hardware_id")
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "Clear All Profiles",
                                            color = if (profiles.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = null,
                                            tint = if (profiles.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    enabled = profiles.isNotEmpty(),
                                    onClick = {
                                        showMenu = false
                                        showClearAllConfirm = true
                                    },
                                    modifier = Modifier.testTag("menu_clear_all_profiles")
                                )
                            }
                        }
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
                            Text("No profiles yet", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Choose a connection mode, import a .ssh file, or paste a 6-character + 8-emoji Cloud Config code.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(16.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onOpenModePicker,
                                    modifier = Modifier.testTag("empty_add_profile_button")
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Add Profile")
                                }
                                OutlinedButton(
                                    onClick = { showImport = true },
                                    modifier = Modifier.testTag("empty_import_button")
                                ) {
                                    Text("Import")
                                }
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
                                onEdit = { onEditProfile(profile) },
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
            onClick = onOpenModePicker,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("add_profile_fab")
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "Choose connection mode and add profile")
        }
    }

    if (showImport) {
        ImportProfileDialog(
            selectedFileName = pendingImportFileName,
            cloudSignedIn = cloudSignedIn,
            cloudBusy = cloudBusy,
            cloudPassphrasePromptLabel = cloudPassphrasePromptLabel,
            onAuthSuccess = onAuthSuccess,
            onAuthError = onAuthError,
            onPickSshFile = onPickSshFile,
            onImportSshFile = { pass ->
                onImportSshFile(pass) { showImport = false }
            },
            onImportCloudCode = { code, pass ->
                onImportCloudCode(code, pass) { showImport = false }
            },
            onDismiss = {
                showImport = false
                onClearPendingImport()
            }
        )
    }

    exportTarget?.let { target ->
        ExportProfileDialog(
            profile = target,
            cloudSignedIn = cloudSignedIn,
            cloudBusy = cloudBusy,
            cloudExportResult = cloudExportResult,
            onAuthSuccess = onAuthSuccess,
            onAuthError = onAuthError,
            onExportCloud = { label, lock, fields, pass, exp, bindSelf, targetHwId ->
                onExportCloud(target.id, label, lock, fields, pass, exp, bindSelf, targetHwId)
            },
            onExportSshFile = { pass, lock, fields, bind, exp, targetHwId ->
                onExportSshFile(target.id, pass, lock, fields, bind, exp, targetHwId)
                exportTarget = null
                onClearExported()
            },
            onDismiss = {
                exportTarget = null
                onClearExported()
            }
        )
    }

    if (showMyCloud) {
        MyCloudExportsDialog(
            cloudSignedIn = cloudSignedIn,
            exports = cloudExports,
            onAuthSuccess = onAuthSuccess,
            onAuthError = onAuthError,
            onDeleteExport = onDeleteCloudExport,
            onSignOut = onSignOutCloud,
            onDismiss = { showMyCloud = false }
        )
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = { Text("Clear All Profiles?") },
            text = { Text("Permanently remove all ${profiles.size} saved profile(s) from this device? Cloud exports you uploaded are not deleted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAllProfiles()
                        showClearAllConfirm = false
                    },
                    modifier = Modifier.testTag("confirm_clear_all_profiles_button")
                ) {
                    Text("Clear All", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllConfirm = false }) { Text("Cancel") }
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
                val accent = modeAccentColor(profile.connectionMode)
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (profile.isLocked) Icons.Rounded.Lock else modeIcon(profile.connectionMode),
                        contentDescription = null,
                        tint = accent,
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

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallTag(
                    text = if (profile.connectionMode.isEngineImplemented) "LIVE" else "CONFIG ONLY",
                    color = if (profile.connectionMode.isEngineImplemented) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (profile.isFullyLocked) {
                    SmallTag("LOCKED", MaterialTheme.colorScheme.primary)
                } else if (profile.isLocked) {
                    SmallTag("LOCKED (${profile.lockedFields.size})", MaterialTheme.colorScheme.primary)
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

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!profile.isFullyLocked) {
                        IconButton(onClick = onEdit, modifier = Modifier.testTag("edit_profile_button")) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Edit profile", modifier = Modifier.size(20.dp))
                        }
                    }
                    if (!profile.isReExportBlocked) {
                        IconButton(onClick = onDuplicate) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Duplicate profile", modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = onExport, modifier = Modifier.testTag("export_profile_button")) {
                            Icon(Icons.Rounded.Share, contentDescription = "Export to Cloud or .ssh file", modifier = Modifier.size(20.dp))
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
