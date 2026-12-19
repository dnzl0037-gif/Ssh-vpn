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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.example.R
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.config.ProtocolCapabilities

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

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
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Settings")
                }
                Spacer(Modifier.width(4.dp))
                Text("About SSH VPN", style = MaterialTheme.typography.headlineMedium)
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.ssh_vpn_logo),
                            contentDescription = "SSH VPN logo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(7.dp))
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "SSH VPN v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Single-process Android VpnService client for authorized SSH TCP tunneling with Keystore-encrypted local storage, bounded diagnostics, and zero telemetry.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Protocol Capability Matrix
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Protocol Capability Matrix", style = MaterialTheme.typography.titleMedium)
                    ProtocolCapabilities.matrix.forEachIndexed { idx, row ->
                        if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(row.protocol, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    row.status,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(
                                "TCP: ${row.tcp} • UDP: ${row.udp} • IPv4: ${row.ipv4} • IPv6: ${row.ipv6} • DNS: ${row.dns}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                row.notes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Honest Security & Threat Model
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Security Model & Honest Limitations", style = MaterialTheme.typography.titleMedium)
                    Bullet("Locked profiles hide fields and block edit/export in normal UI flows. They are NOT cryptographically unrecoverable from a rooted device, debugger, or modified APK.")
                    Bullet("FLAG_SECURE deters screenshots on the profile editor, but cannot stop external cameras or compromised devices.")
                    Bullet("Offline expiry checks rely on the device clock and can be altered by someone controlling the device.")
                    Bullet("Device binding ties bundles to a random Keystore-protected install ID. Reinstalling or factory resetting invalidates bound bundles.")
                    Bullet("SSH-over-TLS requires a TLS-terminating endpoint in front of SSH. SNI is a routing name and does not guarantee anonymity.")
                    Bullet("Zero analytics, crash SDKs, or telemetry. Network access contacts only your SSH server and configured HTTPS health-check URL.")
                }
            }

            // Third-party open source notices
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Third-Party Open Source Notices", style = MaterialTheme.typography.titleMedium)
                    Bullet("com.github.mwiede:jsch 2.28.9 — BSD-style / ISC License (SSH2 client).")
                    Bullet("com.squareup.okhttp3:okhttp 4.10.0 — Apache 2.0 (HTTPS health check over SOCKS5).")
                    Bullet("com.squareup.moshi:moshi-kotlin 1.15.2 — Apache 2.0 (JSON schema parsing).")
                    Bullet("AndroidX Compose, Material 3, Navigation, Room, DataStore — Apache 2.0.")
                    Bullet("Fonts: Space Grotesk, Inter, JetBrains Mono — SIL Open Font License 1.1.")
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun Bullet(text: String) {
    Text(
        text = "• $text",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
