package com.example.cloud

import com.example.storage.BundlePayload
import com.squareup.moshi.JsonClass

/**
 * Metadata and encrypted payload envelope stored on the user's VPS Cloud Config endpoint
 * and mirrored locally (encrypted via Android Keystore) for "My Cloud Exports".
 */
@JsonClass(generateAdapter = true)
data class CloudConfigRecord(
    val id: String = "",
    val label: String = "",
    val displayCode: String = "",
    val mode: String = "ssh",
    val lockEnabled: Boolean = false,
    val lockedFields: List<String> = emptyList(),
    val isDeviceBound: Boolean = false,
    val passphraseProtected: Boolean = false,
    val expiresAtMs: Long? = null,
    val createdAtMs: Long = 0L,
    val encryptedPayload: String = ""
)

@JsonClass(generateAdapter = true)
internal data class VpsCreateRequest(
    val id: String,
    val label: String,
    val mode: String,
    val lockEnabled: Boolean,
    val lockedFields: List<String>,
    val isDeviceBound: Boolean,
    val passphraseProtected: Boolean,
    val expiresAtMs: Long?,
    val createdAtMs: Long,
    val encryptedPayload: String
)

@JsonClass(generateAdapter = true)
internal data class VpsCreateResponse(
    val id: String? = null,
    val code: String? = null,
    val displayCode: String? = null
)

data class CloudExportResult(
    val id: String,
    val code: CloudConfigCode,
    val displayCode: String,
    val label: String,
    val lockEnabled: Boolean,
    val lockedFields: List<String>,
    val isDeviceBound: Boolean,
    val passphraseProtected: Boolean,
    val expiresAtMs: Long?
)

data class CloudFetchResult(
    val record: CloudConfigRecord,
    val decryptedPayload: BundlePayload
)

class CloudPassphraseRequiredException(val label: String) :
    Exception("\"$label\" requires an extra passphrase to unlock.")

class CloudVpsNotConfiguredException :
    IllegalStateException("Enter your VPS Cloud Config URL first (no Google login required).")
