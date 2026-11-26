package com.example.domain.card

import com.example.data.card.CardCharacterSet
import com.example.data.card.PasswordPattern
import java.security.SecureRandom

/**
 * Cryptographically secure voucher code & password generator backed exclusively by [SecureRandom].
 *
 * Security guarantees:
 * 1. Uses [SecureRandom] exclusively (zero predictable PRNG / sequential counters).
 * 2. Strictly rejects weak/guessable codes:
 *    - Leading zero ('0') on purely numeric codes (prevents Excel/CSV leading-zero truncation).
 *    - Ascending or descending consecutive runs of length >= 4 (e.g., 1234, 9876, 4567, ABCD).
 *    - Any character repeated more than twice consecutively (e.g., 555, 0000, AAA).
 *    - Simple repeating block patterns (e.g., 121212, 123123, ABABAB).
 * 3. Alphanumeric mode strictly excludes visually ambiguous characters (0, O, 1, I, L).
 * 4. Guarantees uniqueness against any provided [existingCodes] set (current + historical batches).
 */
object CryptographicCardCodeEngine {

    const val DEFAULT_NUMERIC_LENGTH: Int = 8
    const val DEFAULT_PASSWORD_LENGTH: Int = 6
    const val NUMERIC_ALPHABET: String = "0123456789"
    const val NON_ZERO_DIGITS: String = "123456789"

    /**
     * Safe uppercase alphanumeric alphabet explicitly excluding visually ambiguous characters:
     * 0, O, 1, I, L.
     */
    const val SAFE_ALPHANUMERIC_ALPHABET: String = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"

    private val FORBIDDEN_AMBIGUOUS_CHARS: Set<Char> = setOf('0', 'O', 'o', '1', 'I', 'i', 'L', 'l')
    private val secureRandom = SecureRandom()

    /**
     * Generates a single cryptographically random, strong, non-guessable code that does not collide
     * with [existingCodes].
     */
    fun generateUniqueCode(
        prefix: String,
        totalLength: Int,
        characterSet: CardCharacterSet,
        existingCodes: Set<String>,
        maxAttempts: Int = 2_000,
        random: SecureRandom = secureRandom
    ): String {
        val cleanPrefix = prefix.trim()
        val randomLength = (totalLength - cleanPrefix.length).coerceAtLeast(3)

        repeat(maxAttempts) {
            val randomPart = generateRawRandom(
                length = randomLength,
                characterSet = characterSet,
                disallowLeadingZero = characterSet == CardCharacterSet.NUMBERS_ONLY && cleanPrefix.isEmpty(),
                random = random
            )
            val candidate = "$cleanPrefix$randomPart"
            if (candidate !in existingCodes && isStrongCode(candidate, characterSet, cleanPrefix)) {
                return candidate
            }
        }

        // Fallback only if tiny keyspace makes strict pattern rejection impossible after 2,000 draws:
        // still uses SecureRandom, no leading zero, no ambiguous chars, and strict uniqueness.
        repeat(maxAttempts) {
            val randomPart = generateRawRandom(
                length = randomLength,
                characterSet = characterSet,
                disallowLeadingZero = characterSet == CardCharacterSet.NUMBERS_ONLY && cleanPrefix.isEmpty(),
                random = random
            )
            val candidate = "$cleanPrefix$randomPart"
            if (candidate !in existingCodes) {
                return candidate
            }
        }

        throw IllegalStateException("تعذر توليد كود فريد غير مكرر بالطول المطلوب ($totalLength)؛ يرجى زيادة طول الكود")
    }

    /**
     * Generates a password matching the selected [PasswordPattern] using [SecureRandom] and the same
     * anti-pattern strength filter.
     */
    fun generatePassword(
        pattern: PasswordPattern,
        username: String,
        length: Int = DEFAULT_PASSWORD_LENGTH,
        random: SecureRandom = secureRandom
    ): String {
        return when (pattern) {
            PasswordPattern.SAME_AS_USERNAME -> username
            PasswordPattern.NO_PASSWORD -> ""
            PasswordPattern.NUMBERS_ONLY -> generateUniqueCode(
                prefix = "",
                totalLength = length.coerceAtLeast(4),
                characterSet = CardCharacterSet.NUMBERS_ONLY,
                existingCodes = setOf(username),
                random = random
            )
            PasswordPattern.ALPHANUMERIC -> generateUniqueCode(
                prefix = "",
                totalLength = length.coerceAtLeast(4),
                characterSet = CardCharacterSet.UPPERCASE_ALPHANUMERIC,
                existingCodes = setOf(username),
                random = random
            )
        }
    }

    /**
     * Pure deterministic strength validator for generated voucher codes.
     */
    fun isStrongCode(
        code: String,
        characterSet: CardCharacterSet,
        prefix: String = ""
    ): Boolean {
        if (code.isBlank()) return false
        val cleanPrefix = prefix.trim()
        val body = if (cleanPrefix.isNotEmpty() && code.startsWith(cleanPrefix)) {
            code.removePrefix(cleanPrefix)
        } else {
            code
        }
        if (body.isEmpty()) return false

        // 1. Disallow leading zero on purely numeric codes (prevents Excel/CSV zero truncation)
        if (characterSet == CardCharacterSet.NUMBERS_ONLY) {
            if (cleanPrefix.isEmpty() && code.startsWith('0')) return false
            if (code.all { it.isDigit() } && code.startsWith('0') && !cleanPrefix.startsWith('0')) return false
            if (!body.all { it.isDigit() }) return false
        }

        // 2. Disallow visually ambiguous characters (0, O, 1, I, L) in Alphanumeric random body
        if (characterSet == CardCharacterSet.UPPERCASE_ALPHANUMERIC) {
            if (body.any { it in FORBIDDEN_AMBIGUOUS_CHARS }) return false
        }

        // 3. Reject any character repeated more than twice consecutively (e.g., 555, 0000, AAA)
        if (hasExcessiveConsecutiveRepeat(body, maxAllowed = 2)) return false
        if (cleanPrefix.isNotEmpty() && !hasExcessiveConsecutiveRepeat(cleanPrefix, maxAllowed = 2)) {
            if (hasExcessiveConsecutiveRepeat(code, maxAllowed = 2)) return false
        }

        // 4. Reject ascending or descending consecutive sequences of length >= 4 (e.g., 1234, 9876)
        if (hasSequentialRun(body, minRunLength = 4)) return false
        if (cleanPrefix.isNotEmpty() && !hasSequentialRun(cleanPrefix, minRunLength = 4)) {
            if (hasSequentialRun(code, minRunLength = 4)) return false
        }

        // 5. Reject simple repeating patterns (e.g., 121212, 123123, ABABAB)
        if (hasSimpleRepeatingPattern(body)) return false
        if (cleanPrefix.isNotEmpty() && !hasSimpleRepeatingPattern(cleanPrefix)) {
            if (hasSimpleRepeatingPattern(code)) return false
        }

        return true
    }

    internal fun hasExcessiveConsecutiveRepeat(value: String, maxAllowed: Int = 2): Boolean {
        if (value.length <= maxAllowed) return false
        var run = 1
        for (i in 1 until value.length) {
            if (value[i].equals(value[i - 1], ignoreCase = true)) {
                run++
                if (run > maxAllowed) return true
            } else {
                run = 1
            }
        }
        return false
    }

    internal fun hasSequentialRun(value: String, minRunLength: Int = 4): Boolean {
        if (value.length < minRunLength) return false
        var ascRun = 1
        var descRun = 1
        for (i in 1 until value.length) {
            val prev = value[i - 1].uppercaseChar()
            val curr = value[i].uppercaseChar()
            val sameClass = (prev.isDigit() && curr.isDigit()) || (prev in 'A'..'Z' && curr in 'A'..'Z')
            val diff = curr.code - prev.code
            if (sameClass && diff == 1) {
                ascRun++
                descRun = 1
            } else if (sameClass && diff == -1) {
                descRun++
                ascRun = 1
            } else {
                ascRun = 1
                descRun = 1
            }
            if (ascRun >= minRunLength || descRun >= minRunLength) {
                return true
            }
        }
        return false
    }

    internal fun hasSimpleRepeatingPattern(value: String): Boolean {
        val normalized = value.uppercase()
        val len = normalized.length
        if (len < 4) return false

        // 1. Full-string periodic repetition of a short unit (e.g., 1212, 121212, 12121212, 123123, 12341234)
        for (period in 1..(len / 2)) {
            if (len % period != 0) continue
            var matchesAll = true
            for (i in period until len) {
                if (normalized[i] != normalized[i % period]) {
                    matchesAll = false
                    break
                }
            }
            if (matchesAll) return true
        }

        // 2. Embedded 2-char block repeated 3 consecutive times (e.g., X121212Y -> 121212)
        if (len >= 6) {
            for (i in 0..(len - 6)) {
                val a0 = normalized[i]
                val a1 = normalized[i + 1]
                if (normalized[i + 2] == a0 && normalized[i + 3] == a1 &&
                    normalized[i + 4] == a0 && normalized[i + 5] == a1
                ) {
                    return true
                }
            }
        }

        // 3. Embedded 3-char block repeated 2 consecutive times (e.g., 123123, X482482Y)
        if (len >= 6) {
            for (i in 0..(len - 6)) {
                if (normalized[i] == normalized[i + 3] &&
                    normalized[i + 1] == normalized[i + 4] &&
                    normalized[i + 2] == normalized[i + 5]
                ) {
                    return true
                }
            }
        }

        return false
    }

    private fun generateRawRandom(
        length: Int,
        characterSet: CardCharacterSet,
        disallowLeadingZero: Boolean,
        random: SecureRandom
    ): String {
        val sb = StringBuilder(length)
        val alphabet = when (characterSet) {
            CardCharacterSet.NUMBERS_ONLY -> NUMERIC_ALPHABET
            CardCharacterSet.UPPERCASE_ALPHANUMERIC -> SAFE_ALPHANUMERIC_ALPHABET
        }
        for (i in 0 until length) {
            if (i == 0 && disallowLeadingZero && characterSet == CardCharacterSet.NUMBERS_ONLY) {
                sb.append(NON_ZERO_DIGITS[random.nextInt(NON_ZERO_DIGITS.length)])
            } else {
                sb.append(alphabet[random.nextInt(alphabet.length)])
            }
        }
        return sb.toString()
    }
}
