package com.example.storage

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore-backed AES-256-GCM envelope encryption for local profiles.
 * Format: [1 byte version=1][1 byte ivLen=12][12 bytes IV][ciphertext + 16-byte GCM tag]
 * Key never leaves the Android Keystore hardware/TEE boundary.
 */
class KeystoreCrypto(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) {
    private val random = SecureRandom()

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    fun encrypt(plaintext: ByteArray, associatedData: ByteArray? = null): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        if (associatedData != null) {
            cipher.updateAAD(associatedData)
        }
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)

        val buffer = ByteBuffer.allocate(2 + iv.size + ciphertext.size)
        buffer.put(ENVELOPE_VERSION)
        buffer.put(iv.size.toByte())
        buffer.put(iv)
        buffer.put(ciphertext)
        return Base64.getEncoder().encodeToString(buffer.array())
    }

    fun decrypt(encodedEnvelope: String, associatedData: ByteArray? = null): ByteArray {
        val raw = Base64.getDecoder().decode(encodedEnvelope)
        if (raw.size < 2 + GCM_IV_LENGTH + GCM_TAG_BYTES) {
            throw SecurityException("Encrypted profile envelope is truncated or malformed.")
        }
        val buffer = ByteBuffer.wrap(raw)
        val version = buffer.get()
        if (version != ENVELOPE_VERSION) {
            throw SecurityException("Unsupported local encryption envelope version: $version")
        }
        val ivLen = buffer.get().toInt() and 0xFF
        if (ivLen != GCM_IV_LENGTH || buffer.remaining() < ivLen + GCM_TAG_BYTES) {
            throw SecurityException("Invalid nonce length in encrypted envelope.")
        }
        val iv = ByteArray(ivLen)
        buffer.get(iv)
        val ciphertext = ByteArray(buffer.remaining())
        buffer.get(ciphertext)

        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            if (associatedData != null) {
                cipher.updateAAD(associatedData)
            }
            cipher.doFinal(ciphertext)
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw SecurityException("Device encryption key was invalidated. Re-import profile.", e)
        }
    }

    /**
     * Generates a random per-install identifier stored under Keystore encryption
     * (never uses the Keystore key material itself as an identifier).
     */
    fun generateRandomInstallId(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return UUID.nameUUIDFromBytes(bytes).toString()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "ssh_vpn_profile_master_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val ENVELOPE_VERSION: Byte = 1
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = 16
    }
}
