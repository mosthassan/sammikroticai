package com.example.data.wifi

import android.net.wifi.ScanResult
import android.os.Build

object WifiFrequencyHelper {

    /**
     * Converts frequency in MHz to standard WiFi Channel number (0 for Superchannel/invalid).
     * Delegates to [RfMath] fixing 6 GHz Annex E (f = 5950 + 5n, with 5935 -> CH 2).
     */
    fun frequencyToChannel(frequencyMhz: Int): Int {
        return RfMath.frequencyToStandardChannel(frequencyMhz) ?: 0
    }

    /**
     * Determines RF band for frequency including 6 GHz and ISP Superchannels.
     */
    fun frequencyToBand(frequencyMhz: Int): WifiBand {
        return RfMath.frequencyToBand(frequencyMhz)
    }

    /**
     * Returns center frequency for standard 2.4 / 5 / 6 GHz channel, or null if invalid (fixes L1).
     */
    fun channelToFrequency(channel: Int, band: WifiBand): Int? {
        return RfMath.channelToFrequency(channel, band)
    }

    /**
     * Extracts channel width in MHz from ScanResult including 80+80 -> 160 and API 33+ 320 MHz (fixes H3).
     */
    fun getChannelWidthMhz(scanResult: ScanResult): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                scanResult.channelWidth == ScanResult.CHANNEL_WIDTH_320MHZ
            ) {
                return 320
            }
            return when (scanResult.channelWidth) {
                ScanResult.CHANNEL_WIDTH_20MHZ -> 20
                ScanResult.CHANNEL_WIDTH_40MHZ -> 40
                ScanResult.CHANNEL_WIDTH_80MHZ -> 80
                ScanResult.CHANNEL_WIDTH_160MHZ -> 160
                ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 160
                else -> 20
            }
        }
        return 20
    }

    /**
     * Extracts (centerFreq0Mhz, centerFreq1Mhz) from Android ScanResult (API 23+).
     */
    fun getCenterFrequencies(scanResult: ScanResult): Pair<Int, Int?> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val c0 = scanResult.centerFreq0.takeIf { it > 0 && RfMath.isSupportedRfFrequency(it) }
                ?: scanResult.frequency
            val c1 = if (scanResult.channelWidth == ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ) {
                scanResult.centerFreq1.takeIf { it > 0 && RfMath.isSupportedRfFrequency(it) }
            } else null
            return c0 to c1
        }
        return scanResult.frequency to null
    }

    /**
     * Parses the capability string from ScanResult to standard WifiSecurityType.
     */
    fun parseSecurityType(capabilities: String): WifiSecurityType {
        val caps = capabilities.uppercase()
        return when {
            caps.contains("SAE") || caps.contains("WPA3") -> WifiSecurityType.WPA3
            caps.contains("EAP") || caps.contains("ENTERPRISE") -> WifiSecurityType.ENTERPRISE
            caps.contains("WPA2") -> WifiSecurityType.WPA2
            caps.contains("WPA") -> WifiSecurityType.WPA
            caps.contains("WEP") -> WifiSecurityType.WEP
            caps.contains("OPEN") || caps.isEmpty() || (!caps.contains("WPA") && !caps.contains("WEP")) -> WifiSecurityType.OPEN
            else -> WifiSecurityType.UNKNOWN
        }
    }

    /**
     * Categorizes RSSI strength into user-friendly Arabic descriptive labels.
     */
    fun getRssiQualityLabel(rssiDbm: Int): String {
        return when {
            rssiDbm >= -50 -> "ممتازة جداً (قريب من البرج)"
            rssiDbm >= -60 -> "ممتازة (تغطية قوية)"
            rssiDbm >= -70 -> "جيدة (مثالية للبث والربط)"
            rssiDbm >= -80 -> "مقبولة (تغطية متوسطة)"
            rssiDbm >= -90 -> "ضعيفة (عرضة لانقطاع الخدمة)"
            else -> "حرجة للغاية (خارج التغطية)"
        }
    }

    /**
     * Standard non-overlapping channels for 2.4 GHz.
     */
    val STANDARD_2_4_GHZ_CHANNELS = listOf(1, 6, 11)

    /**
     * Standard non-DFS channels for 5.0 GHz (UNII-1 & UNII-3).
     */
    val STANDARD_5_GHZ_CHANNELS = listOf(36, 40, 44, 48, 149, 153, 157, 161)

    /**
     * Complete standard 20 MHz 5.0 GHz channel list including DFS (UNII-2 / UNII-2e) and UNII-3.
     */
    val ALL_5_GHZ_CHANNELS = listOf(
        36, 40, 44, 48,
        52, 56, 60, 64,
        100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144,
        149, 153, 157, 161, 165
    )

    val ALL_5_GHZ_WITH_UNII4_CHANNELS = ALL_5_GHZ_CHANNELS + listOf(169, 173, 177)

    val DFS_5_GHZ_CHANNELS = RegulatoryDomainPolicy.ALL_DFS_5G_CHANNELS

    private val BONDED_40_MHZ_BLOCKS_5G = listOf(
        setOf(36, 40),
        setOf(44, 48),
        setOf(52, 56),
        setOf(60, 64),
        setOf(100, 104),
        setOf(108, 112),
        setOf(116, 120),
        setOf(124, 128),
        setOf(132, 136),
        setOf(140, 144),
        setOf(149, 153),
        setOf(157, 161),
        setOf(169, 173)
    )

    private val BONDED_80_MHZ_BLOCKS_5G = listOf(
        setOf(36, 40, 44, 48),
        setOf(52, 56, 60, 64),
        setOf(100, 104, 108, 112),
        setOf(116, 120, 124, 128),
        setOf(132, 136, 140, 144),
        setOf(149, 153, 157, 161)
    )

    private val BONDED_160_MHZ_BLOCKS_5G = listOf(
        setOf(36, 40, 44, 48, 52, 56, 60, 64),
        setOf(100, 104, 108, 112, 116, 120, 124, 128)
    )

    fun isDfsChannel(channel: Int): Boolean = channel in DFS_5_GHZ_CHANNELS

    fun get5GhzSegmentLabel(channel: Int): String {
        return when (channel) {
            in 36..48 -> "UNII-1"
            in 52..64 -> "UNII-2A DFS"
            in 100..116 -> "UNII-2C DFS"
            in 120..128 -> "UNII-2C طقس DFS"
            in 132..144 -> "UNII-2C DFS"
            in 149..165 -> "UNII-3"
            in 169..177 -> "UNII-4"
            else -> "5 GHz"
        }
    }

    /**
     * Returns the set of 20 MHz 5GHz sub-channels spanned by [centerChannel] at [widthMhz].
     */
    fun getSpanned5GhzChannels(centerChannel: Int, widthMhz: Int): Set<Int> {
        return when {
            widthMhz >= 160 ->
                BONDED_160_MHZ_BLOCKS_5G.firstOrNull { centerChannel in it } ?: setOf(centerChannel)
            widthMhz >= 80 ->
                BONDED_80_MHZ_BLOCKS_5G.firstOrNull { centerChannel in it } ?: setOf(centerChannel)
            widthMhz >= 40 ->
                BONDED_40_MHZ_BLOCKS_5G.firstOrNull { centerChannel in it } ?: setOf(centerChannel)
            else -> setOf(centerChannel)
        }
    }

    fun getBandForChannel(channel: Int): WifiBand {
        return if (channel in 1..14) WifiBand.BAND_2_4_GHZ else WifiBand.BAND_5_GHZ
    }

    fun isMikrotikOccupancyMarker(ap: WifiAccessPoint): Boolean {
        return ap.capabilities.equals("MIKROTIK_FREQ_USAGE", ignoreCase = true)
    }

    /**
     * Extracts (channel, frequencyMhz) from stored labels such as "5180 MHz (CH 36)",
     * "2462", "CH 11", "4920 MHz", "5920 MHz", or "6040 MHz".
     */
    fun parseChannelAndFrequency(raw: String?): Pair<Int?, Int?> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null to null

        val freqMhz = RfMath.FREQ_MHZ_REGEX.find(text)
            ?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?.takeIf { RfMath.isSupportedRfFrequency(it) }
        val chExplicit = Regex("""(?:CH|قناة)\s*[:#]?\s*(\d{1,3})""", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?.takeIf { it in 1..233 }
            ?: text.toIntOrNull()?.takeIf { it in 1..233 }

        val resolvedCh = chExplicit ?: freqMhz?.let { frequencyToChannel(it).takeIf { c -> c > 0 } }
        val resolvedFreq = freqMhz ?: resolvedCh?.let { ch ->
            channelToFrequency(ch, getBandForChannel(ch))
        }
        return resolvedCh to resolvedFreq
    }
}
