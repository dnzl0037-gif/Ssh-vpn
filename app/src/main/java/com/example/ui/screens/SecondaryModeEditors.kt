package com.example.ui.screens

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.example.config.AlpnOption
import com.example.config.ConnectionMode
import com.example.config.EclipseConfig
import com.example.config.ProfileValidator
import com.example.config.SlowDnsConfig
import com.example.config.SlowDnsEngine
import com.example.config.SlowDnsResolverType
import com.example.config.SshProfileConfig
import com.example.config.StoredProfile
import com.example.config.TlsVersionOption
import com.example.config.ValidationResult
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalVpnColors

@Composable
fun SlowDnsEditorScreen(
    initial: StoredProfile?,
    onSave: (String?, SshProfileConfig, Boolean, Long?, () -> Unit) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    SecureScreenFlag()
    val vpnColors = LocalVpnColors.current
    val startCfg = initial?.config?.slowDnsConfig ?: SlowDnsConfig()

    var remarks by remember { mutableStateOf(initial?.config?.remarks.orEmpty()) }
    var engine by remember { mutableStateOf(SlowDnsEngine.fromWireType(startCfg.engine)) }
    var resolverType by remember { mutableStateOf(SlowDnsResolverType.fromWireType(startCfg.resolverType)) }
    var dnsResolver by remember { mutableStateOf(startCfg.dnsResolver) }
    var tunnelDomain by remember { mutableStateOf(startCfg.tunnelDomain) }
    var serverPubKey by remember { mutableStateOf(startCfg.serverPublicKey) }
    var sshHost by remember { mutableStateOf(initial?.config?.host.orEmpty()) }
    var sshPort by remember { mutableStateOf((initial?.config?.port ?: 22).toString()) }
    var sshUser by remember { mutableStateOf(initial?.config?.sshUsername.orEmpty()) }
    var sshPass by remember { mutableStateOf(initial?.config?.sshPassword.orEmpty()) }
    var showSshDetails by remember { mutableStateOf(false) }
    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }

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
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Spacer(Modifier.width(4.dp))
                Text("SlowDNS", style = MaterialTheme.typography.headlineSmall)
            }

            CoreMissingBanner("dnstt DNS tunnel native core is not bundled in this build. Save encrypted SlowDNS profiles for future core support.")

            Text("DNS tunneling settings", style = MaterialTheme.typography.titleMedium)

            Text("Tunneling engine", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SlowDnsEngine.entries.forEach { e ->
                    FilterChip(
                        selected = engine == e,
                        onClick = { engine = e },
                        label = { Text(e.displayName) }
                    )
                }
            }

            Text("DNS configuration", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
            Text("Resolver type", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SlowDnsResolverType.entries.forEach { rt ->
                    FilterChip(
                        selected = resolverType == rt,
                        onClick = { resolverType = rt },
                        label = { Text(rt.displayName) }
                    )
                }
            }
            Text(
                text = resolverType.hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = remarks,
                onValueChange = { remarks = it },
                label = { Text("Profile name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = dnsResolver,
                onValueChange = { dnsResolver = it },
                label = { Text("DNS resolver *") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = tunnelDomain,
                onValueChange = { tunnelDomain = it },
                label = { Text("Tunnel domain *") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = serverPubKey,
                onValueChange = { serverPubKey = it },
                label = { Text("Server public key *") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text("Engine configuration", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showSshDetails = !showSshDetails },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (engine == SlowDnsEngine.SSH) "SSH server" else "Xray endpoint",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            "Host, port and credentials",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        if (showSshDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            AnimatedVisibility(visible = showSshDetails) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = sshHost,
                            onValueChange = { sshHost = it },
                            label = { Text("Host") },
                            singleLine = true,
                            modifier = Modifier.weight(2f)
                        )
                        OutlinedTextField(
                            value = sshPort,
                            onValueChange = { sshPort = it.filter(Char::isDigit).take(5) },
                            label = { Text("Port") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = sshUser,
                        onValueChange = { sshUser = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = sshPass,
                        onValueChange = { sshPass = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            ValidationErrorBox(validationErrors)

            Button(
                onClick = {
                    val candidate = SshProfileConfig(
                        connectionMode = ConnectionMode.SLOW_DNS.wireType,
                        remarks = remarks.ifBlank { tunnelDomain.trim() },
                        host = sshHost.trim(),
                        port = sshPort.toIntOrNull() ?: 22,
                        sshUsername = sshUser.trim(),
                        sshPassword = sshPass,
                        slowDnsConfig = SlowDnsConfig(
                            engine = engine.wireType,
                            resolverType = resolverType.wireType,
                            dnsResolver = dnsResolver.trim(),
                            tunnelDomain = tunnelDomain.trim(),
                            serverPublicKey = serverPubKey.trim()
                        )
                    )
                    when (val res = ProfileValidator.validate(candidate)) {
                        is ValidationResult.Invalid -> validationErrors = res.issues.map { "${it.fieldPath}: ${it.message}" }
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
                    .testTag("save_slowdns_button")
            ) {
                Text("Save SlowDNS Profile", fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EclipseEditorScreen(
    initial: StoredProfile?,
    onSave: (String?, SshProfileConfig, Boolean, Long?, () -> Unit) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    SecureScreenFlag()
    val startCfg = initial?.config?.eclipseConfig ?: EclipseConfig()

    var remarks by remember { mutableStateOf(initial?.config?.remarks.orEmpty()) }
    var address by remember { mutableStateOf(startCfg.address) }
    var port by remember { mutableStateOf(startCfg.port.toString()) }
    var passphrase by remember { mutableStateOf(startCfg.passphrase) }
    var hostHeader by remember { mutableStateOf(startCfg.hostHeader) }
    var useTls by remember { mutableStateOf(startCfg.useTls) }
    var sni by remember { mutableStateOf(startCfg.sni) }
    var tlsVersion by remember { mutableStateOf(TlsVersionOption.fromWireType(startCfg.tlsVersion)) }
    var alpn by remember { mutableStateOf(AlpnOption.fromWireType(startCfg.alpn)) }
    var wsPath by remember { mutableStateOf(startCfg.wsPath) }
    var certPin by remember { mutableStateOf(startCfg.certPinSha256) }
    var sshUsername by remember { mutableStateOf(initial?.config?.sshUsername.orEmpty()) }
    var sshPassword by remember { mutableStateOf(initial?.config?.sshPassword.orEmpty()) }
    var showAdvanced by remember { mutableStateOf(false) }
    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }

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
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Spacer(Modifier.width(4.dp))
                Text("ECLIPSE", style = MaterialTheme.typography.headlineSmall)
            }

            Text("SSH over WebSocket / TLS with custom Host, SNI, TLS version, ALPN, path, and optional cert pin.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            OutlinedTextField(
                value = remarks,
                onValueChange = { remarks = it },
                label = { Text("Profile name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text("Address *") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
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
                value = passphrase,
                onValueChange = { passphrase = it },
                label = { Text("Passphrase (optional)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("eclipse_passphrase_input")
            )
            OutlinedTextField(
                value = hostHeader,
                onValueChange = { hostHeader = it },
                label = { Text("Host header (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Use TLS", style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = useTls, onCheckedChange = { useTls = it })
                }
            }

            if (useTls) {
                OutlinedTextField(
                    value = sni,
                    onValueChange = { sni = it },
                    label = { Text("SNI / server name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("TLS version", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TlsVersionOption.entries.forEach { opt ->
                        FilterChip(
                            selected = tlsVersion == opt,
                            onClick = { tlsVersion = opt },
                            label = { Text(opt.displayName) }
                        )
                    }
                }
                Text("ALPN", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AlpnOption.entries.forEach { opt ->
                        FilterChip(
                            selected = alpn == opt,
                            onClick = { alpn = opt },
                            label = { Text(opt.displayName) }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = sshUsername,
                onValueChange = { sshUsername = it },
                label = { Text("SSH username") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = sshPassword,
                onValueChange = { sshPassword = it },
                label = { Text("SSH password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAdvanced = !showAdvanced }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Advanced", style = MaterialTheme.typography.titleSmall)
                    Icon(if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
                }
            }
            AnimatedVisibility(visible = showAdvanced) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = wsPath,
                        onValueChange = { wsPath = it },
                        label = { Text("Transport path") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = certPin,
                        onValueChange = { certPin = it },
                        label = { Text("Certificate SHA-256 pin (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            ValidationErrorBox(validationErrors)

            Button(
                onClick = {
                    val candidate = SshProfileConfig(
                        connectionMode = ConnectionMode.ECLIPSE.wireType,
                        remarks = remarks.ifBlank { address.trim() },
                        host = address.trim(),
                        port = port.toIntOrNull() ?: 443,
                        sshUsername = sshUsername.trim(),
                        sshPassword = sshPassword,
                        eclipseConfig = EclipseConfig(
                            address = address.trim(),
                            port = port.toIntOrNull() ?: 0,
                            passphrase = passphrase.trim(),
                            hostHeader = hostHeader.trim(),
                            useTls = useTls,
                            sni = sni.trim(),
                            tlsVersion = tlsVersion.wireType,
                            alpn = alpn.wireType,
                            wsPath = wsPath.trim(),
                            certPinSha256 = certPin.trim()
                        )
                    )
                    when (val res = ProfileValidator.validate(candidate)) {
                        is ValidationResult.Invalid -> validationErrors = res.issues.map { "${it.fieldPath}: ${it.message}" }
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
                    .testTag("save_eclipse_button")
            ) {
                Text("Save ECLIPSE Profile", fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun GenericModeEditorScreen(
    mode: ConnectionMode,
    initial: StoredProfile?,
    pendingRawConfig: String?,
    onPickRawConfigFile: () -> Unit,
    onSave: (String?, SshProfileConfig, Boolean, Long?, () -> Unit) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    SecureScreenFlag()

    val isRawFileMode = mode == ConnectionMode.OPENVPN ||
        mode == ConnectionMode.WIREGUARD ||
        mode == ConnectionMode.AMNEZIA_WG

    var remarks by remember { mutableStateOf(initial?.config?.remarks.orEmpty()) }
    var host by remember { mutableStateOf(initial?.config?.host.orEmpty()) }
    var port by remember { mutableStateOf((initial?.config?.port ?: 443).toString()) }
    var username by remember { mutableStateOf(initial?.config?.sshUsername.orEmpty()) }
    var password by remember { mutableStateOf(initial?.config?.sshPassword.orEmpty()) }
    var rawText by remember(pendingRawConfig) {
        mutableStateOf(pendingRawConfig ?: initial?.config?.rawConfigText.orEmpty())
    }
    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }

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
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Spacer(Modifier.width(4.dp))
                Text(mode.displayName, style = MaterialTheme.typography.headlineSmall)
            }

            CoreMissingBanner("${mode.requiredCoreHint ?: "Native core"} is not bundled in this build. You can import/edit and store encrypted profiles ready for future support.")

            OutlinedTextField(
                value = remarks,
                onValueChange = { remarks = it },
                label = { Text("Profile name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (isRawFileMode) {
                OutlinedButton(
                    onClick = onPickRawConfigFile,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when (mode) {
                            ConnectionMode.OPENVPN -> "Choose .ovpn file"
                            else -> "Choose .conf file"
                        }
                    )
                }
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    label = { Text("${mode.displayName} configuration") },
                    textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    minLines = 10,
                    maxLines = 16,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Server host / IPv4 *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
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
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password / key (optional)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            ValidationErrorBox(validationErrors)

            Button(
                onClick = {
                    val candidate = SshProfileConfig(
                        connectionMode = mode.wireType,
                        remarks = remarks.ifBlank { mode.displayName },
                        host = host.trim(),
                        port = port.toIntOrNull() ?: 443,
                        sshUsername = username.trim(),
                        sshPassword = password,
                        rawConfigText = if (isRawFileMode) rawText else null
                    )
                    when (val res = ProfileValidator.validate(candidate)) {
                        is ValidationResult.Invalid -> validationErrors = res.issues.map { "${it.fieldPath}: ${it.message}" }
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
            ) {
                Text("Save ${mode.displayName} Profile", fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
internal fun CoreMissingBanner(message: String) {
    val vpnColors = LocalVpnColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = vpnColors.degraded.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, vpnColors.degraded.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Rounded.Info, contentDescription = null, tint = vpnColors.degraded, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
internal fun ValidationErrorBox(errors: List<String>) {
    if (errors.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            errors.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
internal fun SecureScreenFlag() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
