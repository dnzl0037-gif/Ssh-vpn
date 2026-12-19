package com.example

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
import com.example.ui.MainViewModel
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.ProfilesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StatsScreen
import com.example.ui.theme.SshVpnTheme
import java.io.InputStreamReader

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

    var currentTab by remember { mutableStateOf(AppTab.HOME) }
    var showAbout by remember { mutableStateOf(false) }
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
    ) { _ -> /* Foreground notification behavior handled gracefully even if denied */ }

    val importDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val buf = CharArray(128 * 1024)
                    val reader = InputStreamReader(stream)
                    val read = reader.read(buf)
                    if (read > 0) {
                        viewModel.setPendingImportText(String(buf, 0, read))
                    }
                }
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

    LaunchedEffect(pendingImportText) {
        if (pendingImportText != null) {
            currentTab = AppTab.PROFILES
            showAbout = false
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

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail && !showAbout) {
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
                                    showAbout = false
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
                if (useRail && !showAbout) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    currentTab = tab
                                    showAbout = false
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

                when {
                    showAbout -> AboutScreen(onBack = { showAbout = false })
                    currentTab == AppTab.HOME -> HomeScreen(
                        snapshot = vpnSnapshot,
                        selectedProfile = selectedProfile,
                        liveStats = liveStats,
                        onMainButtonClick = triggerMainConnect,
                        onRetryHealthCheck = { viewModel.retryHealthCheck() },
                        onOpenProfiles = { currentTab = AppTab.PROFILES },
                        onOpenVpnSettings = openVpnSettings
                    )
                    currentTab == AppTab.PROFILES -> ProfilesScreen(
                        profiles = profiles,
                        selectedProfileId = selectedProfile?.id,
                        exportedBundleText = exportedBundleText,
                        pendingImportText = pendingImportText,
                        onSelect = { viewModel.selectProfile(it) },
                        onConnectProfile = { id ->
                            viewModel.selectProfile(id)
                            currentTab = AppTab.HOME
                            triggerMainConnect()
                        },
                        onSaveForm = { id, cfg, locked, exp, done ->
                            viewModel.saveProfile(id, cfg, locked, exp, done)
                        },
                        onSaveJson = { id, raw, locked, exp, done ->
                            viewModel.saveProfileFromJson(id, raw, locked, exp, done)
                        },
                        onDuplicate = { viewModel.duplicateProfile(it) },
                        onDelete = { viewModel.deleteProfile(it) },
                        onExport = { id, pass, locked, bind, exp ->
                            viewModel.exportProfile(id, pass, locked, bind, exp)
                        },
                        onClearExported = { viewModel.clearExportedBundle() },
                        onImportBundle = { text, pass, done ->
                            viewModel.importBundle(text, pass, done)
                        },
                        onPickImportFile = {
                            importDocumentLauncher.launch(arrayOf("application/octet-stream", "text/plain", "*/*"))
                        },
                        onClearPendingImport = { viewModel.setPendingImportText(null) }
                    )
                    currentTab == AppTab.STATS -> StatsScreen(
                        liveStats = liveStats,
                        history = sessionHistory,
                        retentionDays = settings.statsRetentionDays,
                        onClearHistory = { viewModel.clearStatsHistory() }
                    )
                    currentTab == AppTab.LOGS -> LogsScreen(
                        entries = logEntries,
                        vpnSnapshot = vpnSnapshot,
                        onClearLogs = { viewModel.clearLogs() }
                    )
                    currentTab == AppTab.SETTINGS -> SettingsScreen(
                        settings = settings,
                        testingHealthCheck = testingHealthCheck,
                        lastTestResult = lastTestResult,
                        onSelectTheme = { viewModel.setThemeMode(it) },
                        onSaveHealthCheckUrl = { viewModel.setHealthCheckUrl(it) },
                        onRunHealthCheck = { viewModel.runSettingsHealthCheck() },
                        onToggleAutoReconnect = { viewModel.setAutoReconnect(it) },
                        onSetBackoffCap = { viewModel.setMaxBackoffSeconds(it) },
                        onToggleWakeLock = { viewModel.setHoldWakeLock(it) },
                        onToggleStrictHostKey = { viewModel.setStrictHostKey(it) },
                        onSetRetentionDays = { viewModel.setRetentionDays(it) },
                        onOpenVpnSettings = openVpnSettings,
                        onOpenBatterySettings = openBatterySettings,
                        onOpenAbout = { showAbout = true }
                    )
                }
            }
        }
    }
}
