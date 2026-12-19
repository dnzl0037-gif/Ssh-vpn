package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.logging.AppLogger
import com.example.logging.LogEntry
import com.example.logging.LogSeverity
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalVpnColors
import com.example.ui.theme.LogDebugColor
import com.example.ui.theme.LogErrorColor
import com.example.ui.theme.LogWarnColor
import com.example.vpn.VpnRuntimeSnapshot

@Composable
fun LogsScreen(
    entries: List<LogEntry>,
    vpnSnapshot: VpnRuntimeSnapshot,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var severityFilter by remember { mutableStateOf<LogSeverity?>(null) }
    var showExportPreview by remember { mutableStateOf(false) }

    val filtered = remember(entries, severityFilter) {
        if (severityFilter == null) entries else entries.filter { it.severity == severityFilter }
    }

    LaunchedEffect(filtered.size) {
        if (filtered.isNotEmpty()) {
            listState.animateScrollToItem(filtered.size - 1)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(modifier = Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Diagnostics & Logs", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "${entries.size}/${AppLogger.MAX_ENTRIES} ring buffer • local-only • redacted",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row {
                    IconButton(
                        onClick = {
                            val text = AppLogger.exportRedactedText(
                                appVersion = BuildConfig.VERSION_NAME,
                                androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                                activeProtocol = vpnSnapshot.activeProtocolLabel,
                                connectionState = vpnSnapshot.state.displayLabel
                            )
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cb.setPrimaryClip(ClipData.newPlainText("SSH VPN Logs", text))
                        },
                        modifier = Modifier.testTag("copy_logs_button")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy redacted logs")
                    }
                    IconButton(
                        onClick = { showExportPreview = true },
                        modifier = Modifier.testTag("export_diagnostics_button")
                    ) {
                        Icon(Icons.Rounded.IosShare, contentDescription = "Preview diagnostic export")
                    }
                    IconButton(
                        onClick = onClearLogs,
                        modifier = Modifier.testTag("clear_logs_button")
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear logs")
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = severityFilter == null,
                    onClick = { severityFilter = null },
                    label = { Text("All") }
                )
                LogSeverity.entries.forEach { sev ->
                    FilterChip(
                        selected = severityFilter == sev,
                        onClick = { severityFilter = sev },
                        label = { Text(sev.label) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Card(
                modifier = Modifier.fillMaxSize(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                if (filtered.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "No log entries matching filter.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { it.id }) { entry ->
                            val sevColor = when (entry.severity) {
                                LogSeverity.ERROR -> LogErrorColor
                                LogSeverity.WARN -> LogWarnColor
                                LogSeverity.INFO -> MaterialTheme.colorScheme.primary
                                LogSeverity.DEBUG -> LogDebugColor
                            }
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "${entry.formattedTime} [${entry.severity.label.first()}] ",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = sevColor
                                )
                                Text(
                                    text = "${entry.tag}: ${entry.message}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showExportPreview) {
        val preview = remember(entries, vpnSnapshot) {
            AppLogger.exportRedactedText(
                appVersion = BuildConfig.VERSION_NAME,
                androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                activeProtocol = vpnSnapshot.activeProtocolLabel,
                connectionState = vpnSnapshot.state.displayLabel
            )
        }
        AlertDialog(
            onDismissRequest = { showExportPreview = false },
            title = { Text("Diagnostic Export Preview") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Review before sharing. Credentials, tokens, and locked-profile metadata are redacted by construction.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = preview,
                        onValueChange = {},
                        readOnly = true,
                        textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        minLines = 8,
                        maxLines = 12,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "SSH VPN Redacted Diagnostics")
                        putExtra(Intent.EXTRA_TEXT, preview)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share Redacted Diagnostics"))
                    showExportPreview = false
                }) {
                    Text("Share")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportPreview = false }) { Text("Close") }
            }
        )
    }
}
