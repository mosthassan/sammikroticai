package com.example.domain.network

import androidx.annotation.Keep
import com.example.data.wifi.ChannelChangeRecord
import java.util.Locale

/**
 * Snapshot of link quality captured immediately before applying a channel change.
 */
@Keep
data class BeforeChannelChangeSnapshot(
    val deviceId: String,
    val deviceName: String,
    val deviceIp: String,
    val previousChannel: Int?,
    val newChannel: Int,
    val noiseFloorDbm: Int?,
    val txCcqPercent: Int?,
    val rttAvgMs: Double?,
    val healthScore: Int,
    val capturedAtEpochMs: Long = System.currentTimeMillis()
)

@Keep
enum class PostChangeVerdict {
    PENDING,
    IMPROVED,
    STABLE_ACCEPTABLE,
    DEGRADED_ROLLBACK_RECOMMENDED
}

@Keep
data class PostChangeVerificationResult(
    val verdict: PostChangeVerdict,
    val before: BeforeChannelChangeSnapshot,
    val afterSample: SafeLinkTelemetrySample? = null,
    val afterScore: Int? = null,
    val deltaScore: Int = 0,
    val checkStageLabelAr: String = "بانتظار فحص الاستقرار (90 ثانية)",
    val titleAr: String = "",
    val summaryAr: String = "",
    val rollbackRecord: ChannelChangeRecord? = null
)

/**
 * Pure post-change verification engine:
 * - Scheduled at 90s and 5m after `applyChannelToSector` succeeds using strictly passive reads.
 * - Confirms improvement when `deltaScore >= +12`.
 * - Warns and recommends instant rollback via [ChannelChangeRecord] when `afterScore < 55` or `afterScore < before.healthScore`.
 */
object PostChannelChangeVerifier {

    const val FIRST_CHECK_DELAY_MS = 90_000L
    const val SECOND_CHECK_DELAY_MS = 300_000L
    const val IMPROVEMENT_DELTA_THRESHOLD = 12
    const val POOR_SCORE_THRESHOLD = 55

    fun createPendingResult(
        before: BeforeChannelChangeSnapshot,
        rollbackRecord: ChannelChangeRecord?
    ): PostChangeVerificationResult {
        return PostChangeVerificationResult(
            verdict = PostChangeVerdict.PENDING,
            before = before,
            checkStageLabelAr = "جاري التحقق التلقائي بعد 90 ثانية و 5 دقائق...",
            titleAr = "تم تطبيق CH ${before.newChannel} على ${before.deviceName}",
            summaryAr = "المؤشر قبل التغيير: ${before.healthScore}/100 • سيقيس النظام التحسن تلقائياً بدون قطع الخدمة.",
            rollbackRecord = rollbackRecord
        )
    }

    fun evaluatePostChangeOutcome(
        before: BeforeChannelChangeSnapshot,
        afterSample: SafeLinkTelemetrySample,
        referenceBaseline: PerDeviceRollingBaseline? = null,
        checkStageLabelAr: String = "فحص ما بعد التغيير (90 ثانية)",
        rollbackRecord: ChannelChangeRecord? = null
    ): PostChangeVerificationResult {
        val afterScore = RfDegradationEvaluator.computeStandaloneHealthScore(afterSample, referenceBaseline)
        val deltaScore = afterScore - before.healthScore

        val metricsComparison = buildList {
            if (before.noiseFloorDbm != null && afterSample.noiseFloorDbm != null) {
                add("الضوضاء: ${before.noiseFloorDbm} → ${afterSample.noiseFloorDbm} dBm")
            } else if (afterSample.noiseFloorDbm != null) {
                add("الضوضاء: ${afterSample.noiseFloorDbm} dBm")
            }
            if (before.txCcqPercent != null && afterSample.txCcqPercent != null) {
                add("CCQ: ${before.txCcqPercent}% → ${afterSample.txCcqPercent}%")
            } else if (afterSample.txCcqPercent != null) {
                add("CCQ: ${afterSample.txCcqPercent}%")
            }
            if (afterSample.rttAvgMs != null) {
                add(String.format(Locale.US, "Ping: %.0f ms", afterSample.rttAvgMs))
            }
        }.joinToString(" • ")

        val verdict = when {
            afterScore < POOR_SCORE_THRESHOLD || afterScore < before.healthScore ->
                PostChangeVerdict.DEGRADED_ROLLBACK_RECOMMENDED
            deltaScore >= IMPROVEMENT_DELTA_THRESHOLD ->
                PostChangeVerdict.IMPROVED
            else ->
                PostChangeVerdict.STABLE_ACCEPTABLE
        }

        val (titleAr, summaryAr) = when (verdict) {
            PostChangeVerdict.IMPROVED -> {
                "نجح التحسين على CH ${before.newChannel} (+$deltaScore نقطة ✓)" to
                    "ارتفع مؤشر صحة ${before.deviceName} من ${before.healthScore} إلى $afterScore/100" +
                    (if (metricsComparison.isNotBlank()) " • $metricsComparison" else "")
            }
            PostChangeVerdict.DEGRADED_ROLLBACK_RECOMMENDED -> {
                val deltaSign = if (deltaScore >= 0) "+$deltaScore" else "$deltaScore"
                "تحذير: لم يتحسن الرابط على CH ${before.newChannel} ($deltaSign نقطة)" to
                    "مؤشر صحة ${before.deviceName}: $afterScore/100 (قبل التغيير ${before.healthScore}/100)" +
                    (if (metricsComparison.isNotBlank()) " • $metricsComparison" else "") +
                    " • يُنصح بالتراجع الفوري للقناة السابقة."
            }
            PostChangeVerdict.STABLE_ACCEPTABLE -> {
                "استقرار مقبول على CH ${before.newChannel} ($afterScore/100)" to
                    "مؤشر صحة ${before.deviceName}: ${before.healthScore} → $afterScore/100" +
                    (if (metricsComparison.isNotBlank()) " • $metricsComparison" else "")
            }
            PostChangeVerdict.PENDING -> "" to ""
        }

        return PostChangeVerificationResult(
            verdict = verdict,
            before = before,
            afterSample = afterSample,
            afterScore = afterScore,
            deltaScore = deltaScore,
            checkStageLabelAr = checkStageLabelAr,
            titleAr = titleAr,
            summaryAr = summaryAr,
            rollbackRecord = rollbackRecord
        )
    }
}
