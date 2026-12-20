package com.example.domain.wifi

import com.example.data.network.NetworkDevice
import com.example.data.wifi.RfMath
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import com.example.data.wifi.remote.RemoteNoiseFloorSnapshot
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteSpectrumResult
import java.util.Locale

/**
 * Two-layer band compatibility engine used across both UI (remote scan button, band chips,
 * sector picker) and service logic ([com.example.data.network.ChannelApplierService] and
 * [com.example.ui.wifi.WifiSpectrumViewModel]) to prevent applying a mismatched frequency band
 * (such as 2.4 GHz on a 5 GHz PowerBeam M5).
 */
object SectorBandCompat {

    private val DUAL_BAND_TOKENS = listOf(
        "hap ac",
        "wap ac",
        "cap ac",
        "hap ax",
        "cap ax",
        "wap ax",
        "rb4011",
        "audience",
        "dual-band",
        "dual band",
        "2.4/5",
        "2.4+5",
        "ac1200",
        "ac1750",
        "ac1900",
        "ax1800",
        "ax3000"
    )

    private val FIVE_GHZ_REGEX = Regex(
        """(?i)(?:^|[\s\-_/()])(?:m5|5ac|5g|5ghz|5\.0\s*ghz|5\.8\s*ghz|5\.8g|nanostation\s*5|nanobeam\s*5|powerbeam\s*5|powerbeam\s*m5|litebeam\s*5|litebeam\s*m5|rocket\s*5|rocket\s*m5|prism\s*5|lhg\s*5|sxtsq\s*5|sxt\s*5|qrt\s*5|dynadish\s*5|netmetal\s*5|netbox\s*5|basebox\s*5|omnitik\s*5|disc\s*lite\s*5|disc\s*5|groove\s*5|metal\s*5|mantbox\s*15s|mantbox\s*19s|pbe-5|pbe-m5|lbe-5|lbe-m5|nbe-5|ns-5|nsm5|locom5|loco5ac|rm5)(?:$|[\s\-_/()])"""
    )

    private val TWO_FOUR_GHZ_REGEX = Regex(
        """(?i)(?:^|[\s\-_/()])(?:m2|2ac|2\.4g|2\.4ghz|2\.4\s*ghz|nanostation\s*2|nanobeam\s*2|powerbeam\s*2|powerbeam\s*m2|rocket\s*2|rocket\s*m2|bullet\s*m2|picostation\s*m2|picom2|lhg\s*2|sxtsq\s*2|sxt\s*2|basebox\s*2|groove\s*2|metal\s*2|omnitik\s*2|pbe-m2|nsm2|locom2|rm2)(?:$|[\s\-_/()])"""
    )

    /**
     * Normalizes extended 5 GHz superchannel into [WifiBand.BAND_5_GHZ] for compatibility checks.
     */
    fun normalizeBand(band: WifiBand): WifiBand = when (band) {
        WifiBand.SUPERCHANNEL_5G -> WifiBand.BAND_5_GHZ
        else -> band
    }

    /**
     * Detects supported Wi-Fi bands for [device] with priority:
     * 1. Live/cached remote noise floor telemetry ([cachedNoiseFloor])
     * 2. Explicit [device.frequency] (unless legacy generic `"5500 MHz"` contradicts an explicit 2.4 GHz model)
     * 3. Device [NetworkDevice.model] / [NetworkDevice.name]
     * 4. Unambiguous [detectedInterfaceName] hint
     *
     * Returns an empty set when band cannot be determined reliably.
     */
    fun detectDeviceSupportedBands(
        device: NetworkDevice,
        detectedInterfaceName: String? = null,
        cachedNoiseFloor: RemoteNoiseFloorSnapshot? = null
    ): Set<WifiBand> {
        // 1. Live telemetry from a real remote scan is ground truth
        if (cachedNoiseFloor != null) {
            val freq = cachedNoiseFloor.currentFrequencyMhz
            if (freq != null && RfMath.isSupportedRfFrequency(freq)) {
                return setOf(normalizeBand(RfMath.frequencyToBand(freq)))
            }
            return setOf(normalizeBand(cachedNoiseFloor.band))
        }

        val modelBands = detectBandsFromModelText("${device.model} ${device.name}")

        // 2. Stored device frequency
        val freqText = device.frequency.trim()
        if (freqText.isNotBlank()) {
            val (parsedCh, parsedFreq) = WifiFrequencyHelper.parseChannelAndFrequency(freqText)
            val freqBand = when {
                parsedFreq != null && RfMath.isSupportedRfFrequency(parsedFreq) ->
                    normalizeBand(RfMath.frequencyToBand(parsedFreq))
                parsedCh != null ->
                    normalizeBand(WifiFrequencyHelper.getBandForChannel(parsedCh))
                else -> null
            }
            if (freqBand != null) {
                val isLegacyDefault5500 = freqText.equals("5500 MHz", ignoreCase = true)
                if (isLegacyDefault5500 && modelBands == setOf(WifiBand.BAND_2_4_GHZ)) {
                    return modelBands
                }
                // If model is known dual-band, preserve dual-band capability
                if (modelBands.size > 1) return modelBands
                return setOf(freqBand)
            }
        }

        // 3. Model / name heuristics
        if (modelBands.isNotEmpty()) {
            return modelBands
        }

        // 4. Unambiguous wireless interface name hints
        val ifaceBands = detectBandsFromInterfaceName(detectedInterfaceName ?: device.wirelessInterface)
        if (ifaceBands.isNotEmpty()) {
            return ifaceBands
        }

        return emptySet()
    }

    /**
     * Derives the preferred initial band when selecting a [RemoteScanTarget]:
     * (a) cached scan result, (b) device frequency, (c) model/name.
     */
    fun derivePreferredBand(
        target: RemoteScanTarget,
        cachedResult: RemoteSpectrumResult? = null
    ): WifiBand? {
        if (cachedResult != null) {
            val freq = cachedResult.noiseFloor.currentFrequencyMhz
            if (freq != null && RfMath.isSupportedRfFrequency(freq)) {
                return normalizeBand(RfMath.frequencyToBand(freq))
            }
            return normalizeBand(cachedResult.noiseFloor.band)
        }
        val supported = detectTargetSupportedBands(target)
        return when {
            supported.size == 1 -> supported.first()
            WifiBand.BAND_5_GHZ in supported -> WifiBand.BAND_5_GHZ
            supported.isNotEmpty() -> supported.first()
            else -> null
        }
    }

    /**
     * Returns the supported bands for a [RemoteScanTarget] (empty set when unknown/unrestricted).
     */
    fun detectTargetSupportedBands(
        target: RemoteScanTarget,
        cachedNoiseFloor: RemoteNoiseFloorSnapshot? = null
    ): Set<WifiBand> {
        val device = target.sourceDevice
        if (device != null) {
            return detectDeviceSupportedBands(
                device = device,
                detectedInterfaceName = target.preferredInterface.ifBlank { null },
                cachedNoiseFloor = cachedNoiseFloor
            )
        }
        if (cachedNoiseFloor != null) {
            val freq = cachedNoiseFloor.currentFrequencyMhz
            if (freq != null && RfMath.isSupportedRfFrequency(freq)) {
                return setOf(normalizeBand(RfMath.frequencyToBand(freq)))
            }
            return setOf(normalizeBand(cachedNoiseFloor.band))
        }
        return detectBandsFromModelText("${target.model} ${target.displayName}")
    }

    /**
     * Returns `true` if [device] supports [band] (or its supported band is unknown).
     * Returns `false` whenever the device is known to operate strictly on a different band
     * (e.g. a 5 GHz PowerBeam M5 returns `false` for [WifiBand.BAND_2_4_GHZ]).
     */
    fun supports(
        device: NetworkDevice,
        band: WifiBand,
        detectedInterfaceName: String? = null,
        cachedNoiseFloor: RemoteNoiseFloorSnapshot? = null
    ): Boolean {
        val supported = detectDeviceSupportedBands(device, detectedInterfaceName, cachedNoiseFloor)
        if (supported.isEmpty()) return true
        return normalizeBand(band) in supported
    }

    /**
     * Validates whether [targetFrequencyMhz] can be safely applied to [device].
     * Returns `null` when compatible, or a localized Arabic error message when rejected.
     */
    fun validateApplyBand(
        device: NetworkDevice,
        targetFrequencyMhz: Int,
        detectedBand: WifiBand? = null,
        detectedInterfaceName: String? = null,
        cachedNoiseFloor: RemoteNoiseFloorSnapshot? = null,
        requireKnownBand: Boolean = false
    ): String? {
        val targetBand = normalizeBand(RfMath.frequencyToBand(targetFrequencyMhz))
        val supported = if (detectedBand != null) {
            setOf(normalizeBand(detectedBand))
        } else {
            detectDeviceSupportedBands(
                device = device,
                detectedInterfaceName = detectedInterfaceName,
                cachedNoiseFloor = cachedNoiseFloor
            )
        }

        if (supported.isEmpty()) {
            return if (requireKnownBand) {
                "نطاق الراديو غير معروف لهذا الجهاز بعد. يرجى تنفيذ فحص آمن (SAFE_PASSIVE) أولاً لاكتشاف النطاق الفعلي قبل تطبيق التردد."
            } else {
                null
            }
        }

        if (targetBand !in supported) {
            val deviceBandLabel = supported.joinToString(" / ") { it.title }
            return "نطاق التردد الجديد (${targetBand.title}) لا يطابق نطاق الجهاز ($deviceBandLabel). تم إيقاف التطبيق لحماية الرابط اللاسلكي."
        }
        return null
    }

    private fun detectBandsFromModelText(raw: String): Set<WifiBand> {
        val text = raw.trim()
        if (text.isEmpty()) return emptySet()
        val lower = text.lowercase(Locale.ROOT)
        if (DUAL_BAND_TOKENS.any { lower.contains(it) }) {
            return setOf(WifiBand.BAND_2_4_GHZ, WifiBand.BAND_5_GHZ)
        }
        val has5 = FIVE_GHZ_REGEX.containsMatchIn(text)
        val has24 = TWO_FOUR_GHZ_REGEX.containsMatchIn(text)
        return when {
            has5 && has24 -> setOf(WifiBand.BAND_2_4_GHZ, WifiBand.BAND_5_GHZ)
            has5 -> setOf(WifiBand.BAND_5_GHZ)
            has24 -> setOf(WifiBand.BAND_2_4_GHZ)
            else -> emptySet()
        }
    }

    private fun detectBandsFromInterfaceName(raw: String?): Set<WifiBand> {
        val clean = WirelessInterfaceSanitizer.pick(raw)?.lowercase(Locale.ROOT) ?: return emptySet()
        return when {
            clean.contains("5g") || clean.endsWith("-5") || clean.endsWith("_5") -> setOf(WifiBand.BAND_5_GHZ)
            clean.contains("2g") || clean.contains("24g") || clean.endsWith("-2") -> setOf(WifiBand.BAND_2_4_GHZ)
            else -> emptySet()
        }
    }
}
