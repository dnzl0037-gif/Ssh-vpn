package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.stats.LiveStatsSnapshot
import com.example.storage.SessionSummaryEntity
import com.example.ui.FormatUtils
import com.example.ui.theme.LocalVpnColors

@Composable
fun StatsScreen(
    liveStats: LiveStatsSnapshot,
    history: List<SessionSummaryEntity>,
    retentionDays: Int,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val vpnColors = LocalVpnColors.current
    var useBarChart by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    val dlValues = remember(liveStats.recentPoints) { liveStats.recentPoints.map { it.downloadBps } }
    val ulValues = remember(liveStats.recentPoints) { liveStats.recentPoints.map { it.uploadBps } }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(modifier = Modifier.widthIn(max = 600.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Traffic Stats", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "1s sampling • payload bytes at SSH boundary • ${retentionDays}d retention",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = { confirmClear = true },
                        modifier = Modifier.testTag("clear_stats_button")
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear traffic history")
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !useBarChart,
                        onClick = { useBarChart = false },
                        label = { Text("Line") },
                        leadingIcon = { Icon(Icons.Rounded.ShowChart, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.testTag("stats_line_toggle")
                    )
                    FilterChip(
                        selected = useBarChart,
                        onClick = { useBarChart = true },
                        label = { Text("Bar") },
                        leadingIcon = { Icon(Icons.Rounded.BarChart, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.testTag("stats_bar_toggle")
                    )
                }
            }
        }

        // Download chart card
        item {
            TrafficChartCard(
                title = "Download",
                icon = Icons.Rounded.ArrowDownward,
                color = vpnColors.downloadSeries,
                currentRate = liveStats.downloadRateBps,
                totalBytes = liveStats.totalDownloadedBytes,
                avgRate = liveStats.avgDownloadBps,
                peakRate = liveStats.peakDownloadBps,
                peakTimeEpochMs = liveStats.peakDownloadTimeEpochMs,
                values = dlValues,
                useBarChart = useBarChart
            )
        }

        // Upload chart card
        item {
            TrafficChartCard(
                title = "Upload",
                icon = Icons.Rounded.ArrowUpward,
                color = vpnColors.uploadSeries,
                currentRate = liveStats.uploadRateBps,
                totalBytes = liveStats.totalUploadedBytes,
                avgRate = liveStats.avgUploadBps,
                peakRate = liveStats.peakUploadBps,
                peakTimeEpochMs = liveStats.peakUploadTimeEpochMs,
                values = ulValues,
                useBarChart = useBarChart
            )
        }

        // Honest accounting summary note
        item {
            Card(
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Dropped Non-DNS UDP / IPv6 Guard Packets", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Totals measure tunnel payload bytes (excluding SSH framing). Force-stops or OS kills create unrecorded gaps.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = liveStats.droppedUdpPackets.toString(),
                        style = MaterialTheme.typography.headlineSmall,
                        color = vpnColors.degraded
                    )
                }
            }
        }

        item {
            Column(modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                Text(
                    "Persisted Session History (${history.size})",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        if (history.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Text(
                        "No completed or active sessions recorded yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        } else {
            items(history, key = { it.id }) { item ->
                Card(
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = item.profileDisplayLabel,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = FormatUtils.formatDateTime(item.startedAtEpochMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${item.protocolLabel}${if (item.wasResumed) " (resumed)" else ""} • DL ${FormatUtils.formatBytes(item.downloadedBytes)} • UL ${FormatUtils.formatBytes(item.uploadedBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Peak DL ${FormatUtils.formatRate(item.peakDownloadBps)} @ ${FormatUtils.formatTime24(item.peakDownloadTimeEpochMs)} • Peak UL ${FormatUtils.formatRate(item.peakUploadBps)} @ ${FormatUtils.formatTime24(item.peakUploadTimeEpochMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear Traffic History?") },
            text = { Text("All persisted session summaries and traffic samples will be deleted from Room storage.") },
            confirmButton = {
                TextButton(onClick = {
                    onClearHistory()
                    confirmClear = false
                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun TrafficChartCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    color: Color,
    currentRate: Long,
    totalBytes: Long,
    avgRate: Long,
    peakRate: Long,
    peakTimeEpochMs: Long,
    values: List<Long>,
    useBarChart: Boolean
) {
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    Card(
        modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(title, style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = FormatUtils.formatRate(currentRate),
                    style = MaterialTheme.typography.labelMedium,
                    color = color,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.height(10.dp))

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
            ) {
                val w = size.width
                val h = size.height
                val gridLines = 3
                repeat(gridLines + 1) { i ->
                    val y = (h / gridLines) * i
                    drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx())
                }

                if (values.isEmpty()) return@Canvas
                val maxVal = (values.maxOrNull() ?: 1L).coerceAtLeast(1024L).toFloat()

                if (useBarChart) {
                    val slotW = w / values.size.coerceAtLeast(1)
                    val barW = (slotW * 0.68f).coerceAtLeast(2f)
                    values.forEachIndexed { idx, v ->
                        val ratio = (v.toFloat() / maxVal).coerceIn(0f, 1f)
                        val barH = (ratio * h).coerceAtLeast(if (v > 0) 3f else 0f)
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(idx * slotW + (slotW - barW) / 2f, h - barH),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(3f, 3f)
                        )
                    }
                } else {
                    val stepX = if (values.size > 1) w / (values.size - 1) else w
                    val path = Path()
                    val fillPath = Path()
                    values.forEachIndexed { idx, v ->
                        val x = idx * stepX
                        val y = h - ((v.toFloat() / maxVal).coerceIn(0f, 1f) * (h - 6.dp.toPx()))
                        if (idx == 0) {
                            path.moveTo(x, y)
                            fillPath.moveTo(x, h)
                            fillPath.lineTo(x, y)
                        } else {
                            path.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                    }
                    fillPath.lineTo((values.size - 1).coerceAtLeast(0) * stepX, h)
                    fillPath.close()
                    drawPath(fillPath, color = color.copy(alpha = 0.14f))
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StatChip("Total", FormatUtils.formatBytes(totalBytes))
                StatChip("Avg", FormatUtils.formatRate(avgRate))
                StatChip("Peak (${FormatUtils.formatTime24(peakTimeEpochMs)})", FormatUtils.formatRate(peakRate))
            }
        }
    }
}

@Composable
private fun StatChip(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
