package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.ledger.AccountConstants
import com.example.core.time.AppClock
import com.example.data.auth.AppUserRole
import com.example.data.auth.PosPortalSnapshot
import com.example.data.auth.UserSession
import com.example.data.ledger.InvariantCheckResult
import com.example.data.local.AppDatabase
import com.example.data.network.NetworkRepository
import com.example.data.repository.AccountingRepository
import com.example.data.sync.FirestoreSyncManager
import com.example.domain.report.CashFlowStatement
import com.example.domain.report.DailyCashRegisterStatement
import com.example.domain.report.MonthlyProfitReport
import com.example.domain.report.PartnerStatementReport
import com.example.domain.report.StatementOfChangesInEquityReport
import com.example.domain.report.generateCashFlowStatement
import com.example.domain.report.generateDailyCashRegister
import com.example.domain.report.generateMonthlyProfitReport
import com.example.domain.report.generatePartnerStatementReport
import com.example.domain.report.generateStatementOfChangesInEquityReport
import com.example.domain.usecase.AgingReport
import com.example.domain.usecase.BackupRestoreUseCase
import com.example.domain.usecase.BalanceSheetReport
import com.example.domain.usecase.FinancialStatementsUseCase
import com.example.domain.usecase.IncomeStatementReport
import com.example.domain.usecase.StatementOfAccountReport
import com.example.domain.usecase.StatementOfAccountUseCase
import com.example.util.BackupShareHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Specialized ViewModel responsible for:
 * - Dashboard KPI summary & period filtering
 * - Statements of Account (local & cloud POS snapshot fallback)
 * - Monthly Profit Reports, Income Statement, Balance Sheet, Cash Flow, Equity & Aging Reports
 * - Daily Cash Register & Ledger Invariants validation
 * - Local Backup Export/Share & Restore operations
 */
class ReportsViewModel(
    application: Application,
    private val db: AppDatabase = AppDatabase.getInstance(application),
    private val repository: AccountingRepository = AccountingRepository(db),
    private val networkRepository: NetworkRepository = NetworkRepository.getInstance(application),
    val statementsUseCase: FinancialStatementsUseCase = FinancialStatementsUseCase(db),
    val statementOfAccountUseCase: StatementOfAccountUseCase = StatementOfAccountUseCase(db),
    val backupRestoreUseCase: BackupRestoreUseCase = BackupRestoreUseCase(
        db = db,
        deviceDao = networkRepository,
        networkRepository = networkRepository,
        context = application
    ),
    private val syncManager: FirestoreSyncManager? = null,
    private val activeRole: StateFlow<AppUserRole> = MutableStateFlow(AppUserRole.NETWORK_OWNER),
    private val currentUser: StateFlow<UserSession?> = MutableStateFlow(null),
    private val cloudPortalSnapshotState: MutableStateFlow<PosPortalSnapshot?> = MutableStateFlow(null),
    private val resolveCurrentNetworkId: () -> String = { "local" },
    private val sharedUserMessage: MutableSharedFlow<String> = MutableSharedFlow(extraBufferCapacity = 16),
    private val externalScope: CoroutineScope? = null
) : AndroidViewModel(application) {

    private val workScope: CoroutineScope
        get() = externalScope ?: viewModelScope

    val selectedPeriodFilter = MutableStateFlow(PeriodFilter.THIS_MONTH)

    private val _dashboardSummary = MutableStateFlow(DashboardSummary())
    val dashboardSummary: StateFlow<DashboardSummary> = _dashboardSummary.asStateFlow()

    private val _incomeStatement = MutableStateFlow<IncomeStatementReport?>(null)
    val incomeStatement: StateFlow<IncomeStatementReport?> = _incomeStatement.asStateFlow()

    private val _monthlyProfitReport = MutableStateFlow<MonthlyProfitReport?>(null)
    val monthlyProfitReport: StateFlow<MonthlyProfitReport?> = _monthlyProfitReport.asStateFlow()

    private val _partnerStatement = MutableStateFlow<PartnerStatementReport?>(null)
    val partnerStatement: StateFlow<PartnerStatementReport?> = _partnerStatement.asStateFlow()

    private val _changesInEquity = MutableStateFlow<StatementOfChangesInEquityReport?>(null)
    val changesInEquity: StateFlow<StatementOfChangesInEquityReport?> = _changesInEquity.asStateFlow()

    private val _cashFlowStatement = MutableStateFlow<CashFlowStatement?>(null)
    val cashFlowStatement: StateFlow<CashFlowStatement?> = _cashFlowStatement.asStateFlow()

    private val _dailyCashRegister = MutableStateFlow<DailyCashRegisterStatement?>(null)
    val dailyCashRegister: StateFlow<DailyCashRegisterStatement?> = _dailyCashRegister.asStateFlow()

    private val _balanceSheet = MutableStateFlow<BalanceSheetReport?>(null)
    val balanceSheet: StateFlow<BalanceSheetReport?> = _balanceSheet.asStateFlow()

    private val _agingReport = MutableStateFlow<AgingReport?>(null)
    val agingReport: StateFlow<AgingReport?> = _agingReport.asStateFlow()

    private val _currentPartyStatement = MutableStateFlow<StatementOfAccountReport?>(null)
    val currentPartyStatement: StateFlow<StatementOfAccountReport?> = _currentPartyStatement.asStateFlow()

    private val _invariantResult = MutableStateFlow<InvariantCheckResult?>(null)
    val invariantResult: StateFlow<InvariantCheckResult?> = _invariantResult.asStateFlow()

    private val localBackupPrefs = application.getSharedPreferences("local_backup_prefs", Context.MODE_PRIVATE)
    private val _lastLocalBackupTime = MutableStateFlow<Long?>(
        localBackupPrefs.getLong("last_local_backup_epoch", -1L).takeIf { it > 0L }
    )
    val lastLocalBackupTime: StateFlow<Long?> = _lastLocalBackupTime.asStateFlow()

    private val _isBackupExporting = MutableStateFlow(false)
    val isBackupExporting: StateFlow<Boolean> = _isBackupExporting.asStateFlow()

    private val _localBackupState = MutableStateFlow<LocalBackupProgressState>(LocalBackupProgressState.Idle)
    val localBackupState: StateFlow<LocalBackupProgressState> = _localBackupState.asStateFlow()

    fun refreshDashboard() {
        workScope.launch {
            try {
                val todayEpoch = AppClock.todayEpochDay()
                val filter = selectedPeriodFilter.value

                val startEpoch: Long? = when (filter) {
                    PeriodFilter.TODAY -> todayEpoch
                    PeriodFilter.THIS_WEEK -> todayEpoch - 7
                    PeriodFilter.THIS_MONTH -> todayEpoch - 30
                    PeriodFilter.ALL_TIME -> null
                }

                val income = statementsUseCase.generateIncomeStatement(startEpoch, todayEpoch)
                val receivables = repository.getNetBalanceForAccount(AccountConstants.ACCOUNTS_RECEIVABLE)
                val payables = -repository.getNetBalanceForAccount(AccountConstants.ACCOUNTS_PAYABLE)

                val treasuries = db.treasuryDao().getAllTreasuriesSync()
                val trMap = mutableMapOf<String, Long>()
                treasuries.forEach { tr ->
                    val bal = repository.getTreasuryBalance(tr.id)
                    trMap[tr.currency] = (trMap[tr.currency] ?: 0L) + bal
                }
                for (curr in listOf("YER", "USD", "SAR")) {
                    if (!trMap.containsKey(curr)) {
                        trMap[curr] = repository.getCashBalanceByCurrency(curr)
                    }
                }

                val invRes = repository.runInvariantCheck()
                _invariantResult.value = invRes

                _dashboardSummary.value = DashboardSummary(
                    totalSalesPeriodMinor = income.netRevenueMinor,
                    totalReceiptsPeriodMinor = 0L,
                    totalExpensesPeriodMinor = income.directIspCostMinor + income.totalOperatingExpensesMinor,
                    netCashFlowMinor = income.netProfitMinor,
                    totalReceivablesMinor = receivables,
                    totalPayablesMinor = payables,
                    treasuryBalancesByCurrency = trMap,
                    openInvoiceCount = 0,
                    isBalanced = invRes.isValid
                )
            } catch (e: Exception) {
                Log.e("ReportsViewModel", "refreshDashboard failed: ${e.message}", e)
            }
        }
    }

    fun setPeriodFilter(filter: PeriodFilter) {
        selectedPeriodFilter.value = filter
        refreshDashboard()
    }

    fun runInvariantCheck() {
        workScope.launch {
            try {
                val result = repository.runInvariantCheck()
                _invariantResult.value = result
            } catch (e: Exception) {
                Log.e("ReportsViewModel", "runInvariantCheck failed: ${e.message}", e)
            }
        }
    }

    fun applyPortalSnapshotToStatement(
        snapshot: PosPortalSnapshot,
        startEpoch: Long? = _currentPartyStatement.value?.startDateEpochDay,
        endEpoch: Long? = _currentPartyStatement.value?.endDateEpochDay
    ) {
        if (activeRole.value == AppUserRole.POS_MERCHANT || _currentPartyStatement.value == null) {
            _currentPartyStatement.value = snapshot.toStatementOfAccountReport(startEpoch, endEpoch)
        }
    }

    fun loadStatementOfAccount(partyId: String, controlAccountCode: String, startEpoch: Long?, endEpoch: Long?) {
        if (partyId.isBlank()) {
            _currentPartyStatement.value = null
            cloudPortalSnapshotState.value = null
            return
        }
        workScope.launch {
            try {
                val localParty = db.partyDao().getPartyById(partyId)
                val localReport = if (localParty != null) {
                    statementOfAccountUseCase.generateStatement(partyId, controlAccountCode, startEpoch, endEpoch)
                } else {
                    null
                }
                if (localReport != null) {
                    _currentPartyStatement.value = localReport
                }
                if (activeRole.value == AppUserRole.POS_MERCHANT || localReport == null) {
                    val netId = resolveCurrentNetworkId()
                    // 1. Instant Offline Cache display (zero blank screen when offline or loading)
                    val existingInMemory = cloudPortalSnapshotState.value?.takeIf {
                        it.networkId == netId && it.partyId == partyId
                    }
                    val cachedSnapshot = existingInMemory ?: syncManager?.loadLocalPortalSnapshotCache(netId, partyId)
                    if (cachedSnapshot != null) {
                        cloudPortalSnapshotState.value = cachedSnapshot
                        if (localReport == null || (localReport.items.isEmpty() && cachedSnapshot.statementLines.isNotEmpty())) {
                            _currentPartyStatement.value = cachedSnapshot.toStatementOfAccountReport(startEpoch, endEpoch)
                        }
                    }

                    // 2. Refresh from cloud (preserving any already-loaded archive pages if latest hasn't changed)
                    val remoteSnapshot = syncManager?.fetchPartyPortalSnapshot(netId, partyId)
                    if (remoteSnapshot != null) {
                        val effectiveSnapshot = if (
                            cachedSnapshot != null &&
                            cachedSnapshot.loadedArchivePages > 0 &&
                            cachedSnapshot.updatedAtEpochMs == remoteSnapshot.updatedAtEpochMs
                        ) {
                            cachedSnapshot
                        } else {
                            remoteSnapshot
                        }
                        cloudPortalSnapshotState.value = effectiveSnapshot
                        if (localReport == null || (localReport.items.isEmpty() && effectiveSnapshot.statementLines.isNotEmpty())) {
                            _currentPartyStatement.value = effectiveSnapshot.toStatementOfAccountReport(startEpoch, endEpoch)
                        }
                    } else if (localReport == null && cachedSnapshot == null) {
                        cloudPortalSnapshotState.value = null
                        val fallbackName = currentUser.value?.boundPartyName ?: "نقطة بيع"
                        _currentPartyStatement.value = StatementOfAccountReport(
                            partyId = partyId,
                            partyName = fallbackName,
                            controlAccountCode = controlAccountCode,
                            startDateEpochDay = startEpoch,
                            endDateEpochDay = endEpoch,
                            openingBalanceMinor = 0L,
                            totalDebitMinor = 0L,
                            totalCreditMinor = 0L,
                            closingBalanceMinor = 0L,
                            items = emptyList()
                        )
                    }
                }
            } catch (e: Exception) {
                if (activeRole.value != AppUserRole.POS_MERCHANT) {
                    sharedUserMessage.emit("فشل توليد كشف الحساب: ${e.message}")
                }
            }
        }
    }

    fun loadIncomeStatement(startEpoch: Long?, endEpoch: Long?) {
        workScope.launch {
            try {
                val rep = statementsUseCase.generateIncomeStatement(startEpoch, endEpoch)
                _incomeStatement.value = rep
            } catch (e: Exception) {
                sharedUserMessage.emit("تعذر تحميل قائمة الدخل: ${e.message}")
            }
        }
    }

    fun loadMonthlyProfitReport(fiscalYear: Int) {
        workScope.launch {
            try {
                val rep = generateMonthlyProfitReport(db, fiscalYear)
                _monthlyProfitReport.value = rep
            } catch (e: Exception) {
                sharedUserMessage.emit("تعذر تحميل تقرير الأرباح الشهرية: ${e.message}")
            }
        }
    }

    fun loadPartnerStatement(partnerPartyId: String, fromEpochDay: Long, toEpochDay: Long) {
        workScope.launch {
            try {
                val rep = generatePartnerStatementReport(db, partnerPartyId, fromEpochDay, toEpochDay)
                _partnerStatement.value = rep
            } catch (e: Exception) {
                sharedUserMessage.emit("تعذر تحميل كشف حساب الشريك: ${e.message}")
            }
        }
    }

    fun loadChangesInEquity(fromEpochDay: Long, toEpochDay: Long) {
        workScope.launch {
            try {
                val rep = generateStatementOfChangesInEquityReport(db, fromEpochDay, toEpochDay)
                _changesInEquity.value = rep
            } catch (e: Exception) {
                sharedUserMessage.emit("تعذر تحميل قائمة التغير في حقوق الملكية: ${e.message}")
            }
        }
    }

    fun loadCashFlowStatement(fromEpochDay: Long, toEpochDay: Long) {
        workScope.launch {
            try {
                val rep = generateCashFlowStatement(db, fromEpochDay, toEpochDay)
                _cashFlowStatement.value = rep
            } catch (e: Exception) {
                sharedUserMessage.emit("تعذر تحميل قائمة التدفقات النقدية: ${e.message}")
            }
        }
    }

    fun loadDailyCashRegister(treasuryId: String, fromEpochDay: Long, toEpochDay: Long) {
        workScope.launch {
            try {
                val rep = generateDailyCashRegister(db, treasuryId, fromEpochDay, toEpochDay)
                _dailyCashRegister.value = rep
            } catch (e: Exception) {
                sharedUserMessage.emit("تعذر تحميل سجل الصندوق اليومي: ${e.message}")
            }
        }
    }

    fun loadBalanceSheet(asOfDateEpoch: Long) {
        workScope.launch {
            try {
                val rep = statementsUseCase.generateBalanceSheet(asOfDateEpoch)
                _balanceSheet.value = rep
            } catch (e: Exception) {
                sharedUserMessage.emit("تعذر تحميل الميزانية العمومية: ${e.message}")
            }
        }
    }

    fun loadAgingReport(asOfDateEpoch: Long) {
        workScope.launch {
            try {
                val rep = statementsUseCase.generateAgingReport(asOfDateEpoch)
                _agingReport.value = rep
            } catch (e: Exception) {
                sharedUserMessage.emit("تعذر تحميل تقرير أعمار الديون: ${e.message}")
            }
        }
    }

    fun exportBackup(onExported: (String) -> Unit) {
        if (_isBackupExporting.value) return
        workScope.launch {
            _isBackupExporting.value = true
            _localBackupState.value = LocalBackupProgressState.InProgress("جاري تجهيز بيانات النسخة الاحتياطية...", 0.25f)
            try {
                val exportResult = backupRestoreUseCase.exportDatabaseWithMetadata { msg, p ->
                    _localBackupState.value = LocalBackupProgressState.InProgress(msg, p)
                }
                _localBackupState.value = LocalBackupProgressState.Success("تم تجهيز النسخة الاحتياطية بنجاح")
                onExported(exportResult.json)
                sharedUserMessage.emit("تم تصدير النسخة الاحتياطية بنجاح")
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = if (t is OutOfMemoryError) {
                    "حجم البيانات كبير جداً على الحافظة، استخدم المشاركة المضغوطة"
                } else {
                    t.message ?: "خطأ غير متوقع"
                }
                _localBackupState.value = LocalBackupProgressState.Error("فشل تصدير النسخة: $errMsg")
                sharedUserMessage.emit("فشل تصدير النسخة: $errMsg")
            } finally {
                _isBackupExporting.value = false
            }
        }
    }

    fun exportBackupForClipboard(
        onCopySafe: (String) -> Unit,
        onTooLarge: (String) -> Unit
    ) {
        if (_isBackupExporting.value) return
        workScope.launch {
            _isBackupExporting.value = true
            _localBackupState.value = LocalBackupProgressState.InProgress("جاري فحص حجم النسخة للنسخ الآمن...", 0.2f)
            try {
                val exportResult = backupRestoreUseCase.exportDatabaseWithMetadata { msg, p ->
                    _localBackupState.value = LocalBackupProgressState.InProgress(msg, p * 0.9f)
                }
                if (BackupShareHelper.isSafeForClipboard(exportResult.json)) {
                    val sizeStr = BackupShareHelper.formatFileSize(
                        exportResult.json.toByteArray(Charsets.UTF_8).size.toLong()
                    )
                    val okMsg = "تم نسخ كود النسخة الاحتياطية إلى الحافظة بنجاح ($sizeStr)"
                    _localBackupState.value = LocalBackupProgressState.Success(okMsg)
                    onCopySafe(exportResult.json)
                    sharedUserMessage.emit(okMsg)
                } else {
                    val sizeBytes = exportResult.json.toByteArray(Charsets.UTF_8).size.toLong()
                    val sizeStr = BackupShareHelper.formatFileSize(sizeBytes)
                    val warnMsg = "حجم النسخة ($sizeStr) يتجاوز الحد الآمن للحافظة في أندرويد (256 KB). استخدم زر 'نسخة مضغوطة ومشاركة' بدلاً من النسخ النصي لحماية التطبيق."
                    _localBackupState.value = LocalBackupProgressState.Error(warnMsg)
                    onTooLarge(warnMsg)
                    sharedUserMessage.emit(warnMsg)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = if (t is OutOfMemoryError) {
                    "حجم النسخة يتجاوز الذاكرة المتاحة للنسخ النصي؛ استخدم خيار المشاركة المضغوطة"
                } else {
                    t.message ?: "تعذر تجهيز النسخة"
                }
                _localBackupState.value = LocalBackupProgressState.Error(errMsg)
                onTooLarge(errMsg)
                sharedUserMessage.emit(errMsg)
            } finally {
                _isBackupExporting.value = false
            }
        }
    }

    fun restoreBackup(json: String, onComplete: () -> Unit) {
        if (_isBackupExporting.value) return
        workScope.launch {
            _isBackupExporting.value = true
            _localBackupState.value = LocalBackupProgressState.InProgress("جاري التحقق من النسخة واستعادتها في الخلفية...", 0.2f)
            try {
                val res = backupRestoreUseCase.restoreDatabaseFromJson(json) { msg, p ->
                    _localBackupState.value = LocalBackupProgressState.InProgress(msg, p)
                }
                if (res.isSuccess) {
                    val okMsg = res.getOrNull() ?: "تمت الاستعادة بنجاح"
                    _localBackupState.value = LocalBackupProgressState.Success(okMsg)
                    sharedUserMessage.emit(okMsg)
                    refreshDashboard()
                    runInvariantCheck()
                    onComplete()
                } else {
                    val err = "فشل استعادة النسخة: ${res.exceptionOrNull()?.message}"
                    _localBackupState.value = LocalBackupProgressState.Error(err)
                    sharedUserMessage.emit(err)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val err = "خطأ أثناء الاستعادة: ${t.message ?: "خطأ غير متوقع"}"
                _localBackupState.value = LocalBackupProgressState.Error(err)
                sharedUserMessage.emit(err)
            } finally {
                _isBackupExporting.value = false
            }
        }
    }

    fun exportAndShareLocalBackup(context: Context, onResult: ((Boolean, String) -> Unit)? = null) {
        if (_isBackupExporting.value) return
        workScope.launch {
            _isBackupExporting.value = true
            _localBackupState.value = LocalBackupProgressState.InProgress("تحضير السجلات المحاسبية والكروت...", 0.1f)
            try {
                val exportResult = backupRestoreUseCase.exportDatabaseWithMetadata { msg, p ->
                    _localBackupState.value = LocalBackupProgressState.InProgress(msg, p * 0.65f)
                }
                _localBackupState.value = LocalBackupProgressState.InProgress("ضغط النسخة الاحتياطية (GZIP)...", 0.78f)
                val file = withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    localBackupPrefs.edit().putLong("last_local_backup_epoch", now).apply()
                    _lastLocalBackupTime.value = now
                    BackupShareHelper.createCompressedBackupFile(context, exportResult.json)
                }

                _localBackupState.value = LocalBackupProgressState.InProgress("فتح خيارات المشاركة...", 0.94f)
                val shareRes = BackupShareHelper.shareBackupFile(context, file)
                if (shareRes.isSuccess) {
                    val sizeLabel = BackupShareHelper.formatFileSize(file.length())
                    val msg = "تم تجهيز النسخة المضغوطة ($sizeLabel) وفتح خيارات المشاركة ✓"
                    _localBackupState.value = LocalBackupProgressState.Success(msg)
                    sharedUserMessage.emit(msg)
                    onResult?.invoke(true, msg)
                } else {
                    val errMsg = shareRes.exceptionOrNull()?.message ?: "فشلت مشاركة الملف"
                    _localBackupState.value = LocalBackupProgressState.Error("تعذر فتح مشاركة الملف: $errMsg")
                    sharedUserMessage.emit("تعذر فتح مشاركة الملف: $errMsg")
                    onResult?.invoke(false, errMsg)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = if (t is OutOfMemoryError) {
                    "الذاكرة المتاحة غير كافية أثناء تجهيز النسخة الاحتياطية"
                } else {
                    t.message ?: "خطأ غير متوقع أثناء النسخ الاحتياطي"
                }
                _localBackupState.value = LocalBackupProgressState.Error("فشل تصدير النسخة: $errMsg")
                sharedUserMessage.emit("فشل تصدير النسخة: $errMsg")
                onResult?.invoke(false, errMsg)
            } finally {
                _isBackupExporting.value = false
            }
        }
    }

    fun restoreBackupFromUri(context: Context, uri: Uri, onComplete: ((Boolean, String) -> Unit)? = null) {
        if (_isBackupExporting.value) return
        workScope.launch {
            _isBackupExporting.value = true
            _localBackupState.value = LocalBackupProgressState.InProgress("قراءة وفك ضغط ملف النسخة المحلية...", 0.15f)
            try {
                val readRes = withContext(Dispatchers.IO) {
                    BackupShareHelper.readTextFromUri(context, uri)
                }
                if (readRes.isSuccess) {
                    val json = readRes.getOrThrow()
                    val res = backupRestoreUseCase.restoreDatabaseFromJson(json) { msg, p ->
                        val scaled = 0.30f + (p * 0.68f)
                        _localBackupState.value = LocalBackupProgressState.InProgress(msg, scaled)
                    }
                    if (res.isSuccess) {
                        val msg = res.getOrNull() ?: "تمت استعادة النسخة الاحتياطية وتحديث الأرصدة بنجاح ✓"
                        _localBackupState.value = LocalBackupProgressState.Success(msg)
                        sharedUserMessage.emit(msg)
                        refreshDashboard()
                        runInvariantCheck()
                        onComplete?.invoke(true, msg)
                    } else {
                        val err = res.exceptionOrNull()?.message ?: "فشلت استعادة البيانات"
                        _localBackupState.value = LocalBackupProgressState.Error("فشل استعادة النسخة: $err")
                        sharedUserMessage.emit("فشل استعادة النسخة: $err")
                        onComplete?.invoke(false, err)
                    }
                } else {
                    val err = readRes.exceptionOrNull()?.message ?: "تعذر قراءة الملف"
                    _localBackupState.value = LocalBackupProgressState.Error("خطأ في قراءة ملف النسخة: $err")
                    sharedUserMessage.emit("خطأ في قراءة ملف النسخة: $err")
                    onComplete?.invoke(false, err)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = if (t is OutOfMemoryError) {
                    "حجم ملف النسخة يتجاوز الذاكرة المتاحة للجهاز"
                } else {
                    t.message ?: "خطأ أثناء استعادة النسخة"
                }
                _localBackupState.value = LocalBackupProgressState.Error(errMsg)
                sharedUserMessage.emit(errMsg)
                onComplete?.invoke(false, errMsg)
            } finally {
                _isBackupExporting.value = false
            }
        }
    }
}
