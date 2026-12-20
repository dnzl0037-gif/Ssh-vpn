package com.example.cloud

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Randomized share code for end-to-end encrypted VPS Cloud Configs:
 *   6 unambiguous uppercase alphanumeric characters + 8 emojis
 *   Example display format: `AB3K9P • 🔥🚀🛡⚡🌐🔑💎🛰`
 *
 * Only the SHA-256 hash of the canonical code is used as the VPS record ID,
 * so the VPS stores an opaque encrypted blob and never sees the decryption key.
 */
data class CloudConfigCode(
    val textPart: String,
    val emojis: List<String>
) {
    /** Canonical representation used for deterministic SHA-256 ID and key derivation. */
    val canonical: String
        get() = "$textPart:${emojis.joinToString("")}"

    /** User-friendly display string shown after export and shared with recipients. */
    val display: String
        get() = "$textPart • ${emojis.joinToString("")}"

    /** Hex-encoded SHA-256 digest used as the opaque VPS record ID. */
    val idHash: String
        get() = sha256Hex(canonical)

    companion object {
        const val TEXT_LENGTH = 6
        const val EMOJI_LENGTH = 8

        // Unambiguous alphanumeric alphabet (excludes 0, O, 1, I, L)
        private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

        // Single-codepoint emojis (no variation selectors or ZWJ sequences) for reliable copy/paste
        val EMOJI_POOL: List<String> = listOf(
            "🔥", "🚀", "🛡", "⚡", "🌐", "🔑", "💎", "🛰",
            "🔒", "🎯", "🌈", "🌙", "⭐", "🌊", "🍀", "🎵",
            "🦋", "🐬", "🦅", "🦊", "🐺", "🦁", "🐉", "🌋",
            "🏰", "🧭", "⚓", "🎭", "🎪", "🎨", "🔮", "🧩",
            "🏆", "🔔", "💡", "🧲", "🧬", "🪐", "🌀", "🌸",
            "🍁", "🌵", "🍄", "🍉", "🍓", "🍋", "🍒", "🍩"
        )

        private val EMOJI_SET: Set<String> = EMOJI_POOL.toSet()
        private val secureRandom = SecureRandom()

        fun generate(random: SecureRandom = secureRandom): CloudConfigCode {
            val text = buildString(TEXT_LENGTH) {
                repeat(TEXT_LENGTH) {
                    append(ALPHABET[random.nextInt(ALPHABET.length)])
                }
            }
            val emojis = List(EMOJI_LENGTH) {
                EMOJI_POOL[random.nextInt(EMOJI_POOL.size)]
            }
            return CloudConfigCode(textPart = text, emojis = emojis)
        }

        /**
         * Parses user-pasted text (tolerating spaces, bullets, hyphens, Variation Selector-16)
         * into a validated 6-char + 8-emoji [CloudConfigCode].
         */
        fun parse(rawInput: String): CloudConfigCode? {
            if (rawInput.isBlank()) return null
            val cleaned = rawInput.replace("\uFE0F", "").replace("\uFE0E", "")
            val textChars = StringBuilder()
            val emojiTokens = mutableListOf<String>()

            var i = 0
            while (i < cleaned.length) {
                val cp = cleaned.codePointAt(i)
                val charCount = Character.charCount(cp)
                val token = String(Character.toChars(cp))
                when {
                    token in EMOJI_SET -> emojiTokens.add(token)
                    cp in 'a'.code..'z'.code -> textChars.append(cp.toChar().uppercaseChar())
                    cp in 'A'.code..'Z'.code || cp in '0'.code..'9'.code -> textChars.append(cp.toChar())
                    else -> {
                        // Ignore separators such as spaces, bullets, colons, dashes, newlines
                    }
                }
                i += charCount
            }

            if (textChars.length != TEXT_LENGTH || emojiTokens.size != EMOJI_LENGTH) return null
            val text = textChars.toString()
            if (text.any { it !in ALPHABET && it !in 'A'..'Z' && it !in '0'..'9' }) return null
            return CloudConfigCode(textPart = text, emojis = emojiTokens)
        }

        /** Counts recognized alphanumeric chars and emojis for live input feedback. */
        fun countParts(rawInput: String): Pair<Int, Int> {
            val cleaned = rawInput.replace("\uFE0F", "").replace("\uFE0E", "")
            var chars = 0
            var emojis = 0
            var i = 0
            while (i < cleaned.length) {
                val cp = cleaned.codePointAt(i)
                val token = String(Character.toChars(cp))
                when {
                    token in EMOJI_SET -> emojis++
                    cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code || cp in '0'.code..'9'.code -> chars++
                }
                i += Character.charCount(cp)
            }
            return chars to emojis
        }

        fun sha256Hex(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
