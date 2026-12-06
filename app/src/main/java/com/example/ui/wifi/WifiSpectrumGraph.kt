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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.wifi.ChannelRecommendation
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticIncomeGreen
import kotlin.math.abs

// Distinctive cyber palette for WiFi AP curves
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
    onSelectChannel: ((Int?) -> Unit)? = null
) {
    val is24G = band == WifiBand.BAND_2_4_GHZ
    val channels5G = WifiFrequencyHelper.ALL_5_GHZ_CHANNELS

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(300.dp)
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
                        val paddingLeft = 45.dp.toPx()
                        val paddingRight = 16.dp.toPx()
                        val plotWidth = (canvasWidth - paddingLeft - paddingRight).coerceAtLeast(1f)
                        val rel = ((offset.x - paddingLeft) / plotWidth).coerceIn(0f, 1f)
                        val tappedChannel = if (is24G) {
                            (rel * 14f + 0.5f).toInt().coerceIn(1, 14)
                        } else {
                            val idx = (rel * (channels5G.size - 1) + 0.5f).toInt().coerceIn(0, channels5G.lastIndex)
                            channels5G[idx]
                        }
                        onSelectChannel(tappedChannel)
                    }
                }
        ) {
            val canvasWidth = size.width
            val canvasHeight = size.height

            val paddingLeft = 45.dp.toPx()
            val paddingBottom = 36.dp.toPx()
            val paddingTop = 28.dp.toPx()
            val paddingRight = 16.dp.toPx()

            val plotWidth = (canvasWidth - paddingLeft - paddingRight).coerceAtLeast(1f)
            val plotHeight = (canvasHeight - paddingTop - paddingBottom).coerceAtLeast(1f)

            val minDbm = -100f
            val maxDbm = -20f
            val dbmRange = maxDbm - minDbm

            fun dbmToY(dbm: Float): Float {
                val clamped = dbm.coerceIn(minDbm, maxDbm)
                val ratio = (clamped - minDbm) / dbmRange
                return paddingTop + plotHeight * (1f - ratio)
            }

            // 1. Horizontal dBm grid lines
            val gridDbms = listOf(-90, -70, -50, -30)
            val gridPaint = android.graphics.Paint().apply {
                color = android.graphics.Color.argb(170, 160, 180, 205)
                textSize = 9.dp.toPx()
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
                    paddingLeft - 6.dp.toPx(),
                    y + 3.dp.toPx(),
                    gridPaint
                )
            }

            // Optional Noise Floor dashed line
            if (noiseFloorDbm != null && noiseFloorDbm in -115..-35) {
                val nfY = dbmToY(noiseFloorDbm.toFloat())
                drawLine(
                    color = Color(0xFFF59E0B).copy(alpha = 0.8f),
                    start = Offset(paddingLeft, nfY),
                    end = Offset(canvasWidth - paddingRight, nfY),
                    strokeWidth = 1.4.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                )
                val nfPaint = android.graphics.Paint().apply {
                    color = Color(0xFFF59E0B).toArgb()
                    textSize = 8.5f.dp.toPx()
                    textAlign = android.graphics.Paint.Align.LEFT
                    isAntiAlias = true
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                drawContext.canvas.nativeCanvas.drawText(
                    "NF $noiseFloorDbm dBm",
                    paddingLeft + 4.dp.toPx(),
                    nfY - 4.dp.toPx(),
                    nfPaint
                )
            }

            // Label collision guard rectangles (leftX, rightX, y)
            val drawnLabels = mutableListOf<Triple<Float, Float, Float>>()

            fun drawNonOverlappingPeakLabel(
                text: String,
                centerX: Float,
                peakY: Float,
                textColor: Int
            ) {
                val estHalfW = (text.length * 3.1f).dp.toPx()
                val labelH = 12.dp.toPx()
                var candidateY = (peakY - 4.dp.toPx()).coerceAtLeast(paddingTop + 10.dp.toPx())

                var attempts = 0
                while (attempts < 4) {
                    val collides = drawnLabels.any { (l, r, y) ->
                        abs(candidateY - y) < labelH &&
                            centerX - estHalfW < r &&
                            centerX + estHalfW > l
                    }
                    if (!collides) break
                    candidateY = (candidateY - labelH).coerceAtLeast(paddingTop + 10.dp.toPx())
                    attempts++
                }
                if (attempts < 4) {
                    drawnLabels.add(Triple(centerX - estHalfW, centerX + estHalfW, candidateY))
                    val labelPaint = android.graphics.Paint().apply {
                        this.color = textColor
                        textSize = 9.dp.toPx()
                        textAlign = android.graphics.Paint.Align.CENTER
                        isAntiAlias = true
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                    }
                    drawContext.canvas.nativeCanvas.drawText(text, centerX, candidateY, labelPaint)
                }
            }

            val baseY = dbmToY(-100f)

            if (is24G) {
                fun channelToX(channel: Float): Float {
                    val ratio = ((channel - 0.5f) / 14f).coerceIn(0f, 1f)
                    return paddingLeft + plotWidth * ratio
                }

                // Highlight recommended channel zone
                if (recommendation != null) {
                    val recCenterX = channelToX(recommendation.recommendedChannel.toFloat())
                    val spanSteps = if (recommendation.targetWidthMhz >= 40) 5.5f else 3.5f
                    val recWidth = plotWidth / 14f * spanSteps
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                SemanticIncomeGreen.copy(alpha = 0.18f),
                                SemanticIncomeGreen.copy(alpha = 0.02f)
                            )
                        ),
                        topLeft = Offset(recCenterX - recWidth / 2f, paddingTop),
                        size = Size(recWidth, plotHeight)
                    )
                    drawLine(
                        color = SemanticIncomeGreen.copy(alpha = 0.65f),
                        start = Offset(recCenterX, paddingTop),
                        end = Offset(recCenterX, paddingTop + plotHeight),
                        strokeWidth = 1.5.dp.toPx()
                    )
                }

                // Current active channel marker
                if (currentChannel != null && currentChannel in 1..14) {
                    val curX = channelToX(currentChannel.toFloat())
                    drawLine(
                        color = BrandCyanPrimary.copy(alpha = 0.85f),
                        start = Offset(curX, paddingTop),
                        end = Offset(curX, baseY),
                        strokeWidth = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    )
                }

                // Inspected tap highlight
                if (inspectedChannel != null && inspectedChannel in 1..14) {
                    val insX = channelToX(inspectedChannel.toFloat())
                    val colW = plotWidth / 14f
                    drawRect(
                        color = Color.White.copy(alpha = 0.08f),
                        topLeft = Offset(insX - colW / 2f, paddingTop),
                        size = Size(colW, plotHeight)
                    )
                }

                drawLine(
                    color = Color.White.copy(alpha = 0.2f),
                    start = Offset(paddingLeft, baseY),
                    end = Offset(canvasWidth - paddingRight, baseY),
                    strokeWidth = 1.5.dp.toPx()
                )

                val channelPaint = android.graphics.Paint().apply {
                    textSize = 10.dp.toPx()
                    textAlign = android.graphics.Paint.Align.CENTER
                    isAntiAlias = true
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }

                for (ch in 1..14) {
                    val cx = channelToX(ch.toFloat())
                    val isStandard = ch in WifiFrequencyHelper.STANDARD_2_4_GHZ_CHANNELS
                    val isRec = recommendation?.recommendedChannel == ch
                    val isCurrent = currentChannel == ch

                    channelPaint.color = when {
                        isRec -> Color(0xFF00E676).toArgb()
                        isCurrent -> BrandCyanPrimary.toArgb()
                        isStandard -> Color(0xFF80D8FF).toArgb()
                        else -> android.graphics.Color.argb(160, 160, 175, 195)
                    }

                    drawContext.canvas.nativeCanvas.drawText(
                        "$ch",
                        cx,
                        baseY + 16.dp.toPx(),
                        channelPaint
                    )
                }

                accessPoints.forEachIndexed { index, ap ->
                    val color = SPECTRUM_COLORS[index % SPECTRUM_COLORS.size]
                    val isSelected = selectedAp?.bssid == ap.bssid

                    val centerX = channelToX(ap.channel.toFloat())
                    val channelSpan = (ap.channelWidthMhz / 5f).coerceAtLeast(3.8f)
                    val halfWidthPx = (plotWidth / 14f) * (channelSpan / 2f)

                    val leftX = centerX - halfWidthPx
                    val rightX = centerX + halfWidthPx
                    val peakY = dbmToY(ap.rssiDbm.toFloat())

                    val path = Path().apply {
                        moveTo(leftX, baseY)
                        cubicTo(
                            leftX + halfWidthPx * 0.4f, baseY,
                            centerX - halfWidthPx * 0.3f, peakY,
                            centerX, peakY
                        )
                        cubicTo(
                            centerX + halfWidthPx * 0.3f, peakY,
                            rightX - halfWidthPx * 0.4f, baseY,
                            rightX, baseY
                        )
                        close()
                    }

                    drawPath(
                        path = path,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                color.copy(alpha = if (isSelected) 0.55f else 0.26f),
                                color.copy(alpha = 0.02f)
                            ),
                            startY = peakY,
                            endY = baseY
                        )
                    )

                    drawPath(
                        path = path,
                        color = if (isSelected) Color.White else color,
                        style = Stroke(width = if (isSelected) 2.8.dp.toPx() else 1.8.dp.toPx())
                    )

                    val label = if (ap.ssid.length > 12) ap.ssid.take(10) + ".." else ap.displaySsid
                    drawNonOverlappingPeakLabel(
                        text = "$label (${ap.rssiDbm})",
                        centerX = centerX,
                        peakY = peakY,
                        textColor = if (isSelected) Color.White.toArgb() else color.toArgb()
                    )
                }
            } else {
                // 5.0 GHz Logical Slot X-Axis (eliminates empty 64..100 gap & highlights DFS zone 52..144)
                val slotCount = channels5G.size
                val slotStep = plotWidth / (slotCount - 1).coerceAtLeast(1)

                fun channel5GToX(ch: Int): Float {
                    val exactIdx = channels5G.indexOf(ch)
                    if (exactIdx >= 0) {
                        return paddingLeft + exactIdx * slotStep
                    }
                    // Linear interpolation to nearest surrounding slots
                    var nearestIdx = 0
                    var bestDist = Int.MAX_VALUE
                    channels5G.forEachIndexed { idx, candidate ->
                        val d = abs(candidate - ch)
                        if (d < bestDist) {
                            bestDist = d
                            nearestIdx = idx
                        }
                    }
                    return paddingLeft + nearestIdx * slotStep
                }

                // Tinted DFS Zone Backdrop (52..144)
                val dfsStartX = channel5GToX(52) - slotStep * 0.45f
                val dfsEndX = channel5GToX(144) + slotStep * 0.45f
                drawRect(
                    color = Color(0xFFF59E0B).copy(alpha = 0.07f),
                    topLeft = Offset(dfsStartX, paddingTop),
                    size = Size((dfsEndX - dfsStartX).coerceAtLeast(4f), plotHeight)
                )
                val dfsZonePaint = android.graphics.Paint().apply {
                    color = Color(0xFFF59E0B).copy(alpha = 0.78f).toArgb()
                    textSize = 8.dp.toPx()
                    textAlign = android.graphics.Paint.Align.CENTER
                    isAntiAlias = true
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                drawContext.canvas.nativeCanvas.drawText(
                    "نطاق DFS (رادار)",
                    (dfsStartX + dfsEndX) / 2f,
                    paddingTop + 10.dp.toPx(),
                    dfsZonePaint
                )

                // Highlight recommended channel in 5G
                if (recommendation != null) {
                    val recCenterX = channel5GToX(recommendation.recommendedChannel)
                    val spanSlots = when {
                        recommendation.targetWidthMhz >= 80 -> 3.6f
                        recommendation.targetWidthMhz >= 40 -> 2.0f
                        else -> 1.1f
                    }
                    val recWidth = slotStep * spanSlots
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                SemanticIncomeGreen.copy(alpha = 0.22f),
                                SemanticIncomeGreen.copy(alpha = 0.02f)
                            )
                        ),
                        topLeft = Offset(recCenterX - recWidth / 2f, paddingTop),
                        size = Size(recWidth, plotHeight)
                    )
                    drawLine(
                        color = SemanticIncomeGreen.copy(alpha = 0.7f),
                        start = Offset(recCenterX, paddingTop),
                        end = Offset(recCenterX, baseY),
                        strokeWidth = 1.5.dp.toPx()
                    )
                }

                if (currentChannel != null && currentChannel >= 36) {
                    val curX = channel5GToX(currentChannel)
                    drawLine(
                        color = BrandCyanPrimary.copy(alpha = 0.9f),
                        start = Offset(curX, paddingTop),
                        end = Offset(curX, baseY),
                        strokeWidth = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    )
                }

                if (inspectedChannel != null && inspectedChannel >= 36) {
                    val insX = channel5GToX(inspectedChannel)
                    drawRect(
                        color = Color.White.copy(alpha = 0.09f),
                        topLeft = Offset(insX - slotStep * 0.5f, paddingTop),
                        size = Size(slotStep, plotHeight)
                    )
                }

                drawLine(
                    color = Color.White.copy(alpha = 0.2f),
                    start = Offset(paddingLeft, baseY),
                    end = Offset(canvasWidth - paddingRight, baseY),
                    strokeWidth = 1.5.dp.toPx()
                )

                val channelPaint = android.graphics.Paint().apply {
                    textSize = 8.5f.dp.toPx()
                    textAlign = android.graphics.Paint.Align.CENTER
                    isAntiAlias = true
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }

                // Draw clean non-overlapping labels for every 2nd slot plus current/recommended
                channels5G.forEachIndexed { idx, ch ->
                    val isRec = recommendation?.recommendedChannel == ch
                    val isCurrent = currentChannel == ch
                    val showTick = idx % 2 == 0 || isRec || isCurrent || ch == 165
                    if (showTick) {
                        val cx = paddingLeft + idx * slotStep
                        channelPaint.color = when {
                            isRec -> Color(0xFF00E676).toArgb()
                            isCurrent -> BrandCyanPrimary.toArgb()
                            WifiFrequencyHelper.isDfsChannel(ch) -> Color(0xFFF59E0B).toArgb()
                            else -> android.graphics.Color.argb(190, 180, 200, 225)
                        }
                        drawContext.canvas.nativeCanvas.drawText(
                            "$ch",
                            cx,
                            baseY + 15.dp.toPx(),
                            channelPaint
                        )
                    }
                }

                accessPoints.forEachIndexed { index, ap ->
                    val color = SPECTRUM_COLORS[index % SPECTRUM_COLORS.size]
                    val isSelected = selectedAp?.bssid == ap.bssid

                    val centerX = channel5GToX(ap.channel)
                    val spanSlots = when {
                        ap.channelWidthMhz >= 160 -> 5.0f
                        ap.channelWidthMhz >= 80 -> 3.4f
                        ap.channelWidthMhz >= 40 -> 2.0f
                        else -> 1.15f
                    }
                    val halfWidthPx = slotStep * spanSlots / 2f

                    val leftX = centerX - halfWidthPx
                    val rightX = centerX + halfWidthPx
                    val peakY = dbmToY(ap.rssiDbm.toFloat())

                    val path = Path().apply {
                        moveTo(leftX, baseY)
                        cubicTo(
                            leftX + halfWidthPx * 0.4f, baseY,
                            centerX - halfWidthPx * 0.3f, peakY,
                            centerX, peakY
                        )
                        cubicTo(
                            centerX + halfWidthPx * 0.3f, peakY,
                            rightX - halfWidthPx * 0.4f, baseY,
                            rightX, baseY
                        )
                        close()
                    }

                    drawPath(
                        path = path,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                color.copy(alpha = if (isSelected) 0.55f else 0.26f),
                                color.copy(alpha = 0.02f)
                            ),
                            startY = peakY,
                            endY = baseY
                        )
                    )

                    drawPath(
                        path = path,
                        color = if (isSelected) Color.White else color,
                        style = Stroke(width = if (isSelected) 2.8.dp.toPx() else 1.8.dp.toPx())
                    )

                    val label = if (ap.ssid.length > 10) ap.ssid.take(9) + ".." else ap.displaySsid
                    drawNonOverlappingPeakLabel(
                        text = "$label (${ap.rssiDbm})",
                        centerX = centerX,
                        peakY = peakY,
                        textColor = if (isSelected) Color.White.toArgb() else color.toArgb()
                    )
                }
            }
        }

        // Top floating inspection pill when technician taps any channel on the spectrum
        if (inspectedChannel != null) {
            val channelAps = accessPoints.filter { it.channel == inspectedChannel }
            val strongest = channelAps.maxByOrNull { it.rssiDbm }
            val isDfs = !is24G && WifiFrequencyHelper.isDfsChannel(inspectedChannel)
            val freqMhz = WifiFrequencyHelper.channelToFrequency(inspectedChannel, band)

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
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column {
                        Text(
                            text = "فحص CH $inspectedChannel ($freqMhz MHz)" + if (isDfs) " • DFS" else "",
                            color = if (isDfs) Color(0xFFF59E0B) else BrandCyanPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (channelAps.isEmpty()) {
                                "قناة خالية من الشبكات المجاورة"
                            } else {
                                "${channelAps.size} شبكات • الأقوى: ${strongest?.rssiDbm ?: -90} dBm"
                            },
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
