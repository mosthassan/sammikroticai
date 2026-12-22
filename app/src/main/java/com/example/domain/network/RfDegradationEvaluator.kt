package com.example.domain.network

import java.util.Calendar
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure, deterministic RF Link Degradation & Interference Evaluator.
 *
 * Implements:
 * 1. Four mandatory false-alarm guards:
 *    - Main router unreachable or CPU > 85% -> pause cycle cleanly
 *    - 100% packet loss -> skip (DeviceOutageWatchdog owns total outage; prevents duplicate alerts)
 *    - Idle sector (0 connected clients) -> ignore CCQ completely; alert ONLY if NF jumps >= +10 dB AND reaches >= -75 dBm
 *    - Per-device mute window -> track state without emitting alert
 * 2. LinkHealthScore (0..100) from Noise Penalty (0..40) + Quality Penalty (0..35) + Transport Penalty (0..30)
 * 3. Adaptive EWMA baseline (alpha = 0.08, warmup 6 samples) with strict Baseline Freeze Guard
 *    (never update EWMA while healthScore < 75 so the system never normalizes ongoing interference)
 * 4. Debounce & Hysteresis:
 *    - Confirm DEGRADED_ACTIVE: 3 consecutive checks < 60, OR 2 consecutive critical checks < 40
 *    - Confirm RECOVERED (HEALTHY): 2 consecutive checks >= 75 (+15 pt hysteresis gap)
 * 5. Deterministic Root Cause Classifier & 24-hour pattern recurrence tracking.
 */
object RfDegradationEvaluator {

    const val EWMA_ALPHA = 0.08
    const val WARMUP_SAMPLES = 6
    const val BASELINE_FREEZE_THRESHOLD = 75
    const val DEGRADED_SCORE_THRESHOLD = 60
    const val CRITICAL_SCORE_THRESHOLD = 40
    const val RECOVERY_SCORE_THRESHOLD = 75
    const val DEGRADED_CONSECUTIVE_REQUIRED = 3
    const val CRITICAL_CONSECUTIVE_REQUIRED = 2
    const val RECOVERY_CONSECUTIVE_REQUIRED = 2
    const val MAX_SAFE_ROUTER_CPU_PERCENT = 85
    const val DEFAULT_BASELINE_NOISE_DBM = -92.0
    const val DEFAULT_BASELINE_CCQ_PERCENT = 92.0
    const val DEFAULT_BASELINE_RTT_MS = 12.0

    /**
     * Evaluates a single passive telemetry sample against [existingBaseline] and advances
     * the EWMA baseline (when healthy) and debounce/hysteresis state machine.
     */
    fun evaluate(
        sample: SafeLinkTelemetrySample,
        existingBaseline: PerDeviceRollingBaseline?,
        routerCpuPercent: Int? = null,
        routerReachable: Boolean = true,
        hourOfDayOverride: Int? = null
    ): RfEvaluationOutcome {
        val base = existingBaseline ?: PerDeviceRollingBaseline(
            deviceId = sample.deviceId,
            deviceName = sample.deviceName,
            deviceIp = sample.deviceIp
        )

        // Guard 1: Main router unreachable or CPU > 85% -> pause without advancing counters
        if (!routerReachable || (routerCpuPercent != null && routerCpuPercent > MAX_SAFE_ROUTER_CPU_PERCENT)) {
            val reason = if (!routerReachable) "الراوتر الرئيسي غير متاح" else "ضغط معالج الراوتر مرتفع ($routerCpuPercent%)"
            return RfEvaluationOutcome(
                updatedBaseline = base,
                evaluation = RfHealthEvaluation(
                    healthScore = base.lastHealthScore,
                    noisePenalty = 0,
                    qualityPenalty = 0,
                    transportPenalty = 0,
                    rootCause = base.lastRootCause,
                    isSkippedGuard = true,
                    skipReason = reason,
                    isDegradedSample = false,
                    isCriticalSample = false,
                    isHealthySample = !base.isCurrentlyDegraded,
                    summaryArabic = "تم تعليق فحص جودة الرابط مؤقتاً: $reason"
                ),
                transition = RfWatchdogTransition.NONE
            )
        }

        // Guard 2: 100% packet loss -> total outage belongs exclusively to DeviceOutageWatchdog
        if (sample.packetLossPercent != null && sample.packetLossPercent >= 100) {
            return RfEvaluationOutcome(
                updatedBaseline = base,
                evaluation = RfHealthEvaluation(
                    healthScore = base.lastHealthScore,
                    noisePenalty = 0,
                    qualityPenalty = 0,
                    transportPenalty = 0,
                    rootCause = null,
                    isSkippedGuard = true,
                    skipReason = "انقطاع كلي 100% — يتولاه حارس الانقطاع",
                    isDegradedSample = false,
                    isCriticalSample = false,
                    isHealthySample = false,
                    summaryArabic = "انقطاع كلي (100% فقد) — متروك لحارس الانقطاع لمنع تكرار التنبيهات."
                ),
                transition = RfWatchdogTransition.NONE
            )
        }

        val isIdleSector = sample.connectedClientsCount != null && sample.connectedClientsCount == 0

        // Reference baselines (use learned EWMA once available, else conservative RF defaults)
        val refNoiseDbm = base.ewmaNoiseFloorDbm ?: DEFAULT_BASELINE_NOISE_DBM
        val refCcq = base.ewmaTxCcqPercent ?: DEFAULT_BASELINE_CCQ_PERCENT
        val refRttMs = base.ewmaRttAvgMs ?: DEFAULT_BASELINE_RTT_MS

        val deltaNf = if (sample.noiseFloorDbm != null) {
            sample.noiseFloorDbm.toDouble() - refNoiseDbm
        } else {
            0.0
        }

        // 1. Noise Penalty (0..40)
        val noisePenalty = computeNoisePenalty(sample.noiseFloorDbm, deltaNf)

        // 2. Quality Penalty (0..48) — Guard 3: Idle sector ignores CCQ completely!
        val qualityPenalty = if (isIdleSector) {
            0
        } else {
            computeQualityPenalty(
                txCcqPercent = sample.txCcqPercent,
                refCcq = refCcq,
                hwRetriesPercent = sample.hwRetriesPercent,
                airmaxQualityPercent = sample.airmaxQualityPercent,
                avgStationSignalDbm = sample.avgStationSignalDbm,
                airmaxCapacityPercent = sample.airmaxCapacityPercent
            )
        }

        // 3. Transport Penalty (0..30)
        val transportPenalty = computeTransportPenalty(
            rttAvgMs = sample.rttAvgMs,
            refRttMs = refRttMs,
            rttJitterMs = sample.rttJitterMs,
            packetLossPercent = sample.packetLossPercent
        )

        // Guard 3 enforcement for Idle Sector (0 connected clients):
        // Never alert unless noise floor itself jumped >= +10 dB AND reached >= -75 dBm.
        val idleSevereNoiseCondition = isIdleSector &&
            sample.noiseFloorDbm != null &&
            sample.noiseFloorDbm >= -75 &&
            deltaNf >= 10.0

        val rawHealthScore = (100 - noisePenalty - qualityPenalty - transportPenalty).coerceIn(0, 100)
        val effectiveHealthScore = if (isIdleSector && !idleSevereNoiseCondition) {
            rawHealthScore.coerceAtLeast(RECOVERY_SCORE_THRESHOLD)
        } else if (idleSevereNoiseCondition) {
            rawHealthScore.coerceAtMost(DEGRADED_SCORE_THRESHOLD - 1)
        } else {
            rawHealthScore
        }

        val isCriticalSample = effectiveHealthScore < CRITICAL_SCORE_THRESHOLD
        val isDegradedSample = effectiveHealthScore < DEGRADED_SCORE_THRESHOLD
        val isHealthySample = effectiveHealthScore >= RECOVERY_SCORE_THRESHOLD

        val rootCause = if (isDegradedSample) {
            classifyRootCause(
                sample = sample,
                deltaNf = deltaNf,
                isIdleSector = isIdleSector
            )
        } else {
            null
        }

        // Baseline Freeze Guard: update EWMA ONLY while healthy (healthScore >= 75)
        val canUpdateBaseline = effectiveHealthScore >= BASELINE_FREEZE_THRESHOLD && !base.isCurrentlyDegraded
        val nextSampleCount = if (canUpdateBaseline) base.sampleCount + 1 else base.sampleCount
        val nextEwmaNf = if (canUpdateBaseline && sample.noiseFloorDbm != null) {
            updateEwma(base.ewmaNoiseFloorDbm, sample.noiseFloorDbm.toDouble(), nextSampleCount)
        } else {
            base.ewmaNoiseFloorDbm
        }
        val nextEwmaCcq = if (canUpdateBaseline && !isIdleSector && sample.txCcqPercent != null) {
            updateEwma(base.ewmaTxCcqPercent, sample.txCcqPercent.toDouble(), nextSampleCount)
        } else {
            base.ewmaTxCcqPercent
        }
        val nextEwmaRtt = if (canUpdateBaseline && sample.rttAvgMs != null) {
            updateEwma(base.ewmaRttAvgMs, sample.rttAvgMs, nextSampleCount)
        } else {
            base.ewmaRttAvgMs
        }
        val nextEwmaSignal = if (canUpdateBaseline && sample.avgStationSignalDbm != null) {
            updateEwma(base.ewmaSignalDbm, sample.avgStationSignalDbm.toDouble(), nextSampleCount)
        } else {
            base.ewmaSignalDbm
        }

        // Debounce & Hysteresis state machine
        var nextDegradedCount = if (isDegradedSample) base.consecutiveDegradedCount + 1 else 0
        var nextCriticalCount = if (isCriticalSample) base.consecutiveCriticalCount + 1 else 0
        var nextRecoveredCount = if (isHealthySample) base.consecutiveRecoveredCount + 1 else 0
        var nextIsDegraded = base.isCurrentlyDegraded
        var nextDegradedSince = base.degradedSinceEpochMs
        var nextLastAlertedAt = base.lastAlertedAtEpochMs
        var transition = RfWatchdogTransition.NONE

        val hourlyCounts = base.normalizedHourlyCounts().toMutableList()
        val currentHour = (hourOfDayOverride ?: resolveHourOfDay(sample.capturedAtEpochMs)).coerceIn(0, 23)

        if (!base.isCurrentlyDegraded) {
            val confirmDegraded = nextDegradedCount >= DEGRADED_CONSECUTIVE_REQUIRED ||
                nextCriticalCount >= CRITICAL_CONSECUTIVE_REQUIRED
            if (confirmDegraded) {
                nextIsDegraded = true
                nextDegradedSince = sample.capturedAtEpochMs
                nextRecoveredCount = 0
                hourlyCounts[currentHour] = (hourlyCounts[currentHour] + 1).coerceAtMost(999)
                if (!base.isMuted(sample.capturedAtEpochMs)) {
                    transition = RfWatchdogTransition.ALERT_DEGRADED
                    nextLastAlertedAt = sample.capturedAtEpochMs
                }
            }
        } else {
            if (isHealthySample && nextRecoveredCount >= RECOVERY_CONSECUTIVE_REQUIRED) {
                nextIsDegraded = false
                nextDegradedCount = 0
                nextCriticalCount = 0
                if (!base.isMuted(sample.capturedAtEpochMs)) {
                    transition = RfWatchdogTransition.RECOVERED
                }
            }
        }

        val hourlyHint = buildHourlyPatternHint(hourlyCounts, currentHour)
        val effectiveCause = rootCause ?: if (nextIsDegraded) base.lastRootCause else null

        val updatedBaseline = base.copy(
            deviceName = sample.deviceName.ifBlank { base.deviceName },
            deviceIp = sample.deviceIp.ifBlank { base.deviceIp },
            sampleCount = nextSampleCount,
            ewmaNoiseFloorDbm = nextEwmaNf,
            ewmaTxCcqPercent = nextEwmaCcq,
            ewmaRttAvgMs = nextEwmaRtt,
            ewmaSignalDbm = nextEwmaSignal,
            hourlyDegradationCounts = hourlyCounts,
            lastUpdatedEpochMs = sample.capturedAtEpochMs,
            consecutiveDegradedCount = nextDegradedCount,
            consecutiveCriticalCount = nextCriticalCount,
            consecutiveRecoveredCount = nextRecoveredCount,
            isCurrentlyDegraded = nextIsDegraded,
            degradedSinceEpochMs = nextDegradedSince,
            lastAlertedAtEpochMs = nextLastAlertedAt,
            lastRootCause = effectiveCause,
            lastHealthScore = effectiveHealthScore,
            lastChannel = sample.channel ?: base.lastChannel,
            lastNoiseFloorDbm = sample.noiseFloorDbm ?: base.lastNoiseFloorDbm,
            lastTxCcqPercent = sample.txCcqPercent ?: base.lastTxCcqPercent,
            lastRttAvgMs = sample.rttAvgMs ?: base.lastRttAvgMs,
            lastConnectedClientsCount = sample.connectedClientsCount ?: base.lastConnectedClientsCount
        )

        val (notifTitle, notifBody) = when (transition) {
            RfWatchdogTransition.ALERT_DEGRADED -> formatDegradationNotification(
                sample = sample,
                baseline = updatedBaseline,
                refNoiseDbm = refNoiseDbm,
                rootCause = effectiveCause ?: DegradationRootCause.UNDETERMINED_DEGRADATION,
                hourlyHint = hourlyHint
            )
            RfWatchdogTransition.RECOVERED -> formatRecoveryNotification(
                sample = sample,
                baseline = updatedBaseline,
                healthScore = effectiveHealthScore
            )
            RfWatchdogTransition.NONE -> null to null
        }

        val summaryArabic = buildSummaryArabic(effectiveHealthScore, effectiveCause, sample, refNoiseDbm)

        return RfEvaluationOutcome(
            updatedBaseline = updatedBaseline,
            evaluation = RfHealthEvaluation(
                healthScore = effectiveHealthScore,
                noisePenalty = noisePenalty,
                qualityPenalty = qualityPenalty,
                transportPenalty = transportPenalty,
                rootCause = effectiveCause,
                isSkippedGuard = false,
                isDegradedSample = isDegradedSample,
                isCriticalSample = isCriticalSample,
                isHealthySample = isHealthySample,
                deltaNoiseFloorDb = deltaNf,
                summaryArabic = summaryArabic,
                hourlyPatternHintArabic = hourlyHint
            ),
            transition = transition,
            notificationTitle = notifTitle,
            notificationBody = notifBody
        )
    }

    /**
     * Pure helper for computing a standalone LinkHealthScore without mutating baseline state
     * (used by PostChannelChangeVerifier for before/after comparisons).
     */
    fun computeStandaloneHealthScore(
        sample: SafeLinkTelemetrySample,
        referenceBaseline: PerDeviceRollingBaseline? = null
    ): Int {
        val refNoise = referenceBaseline?.ewmaNoiseFloorDbm ?: DEFAULT_BASELINE_NOISE_DBM
        val refCcq = referenceBaseline?.ewmaTxCcqPercent ?: DEFAULT_BASELINE_CCQ_PERCENT
        val refRtt = referenceBaseline?.ewmaRttAvgMs ?: DEFAULT_BASELINE_RTT_MS
        val deltaNf = sample.noiseFloorDbm?.let { it.toDouble() - refNoise } ?: 0.0
        val isIdle = sample.connectedClientsCount != null && sample.connectedClientsCount == 0

        val nPen = computeNoisePenalty(sample.noiseFloorDbm, deltaNf)
        val qPen = if (isIdle) 0 else computeQualityPenalty(
            sample.txCcqPercent,
            refCcq,
            sample.hwRetriesPercent,
            sample.airmaxQualityPercent,
            sample.avgStationSignalDbm,
            sample.airmaxCapacityPercent
        )
        val tPen = computeTransportPenalty(sample.rttAvgMs, refRtt, sample.rttJitterMs, sample.packetLossPercent)
        return (100 - nPen - qPen - tPen).coerceIn(0, 100)
    }

    internal fun computeNoisePenalty(noiseFloorDbm: Int?, deltaNf: Double): Int {
        if (noiseFloorDbm == null) return 0
        var penalty = 0.0
        if (deltaNf > 4.0) {
            penalty += (deltaNf - 4.0) * 3.5
        }
        if (noiseFloorDbm >= -75) {
            penalty += 12.0
        }
        return penalty.roundToInt().coerceIn(0, 40)
    }

    internal fun computeQualityPenalty(
        txCcqPercent: Int?,
        refCcq: Double,
        hwRetriesPercent: Int?,
        airmaxQualityPercent: Int?,
        avgStationSignalDbm: Int? = null,
        airmaxCapacityPercent: Int? = null
    ): Int {
        var penalty = 0.0
        val effectiveQuality = txCcqPercent ?: airmaxQualityPercent
        if (effectiveQuality != null) {
            val threshold = min(80.0, refCcq - 12.0)
            if (effectiveQuality < threshold) {
                penalty += (threshold - effectiveQuality) * 1.15
            }
        }
        if (hwRetriesPercent != null && hwRetriesPercent > 20) {
            penalty += (hwRetriesPercent - 20) * 0.75
        }
        if (avgStationSignalDbm != null && avgStationSignalDbm <= -78) {
            penalty += ((-76 - avgStationSignalDbm) * 2.5).coerceAtMost(18.0)
        }
        if (airmaxCapacityPercent != null && airmaxCapacityPercent <= 25) {
            penalty += ((30 - airmaxCapacityPercent) * 1.0).coerceAtMost(18.0)
        }
        return penalty.roundToInt().coerceIn(0, 48)
    }

    internal fun computeTransportPenalty(
        rttAvgMs: Double?,
        refRttMs: Double,
        rttJitterMs: Double?,
        packetLossPercent: Int?
    ): Int {
        var penalty = 0.0
        if (rttAvgMs != null) {
            val rttThreshold = maxOf(45.0, refRttMs * 2.5)
            if (rttAvgMs > rttThreshold) {
                penalty += ((rttAvgMs - rttThreshold) / 5.0).coerceAtMost(14.0)
            }
        }
        if (rttJitterMs != null && rttJitterMs > 30.0) {
            penalty += ((rttJitterMs - 30.0) / 3.0).coerceAtMost(12.0)
        }
        if (packetLossPercent != null && packetLossPercent in 10..95) {
            penalty += (packetLossPercent * 0.35).coerceAtMost(24.0)
        }
        return penalty.roundToInt().coerceIn(0, 30)
    }

    /**
     * Deterministic root-cause classifier following Section 4.3.د thresholds strictly.
     */
    internal fun classifyRootCause(
        sample: SafeLinkTelemetrySample,
        deltaNf: Double,
        isIdleSector: Boolean
    ): DegradationRootCause {
        val nf = sample.noiseFloorDbm
        val ccq = sample.txCcqPercent ?: sample.airmaxQualityPercent
        val signal = sample.avgStationSignalDbm
        val retries = sample.hwRetriesPercent
        val capacity = sample.airmaxCapacityPercent
        val rtt = sample.rttAvgMs
        val jitter = sample.rttJitterMs

        val hasRadioMetrics = nf != null || ccq != null || signal != null || retries != null

        // 1. RF_INTERFERENCE:
        //    NF elevated (deltaNf >= +7 dB OR nf >= -76 dBm) AND
        //    (idle severe noise OR CCQ <= 72% OR hwRetries >= 22%), with acceptable station signal (>= -73 dBm if present)
        val highNoise = (nf != null && (deltaNf >= 7.0 || nf >= -76))
        val qualityDrop = (ccq != null && ccq <= 72) || (retries != null && retries >= 22)
        val acceptableSignal = signal == null || signal >= -73
        if (highNoise && (isIdleSector || qualityDrop) && acceptableSignal) {
            return DegradationRootCause.RF_INTERFERENCE
        }

        // 2. WEAK_SIGNAL_OR_ALIGNMENT:
        //    Clean noise (deltaNf <= +3 dB and nf < -78 if present) + weak signal (<= -78 dBm) + CCQ <= 70%
        val cleanNoise = nf == null || (deltaNf <= 3.0 && nf <= -80)
        if (cleanNoise && signal != null && signal <= -78 && (ccq == null || ccq <= 70)) {
            return DegradationRootCause.WEAK_SIGNAL_OR_ALIGNMENT
        }

        // 3. CAPACITY_CONGESTION:
        //    Clean noise + good signal (>= -74 dBm if present) + (airmax capacity <= 25% OR RTT >= 60 ms under connected client load)
        val goodSignal = signal == null || signal >= -74
        val clientsLoaded = (sample.connectedClientsCount ?: 0) >= 8
        val capacityExhausted = (capacity != null && capacity <= 25) ||
            (rtt != null && rtt >= 60.0 && clientsLoaded)
        if (cleanNoise && goodSignal && capacityExhausted) {
            return DegradationRootCause.CAPACITY_CONGESTION
        }

        // 4. LINK_LATENCY_JITTER_SPIKE:
        //    No radio metrics available (or radio healthy) with RTT & Jitter >= 45 ms (or partial packet loss >= 10%)
        val transportSpiked = (jitter != null && jitter >= 45.0) ||
            (rtt != null && rtt >= 80.0 && !hasRadioMetrics) ||
            (sample.packetLossPercent != null && sample.packetLossPercent in 10..95 && !hasRadioMetrics)
        if (transportSpiked) {
            return DegradationRootCause.LINK_LATENCY_JITTER_SPIKE
        }

        // 5. Honest transparency when evidence is mixed/insufficient
        return DegradationRootCause.UNDETERMINED_DEGRADATION
    }

    private fun updateEwma(current: Double?, newValue: Double, sampleCount: Int): Double {
        if (current == null) return newValue
        val alpha = if (sampleCount <= WARMUP_SAMPLES) {
            1.0 / sampleCount.coerceAtLeast(1)
        } else {
            EWMA_ALPHA
        }
        return current * (1.0 - alpha) + newValue * alpha
    }

    private fun resolveHourOfDay(epochMs: Long): Int {
        val cal = Calendar.getInstance()
        cal.timeInMillis = epochMs
        return cal.get(Calendar.HOUR_OF_DAY)
    }

    internal fun buildHourlyPatternHint(hourlyCounts: List<Int>, currentHour: Int): String? {
        if (hourlyCounts.size != 24) return null
        val curCount = hourlyCounts.getOrElse(currentHour) { 0 }
        if (curCount >= 2) {
            val endHour = (currentHour + 1) % 24
            return String.format(
                Locale.US,
                "نمط متكرر: رُصد تدهور %d مرات حول الساعة %02d:00–%02d:00",
                curCount,
                currentHour,
                endHour
            )
        }
        val maxVal = hourlyCounts.maxOrNull() ?: 0
        if (maxVal >= 3) {
            val peakHour = hourlyCounts.indexOfFirst { it == maxVal }
            val endHour = (peakHour + 1) % 24
            return String.format(
                Locale.US,
                "ذروة التشويش المعتادة: %02d:00–%02d:00 (%d مرات)",
                peakHour,
                endHour,
                maxVal
            )
        }
        return null
    }

    private fun formatDegradationNotification(
        sample: SafeLinkTelemetrySample,
        baseline: PerDeviceRollingBaseline,
        refNoiseDbm: Double,
        rootCause: DegradationRootCause,
        hourlyHint: String?
    ): Pair<String, String> {
        val titlePrefix = when (rootCause) {
            DegradationRootCause.RF_INTERFERENCE -> "تشويش لاسلكي مرتفع"
            DegradationRootCause.WEAK_SIGNAL_OR_ALIGNMENT -> "ضعف إشارة رابط لاسلكي"
            DegradationRootCause.CAPACITY_CONGESTION -> "تشبّع سعة قطاع لاسلكي"
            DegradationRootCause.LINK_LATENCY_JITTER_SPIKE -> "تذبذب واختناق استجابة رابط"
            DegradationRootCause.UNDETERMINED_DEGRADATION -> "تدهور جودة رابط لاسلكي"
        }
        val title = "$titlePrefix: ${sample.deviceName.ifBlank { sample.deviceIp }}"

        val headerParts = buildList {
            if (sample.deviceIp.isNotBlank()) add(sample.deviceIp)
            sample.channel?.takeIf { it > 0 }?.let { add("CH $it") }
        }.joinToString(" • ")

        val detailParts = buildList {
            if (sample.noiseFloorDbm != null) {
                add("ارتفاع الضوضاء إلى ${sample.noiseFloorDbm} dBm (المعتاد ${refNoiseDbm.roundToInt()} dBm)")
            }
            val ccq = sample.txCcqPercent ?: sample.airmaxQualityPercent
            if (ccq != null) {
                add("هبوط جودة البث CCQ إلى $ccq%")
            }
            if (sample.avgStationSignalDbm != null && rootCause == DegradationRootCause.WEAK_SIGNAL_OR_ALIGNMENT) {
                add("متوسط الإشارة ${sample.avgStationSignalDbm} dBm")
            }
            if (sample.rttAvgMs != null && (sample.noiseFloorDbm == null || sample.rttAvgMs >= 50.0)) {
                val rttStr = String.format(Locale.US, "%.0f", sample.rttAvgMs)
                val jitterPart = sample.rttJitterMs?.let { String.format(Locale.US, " / تذبذب %.0f ms", it) }.orEmpty()
                add("زمن الاستجابة $rttStr ms$jitterPart")
            }
        }.joinToString(" و")

        val clientsSegment = sample.connectedClientsCount?.let { " • المشتركون المتأثرون: $it" }.orEmpty()
        val patternSegment = hourlyHint?.let { " • $it" }.orEmpty()

        val body = buildString {
            append("الجهاز")
            if (headerParts.isNotBlank()) append(" ($headerParts)")
            append(" يعاني من ")
            append(detailParts.ifBlank { "هبوط مؤشر الصحة إلى ${baseline.lastHealthScore}/100" })
            append(clientsSegment)
            append(patternSegment)
            append(" • ")
            append(rootCause.actionHintAr)
        }
        return title to body
    }

    private fun formatRecoveryNotification(
        sample: SafeLinkTelemetrySample,
        baseline: PerDeviceRollingBaseline,
        healthScore: Int
    ): Pair<String, String> {
        val name = sample.deviceName.ifBlank { sample.deviceIp }
        val title = "استقرار رابط لاسلكي: $name"
        val chPart = sample.channel?.takeIf { it > 0 }?.let { " • CH $it" }.orEmpty()
        val metrics = buildList {
            sample.noiseFloorDbm?.let { add("الضوضاء $it dBm") }
            sample.txCcqPercent?.let { add("CCQ $it%") }
            sample.rttAvgMs?.let { add(String.format(Locale.US, "Ping %.0f ms", it)) }
        }.joinToString(" • ")
        val body = "عاد الرابط (${sample.deviceIp}$chPart) للاستقرار بمؤشر جودة $healthScore/100" +
            (if (metrics.isNotBlank()) " ($metrics)." else ".")
        return title to body
    }

    private fun buildSummaryArabic(
        healthScore: Int,
        rootCause: DegradationRootCause?,
        sample: SafeLinkTelemetrySample,
        refNoiseDbm: Double
    ): String {
        if (rootCause == null && healthScore >= RECOVERY_SCORE_THRESHOLD) {
            return "الرابط مستقر ($healthScore/100)"
        }
        val causeLabel = rootCause?.shortBadgeAr ?: "مراقبة"
        val nfPart = sample.noiseFloorDbm?.let { "NF $it/${refNoiseDbm.roundToInt()} dBm" }
        val ccqPart = sample.txCcqPercent?.let { "CCQ $it%" }
        return listOfNotNull("$causeLabel ($healthScore/100)", nfPart, ccqPart).joinToString(" • ")
    }

    fun toStatusSnapshot(
        baseline: PerDeviceRollingBaseline,
        nowMs: Long = System.currentTimeMillis()
    ): DeviceRfStatusSnapshot {
        val hours = baseline.normalizedHourlyCounts()
        val currentHour = resolveHourOfDay(nowMs)
        return DeviceRfStatusSnapshot(
            deviceId = baseline.deviceId,
            deviceName = baseline.deviceName.ifBlank { baseline.deviceIp },
            deviceIp = baseline.deviceIp,
            healthScore = baseline.lastHealthScore,
            isDegraded = baseline.isCurrentlyDegraded,
            rootCause = baseline.lastRootCause,
            channel = baseline.lastChannel,
            noiseFloorDbm = baseline.lastNoiseFloorDbm,
            baselineNoiseFloorDbm = baseline.ewmaNoiseFloorDbm?.roundToInt(),
            txCcqPercent = baseline.lastTxCcqPercent,
            rttAvgMs = baseline.lastRttAvgMs,
            connectedClientsCount = baseline.lastConnectedClientsCount,
            hourlyDegradationCounts = hours,
            peakHourHintArabic = buildHourlyPatternHint(hours, currentHour),
            isMuted = baseline.isMuted(nowMs),
            mutedUntilEpochMs = baseline.mutedUntilEpochMs,
            lastUpdatedEpochMs = baseline.lastUpdatedEpochMs
        )
    }
}
