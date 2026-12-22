package com.example.domain.network

import androidx.annotation.Keep
import com.example.data.network.DeviceVendorProtocol
import com.example.data.wifi.WifiBand

/**
 * Pure passive RF & link quality telemetry sample collected without ANY disruptive scan commands.
 * Never triggers `scan`, `frequency-usage`, `frequency-scan`, `spectral-scan`, or `survey.json.cgi`.
 */
@Keep
data class SafeLinkTelemetrySample(
    val deviceId: String,
    val deviceName: String,
    val deviceIp: String,
    val vendor: DeviceVendorProtocol = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
    val interfaceName: String = "",
    val band: WifiBand? = null,
    val channel: Int? = null,
    val frequencyMhz: Int? = null,
    val noiseFloorDbm: Int? = null,
    val txCcqPercent: Int? = null,
    val avgStationSignalDbm: Int? = null,
    val hwRetriesPercent: Int? = null,
    val airmaxQualityPercent: Int? = null,
    val airmaxCapacityPercent: Int? = null,
    val connectedClientsCount: Int? = null,
    val rttAvgMs: Double? = null,
    val rttJitterMs: Double? = null,
    val packetLossPercent: Int? = null,
    val capturedAtEpochMs: Long = System.currentTimeMillis()
)

@Keep
enum class DegradationRootCause(
    val labelAr: String,
    val shortBadgeAr: String,
    val actionHintAr: String
) {
    RF_INTERFERENCE(
        labelAr = "تشويش لاسلكي مرتفع على التردد",
        shortBadgeAr = "تشويش تردد",
        actionHintAr = "اضغط لفحص الترددات واقتراح بديل."
    ),
    WEAK_SIGNAL_OR_ALIGNMENT(
        labelAr = "ضعف إشارة أو انحراف توجيه",
        shortBadgeAr = "ضعف إشارة",
        actionHintAr = "راجع توجيه الطبق أو طاقة البث قبل تغيير التردد."
    ),
    CAPACITY_CONGESTION(
        labelAr = "تشبّع سعة المشتركين على القطاع",
        shortBadgeAr = "تشبّع سعة",
        actionHintAr = "الضوضاء نظيفة؛ راجع توزيع المشتركين أو عرض القناة."
    ),
    LINK_LATENCY_JITTER_SPIKE(
        labelAr = "اختناق استجابة وتذبذب زمن الوصول",
        shortBadgeAr = "تذبذب Ping",
        actionHintAr = "افحص مسار الربط أو التشويش اللحظي على الرابط."
    ),
    UNDETERMINED_DEGRADATION(
        labelAr = "تدهور جودة الرابط (غير محسوم السبب)",
        shortBadgeAr = "تدهور رابط",
        actionHintAr = "اضغط لمراجعة القياسات الكاملة على الجهاز."
    )
}

@Keep
enum class RfWatchdogTransition {
    NONE,
    ALERT_DEGRADED,
    RECOVERED
}

/**
 * Per-device adaptive rolling EWMA baseline persisted in `filesDir/rf_link_baselines.json`.
 * Contains ONLY numeric RF telemetry & status metadata — zero passwords or secrets.
 */
@Keep
data class PerDeviceRollingBaseline(
    val deviceId: String,
    val deviceName: String = "",
    val deviceIp: String = "",
    val sampleCount: Int = 0,
    val ewmaNoiseFloorDbm: Double? = null,
    val ewmaTxCcqPercent: Double? = null,
    val ewmaRttAvgMs: Double? = null,
    val ewmaSignalDbm: Double? = null,
    val hourlyDegradationCounts: List<Int> = List(24) { 0 },
    val lastUpdatedEpochMs: Long = 0L,
    val consecutiveDegradedCount: Int = 0,
    val consecutiveCriticalCount: Int = 0,
    val consecutiveRecoveredCount: Int = 0,
    val isCurrentlyDegraded: Boolean = false,
    val degradedSinceEpochMs: Long = 0L,
    val lastAlertedAtEpochMs: Long = 0L,
    val lastRootCause: DegradationRootCause? = null,
    val lastHealthScore: Int = 100,
    val lastChannel: Int? = null,
    val lastNoiseFloorDbm: Int? = null,
    val lastTxCcqPercent: Int? = null,
    val lastRttAvgMs: Double? = null,
    val lastConnectedClientsCount: Int? = null,
    val mutedUntilEpochMs: Long = 0L
) {
    fun isMuted(nowMs: Long = System.currentTimeMillis()): Boolean =
        mutedUntilEpochMs > nowMs

    fun normalizedHourlyCounts(): List<Int> {
        if (hourlyDegradationCounts.size == 24) return hourlyDegradationCounts
        return List(24) { idx -> hourlyDegradationCounts.getOrElse(idx) { 0 }.coerceAtLeast(0) }
    }
}

@Keep
data class RfHealthEvaluation(
    val healthScore: Int,
    val noisePenalty: Int,
    val qualityPenalty: Int,
    val transportPenalty: Int,
    val rootCause: DegradationRootCause?,
    val isSkippedGuard: Boolean = false,
    val skipReason: String? = null,
    val isDegradedSample: Boolean = false,
    val isCriticalSample: Boolean = false,
    val isHealthySample: Boolean = true,
    val deltaNoiseFloorDb: Double = 0.0,
    val summaryArabic: String = "",
    val hourlyPatternHintArabic: String? = null
)

@Keep
data class RfEvaluationOutcome(
    val updatedBaseline: PerDeviceRollingBaseline,
    val evaluation: RfHealthEvaluation,
    val transition: RfWatchdogTransition,
    val notificationTitle: String? = null,
    val notificationBody: String? = null
)

/**
 * UI projection for rendering per-device RF health cards inside DeviceOutageWatchdogSection.
 */
@Keep
data class DeviceRfStatusSnapshot(
    val deviceId: String,
    val deviceName: String,
    val deviceIp: String,
    val healthScore: Int,
    val isDegraded: Boolean,
    val rootCause: DegradationRootCause?,
    val channel: Int?,
    val noiseFloorDbm: Int?,
    val baselineNoiseFloorDbm: Int?,
    val txCcqPercent: Int?,
    val rttAvgMs: Double?,
    val connectedClientsCount: Int?,
    val hourlyDegradationCounts: List<Int>,
    val peakHourHintArabic: String?,
    val isMuted: Boolean,
    val mutedUntilEpochMs: Long,
    val lastUpdatedEpochMs: Long
)
