package com.example.domain.report

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ShadowPdfDocument
import com.example.core.ledger.AccountConstants
import com.example.core.model.CurrencyCode
import com.example.core.model.EquityShareMode
import com.example.core.model.ExchangeRate
import com.example.data.ledger.LedgerInvariants
import com.example.data.ledger.LedgerWriter
import com.example.data.ledger.PaymentSource
import com.example.data.ledger.PaymentVoucherType
import com.example.data.ledger.SalesItemSpec
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PartyEntity
import com.example.domain.usecase.PartnerEquityUseCase
import com.example.domain.usecase.PartnerWeight
import com.example.util.ReportsCsvGenerator
import com.example.util.ReportsPdfGenerator
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.FileInputStream
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [ShadowPdfDocument::class])
class PartnerDrawingsAndMonthlyDistributionTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var ledgerWriter: LedgerWriter
    private lateinit var invariants: LedgerInvariants
    private lateinit var partnerEquityUseCase: PartnerEquityUseCase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.createInMemory(context)
        AppDatabase.installTriggers(db.openHelper.writableDatabase)
        AppDatabase.seedDefaultData(db.openHelper.writableDatabase)
        ledgerWriter = LedgerWriter(db, enableInvariantValidation = true)
        invariants = LedgerInvariants(db)
        partnerEquityUseCase = PartnerEquityUseCase(db, ledgerWriter)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun partnerDrawingsDoNotTouchCapitalAndOverdrawnShowsRedDebitStatus() = runBlocking {
        val fiscalYear = 2026
        val rate = ExchangeRate.parity(CurrencyCode.YER)
        partnerEquityUseCase.setEquityShareMode(EquityShareMode.FIXED_AGREED)

        val p1 = PartyEntity(
            id = "P1",
            name = "الشريك الأول",
            isPartner = true,
            equityPercentageBasisPoints = 5000 // 50%
        )
        val p2 = PartyEntity(
            id = "P2",
            name = "الشريك الثاني",
            isPartner = true,
            equityPercentageBasisPoints = 5000 // 50%
        )
        val customer = PartyEntity(id = "C1", name = "عميل مبيعات", isCustomer = true)
        db.partyDao().insertParty(p1)
        db.partyDao().insertParty(p2)
        db.partyDao().insertParty(customer)

        val jan1 = LocalDate.of(2026, 1, 1).toEpochDay()
        val jan10 = LocalDate.of(2026, 1, 10).toEpochDay()
        val jan15 = LocalDate.of(2026, 1, 15).toEpochDay()

        // 1. Capital contributions: 1,000,000 YER each (100,000,000 minor)
        ledgerWriter.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = p1.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan1,
            amountOrigMinor = 100_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            notes = "رأس مال الشريك الأول"
        )
        ledgerWriter.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = p2.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan1,
            amountOrigMinor = 100_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            notes = "رأس مال الشريك الثاني"
        )

        // 2. Business earns 200,000 YER profit (20,000,000 minor) -> 10,000,000 minor per partner
        ledgerWriter.postSalesInvoice(
            partyId = customer.id,
            fiscalYear = fiscalYear,
            dateEpochDay = jan10,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            cardItems = emptyList(),
            serviceItems = listOf(SalesItemSpec("مبيعات شهرية", 1, 20_000_000L))
        )

        // 3. Partner 1 withdraws 150,000 YER (15,000,000 minor) via PARTNER_DRAWINGS (> 100,000 profit share!)
        val drawingDoc = ledgerWriter.postPaymentVoucher(
            recipientPartyId = p1.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan15,
            amountOrigMinor = 15_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            paymentType = PaymentVoucherType.PARTNER_DRAWINGS,
            notes = "مسحوبات جارية للشريك الأول"
        )

        // Verify posting lines strictly debit 3201 (PARTNER_CURRENT) and NEVER touch 3101 (CAPITAL)
        val drawingEntries = db.journalDao().getEntriesForDocument(drawingDoc.id)
        val drawingLines = db.journalDao().getLinesForEntry(drawingEntries.first().id)
        assertTrue(drawingLines.any { it.accountCode == AccountConstants.PARTNER_CURRENT && it.baseDebitMinor == 15_000_000L })
        assertTrue(drawingLines.none { it.accountCode == AccountConstants.CAPITAL })

        // Verify 3101 capital remains completely fixed
        assertEquals(100_000_000L, db.journalDao().getPartnerCapitalBalanceSync(p1.id))

        // Verify PartnerEquityUseCase 4 pillars
        val summary = partnerEquityUseCase.getEquitySummary()
        val p1Item = summary.partners.first { it.partnerId == p1.id }
        val p2Item = summary.partners.first { it.partnerId == p2.id }

        assertEquals(100_000_000L, p1Item.historicalCapitalMinor)
        assertEquals(10_000_000L, p1Item.profitShareMinor)
        assertEquals(15_000_000L, p1Item.totalDrawingsMinor)
        assertEquals(-5_000_000L, p1Item.availableProfitForWithdrawalMinor)
        assertTrue(p1Item.isOverdrawnOnProfit)
        assertEquals(5_000_000L, p1Item.overdrawnAmountMinor)

        assertEquals(100_000_000L, p2Item.historicalCapitalMinor)
        assertEquals(10_000_000L, p2Item.profitShareMinor)
        assertEquals(0L, p2Item.totalDrawingsMinor)
        assertEquals(10_000_000L, p2Item.availableProfitForWithdrawalMinor)
        assertFalse(p2Item.isOverdrawnOnProfit)

        // Verify PartnerStatementReport 4 pillars
        val jan31 = LocalDate.of(2026, 1, 31).toEpochDay()
        val statement = generatePartnerStatementReport(db, p1.id, jan1, jan31)
        assertEquals(100_000_000L, statement.capitalClosingBalanceMinor)
        assertEquals(10_000_000L, statement.totalProfitShareMinor)
        assertEquals(15_000_000L, statement.totalCurrentDrawingsMinor)
        assertEquals(-5_000_000L, statement.availableProfitForWithdrawalMinor)
        assertTrue(statement.isOverdrawnOnProfit)
        assertTrue(statement.reconciliation.reconciled)

        // Verify StatementOfChangesInEquityReport 4 pillars & reconciliation
        val equityReport = generateStatementOfChangesInEquityReport(db, jan1, jan31)
        assertTrue(equityReport.reconciliation.reconciled)
        val p1Row = equityReport.partnerSummaries.first { it.partnerPartyId == p1.id }
        assertEquals(100_000_000L, p1Row.capitalClosingMinor)
        assertEquals(0L, p1Row.capitalReductionsMinor)
        assertEquals(15_000_000L, p1Row.withdrawalsMinor)
        assertEquals(10_000_000L, p1Row.totalProfitShareMinor)
        assertEquals(-5_000_000L, p1Row.availableProfitForWithdrawalMinor)
        assertTrue(p1Row.isOverdrawnOnProfit)

        assertTrue(invariants.verifyAll().isValid)
    }

    @Test
    fun voidedDrawingsNetToZeroAndPaidOnBehalfIsNotCountedAsDrawings() = runBlocking {
        val fiscalYear = 2026
        val rate = ExchangeRate.parity(CurrencyCode.YER)

        val partner = PartyEntity(id = "P_VOID", name = "الشريك المراجع", isPartner = true, equityPercentageBasisPoints = 10000)
        val vendor = PartyEntity(id = "V_1", name = "مورد صيانة", isVendor = true)
        db.partyDao().insertParty(partner)
        db.partyDao().insertParty(vendor)

        val jan1 = LocalDate.of(2026, 1, 1).toEpochDay()
        val jan5 = LocalDate.of(2026, 1, 5).toEpochDay()
        val jan6 = LocalDate.of(2026, 1, 6).toEpochDay()

        ledgerWriter.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = partner.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan1,
            amountOrigMinor = 50_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate
        )

        // Post drawing and immediately void it
        val drawingDoc = ledgerWriter.postPaymentVoucher(
            recipientPartyId = partner.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan5,
            amountOrigMinor = 5_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            paymentType = PaymentVoucherType.PARTNER_DRAWINGS,
            notes = "سحب بالخطأ"
        )
        assertTrue(ledgerWriter.voidDocument(drawingDoc.id, jan6, "عكس سحب بالخطأ"))

        // Post partner paid-on-behalf (credits 3201, NOT a drawing!)
        ledgerWriter.postPaymentVoucher(
            recipientPartyId = vendor.id,
            amountOrigMinor = 3_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            fiscalYear = fiscalYear,
            dateEpochDay = jan6,
            paymentType = PaymentVoucherType.OPERATING_EXPENSE,
            paymentSource = PaymentSource.PARTNER_PERSONAL,
            payingPartnerPartyId = partner.id,
            notes = "صيانة مدفوعة شخصياً من الشريك"
        )

        val summary = partnerEquityUseCase.getEquitySummary()
        val item = summary.partners.first { it.partnerId == partner.id }
        assertEquals(50_000_000L, item.historicalCapitalMinor)
        assertEquals(0L, item.totalDrawingsMinor)
        assertEquals(3_000_000L, item.currentAccountBalanceMinor)
        assertTrue(invariants.verifyAll().isValid)
    }

    @Test
    fun monthlyReportShowsSalesExpensesReceivablesProfitAndLossDistributionCleanly() = runBlocking {
        val fiscalYear = 2026
        val rate = ExchangeRate.parity(CurrencyCode.YER)
        partnerEquityUseCase.setEquityShareMode(EquityShareMode.FIXED_AGREED)

        val p1 = PartyEntity(id = "MP1", name = "الشريك أ", isPartner = true, equityPercentageBasisPoints = 6000) // 60%
        val p2 = PartyEntity(id = "MP2", name = "الشريك ب", isPartner = true, equityPercentageBasisPoints = 4000) // 40%
        val customer = PartyEntity(id = "MC1", name = "نقطة بيع المركز", isCustomer = true)
        val vendor = PartyEntity(id = "MV1", name = "مزود ألياف ستارلينك", isVendor = true)
        db.partyDao().insertParty(p1)
        db.partyDao().insertParty(p2)
        db.partyDao().insertParty(customer)
        db.partyDao().insertParty(vendor)

        val jan1 = LocalDate.of(2026, 1, 1).toEpochDay()
        val jan10 = LocalDate.of(2026, 1, 10).toEpochDay()
        val jan15 = LocalDate.of(2026, 1, 15).toEpochDay()
        val jan20 = LocalDate.of(2026, 1, 20).toEpochDay()
        val feb10 = LocalDate.of(2026, 2, 10).toEpochDay()
        val feb15 = LocalDate.of(2026, 2, 15).toEpochDay()
        val feb20 = LocalDate.of(2026, 2, 20).toEpochDay()

        // Seed cash via capital so treasury never goes negative
        ledgerWriter.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = p1.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan1,
            amountOrigMinor = 120_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate
        )
        ledgerWriter.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = p2.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan1,
            amountOrigMinor = 80_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate
        )

        // === MONTH 1 (PROFIT MONTH) ===
        // Credit sales: 500,000 YER (50,000,000 minor) -> DR 1201
        ledgerWriter.postSalesInvoice(
            partyId = customer.id,
            fiscalYear = fiscalYear,
            dateEpochDay = jan10,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            cardItems = emptyList(),
            serviceItems = listOf(SalesItemSpec("باقات إنترنت يناير", 1, 50_000_000L))
        )
        // Customer partial receipt: 200,000 YER (20,000,000 minor) -> CR 1201 (net AR = 30,000,000)
        ledgerWriter.postCustomerReceipt(
            partyId = customer.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan15,
            amountOrigMinor = 20_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            notes = "تحصيل جزئي يناير"
        )
        // Expenses: Direct ISP 100,000 + Operating 50,000 = 150,000 YER (15,000,000 minor)
        ledgerWriter.postPaymentVoucher(
            recipientPartyId = vendor.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan15,
            amountOrigMinor = 10_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            paymentType = PaymentVoucherType.DIRECT_ISP_SERVICE,
            notes = "خط ألياف يناير"
        )
        ledgerWriter.postPaymentVoucher(
            recipientPartyId = vendor.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan15,
            amountOrigMinor = 5_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            paymentType = PaymentVoucherType.OPERATING_EXPENSE,
            notes = "مصروف تشغيل يناير"
        )
        // Jan partner drawings: P1 draws 100,000 (10M minor), P2 draws 200,000 (20M minor -> overdrawn!)
        ledgerWriter.postPaymentVoucher(
            recipientPartyId = p1.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan20,
            amountOrigMinor = 10_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            paymentType = PaymentVoucherType.PARTNER_DRAWINGS,
            notes = "سحب الشريك أ يناير"
        )
        ledgerWriter.postPaymentVoucher(
            recipientPartyId = p2.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = jan20,
            amountOrigMinor = 20_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            paymentType = PaymentVoucherType.PARTNER_DRAWINGS,
            notes = "سحب الشريك ب يناير"
        )

        // === MONTH 2 (NET LOSS MONTH) ===
        // Sales 100,000 YER (10M minor) vs Direct ISP 400,000 YER (40M minor) -> Net Loss = -300,000 YER (-30M minor)
        ledgerWriter.postSalesInvoice(
            partyId = customer.id,
            fiscalYear = fiscalYear,
            dateEpochDay = feb10,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            cardItems = emptyList(),
            serviceItems = listOf(SalesItemSpec("مبيعات فبراير", 1, 10_000_000L))
        )
        ledgerWriter.postPaymentVoucher(
            recipientPartyId = vendor.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = feb15,
            amountOrigMinor = 40_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            paymentType = PaymentVoucherType.DIRECT_ISP_SERVICE,
            notes = "تجديد سعات ضخم فبراير"
        )
        // P1 draws 25,000 YER (2.5M minor) during loss month; P2 draws 0
        ledgerWriter.postPaymentVoucher(
            recipientPartyId = p1.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = feb20,
            amountOrigMinor = 2_500_000L,
            currency = CurrencyCode.YER,
            exchangeRate = rate,
            paymentType = PaymentVoucherType.PARTNER_DRAWINGS,
            notes = "سحب شخصي فبراير"
        )

        val report = generateMonthlyProfitReport(db, fiscalYear, partners = listOf(p1, p2))
        assertTrue(report.reconciliation.reconciled)

        // --- Verify Month 1 (Profit Month) ---
        val m1 = report.months[0]
        assertEquals(50_000_000L, m1.netRevenueMinor)
        assertEquals(15_000_000L, m1.totalExpensesMinor)
        assertEquals(50_000_000L, m1.monthlyCreditSalesMinor)
        assertEquals(20_000_000L, m1.monthlyReceivablesCollectedMinor)
        assertEquals(30_000_000L, m1.monthlyReceivablesNetMinor)
        assertEquals(30_000_000L, m1.cumulativeReceivablesMinor)
        assertEquals(35_000_000L, m1.netProfitMinor)

        assertEquals(2, m1.partnerDistributions.size)
        val m1p1 = m1.partnerDistributions.first { it.partnerPartyId == p1.id }
        val m1p2 = m1.partnerDistributions.first { it.partnerPartyId == p2.id }

        assertEquals(21_000_000L, m1p1.monthProfitShareMinor) // 60% of 35M
        assertEquals(10_000_000L, m1p1.monthDrawingsMinor)
        assertEquals(11_000_000L, m1p1.netDueForMonthMinor)
        assertFalse(m1p1.isLossMonth)
        assertFalse(m1p1.isOverdrawnForMonth)
        assertEquals("صافي مستحق للسحب", m1p1.statusLabelAr)

        assertEquals(14_000_000L, m1p2.monthProfitShareMinor) // 40% of 35M
        assertEquals(20_000_000L, m1p2.monthDrawingsMinor)
        assertEquals(-6_000_000L, m1p2.netDueForMonthMinor)
        assertFalse(m1p2.isLossMonth)
        assertTrue(m1p2.isOverdrawnForMonth)
        assertEquals("سحب بالزيادة على الأرباح (مدين على الشريك)", m1p2.statusLabelAr)

        assertEquals(m1.netProfitMinor, m1.partnerDistributions.sumOf { it.monthProfitShareMinor })

        // --- Verify Month 2 (Net Loss Month) ---
        val m2 = report.months[1]
        assertEquals(10_000_000L, m2.netRevenueMinor)
        assertEquals(40_000_000L, m2.totalExpensesMinor)
        assertEquals(-30_000_000L, m2.netProfitMinor)
        assertEquals(10_000_000L, m2.monthlyReceivablesNetMinor)
        assertEquals(40_000_000L, m2.cumulativeReceivablesMinor) // 30M Jan + 10M Feb

        val m2p1 = m2.partnerDistributions.first { it.partnerPartyId == p1.id }
        val m2p2 = m2.partnerDistributions.first { it.partnerPartyId == p2.id }

        assertEquals(-18_000_000L, m2p1.monthProfitShareMinor) // 60% of -30M
        assertEquals(2_500_000L, m2p1.monthDrawingsMinor)
        assertEquals(-20_500_000L, m2p1.netDueForMonthMinor) // -18M - 2.5M (no overlap / sign inversion!)
        assertTrue(m2p1.isLossMonth)
        assertTrue(m2p1.isOverdrawnForMonth)
        assertEquals("خسارة + مسحوبات (مدين على الشريك)", m2p1.statusLabelAr)

        assertEquals(-12_000_000L, m2p2.monthProfitShareMinor) // 40% of -30M
        assertEquals(0L, m2p2.monthDrawingsMinor)
        assertEquals(-12_000_000L, m2p2.netDueForMonthMinor)
        assertTrue(m2p2.isLossMonth)
        assertTrue(m2p2.isOverdrawnForMonth)
        assertEquals("نصيب من خسارة الشهر (لا أرباح للسحب)", m2p2.statusLabelAr)

        assertEquals(m2.netProfitMinor, m2.partnerDistributions.sumOf { it.monthProfitShareMinor })

        // Capital (3101) remains completely untouched by all monthly drawings & losses
        assertEquals(120_000_000L, db.journalDao().getPartnerCapitalBalanceSync(p1.id))
        assertEquals(80_000_000L, db.journalDao().getPartnerCapitalBalanceSync(p2.id))
        assertTrue(invariants.verifyAll().isValid)

        // --- Verify PDF & CSV Exports for Profit Month (1) and Loss Month (2) ---
        val csvJan = ReportsCsvGenerator.generateMonthlyProfitCsv(context, report, selectedMonthIndex = 1)
        assertTrue(csvJan.exists() && csvJan.length() > 0L)
        val csvJanText = csvJan.readText(Charsets.UTF_8)
        assertTrue(csvJanText.contains("يناير"))
        assertTrue(csvJanText.contains("المديونية"))
        assertTrue(csvJanText.contains("الشريك أ"))
        assertTrue(csvJanText.contains("الشريك ب"))
        assertTrue(csvJanText.contains("سحب بالزيادة على الأرباح"))

        val csvFeb = ReportsCsvGenerator.generateMonthlyProfitCsv(context, report, selectedMonthIndex = 2)
        assertTrue(csvFeb.exists() && csvFeb.length() > 0L)
        val csvFebText = csvFeb.readText(Charsets.UTF_8)
        assertTrue(csvFebText.contains("فبراير"))
        assertTrue(csvFebText.contains("خسارة + مسحوبات"))
        assertTrue(csvFebText.contains("نصيب من خسارة الشهر"))

        val pdfJan = ReportsPdfGenerator.generateMonthlyProfitPdf(context, report, selectedMonthIndex = 1)
        assertTrue(pdfJan.exists() && pdfJan.length() > 0L)
        val header = ByteArray(5)
        FileInputStream(pdfJan).use { it.read(header) }
        assertEquals("%PDF-", String(header))

        val pdfFeb = ReportsPdfGenerator.generateMonthlyProfitPdf(context, report, selectedMonthIndex = 2)
        assertTrue(pdfFeb.exists() && pdfFeb.length() > 0L)
    }

    @Test
    fun hareNiemeyerNegativeLossDistributionHasZeroDriftAndNoOverflow() {
        val partners = listOf(
            PartyEntity(id = "a", name = "أ", isPartner = true, equityPercentageBasisPoints = 3333),
            PartyEntity(id = "b", name = "ب", isPartner = true, equityPercentageBasisPoints = 3333),
            PartyEntity(id = "c", name = "ج", isPartner = true, equityPercentageBasisPoints = 3334)
        )

        val oddLoss = -500_003L
        val drawings = mapOf("a" to 10_000L, "b" to 0L, "c" to 5_000L)
        val distributions = calculateMonthlyPartnerDistributions(oddLoss, partners, drawings)

        assertEquals(3, distributions.size)
        assertEquals(oddLoss, distributions.sumOf { it.monthProfitShareMinor })
        assertTrue(distributions.all { it.monthProfitShareMinor < 0L })
        assertTrue(distributions.all { it.isLossMonth })

        val aDist = distributions.first { it.partnerPartyId == "a" }
        assertEquals(aDist.monthProfitShareMinor - 10_000L, aDist.netDueForMonthMinor)
        assertEquals("خسارة + مسحوبات (مدين على الشريك)", aDist.statusLabelAr)

        val bDist = distributions.first { it.partnerPartyId == "b" }
        assertEquals(bDist.monthProfitShareMinor, bDist.netDueForMonthMinor)
        assertEquals("نصيب من خسارة الشهر (لا أرباح للسحب)", bDist.statusLabelAr)

        // Very large negative value (exceeds Long when multiplied by 10_000 without BigInteger)
        val hugeLoss = -9_000_000_000_000_003L
        val hugeShares = calculatePartnerProfitShares(hugeLoss, partners)
        assertEquals(hugeLoss, hugeShares.sumOf { it.estimatedShareMinor })
        assertTrue(hugeShares.all { it.estimatedShareMinor < 0L })

        // Verify PartnerEquityUseCase.calculateSignedHareNiemeyerShares exactness on negative & zero
        val weights = listOf(
            PartnerWeight("a", "أ", 3333L),
            PartnerWeight("b", "ب", 3333L),
            PartnerWeight("c", "ج", 3334L)
        )
        val signedLossMap = partnerEquityUseCase.calculateSignedHareNiemeyerShares(oddLoss, weights)
        assertEquals(oddLoss, signedLossMap.values.sum())
        assertTrue(signedLossMap.values.all { it < 0L })

        val zeroMap = partnerEquityUseCase.calculateSignedHareNiemeyerShares(0L, weights)
        assertEquals(0L, zeroMap.values.sum())
        assertTrue(zeroMap.values.all { it == 0L })
    }
}
