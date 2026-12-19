package com.example.cloud

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CloudConfigRecord(
    @DocumentId val id: String = "",
    val ownerUid: String = "",
    val label: String = "",
    val mode: String = "ssh",
    val displayCode: String = "",
    val encryptedPayload: String = "",
    val lockEnabled: Boolean = false,
    val lockedFields: List<String> = emptyList(),
    val passphraseProtected: Boolean = false,
    val expiresAtMs: Long? = null,
    val schemaVersion: Int = 1,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        val exp = expiresAtMs ?: return false
        return nowMs >= exp
    }
}
