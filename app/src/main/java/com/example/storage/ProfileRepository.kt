package com.example.storage

import com.example.config.ConfigLockField
import com.example.config.ProfileValidator
import com.example.config.SshProfileConfig
import com.example.config.StoredProfile
import com.example.config.ValidationResult
import com.example.logging.AppLogger
import com.example.storage.BundlePayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.util.UUID

class ProfileRepository(
    private val profileDao: ProfileDao,
    private val keystoreCrypto: KeystoreCrypto,
    private val settingsStore: SettingsDataStore
) {
    val profilesFlow: Flow<List<StoredProfile>> = profileDao.observeAll().map { entities ->
        entities.mapNotNull { decryptEntitySafe(it) }
    }

    suspend fun getProfileById(id: String): StoredProfile? = withContext(Dispatchers.IO) {
        val entity = profileDao.getById(id) ?: return@withContext null
        decryptEntitySafe(entity)
    }

    suspend fun saveProfile(
        existingId: String? = null,
        config: SshProfileConfig,
        isLocked: Boolean = false,
        isDeviceBound: Boolean = false,
        expiresAtUtcEpochMs: Long? = null
    ): Result<StoredProfile> = withContext(Dispatchers.IO) {
        val validation = ProfileValidator.validate(config)
        if (validation is ValidationResult.Invalid) {
            return@withContext Result.failure(
                IllegalArgumentException(validation.issues.joinToString("\n") { "${it.fieldPath}: ${it.message}" })
            )
        }
        val cleanConfigRaw = (validation as ValidationResult.Valid).value
        val existingRecord = existingId?.let { getProfileById(it) }
        val effectiveLocked = if (existingRecord != null && existingRecord.isLocked) true else isLocked
        val effectiveDeviceBound = if (existingRecord != null && existingRecord.isDeviceBound) true else isDeviceBound
        val effectiveLockedFields = if (existingRecord != null && existingRecord.isLocked) {
            existingRecord.lockedFields
        } else {
            ConfigLockField.sanitize(cleanConfigRaw.lockedFields)
        }
        val cleanConfig = if (existingRecord != null && existingRecord.isLocked) {
            ConfigLockField.preserveLockedFields(
                original = existingRecord.config,
                edited = cleanConfigRaw,
                isLocked = existingRecord.isLocked,
                lockedFields = existingRecord.lockedFields
            )
        } else {
            cleanConfigRaw.copy(lockedFields = if (effectiveLocked) effectiveLockedFields else emptyList())
        }

        if (existingId == null && profileDao.count() >= ProfileValidator.MAX_SAVED_PROFILES) {
            return@withContext Result.failure(
                IllegalStateException("Maximum of ${ProfileValidator.MAX_SAVED_PROFILES} saved profiles reached.")
            )
        }

        val now = System.currentTimeMillis()
        val id = existingId ?: UUID.randomUUID().toString()
        val existing = existingId?.let { profileDao.getById(it) }
        val jsonBytes = ProfileValidator.toJson(cleanConfig).toByteArray(StandardCharsets.UTF_8)
        val aad = buildMetadataAad(id, effectiveLocked, effectiveDeviceBound, expiresAtUtcEpochMs)

        val encrypted = try {
            keystoreCrypto.encrypt(jsonBytes, aad)
        } finally {
            jsonBytes.fill(0)
        }

        val entity = EncryptedProfileEntity(
            id = id,
            protocolWireType = cleanConfig.connectionMode,
            isLocked = effectiveLocked,
            isDeviceBound = effectiveDeviceBound,
            expiresAtUtcEpochMs = expiresAtUtcEpochMs,
            encryptedPayload = encrypted,
            createdAtEpochMs = existing?.createdAtEpochMs ?: now,
            updatedAtEpochMs = now
        )
        profileDao.upsert(entity)
        val saved = StoredProfile(
            id = id,
            config = cleanConfig,
            isLocked = effectiveLocked,
            isDeviceBound = effectiveDeviceBound,
            expiresAtUtcEpochMs = expiresAtUtcEpochMs,
            createdAtEpochMs = entity.createdAtEpochMs,
            updatedAtEpochMs = entity.updatedAtEpochMs
        )
        AppLogger.info("Storage", "Saved encrypted profile (${saved.modeBadgeLabel()}, locked=$effectiveLocked).")
        Result.success(saved)
    }

    suspend fun duplicateProfile(sourceId: String): Result<StoredProfile> = withContext(Dispatchers.IO) {
        val source = getProfileById(sourceId)
            ?: return@withContext Result.failure(IllegalArgumentException("Profile not found."))
        if (source.isReExportBlocked) {
            return@withContext Result.failure(IllegalStateException("Locked profiles cannot be duplicated."))
        }
        val copy = source.config.copy(remarks = "${source.config.remarks.ifBlank { source.config.host }} (Copy)")
        saveProfile(config = copy, isLocked = false, isDeviceBound = false, expiresAtUtcEpochMs = source.expiresAtUtcEpochMs)
    }

    suspend fun deleteProfile(id: String) = withContext(Dispatchers.IO) {
        profileDao.deleteById(id)
        val settings = settingsStore.current()
        if (settings.selectedProfileId == id) {
            settingsStore.setSelectedProfileId(null)
        }
        AppLogger.info("Storage", "Deleted profile.")
    }

    suspend fun clearAllProfiles() = withContext(Dispatchers.IO) {
        profileDao.deleteAll()
        settingsStore.setSelectedProfileId(null)
        AppLogger.info("Storage", "Cleared all saved profiles.")
    }

    suspend fun getHardwareId(): String = withContext(Dispatchers.IO) {
        val raw = settingsStore.getOrCreateEncryptedInstallId(keystoreCrypto)
        HardwareId.formatForDisplay(raw)
    }

    suspend fun exportSshFileBytes(
        profileId: String,
        passphrase: CharArray,
        lockExport: Boolean,
        lockedFields: List<String>,
        bindToThisDevice: Boolean,
        expiresAtUtcEpochMs: Long?,
        targetHardwareId: String? = null
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        val profile = getProfileById(profileId)
            ?: return@withContext Result.failure(IllegalArgumentException("Profile not found."))
        if (profile.isReExportBlocked) {
            return@withContext Result.failure(IllegalStateException("Re-export is locked on this profile."))
        }
        val cleanFields = if (lockExport) ConfigLockField.sanitize(lockedFields) else emptyList()
        if (lockExport && cleanFields.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Select at least one feature to lock, or export as unlocked.")
            )
        }
        val trimmedTarget = targetHardwareId?.trim()?.takeIf { it.isNotEmpty() }
        val (effectiveDeviceBound, boundHash) = when {
            trimmedTarget != null -> {
                val normalized = HardwareId.normalize(trimmedTarget)
                    ?: return@withContext Result.failure(
                        IllegalArgumentException("Invalid recipient Hardware ID. Copy the full ID from the recipient's app.")
                    )
                true to HardwareId.hash(normalized)
            }
            bindToThisDevice -> {
                val installId = settingsStore.getOrCreateEncryptedInstallId(keystoreCrypto)
                true to HardwareId.hash(installId)
            }
            else -> false to null
        }

        val payload = BundlePayload(
            formatVersion = 2,
            config = profile.config.copy(lockedFields = cleanFields),
            isLocked = lockExport && cleanFields.isNotEmpty(),
            isDeviceBound = effectiveDeviceBound,
            boundInstallIdHash = boundHash,
            expiresAtUtcEpochMs = expiresAtUtcEpochMs,
            lockedFields = cleanFields
        )
        runCatching { PortableBundleCrypto.exportToBytes(payload, passphrase) }
    }

    suspend fun exportBundleBase64(
        profileId: String,
        passphrase: CharArray,
        lockExport: Boolean,
        bindToThisDevice: Boolean,
        expiresAtUtcEpochMs: Long?,
        lockedFields: List<String> = if (lockExport) ConfigLockField.ALL_LIST else emptyList()
    ): Result<String> = exportSshFileBytes(
        profileId = profileId,
        passphrase = passphrase,
        lockExport = lockExport,
        lockedFields = lockedFields,
        bindToThisDevice = bindToThisDevice,
        expiresAtUtcEpochMs = expiresAtUtcEpochMs
    ).map { bytes -> java.util.Base64.getEncoder().encodeToString(bytes) }

    suspend fun importBundlePayload(payload: BundlePayload): Result<StoredProfile> =
        withContext(Dispatchers.IO) {
            val exp = payload.expiresAtUtcEpochMs
            if (exp != null && System.currentTimeMillis() >= exp) {
                return@withContext Result.failure(
                    IllegalStateException("This profile expired before import and was rejected.")
                )
            }

            if (payload.isDeviceBound) {
                val localInstallId = settingsStore.getOrCreateEncryptedInstallId(keystoreCrypto)
                if (!HardwareId.matchesHash(localInstallId, payload.boundInstallIdHash)) {
                    return@withContext Result.failure(
                        SecurityException("This config is locked to a different app Hardware ID.")
                    )
                }
            }

            val cleanFields = ConfigLockField.sanitize(payload.lockedFields + payload.config.lockedFields)
            val effectiveLocked = payload.isLocked || cleanFields.isNotEmpty()
            saveProfile(
                config = payload.config.copy(lockedFields = if (effectiveLocked) cleanFields else emptyList()),
                isLocked = effectiveLocked,
                isDeviceBound = payload.isDeviceBound,
                expiresAtUtcEpochMs = payload.expiresAtUtcEpochMs
            )
        }

    suspend fun importSshFileBytes(fileBytes: ByteArray, passphrase: CharArray): Result<StoredProfile> =
        withContext(Dispatchers.IO) {
            val payload = try {
                // Support raw SVPN binary .ssh files as well as Base64-encoded .ssh/.sshvpn files
                val startsWithMagic = fileBytes.size >= 4 &&
                    fileBytes[0] == 'S'.code.toByte() &&
                    fileBytes[1] == 'V'.code.toByte() &&
                    fileBytes[2] == 'P'.code.toByte() &&
                    fileBytes[3] == 'N'.code.toByte()
                if (startsWithMagic) {
                    PortableBundleCrypto.importFromBytes(fileBytes, passphrase)
                } else {
                    PortableBundleCrypto.importFromBase64Text(String(fileBytes, StandardCharsets.UTF_8), passphrase)
                }
            } catch (e: BundleDecodeException) {
                return@withContext Result.failure(e)
            }
            importBundlePayload(payload)
        }

    suspend fun importBundleText(rawText: String, passphrase: CharArray): Result<StoredProfile> =
        withContext(Dispatchers.IO) {
            val payload = try {
                PortableBundleCrypto.importFromBase64Text(rawText, passphrase)
            } catch (e: BundleDecodeException) {
                return@withContext Result.failure(e)
            }
            importBundlePayload(payload)
        }

    private fun decryptEntitySafe(entity: EncryptedProfileEntity): StoredProfile? {
        return try {
            val aad = buildMetadataAad(
                entity.id,
                entity.isLocked,
                entity.isDeviceBound,
                entity.expiresAtUtcEpochMs
            )
            val jsonBytes = keystoreCrypto.decrypt(entity.encryptedPayload, aad)
            val json = try {
                String(jsonBytes, StandardCharsets.UTF_8)
            } finally {
                jsonBytes.fill(0)
            }
            val parsed = ProfileValidator.parseAndValidateJson(json)
            if (parsed is ValidationResult.Valid) {
                StoredProfile(
                    id = entity.id,
                    config = parsed.value,
                    isLocked = entity.isLocked,
                    isDeviceBound = entity.isDeviceBound,
                    expiresAtUtcEpochMs = entity.expiresAtUtcEpochMs,
                    createdAtEpochMs = entity.createdAtEpochMs,
                    updatedAtEpochMs = entity.updatedAtEpochMs
                )
            } else null
        } catch (e: Exception) {
            AppLogger.warn("Storage", "Failed to decrypt profile record (key invalidated or tampered metadata).")
            null
        }
    }

    private fun buildMetadataAad(
        id: String,
        isLocked: Boolean,
        isDeviceBound: Boolean,
        expiresAtUtcEpochMs: Long?
    ): ByteArray {
        val meta = "id=$id|locked=$isLocked|bound=$isDeviceBound|exp=${expiresAtUtcEpochMs ?: "none"}"
        return meta.toByteArray(StandardCharsets.UTF_8)
    }
}
