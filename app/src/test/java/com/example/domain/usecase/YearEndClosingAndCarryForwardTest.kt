package com.example.domain.usecase

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ledger.AccountConstants
import com.example.core.ledger.DocumentStatus
import com.example.core.ledger.DocumentType
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.core.model.RateZone
import com.example.data.auth.AppUserRole
import com.example.data.auth.RoleAccessPolicy
import com.example.data.ledger.LedgerInvariants
import com.example.data.ledger.LedgerWriter
import com.example.data.ledger.PaymentSource
import com.example.data.ledger.PaymentVoucherType
import com.example.data.ledger.PurchaseItemSpec
import com.example.data.ledger.SalesItemSpec
import com.example.data.local.AppDatabase
import com.example.data.local.entity.CardPackageEntity
import com.example.data.local.entity.CurrencyRateEntity
import com.example.data.local.entity.PartyEntity
import com.example.data.network.NetworkConfig
import com.example.domain.report.EquityChangeRowType
import com.example.domain.report.generateDailyCashRegister
import com.example.domain.report.generateStatementOfChangesInEquityReport
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YearEndClosingAndCarryForwardTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var writer: LedgerWriter
    private lateinit var invariants: LedgerInvariants
    private lateinit var resolver: ExchangeRateResolver
    private lateinit var partnerEquityUseCase: PartnerEquityUseCase
    private lateinit var periodicRevaluationUseCase: PeriodicRevaluationUseCase
    private lateinit var yearEndClosingUseCase: YearEndClosingUseCase
    private lateinit var statementsUseCase: FinancialStatementsUseCase
    private lateinit var accountStatementUseCase: StatementOfAccountUseCase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.createInMemory(context)
        AppDatabase.installTriggers(db.openHelper.writableDatabase)
        AppDatabase.seedDefaultData(db.openHelper.writableDatabase)

        writer = LedgerWriter(db, enableInvariantValidation = true)
        invariants = LedgerInvariants(db)
        resolver = ExchangeRateResolver(db)
        partnerEquityUseCase = PartnerEquityUseCase(db, writer)
        periodicRevaluationUseCase = PeriodicRevaluationUseCase(db, writer, resolver)
        yearEndClosingUseCase = YearEndClosingUseCase(
            db = db,
            writer = writer,
            invariants = invariants,
            resolver = resolver,
            partnerEquityUseCase = partnerEquityUseCase
        )
        statementsUseCase = FinancialStatementsUseCase(db)
        accountStatementUseCase = StatementOfAccountUseCase(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun testFull2026LifecycleRevaluationClosingDividendsAnd2027PermanentCarryForwardWithoutDoubling() = runBlocking {
        val partner1 = PartyEntity(
            id = "PARTNER_1",
            name = "الشريك الأول",
            isPartner = true,
            equityPercentageBasisPoints = 6000
        )
        val partner2 = PartyEntity(
            id = "PARTNER_2",
            name = "الشريك الثاني",
            isPartner = true,
            equityPercentageBasisPoints = 4000
        )
        val customerPos = PartyEntity(
            id = "CUST_POS_1",
            name = "نقطة بيع المركز",
            isCustomer = true
        )
        val vendorIsp = PartyEntity(
            id = "VEND_ISP_1",
            name = "مورد أجهزة وخطوط",
            isVendor = true
        )
        db.partyDao().insertParty(partner1)
        db.partyDao().insertParty(partner2)
        db.partyDao().insertParty(customerPos)
        db.partyDao().insertParty(vendorIsp)

        val pkg200 = CardPackageEntity(
            id = "PKG_200",
            name = "فئة 200 ريال",
            durationOrQuota = "1GB",
            wholesalePriceMinor = 18_000L,
            retailPriceMinor = 20_000L,
            isActive = true
        )
        db.cardPackageDao().insertPackage(pkg200)

        val jan1_2026 = LocalDate.of(2026, 1, 1).toEpochDay()
        val mar10_2026 = LocalDate.of(2026, 3, 10).toEpochDay()
        val jun15_2026 = LocalDate.of(2026, 6, 15).toEpochDay()
        val nov20_2026 = LocalDate.of(2026, 11, 20).toEpochDay()
        val dec31_2026 = LocalDate.of(2026, 12, 31).toEpochDay()
        val jan1_2027 = LocalDate.of(2027, 1, 1).toEpochDay()
        val jan5_2027 = LocalDate.of(2027, 1, 5).toEpochDay()
        val jan31_2027 = LocalDate.of(2027, 1, 31).toEpochDay()

        val yerRate = ExchangeRate.parity(CurrencyCode.YER)
        val usdRateInitial = ExchangeRate(CurrencyCode.USD, CurrencyCode.YER, 530_000_000L) // 530 YER/USD
        val usdRateYearEnd = ExchangeRate(CurrencyCode.USD, CurrencyCode.YER, 550_000_000L) // 550 YER/USD

        db.currencyRateDao().insertRate(
            CurrencyRateEntity(
                id = "RATE_USD_2026_01",
                currency = CurrencyCode.USD.name,
                zone = RateZone.SANAA.name,
                rateMicros = usdRateInitial.rateMicros,
                effectiveDateEpochDay = jan1_2026,
                reason = "سعر بداية 2026"
            )
        )

        // 1. Partner Capital Contributions:
        // Partner 1: 600,000 YER cash into TR_MAIN_YER (60,000,000 minor)
        // Partner 2: $500 USD cash into TR_USD_VAULT @ 530 = 265,000 YER (26,500,000 minor)
        writer.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = partner1.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = 2026,
            dateEpochDay = jan1_2026,
            amountOrigMinor = 60_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = yerRate,
            notes = "رأس مال الشريك الأول"
        )
        writer.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = partner2.id,
            treasuryId = "TR_USD_VAULT",
            fiscalYear = 2026,
            dateEpochDay = jan1_2026,
            amountOrigMinor = 50_000L, // $500.00
            currency = CurrencyCode.USD,
            exchangeRate = usdRateInitial,
            notes = "رأس مال الشريك الثاني بالدولار"
        )

        // 2. Receive 100 cards into stock and sell 30 cards on credit to POS (70 cards must carry forward to 2027)
        writer.receiveCardStock(pkg200.id, 100, mar10_2026, "دفعة كروت 2026")
        writer.postSalesInvoice(
            partyId = customerPos.id,
            fiscalYear = 2026,
            dateEpochDay = mar10_2026,
            currency = CurrencyCode.YER,
            exchangeRate = yerRate,
            cardItems = listOf(SalesItemSpec("كروت فئة 200", 30, 20_000L, pkg200.id)), // 600,000 minor = 6,000 YER
            serviceItems = listOf(SalesItemSpec("اشتراك شهري", 1, 14_400_000L)), // 144,000 YER -> total 150,000 YER
            notes = "مبيعات 2026"
        )
        // Partial receipt from Customer: 100,000 YER (10,000,000 minor) -> remaining AR = 50,000 YER (5,000,000 minor)
        writer.postCustomerReceipt(
            partyId = customerPos.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = 2026,
            dateEpochDay = jun15_2026,
            amountOrigMinor = 10_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = yerRate,
            notes = "تحصيل جزئي من نقطة البيع"
        )

        // 3. Foreign-currency Purchase Invoice from Vendor ($200 @ 530 = 106,000 YER):
        //    - $120 Fixed Asset (36 months) -> 63,600 YER (6,360,000 minor)
        //    - $80 Direct ISP Service Cost -> 42,400 YER (4,240,000 minor)
        writer.postPurchaseInvoice(
            vendorPartyId = vendorIsp.id,
            fiscalYear = 2026,
            dateEpochDay = jun15_2026,
            currency = CurrencyCode.USD,
            exchangeRate = usdRateInitial,
            items = listOf(
                PurchaseItemSpec(
                    description = "سيرفر راوتر رئيسي",
                    accountCode = AccountConstants.FIXED_ASSETS_NETWORK,
                    quantity = 1,
                    unitPriceMinor = 12_000L, // $120.00
                    isAsset = true,
                    usefulLifeMonths = 36
                ),
                PurchaseItemSpec(
                    description = "اشتراك خط إنترنت شهري",
                    accountCode = AccountConstants.DIRECT_ISP_SERVICE_COST,
                    quantity = 1,
                    unitPriceMinor = 8_000L, // $80.00
                    isAsset = false
                )
            ),
            notes = "مشتريات دولارية 2026"
        )
        // Partial Vendor Payment in USD ($100 @ 530) -> remaining USD cash = $400, remaining USD AP = $100
        writer.postPaymentVoucher(
            recipientPartyId = vendorIsp.id,
            treasuryId = "TR_USD_VAULT",
            fiscalYear = 2026,
            dateEpochDay = jun15_2026,
            amountOrigMinor = 10_000L, // $100.00
            currency = CurrencyCode.USD,
            exchangeRate = usdRateInitial,
            paymentType = PaymentVoucherType.VENDOR_SETTLEMENT,
            paymentSource = PaymentSource.TREASURY,
            notes = "دفعة جزئية للمورد"
        )

        // 4. YER Operating Expense: 20,000 YER (2,000,000 minor)
        writer.postPaymentVoucher(
            recipientPartyId = vendorIsp.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = 2026,
            dateEpochDay = nov20_2026,
            amountOrigMinor = 2_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = yerRate,
            paymentType = PaymentVoucherType.OPERATING_EXPENSE,
            paymentSource = PaymentSource.TREASURY,
            notes = "مصروف تشغيل وصيانة"
        )

        // 5. Update year-end USD rate to 550 YER/USD so IAS 21 revaluation produces real unrealized gain/loss
        db.currencyRateDao().insertRate(
            CurrencyRateEntity(
                id = "RATE_USD_2026_12",
                currency = CurrencyCode.USD.name,
                zone = RateZone.SANAA.name,
                rateMicros = usdRateYearEnd.rateMicros,
                effectiveDateEpochDay = dec31_2026,
                reason = "سعر إقفال نهاية 2026"
            )
        )

        // Step 1: Load Year-End Overview before depreciation & revaluation
        val overviewBefore = yearEndClosingUseCase.loadYearEndOverview(2026)
        assertFalse("2026 must not be closed yet", overviewBefore.isFullyClosed)
        assertFalse("No blockers should prevent closing", overviewBefore.hasBlockers)
        assertTrue("Ledger invariants must pass", overviewBefore.invariantCheck.isValid)
        assertEquals("One active asset must have pending Dec 2026 depreciation", 1, overviewBefore.pendingDepreciationAssets.size)
        assertTrue("Revaluation preview must detect USD cash and USD AP items", overviewBefore.revaluationItems.size >= 2)
        // Net USD position: +$400 cash - $100 AP = +$300 * +20 YER = +6,000 YER (+600,000 minor)
        assertEquals(600_000L, overviewBefore.totalRevaluationDeltaMinor)

        // Execute pending depreciation + Step 2 IAS 21 revaluation
        val depPosted = yearEndClosingUseCase.runRemainingDepreciationForYear(2026)
        assertEquals(1, depPosted)

        val revalDocs = periodicRevaluationUseCase.executePeriodicRevaluationRun(
            fiscalYear = 2026,
            dateEpochDay = dec31_2026,
            rateZone = RateZone.SANAA,
            notes = "إعادة تقييم نهاية 2026"
        )
        assertEquals("Both USD treasury and USD vendor payable should revalue", 2, revalDocs.size)

        // Capture exact pre-closing 2026 permanent balances & historical P&L
        val overviewReady = yearEndClosingUseCase.loadYearEndOverview(2026)
        assertEquals(0, overviewReady.pendingDepreciationAssets.size)
        assertEquals(0L, overviewReady.totalRevaluationDeltaMinor)

        val preClosingPnl2026 = statementsUseCase.generateIncomeStatement(jan1_2026, dec31_2026)
        assertEquals(
            "Wizard simulated net profit must exactly match 2026 Income Statement",
            preClosingPnl2026.netProfitMinor,
            overviewReady.simulatedNetProfitMinor
        )
        assertTrue("2026 net profit should be positive", preClosingPnl2026.netProfitMinor > 0L)

        val preClosingYerCashOrig = db.journalDao().getNetOrigBalanceForTreasury("TR_MAIN_YER", dec31_2026)
        val preClosingYerCashBase = db.journalDao().getNetDebitBalanceForTreasury("TR_MAIN_YER", dec31_2026)
        val preClosingUsdCashOrig = db.journalDao().getNetOrigBalanceForTreasury("TR_USD_VAULT", dec31_2026)
        val preClosingUsdCashBase = db.journalDao().getNetDebitBalanceForTreasury("TR_USD_VAULT", dec31_2026)
        val preClosingCustomerAr = accountStatementUseCase.generateStatement(
            partyId = customerPos.id,
            controlAccountCode = AccountConstants.ACCOUNTS_RECEIVABLE,
            startDateEpochDay = jan1_2026,
            endDateEpochDay = dec31_2026
        ).closingBalanceMinor
        val preClosingVendorAp = accountStatementUseCase.generateStatement(
            partyId = vendorIsp.id,
            controlAccountCode = AccountConstants.ACCOUNTS_PAYABLE,
            startDateEpochDay = jan1_2026,
            endDateEpochDay = dec31_2026
        ).closingBalanceMinor
        val preClosingBs2026 = statementsUseCase.generateBalanceSheet(dec31_2026)
        val preClosingStock = db.cardPackageDao().getStockBalance(pkg200.id)
        assertEquals(70, preClosingStock)
        // USD cash book value after reval: $400 * 550 = 220,000 YER (22,000,000 minor)
        assertEquals(40_000L, preClosingUsdCashOrig)
        assertEquals(22_000_000L, preClosingUsdCashBase)
        // Customer AR: 150,000 - 100,000 = 50,000 YER (5,000,000 minor)
        assertEquals(5_000_000L, preClosingCustomerAr)

        // Step 4: Execute Year-End Closing for 2026
        val closingResult = yearEndClosingUseCase.executeSafeYearEndClosing(
            fiscalYear = 2026,
            memo = "إقفال السنة المالية 2026"
        )
        assertFalse(closingResult.closedZeroActivityOnly)
        assertNotNull(closingResult.closingDoc)
        assertEquals(DocumentType.CLOSING_ENTRY.name, closingResult.closingDoc!!.type)
        assertEquals(DocumentStatus.POSTED.name, closingResult.closingDoc!!.status)
        assertEquals(12, closingResult.closedMonthsCount)
        assertEquals(preClosingPnl2026.netProfitMinor, closingResult.netProfitTransferredMinor)
        assertEquals(preClosingPnl2026.netProfitMinor, closingResult.newRetainedEarningsMinor)

        // Verify post-closing 2026 statements & invariants
        val postClosingBs2026 = statementsUseCase.generateBalanceSheet(dec31_2026)
        assertTrue("2026 post-closing balance sheet must remain balanced", postClosingBs2026.isBalanced)
        assertEquals("Unclosed profit at 2026-12-31 must be 0 after closing", 0L, postClosingBs2026.unclosedProfitMinor)
        assertEquals(
            "Retained Earnings (3301) at 2026-12-31 must equal 2026 net profit",
            preClosingPnl2026.netProfitMinor,
            postClosingBs2026.retainedEarningsMinor
        )
        assertEquals("Total assets must NOT change or double after closing", preClosingBs2026.totalAssetsMinor, postClosingBs2026.totalAssetsMinor)
        assertEquals("Total liabilities must NOT change or double after closing", preClosingBs2026.totalLiabilitiesMinor, postClosingBs2026.totalLiabilitiesMinor)
        assertEquals("Total equity must NOT change or double after closing", preClosingBs2026.totalEquityMinor, postClosingBs2026.totalEquityMinor)

        val postClosingPnl2026 = statementsUseCase.generateIncomeStatement(jan1_2026, dec31_2026)
        assertEquals(
            "Historical 2026 Income Statement must remain completely intact after closing",
            preClosingPnl2026.netProfitMinor,
            postClosingPnl2026.netProfitMinor
        )
        assertTrue("All IFRS invariants must pass after closing", invariants.verifyAll(failFast = false).isValid)

        // Step 5: Execute Optional Partner Profit Distribution in early 2027 (DR 3301 / CR 3201)
        val distributedAmount = 4_000_000L // 40,000 YER distributed out of 2026 retained earnings
        assertTrue(preClosingPnl2026.netProfitMinor > distributedAmount)
        partnerEquityUseCase.executeProfitDistribution(
            fiscalYear = 2027,
            dateEpochDay = jan5_2027,
            totalProfitMinor = distributedAmount,
            notes = "توزيع جزء من أرباح 2026 على الشركاء"
        )

        // =========================================================================================
        // CRITICAL USER VERIFICATION: 2027 Permanent Accounts Carry-Forward & ZERO Doubling
        // =========================================================================================

        // A. Daily Cash Register (Treasuries) in 2027: Opening & Closing match 2026 ending balances identically
        val yerCash2027 = generateDailyCashRegister(db, "TR_MAIN_YER", jan1_2027, jan31_2027)
        assertEquals("2027 YER treasury opening orig must equal 2026 ending", preClosingYerCashOrig, yerCash2027.openingBalanceOrigMinor)
        assertEquals("2027 YER treasury opening base must equal 2026 ending", preClosingYerCashBase, yerCash2027.openingBalanceBaseMinor)
        assertEquals("2027 YER treasury closing orig must NOT double", preClosingYerCashOrig, yerCash2027.closingBalanceOrigMinor)
        assertEquals("2027 YER treasury closing base must NOT double", preClosingYerCashBase, yerCash2027.closingBalanceBaseMinor)
        assertTrue("2027 YER cash register must be fully reconciled", yerCash2027.reconciliation.isFullyReconciled)

        val usdCash2027 = generateDailyCashRegister(db, "TR_USD_VAULT", jan1_2027, jan31_2027)
        assertEquals("2027 USD treasury opening orig must equal 2026 ending", preClosingUsdCashOrig, usdCash2027.openingBalanceOrigMinor)
        assertEquals("2027 USD treasury opening base must equal 2026 ending (revalued)", preClosingUsdCashBase, usdCash2027.openingBalanceBaseMinor)
        assertEquals("2027 USD treasury closing orig must NOT double", preClosingUsdCashOrig, usdCash2027.closingBalanceOrigMinor)
        assertEquals("2027 USD treasury closing base must NOT double", preClosingUsdCashBase, usdCash2027.closingBalanceBaseMinor)
        assertTrue("2027 USD cash register must be fully reconciled", usdCash2027.reconciliation.isFullyReconciled)

        // B. Customer / POS Receivable Statement (1201) in 2027: Opening & Closing match 2026 ending without doubling
        val customerStmt2027 = accountStatementUseCase.generateStatement(
            partyId = customerPos.id,
            controlAccountCode = AccountConstants.ACCOUNTS_RECEIVABLE,
            startDateEpochDay = jan1_2027,
            endDateEpochDay = jan31_2027
        )
        assertEquals("2027 Customer opening AR must carry forward from 2026", preClosingCustomerAr, customerStmt2027.openingBalanceMinor)
        assertEquals("2027 Customer closing AR must NOT double", preClosingCustomerAr, customerStmt2027.closingBalanceMinor)
        assertTrue("No spurious 2027 AR lines should be created by closing/dividends", customerStmt2027.items.isEmpty())

        // C. Vendor Payable Statement (2101) in 2027: Opening & Closing match 2026 ending without doubling
        val vendorStmt2027 = accountStatementUseCase.generateStatement(
            partyId = vendorIsp.id,
            controlAccountCode = AccountConstants.ACCOUNTS_PAYABLE,
            startDateEpochDay = jan1_2027,
            endDateEpochDay = jan31_2027
        )
        assertEquals("2027 Vendor opening AP must carry forward from 2026", preClosingVendorAp, vendorStmt2027.openingBalanceMinor)
        assertEquals("2027 Vendor closing AP must NOT double", preClosingVendorAp, vendorStmt2027.closingBalanceMinor)
        assertTrue("No spurious 2027 AP lines should be created by closing/dividends", vendorStmt2027.items.isEmpty())

        // D. Card Stock Inventory (Quantities) in 2027: Exact 70 cards carried forward without doubling
        assertEquals("Card stock in 2027 must remain exactly 70 cards", 70, db.cardPackageDao().getStockBalance(pkg200.id))

        // E. Statement of Changes in Equity in 2027: Reconciles 100%, opening 3301 == 2026 profit, dividend moves 3301 -> 3201
        val equityReport2027 = generateStatementOfChangesInEquityReport(db, jan1_2027, jan31_2027)
        assertTrue(
            "2027 Statement of Changes in Equity must be 100% reconciled (discrepancy=${equityReport2027.reconciliation.totalDiscrepancyMinor})",
            equityReport2027.reconciliation.reconciled
        )
        val openRow2027 = equityReport2027.rows.first { it.rowType == EquityChangeRowType.OPENING_BALANCE }
        assertEquals("2027 opening capital must carry forward", preClosingBs2026.capitalMinor, openRow2027.capitalMinor)
        assertEquals("2027 opening retained earnings must equal 2026 closed profit", preClosingPnl2026.netProfitMinor, openRow2027.retainedEarningsMinor)
        assertEquals("2027 opening unclosed period profit must be 0", 0L, openRow2027.periodProfitMinor)

        val distRow2027 = equityReport2027.rows.first { it.rowType == EquityChangeRowType.PROFIT_DISTRIBUTIONS }
        assertEquals(-distributedAmount, distRow2027.retainedEarningsMinor)
        assertEquals(distributedAmount, distRow2027.currentMinor)
        assertEquals("Dividend distribution is an internal equity transfer (net 0)", 0L, distRow2027.totalMinor)

        val closeRow2027 = equityReport2027.rows.first { it.rowType == EquityChangeRowType.CLOSING_BALANCE }
        assertEquals(preClosingPnl2026.netProfitMinor - distributedAmount, closeRow2027.retainedEarningsMinor)
        assertEquals(distributedAmount, closeRow2027.currentMinor)
        assertEquals(preClosingBs2026.totalEquityMinor, closeRow2027.totalMinor)

        // F. Balance Sheet in 2027 (2027-01-31): Balanced, permanent accounts unchanged, zero doubling
        val bs2027 = statementsUseCase.generateBalanceSheet(jan31_2027)
        assertTrue("2027 Balance Sheet must be balanced", bs2027.isBalanced)
        assertEquals("2027 current assets must equal 2026 closing", preClosingBs2026.currentAssetsMinor, bs2027.currentAssetsMinor)
        assertEquals("2027 net fixed assets must equal 2026 closing", preClosingBs2026.netFixedAssetsMinor, bs2027.netFixedAssetsMinor)
        assertEquals("2027 total liabilities must equal 2026 closing", preClosingBs2026.totalLiabilitiesMinor, bs2027.totalLiabilitiesMinor)
        assertEquals("2027 capital must equal 2026 closing", preClosingBs2026.capitalMinor, bs2027.capitalMinor)
        assertEquals("2027 retained earnings must reflect dividend reduction", preClosingPnl2026.netProfitMinor - distributedAmount, bs2027.retainedEarningsMinor)
        assertEquals("2027 partner current must equal distributed dividends", distributedAmount, bs2027.partnerCurrentMinor)
        assertEquals("2027 unclosed profit must be 0 (no 2027 revenue/expense yet)", 0L, bs2027.unclosedProfitMinor)
        assertTrue("All IFRS invariants must remain 100% valid in 2027", invariants.verifyAll(failFast = false).isValid)
    }

    @Test
    fun testPeriodLockBlocksAll2026MutationsAndSupportsIndividualMonthLockReopen() = runBlocking {
        val customer = PartyEntity(id = "CUST_LOCK", name = "عميل اختبار القفل", isCustomer = true)
        val vendor = PartyEntity(id = "VEND_LOCK", name = "مورد اختبار القفل", isVendor = true)
        db.partyDao().insertParty(customer)
        db.partyDao().insertParty(vendor)
        val pkg = CardPackageEntity("PKG_LOCK", "فئة 100", "500MB", 9_000L, 10_000L)
        db.cardPackageDao().insertPackage(pkg)

        val jun10_2026 = LocalDate.of(2026, 6, 10).toEpochDay()
        val dec15_2026 = LocalDate.of(2026, 12, 15).toEpochDay()
        val jan12_2027 = LocalDate.of(2027, 1, 12).toEpochDay()
        val yer = ExchangeRate.parity(CurrencyCode.YER)

        writer.receiveCardStock(pkg.id, 50, jun10_2026, "رصيد")
        val invoice2026 = writer.postSalesInvoice(
            partyId = customer.id,
            fiscalYear = 2026,
            dateEpochDay = jun10_2026,
            currency = CurrencyCode.YER,
            exchangeRate = yer,
            cardItems = listOf(SalesItemSpec("كروت", 10, 10_000L, pkg.id)),
            serviceItems = emptyList()
        )
        writer.postCustomerReceipt(
            partyId = customer.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = 2026,
            dateEpochDay = jun10_2026,
            amountOrigMinor = 100_000L,
            currency = CurrencyCode.YER,
            exchangeRate = yer
        )

        // Close 2026
        val closeRes = yearEndClosingUseCase.executeSafeYearEndClosing(2026)
        assertEquals(12, closeRes.closedMonthsCount)

        // Attempt 1: Sales Invoice in 2026 -> MUST throw IllegalStateException
        assertThrowsClosedPeriod {
            writer.postSalesInvoice(
                partyId = customer.id,
                fiscalYear = 2026,
                dateEpochDay = dec15_2026,
                currency = CurrencyCode.YER,
                exchangeRate = yer,
                cardItems = emptyList(),
                serviceItems = listOf(SalesItemSpec("خدمة متأخرة", 1, 50_000L))
            )
        }

        // Attempt 2: Customer Receipt in 2026 -> MUST throw
        assertThrowsClosedPeriod {
            writer.postCustomerReceipt(
                partyId = customer.id,
                treasuryId = "TR_MAIN_YER",
                fiscalYear = 2026,
                dateEpochDay = dec15_2026,
                amountOrigMinor = 10_000L,
                currency = CurrencyCode.YER,
                exchangeRate = yer
            )
        }

        // Attempt 3: Payment Voucher in 2026 -> MUST throw
        assertThrowsClosedPeriod {
            writer.postPaymentVoucher(
                recipientPartyId = vendor.id,
                treasuryId = "TR_MAIN_YER",
                fiscalYear = 2026,
                dateEpochDay = dec15_2026,
                amountOrigMinor = 10_000L,
                currency = CurrencyCode.YER,
                exchangeRate = yer,
                paymentType = PaymentVoucherType.OPERATING_EXPENSE
            )
        }

        // Attempt 4: Void document with 2026 reversal date -> MUST throw
        assertThrowsClosedPeriod {
            writer.voidDocument(invoice2026.id, dec15_2026, "محاولة إلغاء بعد القفل")
        }

        // Attempt 5: Stock Adjustment in 2026 -> MUST throw
        assertThrowsClosedPeriod {
            writer.adjustCardStock(pkg.id, -5, dec15_2026, "جرد متأخر")
        }

        // Posting in 2027 succeeds normally
        val inv2027 = writer.postSalesInvoice(
            partyId = customer.id,
            fiscalYear = 2027,
            dateEpochDay = jan12_2027,
            currency = CurrencyCode.YER,
            exchangeRate = yer,
            cardItems = emptyList(),
            serviceItems = listOf(SalesItemSpec("خدمة 2027", 1, 50_000L))
        )
        assertEquals(DocumentStatus.POSTED.name, inv2027.status)

        // Individual month lock on Jan 2027 (even though row wasn't pre-seeded!)
        yearEndClosingUseCase.setMonthPeriodClosed(2027, 1, isClosed = true, reason = "مراجعة يناير")
        assertTrue("Jan 2027 period must be closed", db.fiscalPeriodDao().getPeriod(2027, 1)?.isClosed == true)
        assertThrowsClosedPeriod {
            writer.postSalesInvoice(
                partyId = customer.id,
                fiscalYear = 2027,
                dateEpochDay = jan12_2027,
                currency = CurrencyCode.YER,
                exchangeRate = yer,
                cardItems = emptyList(),
                serviceItems = listOf(SalesItemSpec("خدمة محجوبة", 1, 10_000L))
            )
        }

        // Reopen Jan 2027 and verify posting works again + audit log recorded
        yearEndClosingUseCase.setMonthPeriodClosed(2027, 1, isClosed = false, reason = "فتح لتعديل طارئ")
        assertFalse("Jan 2027 period must be open again", db.fiscalPeriodDao().getPeriod(2027, 1)?.isClosed == true)
        val reopenedInv = writer.postSalesInvoice(
            partyId = customer.id,
            fiscalYear = 2027,
            dateEpochDay = jan12_2027,
            currency = CurrencyCode.YER,
            exchangeRate = yer,
            cardItems = emptyList(),
            serviceItems = listOf(SalesItemSpec("خدمة بعد الفتح", 1, 20_000L))
        )
        assertEquals(DocumentStatus.POSTED.name, reopenedInv.status)
        val auditActions = mutableListOf<String>()
        db.openHelper.readableDatabase.query("SELECT action FROM audit_log").use { cursor ->
            while (cursor.moveToNext()) {
                auditActions.add(cursor.getString(0))
            }
        }
        assertTrue(auditActions.contains("LOCK_PERIOD"))
        assertTrue(auditActions.contains("REOPEN_PERIOD"))
    }

    @Test
    fun testLate2026ClosingDoesNotLeak2027NominalBalances() = runBlocking {
        val customer = PartyEntity(id = "CUST_LATE", name = "عميل إقفال متأخر", isCustomer = true)
        db.partyDao().insertParty(customer)
        val yer = ExchangeRate.parity(CurrencyCode.YER)

        val dec20_2026 = LocalDate.of(2026, 12, 20).toEpochDay()
        val jan1_2027 = LocalDate.of(2027, 1, 1).toEpochDay()
        val jan10_2027 = LocalDate.of(2027, 1, 10).toEpochDay()
        val jan31_2027 = LocalDate.of(2027, 1, 31).toEpochDay()

        // 2026 revenue: 100,000 minor
        writer.postSalesInvoice(
            partyId = customer.id,
            fiscalYear = 2026,
            dateEpochDay = dec20_2026,
            currency = CurrencyCode.YER,
            exchangeRate = yer,
            cardItems = emptyList(),
            serviceItems = listOf(SalesItemSpec("مبيعات 2026", 1, 100_000L))
        )
        // 2027 revenue entered BEFORE closing 2026: 50,000 minor
        writer.postSalesInvoice(
            partyId = customer.id,
            fiscalYear = 2027,
            dateEpochDay = jan10_2027,
            currency = CurrencyCode.YER,
            exchangeRate = yer,
            cardItems = emptyList(),
            serviceItems = listOf(SalesItemSpec("مبيعات 2027 مبكرة", 1, 50_000L))
        )

        // Overview for 2026 must flag post-year-end entries AND simulate ONLY 100,000 (not 150,000!)
        val overview2026 = yearEndClosingUseCase.loadYearEndOverview(2026)
        assertTrue("Must detect post-2026 entries", overview2026.postYearEndEntriesCount >= 1)
        assertEquals("Simulated 2026 profit must strictly isolate 2026 (100,000)", 100_000L, overview2026.simulatedNetProfitMinor)

        // Execute late 2026 closing
        val result = yearEndClosingUseCase.executeSafeYearEndClosing(2026)
        assertEquals("Only 2026 profit (100,000) must transfer to 3301", 100_000L, result.netProfitTransferredMinor)
        assertEquals(100_000L, result.newRetainedEarningsMinor)

        // Verify 2027 Balance Sheet & Income Statement preserve 2027's 50,000 cleanly!
        val bs2027 = statementsUseCase.generateBalanceSheet(jan31_2027)
        assertTrue("2027 Balance Sheet must remain balanced", bs2027.isBalanced)
        assertEquals("Retained Earnings (3301) must hold only 2026 profit", 100_000L, bs2027.retainedEarningsMinor)
        assertEquals("2027 unclosed profit must remain 50,000", 50_000L, bs2027.unclosedProfitMinor)
        assertEquals("Customer AR must be total 150,000", 150_000L, bs2027.currentAssetsMinor)

        val pnl2027 = statementsUseCase.generateIncomeStatement(jan1_2027, jan31_2027)
        assertEquals("2027 Income Statement must show exactly 50,000", 50_000L, pnl2027.netProfitMinor)
        assertTrue(invariants.verifyAll(failFast = false).isValid)
    }

    @Test
    fun testZeroActivityClosingDuplicateClosingGuardAndOwnerRbac() = runBlocking {
        // 1. Zero-activity fiscal year (2025): must lock all 12 months cleanly without crashing
        val zeroResult = yearEndClosingUseCase.executeSafeYearEndClosing(2025, memo = "قفل سنة بلا حركات")
        assertTrue(zeroResult.closedZeroActivityOnly)
        assertNull(zeroResult.closingDoc)
        assertEquals(0L, zeroResult.netProfitTransferredMinor)
        assertEquals(12, zeroResult.closedMonthsCount)
        assertTrue(invariants.verifyAll(failFast = false).isValid)

        // 2. Duplicate closing prevention with a different idempotencyKey
        val customer = PartyEntity(id = "CUST_DUP", name = "عميل تكرار", isCustomer = true)
        db.partyDao().insertParty(customer)
        val dec1_2026 = LocalDate.of(2026, 12, 1).toEpochDay()
        val dec31_2026 = LocalDate.of(2026, 12, 31).toEpochDay()
        writer.postSalesInvoice(
            partyId = customer.id,
            fiscalYear = 2026,
            dateEpochDay = dec1_2026,
            currency = CurrencyCode.YER,
            exchangeRate = ExchangeRate.parity(CurrencyCode.YER),
            cardItems = emptyList(),
            serviceItems = listOf(SalesItemSpec("خدمة", 1, 75_000L))
        )
        writer.executeYearEndClosing(2026, dec31_2026, memo = "إقفال أول", idempotencyKey = "close_key_1")

        var duplicateThrew = false
        try {
            writer.executeYearEndClosing(2026, dec31_2026, memo = "إقفال مكرر", idempotencyKey = "close_key_2")
        } catch (e: IllegalStateException) {
            duplicateThrew = true
        }
        assertTrue("Duplicate year-end closing with a new key must be rejected", duplicateThrew)

        // 3. Owner-only RBAC verification
        assertTrue(RoleAccessPolicy.canAccessYearEndClosing(AppUserRole.NETWORK_OWNER))
        assertFalse(RoleAccessPolicy.canAccessYearEndClosing(AppUserRole.DISTRIBUTOR_AGENT))
        assertFalse(RoleAccessPolicy.canAccessYearEndClosing(AppUserRole.POS_MERCHANT))
    }

    @Test
    fun testYearEndRevaluationUsesNetworkIdentityAdenZoneAndCustomRatesOverDefaultSanaa() = runBlocking {
        // Confirm organizations table still holds default SANAA zone
        assertEquals("SANAA", db.organizationDao().getOrganizationSync()?.primaryRateZone)

        val partner = PartyEntity(id = "PARTNER_ADEN_FX", name = "شريك عدن", isPartner = true)
        val vendor = PartyEntity(id = "VENDOR_ADEN_SAR", name = "مورد سعودي عدن", isVendor = true)
        db.partyDao().insertParty(partner)
        db.partyDao().insertParty(vendor)

        val adenConfig = NetworkConfig(
            rateZone = RateZone.ADEN,
            defaultUsdRateMicros = 1_570_000_000L,
            defaultSarRateMicros = 410_000_000L
        )
        val configProvider = { adenConfig }
        val configuredRevalUseCase = PeriodicRevaluationUseCase(
            db = db,
            writer = writer,
            resolver = resolver,
            networkConfigProvider = configProvider
        )
        val configuredYearEndUseCase = YearEndClosingUseCase(
            db = db,
            writer = writer,
            invariants = invariants,
            resolver = resolver,
            partnerEquityUseCase = partnerEquityUseCase,
            networkConfigProvider = configProvider
        )

        val jun10_2026 = LocalDate.of(2026, 6, 10).toEpochDay()
        val dec31_2026 = LocalDate.of(2026, 12, 31).toEpochDay()

        // USD capital receipt: $100 @ 1,570 YER (matches saved ADEN identity rate -> 0 delta)
        writer.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = partner.id,
            treasuryId = "TR_USD_VAULT",
            fiscalYear = 2026,
            dateEpochDay = jun10_2026,
            amountOrigMinor = 10_000L,
            currency = CurrencyCode.USD,
            exchangeRate = ExchangeRate(CurrencyCode.USD, CurrencyCode.FUNCTIONAL, 1_570_000_000L),
            rateZone = RateZone.ADEN,
            notes = "رأس مال دولار عدن"
        )

        // SAR vendor purchase: 100 SAR @ 400 YER (at 410 closing rate -> liability increases 1,000 YER -> -100,000 minor loss)
        writer.postPurchaseInvoice(
            vendorPartyId = vendor.id,
            fiscalYear = 2026,
            dateEpochDay = jun10_2026,
            currency = CurrencyCode.SAR,
            exchangeRate = ExchangeRate(CurrencyCode.SAR, CurrencyCode.FUNCTIONAL, 400_000_000L),
            items = listOf(
                PurchaseItemSpec(
                    description = "اشتراك خدمة بالريال السعودي",
                    accountCode = AccountConstants.DIRECT_ISP_SERVICE_COST,
                    quantity = 1,
                    unitPriceMinor = 10_000L
                )
            ),
            rateZone = RateZone.ADEN,
            notes = "فاتورة مورد سعودي"
        )

        val overview = configuredYearEndUseCase.loadYearEndOverview(2026)
        assertEquals(RateZone.ADEN, overview.activeRateZone)
        assertEquals(1_570_000_000L, overview.activeUsdRateMicros)
        assertEquals(410_000_000L, overview.activeSarRateMicros)

        val usdTreasuryItem = overview.revaluationItems.first { it.currency == CurrencyCode.USD }
        assertEquals(1_570_000_000L, usdTreasuryItem.rateMicros)
        assertEquals("USD treasury at 1,570 must show 0 delta, not phantom SANAA loss", 0L, usdTreasuryItem.deltaMinor)

        val sarPayableItem = overview.revaluationItems.first { it.currency == CurrencyCode.SAR && it.accountCode == AccountConstants.ACCOUNTS_PAYABLE }
        assertEquals(410_000_000L, sarPayableItem.rateMicros)
        assertEquals(-100_000L, sarPayableItem.deltaMinor)

        // Execute revaluation without passing rateZone explicitly
        val postedDocs = configuredRevalUseCase.executePeriodicRevaluationRun(
            fiscalYear = 2026,
            dateEpochDay = dec31_2026
        )
        assertEquals("Only SAR payable should post a revaluation entry", 1, postedDocs.size)
        assertEquals("ADEN", postedDocs[0].rateZone)
        assertEquals(410_000_000L, postedDocs[0].exchangeRateMicros)

        val overviewAfter = configuredYearEndUseCase.loadYearEndOverview(2026)
        assertEquals(0L, overviewAfter.totalRevaluationDeltaMinor)
        assertTrue(invariants.verifyAll(failFast = false).isValid)
    }

    @Test
    fun testZeroForeignBalanceTreasuriesClearResidualLocalBalanceAccurately() = runBlocking {
        val partner = PartyEntity(id = "PARTNER_ZERO_FX", name = "شريك تصفير", isPartner = true)
        val vendor = PartyEntity(id = "VENDOR_ZERO_FX", name = "مورد تصفير", isVendor = true)
        db.partyDao().insertParty(partner)
        db.partyDao().insertParty(vendor)

        val adenConfig = NetworkConfig(
            rateZone = RateZone.ADEN,
            defaultUsdRateMicros = 1_570_000_000L,
            defaultSarRateMicros = 410_000_000L
        )
        val configProvider = { adenConfig }
        val configuredRevalUseCase = PeriodicRevaluationUseCase(
            db = db,
            writer = writer,
            resolver = resolver,
            networkConfigProvider = configProvider
        )
        val configuredYearEndUseCase = YearEndClosingUseCase(
            db = db,
            writer = writer,
            invariants = invariants,
            resolver = resolver,
            partnerEquityUseCase = partnerEquityUseCase,
            networkConfigProvider = configProvider
        )

        val jun10_2026 = LocalDate.of(2026, 6, 10).toEpochDay()
        val dec31_2026 = LocalDate.of(2026, 12, 31).toEpochDay()

        // TR_USD_VAULT: +$100 @ 1,550 (+155,000 YER), -$100 @ 1,570 (-157,000 YER) -> orig=0, base=-2,000 YER (-200,000 minor)
        writer.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = partner.id,
            treasuryId = "TR_USD_VAULT",
            fiscalYear = 2026,
            dateEpochDay = jun10_2026,
            amountOrigMinor = 10_000L,
            currency = CurrencyCode.USD,
            exchangeRate = ExchangeRate(CurrencyCode.USD, CurrencyCode.FUNCTIONAL, 1_550_000_000L),
            rateZone = RateZone.ADEN
        )
        writer.postPaymentVoucher(
            recipientPartyId = vendor.id,
            treasuryId = "TR_USD_VAULT",
            fiscalYear = 2026,
            dateEpochDay = jun10_2026,
            amountOrigMinor = 10_000L,
            currency = CurrencyCode.USD,
            exchangeRate = ExchangeRate(CurrencyCode.USD, CurrencyCode.FUNCTIONAL, 1_570_000_000L),
            paymentType = PaymentVoucherType.OPERATING_EXPENSE,
            paymentSource = PaymentSource.TREASURY,
            rateZone = RateZone.ADEN
        )

        // TR_SAR_VAULT: +100 SAR @ 420 (+42,000 YER), -100 SAR @ 410 (-41,000 YER) -> orig=0, base=+1,000 YER (+100,000 minor)
        writer.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = partner.id,
            treasuryId = "TR_SAR_VAULT",
            fiscalYear = 2026,
            dateEpochDay = jun10_2026,
            amountOrigMinor = 10_000L,
            currency = CurrencyCode.SAR,
            exchangeRate = ExchangeRate(CurrencyCode.SAR, CurrencyCode.FUNCTIONAL, 420_000_000L),
            rateZone = RateZone.ADEN
        )
        writer.postPaymentVoucher(
            recipientPartyId = vendor.id,
            treasuryId = "TR_SAR_VAULT",
            fiscalYear = 2026,
            dateEpochDay = jun10_2026,
            amountOrigMinor = 10_000L,
            currency = CurrencyCode.SAR,
            exchangeRate = ExchangeRate(CurrencyCode.SAR, CurrencyCode.FUNCTIONAL, 410_000_000L),
            paymentType = PaymentVoucherType.OPERATING_EXPENSE,
            paymentSource = PaymentSource.TREASURY,
            rateZone = RateZone.ADEN
        )

        assertEquals(0L, db.journalDao().getNetOrigBalanceForTreasury("TR_USD_VAULT", dec31_2026))
        assertEquals(-200_000L, db.journalDao().getNetDebitBalanceForTreasury("TR_USD_VAULT", dec31_2026))
        assertEquals(0L, db.journalDao().getNetOrigBalanceForTreasury("TR_SAR_VAULT", dec31_2026))
        assertEquals(100_000L, db.journalDao().getNetDebitBalanceForTreasury("TR_SAR_VAULT", dec31_2026))

        val overviewBefore = configuredYearEndUseCase.loadYearEndOverview(2026)
        val usdPreview = overviewBefore.revaluationItems.first { it.currency == CurrencyCode.USD }
        assertEquals(0L, usdPreview.foreignBalanceMinor)
        assertEquals(0L, usdPreview.marketBaseMinor)
        assertEquals(200_000L, usdPreview.deltaMinor)

        val sarPreview = overviewBefore.revaluationItems.first { it.currency == CurrencyCode.SAR }
        assertEquals(0L, sarPreview.foreignBalanceMinor)
        assertEquals(0L, sarPreview.marketBaseMinor)
        assertEquals(-100_000L, sarPreview.deltaMinor)

        // Execute revaluation: must clear both residual local balances to 0.00
        val postedDocs = configuredRevalUseCase.executePeriodicRevaluationRun(
            fiscalYear = 2026,
            dateEpochDay = dec31_2026
        )
        assertEquals(2, postedDocs.size)

        assertEquals(0L, db.journalDao().getNetOrigBalanceForTreasury("TR_USD_VAULT", dec31_2026))
        assertEquals(0L, db.journalDao().getNetDebitBalanceForTreasury("TR_USD_VAULT", dec31_2026))
        assertEquals(0L, db.journalDao().getNetOrigBalanceForTreasury("TR_SAR_VAULT", dec31_2026))
        assertEquals(0L, db.journalDao().getNetDebitBalanceForTreasury("TR_SAR_VAULT", dec31_2026))

        val overviewAfter = configuredYearEndUseCase.loadYearEndOverview(2026)
        assertTrue("Zeroed treasuries should no longer appear in revaluation preview", overviewAfter.revaluationItems.isEmpty())
        assertEquals(0L, overviewAfter.totalRevaluationDeltaMinor)

        // Re-running revaluation must be idempotent
        val rerunDocs = configuredRevalUseCase.executePeriodicRevaluationRun(
            fiscalYear = 2026,
            dateEpochDay = dec31_2026
        )
        assertTrue(rerunDocs.isEmpty())
        assertTrue(invariants.verifyAll(failFast = false).isValid)
    }

    private suspend fun assertThrowsClosedPeriod(block: suspend () -> Unit) {
        var threw = false
        var msg = ""
        try {
            block()
        } catch (e: IllegalStateException) {
            threw = true
            msg = e.message.orEmpty()
        }
        assertTrue("Expected IllegalStateException for closed fiscal period, but succeeded", threw)
        assertTrue("Expected closed period message, got: $msg", msg.contains("closed", ignoreCase = true))
    }
}
