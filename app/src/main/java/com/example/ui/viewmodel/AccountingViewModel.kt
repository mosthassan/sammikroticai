package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.example.core.ledger.AccountConstants
import com.example.core.model.CurrencyCode
import com.example.core.model.EquityShareMode
import com.example.core.model.ExchangeRate
import com.example.core.model.RateSource
import com.example.core.model.RateZone
import com.example.core.model.SignificantRateChangeException
import com.example.core.model.UuidUtils
import com.example.core.time.AppClock
import com.example.core.time.FiscalCalendar
import com.example.data.ledger.InKindAssetItem
import com.example.data.ledger.InvoiceAllocationSpec
import com.example.data.ledger.LedgerWriter
import com.example.data.ledger.PaymentVoucherType
import com.example.data.ledger.PurchaseItemSpec
import com.example.data.ledger.SalesItemSpec
import com.example.data.local.AppDatabase
import com.example.data.local.dao.AccountBalanceRow
import com.example.data.local.entity.AccountEntity
import com.example.data.local.entity.AllocationEntity
import com.example.data.local.entity.AssetEntity
import com.example.data.local.entity.CardPackageEntity
import com.example.data.local.entity.CurrencyRateEntity
import com.example.data.local.entity.DocumentEntity
import com.example.data.local.entity.DocumentItemEntity
import com.example.data.local.entity.FiscalPeriodEntity
import com.example.data.local.entity.OrganizationEntity
import com.example.data.local.entity.PartyEntity
import com.example.data.local.entity.StockMovementEntity
import com.example.data.local.entity.TreasuryAccountEntity
import com.example.data.repository.AccountingRepository
import com.example.domain.subscription.SubscriptionLimits
import com.example.domain.usecase.BatchImportUseCase
import com.example.domain.usecase.ExchangeRateResolver
import com.example.domain.usecase.ImportBatchReport
import com.example.domain.usecase.PartnerEquityUseCase
import com.example.domain.usecase.PeriodicRevaluationUseCase
import com.example.domain.usecase.YearEndClosingExecutionResult
import com.example.domain.usecase.YearEndClosingOverview
import com.example.domain.usecase.YearEndClosingUseCase
import com.example.util.DataJsonHelper
import com.example.util.LicenseManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * Specialized ViewModel responsible for:
 * - Double-entry IFRS journal postings (Sales, Purchases, Receipts, Payments, Credit Notes,
 *   Treasury Transfers, FX Exchanges, Partner Capital & Profit Distribution, Depreciation,
 *   Asset Disposal, Reversals/Voids, Year-End Closing, Periodic Revaluation)
 * - Treasuries/Cashboxes, Parties, Card Packages, Fiscal Periods & Exchange Rate management
 * - Batch invoice/party/purchase imports
 */
class AccountingViewModel(
    application: Application,
    private val db: AppDatabase = AppDatabase.getInstance(application),
    private val repository: AccountingRepository = AccountingRepository(db),
    private val writer: LedgerWriter = repository.ledgerWriter,
    private val licenseManager: LicenseManager = LicenseManager.getInstance(application),
    private val networkRepository: com.example.data.network.NetworkRepository? = null,
    val batchImportUseCase: BatchImportUseCase = BatchImportUseCase(db, writer),
    val exchangeRateResolver: ExchangeRateResolver = ExchangeRateResolver(db),
    val partnerEquityUseCase: PartnerEquityUseCase = PartnerEquityUseCase(db, writer),
    val periodicRevaluationUseCase: PeriodicRevaluationUseCase = PeriodicRevaluationUseCase(
        db = db,
        writer = writer,
        resolver = exchangeRateResolver,
        networkConfigProvider = networkRepository?.let { repo -> { repo.config.value } }
    ),
    val yearEndClosingUseCase: YearEndClosingUseCase = YearEndClosingUseCase(
        db = db,
        writer = writer,
        invariants = repository.invariants,
        resolver = exchangeRateResolver,
        partnerEquityUseCase = partnerEquityUseCase,
        networkConfigProvider = networkRepository?.let { repo -> { repo.config.value } }
    ),
    private val onRefreshDashboard: () -> Unit = {},
    private val onCheckLowStockNotifications: () -> Unit = {},
    private val onPublishPosPortalSnapshot: (String) -> Unit = {},
    private val sharedUserMessage: MutableSharedFlow<String> = MutableSharedFlow(extraBufferCapacity = 16),
    private val externalScope: CoroutineScope? = null
) : AndroidViewModel(application) {

    private val workScope: CoroutineScope
        get() = externalScope ?: viewModelScope

    val organization: StateFlow<OrganizationEntity?> = db.organizationDao().getOrganizationFlow()
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), null)

    val allRates: StateFlow<List<CurrencyRateEntity>> = db.currencyRateDao().getAllRatesFlow()
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allParties: StateFlow<List<PartyEntity>> = repository.allParties
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allPartners: StateFlow<List<PartyEntity>> = db.partyDao().getPartnersFlow()
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allPackages: StateFlow<List<CardPackageEntity>> = repository.allPackages
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allTreasuries: StateFlow<List<TreasuryAccountEntity>> = repository.allTreasuries
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allDocuments: StateFlow<List<DocumentEntity>> = repository.allDocuments
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allAllocations: StateFlow<List<AllocationEntity>> = db.allocationDao().getAllActiveAllocationsFlow()
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allAssets: StateFlow<List<AssetEntity>> = repository.allAssets
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allPeriods: StateFlow<List<FiscalPeriodEntity>> = db.fiscalPeriodDao().getAllPeriodsFlow()
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allStockMovements: StateFlow<List<StockMovementEntity>> = db.cardPackageDao().getAllStockMovementsFlow()
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val trialBalance: StateFlow<List<AccountBalanceRow>> = repository.trialBalance
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allAccounts: StateFlow<List<AccountEntity>> = repository.allAccounts
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val totalActiveInvoicesCount: StateFlow<Int> = db.documentDao().countActiveInvoicesFlow()
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), 0)

    val monthlyActiveInvoicesCount: StateFlow<Int> = db.documentDao()
        .countActiveInvoicesSinceFlow(currentMonthStartEpochDay())
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), 0)

    val showSubscriptionLimitDialog = MutableStateFlow(false)
    val subscriptionLimitReason = MutableStateFlow("INVOICE")

    private val _yearEndOverview = MutableStateFlow<YearEndClosingOverview?>(null)
    val yearEndOverview: StateFlow<YearEndClosingOverview?> = _yearEndOverview

    private val _isYearEndBusy = MutableStateFlow(false)
    val isYearEndBusy: StateFlow<Boolean> = _isYearEndBusy

    private val _lastClosingResult = MutableStateFlow<YearEndClosingExecutionResult?>(null)
    val lastClosingResult: StateFlow<YearEndClosingExecutionResult?> = _lastClosingResult

    private val _retainedEarningsBalanceMinor = MutableStateFlow(0L)
    val retainedEarningsBalanceMinor: StateFlow<Long> = _retainedEarningsBalanceMinor

    fun dismissSubscriptionLimitDialog() {
        showSubscriptionLimitDialog.value = false
    }

    private fun currentMonthStartEpochDay(): Long {
        return LocalDate.now().withDayOfMonth(1).toEpochDay()
    }

    private fun getLocalNow(): LocalDate {
        return AppClock.todayLocalDate()
    }

    fun postQuickSale(
        partyId: String,
        packageId: String?,
        description: String,
        quantity: Int,
        unitPriceMinor: Long,
        cashPaidMinor: Long,
        treasuryId: String,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_qsale_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val monthlyInvoices = db.documentDao().countActiveInvoicesSince(currentMonthStartEpochDay())
                if (!licenseManager.canCreateInvoice(monthlyInvoices)) {
                    subscriptionLimitReason.value = "INVOICE"
                    sharedUserMessage.emit(SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR)
                    showSubscriptionLimitDialog.value = true
                    return@launch
                }
                val now = getLocalNow()
                writer.postQuickSale(
                    partyId = partyId,
                    packageId = packageId,
                    description = description,
                    quantity = quantity,
                    unitPriceMinor = unitPriceMinor,
                    cashPaidMinor = cashPaidMinor,
                    treasuryId = treasuryId,
                    fiscalYear = now.year,
                    dateEpochDay = now.toEpochDay(),
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تم تسجيل البيع السريع وترحيله بنجاح")
                onRefreshDashboard()
                onPublishPosPortalSnapshot(partyId)
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("خطأ في البيع السريع: ${e.message}")
            }
        }
    }

    fun postSalesInvoice(
        partyId: String,
        cardItems: List<SalesItemSpec>,
        serviceItems: List<SalesItemSpec>,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        notes: String,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_sinv_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val monthlyInvoices = db.documentDao().countActiveInvoicesSince(currentMonthStartEpochDay())
                if (!licenseManager.canCreateInvoice(monthlyInvoices)) {
                    subscriptionLimitReason.value = "INVOICE"
                    sharedUserMessage.emit(SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR)
                    showSubscriptionLimitDialog.value = true
                    return@launch
                }
                val now = getLocalNow()
                writer.postSalesInvoice(
                    partyId = partyId,
                    fiscalYear = now.year,
                    dateEpochDay = now.toEpochDay(),
                    currency = currency,
                    exchangeRate = exchangeRate,
                    cardItems = cardItems,
                    serviceItems = serviceItems,
                    notes = notes,
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تم ترحيل فاتورة المبيعات بنجاح")
                onRefreshDashboard()
                onCheckLowStockNotifications()
                onPublishPosPortalSnapshot(partyId)
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل إصدار الفاتورة: ${e.message}")
            }
        }
    }

    fun postSalesInvoiceWithSettlement(
        partyId: String,
        cardItems: List<SalesItemSpec>,
        serviceItems: List<SalesItemSpec> = emptyList(),
        currency: CurrencyCode = CurrencyCode.YER,
        exchangeRate: ExchangeRate = ExchangeRate.parity(CurrencyCode.YER),
        cashPaidMinor: Long = 0L,
        treasuryId: String = "TR_MAIN_YER",
        notes: String = "",
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_sinvs_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val monthlyInvoices = db.documentDao().countActiveInvoicesSince(currentMonthStartEpochDay())
                if (!licenseManager.canCreateInvoice(monthlyInvoices)) {
                    subscriptionLimitReason.value = "INVOICE"
                    sharedUserMessage.emit(SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR)
                    showSubscriptionLimitDialog.value = true
                    return@launch
                }
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()
                db.withTransaction {
                    val doc = writer.postSalesInvoice(
                        partyId = partyId,
                        fiscalYear = fiscalYear,
                        dateEpochDay = today,
                        currency = currency,
                        exchangeRate = exchangeRate,
                        cardItems = cardItems,
                        serviceItems = serviceItems,
                        notes = notes,
                        idempotencyKey = "${opKey}_inv"
                    )
                    if (cashPaidMinor > 0L) {
                        val allocAmount = minOf(cashPaidMinor, doc.totalMinor)
                        writer.postCustomerReceipt(
                            partyId = partyId,
                            treasuryId = treasuryId,
                            fiscalYear = fiscalYear,
                            dateEpochDay = today,
                            amountOrigMinor = cashPaidMinor,
                            currency = currency,
                            exchangeRate = exchangeRate,
                            allocations = listOf(InvoiceAllocationSpec(doc.id, allocAmount)),
                            notes = "سند قبض سداد/دفعة مقدمة لفاتورة مبيعات #${doc.docNumber}",
                            idempotencyKey = "${opKey}_rcv"
                        )
                    }
                }
                sharedUserMessage.emit("تم إصدار الفاتورة وخصم المخزن بنجاح")
                onRefreshDashboard()
                onCheckLowStockNotifications()
                onPublishPosPortalSnapshot(partyId)
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل إصدار الفاتورة: ${e.message}")
            }
        }
    }

    fun getCustomerReceivableBalances(onResult: (Map<String, Long>) -> Unit) {
        workScope.launch {
            try {
                val rows = db.journalDao().getPartyBalancesForControlAccount(AccountConstants.ACCOUNTS_RECEIVABLE)
                val map = rows.associate { it.partyId to (it.totalDebitMinor - it.totalCreditMinor) }
                onResult(map)
            } catch (_: Exception) {
                onResult(emptyMap())
            }
        }
    }

    fun postCustomerReceipt(
        partyId: String,
        treasuryId: String,
        amountOrigMinor: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        allocations: List<InvoiceAllocationSpec>,
        notes: String,
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null,
        onError: (String) -> Unit = {},
        onDocumentCreated: (DocumentEntity) -> Unit = {},
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_rcpt_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val now = getLocalNow()
                val createdDoc = writer.postCustomerReceipt(
                    partyId = partyId,
                    treasuryId = treasuryId,
                    fiscalYear = now.year,
                    dateEpochDay = now.toEpochDay(),
                    amountOrigMinor = amountOrigMinor,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    allocations = allocations,
                    notes = notes,
                    rateZone = rateZone,
                    rateSource = rateSource,
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تم ترحيل سند القبض وتخصيصه بنجاح")
                onRefreshDashboard()
                onPublishPosPortalSnapshot(partyId)
                onDocumentCreated(createdDoc)
                onSuccess()
            } catch (e: Exception) {
                val msg = e.message ?: "فشل تسجيل سند القبض"
                sharedUserMessage.emit("فشل تسجيل سند القبض: $msg")
                onError(msg)
            }
        }
    }

    fun postPaymentVoucher(
        recipientPartyId: String,
        treasuryId: String,
        amountOrigMinor: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        paymentType: PaymentVoucherType,
        customExpenseCode: String? = null,
        invoiceAllocations: List<InvoiceAllocationSpec> = emptyList(),
        notes: String,
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null,
        onError: (String) -> Unit = {},
        onDocumentCreated: (DocumentEntity) -> Unit = {},
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_pmt_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val now = getLocalNow()
                val createdDoc = writer.postPaymentVoucher(
                    recipientPartyId = recipientPartyId,
                    treasuryId = treasuryId,
                    fiscalYear = now.year,
                    dateEpochDay = now.toEpochDay(),
                    amountOrigMinor = amountOrigMinor,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    paymentType = paymentType,
                    customExpenseCode = customExpenseCode,
                    invoiceAllocations = invoiceAllocations,
                    notes = notes,
                    rateZone = rateZone,
                    rateSource = rateSource,
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تم ترحيل سند الصرف بنجاح")
                onRefreshDashboard()
                onDocumentCreated(createdDoc)
                onSuccess()
            } catch (e: Exception) {
                val msg = e.message ?: "فشل تسجيل سند الصرف"
                sharedUserMessage.emit("فشل تسجيل سند الصرف: $msg")
                onError(msg)
            }
        }
    }

    fun postCurrencyExchange(
        sourceTreasuryId: String,
        sourceAmountOrigMinor: Long,
        destTreasuryId: String,
        destAmountOrigMinor: Long,
        notes: String,
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null,
        onError: (String) -> Unit = {},
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_fx_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val sourceTreasury = db.treasuryDao().getTreasuryById(sourceTreasuryId) ?: error("Source not found")
                val destTreasury = db.treasuryDao().getTreasuryById(destTreasuryId) ?: error("Dest not found")

                if (sourceTreasury.currency == destTreasury.currency) {
                    val sharedCurrency = CurrencyCode.fromString(sourceTreasury.currency)
                    val todayEpochDay = AppClock.todayEpochDay()
                    val rate = if (sharedCurrency == CurrencyCode.FUNCTIONAL) {
                        ExchangeRate.parity(sharedCurrency)
                    } else {
                        exchangeRateResolver.resolve(
                            currency = sharedCurrency,
                            dateEpochDay = todayEpochDay,
                            zone = rateZone
                        )
                    }
                    writer.postTreasuryTransfer(
                        sourceTreasuryId = sourceTreasuryId,
                        sourceAmountOrigMinor = sourceAmountOrigMinor,
                        sourceCurrency = sharedCurrency,
                        sourceRate = rate,
                        destTreasuryId = destTreasuryId,
                        destAmountOrigMinor = destAmountOrigMinor,
                        destCurrency = sharedCurrency,
                        destRate = rate,
                        fiscalYear = FiscalCalendar.DEFAULT.fiscalYearOf(todayEpochDay),
                        dateEpochDay = todayEpochDay,
                        notes = notes,
                        rateZone = rateZone,
                        rateSource = rateSource,
                        idempotencyKey = opKey
                    )
                } else {
                    writer.postCurrencyExchange(
                        sourceTreasuryId = sourceTreasuryId,
                        sourceAmountOrigMinor = sourceAmountOrigMinor,
                        destTreasuryId = destTreasuryId,
                        destAmountOrigMinor = destAmountOrigMinor,
                        fiscalYear = FiscalCalendar.DEFAULT.fiscalYearOf(AppClock.todayEpochDay()),
                        dateEpochDay = AppClock.todayEpochDay(),
                        notes = notes,
                        rateZone = rateZone,
                        rateSource = rateSource,
                        idempotencyKey = opKey
                    )
                }
                sharedUserMessage.emit("تم ترحيل العملية بنجاح")
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                val msg = e.message ?: "فشل مصارفة / تحويل العملة"
                sharedUserMessage.emit("فشل العملية: $msg")
                onError(msg)
            }
        }
    }

    fun postCurrencyExchange(
        sourceTreasuryId: String,
        sourceAmountOrigMinor: Long,
        destTreasuryId: String,
        destAmountOrigMinor: Long,
        notes: String,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_ex_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val now = getLocalNow()
                writer.postCurrencyExchange(
                    sourceTreasuryId = sourceTreasuryId,
                    sourceAmountOrigMinor = sourceAmountOrigMinor,
                    destTreasuryId = destTreasuryId,
                    destAmountOrigMinor = destAmountOrigMinor,
                    fiscalYear = now.year,
                    dateEpochDay = now.toEpochDay(),
                    notes = notes,
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تمت مصارفة العملات بنجاح")
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشلت المصارفة: ${e.message}")
            }
        }
    }

    fun postCapitalReceipt(
        partnerPartyId: String,
        treasuryId: String,
        amountOrigMinor: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        notes: String,
        rateZone: RateZone = RateZone.DEFAULT,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_cap_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val now = AppClock.todayLocalDate()
                writer.postCapitalReceipt(
                    targetAccountCode = AccountConstants.CAPITAL,
                    partnerPartyId = partnerPartyId,
                    treasuryId = treasuryId,
                    fiscalYear = now.year,
                    dateEpochDay = now.toEpochDay(),
                    amountOrigMinor = amountOrigMinor,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    notes = notes,
                    rateZone = rateZone,
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تم تسجيل سند مساهمة رأس المال بنجاح")
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تسجيل سند المساهمة: ${e.message}")
            }
        }
    }

    fun postInKindCapitalContribution(
        partnerPartyId: String,
        assetName: String,
        amountOrigMinor: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        usefulLifeMonths: Int,
        notes: String,
        rateZone: RateZone = RateZone.DEFAULT,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_ikcap_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val now = AppClock.todayLocalDate()
                writer.postInKindCapitalContribution(
                    partnerPartyId = partnerPartyId,
                    assetName = assetName,
                    fiscalYear = now.year,
                    dateEpochDay = now.toEpochDay(),
                    amountOrigMinor = amountOrigMinor,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    usefulLifeMonths = usefulLifeMonths,
                    notes = notes,
                    rateZone = rateZone,
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تم ترحيل المساهمة العينية وقيد الأصل الثابت بنجاح")
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تسجيل المساهمة العينية: ${e.message}")
            }
        }
    }

    fun postMultiAssetInKindCapitalContribution(
        partnerPartyId: String,
        assets: List<InKindAssetItem>,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        notes: String,
        rateZone: RateZone = RateZone.DEFAULT,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_mikcap_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val now = AppClock.todayLocalDate()
                writer.postMultiAssetInKindCapitalContribution(
                    partnerPartyId = partnerPartyId,
                    assets = assets,
                    fiscalYear = now.year,
                    dateEpochDay = now.toEpochDay(),
                    currency = currency,
                    exchangeRate = exchangeRate,
                    notes = notes,
                    rateZone = rateZone,
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تم ترحيل سند المساهمة العينية متعددة الأصول وقيد الأصول الثابتة بنجاح")
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تسجيل المساهمة العينية: ${e.message}")
            }
        }
    }

    fun getPartnerCapitalBalanceFlow(partnerId: String): Flow<Long> =
        db.journalDao().getPartnerCapitalBalanceFlow(partnerId)

    fun getPartnerCurrentBalanceFlow(partnerId: String): Flow<Long> =
        db.journalDao().getPartnerCurrentBalanceFlow(partnerId)

    fun getTotalCapitalBalanceFlow(): Flow<Long> =
        db.journalDao().getTotalCapitalBalanceFlow()

    fun setEquityShareMode(mode: EquityShareMode) {
        workScope.launch {
            try {
                partnerEquityUseCase.setEquityShareMode(mode)
                sharedUserMessage.emit("تم تحديث نمط احتساب حصص الملكية إلى: ${mode.title}")
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تحديث نمط احتساب الحصص: ${e.message}")
            }
        }
    }

    fun executeProfitDistribution(
        fiscalYear: Int,
        totalProfitMinor: Long,
        notes: String = "",
        onSuccess: () -> Unit
    ) {
        workScope.launch {
            try {
                val today = getLocalNow().toEpochDay()
                val doc = partnerEquityUseCase.executeProfitDistribution(
                    fiscalYear = fiscalYear,
                    dateEpochDay = today,
                    totalProfitMinor = totalProfitMinor,
                    notes = notes
                )
                sharedUserMessage.emit("تم توزيع الأرباح بنجاح بسند رقم #${doc.docNumber} بدون أي فواقد رياضية")
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("تعذر توزيع الأرباح: ${e.message}")
            }
        }
    }

    fun getDocumentsByPartyFlow(partyId: String): Flow<List<DocumentEntity>> =
        db.documentDao().getDocumentsByPartyFlow(partyId)

    fun runPeriodicRevaluation(
        fiscalYear: Int = getLocalNow().year,
        dateEpochDay: Long = getLocalNow().toEpochDay(),
        rateZone: RateZone = RateZone.SANAA,
        notes: String? = null
    ) {
        workScope.launch {
            try {
                val docs = periodicRevaluationUseCase.executePeriodicRevaluationRun(
                    fiscalYear = fiscalYear,
                    dateEpochDay = dateEpochDay,
                    rateZone = rateZone,
                    notes = notes
                )
                sharedUserMessage.emit("تم تنفيذ إعادة التقييم الدوري بنجاح (${docs.size} قيد تم ترحيله)")
                onRefreshDashboard()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل إعادة التقييم الدوري: ${e.message}")
            }
        }
    }

    fun postPurchaseInvoice(
        vendorPartyId: String,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        items: List<PurchaseItemSpec>,
        notes: String,
        rateZone: RateZone = RateZone.DEFAULT,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_pinv_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val monthlyInvoices = db.documentDao().countActiveInvoicesSince(currentMonthStartEpochDay())
                if (!licenseManager.canCreateInvoice(monthlyInvoices)) {
                    subscriptionLimitReason.value = "INVOICE"
                    sharedUserMessage.emit(SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR)
                    showSubscriptionLimitDialog.value = true
                    return@launch
                }
                val now = getLocalNow()
                writer.postPurchaseInvoice(
                    vendorPartyId = vendorPartyId,
                    fiscalYear = now.year,
                    dateEpochDay = now.toEpochDay(),
                    currency = currency,
                    exchangeRate = exchangeRate,
                    items = items,
                    notes = notes,
                    rateZone = rateZone,
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تم ترحيل فاتورة المشتريات وتسجيل الأصول إن وُجدت")
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تسجيل فاتورة المشتريات: ${e.message}")
            }
        }
    }

    fun addExchangeRate(
        currency: CurrencyCode,
        zone: RateZone,
        rateMicros: Long,
        effectiveDateEpochDay: Long,
        createdBy: String = "USER",
        reason: String = "",
        confirmSignificantChange: Boolean = false,
        onSuccess: () -> Unit = {},
        onError: (Throwable) -> Unit = {}
    ) {
        workScope.launch {
            try {
                exchangeRateResolver.addRate(
                    currency = currency,
                    zone = zone,
                    rateMicros = rateMicros,
                    effectiveDateEpochDay = effectiveDateEpochDay,
                    createdBy = createdBy,
                    reason = reason,
                    confirmSignificantChange = confirmSignificantChange
                )
                sharedUserMessage.emit("تم إضافة وتحديث سعر الصرف بنجاح")
                onSuccess()
            } catch (e: Throwable) {
                onError(e)
                if (e !is SignificantRateChangeException) {
                    sharedUserMessage.emit("خطأ في تحديث سعر الصرف: ${e.message}")
                }
            }
        }
    }

    fun postPurchaseInvoiceWithSettlement(
        vendorName: String,
        isCash: Boolean,
        treasuryId: String?,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        items: List<PurchaseItemSpec>,
        notes: String,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_pinvs_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val monthlyInvoices = db.documentDao().countActiveInvoicesSince(currentMonthStartEpochDay())
                if (!licenseManager.canCreateInvoice(monthlyInvoices)) {
                    subscriptionLimitReason.value = "INVOICE"
                    sharedUserMessage.emit(SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR)
                    showSubscriptionLimitDialog.value = true
                    return@launch
                }
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()

                val (doc, resolvedVendor) = db.withTransaction {
                    val allVendors = db.partyDao().getAllPartiesSync()
                    var vendor = allVendors.find { it.name.trim().equals(vendorName.trim(), ignoreCase = true) }
                    if (vendor == null) {
                        val newVendor = PartyEntity(
                            id = UuidUtils.newTimeOrderedId(),
                            name = vendorName.trim().ifBlank { "مورد عام" },
                            isVendor = true,
                            createdAt = System.currentTimeMillis()
                        )
                        db.partyDao().insertParty(newVendor)
                        vendor = newVendor
                    }

                    val postedDoc = writer.postPurchaseInvoice(
                        vendorPartyId = vendor.id,
                        fiscalYear = fiscalYear,
                        dateEpochDay = today,
                        currency = currency,
                        exchangeRate = exchangeRate,
                        items = items,
                        notes = notes,
                        idempotencyKey = "${opKey}_inv"
                    )

                    if (isCash && !treasuryId.isNullOrBlank()) {
                        val totalOrig = items.fold(0L) { acc, it -> Math.addExact(acc, it.totalMinor) }
                        writer.postPaymentVoucher(
                            recipientPartyId = vendor.id,
                            treasuryId = treasuryId,
                            fiscalYear = fiscalYear,
                            dateEpochDay = today,
                            amountOrigMinor = totalOrig,
                            currency = currency,
                            exchangeRate = exchangeRate,
                            paymentType = PaymentVoucherType.VENDOR_SETTLEMENT,
                            invoiceAllocations = listOf(InvoiceAllocationSpec(invoiceDocId = postedDoc.id, allocatedOrigMinor = totalOrig)),
                            notes = "سداد نقدي فوري لفاتورة المشتريات #${postedDoc.docNumber}",
                            idempotencyKey = "${opKey}_pmt"
                        )
                    }
                    postedDoc to vendor
                }

                if (isCash && !treasuryId.isNullOrBlank()) {
                    sharedUserMessage.emit("تم ترحيل فاتورة المشتريات #${doc.docNumber} وسدادها نقداً بنجاح")
                } else {
                    sharedUserMessage.emit("تم ترحيل فاتورة المشتريات الآجلة #${doc.docNumber} في حساب المورد '${resolvedVendor.name}' بنجاح")
                }

                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تسجيل فاتورة المشتريات: ${e.message}")
            }
        }
    }

    fun postCreditNote(
        partyId: String,
        amountOrigMinor: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        returnPackageId: String?,
        returnQty: Int,
        notes: String,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_cn_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val now = getLocalNow()
                writer.postCreditNote(
                    partyId = partyId,
                    fiscalYear = now.year,
                    dateEpochDay = now.toEpochDay(),
                    currency = currency,
                    exchangeRate = exchangeRate,
                    amountOrigMinor = amountOrigMinor,
                    returnPackageId = returnPackageId,
                    returnQty = returnQty,
                    notes = notes,
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تم ترحيل الإشعار الدائن وإعادة الكميات إن وُجدت")
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل ترحيل الإشعار الدائن: ${e.message}")
            }
        }
    }

    fun postTreasuryTransfer(
        sourceTreasuryId: String,
        sourceAmountOrigMinor: Long,
        sourceCurrency: CurrencyCode,
        sourceRate: ExchangeRate,
        destTreasuryId: String,
        destAmountOrigMinor: Long,
        destCurrency: CurrencyCode,
        destRate: ExchangeRate,
        notes: String,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_tr_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val now = getLocalNow()
                writer.postTreasuryTransfer(
                    sourceTreasuryId = sourceTreasuryId,
                    sourceAmountOrigMinor = sourceAmountOrigMinor,
                    sourceCurrency = sourceCurrency,
                    sourceRate = sourceRate,
                    destTreasuryId = destTreasuryId,
                    destAmountOrigMinor = destAmountOrigMinor,
                    destCurrency = destCurrency,
                    destRate = destRate,
                    fiscalYear = now.year,
                    dateEpochDay = now.toEpochDay(),
                    notes = notes,
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تم التحويل بين الخزائن وتسجيل فروق الصرف بنجاح")
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل التحويل: ${e.message}")
            }
        }
    }

    fun runDepreciation(assetId: String, year: Int, month: Int) {
        workScope.launch {
            try {
                val today = getLocalNow().toEpochDay()
                val success = writer.runMonthlyDepreciation(assetId, year, month, today)
                if (success) {
                    sharedUserMessage.emit("تم ترحيل قيد الإهلاك الشهري للأصل بنجاح")
                } else {
                    sharedUserMessage.emit("تنبيه: تم إهلاك هذا الأصل مسبقاً لهذه الفترة أو تم استبعاده بالكامل")
                }
                onRefreshDashboard()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل الإهلاك: ${e.message}")
            }
        }
    }

    fun disposeAsset(
        assetId: String,
        salvageProceedsMinor: Long,
        treasuryId: String?,
        notes: String,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_disp_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val today = getLocalNow().toEpochDay()
                writer.disposeAsset(
                    assetId = assetId,
                    disposalDateEpochDay = today,
                    salvageProceedsMinor = salvageProceedsMinor,
                    treasuryId = treasuryId,
                    notes = notes,
                    idempotencyKey = opKey
                )
                sharedUserMessage.emit("تم استبعاد الأصل وترحيل قيود التخريد والأرباح/الخسائر الرأسمالية بنجاح")
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل استبعاد الأصل: ${e.message}")
            }
        }
    }

    fun voidDocument(docId: String, reason: String, onSuccess: () -> Unit) {
        workScope.launch {
            try {
                val today = getLocalNow().toEpochDay()
                val success = writer.voidDocument(docId, today, reason)
                if (success) {
                    sharedUserMessage.emit("تم إلغاء المستند وإدراج قيد عكسي تعويضي بنجاح")
                    onRefreshDashboard()
                    onSuccess()
                } else {
                    sharedUserMessage.emit("المستند ملغي مسبقاً")
                }
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل الإلغاء: ${e.message}")
            }
        }
    }

    fun getDocumentItems(docId: String, onResult: (List<DocumentItemEntity>) -> Unit) {
        workScope.launch(Dispatchers.IO) {
            try {
                val items = db.documentDao().getItemsForDocument(docId)
                withContext(Dispatchers.Main) {
                    onResult(items)
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(emptyList())
                }
            }
        }
    }

    fun receiveCardStock(packageId: String, quantity: Int, notes: String, onSuccess: () -> Unit) {
        workScope.launch {
            try {
                val today = getLocalNow().toEpochDay()
                writer.receiveCardStock(packageId, quantity, today, notes)
                sharedUserMessage.emit("تم تسجيل استلام دفعة الكروت وزيادة الرصيد")
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل استلام الكروت: ${e.message}")
            }
        }
    }

    fun adjustCardStock(packageId: String, adjustmentQty: Int, reason: String, onSuccess: () -> Unit) {
        workScope.launch {
            try {
                val today = getLocalNow().toEpochDay()
                writer.adjustCardStock(packageId, adjustmentQty, today, reason)
                sharedUserMessage.emit("تم تسجيل تسوية رصيد الكروت")
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تسوية الرصيد: ${e.message}")
            }
        }
    }

    fun reconcileTreasuryCash(
        treasuryId: String,
        actualCountMinor: Long,
        notes: String,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_rec_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val today = AppClock.todayEpochDay()
                val fy = FiscalCalendar.fiscalYearOf(today)
                val doc = writer.reconcileTreasuryCash(treasuryId, actualCountMinor, fy, today, notes, idempotencyKey = opKey)
                if (doc != null) {
                    sharedUserMessage.emit("تم تسجيل قيد تسوية فارق جرد الصندوق بنجاح")
                } else {
                    sharedUserMessage.emit("الرصيد الفعلي مطابق تماماً للرصيد الدفتري، لا يلزم قيد")
                }
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تسوية جرد الخزينة: ${e.message}")
            }
        }
    }

    fun executeYearEndClosing(
        fiscalYear: Int,
        memo: String,
        idempotencyKey: String? = null,
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_close_${fiscalYear}_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            try {
                val org = db.organizationDao().getOrganizationSync()
                val calendar = FiscalCalendar(org?.fiscalYearStartMonth ?: 1)
                val closingDate = calendar.yearEnd(fiscalYear)
                writer.executeYearEndClosing(fiscalYear, closingDate, memo, idempotencyKey = opKey)
                sharedUserMessage.emit("تم الإقفال السنوي وترحيل الأرباح والخسائر لحساب الأرباح المرحّلة 3301")
                onRefreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل الإقفال السنوي: ${e.message}")
            }
        }
    }

    fun setPeriodClosed(year: Int, month: Int, isClosed: Boolean, reason: String = "") {
        workScope.launch {
            _isYearEndBusy.value = true
            try {
                withContext(Dispatchers.IO) {
                    yearEndClosingUseCase.setMonthPeriodClosed(year, month, isClosed, reason)
                }
                sharedUserMessage.emit("تم ${if (isClosed) "قفل" else "إعادة فتح"} فترة $year/${month.toString().padStart(2, '0')} بنجاح")
                loadYearEndOverview(year)
                onRefreshDashboard()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تعديل حالة الفترة: ${e.message}")
            } finally {
                _isYearEndBusy.value = false
            }
        }
    }

    fun loadYearEndOverview(fiscalYear: Int) {
        workScope.launch {
            _isYearEndBusy.value = true
            try {
                val overview = withContext(Dispatchers.IO) {
                    yearEndClosingUseCase.loadYearEndOverview(fiscalYear)
                }
                _yearEndOverview.value = overview
                _retainedEarningsBalanceMinor.value = overview.currentRetainedEarningsMinor
            } catch (e: Exception) {
                sharedUserMessage.emit("تعذر تحميل بيانات الإقفال السنوي: ${e.message}")
            } finally {
                _isYearEndBusy.value = false
            }
        }
    }

    fun refreshRetainedEarningsBalance() {
        workScope.launch(Dispatchers.IO) {
            runCatching {
                _retainedEarningsBalanceMinor.value = yearEndClosingUseCase.getAvailableRetainedEarningsMinor()
            }
        }
    }

    fun clearLastClosingResult() {
        _lastClosingResult.value = null
    }

    fun runRemainingDepreciationForYear(fiscalYear: Int) {
        workScope.launch {
            _isYearEndBusy.value = true
            try {
                val postedCount = withContext(Dispatchers.IO) {
                    yearEndClosingUseCase.runRemainingDepreciationForYear(fiscalYear)
                }
                if (postedCount > 0) {
                    sharedUserMessage.emit("تم ترحيل إهلاك نهاية العام لـ $postedCount أصل بنجاح")
                } else {
                    sharedUserMessage.emit("جميع الأصول النشطة مُهلكة بالفعل لنهاية السنة المالية $fiscalYear")
                }
                onRefreshDashboard()
                loadYearEndOverview(fiscalYear)
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل ترحيل إهلاك الأصول: ${e.message}")
            } finally {
                _isYearEndBusy.value = false
            }
        }
    }

    fun runYearEndPeriodicRevaluation(fiscalYear: Int) {
        workScope.launch {
            _isYearEndBusy.value = true
            try {
                val docs = withContext(Dispatchers.IO) {
                    val org = db.organizationDao().getOrganizationSync()
                    val calendar = FiscalCalendar(org?.fiscalYearStartMonth ?: 1)
                    val yearEnd = calendar.yearEnd(fiscalYear)
                    val zone = networkRepository?.config?.value?.rateZone
                        ?: org?.primaryRateZone?.let {
                            runCatching { RateZone.valueOf(it) }.getOrDefault(RateZone.SANAA)
                        } ?: RateZone.SANAA
                    periodicRevaluationUseCase.executePeriodicRevaluationRun(
                        fiscalYear = fiscalYear,
                        dateEpochDay = yearEnd,
                        rateZone = zone,
                        notes = "إعادة تقييم نهاية السنة المالية $fiscalYear (IAS 21)"
                    )
                }
                if (docs.isNotEmpty()) {
                    sharedUserMessage.emit("تم ترحيل ${docs.size} قيد إعادة تقييم عملات أجنبية (IAS 21) بنجاح")
                } else {
                    sharedUserMessage.emit("جميع الأرصدة الأجنبية مطابقة لأسعار الصرف المعتمدة ولا توجد فروق للترحيل")
                }
                onRefreshDashboard()
                loadYearEndOverview(fiscalYear)
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل إعادة تقييم العملات الأجنبية: ${e.message}")
            } finally {
                _isYearEndBusy.value = false
            }
        }
    }

    fun reconcileTreasuryForYearEnd(
        fiscalYear: Int,
        treasuryId: String,
        actualCountMinor: Long,
        notes: String,
        onSuccess: () -> Unit = {}
    ) {
        val opKey = "ye_rec_${fiscalYear}_${treasuryId}_${UuidUtils.newTimeOrderedId()}"
        workScope.launch {
            _isYearEndBusy.value = true
            try {
                val doc = withContext(Dispatchers.IO) {
                    val org = db.organizationDao().getOrganizationSync()
                    val calendar = FiscalCalendar(org?.fiscalYearStartMonth ?: 1)
                    val yearEnd = calendar.yearEnd(fiscalYear)
                    val today = AppClock.todayEpochDay()
                    val effectiveDate = minOf(today, yearEnd)
                    writer.reconcileTreasuryCash(
                        treasuryId = treasuryId,
                        actualCountMinor = actualCountMinor,
                        fiscalYear = fiscalYear,
                        dateEpochDay = effectiveDate,
                        notes = notes.ifBlank { "مطابقة وجرد صندوق نهاية السنة $fiscalYear" },
                        idempotencyKey = opKey
                    )
                }
                if (doc != null) {
                    sharedUserMessage.emit("تم تسجيل قيد تسوية فارق الجرد بسند #${doc.docNumber}")
                } else {
                    sharedUserMessage.emit("الجرد الفعلي مطابق تماماً للرصيد الدفتري")
                }
                onRefreshDashboard()
                loadYearEndOverview(fiscalYear)
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل مطابقة الصندوق: ${e.message}")
            } finally {
                _isYearEndBusy.value = false
            }
        }
    }

    fun executeWizardYearEndClosing(
        fiscalYear: Int,
        memo: String,
        onSuccess: (YearEndClosingExecutionResult) -> Unit = {}
    ) {
        workScope.launch {
            _isYearEndBusy.value = true
            try {
                val result = withContext(Dispatchers.IO) {
                    yearEndClosingUseCase.executeSafeYearEndClosing(
                        fiscalYear = fiscalYear,
                        memo = memo,
                        idempotencyKey = "wizard_close_fy_$fiscalYear"
                    )
                }
                _lastClosingResult.value = result
                val msg = if (result.closedZeroActivityOnly) {
                    "تم قفل جميع فترات السنة المالية $fiscalYear بنجاح (بدون أرصدة إيرادات أو مصاريف معلّقة)"
                } else {
                    "تم تنفيذ الإقفال السنوي لـ $fiscalYear بسند #${result.closingDoc?.docNumber ?: ""} وقفل الأشهر الـ 12 بنجاح"
                }
                sharedUserMessage.emit(msg)
                onRefreshDashboard()
                loadYearEndOverview(fiscalYear)
                onSuccess(result)
            } catch (e: Exception) {
                sharedUserMessage.emit("تعذر إتمام الإقفال السنوي: ${e.message}")
            } finally {
                _isYearEndBusy.value = false
            }
        }
    }

    fun insertParty(party: PartyEntity, onSuccess: () -> Unit) {
        workScope.launch {
            try {
                repository.insertParty(party)
                sharedUserMessage.emit("تمت إضافة الطرف بنجاح")
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل إضافة الطرف: ${e.message}")
            }
        }
    }

    fun updateParty(party: PartyEntity, onSuccess: () -> Unit) {
        workScope.launch {
            try {
                repository.updateParty(party)
                sharedUserMessage.emit("تم تحديث بيانات الطرف بنجاح")
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تحديث بيانات الطرف: ${e.message}")
            }
        }
    }

    fun setPartyActive(partyId: String, isActive: Boolean) {
        workScope.launch {
            try {
                db.partyDao().setPartyActive(partyId, isActive)
                sharedUserMessage.emit(if (isActive) "تم تنشيط الطرف" else "تمت أرشفة الطرف")
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تعديل حالة الطرف: ${e.message}")
            }
        }
    }

    fun insertPackage(pkg: CardPackageEntity, onSuccess: () -> Unit) {
        workScope.launch {
            try {
                repository.insertPackage(pkg)
                sharedUserMessage.emit("تم حفظ الباقة بنجاح")
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل حفظ الباقة: ${e.message}")
            }
        }
    }

    fun updatePackage(pkg: CardPackageEntity, onSuccess: () -> Unit) {
        workScope.launch {
            try {
                repository.updatePackage(pkg)
                sharedUserMessage.emit("تم تعديل بيانات الباقة بنجاح")
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تعديل الباقة: ${e.message}")
            }
        }
    }

    fun setPackageActive(packageId: String, isActive: Boolean) {
        workScope.launch {
            try {
                db.cardPackageDao().setPackageActive(packageId, isActive)
                sharedUserMessage.emit(if (isActive) "تم تنشيط الباقة" else "تمت أرشفة الباقة")
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل تعديل حالة الباقة: ${e.message}")
            }
        }
    }

    fun insertTreasury(treasury: TreasuryAccountEntity, onSuccess: () -> Unit) {
        workScope.launch {
            try {
                repository.insertTreasury(treasury)
                sharedUserMessage.emit("تمت إضافة الخزينة بنجاح")
                onSuccess()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل إضافة الخزينة: ${e.message}")
            }
        }
    }

    fun importInvoicesBatch(jsonString: String, onReport: (ImportBatchReport) -> Unit) {
        workScope.launch {
            try {
                val report = batchImportUseCase.importInvoicesBatch(jsonString)
                onReport(report)
                sharedUserMessage.emit("اكتمل الاستيراد: نجح ${report.successCount}، تخطي ${report.duplicateSkippedCount}، أخطاء ${report.errorCount}")
                onRefreshDashboard()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل استيراد الدفعة: ${e.message}")
            }
        }
    }

    fun importPartiesList(parties: List<PartyEntity>) {
        workScope.launch {
            try {
                val existing = db.partyDao().getAllPartiesSync().map { it.name.trim().lowercase() }.toSet()
                var added = 0
                for (p in parties) {
                    if (p.name.trim().lowercase() !in existing) {
                        repository.insertParty(p)
                        added++
                    }
                }
                sharedUserMessage.emit("تم استيراد $added طرف بنجاح")
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل استيراد الأطراف: ${e.message}")
            }
        }
    }

    fun postImportedPurchases(drafts: List<DataJsonHelper.ImportedPurchaseDraft>) {
        workScope.launch {
            try {
                var postedCount = 0
                val now = AppClock.todayLocalDate()
                val todayEpoch = now.toEpochDay()
                val currentYear = FiscalCalendar.fiscalYearOf(todayEpoch)
                val vendorsByName = db.partyDao().getAllPartiesSync()
                    .associateBy { it.name.trim().lowercase() }
                    .toMutableMap()
                val functionalCurrency = CurrencyCode.FUNCTIONAL

                for (draft in drafts) {
                    val normalizedVendorName = draft.vendorName.trim().ifBlank { "مورد عام" }
                    val vendorKey = normalizedVendorName.lowercase()
                    var vendor = vendorsByName[vendorKey]
                    if (vendor == null) {
                        val newVendor = PartyEntity(
                            id = UuidUtils.newTimeOrderedId(),
                            name = normalizedVendorName,
                            isVendor = true,
                            createdAt = System.currentTimeMillis()
                        )
                        db.partyDao().insertParty(newVendor)
                        vendorsByName[vendorKey] = newVendor
                        vendor = newVendor
                    }

                    val rate = when {
                        draft.currencyCode == functionalCurrency -> ExchangeRate.parity(functionalCurrency)
                        draft.exchangeRateMicros > 0L -> ExchangeRate(draft.currencyCode, functionalCurrency, draft.exchangeRateMicros)
                        else -> exchangeRateResolver.resolve(draft.currencyCode, todayEpoch, RateZone.DEFAULT)
                    }
                    writer.postPurchaseInvoice(
                        vendorPartyId = vendor.id,
                        fiscalYear = currentYear,
                        dateEpochDay = todayEpoch,
                        currency = draft.currencyCode,
                        exchangeRate = rate,
                        items = draft.items,
                        notes = draft.notes,
                        idempotencyKey = "vm_batch_pur_${UuidUtils.newTimeOrderedId()}"
                    )
                    postedCount++
                }
                sharedUserMessage.emit("تم ترحيل $postedCount فاتورة مشتريات إلى الأستاذ بنجاح")
                onRefreshDashboard()
            } catch (e: Exception) {
                sharedUserMessage.emit("فشل ترحيل فواتير المشتريات: ${e.message}")
            }
        }
    }
}
