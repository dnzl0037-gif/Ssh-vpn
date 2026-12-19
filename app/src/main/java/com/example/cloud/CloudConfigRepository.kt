package com.example.cloud

import android.content.Context
import com.example.R
import com.example.config.ConfigLockField
import com.example.config.SshProfileConfig
import com.example.storage.BundlePayload
import com.example.storage.PortableBundleCrypto
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

data class CloudExportResult(
    val code: CloudConfigCode,
    val label: String,
    val lockEnabled: Boolean,
    val lockedFields: List<String>,
    val passphraseProtected: Boolean,
    val expiresAtMs: Long?,
    val isDeviceBound: Boolean = false
)

data class CloudFetchResult(
    val record: CloudConfigRecord,
    val decryptedPayload: BundlePayload
)

class CloudPassphraseRequiredException(val label: String) :
    Exception("This cloud config requires a passphrase to decrypt.")

class CloudConfigRepository(private val db: FirebaseFirestore) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth
    private val collection = db.collection(COLLECTION_NAME)

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Please sign in with Google to use Cloud Configs.")
    }

    /** Real-time stream of only the signed-in creator's exported cloud configs. */
    fun observeMyExports(): Flow<List<CloudConfigRecord>> = flow {
        val uid = requireUserId()
        val path = COLLECTION_NAME
        emitAll(
            collection
                .whereEqualTo("ownerUid", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudConfigRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    /**
     * Encrypts [config] end-to-end with a freshly generated 6-char + 8-emoji code
     * (plus optional user passphrase) and uploads only the ciphertext & non-sensitive
     * metadata to Firestore under `/cloud_configs/{sha256(canonicalCode)}`.
     */
    suspend fun exportToCloud(
        config: SshProfileConfig,
        label: String,
        lockEnabled: Boolean,
        lockedFields: List<String>,
        extraPassphrase: CharArray?,
        expiresAtUtcEpochMs: Long?,
        isDeviceBound: Boolean = false,
        boundInstallIdHash: String? = null
    ): Result<CloudExportResult> = withContext(Dispatchers.IO) {
        var docPath = COLLECTION_NAME
        try {
            val uid = requireUserId()
            val cleanFields = if (lockEnabled) ConfigLockField.sanitize(lockedFields) else emptyList()
            if (lockEnabled && cleanFields.isEmpty()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Select at least one feature to lock, or switch to Unlocked export.")
                )
            }
            val safeLabel = label.trim().ifBlank { config.remarks.ifBlank { "Shared Config" } }.take(80)
            val hasPass = extraPassphrase != null && extraPassphrase.isNotEmpty()
            if (hasPass && extraPassphrase.size < 4) {
                return@withContext Result.failure(
                    IllegalArgumentException("Optional passphrase must be at least 4 characters.")
                )
            }

            val code = CloudConfigCode.generate()
            val docId = code.codeHash
            val docRef = collection.document(docId)
            docPath = docRef.path

            if (isDeviceBound && boundInstallIdHash.isNullOrBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Enter a valid Hardware ID to lock this config to a specific device.")
                )
            }

            val exportConfig = config.copy(lockedFields = cleanFields)
            val payload = BundlePayload(
                formatVersion = 2,
                config = exportConfig,
                isLocked = lockEnabled && cleanFields.isNotEmpty(),
                isDeviceBound = isDeviceBound,
                boundInstallIdHash = if (isDeviceBound) boundInstallIdHash else null,
                expiresAtUtcEpochMs = expiresAtUtcEpochMs,
                lockedFields = cleanFields
            )

            val secretChars = buildEncryptionSecret(code, extraPassphrase)
            val encryptedBase64 = try {
                PortableBundleCrypto.exportToBase64Text(payload, secretChars)
            } finally {
                secretChars.fill('\u0000')
            }

            val docData = mutableMapOf<String, Any?>(
                "ownerUid" to uid,
                "label" to safeLabel,
                "mode" to config.connectionMode.take(32),
                "displayCode" to code.display.take(80),
                "encryptedPayload" to encryptedBase64,
                "lockEnabled" to (lockEnabled && cleanFields.isNotEmpty()),
                "lockedFields" to cleanFields,
                "passphraseProtected" to hasPass,
                "expiresAtMs" to expiresAtUtcEpochMs?.takeIf { it > 0L },
                "schemaVersion" to 1,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            docRef.set(docData).await()
            Result.success(
                CloudExportResult(
                    code = code,
                    label = safeLabel,
                    lockEnabled = lockEnabled && cleanFields.isNotEmpty(),
                    lockedFields = cleanFields,
                    passphraseProtected = hasPass,
                    expiresAtMs = expiresAtUtcEpochMs,
                    isDeviceBound = isDeviceBound
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Fetches a cloud config by its exact 6-char + 8-emoji share code and decrypts it locally.
     */
    suspend fun fetchAndDecryptByCode(
        rawCodeInput: String,
        extraPassphrase: CharArray?
    ): Result<CloudFetchResult> = withContext(Dispatchers.IO) {
        var docPath = COLLECTION_NAME
        try {
            requireUserId()
            val code = CloudConfigCode.parse(rawCodeInput)
                ?: return@withContext Result.failure(
                    IllegalArgumentException("Enter a valid Cloud Config code: 6 letters/digits and 8 emojis.")
                )
            val docRef = collection.document(code.codeHash)
            docPath = docRef.path
            val snapshot = docRef.get().await()
            if (!snapshot.exists()) {
                return@withContext Result.failure(
                    NoSuchElementException("No cloud config found for that code. Check characters and emojis.")
                )
            }
            val record = snapshot.toObject(
                CloudConfigRecord::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: return@withContext Result.failure(
                IllegalStateException("Cloud config record could not be parsed.")
            )
            if (record.isExpired()) {
                return@withContext Result.failure(
                    IllegalStateException("This cloud config has expired and can no longer be imported.")
                )
            }
            if (record.passphraseProtected && (extraPassphrase == null || extraPassphrase.isEmpty())) {
                return@withContext Result.failure(CloudPassphraseRequiredException(record.label))
            }

            val secretChars = buildEncryptionSecret(code, extraPassphrase)
            val decrypted = try {
                PortableBundleCrypto.importFromBase64Text(record.encryptedPayload, secretChars)
            } finally {
                secretChars.fill('\u0000')
            }

            // Reconcile lock metadata from both outer record and authenticated inner payload
            val combinedFields = ConfigLockField.sanitize(decrypted.lockedFields + record.lockedFields)
            val effectiveLocked = decrypted.isLocked || record.lockEnabled || combinedFields.isNotEmpty()
            val normalizedPayload = decrypted.copy(
                isLocked = effectiveLocked,
                lockedFields = combinedFields,
                config = decrypted.config.copy(lockedFields = combinedFields)
            )
            Result.success(CloudFetchResult(record = record, decryptedPayload = normalizedPayload))
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudPassphraseRequiredException) {
            Result.failure(e)
        } catch (e: Exception) {
            if (e !is IllegalArgumentException && e !is NoSuchElementException) {
                handleFirestoreError(e, OperationType.GET, docPath)
            }
            Result.failure(e)
        }
    }

    suspend fun deleteExport(codeHash: String): Result<Unit> = withContext(Dispatchers.IO) {
        var docPath = "$COLLECTION_NAME/$codeHash"
        try {
            requireUserId()
            require(codeHash.length == 64) { "Invalid cloud config identifier." }
            val docRef = collection.document(codeHash)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    private fun buildEncryptionSecret(code: CloudConfigCode, extraPassphrase: CharArray?): CharArray {
        val base = code.canonical
        return if (extraPassphrase != null && extraPassphrase.isNotEmpty()) {
            val prefix = "$base::".toCharArray()
            CharArray(prefix.size + extraPassphrase.size).also { out ->
                prefix.copyInto(out, 0)
                extraPassphrase.copyInto(out, prefix.size)
                prefix.fill('\u0000')
            }
        } else {
            base.toCharArray()
        }
    }

    companion object {
        const val COLLECTION_NAME = "cloud_configs"
    }
}
