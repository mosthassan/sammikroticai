package com.example.data.wifi

import androidx.annotation.Keep
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Unified RF math utilities for IEEE 802.11-2020 / 802.11ax Annex E + ISP Superchannels.
 * Uses Double for RF power physics (dBm <-> mW); never used for financial currency.
 */
object RfMath {

    val FREQ_MHZ_REGEX = Regex("""\b(2[3-7]\d{2}|49\d{2}|5\d{3}|6\d{3}|7[01]\d{2})\b""")

    private val ROS_CHANNEL_REGEX =
        Regex("""^\s*(\d{4})\s*/\s*(\d{1,3})(?:\s*-\s*([Ce]+))?(?:/.*)?$""")

    val SUPPORTED_CHANNEL_WIDTHS_MHZ = listOf(5, 10, 20, 40, 80, 160, 320)

    const val CCA_PD_THRESHOLD_DBM = -82.0
    const val CCA_ED_THRESHOLD_DBM = -62.0
    const val WEAK_SIGNAL_IGNORE_CONTENTION_DBM = -85.0
    const val MIN_FLOOR_DBM = -120.0

    @Keep
    data class ParsedChannelDescriptor(
        val primaryFreqMhz: Int,
        val centerFreq0Mhz: Int,
        val widthMhz: Int,
        val extensionLayout: String? = null
    )

    fun isSupportedRfFrequency(freqMhz: Int): Boolean =
        freqMhz in 2300..2750 || freqMhz in 4900..7150

    fun isSuperchannelFrequency(freqMhz: Int): Boolean =
        freqMhz in 2300..2406 ||
            freqMhz in 2485..2750 ||
            freqMhz in 4900..5159 ||
            freqMhz in 5886..5924

    fun isUnii4Frequency(freqMhz: Int): Boolean = freqMhz in 5845..5885

    /**
     * Converts frequency in MHz to IEEE 802.11 standard channel number, or null for non-standard
     * ISP Superchannel / invalid frequencies.
     */
    fun frequencyToStandardChannel(frequencyMhz: Int): Int? = when {
        frequencyMhz == 2484 -> 14
        frequencyMhz in 2412..2472 && (frequencyMhz - 2407) % 5 == 0 -> (frequencyMhz - 2407) / 5
        frequencyMhz in 5160..5885 && (frequencyMhz - 5000) % 5 == 0 -> (frequencyMhz - 5000) / 5
        frequencyMhz == 5935 -> 2
        frequencyMhz in 5955..7115 && (frequencyMhz - 5950) % 5 == 0 -> (frequencyMhz - 5950) / 5
        else -> null
    }

    /**
     * Converts a standard IEEE 802.11 channel number and band to center frequency in MHz.
     * Returns null when the channel number is invalid or the band is non-standard Superchannel.
     */
    fun channelToFrequency(channel: Int, band: WifiBand): Int? = when (band) {
        WifiBand.BAND_2_4_GHZ -> when {
            channel == 14 -> 2484
            channel in 1..13 -> 2407 + (channel * 5)
            else -> null
        }
        WifiBand.BAND_5_GHZ -> if (channel in 32..177) 5000 + (channel * 5) else null
        WifiBand.BAND_6_GHZ -> when {
            channel == 2 -> 5935
            channel in 1..233 -> 5950 + (channel * 5)
            else -> null
        }
        WifiBand.SUPERCHANNEL_2G, WifiBand.SUPERCHANNEL_5G -> null
    }

    /**
     * Classifies a frequency in MHz into its RF band without dropping ISP Superchannels or 6 GHz.
     */
    fun frequencyToBand(frequencyMhz: Int): WifiBand = when {
        frequencyMhz in 2407..2484 -> WifiBand.BAND_2_4_GHZ
        frequencyMhz in 2300..2406 || frequencyMhz in 2485..2750 -> WifiBand.SUPERCHANNEL_2G
        frequencyMhz in 5160..5885 -> WifiBand.BAND_5_GHZ
        frequencyMhz in 5925..7150 -> WifiBand.BAND_6_GHZ
        frequencyMhz in 4900..5159 || frequencyMhz in 5886..5924 -> WifiBand.SUPERCHANNEL_5G
        frequencyMhz < 3500 -> WifiBand.BAND_2_4_GHZ
        else -> WifiBand.BAND_5_GHZ
    }

    /**
     * Structured parser for RouterOS monitor["channel"] strings (fixes C1).
     * Examples:
     * - "5180/20-Ceee/ac" -> primary=5180, width=80, center=5210, layout="Ceee"
     * - "5240/20-eeeC/ac" -> primary=5240, width=80, center=5210, layout="eeeC"
     * - "2440/20-Ce/n"    -> primary=2440, width=40, center=2450, layout="Ce"
     * - "5805/20/ac"      -> primary=5805, width=20, center=5805, layout=null
     * - "5180/10/a"       -> primary=5180, width=10, center=5180, layout=null
     */
    fun parseRouterOsChannelDescriptor(raw: String?): ParsedChannelDescriptor? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val match = ROS_CHANNEL_REGEX.find(text) ?: return null
        val primary = match.groupValues[1].toIntOrNull()?.takeIf { isSupportedRfFrequency(it) } ?: return null
        val baseSlice = match.groupValues[2].toIntOrNull()
            ?.takeIf { it in SUPPORTED_CHANNEL_WIDTHS_MHZ } ?: return null
        val layout = match.groupValues.getOrNull(3)?.takeIf { it.isNotEmpty() }
        return if (layout != null && layout.contains('C')) {
            val sliceCount = layout.length
            val totalWidth = (baseSlice * sliceCount).coerceAtMost(320)
            val cIndex = layout.indexOf('C')
            val centerOffsetMhz = ((sliceCount - 1) / 2.0 - cIndex) * baseSlice
            ParsedChannelDescriptor(
                primaryFreqMhz = primary,
                centerFreq0Mhz = (primary + centerOffsetMhz).roundToInt(),
                widthMhz = totalWidth,
                extensionLayout = layout
            )
        } else {
            ParsedChannelDescriptor(
                primaryFreqMhz = primary,
                centerFreq0Mhz = primary,
                widthMhz = baseSlice,
                extensionLayout = null
            )
        }
    }

    /**
     * Parses a RouterOS config channel-width string (e.g., "20/40mhz-Ce", "20/40/80mhz-XXXX",
     * "20mhz", "10mhz", "5mhz") without matching unrelated frequency digits.
     */
    fun parseChannelWidthConfigMhz(raw: String?): Int? {
        val text = raw?.trim()?.lowercase().orEmpty()
        if (text.isEmpty()) return null
        val nums = Regex("""\b(5|10|20|40|80|160|320)\b""").findAll(text)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .toList()
        return nums.maxOrNull()
    }

    fun dbmToMw(dbm: Double): Double = 10.0.pow(dbm / 10.0)

    fun mwToDbm(mw: Double): Double = 10.0 * log10(mw.coerceAtLeast(1e-12))

    fun sumPowersDbm(powersDbm: Collection<Double>): Double {
        if (powersDbm.isEmpty()) return MIN_FLOOR_DBM
        return mwToDbm(powersDbm.sumOf { dbmToMw(it) })
    }

    fun medianDbm(values: List<Int>): Int? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid]
        else ((sorted[mid - 1] + sorted[mid]) / 2.0).roundToInt()
    }

    /**
     * Receiver thermal noise floor reference when hardware noise-floor is unavailable:
     * N_thermal = -174 dBm/Hz + 10*log10(BW_Hz) + NF_rx (~6 dB).
     * 5MHz ~ -101, 10MHz ~ -98, 20MHz ~ -95, 40MHz ~ -92, 80MHz ~ -89, 160MHz ~ -86 dBm.
     */
    fun defaultThermalNoiseFloorDbm(widthMhz: Int): Double {
        val bwHz = widthMhz.coerceAtLeast(5) * 1_000_000.0
        return -174.0 + 10.0 * log10(bwHz) + 6.0
    }

    /**
     * Adjusts IEEE 802.11 CCA contention thresholds by +3 dB per doubling of bandwidth above 20 MHz.
     */
    fun adjustedCcaPdDbm(widthMhz: Int): Double =
        CCA_PD_THRESHOLD_DBM + 10.0 * log10((widthMhz.coerceAtLeast(5)) / 20.0)

    fun adjustedCcaEdDbm(widthMhz: Int): Double =
        CCA_ED_THRESHOLD_DBM + 10.0 * log10((widthMhz.coerceAtLeast(5)) / 20.0)

    /**
     * IEEE 802.11 OFDM Transmit Spectral Mask relative attenuation in dBr for offset [deltaFreqMhz]
     * from channel center with nominal width [widthMhz].
     * Flat 0 dBr within +/-0.45W, -20 dBr at +/-0.55W, -28 dBr at +/-1.0W, -40 dBr at +/-1.5W.
     */
    fun ofdmSpectralMaskDbr(deltaFreqMhz: Double, widthMhz: Int): Double {
        val w = widthMhz.coerceAtLeast(5).toDouble()
        val d = abs(deltaFreqMhz)
        return when {
            d <= 0.45 * w -> 0.0
            d <= 0.55 * w -> {
                val t = (d - 0.45 * w) / (0.10 * w)
                -20.0 * t
            }
            d <= 1.00 * w -> {
                val t = (d - 0.55 * w) / (0.45 * w)
                -20.0 + (-8.0 * t)
            }
            d <= 1.50 * w -> {
                val t = (d - 1.00 * w) / (0.50 * w)
                -28.0 + (-12.0 * t)
            }
            else -> -45.0
        }
    }

    /**
     * True if nominal occupied passbands [c1 - w1/2, c1 + w1/2] and [c2 - w2/2, c2 + w2/2] overlap.
     * Note: Uses strict overlap (> 0.5 MHz) so exact edge-to-edge adjacent channels (e.g., 5180/20
     * and 5200/20) are classified as ACI rather than CCI.
     */
    fun hasPassbandOverlap(center1Mhz: Double, width1Mhz: Int, center2Mhz: Double, width2Mhz: Int): Boolean {
        val half1 = width1Mhz.coerceAtLeast(5) / 2.0
        val half2 = width2Mhz.coerceAtLeast(5) / 2.0
        val overlap = minOf(center1Mhz + half1, center2Mhz + half2) -
            maxOf(center1Mhz - half1, center2Mhz - half2)
        return overlap > 0.5
    }

    /**
     * Computes average coupled power fraction (linear ratio 0..1) from an AP transmitting at
     * ([apCenterMhz], [apWidthMhz]) into a candidate receiver window ([candCenterMhz], [candWidthMhz])
     * using numerical integration across the IEEE 802.11 OFDM spectral mask.
     */
    fun computeSpectralMaskCouplingFactor(
        apCenterMhz: Double,
        apWidthMhz: Int,
        candCenterMhz: Double,
        candWidthMhz: Int,
        sampleCount: Int = 9
    ): Double {
        val halfCand = (candWidthMhz.coerceAtLeast(5) / 2.0) * 0.90
        val n = sampleCount.coerceAtLeast(3)
        var sumMwRatio = 0.0
        for (i in 0 until n) {
            val f = if (n == 1) candCenterMhz else (candCenterMhz - halfCand) + (2.0 * halfCand * i) / (n - 1)
            val attenDbr = ofdmSpectralMaskDbr(f - apCenterMhz, apWidthMhz)
            sumMwRatio += dbmToMw(attenDbr)
        }
        return (sumMwRatio / n).coerceIn(0.0, 1.0)
    }

    /**
     * Maps a 5 GHz center frequency & width to the RouterOS channel-width config string for
     * legacy `/interface/wireless` (e.g., "20mhz", "20/40mhz-Ce", "20/40/80mhz-Ceee").
     */
    fun buildLegacyChannelWidthConfig(widthMhz: Int, extensionLayout: String? = null): String {
        val cleanLayout = extensionLayout?.trim()?.takeIf { it.isNotEmpty() && it.contains('C') }
        return when (widthMhz) {
            5 -> "5mhz"
            10 -> "10mhz"
            20 -> "20mhz"
            40 -> "20/40mhz-${cleanLayout ?: "Ce"}"
            80 -> "20/40/80mhz-${cleanLayout ?: "Ceee"}"
            160 -> "20/40/80/160mhz-${cleanLayout ?: "Ceeeeeee"}"
            else -> "20mhz"
        }
    }

    /**
     * Maps a width in MHz to RouterOS v7 `/interface/wifi` & `/interface/wifiwave2` `channel.width` value.
     */
    fun buildWifiV7WidthConfig(widthMhz: Int, extensionLayout: String? = null): String {
        val suffix = extensionLayout?.trim()?.takeIf { it.isNotEmpty() && it.contains('C') }
        return when (widthMhz) {
            20 -> "20mhz"
            40 -> if (suffix != null) "20/40mhz-$suffix" else "20/40mhz"
            80 -> if (suffix != null) "20/40/80mhz-$suffix" else "20/40/80mhz"
            160 -> if (suffix != null) "20/40/80/160mhz-$suffix" else "20/40/80/160mhz"
            else -> "20mhz"
        }
    }

    /**
     * Computes actual centerFreq0Mhz for a primary channel frequency and bonded width.
     */
    fun resolveCenterFreq0Mhz(primaryFreqMhz: Int, widthMhz: Int, extensionLayout: String? = null): Int {
        if (!extensionLayout.isNullOrBlank() && extensionLayout.contains('C')) {
            val sliceCount = extensionLayout.length
            val baseSlice = (widthMhz / sliceCount.coerceAtLeast(1)).coerceAtLeast(5)
            val cIndex = extensionLayout.indexOf('C')
            val offset = ((sliceCount - 1) / 2.0 - cIndex) * baseSlice
            return (primaryFreqMhz + offset).roundToInt()
        }
        val primaryCh = frequencyToStandardChannel(primaryFreqMhz) ?: return primaryFreqMhz
        if (primaryFreqMhz in 5160..5885) {
            val spanned = WifiFrequencyHelper.getSpanned5GhzChannels(primaryCh, widthMhz)
            if (spanned.size > 1) {
                val minF = channelToFrequency(spanned.min(), WifiBand.BAND_5_GHZ) ?: primaryFreqMhz
                val maxF = channelToFrequency(spanned.max(), WifiBand.BAND_5_GHZ) ?: primaryFreqMhz
                return (minF + maxF) / 2
            }
        }
        return primaryFreqMhz
    }
}
