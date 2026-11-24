package com.example

import com.example.core.model.CurrencyCode
import com.example.data.local.entity.DocumentEntity
import com.example.data.local.entity.JournalEntryEntity
import com.example.data.local.entity.JournalLineEntity
import com.example.data.local.entity.TreasuryAccountEntity
import com.example.ui.screens.formatDerivedExchangeRateText
import com.example.ui.screens.resolveExchangeTransferMetaMap
import com.example.ui.screens.sanitizeDecimalAmountInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoucherExchangeSectionTest {

    @Test
    fun `formatDerivedExchangeRateText computes exact rates without floating point`() {
        // 100 USD -> 53,500 YER
        val usdToYer = formatDerivedExchangeRateText(
            sourceAmountMinor = 10_000L,
            sourceCurrency = CurrencyCode.USD,
            destAmountMinor = 5_350_000L,
            destCurrency = CurrencyCode.YER
        )
        assertEquals("1 USD = 535.00 YER", usdToYer)

        // 53,500 YER -> 100 USD
        val yerToUsd = formatDerivedExchangeRateText(
            sourceAmountMinor = 5_350_000L,
            sourceCurrency = CurrencyCode.YER,
            destAmountMinor = 10_000L,
            destCurrency = CurrencyCode.USD
        )
        assertEquals("1 USD = 535.00 YER", yerToUsd)

        // Same currency returns null
        assertNull(
            formatDerivedExchangeRateText(
                sourceAmountMinor = 10_000L,
                sourceCurrency = CurrencyCode.USD,
                destAmountMinor = 10_000L,
                destCurrency = CurrencyCode.USD
            )
        )
    }

    @Test
    fun `sanitizeDecimalAmountInput supports Arabic digits and caps at two decimals`() {
        assertEquals("125.50", sanitizeDecimalAmountInput("١٢٥٫٥٠٩"))
        assertEquals("0.75", sanitizeDecimalAmountInput(".759"))
        assertEquals("1000", sanitizeDecimalAmountInput("1,000abc"))
    }

    @Test
    fun `resolveExchangeTransferMetaMap resolves source and destination treasuries from journal lines`() {
        val usdTreasury = TreasuryAccountEntity("TR_USD", "خزينة الدولار", "USD", "1101")
        val yerTreasury = TreasuryAccountEntity("TR_YER", "صندوق الريال", "YER", "1101")
        val yerBranchTreasury = TreasuryAccountEntity("TR_YER_2", "صندوق الفرع", "YER", "1101")

        val fxDoc = DocumentEntity(
            id = "doc_fx_1",
            type = "CURRENCY_EXCHANGE",
            fiscalYear = 2026,
            docNumber = 1L,
            partyId = "WALK_IN",
            dateEpochDay = 20000L,
            currency = "USD",
            exchangeRateMicros = 1869L,
            totalMinor = 10_000L,
            totalBaseMinor = 5_350_000L,
            status = "POSTED",
            notes = "مصارفة 100 دولار"
        )
        val trfDoc = DocumentEntity(
            id = "doc_trf_1",
            type = "TREASURY_TRANSFER",
            fiscalYear = 2026,
            docNumber = 1L,
            partyId = "WALK_IN",
            dateEpochDay = 20000L,
            currency = "YER",
            exchangeRateMicros = 1_000_000L,
            totalMinor = 500_000L,
            totalBaseMinor = 500_000L,
            status = "POSTED",
            notes = "تحويل عهدة"
        )

        val entries = listOf(
            JournalEntryEntity("je_fx_1", "doc_fx_1", 10L, 20000L, "NORMAL", "مصارفة"),
            JournalEntryEntity("je_trf_1", "doc_trf_1", 11L, 20000L, "NORMAL", "تحويل")
        )
        val lines = listOf(
            JournalLineEntity("jl_1", "je_fx_1", 1, "1101", null, "TR_YER", 5_350_000L, "YER", 1_000_000L, 5_350_000L, 0L, "إيداع"),
            JournalLineEntity("jl_2", "je_fx_1", 2, "1101", null, "TR_USD", 10_000L, "USD", 535_000_000L, 0L, 5_350_000L, "سحب"),
            JournalLineEntity("jl_3", "je_trf_1", 1, "1101", null, "TR_YER_2", 500_000L, "YER", 1_000_000L, 500_000L, 0L, "إيداع"),
            JournalLineEntity("jl_4", "je_trf_1", 2, "1101", null, "TR_YER", 500_000L, "YER", 1_000_000L, 0L, 500_000L, "سحب")
        )

        val treasuryMap = listOf(usdTreasury, yerTreasury, yerBranchTreasury).associateBy { it.id }
        val resolved = resolveExchangeTransferMetaMap(
            documents = listOf(fxDoc, trfDoc),
            entries = entries,
            lines = lines,
            treasuryMap = treasuryMap
        )

        val fxMeta = resolved["doc_fx_1"]!!
        assertEquals("خزينة الدولار", fxMeta.sourceTreasuryName)
        assertEquals("صندوق الريال", fxMeta.destTreasuryName)
        assertEquals(10_000L, fxMeta.sourceAmountMinor)
        assertEquals(CurrencyCode.USD, fxMeta.sourceCurrency)
        assertEquals(5_350_000L, fxMeta.destAmountMinor)
        assertEquals(CurrencyCode.YER, fxMeta.destCurrency)
        assertFalse(fxMeta.isSameCurrencyTransfer)
        assertEquals("1 USD = 535.00 YER", fxMeta.derivedRateDisplay)

        val trfMeta = resolved["doc_trf_1"]!!
        assertEquals("صندوق الريال", trfMeta.sourceTreasuryName)
        assertEquals("صندوق الفرع", trfMeta.destTreasuryName)
        assertTrue(trfMeta.isSameCurrencyTransfer)
        assertNull(trfMeta.derivedRateDisplay)
    }
}
