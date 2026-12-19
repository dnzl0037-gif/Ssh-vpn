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
import com.example.cloud.CloudConfigRecord
import com.example.cloud.CloudExportResult
import com.example.cloud.CloudPassphraseRequiredException
import com.example.config.ConfigLockField
import com.example.storage.HardwareId
import com.example.vpn.VpnRuntimeSnapshot
import com.example.vpn.VpnState
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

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

    private val _pendingImportFileName = MutableStateFlow<String?>(null)
    val pendingImportFileName: StateFlow<String?> = _pendingImportFileName.asStateFlow()
    private var pendingImportFileBytes: ByteArray? = null

    private val _pendingExportFileBytes = MutableStateFlow<Pair<String, ByteArray>?>(null)
    val pendingExportFileBytes: StateFlow<Pair<String, ByteArray>?> = _pendingExportFileBytes.asStateFlow()

    private val _cloudBusy = MutableStateFlow(false)
    val cloudBusy: StateFlow<Boolean> = _cloudBusy.asStateFlow()

    private val _cloudExportResult = MutableStateFlow<CloudExportResult?>(null)
    val cloudExportResult: StateFlow<CloudExportResult?> = _cloudExportResult.asStateFlow()

    private val _cloudPassphraseNeeded = MutableStateFlow<String?>(null)
    val cloudPassphraseNeeded: StateFlow<String?> = _cloudPassphraseNeeded.asStateFlow()

    private val _cloudExports = MutableStateFlow<List<CloudConfigRecord>>(emptyList())
    val cloudExports: StateFlow<List<CloudConfigRecord>> = _cloudExports.asStateFlow()

    private val _cloudSignedInUid = MutableStateFlow<String?>(runCatching { Firebase.auth.currentUser?.uid }.getOrNull())
    val cloudSignedInUid: StateFlow<String?> = _cloudSignedInUid.asStateFlow()

    private val _hardwareId = MutableStateFlow("")
    val hardwareId: StateFlow<String> = _hardwareId.asStateFlow()

    private var cloudExportsJob: Job? = null

    private val authStateListener = FirebaseAuth.AuthStateListener { auth ->
        val uid = auth.currentUser?.uid
        _cloudSignedInUid.value = uid
        if (uid.isNullOrBlank()) {
            cloudExportsJob?.cancel()
            cloudExportsJob = null
            _cloudExports.value = emptyList()
        } else {
            startObservingMyCloudExports()
        }
    }

    init {
        viewModelScope.launch {
            runCatching { app.profileRepository.getHardwareId() }
                .onSuccess { _hardwareId.value = it }
        }
        runCatching {
            Firebase.auth.addAuthStateListener(authStateListener)
            viewModelScope.launch {
                try {
                    if (Firebase.auth.currentUser == null) {
                        Firebase.auth.signInAnonymously().await()
                    }
                    refreshCloudAuthState()
                } catch (error: Exception) {
                    _message.value = MainUiMessage(
                        "Cloud Config is unavailable: ${error.localizedMessage ?: "anonymous sign-in failed"}. Check Firebase Anonymous Authentication is enabled.",
                        isError = true
                    )
                }
            }
            if (!Firebase.auth.currentUser?.uid.isNullOrBlank()) {
                startObservingMyCloudExports()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        cloudExportsJob?.cancel()
        runCatching { Firebase.auth.removeAuthStateListener(authStateListener) }
    }

    private fun startObservingMyCloudExports() {
        cloudExportsJob?.cancel()
        cloudExportsJob = viewModelScope.launch {
            app.cloudConfigRepository.observeMyExports()
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    _message.value = MainUiMessage(
                        (firestoreError ?: error).message ?: "Failed to load cloud exports.",
                        isError = true
                    )
                }
                .collect { list ->
                    _cloudExports.value = list
                }
        }
    }

    fun refreshCloudAuthState() {
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
        _cloudSignedInUid.value = uid
        if (!uid.isNullOrBlank() && cloudExportsJob == null) {
            startObservingMyCloudExports()
        }
    }

    fun showErrorMessage(text: String) {
        _message.value = MainUiMessage(text, isError = true)
    }

    fun showInfoMessage(text: String) {
        _message.value = MainUiMessage(text, isError = false)
    }

    fun dismissMessage() {
        _message.value = null
    }

    fun setPendingImportText(text: String?) {
        _pendingImportText.value = text
    }

    fun setPendingImportFile(fileName: String?, bytes: ByteArray?) {
        _pendingImportFileName.value = fileName
        pendingImportFileBytes = bytes
    }

    fun clearPendingExportFile() {
        _pendingExportFileBytes.value = null
    }

    fun clearExportedBundle() {
        _exportedBundleText.value = null
        _cloudExportResult.value = null
        _cloudPassphraseNeeded.value = null
    }

    fun clearCloudPassphrasePrompt() {
        _cloudPassphraseNeeded.value = null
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

    fun clearAllProfiles() {
        viewModelScope.launch {
            app.profileRepository.clearAllProfiles()
            _message.value = MainUiMessage("All profiles cleared.")
        }
    }

    fun exportProfile(
        profileId: String,
        passphrase: String,
        lockExport: Boolean,
        bindToDevice: Boolean,
        expiresAtUtcEpochMs: Long?,
        lockedFields: List<String> = if (lockExport) ConfigLockField.ALL_LIST else emptyList(),
        targetHardwareId: String? = null
    ) {
        if (passphrase.length < 8) {
            _message.value = MainUiMessage("Use a strong passphrase of at least 8 characters.", isError = true)
            return
        }
        viewModelScope.launch {
            val chars = passphrase.toCharArray()
            try {
                app.profileRepository.exportSshFileBytes(
                    profileId = profileId,
                    passphrase = chars,
                    lockExport = lockExport,
                    lockedFields = lockedFields,
                    bindToThisDevice = bindToDevice,
                    expiresAtUtcEpochMs = expiresAtUtcEpochMs,
                    targetHardwareId = targetHardwareId
                ).onSuccess { bytes ->
                    val target = profiles.value.firstOrNull { it.id == profileId }
                    val safeName = (target?.displayTitle() ?: "ssh-config")
                        .replace(Regex("[^a-zA-Z0-9._-]+"), "_")
                        .trim('_')
                        .ifBlank { "ssh-config" }
                    _pendingExportFileBytes.value = "$safeName.ssh" to bytes
                    val msg = if (!targetHardwareId.isNullOrBlank() || bindToDevice) {
                        "Hardware-ID locked .ssh file ready to save."
                    } else {
                        "Encrypted .ssh file ready to save."
                    }
                    _message.value = MainUiMessage(msg)
                }.onFailure { err ->
                    _message.value = MainUiMessage(err.message ?: "Export failed.", isError = true)
                }
            } finally {
                chars.fill('\u0000')
            }
        }
    }

    fun exportProfileToCloud(
        profileId: String,
        label: String,
        lockExport: Boolean,
        lockedFields: List<String>,
        optionalPassphrase: String,
        expiresAtUtcEpochMs: Long?,
        bindToThisDevice: Boolean = false,
        targetHardwareId: String? = null
    ) {
        val profile = profiles.value.firstOrNull { it.id == profileId }
        if (profile == null) {
            _message.value = MainUiMessage("Profile not found.", isError = true)
            return
        }
        if (profile.isReExportBlocked) {
            _message.value = MainUiMessage("Re-export is locked on this profile.", isError = true)
            return
        }
        val trimmedTarget = targetHardwareId?.trim()?.takeIf { it.isNotEmpty() }
        val (effectiveBound, explicitHash) = if (trimmedTarget != null) {
            val normalized = HardwareId.normalize(trimmedTarget)
            if (normalized == null) {
                _message.value = MainUiMessage(
                    "Invalid recipient Hardware ID. Paste the full ID copied from their app.",
                    isError = true
                )
                return
            }
            true to HardwareId.hash(normalized)
        } else {
            bindToThisDevice to null
        }

        viewModelScope.launch {
            _cloudBusy.value = true
            val passChars = optionalPassphrase.takeIf { it.isNotEmpty() }?.toCharArray()
            try {
                val resolvedHash = if (effectiveBound && explicitHash == null) {
                    val localId = app.profileRepository.getHardwareId()
                    HardwareId.hash(localId)
                } else {
                    explicitHash
                }
                app.cloudConfigRepository.exportToCloud(
                    config = profile.config,
                    label = label,
                    lockEnabled = lockExport,
                    lockedFields = lockedFields,
                    extraPassphrase = passChars,
                    expiresAtUtcEpochMs = expiresAtUtcEpochMs,
                    isDeviceBound = effectiveBound,
                    boundInstallIdHash = resolvedHash
                ).onSuccess { result ->
                    _cloudExportResult.value = result
                    _message.value = MainUiMessage(
                        if (result.isDeviceBound) {
                            "Cloud Config locked to Hardware ID and uploaded!"
                        } else {
                            "Cloud Config uploaded! Share the code below."
                        }
                    )
                }.onFailure { err ->
                    _message.value = MainUiMessage(err.message ?: "Cloud export failed.", isError = true)
                }
            } finally {
                passChars?.fill('\u0000')
                _cloudBusy.value = false
            }
        }
    }

    fun importPendingSshFile(passphrase: String, onSuccess: () -> Unit) {
        val bytes = pendingImportFileBytes
        if (bytes == null) {
            _message.value = MainUiMessage("Choose a .ssh file first.", isError = true)
            return
        }
        if (passphrase.isEmpty()) {
            _message.value = MainUiMessage("Enter the file passphrase.", isError = true)
            return
        }
        viewModelScope.launch {
            val chars = passphrase.toCharArray()
            try {
                app.profileRepository.importSshFileBytes(bytes, chars)
                    .onSuccess { saved ->
                        app.settingsStore.setSelectedProfileId(saved.id)
                        setPendingImportFile(null, null)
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

    fun importFromCloudCode(rawCode: String, optionalPassphrase: String, onSuccess: () -> Unit) {
        if (rawCode.isBlank()) {
            _message.value = MainUiMessage("Paste or enter a Cloud Config code.", isError = true)
            return
        }
        viewModelScope.launch {
            _cloudBusy.value = true
            val passChars = optionalPassphrase.takeIf { it.isNotEmpty() }?.toCharArray()
            try {
                val fetchRes = app.cloudConfigRepository.fetchAndDecryptByCode(rawCode, passChars)
                fetchRes.onSuccess { fetched ->
                    _cloudPassphraseNeeded.value = null
                    app.profileRepository.importBundlePayload(fetched.decryptedPayload)
                        .onSuccess { saved ->
                            app.settingsStore.setSelectedProfileId(saved.id)
                            _pendingImportText.value = null
                            _message.value = MainUiMessage("Imported \"${fetched.record.label}\" from Cloud.")
                            onSuccess()
                        }
                        .onFailure { err ->
                            _message.value = MainUiMessage(err.message ?: "Failed to save imported profile.", isError = true)
                        }
                }.onFailure { err ->
                    if (err is CloudPassphraseRequiredException) {
                        _cloudPassphraseNeeded.value = err.label
                        _message.value = MainUiMessage("Enter the passphrase for \"${err.label}\".")
                    } else {
                        _message.value = MainUiMessage(err.message ?: "Cloud import failed.", isError = true)
                    }
                }
            } finally {
                passChars?.fill('\u0000')
                _cloudBusy.value = false
            }
        }
    }

    fun deleteCloudExport(codeHash: String) {
        viewModelScope.launch {
            app.cloudConfigRepository.deleteExport(codeHash)
                .onSuccess { _message.value = MainUiMessage("Cloud export revoked and deleted.") }
                .onFailure { err -> _message.value = MainUiMessage(err.message ?: "Failed to delete cloud export.", isError = true) }
        }
    }

    fun importBundle(rawText: String, passphrase: String, onSuccess: () -> Unit) {
        if (rawText.isBlank()) {
            _message.value = MainUiMessage("Choose a .ssh file or enter a Cloud Config code first.", isError = true)
            return
        }
        if (passphrase.isEmpty()) {
            _message.value = MainUiMessage("Enter the file passphrase.", isError = true)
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
