package com.example

import android.app.Application
import com.example.logging.AppLogger
import com.example.stats.StatsRepository
import com.example.storage.AppDatabase
import com.example.storage.KeystoreCrypto
import com.example.storage.ProfileRepository
import com.example.storage.SettingsDataStore
import com.example.vpn.VpnController

class SshVpnApp : Application() {
    lateinit var database: AppDatabase
        private set
    lateinit var keystoreCrypto: KeystoreCrypto
        private set
    lateinit var settingsStore: SettingsDataStore
        private set
    lateinit var profileRepository: ProfileRepository
        private set
    lateinit var statsRepository: StatsRepository
        private set
    lateinit var vpnController: VpnController
        private set
    lateinit var cloudConfigRepository: com.example.cloud.VpsCloudConfigRepository
        private set

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        keystoreCrypto = KeystoreCrypto()
        settingsStore = SettingsDataStore(this)
        profileRepository = ProfileRepository(
            profileDao = database.profileDao(),
            keystoreCrypto = keystoreCrypto,
            settingsStore = settingsStore
        )
        statsRepository = StatsRepository(database.statsDao())
        vpnController = VpnController()
        cloudConfigRepository = com.example.cloud.VpsCloudConfigRepository(
            settingsStore = settingsStore,
            keystoreCrypto = keystoreCrypto
        )
        AppLogger.info("App", "SSH VPN initialized (Keystore AES-256-GCM storage, account-free VPS Cloud Config).")
    }
}
