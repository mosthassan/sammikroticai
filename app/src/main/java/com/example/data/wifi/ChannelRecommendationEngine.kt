package com.example.data.wifi

import com.example.data.wifi.remote.FrequencyOccupancySample
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Physics-based RF channel recommendation engine with credibility & anti-oscillation guarantees:
 * - CRED-1: Fair band-wide ambient noise floor reference (`ambientBandFloorDbm`) and symmetric
 *   utilization blending so single-channel NF/util never unfairly penalizes the active channel.
 * - CRED-2: Own-AP / Virtual-AP BSSID exclusion (`excludedBssids`, 5-byte/LAA prefix on current
 *   channel) + own connected-client airtime discount on `frequency-usage`.
 * - CRED-3: Strict 2.4 GHz CCI (exact channel `<= 2 MHz`) vs Partial-Overlap ACI (`3..22 MHz`
 *   via OFDM spectral mask integration with 1.35x uncoordinated collision weight), while 5/6 GHz
 *   bonded sub-channel overlap remains true CCI/OBSS.
 * - CRED-4: Unsampled-channel disqualification guard when frequency-usage samples are present.
 * - CRED-5: Switching Hysteresis (`STAY_ON_CURRENT` when current channel is already clean `<= 22%`
 *   & `>= 8` stars OR when alternative gain is `< 15%` congestion AND `< 5.5 dB` I+N).
 */
object ChannelRecommendationEngine {

    private const val REFERENCE_CLIENT_SIGNAL_DBM = -65.0
    private const val STALE_EXCLUDE_AGE_MS = 120_000L
    private const val HYSTERESIS_MIN_CONGESTION_GAIN = 15
    private const val HYSTERESIS_MIN_SINR_GAIN_DB = 5.5
    private const val CLEAN_CURRENT_MAX_CONGESTION = 22
    private const val CLEAN_CURRENT_MIN_STARS = 8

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
        errorMessage: String? = null,
        excludedBssids: Set<String> = emptySet(),
        excludedSsidsOnCurrentChannel: Set<String> = emptySet(),
        ownConnectedClientsCount: Int = 0
    ): ChannelRecommendation {
        val safeWidth = normalizeWidthForBand(band, targetWidthMhz)
        val normalizedExcludedMacs = excludedBssids.mapNotNull { normalizeMac(it).takeIf(String::isNotEmpty) }.toSet()
        val normalizedExcludedSsids = excludedSsidsOnCurrentChannel
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

        // Exclude stale local scans (>120s), synthetic legacy MIKROTIK_FREQ_USAGE markers, and wrong band
        val bandAps = accessPoints.filter { ap ->
            ap.band == band &&
                !WifiFrequencyHelper.isMikrotikOccupancyMarker(ap) &&
                ap.ageMs <= STALE_EXCLUDE_AGE_MS
        }
        val measuredBeforeSelfFilter = bandAps.filter { it.hasMeasuredRssi }
        val measuredAps = measuredBeforeSelfFilter.filterNot { ap ->
            isOwnRadioAp(
                ap = ap,
                normalizedExcludedMacs = normalizedExcludedMacs,
                normalizedExcludedSsids = normalizedExcludedSsids,
                currentChannel = currentChannel
            )
        }

        val bandOccupancy = occupancySamples.filter { sample ->
            RfMath.frequencyToBand(sample.freqMhz) == band
        }
        val occupancyByFreq = bandOccupancy.associateBy { it.freqMhz }

        // Determine EvaluationReadiness honestly (C4)
        val effectiveReadiness = readinessOverride ?: when {
            !errorMessage.isNullOrBlank() -> EvaluationReadiness.ERROR
            measuredAps.isEmpty() &&
                measuredBeforeSelfFilter.isEmpty() &&
                bandOccupancy.isEmpty() &&
                remoteNoiseFloorDbm == null -> EvaluationReadiness.INSUFFICIENT_DATA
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
                ownConnectedClientsCount = ownConnectedClientsCount.coerceAtLeast(0),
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
                ownConnectedClientsCount = ownConnectedClientsCount.coerceAtLeast(0),
                regulatory = regulatoryResolution
            )
        }
    }

    internal fun normalizeMac(raw: String): String {
        val hexOnly = raw.trim().uppercase().replace(Regex("[^0-9A-F]"), "")
        if (hexOnly.length != 12) return raw.trim().uppercase()
        return hexOnly.chunked(2).joinToString(":")
    }

    private fun isOwnRadioAp(
        ap: WifiAccessPoint,
        normalizedExcludedMacs: Set<String>,
        normalizedExcludedSsids: Set<String>,
        currentChannel: Int?
    ): Boolean {
        val apMac = normalizeMac(ap.bssid)
        if (apMac.isNotEmpty() && apMac in normalizedExcludedMacs) return true

        val onCurrentChannel = currentChannel != null && ap.channel == currentChannel
        if (onCurrentChannel && apMac.length == 17 && normalizedExcludedMacs.isNotEmpty()) {
            val apPrefix5 = apMac.substring(0, 14) // First 5 bytes: XX:XX:XX:XX:XX
            val apFirstByte = apMac.substring(0, 2).toIntOrNull(16)
            val apMidBytes = apMac.substring(3, 14) // Bytes 2..5
            for (excl in normalizedExcludedMacs) {
                if (excl.length != 17) continue
                // Standard Virtual AP (same 5-byte OUI+NIC prefix on the same active radio channel)
                if (apPrefix5 == excl.substring(0, 14)) return true
                // RouterOS Locally-Administered Virtual AP (bit 1 of byte 0 toggled, bytes 2..5 identical)
                val exclFirstByte = excl.substring(0, 2).toIntOrNull(16)
                if (apFirstByte != null && exclFirstByte != null &&
                    (apFirstByte xor exclFirstByte) == 0x02 &&
                    apMidBytes == excl.substring(3, 14)
                ) {
                    return true
                }
            }
        }

        if (onCurrentChannel && normalizedExcludedSsids.isNotEmpty()) {
            val cleanSsid = ap.ssid.trim().lowercase()
            if (cleanSsid.isNotEmpty() && cleanSsid in normalizedExcludedSsids) return true
        }
        return false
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

    private fun resolveAmbientBandFloorDbm(
        widthMhz: Int,
        occupancyByFreq: Map<Int, FrequencyOccupancySample>,
        currentChannelNoiseFloorDbm: Int?
    ): Double {
        val thermalFloorDbm = RfMath.defaultThermalNoiseFloorDbm(widthMhz)
        val measuredNoiseFloors = occupancyByFreq.values.mapNotNull { it.noiseFloorDbm }
        return when {
            measuredNoiseFloors.size >= 3 ->
                RfMath.medianDbm(measuredNoiseFloors)?.toDouble() ?: thermalFloorDbm
            currentChannelNoiseFloorDbm != null && measuredNoiseFloors.size < 2 -> {
                // CRED-1: Equal band baseline when only current-channel NF is available.
                // If current NF > -78 dBm, anchor peers at -82 dBm so only confirmed non-Wi-Fi excess counts.
                if (currentChannelNoiseFloorDbm > -78) {
                    -82.0
                } else {
                    currentChannelNoiseFloorDbm.toDouble().coerceIn(-96.0, -78.0)
                }
            }
            else -> thermalFloorDbm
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
                evaluationReadiness = readiness,
                isUnsampled = !isCurrent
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
            regulatoryCountryRaw = regulatoryResolution.countryRaw,
            action = RecommendationAction.INSUFFICIENT_DATA,
            currentChannelScore = scores.firstOrNull { it.channel == currentChannel }
        )
    }

    private data class HysteresisDecision(
        val chosen: ChannelScore,
        val action: RecommendationAction,
        val currentScore: ChannelScore?,
        val improvementPercent: Int,
        val improvementDb: Double
    )

    private fun resolveHysteresisDecision(
        rawScores: List<ChannelScore>,
        eligiblePool: List<ChannelScore>,
        currentChannel: Int?,
        excludeChannel: Int?,
        rankMetric: (ChannelScore) -> Double
    ): HysteresisDecision {
        val fallbackBest = eligiblePool.minByOrNull(rankMetric) ?: rawScores.first()
        val currentScore = currentChannel?.let { ch -> rawScores.firstOrNull { it.channel == ch } }

        // If caller explicitly excluded currentChannel, honor exclusion without STAY_ON_CURRENT
        if (currentChannel == null || (excludeChannel != null && excludeChannel == currentChannel)) {
            return HysteresisDecision(
                chosen = fallbackBest,
                action = RecommendationAction.SWITCH_RECOMMENDED,
                currentScore = currentScore,
                improvementPercent = 0,
                improvementDb = 0.0
            )
        }

        if (currentScore == null || currentScore.isUnsampled) {
            return HysteresisDecision(
                chosen = fallbackBest,
                action = RecommendationAction.SWITCH_RECOMMENDED,
                currentScore = currentScore,
                improvementPercent = 0,
                improvementDb = 0.0
            )
        }

        val bestAlternative = eligiblePool
            .filterNot { it.channel == currentChannel }
            .minByOrNull(rankMetric)

        if (bestAlternative == null) {
            return HysteresisDecision(
                chosen = currentScore,
                action = RecommendationAction.STAY_ON_CURRENT,
                currentScore = currentScore,
                improvementPercent = 0,
                improvementDb = 0.0
            )
        }

        val congestionGain = currentScore.congestionPercent - bestAlternative.congestionPercent
        val sinrGainDb = (currentScore.noisePlusInterferenceDbm ?: -95.0) -
            (bestAlternative.noisePlusInterferenceDbm ?: -95.0)

        val currentAlreadyClean = currentScore.congestionPercent <= CLEAN_CURRENT_MAX_CONGESTION &&
            currentScore.starRating >= CLEAN_CURRENT_MIN_STARS
        val marginalGainOnly = congestionGain < HYSTERESIS_MIN_CONGESTION_GAIN &&
            sinrGainDb < HYSTERESIS_MIN_SINR_GAIN_DB

        return if (currentAlreadyClean || marginalGainOnly) {
            HysteresisDecision(
                chosen = currentScore,
                action = RecommendationAction.STAY_ON_CURRENT,
                currentScore = currentScore,
                improvementPercent = congestionGain.coerceAtLeast(0),
                improvementDb = sinrGainDb.coerceAtLeast(0.0)
            )
        } else {
            HysteresisDecision(
                chosen = bestAlternative,
                action = RecommendationAction.SWITCH_RECOMMENDED,
                currentScore = currentScore,
                improvementPercent = congestionGain.coerceAtLeast(0),
                improvementDb = sinrGainDb.coerceAtLeast(0.0)
            )
        }
    }

    private fun evaluate24Ghz(
        measuredAps: List<WifiAccessPoint>,
        occupancyByFreq: Map<Int, FrequencyOccupancySample>,
        targetWidthMhz: Int,
        excludeChannel: Int?,
        currentChannel: Int?,
        currentChannelNoiseFloorDbm: Int?,
        currentChannelUtilPercent: Int?,
        ownConnectedClientsCount: Int,
        regulatory: RegulatoryResolution
    ): ChannelRecommendation {
        val candidateChannels = RegulatoryDomainPolicy.allowed24GhzChannels(regulatory.profile)
        val ambientBandFloorDbm = resolveAmbientBandFloorDbm(
            widthMhz = targetWidthMhz,
            occupancyByFreq = occupancyByFreq,
            currentChannelNoiseFloorDbm = currentChannelNoiseFloorDbm
        )
        val hasComparativeUtil = occupancyByFreq.size >= 2 ||
            measuredAps.count { it.bssLoadUtilizationPercent != null } >= 2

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
                ambientBandFloorDbm = ambientBandFloorDbm,
                hasComparativeUtil = hasComparativeUtil,
                currentChannel = currentChannel,
                currentChannelNoiseFloorDbm = currentChannelNoiseFloorDbm,
                currentChannelUtilPercent = currentChannelUtilPercent,
                ownConnectedClientsCount = ownConnectedClientsCount,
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
        // CRED-4: Disqualify unsampled channels from winning when occupancy samples exist
        val sampledPool = rankedPool.filterNot { it.isUnsampled }.ifEmpty { rankedPool }

        val rankMetric24: (ChannelScore) -> Double = { score ->
            val stdBias = if (score.isNonOverlappingStandard24) -2.5 else 1.5
            score.congestionPercent + stdBias + (score.totalInterferenceEnergy * 0.01)
        }

        val decision = resolveHysteresisDecision(
            rawScores = rawScores,
            eligiblePool = sampledPool,
            currentChannel = currentChannel,
            excludeChannel = excludeChannel,
            rankMetric = rankMetric24
        )
        val best = decision.chosen

        val sortedTop = sampledPool
            .sortedWith(
                compareByDescending<ChannelScore> { it.channel == best.channel }
                    .thenByDescending { it.starRating }
                    .thenBy { it.congestionPercent + if (it.isNonOverlappingStandard24) -2 else 2 }
                    .thenBy { it.noisePlusInterferenceDbm ?: -120.0 }
            )
            .take(3)

        val finalizedScores = rawScores.map { score ->
            score.copy(bestChannelRecommendation = score.channel == best.channel)
        }
        val finalizedTop = sortedTop.map { it.copy(bestChannelRecommendation = it.channel == best.channel) }

        val bestFinal = finalizedScores.first { it.channel == best.channel }
        val currentFinal = decision.currentScore?.let { cur ->
            finalizedScores.firstOrNull { it.channel == cur.channel }
        }
        val healthLabel = computeHealthLabel(bestFinal.starRating, bestFinal.congestionPercent)

        val rationale = buildString {
            if (decision.action == RecommendationAction.STAY_ON_CURRENT) {
                append("يُنصح بالبقاء على القناة الحالية ${bestFinal.channel} (${bestFinal.frequencyMhz} MHz) — مستقرة ولا يوجد بديل يتفوق بهامش يستدعي فصل المشتركين")
            } else {
                append("القناة ${bestFinal.channel} (${bestFinal.frequencyMhz} MHz) بعرض $targetWidthMhz MHz")
                if (currentFinal != null && decision.improvementPercent > 0) {
                    append(" — تحسّن متوقع ${decision.improvementPercent}% (${decision.improvementDb.roundToInt()} dB)")
                }
            }
            append(" — I+N = ${formatDbm(bestFinal.noisePlusInterferenceDbm)}")
            bestFinal.estimatedCinrDb?.let { append("، CINR ≈ ${it.roundToInt()} dB") }
            if (bestFinal.measuredUtilizationPercent != null) {
                append("، إشغال الهواء ${bestFinal.measuredUtilizationPercent}%")
            }
            append(".")
            if (bestFinal.coChannelCount == 0 && bestFinal.adjacentChannelCount == 0 && (bestFinal.measuredUtilizationPercent ?: 0) < 10) {
                append(" قناة هادئة بتداخل ضئيل جداً.")
            } else {
                append(" متداخلة مع ${bestFinal.coChannelCount} على نفس القناة (CCI) و${bestFinal.adjacentChannelCount} مجاورة (ACI).")
            }
            if (ownConnectedClientsCount > 0 && currentChannel != null) {
                append(" تم تعويض ترافيك مشتركيك المتصلين ($ownConnectedClientsCount) لتجنب احتسابه كتشويش خارجي.")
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
            regulatoryCountryRaw = regulatory.countryRaw,
            action = decision.action,
            currentChannelScore = currentFinal,
            improvementPercent = decision.improvementPercent,
            improvementDb = decision.improvementDb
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
        ownConnectedClientsCount: Int,
        regulatory: RegulatoryResolution
    ): ChannelRecommendation {
        val allowed = RegulatoryDomainPolicy.allowed5GhzChannels(regulatory.profile)
        val nonDfsAllowed = allowed.filterNot { WifiFrequencyHelper.isDfsChannel(it) }
        val ambientBandFloorDbm = resolveAmbientBandFloorDbm(
            widthMhz = targetWidthMhz,
            occupancyByFreq = occupancyByFreq,
            currentChannelNoiseFloorDbm = currentChannelNoiseFloorDbm
        )
        val hasComparativeUtil = occupancyByFreq.size >= 2 ||
            measuredAps.count { it.bssLoadUtilizationPercent != null } >= 2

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
                ambientBandFloorDbm = ambientBandFloorDbm,
                hasComparativeUtil = hasComparativeUtil,
                currentChannel = currentChannel,
                currentChannelNoiseFloorDbm = currentChannelNoiseFloorDbm,
                currentChannelUtilPercent = currentChannelUtilPercent,
                ownConnectedClientsCount = ownConnectedClientsCount,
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
                ambientBandFloorDbm = ambientBandFloorDbm,
                hasComparativeUtil = hasComparativeUtil,
                currentChannel = currentChannel,
                currentChannelNoiseFloorDbm = currentChannelNoiseFloorDbm,
                currentChannelUtilPercent = currentChannelUtilPercent,
                ownConnectedClientsCount = ownConnectedClientsCount,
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
        val sampledPool = rankedPool.filterNot { it.isUnsampled }.ifEmpty { rankedPool }

        val rankMetric5: (ChannelScore) -> Double = { score ->
            val dfsBias = when {
                !score.isDfs -> 0.0
                score.dfsCacSeconds >= 600 -> 10.0
                else -> 4.0
            }
            score.congestionPercent + dfsBias + (score.totalInterferenceEnergy * 0.01)
        }

        val decision = resolveHysteresisDecision(
            rawScores = rawScores,
            eligiblePool = sampledPool,
            currentChannel = currentChannel,
            excludeChannel = excludeChannel,
            rankMetric = rankMetric5
        )
        val best = decision.chosen

        val sortedTop = sampledPool
            .sortedWith(
                compareByDescending<ChannelScore> { it.channel == best.channel }
                    .thenByDescending { it.starRating }
                    .thenBy { it.congestionPercent + if (it.isDfs) (if (it.dfsCacSeconds >= 600) 8 else 3) else 0 }
                    .thenBy { it.noisePlusInterferenceDbm ?: -120.0 }
            )
            .take(3)

        val finalizedScores = rawScores.map { it.copy(bestChannelRecommendation = it.channel == best.channel) }
        val finalizedTop = sortedTop.map { it.copy(bestChannelRecommendation = it.channel == best.channel) }
        val bestFinal = finalizedScores.first { it.channel == best.channel }
        val currentFinal = decision.currentScore?.let { cur ->
            finalizedScores.firstOrNull { it.channel == cur.channel }
        }

        val spannedBest = WifiFrequencyHelper.getSpanned5GhzChannels(bestFinal.channel, targetWidthMhz)
        val dfsNotice = RegulatoryDomainPolicy.buildDfsNoticeArabic(
            channels = spannedBest,
            resolution = regulatory
        )
        val hasDfsRec = spannedBest.any { WifiFrequencyHelper.isDfsChannel(it) }
        val healthLabel = computeHealthLabel(bestFinal.starRating, bestFinal.congestionPercent)

        val rationale = buildString {
            if (decision.action == RecommendationAction.STAY_ON_CURRENT) {
                append("يُنصح بالبقاء على القناة الحالية ${bestFinal.channel} (${bestFinal.frequencyMhz} MHz • ${bestFinal.segmentLabel}) — مستقرة ولا يوجد بديل يتفوق بهامش يستدعي التغيير")
            } else {
                append("القناة ${bestFinal.channel} (${bestFinal.frequencyMhz} MHz • ${bestFinal.segmentLabel}) بعرض $targetWidthMhz MHz")
                if (currentFinal != null && decision.improvementPercent > 0) {
                    append(" — تحسّن متوقع ${decision.improvementPercent}% (${decision.improvementDb.roundToInt()} dB)")
                }
            }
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
            if (ownConnectedClientsCount > 0 && currentChannel != null) {
                append(" تم تعويض ترافيك مشتركيك المتصلين ($ownConnectedClientsCount) على القناة الحالية.")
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
            regulatoryCountryRaw = regulatory.countryRaw,
            action = decision.action,
            currentChannelScore = currentFinal,
            improvementPercent = decision.improvementPercent,
            improvementDb = decision.improvementDb
        )
    }

    /**
     * Core physics-based interference & utilization scorer for one candidate channel.
     */
    private fun computePhysicalChannelScore(
        channel: Int,
        primaryFreqMhz: Int,
        centerFreqMhz: Double,
        band: WifiBand,
        widthMhz: Int,
        measuredAps: List<WifiAccessPoint>,
        occupancyByFreq: Map<Int, FrequencyOccupancySample>,
        ambientBandFloorDbm: Double,
        hasComparativeUtil: Boolean,
        currentChannel: Int?,
        currentChannelNoiseFloorDbm: Int?,
        currentChannelUtilPercent: Int?,
        ownConnectedClientsCount: Int,
        isDfs: Boolean,
        segmentLabel: String,
        isNonOverlappingStandard24: Boolean,
        regulatory: RegulatoryResolution
    ): ChannelScore {
        val ccaPd = RfMath.adjustedCcaPdDbm(widthMhz)
        val ccaEd = RfMath.adjustedCcaEdDbm(widthMhz)
        val is24GhzBand = band == WifiBand.BAND_2_4_GHZ || band == WifiBand.SUPERCHANNEL_2G
        val isCurrentChannel = currentChannel != null && currentChannel == channel

        // Tight frequency-sample lookup so 2.4 GHz neighbors (5 MHz apart) don't steal each other's sample
        val matchToleranceMhz = if (is24GhzBand) 2 else (if (widthMhz <= 20) 5 else widthMhz / 2)
        val freqSample = occupancyByFreq[primaryFreqMhz]
            ?: occupancyByFreq.values.firstOrNull { abs(it.freqMhz - primaryFreqMhz) <= matchToleranceMhz }
        val isUnsampled = occupancyByFreq.isNotEmpty() && freqSample == null

        // CRED-1: Fair ambient noise floor across band; never punish active channel against -95 dBm
        val thermalFloorDbm = RfMath.defaultThermalNoiseFloorDbm(widthMhz)
        val effectiveFloorDbm: Double = when {
            freqSample?.noiseFloorDbm != null -> freqSample.noiseFloorDbm.toDouble()
            isCurrentChannel && currentChannelNoiseFloorDbm != null && currentChannelNoiseFloorDbm > -78 ->
                currentChannelNoiseFloorDbm.toDouble()
            else -> ambientBandFloorDbm
        }
        val displayNoiseFloorDbm: Int? = freqSample?.noiseFloorDbm
            ?: if (isCurrentChannel) currentChannelNoiseFloorDbm else null
        val noiseFloorMw = RfMath.dbmToMw(effectiveFloorDbm)

        var cciMw = 0.0
        var aciMw = 0.0
        var weightedContentionScore = 0.0
        var coChannelCount = 0
        var adjacentChannelCount = 0
        val bssLoadSamples = mutableListOf<Int>()

        for (ap in measuredAps) {
            val apCenters = buildList {
                add(ap.centerFreq0Mhz.toDouble())
                ap.centerFreq1Mhz?.let { add(it.toDouble()) }
            }
            val apSliceWidth = if (ap.centerFreq1Mhz != null) ap.channelWidthMhz / 2 else ap.channelWidthMhz
            val apPowerDbm = ap.rssiDbm.toDouble()
            val apPowerMw = RfMath.dbmToMw(apPowerDbm)
            val freqDeltaMhz = abs(ap.frequencyMhz - primaryFreqMhz)

            // CRED-3: In 2.4 GHz, ONLY exact same channel (<= 2 MHz) is CCI; channels 3..22 MHz away
            // go strictly to Partial-Overlap ACI via spectral mask coupling + 1.35x collision factor.
            // In 5/6 GHz, any overlapping 40/80/160 MHz sub-channel remains true CCI/OBSS.
            val isTrueCoChannel = if (is24GhzBand) {
                freqDeltaMhz <= 2
            } else {
                apCenters.any { apC ->
                    RfMath.hasPassbandOverlap(apC, apSliceWidth, centerFreqMhz, widthMhz)
                }
            }

            if (ap.bssLoadUtilizationPercent != null && isTrueCoChannel) {
                bssLoadSamples.add(ap.bssLoadUtilizationPercent)
            }

            if (isTrueCoChannel) {
                val isPrimaryAligned = freqDeltaMhz <= 2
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

            // Partial-Overlap (2.4 GHz 3..22 MHz) & Adjacent channel -> IEEE 802.11 OFDM spectral mask coupling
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
                    // Uncoordinated partial-overlap / ACI causes collisions without CSMA/CA -> 1.35x weight
                    val aciFactor = ((coupledDbm + 96.0) / 55.0).coerceIn(0.02, 1.2)
                    weightedContentionScore += 1.35 * aciFactor
                }
            }
        }

        // Physical I + N in dBm and estimated CINR
        val totalIPlusNMw = noiseFloorMw + cciMw + aciMw
        val iPlusNDbm = RfMath.mwToDbm(totalIPlusNMw)
        val cinrDb = (REFERENCE_CLIENT_SIGNAL_DBM - iPlusNDbm)

        // CRED-2: Own-BSS Airtime Discount on current channel frequency-usage
        val ownClientAirtimeDiscount = if (isCurrentChannel && ownConnectedClientsCount > 0) {
            (ownConnectedClientsCount * 2.5).coerceAtMost(25.0)
        } else {
            0.0
        }

        val displayUtilPercent: Int? = freqSample?.usagePercent?.roundToInt()
            ?: bssLoadSamples.takeIf { it.isNotEmpty() }?.maxOrNull()
            ?: if (isCurrentChannel) currentChannelUtilPercent else null

        // CRED-1: Only blend utilization into congestion when comparative utilization data exists
        val scoringUtilPercent: Double? = when {
            freqSample != null -> (freqSample.usagePercent - ownClientAirtimeDiscount).coerceIn(0.0, 100.0)
            bssLoadSamples.isNotEmpty() -> bssLoadSamples.maxOrNull()?.toDouble()?.coerceIn(0.0, 100.0)
            isCurrentChannel && currentChannelUtilPercent != null && hasComparativeUtil ->
                (currentChannelUtilPercent.toDouble() - ownClientAirtimeDiscount).coerceIn(0.0, 100.0)
            else -> null
        }

        // Map physical I+N rise above thermal floor into 0..100 congestion index
        val interferenceRiseDb = (iPlusNDbm - thermalFloorDbm).coerceAtLeast(0.0)
        val rfCongestion = (interferenceRiseDb * 1.65).coerceIn(0.0, 90.0)
        val contentionBoost = (weightedContentionScore * 6.5).coerceIn(0.0, 35.0)
        val combinedRf = (rfCongestion + contentionBoost).coerceIn(0.0, 100.0)

        val finalCongestion = if (scoringUtilPercent != null) {
            maxOf(combinedRf * 0.60 + scoringUtilPercent * 0.40, scoringUtilPercent * 0.85)
                .roundToInt()
                .coerceIn(0, 100)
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
            effectiveNoiseFloorDbm = displayNoiseFloorDbm,
            noisePlusInterferenceDbm = iPlusNDbm,
            cciPowerDbm = if (cciMw > 0.0) RfMath.mwToDbm(cciMw) else null,
            aciPowerDbm = if (aciMw > 0.0) RfMath.mwToDbm(aciMw) else null,
            estimatedCinrDb = cinrDb,
            measuredUtilizationPercent = displayUtilPercent,
            dfsCacSeconds = dfsCac,
            isNonOverlappingStandard24 = isNonOverlappingStandard24,
            evaluationReadiness = EvaluationReadiness.READY_FULL_SCAN,
            isUnsampled = isUnsampled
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
