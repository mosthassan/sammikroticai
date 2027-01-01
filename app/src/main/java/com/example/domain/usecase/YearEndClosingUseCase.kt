package com.example.domain.usecase

import com.example.core.ledger.AccountConstants
import com.example.core.ledger.DocumentStatus
import com.example.core.ledger.DocumentType
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.core.model.Money
import com.example.core.model.RateZone
import com.example.core.time.FiscalCalendar
import com.example.data.ledger.InvariantCheckResult
import com.example.data.ledger.LedgerInvariants
import com.example.data.ledger.LedgerWriter
import com.example.data.local.AppDatabase
import com.example.data.local.entity.DocumentEntity
import com.example.data.network.NetworkConfig
import java.time.LocalDate

enum class ReadinessSeverity {
    PASS,
    WARNING,
    BLOCKER
}

data class ReadinessCheckItem(
    val id: String,
    val titleAr: String,
    val detailAr: String,
    val severity: ReadinessSeverity
)

data class FiscalPeriodMonthState(
    val year: Int,
    val month: Int,
    val monthNameAr: String,
    val isClosed: Boolean,
    val closedAt: Long?
)

data class TreasurySnapshotItem(
    val treasuryId: String,
    val name: String,
    val glAccountCode: String,
    val currency: CurrencyCode,
    val origBalanceMinor: Long,
    val baseBalanceMinor: Long
)

data class PendingAssetDepreciationItem(
    val assetId: String,
    val assetName: String,
    val year: Int,
    val month: Int
)

data class CardStockSummaryItem(
    val packageId: String,
    val packageName: String,
    val remainingQty: Int
)

data class RevaluationPreviewItem(
    val labelAr: String,
    val accountCode: String,
    val currency: CurrencyCode,
    val foreignBalanceMinor: Long,
    val bookBaseMinor: Long,
    val marketBaseMinor: Long,
    val deltaMinor: Long,
    val rateMicros: Long
)

data class ClosingAccountLinePreview(
    val accountCode: String,
    val accountName: String,
    val netDebitMinor: Long
) {
    val isCreditBalance: Boolean get() = netDebitMinor < 0L
    val absoluteAmountMinor: Long get() = kotlin.math.abs(netDebitMinor)
}

data class YearEndClosingOverview(
    val fiscalYear: Int,
    val nextFiscalYear: Int,
    val yearStartEpochDay: Long,
    val yearEndEpochDay: Long,
    val availableYears: List<Int>,
    val periodStates: List<FiscalPeriodMonthState>,
    val closedMonthsCount: Int,
    val isFullyClosed: Boolean,
    val existingClosingDoc: DocumentEntity?,
    val invariantCheck: InvariantCheckResult,
    val readinessChecks: List<ReadinessCheckItem>,
    val treasuries: List<TreasurySnapshotItem>,
    val pendingDepreciationAssets: List<PendingAssetDepreciationItem>,
    val cardStocks: List<CardStockSummaryItem>,
    val totalReceivablesMinor: Long,
    val totalPayablesMinor: Long,
    val netFixedAssetsMinor: Long,
    val postYearEndEntriesCount: Int,
    val activeRateZone: RateZone,
    val activeUsdRateMicros: Long? = null,
    val activeSarRateMicros: Long? = null,
    val revaluationItems: List<RevaluationPreviewItem>,
    val totalRevaluationDeltaMinor: Long,
    val closingAccountPreviews: List<ClosingAccountLinePreview>,
    val totalClosingRevenueMinor: Long,
    val totalClosingExpenseMinor: Long,
    val simulatedNetProfitMinor: Long,
    val currentRetainedEarningsMinor: Long,
    val projectedRetainedEarningsMinor: Long,
    val partnersSummary: PartnerEquitySummary
) {
    val hasBlockers: Boolean
        get() = readinessChecks.any { it.severity == ReadinessSeverity.BLOCKER }

    val hasUnclosedNominalBalances: Boolean
        get() = closingAccountPreviews.isNotEmpty()

    val canExecuteClosing: Boolean
        get() = !isFullyClosed && !hasBlockers
}

data class YearEndClosingExecutionResult(
    val fiscalYear: Int,
    val closingDoc: DocumentEntity?,
    val closedZeroActivityOnly: Boolean,
    val netProfitTransferredMinor: Long,
    val newRetainedEarningsMinor: Long,
    val closedMonthsCount: Int
)

/**
 * Coordinates the 4-step IFRS Year-End Closing workflow and Period Lock management
 * strictly on top of existing Room v6 tables, LedgerWriter, LedgerInvariants,
 * PeriodicRevaluationUseCase, and PartnerEquityUseCase (zero schema changes).
 */
class YearEndClosingUseCase(
    private val db: AppDatabase,
    private val writer: LedgerWriter,
    private val invariants: LedgerInvariants,
    private val resolver: ExchangeRateResolver,
    private val partnerEquityUseCase: PartnerEquityUseCase,
    private val networkConfigProvider: (() -> NetworkConfig)? = null
) {

    suspend fun getAvailableRetainedEarningsMinor(asOfDateEpochDay: Long? = null): Long {
        return db.journalDao().getAccountNetCreditBaseBalanceIncludingClosingAsOf(
            AccountConstants.RETAINED_EARNINGS,
            asOfDateEpochDay
        )
    }

    suspend fun loadYearEndOverview(fiscalYear: Int): YearEndClosingOverview {
        val org = db.organizationDao().getOrganizationSync()
        val calendar = FiscalCalendar(org?.fiscalYearStartMonth ?: 1)
        val yearStart = calendar.yearStart(fiscalYear)
        val yearEnd = calendar.yearEnd(fiscalYear)
        val networkConfig = networkConfigProvider?.invoke()
        val rateZone = networkConfig?.rateZone ?: resolveDefaultRateZone(org?.primaryRateZone)
        val activeUsdRateMicros = resolveRevaluationRateOrNull(
            currency = CurrencyCode.USD,
            yearEnd = yearEnd,
            rateZone = rateZone,
            networkConfig = networkConfig
        )?.rateMicros
        val activeSarRateMicros = resolveRevaluationRateOrNull(
            currency = CurrencyCode.SAR,
            yearEnd = yearEnd,
            rateZone = rateZone,
            networkConfig = networkConfig
        )?.rateMicros

        val todayYear = com.example.core.time.AppClock.todayLocalDate().year
        val entryYears = db.journalDao().getAllEntriesSync()
            .map { calendar.fiscalYearOf(it.entryDateEpochDay) }
        val periodYears = db.fiscalPeriodDao().getAllPeriodsSync().map { it.year }
        val availableYears = (entryYears + periodYears + listOf(todayYear - 1, todayYear, todayYear + 1, fiscalYear))
            .distinct()
            .sortedDescending()

        // 1. Fiscal period states (months 1..12)
        val storedPeriods = db.fiscalPeriodDao().getAllPeriodsSync()
            .filter { it.year == fiscalYear }
            .associateBy { it.month }
        val periodStates = (1..12).map { m ->
            val p = storedPeriods[m]
            FiscalPeriodMonthState(
                year = fiscalYear,
                month = m,
                monthNameAr = ARABIC_MONTHS[m - 1],
                isClosed = p?.isClosed == true,
                closedAt = p?.closedAt
            )
        }
        val closedMonthsCount = periodStates.count { it.isClosed }
        val isFullyClosed = closedMonthsCount == 12

        val existingClosingDoc = db.documentDao()
            .getDocumentsByTypeAndYear(DocumentType.CLOSING_ENTRY.name, fiscalYear)
            .firstOrNull { it.status == DocumentStatus.POSTED.name }

        // 2. Ledger invariants verification
        val invariantCheck = invariants.verifyAll(failFast = false)

        // 3. Treasuries snapshot as of year-end
        val allTreasuries = db.treasuryDao().getAllTreasuriesSync().filter { it.isActive }
        val treasuryItems = allTreasuries.map { tr ->
            val curr = CurrencyCode.fromString(tr.currency)
            val origBal = db.journalDao().getNetOrigBalanceForTreasury(tr.id, yearEnd)
            val baseBal = db.journalDao().getNetDebitBalanceForTreasury(tr.id, yearEnd)
            TreasurySnapshotItem(
                treasuryId = tr.id,
                name = tr.name,
                glAccountCode = tr.glAccountCode,
                currency = curr,
                origBalanceMinor = origBal,
                baseBalanceMinor = baseBal
            )
        }

        // 4. Pending depreciation check for final month of the fiscal year
        val yearEndDate = LocalDate.ofEpochDay(yearEnd)
        val finalDepYear = yearEndDate.year
        val finalDepMonth = yearEndDate.monthValue
        val activeAssets = db.assetDao().getActiveAssetsUpTo(yearEnd)
        val pendingDep = mutableListOf<PendingAssetDepreciationItem>()
        for (asset in activeAssets) {
            val depreciableBase = (asset.purchaseCostMinor - asset.salvageValueMinor).coerceAtLeast(0L)
            if (asset.usefulLifeMonths > 0 && asset.accumulatedDepreciationMinor < depreciableBase) {
                val runCount = db.assetDao().countDepreciationRun(finalDepYear, finalDepMonth, asset.id)
                if (runCount == 0) {
                    pendingDep.add(
                        PendingAssetDepreciationItem(
                            assetId = asset.id,
                            assetName = asset.name,
                            year = finalDepYear,
                            month = finalDepMonth
                        )
                    )
                }
            }
        }

        // 5. Card stock summary (perpetual quantities that carry forward to next year)
        val activePackages = db.cardPackageDao().getAllPackagesSync().filter { it.isActive }
        val cardStocks = activePackages.map { pkg ->
            CardStockSummaryItem(
                packageId = pkg.id,
                packageName = pkg.name,
                remainingQty = db.cardPackageDao().getStockBalance(pkg.id)
            )
        }

        // 6. Permanent balance sheet carry-forward aggregates as of yearEnd
        val bsLines = db.journalDao().getBalanceSheetLines(yearEnd)
        var totalAr = 0L
        var totalAp = 0L
        var fixedCost = 0L
        var accumDep = 0L
        bsLines.forEach { row ->
            when (row.accountCode) {
                AccountConstants.ACCOUNTS_RECEIVABLE -> totalAr += row.netBalanceMinor
                AccountConstants.ACCOUNTS_PAYABLE -> totalAp += row.netBalanceMinor
                AccountConstants.FIXED_ASSETS_NETWORK -> fixedCost += row.netBalanceMinor
                AccountConstants.ACCUMULATED_DEPRECIATION -> accumDep += row.netBalanceMinor
            }
        }
        val netFixedAssets = fixedCost - accumDep

        // 7. Post-year-end entries count (e.g., Jan 2027 entries entered before closing 2026)
        val postYearEndEntriesCount = db.journalDao().countEntriesAfterDate(yearEnd)

        // 8. IAS 21 Foreign Currency Revaluation Preview (strictly monetary accounts: 1101/1102, 1201, 2101)
        val revalItems = buildRevaluationPreview(
            yearEnd = yearEnd,
            rateZone = rateZone,
            treasuries = treasuryItems,
            networkConfig = networkConfig
        )
        val totalRevalDelta = revalItems.sumOf { it.deltaMinor }

        // 9. Nominal accounts (4xxx/5xxx) closing simulation strictly up to yearEnd
        val allAccounts = db.accountDao().getAllAccountsSync()
        val closingPreviews = mutableListOf<ClosingAccountLinePreview>()
        var totalClosingRevenue = 0L
        var totalClosingExpense = 0L

        allAccounts.filter { it.code.startsWith("4") || it.code.startsWith("5") }.forEach { acc ->
            val netDebit = db.journalDao().getNetDebitBalanceForAccountAsOf(acc.code, yearEnd)
            if (netDebit != 0L) {
                closingPreviews.add(
                    ClosingAccountLinePreview(
                        accountCode = acc.code,
                        accountName = acc.name,
                        netDebitMinor = netDebit
                    )
                )
                if (netDebit < 0L) {
                    totalClosingRevenue += (-netDebit)
                } else {
                    totalClosingExpense += netDebit
                }
            }
        }
        val simulatedNetProfit = totalClosingRevenue - totalClosingExpense

        val currentRetainedEarnings = getAvailableRetainedEarningsMinor(yearEnd)
        val projectedRetainedEarnings = currentRetainedEarnings + simulatedNetProfit

        // 10. Readiness checklist
        val checks = buildList {
            if (invariantCheck.isValid) {
                add(
                    ReadinessCheckItem(
                        id = "invariants",
                        titleAr = "توازن ميزان المراجعة والمعادلة المحاسبية",
                        detailAr = "جميع القيود متزنة (${invariantCheck.totalEntriesChecked} قيد) وحسابات المراقبة مطابقة 100%.",
                        severity = ReadinessSeverity.PASS
                    )
                )
            } else {
                add(
                    ReadinessCheckItem(
                        id = "invariants",
                        titleAr = "خلل في اتزان دفتر الأستاذ",
                        detailAr = invariantCheck.violations.firstOrNull()?.description
                            ?: "يرجى مراجعة سجل التدقيق قبل تنفيذ الإقفال.",
                        severity = ReadinessSeverity.BLOCKER
                    )
                )
            }

            val finalPeriodClosed = periodStates.lastOrNull()?.isClosed == true
            if (existingClosingDoc != null || isFullyClosed) {
                add(
                    ReadinessCheckItem(
                        id = "already_closed",
                        titleAr = "حالة إقفال السنة المالية $fiscalYear",
                        detailAr = if (existingClosingDoc != null) {
                            "السنة المالية مقفلة مسبقاً بسند إقفال #${existingClosingDoc.docNumber}."
                        } else {
                            "جميع الأشهر الـ 12 للسنة المالية $fiscalYear مقفلة بالفعل."
                        },
                        severity = ReadinessSeverity.PASS
                    )
                )
            } else if (finalPeriodClosed) {
                add(
                    ReadinessCheckItem(
                        id = "december_locked",
                        titleAr = "الشهر الأخير من السنة مقفل يدوياً",
                        detailAr = "يجب فتح شهر ${ARABIC_MONTHS[finalDepMonth - 1]} مؤقتاً لترحيل قيد الإقفال السنوي ثم سيُقفل تلقائياً.",
                        severity = ReadinessSeverity.BLOCKER
                    )
                )
            }

            if (pendingDep.isEmpty()) {
                add(
                    ReadinessCheckItem(
                        id = "depreciation",
                        titleAr = "إهلاك الأصول الثابتة",
                        detailAr = if (activeAssets.isEmpty()) {
                            "لا توجد أصول ثابتة نشطة تتطلب إهلاكاً."
                        } else {
                            "تم ترحيل إهلاك جميع الأصول النشطة حتى نهاية السنة."
                        },
                        severity = ReadinessSeverity.PASS
                    )
                )
            } else {
                add(
                    ReadinessCheckItem(
                        id = "depreciation",
                        titleAr = "أصول ثابتة بانتظار الإهلاك (${pendingDep.size})",
                        detailAr = "يوجد ${pendingDep.size} أصل نشط لم يُرحّل له إهلاك شهر ${ARABIC_MONTHS[finalDepMonth - 1]} $finalDepYear.",
                        severity = ReadinessSeverity.WARNING
                    )
                )
            }

            val nonZeroRevalCount = revalItems.count { it.deltaMinor != 0L }
            if (nonZeroRevalCount > 0) {
                add(
                    ReadinessCheckItem(
                        id = "revaluation",
                        titleAr = "فروق إعادة تقييم العملات الأجنبية ($nonZeroRevalCount بند)",
                        detailAr = "يُوصى بتنفيذ إعادة تقييم IAS 21 في الخطوة 2 قبل ترحيل النتيجة (صافي الأثر المتوقع: ${Money(totalRevalDelta, CurrencyCode.FUNCTIONAL).format()}).",
                        severity = ReadinessSeverity.WARNING
                    )
                )
            } else {
                add(
                    ReadinessCheckItem(
                        id = "revaluation",
                        titleAr = "مطابقة العملات الأجنبية (IAS 21)",
                        detailAr = "لا توجد فروق إعادة تقييم معلقة بالعملات الأجنبية.",
                        severity = ReadinessSeverity.PASS
                    )
                )
            }

            if (postYearEndEntriesCount > 0) {
                add(
                    ReadinessCheckItem(
                        id = "post_year_entries",
                        titleAr = "توجد قيود مسجّلة في السنة الجديدة (${fiscalYear + 1})",
                        detailAr = "تم رصد $postYearEndEntriesCount قيد بعد نهاية $fiscalYear. سيعزل قيد الإقفال أرصدة $fiscalYear فقط ولن يمس حركات ${fiscalYear + 1}.",
                        severity = ReadinessSeverity.WARNING
                    )
                )
            }
        }

        val partnersSummary = partnerEquityUseCase.getEquitySummary()

        return YearEndClosingOverview(
            fiscalYear = fiscalYear,
            nextFiscalYear = fiscalYear + 1,
            yearStartEpochDay = yearStart,
            yearEndEpochDay = yearEnd,
            availableYears = availableYears,
            periodStates = periodStates,
            closedMonthsCount = closedMonthsCount,
            isFullyClosed = isFullyClosed,
            existingClosingDoc = existingClosingDoc,
            invariantCheck = invariantCheck,
            readinessChecks = checks,
            treasuries = treasuryItems,
            pendingDepreciationAssets = pendingDep,
            cardStocks = cardStocks,
            totalReceivablesMinor = totalAr,
            totalPayablesMinor = totalAp,
            netFixedAssetsMinor = netFixedAssets,
            postYearEndEntriesCount = postYearEndEntriesCount,
            activeRateZone = rateZone,
            activeUsdRateMicros = activeUsdRateMicros,
            activeSarRateMicros = activeSarRateMicros,
            revaluationItems = revalItems,
            totalRevaluationDeltaMinor = totalRevalDelta,
            closingAccountPreviews = closingPreviews,
            totalClosingRevenueMinor = totalClosingRevenue,
            totalClosingExpenseMinor = totalClosingExpense,
            simulatedNetProfitMinor = simulatedNetProfit,
            currentRetainedEarningsMinor = currentRetainedEarnings,
            projectedRetainedEarningsMinor = projectedRetainedEarnings,
            partnersSummary = partnersSummary
        )
    }

    /**
     * Executes Year-End Closing safely:
     * - If nominal accounts (4xxx/5xxx) up to yearEnd have non-zero balances, posts a balanced CLOSING entry
     *   transferring net profit/loss to Retained Earnings (3301) and locks all 12 periods.
     * - If all nominal accounts are already zero (zero-activity year), locks all 12 periods cleanly with audit trail.
     */
    suspend fun executeSafeYearEndClosing(
        fiscalYear: Int,
        memo: String = "",
        idempotencyKey: String? = null
    ): YearEndClosingExecutionResult {
        val org = db.organizationDao().getOrganizationSync()
        val calendar = FiscalCalendar(org?.fiscalYearStartMonth ?: 1)
        val yearEnd = calendar.yearEnd(fiscalYear)

        val inv = invariants.verifyAll(failFast = false)
        require(inv.isValid) {
            "لا يمكن تنفيذ الإقفال السنوي لوجود خلل في اتزان القيود: ${inv.violations.firstOrNull()?.description ?: ""}"
        }

        val allAccounts = db.accountDao().getAllAccountsSync()
        var totalRev = 0L
        var totalExp = 0L
        var hasOpenNominal = false
        allAccounts.filter { it.code.startsWith("4") || it.code.startsWith("5") }.forEach { acc ->
            val netDebit = db.journalDao().getNetDebitBalanceForAccountAsOf(acc.code, yearEnd)
            if (netDebit != 0L) {
                hasOpenNominal = true
                if (netDebit < 0L) totalRev += (-netDebit) else totalExp += netDebit
            }
        }
        val netProfit = totalRev - totalExp

        val effectiveMemo = memo.trim().ifBlank { "قيد إقفال سنوي للسنة المالية $fiscalYear" }
        val doc: DocumentEntity?
        val zeroActivityOnly: Boolean

        if (hasOpenNominal) {
            doc = writer.executeYearEndClosing(
                fiscalYear = fiscalYear,
                closingDateEpochDay = yearEnd,
                memo = effectiveMemo,
                idempotencyKey = idempotencyKey ?: "wizard_close_fy_$fiscalYear"
            )
            zeroActivityOnly = false
        } else {
            writer.closeFiscalYearPeriodsOnly(
                fiscalYear = fiscalYear,
                closingDateEpochDay = yearEnd,
                memo = effectiveMemo
            )
            doc = null
            zeroActivityOnly = true
        }

        val newRetained = getAvailableRetainedEarningsMinor(yearEnd)
        val closedCount = db.fiscalPeriodDao().getClosedPeriods().count { it.year == fiscalYear }

        return YearEndClosingExecutionResult(
            fiscalYear = fiscalYear,
            closingDoc = doc,
            closedZeroActivityOnly = zeroActivityOnly,
            netProfitTransferredMinor = netProfit,
            newRetainedEarningsMinor = newRetained,
            closedMonthsCount = closedCount
        )
    }

    /**
     * Runs missing monthly depreciation for the final month of [fiscalYear] for all active assets.
     */
    suspend fun runRemainingDepreciationForYear(fiscalYear: Int): Int {
        val org = db.organizationDao().getOrganizationSync()
        val calendar = FiscalCalendar(org?.fiscalYearStartMonth ?: 1)
        val yearEnd = calendar.yearEnd(fiscalYear)
        val endDate = LocalDate.ofEpochDay(yearEnd)
        val assets = db.assetDao().getActiveAssetsUpTo(yearEnd)
        var count = 0
        for (asset in assets) {
            val depreciableBase = (asset.purchaseCostMinor - asset.salvageValueMinor).coerceAtLeast(0L)
            if (asset.usefulLifeMonths > 0 && asset.accumulatedDepreciationMinor < depreciableBase) {
                val posted = writer.runMonthlyDepreciation(
                    assetId = asset.id,
                    periodYear = endDate.year,
                    periodMonth = endDate.monthValue,
                    dateEpochDay = yearEnd
                )
                if (posted) count++
            }
        }
        return count
    }

    suspend fun setMonthPeriodClosed(
        year: Int,
        month: Int,
        isClosed: Boolean,
        reason: String = ""
    ) {
        writer.setFiscalPeriodClosed(year, month, isClosed, reason)
    }

    private suspend fun buildRevaluationPreview(
        yearEnd: Long,
        rateZone: RateZone,
        treasuries: List<TreasurySnapshotItem>,
        networkConfig: NetworkConfig?
    ): List<RevaluationPreviewItem> {
        val result = mutableListOf<RevaluationPreviewItem>()
        val partiesById = db.partyDao().getAllPartiesSync().associateBy { it.id }

        // 1. Foreign Treasuries (1101 / 1102)
        for (tr in treasuries) {
            if (tr.currency != CurrencyCode.FUNCTIONAL && (tr.origBalanceMinor != 0L || tr.baseBalanceMinor != 0L)) {
                val rate = resolveRevaluationRateOrNull(tr.currency, yearEnd, rateZone, networkConfig) ?: continue
                val marketBase = rate.convert(tr.origBalanceMinor)
                val delta = marketBase - tr.baseBalanceMinor
                result.add(
                    RevaluationPreviewItem(
                        labelAr = "صندوق: ${tr.name}",
                        accountCode = tr.glAccountCode,
                        currency = tr.currency,
                        foreignBalanceMinor = tr.origBalanceMinor,
                        bookBaseMinor = tr.baseBalanceMinor,
                        marketBaseMinor = marketBase,
                        deltaMinor = delta,
                        rateMicros = rate.rateMicros
                    )
                )
            }
        }

        // 2. Foreign Receivables (1201)
        val foreignAr = db.journalDao().getPartiesWithForeignBalance(AccountConstants.ACCOUNTS_RECEIVABLE, yearEnd)
        for (item in foreignAr) {
            val curr = CurrencyCode.fromString(item.currency)
            if (curr == CurrencyCode.FUNCTIONAL) continue
            val orig = db.journalDao().getPartyReceivableOrigBalance(item.partyId, curr.name, yearEnd)
            if (orig == 0L) continue
            val bookBase = db.journalDao().getPartyReceivableBaseBalanceByCurrency(item.partyId, curr.name, yearEnd)
            val rate = resolveRevaluationRateOrNull(curr, yearEnd, rateZone, networkConfig) ?: continue
            val marketBase = rate.convert(orig)
            val delta = marketBase - bookBase
            val partyName = partiesById[item.partyId]?.name ?: item.partyId
            result.add(
                RevaluationPreviewItem(
                    labelAr = "ذمة عميل/وكيل: $partyName",
                    accountCode = AccountConstants.ACCOUNTS_RECEIVABLE,
                    currency = curr,
                    foreignBalanceMinor = orig,
                    bookBaseMinor = bookBase,
                    marketBaseMinor = marketBase,
                    deltaMinor = delta,
                    rateMicros = rate.rateMicros
                )
            )
        }

        // 3. Foreign Payables (2101)
        val foreignAp = db.journalDao().getPartiesWithForeignBalance(AccountConstants.ACCOUNTS_PAYABLE, yearEnd)
        for (item in foreignAp) {
            val curr = CurrencyCode.fromString(item.currency)
            if (curr == CurrencyCode.FUNCTIONAL) continue
            val orig = db.journalDao().getPartyPayableOrigBalance(item.partyId, curr.name, yearEnd)
            if (orig == 0L) continue
            val bookBase = db.journalDao().getPartyPayableBaseBalanceByCurrency(item.partyId, curr.name, yearEnd)
            val rate = resolveRevaluationRateOrNull(curr, yearEnd, rateZone, networkConfig) ?: continue
            val marketBase = rate.convert(orig)
            // For liabilities: gain if book > market, loss if market > book (matches LedgerWriter)
            val delta = bookBase - marketBase
            val partyName = partiesById[item.partyId]?.name ?: item.partyId
            result.add(
                RevaluationPreviewItem(
                    labelAr = "ذمة مورد: $partyName",
                    accountCode = AccountConstants.ACCOUNTS_PAYABLE,
                    currency = curr,
                    foreignBalanceMinor = orig,
                    bookBaseMinor = bookBase,
                    marketBaseMinor = marketBase,
                    deltaMinor = delta,
                    rateMicros = rate.rateMicros
                )
            )
        }

        return result
    }

    private suspend fun resolveRevaluationRateOrNull(
        currency: CurrencyCode,
        yearEnd: Long,
        rateZone: RateZone,
        networkConfig: NetworkConfig?
    ): ExchangeRate? {
        if (currency == CurrencyCode.FUNCTIONAL) {
            return ExchangeRate.parity(CurrencyCode.FUNCTIONAL)
        }
        if (networkConfig != null) {
            val configuredMicros = when (currency) {
                CurrencyCode.USD -> networkConfig.defaultUsdRateMicros
                CurrencyCode.SAR -> networkConfig.defaultSarRateMicros
                else -> 0L
            }
            if (configuredMicros > 0L) {
                return ExchangeRate(
                    fromCurrency = currency,
                    toCurrency = CurrencyCode.FUNCTIONAL,
                    rateMicros = configuredMicros
                )
            }
        }
        return resolver.resolveOrNull(currency, yearEnd, rateZone)
    }

    private fun resolveDefaultRateZone(zoneStr: String?): RateZone {
        return zoneStr?.let {
            runCatching { RateZone.valueOf(it) }.getOrDefault(RateZone.SANAA)
        } ?: RateZone.SANAA
    }

    companion object {
        val ARABIC_MONTHS = listOf(
            "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
            "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
        )
    }
}
