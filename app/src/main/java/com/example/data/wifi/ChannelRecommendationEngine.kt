package com.example.data.wifi

import com.example.data.wifi.remote.FrequencyOccupancySample
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Physics-based RF channel recommendation engine (Phase 2 overhaul).
 *
 * Key invariants fixed:
 * - C4: Honest [EvaluationReadiness] gating — NEVER awards 10/10 "طيف نظيف" when data is
 *   passive-only, insufficient, or errored.
 * - C5: Logarithmic power summation in mW (`10^(dBm/10)`) with IEEE 802.11 CCA-PD (-82 dBm)
 *   and CCA-ED (-62 dBm) contention thresholds instead of additive linear penalties.
 * - H3/H4: Uses actual `centerFreq0Mhz` (and `centerFreq1Mhz` for 80+80); any overlapping
 *   40/80/160 MHz sub-channel is counted as true CCI/OBSS (weight 0.85x), never downgraded to ACI.
 * - H7/M2: Accepts separate [FrequencyOccupancySample] list (`%` and per-freq `noiseFloorDbm`)
 *   without fabricating fake AP RSSI markers or smearing one channel's noise floor across the band.
 * - M3: Supports `5, 10, 20, 40, 80, 160` MHz channel widths.
 * - M4: Respects [RegulatoryResolution] (`FCC_US` default fallback, `ETSI` 600s CAC on `120–128`,
 *   `SUPERCHANNEL` warnings).
 * - M8: Excludes unmeasured APs (`hasMeasuredRssi == false`) from mW power math.
 * - L5: Explicitly explains non-overlapping 2.4 GHz (`1, 6, 11`) preference in `rationale`.
 */
object ChannelRecommendationEngine {

    private const val REFERENCE_CLIENT_SIGNAL_DBM = -65.0
    private const val STALE_EXCLUDE_AGE_MS = 120_000L

    fun evaluateBand(
        accessPoints: List<WifiAccessPoint>,
        band: WifiBand,
        targetWidthMhz: Int = 20,
        includeDfs: Boolean = false,
        excludeChannel: Int? = null,
        remoteNoiseFloorDbm: Int? = null,
        remoteChannelUtilizationPercent: Int? = null,
        currentChannel: Int? = null,
        occupancySamples: List<FrequencyOccupancySample> = emptyList(),
        regulatoryResolution: RegulatoryResolution = RegulatoryDomainPolicy.resolve(
            RegulatoryDomainPreference.AUTO_FROM_ROUTER,
            null
        ),
        readinessOverride: EvaluationReadiness? = null,
        errorMessage: String? = null
    ): ChannelRecommendation {
        val safeWidth = normalizeWidthForBand(band, targetWidthMhz)

        // Exclude stale local scans (>120s), synthetic legacy MIKROTIK_FREQ_USAGE markers, and wrong band
        val bandAps = accessPoints.filter { ap ->
            ap.band == band &&
                !WifiFrequencyHelper.isMikrotikOccupancyMarker(ap) &&
                ap.ageMs <= STALE_EXCLUDE_AGE_MS
        }
        val measuredAps = bandAps.filter { it.hasMeasuredRssi }

        val bandOccupancy = occupancySamples.filter { sample ->
            RfMath.frequencyToBand(sample.freqMhz) == band
        }
        val occupancyByFreq = bandOccupancy.associateBy { it.freqMhz }

        // Determine EvaluationReadiness honestly (C4)
        val effectiveReadiness = readinessOverride ?: when {
            !errorMessage.isNullOrBlank() -> EvaluationReadiness.ERROR
            measuredAps.isEmpty() && bandOccupancy.isEmpty() -> EvaluationReadiness.INSUFFICIENT_DATA
            else -> EvaluationReadiness.READY_FULL_SCAN
        }

        if (effectiveReadiness != EvaluationReadiness.READY_FULL_SCAN) {
            return buildNonReadyRecommendation(
                band = band,
                safeWidth = safeWidth,
                readiness = effectiveReadiness,
                regulatoryResolution = regulatoryResolution,
                currentChannel = currentChannel,
                remoteNoiseFloorDbm = remoteNoiseFloorDbm,
                remoteChannelUtilizationPercent = remoteChannelUtilizationPercent,
                includeDfs = includeDfs,
                errorMessage = errorMessage
            )
        }

        return when (band) {
            WifiBand.BAND_2_4_GHZ, WifiBand.SUPERCHANNEL_2G -> evaluate24Ghz(
                measuredAps = measuredAps,
                occupancyByFreq = occupancyByFreq,
                targetWidthMhz = safeWidth,
                excludeChannel = excludeChannel,
                currentChannel = currentChannel,
                currentChannelNoiseFloorDbm = remoteNoiseFloorDbm,
                currentChannelUtilPercent = remoteChannelUtilizationPercent,
                regulatory = regulatoryResolution
            )
            WifiBand.BAND_5_GHZ, WifiBand.SUPERCHANNEL_5G, WifiBand.BAND_6_GHZ -> evaluate5Ghz(
                measuredAps = measuredAps,
                occupancyByFreq = occupancyByFreq,
                targetWidthMhz = safeWidth,
                includeDfs = includeDfs,
                excludeChannel = excludeChannel,
                currentChannel = currentChannel,
                currentChannelNoiseFloorDbm = remoteNoiseFloorDbm,
                currentChannelUtilPercent = remoteChannelUtilizationPercent,
                regulatory = regulatoryResolution
            )
        }
    }

    private fun normalizeWidthForBand(band: WifiBand, requested: Int): Int {
        return when (band) {
            WifiBand.BAND_2_4_GHZ, WifiBand.SUPERCHANNEL_2G -> when {
                requested >= 40 -> 40
                requested <= 5 -> 5
                requested <= 10 -> 10
                else -> 20
            }
            WifiBand.BAND_5_GHZ, WifiBand.SUPERCHANNEL_5G -> when {
                requested >= 160 -> 160
                requested >= 80 -> 80
                requested >= 40 -> 40
                requested <= 5 -> 5
                requested <= 10 -> 10
                else -> 20
            }
            WifiBand.BAND_6_GHZ -> when {
                requested >= 320 -> 320
                requested >= 160 -> 160
                requested >= 80 -> 80
                requested >= 40 -> 40
                else -> 20
            }
        }
    }

    private fun buildNonReadyRecommendation(
        band: WifiBand,
        safeWidth: Int,
        readiness: EvaluationReadiness,
        regulatoryResolution: RegulatoryResolution,
        currentChannel: Int?,
        remoteNoiseFloorDbm: Int?,
        remoteChannelUtilizationPercent: Int?,
        includeDfs: Boolean,
        errorMessage: String?
    ): ChannelRecommendation {
        val candidateChannels = when (band) {
            WifiBand.BAND_2_4_GHZ, WifiBand.SUPERCHANNEL_2G ->
                RegulatoryDomainPolicy.allowed24GhzChannels(regulatoryResolution.profile)
            else -> {
                val allowed = RegulatoryDomainPolicy.allowed5GhzChannels(regulatoryResolution.profile)
                if (includeDfs) allowed else allowed.filterNot { WifiFrequencyHelper.isDfsChannel(it) }
            }
        }
        val scores = candidateChannels.map { ch ->
            val freq = RfMath.channelToFrequency(ch, if (band.isSuperchannel) WifiBand.BAND_5_GHZ else band) ?: 0
            val isCurrent = currentChannel != null && ch == currentChannel
            ChannelScore(
                channel = ch,
                frequencyMhz = freq,
                band = band,
                coChannelCount = 0,
                adjacentChannelCount = 0,
                totalInterferenceEnergy = 0.0,
                congestionPercent = if (isCurrent && remoteChannelUtilizationPercent != null) remoteChannelUtilizationPercent else -1,
                rating = ChannelRating.MODERATE,
                starRating = 0, // Never award 10/10 on unmeasured/passive/errored scan (C4)
                channelWidthMhz = safeWidth,
                bestChannelRecommendation = false,
                isDfs = band == WifiBand.BAND_5_GHZ && WifiFrequencyHelper.isDfsChannel(ch),
                segmentLabel = if (band == WifiBand.BAND_5_GHZ) WifiFrequencyHelper.get5GhzSegmentLabel(ch) else "2.4 GHz",
                effectiveNoiseFloorDbm = if (isCurrent) remoteNoiseFloorDbm else null,
                measuredUtilizationPercent = if (isCurrent) remoteChannelUtilizationPercent else null,
                dfsCacSeconds = RegulatoryDomainPolicy.dfsCacSeconds(ch, regulatoryResolution),
                isNonOverlappingStandard24 = band == WifiBand.BAND_2_4_GHZ && ch in WifiFrequencyHelper.STANDARD_2_4_GHZ_CHANNELS,
                evaluationReadiness = readiness
            )
        }
        val fallbackCh = currentChannel ?: candidateChannels.firstOrNull() ?: if (band == WifiBand.BAND_2_4_GHZ) 1 else 36
        val fallbackFreq = RfMath.channelToFrequency(fallbackCh, band) ?: if (band == WifiBand.BAND_2_4_GHZ) 2412 else 5180

        val (healthLabel, rationale) = when (readiness) {
            EvaluationReadiness.PASSIVE_SINGLE_CHANNEL_ONLY ->
                "قراءة سلبية للقناة الحالية فقط" to
                    "تم جلب بيانات القناة الحالية فقط بدون فصل المشتركين (لا توجد بيانات لبقية الترددات لإصدار توصية قناة). شغّل «المسح العميق» بعد التأكيد لتقييم كامل القنوات."
            EvaluationReadiness.ERROR ->
                "تعذّر المسح — خطأ من الجهاز" to
                    "فشل جلب قياسات الترددات${errorMessage?.let { ": $it" } ?: "."} لن يتم إصدار توصية «طيف نظيف» على بيانات فاشلة."
            else ->
                "بيانات غير كافية" to
                    "لم تُرصد نقاط وصول أو عينات إشغال ترددات كافية لإصدار توصية قناة دقيقة. أعد المحاولة أو فعّل المسح العميق."
        }

        return ChannelRecommendation(
            recommendedChannel = fallbackCh,
            recommendedFrequencyMhz = fallbackFreq,
            band = band,
            rating = ChannelRating.MODERATE,
            congestionScore = -1,
            rationale = rationale,
            allChannelScores = scores,
            topRecommendedChannels = emptyList(),
            targetWidthMhz = safeWidth,
            overallHealthLabel = healthLabel,
            readiness = readiness,
            regulatoryBadgeAr = regulatoryResolution.shortBadgeAr,
            regulatoryCountryRaw = regulatoryResolution.countryRaw
        )
    }

    private fun evaluate24Ghz(
        measuredAps: List<WifiAccessPoint>,
        occupancyByFreq: Map<Int, FrequencyOccupancySample>,
        targetWidthMhz: Int,
        excludeChannel: Int?,
        currentChannel: Int?,
        currentChannelNoiseFloorDbm: Int?,
        currentChannelUtilPercent: Int?,
        regulatory: RegulatoryResolution
    ): ChannelRecommendation {
        val candidateChannels = RegulatoryDomainPolicy.allowed24GhzChannels(regulatory.profile)
        val rawScores = candidateChannels.map { channel ->
            val centerFreq = RfMath.channelToFrequency(channel, WifiBand.BAND_2_4_GHZ) ?: (2407 + channel * 5)
            val isStandardNonOverlapping = channel in WifiFrequencyHelper.STANDARD_2_4_GHZ_CHANNELS
            computePhysicalChannelScore(
                channel = channel,
                primaryFreqMhz = centerFreq,
                centerFreqMhz = centerFreq.toDouble(),
                band = WifiBand.BAND_2_4_GHZ,
                widthMhz = targetWidthMhz,
                measuredAps = measuredAps,
                occupancyByFreq = occupancyByFreq,
                currentChannel = currentChannel,
                currentChannelNoiseFloorDbm = currentChannelNoiseFloorDbm,
                currentChannelUtilPercent = currentChannelUtilPercent,
                isDfs = false,
                segmentLabel = if (isStandardNonOverlapping) "غير متداخلة (1/6/11)" else "2.4 GHz",
                isNonOverlappingStandard24 = isStandardNonOverlapping,
                regulatory = regulatory
            )
        }

        val rankedPool = if (excludeChannel != null && rawScores.size > 1) {
            rawScores.filterNot { it.channel == excludeChannel }
        } else {
            rawScores
        }

        // Slight tie-breaker preference for standard non-overlapping channels 1/6/11 (L5 documented in rationale)
        val best = rankedPool.minByOrNull { score ->
            val stdBias = if (score.isNonOverlappingStandard24) -2.5 else 1.5
            score.congestionPercent + stdBias + (score.totalInterferenceEnergy * 0.01)
        } ?: rawScores.first()

        val sortedTop = rankedPool
            .sortedWith(
                compareByDescending<ChannelScore> { it.starRating }
                    .thenBy { it.congestionPercent + if (it.isNonOverlappingStandard24) -2 else 2 }
                    .thenBy { it.noisePlusInterferenceDbm ?: -120.0 }
            )
            .take(3)

        val finalizedScores = rawScores.map { score ->
            score.copy(bestChannelRecommendation = score.channel == best.channel)
        }
        val finalizedTop = sortedTop.map { it.copy(bestChannelRecommendation = it.channel == best.channel) }

        val bestFinal = finalizedScores.first { it.channel == best.channel }
        val healthLabel = computeHealthLabel(bestFinal.starRating, bestFinal.congestionPercent)

        val rationale = buildString {
            append("القناة ${bestFinal.channel} (${bestFinal.frequencyMhz} MHz) بعرض $targetWidthMhz MHz")
            append(" — I+N = ${formatDbm(bestFinal.noisePlusInterferenceDbm)}")
            bestFinal.estimatedCinrDb?.let { append("، CINR ≈ ${it.roundToInt()} dB") }
            if (bestFinal.measuredUtilizationPercent != null) {
                append("، إشغال الهواء ${bestFinal.measuredUtilizationPercent}%")
            }
            append(".")
            if (bestFinal.coChannelCount == 0 && bestFinal.adjacentChannelCount == 0 && (bestFinal.measuredUtilizationPercent ?: 0) < 10) {
                append(" قناة هادئة بتداخل ضئيل جداً.")
            } else {
                append(" متداخلة مع ${bestFinal.coChannelCount} (CCI) و${bestFinal.adjacentChannelCount} (ACI).")
            }
            if (bestFinal.isNonOverlappingStandard24) {
                append(" تم تفضيل القنوات القياسية غير المتداخلة (1، 6، 11) لتقليل تصادمات CSMA/CA.")
            }
            if (excludeChannel != null) {
                append(" (استُبعدت القناة الحالية $excludeChannel.)")
            }
        }

        return ChannelRecommendation(
            recommendedChannel = bestFinal.channel,
            recommendedFrequencyMhz = bestFinal.frequencyMhz,
            band = WifiBand.BAND_2_4_GHZ,
            rating = bestFinal.rating,
            congestionScore = bestFinal.congestionPercent,
            rationale = rationale,
            allChannelScores = finalizedScores,
            topRecommendedChannels = finalizedTop,
            targetWidthMhz = targetWidthMhz,
            hasDfsRecommendation = false,
            dfsNoticeArabic = null,
            overallHealthLabel = healthLabel,
            readiness = EvaluationReadiness.READY_FULL_SCAN,
            regulatoryBadgeAr = regulatory.shortBadgeAr,
            regulatoryCountryRaw = regulatory.countryRaw
        )
    }

    private fun evaluate5Ghz(
        measuredAps: List<WifiAccessPoint>,
        occupancyByFreq: Map<Int, FrequencyOccupancySample>,
        targetWidthMhz: Int,
        includeDfs: Boolean,
        excludeChannel: Int?,
        currentChannel: Int?,
        currentChannelNoiseFloorDbm: Int?,
        currentChannelUtilPercent: Int?,
        regulatory: RegulatoryResolution
    ): ChannelRecommendation {
        val allowed = RegulatoryDomainPolicy.allowed5GhzChannels(regulatory.profile)
        val nonDfsAllowed = allowed.filterNot { WifiFrequencyHelper.isDfsChannel(it) }
        val nonDfsScores = nonDfsAllowed.map { channel ->
            val primaryFreq = RfMath.channelToFrequency(channel, WifiBand.BAND_5_GHZ) ?: (5000 + channel * 5)
            val centerFreq = RfMath.resolveCenterFreq0Mhz(primaryFreq, targetWidthMhz).toDouble()
            computePhysicalChannelScore(
                channel = channel,
                primaryFreqMhz = primaryFreq,
                centerFreqMhz = centerFreq,
                band = WifiBand.BAND_5_GHZ,
                widthMhz = targetWidthMhz,
                measuredAps = measuredAps,
                occupancyByFreq = occupancyByFreq,
                currentChannel = currentChannel,
                currentChannelNoiseFloorDbm = currentChannelNoiseFloorDbm,
                currentChannelUtilPercent = currentChannelUtilPercent,
                isDfs = false,
                segmentLabel = WifiFrequencyHelper.get5GhzSegmentLabel(channel),
                isNonOverlappingStandard24 = false,
                regulatory = regulatory
            )
        }
        val allNonDfsSaturated = nonDfsScores.isNotEmpty() && nonDfsScores.all { it.congestionPercent >= 60 }
        val candidateChannels = if (includeDfs || allNonDfsSaturated) {
            allowed
        } else {
            nonDfsAllowed
        }.ifEmpty { WifiFrequencyHelper.STANDARD_5_GHZ_CHANNELS }

        val rawScores = candidateChannels.map { channel ->
            val primaryFreq = RfMath.channelToFrequency(channel, WifiBand.BAND_5_GHZ) ?: (5000 + channel * 5)
            val centerFreq = RfMath.resolveCenterFreq0Mhz(primaryFreq, targetWidthMhz).toDouble()
            val isDfs = WifiFrequencyHelper.isDfsChannel(channel)
            computePhysicalChannelScore(
                channel = channel,
                primaryFreqMhz = primaryFreq,
                centerFreqMhz = centerFreq,
                band = WifiBand.BAND_5_GHZ,
                widthMhz = targetWidthMhz,
                measuredAps = measuredAps,
                occupancyByFreq = occupancyByFreq,
                currentChannel = currentChannel,
                currentChannelNoiseFloorDbm = currentChannelNoiseFloorDbm,
                currentChannelUtilPercent = currentChannelUtilPercent,
                isDfs = isDfs,
                segmentLabel = WifiFrequencyHelper.get5GhzSegmentLabel(channel),
                isNonOverlappingStandard24 = false,
                regulatory = regulatory
            )
        }

        val rankedPool = if (excludeChannel != null && rawScores.size > 1) {
            rawScores.filterNot { it.channel == excludeChannel }
        } else {
            rawScores
        }

        val best = rankedPool.minByOrNull { score ->
            val dfsBias = when {
                !score.isDfs -> 0.0
                score.dfsCacSeconds >= 600 -> 10.0 // Penalize ETSI 10-min weather radar channels slightly
                else -> 4.0
            }
            score.congestionPercent + dfsBias + (score.totalInterferenceEnergy * 0.01)
        } ?: rawScores.first()

        val sortedTop = rankedPool
            .sortedWith(
                compareByDescending<ChannelScore> { it.starRating }
                    .thenBy { it.congestionPercent + if (it.isDfs) (if (it.dfsCacSeconds >= 600) 8 else 3) else 0 }
                    .thenBy { it.noisePlusInterferenceDbm ?: -120.0 }
            )
            .take(3)

        val finalizedScores = rawScores.map { it.copy(bestChannelRecommendation = it.channel == best.channel) }
        val finalizedTop = sortedTop.map { it.copy(bestChannelRecommendation = it.channel == best.channel) }
        val bestFinal = finalizedScores.first { it.channel == best.channel }

        val spannedBest = WifiFrequencyHelper.getSpanned5GhzChannels(bestFinal.channel, targetWidthMhz)
        val dfsNotice = RegulatoryDomainPolicy.buildDfsNoticeArabic(
            channels = spannedBest,
            resolution = regulatory
        )
        val hasDfsRec = spannedBest.any { WifiFrequencyHelper.isDfsChannel(it) }
        val healthLabel = computeHealthLabel(bestFinal.starRating, bestFinal.congestionPercent)

        val rationale = buildString {
            append("القناة ${bestFinal.channel} (${bestFinal.frequencyMhz} MHz • ${bestFinal.segmentLabel}) بعرض $targetWidthMhz MHz")
            append(" — I+N = ${formatDbm(bestFinal.noisePlusInterferenceDbm)}")
            bestFinal.estimatedCinrDb?.let { append("، CINR ≈ ${it.roundToInt()} dB") }
            if (bestFinal.measuredUtilizationPercent != null) {
                append("، إشغال الهواء ${bestFinal.measuredUtilizationPercent}%")
            }
            append(".")
            if (bestFinal.coChannelCount == 0 && bestFinal.adjacentChannelCount == 0 && (bestFinal.measuredUtilizationPercent ?: 0) < 10) {
                append(" قناة خالية من التداخل.")
            } else {
                append(" متداخلة مع ${bestFinal.coChannelCount} (CCI/OBSS) و${bestFinal.adjacentChannelCount} (ACI).")
            }
            if (dfsNotice != null) append(" $dfsNotice")
            if (excludeChannel != null) append(" (استُبعدت القناة الحالية $excludeChannel.)")
        }

        return ChannelRecommendation(
            recommendedChannel = bestFinal.channel,
            recommendedFrequencyMhz = bestFinal.frequencyMhz,
            band = WifiBand.BAND_5_GHZ,
            rating = bestFinal.rating,
            congestionScore = bestFinal.congestionPercent,
            rationale = rationale,
            allChannelScores = finalizedScores,
            topRecommendedChannels = finalizedTop,
            targetWidthMhz = targetWidthMhz,
            hasDfsRecommendation = hasDfsRec,
            dfsNoticeArabic = dfsNotice,
            overallHealthLabel = healthLabel,
            readiness = EvaluationReadiness.READY_FULL_SCAN,
            regulatoryBadgeAr = regulatory.shortBadgeAr,
            regulatoryCountryRaw = regulatory.countryRaw
        )
    }

    /**
     * Core physics-based interference & utilization scorer for one candidate channel (fixes C5, H4, M2).
     */
    private fun computePhysicalChannelScore(
        channel: Int,
        primaryFreqMhz: Int,
        centerFreqMhz: Double,
        band: WifiBand,
        widthMhz: Int,
        measuredAps: List<WifiAccessPoint>,
        occupancyByFreq: Map<Int, FrequencyOccupancySample>,
        currentChannel: Int?,
        currentChannelNoiseFloorDbm: Int?,
        currentChannelUtilPercent: Int?,
        isDfs: Boolean,
        segmentLabel: String,
        isNonOverlappingStandard24: Boolean,
        regulatory: RegulatoryResolution
    ): ChannelScore {
        val ccaPd = RfMath.adjustedCcaPdDbm(widthMhz)
        val ccaEd = RfMath.adjustedCcaEdDbm(widthMhz)

        // M2: Per-frequency noise floor lookup (fallback to thermal NF; NEVER smear single-channel NF across whole band)
        val freqSample = occupancyByFreq[primaryFreqMhz]
            ?: occupancyByFreq.values.firstOrNull { abs(it.freqMhz - primaryFreqMhz) <= (widthMhz / 2) }
        val perFreqNoiseFloor = freqSample?.noiseFloorDbm
            ?: if (currentChannel != null && currentChannel == channel) currentChannelNoiseFloorDbm else null
        val thermalFloorDbm = RfMath.defaultThermalNoiseFloorDbm(widthMhz)
        val effectiveFloorDbm = perFreqNoiseFloor?.toDouble() ?: thermalFloorDbm
        val noiseFloorMw = RfMath.dbmToMw(effectiveFloorDbm)

        var cciMw = 0.0
        var aciMw = 0.0
        var weightedContentionScore = 0.0
        var coChannelCount = 0
        var adjacentChannelCount = 0
        var bssLoadSamples = mutableListOf<Int>()

        for (ap in measuredAps) {
            val apCenters = buildList {
                add(ap.centerFreq0Mhz.toDouble())
                ap.centerFreq1Mhz?.let { add(it.toDouble()) }
            }
            val apSliceWidth = if (ap.centerFreq1Mhz != null) ap.channelWidthMhz / 2 else ap.channelWidthMhz
            val apPowerDbm = ap.rssiDbm.toDouble()
            val apPowerMw = RfMath.dbmToMw(apPowerDbm)

            // Collect BSS Load utilization IE if AP sits on this channel
            if (ap.bssLoadUtilizationPercent != null &&
                apCenters.any { RfMath.hasPassbandOverlap(it, apSliceWidth, centerFreqMhz, widthMhz) }
            ) {
                bssLoadSamples.add(ap.bssLoadUtilizationPercent)
            }

            // Check nominal passband overlap (CCI / OBSS — H4 fix: wide overlapping sub-channels are ALWAYS CCI)
            val overlapsPassband = apCenters.any { apC ->
                RfMath.hasPassbandOverlap(apC, apSliceWidth, centerFreqMhz, widthMhz)
            }
            if (overlapsPassband) {
                val isPrimaryAligned = abs(ap.frequencyMhz - primaryFreqMhz) <= 2
                val obssWeight = if (isPrimaryAligned) 1.0 else 0.85
                val ccaWeight = when {
                    apPowerDbm < RfMath.WEAK_SIGNAL_IGNORE_CONTENTION_DBM -> 0.05
                    apPowerDbm < ccaPd -> 0.25
                    apPowerDbm < ccaEd -> 1.0
                    else -> 1.8
                }
                cciMw += apPowerMw * obssWeight
                coChannelCount++
                weightedContentionScore += ccaWeight * obssWeight *
                    ((apPowerDbm + 95.0) / 55.0).coerceIn(0.05, 1.35)
                continue
            }

            // Non-overlapping passband -> compute IEEE 802.11 OFDM spectral mask ACI coupling
            var bestCoupling = 0.0
            for (apC in apCenters) {
                if (abs(apC - centerFreqMhz) <= (apSliceWidth + widthMhz) * 1.6) {
                    val coupling = RfMath.computeSpectralMaskCouplingFactor(
                        apCenterMhz = apC,
                        apWidthMhz = apSliceWidth,
                        candCenterMhz = centerFreqMhz,
                        candWidthMhz = widthMhz
                    )
                    if (coupling > bestCoupling) bestCoupling = coupling
                }
            }
            if (bestCoupling > 0.0005) {
                val coupledMw = apPowerMw * bestCoupling
                val coupledDbm = RfMath.mwToDbm(coupledMw)
                if (coupledDbm >= -96.0) {
                    aciMw += coupledMw
                    adjacentChannelCount++
                    // ACI causes collisions without clean CSMA deferral -> 1.35x qualitative weight
                    val aciFactor = ((coupledDbm + 96.0) / 55.0).coerceIn(0.02, 1.2)
                    weightedContentionScore += 1.35 * aciFactor
                }
            }
        }

        // Physical I + N in dBm and estimated CINR
        val totalIPlusNMw = noiseFloorMw + cciMw + aciMw
        val iPlusNDbm = RfMath.mwToDbm(totalIPlusNMw)
        val cinrDb = (REFERENCE_CLIENT_SIGNAL_DBM - iPlusNDbm)

        // Separate airtime utilization % (never converted to dBm — fixes H7)
        val measuredUtilPercent: Int? = freqSample?.usagePercent?.roundToInt()
            ?: bssLoadSamples.takeIf { it.isNotEmpty() }?.maxOrNull()
            ?: if (currentChannel != null && currentChannel == channel) currentChannelUtilPercent else null

        // Map physical I+N rise above thermal floor into 0..100 congestion index
        val interferenceRiseDb = (iPlusNDbm - thermalFloorDbm).coerceAtLeast(0.0)
        val rfCongestion = (interferenceRiseDb * 1.65).coerceIn(0.0, 90.0)
        val contentionBoost = (weightedContentionScore * 6.5).coerceIn(0.0, 35.0)
        val combinedRf = (rfCongestion + contentionBoost).coerceIn(0.0, 100.0)

        val finalCongestion = if (measuredUtilPercent != null) {
            // Blend real measured utilization % directly with RF power congestion
            val util = measuredUtilPercent.toDouble().coerceIn(0.0, 100.0)
            maxOf(combinedRf * 0.60 + util * 0.40, util * 0.85).roundToInt().coerceIn(0, 100)
        } else {
            combinedRf.roundToInt().coerceIn(0, 100)
        }

        val rating = when {
            finalCongestion <= 15 -> ChannelRating.EXCELLENT
            finalCongestion <= 40 -> ChannelRating.GOOD
            finalCongestion <= 70 -> ChannelRating.MODERATE
            else -> ChannelRating.CONGESTED
        }
        val starRating = (10.0 - (finalCongestion / 11.1)).roundToInt().coerceIn(1, 10)
        val dfsCac = if (isDfs) RegulatoryDomainPolicy.dfsCacSeconds(channel, regulatory) else 0

        return ChannelScore(
            channel = channel,
            frequencyMhz = primaryFreqMhz,
            band = band,
            coChannelCount = coChannelCount,
            adjacentChannelCount = adjacentChannelCount,
            totalInterferenceEnergy = totalIPlusNMw * 1_000_000.0, // pW for tie-break readability
            congestionPercent = finalCongestion,
            rating = rating,
            starRating = starRating,
            channelWidthMhz = widthMhz,
            bestChannelRecommendation = false,
            isDfs = isDfs,
            segmentLabel = segmentLabel,
            effectiveNoiseFloorDbm = perFreqNoiseFloor,
            noisePlusInterferenceDbm = iPlusNDbm,
            cciPowerDbm = if (cciMw > 0.0) RfMath.mwToDbm(cciMw) else null,
            aciPowerDbm = if (aciMw > 0.0) RfMath.mwToDbm(aciMw) else null,
            estimatedCinrDb = cinrDb,
            measuredUtilizationPercent = measuredUtilPercent,
            dfsCacSeconds = dfsCac,
            isNonOverlappingStandard24 = isNonOverlappingStandard24,
            evaluationReadiness = EvaluationReadiness.READY_FULL_SCAN
        )
    }

    private fun computeHealthLabel(bestStarRating: Int, bestCongestion: Int): String = when {
        bestStarRating >= 9 && bestCongestion <= 15 -> "طيف نظيف"
        bestStarRating >= 7 && bestCongestion <= 40 -> "تداخل منخفض"
        bestStarRating >= 5 -> "ازدحام متوسط"
        else -> "تشويش مرتفع"
    }

    private fun formatDbm(value: Double?): String =
        if (value == null) "—" else "${value.roundToInt()} dBm"
}
