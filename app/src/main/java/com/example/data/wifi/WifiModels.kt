package com.example.data.wifi

import androidx.annotation.Keep

/**
 * Frequency band for WiFi and ISP RF networks.
 */
@Keep
enum class WifiBand(val title: String, val frequencyRange: String) {
    BAND_2_4_GHZ("2.4 GHz", "2407 - 2484 MHz"),
    BAND_5_GHZ("5.0 GHz", "5160 - 5885 MHz"),
    BAND_6_GHZ("6.0 GHz", "5925 - 7125 MHz"),
    SUPERCHANNEL_2G("Super 2G", "2300 - 2750 MHz"),
    SUPERCHANNEL_5G("Super 5G", "4900 - 6100 MHz");

    val isStandardSelectable: Boolean
        get() = this == BAND_2_4_GHZ || this == BAND_5_GHZ

    val isSuperchannel: Boolean
        get() = this == SUPERCHANNEL_2G || this == SUPERCHANNEL_5G
}

/**
 * WiFi security encryption standards
 */
@Keep
enum class WifiSecurityType(val displayName: String) {
    OPEN("مفتوحة (Open)"),
    WEP("WEP"),
    WPA("WPA"),
    WPA2("WPA2-PSK"),
    WPA3("WPA3-SAE"),
    ENTERPRISE("WPA-Enterprise"),
    UNKNOWN("غير معروف")
}

/**
 * Represents readiness level of a spectrum evaluation (fixes C4).
 * A channel must NEVER be awarded 10/10 "طيف نظيف" when data is missing, passive-only, or errored.
 */
@Keep
enum class EvaluationReadiness(val labelAr: String) {
    READY_FULL_SCAN("جاهز — مسح كامل للترددات"),
    PASSIVE_SINGLE_CHANNEL_ONLY("قراءة سلبية للقناة الحالية فقط"),
    INSUFFICIENT_DATA("بيانات غير كافية لإصدار توصية"),
    ERROR("تعذّر التحليل — خطأ في جلب القياس")
}

/**
 * Actionable switching decision with stability hysteresis (prevents CH 1 <-> CH 11 ping-pong).
 */
@Keep
enum class RecommendationAction(val labelAr: String) {
    STAY_ON_CURRENT("البقاء على القناة الحالية (مستقرة)"),
    SWITCH_RECOMMENDED("يُنصح بالانتقال إلى قناة أنظف"),
    INSUFFICIENT_DATA("بيانات غير كافية للتوصية")
}

/**
 * Represents a scanned WiFi Access Point with accurate center frequency, width, and freshness metadata.
 * [rssiDbm] may be null when a remote adapter reports a neighbor without a real signal measurement (fixes M8).
 */
@Keep
data class WifiAccessPoint(
    val bssid: String,
    val ssid: String,
    val frequencyMhz: Int,
    val channel: Int,
    val channelWidthMhz: Int,
    val rssiDbm: Int,
    val securityType: WifiSecurityType,
    val band: WifiBand,
    val capabilities: String,
    val timestamp: Long = System.currentTimeMillis(),
    val centerFreq0Mhz: Int = frequencyMhz,
    val centerFreq1Mhz: Int? = null,
    val hasMeasuredRssi: Boolean = true,
    val bssLoadUtilizationPercent: Int? = null,
    val stationCount: Int? = null,
    val isStale: Boolean = false,
    val ageMs: Long = 0L,
    val extensionLayout: String? = null
) {
    val displaySsid: String
        get() = if (ssid.isBlank()) "(شبكة مخفية $bssid)" else ssid

    val isSuperchannel: Boolean
        get() = RfMath.isSuperchannelFrequency(frequencyMhz) || band.isSuperchannel

    val isUnii4: Boolean
        get() = RfMath.isUnii4Frequency(frequencyMhz)

    /**
     * Linear RSSI strength indicator (0% to 100%, mapped -100..-40 dBm).
     * Renamed semantically in UI to "مؤشر إشارة" (fixes L6).
     */
    val signalPercent: Int
        get() = if (!hasMeasuredRssi) 0 else ((rssiDbm + 100) * 100 / 60).coerceIn(0, 100)

    /**
     * Legacy alias emphasizing this is a linear RSSI indicator, not true SNR/CCQ quality.
     */
    val rssiIndicatorPercent: Int
        get() = signalPercent
}

/**
 * Quality rating for a frequency channel
 */
@Keep
enum class ChannelRating(val label: String) {
    EXCELLENT("ممتازة - خالية تماماً"),
    GOOD("جيدة - تداخل منخفض"),
    MODERATE("متوسطة - تداخل ملحوظ"),
    CONGESTED("مزدحمة - تداخل مرتفع")
}

@Keep
enum class WifiBandWidthOption(val mhz: Int, val label: String) {
    WIDTH_5(5, "5 MHz"),
    WIDTH_10(10, "10 MHz"),
    WIDTH_20(20, "20 MHz"),
    WIDTH_40(40, "40 MHz"),
    WIDTH_80(80, "80 MHz"),
    WIDTH_160(160, "160 MHz"),
    WIDTH_320(320, "320 MHz")
}

enum class NeighborApFilter(val labelAr: String) {
    ALL("الكل"),
    INTERFERING_WITH_CURRENT("متداخلة مع قناتي"),
    WIDE_CHANNEL("عرض 40+ MHz")
}

enum class NeighborApSort(val labelAr: String) {
    SIGNAL_DESC("الأقوى إشارة"),
    CHANNEL_ASC("رقم القناة"),
    INTERFERENCE_DESC("الأكثر تأثيراً")
}

/**
 * Evaluation score for an individual channel backed by physical mW interference metrics.
 */
@Keep
data class ChannelScore(
    val channel: Int,
    val frequencyMhz: Int,
    val band: WifiBand,
    val coChannelCount: Int,
    val adjacentChannelCount: Int,
    val totalInterferenceEnergy: Double,
    val congestionPercent: Int,
    val rating: ChannelRating,
    val starRating: Int = 10,
    val channelWidthMhz: Int = 20,
    val bestChannelRecommendation: Boolean = false,
    val isDfs: Boolean = false,
    val segmentLabel: String = "",
    val effectiveNoiseFloorDbm: Int? = null,
    val noisePlusInterferenceDbm: Double? = null,
    val cciPowerDbm: Double? = null,
    val aciPowerDbm: Double? = null,
    val estimatedCinrDb: Double? = null,
    val measuredUtilizationPercent: Int? = null,
    val dfsCacSeconds: Int = 0,
    val isNonOverlappingStandard24: Boolean = false,
    val evaluationReadiness: EvaluationReadiness = EvaluationReadiness.READY_FULL_SCAN,
    val isUnsampled: Boolean = false
) {
    val totalApCount: Int
        get() = coChannelCount
}

/**
 * Result from the physics-based channel recommendation engine.
 */
@Keep
data class ChannelRecommendation(
    val recommendedChannel: Int,
    val recommendedFrequencyMhz: Int,
    val band: WifiBand,
    val rating: ChannelRating,
    val congestionScore: Int, // 0 to 100% (lower is cleaner)
    val rationale: String,
    val allChannelScores: List<ChannelScore>,
    val topRecommendedChannels: List<ChannelScore> = emptyList(),
    val targetWidthMhz: Int = 20,
    val hasDfsRecommendation: Boolean = false,
    val dfsNoticeArabic: String? = null,
    val overallHealthLabel: String = "",
    val readiness: EvaluationReadiness = EvaluationReadiness.READY_FULL_SCAN,
    val regulatoryBadgeAr: String = "FCC (افتراضي)",
    val regulatoryCountryRaw: String? = null,
    val action: RecommendationAction = RecommendationAction.SWITCH_RECOMMENDED,
    val currentChannelScore: ChannelScore? = null,
    val improvementPercent: Int = 0,
    val improvementDb: Double = 0.0
)

/**
 * Auto-refresh scan interval options.
 */
enum class ScanRefreshInterval(val seconds: Int, val label: String) {
    MANUAL(0, "يدوي"),
    SECONDS_5(5, "5 ثوان"),
    SECONDS_10(10, "10 ثوان"),
    SECONDS_30(30, "30 ثانية")
}

/**
 * Live signal alignment data point for technician AP positioning.
 */
data class SignalHistoryPoint(
    val timestamp: Long,
    val rssiDbm: Int
)

/**
 * Information regarding current active WiFi network connection.
 * [distanceMetersApprox] is an uncalibrated relative FSPL estimate assuming 0 dBm EIRP (M10).
 */
data class CurrentWifiConnection(
    val isConnected: Boolean = false,
    val ssid: String = "",
    val bssid: String = "",
    val frequencyMhz: Int = 0,
    val channel: Int = 0,
    val rssiDbm: Int = -100,
    val linkSpeedMbps: Int = 0,
    val ipAddress: String = "",
    val distanceMetersApprox: Double = 0.0,
    val isDistanceUncalibratedRelative: Boolean = true
)
