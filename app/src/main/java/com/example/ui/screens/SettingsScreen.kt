package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.storage.AppSettings
import com.example.storage.AppThemeMode
import com.example.tunnel.HealthCheckResult
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalVpnColors
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettings,
    hardwareId: String,
    testingHealthCheck: Boolean,
    lastTestResult: HealthCheckResult?,
    onSelectTheme: (AppThemeMode) -> Unit,
    onCopyHardwareId: (String) -> Unit,
    onSaveHealthCheckUrl: (String) -> Unit,
    onSaveCloudVps: (String, String, Boolean) -> Unit,
    onClearCloudVps: () -> Unit,
    onRunHealthCheck: () -> Unit,
    onToggleAutoReconnect: (Boolean) -> Unit,
    onSetBackoffCap: (Int) -> Unit,
    onToggleWakeLock: (Boolean) -> Unit,
    onToggleStrictHostKey: (Boolean) -> Unit,
    onSetRetentionDays: (Int) -> Unit,
    onOpenVpnSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val vpnColors = LocalVpnColors.current
    var urlDraft by remember(settings.healthCheckUrl) { mutableStateOf(settings.healthCheckUrl) }
    var vpsUrlDraft by remember(settings.cloudVpsBaseUrl) { mutableStateOf(settings.cloudVpsBaseUrl) }
    var vpsTokenDraft by remember { mutableStateOf("") }
    var backoffSlider by remember(settings.reconnectMaxBackoffSeconds) {
        mutableFloatStateOf(settings.reconnectMaxBackoffSeconds.toFloat())
    }
    var retentionSlider by remember(settings.statsRetentionDays) {
        mutableFloatStateOf(settings.statsRetentionDays.toFloat())
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 600.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Settings", style = MaterialTheme.typography.headlineMedium)

            // Appearance / Theme selector
            SettingsCard(title = "Appearance", icon = Icons.Rounded.Palette) {
                Text(
                    "Persisted locally via DataStore and applied immediately.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onSelectTheme(mode) },
                            label = { Text(mode.label) },
                            modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}")
                        )
                    }
                }
            }

            // App Hardware ID card (unique per app installation, copyable for recipient-locked configs)
            SettingsCard(title = "App Hardware ID", icon = Icons.Rounded.Fingerprint) {
                Text(
                    "Share this unique ID with a config creator to lock a Cloud Config or .ssh file exclusively to this app installation.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = hardwareId.ifBlank { "Generating…" },
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("hardware_id_value")
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onCopyHardwareId(hardwareId) },
                        enabled = hardwareId.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("copy_hardware_id_button")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy ID")
                    }
                    OutlinedButton(
                        onClick = {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, hardwareId)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share App Hardware ID"))
                        },
                        enabled = hardwareId.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("share_hardware_id_button")
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share")
                    }
                }
            }

            // Account-free VPS Cloud Config endpoint configuration
            SettingsCard(title = "VPS Cloud Config Server", icon = Icons.Rounded.Cloud) {
                Text(
                    "Link your own VPS HTTPS endpoint for Cloud Config export & import — no Google login required. Payloads are end-to-end encrypted on device (POST /, GET /{id}, DELETE /{id}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = vpsUrlDraft,
                    onValueChange = { vpsUrlDraft = it },
                    label = { Text("VPS HTTPS URL") },
                    placeholder = { Text("https://your-vps.example.com/api/cloud-configs") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_vps_url_input")
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = vpsTokenDraft,
                    onValueChange = { vpsTokenDraft = it },
                    label = {
                        Text(if (settings.hasCloudVpsToken) "API Token (saved — leave blank to keep)" else "API Token (optional)")
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_vps_token_input")
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onSaveCloudVps(vpsUrlDraft, vpsTokenDraft, vpsTokenDraft.isNotBlank())
                            vpsTokenDraft = ""
                        },
                        modifier = Modifier.testTag("settings_vps_save_button")
                    ) {
                        Text("Save VPS")
                    }
                    if (settings.cloudVpsBaseUrl.isNotBlank() || settings.hasCloudVpsToken) {
                        OutlinedButton(
                            onClick = {
                                vpsUrlDraft = ""
                                vpsTokenDraft = ""
                                onClearCloudVps()
                            },
                            modifier = Modifier.testTag("settings_vps_clear_button")
                        ) {
                            Text("Clear")
                        }
                    }
                }
            }

            // Health check settings + manual tunnel test
            SettingsCard(title = "Tunnel Health Check", icon = Icons.Rounded.NetworkCheck) {
                OutlinedTextField(
                    value = urlDraft,
                    onValueChange = { urlDraft = it },
                    label = { Text("HTTPS Health-Check URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onSaveHealthCheckUrl(urlDraft) }) {
                        Text("Save URL")
                    }
                    Button(
                        onClick = onRunHealthCheck,
                        enabled = !testingHealthCheck,
                        modifier = Modifier.testTag("test_connection_button")
                    ) {
                        if (testingHealthCheck) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("Test Connection")
                    }
                }
                lastTestResult?.let { res ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = res.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (res.ok) vpnColors.connected else vpnColors.error
                    )
                }
            }

            // Connection behavior & security
            SettingsCard(title = "Tunnel & Reliability", icon = Icons.Rounded.Security) {
                ToggleRow(
                    title = "Auto-reconnect on drop",
                    subtitle = "Uses exponential backoff with jitter; stops when offline.",
                    checked = settings.autoReconnect,
                    onCheckedChange = onToggleAutoReconnect
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Max reconnect backoff: ${backoffSlider.roundToInt()}s",
                    style = MaterialTheme.typography.bodySmall
                )
                Slider(
                    value = backoffSlider,
                    onValueChange = { backoffSlider = it },
                    onValueChangeFinished = { onSetBackoffCap(backoffSlider.roundToInt()) },
                    valueRange = 10f..300f
                )
                ToggleRow(
                    title = "Log SSH host-key fingerprints",
                    subtitle = "Pinned SHA-256 keys are always strictly enforced.",
                    checked = settings.strictHostKeyVerification,
                    onCheckedChange = onToggleStrictHostKey
                )
                ToggleRow(
                    title = "Partial WakeLock while connected",
                    subtitle = "Helps keep SSH keep-alives responsive; increases battery usage.",
                    checked = settings.holdWakeLockWhileConnected,
                    onCheckedChange = onToggleWakeLock
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Stats retention: ${retentionSlider.roundToInt()} days",
                    style = MaterialTheme.typography.bodySmall
                )
                Slider(
                    value = retentionSlider,
                    onValueChange = { retentionSlider = it },
                    onValueChangeFinished = { onSetRetentionDays(retentionSlider.roundToInt()) },
                    valueRange = 7f..365f
                )
            }

            // Android system shortcuts
            SettingsCard(title = "Android System Controls", icon = Icons.Rounded.VpnKey) {
                OutlinedButton(onClick = onOpenVpnSettings, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.VpnKey, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open Android VPN Settings")
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = onOpenBatterySettings, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.BatterySaver, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Battery Optimization Settings (Optional)")
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Always-on VPN and \"Block connections without VPN\" are OS-controlled. Force-stopping the app prevents background restart.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // About / Notices / Capability Matrix
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("open_about_card")
                    .clickable(onClick = onOpenAbout),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("About SSH VPN", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Capability matrix, threat model, privacy & licenses",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
