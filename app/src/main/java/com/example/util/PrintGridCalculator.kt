package com.example.util

import androidx.annotation.Keep
import com.example.data.card.CardCutLineStyle
import com.example.data.card.CardPrintGridSettings
import com.example.data.card.GridSizingMode
import com.example.data.card.PrintPageFormat
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Resolved physical print dimensions (in millimeters) for A4 sheets or Thermal Rolls.
 * Shared identically by WYSIWYG Preview, Full-Sheet Preview, and 300 DPI PDF Generator.
 */
@Keep
data class ResolvedPrintLayout(
    val format: PrintPageFormat,
    val isThermal: Boolean,
    val pageWidthMm: Float,
    val pageHeightMm: Float,
    val columns: Int,
    val rows: Int,
    val cardsPerPage: Int,
    val cardWidthMm: Float,
    val cardHeightMm: Float,
    val horizontalMarginMm: Float,
    val verticalMarginMm: Float,
    val horizontalGapMm: Float,
    val verticalGapMm: Float,
    val headerReserveTopMm: Float,
    val cutLineStyle: CardCutLineStyle,
    val sizingMode: GridSizingMode,
    val overflowWarningAr: String? = null
) {
    val cardAspectRatio: Float
        get() = if (cardHeightMm > 0.1f) (cardWidthMm / cardHeightMm).coerceIn(0.45f, 4.5f) else 1.8f

    val isCompactCard: Boolean
        get() = !isThermal && (cardHeightMm <= 26f || cardWidthMm <= 50f || cardsPerPage >= 30)

    fun summaryLabelAr(): String = if (isThermal) {
        "رول حراري ${pageWidthMm.toInt()} مم • تذكرة ${cardWidthMm.toInt()}×${cardHeightMm.toInt()} مم"
    } else {
        "ورقة A4 • $cardsPerPage كرت (${columns}×${rows}) • ${cardWidthMm.toInt()}×${cardHeightMm.toInt()} مم"
    }
}

@Keep
data class PdfChunkSlice(
    val partNumber: Int,
    val totalParts: Int,
    val startCardIndex: Int,
    val endCardIndexExclusive: Int,
    val startPageNumber: Int,
    val pageCount: Int
)

@Keep
data class PdfChunkPlan(
    val totalCards: Int,
    val cardsPerPage: Int,
    val totalPages: Int,
    val maxPagesPerPart: Int,
    val chunks: List<PdfChunkSlice>
) {
    val isMultiPart: Boolean get() = chunks.size > 1
}

/**
 * Pure Kotlin layout calculator solving:
 * 1. All 9 standard print presets (42, 24, 30, 40, 50, 18, 10 VIP, 58mm, 80mm)
 * 2. Flexible Custom Grid (columns × rows) AND Custom Millimeters (width × height mm)
 * 3. Non-sticky preset switching (selecting a preset always clears custom override cleanly)
 * 4. Memory-safe automatic PDF chunking (max 20 pages per PDF file)
 */
object PrintGridCalculator {

    const val A4_WIDTH_MM = 210f
    const val A4_HEIGHT_MM = 297f
    const val A4_HEADER_RESERVE_MM = 8.5f
    const val DEFAULT_MAX_PAGES_PER_PDF_PART = 20

    /**
     * Resolves exact physical page & card coordinates for A4 or Thermal Roll printing.
     */
    fun resolve(
        format: PrintPageFormat,
        settings: CardPrintGridSettings,
        showCutLines: Boolean = true
    ): ResolvedPrintLayout {
        val safe = settings.normalized()
        val cutStyle = if (!showCutLines) CardCutLineStyle.NONE else safe.cutLineStyle

        if (format.isThermal) {
            val rollW = format.rollWidthMm
            val marginH = 2.5f
            val printableW = (rollW - marginH * 2f).coerceAtLeast(36f)
            val mode = safe.effectiveSizingMode()
            val ticketH = if (mode == GridSizingMode.CUSTOM_MM) {
                safe.customCardHeightMm.coerceIn(45f, 140f)
            } else {
                format.nominalCardHeightMm
            }
            return ResolvedPrintLayout(
                format = format,
                isThermal = true,
                pageWidthMm = rollW,
                pageHeightMm = ticketH,
                columns = 1,
                rows = 1,
                cardsPerPage = 1,
                cardWidthMm = printableW,
                cardHeightMm = ticketH - 4f,
                horizontalMarginMm = marginH,
                verticalMarginMm = 2f,
                horizontalGapMm = 0f,
                verticalGapMm = 0f,
                headerReserveTopMm = 0f,
                cutLineStyle = cutStyle,
                sizingMode = mode,
                overflowWarningAr = null
            )
        }

        val mode = safe.effectiveSizingMode()
        val topReserve = max(A4_HEADER_RESERVE_MM, safe.verticalMarginMm)
        val bottomMargin = safe.verticalMarginMm
        val marginH = safe.horizontalMarginMm
        val gapX = safe.horizontalGapMm
        val gapY = safe.verticalGapMm

        val availWidthMm = (A4_WIDTH_MM - 2f * marginH).coerceAtLeast(20f)
        val availHeightMm = (A4_HEIGHT_MM - topReserve - bottomMargin).coerceAtLeast(20f)

        return when (mode) {
            GridSizingMode.PRESET -> {
                val cols = format.cols.coerceAtLeast(1)
                val rows = format.rows.coerceAtLeast(1)
                val cellW = ((availWidthMm - (cols - 1) * gapX) / cols).coerceAtLeast(12f)
                val cellH = ((availHeightMm - (rows - 1) * gapY) / rows).coerceAtLeast(10f)
                ResolvedPrintLayout(
                    format = format,
                    isThermal = false,
                    pageWidthMm = A4_WIDTH_MM,
                    pageHeightMm = A4_HEIGHT_MM,
                    columns = cols,
                    rows = rows,
                    cardsPerPage = cols * rows,
                    cardWidthMm = cellW,
                    cardHeightMm = cellH,
                    horizontalMarginMm = marginH,
                    verticalMarginMm = bottomMargin,
                    horizontalGapMm = gapX,
                    verticalGapMm = gapY,
                    headerReserveTopMm = topReserve,
                    cutLineStyle = cutStyle,
                    sizingMode = GridSizingMode.PRESET,
                    overflowWarningAr = null
                )
            }

            GridSizingMode.CUSTOM_GRID -> {
                val cols = safe.columns.coerceIn(1, 8)
                val rows = safe.rows.coerceIn(1, 20)
                val cellW = ((availWidthMm - (cols - 1) * gapX) / cols)
                val cellH = ((availHeightMm - (rows - 1) * gapY) / rows)
                val warning = if (cellW < 18f || cellH < 12f) {
                    "الأبعاد الناتجة صغيرة جداً (${cellW.toInt()}×${cellH.toInt()} مم)؛ قلّل الأعمدة أو الهوامش."
                } else {
                    null
                }
                ResolvedPrintLayout(
                    format = format,
                    isThermal = false,
                    pageWidthMm = A4_WIDTH_MM,
                    pageHeightMm = A4_HEIGHT_MM,
                    columns = cols,
                    rows = rows,
                    cardsPerPage = cols * rows,
                    cardWidthMm = cellW.coerceAtLeast(12f),
                    cardHeightMm = cellH.coerceAtLeast(10f),
                    horizontalMarginMm = marginH,
                    verticalMarginMm = bottomMargin,
                    horizontalGapMm = gapX,
                    verticalGapMm = gapY,
                    headerReserveTopMm = topReserve,
                    cutLineStyle = cutStyle,
                    sizingMode = GridSizingMode.CUSTOM_GRID,
                    overflowWarningAr = warning
                )
            }

            GridSizingMode.CUSTOM_MM -> {
                val reqW = safe.customCardWidthMm.coerceIn(18f, 200f)
                val reqH = safe.customCardHeightMm.coerceIn(12f, 275f)

                val fitColsRaw = floor(((availWidthMm + gapX) / (reqW + gapX)).toDouble()).toInt()
                val fitRowsRaw = floor(((availHeightMm + gapY) / (reqH + gapY)).toDouble()).toInt()

                val overflowWarning = when {
                    fitColsRaw < 1 && fitRowsRaw < 1 ->
                        "مقاس الكرت (${reqW.toInt()}×${reqH.toInt()} مم) يتجاوز مساحة ورقة A4 المتاحة."
                    fitColsRaw < 1 ->
                        "عرض الكرت (${reqW.toInt()} مم) أكبر من عرض المساحة القابلة للطباعة (${availWidthMm.toInt()} مم)."
                    fitRowsRaw < 1 ->
                        "ارتفاع الكرت (${reqH.toInt()} مم) أكبر من ارتفاع المساحة القابلة للطباعة (${availHeightMm.toInt()} مم)."
                    else -> null
                }

                val cols = fitColsRaw.coerceIn(1, 8)
                val rows = fitRowsRaw.coerceIn(1, 20)
                val effectiveW = min(reqW, (availWidthMm - (cols - 1) * gapX) / cols).coerceAtLeast(12f)
                val effectiveH = min(reqH, (availHeightMm - (rows - 1) * gapY) / rows).coerceAtLeast(10f)

                // Center the fixed-mm grid horizontally while starting neatly below header
                val usedGridW = cols * effectiveW + (cols - 1) * gapX
                val centeredMarginH = max(marginH, (A4_WIDTH_MM - usedGridW) / 2f)

                ResolvedPrintLayout(
                    format = format,
                    isThermal = false,
                    pageWidthMm = A4_WIDTH_MM,
                    pageHeightMm = A4_HEIGHT_MM,
                    columns = cols,
                    rows = rows,
                    cardsPerPage = cols * rows,
                    cardWidthMm = effectiveW,
                    cardHeightMm = effectiveH,
                    horizontalMarginMm = centeredMarginH,
                    verticalMarginMm = bottomMargin,
                    horizontalGapMm = gapX,
                    verticalGapMm = gapY,
                    headerReserveTopMm = topReserve,
                    cutLineStyle = cutStyle,
                    sizingMode = GridSizingMode.CUSTOM_MM,
                    overflowWarningAr = overflowWarning
                )
            }
        }
    }

    /**
     * Cleanly applies a standard [PrintPageFormat] preset, explicitly resetting [isCustom] = false
     * and [sizingMode] = [GridSizingMode.PRESET] so presets are NEVER blocked by sticky custom state.
     */
    fun applyPreset(
        current: CardPrintGridSettings,
        format: PrintPageFormat
    ): CardPrintGridSettings {
        val defaultGap = when {
            format.isThermal -> 0f
            format.cols >= 5 || format.rows >= 14 -> 1.5f
            else -> 2.5f
        }
        val defaultMarginH = when {
            format.isThermal -> 2.5f
            format.cols >= 4 -> 5f
            else -> 6.5f
        }
        return current.copy(
            isCustom = false,
            sizingMode = GridSizingMode.PRESET,
            columns = format.cols,
            rows = format.rows,
            customCardWidthMm = format.nominalCardWidthMm,
            customCardHeightMm = format.nominalCardHeightMm,
            horizontalGapMm = defaultGap,
            verticalGapMm = defaultGap,
            horizontalMarginMm = defaultMarginH
        ).normalized()
    }

    /**
     * Switches explicitly to custom column × row mode without losing user margins/cut-lines.
     */
    fun applyCustomGrid(
        current: CardPrintGridSettings,
        columns: Int,
        rows: Int
    ): CardPrintGridSettings = current.copy(
        isCustom = true,
        sizingMode = GridSizingMode.CUSTOM_GRID,
        columns = columns,
        rows = rows
    ).normalized()

    /**
     * Switches explicitly to custom millimeter card dimensions with instant auto-fit calculation.
     */
    fun applyCustomMm(
        current: CardPrintGridSettings,
        cardWidthMm: Float,
        cardHeightMm: Float
    ): CardPrintGridSettings = current.copy(
        isCustom = true,
        sizingMode = GridSizingMode.CUSTOM_MM,
        customCardWidthMm = cardWidthMm,
        customCardHeightMm = cardHeightMm
    ).normalized()

    /**
     * Updates margins, gaps, or cut-line style WITHOUT hijacking PRESET mode into custom mode.
     */
    fun updateSpacingOrCutLines(
        current: CardPrintGridSettings,
        horizontalGapMm: Float = current.horizontalGapMm,
        verticalGapMm: Float = current.verticalGapMm,
        horizontalMarginMm: Float = current.horizontalMarginMm,
        verticalMarginMm: Float = current.verticalMarginMm,
        cutLineStyle: CardCutLineStyle = current.cutLineStyle
    ): CardPrintGridSettings = current.copy(
        horizontalGapMm = horizontalGapMm,
        verticalGapMm = verticalGapMm,
        horizontalMarginMm = horizontalMarginMm,
        verticalMarginMm = verticalMarginMm,
        cutLineStyle = cutLineStyle
    ).normalized()

    /**
     * Computes deterministic multi-part PDF chunks capped at [maxPagesPerPart] pages per file
     * (default 20 pages) to guarantee bounded memory even for 1,000–10,000 card batches.
     */
    fun calculatePdfChunkPlan(
        totalCards: Int,
        cardsPerPage: Int,
        maxPagesPerPart: Int = DEFAULT_MAX_PAGES_PER_PDF_PART
    ): PdfChunkPlan {
        val safeCardsPerPage = cardsPerPage.coerceAtLeast(1)
        val safeMaxPages = maxPagesPerPart.coerceAtLeast(1)
        val safeTotalCards = totalCards.coerceAtLeast(0)
        val totalPages = max(1, ceil(safeTotalCards.toDouble() / safeCardsPerPage.toDouble()).toInt())
        val totalParts = max(1, ceil(totalPages.toDouble() / safeMaxPages.toDouble()).toInt())

        val chunks = ArrayList<PdfChunkSlice>(totalParts)
        var currentPage = 1
        var currentCardIndex = 0

        for (part in 1..totalParts) {
            val pagesInThisPart = min(safeMaxPages, totalPages - (currentPage - 1)).coerceAtLeast(1)
            val maxCardsInPart = pagesInThisPart * safeCardsPerPage
            val endCardExclusive = min(safeTotalCards, currentCardIndex + maxCardsInPart)

            chunks.add(
                PdfChunkSlice(
                    partNumber = part,
                    totalParts = totalParts,
                    startCardIndex = currentCardIndex,
                    endCardIndexExclusive = endCardExclusive,
                    startPageNumber = currentPage,
                    pageCount = pagesInThisPart
                )
            )
            currentPage += pagesInThisPart
            currentCardIndex = endCardExclusive
        }

        return PdfChunkPlan(
            totalCards = safeTotalCards,
            cardsPerPage = safeCardsPerPage,
            totalPages = totalPages,
            maxPagesPerPart = safeMaxPages,
            chunks = chunks
        )
    }
}
