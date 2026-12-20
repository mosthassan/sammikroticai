package com.example.domain.ai

/**
 * Deterministic Privacy & Secret Sanitizer for AI Training & Diagnostics.
 *
 * Strips and masks sensitive network identifiers, voucher/PIN credentials, and API tokens
 * BEFORE any example leaves the device or enters JSONL training exports.
 */
object AiPiiSanitizer {

    private val BEARER_OR_KEY_REGEX = Regex(
        """(?i)(?:bearer\s+[A-Za-z0-9._\-]{12,}|AIza[0-9A-Za-z\-_]{20,}|sk-[A-Za-z0-9\-_]{16,})"""
    )
    private val PASSWORD_KV_REGEX = Regex(
        """(?i)\b(password|passwd|pass|passphrase|secret|shared[_-]?secret|token|api[_-]?key|wifi[_-]?pass|preshared[_-]?key|private[_-]?key|public[_-]?key|auth[_-]?key|wpa2?[_-]?pre[_-]?shared[_-]?key)\s*[:=]\s*("[^"]*"|'[^']*'|\S+)"""
    )
    private val EMAIL_REGEX = Regex(
        """\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}\b"""
    )
    private val ARABIC_SECRET_REGEX = Regex(
        """(كلمة\s*(?:المرور|السر)|الباسوورد|الرمز\s*السري|باسوورد)\s*[:=\-]?\s*(\S+)"""
    )
    private val MAC_COLON_DASH_REGEX = Regex("""\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b""")
    private val MAC_CISCO_REGEX = Regex("""\b(?:[0-9A-Fa-f]{4}\.){2}[0-9A-Fa-f]{4}\b""")
    private val IPV4_CIDR_REGEX = Regex("""\b(?:25[0-5]|2[0-4]\d|1?\d?\d)(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3}(?:/(?:3[0-2]|[12]?\d))?\b""")
    private val IPV6_REGEX = Regex("""\b(?:[0-9A-Fa-f]{1,4}:){2,7}[0-9A-Fa-f]{1,4}\b""")
    private val VOUCHER_CONTEXT_REGEX = Regex(
        """(?i)(الكرت|كرت|كود|الكود|البطاقة|بطاقة|يوزر|اليوزر|user|voucher|card|name)\s*([:=#\-]*\s*)("?)([A-Za-z0-9_\-]{3,24})\3"""
    )
    private val YEMEN_PHONE_OR_LONG_ID_REGEX = Regex("""\b(?:\+?967\s*)?7[01378]\d{7}\b|\b\d{8,16}\b""")

    fun sanitize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var text = RouterOSCopilotEngine.normalizeDigits(raw)
        text = BEARER_OR_KEY_REGEX.replace(text, "<SECRET>")
        text = PASSWORD_KV_REGEX.replace(text) { mr ->
            "${mr.groupValues[1]}=<SECRET>"
        }
        text = ARABIC_SECRET_REGEX.replace(text) { mr ->
            "${mr.groupValues[1]}: <SECRET>"
        }
        text = EMAIL_REGEX.replace(text, "<EMAIL>")
        text = MAC_COLON_DASH_REGEX.replace(text, "<MAC>")
        text = MAC_CISCO_REGEX.replace(text, "<MAC>")
        text = IPV4_CIDR_REGEX.replace(text, "<IP>")
        text = IPV6_REGEX.replace(text, "<IPv6>")
        text = VOUCHER_CONTEXT_REGEX.replace(text) { mr ->
            val keyword = mr.groupValues[1]
            val separator = mr.groupValues[2]
            val quote = mr.groupValues[3]
            "$keyword$separator$quote<CARD_CODE>$quote"
        }
        text = YEMEN_PHONE_OR_LONG_ID_REGEX.replace(text, "<ID_OR_PHONE>")
        return text.trim()
    }
}
