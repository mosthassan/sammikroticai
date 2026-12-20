package com.example.domain.network

import androidx.annotation.Keep
import com.example.domain.ai.AiPiiSanitizer
import com.example.domain.ai.RouterOSCopilotEngine

/**
 * Pure-Kotlin RouterOS CLI-to-API translation, safety classification, secret sanitization,
 * and Monospace output formatting engine for the Owner-Only Interactive Terminal.
 *
 * Zero external libraries — translates human RouterOS CLI strings into standard RouterOS API
 * sentence words executed directly over [com.example.data.network.MikrotikApiClient].
 */
object RouterOsTerminalEngine {

    const val DESTRUCTIVE_CONFIRMATION_WORD = "أوافق"

    @Keep
    data class ParsedTerminalCommand(
        val rawInput: String,
        val apiPath: String,
        val resourcePath: String,
        val actionVerb: String,
        val paramWords: List<String>,
        val queryWords: List<String>,
        val apiWords: List<String>,
        val requiresIdResolution: Boolean,
        val isContinuousCommand: Boolean
    )

    enum class CommandRiskLevel {
        SAFE,
        CAUTION,
        DESTRUCTIVE
    }

    @Keep
    data class CommandRiskAssessment(
        val level: CommandRiskLevel,
        val titleAr: String = "",
        val warningAr: String = "",
        val matchedRule: String = ""
    ) {
        val requiresExplicitConfirmation: Boolean
            get() = level == CommandRiskLevel.DESTRUCTIVE
    }

    @Keep
    data class TerminalQuickSnippet(
        val id: String,
        val titleAr: String,
        val command: String,
        val categoryAr: String,
        val descriptionAr: String
    )

    @Keep
    data class FormattedMonospaceResult(
        val text: String,
        val rowCount: Int,
        val isKeyValue: Boolean
    )

    val DEFAULT_SNIPPETS: List<TerminalQuickSnippet> = listOf(
        TerminalQuickSnippet(
            id = "snip_import_cards",
            titleAr = "استيراد ملف كروت (.rsc)",
            command = "/import file-name=cards.rsc",
            categoryAr = "الكروت والملفات",
            descriptionAr = "تنفيذ سكربت كروت مرفوع في ملفات الراوتر"
        ),
        TerminalQuickSnippet(
            id = "snip_system_resource",
            titleAr = "موارد وحالة الراوتر",
            command = "/system resource print",
            categoryAr = "النظام",
            descriptionAr = "المعالج والذاكرة ومدة التشغيل وإصدار RouterOS"
        ),
        TerminalQuickSnippet(
            id = "snip_hotspot_active",
            titleAr = "المتصلون حالياً (Hotspot)",
            command = "/ip hotspot active print",
            categoryAr = "الهوتسبوت",
            descriptionAr = "عرض جلسات المتصلين النشطين الآن"
        ),
        TerminalQuickSnippet(
            id = "snip_hotspot_profile_users",
            titleAr = "كروت بروفايل محدد",
            command = "/ip hotspot user print where profile=2500",
            categoryAr = "الهوتسبوت",
            descriptionAr = "عرض الكروت التابعة لبروفايل معين (قابل للتعديل)"
        ),
        TerminalQuickSnippet(
            id = "snip_kick_active_user",
            titleAr = "فصل متصل محدد",
            command = "/ip hotspot active remove where user=123456",
            categoryAr = "الهوتسبوت",
            descriptionAr = "طرد جلسة نشطة لكرت محدد بشرط آمن"
        ),
        TerminalQuickSnippet(
            id = "snip_ping_dns",
            titleAr = "فحص البنق (Ping 8.8.8.8)",
            command = "/ping address=8.8.8.8 count=4",
            categoryAr = "التشخيص",
            descriptionAr = "اختبار الاتصال وزمن الاستجابة للإنترنت"
        ),
        TerminalQuickSnippet(
            id = "snip_interfaces",
            titleAr = "حالة المنافذ والواجهات",
            command = "/interface print",
            categoryAr = "الشبكة",
            descriptionAr = "عرض جميع المنافذ والـ VLAN وحالة التشغيل"
        ),
        TerminalQuickSnippet(
            id = "snip_logs",
            titleAr = "آخر سجلات الراوتر (Log)",
            command = "/log print",
            categoryAr = "التشخيص",
            descriptionAr = "عرض أحدث أحداث وتنبيهات النظام"
        ),
        TerminalQuickSnippet(
            id = "snip_files",
            titleAr = "ملفات الراوتر (Files)",
            command = "/file print",
            categoryAr = "الكروت والملفات",
            descriptionAr = "استعراض ملفات النسخ الاحتياطي وملفات .rsc"
        ),
        TerminalQuickSnippet(
            id = "snip_dhcp_leases",
            titleAr = "توزيعات DHCP النشطة",
            command = "/ip dhcp-server lease print where status=bound",
            categoryAr = "الشبكة",
            descriptionAr = "عرض الأجهزة الحاصلة على عنوان IP حالياً"
        )
    )

    private val ACTION_VERBS = setOf(
        "print",
        "add",
        "set",
        "remove",
        "enable",
        "disable",
        "export",
        "import",
        "ping",
        "monitor",
        "monitor-traffic",
        "reboot",
        "shutdown",
        "reset",
        "reset-configuration",
        "find",
        "get",
        "comment",
        "move",
        "unset",
        "scan",
        "torch",
        "backup",
        "save",
        "load",
        "fetch",
        "traceroute",
        "listen",
        "cancel",
        "check-installation",
        "resolve",
        "beep",
        "reset-counters",
        "reset-counters-all",
        "make-static",
        "make-binding",
        "flush"
    )

    private val DIRECT_ROOT_ACTIONS = setOf(
        "ping",
        "import",
        "export",
        "put",
        "resolve",
        "beep",
        "quit",
        "cancel"
    )

    private val ID_TARGETED_MUTATION_VERBS = setOf(
        "set",
        "remove",
        "enable",
        "disable",
        "comment",
        "unset",
        "reset-counters",
        "make-static"
    )

    private val CLI_ONLY_FLAGS_TO_SKIP = setOf(
        "without-paging",
        "as-value"
    )

    private val BOOLEAN_API_FLAGS = setOf(
        "detail",
        "terse",
        "once",
        "follow",
        "follow-only",
        "stats",
        "count-only",
        "brief",
        "append"
    )

    private val SENSITIVE_PARAM_NAMES = setOf(
        "password",
        "passwd",
        "pass",
        "secret",
        "preshared-key",
        "pre-shared-key",
        "wpa-pre-shared-key",
        "wpa2-pre-shared-key",
        "passphrase",
        "private-key",
        "key",
        "auth-password",
        "enc-password",
        "authentication-password",
        "encryption-password",
        "community",
        "token",
        "api-key",
        "radius-secret",
        "shared-secret",
        "ipsec-secret",
        "wireguard-key"
    )

    private val PROMPT_PREFIX_REGEX = Regex("""^\s*\[[^\]]+@[^\]]+\]\s*>\s*""")

    private val SENSITIVE_KV_SANITIZE_REGEX = Regex(
        pattern = """(?i)((?:^|[\s=])(?:password|passwd|pass|secret|preshared-key|pre-shared-key|wpa2?-pre-shared-key|passphrase|private-key|auth-password|enc-password|authentication-password|encryption-password|community|token|api[-_]?key|radius-secret|shared-secret|ipsec-secret|key))\s*=\s*("[^"]*"|'[^']*'|[^\s\]]+)"""
    )

    private val BEARER_OR_API_KEY_REGEX = Regex(
        """(?i)(?:bearer\s+[A-Za-z0-9._\-]{12,}|AIza[0-9A-Za-z\-_]{20,}|sk-[A-Za-z0-9\-_]{16,})"""
    )

    private val FIND_BRACKET_REGEX = Regex("""\[\s*find\b([^\]]*)\]""", RegexOption.IGNORE_CASE)

    /**
     * Parses a RouterOS CLI command (or native RouterOS API sentence) into structured API words.
     */
    fun parseCliToApi(rawInput: String): Result<ParsedTerminalCommand> {
        val cleaned = stripPromptPrefix(RouterOSCopilotEngine.normalizeDigits(rawInput)).trim()
        if (cleaned.isBlank()) {
            return Result.failure(IllegalArgumentException("يرجى كتابة أمر RouterOS أولاً."))
        }
        if (cleaned.contains('\n') || cleaned.contains('\r')) {
            return Result.failure(
                IllegalArgumentException("أدخل أمراً واحداً في كل سطر للتنفيذ الآمن عبر RouterOS API.")
            )
        }

        // Expand inline `[find ...]` into explicit `where ...` clause before tokenizing
        val expanded = expandInlineFindClauses(cleaned)
        val tokens = tokenizeQuoteAware(expanded)
        if (tokens.isEmpty()) {
            return Result.failure(IllegalArgumentException("لم يتم التعرف على أي أمر صالح."))
        }

        val firstToken = tokens.first()

        // Native RouterOS API passthrough: e.g. `/ip/hotspot/user/print ?profile=2500 =.proplist=name`
        if (isNativeApiCommand(firstToken, tokens)) {
            return buildFromNativeApi(cleaned, tokens)
        }

        // Standard RouterOS CLI parsing
        val pathSegments = mutableListOf<String>()
        var idx = 0

        // First token may contain slashes like `/ip/hotspot` or `/ip` or `ip`
        while (idx < tokens.size) {
            val tok = tokens[idx]
            val lower = tok.lowercase()

            // Stop path accumulation when we hit a parameter, query, `where`, or flag
            if (tok.contains('=') ||
                tok.startsWith("?") ||
                lower == "where" ||
                lower in CLI_ONLY_FLAGS_TO_SKIP
            ) {
                break
            }

            // If we already found a verb (e.g. `ping` or `import`), remaining bare tokens are positional args
            if (pathSegments.isNotEmpty() && pathSegments.last() in ACTION_VERBS) {
                break
            }

            // Handle slash-separated segments inside a token (e.g. `/ip/hotspot/user`)
            val rawParts = tok.trimStart('/').split('/').filter { it.isNotBlank() }
            if (rawParts.isEmpty()) {
                idx++
                continue
            }

            // If this looks like an IP address / filename / number after a direct action, don't treat as path
            if (pathSegments.isNotEmpty() && isLikelyPositionalValue(tok)) {
                break
            }

            var hitVerb = false
            for (part in rawParts) {
                val pLower = part.lowercase()
                pathSegments.add(pLower)
                if (pLower in ACTION_VERBS) {
                    hitVerb = true
                    break
                }
            }
            idx++
            if (hitVerb) break
        }

        if (pathSegments.isEmpty()) {
            return Result.failure(IllegalArgumentException("صيغة الأمر غير مكتملة. ابدأ بمسار مثل /system resource print"))
        }

        val lastSegment = pathSegments.last()
        val actionVerb: String
        val resourceSegments: List<String>

        when {
            pathSegments.size == 1 && lastSegment in DIRECT_ROOT_ACTIONS -> {
                actionVerb = lastSegment
                resourceSegments = emptyList()
            }
            lastSegment in ACTION_VERBS -> {
                actionVerb = lastSegment
                resourceSegments = pathSegments.dropLast(1)
            }
            else -> {
                // Default to `print` if user typed only a path like `/system resource`
                actionVerb = "print"
                resourceSegments = pathSegments
            }
        }

        val resourcePath = if (resourceSegments.isEmpty()) "" else "/" + resourceSegments.joinToString("/")
        val apiPath = if (resourcePath.isEmpty()) "/$actionVerb" else "$resourcePath/$actionVerb"

        val remainingTokens = tokens.subList(idx, tokens.size)
        val whereIndex = remainingTokens.indexOfFirst { it.equals("where", ignoreCase = true) }

        val argTokens = if (whereIndex >= 0) remainingTokens.subList(0, whereIndex) else remainingTokens
        val whereTokens = if (whereIndex >= 0 && whereIndex + 1 < remainingTokens.size) {
            remainingTokens.subList(whereIndex + 1, remainingTokens.size)
        } else {
            emptyList()
        }

        val paramWords = parseParamTokens(actionVerb, apiPath, argTokens)
        val queryWords = parseWhereClause(whereTokens)

        val hasExplicitTargetId = paramWords.any {
            it.startsWith("=.id=", ignoreCase = true) || it.startsWith("=numbers=", ignoreCase = true)
        }
        val requiresIdResolution = actionVerb in ID_TARGETED_MUTATION_VERBS &&
            queryWords.isNotEmpty() &&
            !hasExplicitTargetId

        val apiWords = buildList {
            add(apiPath)
            addAll(paramWords)
            if (!requiresIdResolution) {
                addAll(queryWords)
            }
        }

        val isContinuous = isContinuousCommand(apiPath, actionVerb, paramWords)

        return Result.success(
            ParsedTerminalCommand(
                rawInput = cleaned,
                apiPath = apiPath,
                resourcePath = resourcePath,
                actionVerb = actionVerb,
                paramWords = paramWords,
                queryWords = queryWords,
                apiWords = apiWords,
                requiresIdResolution = requiresIdResolution,
                isContinuousCommand = isContinuous
            )
        )
    }

    /**
     * Classifies destructive / high-impact RouterOS commands that MUST require typing [DESTRUCTIVE_CONFIRMATION_WORD].
     */
    fun assessCommandRisk(rawInput: String, parsed: ParsedTerminalCommand? = null): CommandRiskAssessment {
        val resolved = parsed ?: parseCliToApi(rawInput).getOrNull()
        val normalizedRaw = stripPromptPrefix(rawInput).trim().lowercase()
        val apiPath = resolved?.apiPath?.lowercase().orEmpty()
        val action = resolved?.actionVerb?.lowercase().orEmpty()

        // 1. Factory reset
        if (apiPath == "/system/reset-configuration" ||
            normalizedRaw.contains("reset-configuration")
        ) {
            return CommandRiskAssessment(
                level = CommandRiskLevel.DESTRUCTIVE,
                titleAr = "تحذير حرج: إعادة ضبط المصنع للراوتر",
                warningAr = "أمر reset-configuration سيمسح جميع إعدادات الراوتر والكروت والشبكة ويفصل الاتصال فوراً.",
                matchedRule = "SYSTEM_RESET_CONFIGURATION"
            )
        }

        // 2. Shutdown
        if (apiPath == "/system/shutdown" ||
            Regex("""(^|[\s/])system[\s/]+shutdown\b""").containsMatchIn(normalizedRaw)
        ) {
            return CommandRiskAssessment(
                level = CommandRiskLevel.DESTRUCTIVE,
                titleAr = "تحذير حرج: إيقاف تشغيل الراوتر",
                warningAr = "أمر shutdown سيُطفئ الراوتر بالكامل ولن يعود للعمل إلا بتشغيله يدوياً من موقع الجهاز.",
                matchedRule = "SYSTEM_SHUTDOWN"
            )
        }

        // 3. Reboot
        if (apiPath == "/system/reboot" ||
            Regex("""(^|[\s/])system[\s/]+reboot\b""").containsMatchIn(normalizedRaw)
        ) {
            return CommandRiskAssessment(
                level = CommandRiskLevel.DESTRUCTIVE,
                titleAr = "تحذير: إعادة تشغيل الراوتر",
                warningAr = "أمر reboot سيقطع الإنترنت مؤقتاً عن جميع المشتركين حتى يكمل الراوتر الإقلاع.",
                matchedRule = "SYSTEM_REBOOT"
            )
        }

        // 4. File removal (always requires confirmation per security guardrail)
        if (apiPath == "/file/remove" ||
            Regex("""(^|[\s/])file[\s/]+remove\b""").containsMatchIn(normalizedRaw)
        ) {
            return CommandRiskAssessment(
                level = CommandRiskLevel.DESTRUCTIVE,
                titleAr = "تحذير: حذف ملف من ذاكرة الراوتر",
                warningAr = "حذف الملفات عبر /file remove إجراء نهائي لا يمكن التراجع عنه (قد يؤثر على النسخ الاحتياطية أو صفحة الهوتسبوت).",
                matchedRule = "FILE_REMOVE"
            )
        }

        // 5. Disabling/modifying API service or modifying/deleting RouterOS admin users
        val touchesApiService = Regex("""\bapi(-ssl)?\b""").containsMatchIn(normalizedRaw)
        if (apiPath == "/user/remove" ||
            apiPath == "/user/set" ||
            Regex("""(^|[\s/])user[\s/]+(remove|set)\b""").containsMatchIn(normalizedRaw) ||
            ((apiPath == "/ip/service/disable" || apiPath == "/ip/service/set") && touchesApiService)
        ) {
            return CommandRiskAssessment(
                level = CommandRiskLevel.DESTRUCTIVE,
                titleAr = "تحذير أمني: تعديل صلاحيات الوصول للراوتر",
                warningAr = "هذا الأمر قد يؤدي إلى فقدان القدرة على إدارة الراوتر أو قطع اتصال التطبيق أو تغيير كلمات مرور المسؤول.",
                matchedRule = "ACCESS_LOCKOUT_RISK"
            )
        }

        // 5b. Backup restore, disk format, configuration import, or arbitrary script execution
        if (apiPath == "/system/backup/load" ||
            Regex("""(^|[\s/])system[\s/]+backup[\s/]+load\b""").containsMatchIn(normalizedRaw)
        ) {
            return CommandRiskAssessment(
                level = CommandRiskLevel.DESTRUCTIVE,
                titleAr = "تحذير حرج: استعادة نسخة احتياطية للراوتر",
                warningAr = "أمر /system/backup/load سيستبدل جميع إعدادات الراوتر الحالية ويعيد تشغيله فوراً.",
                matchedRule = "SYSTEM_BACKUP_LOAD"
            )
        }

        if (apiPath == "/disk/format-drive" ||
            Regex("""(^|[\s/])disk[\s/]+format-drive\b""").containsMatchIn(normalizedRaw)
        ) {
            return CommandRiskAssessment(
                level = CommandRiskLevel.DESTRUCTIVE,
                titleAr = "تحذير حرج: تهيئة قرص التخزين (Format)",
                warningAr = "أمر /disk/format-drive سيمسح جميع الملفات والنسخ الاحتياطية على القرص بشكل نهائي.",
                matchedRule = "DISK_FORMAT_DRIVE"
            )
        }

        if (apiPath == "/import" ||
            apiPath == "/system/script/run" ||
            Regex("""^/?import(\s|$)""").containsMatchIn(normalizedRaw) ||
            Regex("""(^|[\s/])system[\s/]+script[\s/]+run\b""").containsMatchIn(normalizedRaw)
        ) {
            return CommandRiskAssessment(
                level = CommandRiskLevel.DESTRUCTIVE,
                titleAr = "تحذير: تنفيذ سكربت أو استيراد إعدادات",
                warningAr = "تنفيذ /import أو /system/script/run قد يعدّل قواعد الجدار الناري أو الهوتسبوت أو يقطع الاتصال.",
                matchedRule = "SCRIPT_OR_IMPORT_EXECUTION"
            )
        }

        // 6. Any `remove` without a specific target condition (or with wildcard `*`)
        val isRemoveCommand = action == "remove" || Regex("""\bremove\b""").containsMatchIn(normalizedRaw)
        if (isRemoveCommand) {
            val hasWildcardTarget = resolved?.paramWords?.any {
                val v = it.substringAfter('=', "").substringAfter('=', "").trim()
                v == "*" || v.equals("all", ignoreCase = true)
            } == true || normalizedRaw.contains("numbers=*")

            val hasSpecificCondition = resolved != null && (
                resolved.queryWords.isNotEmpty() ||
                    resolved.paramWords.any { p ->
                        val key = p.removePrefix("=").substringBefore('=').lowercase()
                        val value = p.removePrefix("=").substringAfter('=', "").trim()
                        (key == ".id" || key == "numbers" || key == "name" || key == "user") &&
                            value.isNotBlank() && value != "*" && !value.equals("all", ignoreCase = true)
                    }
                )

            if (hasWildcardTarget || !hasSpecificCondition) {
                return CommandRiskAssessment(
                    level = CommandRiskLevel.DESTRUCTIVE,
                    titleAr = "تحذير: أمر حذف بدون شرط محدد",
                    warningAr = "تنفيذ أمر remove بدون شرط محدد (مثل where أو numbers=) قد يحذف سجلات حساسة أو جماعية من الراوتر.",
                    matchedRule = "UNCONDITIONED_REMOVE"
                )
            }

            return CommandRiskAssessment(
                level = CommandRiskLevel.CAUTION,
                titleAr = "تنفيذ حذف مشروط",
                warningAr = "سيتم حذف السجلات المطابقة للشرط المحدد فقط.",
                matchedRule = "CONDITIONED_REMOVE"
            )
        }

        return CommandRiskAssessment(level = CommandRiskLevel.SAFE)
    }

    /**
     * Masks passwords, VPN secrets, preshared keys, private keys, SNMP communities, and API tokens
     * before storing any command in local Terminal history.
     */
    fun sanitizeCommandForHistory(rawCommand: String): String {
        val trimmed = rawCommand.trim()
        if (trimmed.isBlank()) return ""
        var sanitized = BEARER_OR_API_KEY_REGEX.replace(trimmed, "<SECRET>")
        sanitized = SENSITIVE_KV_SANITIZE_REGEX.replace(sanitized) { mr ->
            "${mr.groupValues[1]}=<SECRET>"
        }
        return sanitized
    }

    /**
     * Builds a fully PII/Secret-sanitized Arabic diagnostic prompt for handing off a `!trap` error
     * to Sam AI (`NETWORK_COPILOT`).
     */
    fun buildSanitizedErrorAnalysisPrompt(rawCommand: String, routerError: String): String {
        val safeCommand = AiPiiSanitizer.sanitize(sanitizeCommandForHistory(rawCommand))
        val safeError = AiPiiSanitizer.sanitize(sanitizeCommandForHistory(routerError))
        return buildString {
            appendLine("حدث خطأ أثناء تنفيذ أمر في تيرمينال RouterOS API وأحتاج تحليل السبب والأمر البديل الصحيح:")
            appendLine("الأمر المنفّذ: $safeCommand")
            appendLine("رسالة خطأ الراوتر (!trap): $safeError")
            append("اشرح سبب الخطأ باختصار بالعربية واقترح الأمر الصحيح الجاهز للتجربة.")
        }
    }

    /**
     * Formats RouterOS `!re` response rows into clean fixed-width Monospace text.
     * - Single row: aligned `key : value` lines (ideal for `/system resource print`).
     * - Multi-row: aligned tabular columns with header separator.
     */
    fun formatMonospaceOutput(rows: List<Map<String, String>>, maxColumnWidth: Int = 26): FormattedMonospaceResult {
        if (rows.isEmpty()) {
            return FormattedMonospaceResult(
                text = "(لا توجد نتائج مطابقة - 0 صفوف)",
                rowCount = 0,
                isKeyValue = false
            )
        }

        if (rows.size == 1) {
            val row = rows.first()
            val orderedKeys = orderColumns(listOf(row))
            val maxKeyLen = orderedKeys.maxOfOrNull { it.length }?.coerceAtMost(24) ?: 10
            val text = orderedKeys.joinToString("\n") { key ->
                val value = row[key].orEmpty().ifBlank { "-" }
                "${key.padEnd(maxKeyLen)} : $value"
            }
            return FormattedMonospaceResult(text = text, rowCount = 1, isKeyValue = true)
        }

        val columns = orderColumns(rows).take(9)
        val widths = columns.associateWith { col ->
            val maxData = rows.maxOfOrNull { (it[col] ?: "").length } ?: 0
            maxOf(col.length, maxData).coerceIn(3, maxColumnWidth)
        }

        val sb = StringBuilder()
        val headerLine = columns.joinToString(" | ") { col ->
            truncatePad(col, widths.getValue(col))
        }
        val sepLine = columns.joinToString("-+-") { col ->
            "-".repeat(widths.getValue(col))
        }
        sb.appendLine(headerLine)
        sb.appendLine(sepLine)
        for (row in rows) {
            val line = columns.joinToString(" | ") { col ->
                val value = row[col].orEmpty().replace('\n', ' ').ifBlank { "-" }
                truncatePad(value, widths.getValue(col))
            }
            sb.appendLine(line)
        }
        return FormattedMonospaceResult(
            text = sb.toString().trimEnd(),
            rowCount = rows.size,
            isKeyValue = false
        )
    }

    /**
     * Formats a single live streaming row (e.g. one `ping` reply or `monitor-traffic` tick).
     */
    fun formatStreamRow(row: Map<String, String>): String {
        if (row.isEmpty()) return ""
        val preferredOrder = listOf(
            "seq", "host", "size", "ttl", "time", "status", "sent", "received", "packet-loss",
            "name", "rx-bits-per-second", "tx-bits-per-second", "rx-packets-per-second", "tx-packets-per-second",
            "message"
        )
        val keys = row.keys.sortedWith(
            compareBy<String> { k ->
                val idx = preferredOrder.indexOf(k)
                if (idx >= 0) idx else Int.MAX_VALUE
            }.thenBy { it }
        )
        return keys.joinToString("  ") { key ->
            val value = row[key].orEmpty()
            "$key=$value"
        }
    }

    private fun stripPromptPrefix(raw: String): String {
        return PROMPT_PREFIX_REGEX.replaceFirst(raw, "")
    }

    private fun expandInlineFindClauses(input: String): String {
        if (!input.contains("[find", ignoreCase = true) && !input.contains("[ find", ignoreCase = true)) {
            return input
        }
        val match = FIND_BRACKET_REGEX.find(input) ?: return input
        val inner = match.groupValues[1].trim()
        val withoutBracket = input.removeRange(match.range).replace(Regex("""\s+"""), " ").trim()
        return if (inner.isBlank()) {
            withoutBracket
        } else {
            "$withoutBracket where $inner"
        }
    }

    private fun isNativeApiCommand(firstToken: String, tokens: List<String>): Boolean {
        if (!firstToken.startsWith("/")) return false
        val slashCount = firstToken.count { it == '/' }
        val lastSeg = firstToken.substringAfterLast('/').lowercase()
        val hasApiPrefixedArgs = tokens.drop(1).any { it.startsWith("=") || it.startsWith("?") }
        return (slashCount >= 2 && lastSeg in ACTION_VERBS) ||
            (slashCount >= 1 && hasApiPrefixedArgs && tokens.none { it.equals("where", ignoreCase = true) })
    }

    private fun buildFromNativeApi(rawInput: String, tokens: List<String>): Result<ParsedTerminalCommand> {
        val apiPath = tokens.first().lowercase()
        val actionVerb = apiPath.substringAfterLast('/')
        val resourcePath = apiPath.substringBeforeLast('/', "")
        val paramWords = mutableListOf<String>()
        val queryWords = mutableListOf<String>()

        for (tok in tokens.drop(1)) {
            when {
                tok.startsWith("?") -> queryWords.add(tok)
                tok.startsWith("=") -> paramWords.add(tok)
                tok.contains('=') -> {
                    val eqIdx = tok.indexOf('=')
                    val k = tok.substring(0, eqIdx).trim()
                    val v = unquote(tok.substring(eqIdx + 1))
                    paramWords.add("=$k=$v")
                }
                tok.lowercase() in BOOLEAN_API_FLAGS -> paramWords.add("=${tok.lowercase()}=")
            }
        }

        val hasExplicitTargetId = paramWords.any {
            it.startsWith("=.id=", ignoreCase = true) || it.startsWith("=numbers=", ignoreCase = true)
        }
        val requiresIdResolution = actionVerb in ID_TARGETED_MUTATION_VERBS &&
            queryWords.isNotEmpty() &&
            !hasExplicitTargetId

        val apiWords = buildList {
            add(apiPath)
            addAll(paramWords)
            if (!requiresIdResolution) {
                addAll(queryWords)
            }
        }

        return Result.success(
            ParsedTerminalCommand(
                rawInput = rawInput,
                apiPath = apiPath,
                resourcePath = resourcePath,
                actionVerb = actionVerb,
                paramWords = paramWords,
                queryWords = queryWords,
                apiWords = apiWords,
                requiresIdResolution = requiresIdResolution,
                isContinuousCommand = isContinuousCommand(apiPath, actionVerb, paramWords)
            )
        )
    }

    private fun parseParamTokens(
        actionVerb: String,
        apiPath: String,
        argTokens: List<String>
    ): List<String> {
        val params = mutableListOf<String>()
        var positionalIndex = 0
        for (rawTok in argTokens) {
            val tok = rawTok.trim()
            if (tok.isEmpty()) continue
            val lower = tok.lowercase()

            if (lower in CLI_ONLY_FLAGS_TO_SKIP) continue

            if (tok.startsWith("=") && tok.indexOf('=', 1) > 1) {
                params.add(tok)
                continue
            }

            val eqIdx = tok.indexOf('=')
            if (eqIdx > 0) {
                val key = tok.substring(0, eqIdx).trim()
                val rawVal = tok.substring(eqIdx + 1)
                val value = unquote(rawVal)
                params.add("=$key=$value")
                continue
            }

            if (lower in BOOLEAN_API_FLAGS) {
                params.add("=$lower=")
                continue
            }

            // Positional CLI shorthands
            val cleanPositional = unquote(tok)
            when {
                (apiPath == "/ping" || apiPath == "/tool/traceroute") && positionalIndex == 0 -> {
                    params.add("=address=$cleanPositional")
                    positionalIndex++
                }
                apiPath == "/import" && positionalIndex == 0 -> {
                    params.add("=file-name=$cleanPositional")
                    positionalIndex++
                }
                apiPath == "/interface/monitor-traffic" && positionalIndex == 0 -> {
                    params.add("=interface=$cleanPositional")
                    positionalIndex++
                }
                actionVerb in ID_TARGETED_MUTATION_VERBS && positionalIndex == 0 -> {
                    val key = if (cleanPositional.startsWith("*")) ".id" else "numbers"
                    params.add("=$key=$cleanPositional")
                    positionalIndex++
                }
            }
        }
        return params
    }

    private fun parseWhereClause(whereTokens: List<String>): List<String> {
        if (whereTokens.isEmpty()) return emptyList()

        val result = mutableListOf<String>()
        val pendingOps = mutableListOf<String>()

        for (rawTok in whereTokens) {
            val tok = rawTok.trim()
            if (tok.isEmpty()) continue
            val lower = tok.lowercase()

            when (lower) {
                "and", "&&" -> {
                    pendingOps.add("?#&")
                    continue
                }
                "or", "||" -> {
                    pendingOps.add("?#|")
                    continue
                }
            }

            val emitted = when {
                tok.startsWith("?") -> listOf(tok)
                tok.contains("!=") -> {
                    val key = tok.substringBefore("!=").trim()
                    val value = unquote(tok.substringAfter("!="))
                    listOf("?$key=$value", "?#!")
                }
                tok.contains("<") && !tok.contains("=") -> {
                    val key = tok.substringBefore("<").trim()
                    val value = unquote(tok.substringAfter("<"))
                    listOf("?<$key=$value")
                }
                tok.contains(">") && !tok.contains("=") -> {
                    val key = tok.substringBefore(">").trim()
                    val value = unquote(tok.substringAfter(">"))
                    listOf("?>$key=$value")
                }
                tok.contains("=") -> {
                    val eqIdx = tok.indexOf('=')
                    val key = tok.substring(0, eqIdx).trim()
                    val value = unquote(tok.substring(eqIdx + 1))
                    listOf("?$key=$value")
                }
                tok.startsWith("!") && tok.length > 1 -> {
                    listOf("?${tok.substring(1).lowercase()}=false")
                }
                else -> {
                    listOf("?${lower}=true")
                }
            }

            result.addAll(emitted)
            if (pendingOps.isNotEmpty()) {
                result.add(pendingOps.removeAt(pendingOps.lastIndex))
            }
        }

        return result
    }

    private fun isContinuousCommand(
        apiPath: String,
        actionVerb: String,
        paramWords: List<String>
    ): Boolean {
        val hasCount = paramWords.any { it.startsWith("=count=", ignoreCase = true) }
        val hasOnce = paramWords.any { it.equals("=once=", ignoreCase = true) || it.startsWith("=once=", ignoreCase = true) }
        val hasFollow = paramWords.any { it.startsWith("=follow", ignoreCase = true) }
        return when {
            apiPath == "/ping" -> !hasCount
            actionVerb == "monitor-traffic" || actionVerb == "monitor" -> !hasOnce
            actionVerb == "torch" || actionVerb == "listen" -> true
            hasFollow -> true
            else -> false
        }
    }

    private fun isLikelyPositionalValue(token: String): Boolean {
        if (token.startsWith("\"") || token.startsWith("'")) return true
        if (token.startsWith("*")) return true
        if (token.any { it == '.' || it == ':' }) return true
        if (token.all { it.isDigit() }) return true
        return false
    }

    internal fun tokenizeQuoteAware(input: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var quoteChar: Char? = null
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (quoteChar != null) {
                current.append(ch)
                if (ch == '\\' && i + 1 < input.length) {
                    current.append(input[i + 1])
                    i += 2
                    continue
                }
                if (ch == quoteChar) {
                    quoteChar = null
                }
            } else {
                when {
                    ch.isWhitespace() -> {
                        if (current.isNotEmpty()) {
                            tokens.add(current.toString())
                            current.clear()
                        }
                    }
                    ch == '"' || ch == '\'' -> {
                        quoteChar = ch
                        current.append(ch)
                    }
                    else -> current.append(ch)
                }
            }
            i++
        }
        if (current.isNotEmpty()) {
            tokens.add(current.toString())
        }
        return tokens
    }

    private fun unquote(raw: String): String {
        val s = raw.trim()
        if (s.length >= 2 && ((s.startsWith('"') && s.endsWith('"')) || (s.startsWith('\'') && s.endsWith('\'')))) {
            return s.substring(1, s.length - 1).replace("\\\"", "\"").replace("\\'", "'")
        }
        return s
    }

    private fun orderColumns(rows: List<Map<String, String>>): List<String> {
        val allKeys = linkedSetOf<String>()
        for (row in rows) {
            allKeys.addAll(row.keys)
        }
        val priority = listOf(
            "name", "user", "address", "mac-address", "profile", "interface", "type",
            "status", "running", "disabled", "uptime", "limit-uptime", "rate-limit",
            "bytes-in", "bytes-out", "size", "host", "time", "ttl", "topics", "message",
            "version", "board-name", "cpu-load", "free-memory", "total-memory",
            "comment", ".id"
        )
        return allKeys.sortedWith(
            compareBy<String> { key ->
                val idx = priority.indexOf(key)
                if (idx >= 0) idx else Int.MAX_VALUE
            }.thenBy { it }
        )
    }

    private fun truncatePad(value: String, width: Int): String {
        val trimmed = if (value.length > width) {
            if (width > 1) value.take(width - 1) + "…" else value.take(width)
        } else {
            value
        }
        return trimmed.padEnd(width)
    }

    fun isSensitiveParameterName(name: String): Boolean {
        return name.trim().lowercase() in SENSITIVE_PARAM_NAMES
    }
}
