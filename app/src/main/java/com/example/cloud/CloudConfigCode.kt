package com.example.cloud

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.BreakIterator
import java.util.Locale

data class CloudConfigCode(
    val textPart: String,
    val emojis: List<String>
) {
    /** Canonical compact string used for deterministic SHA-256 hashing & encryption KDF. */
    val canonical: String
        get() = textPart.uppercase(Locale.ROOT) + emojis.joinToString("")

    /** Human-readable display & clipboard format (6 chars + separator + 8 emojis). */
    val display: String
        get() = "$textPart • ${emojis.joinToString("")}"

    /** Unguessable 64-char lowercase hex Firestore document ID derived from the canonical code. */
    val codeHash: String
        get() = sha256Hex(canonical)

    companion object {
        const val TEXT_LENGTH = 6
        const val EMOJI_COUNT = 8

        // 32 unambiguous uppercase letters/digits (no 0/O/1/I)
        private const val TEXT_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        // 64 single-codepoint emojis (no ZWJ/skin-tone modifiers) for consistent cross-device copy/paste
        val EMOJI_PALETTE: List<String> = listOf(
            "🔥", "🚀", "🛡", "⚡", "🌐", "🔑", "💎", "🛰",
            "🌙", "⭐", "☀", "❄", "🌊", "🌪", "🔒", "🔓",
            "🎯", "🧩", "🎲", "🎮", "🎸", "🎧", "📡", "🧭",
            "🦊", "🐺", "🦁", "🐯", "🦅", "🦉", "🐉", "🦈",
            "🍀", "🌵", "🌴", "🌸", "🍁", "🍄", "🍎", "🍋",
            "🍊", "🍇", "🍉", "🍓", "🍒", "🥝", "🥑", "🌶",
            "🔔", "📦", "📌", "📎", "🔧", "🔨", "⚙", "🧲",
            "💡", "🔋", "📷", "🎬", "🎨", "🏆", "👑", "🎁"
        )

        private val secureRandom = SecureRandom()

        fun generate(random: SecureRandom = secureRandom): CloudConfigCode {
            val text = buildString(TEXT_LENGTH) {
                repeat(TEXT_LENGTH) {
                    append(TEXT_ALPHABET[random.nextInt(TEXT_ALPHABET.length)])
                }
            }
            val emojis = List(EMOJI_COUNT) {
                EMOJI_PALETTE[random.nextInt(EMOJI_PALETTE.size)]
            }
            return CloudConfigCode(textPart = text, emojis = emojis)
        }

        /**
         * Parses user input (with optional spaces, dashes, bullets, or newlines) into a
         * validated 6-char + 8-emoji [CloudConfigCode].
         */
        fun parse(rawInput: String): CloudConfigCode? {
            val stripped = rawInput
                .trim()
                .replace(Regex("[\\s\\-•·|,:;./_]+"), "")
            if (stripped.isEmpty()) return null

            val tokens = splitGraphemes(stripped).mapNotNull { token ->
                // Strip Unicode variation selector-16 (U+FE0F) so emoji comparisons stay canonical
                token.replace("\uFE0F", "").takeIf { it.isNotEmpty() }
            }
            if (tokens.size < TEXT_LENGTH + EMOJI_COUNT) return null

            val textChars = StringBuilder()
            val emojiTokens = mutableListOf<String>()

            for (tok in tokens) {
                val isAsciiAlnum = tok.length == 1 && (tok[0] in 'A'..'Z' || tok[0] in 'a'..'z' || tok[0] in '0'..'9')
                if (isAsciiAlnum && textChars.length < TEXT_LENGTH) {
                    textChars.append(tok.uppercase(Locale.ROOT))
                } else if (!isAsciiAlnum) {
                    emojiTokens.add(tok)
                } else {
                    // Extra alphanumeric character beyond the 6 allowed
                    return null
                }
            }

            if (textChars.length != TEXT_LENGTH || emojiTokens.size != EMOJI_COUNT) return null
            if (!emojiTokens.all { it in EMOJI_PALETTE || isLikelyEmoji(it) }) return null

            return CloudConfigCode(textPart = textChars.toString(), emojis = emojiTokens)
        }

        /** Returns live (textCount, emojiCount) counts so the UI can show progress indicators. */
        fun countParts(rawInput: String): Pair<Int, Int> {
            val stripped = rawInput.trim().replace(Regex("[\\s\\-•·|,:;./_]+"), "")
            if (stripped.isEmpty()) return 0 to 0
            val tokens = splitGraphemes(stripped).mapNotNull {
                it.replace("\uFE0F", "").takeIf(String::isNotEmpty)
            }
            var chars = 0
            var emojis = 0
            for (tok in tokens) {
                val isAsciiAlnum = tok.length == 1 && (tok[0] in 'A'..'Z' || tok[0] in 'a'..'z' || tok[0] in '0'..'9')
                if (isAsciiAlnum) chars++ else emojis++
            }
            return chars to emojis
        }

        private fun splitGraphemes(text: String): List<String> {
            val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
            iterator.setText(text)
            val result = mutableListOf<String>()
            var start = iterator.first()
            var end = iterator.next()
            while (end != BreakIterator.DONE) {
                result.add(text.substring(start, end))
                start = end
                end = iterator.next()
            }
            return result
        }

        private fun isLikelyEmoji(token: String): Boolean {
            val cp = token.codePointAt(0)
            return cp >= 0x2300
        }

        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(StandardCharsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
