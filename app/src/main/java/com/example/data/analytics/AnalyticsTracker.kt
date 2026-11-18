package com.example.data.analytics

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import java.util.Locale

data class UserHeartbeatRecord(
    val uid: String,
    val lastActiveAt: Long = 0L,
    val appVersion: String = "",
    val deviceModel: String = "",
    val currentPlan: String = "FREE"
)

data class PlatformUserStats(
    val totalAccounts: Int = 0,
    val activeLast24Hours: Int = 0,
    val activeLast7Days: Int = 0,
    val paidSubscribers: Int = 0,
    val freeSubscribers: Int = 0,
    val isLoading: Boolean = false,
    val error: String? = null
)

/**
 * Privacy-Safe Telemetry & Firebase Analytics Tracker for SamMikrotik.
 *
 * Strict Privacy Guarantees:
 * - NEVER logs financial amounts, balances, invoices, or accounting ledgers.
 * - NEVER logs private network names, SSIDs, IP addresses, router passwords, or customer PII.
 * - Only records anonymous operational events, sanitized hardware model strings, and coarse quantity buckets.
 */
object AnalyticsTracker {

    private const val TAG = "AnalyticsTracker"

    const val EVENT_APP_OPENED = "app_opened"
    const val EVENT_ROUTER_CONNECTED = "router_connected"
    const val EVENT_VOUCHERS_GENERATED = "vouchers_generated"
    const val EVENT_WIFI_SPECTRUM_SCANNED = "wifi_spectrum_scanned"
    const val EVENT_AI_COPILOT_USED = "ai_copilot_used"
    const val EVENT_POS_VOUCHER_TRANSFERRED = "pos_voucher_transferred"

    const val PARAM_ROUTER_MODEL = "router_model"
    const val PARAM_QUANTITY_BUCKET = "quantity_bucket"
    const val PARAM_APPROX_QUANTITY = "approx_quantity"

    private const val MILLIS_24_HOURS = 24L * 60L * 60L * 1000L
    private const val MILLIS_7_DAYS = 7L * MILLIS_24_HOURS

    private fun analyticsOrNull(context: Context): FirebaseAnalytics? {
        return try {
            val appCtx = context.applicationContext
            com.example.core.firebase.FirebaseInitializer.ensureInitialized(appCtx)
            if (FirebaseApp.getApps(appCtx).isEmpty()) return null
            FirebaseAnalytics.getInstance(appCtx)
        } catch (e: Exception) {
            Log.d(TAG, "FirebaseAnalytics unavailable: ${e.message}")
            null
        }
    }

    private fun logEventSafe(context: Context, eventName: String, params: Bundle? = null) {
        runCatching {
            analyticsOrNull(context)?.logEvent(eventName, params)
        }.onFailure {
            Log.d(TAG, "Analytics log skipped for $eventName: ${it.message}")
        }
    }

    /**
     * Strips any IP addresses, credentials, or overly long private strings,
     * keeping only safe hardware model tokens (e.g., "RB1100AHx4", "CCR1036-12G-4S").
     */
    fun sanitizeRouterModel(rawModel: String?): String {
        val cleaned = rawModel.orEmpty()
            .replace(Regex("\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b"), "")
            .replace(Regex("[^A-Za-z0-9\\s._/+\\-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(40)
        return cleaned.ifBlank { "UNKNOWN_MODEL" }
    }

    /**
     * Converts exact voucher counts into privacy-preserving coarse buckets.
     */
    fun quantityBucket(quantity: Int): String {
        return when {
            quantity <= 0 -> "0"
            quantity <= 50 -> "1_50"
            quantity <= 200 -> "51_200"
            quantity <= 500 -> "201_500"
            quantity <= 1000 -> "501_1000"
            else -> "1000_plus"
        }
    }

    /**
     * Rounds exact counts to the nearest 10 (or 50 for large batches) so only approximate volume is logged.
     */
    fun approximateQuantity(quantity: Int): Long {
        if (quantity <= 0) return 0L
        return when {
            quantity < 10 -> 10L
            quantity < 100 -> ((quantity + 5) / 10 * 10).toLong()
            else -> ((quantity + 25) / 50 * 50).toLong()
        }
    }

    fun resolveDeviceModel(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val combined = when {
            manufacturer.isBlank() && model.isBlank() -> "Android Device"
            model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
        return combined.trim().take(60)
    }

    fun normalizePlanName(rawPlan: String?): String {
        return when (rawPlan?.trim()?.uppercase(Locale.US)) {
            "PRO" -> "PRO"
            "ENTERPRISE" -> "ENTERPRISE"
            else -> "FREE"
        }
    }

    fun computePlatformUserStats(
        users: List<UserHeartbeatRecord>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): PlatformUserStats {
        val cutoff24h = nowEpochMs - MILLIS_24_HOURS
        val cutoff7d = nowEpochMs - MILLIS_7_DAYS

        var active24h = 0
        var active7d = 0
        var paid = 0
        var free = 0

        for (user in users) {
            if (user.lastActiveAt >= cutoff24h && user.lastActiveAt > 0L) {
                active24h++
            }
            if (user.lastActiveAt >= cutoff7d && user.lastActiveAt > 0L) {
                active7d++
            }
            val plan = normalizePlanName(user.currentPlan)
            if (plan == "PRO" || plan == "ENTERPRISE") {
                paid++
            } else {
                free++
            }
        }

        return PlatformUserStats(
            totalAccounts = users.size,
            activeLast24Hours = active24h,
            activeLast7Days = active7d,
            paidSubscribers = paid,
            freeSubscribers = free,
            isLoading = false,
            error = null
        )
    }

    fun logAppOpened(context: Context) {
        logEventSafe(context, EVENT_APP_OPENED)
    }

    fun logRouterConnected(context: Context, routerModel: String?) {
        val bundle = Bundle().apply {
            putString(PARAM_ROUTER_MODEL, sanitizeRouterModel(routerModel))
        }
        logEventSafe(context, EVENT_ROUTER_CONNECTED, bundle)
    }

    fun logVouchersGenerated(context: Context, quantity: Int) {
        val bundle = Bundle().apply {
            putString(PARAM_QUANTITY_BUCKET, quantityBucket(quantity))
            putLong(PARAM_APPROX_QUANTITY, approximateQuantity(quantity))
        }
        logEventSafe(context, EVENT_VOUCHERS_GENERATED, bundle)
    }

    fun logWifiSpectrumScanned(context: Context) {
        logEventSafe(context, EVENT_WIFI_SPECTRUM_SCANNED)
    }

    fun logAiCopilotUsed(context: Context) {
        logEventSafe(context, EVENT_AI_COPILOT_USED)
    }

    fun logPosVoucherTransferred(context: Context, quantity: Int) {
        val bundle = Bundle().apply {
            putString(PARAM_QUANTITY_BUCKET, quantityBucket(quantity))
            putLong(PARAM_APPROX_QUANTITY, approximateQuantity(quantity))
        }
        logEventSafe(context, EVENT_POS_VOUCHER_TRANSFERRED, bundle)
    }
}
