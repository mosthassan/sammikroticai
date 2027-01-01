package com.example.ui.wifi

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.wifi.ChannelRecommendation
import com.example.data.wifi.EvaluationReadiness
import com.example.data.wifi.RegulatoryDomainPolicy
import com.example.data.wifi.RegulatoryResolution
import com.example.data.wifi.RfMath
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import com.example.data.wifi.remote.FrequencyOccupancySample
import com.example.data.wifi.remote.SpectralPsdPoint
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import kotlin.math.abs
import kotlin.math.roundToInt

enum class SpectrumGraphDisplayMode(val titleAr: String, val axisLabel: String) {
    MODE_A_CHANNEL_MAP("خريطة القنوات والأقنعة الطيفية (OFDM)", "dBm vs MHz"),
    MODE_B_OCCUPANCY("إشغال الترددات ومستوى التشويش", "% & dBm vs MHz"),
    MODE_C_REAL_PSD("كثافة الطيف الحقيقية (RF PSD)", "PSD dBm vs MHz")
}

fun resolveSpectrumGraphMode(
    occupancySamples: List<FrequencyOccupancySample>,
    spectralSamples: List<SpectralPsdPoint>
): SpectrumGraphDisplayMode = when {
    spectralSamples.isNotEmpty() -> SpectrumGraphDisplayMode.MODE_C_REAL_PSD
    occupancySamples.isNotEmpty() -> SpectrumGraphDisplayMode.MODE_B_OCCUPANCY
    else -> SpectrumGraphDisplayMode.MODE_A_CHANNEL_MAP
}

private val SPECTRUM_COLORS = listOf(
    Color(0xFF00E5FF), // Cyan
    Color(0xFFFF9100), // Amber
    Color(0xFF00E676), // Green
    Color(0xFFD500F9), // Purple
    Color(0xFFFF3D00), // Deep Orange
    Color(0xFF40C4FF), // Light Blue
    Color(0xFFFFD600), // Yellow
    Color(0xFFFF4081)  // Pink
)

/**
 * Honest 3-mode linear-MHz RF Spectrum Canvas (fixes M6, M7, H7):
 * - Mode A: Measured Wi-Fi AP OFDM spectral masks (`dBm vs MHz`), supporting centerFreq0/centerFreq1.
 * - Mode B: Real per-frequency Occupancy (%) bars + Noise Floor (dBm) line vs MHz.
 * - Mode C: Real RF PSD curve ONLY when hardware `spectral-scan` / `spectral-history` points exist.
 *
 * 2.4 GHz axis: strictly linear `2400..2496 MHz` (CH 14 at 2484 sits accurately 12 MHz above CH 13 at 2472).
 * 5.0 GHz axis: dual piecewise-linear MHz panels (`5150..5340` | explicit 180 MHz gap divider | `5480..5895`).
 */
@Composable
fun WifiSpectrumGraph(
    accessPoints: List<WifiAccessPoint>,
    band: WifiBand,
    recommendation: ChannelRecommendation?,
    selectedAp: WifiAccessPoint?,
    modifier: Modifier = Modifier,
    noiseFloorDbm: Int? = null,
    currentChannel: Int? = null,
    inspectedChannel: Int? = null,
    selectedChannelWidthMhz: Int = 20,
    occupancySamples: List<FrequencyOccupancySample> = emptyList(),
    spectralSamples: List<SpectralPsdPoint> = emptyList(),
    regulatoryResolution: RegulatoryResolution? = null,
    onSelectChannel: ((Int?) -> Unit)? = null
) {
    val is24G = band == WifiBand.BAND_2_4_GHZ || band == WifiBand.SUPERCHANNEL_2G
    val graphMode = resolveSpectrumGraphMode(occupancySamples, spectralSamples)
    val measuredAps = accessPoints.filter {
        it.hasMeasuredRssi && !WifiFrequencyHelper.isMikrotikOccupancyMarker(it) && !it.isStale
    }
    val hasValidRecommendation = recommendation != null &&
        recommendation.readiness == EvaluationReadiness.READY_FULL_SCAN

    // Dynamic bounds for 2.4 GHz / 5 GHz (expands gently if Superchannel data appears)
    val min24Mhz = 2400f
    val max24Mhz = 2496f

    val low5Min = 5150f
    val low5Max = 5340f
    val high5Min = 5480f
    val high5Max = 5895f
    val low5Span = low5Max - low5Min   // 190 MHz
    val high5Span = high5Max - high5Min // 415 MHz

    val channelsForBand = if (is24G) (1..14).toList() else WifiFrequencyHelper.ALL_5_GHZ_WITH_UNII4_CHANNELS

    fun computeXToFreqMhz(
        x: Float,
        paddingLeft: Float,
        plotWidth: Float,
        gapPx: Float
    ): Float {
        if (is24G) {
            val ratio = ((x - paddingLeft) / plotWidth).coerceIn(0f, 1f)
            return min24Mhz + ratio * (max24Mhz - min24Mhz)
        }
        val usable = (plotWidth - gapPx).coerceAtLeast(1f)
        val lowWidth = usable * (low5Span / (low5Span + high5Span))
        val highStart = paddingLeft + lowWidth + gapPx
        return if (x <= paddingLeft + lowWidth + gapPx * 0.5f) {
            val ratio = ((x - paddingLeft) / lowWidth.coerceAtLeast(1f)).coerceIn(0f, 1f)
            low5Min + ratio * low5Span
        } else {
            val highWidth = (usable - lowWidth).coerceAtLeast(1f)
            val ratio = ((x - highStart) / highWidth).coerceIn(0f, 1f)
            high5Min + ratio * high5Span
        }
    }

    val testTagMode = when (graphMode) {
        SpectrumGraphDisplayMode.MODE_A_CHANNEL_MAP -> "wifi_spectrum_graph_mode_a"
        SpectrumGraphDisplayMode.MODE_B_OCCUPANCY -> "wifi_spectrum_graph_mode_b"
        SpectrumGraphDisplayMode.MODE_C_REAL_PSD -> "wifi_spectrum_graph_mode_c"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTagMode),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Legend pill row indicating active honest graph mode
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = when (graphMode) {
                    SpectrumGraphDisplayMode.MODE_C_REAL_PSD -> SemanticIncomeGreen.copy(alpha = 0.16f)
                    SpectrumGraphDisplayMode.MODE_B_OCCUPANCY -> Color(0xFFF59E0B).copy(alpha = 0.16f)
                    SpectrumGraphDisplayMode.MODE_A_CHANNEL_MAP -> BrandCyanPrimary.copy(alpha = 0.14f)
                },
                border = BorderStroke(
                    0.8.dp,
                    when (graphMode) {
                        SpectrumGraphDisplayMode.MODE_C_REAL_PSD -> SemanticIncomeGreen.copy(alpha = 0.6f)
                        SpectrumGraphDisplayMode.MODE_B_OCCUPANCY -> Color(0xFFF59E0B).copy(alpha = 0.6f)
                        SpectrumGraphDisplayMode.MODE_A_CHANNEL_MAP -> BrandCyanPrimary.copy(alpha = 0.5f)
                    }
                )
            ) {
                Text(
                    text = when (graphMode) {
                        SpectrumGraphDisplayMode.MODE_C_REAL_PSD -> "وضع C: قياس PSD حقيقي"
                        SpectrumGraphDisplayMode.MODE_B_OCCUPANCY -> "وضع B: إشغال فعلي (%) + NF (dBm)"
                        SpectrumGraphDisplayMode.MODE_A_CHANNEL_MAP -> "وضع A: أقنعة OFDM للـ APs (${measuredAps.size})"
                    },
                    color = when (graphMode) {
                        SpectrumGraphDisplayMode.MODE_C_REAL_PSD -> SemanticIncomeGreen
                        SpectrumGraphDisplayMode.MODE_B_OCCUPANCY -> Color(0xFFF59E0B)
                        SpectrumGraphDisplayMode.MODE_A_CHANNEL_MAP -> BrandCyanPrimary
                    },
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }

            Text(
                text = if (is24G) "محور MHz خطي (2400–2496)" else "محور MHz خطي مع فاصل 180 MHz",
                color = Color.LightGray.copy(alpha = 0.8f),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(316.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(CyberDarkCardElevated)
                .border(1.dp, BrandCyanPrimary.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                .padding(8.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(band, onSelectChannel) {
                        if (onSelectChannel == null) return@pointerInput
                        detectTapGestures { offset ->
                            val canvasWidth = size.width.toFloat()
                            val paddingLeft = 46.dp.toPx()
                            val paddingRight = if (graphMode == SpectrumGraphDisplayMode.MODE_B_OCCUPANCY) 34.dp.toPx() else 14.dp.toPx()
                            val plotWidth = (canvasWidth - paddingLeft - paddingRight).coerceAtLeast(1f)
                            val gapPx = if (is24G) 0f else 22.dp.toPx()
                            val freqMhz = computeXToFreqMhz(offset.x, paddingLeft, plotWidth, gapPx)
                            val tappedChannel = if (is24G) {
                                channelsForBand.minByOrNull { ch ->
                                    val f = RfMath.channelToFrequency(ch, WifiBand.BAND_2_4_GHZ) ?: 0
                                    abs(f - freqMhz)
                                }
                            } else {
                                channelsForBand.minByOrNull { ch ->
                                    val f = RfMath.channelToFrequency(ch, WifiBand.BAND_5_GHZ) ?: 0
                                    abs(f - freqMhz)
                                }
                            }
                            onSelectChannel(tappedChannel)
                        }
                    }
            ) {
                val canvasWidth = size.width
                val canvasHeight = size.height

                val paddingLeft = 46.dp.toPx()
                val paddingRight = if (graphMode == SpectrumGraphDisplayMode.MODE_B_OCCUPANCY) 34.dp.toPx() else 14.dp.toPx()
                val paddingBottom = 42.dp.toPx()
                val paddingTop = 28.dp.toPx()
                val plotWidth = (canvasWidth - paddingLeft - paddingRight).coerceAtLeast(1f)
                val plotHeight = (canvasHeight - paddingTop - paddingBottom).coerceAtLeast(1f)
                val gapPx = if (is24G) 0f else 22.dp.toPx()
                val usable5Width = (plotWidth - gapPx).coerceAtLeast(1f)
                val low5Width = usable5Width * (low5Span / (low5Span + high5Span))
                val high5Start = paddingLeft + low5Width + gapPx
                val high5Width = (usable5Width - low5Width).coerceAtLeast(1f)

                val minDbm = -105f
                val maxDbm = -25f
                val dbmRange = maxDbm - minDbm
                val baseY = paddingTop + plotHeight

                fun dbmToY(dbm: Float): Float {
                    val clamped = dbm.coerceIn(minDbm, maxDbm)
                    val ratio = (clamped - minDbm) / dbmRange
                    return paddingTop + plotHeight * (1f - ratio)
                }

                fun percentToY(pct: Float): Float {
                    val clamped = pct.coerceIn(0f, 100f)
                    return paddingTop + plotHeight * (1f - clamped / 100f)
                }

                fun freqToX(freqMhz: Float): Float {
                    if (is24G) {
                        val ratio = ((freqMhz - min24Mhz) / (max24Mhz - min24Mhz)).coerceIn(0f, 1f)
                        return paddingLeft + plotWidth * ratio
                    }
                    return if (freqMhz <= low5Max) {
                        val ratio = ((freqMhz - low5Min) / low5Span).coerceIn(0f, 1f)
                        paddingLeft + low5Width * ratio
                    } else if (freqMhz >= high5Min) {
                        val ratio = ((freqMhz - high5Min) / high5Span).coerceIn(0f, 1f)
                        high5Start + high5Width * ratio
                    } else {
                        // Inside the 180 MHz gap — clamp to divider center
                        paddingLeft + low5Width + gapPx * 0.5f
                    }
                }

                fun pxPerMhz(freqMhz: Float): Float {
                    return if (is24G) {
                        plotWidth / (max24Mhz - min24Mhz)
                    } else if (freqMhz <= low5Max) {
                        low5Width / low5Span
                    } else {
                        high5Width / high5Span
                    }
                }

                fun isSamePanel(f1: Float, f2: Float): Boolean {
                    return is24G || (f1 <= low5Max && f2 <= low5Max) || (f1 >= high5Min && f2 >= high5Min)
                }

                // 1. Horizontal dBm grid lines
                val gridDbms = listOf(-100, -85, -70, -55, -40)
                val gridPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.argb(170, 160, 180, 205)
                    textSize = 8.5f.dp.toPx()
                    textAlign = android.graphics.Paint.Align.RIGHT
                    isAntiAlias = true
                }
                for (dbm in gridDbms) {
                    val y = dbmToY(dbm.toFloat())
                    drawLine(
                        color = Color.White.copy(alpha = 0.08f),
                        start = Offset(paddingLeft, y),
                        end = Offset(canvasWidth - paddingRight, y),
                        strokeWidth = 1.dp.toPx()
                    )
                    drawContext.canvas.nativeCanvas.drawText(
                        "$dbm dBm",
                        paddingLeft - 5.dp.toPx(),
                        y + 3.dp.toPx(),
                        gridPaint
                    )
                }

                // Right-side % axis for Mode B (Occupancy)
                if (graphMode == SpectrumGraphDisplayMode.MODE_B_OCCUPANCY) {
                    val pctPaint = android.graphics.Paint().apply {
                        color = Color(0xFFF59E0B).copy(alpha = 0.85f).toArgb()
                        textSize = 8.dp.toPx()
                        textAlign = android.graphics.Paint.Align.LEFT
                        isAntiAlias = true
                    }
                    listOf(0, 25, 50, 75, 100).forEach { pct ->
                        val y = percentToY(pct.toFloat())
                        drawContext.canvas.nativeCanvas.drawText(
                            "$pct%",
                            canvasWidth - paddingRight + 4.dp.toPx(),
                            y + 3.dp.toPx(),
                            pctPaint
                        )
                    }
                }

                // 2. 5 GHz Gap Divider + DFS/Weather Radar Zone Shading
                if (!is24G) {
                    val gapLeft = paddingLeft + low5Width
                    drawRect(
                        color = Color(0xFF0A101B).copy(alpha = 0.9f),
                        topLeft = Offset(gapLeft, paddingTop),
                        size = Size(gapPx, plotHeight)
                    )
                    val dashPath = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                    drawLine(
                        color = Color.White.copy(alpha = 0.28f),
                        start = Offset(gapLeft, paddingTop),
                        end = Offset(gapLeft, baseY),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = dashPath
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.28f),
                        start = Offset(gapLeft + gapPx, paddingTop),
                        end = Offset(gapLeft + gapPx, baseY),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = dashPath
                    )
                    val gapTextPaint = android.graphics.Paint().apply {
                        color = Color(0xFF90A4AE).toArgb()
                        textSize = 7.dp.toPx()
                        textAlign = android.graphics.Paint.Align.CENTER
                        isAntiAlias = true
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                    }
                    drawContext.canvas.nativeCanvas.save()
                    val cx = gapLeft + gapPx * 0.5f
                    val cy = paddingTop + plotHeight * 0.5f
                    drawContext.canvas.nativeCanvas.rotate(-90f, cx, cy)
                    drawContext.canvas.nativeCanvas.drawText(
                        "فجوة 180 MHz (5320–5500)",
                        cx,
                        cy + 2.5f.dp.toPx(),
                        gapTextPaint
                    )
                    drawContext.canvas.nativeCanvas.restore()

                    // DFS shading: UNII-2A (5250..5330) and UNII-2C (5490..5730)
                    val dfs2aLeft = freqToX(5250f)
                    val dfs2aRight = freqToX(5330f)
                    drawRect(
                        color = Color(0xFFF59E0B).copy(alpha = 0.06f),
                        topLeft = Offset(dfs2aLeft, paddingTop),
                        size = Size((dfs2aRight - dfs2aLeft).coerceAtLeast(2f), plotHeight)
                    )
                    val dfs2cLeft = freqToX(5490f)
                    val dfs2cRight = freqToX(5730f)
                    drawRect(
                        color = Color(0xFFF59E0B).copy(alpha = 0.06f),
                        topLeft = Offset(dfs2cLeft, paddingTop),
                        size = Size((dfs2cRight - dfs2cLeft).coerceAtLeast(2f), plotHeight)
                    )
                    // Weather radar sub-band (CH 120-128: 5590..5650) highlight under ETSI
                    if (regulatoryResolution == null || RegulatoryDomainPolicy.dfsCacSeconds(120, regulatoryResolution) >= 600) {
                        val wrLeft = freqToX(5590f)
                        val wrRight = freqToX(5650f)
                        drawRect(
                            color = SemanticExpenseRed.copy(alpha = 0.08f),
                            topLeft = Offset(wrLeft, paddingTop),
                            size = Size((wrRight - wrLeft).coerceAtLeast(2f), plotHeight)
                        )
                    }
                    val dfsLabelPaint = android.graphics.Paint().apply {
                        color = Color(0xFFF59E0B).copy(alpha = 0.85f).toArgb()
                        textSize = 7.5f.dp.toPx()
                        textAlign = android.graphics.Paint.Align.CENTER
                        isAntiAlias = true
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                    }
                    drawContext.canvas.nativeCanvas.drawText(
                        "DFS",
                        (dfs2aLeft + dfs2aRight) / 2f,
                        paddingTop + 9.dp.toPx(),
                        dfsLabelPaint
                    )
                    drawContext.canvas.nativeCanvas.drawText(
                        "DFS (رادار / طقس 120-128)",
                        (dfs2cLeft + dfs2cRight) / 2f,
                        paddingTop + 9.dp.toPx(),
                        dfsLabelPaint
                    )
                }

                // 3. Recommended channel band (ONLY when READY_FULL_SCAN)
                if (hasValidRecommendation && recommendation != null) {
                    val recFreq = recommendation.recommendedFrequencyMhz.toFloat()
                    val recWidthMhz = recommendation.targetWidthMhz.coerceAtLeast(5).toFloat()
                    if ((is24G && recFreq in min24Mhz..max24Mhz) || (!is24G && recFreq in low5Min..high5Max)) {
                        val recCenterX = freqToX(recFreq)
                        val halfPx = (recWidthMhz * 0.5f) * pxPerMhz(recFreq)
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    SemanticIncomeGreen.copy(alpha = 0.20f),
                                    SemanticIncomeGreen.copy(alpha = 0.02f)
                                )
                            ),
                            topLeft = Offset(recCenterX - halfPx, paddingTop),
                            size = Size(halfPx * 2f, plotHeight)
                        )
                        drawLine(
                            color = SemanticIncomeGreen.copy(alpha = 0.72f),
                            start = Offset(recCenterX, paddingTop),
                            end = Offset(recCenterX, baseY),
                            strokeWidth = 1.5.dp.toPx()
                        )
                    }
                }

                // Current active channel dashed line
                if (currentChannel != null) {
                    val curFreq = RfMath.channelToFrequency(currentChannel, if (is24G) WifiBand.BAND_2_4_GHZ else WifiBand.BAND_5_GHZ)?.toFloat()
                    if (curFreq != null && ((is24G && curFreq in min24Mhz..max24Mhz) || (!is24G && curFreq in low5Min..high5Max))) {
                        val curX = freqToX(curFreq)
                        drawLine(
                            color = BrandCyanPrimary.copy(alpha = 0.88f),
                            start = Offset(curX, paddingTop),
                            end = Offset(curX, baseY),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                        )
                    }
                }

                // Inspected channel highlight column
                if (inspectedChannel != null) {
                    val insFreq = RfMath.channelToFrequency(inspectedChannel, if (is24G) WifiBand.BAND_2_4_GHZ else WifiBand.BAND_5_GHZ)?.toFloat()
                    if (insFreq != null && ((is24G && insFreq in min24Mhz..max24Mhz) || (!is24G && insFreq in low5Min..high5Max))) {
                        val insX = freqToX(insFreq)
                        val halfCol = (selectedChannelWidthMhz.coerceAtLeast(5) * 0.5f) * pxPerMhz(insFreq)
                        drawRect(
                            color = Color.White.copy(alpha = 0.08f),
                            topLeft = Offset(insX - halfCol, paddingTop),
                            size = Size(halfCol * 2f, plotHeight)
                        )
                    }
                }

                // Noise Floor reference line (when available from remote hardware)
                if (noiseFloorDbm != null && noiseFloorDbm in -115..-35) {
                    val nfY = dbmToY(noiseFloorDbm.toFloat())
                    drawLine(
                        color = Color(0xFFF59E0B).copy(alpha = 0.78f),
                        start = Offset(paddingLeft, nfY),
                        end = Offset(canvasWidth - paddingRight, nfY),
                        strokeWidth = 1.2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                    )
                    val nfPaint = android.graphics.Paint().apply {
                        color = Color(0xFFF59E0B).toArgb()
                        textSize = 8.dp.toPx()
                        textAlign = android.graphics.Paint.Align.LEFT
                        isAntiAlias = true
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                    }
                    drawContext.canvas.nativeCanvas.drawText(
                        "NF $noiseFloorDbm dBm",
                        paddingLeft + 4.dp.toPx(),
                        nfY - 3.dp.toPx(),
                        nfPaint
                    )
                }

                // 4. Baseline & Linear MHz + Channel Ticks
                drawLine(
                    color = Color.White.copy(alpha = 0.22f),
                    start = Offset(paddingLeft, baseY),
                    end = Offset(canvasWidth - paddingRight, baseY),
                    strokeWidth = 1.5.dp.toPx()
                )

                val chTickPaint = android.graphics.Paint().apply {
                    textSize = 8.dp.toPx()
                    textAlign = android.graphics.Paint.Align.CENTER
                    isAntiAlias = true
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                val mhzTickPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.argb(150, 150, 175, 200)
                    textSize = 7.dp.toPx()
                    textAlign = android.graphics.Paint.Align.CENTER
                    isAntiAlias = true
                }

                if (is24G) {
                    for (ch in 1..14) {
                        val f = RfMath.channelToFrequency(ch, WifiBand.BAND_2_4_GHZ) ?: continue
                        val cx = freqToX(f.toFloat())
                        val isRec = hasValidRecommendation && recommendation?.recommendedChannel == ch
                        val isCur = currentChannel == ch
                        val isStd = ch == 1 || ch == 6 || ch == 11
                        chTickPaint.color = when {
                            isRec -> Color(0xFF00E676).toArgb()
                            isCur -> BrandCyanPrimary.toArgb()
                            isStd -> Color(0xFF80D8FF).toArgb()
                            else -> android.graphics.Color.argb(155, 160, 175, 195)
                        }
                        drawContext.canvas.nativeCanvas.drawText("$ch", cx, baseY + 13.dp.toPx(), chTickPaint)
                        if (ch in listOf(1, 6, 11, 14)) {
                            drawLine(
                                color = Color.White.copy(alpha = 0.14f),
                                start = Offset(cx, baseY),
                                end = Offset(cx, baseY + 4.dp.toPx()),
                                strokeWidth = 1.dp.toPx()
                            )
                            drawContext.canvas.nativeCanvas.drawText("$f", cx, baseY + 25.dp.toPx(), mhzTickPaint)
                        }
                    }
                } else {
                    val labeled5 = setOf(36, 44, 52, 60, 100, 112, 124, 136, 149, 161, 173)
                    channelsForBand.forEach { ch ->
                        val f = RfMath.channelToFrequency(ch, WifiBand.BAND_5_GHZ) ?: return@forEach
                        if (f < low5Min || f > high5Max) return@forEach
                        val cx = freqToX(f.toFloat())
                        val isRec = hasValidRecommendation && recommendation?.recommendedChannel == ch
                        val isCur = currentChannel == ch
                        if (ch in labeled5 || isRec || isCur) {
                            chTickPaint.color = when {
                                isRec -> Color(0xFF00E676).toArgb()
                                isCur -> BrandCyanPrimary.toArgb()
                                WifiFrequencyHelper.isDfsChannel(ch) -> Color(0xFFF59E0B).toArgb()
                                else -> android.graphics.Color.argb(195, 180, 200, 225)
                            }
                            drawContext.canvas.nativeCanvas.drawText("$ch", cx, baseY + 13.dp.toPx(), chTickPaint)
                            if (ch in setOf(36, 60, 100, 124, 149, 165)) {
                                drawContext.canvas.nativeCanvas.drawText("$f", cx, baseY + 25.dp.toPx(), mhzTickPaint)
                            }
                        }
                    }
                }

                // Label collision guard
                val drawnLabels = mutableListOf<Triple<Float, Float, Float>>()
                fun drawPeakLabel(text: String, centerX: Float, peakY: Float, colorInt: Int) {
                    val estHalfW = (text.length * 2.9f).dp.toPx()
                    val labelH = 11.dp.toPx()
                    var y = (peakY - 4.dp.toPx()).coerceAtLeast(paddingTop + 12.dp.toPx())
                    var tries = 0
                    while (tries < 4) {
                        val collides = drawnLabels.any { (l, r, oy) ->
                            abs(y - oy) < labelH && centerX - estHalfW < r && centerX + estHalfW > l
                        }
                        if (!collides) break
                        y = (y - labelH).coerceAtLeast(paddingTop + 12.dp.toPx())
                        tries++
                    }
                    if (tries < 4) {
                        drawnLabels.add(Triple(centerX - estHalfW, centerX + estHalfW, y))
                        val lp = android.graphics.Paint().apply {
                            color = colorInt
                            textSize = 8.dp.toPx()
                            textAlign = android.graphics.Paint.Align.CENTER
                            isAntiAlias = true
                            typeface = android.graphics.Typeface.DEFAULT_BOLD
                        }
                        drawContext.canvas.nativeCanvas.drawText(text, centerX, y, lp)
                    }
                }

                // Helper to draw IEEE 802.11 OFDM spectral mask polygon around a center frequency
                fun drawOfdmMaskPolygon(
                    centerFreqMhz: Float,
                    widthMhz: Int,
                    rssiDbm: Float,
                    color: Color,
                    isSelected: Boolean,
                    labelText: String?
                ) {
                    val halfSpanMhz = widthMhz * 1.15f
                    val startF = centerFreqMhz - halfSpanMhz
                    val endF = centerFreqMhz + halfSpanMhz
                    val steps = 18
                    val path = Path()
                    var firstPoint = true
                    var lastX = 0f
                    for (i in 0..steps) {
                        val f = startF + (2f * halfSpanMhz * i) / steps
                        if (!isSamePanel(f, centerFreqMhz)) continue
                        if (is24G && (f < min24Mhz || f > max24Mhz)) continue
                        if (!is24G && (f < low5Min || f > high5Max || (f > low5Max && f < high5Min))) continue
                        val relDbr = RfMath.ofdmSpectralMaskDbr((f - centerFreqMhz).toDouble(), widthMhz).toFloat()
                        val y = dbmToY((rssiDbm + relDbr).coerceAtLeast(minDbm))
                        val x = freqToX(f)
                        if (firstPoint) {
                            path.moveTo(x, baseY)
                            path.lineTo(x, y)
                            firstPoint = false
                        } else {
                            path.lineTo(x, y)
                        }
                        lastX = x
                    }
                    if (!firstPoint) {
                        path.lineTo(lastX, baseY)
                        path.close()
                        val peakY = dbmToY(rssiDbm)
                        drawPath(
                            path = path,
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    color.copy(alpha = if (isSelected) 0.50f else 0.24f),
                                    color.copy(alpha = 0.02f)
                                ),
                                startY = peakY,
                                endY = baseY
                            )
                        )
                        drawPath(
                            path = path,
                            color = if (isSelected) Color.White else color,
                            style = Stroke(width = if (isSelected) 2.6.dp.toPx() else 1.7.dp.toPx())
                        )
                        if (labelText != null && ((is24G && centerFreqMhz in min24Mhz..max24Mhz) || (!is24G && (centerFreqMhz in low5Min..low5Max || centerFreqMhz in high5Min..high5Max)))) {
                            drawPeakLabel(
                                text = labelText,
                                centerX = freqToX(centerFreqMhz),
                                peakY = peakY,
                                colorInt = if (isSelected) Color.White.toArgb() else color.toArgb()
                            )
                        }
                    }
                }

                // 5. Render Honest Graph Mode Content
                when (graphMode) {
                    SpectrumGraphDisplayMode.MODE_A_CHANNEL_MAP -> {
                        measuredAps.forEachIndexed { index, ap ->
                            val color = SPECTRUM_COLORS[index % SPECTRUM_COLORS.size.coerceAtLeast(1)]
                            val isSelected = selectedAp?.bssid == ap.bssid
                            val center0 = (if (ap.centerFreq0Mhz > 0) ap.centerFreq0Mhz else ap.frequencyMhz).toFloat()
                            val shortName = if (ap.ssid.length > 10) ap.ssid.take(9) + ".." else ap.displaySsid
                            if (ap.centerFreq1Mhz != null && ap.centerFreq1Mhz > 0 && ap.channelWidthMhz >= 160) {
                                // 80+80 MHz split segments
                                drawOfdmMaskPolygon(center0, 80, ap.rssiDbm.toFloat(), color, isSelected, "$shortName (${ap.rssiDbm})")
                                drawOfdmMaskPolygon(ap.centerFreq1Mhz.toFloat(), 80, ap.rssiDbm.toFloat(), color, isSelected, null)
                            } else {
                                drawOfdmMaskPolygon(
                                    centerFreqMhz = center0,
                                    widthMhz = ap.channelWidthMhz.coerceAtLeast(5),
                                    rssiDbm = ap.rssiDbm.toFloat(),
                                    color = color,
                                    isSelected = isSelected,
                                    labelText = "$shortName (${ap.rssiDbm})"
                                )
                            }
                        }
                    }

                    SpectrumGraphDisplayMode.MODE_B_OCCUPANCY -> {
                        val validSamples = occupancySamples.filter {
                            (is24G && it.freqMhz.toFloat() in min24Mhz..max24Mhz) ||
                                (!is24G && (it.freqMhz.toFloat() in low5Min..low5Max || it.freqMhz.toFloat() in high5Min..high5Max))
                        }.sortedBy { it.freqMhz }

                        // Utilization (%) bars
                        validSamples.forEach { sample ->
                            val cx = freqToX(sample.freqMhz.toFloat())
                            val barW = (8f * pxPerMhz(sample.freqMhz.toFloat())).coerceIn(3.dp.toPx(), 12.dp.toPx())
                            val topY = percentToY(sample.usagePercent.toFloat())
                            val barColor = when {
                                sample.usagePercent >= 60.0 -> SemanticExpenseRed
                                sample.usagePercent >= 30.0 -> Color(0xFFF59E0B)
                                else -> SemanticIncomeGreen
                            }
                            drawRect(
                                color = barColor.copy(alpha = 0.52f),
                                topLeft = Offset(cx - barW / 2f, topY),
                                size = Size(barW, (baseY - topY).coerceAtLeast(2f))
                            )
                        }

                        // Noise Floor (dBm) polyline per panel
                        val nfSamples = validSamples.filter { it.noiseFloorDbm != null }
                        if (nfSamples.size >= 2) {
                            val nfPath = Path()
                            var prevFreq: Float? = null
                            nfSamples.forEach { s ->
                                val noiseDbm = s.noiseFloorDbm ?: return@forEach
                                val f = s.freqMhz.toFloat()
                                val x = freqToX(f)
                                val y = dbmToY(noiseDbm.toFloat())
                                val previous = prevFreq
                                if (previous == null || !isSamePanel(previous, f)) {
                                    nfPath.moveTo(x, y)
                                } else {
                                    nfPath.lineTo(x, y)
                                }
                                prevFreq = f
                            }
                            drawPath(
                                path = nfPath,
                                color = BrandCyanPrimary,
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                        // Overlay any measured AP peaks faintly as dots for context
                        measuredAps.forEach { ap ->
                            val f = ap.frequencyMhz.toFloat()
                            if ((is24G && f in min24Mhz..max24Mhz) || (!is24G && (f in low5Min..low5Max || f in high5Min..high5Max))) {
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.85f),
                                    radius = 3.dp.toPx(),
                                    center = Offset(freqToX(f), dbmToY(ap.rssiDbm.toFloat()))
                                )
                            }
                        }
                    }

                    SpectrumGraphDisplayMode.MODE_C_REAL_PSD -> {
                        val validPsd = spectralSamples.filter {
                            (is24G && it.freqMhz.toFloat() in min24Mhz..max24Mhz) ||
                                (!is24G && (it.freqMhz.toFloat() in low5Min..low5Max || it.freqMhz.toFloat() in high5Min..high5Max))
                        }.sortedBy { it.freqMhz }

                        if (validPsd.size >= 2) {
                            val avgPath = Path()
                            val maxPath = Path()
                            var prevFreq: Float? = null
                            var hasMax = false
                            validPsd.forEach { pt ->
                                val f = pt.freqMhz.toFloat()
                                val x = freqToX(f)
                                val yAvg = dbmToY(pt.powerDbm.toFloat())
                                val previous = prevFreq
                                val breakSegment = previous == null || !isSamePanel(previous, f) || (f - previous > 25f)
                                if (breakSegment) avgPath.moveTo(x, yAvg) else avgPath.lineTo(x, yAvg)
                                if (pt.maxPowerDbm != null) {
                                    hasMax = true
                                    val yMax = dbmToY(pt.maxPowerDbm.toFloat())
                                    if (breakSegment) maxPath.moveTo(x, yMax) else maxPath.lineTo(x, yMax)
                                }
                                prevFreq = f
                            }
                            if (hasMax) {
                                drawPath(
                                    path = maxPath,
                                    color = SemanticExpenseRed.copy(alpha = 0.7f),
                                    style = Stroke(width = 1.4.dp.toPx())
                                )
                            }
                            drawPath(
                                path = avgPath,
                                color = SemanticIncomeGreen,
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                    }
                }
            }

            // Floating channel inspection card on tap
            if (inspectedChannel != null) {
                val freqMhz = RfMath.channelToFrequency(
                    inspectedChannel,
                    if (is24G) WifiBand.BAND_2_4_GHZ else WifiBand.BAND_5_GHZ
                )
                val channelAps = measuredAps.filter { ap ->
                    val f = freqMhz ?: return@filter ap.channel == inspectedChannel
                    RfMath.hasPassbandOverlap(
                        ap.centerFreq0Mhz.toDouble(),
                        ap.channelWidthMhz,
                        f.toDouble(),
                        selectedChannelWidthMhz
                    )
                }
                val strongest = channelAps.maxByOrNull { it.rssiDbm }
                val occSample = freqMhz?.let { fm ->
                    occupancySamples.minByOrNull { abs(it.freqMhz - fm) }?.takeIf { abs(it.freqMhz - fm) <= 10 }
                }
                val isDfs = !is24G && WifiFrequencyHelper.isDfsChannel(inspectedChannel)
                val cacSec = if (isDfs) {
                    if (regulatoryResolution != null) RegulatoryDomainPolicy.dfsCacSeconds(inspectedChannel, regulatoryResolution)
                    else 60
                } else 0

                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = CyberDarkSurface.copy(alpha = 0.94f),
                    border = BorderStroke(
                        1.dp,
                        if (isDfs) Color(0xFFF59E0B) else BrandCyanPrimary.copy(alpha = 0.7f)
                    ),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)) {
                        Text(
                            text = buildString {
                                append("CH $inspectedChannel")
                                if (freqMhz != null) append(" ($freqMhz MHz)")
                                if (isDfs) append(" • DFS ${cacSec}s")
                            },
                            color = if (isDfs) Color(0xFFF59E0B) else BrandCyanPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        val detailText = buildString {
                            if (channelAps.isEmpty()) append("لا توجد شبكات متداخلة مقاسة")
                            else append("${channelAps.size} شبكات • الأقوى ${strongest?.rssiDbm} dBm")
                            if (occSample != null) {
                                append(" • إشغال ${occSample.usagePercent.roundToInt()}%")
                                occSample.noiseFloorDbm?.let { append(" • NF $it") }
                            }
                        }
                        Text(
                            text = detailText,
                            color = Color.White,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp
                        )
                    }
                }
            }
        }
    }
}
