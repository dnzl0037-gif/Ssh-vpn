package com.example.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class AppThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    AMOLED("AMOLED Black")
}

data class AppSettings(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val selectedProfileId: String? = null,
    val healthCheckUrl: String = "https://www.gstatic.com/generate_204",
    val autoReconnect: Boolean = true,
    val reconnectMaxBackoffSeconds: Int = 60,
    val statsRetentionDays: Int = 30,
    val holdWakeLockWhileConnected: Boolean = true,
    val strictHostKeyVerification: Boolean = true,
    val cloudVpsBaseUrl: String = "",
    val hasCloudVpsToken: Boolean = false
)

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "ssh_vpn_settings")

class SettingsDataStore(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SELECTED_PROFILE_ID = stringPreferencesKey("selected_profile_id")
        val HEALTH_CHECK_URL = stringPreferencesKey("health_check_url")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val RECONNECT_MAX_BACKOFF_SECONDS = intPreferencesKey("reconnect_max_backoff_seconds")
        val STATS_RETENTION_DAYS = intPreferencesKey("stats_retention_days")
        val HOLD_WAKE_LOCK = booleanPreferencesKey("hold_wake_lock")
        val STRICT_HOST_KEY = booleanPreferencesKey("strict_host_key")
        val ENCRYPTED_INSTALL_ID = stringPreferencesKey("encrypted_install_id")
        val CLOUD_VPS_BASE_URL = stringPreferencesKey("cloud_vps_base_url")
        val ENCRYPTED_CLOUD_VPS_TOKEN = stringPreferencesKey("encrypted_cloud_vps_token")
        val ENCRYPTED_CLOUD_EXPORTS = stringPreferencesKey("encrypted_cloud_exports")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        val theme = prefs[Keys.THEME_MODE]?.let { name ->
            AppThemeMode.entries.firstOrNull { it.name == name }
        } ?: AppThemeMode.DARK
        AppSettings(
            themeMode = theme,
            selectedProfileId = prefs[Keys.SELECTED_PROFILE_ID],
            healthCheckUrl = prefs[Keys.HEALTH_CHECK_URL] ?: "https://www.gstatic.com/generate_204",
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            reconnectMaxBackoffSeconds = (prefs[Keys.RECONNECT_MAX_BACKOFF_SECONDS] ?: 60).coerceIn(10, 300),
            statsRetentionDays = (prefs[Keys.STATS_RETENTION_DAYS] ?: 30).coerceIn(7, 365),
            holdWakeLockWhileConnected = prefs[Keys.HOLD_WAKE_LOCK] ?: true,
            strictHostKeyVerification = prefs[Keys.STRICT_HOST_KEY] ?: true,
            cloudVpsBaseUrl = prefs[Keys.CLOUD_VPS_BASE_URL].orEmpty(),
            hasCloudVpsToken = !prefs[Keys.ENCRYPTED_CLOUD_VPS_TOKEN].isNullOrBlank()
        )
    }

    suspend fun current(): AppSettings = settingsFlow.first()

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setSelectedProfileId(id: String?) {
        context.settingsDataStore.edit { prefs ->
            if (id == null) prefs.remove(Keys.SELECTED_PROFILE_ID)
            else prefs[Keys.SELECTED_PROFILE_ID] = id
        }
    }

    suspend fun setHealthCheckUrl(url: String) {
        val trimmed = url.trim()
        require(trimmed.startsWith("https://", ignoreCase = true)) {
            "Health-check URL must use HTTPS."
        }
        context.settingsDataStore.edit { it[Keys.HEALTH_CHECK_URL] = trimmed }
    }

    suspend fun setAutoReconnect(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_RECONNECT] = enabled }
    }

    suspend fun setReconnectMaxBackoffSeconds(seconds: Int) {
        context.settingsDataStore.edit { it[Keys.RECONNECT_MAX_BACKOFF_SECONDS] = seconds.coerceIn(10, 300) }
    }

    suspend fun setStatsRetentionDays(days: Int) {
        context.settingsDataStore.edit { it[Keys.STATS_RETENTION_DAYS] = days.coerceIn(7, 365) }
    }

    suspend fun setHoldWakeLock(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.HOLD_WAKE_LOCK] = enabled }
    }

    suspend fun setStrictHostKeyVerification(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.STRICT_HOST_KEY] = enabled }
    }

    suspend fun setCloudVpsConfig(
        rawBaseUrl: String,
        optionalApiToken: String?,
        crypto: KeystoreCrypto,
        updateToken: Boolean = true
    ) {
        val trimmed = rawBaseUrl.trim().trimEnd('/')
        if (trimmed.isNotEmpty()) {
            require(trimmed.startsWith("https://", ignoreCase = true)) {
                "VPS Cloud Config URL must use HTTPS (e.g. https://your-vps.example.com/api/cloud-configs)."
            }
        }
        context.settingsDataStore.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(Keys.CLOUD_VPS_BASE_URL)
            } else {
                prefs[Keys.CLOUD_VPS_BASE_URL] = trimmed
            }
            if (updateToken) {
                val tok = optionalApiToken?.trim().orEmpty()
                if (tok.isEmpty()) {
                    prefs.remove(Keys.ENCRYPTED_CLOUD_VPS_TOKEN)
                } else {
                    prefs[Keys.ENCRYPTED_CLOUD_VPS_TOKEN] = crypto.encrypt(tok.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    suspend fun clearCloudVpsConfig() {
        context.settingsDataStore.edit { prefs ->
            prefs.remove(Keys.CLOUD_VPS_BASE_URL)
            prefs.remove(Keys.ENCRYPTED_CLOUD_VPS_TOKEN)
        }
    }

    suspend fun readEncryptedCloudVpsToken(crypto: KeystoreCrypto): String? {
        val enc = context.settingsDataStore.data.first()[Keys.ENCRYPTED_CLOUD_VPS_TOKEN] ?: return null
        return runCatching { String(crypto.decrypt(enc), Charsets.UTF_8) }.getOrNull()
    }

    suspend fun writeEncryptedCloudExports(crypto: KeystoreCrypto, json: String) {
        val enc = crypto.encrypt(json.toByteArray(Charsets.UTF_8))
        context.settingsDataStore.edit { it[Keys.ENCRYPTED_CLOUD_EXPORTS] = enc }
    }

    suspend fun readEncryptedCloudExports(crypto: KeystoreCrypto): String? {
        val enc = context.settingsDataStore.data.first()[Keys.ENCRYPTED_CLOUD_EXPORTS] ?: return null
        return runCatching { String(crypto.decrypt(enc), Charsets.UTF_8) }.getOrNull()
    }

    suspend fun getOrCreateEncryptedInstallId(crypto: KeystoreCrypto): String {
        val existing = context.settingsDataStore.data.first()[Keys.ENCRYPTED_INSTALL_ID]
        if (existing != null) {
            return try {
                String(crypto.decrypt(existing))
            } catch (_: Exception) {
                createAndSaveInstallId(crypto)
            }
        }
        return createAndSaveInstallId(crypto)
    }

    private suspend fun createAndSaveInstallId(crypto: KeystoreCrypto): String {
        val id = crypto.generateRandomInstallId()
        val encrypted = crypto.encrypt(id.toByteArray())
        context.settingsDataStore.edit { it[Keys.ENCRYPTED_INSTALL_ID] = encrypted }
        return id
    }
}
