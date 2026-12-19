package com.example.cloud

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.BreakIterator
import java.util.Locale

data class CloudConfigCode(
    val textPart: String
) {
    val canonical: String get() = textPart.uppercase(Locale.ROOT)
    val display: String get() = textPart
    val codeHash: String get() = sha256Hex(canonical)

    companion object {
        const val TEXT_LENGTH = 20
        private const val TEXT_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val secureRandom = SecureRandom()

        fun generate(random: SecureRandom = secureRandom): CloudConfigCode {
            val value = buildString(TEXT_LENGTH) {
                repeat(TEXT_LENGTH) { append(TEXT_ALPHABET[random.nextInt(TEXT_ALPHABET.length)]) }
            }
            return CloudConfigCode(value)
        }

        /** Accepts a single 20-character alphanumeric share code (spaces/dashes ignored). */
        fun parse(rawInput: String): CloudConfigCode? {
            val normalized = rawInput.uppercase(Locale.ROOT)
                .filterNot { it.isWhitespace() || it == '-' || it == '_' }
            if (normalized.length != TEXT_LENGTH) return null
            if (normalized.any { it !in TEXT_ALPHABET }) return null
            return CloudConfigCode(normalized)
        }

        fun countParts(rawInput: String): Pair<Int, Int> {
            val normalized = rawInput.uppercase(Locale.ROOT)
                .filterNot { it.isWhitespace() || it == '-' || it == '_' }
            return normalized.length.coerceAtMost(TEXT_LENGTH) to 0
        }

        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(StandardCharsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(StandardCharsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
