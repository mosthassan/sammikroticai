package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import com.example.data.card.CardBatch
import com.example.data.card.CardTemplate
import com.example.data.card.CodeBoxStyle
import com.example.data.card.GeneratedCard
import com.example.data.card.PasswordPattern
import com.example.data.card.PrintPageFormat
import com.example.util.CardPdfDocumentGenerator
import com.example.util.CardTypographyCache
import com.example.util.CardVisualRenderer
import com.example.util.PreloadedCardAssets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [ShadowPdfDocument::class])
class CardRendererAndChunkedPdfTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun testUnifiedRendererDrawsAllCodeBoxStylesWithAndWithoutSeparatePassword() {
        val typography = CardTypographyCache.load(context)
        val assets = PreloadedCardAssets()

        for (style in CodeBoxStyle.values()) {
            val template = CardTemplate(
                name = "قالب ${style.name}",
                networkName = "شبكة الاختبار",
                priceText = "500 ر.ي",
                quotaText = "2 جيجا",
                validityText = "7 أيام",
                supportPhone = "770000111",
                hotspotLoginUrl = "http://10.0.0.1/login",
                codeBoxStyle = style
            )

            val cards = listOf(
                GeneratedCard(
                    serialNumber = "0001",
                    username = "74208137",
                    password = "74208137",
                    priceText = template.priceText,
                    quotaText = template.quotaText,
                    validityText = template.validityText,
                    networkName = template.networkName,
                    supportPhone = template.supportPhone,
                    loginUrlWithCredentials = "http://10.0.0.1/login?username=74208137&password=74208137",
                    batchId = "b_test"
                ),
                GeneratedCard(
                    serialNumber = "0002",
                    username = "74208138",
                    password = "4921",
                    priceText = template.priceText,
                    quotaText = template.quotaText,
                    validityText = template.validityText,
                    networkName = template.networkName,
                    supportPhone = template.supportPhone,
                    loginUrlWithCredentials = "http://10.0.0.1/login?username=74208138&password=4921",
                    batchId = "b_test"
                )
            )

            cards.forEach { card ->
                val bmp = Bitmap.createBitmap(420, 220, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                CardVisualRenderer.drawCard(
                    canvas = canvas,
                    rect = RectF(0f, 0f, 420f, 220f),
                    card = card,
                    template = template,
                    typography = typography,
                    assets = assets
                )
                assertFalse(bmp.isRecycled)
                bmp.recycle()
            }
        }
    }

    @Test
    fun testFullSheetPreviewRendersA4AndThermalRollsCleanly() {
        val template = CardTemplate(
            networkName = "شبكة المعاينة",
            priceText = "200 ر.ي",
            quotaText = "1 جيجا",
            validityText = "3 أيام",
            supportPhone = "771234567"
        )

        val formatsToVerify = listOf(
            PrintPageFormat.A4_GRID_42,
            PrintPageFormat.A4_GRID_50,
            PrintPageFormat.THERMAL_ROLL_58MM,
            PrintPageFormat.THERMAL_ROLL_80MM
        )

        for (format in formatsToVerify) {
            val preview = CardVisualRenderer.renderFullSheetPreviewBitmap(
                context = context,
                template = template,
                format = format,
                includeSeparatePassword = true,
                targetWidthPx = 640
            )
            assertTrue("Preview width must be > 0 for $format", preview.width > 0)
            assertTrue("Preview height must be > 0 for $format", preview.height > 0)
            preview.recycle()
        }
    }

    @Test
    fun testChunkedPdfGeneratorSplits1000CardBatchIntoSequential20PageParts() {
        val template = CardTemplate(
            name = "دفعة كبيرة",
            networkName = "شبكة السرعة",
            priceText = "500 ر.ي",
            quotaText = "2 جيجا",
            validityText = "7 أيام",
            supportPhone = "771111222",
            hotspotLoginUrl = "http://10.10.0.1/login"
        )
        // 1000 cards @ 24 per A4 page = 42 pages -> 3 sequential PDF parts (20 + 20 + 2)
        val cards = (1..1000).map { idx ->
            val code = String.format("%08d", 80000000 + idx)
            GeneratedCard(
                serialNumber = String.format("%04d", idx),
                username = code,
                password = if (idx % 2 == 0) "99${idx % 100}" else code,
                priceText = template.priceText,
                quotaText = template.quotaText,
                validityText = template.validityText,
                networkName = template.networkName,
                supportPhone = template.supportPhone,
                loginUrlWithCredentials = "${template.hotspotLoginUrl}?username=$code&password=$code",
                batchId = "batch_large"
            )
        }
        val batch = CardBatch(
            batchNumber = 505,
            batchTitle = "دفعة 1000 كرت",
            templateId = template.id,
            templateSnapshot = template,
            profileName = "2G_7D",
            cardCount = cards.size,
            prefix = "80",
            usernameLength = 8,
            passwordPattern = PasswordPattern.NUMBERS_ONLY,
            cards = cards
        )

        val progressLog = mutableListOf<Pair<Int, Int>>()
        val result = CardPdfDocumentGenerator.generateBatchPdfParts(
            context = context,
            batch = batch,
            pageFormat = PrintPageFormat.A4_GRID_24,
            maxPagesPerPart = 20
        ) { done, total ->
            progressLog.add(done to total)
        }

        assertEquals(42, result.totalPages)
        assertEquals(1000, result.totalCards)
        assertTrue(result.isMultiPart)
        assertEquals(3, result.files.size)
        assertEquals(42, progressLog.size)
        assertEquals(42 to 42, progressLog.last())

        result.files.forEachIndexed { idx, file ->
            assertTrue("Part ${idx + 1} file must exist", file.exists())
            assertTrue("Part ${idx + 1} file must be non-empty", file.length() > 0L)
            assertTrue(
                "Part ${idx + 1} filename must include part indicator",
                file.name.contains("_part${idx + 1}_of_3_")
            )
            val header = file.readBytes().take(8).toByteArray().toString(Charsets.UTF_8)
            assertTrue("Part ${idx + 1} must have valid PDF header", header.startsWith("%PDF-"))
            file.delete()
        }
    }

    @Test
    fun testThermal58mmAnd80mmPdfExportSucceeds() {
        val template = CardTemplate(
            networkName = "شبكة حرارية",
            priceText = "100 ر.ي",
            quotaText = "500 ميجا"
        )
        val cards = (1..3).map { idx ->
            GeneratedCard(
                serialNumber = "000$idx",
                username = "6543210$idx",
                password = "12$idx",
                priceText = template.priceText,
                quotaText = template.quotaText,
                validityText = "يوم",
                networkName = template.networkName,
                supportPhone = "770000999",
                loginUrlWithCredentials = "http://hotspot.local/login?username=6543210$idx&password=12$idx",
                batchId = "thermal_b"
            )
        }
        val batch = CardBatch(
            batchNumber = 77,
            batchTitle = "رول حراري",
            templateId = template.id,
            templateSnapshot = template,
            profileName = "500M_1D",
            cardCount = cards.size,
            prefix = "65",
            usernameLength = 8,
            passwordPattern = PasswordPattern.NUMBERS_ONLY,
            cards = cards
        )

        for (format in listOf(PrintPageFormat.THERMAL_ROLL_58MM, PrintPageFormat.THERMAL_ROLL_80MM)) {
            val result = CardPdfDocumentGenerator.generateBatchPdfParts(context, batch, format)
            assertEquals(3, result.totalPages)
            assertEquals(1, result.files.size)
            assertTrue(result.primaryFile.exists() && result.primaryFile.length() > 0L)
            result.primaryFile.delete()
        }
    }
}
