package com.example.domain.card

import com.example.data.card.CardBatch
import com.example.data.card.CardBatchExportDestination
import com.example.data.card.CardCharacterSet
import com.example.data.card.CardTemplate
import com.example.data.card.GeneratedCard
import com.example.data.card.PasswordPattern
import com.example.util.ExternalWalletExportFormat
import com.example.util.ExternalWalletFileExporter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptographicCardCodeEngineTest {

    @Test
    fun isStrongCode_rejectsSequentialRunsRepeatsPatternsAndLeadingZero() {
        // Leading zero on numeric code
        assertFalse(CryptographicCardCodeEngine.isStrongCode("07492815", CardCharacterSet.NUMBERS_ONLY))

        // Ascending & descending sequential runs >= 4
        assertFalse(CryptographicCardCodeEngine.isStrongCode("12349821", CardCharacterSet.NUMBERS_ONLY))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("78945671", CardCharacterSet.NUMBERS_ONLY))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("98761529", CardCharacterSet.NUMBERS_ONLY))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("72543281", CardCharacterSet.NUMBERS_ONLY))

        // Character repeated > 2 times consecutively
        assertFalse(CryptographicCardCodeEngine.isStrongCode("84555291", CardCharacterSet.NUMBERS_ONLY))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("91000084", CardCharacterSet.NUMBERS_ONLY))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("A7KKK8M2", CardCharacterSet.UPPERCASE_ALPHANUMERIC))

        // Simple repeating block patterns
        assertFalse(CryptographicCardCodeEngine.isStrongCode("12121212", CardCharacterSet.NUMBERS_ONLY))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("121212", CardCharacterSet.NUMBERS_ONLY))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("123123", CardCharacterSet.NUMBERS_ONLY))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("91212128", CardCharacterSet.NUMBERS_ONLY))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("94824827", CardCharacterSet.NUMBERS_ONLY))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("ABABAB", CardCharacterSet.UPPERCASE_ALPHANUMERIC))

        // Visually ambiguous characters in Alphanumeric mode (0, O, 1, I, L)
        assertFalse(CryptographicCardCodeEngine.isStrongCode("A8K0M4P7", CardCharacterSet.UPPERCASE_ALPHANUMERIC))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("A8KOM4P7", CardCharacterSet.UPPERCASE_ALPHANUMERIC))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("A8K1M4P7", CardCharacterSet.UPPERCASE_ALPHANUMERIC))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("A8KIM4P7", CardCharacterSet.UPPERCASE_ALPHANUMERIC))
        assertFalse(CryptographicCardCodeEngine.isStrongCode("A8KLM4P7", CardCharacterSet.UPPERCASE_ALPHANUMERIC))

        // Valid strong codes pass
        assertTrue(CryptographicCardCodeEngine.isStrongCode("84927163", CardCharacterSet.NUMBERS_ONLY))
        assertTrue(CryptographicCardCodeEngine.isStrongCode("73951842", CardCharacterSet.NUMBERS_ONLY))
        assertTrue(CryptographicCardCodeEngine.isStrongCode("A8K4M9P2", CardCharacterSet.UPPERCASE_ALPHANUMERIC))
    }

    @Test
    fun generateUniqueCode_numeric8Digits_producesStrongUniqueCodesWithNoLeadingZero() {
        val generated = mutableSetOf<String>()
        val batchSize = 500

        repeat(batchSize) {
            val code = CryptographicCardCodeEngine.generateUniqueCode(
                prefix = "",
                totalLength = CryptographicCardCodeEngine.DEFAULT_NUMERIC_LENGTH,
                characterSet = CardCharacterSet.NUMBERS_ONLY,
                existingCodes = generated
            )
            assertEquals(8, code.length)
            assertFalse("Leading zero must never appear: $code", code.startsWith('0'))
            assertTrue("Must be numeric only: $code", code.all { it.isDigit() })
            assertTrue("Must satisfy anti-pattern strength filter: $code", CryptographicCardCodeEngine.isStrongCode(code, CardCharacterSet.NUMBERS_ONLY))
            assertTrue("Duplicate code generated: $code", generated.add(code))
        }

        assertEquals(batchSize, generated.size)
    }

    @Test
    fun generateUniqueCode_alphanumeric_excludesAllAmbiguousCharacters() {
        val forbidden = setOf('0', 'O', '1', 'I', 'L')
        val generated = mutableSetOf<String>()

        repeat(400) {
            val code = CryptographicCardCodeEngine.generateUniqueCode(
                prefix = "",
                totalLength = 8,
                characterSet = CardCharacterSet.UPPERCASE_ALPHANUMERIC,
                existingCodes = generated
            )
            assertEquals(8, code.length)
            assertTrue(
                "Ambiguous char found in $code",
                code.none { it in forbidden }
            )
            assertTrue(CryptographicCardCodeEngine.isStrongCode(code, CardCharacterSet.UPPERCASE_ALPHANUMERIC))
            assertTrue(generated.add(code))
        }
    }

    @Test
    fun generateUniqueCode_respectsHistoricalCrossBatchExistingCodes() {
        val historicalCodes = mutableSetOf("84927163", "73951842", "51829463", "62948175")
        val newlyGenerated = mutableSetOf<String>()

        repeat(200) {
            val allExisting = historicalCodes + newlyGenerated
            val code = CryptographicCardCodeEngine.generateUniqueCode(
                prefix = "",
                totalLength = 8,
                characterSet = CardCharacterSet.NUMBERS_ONLY,
                existingCodes = allExisting
            )
            assertFalse("Must never collide with historical batch codes", code in historicalCodes)
            assertTrue(newlyGenerated.add(code))
        }
    }

    @Test
    fun cardSubmissionGuard_preventsDoubleSubmitWhileInFlightAndWithinDebounceWindow() {
        var now = 10_000L
        val guard = CardSubmissionGuard(debounceMs = 800L, clock = { now })

        // First submit succeeds
        assertTrue(guard.tryAcquire())
        assertTrue(guard.isInFlight())

        // Immediate second tap while in-flight is rejected
        assertFalse(guard.tryAcquire())

        // Even after 2000ms, still rejected while first operation hasn't released
        now += 2_000L
        assertFalse(guard.tryAcquire())

        // Release first operation; tap 100ms later (still within 800ms of last submit if fast)
        now = 10_200L
        guard.release()
        assertFalse(guard.isInFlight())
        assertFalse("Rapid tap within 800ms debounce window must be rejected", guard.tryAcquire())

        // After debounce window elapses, next submit succeeds
        now = 10_850L
        assertTrue(guard.tryAcquire())
        guard.release()

        // Explicit startNewBatch resets debounce immediately
        guard.resetForNewBatch()
        assertTrue(guard.tryAcquire())
    }

    @Test
    fun externalWalletFileExporter_buildsUtf8BomCsvWithStandardColumnsAndTxtLines() {
        val sampleBatch = CardBatch(
            id = "a1b2c3d4-e5f6-7890-1234-567890abcdef",
            batchNumber = 14L,
            batchTitle = "باقة 500 ريال - 14",
            templateId = "tpl_1",
            templateSnapshot = CardTemplate(priceText = "500 ر.ي", targetPackageName = "باقة 500 ريال"),
            profileName = "2700M_35H",
            cardCount = 2,
            prefix = "",
            usernameLength = 8,
            passwordPattern = PasswordPattern.NUMBERS_ONLY,
            cards = listOf(
                GeneratedCard(
                    serialNumber = "000001",
                    username = "84927163",
                    password = "592841",
                    priceText = "500 ر.ي",
                    quotaText = "2700 ميجا",
                    validityText = "35 ساعة",
                    networkName = "شبكة سام",
                    supportPhone = "770000000",
                    loginUrlWithCredentials = "http://10.50.7.1/login?username=84927163&password=592841",
                    batchId = "a1b2c3d4-e5f6-7890-1234-567890abcdef"
                ),
                GeneratedCard(
                    serialNumber = "000002",
                    username = "73951842",
                    password = "618394",
                    priceText = "500,00 ر.ي",
                    quotaText = "2700 ميجا",
                    validityText = "35 ساعة",
                    networkName = "شبكة سام",
                    supportPhone = "770000000",
                    loginUrlWithCredentials = "http://10.50.7.1/login?username=73951842&password=618394",
                    batchId = "a1b2c3d4-e5f6-7890-1234-567890abcdef"
                )
            ),
            createdAt = 1_735_689_600_000L,
            exportDestination = CardBatchExportDestination.EXTERNAL_WALLET
        )

        val csvBytes = ExternalWalletFileExporter.buildCsvBytes(sampleBatch)
        // Verify exact UTF-8 BOM prefix (EF BB BF)
        assertArrayEquals(
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()),
            csvBytes.copyOfRange(0, 3)
        )

        val csvText = String(csvBytes.copyOfRange(3, csvBytes.size), Charsets.UTF_8)
        val csvLines = csvText.trim().split("\r\n")
        assertEquals(3, csvLines.size)
        assertEquals("Voucher_Code,Password,Profile,Price,Batch_ID,Created_At", csvLines[0])
        assertTrue(csvLines[1].startsWith("84927163,592841,2700M_35H,500 ر.ي,B14-A1B2C3D4,"))
        // Comma inside price is properly RFC-4180 quoted
        assertTrue(csvLines[2].contains("\"500,00 ر.ي\""))

        val txtBytes = ExternalWalletFileExporter.buildTxtBytes(sampleBatch)
        val txtText = String(txtBytes, Charsets.UTF_8)
        assertEquals("84927163\r\n73951842", txtText)

        assertEquals(
            "SamMikrotik_Batch_14_2700M_35H.csv",
            ExternalWalletFileExporter.suggestedFileName(sampleBatch, ExternalWalletExportFormat.CSV)
        )
        assertEquals(
            "SamMikrotik_Batch_14_2700M_35H.txt",
            ExternalWalletFileExporter.suggestedFileName(sampleBatch, ExternalWalletExportFormat.TXT)
        )
    }
}
