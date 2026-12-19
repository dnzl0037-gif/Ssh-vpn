package com.example.ui

import android.app.Application
import android.net.VpnService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.SshVpnApp
import com.example.config.ProfileValidator
import com.example.config.SshProfileConfig
import com.example.config.StoredProfile
import com.example.config.ValidationResult
import com.example.logging.AppLogger
import com.example.logging.LogEntry
import com.example.stats.LiveStatsSnapshot
import com.example.storage.AppSettings
import com.example.storage.AppThemeMode
import com.example.storage.SessionSummaryEntity
import com.example.tunnel.HealthCheckResult
import com.example.vpn.VpnRuntimeSnapshot
import com.example.vpn.VpnState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MainUiMessage(
    val text: String,
    val isError: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SshVpnApp

    val settings: StateFlow<AppSettings> = app.settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val profiles: StateFlow<List<StoredProfile>> = app.profileRepository.profilesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val selectedProfile: StateFlow<StoredProfile?> = combine(profiles, settings) { list, prefs ->
        list.firstOrNull { it.id == prefs.selectedProfileId } ?: list.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val vpnSnapshot: StateFlow<VpnRuntimeSnapshot> = app.vpnController.snapshot
    val liveStats: StateFlow<LiveStatsSnapshot> = app.statsRepository.liveStats
    val sessionHistory: StateFlow<List<SessionSummaryEntity>> = app.statsRepository.sessionHistoryFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val logEntries: StateFlow<List<LogEntry>> = AppLogger.entries

    private val _message = MutableStateFlow<MainUiMessage?>(null)
    val message: StateFlow<MainUiMessage?> = _message.asStateFlow()

    private val _healthCheckTesting = MutableStateFlow(false)
    val healthCheckTesting: StateFlow<Boolean> = _healthCheckTesting.asStateFlow()

    private val _lastTestResult = MutableStateFlow<HealthCheckResult?>(null)
    val lastTestResult: StateFlow<HealthCheckResult?> = _lastTestResult.asStateFlow()

    private val _exportedBundleText = MutableStateFlow<String?>(null)
    val exportedBundleText: StateFlow<String?> = _exportedBundleText.asStateFlow()

    private val _pendingImportText = MutableStateFlow<String?>(null)
    val pendingImportText: StateFlow<String?> = _pendingImportText.asStateFlow()

    fun dismissMessage() {
        _message.value = null
    }

    fun setPendingImportText(text: String?) {
        _pendingImportText.value = text
    }

    fun clearExportedBundle() {
        _exportedBundleText.value = null
    }

    fun selectProfile(profileId: String) {
        viewModelScope.launch {
            app.settingsStore.setSelectedProfileId(profileId)
        }
    }

    fun saveProfile(
        existingId: String?,
        config: SshProfileConfig,
        isLocked: Boolean,
        expiresAtUtcEpochMs: Long?,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            val res = app.profileRepository.saveProfile(
                existingId = existingId,
                config = config,
                isLocked = isLocked,
                isDeviceBound = false,
                expiresAtUtcEpochMs = expiresAtUtcEpochMs
            )
            res.onSuccess { saved ->
                app.settingsStore.setSelectedProfileId(saved.id)
                _message.value = MainUiMessage("Saved encrypted profile.")
                onSuccess()
            }.onFailure { err ->
                _message.value = MainUiMessage(err.message ?: "Failed to save profile.", isError = true)
            }
        }
    }

    fun saveProfileFromJson(
        existingId: String?,
        rawJson: String,
        isLocked: Boolean,
        expiresAtUtcEpochMs: Long?,
        onSuccess: () -> Unit
    ) {
        when (val validation = ProfileValidator.parseAndValidateJson(rawJson)) {
            is ValidationResult.Invalid -> {
                _message.value = MainUiMessage(
                    validation.issues.joinToString("\n") { "${it.fieldPath}: ${it.message}" },
                    isError = true
                )
            }
            is ValidationResult.Valid -> {
                saveProfile(existingId, validation.value, isLocked, expiresAtUtcEpochMs, onSuccess)
            }
        }
    }

    fun duplicateProfile(profileId: String) {
        viewModelScope.launch {
            app.profileRepository.duplicateProfile(profileId)
                .onSuccess { _message.value = MainUiMessage("Profile duplicated.") }
                .onFailure { _message.value = MainUiMessage(it.message ?: "Cannot duplicate.", isError = true) }
        }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            app.profileRepository.deleteProfile(profileId)
            _message.value = MainUiMessage("Profile deleted.")
        }
    }

    fun exportProfile(
        profileId: String,
        passphrase: String,
        lockExport: Boolean,
        bindToDevice: Boolean,
        expiresAtUtcEpochMs: Long?
    ) {
        if (passphrase.length < 8) {
            _message.value = MainUiMessage("Use a strong passphrase of at least 8 characters.", isError = true)
            return
        }
        viewModelScope.launch {
            val chars = passphrase.toCharArray()
            try {
                app.profileRepository.exportBundleBase64(
                    profileId = profileId,
                    passphrase = chars,
                    lockExport = lockExport,
                    bindToThisDevice = bindToDevice,
                    expiresAtUtcEpochMs = expiresAtUtcEpochMs
                ).onSuccess { encoded ->
                    _exportedBundleText.value = encoded
                }.onFailure { err ->
                    _message.value = MainUiMessage(err.message ?: "Export failed.", isError = true)
                }
            } finally {
                chars.fill('\u0000')
            }
        }
    }

    fun importBundle(rawText: String, passphrase: String, onSuccess: () -> Unit) {
        if (rawText.isBlank()) {
            _message.value = MainUiMessage("Paste or choose a bundle file first.", isError = true)
            return
        }
        if (passphrase.isEmpty()) {
            _message.value = MainUiMessage("Enter the bundle passphrase.", isError = true)
            return
        }
        viewModelScope.launch {
            val chars = passphrase.toCharArray()
            try {
                app.profileRepository.importBundleText(rawText, chars)
                    .onSuccess { saved ->
                        app.settingsStore.setSelectedProfileId(saved.id)
                        _pendingImportText.value = null
                        _message.value = MainUiMessage("Imported ${saved.displayTitle()}.")
                        onSuccess()
                    }
                    .onFailure { err ->
                        _message.value = MainUiMessage(err.message ?: "Import failed.", isError = true)
                    }
            } finally {
                chars.fill('\u0000')
            }
        }
    }

    fun onMainButtonPressed(
        onNeedVpnPermission: (android.content.Intent, String) -> Unit
    ) {
        val currentState = vpnSnapshot.value.state
        when (currentState) {
            is VpnState.Connected, is VpnState.Connecting, is VpnState.Reconnecting, is VpnState.Degraded -> {
                app.vpnController.requestDisconnect(app)
            }
            is VpnState.Disconnecting, is VpnState.PreparingPermission -> Unit
            is VpnState.Disconnected, is VpnState.Error -> {
                val target = selectedProfile.value
                if (target == null) {
                    _message.value = MainUiMessage("Add or select an SSH profile first.", isError = true)
                    return
                }
                if (target.isExpired()) {
                    _message.value = MainUiMessage("This profile has expired on the device clock.", isError = true)
                    return
                }
                val mode = target.connectionMode
                if (!mode.isEngineImplemented) {
                    val hint = mode.requiredCoreHint ?: "the required native transport core"
                    _message.value = MainUiMessage(
                        "${mode.displayName} profile is saved and encrypted, but $hint is not bundled in this build.",
                        isError = true
                    )
                    return
                }
                val prepIntent = VpnService.prepare(app)
                if (prepIntent != null) {
                    app.vpnController.markPreparingPermission(
                        target.id,
                        target.displayTitle(),
                        target.modeBadgeLabel(),
                        target.isLocked
                    )
                    onNeedVpnPermission(prepIntent, target.id)
                } else {
                    app.vpnController.requestConnect(app, target.id)
                }
            }
        }
    }

    fun onVpnPermissionResult(granted: Boolean, profileId: String?) {
        if (granted && profileId != null) {
            app.vpnController.requestConnect(app, profileId)
        } else {
            app.vpnController.markPermissionDenied()
        }
    }

    fun retryHealthCheck() {
        app.vpnController.requestHealthCheckRetry(app)
    }

    fun runSettingsHealthCheck() {
        viewModelScope.launch {
            _healthCheckTesting.value = true
            try {
                val url = settings.value.healthCheckUrl
                _lastTestResult.value = app.vpnController.runManualHealthCheck(url)
            } finally {
                _healthCheckTesting.value = false
            }
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { app.settingsStore.setThemeMode(mode) }
    }

    fun setAutoReconnect(enabled: Boolean) {
        viewModelScope.launch { app.settingsStore.setAutoReconnect(enabled) }
    }

    fun setMaxBackoffSeconds(seconds: Int) {
        viewModelScope.launch { app.settingsStore.setReconnectMaxBackoffSeconds(seconds) }
    }

    fun setHealthCheckUrl(url: String) {
        viewModelScope.launch {
            runCatching { app.settingsStore.setHealthCheckUrl(url) }
                .onSuccess { _message.value = MainUiMessage("Health-check URL updated.") }
                .onFailure { _message.value = MainUiMessage(it.message ?: "Invalid URL.", isError = true) }
        }
    }

    fun setHoldWakeLock(enabled: Boolean) {
        viewModelScope.launch { app.settingsStore.setHoldWakeLock(enabled) }
    }

    fun setStrictHostKey(enabled: Boolean) {
        viewModelScope.launch { app.settingsStore.setStrictHostKeyVerification(enabled) }
    }

    fun setRetentionDays(days: Int) {
        viewModelScope.launch {
            app.settingsStore.setStatsRetentionDays(days)
            app.statsRepository.pruneOlderThan(days)
        }
    }

    fun clearStatsHistory() {
        viewModelScope.launch {
            app.statsRepository.clearAllHistory()
            _message.value = MainUiMessage("Cleared persisted traffic history.")
        }
    }

    fun clearLogs() = AppLogger.clear()
}
