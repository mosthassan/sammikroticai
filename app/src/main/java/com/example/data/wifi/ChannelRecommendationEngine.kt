package com.example.data.wifi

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
     */
    fun evaluateBand(
        accessPoints: List<WifiAccessPoint>,
        band: WifiBand,
        excludedBssid: String? = null
    ): ChannelRecommendation {
        val normalizedExcluded = excludedBssid
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() && it != PLACEHOLDER_BSSID }

        val filteredAps = accessPoints.filter { ap ->
            ap.band == band &&
                (normalizedExcluded == null || ap.bssid.trim().lowercase() != normalizedExcluded)
        }

        return when (band) {
            WifiBand.BAND_2_4_GHZ -> evaluate24Ghz(filteredAps)
            WifiBand.BAND_5_GHZ -> evaluate5Ghz(filteredAps)
        }
    }

    /**
     * Maps RSSI dBm (-95..-30) to a normalized interference strength factor [0.0..1.0].
     */
    private fun normalizedRssiFactor(rssiDbm: Int): Double {
        return ((rssiDbm.coerceIn(-95, -30) + 95.0) / 65.0).coerceIn(0.0, 1.0)
    }

    private fun evaluate24Ghz(aps: List<WifiAccessPoint>): ChannelRecommendation {
        val evaluatedChannels = (1..13).toList()
        val scores = mutableListOf<ChannelScore>()

        for (channel in evaluatedChannels) {
            var coChannelCount = 0
            var adjacentChannelCount = 0
            var totalPenalty = 0.0

            for (ap in aps) {
                val channelDiff = abs(ap.channel - channel)
                val rssiWeight = normalizedRssiFactor(ap.rssiDbm)

                if (channelDiff == 0) {
                    coChannelCount++
                    // Co-channel penalty: 10 pts for very weak (-95 dBm) up to 36 pts for very strong (-30 dBm)
                    totalPenalty += 10.0 + (rssiWeight * 26.0)
                } else if (channelDiff in 1..4) {
                    adjacentChannelCount++
                    // Tapered sideband interference attenuation factor
                    val attenuation = when (channelDiff) {
                        1 -> 0.55
                        2 -> 0.35
                        3 -> 0.20
                        4 -> 0.10
                        else -> 0.0
                    }
                    totalPenalty += (6.0 + (rssiWeight * 18.0)) * attenuation
                }
            }

            // Standard non-overlapping channels (1, 6, 11) receive a slight efficiency bonus
            val standardFactor = if (channel in WifiFrequencyHelper.STANDARD_2_4_GHZ_CHANNELS) 0.90 else 1.08
            val adjustedPenalty = (totalPenalty * standardFactor).coerceIn(0.0, 100.0)
            val remainingPoints = (100.0 - adjustedPenalty).coerceIn(0.0, 100.0)
            val congestionPercent = adjustedPenalty.roundToInt().coerceIn(0, 100)

            // Every channel starts at 100 points (10 stars); clean channels stay at 8..10 stars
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
                    channelWidthMhz = 20
                )
            )
        }

        // Rank top 3 recommended channels (preferring highest stars, lowest congestion, then standard 1/6/11)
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
            append("القناة ${chosen.channel} (${chosen.frequencyMhz} MHz): ")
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
                    append("نطاق 2.4GHz مزدحم للغاية في الموقع. يُنصح بالتحويل إلى تردد 5.0GHz إن أمكن.")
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
            topRecommendedChannels = finalTop3
        )
    }

    private fun evaluate5Ghz(aps: List<WifiAccessPoint>): ChannelRecommendation {
        val standard5GhzChannels = listOf(
            36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120, 124, 128, 132, 136, 140, 149, 153, 157, 161, 165
        )
        val nonDfsChannelSet = setOf(36, 40, 44, 48, 149, 153, 157, 161)

        val scores = mutableListOf<ChannelScore>()

        for (channel in standard5GhzChannels) {
            var coChannelCount = 0
            var adjacentChannelCount = 0
            var totalPenalty = 0.0

            for (ap in aps) {
                val channelDiff = abs(ap.channel - channel)
                val rssiWeight = normalizedRssiFactor(ap.rssiDbm)

                if (channelDiff == 0) {
                    coChannelCount++
                    totalPenalty += 12.0 + (rssiWeight * 24.0)
                } else if (ap.channelWidthMhz >= 40 && channelDiff == 4) {
                    // 40/80 MHz wide channel overlap onto adjacent 20 MHz 5GHz sub-channel
                    adjacentChannelCount++
                    totalPenalty += (6.0 + (rssiWeight * 12.0)) * 0.45
                }
            }

            val adjustedPenalty = totalPenalty.coerceIn(0.0, 100.0)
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
                    frequencyMhz = WifiFrequencyHelper.channelToFrequency(channel, WifiBand.BAND_5_GHZ),
                    band = WifiBand.BAND_5_GHZ,
                    coChannelCount = coChannelCount,
                    adjacentChannelCount = adjacentChannelCount,
                    totalInterferenceEnergy = adjustedPenalty,
                    congestionPercent = congestionPercent,
                    rating = rating,
                    starRating = star,
                    channelWidthMhz = 20
                )
            )
        }

        val ranked = scores.sortedWith(
            compareByDescending<ChannelScore> { it.starRating }
                .thenBy { it.congestionPercent }
                .thenByDescending { it.channel in nonDfsChannelSet }
                .thenBy { it.totalInterferenceEnergy }
        )

        val bestNonDfs = scores.filter { it.channel in nonDfsChannelSet }.minByOrNull { it.totalInterferenceEnergy }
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

        val rationale = buildString {
            append("القناة ${chosen.channel} (${chosen.frequencyMhz} MHz): ")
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
        }

        return ChannelRecommendation(
            recommendedChannel = chosen.channel,
            recommendedFrequencyMhz = chosen.frequencyMhz,
            band = WifiBand.BAND_5_GHZ,
            rating = chosen.rating,
            congestionScore = chosen.congestionPercent,
            rationale = rationale,
            allChannelScores = finalScores,
            topRecommendedChannels = finalTop3
        )
    }
}
