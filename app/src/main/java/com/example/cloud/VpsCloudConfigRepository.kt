package com.example.cloud

import com.example.config.ConfigLockField
import com.example.config.SshProfileConfig
import com.example.storage.BundleDecodeException
import com.example.storage.BundlePayload
import com.example.storage.KeystoreCrypto
import com.example.storage.PortableBundleCrypto
import com.example.storage.SettingsDataStore
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Account-free, end-to-end encrypted Cloud Config repository backed by the user's own VPS.
 *
 * No Google Sign-In or Firebase Auth is used.
 * The client encrypts the profile payload locally with AES-256-GCM (PBKDF2-HMAC-SHA-256)
 * using a randomized 6-char + 8-emoji code (plus optional extra passphrase), then sends
 * only the opaque ciphertext and non-sensitive metadata to the user's VPS HTTPS endpoint.
 *
 * Expected VPS REST API (baseUrl stripped of trailing slash):
 *   - POST   {baseUrl}          JSON [VpsCreateRequest]  -> 2xx (optional JSON { code / displayCode })
 *   - GET    {baseUrl}/{idHash} -> 200 JSON [CloudConfigRecord]
 *   - DELETE {baseUrl}/{idHash} -> 2xx
 */
class VpsCloudConfigRepository(
    private val settingsStore: SettingsDataStore,
    private val keystoreCrypto: KeystoreCrypto,
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val createReqAdapter = moshi.adapter(VpsCreateRequest::class.java)
    private val createRespAdapter = moshi.adapter(VpsCreateResponse::class.java)
    private val recordAdapter = moshi.adapter(CloudConfigRecord::class.java)
    private val recordListAdapter = moshi.adapter<List<CloudConfigRecord>>(
        Types.newParameterizedType(List::class.java, CloudConfigRecord::class.java)
    )
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val _exports = MutableStateFlow<List<CloudConfigRecord>>(emptyList())
    val exportsFlow: Flow<List<CloudConfigRecord>> = _exports.asStateFlow()

    suspend fun loadLocalExports() = withContext(Dispatchers.IO) {
        val raw = settingsStore.readEncryptedCloudExports(keystoreCrypto) ?: return@withContext
        val parsed = runCatching { recordListAdapter.fromJson(raw) }.getOrNull().orEmpty()
        _exports.value = parsed.sortedByDescending { it.createdAtMs }
    }

    suspend fun exportToVps(
        config: SshProfileConfig,
        label: String,
        lockEnabled: Boolean,
        lockedFields: List<String>,
        extraPassphrase: CharArray?,
        expiresAtUtcEpochMs: Long?,
        isDeviceBound: Boolean,
        boundInstallIdHash: String?
    ): Result<CloudExportResult> = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(settingsStore.current().cloudVpsBaseUrl)
            ?: return@withContext Result.failure(CloudVpsNotConfiguredException())
        val apiToken = settingsStore.readEncryptedCloudVpsToken(keystoreCrypto)

        val cleanFields = if (lockEnabled) ConfigLockField.sanitize(lockedFields) else emptyList()
        if (lockEnabled && cleanFields.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("Select at least one feature to lock, or export as unlocked.")
            )
        }
        val cleanLabel = label.trim().ifBlank { config.remarks.ifBlank { config.host } }.take(80)
        val hasExtraPassphrase = extraPassphrase != null && extraPassphrase.isNotEmpty()
        if (hasExtraPassphrase && extraPassphrase!!.size < 4) {
            return@withContext Result.failure(
                IllegalArgumentException("Extra passphrase must be at least 4 characters.")
            )
        }

        val code = CloudConfigCode.generate()
        val payload = BundlePayload(
            formatVersion = 2,
            config = config.copy(lockedFields = cleanFields),
            isLocked = lockEnabled && cleanFields.isNotEmpty(),
            isDeviceBound = isDeviceBound,
            boundInstallIdHash = boundInstallIdHash,
            expiresAtUtcEpochMs = expiresAtUtcEpochMs,
            lockedFields = cleanFields
        )

        val secret = buildEncryptionSecret(code, extraPassphrase)
        val encryptedPayload = try {
            PortableBundleCrypto.exportToBase64Text(payload, secret)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        } finally {
            secret.fill('\u0000')
        }

        val now = System.currentTimeMillis()
        val reqBodyObj = VpsCreateRequest(
            id = code.idHash,
            label = cleanLabel,
            mode = config.connectionMode,
            lockEnabled = lockEnabled && cleanFields.isNotEmpty(),
            lockedFields = cleanFields,
            isDeviceBound = isDeviceBound,
            passphraseProtected = hasExtraPassphrase,
            expiresAtMs = expiresAtUtcEpochMs,
            createdAtMs = now,
            encryptedPayload = encryptedPayload
        )

        val reqBuilder = Request.Builder()
            .url(baseUrl)
            .post(createReqAdapter.toJson(reqBodyObj).toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
        if (!apiToken.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer $apiToken")
        }

        val responseCodeDisplay = try {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val bodyText = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val hint = when (resp.code) {
                        401, 403 -> "Check your VPS API token in Settings."
                        404, 405 -> "Verify your VPS endpoint accepts POST at this URL."
                        else -> "Server returned HTTP ${resp.code}."
                    }
                    return@withContext Result.failure(IOException("VPS upload failed (HTTP ${resp.code}). $hint"))
                }
                val parsedResp = runCatching {
                    if (bodyText.isNotBlank()) createRespAdapter.fromJson(bodyText) else null
                }.getOrNull()
                parsedResp?.displayCode?.takeIf { it.isNotBlank() }
                    ?: parsedResp?.code?.takeIf { it.isNotBlank() }
                    ?: code.display
            }
        } catch (e: Exception) {
            return@withContext Result.failure(
                IOException("Could not reach VPS Cloud Config server: ${e.message ?: e::class.java.simpleName}", e)
            )
        }

        val localRecord = CloudConfigRecord(
            id = code.idHash,
            label = cleanLabel,
            displayCode = responseCodeDisplay,
            mode = reqBodyObj.mode,
            lockEnabled = reqBodyObj.lockEnabled,
            lockedFields = cleanFields,
            isDeviceBound = isDeviceBound,
            passphraseProtected = hasExtraPassphrase,
            expiresAtMs = expiresAtUtcEpochMs,
            createdAtMs = now,
            encryptedPayload = "" // Never persist ciphertext redundantly in local index
        )
        saveLocalExports(listOf(localRecord) + _exports.value.filterNot { it.id == localRecord.id })

        Result.success(
            CloudExportResult(
                id = code.idHash,
                code = code,
                displayCode = responseCodeDisplay,
                label = cleanLabel,
                lockEnabled = reqBodyObj.lockEnabled,
                lockedFields = cleanFields,
                isDeviceBound = isDeviceBound,
                passphraseProtected = hasExtraPassphrase,
                expiresAtMs = expiresAtUtcEpochMs
            )
        )
    }

    suspend fun fetchAndDecryptByCode(
        rawCodeInput: String,
        extraPassphrase: CharArray?
    ): Result<CloudFetchResult> = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(settingsStore.current().cloudVpsBaseUrl)
            ?: return@withContext Result.failure(CloudVpsNotConfiguredException())
        val apiToken = settingsStore.readEncryptedCloudVpsToken(keystoreCrypto)

        val code = CloudConfigCode.parse(rawCodeInput)
            ?: return@withContext Result.failure(
                IllegalArgumentException("Invalid Cloud Config code. Enter the 6-character + 8-emoji code.")
            )

        val reqBuilder = Request.Builder()
            .url("$baseUrl/${code.idHash}")
            .get()
            .header("Accept", "application/json")
        if (!apiToken.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer $apiToken")
        }

        val record = try {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val bodyText = resp.body?.string().orEmpty()
                if (resp.code == 404) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Cloud Config not found or has been revoked on the VPS.")
                    )
                }
                if (!resp.isSuccessful) {
                    val hint = if (resp.code == 401 || resp.code == 403) " Check your VPS API token." else ""
                    return@withContext Result.failure(IOException("VPS fetch failed (HTTP ${resp.code}).$hint"))
                }
                recordAdapter.fromJson(bodyText)
                    ?: return@withContext Result.failure(IOException("VPS returned an invalid Cloud Config response."))
            }
        } catch (e: Exception) {
            return@withContext Result.failure(
                IOException("Could not reach VPS Cloud Config server: ${e.message ?: e::class.java.simpleName}", e)
            )
        }

        if (record.encryptedPayload.isBlank()) {
            return@withContext Result.failure(IOException("VPS record did not include an encrypted payload."))
        }

        val exp = record.expiresAtMs
        if (exp != null && System.currentTimeMillis() >= exp) {
            return@withContext Result.failure(IllegalStateException("This Cloud Config has expired."))
        }

        if (record.passphraseProtected && (extraPassphrase == null || extraPassphrase.isEmpty())) {
            return@withContext Result.failure(
                CloudPassphraseRequiredException(record.label.ifBlank { "Cloud Config" })
            )
        }

        val secret = buildEncryptionSecret(code, extraPassphrase)
        val decrypted = try {
            PortableBundleCrypto.importFromBase64Text(record.encryptedPayload, secret)
        } catch (_: BundleDecodeException.AuthenticationFailed) {
            val msg = if (record.passphraseProtected) {
                "Wrong passphrase or tampered Cloud Config."
            } else {
                "Cloud Config failed integrity verification."
            }
            return@withContext Result.failure(IllegalArgumentException(msg))
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        } finally {
            secret.fill('\u0000')
        }

        Result.success(CloudFetchResult(record = record, decryptedPayload = decrypted))
    }

    suspend fun deleteExport(codeHash: String): Result<Unit> = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(settingsStore.current().cloudVpsBaseUrl)
        val apiToken = settingsStore.readEncryptedCloudVpsToken(keystoreCrypto)

        var remoteError: Throwable? = null
        if (baseUrl != null) {
            val reqBuilder = Request.Builder()
                .url("$baseUrl/$codeHash")
                .delete()
            if (!apiToken.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer $apiToken")
            }
            runCatching {
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 404) {
                        remoteError = IOException("VPS delete returned HTTP ${resp.code}.")
                    }
                }
            }.onFailure { err -> remoteError = err }
        }

        if (remoteError != null) {
            return@withContext Result.failure(remoteError!!)
        }

        saveLocalExports(_exports.value.filterNot { it.id == codeHash })
        Result.success(Unit)
    }

    private suspend fun saveLocalExports(list: List<CloudConfigRecord>) {
        val trimmed = list.take(100)
        _exports.value = trimmed
        val json = recordListAdapter.toJson(trimmed)
        settingsStore.writeEncryptedCloudExports(keystoreCrypto, json)
    }

    private fun buildEncryptionSecret(code: CloudConfigCode, extraPassphrase: CharArray?): CharArray {
        val prefix = "SVPN-CLOUD-V1:${code.canonical}:"
        val extraLen = extraPassphrase?.size ?: 0
        val out = CharArray(prefix.length + extraLen)
        prefix.toCharArray(out, 0)
        if (extraPassphrase != null && extraLen > 0) {
            System.arraycopy(extraPassphrase, 0, out, prefix.length, extraLen)
        }
        return out
    }

    companion object {
        fun normalizeBaseUrl(raw: String?): String? {
            val trimmed = raw?.trim()?.trimEnd('/') ?: return null
            if (trimmed.isEmpty()) return null
            return if (trimmed.startsWith("https://", ignoreCase = true)) trimmed else null
        }

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
