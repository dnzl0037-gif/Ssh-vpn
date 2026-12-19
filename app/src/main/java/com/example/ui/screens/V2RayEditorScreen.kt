package com.example.ui.screens

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.view.WindowManager
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import com.example.config.ConnectionMode
import com.example.config.ProfileValidator
import com.example.config.ShareLinkParser
import com.example.config.ShareLinkResult
import com.example.config.SshConnectionMethod
import com.example.config.SshProfileConfig
import com.example.config.StoredProfile
import com.example.config.V2RayConfig
import com.example.config.V2RayHeaderType
import com.example.config.V2RayNetwork
import com.example.config.V2RayProtocol
import com.example.config.V2RaySecurity
import com.example.config.ValidationResult
import com.example.ui.theme.LocalVpnColors

@Composable
fun V2RayEditorScreen(
    initial: StoredProfile?,
    onSave: (String?, SshProfileConfig, Boolean, Long?, () -> Unit) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val vpnColors = LocalVpnColors.current
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    val startCfg = initial?.config?.v2rayConfig ?: V2RayConfig()
    var remarks by remember { mutableStateOf(initial?.config?.remarks.orEmpty()) }
    var shareLinkText by remember { mutableStateOf("") }
    var importFeedback by remember { mutableStateOf<String?>(null) }
    var importIsError by remember { mutableStateOf(false) }

    var protocol by remember { mutableStateOf(V2RayProtocol.fromWireType(startCfg.protocol)) }
    var address by remember { mutableStateOf(startCfg.address) }
    var port by remember { mutableStateOf(startCfg.port.toString()) }
    var userId by remember { mutableStateOf(startCfg.userId) }
    var flow by remember { mutableStateOf(startCfg.flow) }
    var encryption by remember { mutableStateOf(startCfg.encryption) }
    var network by remember { mutableStateOf(V2RayNetwork.fromWireType(startCfg.network)) }
    var headerType by remember { mutableStateOf(V2RayHeaderType.fromWireType(startCfg.headerType)) }
    var security by remember { mutableStateOf(V2RaySecurity.fromWireType(startCfg.security)) }
    var sni by remember { mutableStateOf(startCfg.sni) }
    var fingerprint by remember { mutableStateOf(startCfg.fingerprint) }
    var alpn by remember { mutableStateOf(startCfg.alpn) }
    var wsPath by remember { mutableStateOf(startCfg.wsPath) }
    var hostHeader by remember { mutableStateOf(startCfg.hostHeader) }
    var grpcServiceName by remember { mutableStateOf(startCfg.grpcServiceName) }
    var realityPublicKey by remember { mutableStateOf(startCfg.realityPublicKey) }
    var realityShortId by remember { mutableStateOf(startCfg.realityShortId) }
    var certPin by remember { mutableStateOf(startCfg.certPinSha256) }
    var allowInsecureWithPin by remember { mutableStateOf(startCfg.allowInsecureWithPin) }
    var connectionMethod by remember { mutableStateOf(SshConnectionMethod.fromWireType(startCfg.connectionMethod)) }
    var customPayloadEnabled by remember { mutableStateOf(startCfg.customPayloadEnabled) }
    var customPayloadTemplate by remember { mutableStateOf(startCfg.customPayloadTemplate) }
    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }

    val applyShareLink: (String) -> Unit = { raw ->
        when (val parsed = ShareLinkParser.parse(raw)) {
            is ShareLinkResult.Error -> {
                importFeedback = parsed.message
                importIsError = true
            }
            is ShareLinkResult.Success -> {
                val p = parsed.value
                val c = p.config
                if (p.remarks.isNotBlank()) remarks = p.remarks
                protocol = V2RayProtocol.fromWireType(c.protocol)
                address = c.address
                port = c.port.toString()
                userId = c.userId
                flow = c.flow
                encryption = c.encryption
                network = V2RayNetwork.fromWireType(c.network)
                headerType = V2RayHeaderType.fromWireType(c.headerType)
                security = V2RaySecurity.fromWireType(c.security)
                sni = c.sni
                fingerprint = c.fingerprint
                alpn = c.alpn
                wsPath = c.wsPath
                hostHeader = c.hostHeader
                grpcServiceName = c.grpcServiceName
                realityPublicKey = c.realityPublicKey
                realityShortId = c.realityShortId
                certPin = c.certPinSha256
                allowInsecureWithPin = c.allowInsecureWithPin
                importFeedback = "Imported ${protocol.displayName} link into form."
                importIsError = false
            }
        }
    }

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
                IconButton(onClick = onBack, modifier = Modifier.testTag("v2ray_back_button")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Spacer(Modifier.width(4.dp))
                Text("V2Ray / Xray", style = MaterialTheme.typography.headlineSmall)
            }

            // Honest core availability banner
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = vpnColors.degraded.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, vpnColors.degraded.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = vpnColors.degraded,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Xray-core native binary is not bundled in this build. You can import share links, edit all fields, and save encrypted profiles ready for future core integration.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Primary Save button
            Button(
                onClick = {
                    val vCfg = V2RayConfig(
                        protocol = protocol.wireType,
                        address = address,
                        port = port.toIntOrNull() ?: 0,
                        userId = userId,
                        flow = flow,
                        encryption = encryption,
                        network = network.wireType,
                        headerType = headerType.wireType,
                        security = security.wireType,
                        sni = sni,
                        fingerprint = fingerprint,
                        alpn = alpn,
                        wsPath = wsPath,
                        hostHeader = hostHeader,
                        grpcServiceName = grpcServiceName,
                        realityPublicKey = realityPublicKey,
                        realityShortId = realityShortId,
                        allowInsecureWithPin = allowInsecureWithPin,
                        certPinSha256 = certPin,
                        connectionMethod = connectionMethod.wireType,
                        customPayloadEnabled = customPayloadEnabled,
                        customPayloadTemplate = customPayloadTemplate
                    )
                    val candidate = SshProfileConfig(
                        connectionMode = ConnectionMode.XRAY.wireType,
                        remarks = remarks.ifBlank { "${protocol.displayName} ${address.trim()}" },
                        host = address.trim(),
                        port = port.toIntOrNull() ?: 443,
                        v2rayConfig = vCfg
                    )
                    when (val res = ProfileValidator.validate(candidate)) {
                        is ValidationResult.Invalid -> {
                            validationErrors = res.issues.map { "${it.fieldPath}: ${it.message}" }
                        }
                        is ValidationResult.Valid -> {
                            validationErrors = emptyList()
                            onSave(initial?.id, res.value, initial?.isLocked ?: false, initial?.expiresAtUtcEpochMs, onBack)
                        }
                    }
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_v2ray_button")
            ) {
                Text("Save Xray Profile", fontWeight = FontWeight.SemiBold)
            }

            // Import from a link card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Import from a link", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "vmess://, vless://, trojan:// or ss://",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = shareLinkText,
                        onValueChange = { shareLinkText = it },
                        placeholder = { Text("Paste a link here") },
                        minLines = 3,
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("v2ray_link_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = cb.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                if (clip.isBlank()) {
                                    importFeedback = "Clipboard is empty."
                                    importIsError = true
                                } else {
                                    shareLinkText = clip
                                    applyShareLink(clip)
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Paste")
                        }
                        OutlinedButton(
                            onClick = { applyShareLink(shareLinkText) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.testTag("v2ray_import_link_button")
                        ) {
                            Text("Import")
                        }
                    }
                    importFeedback?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (importIsError) MaterialTheme.colorScheme.error else vpnColors.connected
                        )
                    }
                }
            }

            // Server Section
            Text("Server", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
            OutlinedTextField(
                value = remarks,
                onValueChange = { remarks = it },
                label = { Text("Profile name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text("Protocol", style = MaterialTheme.typography.labelLarge)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                V2RayProtocol.entries.forEach { p ->
                    FilterChip(
                        selected = protocol == p,
                        onClick = { protocol = p },
                        label = { Text(p.displayName) },
                        modifier = Modifier.testTag("v2ray_proto_${p.wireType}")
                    )
                }
            }
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text("Server address *") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("v2ray_address_input")
            )
            OutlinedTextField(
                value = port,
                onValueChange = { port = it.filter(Char::isDigit).take(5) },
                label = { Text("Port *") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = userId,
                onValueChange = { userId = it },
                label = { Text(if (protocol == V2RayProtocol.VLESS || protocol == V2RayProtocol.VMESS) "User ID (UUID) *" else "Password *") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("v2ray_userid_input")
            )
            if (protocol == V2RayProtocol.VLESS) {
                OutlinedTextField(
                    value = flow,
                    onValueChange = { flow = it },
                    label = { Text("Flow") },
                    supportingText = { Text("For example xtls-rprx-vision.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            OutlinedTextField(
                value = encryption,
                onValueChange = { encryption = it },
                label = { Text(if (protocol == V2RayProtocol.SHADOWSOCKS) "Cipher method" else "Encryption") },
                supportingText = { Text(if (protocol == V2RayProtocol.SHADOWSOCKS) "e.g., 2022-blake3-aes-256-gcm or chacha20-ietf-poly1305" else "Usually none.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Transport Section
            Text("Transport", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
            Text("Network", style = MaterialTheme.typography.labelLarge)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                V2RayNetwork.entries.forEach { n ->
                    FilterChip(
                        selected = network == n,
                        onClick = { network = n },
                        label = { Text(n.displayName) }
                    )
                }
            }
            if (network == V2RayNetwork.WEBSOCKET || network == V2RayNetwork.HTTP_UPGRADE || network == V2RayNetwork.XHTTP) {
                OutlinedTextField(
                    value = wsPath,
                    onValueChange = { wsPath = it },
                    label = { Text("Path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hostHeader,
                    onValueChange = { hostHeader = it },
                    label = { Text("Host header") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (network == V2RayNetwork.GRPC) {
                OutlinedTextField(
                    value = grpcServiceName,
                    onValueChange = { grpcServiceName = it },
                    label = { Text("gRPC service name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text("Header type", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V2RayHeaderType.entries.forEach { h ->
                    FilterChip(
                        selected = headerType == h,
                        onClick = { headerType = h },
                        label = { Text(h.displayName) }
                    )
                }
            }

            // Security Section
            Text("Security", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
            Text("Encryption layer", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V2RaySecurity.entries.forEach { s ->
                    FilterChip(
                        selected = security == s,
                        onClick = { security = s },
                        label = { Text(s.displayName) }
                    )
                }
            }
            if (security != V2RaySecurity.NONE) {
                OutlinedTextField(
                    value = sni,
                    onValueChange = { sni = it },
                    label = { Text("SNI (server name)") },
                    supportingText = { Text("Defaults to the server address.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = fingerprint,
                    onValueChange = { fingerprint = it },
                    label = { Text("Fingerprint") },
                    supportingText = { Text("For example chrome.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = alpn,
                    onValueChange = { alpn = it },
                    label = { Text("ALPN") },
                    supportingText = { Text("For example h2,http/1.1.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (security == V2RaySecurity.REALITY) {
                OutlinedTextField(
                    value = realityPublicKey,
                    onValueChange = { realityPublicKey = it },
                    label = { Text("Reality public key (pbk)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = realityShortId,
                    onValueChange = { realityShortId = it },
                    label = { Text("Reality short ID (sid)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (security == V2RaySecurity.TLS) {
                OutlinedTextField(
                    value = certPin,
                    onValueChange = { certPin = it },
                    label = { Text("Pinned certificate SHA-256 (optional)") },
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
                        Text("Allow insecure certificate (pinned only)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Requires an independently verified SHA-256 certificate pin above.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = allowInsecureWithPin,
                        onCheckedChange = { allowInsecureWithPin = it }
                    )
                }
            }

            // Connection method radio list
            Text("Connection method", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    SshConnectionMethod.entries.forEach { method ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            RadioButton(
                                selected = connectionMethod == method,
                                onClick = { connectionMethod = method }
                            )
                            Text(method.displayName, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            // Custom payload
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Custom payload", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Send a bounded prelude template before transport starts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = customPayloadEnabled,
                    onCheckedChange = { customPayloadEnabled = it }
                )
            }
            if (customPayloadEnabled) {
                OutlinedTextField(
                    value = customPayloadTemplate,
                    onValueChange = { customPayloadTemplate = it },
                    label = { Text("Payload template") },
                    supportingText = { Text("Tokens: [host] [port] [crlf] [lf]") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (validationErrors.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        validationErrors.forEach {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
