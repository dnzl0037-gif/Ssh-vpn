package com.example.storage

import com.example.config.ProfileValidator
import com.example.config.SshProfileConfig
import com.example.config.StoredProfile
import com.example.config.ValidationResult
import com.example.logging.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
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
        val cleanConfig = (validation as ValidationResult.Valid).value
        if (existingId == null && profileDao.count() >= ProfileValidator.MAX_SAVED_PROFILES) {
            return@withContext Result.failure(
                IllegalStateException("Maximum of ${ProfileValidator.MAX_SAVED_PROFILES} saved profiles reached.")
            )
        }

        val now = System.currentTimeMillis()
        val id = existingId ?: UUID.randomUUID().toString()
        val existing = existingId?.let { profileDao.getById(it) }
        val jsonBytes = ProfileValidator.toJson(cleanConfig).toByteArray(StandardCharsets.UTF_8)
        val aad = buildMetadataAad(id, isLocked, isDeviceBound, expiresAtUtcEpochMs)

        val encrypted = try {
            keystoreCrypto.encrypt(jsonBytes, aad)
        } finally {
            jsonBytes.fill(0)
        }

        val entity = EncryptedProfileEntity(
            id = id,
            protocolWireType = if (cleanConfig.tlsEnabled) "ssh-tls" else cleanConfig.type,
            isLocked = isLocked,
            isDeviceBound = isDeviceBound,
            expiresAtUtcEpochMs = expiresAtUtcEpochMs,
            encryptedPayload = encrypted,
            createdAtEpochMs = existing?.createdAtEpochMs ?: now,
            updatedAtEpochMs = now
        )
        profileDao.upsert(entity)
        val saved = StoredProfile(
            id = id,
            config = cleanConfig,
            isLocked = isLocked,
            isDeviceBound = isDeviceBound,
            expiresAtUtcEpochMs = expiresAtUtcEpochMs,
            createdAtEpochMs = entity.createdAtEpochMs,
            updatedAtEpochMs = entity.updatedAtEpochMs
        )
        AppLogger.info("Storage", "Saved encrypted profile (${saved.protocolType.displayName}, locked=$isLocked).")
        Result.success(saved)
    }

    suspend fun duplicateProfile(sourceId: String): Result<StoredProfile> = withContext(Dispatchers.IO) {
        val source = getProfileById(sourceId)
            ?: return@withContext Result.failure(IllegalArgumentException("Profile not found."))
        if (source.isLocked) {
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

    suspend fun exportBundleBase64(
        profileId: String,
        passphrase: CharArray,
        lockExport: Boolean,
        bindToThisDevice: Boolean,
        expiresAtUtcEpochMs: Long?
    ): Result<String> = withContext(Dispatchers.IO) {
        val profile = getProfileById(profileId)
            ?: return@withContext Result.failure(IllegalArgumentException("Profile not found."))
        if (profile.isLocked) {
            return@withContext Result.failure(IllegalStateException("Locked profiles cannot be exported."))
        }
        if (bindToThisDevice && expiresAtUtcEpochMs == null) {
            // Allowed; binding alone is valid
        }
        val boundHash = if (bindToThisDevice) {
            val installId = settingsStore.getOrCreateEncryptedInstallId(keystoreCrypto)
            sha256Hex(installId)
        } else null

        val payload = BundlePayload(
            formatVersion = 1,
            config = profile.config,
            isLocked = lockExport,
            isDeviceBound = bindToThisDevice,
            boundInstallIdHash = boundHash,
            expiresAtUtcEpochMs = expiresAtUtcEpochMs
        )
        runCatching { PortableBundleCrypto.exportToBase64Text(payload, passphrase) }
    }

    suspend fun importBundleText(rawText: String, passphrase: CharArray): Result<StoredProfile> =
        withContext(Dispatchers.IO) {
            val payload = try {
                PortableBundleCrypto.importFromBase64Text(rawText, passphrase)
            } catch (e: BundleDecodeException) {
                return@withContext Result.failure(e)
            }

            val exp = payload.expiresAtUtcEpochMs
            if (exp != null && System.currentTimeMillis() >= exp) {
                return@withContext Result.failure(
                    IllegalStateException("This profile expired before import and was rejected.")
                )
            }

            if (payload.isDeviceBound) {
                val localInstallId = settingsStore.getOrCreateEncryptedInstallId(keystoreCrypto)
                val localHash = sha256Hex(localInstallId)
                if (payload.boundInstallIdHash != localHash) {
                    return@withContext Result.failure(
                        SecurityException("This bundle is bound to a different device installation.")
                    )
                }
            }

            saveProfile(
                config = payload.config,
                isLocked = payload.isLocked,
                isDeviceBound = payload.isDeviceBound,
                expiresAtUtcEpochMs = payload.expiresAtUtcEpochMs
            )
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

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
