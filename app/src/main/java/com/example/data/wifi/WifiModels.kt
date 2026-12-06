package com.example.data.wifi

/**
 * Frequency band for WiFi networks
 */
enum class WifiBand(val title: String, val frequencyRange: String) {
    BAND_2_4_GHZ("2.4 GHz", "2400 - 2500 MHz"),
    BAND_5_GHZ("5.0 GHz", "5150 - 5850 MHz")
}

/**
 * WiFi security encryption standards
 */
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
 * Represents a scanned WiFi Access Point with signal and frequency telemetry
 */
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
    val timestamp: Long = System.currentTimeMillis()
) {
    val displaySsid: String
        get() = if (ssid.isBlank()) "(شبكة مخفية $bssid)" else ssid

    /**
     * Estimated signal quality percentage (0% to 100%)
     */
    val signalPercent: Int
        get() {
            // Typical WiFi RSSI is between -100 dBm (0%) and -40 dBm (100%)
            return ((rssiDbm + 100) * 100 / 60).coerceIn(0, 100)
        }
}

/**
 * Quality rating for a frequency channel
 */
enum class ChannelRating(val label: String) {
    EXCELLENT("ممتازة - خالية تماماً"),
    GOOD("جيدة - تداخل منخفض"),
    MODERATE("متوسطة - تداخل ملحوظ"),
    CONGESTED("مزدحمة - تداخل مرتفع")
}

enum class WifiBandWidthOption(val mhz: Int, val label: String) {
    WIDTH_20(20, "20 MHz"),
    WIDTH_40(40, "40 MHz"),
    WIDTH_80(80, "80 MHz")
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
 * Evaluation score for an individual channel
 */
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
    val effectiveNoiseFloorDbm: Int? = null
) {
    val totalApCount: Int
        get() = coChannelCount
}

/**
 * Result from the smart channel recommendation engine
 */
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
    val overallHealthLabel: String = ""
)

/**
 * Auto-refresh scan interval options
 */
enum class ScanRefreshInterval(val seconds: Int, val label: String) {
    MANUAL(0, "يدوي"),
    SECONDS_5(5, "5 ثوان"),
    SECONDS_10(10, "10 ثوان"),
    SECONDS_30(30, "30 ثانية")
}

/**
 * Live signal alignment data point for technician AP positioning
 */
data class SignalHistoryPoint(
    val timestamp: Long,
    val rssiDbm: Int
)

/**
 * Information regarding current active WiFi network connection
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
    val distanceMetersApprox: Double = 0.0
)
