package com.example.data.wifi

import android.net.wifi.ScanResult
import android.os.Build

object WifiFrequencyHelper {

    /**
     * Converts frequency in MHz to standard WiFi Channel number.
     * Supports 2.4 GHz (1..14) and 5.0 GHz (36..165).
     */
    fun frequencyToChannel(frequencyMhz: Int): Int {
        return when {
            // 2.4 GHz band
            frequencyMhz == 2484 -> 14
            frequencyMhz in 2412..2472 -> (frequencyMhz - 2407) / 5
            
            // 5 GHz band (UNII-1, UNII-2, UNII-2 Extended, UNII-3)
            frequencyMhz in 5170..5825 -> (frequencyMhz - 5000) / 5
            frequencyMhz in 5826..5865 -> (frequencyMhz - 5000) / 5
            
            // 6 GHz band (WiFi 6E)
            frequencyMhz in 5925..7125 -> (frequencyMhz - 5940) / 5
            
            else -> 0
        }
    }

    /**
     * Determines whether frequency is 2.4GHz or 5.0GHz band
     */
    fun frequencyToBand(frequencyMhz: Int): WifiBand {
        return if (frequencyMhz in 2400..2500) {
            WifiBand.BAND_2_4_GHZ
        } else {
            WifiBand.BAND_5_GHZ
        }
    }

    /**
     * Returns center frequency for standard 2.4 GHz or 5 GHz channel
     */
    fun channelToFrequency(channel: Int, band: WifiBand): Int {
        return when (band) {
            WifiBand.BAND_2_4_GHZ -> {
                if (channel == 14) 2484
                else if (channel in 1..13) 2407 + (channel * 5)
                else 2412
            }
            WifiBand.BAND_5_GHZ -> {
                if (channel in 36..165) 5000 + (channel * 5)
                else 5180
            }
        }
    }

    /**
     * Extracts channel width in MHz from ScanResult
     */
    fun getChannelWidthMhz(scanResult: ScanResult): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return when (scanResult.channelWidth) {
                ScanResult.CHANNEL_WIDTH_20MHZ -> 20
                ScanResult.CHANNEL_WIDTH_40MHZ -> 40
                ScanResult.CHANNEL_WIDTH_80MHZ -> 80
                ScanResult.CHANNEL_WIDTH_160MHZ -> 160
                ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 80
                else -> 20
            }
        }
        return 20
    }

    /**
     * Parses the capability string from ScanResult to standard WifiSecurityType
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
     * Categorizes RSSI strength into user-friendly descriptive labels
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
     * Returns standard non-overlapping channels for 2.4 GHz
     */
    val STANDARD_2_4_GHZ_CHANNELS = listOf(1, 6, 11)

    /**
     * Returns standard non-DFS channels for 5.0 GHz (UNII-1 & UNII-3)
     */
    val STANDARD_5_GHZ_CHANNELS = listOf(36, 40, 44, 48, 149, 153, 157, 161)

    /**
     * Complete standard 20 MHz 5.0 GHz channel list including DFS (UNII-2 / UNII-2e).
     */
    val ALL_5_GHZ_CHANNELS = listOf(
        36, 40, 44, 48,
        52, 56, 60, 64,
        100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144,
        149, 153, 157, 161, 165
    )

    val DFS_5_GHZ_CHANNELS = setOf(
        52, 56, 60, 64,
        100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 144
    )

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
        setOf(157, 161)
    )

    private val BONDED_80_MHZ_BLOCKS_5G = listOf(
        setOf(36, 40, 44, 48),
        setOf(52, 56, 60, 64),
        setOf(100, 104, 108, 112),
        setOf(116, 120, 124, 128),
        setOf(132, 136, 140, 144),
        setOf(149, 153, 157, 161)
    )

    fun isDfsChannel(channel: Int): Boolean = channel in DFS_5_GHZ_CHANNELS

    fun get5GhzSegmentLabel(channel: Int): String {
        return when (channel) {
            in 36..48 -> "UNII-1"
            in 52..64 -> "UNII-2 DFS"
            in 100..144 -> "UNII-2e DFS"
            in 149..165 -> "UNII-3"
            else -> "5 GHz"
        }
    }

    /**
     * Returns the set of 20 MHz 5GHz sub-channels spanned by [centerChannel] at [widthMhz].
     */
    fun getSpanned5GhzChannels(centerChannel: Int, widthMhz: Int): Set<Int> {
        return when {
            widthMhz >= 80 -> {
                BONDED_80_MHZ_BLOCKS_5G.firstOrNull { centerChannel in it } ?: setOf(centerChannel)
            }
            widthMhz >= 40 -> {
                BONDED_40_MHZ_BLOCKS_5G.firstOrNull { centerChannel in it } ?: setOf(centerChannel)
            }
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
     * "2462", "CH 11", or "5.8 GHz".
     */
    fun parseChannelAndFrequency(raw: String?): Pair<Int?, Int?> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null to null

        val freqMhz = Regex("""\b(24\d{2}|5\d{3})\b""").find(text)
            ?.groupValues?.getOrNull(1)?.toIntOrNull()
        val chExplicit = Regex("""(?:CH|قناة)\s*[:#]?\s*(\d{1,3})""", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: text.toIntOrNull()?.takeIf { it in 1..196 }

        val resolvedCh = chExplicit ?: freqMhz?.let { frequencyToChannel(it).takeIf { c -> c > 0 } }
        val resolvedFreq = freqMhz ?: resolvedCh?.let { ch ->
            channelToFrequency(ch, getBandForChannel(ch))
        }
        return resolvedCh to resolvedFreq
    }
}
