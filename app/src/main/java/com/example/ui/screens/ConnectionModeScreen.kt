package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.config.ConnectionMode
import com.example.ui.theme.LocalVpnColors

@Composable
fun ConnectionModeScreen(
    selectedMode: ConnectionMode,
    onSelectMode: (ConnectionMode) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    val vpnColors = LocalVpnColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(modifier = Modifier.widthIn(max = 600.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("mode_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back"
                    )
                }
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Connection mode",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Choose a live SSH engine or configure a protocol profile",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("connection_mode_list")
            ) {
                items(ConnectionMode.entries, key = { it.wireType }) { mode ->
                    val isSelected = mode == selectedMode
                    val accent = modeAccentColor(mode)
                    val icon = modeIcon(mode)

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mode_card_${mode.wireType}")
                            .clickable { onSelectMode(mode) },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ),
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(accent.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = mode.displayName,
                                    tint = accent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = mode.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (mode.isEngineImplemented) {
                                            vpnColors.connected.copy(alpha = 0.14f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        }
                                    ) {
                                        Text(
                                            text = mode.engineBadge,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (mode.isEngineImplemented) {
                                                vpnColors.connected
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            maxLines = 1
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = mode.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            RadioButton(
                                selected = isSelected,
                                onClick = { onSelectMode(mode) }
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

fun modeIcon(mode: ConnectionMode): ImageVector = when (mode) {
    ConnectionMode.SSH -> Icons.Rounded.Terminal
    ConnectionMode.EDGE_SSH -> Icons.Rounded.Language
    ConnectionMode.XRAY -> Icons.Rounded.Hub
    ConnectionMode.OPENVPN -> Icons.Rounded.Shield
    ConnectionMode.WIREGUARD -> Icons.Rounded.VpnKey
    ConnectionMode.AMNEZIA_WG -> Icons.Rounded.Security
    ConnectionMode.UDP_CUSTOM -> Icons.Rounded.Speed
    ConnectionMode.QUIC_STORM -> Icons.Rounded.Bolt
    ConnectionMode.SSH_XHTTP -> Icons.Rounded.SwapHoriz
    ConnectionMode.ECLIPSE -> Icons.Rounded.Waves
    ConnectionMode.SSH_STRIPE -> Icons.Rounded.Terminal
    ConnectionMode.ETHERNOVA -> Icons.Rounded.Hub
    ConnectionMode.SLOW_DNS -> Icons.Rounded.Public
}

fun modeAccentColor(mode: ConnectionMode): Color = when (mode) {
    ConnectionMode.SSH -> Color(0xFF60A5FA)
    ConnectionMode.EDGE_SSH -> Color(0xFF10B981)
    ConnectionMode.XRAY -> Color(0xFF06B6D4)
    ConnectionMode.OPENVPN -> Color(0xFFF59E0B)
    ConnectionMode.WIREGUARD -> Color(0xFFEF4444)
    ConnectionMode.AMNEZIA_WG -> Color(0xFFF97316)
    ConnectionMode.UDP_CUSTOM -> Color(0xFFEAB308)
    ConnectionMode.QUIC_STORM -> Color(0xFF22D3EE)
    ConnectionMode.SSH_XHTTP -> Color(0xFF38BDF8)
    ConnectionMode.ECLIPSE -> Color(0xFFD946EF)
    ConnectionMode.SSH_STRIPE -> Color(0xFF4ADE80)
    ConnectionMode.ETHERNOVA -> Color(0xFFA78BFA)
    ConnectionMode.SLOW_DNS -> Color(0xFF2DD4BF)
}
