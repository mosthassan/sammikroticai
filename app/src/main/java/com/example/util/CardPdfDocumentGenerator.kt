package com.example.util

import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.annotation.Keep
import androidx.core.content.FileProvider
import com.example.data.card.CardBatch
import com.example.data.card.PrintPageFormat
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/**
 * Output result of chunked PDF generation.
 * Batches exceeding 20 pages are automatically split into sequential memory-safe PDF parts.
 */
@Keep
data class PdfGenerationResult(
    val files: List<File>,
    val totalPages: Int,
    val totalCards: Int,
    val resolvedLayout: ResolvedPrintLayout
) {
    val primaryFile: File get() = files.first()
    val isMultiPart: Boolean get() = files.size > 1
}

/**
 * High-Resolution (300 DPI) Multi-Card PDF Generator powered by the unified [CardVisualRenderer].
 *
 * Key upgrades:
 * - Automatic memory-safe chunking: max 20 pages per PDF file (prevents OOM/ANR up to 10,000+ cards)
 * - 100% WYSIWYG parity via [CardVisualRenderer] (Cairo/Inter fonts, all CodeBoxStyles, Logo, auto separate password)
 * - Zero-Bitmap Vector ISO/IEC 18004 QR codes (sharp at any print zoom, zero GC pressure)
 * - Single downsampled background & logo decode per batch
 * - Supports all 9 presets (42, 24, 30, 40, 50, 18, 10 VIP, 58mm & 80mm thermal) + CUSTOM_GRID & CUSTOM_MM
 */
object CardPdfDocumentGenerator {

    private const val PRINT_DPI = 300f
    private const val POINTS_PER_INCH = 72f
    private const val DPI_SCALE = PRINT_DPI / POINTS_PER_INCH
    private const val PIXELS_PER_MM = PRINT_DPI / 25.4f
    private const val POINTS_PER_MM = POINTS_PER_INCH / 25.4f

    const val DEFAULT_MAX_PAGES_PER_PART = PrintGridCalculator.DEFAULT_MAX_PAGES_PER_PDF_PART

    /**
     * Backward-compatible single-file entry point returning the primary generated PDF file.
     * For batches > 20 pages, prefer [generateBatchPdfParts] to receive all sequential parts.
     */
    fun generateBatchPdf(
        context: Context,
        batch: CardBatch,
        pageFormat: PrintPageFormat = PrintPageFormat.A4_GRID_24,
        onProgress: ((generatedPage: Int, totalPages: Int) -> Unit)? = null
    ): File = generateBatchPdfParts(
        context = context,
        batch = batch,
        pageFormat = pageFormat,
        maxPagesPerPart = DEFAULT_MAX_PAGES_PER_PART,
        onProgress = onProgress
    ).primaryFile

    /**
     * Generates one or more sequential 300 DPI PDF files, closing and flushing each chunk
     * to disk immediately every [maxPagesPerPart] pages (default 20) to keep RAM usage flat.
     */
    fun generateBatchPdfParts(
        context: Context,
        batch: CardBatch,
        pageFormat: PrintPageFormat = PrintPageFormat.A4_GRID_24,
        maxPagesPerPart: Int = DEFAULT_MAX_PAGES_PER_PART,
        onProgress: ((generatedPage: Int, totalPages: Int) -> Unit)? = null
    ): PdfGenerationResult {
        val template = batch.templateSnapshot
        val cards = batch.cards
        val resolvedLayout = PrintGridCalculator.resolve(
            format = pageFormat,
            settings = template.printGridSettings,
            showCutLines = template.showCutLines
        )

        val chunkPlan = PrintGridCalculator.calculatePdfChunkPlan(
            totalCards = cards.size,
            cardsPerPage = resolvedLayout.cardsPerPage,
            maxPagesPerPart = maxPagesPerPart
        )

        val typography = CardTypographyCache.load(context)
        val targetCellBgW = (resolvedLayout.cardWidthMm * PIXELS_PER_MM).roundToInt().coerceIn(220, 1200)
        val targetCellBgH = (resolvedLayout.cardHeightMm * PIXELS_PER_MM).roundToInt().coerceIn(140, 1200)
        val assets = PreloadedCardAssets.load(
            template = template,
            maxBgWidthPx = targetCellBgW,
            maxBgHeightPx = targetCellBgH,
            maxLogoSizePx = 280
        )

        val cacheDir = File(context.cacheDir, "cards_pdf").apply { mkdirs() }
        val timestamp = System.currentTimeMillis()
        val outputFiles = ArrayList<File>(chunkPlan.chunks.size)

        val pageWidthPt = (resolvedLayout.pageWidthMm * POINTS_PER_MM).roundToInt().coerceAtLeast(100)
        val pageHeightPt = (resolvedLayout.pageHeightMm * POINTS_PER_MM).roundToInt().coerceAtLeast(100)
        val pagePrintRect = RectF(
            0f,
            0f,
            resolvedLayout.pageWidthMm * PIXELS_PER_MM,
            resolvedLayout.pageHeightMm * PIXELS_PER_MM
        )

        try {
            var completedPages = 0

            for (chunk in chunkPlan.chunks) {
                val document = PdfDocument()
                try {
                    if (resolvedLayout.isThermal) {
                        val sliceCards = cards.subList(chunk.startCardIndex, chunk.endCardIndexExclusive)
                        if (sliceCards.isEmpty()) {
                            val pageInfo = PdfDocument.PageInfo.Builder(pageWidthPt, pageHeightPt, 1).create()
                            val page = document.startPage(pageInfo)
                            document.finishPage(page)
                            completedPages++
                            onProgress?.invoke(completedPages, chunkPlan.totalPages)
                        } else {
                            sliceCards.forEachIndexed { localIdx, card ->
                                val pageInfo = PdfDocument.PageInfo.Builder(
                                    pageWidthPt,
                                    pageHeightPt,
                                    localIdx + 1
                                ).create()
                                val page = document.startPage(pageInfo)
                                val canvas = page.canvas
                                val save = canvas.save()
                                canvas.scale(1f / DPI_SCALE, 1f / DPI_SCALE)
                                CardVisualRenderer.drawThermalTicket(
                                    canvas = canvas,
                                    rect = pagePrintRect,
                                    card = card,
                                    template = template,
                                    typography = typography,
                                    assets = assets
                                )
                                canvas.restoreToCount(save)
                                document.finishPage(page)
                                completedPages++
                                onProgress?.invoke(completedPages, chunkPlan.totalPages)
                            }
                        }
                    } else {
                        for (localPageIdx in 0 until chunk.pageCount) {
                            val globalPageNum = chunk.startPageNumber + localPageIdx
                            val pageCardStart = chunk.startCardIndex + localPageIdx * resolvedLayout.cardsPerPage
                            val pageCardEnd = minOf(
                                pageCardStart + resolvedLayout.cardsPerPage,
                                chunk.endCardIndexExclusive
                            )
                            val pageCards = if (pageCardStart < pageCardEnd) {
                                cards.subList(pageCardStart, pageCardEnd)
                            } else {
                                emptyList()
                            }

                            val pageInfo = PdfDocument.PageInfo.Builder(
                                pageWidthPt,
                                pageHeightPt,
                                localPageIdx + 1
                            ).create()
                            val page = document.startPage(pageInfo)
                            val canvas = page.canvas
                            val save = canvas.save()
                            canvas.scale(1f / DPI_SCALE, 1f / DPI_SCALE)
                            CardVisualRenderer.drawA4SheetPage(
                                canvas = canvas,
                                pageRect = pagePrintRect,
                                pageCards = pageCards,
                                template = template,
                                layout = resolvedLayout,
                                pageNumber = globalPageNum,
                                totalPages = chunkPlan.totalPages,
                                typography = typography,
                                assets = assets
                            )
                            canvas.restoreToCount(save)
                            document.finishPage(page)

                            completedPages++
                            onProgress?.invoke(completedPages, chunkPlan.totalPages)
                        }
                    }

                    val fileName = if (chunkPlan.isMultiPart) {
                        "cards_batch_${batch.batchNumber}_part${chunk.partNumber}_of_${chunk.totalParts}_$timestamp.pdf"
                    } else {
                        "cards_batch_${batch.batchNumber}_$timestamp.pdf"
                    }
                    val outFile = File(cacheDir, fileName)
                    FileOutputStream(outFile).use { out ->
                        document.writeTo(out)
                    }
                    outputFiles.add(outFile)
                } finally {
                    // Release native Skia memory immediately after each <= 20-page chunk!
                    document.close()
                }
            }
        } finally {
            assets.recycle()
        }

        return PdfGenerationResult(
            files = outputFiles,
            totalPages = chunkPlan.totalPages,
            totalCards = cards.size,
            resolvedLayout = resolvedLayout
        )
    }

    fun sharePdfFile(context: Context, file: File, title: String = "كروت الميكروتك جاهزة للطباعة") {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, title))
    }

    /**
     * Shares either a single PDF file or multiple sequential PDF parts via ACTION_SEND_MULTIPLE.
     */
    fun sharePdfFiles(context: Context, files: List<File>, title: String = "كروت الميكروتك جاهزة للطباعة") {
        if (files.isEmpty()) return
        if (files.size == 1) {
            sharePdfFile(context, files.first(), title)
            return
        }
        val uris = ArrayList<Uri>(files.size)
        files.forEach { file ->
            uris.add(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file))
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/pdf"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "$title (${files.size} أجزاء)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "$title (${files.size} ملفات PDF)"))
    }

    fun openOrSharePdfFile(context: Context, file: File, title: String = "معاينة كروت الميكروتك") {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pm = context.packageManager
            if (viewIntent.resolveActivity(pm) != null) {
                context.startActivity(viewIntent)
                return
            }
            sharePdfFile(context, file, title)
        } catch (_: Exception) {
            try {
                sharePdfFile(context, file, title)
            } catch (_: Exception) {}
        }
    }
}
