package com.example.storage

import com.example.config.ProfileValidator
import com.example.config.SshProfileConfig
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@JsonClass(generateAdapter = true)
data class BundlePayload(
    val formatVersion: Int = 1,
    val config: SshProfileConfig,
    val isLocked: Boolean = false,
    val isDeviceBound: Boolean = false,
    val boundInstallIdHash: String? = null,
    val expiresAtUtcEpochMs: Long? = null,
    val lockedFields: List<String> = emptyList()
)

sealed class BundleDecodeException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {
    class Oversized : BundleDecodeException("Bundle exceeds maximum allowed size (64 KB).")
    class BadFormat(detail: String) : BundleDecodeException(detail)
    class UnsupportedVersion(version: Int) : BundleDecodeException("Unsupported bundle version: $version.")
    class AuthenticationFailed : BundleDecodeException("Wrong passphrase or tampered bundle.")
}

/**
 * Versioned portable encrypted export format (.sshvpn):
 * - Header (4 bytes): ASCII "SVPN"
 * - Version (1 byte): 0x01
 * - KDF ID (1 byte): 0x01 = PBKDF2-HMAC-SHA-256 (210,000 iterations)
 * - Iterations (4 bytes big-endian)
 * - Salt length (1 byte) + Salt (32 bytes)
 * - Wrap nonce length (1 byte) + Wrap nonce (12 bytes)
 * - Wrapped DEK length (2 bytes) + Wrapped DEK (32 + 16 tag = 48 bytes)
 * - Data nonce length (1 byte) + Data nonce (12 bytes)
 * - Ciphertext length (4 bytes big-endian, bounded <= MAX_PAYLOAD_BYTES) + Ciphertext + 16-byte GCM tag
 *
 * The entire header prefix serves as GCM AAD for both the wrapped DEK and payload,
 * binding version, algorithm parameters, and lock/expiry metadata cryptographically.
 */
object PortableBundleCrypto {
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'V'.code.toByte(), 'P'.code.toByte(), 'N'.code.toByte())
    private const val FORMAT_VERSION: Byte = 1
    private const val KDF_PBKDF2_SHA256: Byte = 1
    const val DEFAULT_PBKDF2_ITERATIONS = 210_000
    const val MIN_PBKDF2_ITERATIONS = 100_000
    const val MAX_PBKDF2_ITERATIONS = 1_000_000
    private const val SALT_BYTES = 32
    private const val DEK_BYTES = 32
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = 16
    const val MAX_PAYLOAD_BYTES = 64 * 1024
    const val MAX_BUNDLE_BYTES = 96 * 1024

    private val random = SecureRandom()
    private val moshi: Moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val payloadAdapter = moshi.adapter(BundlePayload::class.java)

    fun exportToBytes(
        payload: BundlePayload,
        passphrase: CharArray,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS
    ): ByteArray {
        require(passphrase.size >= 8) { "Passphrase must be at least 8 characters." }
        require(iterations in MIN_PBKDF2_ITERATIONS..MAX_PBKDF2_ITERATIONS) {
            "KDF iteration count out of safe bounds."
        }
        require(!(payload.isDeviceBound && payload.boundInstallIdHash.isNullOrBlank())) {
            "Device-bound export requires a device install hash."
        }

        val jsonBytes = payloadAdapter.toJson(payload).toByteArray(StandardCharsets.UTF_8)
        require(jsonBytes.size <= MAX_PAYLOAD_BYTES) { "Payload exceeds $MAX_PAYLOAD_BYTES bytes." }

        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val dekBytes = ByteArray(DEK_BYTES).also { random.nextBytes(it) }
        val wrapNonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
        val dataNonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
        val kekBytes = deriveKek(passphrase, salt, iterations)

        return try {
            val headerPrefix = ByteBuffer.allocate(4 + 1 + 1 + 4 + 1 + salt.size + 1 + wrapNonce.size)
                .put(MAGIC)
                .put(FORMAT_VERSION)
                .put(KDF_PBKDF2_SHA256)
                .putInt(iterations)
                .put(salt.size.toByte())
                .put(salt)
                .put(wrapNonce.size.toByte())
                .put(wrapNonce)
                .array()

            val wrapCipher = Cipher.getInstance("AES/GCM/NoPadding")
            wrapCipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kekBytes, "AES"), GCMParameterSpec(TAG_BITS, wrapNonce))
            wrapCipher.updateAAD(headerPrefix)
            val wrappedDek = wrapCipher.doFinal(dekBytes)

            val dataCipher = Cipher.getInstance("AES/GCM/NoPadding")
            dataCipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(dekBytes, "AES"), GCMParameterSpec(TAG_BITS, dataNonce))
            dataCipher.updateAAD(headerPrefix)
            val ciphertext = dataCipher.doFinal(jsonBytes)

            val totalSize = headerPrefix.size + 2 + wrappedDek.size + 1 + dataNonce.size + 4 + ciphertext.size
            ByteBuffer.allocate(totalSize)
                .put(headerPrefix)
                .putShort(wrappedDek.size.toShort())
                .put(wrappedDek)
                .put(dataNonce.size.toByte())
                .put(dataNonce)
                .putInt(ciphertext.size)
                .put(ciphertext)
                .array()
        } finally {
            kekBytes.fill(0)
            dekBytes.fill(0)
            jsonBytes.fill(0)
        }
    }

    fun importFromBytes(bundleBytes: ByteArray, passphrase: CharArray): BundlePayload {
        if (bundleBytes.size > MAX_BUNDLE_BYTES) throw BundleDecodeException.Oversized()
        if (bundleBytes.size < 4 + 1 + 1 + 4 + 1 + 1 + 2 + 1 + 4) {
            throw BundleDecodeException.BadFormat("Bundle is truncated.")
        }

        val buffer = ByteBuffer.wrap(bundleBytes)
        val magic = ByteArray(4)
        buffer.get(magic)
        if (!magic.contentEquals(MAGIC)) {
            throw BundleDecodeException.BadFormat("Invalid file header (expected SVPN bundle).")
        }
        val version = buffer.get()
        if (version != FORMAT_VERSION) {
            throw BundleDecodeException.UnsupportedVersion(version.toInt() and 0xFF)
        }
        val kdfId = buffer.get()
        if (kdfId != KDF_PBKDF2_SHA256) {
            throw BundleDecodeException.BadFormat("Unsupported KDF algorithm identifier: $kdfId.")
        }
        val iterations = buffer.int
        if (iterations !in MIN_PBKDF2_ITERATIONS..MAX_PBKDF2_ITERATIONS) {
            throw BundleDecodeException.BadFormat("KDF iteration count out of allowed range.")
        }
        val saltLen = buffer.get().toInt() and 0xFF
        if (saltLen != SALT_BYTES || buffer.remaining() < saltLen) {
            throw BundleDecodeException.BadFormat("Invalid salt length.")
        }
        val salt = ByteArray(saltLen).also { buffer.get(it) }

        val wrapNonceLen = buffer.get().toInt() and 0xFF
        if (wrapNonceLen != NONCE_BYTES || buffer.remaining() < wrapNonceLen) {
            throw BundleDecodeException.BadFormat("Invalid wrap nonce length.")
        }
        val wrapNonce = ByteArray(wrapNonceLen).also { buffer.get(it) }

        val headerEnd = buffer.position()
        val headerPrefix = bundleBytes.copyOfRange(0, headerEnd)

        if (buffer.remaining() < 2) throw BundleDecodeException.BadFormat("Bundle is truncated before wrapped key.")
        val wrappedDekLen = buffer.short.toInt() and 0xFFFF
        if (wrappedDekLen != DEK_BYTES + TAG_BYTES || buffer.remaining() < wrappedDekLen) {
            throw BundleDecodeException.BadFormat("Invalid wrapped data key length.")
        }
        val wrappedDek = ByteArray(wrappedDekLen).also { buffer.get(it) }

        if (buffer.remaining() < 1) throw BundleDecodeException.BadFormat("Bundle is truncated before data nonce.")
        val dataNonceLen = buffer.get().toInt() and 0xFF
        if (dataNonceLen != NONCE_BYTES || buffer.remaining() < dataNonceLen) {
            throw BundleDecodeException.BadFormat("Invalid data nonce length.")
        }
        val dataNonce = ByteArray(dataNonceLen).also { buffer.get(it) }

        if (buffer.remaining() < 4) throw BundleDecodeException.BadFormat("Bundle is truncated before ciphertext.")
        val ciphertextLen = buffer.int
        if (ciphertextLen < TAG_BYTES || ciphertextLen > MAX_PAYLOAD_BYTES + TAG_BYTES || buffer.remaining() != ciphertextLen) {
            throw BundleDecodeException.BadFormat("Invalid or truncated payload length.")
        }
        val ciphertext = ByteArray(ciphertextLen).also { buffer.get(it) }

        val kekBytes = deriveKek(passphrase, salt, iterations)
        var dekBytes: ByteArray? = null
        return try {
            val wrapCipher = Cipher.getInstance("AES/GCM/NoPadding")
            wrapCipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(kekBytes, "AES"), GCMParameterSpec(TAG_BITS, wrapNonce))
            wrapCipher.updateAAD(headerPrefix)
            dekBytes = wrapCipher.doFinal(wrappedDek)

            val dataCipher = Cipher.getInstance("AES/GCM/NoPadding")
            dataCipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(dekBytes, "AES"), GCMParameterSpec(TAG_BITS, dataNonce))
            dataCipher.updateAAD(headerPrefix)
            val jsonBytes = dataCipher.doFinal(ciphertext)

            val decoded = try {
                payloadAdapter.fromJson(String(jsonBytes, StandardCharsets.UTF_8))
            } finally {
                jsonBytes.fill(0)
            } ?: throw BundleDecodeException.BadFormat("Decoded payload is empty.")

            // Re-validate schema before returning
            if (ProfileValidator.validate(decoded.config) is com.example.config.ValidationResult.Invalid) {
                throw BundleDecodeException.BadFormat("Decoded SSH configuration failed schema validation.")
            }
            decoded
        } catch (e: AEADBadTagException) {
            throw BundleDecodeException.AuthenticationFailed()
        } catch (e: BundleDecodeException) {
            throw e
        } catch (e: Exception) {
            throw BundleDecodeException.BadFormat("Unable to decrypt bundle.")
        } finally {
            kekBytes.fill(0)
            dekBytes?.fill(0)
        }
    }

    fun exportToBase64Text(payload: BundlePayload, passphrase: CharArray): String {
        return Base64.getEncoder().encodeToString(exportToBytes(payload, passphrase))
    }

    fun importFromBase64Text(text: String, passphrase: CharArray): BundlePayload {
        val cleaned = text.trim().replace("\\s+".toRegex(), "")
        if (cleaned.length > MAX_BUNDLE_BYTES * 2) throw BundleDecodeException.Oversized()
        val bytes = try {
            Base64.getDecoder().decode(cleaned)
        } catch (e: IllegalArgumentException) {
            throw BundleDecodeException.BadFormat("Invalid Base64 bundle text.")
        }
        return importFromBytes(bytes, passphrase)
    }

    private fun deriveKek(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
