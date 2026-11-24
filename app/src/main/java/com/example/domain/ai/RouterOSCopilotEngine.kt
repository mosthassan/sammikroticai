package com.example.domain.ai

/**
 * Zero-Config AI RouterOS Copilot Engine.
 * Parses natural & colloquial Arabic queries locally into structured RouterOS v6 & v7 API commands,
 * with an extensible optional central-cloud adapter hook for future developer-managed resolution
 * without ever prompting the end user for API keys.
 */
enum class CopilotActionType {
    DISABLE_HOTSPOT_USER,
    ENABLE_HOTSPOT_USER,
    CHECK_HOTSPOT_USER_BALANCE,
    ADD_WALLED_GARDEN,
    REMOVE_WALLED_GARDEN,
    LIST_WALLED_GARDEN,
    TOP_BANDWIDTH_CONSUMERS,
    SYSTEM_RESOURCE_HEALTH,
    LIST_ACTIVE_USERS_SUMMARY,
    LOOKUP_MAC_OWNER,
    BLOCK_MAC_ADDRESS,
    UNBLOCK_MAC_ADDRESS,
    REBOOT_ROUTER,
    ROUTER_FULL_AUDIT,
    VLAN_STATUS_OVERVIEW
}

enum class CopilotCommandSeverity {
    READ_ONLY,
    STANDARD_WRITE,
    SENSITIVE_DESTRUCTIVE
}

data class CopilotCommandPlan(
    val actionType: CopilotActionType,
    val titleArabic: String,
    val explanationArabic: String,
    val previewCommand: String,
    val apiPathSummary: String,
    val severity: CopilotCommandSeverity,
    val warningMessageArabic: String? = null,
    val voucherCode: String? = null,
    val dstHostPattern: String? = null,
    val displayDomain: String? = null,
    val macAddress: String? = null,
    val topCount: Int = 5,
    val vlanFilter: String? = null
)

sealed interface CopilotParseOutcome {
    data class CommandReady(
        val assistantSummaryArabic: String,
        val plan: CopilotCommandPlan
    ) : CopilotParseOutcome

    data class ClarificationOrHelp(
        val messageArabic: String,
        val suggestedPrompts: List<String> = emptyList()
    ) : CopilotParseOutcome
}

/**
 * Extension point for future developer-managed centralized NLP cloud enhancement,
 * keeping Zero-Config UX with zero API keys required from end users.
 */
interface CentralCloudCopilotResolver {
    suspend fun tryResolveFallback(rawPrompt: String): CopilotParseOutcome?
}

object DisabledCentralCloudCopilotResolver : CentralCloudCopilotResolver {
    override suspend fun tryResolveFallback(rawPrompt: String): CopilotParseOutcome? = null
}

object RouterOSCopilotEngine {

    private val MAC_COLON_OR_DASH_REGEX = Regex("""([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}""")
    private val MAC_CISCO_DOT_REGEX = Regex("""([0-9A-Fa-f]{4}\.){2}[0-9A-Fa-f]{4}""")
    private val DOMAIN_OR_URL_REGEX = Regex(
        """(?:https?://)?(?:www\.)?(\*?[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)+\*?)""",
        RegexOption.IGNORE_CASE
    )
    private val IP_V4_REGEX = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")
    private val NUMBER_TOKEN_REGEX = Regex("""\b(\d{1,3})\b""")
    private val VOUCHER_AFTER_KEYWORD_REGEX = Regex(
        """(?:الكرت|كرت|كود|الكود|بطاقه|البطاقه|مستخدم|المستخدم|يوزر|اليوزر|حساب|الحساب|رقم|card|voucher|user)\s*[:#=\-]?\s*([A-Za-z0-9_-]{3,24})""",
        RegexOption.IGNORE_CASE
    )
    private val STANDALONE_VOUCHER_CODE_REGEX = Regex("""\b([A-Za-z0-9_-]{4,24})\b""")

    private val KNOWN_SITE_ALIASES: List<Pair<List<String>, Pair<String, String>>> = listOf(
        listOf("بنك الكريمي", "الكريمي", "كريمي", "kuraimi") to ("kuraimi.com" to "*kuraimi*"),
        listOf("بنك التضامن", "التضامن", "تضامن", "tadhamon") to ("tadhamonbank.com" to "*tadhamon*"),
        listOf("كاك بنك", "التسليف", "cacbank", "cac bank") to ("cacbank.com.ye" to "*cacbank*"),
        listOf("بنك اليمن الدولي", "يمن دولي", "iby") to ("ibyyemen.com" to "*ibyyemen*"),
        listOf("بنك الامل", "الامل", "alamal") to ("alamalbank.com" to "*alamal*"),
        listOf("يمن موبايل", "yemenmobile") to ("yemenmobile.com.ye" to "*yemenmobile*"),
        listOf("سبافون", "سبا فون", "sabafon") to ("sabafon.com" to "*sabafon*"),
        listOf("يو واي", "ام تي ان", "you.ye") to ("you.ye" to "*you.ye*"),
        listOf("جامعه صنعاء", "su.edu.ye") to ("su.edu.ye" to "*su.edu.ye*"),
        listOf("واتساب", "واتس", "الواتس", "whatsapp") to ("whatsapp.net" to "*whatsapp*"),
        listOf("تليجرام", "تيليجرام", "تلجرام", "telegram") to ("telegram.org" to "*telegram*"),
        listOf("فيسبوك", "الفيسبوك", "فيس بوك", "facebook") to ("facebook.com" to "*facebook*"),
        listOf("يوتيوب", "اليوتيوب", "youtube") to ("youtube.com" to "*youtube*"),
        listOf("جوجل", "قوقل", "google") to ("google.com" to "*google*")
    )

    private val STOP_CODE_WORDS = setOf(
        "user", "card", "voucher", "hotspot", "router", "mikrotik", "reboot",
        "print", "disable", "enable", "remove", "block", "unblock", "walled",
        "garden", "allow", "free", "top", "cpu", "ram", "uptime", "mac",
        "vlan", "vlans"
    )

    fun parse(rawInput: String): CopilotParseOutcome {
        val cleanedInput = normalizeDigits(rawInput).trim()
        if (cleanedInput.isBlank()) {
            return buildHelpOutcome(
                intro = "اكتب سؤالك أو الأمر الذي تريده بلغة عربية عادية وسأجهزه لك للتنفيذ المباشر على الراوتر."
            )
        }

        val norm = normalizeArabicForIntent(cleanedInput)

        // 0. Help / capabilities intent
        if (matchesAny(norm, "مساعده", "ايش تقدر", "ماذا تستطيع", "الاوامر", "كيف استخدم", "help", "امثله") &&
            extractMacAddress(cleanedInput) == null &&
            extractDomainInfo(cleanedInput, norm) == null &&
            extractVoucherCode(cleanedInput, norm) == null
        ) {
            return buildHelpOutcome(
                intro = "أهلاً بك في **مساعد سام الذكي لأوامر الميكروتك** (يعمل مباشرة بدون مفاتيح API). هذه أبرز الأوامر المدعومة:"
            )
        }

        val extractedMac = extractMacAddress(cleanedInput)
        val extractedDomain = extractDomainInfo(cleanedInput, norm)

        // 1. Router Reboot (Sensitive / Destructive)
        if (isRebootIntent(norm)) {
            return CopilotParseOutcome.CommandReady(
                assistantSummaryArabic = "تم تجهيز أمر **إعادة تشغيل الراوتر**. يرجى قراءة التحذير قبل الضغط على التنفيذ.",
                plan = CopilotCommandPlan(
                    actionType = CopilotActionType.REBOOT_ROUTER,
                    titleArabic = "إعادة تشغيل الراوتر بالكامل",
                    explanationArabic = "سيقوم هذا الأمر بإرسال إشارة إعادة تشغيل فورية لنظام RouterOS (متوافق مع v6 و v7).",
                    previewCommand = "/system reboot",
                    apiPathSummary = "/system/reboot",
                    severity = CopilotCommandSeverity.SENSITIVE_DESTRUCTIVE,
                    warningMessageArabic = "تحذير حساس: إعادة التشغيل ستقطع الاتصال مؤقتاً عن جميع المشتركين المتصلين لمدة 30 إلى 60 ثانية."
                )
            )
        }

        // 2. MAC Address Access Control & Lookup (Block, Unblock, Lookup)
        if (extractedMac != null || containsMacKeyword(norm)) {
            val isUnblock = matchesAny(
                norm,
                "فك الحظر", "فك حظر", "الغاء الحظر", "الغاء حظر", "الغي الحظر",
                "ارفع الحظر", "فك المنع", "شيل الحظر", "ازاله الحظر", "سماح للماك", "unblock"
            )
            val isBlock = !isUnblock && matchesAny(
                norm,
                "احظر", "حظر", "امنع", "منع", "بلوك", "ايقاف الماك", "block"
            )

            return when {
                isUnblock -> {
                    if (extractedMac == null) {
                        CopilotParseOutcome.ClarificationOrHelp(
                            messageArabic = "يرجى كتابة عنوان الماك (MAC Address) المراد فك حظره بصيغة مثل `AA:BB:CC:DD:EE:FF`.",
                            suggestedPrompts = listOf("فك الحظر عن الماك AA:BB:CC:DD:EE:FF")
                        )
                    } else {
                        CopilotParseOutcome.CommandReady(
                            assistantSummaryArabic = "تم تجهيز أمر **فك الحظر عن عنوان الماك `$extractedMac`** من قائمة IP Binding.",
                            plan = CopilotCommandPlan(
                                actionType = CopilotActionType.UNBLOCK_MAC_ADDRESS,
                                titleArabic = "فك حظر عنوان MAC",
                                explanationArabic = "سيتم البحث عن قاعدة الحظر المرتبطة بالماك `$extractedMac` في IP Binding وإزالتها ليتمكن الجهاز من الاتصال مجدداً.",
                                previewCommand = "/ip hotspot ip-binding remove [find mac-address=\"$extractedMac\" type=blocked]",
                                apiPathSummary = "/ip/hotspot/ip-binding/remove",
                                severity = CopilotCommandSeverity.STANDARD_WRITE,
                                macAddress = extractedMac
                            )
                        )
                    }
                }
                isBlock -> {
                    if (extractedMac == null) {
                        CopilotParseOutcome.ClarificationOrHelp(
                            messageArabic = "يرجى تحديد عنوان الماك (MAC Address) المطلوب حظره، مثال:\n`احظر الماك AA:BB:CC:DD:EE:FF`",
                            suggestedPrompts = listOf("احظر الماك AA:BB:CC:DD:EE:FF")
                        )
                    } else {
                        CopilotParseOutcome.CommandReady(
                            assistantSummaryArabic = "تم تجهيز أمر **حظر عنوان الماك `$extractedMac`** عبر IP Binding.",
                            plan = CopilotCommandPlan(
                                actionType = CopilotActionType.BLOCK_MAC_ADDRESS,
                                titleArabic = "حظر جهاز عبر عنوان MAC",
                                explanationArabic = "سيتم إضافة الماك `$extractedMac` إلى قائمة الحظر الدائمة في الهوتسبوت (`type=blocked`) وفصل أي جلسة نشطة له.",
                                previewCommand = "/ip hotspot ip-binding add mac-address=$extractedMac type=blocked comment=\"SamCopilot\"\n/ip hotspot active remove [find mac-address=\"$extractedMac\"]",
                                apiPathSummary = "/ip/hotspot/ip-binding/add + active/remove",
                                severity = CopilotCommandSeverity.SENSITIVE_DESTRUCTIVE,
                                warningMessageArabic = "إجراء وصول حساس: سيتم منع الجهاز صاحب الماك $extractedMac من تصفح الشبكة حتى يتم فك الحظر عنه.",
                                macAddress = extractedMac
                            )
                        )
                    }
                }
                else -> {
                    if (extractedMac == null) {
                        CopilotParseOutcome.ClarificationOrHelp(
                            messageArabic = "يرجى كتابة عنوان الماك المراد البحث عنه، مثال:\n`مين متصل على الماك AA:BB:CC:DD:EE:FF`",
                            suggestedPrompts = listOf("مين متصل على الماك AA:BB:CC:DD:EE:FF")
                        )
                    } else {
                        CopilotParseOutcome.CommandReady(
                            assistantSummaryArabic = "تم تجهيز استعلام فحص **صاحب الماك `$extractedMac`** في DHCP Leases و Hotspot Active.",
                            plan = CopilotCommandPlan(
                                actionType = CopilotActionType.LOOKUP_MAC_OWNER,
                                titleArabic = "فحص بيانات صاحب عنوان MAC",
                                explanationArabic = "سيتم فحص عقود DHCP وجلسات الهوتسبوت النشطة لعرض اسم الجهاز، عنوان IP، واسم الكرت المرتبط بالماك `$extractedMac`.",
                                previewCommand = "/ip dhcp-server lease print where mac-address=\"$extractedMac\"\n/ip hotspot active print where mac-address=\"$extractedMac\"",
                                apiPathSummary = "/ip/dhcp-server/lease/print + /ip/hotspot/active/print",
                                severity = CopilotCommandSeverity.READ_ONLY,
                                macAddress = extractedMac
                            )
                        )
                    }
                }
            }
        }

        // 3. Walled Garden (Free sites without voucher)
        if (isWalledGardenIntent(norm, extractedDomain)) {
            val isListWalled = matchesAny(
                norm,
                "اعرض المواقع", "عرض المواقع", "قائمه المواقع", "المواقع المفتوحه", "المواقع المجانيه", "شو المواقع"
            ) && extractedDomain == null

            if (isListWalled) {
                return CopilotParseOutcome.CommandReady(
                    assistantSummaryArabic = "تم تجهيز استعلام عرض **قائمة المواقع المفتوحة مجاناً (Walled Garden)** في الراوتر.",
                    plan = CopilotCommandPlan(
                        actionType = CopilotActionType.LIST_WALLED_GARDEN,
                        titleArabic = "عرض المواقع المجانية (Walled Garden)",
                        explanationArabic = "سيتم جلب جميع النطاقات والقواعد المسموح بها في Walled Garden على الراوتر.",
                        previewCommand = "/ip hotspot walled-garden print",
                        apiPathSummary = "/ip/hotspot/walled-garden/print",
                        severity = CopilotCommandSeverity.READ_ONLY
                    )
                )
            }

            val isRemoveWalled = matchesAny(
                norm,
                "احذف", "حذف", "امسح", "مسح", "ازل", "ازاله", "الغ", "الغي", "الغاء",
                "اقفل", "قفل", "اوقف", "ايقاف", "شيل", "امنع", "remove", "delete"
            )

            if (extractedDomain == null) {
                return CopilotParseOutcome.ClarificationOrHelp(
                    messageArabic = if (isRemoveWalled) {
                        "يرجى تحديد رابط الموقع أو اسمه لإزالته من المواقع المجانية، مثل: `احذف موقع su.edu.ye من المجاني`"
                    } else {
                        "يرجى كتابة رابط الموقع أو اسمه لفتحه مجاناً بدون كرت، مثل:\n`افتح موقع su.edu.ye مجاناً` أو `خلي موقع بنك الكريمي يفتح بدون كرت`"
                    },
                    suggestedPrompts = listOf(
                        "افتح موقع su.edu.ye مجاناً",
                        "خلي موقع بنك الكريمي يفتح بدون كرت",
                        "اعرض المواقع المفتوحة مجاناً"
                    )
                )
            }

            val (displayDomain, dstHostPattern) = extractedDomain
            return if (isRemoveWalled) {
                CopilotParseOutcome.CommandReady(
                    assistantSummaryArabic = "تم تجهيز أمر **إزالة الموقع `$displayDomain`** من قائمة المواقع المجانية (Walled Garden).",
                    plan = CopilotCommandPlan(
                        actionType = CopilotActionType.REMOVE_WALLED_GARDEN,
                        titleArabic = "إزالة موقع من القائمة المجانية",
                        explanationArabic = "سيتم البحث عن النطاق `$dstHostPattern` في Walled Garden وحذفه لإلغاء الوصول المجاني بدون كرت.",
                        previewCommand = "/ip hotspot walled-garden remove [find dst-host=\"$dstHostPattern\"]",
                        apiPathSummary = "/ip/hotspot/walled-garden/remove",
                        severity = CopilotCommandSeverity.STANDARD_WRITE,
                        dstHostPattern = dstHostPattern,
                        displayDomain = displayDomain
                    )
                )
            } else {
                CopilotParseOutcome.CommandReady(
                    assistantSummaryArabic = "تم تجهيز أمر **فتح الموقع `$displayDomain` مجاناً** في Walled Garden ليعمل بدون كرت.",
                    plan = CopilotCommandPlan(
                        actionType = CopilotActionType.ADD_WALLED_GARDEN,
                        titleArabic = "فتح موقع مجاناً بدون كرت (Walled Garden)",
                        explanationArabic = "سيتم إضافة النطاق `$dstHostPattern` إلى قائمة Walled Garden بصلاحية السماح الكامل دون الحاجة لتسجيل الدخول بكرت.",
                        previewCommand = "/ip hotspot walled-garden add dst-host=\"$dstHostPattern\" action=allow comment=\"SamCopilot\"",
                        apiPathSummary = "/ip/hotspot/walled-garden/add",
                        severity = CopilotCommandSeverity.STANDARD_WRITE,
                        dstHostPattern = dstHostPattern,
                        displayDomain = displayDomain
                    )
                )
            }
        }

        // 3b. VLAN & Access Point Deep Telemetry (Read-Only, Smart-Cached 25s)
        if (isVlanOverviewIntent(norm)) {
            val vlanFilter = extractVlanFilter(cleanedInput, norm)
            val plan = buildPlanForTypedTool(
                actionType = CopilotActionType.VLAN_STATUS_OVERVIEW,
                rawPrompt = cleanedInput,
                vlanFilter = vlanFilter
            )
            if (plan != null) {
                val targetLabel = if (!vlanFilter.isNullOrBlank()) " ($vlanFilter)" else ""
                return CopilotParseOutcome.CommandReady(
                    assistantSummaryArabic = "تم تجهيز استعلام **حالة الفيلانات والأكسسات والمتصلين$targetLabel** (قراءة ذكية بالكاش 25ث).",
                    plan = plan
                )
            }
        }

        // 4. Top Bandwidth Consumers
        if (isTopConsumersIntent(norm)) {
            val count = extractTopCount(cleanedInput)
            return CopilotParseOutcome.CommandReady(
                assistantSummaryArabic = "تم تجهيز استعلام استخراج **أكثر $count متصلين سحباً للسرعة والبيانات** الآن.",
                plan = CopilotCommandPlan(
                    actionType = CopilotActionType.TOP_BANDWIDTH_CONSUMERS,
                    titleArabic = "أكثر $count سحباً للسرعة والبيانات",
                    explanationArabic = "سيتم قراءة جميع الجلسات النشطة في الهوتسبوت وترتيبها تنازلياً حسب حجم الاستهلاك الفعلي لعرض أعلى $count مستخدمين.",
                    previewCommand = "/ip hotspot active print",
                    apiPathSummary = "/ip/hotspot/active/print (Top $count)",
                    severity = CopilotCommandSeverity.READ_ONLY,
                    topCount = count
                )
            )
        }

        // 5. Router Full Smart Audit (Diagnostics & Security checks)
        if (isFullAuditIntent(norm)) {
            return buildPlanForTypedTool(
                actionType = CopilotActionType.ROUTER_FULL_AUDIT,
                rawPrompt = cleanedInput
            )?.let { plan ->
                CopilotParseOutcome.CommandReady(
                    assistantSummaryArabic = "تم تجهيز **فحص الأعطال والأمان الشامل للراوتر (المهندس الذكي)**.",
                    plan = plan
                )
            } ?: buildHelpOutcome("تعذر تجهيز الفحص الشامل.")
        }

        // 5b. Router System Resource Health (CPU / RAM / Uptime)
        if (isSystemHealthIntent(norm)) {
            return CopilotParseOutcome.CommandReady(
                assistantSummaryArabic = "تم تجهيز فحص **حالة الراوتر وموارد النظام (المعالج، الذاكرة، ومدة التشغيل)**.",
                plan = CopilotCommandPlan(
                    actionType = CopilotActionType.SYSTEM_RESOURCE_HEALTH,
                    titleArabic = "فحص حالة الراوتر والموارد",
                    explanationArabic = "سيتم جلب نسبة ضغط المعالج (CPU)، الذاكرة الحرة والكلية (RAM)، إصدار RouterOS، ومدة التشغيل المتواصلة (Uptime).",
                    previewCommand = "/system resource print",
                    apiPathSummary = "/system/resource/print",
                    severity = CopilotCommandSeverity.READ_ONLY
                )
            )
        }

        // 6. Active Hotspot Users Summary (not top-N)
        if (isActiveUsersSummaryIntent(norm)) {
            return CopilotParseOutcome.CommandReady(
                assistantSummaryArabic = "تم تجهيز استعلام **عدد وتفاصيل المتصلين النشطين حالياً** في الهوتسبوت.",
                plan = CopilotCommandPlan(
                    actionType = CopilotActionType.LIST_ACTIVE_USERS_SUMMARY,
                    titleArabic = "فحص المتصلين النشطين حالياً",
                    explanationArabic = "سيتم عرض إجمالي الجلسات المتصلة حالياً وإجمالي حركة البيانات في الهوتسبوت.",
                    previewCommand = "/ip hotspot active print",
                    apiPathSummary = "/ip/hotspot/active/print",
                    severity = CopilotCommandSeverity.READ_ONLY
                )
            )
        }

        // 7. Hotspot Vouchers / Users Management (Disable, Enable, Check Balance)
        val voucherCode = extractVoucherCode(cleanedInput, norm)
        if (isVoucherIntent(norm) || voucherCode != null) {
            val isCheckBalance = matchesAny(
                norm,
                "كم باقي", "باقي", "متبقي", "رصيد", "الرصيد", "استهلاك", "الاستهلاك",
                "فحص", "افحص", "حاله", "تفاصيل", "معلومات", "متى ينتهي", "شوف",
                "balance", "status", "check", "info"
            )
            val isEnable = !isCheckBalance && matchesAny(
                norm,
                "فعل", "تفعيل", "شغل", "تشغيل", "افتح", "فتح", "اعاده تفعيل", "فك ايقاف", "enable"
            )
            val isDisable = !isCheckBalance && !isEnable && matchesAny(
                norm,
                "اوقف", "ايقاف", "وقف", "توقيف", "افصل", "فصل", "عطل", "تعطيل",
                "اقطع", "قطع", "اطرد", "طرد", "امنع", "الغي", "disable", "kick"
            )

            if (voucherCode == null) {
                return CopilotParseOutcome.ClarificationOrHelp(
                    messageArabic = "يرجى كتابة رقم أو اسم الكرت المطلوب في رسالتك، مثل:\n• `أوقف الكرت 123456`\n• `فعّل الكرت 123456`\n• `كم باقي رصيد في الكرت 8899؟`",
                    suggestedPrompts = listOf(
                        "أوقف الإنترنت عن الكرت 123456",
                        "فعّل الكرت 123456",
                        "كم باقي رصيد في الكرت 8899؟"
                    )
                )
            }

            return when {
                isEnable -> CopilotParseOutcome.CommandReady(
                    assistantSummaryArabic = "تم تجهيز أمر **تفعيل الكرت `$voucherCode`** في الهوتسبوت.",
                    plan = CopilotCommandPlan(
                        actionType = CopilotActionType.ENABLE_HOTSPOT_USER,
                        titleArabic = "تفعيل الكرت $voucherCode",
                        explanationArabic = "سيتم تفعيل حساب الكرت `$voucherCode` (`disabled=no`) ليتمكن صاحبه من تسجيل الدخول فوراً.",
                        previewCommand = "/ip hotspot user enable [find name=\"$voucherCode\"]",
                        apiPathSummary = "/ip/hotspot/user/enable",
                        severity = CopilotCommandSeverity.STANDARD_WRITE,
                        voucherCode = voucherCode
                    )
                )
                isDisable -> CopilotParseOutcome.CommandReady(
                    assistantSummaryArabic = "تم تجهيز أمر **إيقاف الكرت `$voucherCode` وفصل جلسته النشطة** فوراً.",
                    plan = CopilotCommandPlan(
                        actionType = CopilotActionType.DISABLE_HOTSPOT_USER,
                        titleArabic = "إيقاف وفصل الكرت $voucherCode",
                        explanationArabic = "سيتم تعطيل الكرت `$voucherCode` ومنع دخوله مجدداً، مع طرد الجلسة النشطة إن كان متصلاً الآن.",
                        previewCommand = "/ip hotspot user disable [find name=\"$voucherCode\"]\n/ip hotspot active remove [find user=\"$voucherCode\"]",
                        apiPathSummary = "/ip/hotspot/user/disable + active/remove",
                        severity = CopilotCommandSeverity.STANDARD_WRITE,
                        voucherCode = voucherCode
                    )
                )
                else -> CopilotParseOutcome.CommandReady(
                    assistantSummaryArabic = "تم تجهيز استعلام **رصيد وحالة الكرت `$voucherCode`**.",
                    plan = CopilotCommandPlan(
                        actionType = CopilotActionType.CHECK_HOTSPOT_USER_BALANCE,
                        titleArabic = "فحص رصيد وحالة الكرت $voucherCode",
                        explanationArabic = "سيتم عرض حالة التفعيل، الباقة، الوقت المستهلك والمتبقي، والبيانات المستهلكة والمتبقية للكرت `$voucherCode`.",
                        previewCommand = "/ip hotspot user print where name=\"$voucherCode\"\n/ip hotspot active print where user=\"$voucherCode\"",
                        apiPathSummary = "/ip/hotspot/user/print + active/print",
                        severity = CopilotCommandSeverity.READ_ONLY,
                        voucherCode = voucherCode
                    )
                )
            }
        }

        return buildHelpOutcome(
            intro = "لم أتمكن من ربط طلبك بأمر RouterOS محدد بشكل دقيق. يمكنك كتابة الطلب بأحد الصيغ التالية:"
        )
    }

    private fun buildHelpOutcome(intro: String): CopilotParseOutcome.ClarificationOrHelp {
        return CopilotParseOutcome.ClarificationOrHelp(
            messageArabic = """
                $intro
                
                * **الكروت:** `أوقف الإنترنت عن الكرت 123456` أو `فعّل الكرت 123456` أو `كم باقي رصيد في الكرت 8899؟`
                * **المواقع المجانية:** `افتح موقع su.edu.ye مجاناً` أو `خلي موقع بنك الكريمي يفتح بدون كرت` أو `احذف موقع su.edu.ye من المجاني`
                * **الفيلانات والأكسسات:** `حالة الفيلانات` أو `أكثر فيلان عليه ضغط` أو `كم متصل في فيلان 20؟`
                * **الأداء والاستهلاك:** `أكثر 5 سحباً للسرعة` أو `فحص حالة الراوتر`
                * **الماك والأمان:** `مين متصل على الماك AA:BB:CC:DD:EE:FF` أو `احظر الماك ...` أو `أعد تشغيل الراوتر`
            """.trimIndent(),
            suggestedPrompts = listOf(
                "حالة الفيلانات وضغط الشبكة",
                "أكثر فيلان عليه ضغط",
                "أكثر 5 سحباً للسرعة",
                "فحص حالة الراوتر"
            )
        )
    }

    private fun isRebootIntent(norm: String): Boolean {
        if (matchesAny(norm, "كرت", "الكرت", "كود", "ماك", "موقع")) return false
        val hasRebootVerb = matchesAny(
            norm,
            "اعد تشغيل", "اعاده تشغيل", "اعمل ريستارت", "ريستارت", "رستر", "رستره", "طف وشغل", "reboot"
        )
        val hasRouterTarget = matchesAny(norm, "راوتر", "الراوتر", "ميكروتك", "الميكروتك", "النظام", "سيستم", "الجهاز", "mikrotik")
        return hasRebootVerb && (hasRouterTarget || norm == "reboot" || norm == "ريستارت")
    }

    private fun containsMacKeyword(norm: String): Boolean =
        matchesAny(norm, "الماك", "ماك", "mac", "عنوان الماك")

    private fun isWalledGardenIntent(norm: String, extractedDomain: Pair<String, String>?): Boolean {
        val hasWalledKeyword = matchesAny(
            norm,
            "موقع", "مواقع", "مجاني", "مجانا", "بدون كرت", "دون كرت", "استثناء", "walled", "garden"
        )
        if (hasWalledKeyword) return true
        // If a known domain/alias was found AND not asking about MAC or router health
        return extractedDomain != null && !containsMacKeyword(norm)
    }

    private fun isTopConsumersIntent(norm: String): Boolean {
        val hasTop = matchesAny(norm, "اكثر", "اعلى", "اكبر", "اسرع", "top", "مين يسحب", "من يسحب", "اكثر سحب")
        val hasTraffic = matchesAny(
            norm,
            "سحب", "سحبا", "سرعه", "السرعه", "استهلاك", "استهلاكا", "نت", "النت",
            "بيانات", "ضغط", "مستهلكين", "متصلين", "bandwidth", "consumers"
        )
        val hasVoucherContext = matchesAny(norm, "كرت", "الكرت", "كود", "رصيد الكرت")
        return (hasTop && hasTraffic && !hasVoucherContext) || matchesAny(norm, "مين يسحب سرعه", "من يسحب السرعه")
    }

    private fun isFullAuditIntent(norm: String): Boolean {
        return matchesAny(
            norm,
            "فحص شامل", "فحص الاعطال", "اعطال الراوتر", "مشاكل الراوتر",
            "فحص الامان", "ثغرات الراوتر", "تقرير المهندس", "تشخيص شامل", "full audit", "router audit"
        )
    }

    private fun isSystemHealthIntent(norm: String): Boolean {
        return matchesAny(
            norm,
            "حاله الراوتر", "فحص الراوتر", "فحص حاله الراوتر", "حاله الميكروتك", "فحص الميكروتك",
            "موارد الراوتر", "المعالج", "بروسيسور", "cpu", "الرام", "رام", "ram", "uptime",
            "كم شغال الراوتر", "مده التشغيل", "اداء الراوتر", "صحه الراوتر"
        )
    }

    private fun isActiveUsersSummaryIntent(norm: String): Boolean {
        return matchesAny(
            norm,
            "كم عدد المتصلين", "عدد المتصلين", "المتصلين الان", "المتصلين حاليا",
            "اعرض المتصلين", "عرض المتصلين", "active users", "online users"
        )
    }

    private fun isVlanOverviewIntent(norm: String): Boolean {
        val mentionsVoucherAction = matchesAny(norm, "كرت", "الكرت", "كود", "بطاقه", "يوزر", "رصيد الكرت")
        if (mentionsVoucherAction) return false
        val hasVlanWord = matchesAny(
            norm,
            "فيلان", "فيلانات", "الفيلان", "الفيلانات", "vlan", "vlans",
            "اكسسات", "الاكسسات", "اكسس بوينت", "access point"
        ) || Regex("""\bap\b""", RegexOption.IGNORE_CASE).containsMatchIn(norm)
        return hasVlanWord
    }

    private fun extractVlanFilter(cleanedInput: String, norm: String): String? {
        // Explicit "فيلان 20" / "فيلان رقم 20" / "vlan 20"
        Regex("""(?i)(?:vlan|فيلان|الفيلان)\s*[:#=\-]?\s*(?:رقم\s*)?(\d{1,4})\b""")
            .find(cleanedInput)
            ?.let { return it.groupValues[1].trim() }

        // Attached token like "vlan20" or "vlan-20" or "vlan_20"
        Regex("""(?i)\bvlan[_\-]?(\d{1,4})\b""")
            .find(cleanedInput)
            ?.let { return it.groupValues[1].trim() }

        // Named ASCII VLAN token like "vlan-guest" or "فيلان Hotspot_North"
        Regex("""(?i)\bvlan[_\-]([A-Za-z0-9_\-]{2,24})\b""")
            .find(cleanedInput)
            ?.let { return it.groupValues[0].trim() }

        if (!matchesAny(norm, "فيلانات", "الفيلانات", "vlans")) {
            Regex("""(?:فيلان|الفيلان)\s+([A-Za-z][A-Za-z0-9_\-]{1,24})\b""")
                .find(cleanedInput)
                ?.let { return it.groupValues[1].trim() }
        }
        return null
    }

    fun buildPlanForTypedTool(
        actionType: CopilotActionType,
        rawPrompt: String = "",
        voucherCode: String? = null,
        domain: String? = null,
        macAddress: String? = null,
        topCount: Int = 5,
        vlanFilter: String? = null
    ): CopilotCommandPlan? {
        val cleaned = normalizeDigits(rawPrompt)
        val norm = normalizeArabicForIntent(cleaned)
        val resolvedVoucher = voucherCode?.trim()?.takeIf { it.matches(Regex("""[A-Za-z0-9_\-]{3,24}""")) }
            ?: extractVoucherCode(cleaned, norm)
        val resolvedMac = macAddress?.let { extractMacAddress(it) } ?: extractMacAddress(cleaned)
        val resolvedDomain = domain?.let { d -> extractDomainInfo(d, normalizeArabicForIntent(d)) }
            ?: extractDomainInfo(cleaned, norm)
        val safeTopCount = topCount.coerceIn(1, 50)

        return when (actionType) {
            CopilotActionType.DISABLE_HOTSPOT_USER -> {
                val code = resolvedVoucher ?: return null
                CopilotCommandPlan(
                    actionType = actionType,
                    titleArabic = "إيقاف وفصل الكرت $code",
                    explanationArabic = "سيتم تعطيل الكرت `$code` ومنع دخوله مجدداً، مع طرد الجلسة النشطة إن كان متصلاً الآن.",
                    previewCommand = "/ip hotspot user disable [find name=\"$code\"]\n/ip hotspot active remove [find user=\"$code\"]",
                    apiPathSummary = "/ip/hotspot/user/disable + active/remove",
                    severity = CopilotCommandSeverity.STANDARD_WRITE,
                    voucherCode = code
                )
            }
            CopilotActionType.ENABLE_HOTSPOT_USER -> {
                val code = resolvedVoucher ?: return null
                CopilotCommandPlan(
                    actionType = actionType,
                    titleArabic = "تفعيل الكرت $code",
                    explanationArabic = "سيتم تفعيل حساب الكرت `$code` (`disabled=no`) ليتمكن صاحبه من تسجيل الدخول فوراً.",
                    previewCommand = "/ip hotspot user enable [find name=\"$code\"]",
                    apiPathSummary = "/ip/hotspot/user/enable",
                    severity = CopilotCommandSeverity.STANDARD_WRITE,
                    voucherCode = code
                )
            }
            CopilotActionType.CHECK_HOTSPOT_USER_BALANCE -> {
                val code = resolvedVoucher ?: return null
                CopilotCommandPlan(
                    actionType = actionType,
                    titleArabic = "فحص رصيد وحالة الكرت $code",
                    explanationArabic = "سيتم عرض حالة التفعيل، الباقة، الوقت المستهلك والمتبقي، والبيانات للكرت `$code`.",
                    previewCommand = "/ip hotspot user print where name=\"$code\"\n/ip hotspot active print where user=\"$code\"",
                    apiPathSummary = "/ip/hotspot/user/print + active/print",
                    severity = CopilotCommandSeverity.READ_ONLY,
                    voucherCode = code
                )
            }
            CopilotActionType.ADD_WALLED_GARDEN -> {
                val (display, pattern) = resolvedDomain ?: return null
                CopilotCommandPlan(
                    actionType = actionType,
                    titleArabic = "فتح موقع مجاناً بدون كرت (Walled Garden)",
                    explanationArabic = "سيتم إضافة النطاق `$pattern` إلى قائمة Walled Garden بصلاحية السماح الكامل.",
                    previewCommand = "/ip hotspot walled-garden add dst-host=\"$pattern\" action=allow comment=\"SamCopilot\"",
                    apiPathSummary = "/ip/hotspot/walled-garden/add",
                    severity = CopilotCommandSeverity.STANDARD_WRITE,
                    dstHostPattern = pattern,
                    displayDomain = display
                )
            }
            CopilotActionType.REMOVE_WALLED_GARDEN -> {
                val (display, pattern) = resolvedDomain ?: return null
                CopilotCommandPlan(
                    actionType = actionType,
                    titleArabic = "إزالة موقع من القائمة المجانية",
                    explanationArabic = "سيتم البحث عن النطاق `$pattern` في Walled Garden وحذفه.",
                    previewCommand = "/ip hotspot walled-garden remove [find dst-host=\"$pattern\"]",
                    apiPathSummary = "/ip/hotspot/walled-garden/remove",
                    severity = CopilotCommandSeverity.STANDARD_WRITE,
                    dstHostPattern = pattern,
                    displayDomain = display
                )
            }
            CopilotActionType.LIST_WALLED_GARDEN -> CopilotCommandPlan(
                actionType = actionType,
                titleArabic = "عرض المواقع المجانية (Walled Garden)",
                explanationArabic = "سيتم جلب جميع النطاقات والقواعد المسموح بها في Walled Garden على الراوتر.",
                previewCommand = "/ip hotspot walled-garden print",
                apiPathSummary = "/ip/hotspot/walled-garden/print",
                severity = CopilotCommandSeverity.READ_ONLY
            )
            CopilotActionType.TOP_BANDWIDTH_CONSUMERS -> CopilotCommandPlan(
                actionType = actionType,
                titleArabic = "أكثر $safeTopCount سحباً للسرعة والبيانات",
                explanationArabic = "سيتم قراءة جميع الجلسات النشطة في الهوتسبوت وترتيبها تنازلياً حسب حجم الاستهلاك.",
                previewCommand = "/ip hotspot active print",
                apiPathSummary = "/ip/hotspot/active/print (Top $safeTopCount)",
                severity = CopilotCommandSeverity.READ_ONLY,
                topCount = safeTopCount
            )
            CopilotActionType.SYSTEM_RESOURCE_HEALTH -> CopilotCommandPlan(
                actionType = actionType,
                titleArabic = "فحص حالة الراوتر والموارد",
                explanationArabic = "سيتم جلب نسبة ضغط المعالج (CPU)، الذاكرة (RAM)، إصدار RouterOS، ومدة التشغيل.",
                previewCommand = "/system resource print",
                apiPathSummary = "/system/resource/print",
                severity = CopilotCommandSeverity.READ_ONLY
            )
            CopilotActionType.LIST_ACTIVE_USERS_SUMMARY -> CopilotCommandPlan(
                actionType = actionType,
                titleArabic = "فحص المتصلين النشطين حالياً",
                explanationArabic = "سيتم عرض إجمالي الجلسات المتصلة حالياً وإجمالي حركة البيانات في الهوتسبوت.",
                previewCommand = "/ip hotspot active print",
                apiPathSummary = "/ip/hotspot/active/print",
                severity = CopilotCommandSeverity.READ_ONLY
            )
            CopilotActionType.LOOKUP_MAC_OWNER -> {
                val mac = resolvedMac ?: return null
                CopilotCommandPlan(
                    actionType = actionType,
                    titleArabic = "فحص بيانات صاحب عنوان MAC",
                    explanationArabic = "سيتم فحص عقود DHCP وجلسات الهوتسبوت النشطة المرتبطة بالماك `$mac`.",
                    previewCommand = "/ip dhcp-server lease print where mac-address=\"$mac\"\n/ip hotspot active print where mac-address=\"$mac\"",
                    apiPathSummary = "/ip/dhcp-server/lease/print + /ip/hotspot/active/print",
                    severity = CopilotCommandSeverity.READ_ONLY,
                    macAddress = mac
                )
            }
            CopilotActionType.BLOCK_MAC_ADDRESS -> {
                val mac = resolvedMac ?: return null
                CopilotCommandPlan(
                    actionType = actionType,
                    titleArabic = "حظر جهاز عبر عنوان MAC",
                    explanationArabic = "سيتم إضافة الماك `$mac` إلى قائمة الحظر الدائمة في الهوتسبوت وفصل أي جلسة نشطة له.",
                    previewCommand = "/ip hotspot ip-binding add mac-address=$mac type=blocked comment=\"SamCopilot\"\n/ip hotspot active remove [find mac-address=\"$mac\"]",
                    apiPathSummary = "/ip/hotspot/ip-binding/add + active/remove",
                    severity = CopilotCommandSeverity.SENSITIVE_DESTRUCTIVE,
                    warningMessageArabic = "إجراء وصول حساس: سيتم منع الجهاز صاحب الماك $mac من تصفح الشبكة حتى يتم فك الحظر عنه.",
                    macAddress = mac
                )
            }
            CopilotActionType.UNBLOCK_MAC_ADDRESS -> {
                val mac = resolvedMac ?: return null
                CopilotCommandPlan(
                    actionType = actionType,
                    titleArabic = "فك حظر عنوان MAC",
                    explanationArabic = "سيتم إزالة قاعدة الحظر المرتبطة بالماك `$mac` في IP Binding.",
                    previewCommand = "/ip hotspot ip-binding remove [find mac-address=\"$mac\" type=blocked]",
                    apiPathSummary = "/ip/hotspot/ip-binding/remove",
                    severity = CopilotCommandSeverity.STANDARD_WRITE,
                    macAddress = mac
                )
            }
            CopilotActionType.REBOOT_ROUTER -> CopilotCommandPlan(
                actionType = actionType,
                titleArabic = "إعادة تشغيل الراوتر بالكامل",
                explanationArabic = "سيقوم هذا الأمر بإرسال إشارة إعادة تشغيل فورية لنظام RouterOS (متوافق مع v6 و v7).",
                previewCommand = "/system reboot",
                apiPathSummary = "/system/reboot",
                severity = CopilotCommandSeverity.SENSITIVE_DESTRUCTIVE,
                warningMessageArabic = "تحذير حساس: إعادة التشغيل ستقطع الاتصال مؤقتاً عن جميع المشتركين المتصلين لمدة 30 إلى 60 ثانية."
            )
            CopilotActionType.ROUTER_FULL_AUDIT -> CopilotCommandPlan(
                actionType = actionType,
                titleArabic = "فحص الأعطال والأمان الشامل (المهندس الذكي)",
                explanationArabic = "سيتم فحص الموارد، الكروت المستنفدة، الخدمات غير الآمنة (Telnet/FTP)، الساعة، ورادار DHCP والشبكات الدخيلة (قراءة فقط).",
                previewCommand = "/system resource print\n/ip service print\n/system ntp client print\n/ip dhcp-server alert print",
                apiPathSummary = "MikrotikSmartEngineerService.runHealthAudit()",
                severity = CopilotCommandSeverity.READ_ONLY
            )
            CopilotActionType.VLAN_STATUS_OVERVIEW -> {
                val resolvedFilter = vlanFilter?.trim()?.takeIf { it.isNotBlank() }
                    ?: extractVlanFilter(cleaned, norm)
                val filterSuffix = resolvedFilter?.let { " — تصفية: `$it`" }.orEmpty()
                CopilotCommandPlan(
                    actionType = actionType,
                    titleArabic = if (resolvedFilter != null) {
                        "فحص تفاصيل الفيلان ($resolvedFilter)"
                    } else {
                        "فحص حالة الفيلانات والأكسسات والمتصلين"
                    },
                    explanationArabic = "سيتم قراءة حالة واجهات VLAN، حجم السحب والرفع (TX/RX)، مدة التشغيل، وعدد المتصلين الفعليين بدقة (Hotspot حصرياً لفيلانات الهوتسبوت، والنشط لحظياً للفيلانات المباشرة بدون تكرار MAC) عبر الكاش الذكي (25ث)$filterSuffix.",
                    previewCommand = "/interface vlan print\n/interface print\n/ip hotspot active print\n/interface bridge host print\n/ip dhcp-server lease print",
                    apiPathSummary = "VlanTelemetryService.getOrFetchSnapshot(25s Cache)",
                    severity = CopilotCommandSeverity.READ_ONLY,
                    vlanFilter = resolvedFilter
                )
            }
        }
    }

    private fun isVoucherIntent(norm: String): Boolean {
        return matchesAny(
            norm,
            "كرت", "الكرت", "كود", "الكود", "بطاقه", "يوزر", "رصيد", "باقي",
            "استهلاك", "افصل", "اوقف", "ايقاف", "عطل", "تعطيل", "فعل", "تفعيل",
            "شغل", "disable", "enable", "voucher", "hotspot user"
        )
    }

    private fun extractMacAddress(input: String): String? {
        MAC_COLON_OR_DASH_REGEX.find(input)?.let { match ->
            return match.value.replace('-', ':').uppercase()
        }
        MAC_CISCO_DOT_REGEX.find(input)?.let { match ->
            val rawHex = match.value.replace(".", "").uppercase()
            return rawHex.chunked(2).joinToString(":")
        }
        return null
    }

    private fun extractDomainInfo(rawInput: String, norm: String): Pair<String, String>? {
        for ((aliases, domainPair) in KNOWN_SITE_ALIASES) {
            if (aliases.any { alias -> norm.contains(normalizeArabicForIntent(alias)) }) {
                return domainPair
            }
        }
        val matches = DOMAIN_OR_URL_REGEX.findAll(rawInput).toList()
        for (match in matches) {
            val candidate = match.groupValues.getOrNull(1)?.trim()?.trim('*', '.', '/', '"', '\'') ?: continue
            if (candidate.isBlank() || IP_V4_REGEX.matches(candidate)) continue
            if (MAC_CISCO_DOT_REGEX.matches(candidate)) continue
            val lower = candidate.lowercase()
            val dstPattern = "*$lower*"
            return lower to dstPattern
        }
        return null
    }

    private fun extractTopCount(input: String): Int {
        val match = NUMBER_TOKEN_REGEX.find(input) ?: return 5
        val value = match.groupValues[1].toIntOrNull() ?: return 5
        return value.coerceIn(1, 50)
    }

    private fun extractVoucherCode(cleanedInput: String, norm: String): String? {
        // Strip MAC addresses and domains so their hex/numbers are not misread as voucher codes
        var scrubbed = cleanedInput
        extractMacAddress(cleanedInput)?.let { mac ->
            scrubbed = scrubbed.replace(mac, " ", ignoreCase = true)
                .replace(mac.replace(':', '-'), " ", ignoreCase = true)
        }
        scrubbed = DOMAIN_OR_URL_REGEX.replace(scrubbed, " ")

        val keywordMatch = VOUCHER_AFTER_KEYWORD_REGEX.find(scrubbed)
        if (keywordMatch != null) {
            val candidate = keywordMatch.groupValues[1].trim()
            if (candidate.lowercase() !in STOP_CODE_WORDS) {
                return candidate
            }
        }

        // Fallback: any standalone numeric/alphanumeric code token >= 3 digits/chars
        val tokens = STANDALONE_VOUCHER_CODE_REGEX.findAll(scrubbed)
            .map { it.groupValues[1].trim() }
            .filter { token ->
                val lower = token.lowercase()
                lower !in STOP_CODE_WORDS && token.any { it.isDigit() }
            }
            .toList()

        if (tokens.isNotEmpty()) {
            return tokens.first()
        }

        // Allow 3-digit pure numeric codes after Arabic stripping if explicitly mentioning voucher
        if (matchesAny(norm, "كرت", "الكرت", "كود", "يوزر")) {
            val shortNum = Regex("""\b(\d{3,20})\b""").find(scrubbed)
            if (shortNum != null) return shortNum.groupValues[1]
        }
        return null
    }

    private fun matchesAny(normText: String, vararg phrases: String): Boolean {
        return phrases.any { phrase ->
            val p = normalizeArabicForIntent(phrase)
            normText.contains(p)
        }
    }

    internal fun normalizeDigits(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    internal fun normalizeArabicForIntent(text: String): String {
        val withAsciiDigits = normalizeDigits(text).lowercase()
        val sb = StringBuilder(withAsciiDigits.length)
        for (ch in withAsciiDigits) {
            when (ch) {
                'أ', 'إ', 'آ' -> sb.append('ا')
                'ة' -> sb.append('ه')
                'ى' -> sb.append('ي')
                in '\u064B'..'\u065F', '\u0670', 'ـ' -> Unit // strip Arabic diacritics & tatweel
                '؟', '?', '!', '،', ',', '"', '\'', '`' -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("""\s+"""), " ").trim()
    }
}
