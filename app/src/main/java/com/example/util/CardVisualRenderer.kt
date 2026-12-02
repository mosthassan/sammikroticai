package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.data.card.CardCutLineStyle
import com.example.data.card.CardTemplate
import com.example.data.card.CardThemePreset
import com.example.data.card.CodeBoxStyle
import com.example.data.card.ElementLayout
import com.example.data.card.GeneratedCard
import com.example.data.card.PrintPageFormat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Cached bundled fonts (Cairo for Arabic UI/titles, Inter for crisp voucher codes/numbers).
 */
data class CardTypographyCache(
    val arabicRegular: Typeface,
    val arabicBold: Typeface,
    val codeRegular: Typeface,
    val codeBold: Typeface
) {
    companion object {
        fun load(context: Context): CardTypographyCache {
            val cairoBase = runCatching { ResourcesCompat.getFont(context, R.font.cairo) }
                .getOrNull() ?: Typeface.DEFAULT
            val interBase = runCatching { ResourcesCompat.getFont(context, R.font.inter) }
                .getOrNull() ?: Typeface.MONOSPACE
            return CardTypographyCache(
                arabicRegular = Typeface.create(cairoBase, Typeface.NORMAL),
                arabicBold = Typeface.create(cairoBase, Typeface.BOLD),
                codeRegular = Typeface.create(interBase, Typeface.NORMAL),
                codeBold = Typeface.create(interBase, Typeface.BOLD)
            )
        }

        fun fallback(): CardTypographyCache = CardTypographyCache(
            arabicRegular = Typeface.DEFAULT,
            arabicBold = Typeface.DEFAULT_BOLD,
            codeRegular = Typeface.MONOSPACE,
            codeBold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        )
    }
}

/**
 * Pre-decoded, memory-bounded downsampled background & logo Bitmaps decoded ONCE per sheet/batch.
 * Eliminates repeated 42x main-thread decoding and prevents OOM on large batches.
 */
data class PreloadedCardAssets(
    val backgroundBitmap: Bitmap? = null,
    val logoBitmap: Bitmap? = null
) {
    fun recycle() {
        runCatching {
            if (backgroundBitmap != null && !backgroundBitmap.isRecycled) {
                backgroundBitmap.recycle()
            }
        }
        runCatching {
            if (logoBitmap != null && !logoBitmap.isRecycled) {
                logoBitmap.recycle()
            }
        }
    }

    companion object {
        fun load(
            template: CardTemplate,
            maxBgWidthPx: Int = 900,
            maxBgHeightPx: Int = 600,
            maxLogoSizePx: Int = 256
        ): PreloadedCardAssets {
            val bg = decodeDownsampledBitmap(
                path = template.customBackgroundImagePath,
                maxWidth = maxBgWidthPx.coerceIn(120, 1280),
                maxHeight = maxBgHeightPx.coerceIn(120, 1280)
            )
            val logo = if (template.showLogo) {
                decodeDownsampledBitmap(
                    path = template.logoImagePath,
                    maxWidth = maxLogoSizePx.coerceIn(64, 512),
                    maxHeight = maxLogoSizePx.coerceIn(64, 512)
                )
            } else {
                null
            }
            return PreloadedCardAssets(backgroundBitmap = bg, logoBitmap = logo)
        }

        internal fun decodeDownsampledBitmap(
            path: String?,
            maxWidth: Int,
            maxHeight: Int
        ): Bitmap? {
            if (path.isNullOrBlank()) return null
            val file = File(path)
            if (!file.exists() || file.length() <= 0L) return null
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                val srcW = bounds.outWidth
                val srcH = bounds.outHeight
                if (srcW <= 0 || srcH <= 0) return null

                var sampleSize = 1
                while ((srcW / (sampleSize * 2)) >= maxWidth && (srcH / (sampleSize * 2)) >= maxHeight) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inScaled = false
                }
                val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
                if (decoded.width > maxWidth * 1.35f || decoded.height > maxHeight * 1.35f) {
                    val scale = min(maxWidth.toFloat() / decoded.width, maxHeight.toFloat() / decoded.height)
                    val targetW = (decoded.width * scale).roundToInt().coerceAtLeast(1)
                    val targetH = (decoded.height * scale).roundToInt().coerceAtLeast(1)
                    val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                    if (scaled !== decoded) decoded.recycle()
                    scaled
                } else {
                    decoded
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}

/**
 * Single Unified Rendering Engine guaranteeing 100% pixel-faithful WYSIWYG parity across:
 * 1. Live Interactive Card Editor
 * 2. Full-Sheet Pinch-to-Zoom Preview (A4 & Thermal 58mm/80mm)
 * 3. High-Resolution 300 DPI PDF Export
 */
object CardVisualRenderer {

    /**
     * Separate password is shown automatically below the code box ONLY when distinct from username.
     */
    fun shouldShowSeparatePassword(username: String, password: String): Boolean =
        password.isNotBlank() && password != username

    /**
     * Draws an entire A4 page (header + grid of cards + cut lines) onto [canvas].
     * Coordinate system is normalized strictly from [pageRect] so it renders identically
     * on preview bitmaps and 300 DPI PDF pages.
     */
    fun drawA4SheetPage(
        canvas: Canvas,
        pageRect: RectF,
        pageCards: List<GeneratedCard>,
        template: CardTemplate,
        layout: ResolvedPrintLayout,
        pageNumber: Int,
        totalPages: Int,
        typography: CardTypographyCache,
        assets: PreloadedCardAssets
    ) {
        val pxPerMmX = pageRect.width() / layout.pageWidthMm
        val pxPerMmY = pageRect.height() / layout.pageHeightMm
        val pxPerMm = min(pxPerMmX, pxPerMmY)

        // White paper background
        val paperPaint = Paint().apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawRect(pageRect, paperPaint)

        // Subtle sheet header above the card grid
        val headerPaint = createTextPaint(typography.arabicBold).apply {
            color = Color.parseColor("#334155")
            textSize = (2.6f * pxPerMm).coerceAtLeast(6f)
        }
        val marginHPx = layout.horizontalMarginMm * pxPerMm
        val headerBaselineY = pageRect.top + (layout.headerReserveTopMm * 0.62f) * pxPerMm

        val netTitle = template.networkName.ifBlank { "كروت الإنترنت" }
        val phoneSegment = template.supportPhone.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
        headerPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(
            "$netTitle$phoneSegment • صفحة $pageNumber من $totalPages",
            pageRect.left + marginHPx,
            headerBaselineY,
            headerPaint
        )

        headerPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(
            layout.summaryLabelAr(),
            pageRect.right - marginHPx,
            headerBaselineY,
            headerPaint
        )

        // Cut-line paint scaled proportionally to mm
        val cutLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            style = Paint.Style.STROKE
            strokeWidth = (0.22f * pxPerMm).coerceAtLeast(0.75f)
            pathEffect = DashPathEffect(floatArrayOf(1.6f * pxPerMm, 1.2f * pxPerMm), 0f)
        }

        val cellW = layout.cardWidthMm * pxPerMm
        val cellH = layout.cardHeightMm * pxPerMm
        val gapXPx = layout.horizontalGapMm * pxPerMm
        val gapYPx = layout.verticalGapMm * pxPerMm
        val startX = pageRect.left + layout.horizontalMarginMm * pxPerMm
        val startY = pageRect.top + layout.headerReserveTopMm * pxPerMm

        for (i in pageCards.indices) {
            val col = i % layout.columns
            val row = i / layout.columns
            if (row >= layout.rows) break

            val left = startX + col * (cellW + gapXPx)
            val top = startY + row * (cellH + gapYPx)
            val cellRect = RectF(left, top, left + cellW, top + cellH)

            drawCard(
                canvas = canvas,
                rect = cellRect,
                card = pageCards[i],
                template = template,
                typography = typography,
                assets = assets
            )
            drawCutLines(canvas, cellRect, layout.cutLineStyle, cutLinePaint, pxPerMm)
        }
    }

    /**
     * Draws a single card strictly from proportional coordinates inside [rect].
     * Guarantees 100% parity between Live Editor, Full-Sheet Preview, and 300 DPI PDF.
     */
    fun drawCard(
        canvas: Canvas,
        rect: RectF,
        card: GeneratedCard,
        template: CardTemplate,
        typography: CardTypographyCache,
        assets: PreloadedCardAssets
    ) {
        val w = rect.width()
        val h = rect.height()
        if (w <= 1f || h <= 1f) return

        val cornerRadius = (min(w, h) * 0.055f).coerceIn(2f, 24f)
        val strokeBase = (min(w, h) * 0.0085f).coerceIn(0.75f, 4f)
        val isCleanWhite = template.themePreset == CardThemePreset.CLEAN_WHITE

        val saveClip = canvas.save()
        val clipPath = Path().apply {
            addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
        }
        canvas.clipPath(clipPath)

        // 1. Card Background (Custom Image / Clean White Eco / Rich Gradient)
        drawCardBackground(canvas, rect, template, assets.backgroundBitmap, cornerRadius, strokeBase, isCleanWhite)

        // 2. Tenant Logo (Optional, aspect-fitted)
        if (template.showLogo && template.logoLayout.isVisible && assets.logoBitmap != null && !assets.logoBitmap.isRecycled) {
            val logoRect = resolveElementRect(rect, template.logoLayout)
            drawBitmapAspectFit(canvas, assets.logoBitmap, logoRect)
        }

        // 3. Network Name (Cairo)
        if (template.showNetworkName && template.networkLayout.isVisible) {
            val displayNet = card.networkName.ifBlank { template.networkName }
            if (displayNet.isNotBlank()) {
                drawCenteredFittedText(
                    canvas = canvas,
                    rect = rect,
                    layout = template.networkLayout,
                    text = displayNet,
                    typeface = if (template.networkLayout.isBold) typography.arabicBold else typography.arabicRegular,
                    baseHeightFraction = 0.72f
                )
            }
        }

        // 4. Creation Date Badge (Inter)
        if (template.showCreationDate && template.creationDateLayout.isVisible) {
            val dateLayout = template.creationDateLayout
            val formattedDate = template.dateText.ifBlank {
                try {
                    SimpleDateFormat(template.dateFormatPattern, Locale.US).format(Date(template.createdAt))
                } catch (_: Exception) {
                    SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date(template.createdAt))
                }
            }
            val dateRect = resolveElementRect(rect, dateLayout)
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
            badgePaint.color = if (isCleanWhite) Color.parseColor("#F1F5F9") else Color.parseColor("#0F172A")
            badgePaint.alpha = 230
            badgePaint.style = Paint.Style.FILL
            val r = (dateRect.height() * 0.25f).coerceAtLeast(2f)
            canvas.drawRoundRect(dateRect, r, r, badgePaint)

            badgePaint.color = template.primaryColorHex.toInt()
            badgePaint.alpha = 220
            badgePaint.style = Paint.Style.STROKE
            badgePaint.strokeWidth = strokeBase * 0.8f
            canvas.drawRoundRect(dateRect, r, r, badgePaint)

            val dateTextColor = if (isCleanWhite && isLightColor(dateLayout.textColorHex.toInt())) {
                Color.parseColor("#0F172A")
            } else {
                dateLayout.textColorHex.toInt()
            }
            drawTextInRect(
                canvas = canvas,
                target = insetRect(dateRect, dateRect.width() * 0.08f, dateRect.height() * 0.1f),
                text = formattedDate,
                color = dateTextColor,
                typeface = if (dateLayout.isBold) typography.codeBold else typography.codeRegular,
                fontScale = dateLayout.fontSizeScale,
                baseHeightFraction = 0.68f
            )
        }

        // 5. Price Badge (Cairo)
        if (template.showPrice && template.priceLayout.isVisible && card.priceText.isNotBlank()) {
            val priceLayout = template.priceLayout
            val badgeRect = resolveElementRect(rect, priceLayout)
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = template.badgeBgColorHex.toInt()
                style = Paint.Style.FILL
            }
            val r = (badgeRect.height() * 0.28f).coerceAtLeast(2f)
            canvas.drawRoundRect(badgeRect, r, r, badgePaint)

            drawTextInRect(
                canvas = canvas,
                target = insetRect(badgeRect, badgeRect.width() * 0.08f, badgeRect.height() * 0.08f),
                text = card.priceText,
                color = priceLayout.textColorHex.toInt(),
                typeface = if (priceLayout.isBold) typography.arabicBold else typography.arabicRegular,
                fontScale = priceLayout.fontSizeScale,
                baseHeightFraction = 0.66f
            )
        }

        // 6. Vector ISO/IEC 18004 QR Code (Zero Bitmap Allocation!)
        if (template.showQrCode && template.qrCodeLayout.isVisible) {
            val qrBounds = resolveElementRect(rect, template.qrCodeLayout)
            val side = min(qrBounds.width(), qrBounds.height()).coerceAtLeast(4f)
            val qrSquare = RectF(
                qrBounds.centerX() - side / 2f,
                qrBounds.centerY() - side / 2f,
                qrBounds.centerX() + side / 2f,
                qrBounds.centerY() + side / 2f
            )
            val qrPayload = card.loginUrlWithCredentials.ifBlank {
                val base = template.hotspotLoginUrl.ifBlank { "http://hotspot.local/login" }
                "$base?username=${card.username}&password=${card.password}"
            }
            QrCodeGenerator.drawQrVector(
                canvas = canvas,
                content = qrPayload,
                targetRect = qrSquare,
                foregroundColor = Color.BLACK,
                backgroundColor = Color.WHITE,
                cornerRadiusPx = (side * 0.06f).coerceAtLeast(1.5f),
                quietZoneModules = QrCodeGenerator.ISO_QUIET_ZONE_MODULES
            )
        }

        // 7. Quota & Validity Meta (Cairo)
        if (template.showValidity && template.metaLayout.isVisible) {
            val metaText = listOf(card.quotaText, card.validityText)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
            if (metaText.isNotBlank()) {
                drawCenteredFittedText(
                    canvas = canvas,
                    rect = rect,
                    layout = template.metaLayout,
                    text = metaText,
                    typeface = if (template.metaLayout.isBold) typography.arabicBold else typography.arabicRegular,
                    baseHeightFraction = 0.72f
                )
            }
        }

        // 8. Code Box (All 5 CodeBoxStyle Variants) + Auto Separate Password Below Code
        if (template.showCredentials && template.codeBoxLayout.isVisible) {
            val codeRect = resolveElementRect(rect, template.codeBoxLayout)
            drawStyledCodeBox(
                canvas = canvas,
                cardRect = rect,
                codeRect = codeRect,
                card = card,
                template = template,
                typography = typography,
                strokeBase = strokeBase,
                isCleanWhite = isCleanWhite
            )
        }

        // 9. Support Phone (Cairo)
        if (template.showSupportPhone && template.supportPhoneLayout.isVisible && card.supportPhone.isNotBlank()) {
            drawCenteredFittedText(
                canvas = canvas,
                rect = rect,
                layout = template.supportPhoneLayout,
                text = "الدعم: ${card.supportPhone}",
                typeface = if (template.supportPhoneLayout.isBold) typography.arabicBold else typography.arabicRegular,
                baseHeightFraction = 0.68f
            )
        }

        // 10. Serial Number (Inter)
        if (template.showSerialNumber && template.serialLayout.isVisible && card.serialNumber.isNotBlank()) {
            drawCenteredFittedText(
                canvas = canvas,
                rect = rect,
                layout = template.serialLayout,
                text = "#${card.serialNumber}",
                typeface = if (template.serialLayout.isBold) typography.codeBold else typography.codeRegular,
                baseHeightFraction = 0.68f
            )
        }

        canvas.restoreToCount(saveClip)

        // Outer crisp border drawn outside clip so anti-aliasing stays sharp
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeBase
            color = if (isCleanWhite) Color.parseColor("#CBD5E1") else template.primaryColorHex.toInt()
            alpha = if (assets.backgroundBitmap != null) 140 else 210
        }
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, borderPaint)
    }

    /**
     * Draws a crisp monochrome-friendly Thermal POS Ticket (supports both 58mm and 80mm rolls).
     * Uses direct Vector QR rendering (zero Bitmap allocation/leak) and Cairo/Inter typography.
     */
    fun drawThermalTicket(
        canvas: Canvas,
        rect: RectF,
        card: GeneratedCard,
        template: CardTemplate,
        typography: CardTypographyCache,
        assets: PreloadedCardAssets
    ) {
        val w = rect.width()
        val h = rect.height()
        if (w <= 1f || h <= 1f) return

        val bgPaint = Paint().apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawRect(rect, bgPaint)

        val padX = w * 0.06f
        val usableW = w - padX * 2f
        val centerX = rect.centerX()
        var cursorY = rect.top + h * 0.05f

        // Optional compact Logo at top of thermal ticket
        if (template.showLogo && assets.logoBitmap != null && !assets.logoBitmap.isRecycled) {
            val logoH = h * 0.11f
            val logoRect = RectF(centerX - logoH, cursorY, centerX + logoH, cursorY + logoH)
            drawBitmapAspectFit(canvas, assets.logoBitmap, logoRect)
            cursorY += logoH + h * 0.02f
        }

        // Network Name
        val netName = card.networkName.ifBlank { template.networkName }.ifBlank { "بطاقة إنترنت" }
        val titlePaint = createTextPaint(typography.arabicBold).apply {
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
            textSize = (w * 0.095f).coerceAtLeast(8f)
        }
        fitTextToWidth(titlePaint, netName, usableW)
        canvas.drawText(netName, centerX, cursorY - titlePaint.ascent(), titlePaint)
        cursorY += titlePaint.fontSpacing * 1.05f

        // Price & Quota subtitle
        val subLine = listOf(card.priceText, card.quotaText, card.validityText)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
        if (subLine.isNotBlank()) {
            val subPaint = createTextPaint(typography.arabicRegular).apply {
                color = Color.BLACK
                textAlign = Paint.Align.CENTER
                textSize = (w * 0.064f).coerceAtLeast(6.5f)
            }
            fitTextToWidth(subPaint, subLine, usableW)
            canvas.drawText(subLine, centerX, cursorY - subPaint.ascent(), subPaint)
            cursorY += subPaint.fontSpacing * 1.1f
        }

        // Crisp Vector QR Code
        if (template.showQrCode) {
            val qrSide = min(usableW * 0.56f, h * 0.36f)
            val qrRect = RectF(
                centerX - qrSide / 2f,
                cursorY,
                centerX + qrSide / 2f,
                cursorY + qrSide
            )
            val qrPayload = card.loginUrlWithCredentials.ifBlank {
                val base = template.hotspotLoginUrl.ifBlank { "http://hotspot.local/login" }
                "$base?username=${card.username}&password=${card.password}"
            }
            QrCodeGenerator.drawQrVector(
                canvas = canvas,
                content = qrPayload,
                targetRect = qrRect,
                foregroundColor = Color.BLACK,
                backgroundColor = Color.WHITE,
                quietZoneModules = QrCodeGenerator.ISO_QUIET_ZONE_MODULES
            )
            cursorY += qrSide + h * 0.03f
        }

        // Framed Code Box
        val hasSeparatePassword = shouldShowSeparatePassword(card.username, card.password)
        val boxHeight = h * (if (hasSeparatePassword) 0.12f else 0.14f)
        val boxRect = RectF(rect.left + padX, cursorY, rect.right - padX, cursorY + boxHeight)
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = (w * 0.008f).coerceAtLeast(1f)
        }
        canvas.drawRoundRect(boxRect, boxHeight * 0.18f, boxHeight * 0.18f, framePaint)

        drawTextInRect(
            canvas = canvas,
            target = insetRect(boxRect, boxRect.width() * 0.06f, boxRect.height() * 0.12f),
            text = card.username,
            color = Color.BLACK,
            typeface = typography.codeBold,
            fontScale = 1.05f,
            baseHeightFraction = 0.72f
        )
        cursorY += boxHeight + h * 0.025f

        // Separate password automatically displayed directly below code ONLY when different
        if (hasSeparatePassword) {
            val passPaint = createTextPaint(typography.codeBold).apply {
                color = Color.BLACK
                textAlign = Paint.Align.CENTER
                textSize = (w * 0.072f).coerceAtLeast(7f)
            }
            val passText = "كلمة المرور: ${card.password}"
            fitTextToWidth(passPaint, passText, usableW)
            canvas.drawText(passText, centerX, cursorY - passPaint.ascent(), passPaint)
            cursorY += passPaint.fontSpacing * 1.05f
        }

        // Footer: Support phone + Serial
        val footerItems = buildList {
            if (template.showSupportPhone && card.supportPhone.isNotBlank()) add("الدعم: ${card.supportPhone}")
            if (template.showSerialNumber && card.serialNumber.isNotBlank()) add("#${card.serialNumber}")
        }
        if (footerItems.isNotEmpty()) {
            val footPaint = createTextPaint(typography.arabicRegular).apply {
                color = Color.parseColor("#1E293B")
                textAlign = Paint.Align.CENTER
                textSize = (w * 0.055f).coerceAtLeast(6f)
            }
            val footerStr = footerItems.joinToString("  |  ")
            fitTextToWidth(footPaint, footerStr, usableW)
            val footerY = min(cursorY - footPaint.ascent(), rect.bottom - h * 0.055f)
            canvas.drawText(footerStr, centerX, footerY, footPaint)
        }

        // Dashed tear divider line at bottom
        val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = (w * 0.006f).coerceAtLeast(0.8f)
            pathEffect = DashPathEffect(floatArrayOf(w * 0.03f, w * 0.02f), 0f)
        }
        canvas.drawLine(rect.left + padX, rect.bottom - 2f, rect.right - padX, rect.bottom - 2f, dashPaint)
    }

    /**
     * Generates realistic sample cards for Full-Sheet Preview using the tenant's actual saved identity.
     */
    fun buildSampleCards(
        template: CardTemplate,
        layout: ResolvedPrintLayout,
        includeSeparatePassword: Boolean = false
    ): List<GeneratedCard> {
        val count = if (layout.isThermal) 2 else layout.cardsPerPage.coerceIn(1, 160)
        val displayNetwork = template.networkName.ifBlank { "اسم شبكتك" }
        val displayPrice = template.priceText.ifBlank { "500 ر.ي" }
        val displayQuota = template.quotaText.ifBlank { "2 جيجا" }
        val displayValidity = template.validityText.ifBlank { "7 أيام" }
        val baseUrl = template.hotspotLoginUrl.ifBlank { "http://hotspot.local/login" }

        return (1..count).map { index ->
            val username = String.format(Locale.US, "%08d", 74208100 + index * 37)
            val password = if (includeSeparatePassword) {
                String.format(Locale.US, "%04d", 3900 + index * 13)
            } else {
                username
            }
            GeneratedCard(
                serialNumber = String.format(Locale.US, "%04d", index),
                username = username,
                password = password,
                priceText = displayPrice,
                quotaText = displayQuota,
                validityText = displayValidity,
                networkName = displayNetwork,
                supportPhone = template.supportPhone,
                loginUrlWithCredentials = "$baseUrl?username=$username&password=$password",
                batchId = "preview_sheet"
            )
        }
    }

    /**
     * Renders a crisp Full-Sheet Preview Bitmap (A4 or 2-ticket Thermal Roll strip)
     * using the EXACT same engine as 300 DPI PDF export, decoding assets ONCE.
     */
    fun renderFullSheetPreviewBitmap(
        context: Context,
        template: CardTemplate,
        format: PrintPageFormat,
        includeSeparatePassword: Boolean = false,
        targetWidthPx: Int = 1240
    ): Bitmap {
        val layout = PrintGridCalculator.resolve(
            format = format,
            settings = template.printGridSettings,
            showCutLines = template.showCutLines
        )
        val typography = CardTypographyCache.load(context)
        val sampleCards = buildSampleCards(template, layout, includeSeparatePassword)

        val safeWidth = targetWidthPx.coerceIn(480, 1600)
        val (bmpW, bmpH) = if (layout.isThermal) {
            val rollPxW = (safeWidth * 0.62f).roundToInt().coerceIn(380, 720)
            val singleTicketH = (rollPxW * (layout.pageHeightMm / layout.pageWidthMm)).roundToInt()
            rollPxW to (singleTicketH * sampleCards.size).coerceIn(480, 2200)
        } else {
            val ratio = layout.pageHeightMm / layout.pageWidthMm
            safeWidth to (safeWidth * ratio).roundToInt()
        }

        val cellMaxW = if (layout.isThermal) bmpW else (bmpW / layout.columns.coerceAtLeast(1)).coerceAtLeast(180)
        val cellMaxH = if (layout.isThermal) bmpH / 2 else (bmpH / layout.rows.coerceAtLeast(1)).coerceAtLeast(120)
        val assets = PreloadedCardAssets.load(
            template = template,
            maxBgWidthPx = cellMaxW,
            maxBgHeightPx = cellMaxH,
            maxLogoSizePx = 192
        )

        val output = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        try {
            if (layout.isThermal) {
                val ticketH = bmpH.toFloat() / sampleCards.size
                sampleCards.forEachIndexed { idx, card ->
                    val rect = RectF(0f, idx * ticketH, bmpW.toFloat(), (idx + 1) * ticketH)
                    drawThermalTicket(canvas, rect, card, template, typography, assets)
                }
            } else {
                drawA4SheetPage(
                    canvas = canvas,
                    pageRect = RectF(0f, 0f, bmpW.toFloat(), bmpH.toFloat()),
                    pageCards = sampleCards,
                    template = template,
                    layout = layout,
                    pageNumber = 1,
                    totalPages = 1,
                    typography = typography,
                    assets = assets
                )
            }
        } finally {
            assets.recycle()
        }
        return output
    }

    private fun drawCardBackground(
        canvas: Canvas,
        rect: RectF,
        template: CardTemplate,
        bgBitmap: Bitmap?,
        cornerRadius: Float,
        strokeBase: Float,
        isCleanWhite: Boolean
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        if (bgBitmap != null && !bgBitmap.isRecycled && bgBitmap.width > 0 && bgBitmap.height > 0) {
            if (template.backgroundFitFullImage) {
                paint.color = template.backgroundColorHex.toInt()
                paint.style = Paint.Style.FILL
                canvas.drawRect(rect, paint)
                drawBitmapAspectFit(canvas, bgBitmap, rect)
            } else {
                drawBitmapCenterCrop(canvas, bgBitmap, rect, paint)
            }
            if (template.overlayAlpha > 0f) {
                paint.color = Color.BLACK
                paint.alpha = (template.overlayAlpha * 255f).roundToInt().coerceIn(0, 230)
                paint.style = Paint.Style.FILL
                canvas.drawRect(rect, paint)
                paint.alpha = 255
            }
        } else if (isCleanWhite) {
            paint.color = Color.WHITE
            paint.style = Paint.Style.FILL
            canvas.drawRect(rect, paint)

            // Subtle crisp accent strip on top for Clean White 300 DPI ink-saver polish
            paint.color = template.primaryColorHex.toInt()
            paint.alpha = 220
            canvas.drawRect(rect.left, rect.top, rect.right, rect.top + max(2f, strokeBase * 2.2f), paint)
        } else {
            paint.shader = LinearGradient(
                rect.left,
                rect.top,
                rect.right,
                rect.bottom,
                template.backgroundColorHex.toInt(),
                template.gradientEndColorHex.toInt(),
                Shader.TileMode.CLAMP
            )
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, paint)
            paint.shader = null
        }
    }

    private fun drawStyledCodeBox(
        canvas: Canvas,
        cardRect: RectF,
        codeRect: RectF,
        card: GeneratedCard,
        template: CardTemplate,
        typography: CardTypographyCache,
        strokeBase: Float,
        isCleanWhite: Boolean
    ) {
        val primaryColor = template.primaryColorHex.toInt()
        val accentColor = template.accentColorHex.toInt()
        val customBg = template.codeBoxBgColorHex?.toInt()
        val borderColor = template.codeBoxBorderColorHex?.toInt() ?: primaryColor
        val rawCodeColor = template.codeBoxLayout.textColorHex.toInt()
        val spacingEm = template.codeDigitSpacingEm.coerceIn(0f, 0.55f)
        val codeFont = if (template.codeBoxLayout.isBold) typography.codeBold else typography.codeRegular
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = (codeRect.height() * 0.22f).coerceAtLeast(2f)

        // Resolve readable digit color while respecting explicit user choice when custom bg is set
        fun resolveDigitColor(defaultLightFallback: Int = Color.parseColor("#0F172A")): Int {
            if (customBg != null) {
                return rawCodeColor
            }
            return if (isCleanWhite && isLightColor(rawCodeColor)) defaultLightFallback else rawCodeColor
        }

        val tightTextRect = insetRect(codeRect, codeRect.width() * 0.045f, codeRect.height() * 0.06f)

        when (template.codeBoxStyle) {
            CodeBoxStyle.MODERN_BOX -> {
                paint.style = Paint.Style.FILL
                paint.color = customBg ?: if (isCleanWhite) Color.parseColor("#F8FAFC") else Color.parseColor("#0B1120")
                paint.alpha = if (customBg != null) Color.alpha(customBg) else if (isCleanWhite) 255 else 220
                canvas.drawRoundRect(codeRect, radius, radius, paint)

                paint.style = Paint.Style.STROKE
                paint.color = borderColor
                paint.alpha = 240
                paint.strokeWidth = strokeBase * 1.25f
                canvas.drawRoundRect(codeRect, radius, radius, paint)

                drawTextInRect(
                    canvas = canvas,
                    target = tightTextRect,
                    text = card.username,
                    color = resolveDigitColor(),
                    typeface = codeFont,
                    fontScale = template.codeBoxLayout.fontSizeScale,
                    baseHeightFraction = 0.80f,
                    letterSpacingEm = spacingEm
                )
            }

            CodeBoxStyle.PILL_BADGE -> {
                val pillRadius = codeRect.height() / 2f
                paint.style = Paint.Style.FILL
                if (customBg != null) {
                    paint.color = customBg
                    paint.alpha = Color.alpha(customBg)
                } else {
                    paint.shader = LinearGradient(
                        codeRect.left, codeRect.top, codeRect.right, codeRect.bottom,
                        primaryColor, accentColor, Shader.TileMode.CLAMP
                    )
                    paint.alpha = if (isCleanWhite) 42 else 72
                }
                canvas.drawRoundRect(codeRect, pillRadius, pillRadius, paint)
                paint.shader = null

                paint.style = Paint.Style.STROKE
                paint.color = borderColor
                paint.alpha = 255
                paint.strokeWidth = strokeBase * 1.4f
                canvas.drawRoundRect(codeRect, pillRadius, pillRadius, paint)

                drawTextInRect(
                    canvas = canvas,
                    target = insetRect(codeRect, codeRect.width() * 0.07f, codeRect.height() * 0.07f),
                    text = card.username,
                    color = resolveDigitColor(),
                    typeface = codeFont,
                    fontScale = template.codeBoxLayout.fontSizeScale,
                    baseHeightFraction = 0.78f,
                    letterSpacingEm = spacingEm
                )
            }

            CodeBoxStyle.SPLIT_DIGITS -> {
                val chars = card.username.toCharArray()
                val n = chars.size.coerceAtLeast(1)
                val gapFraction = (0.012f + spacingEm * 0.095f).coerceIn(0.01f, 0.07f)
                val gap = (codeRect.width() * gapFraction).coerceIn(1f, codeRect.width() * 0.45f / n)
                val boxW = ((codeRect.width() - gap * (n - 1)) / n).coerceAtLeast(2f)
                val cellRadius = (min(boxW, codeRect.height()) * 0.18f).coerceAtLeast(1.5f)
                val digitColor = resolveDigitColor()
                val cellFill = customBg ?: if (isCleanWhite) Color.parseColor("#F1F5F9") else Color.parseColor("#0F172A")

                for (i in chars.indices) {
                    val left = codeRect.left + i * (boxW + gap)
                    val cell = RectF(left, codeRect.top, left + boxW, codeRect.bottom)
                    paint.style = Paint.Style.FILL
                    paint.color = cellFill
                    paint.alpha = if (customBg != null) Color.alpha(customBg) else 235
                    canvas.drawRoundRect(cell, cellRadius, cellRadius, paint)

                    paint.style = Paint.Style.STROKE
                    paint.color = borderColor
                    paint.alpha = 220
                    paint.strokeWidth = strokeBase * 0.95f
                    canvas.drawRoundRect(cell, cellRadius, cellRadius, paint)

                    drawTextInRect(
                        canvas = canvas,
                        target = insetRect(cell, cell.width() * 0.06f, cell.height() * 0.07f),
                        text = chars[i].toString(),
                        color = digitColor,
                        typeface = codeFont,
                        fontScale = template.codeBoxLayout.fontSizeScale,
                        baseHeightFraction = 0.80f
                    )
                }
            }

            CodeBoxStyle.SCRATCH_FOIL -> {
                paint.style = Paint.Style.FILL
                if (customBg != null) {
                    paint.color = customBg
                    paint.alpha = Color.alpha(customBg)
                } else {
                    paint.shader = LinearGradient(
                        codeRect.left, codeRect.top, codeRect.right, codeRect.bottom,
                        Color.parseColor("#E2E8F0"),
                        Color.parseColor("#CBD5E1"),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(codeRect, radius, radius, paint)
                paint.shader = null

                val hatchSave = canvas.save()
                val hatchClip = Path().apply { addRoundRect(codeRect, radius, radius, Path.Direction.CW) }
                canvas.clipPath(hatchClip)
                val hatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#94A3B8")
                    alpha = 68
                    strokeWidth = strokeBase * 0.7f
                }
                val step = max(4f, codeRect.height() * 0.28f)
                var x = codeRect.left - codeRect.height()
                while (x < codeRect.right + codeRect.height()) {
                    canvas.drawLine(x, codeRect.bottom, x + codeRect.height(), codeRect.top, hatchPaint)
                    x += step
                }
                canvas.restoreToCount(hatchSave)

                paint.style = Paint.Style.STROKE
                paint.color = template.codeBoxBorderColorHex?.toInt() ?: Color.parseColor("#64748B")
                paint.strokeWidth = strokeBase * 1.15f
                canvas.drawRoundRect(codeRect, radius, radius, paint)

                val scratchTextColor = if (customBg != null || !isLightColor(rawCodeColor)) {
                    rawCodeColor
                } else {
                    Color.parseColor("#0F172A")
                }
                drawTextInRect(
                    canvas = canvas,
                    target = tightTextRect,
                    text = card.username,
                    color = scratchTextColor,
                    typeface = codeFont,
                    fontScale = template.codeBoxLayout.fontSizeScale,
                    baseHeightFraction = 0.80f,
                    letterSpacingEm = spacingEm
                )
            }

            CodeBoxStyle.TICKET_DASHED -> {
                paint.style = Paint.Style.FILL
                paint.color = customBg ?: if (isCleanWhite) Color.WHITE else Color.parseColor("#0F172A")
                paint.alpha = if (customBg != null) Color.alpha(customBg) else if (isCleanWhite) 255 else 195
                canvas.drawRoundRect(codeRect, radius * 0.6f, radius * 0.6f, paint)

                paint.style = Paint.Style.STROKE
                paint.color = borderColor
                paint.alpha = 245
                paint.strokeWidth = strokeBase * 1.15f
                paint.pathEffect = DashPathEffect(
                    floatArrayOf(max(3f, strokeBase * 3.5f), max(2f, strokeBase * 2.2f)),
                    0f
                )
                canvas.drawRoundRect(codeRect, radius * 0.6f, radius * 0.6f, paint)
                paint.pathEffect = null

                drawTextInRect(
                    canvas = canvas,
                    target = tightTextRect,
                    text = card.username,
                    color = resolveDigitColor(),
                    typeface = codeFont,
                    fontScale = template.codeBoxLayout.fontSizeScale,
                    baseHeightFraction = 0.80f,
                    letterSpacingEm = spacingEm
                )
            }

            CodeBoxStyle.SOLID_CONTRAST -> {
                val fill = customBg ?: Color.WHITE
                paint.style = Paint.Style.FILL
                paint.color = fill
                paint.alpha = if (customBg != null) Color.alpha(customBg) else 250
                canvas.drawRoundRect(codeRect, radius, radius, paint)

                if (template.codeBoxBorderColorHex != null) {
                    paint.style = Paint.Style.STROKE
                    paint.color = borderColor
                    paint.alpha = 255
                    paint.strokeWidth = strokeBase * 1.25f
                    canvas.drawRoundRect(codeRect, radius, radius, paint)
                }

                val contrastText = if (customBg == null && isLightColor(rawCodeColor)) {
                    Color.parseColor("#0F172A")
                } else {
                    rawCodeColor
                }
                drawTextInRect(
                    canvas = canvas,
                    target = tightTextRect,
                    text = card.username,
                    color = contrastText,
                    typeface = codeFont,
                    fontScale = template.codeBoxLayout.fontSizeScale,
                    baseHeightFraction = 0.82f,
                    letterSpacingEm = spacingEm
                )
            }

            CodeBoxStyle.DOUBLE_FRAME -> {
                paint.style = Paint.Style.FILL
                paint.color = customBg ?: if (isCleanWhite) Color.WHITE else Color.parseColor("#0C0A09")
                paint.alpha = if (customBg != null) Color.alpha(customBg) else 235
                canvas.drawRoundRect(codeRect, radius * 0.8f, radius * 0.8f, paint)

                paint.style = Paint.Style.STROKE
                paint.color = borderColor
                paint.alpha = 255
                paint.strokeWidth = strokeBase * 1.35f
                canvas.drawRoundRect(codeRect, radius * 0.8f, radius * 0.8f, paint)

                val innerInset = max(2.2f, strokeBase * 2.6f)
                val innerRect = insetRect(codeRect, innerInset, innerInset)
                if (innerRect.width() > 6f && innerRect.height() > 6f) {
                    paint.strokeWidth = strokeBase * 0.75f
                    paint.alpha = 185
                    canvas.drawRoundRect(innerRect, (radius * 0.55f).coerceAtLeast(1.5f), (radius * 0.55f).coerceAtLeast(1.5f), paint)
                }

                drawTextInRect(
                    canvas = canvas,
                    target = insetRect(codeRect, codeRect.width() * 0.06f, codeRect.height() * 0.09f),
                    text = card.username,
                    color = resolveDigitColor(),
                    typeface = codeFont,
                    fontScale = template.codeBoxLayout.fontSizeScale,
                    baseHeightFraction = 0.78f,
                    letterSpacingEm = spacingEm
                )
            }

            CodeBoxStyle.SOFT_GLASS -> {
                paint.style = Paint.Style.FILL
                paint.color = customBg ?: if (isCleanWhite) Color.parseColor("#FFFFFF") else Color.parseColor("#0F172A")
                paint.alpha = if (customBg != null) Color.alpha(customBg).coerceAtMost(190) else 135
                canvas.drawRoundRect(codeRect, radius * 1.15f, radius * 1.15f, paint)

                paint.style = Paint.Style.STROKE
                paint.color = template.codeBoxBorderColorHex?.toInt() ?: Color.WHITE
                paint.alpha = 190
                paint.strokeWidth = strokeBase * 1.0f
                canvas.drawRoundRect(codeRect, radius * 1.15f, radius * 1.15f, paint)

                drawTextInRect(
                    canvas = canvas,
                    target = tightTextRect,
                    text = card.username,
                    color = resolveDigitColor(),
                    typeface = codeFont,
                    fontScale = template.codeBoxLayout.fontSizeScale,
                    baseHeightFraction = 0.80f,
                    letterSpacingEm = spacingEm
                )
            }

            CodeBoxStyle.UNDERLINE_MINIMAL -> {
                if (customBg != null) {
                    paint.style = Paint.Style.FILL
                    paint.color = customBg
                    paint.alpha = Color.alpha(customBg)
                    canvas.drawRoundRect(codeRect, radius * 0.5f, radius * 0.5f, paint)
                }

                val barH = max(2f, codeRect.height() * 0.11f)
                paint.style = Paint.Style.FILL
                paint.color = borderColor
                paint.alpha = 255
                canvas.drawRoundRect(
                    RectF(codeRect.left + codeRect.width() * 0.06f, codeRect.bottom - barH, codeRect.right - codeRect.width() * 0.06f, codeRect.bottom),
                    barH / 2f,
                    barH / 2f,
                    paint
                )

                drawTextInRect(
                    canvas = canvas,
                    target = RectF(codeRect.left + codeRect.width() * 0.04f, codeRect.top + codeRect.height() * 0.04f, codeRect.right - codeRect.width() * 0.04f, codeRect.bottom - barH - 1.5f),
                    text = card.username,
                    color = resolveDigitColor(),
                    typeface = codeFont,
                    fontScale = template.codeBoxLayout.fontSizeScale,
                    baseHeightFraction = 0.84f,
                    letterSpacingEm = spacingEm
                )
            }

            CodeBoxStyle.RIBBON_BANNER -> {
                paint.style = Paint.Style.FILL
                paint.color = customBg ?: if (isCleanWhite) Color.parseColor("#F8FAFC") else Color.parseColor("#111827")
                paint.alpha = if (customBg != null) Color.alpha(customBg) else 235
                canvas.drawRoundRect(codeRect, radius * 0.7f, radius * 0.7f, paint)

                val ribbonW = (codeRect.width() * 0.06f).coerceIn(3f, 14f)
                val ribbonSave = canvas.save()
                val clip = Path().apply { addRoundRect(codeRect, radius * 0.7f, radius * 0.7f, Path.Direction.CW) }
                canvas.clipPath(clip)
                paint.color = borderColor
                paint.alpha = 255
                canvas.drawRect(codeRect.left, codeRect.top, codeRect.left + ribbonW, codeRect.bottom, paint)
                canvas.drawRect(codeRect.right - ribbonW, codeRect.top, codeRect.right, codeRect.bottom, paint)
                canvas.restoreToCount(ribbonSave)

                paint.style = Paint.Style.STROKE
                paint.color = borderColor
                paint.alpha = 180
                paint.strokeWidth = strokeBase * 0.9f
                canvas.drawRoundRect(codeRect, radius * 0.7f, radius * 0.7f, paint)

                drawTextInRect(
                    canvas = canvas,
                    target = RectF(codeRect.left + ribbonW + 2f, codeRect.top + codeRect.height() * 0.06f, codeRect.right - ribbonW - 2f, codeRect.bottom - codeRect.height() * 0.06f),
                    text = card.username,
                    color = resolveDigitColor(),
                    typeface = codeFont,
                    fontScale = template.codeBoxLayout.fontSizeScale,
                    baseHeightFraction = 0.80f,
                    letterSpacingEm = spacingEm
                )
            }
        }

        // Auto Separate Password directly below the code box ONLY when distinct from username
        if (shouldShowSeparatePassword(card.username, card.password)) {
            val gapBelow = max(1.5f, cardRect.height() * 0.022f)
            val passHeight = (codeRect.height() * 0.44f).coerceIn(cardRect.height() * 0.10f, cardRect.height() * 0.17f)
            val maxBottom = cardRect.bottom - cardRect.height() * 0.04f
            val passTop = min(codeRect.bottom + gapBelow, maxBottom - passHeight)
            val passBottom = (passTop + passHeight).coerceAtMost(maxBottom)
            if (passBottom - passTop >= 4f) {
                val passRect = RectF(
                    codeRect.left + codeRect.width() * 0.08f,
                    passTop,
                    codeRect.right - codeRect.width() * 0.08f,
                    passBottom
                )
                val passBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (isCleanWhite) Color.parseColor("#E2E8F0") else Color.parseColor("#0F172A")
                    alpha = if (isCleanWhite) 235 else 210
                    style = Paint.Style.FILL
                }
                val passRadius = (passRect.height() * 0.45f).coerceAtLeast(2f)
                canvas.drawRoundRect(passRect, passRadius, passRadius, passBg)

                val passTextColor = if (isCleanWhite) Color.parseColor("#0F172A") else Color.parseColor("#F8FAFC")
                drawTextInRect(
                    canvas = canvas,
                    target = insetRect(passRect, passRect.width() * 0.08f, passRect.height() * 0.10f),
                    text = "كلمة المرور: ${card.password}",
                    color = passTextColor,
                    typeface = typography.codeBold,
                    fontScale = 0.95f,
                    baseHeightFraction = 0.76f
                )
            }
        }
    }

    private fun drawCutLines(
        canvas: Canvas,
        cardRect: RectF,
        style: CardCutLineStyle,
        paint: Paint,
        pxPerMm: Float
    ) {
        when (style) {
            CardCutLineStyle.CONTINUOUS -> canvas.drawRect(cardRect, paint)
            CardCutLineStyle.CORNER_MARKS -> {
                val mark = minOf(3.2f * pxPerMm, cardRect.width() * 0.12f, cardRect.height() * 0.18f)
                val solidPaint = Paint(paint).apply { pathEffect = null }
                // Top-left
                canvas.drawLine(cardRect.left, cardRect.top, cardRect.left + mark, cardRect.top, solidPaint)
                canvas.drawLine(cardRect.left, cardRect.top, cardRect.left, cardRect.top + mark, solidPaint)
                // Top-right
                canvas.drawLine(cardRect.right - mark, cardRect.top, cardRect.right, cardRect.top, solidPaint)
                canvas.drawLine(cardRect.right, cardRect.top, cardRect.right, cardRect.top + mark, solidPaint)
                // Bottom-left
                canvas.drawLine(cardRect.left, cardRect.bottom - mark, cardRect.left, cardRect.bottom, solidPaint)
                canvas.drawLine(cardRect.left, cardRect.bottom, cardRect.left + mark, cardRect.bottom, solidPaint)
                // Bottom-right
                canvas.drawLine(cardRect.right - mark, cardRect.bottom, cardRect.right, cardRect.bottom, solidPaint)
                canvas.drawLine(cardRect.right, cardRect.bottom - mark, cardRect.right, cardRect.bottom, solidPaint)
            }
            CardCutLineStyle.NONE -> Unit
        }
    }

    internal fun resolveElementRect(cardRect: RectF, layout: ElementLayout): RectF {
        val cx = cardRect.left + layout.xRatio.coerceIn(0f, 1f) * cardRect.width()
        val cy = cardRect.top + layout.yRatio.coerceIn(0f, 1f) * cardRect.height()
        val ew = cardRect.width() * layout.widthRatio.coerceIn(0.05f, 1f)
        val eh = cardRect.height() * layout.heightRatio.coerceIn(0.05f, 1f)
        return RectF(cx - ew / 2f, cy - eh / 2f, cx + ew / 2f, cy + eh / 2f)
    }

    private fun drawCenteredFittedText(
        canvas: Canvas,
        rect: RectF,
        layout: ElementLayout,
        text: String,
        typeface: Typeface,
        baseHeightFraction: Float
    ) {
        val target = resolveElementRect(rect, layout)
        drawTextInRect(
            canvas = canvas,
            target = target,
            text = text,
            color = layout.textColorHex.toInt(),
            typeface = typeface,
            fontScale = layout.fontSizeScale,
            baseHeightFraction = baseHeightFraction
        )
    }

    private fun drawTextInRect(
        canvas: Canvas,
        target: RectF,
        text: String,
        color: Int,
        typeface: Typeface,
        fontScale: Float,
        baseHeightFraction: Float,
        letterSpacingEm: Float = 0f
    ) {
        if (text.isBlank() || target.width() <= 1f || target.height() <= 1f) return
        val paint = createTextPaint(typeface).apply {
            this.color = color
            textAlign = Paint.Align.CENTER
            letterSpacing = letterSpacingEm.coerceIn(0f, 0.6f)
            textSize = (target.height() * baseHeightFraction * fontScale.coerceIn(0.45f, 2.4f))
                .coerceAtLeast(4f)
                .coerceAtMost(target.height() * 0.98f)
        }
        fitTextToWidth(paint, text, target.width())
        val baseline = target.centerY() - (paint.ascent() + paint.descent()) / 2f
        canvas.drawText(text, target.centerX(), baseline, paint)
    }

    private fun createTextPaint(typeface: Typeface): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isAntiAlias = true
        isSubpixelText = true
        isLinearText = true
        this.typeface = typeface
    }

    private fun fitTextToWidth(paint: Paint, text: String, maxWidth: Float) {
        val measured = paint.measureText(text)
        if (maxWidth > 0f && measured > maxWidth) {
            paint.textSize *= (maxWidth / measured)
        }
    }

    private fun insetRect(r: RectF, dx: Float, dy: Float): RectF =
        RectF(r.left + dx, r.top + dy, r.right - dx, r.bottom - dy)

    private fun drawBitmapCenterCrop(canvas: Canvas, bitmap: Bitmap, dest: RectF, paint: Paint) {
        val srcW = bitmap.width.toFloat()
        val srcH = bitmap.height.toFloat()
        val dstRatio = dest.width() / dest.height().coerceAtLeast(1f)
        val srcRatio = srcW / srcH.coerceAtLeast(1f)

        val srcRect = if (srcRatio > dstRatio) {
            val cropW = srcH * dstRatio
            val left = ((srcW - cropW) / 2f).roundToInt()
            Rect(left, 0, (left + cropW).roundToInt(), bitmap.height)
        } else {
            val cropH = srcW / dstRatio
            val top = ((srcH - cropH) / 2f).roundToInt()
            Rect(0, top, bitmap.width, (top + cropH).roundToInt())
        }
        canvas.drawBitmap(bitmap, srcRect, dest, paint)
    }

    private fun drawBitmapAspectFit(canvas: Canvas, bitmap: Bitmap, dest: RectF) {
        val scale = min(dest.width() / bitmap.width.toFloat(), dest.height() / bitmap.height.toFloat())
        val drawW = bitmap.width * scale
        val drawH = bitmap.height * scale
        val fitted = RectF(
            dest.centerX() - drawW / 2f,
            dest.centerY() - drawH / 2f,
            dest.centerX() + drawW / 2f,
            dest.centerY() + drawH / 2f
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bitmap, null, fitted, paint)
    }

    private fun isLightColor(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val luminance = (0.299 * r + 0.587 * g + 0.114 * b)
        return luminance > 180.0
    }
}
