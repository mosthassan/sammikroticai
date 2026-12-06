package com.example.data.wifi

import com.example.data.wifi.remote.RemoteNoiseFloorSnapshot
import kotlin.math.abs
import kotlin.math.roundToInt

object ChannelRecommendationEngine {

    private const val PLACEHOLDER_BSSID = "02:00:00:00:00:00"

    /**
     * Evaluates channel congestion and calculates the best recommended channel for the given band.
     *
     * @param accessPoints Scanned access points from hardware scan.
     * @param band Target frequency band (2.4 GHz or 5.0 GHz).
     * @param excludedBssid Optional BSSID of the currently connected AP so the user's own strong
     *                      tower/router signal does not artificially tank channel star ratings.
     * @param targetWidthMhz Target channel width (20 / 40 / 80 MHz) used for interference span evaluation.
     * @param remoteNoiseFloor Optional remote telemetry snapshot providing real radio noise floor & utilization.
     */
    fun evaluateBand(
        accessPoints: List<WifiAccessPoint>,
        band: WifiBand,
        excludedBssid: String? = null,
        targetWidthMhz: Int = 20,
        remoteNoiseFloor: RemoteNoiseFloorSnapshot? = null
    ): ChannelRecommendation {
        val normalizedExcluded = excludedBssid
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() && it != PLACEHOLDER_BSSID }

        val filteredAps = accessPoints.filter { ap ->
            ap.band == band &&
                (normalizedExcluded == null || ap.bssid.trim().lowercase() != normalizedExcluded)
        }
        val activeNoiseSnapshot = remoteNoiseFloor?.takeIf { it.band == band }

        return when (band) {
            WifiBand.BAND_2_4_GHZ -> evaluate24Ghz(
                aps = filteredAps,
                targetWidthMhz = if (targetWidthMhz >= 40) 40 else 20,
                remoteNoiseFloor = activeNoiseSnapshot
            )
            WifiBand.BAND_5_GHZ -> evaluate5Ghz(
                aps = filteredAps,
                targetWidthMhz = when {
                    targetWidthMhz >= 80 -> 80
                    targetWidthMhz >= 40 -> 40
                    else -> 20
                },
                remoteNoiseFloor = activeNoiseSnapshot
            )
        }
    }

    /**
     * Maps RSSI dBm (-95..-30) to a normalized interference strength factor [0.0..1.0].
     */
    private fun normalizedRssiFactor(rssiDbm: Int): Double {
        return ((rssiDbm.coerceIn(-95, -30) + 95.0) / 65.0).coerceIn(0.0, 1.0)
    }

    private fun computeRemoteNoisePenalty(
        channel: Int,
        remoteNoiseFloor: RemoteNoiseFloorSnapshot?
    ): Double {
        if (remoteNoiseFloor == null) return 0.0
        var extra = 0.0
        val nf = remoteNoiseFloor.noiseFloorDbm
        if (nf != null && nf > -84) {
            val bandFloorPenalty = ((nf + 84).coerceIn(1, 20) * 1.1)
            extra += if (remoteNoiseFloor.currentChannel == channel) bandFloorPenalty * 1.35 else bandFloorPenalty * 0.5
        }
        if (remoteNoiseFloor.currentChannel == channel) {
            val util = remoteNoiseFloor.channelUtilizationPercent
            if (util != null && util >= 20) {
                extra += ((util - 15) * 0.35).coerceIn(0.0, 22.0)
            }
        }
        return extra
    }

    private fun computeHealthLabel(chosen: ChannelScore, remoteNoiseFloor: RemoteNoiseFloorSnapshot?): String {
        val util = remoteNoiseFloor?.channelUtilizationPercent
        return when {
            chosen.starRating >= 9 && (util == null || util < 25) -> "طيف نظيف"
            chosen.starRating >= 7 -> "إشغال منخفض"
            chosen.starRating >= 5 -> "ازدحام متوسط"
            else -> "ازدحام مرتفع"
        }
    }

    private fun evaluate24Ghz(
        aps: List<WifiAccessPoint>,
        targetWidthMhz: Int,
        remoteNoiseFloor: RemoteNoiseFloorSnapshot?
    ): ChannelRecommendation {
        val evaluatedChannels = (1..13).toList()
        val scores = mutableListOf<ChannelScore>()
        val adjacentSpan = if (targetWidthMhz >= 40) 6 else 4

        for (channel in evaluatedChannels) {
            var coChannelCount = 0
            var adjacentChannelCount = 0
            var totalPenalty = 0.0

            for (ap in aps) {
                val channelDiff = abs(ap.channel - channel)
                val rssiWeight = normalizedRssiFactor(ap.rssiDbm)
                val wideSpreadBonus = if (ap.channelWidthMhz >= 40 && channelDiff in 1..4) 1 else 0

                if (channelDiff == 0) {
                    coChannelCount++
                    totalPenalty += 10.0 + (rssiWeight * 26.0)
                } else if (channelDiff in 1..adjacentSpan || wideSpreadBonus == 1) {
                    adjacentChannelCount++
                    val attenuation = when {
                        channelDiff == 1 -> 0.55
                        channelDiff == 2 -> 0.35
                        channelDiff == 3 -> 0.20
                        channelDiff == 4 -> 0.10
                        else -> 0.12
                    }
                    val targetWideFactor = if (targetWidthMhz >= 40) 1.2 else 1.0
                    totalPenalty += (6.0 + (rssiWeight * 18.0)) * attenuation * targetWideFactor
                }
            }

            totalPenalty += computeRemoteNoisePenalty(channel, remoteNoiseFloor)

            val standardFactor = if (channel in WifiFrequencyHelper.STANDARD_2_4_GHZ_CHANNELS) 0.90 else 1.08
            val adjustedPenalty = (totalPenalty * standardFactor).coerceIn(0.0, 100.0)
            val remainingPoints = (100.0 - adjustedPenalty).coerceIn(0.0, 100.0)
            val congestionPercent = adjustedPenalty.roundToInt().coerceIn(0, 100)
            val star = (remainingPoints / 10.0).roundToInt().coerceIn(1, 10)

            val rating = when {
                star >= 9 && coChannelCount == 0 -> ChannelRating.EXCELLENT
                star >= 8 -> ChannelRating.GOOD
                star >= 5 -> ChannelRating.MODERATE
                else -> ChannelRating.CONGESTED
            }

            scores.add(
                ChannelScore(
                    channel = channel,
                    frequencyMhz = WifiFrequencyHelper.channelToFrequency(channel, WifiBand.BAND_2_4_GHZ),
                    band = WifiBand.BAND_2_4_GHZ,
                    coChannelCount = coChannelCount,
                    adjacentChannelCount = adjacentChannelCount,
                    totalInterferenceEnergy = adjustedPenalty,
                    congestionPercent = congestionPercent,
                    rating = rating,
                    starRating = star,
                    channelWidthMhz = targetWidthMhz,
                    isDfs = false,
                    segmentLabel = "ISM 2.4G",
                    effectiveNoiseFloorDbm = if (remoteNoiseFloor?.currentChannel == channel) {
                        remoteNoiseFloor.noiseFloorDbm
                    } else null
                )
            )
        }

        val ranked = scores.sortedWith(
            compareByDescending<ChannelScore> { it.starRating }
                .thenBy { it.congestionPercent }
                .thenByDescending { it.channel in WifiFrequencyHelper.STANDARD_2_4_GHZ_CHANNELS }
                .thenBy { it.totalInterferenceEnergy }
        )

        val standardScores = scores.filter { it.channel in WifiFrequencyHelper.STANDARD_2_4_GHZ_CHANNELS }
        val bestStandard = standardScores.minByOrNull { it.totalInterferenceEnergy }
        val chosen = if (bestStandard != null && bestStandard.congestionPercent <= 50) {
            bestStandard
        } else {
            ranked.first()
        }

        val top3Channels = buildList {
            add(chosen)
            ranked.forEach { candidate ->
                if (size < 3 && none { it.channel == candidate.channel }) {
                    add(candidate)
                }
            }
        }
        val top3Set = top3Channels.map { it.channel }.toSet()

        val finalScores = scores.map { score ->
            score.copy(bestChannelRecommendation = score.channel in top3Set && score.starRating >= 7)
        }
        val finalTop3 = top3Channels.map { top ->
            finalScores.firstOrNull { it.channel == top.channel } ?: top
        }

        val rationale = buildString {
            append("القناة ${chosen.channel} (${chosen.frequencyMhz} MHz • ${targetWidthMhz}MHz): ")
            when (chosen.rating) {
                ChannelRating.EXCELLENT -> {
                    append("نظيفة وخالية من التداخل (${chosen.starRating}/10 نجوم). الخيار الأمثل لبث السيكتور.")
                }
                ChannelRating.GOOD -> {
                    append("تداخل منخفض (${chosen.coChannelCount} شبكات على نفس القناة، ${chosen.starRating}/10 نجوم). كفاءة إرسال عالية.")
                }
                ChannelRating.MODERATE -> {
                    append("تداخل متوسط في نطاق 2.4GHz (${chosen.starRating}/10 نجوم). أقل القنوات ازدحاماً حالياً.")
                }
                ChannelRating.CONGESTED -> {
                    append("نطاق 2.4GHz مزدحم للغاية في الموقع. يُنصح بالتحويل إلى تردد 5.0GHz أو عرض 20MHz إن أمكن.")
                }
            }
        }

        return ChannelRecommendation(
            recommendedChannel = chosen.channel,
            recommendedFrequencyMhz = chosen.frequencyMhz,
            band = WifiBand.BAND_2_4_GHZ,
            rating = chosen.rating,
            congestionScore = chosen.congestionPercent,
            rationale = rationale,
            allChannelScores = finalScores,
            topRecommendedChannels = finalTop3,
            targetWidthMhz = targetWidthMhz,
            hasDfsRecommendation = false,
            dfsNoticeArabic = null,
            overallHealthLabel = computeHealthLabel(chosen, remoteNoiseFloor)
        )
    }

    private fun evaluate5Ghz(
        aps: List<WifiAccessPoint>,
        targetWidthMhz: Int,
        remoteNoiseFloor: RemoteNoiseFloorSnapshot?
    ): ChannelRecommendation {
        val standard5GhzChannels = WifiFrequencyHelper.ALL_5_GHZ_CHANNELS
        val nonDfsChannelSet = WifiFrequencyHelper.STANDARD_5_GHZ_CHANNELS.toSet()

        val scores = mutableListOf<ChannelScore>()

        for (channel in standard5GhzChannels) {
            val candidateSpan = WifiFrequencyHelper.getSpanned5GhzChannels(channel, targetWidthMhz)
            val blockIsDfs = candidateSpan.any { WifiFrequencyHelper.isDfsChannel(it) }
            val segment = WifiFrequencyHelper.get5GhzSegmentLabel(channel)

            var coChannelCount = 0
            var adjacentChannelCount = 0
            var totalPenalty = 0.0

            for (ap in aps) {
                val rssiWeight = normalizedRssiFactor(ap.rssiDbm)
                val apSpan = WifiFrequencyHelper.getSpanned5GhzChannels(ap.channel, ap.channelWidthMhz)

                if (ap.channel == channel) {
                    coChannelCount++
                    totalPenalty += 12.0 + (rssiWeight * 24.0)
                } else if (apSpan.any { it in candidateSpan } || (ap.channelWidthMhz >= 40 && abs(ap.channel - channel) == 4)) {
                    adjacentChannelCount++
                    totalPenalty += (6.0 + (rssiWeight * 12.0)) * 0.55
                }
            }

            totalPenalty += computeRemoteNoisePenalty(channel, remoteNoiseFloor)

            val adjustedPenalty = totalPenalty.coerceIn(0.0, 100.0)
            val remainingPoints = (100.0 - adjustedPenalty).coerceIn(0.0, 100.0)
            val congestionPercent = adjustedPenalty.roundToInt().coerceIn(0, 100)
            val star = (remainingPoints / 10.0).roundToInt().coerceIn(1, 10)

            val rating = when {
                star >= 9 && coChannelCount == 0 && adjacentChannelCount == 0 -> ChannelRating.EXCELLENT
                star >= 8 -> ChannelRating.GOOD
                star >= 5 -> ChannelRating.MODERATE
                else -> ChannelRating.CONGESTED
            }

            scores.add(
                ChannelScore(
                    channel = channel,
                    frequencyMhz = WifiFrequencyHelper.channelToFrequency(channel, WifiBand.BAND_5_GHZ),
                    band = WifiBand.BAND_5_GHZ,
                    coChannelCount = coChannelCount,
                    adjacentChannelCount = adjacentChannelCount,
                    totalInterferenceEnergy = adjustedPenalty,
                    congestionPercent = congestionPercent,
                    rating = rating,
                    starRating = star,
                    channelWidthMhz = targetWidthMhz,
                    isDfs = blockIsDfs,
                    segmentLabel = segment,
                    effectiveNoiseFloorDbm = if (remoteNoiseFloor?.currentChannel == channel) {
                        remoteNoiseFloor.noiseFloorDbm
                    } else null
                )
            )
        }

        val ranked = scores.sortedWith(
            compareByDescending<ChannelScore> { it.starRating }
                .thenBy { it.congestionPercent }
                .thenBy { it.isDfs }
                .thenByDescending { it.channel in nonDfsChannelSet }
                .thenBy { it.totalInterferenceEnergy }
        )

        val bestNonDfs = scores.filter { !it.isDfs && it.channel in nonDfsChannelSet }
            .minByOrNull { it.totalInterferenceEnergy }
        val chosen = if (bestNonDfs != null && bestNonDfs.congestionPercent == 0) {
            bestNonDfs
        } else {
            ranked.first()
        }

        val top3Channels = buildList {
            add(chosen)
            ranked.forEach { candidate ->
                if (size < 3 && none { it.channel == candidate.channel }) {
                    add(candidate)
                }
            }
        }
        val top3Set = top3Channels.map { it.channel }.toSet()

        val finalScores = scores.map { score ->
            score.copy(bestChannelRecommendation = score.channel in top3Set && score.starRating >= 7)
        }
        val finalTop3 = top3Channels.map { top ->
            finalScores.firstOrNull { it.channel == top.channel } ?: top
        }

        val anyDfsTop = chosen.isDfs || finalTop3.any { it.isDfs }
        val dfsNotice = if (anyDfsTop) {
            "تنبيه DFS (قنوات 52-144): يتطلب فحص رادار (CAC 60 ثانية) قبل عودة البث عند التطبيق على السيكتور."
        } else null

        val rationale = buildString {
            append("القناة ${chosen.channel} (${chosen.frequencyMhz} MHz • ${chosen.segmentLabel} • ${targetWidthMhz}MHz): ")
            when (chosen.rating) {
                ChannelRating.EXCELLENT -> {
                    append("نطاق 5GHz فائق السرعة ونظيف تماماً (${chosen.starRating}/10 نجوم). ممتاز للربط اللاسلكي Backhaul.")
                }
                ChannelRating.GOOD -> {
                    append("تداخل راديوي ضعيف جداً (${chosen.coChannelCount} شبكات، ${chosen.starRating}/10 نجوم). سرعات نقل عالية وثابتة.")
                }
                else -> {
                    append("أفضل قناة متاحة في نطاق 5GHz في هذه البيئة (${chosen.starRating}/10 نجوم).")
                }
            }
            if (chosen.isDfs) {
                append(" (قناة DFS — تحتاج انتظار CAC ~60ث).")
            }
        }

        return ChannelRecommendation(
            recommendedChannel = chosen.channel,
            recommendedFrequencyMhz = chosen.frequencyMhz,
            band = WifiBand.BAND_5_GHZ,
            rating = chosen.rating,
            congestionScore = chosen.congestionPercent,
            rationale = rationale,
            allChannelScores = finalScores,
            topRecommendedChannels = finalTop3,
            targetWidthMhz = targetWidthMhz,
            hasDfsRecommendation = anyDfsTop,
            dfsNoticeArabic = dfsNotice,
            overallHealthLabel = computeHealthLabel(chosen, remoteNoiseFloor)
        )
    }
}
