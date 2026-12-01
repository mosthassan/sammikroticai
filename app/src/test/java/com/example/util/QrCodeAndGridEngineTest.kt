package com.example.util

import com.example.data.card.CardCutLineStyle
import com.example.data.card.CardPrintGridSettings
import com.example.data.card.GridSizingMode
import com.example.data.card.PrintPageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeAndGridEngineTest {

    // =========================================================================
    // 1. ISO/IEC 18004 QR Code & Reed-Solomon Verification
    // =========================================================================

    @Test
    fun testReedSolomonSyndromesAreZeroAcrossAllIsoBlockSizes() {
        // GF(256) with primitive polynomial 0x11D:
        // If R(x) = D(x) * x^ecCount mod G(x), then combined polynomial M(x) = D(x)*x^ecCount + R(x)
        // MUST evaluate to 0 at every root alpha^0, alpha^1, ..., alpha^(ecCount - 1).
        val gfExp = IntArray(512)
        val gfLog = IntArray(256)
        var v = 1
        for (i in 0 until 255) {
            gfExp[i] = v
            gfLog[v] = i
            v = v shl 1
            if (v >= 256) v = v xor 0x11D
        }
        for (i in 255 until 512) gfExp[i] = gfExp[i - 255]

        fun gfMul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else gfExp[gfLog[a] + gfLog[b]]

        val ecSizes = listOf(10, 16, 18, 22, 24, 26)
        val sampleData = "http://hotspot.local/login?username=74208137&password=3913"
            .toByteArray(Charsets.UTF_8)

        for (ecCount in ecSizes) {
            val ecc = QrCodeGenerator.computeReedSolomonEcc(sampleData, ecCount)
            assertEquals("ECC length must equal $ecCount", ecCount, ecc.size)
            assertTrue("ECC must not be all zeros", ecc.any { it.toInt() != 0 })

            val codewordPoly = sampleData + ecc
            for (rootIdx in 0 until ecCount) {
                val root = gfExp[rootIdx]
                var eval = 0
                for (b in codewordPoly) {
                    eval = gfMul(eval, root) xor (b.toInt() and 0xFF)
                }
                assertEquals(
                    "Syndrome at alpha^$rootIdx for ecCount=$ecCount must be 0",
                    0,
                    eval
                )
            }
        }
    }

    @Test
    fun testIsoFormatInfoBitsMatchAnnexCForEccM() {
        // Official ISO/IEC 18004 Annex C format info table for ECC Level M (00), masks 0..7
        val expectedAnnexC = intArrayOf(
            0x5412, // Mask 0
            0x5125, // Mask 1
            0x5E7C, // Mask 2
            0x5B4B, // Mask 3
            0x45F9, // Mask 4
            0x40CE, // Mask 5
            0x4F97, // Mask 6
            0x4AA0  // Mask 7
        )
        for (mask in 0..7) {
            assertEquals(
                "Format Info mismatch for ECC M mask $mask",
                expectedAnnexC[mask],
                QrCodeGenerator.computeFormatInfoBits(mask)
            )
        }
    }

    @Test
    fun testIsoVersionInfoBitsMatchAnnexDForVersions7To10() {
        assertEquals(0x07C94, QrCodeGenerator.computeVersionInfoBits(7))
        assertEquals(0x085BC, QrCodeGenerator.computeVersionInfoBits(8))
        assertEquals(0x09A99, QrCodeGenerator.computeVersionInfoBits(9))
        assertEquals(0x0A4D3, QrCodeGenerator.computeVersionInfoBits(10))
    }

    @Test
    fun testQrBitMatrixStructureQuietZoneAndVersions() {
        val shortQr = QrCodeGenerator.encodeToBitMatrix("12345678")
        assertEquals(1, shortQr.version)
        assertEquals(21, shortQr.size)
        assertEquals(4, shortQr.quietZoneModules)
        assertTrue(shortQr.maskPattern in 0..7)

        val typicalUrl = "http://10.0.0.1/login?username=84729163&password=84729163"
        val urlQr = QrCodeGenerator.encodeToBitMatrix(typicalUrl)
        assertEquals(4, urlQr.version)
        assertEquals(33, urlQr.size)
        assertEquals(4, urlQr.quietZoneModules)

        // Long payload triggers Version 7+ (45x45 with multi-alignment + version info)
        val longPayload = "http://hotspot.example.net/login?username=987654321012&password=ABCDEFGH1234&dst=https://portal.example.net/welcome/session/1234567890"
        val longQr = QrCodeGenerator.encodeToBitMatrix(longPayload)
        assertTrue("Long payload must select Version >= 7", longQr.version >= 7)
        assertEquals(17 + 4 * longQr.version, longQr.size)

        // Verify 3 Finder Patterns, Separators, Fixed Dark Module, and Timing Pattern
        for (qr in listOf(shortQr, urlQr, longQr)) {
            val d = qr.size
            // Finder corners
            assertTrue(qr.get(0, 0))
            assertTrue(qr.get(3, 3))
            assertTrue(qr.get(0, d - 1))
            assertTrue(qr.get(d - 1, 0))
            // White separators around top-left finder
            for (i in 0..7) {
                assertFalse("Row 7 separator at col $i must be white", qr.get(7, i))
                assertFalse("Col 7 separator at row $i must be white", qr.get(i, 7))
            }
            // Fixed Dark Module at (dim - 8, 8)
            assertTrue("Fixed dark module must be dark", qr.get(d - 8, 8))
            // Timing pattern on row 6 and col 6
            for (i in 8 until d - 8) {
                assertEquals(i % 2 == 0, qr.get(6, i))
                assertEquals(i % 2 == 0, qr.get(i, 6))
            }
        }
    }

    // =========================================================================
    // 2. Print Presets (9 Formats), Custom Grid / MM, & Non-Sticky Reset
    // =========================================================================

    @Test
    fun testAllNinePrintPresetsResolveAccurately() {
        assertEquals(9, PrintPageFormat.values().size)
        val defaults = CardPrintGridSettings()

        val expectedA4Counts = mapOf(
            PrintPageFormat.A4_GRID_42 to Triple(3, 14, 42),
            PrintPageFormat.A4_GRID_24 to Triple(3, 8, 24),
            PrintPageFormat.A4_GRID_30 to Triple(3, 10, 30),
            PrintPageFormat.A4_GRID_40 to Triple(4, 10, 40),
            PrintPageFormat.A4_GRID_50 to Triple(5, 10, 50),
            PrintPageFormat.A4_GRID_18 to Triple(3, 6, 18),
            PrintPageFormat.A4_GRID_10 to Triple(2, 5, 10)
        )

        expectedA4Counts.forEach { (format, triple) ->
            val resolved = PrintGridCalculator.resolve(format, defaults)
            assertFalse(resolved.isThermal)
            assertEquals(triple.first, resolved.columns)
            assertEquals(triple.second, resolved.rows)
            assertEquals(triple.third, resolved.cardsPerPage)
            assertNull(resolved.overflowWarningAr)
        }

        val thermal58 = PrintGridCalculator.resolve(PrintPageFormat.THERMAL_ROLL_58MM, defaults)
        assertTrue(thermal58.isThermal)
        assertEquals(58f, thermal58.pageWidthMm, 0.01f)
        assertEquals(1, thermal58.cardsPerPage)

        val thermal80 = PrintGridCalculator.resolve(PrintPageFormat.THERMAL_ROLL_80MM, defaults)
        assertTrue(thermal80.isThermal)
        assertEquals(80f, thermal80.pageWidthMm, 0.01f)
        assertEquals(1, thermal80.cardsPerPage)
    }

    @Test
    fun testPresetSelectionClearsStickyIsCustomAndSpacingDoesNotHijackPreset() {
        // Simulate legacy sticky isCustom = true state
        val stuckCustom = CardPrintGridSettings(
            isCustom = true,
            sizingMode = GridSizingMode.CUSTOM_GRID,
            columns = 2,
            rows = 4
        )
        // Applying preset 42 must reset custom flag completely
        val afterPreset = PrintGridCalculator.applyPreset(stuckCustom, PrintPageFormat.A4_GRID_42)
        assertFalse(afterPreset.isCustom)
        assertEquals(GridSizingMode.PRESET, afterPreset.sizingMode)

        val resolved42 = PrintGridCalculator.resolve(PrintPageFormat.A4_GRID_42, afterPreset)
        assertEquals(42, resolved42.cardsPerPage)
        assertEquals(3, resolved42.columns)
        assertEquals(14, resolved42.rows)

        // Updating cut lines or gaps must NOT hijack PRESET mode back into isCustom = true!
        val afterCutLineChange = PrintGridCalculator.updateSpacingOrCutLines(
            current = afterPreset,
            horizontalGapMm = 3f,
            cutLineStyle = CardCutLineStyle.CORNER_MARKS
        )
        assertFalse(afterCutLineChange.isCustom)
        assertEquals(GridSizingMode.PRESET, afterCutLineChange.sizingMode)
        assertEquals(CardCutLineStyle.CORNER_MARKS, afterCutLineChange.cutLineStyle)

        // Switching to another preset (50 cards) works immediately
        val resolved50 = PrintGridCalculator.resolve(PrintPageFormat.A4_GRID_50, afterCutLineChange)
        assertEquals(50, resolved50.cardsPerPage)
        assertEquals(5, resolved50.columns)
        assertEquals(10, resolved50.rows)
    }

    @Test
    fun testCustomMmModeAutoFitsCardsAndWarnsOnOverflow() {
        val base = CardPrintGridSettings(
            horizontalMarginMm = 5f,
            verticalMarginMm = 5f,
            horizontalGapMm = 2f,
            verticalGapMm = 2f
        )
        val custom63x33 = PrintGridCalculator.applyCustomMm(base, cardWidthMm = 63f, cardHeightMm = 33f)
        val resolved = PrintGridCalculator.resolve(PrintPageFormat.A4_GRID_24, custom63x33)
        assertEquals(GridSizingMode.CUSTOM_MM, resolved.sizingMode)
        assertEquals(3, resolved.columns)
        assertEquals(8, resolved.rows)
        assertEquals(24, resolved.cardsPerPage)
        assertEquals(63f, resolved.cardWidthMm, 0.01f)
        assertEquals(33f, resolved.cardHeightMm, 0.01f)
        assertNull(resolved.overflowWarningAr)

        // Oversized mm dimensions should produce a clear Arabic overflow warning
        val oversized = PrintGridCalculator.applyCustomMm(
            base.copy(horizontalMarginMm = 30f),
            cardWidthMm = 180f,
            cardHeightMm = 50f
        )
        val resolvedOverflow = PrintGridCalculator.resolve(PrintPageFormat.A4_GRID_24, oversized)
        assertNotNull("Expected Arabic overflow warning when width exceeds printable area", resolvedOverflow.overflowWarningAr)
    }

    // =========================================================================
    // 3. Automatic 20-Page PDF Chunk Planning & Separate Password Policy
    // =========================================================================

    @Test
    fun testPdfChunkPlanSplitsLargeBatchesAt20PagesMax() {
        // 840 cards @ 42/page = exactly 20 pages -> single PDF file
        val exact20 = PrintGridCalculator.calculatePdfChunkPlan(totalCards = 840, cardsPerPage = 42)
        assertEquals(20, exact20.totalPages)
        assertEquals(1, exact20.chunks.size)
        assertFalse(exact20.isMultiPart)
        assertEquals(0, exact20.chunks[0].startCardIndex)
        assertEquals(840, exact20.chunks[0].endCardIndexExclusive)

        // 841 cards @ 42/page = 21 pages -> 2 parts (20 + 1)
        val twentyOne = PrintGridCalculator.calculatePdfChunkPlan(totalCards = 841, cardsPerPage = 42)
        assertEquals(21, twentyOne.totalPages)
        assertEquals(2, twentyOne.chunks.size)
        assertTrue(twentyOne.isMultiPart)
        assertEquals(20, twentyOne.chunks[0].pageCount)
        assertEquals(1, twentyOne.chunks[1].pageCount)

        // 10,000 cards @ 42/page = 239 pages -> 12 parts, every part <= 20 pages, 100% card coverage
        val tenThousand = PrintGridCalculator.calculatePdfChunkPlan(totalCards = 10_000, cardsPerPage = 42)
        assertEquals(239, tenThousand.totalPages)
        assertEquals(12, tenThousand.chunks.size)
        assertTrue(tenThousand.chunks.all { it.pageCount in 1..20 })
        assertEquals(239, tenThousand.chunks.sumOf { it.pageCount })

        var expectedStart = 0
        tenThousand.chunks.forEachIndexed { idx, chunk ->
            assertEquals(idx + 1, chunk.partNumber)
            assertEquals(12, chunk.totalParts)
            assertEquals(expectedStart, chunk.startCardIndex)
            assertTrue(chunk.endCardIndexExclusive > chunk.startCardIndex)
            expectedStart = chunk.endCardIndexExclusive
        }
        assertEquals(10_000, expectedStart)
    }

    @Test
    fun testSeparatePasswordVisibilityPolicy() {
        assertFalse(CardVisualRenderer.shouldShowSeparatePassword("84729163", "84729163"))
        assertFalse(CardVisualRenderer.shouldShowSeparatePassword("84729163", ""))
        assertFalse(CardVisualRenderer.shouldShowSeparatePassword("84729163", "   "))
        assertTrue(CardVisualRenderer.shouldShowSeparatePassword("84729163", "4921"))
    }
}
