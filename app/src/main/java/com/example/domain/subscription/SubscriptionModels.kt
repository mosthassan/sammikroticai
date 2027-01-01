package com.example.domain.subscription

import androidx.annotation.Keep
import org.json.JSONArray
import org.json.JSONObject

/**
 * Subscription Tiers for SamMikrotik ISP Financial Management.
 * Preserves backward compatibility with FREE and PRO while adding ENTERPRISE.
 */
enum class SubscriptionTier(val titleAr: String, val badge: String, val shortBadgeAr: String) {
    FREE("الخطة المجانية (Starter)", "FREE", "مجاني"),
    PRO("الباقة الاحترافية (Pro ISP)", "PRO", "Pro"),
    ENTERPRISE("الباقة الشاملة Pro Max", "ENTERPRISE", "Pro Max");

    val isPaidTier: Boolean
        get() = this == PRO || this == ENTERPRISE
}

enum class BillingCycle(val months: Int, val titleAr: String, val discountBadgeAr: String?) {
    QUARTERLY_3M(3, "3 شهور", null),
    SEMESTER_6M(6, "6 شهور", "وفّر 15%"),
    ANNUAL_12M(12, "12 شهراً", "الأفضل قيمة")
}

enum class PricingCurrency(val code: String, val symbolAr: String, val nameAr: String) {
    SAR("SAR", "ر.س", "ريال سعودي"),
    USD("USD", "$", "دولار أمريكي"),
    YER("YER", "ر.ي", "ريال يمني");

    companion object {
        fun fromCode(code: String?): PricingCurrency {
            return entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: SAR
        }
    }
}

/**
 * Capability matrix resolved per tier and active temporary/grace states.
 */
data class TierEntitlements(
    val effectiveTier: SubscriptionTier,
    val maxMonthlyInvoices: Int,
    val maxDevices: Int,
    val maxAgents: Int,
    val maxFreeSpectrumScans: Int,
    val hasWatermark: Boolean,
    val hasAutoCloudBackup: Boolean,
    val hasAdvancedFinancialReports: Boolean,
    val hasRemoteRouterAccess: Boolean = false
) {
    val isUnlimitedInvoices: Boolean get() = maxMonthlyInvoices == Int.MAX_VALUE
    val isUnlimitedDevices: Boolean get() = maxDevices == Int.MAX_VALUE
    val isUnlimitedAgents: Boolean get() = maxAgents == Int.MAX_VALUE

    companion object {
        fun forState(
            tier: SubscriptionTier,
            isActivePaidOrTrialOrGrace: Boolean,
            isEmergencyInvoiceExtensionActive: Boolean
        ): TierEntitlements {
            val resolvedTier = if (isActivePaidOrTrialOrGrace && tier == SubscriptionTier.FREE) {
                SubscriptionTier.PRO
            } else if (!isActivePaidOrTrialOrGrace) {
                SubscriptionTier.FREE
            } else {
                tier
            }

            return when (resolvedTier) {
                SubscriptionTier.ENTERPRISE -> TierEntitlements(
                    effectiveTier = SubscriptionTier.ENTERPRISE,
                    maxMonthlyInvoices = Int.MAX_VALUE,
                    maxDevices = Int.MAX_VALUE,
                    maxAgents = Int.MAX_VALUE,
                    maxFreeSpectrumScans = Int.MAX_VALUE,
                    hasWatermark = false,
                    hasAutoCloudBackup = true,
                    hasAdvancedFinancialReports = true,
                    hasRemoteRouterAccess = true
                )
                SubscriptionTier.PRO -> TierEntitlements(
                    effectiveTier = SubscriptionTier.PRO,
                    maxMonthlyInvoices = Int.MAX_VALUE,
                    maxDevices = Int.MAX_VALUE,
                    maxAgents = SubscriptionLimits.PRO_MAX_AGENTS,
                    maxFreeSpectrumScans = Int.MAX_VALUE,
                    hasWatermark = false,
                    hasAutoCloudBackup = true,
                    hasAdvancedFinancialReports = false,
                    hasRemoteRouterAccess = false
                )
                SubscriptionTier.FREE -> TierEntitlements(
                    effectiveTier = SubscriptionTier.FREE,
                    maxMonthlyInvoices = if (isEmergencyInvoiceExtensionActive) {
                        Int.MAX_VALUE
                    } else {
                        SubscriptionLimits.FREE_MAX_MONTHLY_INVOICES
                    },
                    maxDevices = SubscriptionLimits.FREE_MAX_DEVICES,
                    maxAgents = SubscriptionLimits.FREE_MAX_AGENTS,
                    maxFreeSpectrumScans = SubscriptionLimits.FREE_MAX_SPECTRUM_SCANS,
                    hasWatermark = true,
                    hasAutoCloudBackup = false,
                    hasAdvancedFinancialReports = false,
                    hasRemoteRouterAccess = false
                )
            }
        }
    }
}

/**
 * Constants governing Freemium limits, grace windows, and default pricing.
 */
object SubscriptionLimits {
    const val FREE_MAX_MONTHLY_INVOICES = 150
    const val FREE_MAX_INVOICES = FREE_MAX_MONTHLY_INVOICES
    const val FREE_MAX_DEVICES = 3
    const val FREE_MAX_AGENTS = 1
    const val PRO_MAX_AGENTS = 10
    const val FREE_MAX_SPECTRUM_SCANS = 3

    const val PRO_TRIAL_DAYS = 7
    const val EMERGENCY_EXTENSION_HOURS = 48
    const val OFFLINE_GRACE_DAYS = 7
    const val TEMP_RECEIPT_HOURS = 24
    const val CAPACITY_WARNING_PERCENT = 80

    const val WATERMARK_TEXT_AR = "تم الإصدار عبر SamMikrotik"

    const val ACTIVATION_WHATSAPP_NUMBER = "770446040"
    const val ACTIVATION_WHATSAPP_MESSAGE_AR =
        "للتفعيل راسلنا وتساب على الرقم 770446040"
    const val LIMIT_EXCEEDED_MESSAGE_AR =
        "وصلت إلى الحد الشهري للخطة المجانية (150 فاتورة/شهر، 3 أجهزة، 1 وكيل). يمكنك تفعيل تمديد طوارئ 48 ساعة أو الترقية للاستمرار.\n$ACTIVATION_WHATSAPP_MESSAGE_AR"
    const val DEVICE_LIMIT_EXCEEDED_MESSAGE_AR =
        "وصلت إلى حد الأجهزة في الخطة المجانية (3 أجهزة). يرجى ترقية اشتراكك لإضافة أجهزة غير محدودة."
    const val AGENT_LIMIT_EXCEEDED_MESSAGE_AR =
        "وصلت إلى الحد الأقصى للوكلاء والموزعين في باقتك الحالية. يرجى ترقية الاشتراك لإضافة المزيد من الوكلاء."
    const val WIFI_SPECTRUM_LOCKED_MESSAGE_AR =
        "استهلكت الفحوصات المجانية (3 فحوصات) لمحلل طيف الواي فاي. فعّل تجربة Pro المجانية لمدة 7 أيام أو قم بالترقية لفتح التحليل الكامل.\n$ACTIVATION_WHATSAPP_MESSAGE_AR"
    const val REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR =
        "ميزة ربط الراوتر والدخول عن بُعد عبر النفق السحابي حصرية لمشتركي الباقة الشاملة Pro Max فقط. يرجى الترقية إلى الباقة الشاملة Pro Max للمتابعة."

    fun buildActivationWhatsAppMessage(hardwareDeviceId: String): String {
        return "مرحباً، أود تفعيل ترخيص تطبيق SamMikrotik.\nمعرف جهازي:\n$hardwareDeviceId"
    }

    /**
     * Primary cloud activation WhatsApp message prioritizing Google Account Email + UID + Network Name,
     * with Hardware Device ID included only as secondary reference.
     */
    fun buildActivationWhatsAppMessage(
        userEmail: String,
        userUid: String,
        networkName: String = "",
        hardwareDeviceId: String = "",
        planSummary: String = ""
    ): String = buildString {
        append("مرحباً، أود تفعيل اشتراك تطبيق SamMikrotik:\n")
        val cleanEmail = userEmail.trim()
        val cleanUid = userUid.trim()
        val cleanNetwork = networkName.trim()
        val cleanHw = hardwareDeviceId.trim()
        val cleanPlan = planSummary.trim()
        if (cleanEmail.isNotBlank()) {
            append("• البريد الإلكتروني (Google): $cleanEmail\n")
        }
        if (cleanUid.isNotBlank()) {
            append("• معرف الحساب (UID): $cleanUid\n")
        }
        if (cleanNetwork.isNotBlank()) {
            append("• اسم الشبكة: $cleanNetwork\n")
        }
        if (cleanPlan.isNotBlank()) {
            append("• الباقة المطلوبة: $cleanPlan\n")
        }
        if (cleanHw.isNotBlank()) {
            append("• معرف الجهاز (مرجعي): $cleanHw")
        }
    }.trim()
}

/**
 * Dynamic transfer/payment method configured in Firestore (app_config/subscription_settings).
 */
@Keep
data class PaymentMethodConfig(
    val id: String,
    val providerName: String,
    val recipientName: String,
    val accountNumber: String,
    val currency: String = "SAR",
    val notes: String = "",
    val isActive: Boolean = true
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "providerName" to providerName,
        "recipientName" to recipientName,
        "accountNumber" to accountNumber,
        "currency" to currency,
        "notes" to notes,
        "isActive" to isActive
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("providerName", providerName)
        put("recipientName", recipientName)
        put("accountNumber", accountNumber)
        put("currency", currency)
        put("notes", notes)
        put("isActive", isActive)
    }

    companion object {
        fun fromMap(map: Map<String, Any?>): PaymentMethodConfig? {
            val provider = map["providerName"]?.toString()?.trim().orEmpty()
            val account = map["accountNumber"]?.toString()?.trim().orEmpty()
            if (provider.isBlank() || account.isBlank()) return null
            val id = map["id"]?.toString()?.takeIf { it.isNotBlank() } ?: "${provider}_${account}".hashCode().toString()
            return PaymentMethodConfig(
                id = id,
                providerName = provider,
                recipientName = map["recipientName"]?.toString()?.trim().orEmpty(),
                accountNumber = account,
                currency = map["currency"]?.toString()?.trim()?.ifBlank { "SAR" } ?: "SAR",
                notes = map["notes"]?.toString()?.trim().orEmpty(),
                isActive = (map["isActive"] as? Boolean) ?: true
            )
        }

        fun fromJson(json: JSONObject): PaymentMethodConfig? {
            val provider = json.optString("providerName", "").trim()
            val account = json.optString("accountNumber", "").trim()
            if (provider.isBlank() || account.isBlank()) return null
            return PaymentMethodConfig(
                id = json.optString("id", "").ifBlank { "${provider}_${account}".hashCode().toString() },
                providerName = provider,
                recipientName = json.optString("recipientName", ""),
                accountNumber = account,
                currency = json.optString("currency", "SAR").ifBlank { "SAR" },
                notes = json.optString("notes", ""),
                isActive = json.optBoolean("isActive", true)
            )
        }
    }
}

/**
 * Dynamic subscription prices (in whole SAR), FX conversion integer micros, and transfer methods.
 * Synced from Firestore app_config/subscription_settings and cached locally offline.
 */
@Keep
data class DynamicSubscriptionConfig(
    val pro3mSar: Long = 29L,
    val pro6mSar: Long = 49L,
    val pro12mSar: Long = 89L,
    val enterprise3mSar: Long = 59L,
    val enterprise6mSar: Long = 99L,
    val enterprise12mSar: Long = 179L,
    // Fixed-point micros relative to 1 SAR (e.g., 266_667 = ~0.27 USD/SAR, 140_000_000 = 140 YER/SAR)
    val usdPerSarMicros: Long = 266_667L,
    val yerPerSarMicros: Long = 140_000_000L,
    val paymentMethods: List<PaymentMethodConfig> = defaultMethods(),
    val resellerCommissionMinPercent: Int = 20,
    val resellerCommissionMaxPercent: Int = 30,
    val consultationEnabled: Boolean = true,
    val consultationWhatsAppNumber: String = SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER,
    val updatedAtEpochMs: Long = 0L
) {
    fun priceInSar(tier: SubscriptionTier, cycle: BillingCycle): Long {
        return when (tier) {
            SubscriptionTier.FREE -> 0L
            SubscriptionTier.PRO -> when (cycle) {
                BillingCycle.QUARTERLY_3M -> pro3mSar
                BillingCycle.SEMESTER_6M -> pro6mSar
                BillingCycle.ANNUAL_12M -> pro12mSar
            }
            SubscriptionTier.ENTERPRISE -> when (cycle) {
                BillingCycle.QUARTERLY_3M -> enterprise3mSar
                BillingCycle.SEMESTER_6M -> enterprise6mSar
                BillingCycle.ANNUAL_12M -> enterprise12mSar
            }
        }
    }

    fun priceInCurrency(tier: SubscriptionTier, cycle: BillingCycle, currency: PricingCurrency): Long {
        val sar = priceInSar(tier, cycle)
        if (sar <= 0L) return 0L
        return convertFromSar(sar, currency)
    }

    fun convertFromSar(amountSar: Long, currency: PricingCurrency): Long {
        return when (currency) {
            PricingCurrency.SAR -> amountSar
            PricingCurrency.USD -> ((amountSar * usdPerSarMicros) + 500_000L) / 1_000_000L
            PricingCurrency.YER -> ((amountSar * yerPerSarMicros) + 500_000L) / 1_000_000L
        }
    }

    fun formatPrice(tier: SubscriptionTier, cycle: BillingCycle, currency: PricingCurrency): String {
        val value = priceInCurrency(tier, cycle, currency)
        return when (currency) {
            PricingCurrency.SAR -> "$value ر.س"
            PricingCurrency.USD -> "$$value"
            PricingCurrency.YER -> "${java.text.NumberFormat.getIntegerInstance(java.util.Locale.US).format(value)} ر.ي"
        }
    }

    fun savingsPercent(tier: SubscriptionTier, cycle: BillingCycle): Int {
        if (cycle == BillingCycle.QUARTERLY_3M || tier == SubscriptionTier.FREE) return 0
        val baseQuarterly = priceInSar(tier, BillingCycle.QUARTERLY_3M).coerceAtLeast(1L)
        val equivalentBase = baseQuarterly * (cycle.months / 3L)
        val actual = priceInSar(tier, cycle)
        if (actual >= equivalentBase || equivalentBase <= 0L) return 0
        return (((equivalentBase - actual) * 100L) / equivalentBase).toInt()
    }

    fun toMap(): Map<String, Any?> = mapOf(
        "pro3mSar" to pro3mSar,
        "pro6mSar" to pro6mSar,
        "pro12mSar" to pro12mSar,
        "enterprise3mSar" to enterprise3mSar,
        "enterprise6mSar" to enterprise6mSar,
        "enterprise12mSar" to enterprise12mSar,
        "usdPerSarMicros" to usdPerSarMicros,
        "yerPerSarMicros" to yerPerSarMicros,
        "paymentMethods" to paymentMethods.map { it.toMap() },
        "resellerCommissionMinPercent" to resellerCommissionMinPercent.coerceIn(1, 90),
        "resellerCommissionMaxPercent" to resellerCommissionMaxPercent.coerceIn(
            resellerCommissionMinPercent.coerceIn(1, 90),
            90
        ),
        "consultationEnabled" to consultationEnabled,
        "consultationWhatsAppNumber" to consultationWhatsAppNumber.trim()
            .ifBlank { SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER },
        "updatedAtEpochMs" to System.currentTimeMillis()
    )

    fun toJsonString(): String = JSONObject().apply {
        put("pro3mSar", pro3mSar)
        put("pro6mSar", pro6mSar)
        put("pro12mSar", pro12mSar)
        put("enterprise3mSar", enterprise3mSar)
        put("enterprise6mSar", enterprise6mSar)
        put("enterprise12mSar", enterprise12mSar)
        put("usdPerSarMicros", usdPerSarMicros)
        put("yerPerSarMicros", yerPerSarMicros)
        put("resellerCommissionMinPercent", resellerCommissionMinPercent)
        put("resellerCommissionMaxPercent", resellerCommissionMaxPercent)
        put("consultationEnabled", consultationEnabled)
        put(
            "consultationWhatsAppNumber",
            consultationWhatsAppNumber.trim().ifBlank { SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER }
        )
        put("updatedAtEpochMs", updatedAtEpochMs)
        val arr = JSONArray()
        paymentMethods.forEach { arr.put(it.toJson()) }
        put("paymentMethods", arr)
    }.toString()

    companion object {
        fun defaultMethods(): List<PaymentMethodConfig> = listOf(
            PaymentMethodConfig(
                id = "kuraimi_default",
                providerName = "بنك الكريمي الإسلامي",
                recipientName = "إدارة SamMikrotik",
                accountNumber = "770446040",
                currency = "YER",
                notes = "حوّل عبر حساب الكريمي أو شبكة حاسب وأرفق صورة السند هنا.",
                isActive = true
            ),
            PaymentMethodConfig(
                id = "jawali_default",
                providerName = "محفظة جوالي / كاش",
                recipientName = "إدارة SamMikrotik",
                accountNumber = "770446040",
                currency = "SAR",
                notes = "أرفق إشعار التحويل وسيتم التفعيل الفوري المؤقت لمدة 24 ساعة تلقائياً.",
                isActive = true
            )
        )

        fun defaultFallback(): DynamicSubscriptionConfig = DynamicSubscriptionConfig()

        fun fromMap(map: Map<String, Any?>): DynamicSubscriptionConfig {
            val rawMethods = (map["paymentMethods"] as? List<*>)
                ?.mapNotNull { item ->
                    @Suppress("UNCHECKED_CAST")
                    (item as? Map<String, Any?>)?.let { PaymentMethodConfig.fromMap(it) }
                }.orEmpty()
            val minComm = (map["resellerCommissionMinPercent"] as? Number)?.toInt()?.coerceIn(1, 90) ?: 20
            val maxComm = (map["resellerCommissionMaxPercent"] as? Number)?.toInt()?.coerceIn(minComm, 90) ?: maxOf(minComm, 30)
            return DynamicSubscriptionConfig(
                pro3mSar = (map["pro3mSar"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 29L,
                pro6mSar = (map["pro6mSar"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 49L,
                pro12mSar = (map["pro12mSar"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 89L,
                enterprise3mSar = (map["enterprise3mSar"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 59L,
                enterprise6mSar = (map["enterprise6mSar"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 99L,
                enterprise12mSar = (map["enterprise12mSar"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 179L,
                usdPerSarMicros = (map["usdPerSarMicros"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 266_667L,
                yerPerSarMicros = (map["yerPerSarMicros"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 140_000_000L,
                paymentMethods = if (rawMethods.isNotEmpty()) rawMethods else defaultMethods(),
                resellerCommissionMinPercent = minComm,
                resellerCommissionMaxPercent = maxComm,
                consultationEnabled = (map["consultationEnabled"] as? Boolean) ?: true,
                consultationWhatsAppNumber = (map["consultationWhatsAppNumber"] as? String)
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER,
                updatedAtEpochMs = (map["updatedAtEpochMs"] as? Number)?.toLong() ?: 0L
            )
        }

        fun fromJsonString(jsonStr: String?): DynamicSubscriptionConfig {
            if (jsonStr.isNullOrBlank()) return defaultFallback()
            return runCatching {
                val json = JSONObject(jsonStr)
                val arr = json.optJSONArray("paymentMethods")
                val methods = buildList {
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.let { obj ->
                                PaymentMethodConfig.fromJson(obj)?.let { add(it) }
                            }
                        }
                    }
                }
                val minComm = json.optInt("resellerCommissionMinPercent", 20).coerceIn(1, 90)
                val maxComm = json.optInt("resellerCommissionMaxPercent", maxOf(minComm, 30)).coerceIn(minComm, 90)
                val consultPhone = json.optString("consultationWhatsAppNumber", "")
                    .trim()
                    .ifBlank { SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER }
                DynamicSubscriptionConfig(
                    pro3mSar = json.optLong("pro3mSar", 29L).takeIf { it > 0L } ?: 29L,
                    pro6mSar = json.optLong("pro6mSar", 49L).takeIf { it > 0L } ?: 49L,
                    pro12mSar = json.optLong("pro12mSar", 89L).takeIf { it > 0L } ?: 89L,
                    enterprise3mSar = json.optLong("enterprise3mSar", 59L).takeIf { it > 0L } ?: 59L,
                    enterprise6mSar = json.optLong("enterprise6mSar", 99L).takeIf { it > 0L } ?: 99L,
                    enterprise12mSar = json.optLong("enterprise12mSar", 179L).takeIf { it > 0L } ?: 179L,
                    usdPerSarMicros = json.optLong("usdPerSarMicros", 266_667L).takeIf { it > 0L } ?: 266_667L,
                    yerPerSarMicros = json.optLong("yerPerSarMicros", 140_000_000L).takeIf { it > 0L } ?: 140_000_000L,
                    paymentMethods = if (methods.isNotEmpty()) methods else defaultMethods(),
                    resellerCommissionMinPercent = minComm,
                    resellerCommissionMaxPercent = maxComm,
                    consultationEnabled = json.optBoolean("consultationEnabled", true),
                    consultationWhatsAppNumber = consultPhone,
                    updatedAtEpochMs = json.optLong("updatedAtEpochMs", 0L)
                )
            }.getOrDefault(defaultFallback())
        }
    }
}

/**
 * Manual transfer activation request stored in Firestore `subscription_requests/{requestId}`.
 */
data class SubscriptionRequest(
    val id: String,
    val userId: String,
    val userEmail: String,
    val hardwareDeviceId: String,
    val customerName: String,
    val requestedTier: SubscriptionTier,
    val durationMonths: Int,
    val currencyCode: String,
    val expectedAmount: Long,
    val paymentMethodId: String,
    val paymentMethodName: String,
    val senderReference: String = "",
    val receiptImageBase64: String = "",
    val status: String = STATUS_PENDING, // PENDING, APPROVED, REJECTED
    val rejectionReason: String = "",
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val reviewedAtEpochMs: Long? = null,
    val reviewedBy: String = ""
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "userId" to userId,
        "userEmail" to userEmail,
        "hardwareDeviceId" to hardwareDeviceId,
        "customerName" to customerName,
        "requestedTier" to requestedTier.name,
        "durationMonths" to durationMonths,
        "currencyCode" to currencyCode,
        "expectedAmount" to expectedAmount,
        "paymentMethodId" to paymentMethodId,
        "paymentMethodName" to paymentMethodName,
        "senderReference" to senderReference,
        "receiptImageBase64" to receiptImageBase64,
        "status" to status,
        "rejectionReason" to rejectionReason,
        "createdAtEpochMs" to createdAtEpochMs,
        "reviewedAtEpochMs" to (reviewedAtEpochMs ?: 0L),
        "reviewedBy" to reviewedBy
    )

    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_APPROVED = "APPROVED"
        const val STATUS_REJECTED = "REJECTED"

        fun fromMap(docId: String, map: Map<String, Any?>): SubscriptionRequest {
            val tierStr = map["requestedTier"]?.toString() ?: SubscriptionTier.PRO.name
            val tier = runCatching { SubscriptionTier.valueOf(tierStr) }.getOrDefault(SubscriptionTier.PRO)
            val reviewedAtRaw = (map["reviewedAtEpochMs"] as? Number)?.toLong() ?: 0L
            return SubscriptionRequest(
                id = map["id"]?.toString()?.takeIf { it.isNotBlank() } ?: docId,
                userId = map["userId"]?.toString().orEmpty(),
                userEmail = map["userEmail"]?.toString().orEmpty(),
                hardwareDeviceId = map["hardwareDeviceId"]?.toString().orEmpty(),
                customerName = map["customerName"]?.toString().orEmpty(),
                requestedTier = tier,
                durationMonths = (map["durationMonths"] as? Number)?.toInt() ?: 3,
                currencyCode = map["currencyCode"]?.toString() ?: "SAR",
                expectedAmount = (map["expectedAmount"] as? Number)?.toLong() ?: 0L,
                paymentMethodId = map["paymentMethodId"]?.toString().orEmpty(),
                paymentMethodName = map["paymentMethodName"]?.toString().orEmpty(),
                senderReference = map["senderReference"]?.toString().orEmpty(),
                receiptImageBase64 = map["receiptImageBase64"]?.toString().orEmpty(),
                status = map["status"]?.toString()?.ifBlank { STATUS_PENDING } ?: STATUS_PENDING,
                rejectionReason = map["rejectionReason"]?.toString().orEmpty(),
                createdAtEpochMs = (map["createdAtEpochMs"] as? Number)?.toLong() ?: 0L,
                reviewedAtEpochMs = if (reviewedAtRaw > 0L) reviewedAtRaw else null,
                reviewedBy = map["reviewedBy"]?.toString().orEmpty()
            )
        }
    }
}

/**
 * Snapshot of current subscription state.
 */
data class SubscriptionStatus(
    val tier: SubscriptionTier = SubscriptionTier.FREE,
    val isActive: Boolean = true,
    val isPro: Boolean = false,
    val expirationEpochMs: Long? = null, // null means lifetime or not applicable
    val activationKey: String? = null,
    val hardwareDeviceId: String = "",
    val issuedAtEpochMs: Long? = null,
    val customerName: String? = null,
    val isTrial: Boolean = false,
    val isGracePeriod: Boolean = false,
    val gracePeriodEndsAtMs: Long? = null,
    val isEmergencyExtensionActive: Boolean = false,
    val emergencyExtensionEndsAtMs: Long? = null,
    val isTempReceiptActive: Boolean = false,
    val tempReceiptEndsAtMs: Long? = null,
    val hasUsedTrial: Boolean = false,
    val hasUsedEmergencyExtensionThisMonth: Boolean = false,
    val freeSpectrumScansRemaining: Int = SubscriptionLimits.FREE_MAX_SPECTRUM_SCANS,
    val lastVerifiedEpochMs: Long = 0L,
    val clockTamperingDetected: Boolean = false
) {
    val isLifetime: Boolean
        get() = isPro && !isTrial && !isGracePeriod && !isTempReceiptActive &&
            (expirationEpochMs == null || expirationEpochMs <= 0L)

    val isExpired: Boolean
        get() {
            if (!isPro) return false
            if (isLifetime) return false
            if (isGracePeriod) {
                val graceEnd = gracePeriodEndsAtMs ?: return true
                return effectiveNowMs() > graceEnd
            }
            val expiry = expirationEpochMs ?: return false
            return effectiveNowMs() > expiry
        }

    val entitlements: TierEntitlements
        get() = TierEntitlements.forState(
            tier = tier,
            isActivePaidOrTrialOrGrace = isPro && !isExpired,
            isEmergencyInvoiceExtensionActive = isEmergencyExtensionActive &&
                (emergencyExtensionEndsAtMs == null || effectiveNowMs() <= emergencyExtensionEndsAtMs)
        )

    val remainingDays: Long?
        get() {
            if (!isPro || isLifetime) return null
            val targetMs = if (isGracePeriod) gracePeriodEndsAtMs else expirationEpochMs
            val expiry = targetMs ?: return null
            val diff = expiry - effectiveNowMs()
            return if (diff > 0L) ((diff + (24L * 60 * 60 * 1000L - 1L)) / (24L * 60 * 60 * 1000L)) else 0L
        }

    val badgeLabelAr: String
        get() = when {
            isGracePeriod && !isExpired -> "فترة سماح (${remainingDays ?: 0}ي)"
            isTempReceiptActive && !isExpired -> "تفعيل مؤقت 24س"
            isTrial && !isExpired -> if (tier == SubscriptionTier.ENTERPRISE) {
                "تجربة Pro Max (${remainingDays ?: 0} يوم)"
            } else {
                "تجربة Pro (${remainingDays ?: 0} يوم)"
            }
            isPro && !isExpired -> tier.shortBadgeAr
            else -> SubscriptionTier.FREE.shortBadgeAr
        }

    private fun effectiveNowMs(): Long = maxOf(System.currentTimeMillis(), lastVerifiedEpochMs)
}

/**
 * Decoded payload of an offline license token.
 */
data class LicenseTokenPayload(
    val deviceId: String,
    val tier: SubscriptionTier,
    val expirationEpochMs: Long?, // -1 or null for lifetime
    val issuedAtEpochMs: Long,
    val customerName: String = "",
    val issuer: String = "SamMikrotik License Authority"
) {
    fun toJsonString(): String {
        val json = JSONObject()
        json.put("deviceId", deviceId)
        json.put("tier", tier.name)
        json.put("expirationEpochMs", expirationEpochMs ?: -1L)
        json.put("issuedAtEpochMs", issuedAtEpochMs)
        json.put("customerName", customerName)
        json.put("issuer", issuer)
        return json.toString()
    }

    companion object {
        fun fromJsonString(jsonStr: String): LicenseTokenPayload {
            val json = JSONObject(jsonStr)
            val tierStr = json.optString("tier", SubscriptionTier.FREE.name)
            val tier = runCatching { SubscriptionTier.valueOf(tierStr) }.getOrDefault(SubscriptionTier.FREE)
            val expiry = json.optLong("expirationEpochMs", -1L)
            return LicenseTokenPayload(
                deviceId = json.optString("deviceId"),
                tier = tier,
                expirationEpochMs = if (expiry > 0L) expiry else null,
                issuedAtEpochMs = json.optLong("issuedAtEpochMs", System.currentTimeMillis()),
                customerName = json.optString("customerName", ""),
                issuer = json.optString("issuer", "SamMikrotik License Authority")
            )
        }
    }
}

// =========================================================================
// App Reseller & Activation Vouchers System Models
// =========================================================================

@Keep
enum class ResellerQuotaKey(
    val key: String,
    val tier: SubscriptionTier,
    val cycle: BillingCycle,
    val titleAr: String
) {
    PRO_3M("PRO_3M", SubscriptionTier.PRO, BillingCycle.QUARTERLY_3M, "Pro — 3 شهور"),
    PRO_6M("PRO_6M", SubscriptionTier.PRO, BillingCycle.SEMESTER_6M, "Pro — 6 شهور"),
    PRO_1Y("PRO_1Y", SubscriptionTier.PRO, BillingCycle.ANNUAL_12M, "Pro — سنة كاملة"),
    ENTERPRISE_3M("ENTERPRISE_3M", SubscriptionTier.ENTERPRISE, BillingCycle.QUARTERLY_3M, "Pro Max — 3 شهور"),
    ENTERPRISE_6M("ENTERPRISE_6M", SubscriptionTier.ENTERPRISE, BillingCycle.SEMESTER_6M, "Pro Max — 6 شهور"),
    ENTERPRISE_1Y("ENTERPRISE_1Y", SubscriptionTier.ENTERPRISE, BillingCycle.ANNUAL_12M, "Pro Max — سنة كاملة");

    val durationMonths: Int get() = cycle.months

    companion object {
        fun fromKey(raw: String?): ResellerQuotaKey? {
            if (raw.isNullOrBlank()) return null
            return entries.firstOrNull { it.key.equals(raw.trim(), ignoreCase = true) }
        }
    }
}

@Keep
enum class ActivationVoucherStatus(val labelAr: String) {
    UNUSED("غير مستخدم"),
    USED("مستخدم"),
    REVOKED("ملغي");

    companion object {
        fun fromRaw(raw: String?): ActivationVoucherStatus {
            return entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNUSED
        }
    }
}

data class ResellerSaleFinancials(
    val grossAmountSar: Long,
    val commissionEarnedSar: Long,
    val netDueToAdminSar: Long
)

object ResellerCommissionCalculator {
    /**
     * Pure integer financial math (zero Double/Float money arithmetic).
     * [commissionPercentBps]: basis points where 2500 = 25.00%, clamped to [0, 9000].
     */
    fun calculateSaleBreakdown(
        saleAmountSar: Long,
        commissionPercentBps: Int
    ): ResellerSaleFinancials {
        val safeAmount = saleAmountSar.coerceAtLeast(0L)
        val safeBps = commissionPercentBps.coerceIn(0, 9000).toLong()
        val commission = ((safeAmount * safeBps) + 5_000L) / 10_000L
        val netDue = (safeAmount - commission).coerceAtLeast(0L)
        return ResellerSaleFinancials(
            grossAmountSar = safeAmount,
            commissionEarnedSar = commission,
            netDueToAdminSar = netDue
        )
    }

    fun percentToBps(percentText: String): Int {
        val cleaned = percentText.trim()
        if (cleaned.isBlank()) return 2500
        val parts = cleaned.split(".")
        val whole = parts.getOrNull(0)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        val fracStr = parts.getOrNull(1)?.filter { it.isDigit() }?.padEnd(2, '0')?.take(2) ?: "00"
        val frac = fracStr.toIntOrNull() ?: 0
        return ((whole * 100) + frac).coerceIn(0, 9000)
    }

    fun bpsToDisplayPercent(bps: Int): String {
        val whole = bps / 100
        val frac = bps % 100
        return if (frac == 0) "$whole%" else "$whole.${frac.toString().padStart(2, '0').trimEnd('0')}%"
    }
}

object ActivationVoucherCodeGenerator {
    // Unambiguous uppercase alphanumeric alphabet (excludes 0/O, 1/I/L)
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private const val CODE_LENGTH = 12

    fun generate12CharCode(random: java.security.SecureRandom = java.security.SecureRandom()): String {
        val sb = StringBuilder(CODE_LENGTH)
        repeat(CODE_LENGTH) {
            sb.append(ALPHABET[random.nextInt(ALPHABET.length)])
        }
        return sb.toString()
    }

    fun normalizeCode(raw: String?): String {
        return raw.orEmpty()
            .uppercase(java.util.Locale.US)
            .filter { it in 'A'..'Z' || it in '0'..'9' }
    }

    fun formatDisplayCode(raw: String): String {
        val norm = normalizeCode(raw)
        return if (norm.length == CODE_LENGTH) {
            norm.chunked(4).joinToString("-")
        } else {
            norm
        }
    }
}

/**
 * Approved App Reseller profile stored in Firestore `app_resellers/{resellerUid}`.
 */
@Keep
data class AppResellerProfile(
    val resellerUid: String = "",
    val email: String = "",
    val name: String = "",
    val phone: String = "",
    val region: String = "",
    val isActive: Boolean = true,
    val commissionPercentBps: Int = 2500, // 25.00%
    val quotas: Map<String, Int> = defaultZeroQuotas(),
    val totalSoldCount: Int = 0,
    val totalSoldAmount: Long = 0L,
    val totalCommissionEarned: Long = 0L,
    val unsettledBalanceDue: Long = 0L,
    val maxUnsettledBalanceSar: Long = 0L, // 0 = unlimited / prepaid
    val lastSettledAtEpochMs: Long = 0L,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val updatedAtEpochMs: Long = System.currentTimeMillis()
) {
    val commissionPercentDisplay: String
        get() = ResellerCommissionCalculator.bpsToDisplayPercent(commissionPercentBps)

    fun quotaFor(quotaKey: ResellerQuotaKey): Int = (quotas[quotaKey.key] ?: 0).coerceAtLeast(0)

    fun totalRemainingQuotas(): Int = ResellerQuotaKey.entries.sumOf { quotaFor(it) }

    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "resellerUid" to resellerUid,
        "email" to email,
        "name" to name,
        "phone" to phone,
        "region" to region,
        "isActive" to isActive,
        "commissionPercentBps" to commissionPercentBps,
        "commissionPercent" to (commissionPercentBps / 100.0),
        "quotas" to ResellerQuotaKey.entries.associate { it.key to quotaFor(it) },
        "totalSoldCount" to totalSoldCount,
        "totalSoldAmount" to totalSoldAmount,
        "totalCommissionEarned" to totalCommissionEarned,
        "unsettledBalanceDue" to unsettledBalanceDue,
        "maxUnsettledBalanceSar" to maxUnsettledBalanceSar.coerceAtLeast(0L),
        "lastSettledAtEpochMs" to lastSettledAtEpochMs,
        "createdAtEpochMs" to createdAtEpochMs,
        "updatedAtEpochMs" to updatedAtEpochMs
    )

    companion object {
        fun defaultZeroQuotas(): Map<String, Int> =
            ResellerQuotaKey.entries.associate { it.key to 0 }

        fun fromMap(docId: String, map: Map<String, Any?>): AppResellerProfile {
            val rawQuotas = (map["quotas"] as? Map<*, *>).orEmpty()
            val parsedQuotas = ResellerQuotaKey.entries.associate { qk ->
                qk.key to ((rawQuotas[qk.key] as? Number)?.toInt()?.coerceAtLeast(0) ?: 0)
            }
            val bps = (map["commissionPercentBps"] as? Number)?.toInt()
                ?: ((map["commissionPercent"] as? Number)?.toDouble()?.let { kotlin.math.round(it * 100.0).toInt() })
                ?: 2500
            return AppResellerProfile(
                resellerUid = map["resellerUid"]?.toString()?.takeIf { it.isNotBlank() } ?: docId,
                email = map["email"]?.toString().orEmpty(),
                name = map["name"]?.toString().orEmpty(),
                phone = map["phone"]?.toString().orEmpty(),
                region = map["region"]?.toString().orEmpty(),
                isActive = (map["isActive"] as? Boolean) ?: true,
                commissionPercentBps = bps.coerceIn(0, 9000),
                quotas = parsedQuotas,
                totalSoldCount = (map["totalSoldCount"] as? Number)?.toInt()?.coerceAtLeast(0) ?: 0,
                totalSoldAmount = (map["totalSoldAmount"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                totalCommissionEarned = (map["totalCommissionEarned"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                unsettledBalanceDue = (map["unsettledBalanceDue"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                maxUnsettledBalanceSar = (map["maxUnsettledBalanceSar"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                lastSettledAtEpochMs = (map["lastSettledAtEpochMs"] as? Number)?.toLong() ?: 0L,
                createdAtEpochMs = (map["createdAtEpochMs"] as? Number)?.toLong() ?: 0L,
                updatedAtEpochMs = (map["updatedAtEpochMs"] as? Number)?.toLong() ?: 0L
            )
        }
    }
}

/**
 * Single-use Activation Voucher issued by an approved reseller in `activation_vouchers/{voucherCode}`.
 */
@Keep
data class ActivationVoucher(
    val voucherCode: String = "",
    val quotaKey: String = ResellerQuotaKey.PRO_1Y.key,
    val tier: SubscriptionTier = SubscriptionTier.PRO,
    val durationMonths: Int = 12,
    val issuedByResellerUid: String = "",
    val issuedByResellerName: String = "",
    val status: ActivationVoucherStatus = ActivationVoucherStatus.UNUSED,
    val usedByUid: String = "",
    val usedByDeviceId: String = "",
    val usedAtEpochMs: Long? = null,
    val salePriceSar: Long = 0L,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val expiresAtEpochMs: Long = 0L // 0 = legacy no expiry; newly issued codes default to createdAt + 60 days
) {
    fun isExpiredAt(nowEpochMs: Long = System.currentTimeMillis()): Boolean {
        return status == ActivationVoucherStatus.UNUSED &&
            expiresAtEpochMs > 0L &&
            nowEpochMs > expiresAtEpochMs
    }

    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "voucherCode" to voucherCode,
        "quotaKey" to quotaKey,
        "tier" to tier.name,
        "durationMonths" to durationMonths,
        "issuedByResellerUid" to issuedByResellerUid,
        "issuedByResellerName" to issuedByResellerName,
        "status" to status.name,
        "usedByUid" to usedByUid,
        "usedByDeviceId" to usedByDeviceId,
        "usedAtEpochMs" to (usedAtEpochMs ?: 0L),
        "salePriceSar" to salePriceSar,
        "createdAtEpochMs" to createdAtEpochMs,
        "expiresAtEpochMs" to expiresAtEpochMs.coerceAtLeast(0L)
    )

    companion object {
        const val DEFAULT_UNUSED_EXPIRY_DAYS = 60L
        const val DEFAULT_UNUSED_EXPIRY_MS = DEFAULT_UNUSED_EXPIRY_DAYS * 24L * 60L * 60L * 1000L

        fun fromMap(docId: String, map: Map<String, Any?>): ActivationVoucher {
            val tierStr = map["tier"]?.toString() ?: SubscriptionTier.PRO.name
            val resolvedTier = runCatching { SubscriptionTier.valueOf(tierStr) }.getOrDefault(SubscriptionTier.PRO)
            val usedAtRaw = (map["usedAtEpochMs"] as? Number)?.toLong() ?: 0L
            return ActivationVoucher(
                voucherCode = map["voucherCode"]?.toString()?.takeIf { it.isNotBlank() } ?: docId,
                quotaKey = map["quotaKey"]?.toString()?.ifBlank { ResellerQuotaKey.PRO_1Y.key } ?: ResellerQuotaKey.PRO_1Y.key,
                tier = resolvedTier,
                durationMonths = (map["durationMonths"] as? Number)?.toInt()?.coerceAtLeast(1) ?: 12,
                issuedByResellerUid = map["issuedByResellerUid"]?.toString().orEmpty(),
                issuedByResellerName = map["issuedByResellerName"]?.toString().orEmpty(),
                status = ActivationVoucherStatus.fromRaw(map["status"]?.toString()),
                usedByUid = map["usedByUid"]?.toString().orEmpty(),
                usedByDeviceId = map["usedByDeviceId"]?.toString().orEmpty(),
                usedAtEpochMs = if (usedAtRaw > 0L) usedAtRaw else null,
                salePriceSar = (map["salePriceSar"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                createdAtEpochMs = (map["createdAtEpochMs"] as? Number)?.toLong() ?: 0L,
                expiresAtEpochMs = (map["expiresAtEpochMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
            )
        }
    }
}

/**
 * Immutable financial ledger record stored in `reseller_sales_ledger/{entryId}` inside the same Firestore Transaction.
 */
@Keep
data class ResellerSaleLedgerEntry(
    val id: String = "",
    val resellerUid: String = "",
    val resellerName: String = "",
    val voucherCode: String = "",
    val quotaKey: String = ResellerQuotaKey.PRO_1Y.key,
    val tier: SubscriptionTier = SubscriptionTier.PRO,
    val durationMonths: Int = 12,
    val saleAmountSar: Long = 0L,
    val commissionPercentBps: Int = 2500,
    val commissionEarnedSar: Long = 0L,
    val netDueToAdminSar: Long = 0L,
    val activationMode: String = MODE_VOUCHER_CODE,
    val targetDeviceId: String = "",
    val createdAtEpochMs: Long = System.currentTimeMillis()
) {
    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "id" to id,
        "resellerUid" to resellerUid,
        "resellerName" to resellerName,
        "voucherCode" to voucherCode,
        "quotaKey" to quotaKey,
        "tier" to tier.name,
        "durationMonths" to durationMonths,
        "saleAmountSar" to saleAmountSar,
        "commissionPercentBps" to commissionPercentBps,
        "commissionEarnedSar" to commissionEarnedSar,
        "netDueToAdminSar" to netDueToAdminSar,
        "activationMode" to activationMode,
        "targetDeviceId" to targetDeviceId,
        "createdAtEpochMs" to createdAtEpochMs
    )

    companion object {
        const val MODE_VOUCHER_CODE = "VOUCHER_CODE"
        const val MODE_DIRECT_DEVICE = "DIRECT_DEVICE"

        fun fromMap(docId: String, map: Map<String, Any?>): ResellerSaleLedgerEntry {
            val tierStr = map["tier"]?.toString() ?: SubscriptionTier.PRO.name
            val resolvedTier = runCatching { SubscriptionTier.valueOf(tierStr) }.getOrDefault(SubscriptionTier.PRO)
            return ResellerSaleLedgerEntry(
                id = map["id"]?.toString()?.takeIf { it.isNotBlank() } ?: docId,
                resellerUid = map["resellerUid"]?.toString().orEmpty(),
                resellerName = map["resellerName"]?.toString().orEmpty(),
                voucherCode = map["voucherCode"]?.toString().orEmpty(),
                quotaKey = map["quotaKey"]?.toString().orEmpty(),
                tier = resolvedTier,
                durationMonths = (map["durationMonths"] as? Number)?.toInt()?.coerceAtLeast(1) ?: 12,
                saleAmountSar = (map["saleAmountSar"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                commissionPercentBps = (map["commissionPercentBps"] as? Number)?.toInt()?.coerceIn(0, 9000) ?: 2500,
                commissionEarnedSar = (map["commissionEarnedSar"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                netDueToAdminSar = (map["netDueToAdminSar"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                activationMode = map["activationMode"]?.toString()?.ifBlank { MODE_VOUCHER_CODE } ?: MODE_VOUCHER_CODE,
                targetDeviceId = map["targetDeviceId"]?.toString().orEmpty(),
                createdAtEpochMs = (map["createdAtEpochMs"] as? Number)?.toLong() ?: 0L
            )
        }
    }
}

// =========================================================================
// Governed Reseller Application Models (`reseller_applications/{applicantUid}`)
// =========================================================================

@Keep
enum class ResellerApplicationStatus(val labelAr: String) {
    PENDING("قيد المراجعة"),
    APPROVED("معتمد كوكيل"),
    REJECTED("مرفوض");

    companion object {
        fun fromRaw(raw: String?): ResellerApplicationStatus {
            return entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: PENDING
        }
    }
}

@Keep
enum class ResellerBusinessType(val labelAr: String) {
    NETWORK_ENGINEER("مهندس شبكات"),
    NETWORK_OWNER("صاحب شبكة"),
    EQUIPMENT_STORE("محل تجهيزات شبكات"),
    TECH_MARKETER("مسوّق تقني");

    companion object {
        fun fromRaw(raw: String?): ResellerBusinessType {
            return entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: NETWORK_ENGINEER
        }
    }
}

@Keep
data class ResellerApplication(
    val applicantUid: String = "",
    val applicantEmail: String = "",
    val fullName: String = "",
    val phone: String = "",
    val country: String = "",
    val region: String = "",
    val businessType: ResellerBusinessType = ResellerBusinessType.NETWORK_ENGINEER,
    val estimatedNetworksCount: Int = 5,
    val notes: String = "",
    val acceptedTermsVersion: String = RESELLER_TERMS_VERSION,
    val acceptedTermsAtEpochMs: Long = 0L,
    val status: ResellerApplicationStatus = ResellerApplicationStatus.PENDING,
    val rejectionReason: String = "",
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val reviewedAtEpochMs: Long = 0L,
    val reviewedBy: String = ""
) {
    fun canReapplyAt(nowEpochMs: Long = System.currentTimeMillis()): Boolean {
        if (status != ResellerApplicationStatus.REJECTED) return false
        if (reviewedAtEpochMs <= 0L) return true
        return (nowEpochMs - reviewedAtEpochMs) >= REAPPLY_COOLDOWN_MS
    }

    fun remainingCooldownDaysAt(nowEpochMs: Long = System.currentTimeMillis()): Int {
        if (status != ResellerApplicationStatus.REJECTED) return 0
        if (reviewedAtEpochMs <= 0L) return 0
        val elapsed = (nowEpochMs - reviewedAtEpochMs).coerceAtLeast(0L)
        if (elapsed >= REAPPLY_COOLDOWN_MS) return 0
        val remaining = REAPPLY_COOLDOWN_MS - elapsed
        return ((remaining + DAY_MS - 1L) / DAY_MS).toInt().coerceAtLeast(1)
    }

    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "applicantUid" to applicantUid,
        "applicantEmail" to applicantEmail.trim().lowercase(java.util.Locale.US),
        "fullName" to fullName.trim(),
        "phone" to phone.trim(),
        "country" to country.trim(),
        "region" to region.trim(),
        "businessType" to businessType.name,
        "estimatedNetworksCount" to estimatedNetworksCount.coerceIn(1, 100_000),
        "notes" to notes.trim().take(500),
        "acceptedTermsVersion" to acceptedTermsVersion.trim(),
        "acceptedTermsAtEpochMs" to acceptedTermsAtEpochMs,
        "status" to status.name,
        "rejectionReason" to rejectionReason.trim().take(300),
        "createdAtEpochMs" to createdAtEpochMs,
        "reviewedAtEpochMs" to reviewedAtEpochMs,
        "reviewedBy" to reviewedBy.trim()
    )

    companion object {
        const val RESELLER_TERMS_VERSION = "v1.0"
        const val DAY_MS = 24L * 60L * 60L * 1000L
        const val REAPPLY_COOLDOWN_DAYS = 30L
        const val REAPPLY_COOLDOWN_MS = REAPPLY_COOLDOWN_DAYS * DAY_MS

        fun fromMap(docId: String, map: Map<String, Any?>): ResellerApplication {
            return ResellerApplication(
                applicantUid = map["applicantUid"]?.toString()?.takeIf { it.isNotBlank() } ?: docId,
                applicantEmail = map["applicantEmail"]?.toString().orEmpty(),
                fullName = map["fullName"]?.toString().orEmpty(),
                phone = map["phone"]?.toString().orEmpty(),
                country = map["country"]?.toString().orEmpty(),
                region = map["region"]?.toString().orEmpty(),
                businessType = ResellerBusinessType.fromRaw(map["businessType"]?.toString()),
                estimatedNetworksCount = (map["estimatedNetworksCount"] as? Number)?.toInt()?.coerceAtLeast(1) ?: 1,
                notes = map["notes"]?.toString().orEmpty(),
                acceptedTermsVersion = map["acceptedTermsVersion"]?.toString().orEmpty(),
                acceptedTermsAtEpochMs = (map["acceptedTermsAtEpochMs"] as? Number)?.toLong() ?: 0L,
                status = ResellerApplicationStatus.fromRaw(map["status"]?.toString()),
                rejectionReason = map["rejectionReason"]?.toString().orEmpty(),
                createdAtEpochMs = (map["createdAtEpochMs"] as? Number)?.toLong() ?: 0L,
                reviewedAtEpochMs = (map["reviewedAtEpochMs"] as? Number)?.toLong() ?: 0L,
                reviewedBy = map["reviewedBy"]?.toString().orEmpty()
            )
        }
    }
}


