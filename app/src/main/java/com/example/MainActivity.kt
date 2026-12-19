package com.example

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.config.ConnectionMode
import com.example.config.StoredProfile
import com.example.ui.MainViewModel
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.ConnectionModeScreen
import com.example.ui.screens.EclipseEditorScreen
import com.example.ui.screens.GenericModeEditorScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.ProfilesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SlowDnsEditorScreen
import com.example.ui.screens.SshEditorScreen
import com.example.ui.screens.StatsScreen
import com.example.ui.screens.V2RayEditorScreen
import androidx.compose.runtime.rememberCoroutineScope
import androidx.credentials.CredentialManager
import com.example.cloud.signOutFromCloud
import com.example.ui.theme.SshVpnTheme
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

private enum class AppTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME("home", "Home", Icons.Rounded.Home, Icons.Outlined.Home),
    PROFILES("profiles", "Profiles", Icons.Rounded.Dns, Icons.Outlined.Dns),
    STATS("stats", "Stats", Icons.Rounded.ShowChart, Icons.Outlined.ShowChart),
    LOGS("logs", "Logs", Icons.Rounded.ReceiptLong, Icons.Outlined.ReceiptLong),
    SETTINGS("settings", "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings)
}

private sealed class ModalRoute {
    data object About : ModalRoute()
    data object ConnectionModes : ModalRoute()
    data class ProfileEditor(val mode: ConnectionMode, val existing: StoredProfile?) : ModalRoute()
}

class MainActivity : ComponentActivity() {
    private var incomingShareText by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        incomingShareText = extractSharedText(intent)

        setContent {
            val vm: MainViewModel = viewModel()
            val settings by vm.settings.collectAsStateWithLifecycle()

            LaunchedEffect(incomingShareText) {
                incomingShareText?.let { text ->
                    vm.setPendingImportText(text)
                    incomingShareText = null
                }
            }

            SshVpnTheme(themeMode = settings.themeMode) {
                SshVpnRootScaffold(viewModel = vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incomingShareText = extractSharedText(intent)
    }

    private fun extractSharedText(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND) return null
        return intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
    }
}

@Composable
private fun SshVpnRootScaffold(viewModel: MainViewModel) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val selectedProfile by viewModel.selectedProfile.collectAsStateWithLifecycle()
    val vpnSnapshot by viewModel.vpnSnapshot.collectAsStateWithLifecycle()
    val liveStats by viewModel.liveStats.collectAsStateWithLifecycle()
    val sessionHistory by viewModel.sessionHistory.collectAsStateWithLifecycle()
    val logEntries by viewModel.logEntries.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val testingHealthCheck by viewModel.healthCheckTesting.collectAsStateWithLifecycle()
    val lastTestResult by viewModel.lastTestResult.collectAsStateWithLifecycle()
    val exportedBundleText by viewModel.exportedBundleText.collectAsStateWithLifecycle()
    val pendingImportText by viewModel.pendingImportText.collectAsStateWithLifecycle()
    val pendingImportFileName by viewModel.pendingImportFileName.collectAsStateWithLifecycle()
    val pendingExportFileBytes by viewModel.pendingExportFileBytes.collectAsStateWithLifecycle()
    val cloudSignedInUid by viewModel.cloudSignedInUid.collectAsStateWithLifecycle()
    val cloudBusy by viewModel.cloudBusy.collectAsStateWithLifecycle()
    val cloudExportResult by viewModel.cloudExportResult.collectAsStateWithLifecycle()
    val cloudPassphraseNeeded by viewModel.cloudPassphraseNeeded.collectAsStateWithLifecycle()
    val cloudExports by viewModel.cloudExports.collectAsStateWithLifecycle()
    val hardwareId by viewModel.hardwareId.collectAsStateWithLifecycle()

    val coroutineScope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var currentTab by remember { mutableStateOf(AppTab.HOME) }
    var activeModal by remember { mutableStateOf<ModalRoute?>(null) }
    var pendingRawConfigText by remember { mutableStateOf<String?>(null) }
    var pendingProfileIdForVpn by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val granted = result.resultCode == Activity.RESULT_OK
        viewModel.onVpnPermissionResult(granted, pendingProfileIdForVpn)
        pendingProfileIdForVpn = null
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> /* Handled gracefully */ }

    val exportDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val pending = pendingExportFileBytes
        if (uri != null && pending != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(pending.second)
                    out.flush()
                }
            }.onFailure { err ->
                viewModel.showErrorMessage(err.message ?: "Failed to save .ssh file.")
            }
        }
        viewModel.clearPendingExportFile()
    }

    LaunchedEffect(pendingExportFileBytes) {
        pendingExportFileBytes?.let { (suggestedName, _) ->
            exportDocumentLauncher.launch(suggestedName)
        }
    }

    val importDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val displayName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "config.ssh"
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val bytes = stream.readBytes()
                    if (bytes.isNotEmpty()) {
                        if (activeModal is ModalRoute.ProfileEditor) {
                            pendingRawConfigText = String(bytes, StandardCharsets.UTF_8)
                        } else {
                            viewModel.setPendingImportFile(displayName, bytes)
                        }
                    }
                }
            }.onFailure { err ->
                viewModel.showErrorMessage(err.message ?: "Could not read selected file.")
            }
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(pendingImportText, pendingImportFileName) {
        if (pendingImportText != null || pendingImportFileName != null) {
            currentTab = AppTab.PROFILES
            activeModal = null
        }
    }

    LaunchedEffect(message) {
        message?.let { msg ->
            snackbarHostState.showSnackbar(msg.text)
            viewModel.dismissMessage()
        }
    }

    val triggerMainConnect: () -> Unit = {
        viewModel.onMainButtonPressed { intent, profileId ->
            pendingProfileIdForVpn = profileId
            vpnPermissionLauncher.launch(intent)
        }
    }

    val openVpnSettings: () -> Unit = {
        runCatching { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
    }

    val openBatterySettings: () -> Unit = {
        runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }

    val copyHardwareId: (String) -> Unit = { id ->
        if (id.isNotBlank()) {
            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cb.setPrimaryClip(ClipData.newPlainText("SSH VPN Hardware ID", id))
            viewModel.showInfoMessage("Hardware ID copied to clipboard.")
        }
    }

    val isFullScreenModal = activeModal != null

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail && !isFullScreenModal) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    currentTab = tab
                                    activeModal = null
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label, maxLines = 1) },
                                modifier = Modifier.testTag("nav_${tab.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                if (useRail && !isFullScreenModal) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    currentTab = tab
                                    activeModal = null
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("rail_${tab.route}")
                            )
                        }
                    }
                }

                when (val modal = activeModal) {
                    is ModalRoute.About -> AboutScreen(onBack = { activeModal = null })
                    is ModalRoute.ConnectionModes -> ConnectionModeScreen(
                        selectedMode = selectedProfile?.connectionMode ?: ConnectionMode.SSH,
                        onSelectMode = { chosenMode ->
                            pendingRawConfigText = null
                            activeModal = ModalRoute.ProfileEditor(mode = chosenMode, existing = null)
                        },
                        onBack = { activeModal = null }
                    )
                    is ModalRoute.ProfileEditor -> {
                        val onSaveDone: () -> Unit = {
                            pendingRawConfigText = null
                            activeModal = null
                            currentTab = AppTab.PROFILES
                        }
                        when (modal.mode) {
                            ConnectionMode.EDGE_SSH -> com.example.ui.screens.EdgeSshEditorScreen(
                                initial = modal.existing,
                                onSave = { id, cfg, locked, exp, _ ->
                                    viewModel.saveProfile(id, cfg, locked, exp, onSaveDone)
                                },
                                onBack = { activeModal = null }
                            )
                            ConnectionMode.SSH -> SshEditorScreen(
                                mode = modal.mode,
                                initial = modal.existing,
                                onSaveForm = { id, cfg, locked, exp, _ ->
                                    viewModel.saveProfile(id, cfg, locked, exp, onSaveDone)
                                },
                                onSaveJson = { id, raw, locked, exp, _ ->
                                    viewModel.saveProfileFromJson(id, raw, locked, exp, onSaveDone)
                                },
                                onSwitchMode = { activeModal = ModalRoute.ConnectionModes },
                                onBack = { activeModal = null }
                            )
                            ConnectionMode.XRAY -> V2RayEditorScreen(
                                initial = modal.existing,
                                onSave = { id, cfg, locked, exp, _ ->
                                    viewModel.saveProfile(id, cfg, locked, exp, onSaveDone)
                                },
                                onBack = { activeModal = null }
                            )
                            ConnectionMode.SLOW_DNS -> SlowDnsEditorScreen(
                                initial = modal.existing,
                                onSave = { id, cfg, locked, exp, _ ->
                                    viewModel.saveProfile(id, cfg, locked, exp, onSaveDone)
                                },
                                onBack = { activeModal = null }
                            )
                            ConnectionMode.ECLIPSE -> EclipseEditorScreen(
                                initial = modal.existing,
                                onSave = { id, cfg, locked, exp, _ ->
                                    viewModel.saveProfile(id, cfg, locked, exp, onSaveDone)
                                },
                                onBack = { activeModal = null }
                            )
                            else -> GenericModeEditorScreen(
                                mode = modal.mode,
                                initial = modal.existing,
                                pendingRawConfig = pendingRawConfigText,
                                onPickRawConfigFile = {
                                    importDocumentLauncher.launch(arrayOf("text/plain", "application/octet-stream", "*/*"))
                                },
                                onSave = { id, cfg, locked, exp, _ ->
                                    viewModel.saveProfile(id, cfg, locked, exp, onSaveDone)
                                },
                                onBack = {
                                    pendingRawConfigText = null
                                    activeModal = null
                                }
                            )
                        }
                    }
                    null -> when (currentTab) {
                        AppTab.HOME -> HomeScreen(
                            snapshot = vpnSnapshot,
                            selectedProfile = selectedProfile,
                            liveStats = liveStats,
                            onMainButtonClick = triggerMainConnect,
                            onRetryHealthCheck = { viewModel.retryHealthCheck() },
                            onOpenProfiles = { currentTab = AppTab.PROFILES },
                            onOpenConnectionModes = { activeModal = ModalRoute.ConnectionModes },
                            onOpenVpnSettings = openVpnSettings
                        )
                        AppTab.PROFILES -> ProfilesScreen(
                            profiles = profiles,
                            selectedProfileId = selectedProfile?.id,
                            pendingImportFileName = pendingImportFileName,
                            cloudSignedIn = !cloudSignedInUid.isNullOrBlank(),
                            cloudBusy = cloudBusy,
                            cloudExportResult = cloudExportResult,
                            cloudPassphrasePromptLabel = cloudPassphraseNeeded,
                            cloudExports = cloudExports,
                            hardwareId = hardwareId,
                            onCopyHardwareId = copyHardwareId,
                            onAuthSuccess = { viewModel.refreshCloudAuthState() },
                            onAuthError = { msg -> viewModel.showErrorMessage(msg) },
                            onSignOutCloud = {
                                signOutFromCloud(credentialManager, coroutineScope) {
                                    viewModel.refreshCloudAuthState()
                                }
                            },
                            onSelect = { viewModel.selectProfile(it) },
                            onConnectProfile = { id ->
                                viewModel.selectProfile(id)
                                currentTab = AppTab.HOME
                                triggerMainConnect()
                            },
                            onOpenModePicker = { activeModal = ModalRoute.ConnectionModes },
                            onEditProfile = { profile ->
                                pendingRawConfigText = null
                                activeModal = ModalRoute.ProfileEditor(profile.connectionMode, profile)
                            },
                            onDuplicate = { viewModel.duplicateProfile(it) },
                            onDelete = { viewModel.deleteProfile(it) },
                            onClearAllProfiles = { viewModel.clearAllProfiles() },
                            onExportCloud = { id, label, locked, fields, pass, exp, bindSelf, targetHwId ->
                                viewModel.exportProfileToCloud(
                                    profileId = id,
                                    label = label,
                                    lockExport = locked,
                                    lockedFields = fields,
                                    optionalPassphrase = pass,
                                    expiresAtUtcEpochMs = exp,
                                    bindToThisDevice = bindSelf,
                                    targetHardwareId = targetHwId
                                )
                            },
                            onExportSshFile = { id, pass, locked, fields, bind, exp, targetHwId ->
                                viewModel.exportProfile(
                                    profileId = id,
                                    passphrase = pass,
                                    lockExport = locked,
                                    bindToDevice = bind,
                                    expiresAtUtcEpochMs = exp,
                                    lockedFields = fields,
                                    targetHardwareId = targetHwId
                                )
                            },
                            onClearExported = { viewModel.clearExportedBundle() },
                            onPickSshFile = {
                                importDocumentLauncher.launch(arrayOf("*/*"))
                            },
                            onImportSshFile = { pass, done ->
                                viewModel.importPendingSshFile(pass, done)
                            },
                            onImportCloudCode = { code, pass, done ->
                                viewModel.importFromCloudCode(code, pass, done)
                            },
                            onDeleteCloudExport = { hash -> viewModel.deleteCloudExport(hash) },
                            onClearPendingImport = {
                                viewModel.setPendingImportText(null)
                                viewModel.setPendingImportFile(null, null)
                                viewModel.clearCloudPassphrasePrompt()
                            }
                        )
                        AppTab.STATS -> StatsScreen(
                            liveStats = liveStats,
                            history = sessionHistory,
                            retentionDays = settings.statsRetentionDays,
                            onClearHistory = { viewModel.clearStatsHistory() }
                        )
                        AppTab.LOGS -> LogsScreen(
                            entries = logEntries,
                            vpnSnapshot = vpnSnapshot,
                            onClearLogs = { viewModel.clearLogs() }
                        )
                        AppTab.SETTINGS -> SettingsScreen(
                            settings = settings,
                            hardwareId = hardwareId,
                            testingHealthCheck = testingHealthCheck,
                            lastTestResult = lastTestResult,
                            onSelectTheme = { viewModel.setThemeMode(it) },
                            onCopyHardwareId = copyHardwareId,
                            onSaveHealthCheckUrl = { viewModel.setHealthCheckUrl(it) },
                            onRunHealthCheck = { viewModel.runSettingsHealthCheck() },
                            onToggleAutoReconnect = { viewModel.setAutoReconnect(it) },
                            onSetBackoffCap = { viewModel.setMaxBackoffSeconds(it) },
                            onToggleWakeLock = { viewModel.setHoldWakeLock(it) },
                            onToggleStrictHostKey = { viewModel.setStrictHostKey(it) },
                            onSetRetentionDays = { viewModel.setRetentionDays(it) },
                            onOpenVpnSettings = openVpnSettings,
                            onOpenBatterySettings = openBatterySettings,
                            onOpenAbout = { activeModal = ModalRoute.About }
                        )
                    }
                }
            }
        }
    }
}
