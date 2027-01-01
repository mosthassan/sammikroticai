package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.CurrencyCode
import com.example.core.model.EquityShareMode
import com.example.core.model.ExchangeRate
import com.example.core.model.RateSource
import com.example.core.model.RateZone
import com.example.data.ai.AiKnowledgeRule
import com.example.data.ai.AiTrainingSubmission
import com.example.data.analytics.PlatformUserStats
import com.example.data.auth.AccessCodeEntry
import com.example.data.auth.AgentPermissions
import com.example.data.auth.AppUserRole
import com.example.data.auth.AuthManager
import com.example.data.auth.DocumentVerificationRecord
import com.example.data.auth.EmailIdentityResolution
import com.example.data.auth.GoogleAuthManager
import com.example.data.auth.LinkedPosNetwork
import com.example.data.auth.PosPortalSnapshot
import com.example.data.auth.PosRestockOrder
import com.example.data.auth.PosRestockOrderItem
import com.example.data.auth.PosSupportTicket
import com.example.data.auth.RestockOrderStatus
import com.example.data.auth.TicketCategory
import com.example.data.auth.TicketStatus
import com.example.data.auth.UserProfile
import com.example.data.auth.UserSession
import com.example.data.card.CardBatch
import com.example.data.ledger.InKindAssetItem
import com.example.data.ledger.InvariantCheckResult
import com.example.data.ledger.InvoiceAllocationSpec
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
import com.example.data.network.CardAndQuotaTelemetry
import com.example.data.network.HotspotUser
import com.example.data.network.MikrotikApiClient
import com.example.data.network.NetworkInterfaceTraffic
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.SafeFixActionType
import com.example.data.network.SmartEngineerToolType
import com.example.data.network.UserManagerUser
import com.example.data.network.UserManagerVersion
import com.example.data.notifications.AppNotification
import com.example.data.notifications.NotificationRepository
import com.example.data.repository.AccountingRepository
import com.example.data.reseller.AppResellerRepository
import com.example.data.reseller.ResellerIssuanceOutcome
import com.example.data.sync.CloudBackupMeta
import com.example.data.sync.FirestoreSyncManager
import com.example.data.sync.SyncLogItem
import com.example.data.sync.SyncMetadata
import com.example.data.sync.SyncState
import com.example.data.sync.SyncStatus
import com.example.data.wallet.DigitalWalletGenerationSummary
import com.example.data.wallet.ParsedVoucherCandidate
import com.example.data.wallet.VoucherInspectionReport
import com.example.data.wallet.VoucherTransferPaymentMode
import com.example.data.wallet.VoucherTransferRecord
import com.example.data.wallet.WalletHolderRole
import com.example.data.wallet.WalletVoucher
import com.example.domain.report.CashFlowStatement
import com.example.domain.report.DailyCashRegisterStatement
import com.example.domain.report.MonthlyProfitReport
import com.example.domain.report.PartnerStatementReport
import com.example.domain.report.StatementOfChangesInEquityReport
import com.example.domain.subscription.ActivationVoucher
import com.example.domain.subscription.AppResellerProfile
import com.example.domain.subscription.DynamicSubscriptionConfig
import com.example.domain.subscription.PaymentMethodConfig
import com.example.domain.subscription.PricingCurrency
import com.example.domain.subscription.RepeatTrialConfirmationRequiredException
import com.example.domain.subscription.ResellerApplication
import com.example.domain.subscription.ResellerBusinessType
import com.example.domain.subscription.ResellerQuotaKey
import com.example.domain.subscription.SubscriptionRequest
import com.example.domain.subscription.SubscriptionStatus
import com.example.domain.subscription.SubscriptionTier
import com.example.domain.usecase.AgingReport
import com.example.domain.usecase.BackupRestoreUseCase
import com.example.domain.usecase.BalanceSheetReport
import com.example.domain.usecase.FinancialStatementsUseCase
import com.example.domain.usecase.ImportBatchReport
import com.example.domain.usecase.IncomeStatementReport
import com.example.domain.usecase.StatementOfAccountReport
import com.example.domain.usecase.StatementOfAccountUseCase
import com.example.domain.usecase.YearEndClosingExecutionResult
import com.example.domain.usecase.YearEndClosingOverview
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.SamThemeController
import com.example.ui.theme.ThemePreferencesRepository
import com.example.util.DataJsonHelper
import com.example.util.LicenseManager
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class DashboardSummary(
    val totalSalesPeriodMinor: Long = 0L,
    val totalReceiptsPeriodMinor: Long = 0L,
    val totalExpensesPeriodMinor: Long = 0L,
    val netCashFlowMinor: Long = 0L,
    val totalReceivablesMinor: Long = 0L,
    val totalPayablesMinor: Long = 0L,
    val treasuryBalancesByCurrency: Map<String, Long> = emptyMap(),
    val openInvoiceCount: Int = 0,
    val isBalanced: Boolean = true
)

data class CloudSyncConflictPrompt(
    val remoteMeta: CloudBackupMeta,
    val localReport: com.example.domain.usecase.LocalChangesSinceSyncReport
)

enum class PeriodFilter(val title: String) {
    TODAY("اليوم"),
    THIS_WEEK("هذا الأسبوع"),
    THIS_MONTH("هذا الشهر"),
    ALL_TIME("الكل")
}

data class SmartEngineerUiState(
    val isAuditing: Boolean = false,
    val isAutoFixing: Boolean = false,
    val runningTool: SmartEngineerToolType? = null,
    val auditReport: com.example.data.network.RouterHealthAuditReport? = null,
    val routerInterfaces: List<com.example.data.network.RouterInterfaceOption> = emptyList(),
    val executionLogs: List<com.example.data.network.SmartEngineerExecutionLogEntry> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    val isBusy: Boolean
        get() = isAuditing || isAutoFixing || runningTool != null
}

sealed class LocalBackupProgressState {
    object Idle : LocalBackupProgressState()
    data class InProgress(val message: String, val progress: Float = 0f) : LocalBackupProgressState()
    data class Success(val message: String) : LocalBackupProgressState()
    data class Error(val message: String) : LocalBackupProgressState()
}

/**
 * Lightweight Coordinator ViewModel (Single Responsibility Facade).
 * Delegates domain state & business logic to specialized ViewModels:
 * - [accountingViewModel] (`AccountingViewModel`)
 * - [routerMonitoringViewModel] (`RouterMonitoringViewModel`)
 * - [posWalletViewModel] (`PosWalletViewModel`)
 * - [reportsViewModel] (`ReportsViewModel`)
 * - [cloudAuthViewModel] (`CloudAuthSessionViewModel`)
 *
 * Maintains 100% backward-compatible API surface for all existing Compose screens and tests.
 */
class AppViewModel(application: Application) : AndroidViewModel(application) {

    // Core Infrastructure Singletons
    val db = AppDatabase.getInstance(application)
    val repository = AccountingRepository(db)
    val writer = repository.ledgerWriter
    val invariants = repository.invariants
    val networkRepository = NetworkRepository.getInstance(application)
    val notificationRepository = NotificationRepository(application)
    val appResellerRepository = AppResellerRepository(application)
    val licenseManager = LicenseManager.getInstance(application)

    val statementsUseCase = FinancialStatementsUseCase(db)
    val statementOfAccountUseCase = StatementOfAccountUseCase(db)
    val backupRestoreUseCase = BackupRestoreUseCase(
        db = db,
        deviceDao = networkRepository,
        networkRepository = networkRepository,
        context = application
    )

    val authManager = AuthManager(application)
    val syncManager = FirestoreSyncManager(application, db, backupRestoreUseCase, networkRepository = networkRepository)
    val googleAuthManager = GoogleAuthManager(application)

    private val _userMessage = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val userMessage: SharedFlow<String> = _userMessage.asSharedFlow()

    // Theme Preferences
    val themePreferencesRepository = ThemePreferencesRepository(application)
    private val _themeMode = MutableStateFlow(themePreferencesRepository.getInitialThemeMode())
    val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    // =========================================================================
    // SPECIALIZED DOMAIN VIEWMODELS
    // =========================================================================

    val routerMonitoringViewModel = RouterMonitoringViewModel(
        application = application,
        networkRepository = networkRepository,
        sharedUserMessage = _userMessage,
        externalScope = viewModelScope
    )

    val accountingViewModel: AccountingViewModel = AccountingViewModel(
        application = application,
        db = db,
        repository = repository,
        writer = writer,
        licenseManager = licenseManager,
        networkRepository = networkRepository,
        onRefreshDashboard = { reportsViewModel.refreshDashboard() },
        onCheckLowStockNotifications = { cloudAuthViewModel.checkLowStockNotifications() },
        onPublishPosPortalSnapshot = { partyId -> posWalletViewModel.publishPosPortalSnapshotForParty(partyId) },
        sharedUserMessage = _userMessage,
        externalScope = viewModelScope
    )

    val posWalletViewModel: PosWalletViewModel = PosWalletViewModel(
        application = application,
        db = db,
        writer = writer,
        networkRepository = networkRepository,
        notificationRepository = notificationRepository,
        authManager = authManager,
        syncManager = syncManager,
        licenseManager = licenseManager,
        statementOfAccountUseCase = statementOfAccountUseCase,
        organization = accountingViewModel.organization,
        showSubscriptionLimitDialog = accountingViewModel.showSubscriptionLimitDialog,
        subscriptionLimitReason = accountingViewModel.subscriptionLimitReason,
        onRefreshDashboard = { reportsViewModel.refreshDashboard() },
        onCheckLowStockNotifications = { cloudAuthViewModel.checkLowStockNotifications() },
        onLoadStatementOfAccount = { pid, code, start, end ->
            reportsViewModel.loadStatementOfAccount(pid, code, start, end)
        },
        onClearCurrentPartyStatement = {
            reportsViewModel.loadStatementOfAccount("", "", null, null)
        },
        sharedUserMessage = _userMessage,
        externalScope = viewModelScope
    )

    val reportsViewModel: ReportsViewModel = ReportsViewModel(
        application = application,
        db = db,
        repository = repository,
        networkRepository = networkRepository,
        statementsUseCase = statementsUseCase,
        statementOfAccountUseCase = statementOfAccountUseCase,
        backupRestoreUseCase = backupRestoreUseCase,
        syncManager = syncManager,
        activeRole = authManager.activeRole,
        currentUser = authManager.currentUser,
        cloudPortalSnapshotState = posWalletViewModel._cloudPortalSnapshot,
        resolveCurrentNetworkId = { posWalletViewModel.resolveCurrentNetworkId() },
        sharedUserMessage = _userMessage,
        externalScope = viewModelScope
    )

    val cloudAuthViewModel: CloudAuthSessionViewModel = CloudAuthSessionViewModel(
        application = application,
        db = db,
        authManager = authManager,
        syncManager = syncManager,
        googleAuthManager = googleAuthManager,
        notificationRepository = notificationRepository,
        appResellerRepository = appResellerRepository,
        licenseManager = licenseManager,
        showSubscriptionLimitDialog = accountingViewModel.showSubscriptionLimitDialog,
        resolveCurrentNetworkId = { posWalletViewModel.resolveCurrentNetworkId() },
        resolveCurrentNetworkName = { posWalletViewModel.resolveCurrentNetworkName() },
        resolveCurrentOwnerName = { networkRepository.config.value.ownerName },
        onRefreshDashboard = { reportsViewModel.refreshDashboard() },
        onRunInvariantCheck = { reportsViewModel.runInvariantCheck() },
        onRefreshActivePosNetworkData = { posWalletViewModel.refreshActivePosNetworkData() },
        onSyncPosOrdersAndTickets = { partyId -> posWalletViewModel.syncPosOrdersAndTicketsWithCloud(partyId) },
        onLoadStatementOfAccount = { pid, code, start, end ->
            reportsViewModel.loadStatementOfAccount(pid, code, start, end)
        },
        onWipeLocalTenantWorkspace = {
            posWalletViewModel.release()
            com.example.data.auth.TenantIsolationManager.wipeLocalTenantWorkspace(
                context = application,
                db = db,
                networkRepository = networkRepository,
                routerProfilesRepository = routerMonitoringViewModel.routerProfilesRepository,
                cardStudioRepository = com.example.data.card.CardStudioRepository.getInstance(application),
                notificationRepository = notificationRepository,
                licenseManager = licenseManager
            )
            routerMonitoringViewModel.release()
        },
        onEnsureWorkspaceBoundToTenant = { uid ->
            val wiped = com.example.data.auth.TenantIsolationManager.ensureWorkspaceBoundToTenant(
                context = application,
                newUid = uid,
                db = db,
                networkRepository = networkRepository,
                routerProfilesRepository = routerMonitoringViewModel.routerProfilesRepository,
                cardStudioRepository = com.example.data.card.CardStudioRepository.getInstance(application),
                notificationRepository = notificationRepository,
                licenseManager = licenseManager
            )
            if (wiped) {
                posWalletViewModel.release()
                routerMonitoringViewModel.release()
            }
            wiped
        },
        onFlushPendingDevicesBeforeSignOut = { ownerUid ->
            networkRepository.flushPendingCloudSyncBeforeSignOut(ownerUid)
        },
        sharedUserMessage = _userMessage,
        externalScope = viewModelScope
    )

    // =========================================================================
    // BACKWARD-COMPATIBLE STATE DELEGATION
    // =========================================================================

    // Router Monitoring State
    val routerProfilesRepository get() = routerMonitoringViewModel.routerProfilesRepository
    val routerProfiles: StateFlow<List<RouterConnectionProfile>> get() = routerMonitoringViewModel.routerProfiles
    val activeRouterProfile: StateFlow<RouterConnectionProfile?> get() = routerMonitoringViewModel.activeRouterProfile
    val liveTrafficManager get() = routerMonitoringViewModel.liveTrafficManager
    val liveInterfaces: StateFlow<List<NetworkInterfaceTraffic>> get() = routerMonitoringViewModel.liveInterfaces
    val selectedInterfaceTraffic: StateFlow<NetworkInterfaceTraffic> get() = routerMonitoringViewModel.selectedInterfaceTraffic
    val cardQuotaTelemetry: StateFlow<CardAndQuotaTelemetry> get() = routerMonitoringViewModel.cardQuotaTelemetry
    val isRouterLiveConnected: StateFlow<Boolean> get() = routerMonitoringViewModel.isRouterLiveConnected
    val routerConnectionStatusText: StateFlow<String> get() = routerMonitoringViewModel.routerConnectionStatusText
    val smartEngineerState: StateFlow<SmartEngineerUiState> get() = routerMonitoringViewModel.smartEngineerState
    val networkDiagnosticsState: StateFlow<com.example.data.network.NetworkDiagnosticsUiState>
        get() = routerMonitoringViewModel.networkDiagnosticsState

    // Accounting State & UseCases
    val batchImportUseCase get() = accountingViewModel.batchImportUseCase
    val exchangeRateResolver get() = accountingViewModel.exchangeRateResolver
    val partnerEquityUseCase get() = accountingViewModel.partnerEquityUseCase
    val periodicRevaluationUseCase get() = accountingViewModel.periodicRevaluationUseCase
    val organization: StateFlow<OrganizationEntity?> get() = accountingViewModel.organization
    val allRates: StateFlow<List<CurrencyRateEntity>> get() = accountingViewModel.allRates
    val allParties: StateFlow<List<PartyEntity>> get() = accountingViewModel.allParties
    val allPartners: StateFlow<List<PartyEntity>> get() = accountingViewModel.allPartners
    val allPackages: StateFlow<List<CardPackageEntity>> get() = accountingViewModel.allPackages
    val allTreasuries: StateFlow<List<TreasuryAccountEntity>> get() = accountingViewModel.allTreasuries
    val allDocuments: StateFlow<List<DocumentEntity>> get() = accountingViewModel.allDocuments
    val allAllocations: StateFlow<List<AllocationEntity>> get() = accountingViewModel.allAllocations
    val allAssets: StateFlow<List<AssetEntity>> get() = accountingViewModel.allAssets
    val allPeriods: StateFlow<List<FiscalPeriodEntity>> get() = accountingViewModel.allPeriods
    val allStockMovements: StateFlow<List<StockMovementEntity>> get() = accountingViewModel.allStockMovements
    val trialBalance: StateFlow<List<AccountBalanceRow>> get() = accountingViewModel.trialBalance
    val allAccounts: StateFlow<List<AccountEntity>> get() = accountingViewModel.allAccounts
    val totalActiveInvoicesCount: StateFlow<Int> get() = accountingViewModel.totalActiveInvoicesCount
    val monthlyActiveInvoicesCount: StateFlow<Int> get() = accountingViewModel.monthlyActiveInvoicesCount
    val showSubscriptionLimitDialog: MutableStateFlow<Boolean> get() = accountingViewModel.showSubscriptionLimitDialog
    val subscriptionLimitReason: MutableStateFlow<String> get() = accountingViewModel.subscriptionLimitReason
    val yearEndOverview: StateFlow<YearEndClosingOverview?> get() = accountingViewModel.yearEndOverview
    val isYearEndBusy: StateFlow<Boolean> get() = accountingViewModel.isYearEndBusy
    val lastClosingResult: StateFlow<YearEndClosingExecutionResult?> get() = accountingViewModel.lastClosingResult
    val retainedEarningsBalanceMinor: StateFlow<Long> get() = accountingViewModel.retainedEarningsBalanceMinor

    // Reports & Backup State
    val selectedPeriodFilter: MutableStateFlow<PeriodFilter> get() = reportsViewModel.selectedPeriodFilter
    val dashboardSummary: StateFlow<DashboardSummary> get() = reportsViewModel.dashboardSummary
    val incomeStatement: StateFlow<IncomeStatementReport?> get() = reportsViewModel.incomeStatement
    val monthlyProfitReport: StateFlow<MonthlyProfitReport?> get() = reportsViewModel.monthlyProfitReport
    val partnerStatement: StateFlow<PartnerStatementReport?> get() = reportsViewModel.partnerStatement
    val changesInEquity: StateFlow<StatementOfChangesInEquityReport?> get() = reportsViewModel.changesInEquity
    val cashFlowStatement: StateFlow<CashFlowStatement?> get() = reportsViewModel.cashFlowStatement
    val dailyCashRegister: StateFlow<DailyCashRegisterStatement?> get() = reportsViewModel.dailyCashRegister
    val balanceSheet: StateFlow<BalanceSheetReport?> get() = reportsViewModel.balanceSheet
    val agingReport: StateFlow<AgingReport?> get() = reportsViewModel.agingReport
    val currentPartyStatement: StateFlow<StatementOfAccountReport?> get() = reportsViewModel.currentPartyStatement
    val invariantResult: StateFlow<InvariantCheckResult?> get() = reportsViewModel.invariantResult
    val lastLocalBackupTime: StateFlow<Long?> get() = reportsViewModel.lastLocalBackupTime
    val isBackupExporting: StateFlow<Boolean> get() = reportsViewModel.isBackupExporting
    val localBackupState: StateFlow<LocalBackupProgressState> get() = reportsViewModel.localBackupState

    // POS & Digital Wallet State
    val activeAgentPermissions: StateFlow<AgentPermissions> get() = posWalletViewModel.activeAgentPermissions
    val isOnboardingComplete: StateFlow<Boolean> get() = posWalletViewModel.isOnboardingComplete
    val accessCodes: StateFlow<List<AccessCodeEntry>> get() = posWalletViewModel.accessCodes
    val linkedPosNetworks: StateFlow<List<LinkedPosNetwork>> get() = posWalletViewModel.linkedPosNetworks
    val documentVerifications: StateFlow<Map<String, DocumentVerificationRecord>> get() = posWalletViewModel.documentVerifications
    val posRestockOrders: StateFlow<List<PosRestockOrder>> get() = posWalletViewModel.posRestockOrders
    val posSupportTickets: StateFlow<List<PosSupportTicket>> get() = posWalletViewModel.posSupportTickets
    val pendingPosInboxCount: StateFlow<Int> get() = posWalletViewModel.pendingPosInboxCount
    val cloudPortalSnapshot: StateFlow<PosPortalSnapshot?> get() = posWalletViewModel.cloudPortalSnapshot
    val isLoadingPortalArchive: StateFlow<Boolean> get() = posWalletViewModel.isLoadingPortalArchive
    val isBulkRepublishingPosSnapshots: StateFlow<Boolean> get() = posWalletViewModel.isBulkRepublishingPosSnapshots
    val isLinkingPosNetwork: StateFlow<Boolean> get() = posWalletViewModel.isLinkingPosNetwork
    val posCloudSyncStatusByCode: StateFlow<Map<String, String>> get() = posWalletViewModel.posCloudSyncStatusByCode
    val walletVouchers: StateFlow<List<WalletVoucher>> get() = posWalletViewModel.walletVouchers
    val voucherTransfers: StateFlow<List<VoucherTransferRecord>> get() = posWalletViewModel.voucherTransfers
    val isWalletSyncing: StateFlow<Boolean> get() = posWalletViewModel.isWalletSyncing
    val walletSyncError: StateFlow<String?> get() = posWalletViewModel.walletSyncError
    val pendingVoucherDispatch: StateFlow<com.example.data.wallet.PendingWalletVoucherDispatch?>
        get() = posWalletViewModel.pendingVoucherDispatch
    val isConfirmingPendingVoucher: StateFlow<Boolean>
        get() = posWalletViewModel.isConfirmingPendingVoucher

    // Auth, Cloud Sync, Subscription, Reseller & Notification State
    val currentUser: StateFlow<UserSession?> get() = cloudAuthViewModel.currentUser
    val activeRole: StateFlow<AppUserRole> get() = cloudAuthViewModel.activeRole
    val authError: StateFlow<String?> get() = cloudAuthViewModel.authError
    val isAuthLoading: StateFlow<Boolean> get() = cloudAuthViewModel.isAuthLoading
    val currentUserProfile: StateFlow<UserProfile?> get() = cloudAuthViewModel.currentUserProfile
    val syncStatus: StateFlow<SyncStatus> get() = cloudAuthViewModel.syncStatus
    val lastSyncTimestamp: StateFlow<String?> get() = cloudAuthViewModel.lastSyncTimestamp
    val autoSyncEnabled: StateFlow<Boolean> get() = cloudAuthViewModel.autoSyncEnabled
    val autoBackupStatus: StateFlow<com.example.data.sync.AutoCloudBackupStatus> get() = cloudAuthViewModel.autoBackupStatus
    val syncState: StateFlow<SyncState> get() = cloudAuthViewModel.syncState
    val syncMetadata: StateFlow<SyncMetadata?> get() = cloudAuthViewModel.syncMetadata
    val syncHistory: StateFlow<List<SyncLogItem>> get() = cloudAuthViewModel.syncHistory
    val notifications: StateFlow<List<AppNotification>> get() = cloudAuthViewModel.notifications
    val unreadNotificationsCount: StateFlow<Int> get() = cloudAuthViewModel.unreadNotificationsCount
    val subscriptionStatus get() = cloudAuthViewModel.subscriptionStatus
    val subscriptionSettings: StateFlow<DynamicSubscriptionConfig> get() = cloudAuthViewModel.subscriptionSettings
    val userSubscriptionRequests: StateFlow<List<SubscriptionRequest>> get() = cloudAuthViewModel.userSubscriptionRequests
    val adminSubscriptionRequests: StateFlow<List<SubscriptionRequest>> get() = cloudAuthViewModel.adminSubscriptionRequests
    val isLoadingSubscriptionRequests: StateFlow<Boolean> get() = cloudAuthViewModel.isLoadingSubscriptionRequests
    val adminSubscriptionRequestsError: StateFlow<String?> get() = cloudAuthViewModel.adminSubscriptionRequestsError
    val pendingAdminSubscriptionRequestsCount: StateFlow<Int> get() = cloudAuthViewModel.pendingAdminSubscriptionRequestsCount
    val adminActiveSubscribers: StateFlow<List<com.example.domain.subscription.AdminSubscriberRecord>> get() = cloudAuthViewModel.adminActiveSubscribers
    val isLoadingActiveSubscribers: StateFlow<Boolean> get() = cloudAuthViewModel.isLoadingActiveSubscribers
    val adminActiveSubscribersError: StateFlow<String?> get() = cloudAuthViewModel.adminActiveSubscribersError
    val inspectedCustomer: StateFlow<com.example.domain.subscription.AdminCustomerInspectionResult?> get() = cloudAuthViewModel.inspectedCustomer
    val deviceLockConflict: StateFlow<com.example.domain.subscription.DeviceLockConflictState?> get() = cloudAuthViewModel.deviceLockConflict
    val isInspectingCustomer: StateFlow<Boolean> get() = cloudAuthViewModel.isInspectingCustomer
    val inspectCustomerError: StateFlow<String?> get() = cloudAuthViewModel.inspectCustomerError
    val isAdmin: StateFlow<Boolean> get() = cloudAuthViewModel.isAdmin
    val platformUserStats: StateFlow<PlatformUserStats> get() = cloudAuthViewModel.platformUserStats
    val currentResellerProfile: StateFlow<AppResellerProfile?> get() = cloudAuthViewModel.currentResellerProfile
    val adminResellersList: StateFlow<List<AppResellerProfile>> get() = cloudAuthViewModel.adminResellersList
    val isLoadingResellers: StateFlow<Boolean> get() = cloudAuthViewModel.isLoadingResellers
    val adminResellersError: StateFlow<String?> get() = cloudAuthViewModel.adminResellersError
    val resellerVouchers: StateFlow<List<ActivationVoucher>> get() = cloudAuthViewModel.resellerVouchers
    val adminInspectedResellerVouchers: StateFlow<List<ActivationVoucher>> get() = cloudAuthViewModel.adminInspectedResellerVouchers
    val isLoadingAdminResellerVouchers: StateFlow<Boolean> get() = cloudAuthViewModel.isLoadingAdminResellerVouchers
    val currentResellerApplication: StateFlow<ResellerApplication?> get() = cloudAuthViewModel.currentResellerApplication
    val adminResellerApplications: StateFlow<List<ResellerApplication>> get() = cloudAuthViewModel.adminResellerApplications
    val isLoadingResellerApplications: StateFlow<Boolean> get() = cloudAuthViewModel.isLoadingResellerApplications
    val adminResellerApplicationsError: StateFlow<String?> get() = cloudAuthViewModel.adminResellerApplicationsError
    val pendingCloudRestorePrompt get() = cloudAuthViewModel.pendingCloudRestorePrompt
    val pendingSyncOverwriteConflictPrompt get() = cloudAuthViewModel.pendingSyncOverwriteConflictPrompt
    val signingDiagnostics: StateFlow<com.example.util.SigningDiagnosticsReport?> get() = cloudAuthViewModel.signingDiagnostics
    val adminTrainingSubmissions: StateFlow<List<AiTrainingSubmission>> get() = cloudAuthViewModel.adminTrainingSubmissions
    val adminKnowledgeRules: StateFlow<List<AiKnowledgeRule>> get() = cloudAuthViewModel.adminKnowledgeRules
    val isLoadingAiTraining: StateFlow<Boolean> get() = cloudAuthViewModel.isLoadingAiTraining
    val aiTrainingActionMessage: StateFlow<String?> get() = cloudAuthViewModel.aiTrainingActionMessage

    init {
        com.example.data.sync.AutoCloudBackupCoordinator.attachDatabaseObserver(application, db)
        SamThemeController.applyMode(_themeMode.value)
        viewModelScope.launch {
            themePreferencesRepository.themeModeFlow.collect { mode ->
                _themeMode.value = mode
                SamThemeController.applyMode(mode)
            }
        }
        viewModelScope.launch {
            networkRepository.config.collect { conf ->
                CurrencyCode.FUNCTIONAL = conf.baseCurrency
            }
        }
        reportsViewModel.refreshDashboard()
        reportsViewModel.runInvariantCheck()
        if (routerMonitoringViewModel.activeRouterProfile.value?.isActive == true) {
            routerMonitoringViewModel.refreshRealRouterData()
        }
        licenseManager.currentUserEmail = currentUser.value?.email
        val user = currentUser.value
        if (user != null && user.isSignedIn) {
            when (user.role) {
                AppUserRole.NETWORK_OWNER -> cloudAuthViewModel.triggerInitialCloudSyncOnLogin(user)
                AppUserRole.POS_MERCHANT -> posWalletViewModel.refreshActivePosNetworkData()
                AppUserRole.DISTRIBUTOR_AGENT -> posWalletViewModel.syncPosOrdersAndTicketsWithCloud()
            }
        } else {
            cloudAuthViewModel.checkForRemoteBackupIfEmpty()
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        _themeMode.value = mode
        SamThemeController.applyMode(mode)
        viewModelScope.launch { themePreferencesRepository.setThemeMode(mode) }
    }

    // =========================================================================
    // ROUTER MONITORING DELEGATIONS
    // =========================================================================

    suspend fun fetchHotspotUsers(): Result<List<HotspotUser>> = routerMonitoringViewModel.fetchHotspotUsers()
    suspend fun safelyDeleteExpiredHotspotUsers(profileName: String, expectedIds: Set<String>): Result<Int> =
        routerMonitoringViewModel.safelyDeleteExpiredHotspotUsers(profileName, expectedIds)
    suspend fun fetchUserManagerUsers(): Result<List<UserManagerUser>> = routerMonitoringViewModel.fetchUserManagerUsers()
    suspend fun toggleUserManagerUserDisabled(
        userId: String,
        username: String,
        version: UserManagerVersion,
        disable: Boolean
    ): Result<Unit> = routerMonitoringViewModel.toggleUserManagerUserDisabled(userId, username, version, disable)
    suspend fun safelyDeleteExpiredUserManagerUsers(profileName: String, expectedIds: Set<String>): Result<Int> =
        routerMonitoringViewModel.safelyDeleteExpiredUserManagerUsers(profileName, expectedIds)
    fun selectActiveRouter(profileId: String, onConnected: () -> Unit = {}) =
        routerMonitoringViewModel.selectActiveRouter(profileId, onConnected)
    fun selectTrafficInterface(interfaceId: String) = routerMonitoringViewModel.selectTrafficInterface(interfaceId)
    fun setRouterTrafficMonitoringActive(active: Boolean) = routerMonitoringViewModel.setRouterTrafficMonitoringActive(active)
    suspend fun verifyAndConnectRouter(
        profile: RouterConnectionProfile,
        connectMode: com.example.data.network.RouterConnectMode = com.example.data.network.RouterConnectMode.AUTO
    ): Result<MikrotikApiClient.QuickVerifyResult> =
        routerMonitoringViewModel.verifyAndConnectRouter(profile, connectMode = connectMode)
    fun refreshRealRouterData() = routerMonitoringViewModel.refreshRealRouterData()
    fun runSmartEngineerHealthAudit() = routerMonitoringViewModel.runSmartEngineerHealthAudit()
    fun executeSelectedSmartEngineerFixes(selectedActions: Set<SafeFixActionType>) =
        routerMonitoringViewModel.executeSelectedSmartEngineerFixes(selectedActions)
    fun executeSmartEngineerTool(tool: SmartEngineerToolType, wan1: String? = null, wan2: String? = null) =
        routerMonitoringViewModel.executeSmartEngineerTool(tool, wan1, wan2)
    fun clearSmartEngineerExecutionLogs() = routerMonitoringViewModel.clearSmartEngineerExecutionLogs()
    fun setNetworkDiagnosticsScreenVisible(visible: Boolean) =
        routerMonitoringViewModel.setNetworkDiagnosticsScreenVisible(visible)
    fun setNetworkDiagnosticsAutoRefresh(enabled: Boolean) =
        routerMonitoringViewModel.setNetworkDiagnosticsAutoRefresh(enabled)
    fun runNetworkDiagnosticsScan() = routerMonitoringViewModel.runNetworkDiagnosticsScan()
    fun toggleDiagnosticTrustedMac(macAddress: String) =
        routerMonitoringViewModel.toggleDiagnosticTrustedMac(macAddress)
    fun toggleShowDiffWithHealthy() = routerMonitoringViewModel.toggleShowDiffWithHealthy()

    // =========================================================================
    // ACCOUNTING DELEGATIONS
    // =========================================================================

    fun dismissSubscriptionLimitDialog() = accountingViewModel.dismissSubscriptionLimitDialog()
    fun postQuickSale(partyId: String, packageId: String?, description: String, quantity: Int, unitPriceMinor: Long, cashPaidMinor: Long, treasuryId: String, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.postQuickSale(partyId, packageId, description, quantity, unitPriceMinor, cashPaidMinor, treasuryId, idempotencyKey, onSuccess)
    fun postSalesInvoice(partyId: String, cardItems: List<SalesItemSpec>, serviceItems: List<SalesItemSpec>, currency: CurrencyCode, exchangeRate: ExchangeRate, notes: String, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.postSalesInvoice(partyId, cardItems, serviceItems, currency, exchangeRate, notes, idempotencyKey, onSuccess)
    fun postSalesInvoiceWithSettlement(partyId: String, cardItems: List<SalesItemSpec>, serviceItems: List<SalesItemSpec> = emptyList(), currency: CurrencyCode = CurrencyCode.YER, exchangeRate: ExchangeRate = ExchangeRate.parity(CurrencyCode.YER), cashPaidMinor: Long = 0L, treasuryId: String = "TR_MAIN_YER", notes: String = "", idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.postSalesInvoiceWithSettlement(partyId, cardItems, serviceItems, currency, exchangeRate, cashPaidMinor, treasuryId, notes, idempotencyKey, onSuccess)
    fun getCustomerReceivableBalances(onResult: (Map<String, Long>) -> Unit) = accountingViewModel.getCustomerReceivableBalances(onResult)
    fun postCustomerReceipt(partyId: String, treasuryId: String, amountOrigMinor: Long, currency: CurrencyCode, exchangeRate: ExchangeRate, allocations: List<InvoiceAllocationSpec>, notes: String, rateZone: RateZone = RateZone.DEFAULT, rateSource: RateSource = RateSource.SYSTEM_DAILY, idempotencyKey: String? = null, onError: (String) -> Unit = {}, onDocumentCreated: (DocumentEntity) -> Unit = {}, onSuccess: () -> Unit) =
        accountingViewModel.postCustomerReceipt(partyId, treasuryId, amountOrigMinor, currency, exchangeRate, allocations, notes, rateZone, rateSource, idempotencyKey, onError, onDocumentCreated, onSuccess)
    fun postPaymentVoucher(recipientPartyId: String, treasuryId: String, amountOrigMinor: Long, currency: CurrencyCode, exchangeRate: ExchangeRate, paymentType: PaymentVoucherType, customExpenseCode: String? = null, invoiceAllocations: List<InvoiceAllocationSpec> = emptyList(), notes: String, rateZone: RateZone = RateZone.DEFAULT, rateSource: RateSource = RateSource.SYSTEM_DAILY, idempotencyKey: String? = null, onError: (String) -> Unit = {}, onDocumentCreated: (DocumentEntity) -> Unit = {}, onSuccess: () -> Unit) =
        accountingViewModel.postPaymentVoucher(recipientPartyId, treasuryId, amountOrigMinor, currency, exchangeRate, paymentType, customExpenseCode, invoiceAllocations, notes, rateZone, rateSource, idempotencyKey, onError, onDocumentCreated, onSuccess)
    fun postCurrencyExchange(sourceTreasuryId: String, sourceAmountOrigMinor: Long, destTreasuryId: String, destAmountOrigMinor: Long, notes: String, rateZone: RateZone = RateZone.DEFAULT, rateSource: RateSource = RateSource.SYSTEM_DAILY, idempotencyKey: String? = null, onError: (String) -> Unit = {}, onSuccess: () -> Unit) =
        accountingViewModel.postCurrencyExchange(sourceTreasuryId, sourceAmountOrigMinor, destTreasuryId, destAmountOrigMinor, notes, rateZone, rateSource, idempotencyKey, onError, onSuccess)
    fun postCurrencyExchange(sourceTreasuryId: String, sourceAmountOrigMinor: Long, destTreasuryId: String, destAmountOrigMinor: Long, notes: String, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.postCurrencyExchange(sourceTreasuryId, sourceAmountOrigMinor, destTreasuryId, destAmountOrigMinor, notes, idempotencyKey, onSuccess)
    fun postCapitalReceipt(partnerPartyId: String, treasuryId: String, amountOrigMinor: Long, currency: CurrencyCode, exchangeRate: ExchangeRate, notes: String, rateZone: RateZone = RateZone.DEFAULT, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.postCapitalReceipt(partnerPartyId, treasuryId, amountOrigMinor, currency, exchangeRate, notes, rateZone, idempotencyKey, onSuccess)
    fun postInKindCapitalContribution(partnerPartyId: String, assetName: String, amountOrigMinor: Long, currency: CurrencyCode, exchangeRate: ExchangeRate, usefulLifeMonths: Int, notes: String, rateZone: RateZone = RateZone.DEFAULT, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.postInKindCapitalContribution(partnerPartyId, assetName, amountOrigMinor, currency, exchangeRate, usefulLifeMonths, notes, rateZone, idempotencyKey, onSuccess)
    fun postMultiAssetInKindCapitalContribution(partnerPartyId: String, assets: List<InKindAssetItem>, currency: CurrencyCode, exchangeRate: ExchangeRate, notes: String, rateZone: RateZone = RateZone.DEFAULT, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.postMultiAssetInKindCapitalContribution(partnerPartyId, assets, currency, exchangeRate, notes, rateZone, idempotencyKey, onSuccess)
    fun getPartnerCapitalBalanceFlow(partnerId: String): Flow<Long> = accountingViewModel.getPartnerCapitalBalanceFlow(partnerId)
    fun getPartnerCurrentBalanceFlow(partnerId: String): Flow<Long> = accountingViewModel.getPartnerCurrentBalanceFlow(partnerId)
    fun getTotalCapitalBalanceFlow(): Flow<Long> = accountingViewModel.getTotalCapitalBalanceFlow()
    fun setEquityShareMode(mode: EquityShareMode) = accountingViewModel.setEquityShareMode(mode)
    fun executeProfitDistribution(fiscalYear: Int, totalProfitMinor: Long, notes: String = "", onSuccess: () -> Unit) =
        accountingViewModel.executeProfitDistribution(fiscalYear, totalProfitMinor, notes, onSuccess)
    fun getDocumentsByPartyFlow(partyId: String): Flow<List<DocumentEntity>> = accountingViewModel.getDocumentsByPartyFlow(partyId)
    fun runPeriodicRevaluation(fiscalYear: Int = com.example.core.time.AppClock.todayLocalDate().year, dateEpochDay: Long = com.example.core.time.AppClock.todayEpochDay(), rateZone: RateZone = RateZone.SANAA, notes: String? = null) =
        accountingViewModel.runPeriodicRevaluation(fiscalYear, dateEpochDay, rateZone, notes)
    fun postPurchaseInvoice(vendorPartyId: String, currency: CurrencyCode, exchangeRate: ExchangeRate, items: List<PurchaseItemSpec>, notes: String, rateZone: RateZone = RateZone.DEFAULT, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.postPurchaseInvoice(vendorPartyId, currency, exchangeRate, items, notes, rateZone, idempotencyKey, onSuccess)
    fun addExchangeRate(currency: CurrencyCode, zone: RateZone, rateMicros: Long, effectiveDateEpochDay: Long, createdBy: String = "USER", reason: String = "", confirmSignificantChange: Boolean = false, onSuccess: () -> Unit = {}, onError: (Throwable) -> Unit = {}) =
        accountingViewModel.addExchangeRate(currency, zone, rateMicros, effectiveDateEpochDay, createdBy, reason, confirmSignificantChange, onSuccess, onError)
    fun postPurchaseInvoiceWithSettlement(vendorName: String, isCash: Boolean, treasuryId: String?, currency: CurrencyCode, exchangeRate: ExchangeRate, items: List<PurchaseItemSpec>, notes: String, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.postPurchaseInvoiceWithSettlement(vendorName, isCash, treasuryId, currency, exchangeRate, items, notes, idempotencyKey, onSuccess)
    fun postCreditNote(partyId: String, amountOrigMinor: Long, currency: CurrencyCode, exchangeRate: ExchangeRate, returnPackageId: String?, returnQty: Int, notes: String, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.postCreditNote(partyId, amountOrigMinor, currency, exchangeRate, returnPackageId, returnQty, notes, idempotencyKey, onSuccess)
    fun postTreasuryTransfer(sourceTreasuryId: String, sourceAmountOrigMinor: Long, sourceCurrency: CurrencyCode, sourceRate: ExchangeRate, destTreasuryId: String, destAmountOrigMinor: Long, destCurrency: CurrencyCode, destRate: ExchangeRate, notes: String, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.postTreasuryTransfer(sourceTreasuryId, sourceAmountOrigMinor, sourceCurrency, sourceRate, destTreasuryId, destAmountOrigMinor, destCurrency, destRate, notes, idempotencyKey, onSuccess)
    fun runDepreciation(assetId: String, year: Int, month: Int) = accountingViewModel.runDepreciation(assetId, year, month)
    fun disposeAsset(assetId: String, salvageProceedsMinor: Long, treasuryId: String?, notes: String, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.disposeAsset(assetId, salvageProceedsMinor, treasuryId, notes, idempotencyKey, onSuccess)
    fun voidDocument(docId: String, reason: String, onSuccess: () -> Unit) = accountingViewModel.voidDocument(docId, reason, onSuccess)
    fun getDocumentItems(docId: String, onResult: (List<DocumentItemEntity>) -> Unit) = accountingViewModel.getDocumentItems(docId, onResult)
    fun receiveCardStock(packageId: String, quantity: Int, notes: String, onSuccess: () -> Unit) = accountingViewModel.receiveCardStock(packageId, quantity, notes, onSuccess)
    fun adjustCardStock(packageId: String, adjustmentQty: Int, reason: String, onSuccess: () -> Unit) = accountingViewModel.adjustCardStock(packageId, adjustmentQty, reason, onSuccess)
    fun reconcileTreasuryCash(treasuryId: String, actualCountMinor: Long, notes: String, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.reconcileTreasuryCash(treasuryId, actualCountMinor, notes, idempotencyKey, onSuccess)
    fun executeYearEndClosing(fiscalYear: Int, memo: String, idempotencyKey: String? = null, onSuccess: () -> Unit) =
        accountingViewModel.executeYearEndClosing(fiscalYear, memo, idempotencyKey, onSuccess)
    fun setPeriodClosed(year: Int, month: Int, isClosed: Boolean, reason: String = "") =
        accountingViewModel.setPeriodClosed(year, month, isClosed, reason)
    fun loadYearEndOverview(fiscalYear: Int) = accountingViewModel.loadYearEndOverview(fiscalYear)
    fun refreshRetainedEarningsBalance() = accountingViewModel.refreshRetainedEarningsBalance()
    fun clearLastClosingResult() = accountingViewModel.clearLastClosingResult()
    fun runRemainingDepreciationForYear(fiscalYear: Int) = accountingViewModel.runRemainingDepreciationForYear(fiscalYear)
    fun runYearEndPeriodicRevaluation(fiscalYear: Int) = accountingViewModel.runYearEndPeriodicRevaluation(fiscalYear)
    fun reconcileTreasuryForYearEnd(fiscalYear: Int, treasuryId: String, actualCountMinor: Long, notes: String, onSuccess: () -> Unit = {}) =
        accountingViewModel.reconcileTreasuryForYearEnd(fiscalYear, treasuryId, actualCountMinor, notes, onSuccess)
    fun executeWizardYearEndClosing(fiscalYear: Int, memo: String, onSuccess: (YearEndClosingExecutionResult) -> Unit = {}) =
        accountingViewModel.executeWizardYearEndClosing(fiscalYear, memo, onSuccess)
    fun insertParty(party: PartyEntity, onSuccess: () -> Unit) = accountingViewModel.insertParty(party, onSuccess)
    fun updateParty(party: PartyEntity, onSuccess: () -> Unit) = accountingViewModel.updateParty(party, onSuccess)
    fun setPartyActive(partyId: String, isActive: Boolean) = accountingViewModel.setPartyActive(partyId, isActive)
    fun insertPackage(pkg: CardPackageEntity, onSuccess: () -> Unit) {
        accountingViewModel.insertPackage(pkg) {
            posWalletViewModel.syncNetworkPackagesForActiveRole()
            onSuccess()
        }
    }
    fun updatePackage(pkg: CardPackageEntity, onSuccess: () -> Unit) {
        accountingViewModel.updatePackage(pkg) {
            posWalletViewModel.syncNetworkPackagesForActiveRole()
            onSuccess()
        }
    }
    fun syncNetworkPackagesForActiveRole() = posWalletViewModel.syncNetworkPackagesForActiveRole()
    fun setPackageActive(packageId: String, isActive: Boolean) = accountingViewModel.setPackageActive(packageId, isActive)
    fun insertTreasury(treasury: TreasuryAccountEntity, onSuccess: () -> Unit) = accountingViewModel.insertTreasury(treasury, onSuccess)
    fun importInvoicesBatch(jsonString: String, onReport: (ImportBatchReport) -> Unit) = accountingViewModel.importInvoicesBatch(jsonString, onReport)
    fun importPartiesList(parties: List<PartyEntity>) = accountingViewModel.importPartiesList(parties)
    fun postImportedPurchases(drafts: List<DataJsonHelper.ImportedPurchaseDraft>) = accountingViewModel.postImportedPurchases(drafts)

    // =========================================================================
    // REPORTS & BACKUP DELEGATIONS
    // =========================================================================

    fun refreshDashboard() = reportsViewModel.refreshDashboard()
    fun setPeriodFilter(filter: PeriodFilter) = reportsViewModel.setPeriodFilter(filter)
    fun runInvariantCheck() = reportsViewModel.runInvariantCheck()
    fun loadStatementOfAccount(partyId: String, controlAccountCode: String, startEpoch: Long?, endEpoch: Long?) =
        reportsViewModel.loadStatementOfAccount(partyId, controlAccountCode, startEpoch, endEpoch)
    fun loadIncomeStatement(startEpoch: Long?, endEpoch: Long?) = reportsViewModel.loadIncomeStatement(startEpoch, endEpoch)
    fun loadMonthlyProfitReport(fiscalYear: Int) = reportsViewModel.loadMonthlyProfitReport(fiscalYear)
    fun loadPartnerStatement(partnerPartyId: String, fromEpochDay: Long, toEpochDay: Long) =
        reportsViewModel.loadPartnerStatement(partnerPartyId, fromEpochDay, toEpochDay)
    fun loadChangesInEquity(fromEpochDay: Long, toEpochDay: Long) = reportsViewModel.loadChangesInEquity(fromEpochDay, toEpochDay)
    fun loadCashFlowStatement(fromEpochDay: Long, toEpochDay: Long) = reportsViewModel.loadCashFlowStatement(fromEpochDay, toEpochDay)
    fun loadDailyCashRegister(treasuryId: String, fromEpochDay: Long, toEpochDay: Long) =
        reportsViewModel.loadDailyCashRegister(treasuryId, fromEpochDay, toEpochDay)
    fun loadBalanceSheet(asOfDateEpoch: Long) = reportsViewModel.loadBalanceSheet(asOfDateEpoch)
    fun loadAgingReport(asOfDateEpoch: Long) = reportsViewModel.loadAgingReport(asOfDateEpoch)
    fun exportBackup(onExported: (String) -> Unit) = reportsViewModel.exportBackup(onExported)
    fun exportBackupForClipboard(onCopySafe: (String) -> Unit, onTooLarge: (String) -> Unit) =
        reportsViewModel.exportBackupForClipboard(onCopySafe, onTooLarge)
    fun restoreBackup(json: String, onComplete: () -> Unit) = reportsViewModel.restoreBackup(json, onComplete)
    fun exportAndShareLocalBackup(context: Context, onResult: ((Boolean, String) -> Unit)? = null) =
        reportsViewModel.exportAndShareLocalBackup(context, onResult)
    fun restoreBackupFromUri(context: Context, uri: Uri, onComplete: ((Boolean, String) -> Unit)? = null) =
        reportsViewModel.restoreBackupFromUri(context, uri, onComplete)

    // =========================================================================
    // POS & DIGITAL VOUCHER WALLET DELEGATIONS
    // =========================================================================

    fun resolveCurrentNetworkId(): String = posWalletViewModel.resolveCurrentNetworkId()
    fun resolveCurrentNetworkName(): String = posWalletViewModel.resolveCurrentNetworkName()
    fun createOrUpdateAgentInviteCode(agentName: String, agentEmail: String = "", agentPin: String = "", agentPhone: String = "", permissions: AgentPermissions = AgentPermissions(), existingCode: String? = null, onCreated: (AccessCodeEntry) -> Unit = {}) =
        posWalletViewModel.createOrUpdateAgentInviteCode(agentName, agentEmail, agentPin, agentPhone, permissions, existingCode, onCreated)
    fun updateAgentPermissions(code: String, permissions: AgentPermissions) = posWalletViewModel.updateAgentPermissions(code, permissions)
    fun generateOrGetPosTransparencyCode(partyId: String, partyName: String, partyPhone: String = "", partyEmail: String = "", forceNew: Boolean = false, onGenerated: (AccessCodeEntry) -> Unit = {}, onCloudSyncResult: ((Result<Unit>) -> Unit)? = null): AccessCodeEntry? =
        posWalletViewModel.generateOrGetPosTransparencyCode(partyId, partyName, partyPhone, partyEmail, forceNew, onGenerated, onCloudSyncResult)
    fun setAccessCodeActive(code: String, isActive: Boolean) = posWalletViewModel.setAccessCodeActive(code, isActive)
    fun deleteAccessCode(code: String) = posWalletViewModel.deleteAccessCode(code)
    fun syncAccessCodesWithCloud() = posWalletViewModel.syncAccessCodesWithCloud()
    fun loginWithAgentInviteCode(codeInput: String, nameOrPinInput: String, emailInput: String = "", onSuccess: (UserSession) -> Unit = {}, onError: (String) -> Unit = {}) =
        posWalletViewModel.loginWithAgentInviteCode(codeInput, nameOrPinInput, emailInput, onSuccess, onError)
    fun loginWithPosTransparencyCode(codeInput: String, emailInput: String = "", onSuccess: (UserSession) -> Unit = {}, onError: (String) -> Unit = {}) =
        posWalletViewModel.loginWithPosTransparencyCode(codeInput, emailInput, onSuccess, onError)
    fun linkNewPosNetworkByCode(codeInput: String, onSuccess: (LinkedPosNetwork) -> Unit = {}, onError: (String) -> Unit = {}) =
        posWalletViewModel.linkNewPosNetworkByCode(codeInput, onSuccess, onError)
    fun switchPosNetwork(link: LinkedPosNetwork) = posWalletViewModel.switchPosNetwork(link)
    fun refreshActivePosNetworkData() = posWalletViewModel.refreshActivePosNetworkData()
    fun publishPosPortalSnapshotForParty(partyId: String) = posWalletViewModel.publishPosPortalSnapshotForParty(partyId)
    fun republishAllPosPortalSnapshots(onComplete: (succeeded: Int, total: Int) -> Unit = { _, _ -> }) =
        posWalletViewModel.republishAllPosPortalSnapshots(onComplete)
    fun startPosPortalSnapshotRealtimeSync() =
        posWalletViewModel.startPosPortalSnapshotRealtimeSync { snapshot ->
            reportsViewModel.applyPortalSnapshotToStatement(snapshot)
        }
    fun stopPosPortalSnapshotRealtimeSync() = posWalletViewModel.stopPosPortalSnapshotRealtimeSync()
    fun loadNextPosPortalArchivePage() =
        posWalletViewModel.loadNextPosPortalArchivePage { merged ->
            reportsViewModel.applyPortalSnapshotToStatement(merged)
        }
    fun getDocumentVerificationStatus(documentId: String, partyId: String = ""): DocumentVerificationRecord =
        posWalletViewModel.getDocumentVerificationStatus(documentId, partyId)
    fun confirmDocumentReceiptByPos(documentId: String, partyId: String, onConfirmed: (DocumentVerificationRecord) -> Unit = {}) =
        posWalletViewModel.confirmDocumentReceiptByPos(documentId, partyId, onConfirmed)
    fun disputeDocumentByPos(documentId: String, partyId: String, disputeNote: String, onDisputed: (DocumentVerificationRecord) -> Unit = {}) =
        posWalletViewModel.disputeDocumentByPos(documentId, partyId, disputeNote, onDisputed)
    fun syncPartyVerificationsWithCloud(partyId: String) = posWalletViewModel.syncPartyVerificationsWithCloud(partyId)
    fun submitPosRestockOrder(partyId: String, partyName: String, items: List<PosRestockOrderItem>, note: String? = null, onSubmitted: (PosRestockOrder) -> Unit = {}) =
        posWalletViewModel.submitPosRestockOrder(partyId, partyName, items, note, onSubmitted)
    fun updatePosRestockOrderStatus(orderId: String, newStatus: RestockOrderStatus, handledBy: String? = null, onUpdated: (PosRestockOrder) -> Unit = {}) =
        posWalletViewModel.updatePosRestockOrderStatus(orderId, newStatus, handledBy, onUpdated)
    fun replyToPosRestockOrder(orderId: String, messageText: String, newStatus: RestockOrderStatus? = null, onUpdated: (PosRestockOrder) -> Unit = {}) =
        posWalletViewModel.replyToPosRestockOrder(orderId, messageText, newStatus, onUpdated)
    fun submitPosSupportTicket(partyId: String, partyName: String, category: TicketCategory, message: String, voucherCode: String? = null, onSubmitted: (PosSupportTicket) -> Unit = {}) =
        posWalletViewModel.submitPosSupportTicket(partyId, partyName, category, message, voucherCode, onSubmitted)
    fun updatePosSupportTicketStatus(ticketId: String, newStatus: TicketStatus, adminReply: String? = null, onUpdated: (PosSupportTicket) -> Unit = {}) =
        posWalletViewModel.updatePosSupportTicketStatus(ticketId, newStatus, adminReply, onUpdated)
    fun submitAgentRestockOrderToOwner(items: List<PosRestockOrderItem>, note: String? = null, onSubmitted: (PosRestockOrder) -> Unit = {}) =
        posWalletViewModel.submitAgentRestockOrderToOwner(items, note, onSubmitted)
    fun submitAgentSupportTicketToOwner(category: TicketCategory, message: String, voucherCode: String? = null, onSubmitted: (PosSupportTicket) -> Unit = {}) =
        posWalletViewModel.submitAgentSupportTicketToOwner(category, message, voucherCode, onSubmitted)
    fun syncPosOrdersAndTicketsWithCloud(partyId: String? = null) = posWalletViewModel.syncPosOrdersAndTicketsWithCloud(partyId)
    fun resolveCurrentWalletHolderId(): String = posWalletViewModel.resolveCurrentWalletHolderId()
    fun resolveCurrentWalletHolderRole(): WalletHolderRole = posWalletViewModel.resolveCurrentWalletHolderRole()
    fun resolveCurrentWalletHolderName(): String = posWalletViewModel.resolveCurrentWalletHolderName()
    fun startSmartWalletRealtimeSync() = posWalletViewModel.startSmartWalletRealtimeSync()
    fun inspectVoucherCandidates(rawText: String, profileName: String, packageId: String, unitPrice: Long, onResult: (VoucherInspectionReport) -> Unit, onError: (String) -> Unit) =
        posWalletViewModel.inspectVoucherCandidates(rawText, profileName, packageId, unitPrice, onResult, onError)
    fun saveVouchersBatchToVault(candidates: List<ParsedVoucherCandidate>, profileName: String, packageId: String, unitPrice: Long, onSuccess: (Int) -> Unit, onError: (String) -> Unit) =
        posWalletViewModel.saveVouchersBatchToVault(candidates, profileName, packageId, unitPrice, onSuccess, onError)
    fun distributeVouchersToHolder(toHolderId: String, toHolderName: String, toHolderRole: WalletHolderRole, partyId: String?, packageId: String, profileName: String, unitPrice: Long, quantity: Int, paymentMode: VoucherTransferPaymentMode, treasuryId: String = "TR_MAIN_YER", onSuccess: (VoucherTransferRecord) -> Unit, onError: (String) -> Unit) =
        posWalletViewModel.distributeVouchersToHolder(toHolderId, toHolderName, toHolderRole, partyId, packageId, profileName, unitPrice, quantity, paymentMode, treasuryId, onSuccess, onError)
    fun completeInjectedBatchToDigitalWallet(batch: CardBatch, stockPackageId: String, recipientHolderId: String, recipientHolderName: String, recipientHolderRole: WalletHolderRole, recipientPartyId: String? = null, recipientPhone: String = "", paymentMode: VoucherTransferPaymentMode = VoucherTransferPaymentMode.CREDIT, treasuryId: String = "TR_MAIN_YER", onSuccess: (DigitalWalletGenerationSummary) -> Unit = {}, onError: (String) -> Unit = {}) =
        posWalletViewModel.completeInjectedBatchToDigitalWallet(batch, stockPackageId, recipientHolderId, recipientHolderName, recipientHolderRole, recipientPartyId, recipientPhone, paymentMode, treasuryId, onSuccess, onError)
    fun sellAndDispatchVoucherViaWhatsApp(context: Context, profileName: String, packageId: String = "", customerPhone: String = "", onSold: (WalletVoucher, String) -> Unit = { _, _ -> }, onError: (String) -> Unit = {}) =
        posWalletViewModel.sellAndDispatchVoucherViaWhatsApp(context, profileName, packageId, customerPhone, onSold, onError)
    fun sellSpecificVoucherViaWhatsApp(context: Context, voucherId: String, customerPhone: String = "", onSold: (WalletVoucher, String) -> Unit = { _, _ -> }, onError: (String) -> Unit = {}) =
        posWalletViewModel.sellSpecificVoucherViaWhatsApp(context, voucherId, customerPhone, onSold, onError)
    fun reserveAndDispatchCategoryVoucher(
        context: Context,
        profileName: String,
        packageId: String = "",
        customerPhone: String = "",
        forcePicker: Boolean = false,
        onReservedAndDispatched: (com.example.data.wallet.PendingWalletVoucherDispatch) -> Unit = {},
        onExistingPendingConflict: (com.example.data.wallet.PendingWalletVoucherDispatch) -> Unit = {},
        onError: (String) -> Unit = {}
    ) = posWalletViewModel.reserveAndDispatchCategoryVoucher(
        context, profileName, packageId, customerPhone, forcePicker, onReservedAndDispatched, onExistingPendingConflict, onError
    )
    fun reserveAndDispatchSpecificVoucher(
        context: Context,
        voucherId: String,
        customerPhone: String = "",
        forcePicker: Boolean = false,
        onReservedAndDispatched: (com.example.data.wallet.PendingWalletVoucherDispatch) -> Unit = {},
        onExistingPendingConflict: (com.example.data.wallet.PendingWalletVoucherDispatch) -> Unit = {},
        onError: (String) -> Unit = {}
    ) = posWalletViewModel.reserveAndDispatchSpecificVoucher(
        context, voucherId, customerPhone, forcePicker, onReservedAndDispatched, onExistingPendingConflict, onError
    )
    fun resendPendingVoucherViaWhatsApp(
        context: Context,
        forcePicker: Boolean = true,
        onDispatched: (com.example.data.wallet.PendingWalletVoucherDispatch) -> Unit = {}
    ) = posWalletViewModel.resendPendingVoucherViaWhatsApp(context, forcePicker, onDispatched)
    fun confirmPendingVoucherSale(
        context: Context,
        onSold: (WalletVoucher, String) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) = posWalletViewModel.confirmPendingVoucherSale(context, onSold, onError)
    fun cancelPendingVoucherDispatch() = posWalletViewModel.cancelPendingVoucherDispatch()

    // =========================================================================
    // AUTH, CLOUD SYNC, SUBSCRIPTION, RESELLER & NOTIFICATION DELEGATIONS
    // =========================================================================

    fun refreshCurrentResellerProfile(uidOverride: String? = null) = cloudAuthViewModel.refreshCurrentResellerProfile(uidOverride)
    fun refreshCurrentResellerApplication(uidOverride: String? = null) = cloudAuthViewModel.refreshCurrentResellerApplication(uidOverride)
    fun refreshCurrentResellerPortal() = cloudAuthViewModel.refreshCurrentResellerPortal()
    fun loadAdminResellers() = cloudAuthViewModel.loadAdminResellers()
    fun upsertAppReseller(emailOrUid: String, name: String, phone: String, region: String, commissionPercentText: String, initialQuotas: Map<String, Int>, maxUnsettledBalanceSar: Long = 0L, onResult: (Result<AppResellerProfile>) -> Unit) =
        cloudAuthViewModel.upsertAppReseller(emailOrUid, name, phone, region, commissionPercentText, initialQuotas, maxUnsettledBalanceSar, onResult)
    fun setAppResellerActiveStatus(resellerUid: String, isActive: Boolean, onResult: (Result<AppResellerProfile>) -> Unit) =
        cloudAuthViewModel.setAppResellerActiveStatus(resellerUid, isActive, onResult)
    fun updateAppResellerDetails(resellerUid: String, name: String, phone: String, region: String, commissionPercentText: String, maxUnsettledBalanceSar: Long, onResult: (Result<AppResellerProfile>) -> Unit) =
        cloudAuthViewModel.updateAppResellerDetails(resellerUid, name, phone, region, commissionPercentText, maxUnsettledBalanceSar, onResult)
    fun loadResellerVouchersForAdmin(resellerUid: String) = cloudAuthViewModel.loadResellerVouchersForAdmin(resellerUid)
    fun revokeAdminActivationVoucher(voucherCode: String, resellerUid: String, onResult: (Result<ActivationVoucher>) -> Unit) =
        cloudAuthViewModel.revokeAdminActivationVoucher(voucherCode, resellerUid, onResult)
    fun rechargeAppResellerQuotas(resellerUid: String, quotaDeltas: Map<String, Int>, onResult: (Result<AppResellerProfile>) -> Unit) =
        cloudAuthViewModel.rechargeAppResellerQuotas(resellerUid, quotaDeltas, onResult)
    fun settleAppResellerAccount(resellerUid: String, onResult: (Result<AppResellerProfile>) -> Unit) =
        cloudAuthViewModel.settleAppResellerAccount(resellerUid, onResult)
    fun submitResellerApplication(fullName: String, phone: String, country: String, region: String, businessType: ResellerBusinessType, estimatedNetworksCount: Int, notes: String, onResult: (Result<ResellerApplication>) -> Unit) =
        cloudAuthViewModel.submitResellerApplication(fullName, phone, country, region, businessType, estimatedNetworksCount, notes, onResult)
    fun loadAdminResellerApplications() = cloudAuthViewModel.loadAdminResellerApplications()
    fun approveResellerApplication(application: ResellerApplication, commissionPercentText: String, maxUnsettledBalanceSar: Long, initialQuotas: Map<String, Int>, onResult: (Result<AppResellerProfile>) -> Unit) =
        cloudAuthViewModel.approveResellerApplication(application, commissionPercentText, maxUnsettledBalanceSar, initialQuotas, onResult)
    fun rejectResellerApplication(applicantUid: String, reason: String, onResult: (Result<Unit>) -> Unit) =
        cloudAuthViewModel.rejectResellerApplication(applicantUid, reason, onResult)
    fun clearAiTrainingActionMessage() = cloudAuthViewModel.clearAiTrainingActionMessage()
    fun loadAdminAiTrainingData() = cloudAuthViewModel.loadAdminAiTrainingData()
    fun approveAdminTrainingSubmission(
        submission: AiTrainingSubmission,
        editedQuestion: String,
        editedAnswer: String,
        editedActionType: String?,
        editedCategory: String,
        onResult: (Result<AiKnowledgeRule>) -> Unit
    ) = cloudAuthViewModel.approveAdminTrainingSubmission(submission, editedQuestion, editedAnswer, editedActionType, editedCategory, onResult)
    fun rejectAdminTrainingSubmission(submissionId: String, onResult: (Result<Unit>) -> Unit) =
        cloudAuthViewModel.rejectAdminTrainingSubmission(submissionId, onResult)
    fun upsertAdminKnowledgeRule(rule: AiKnowledgeRule, onResult: (Result<AiKnowledgeRule>) -> Unit) =
        cloudAuthViewModel.upsertAdminKnowledgeRule(rule, onResult)
    fun toggleAdminKnowledgeRule(ruleId: String, isActive: Boolean, onResult: (Result<Unit>) -> Unit) =
        cloudAuthViewModel.toggleAdminKnowledgeRule(ruleId, isActive, onResult)
    fun deleteAdminKnowledgeRule(ruleId: String, onResult: (Result<Unit>) -> Unit) =
        cloudAuthViewModel.deleteAdminKnowledgeRule(ruleId, onResult)
    fun exportAdminTrainingJsonlFile(onReady: (Result<java.io.File>) -> Unit) =
        cloudAuthViewModel.exportAdminTrainingJsonlFile(onReady)
    fun issueResellerVoucher(quotaKey: ResellerQuotaKey, directDeviceId: String?, onResult: (Result<ResellerIssuanceOutcome>) -> Unit) =
        cloudAuthViewModel.issueResellerVoucher(quotaKey, directDeviceId, onResult)
    fun redeemResellerActivationVoucher(rawCode: String, onResult: (Result<SubscriptionStatus>) -> Unit) =
        cloudAuthViewModel.redeemResellerActivationVoucher(rawCode, onResult)
    fun recordActiveUserHeartbeat(uidOverride: String? = null) = cloudAuthViewModel.recordActiveUserHeartbeat(uidOverride)
    fun loadPlatformUserStats() = cloudAuthViewModel.loadPlatformUserStats()
    fun markNotificationRead(notificationId: String) = cloudAuthViewModel.markNotificationRead(notificationId)
    fun markAllNotificationsRead() = cloudAuthViewModel.markAllNotificationsRead()
    fun checkLowStockNotifications() = cloudAuthViewModel.checkLowStockNotifications()
    fun triggerInitialCloudSyncOnLogin(user: UserSession) = cloudAuthViewModel.triggerInitialCloudSyncOnLogin(user)
    fun checkForRemoteBackupIfEmpty() = cloudAuthViewModel.checkForRemoteBackupIfEmpty()
    fun dismissCloudRestorePrompt() = cloudAuthViewModel.dismissCloudRestorePrompt()
    fun restorePendingCloudBackup() = cloudAuthViewModel.restorePendingCloudBackup()
    fun dismissSyncConflictPrompt() = cloudAuthViewModel.dismissSyncConflictPrompt()
    fun confirmOverwriteLocalWithCloudBackup() = cloudAuthViewModel.confirmOverwriteLocalWithCloudBackup()
    fun pushLocalChangesInsteadOfPull() = cloudAuthViewModel.pushLocalChangesInsteadOfPull()
    fun signInWithGoogle(activityOrContext: Context) = cloudAuthViewModel.signInWithGoogle(activityOrContext)
    fun handleLegacyGoogleSignInResult(task: Task<GoogleSignInAccount>) = cloudAuthViewModel.handleLegacyGoogleSignInResult(task)
    fun signInDirectly(email: String, displayName: String = "") = cloudAuthViewModel.signInDirectly(email, displayName)
    val pendingLogoutUnsyncedPrompt get() = cloudAuthViewModel.pendingLogoutUnsyncedPrompt
    fun dismissLogoutUnsyncedPrompt() = cloudAuthViewModel.dismissLogoutUnsyncedPrompt()
    fun retrySyncAndCompleteLogout() = cloudAuthViewModel.retrySyncAndCompleteLogout()
    fun forceLogoutDiscardingUnsyncedDevices() = cloudAuthViewModel.forceLogoutDiscardingUnsyncedDevices()
    fun signOut() = cloudAuthViewModel.signOut()
    fun restoreFromCloud(targetUid: String? = null, targetEmail: String? = null) = cloudAuthViewModel.restoreFromCloud(targetUid, targetEmail)
    fun restoreFromCloudWithPassphrase(passphrase: String, targetUid: String? = null, targetEmail: String? = null, onComplete: ((Boolean, String) -> Unit)? = null) =
        cloudAuthViewModel.restoreFromCloudWithPassphrase(passphrase, targetUid, targetEmail, onComplete)
    fun syncPushToFirebase(passphrase: String = "") = cloudAuthViewModel.syncPushToFirebase(passphrase)
    fun syncPullFromFirebase(passphrase: String = "") = cloudAuthViewModel.syncPullFromFirebase(passphrase)
    fun restorePreAttemptState() = cloudAuthViewModel.restorePreAttemptState()
    suspend fun checkRemoteCloudBackup(): CloudBackupMeta? = cloudAuthViewModel.checkRemoteCloudBackup()
    fun pushNetworkDevices() = cloudAuthViewModel.pushNetworkDevices()
    fun pullNetworkDevices() = cloudAuthViewModel.pullNetworkDevices()
    fun pushExchangeRates() = cloudAuthViewModel.pushExchangeRates()
    fun pullExchangeRates() = cloudAuthViewModel.pullExchangeRates()
    fun pushNetworkIdentity() = cloudAuthViewModel.pushNetworkIdentity()
    fun pullNetworkIdentity() = cloudAuthViewModel.pullNetworkIdentity()
    fun setAutoSync(enabled: Boolean) = cloudAuthViewModel.setAutoSync(enabled)
    fun signInWithGoogleOneTap(context: Context) = cloudAuthViewModel.signInWithGoogleOneTap(context)
    fun signInDirectWithEmail(email: String, displayName: String = "") = cloudAuthViewModel.signInDirectWithEmail(email, displayName)
    fun signOutGoogle() = cloudAuthViewModel.signOutGoogle()
    fun performCloudSync() = cloudAuthViewModel.syncPushToFirebase()
    fun performCloudPull() = cloudAuthViewModel.syncPullFromFirebase()
    fun activateLicenseKey(token: String, onResult: (Result<SubscriptionStatus>) -> Unit = {}) =
        cloudAuthViewModel.activateLicenseKey(token, onResult)
    fun deactivateLicense() = cloudAuthViewModel.deactivateLicense()
    fun syncSubscriptionFromCloud(silentIfFree: Boolean = false, onComplete: (Boolean, String) -> Unit = { _, _ -> }) =
        cloudAuthViewModel.syncSubscriptionFromCloud(silentIfFree, onComplete)
    fun setCloudSubscriptionForUser(
        targetUid: String,
        tier: String = "ENTERPRISE",
        months: Int = 12,
        customerName: String = "",
        isTrial: Boolean = false,
        allowRepeatTrial: Boolean = false,
        onRepeatTrialConfirmationRequired: ((RepeatTrialConfirmationRequiredException) -> Unit)? = null,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) = cloudAuthViewModel.setCloudSubscriptionForUser(
        targetUid = targetUid,
        tier = tier,
        months = months,
        customerName = customerName,
        isTrial = isTrial,
        allowRepeatTrial = allowRepeatTrial,
        onRepeatTrialConfirmationRequired = onRepeatTrialConfirmationRequired,
        onComplete = onComplete
    )
    fun suspendCloudSubscriptionForUser(targetEmailOrUid: String, onComplete: (Boolean, String) -> Unit = { _, _ -> }) =
        cloudAuthViewModel.suspendCloudSubscriptionForUser(targetEmailOrUid, onComplete)
    fun loadAdminActiveSubscribers() = cloudAuthViewModel.loadAdminActiveSubscribers()
    fun inspectCustomerSubscription(emailOrUid: String) = cloudAuthViewModel.inspectCustomerSubscription(emailOrUid)
    fun transferSubscriptionToThisDevice(onComplete: (Boolean, String) -> Unit = { _, _ -> }) =
        cloudAuthViewModel.transferSubscriptionToThisDevice(onComplete)
    fun adminResetDeviceBinding(targetUid: String, onComplete: (Boolean, String) -> Unit = { _, _ -> }) =
        cloudAuthViewModel.adminResetDeviceBinding(targetUid, onComplete)
    fun adminSetMaxDevicesForUser(targetUid: String, maxDevices: Int, onComplete: (Boolean, String) -> Unit = { _, _ -> }) =
        cloudAuthViewModel.adminSetMaxDevicesForUser(targetUid, maxDevices, onComplete)
    fun recordActiveUserHeartbeat(
        uidOverride: String? = null,
        emailOverride: String? = null,
        networkNameOverride: String? = null,
        ownerDisplayNameOverride: String? = null
    ) = cloudAuthViewModel.recordActiveUserHeartbeat(uidOverride, emailOverride, networkNameOverride, ownerDisplayNameOverride)
    fun startProTrial(onComplete: (Boolean, String) -> Unit = { _, _ -> }) = cloudAuthViewModel.startProTrial(onComplete)
    fun activateEmergencyInvoiceExtension(onComplete: (Boolean, String) -> Unit = { _, _ -> }) =
        cloudAuthViewModel.activateEmergencyInvoiceExtension(onComplete)
    fun refreshDynamicSubscriptionSettings() = cloudAuthViewModel.refreshDynamicSubscriptionSettings()
    fun refreshUserSubscriptionRequests() = cloudAuthViewModel.refreshUserSubscriptionRequests()
    fun submitManualTransferRequest(tier: SubscriptionTier, durationMonths: Int, currency: PricingCurrency, expectedAmount: Long, paymentMethod: PaymentMethodConfig, senderReference: String, receiptUri: Uri?, stagedReceiptFilePath: String? = null, onComplete: (Boolean, String) -> Unit) =
        cloudAuthViewModel.submitManualTransferRequest(tier, durationMonths, currency, expectedAmount, paymentMethod, senderReference, receiptUri, stagedReceiptFilePath, onComplete)
    fun saveAdminSubscriptionSettings(config: DynamicSubscriptionConfig, onComplete: (Boolean, String) -> Unit) =
        cloudAuthViewModel.saveAdminSubscriptionSettings(config, onComplete)
    fun loadAdminSubscriptionRequests(statusFilter: String? = null) = cloudAuthViewModel.loadAdminSubscriptionRequests(statusFilter)
    fun approveAdminSubscriptionRequest(request: SubscriptionRequest, approvedTier: SubscriptionTier, durationMonths: Int, onComplete: (Boolean, String) -> Unit) =
        cloudAuthViewModel.approveAdminSubscriptionRequest(request, approvedTier, durationMonths, onComplete)
    fun rejectAdminSubscriptionRequest(requestId: String, reason: String, targetUserId: String = "", onComplete: (Boolean, String) -> Unit) =
        cloudAuthViewModel.rejectAdminSubscriptionRequest(requestId, reason, targetUserId, onComplete)
    fun recoverOrBindEmailIdentity(email: String, displayName: String = "", selectedRole: AppUserRole? = null, onResult: (EmailIdentityResolution) -> Unit = {}, onError: (String) -> Unit = {}) =
        cloudAuthViewModel.recoverOrBindEmailIdentity(email, displayName, selectedRole, onResult, onError)
    fun signInWithGoogleForRoleGateway(context: Context, selectedRole: AppUserRole? = null, onResult: (EmailIdentityResolution) -> Unit = {}, onError: (String) -> Unit = {}) =
        cloudAuthViewModel.signInWithGoogleForRoleGateway(context, selectedRole, onResult, onError)
    fun completeOwnerOnboarding(email: String = "", displayName: String = "", onCompleted: (UserSession) -> Unit = {}) =
        cloudAuthViewModel.completeOwnerOnboarding(email, displayName, onCompleted)
    fun logoutAndReturnToRoleGateway(onLoggedOut: () -> Unit = {}) = cloudAuthViewModel.logoutAndReturnToRoleGateway(onLoggedOut)
    fun previewRoleFromAccessCode(entry: AccessCodeEntry, onActivated: () -> Unit = {}) =
        cloudAuthViewModel.previewRoleFromAccessCode(entry, onActivated)
    fun switchToNetworkOwnerRole(onSwitched: () -> Unit = {}) = cloudAuthViewModel.switchToNetworkOwnerRole(onSwitched)
    fun refreshSigningDiagnostics(): com.example.util.SigningDiagnosticsReport = cloudAuthViewModel.refreshSigningDiagnostics()

    // =========================================================================
    // Encrypted MikroTik RouterOS Cloud Backup (Overwrite Latest)
    // =========================================================================
    private val _routerCloudBackupMeta = MutableStateFlow<com.example.data.sync.RouterCloudBackupMeta?>(null)
    val routerCloudBackupMeta: StateFlow<com.example.data.sync.RouterCloudBackupMeta?> = _routerCloudBackupMeta.asStateFlow()

    private val _isRouterCloudBackupBusy = MutableStateFlow(false)
    val isRouterCloudBackupBusy: StateFlow<Boolean> = _isRouterCloudBackupBusy.asStateFlow()

    private val _routerCloudBackupStatus = MutableStateFlow<String?>(null)
    val routerCloudBackupStatus: StateFlow<String?> = _routerCloudBackupStatus.asStateFlow()

    private val _routerCloudBackupError = MutableStateFlow<String?>(null)
    val routerCloudBackupError: StateFlow<String?> = _routerCloudBackupError.asStateFlow()

    // Full Local/Shareable RouterOS Text (.rsc) Export State (Owner-Only, Offline/LAN/Relay, No Google Sign-In Required)
    private val _fullRouterRscExportState = MutableStateFlow(FullRouterRscExportUiState())
    val fullRouterRscExportState: StateFlow<FullRouterRscExportUiState> = _fullRouterRscExportState.asStateFlow()

    fun clearFullRouterRscExportResult() {
        _fullRouterRscExportState.value = _fullRouterRscExportState.value.copy(result = null)
    }

    fun clearFullRouterRscExportError() {
        _fullRouterRscExportState.value = _fullRouterRscExportState.value.copy(errorMessage = null)
    }

    fun pullFullRouterTextRsc(
        showSensitive: Boolean,
        includeUserManagerAppendix: Boolean = true
    ) {
        if (activeRole.value != AppUserRole.NETWORK_OWNER) {
            _fullRouterRscExportState.value = FullRouterRscExportUiState(
                isPulling = false,
                result = null,
                errorMessage = "هذه الميزة مخصصة لمالك الشبكة فقط."
            )
            return
        }
        if (_fullRouterRscExportState.value.isPulling) return

        val active = routerMonitoringViewModel.routerProfilesRepository.resolveActiveProfile()
        if (active == null || !active.isConnectable) {
            _fullRouterRscExportState.value = FullRouterRscExportUiState(
                isPulling = false,
                result = null,
                errorMessage = "لا يوجد راوتر MikroTik متصل حالياً. اتصل بالراوتر أولاً ثم أعد المحاولة."
            )
            return
        }

        viewModelScope.launch {
            _fullRouterRscExportState.value = FullRouterRscExportUiState(
                isPulling = true,
                result = null,
                errorMessage = null
            )
            try {
                val client = com.example.data.network.remote.MikrotikClientFactory.createForProfile(
                    profile = active,
                    context = getApplication()
                )
                val exportRes = client.exportFullRouterTextRsc(
                    showSensitive = showSensitive,
                    includeUserManagerAppendix = includeUserManagerAppendix
                )
                if (exportRes.isSuccess) {
                    val exportResult = exportRes.getOrThrow()
                    _fullRouterRscExportState.value = FullRouterRscExportUiState(
                        isPulling = false,
                        result = exportResult,
                        errorMessage = null
                    )
                } else {
                    val err = exportRes.exceptionOrNull()?.message
                        ?: "تعذر سحب النسخة النصية الكاملة (.rsc) من الراوتر."
                    _fullRouterRscExportState.value = FullRouterRscExportUiState(
                        isPulling = false,
                        result = null,
                        errorMessage = err
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _fullRouterRscExportState.value = FullRouterRscExportUiState(
                    isPulling = false,
                    result = null,
                    errorMessage = e.message ?: "حدث خطأ غير متوقع أثناء سحب النسخة النصية."
                )
            } finally {
                if (_fullRouterRscExportState.value.isPulling) {
                    _fullRouterRscExportState.value = _fullRouterRscExportState.value.copy(isPulling = false)
                }
            }
        }
    }

    private fun resolveRouterBackupUid(): String {
        val firebaseUid = runCatching {
            if (com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
            } else null
        }.getOrNull()?.trim().orEmpty()
        return firebaseUid.ifBlank { currentUser.value?.uid?.trim().orEmpty() }
    }

    private fun resolveActiveRouterBackupId(): String {
        val active = activeRouterProfile.value
        val raw = active?.id?.takeIf { it.isNotBlank() }
            ?: active?.host?.takeIf { it.isNotBlank() }
            ?: _routerCloudBackupMeta.value?.routerId
            ?: "default_router"
        return syncManager.normalizeRouterBackupId(raw)
    }

    fun refreshRouterCloudBackupMeta() {
        val uid = resolveRouterBackupUid()
        if (uid.isBlank()) {
            _routerCloudBackupMeta.value = null
            return
        }
        val preferredRouterId = activeRouterProfile.value?.let {
            syncManager.normalizeRouterBackupId(it.id.ifBlank { it.host })
        }
        viewModelScope.launch {
            _routerCloudBackupMeta.value = syncManager.fetchLatestRouterBackupMetadata(
                uid = uid,
                preferredRouterId = preferredRouterId
            )
        }
    }

    fun backupActiveRouterToCloud(customPassphrase: String? = null) {
        if (_isRouterCloudBackupBusy.value) return
        val uid = resolveRouterBackupUid()
        if (uid.isBlank()) {
            _routerCloudBackupError.value = "يرجى تسجيل الدخول بحساب Google أولاً لحفظ نسخة الراوتر سحابياً."
            return
        }
        val active = routerMonitoringViewModel.routerProfilesRepository.resolveActiveProfile()
        if (active == null) {
            _routerCloudBackupError.value = "لا يوجد راوتر MikroTik متصل حالياً. اتصل بالراوتر أولاً ثم أعد المحاولة."
            return
        }
        if (active.password.isBlank()) {
            _routerCloudBackupError.value = "يرجى إعادة إدخال كلمة مرور الراوتر في الإعدادات لتحديث مفتاح التشفير"
            return
        }
        val routerId = syncManager.normalizeRouterBackupId(active.id.ifBlank { active.host })
        val userEmail = currentUser.value?.email
        viewModelScope.launch {
            _isRouterCloudBackupBusy.value = true
            _routerCloudBackupError.value = null
            _routerCloudBackupStatus.value = "جارٍ سحب إعدادات الراوتر والكروت..."
            try {
                val client = com.example.data.network.remote.MikrotikClientFactory.createForProfile(
                    profile = active,
                    context = getApplication()
                )
                val exportRes = client.exportRouterConfigurationBackup()
                if (exportRes.isFailure) {
                    val err = exportRes.exceptionOrNull()?.message ?: "تعذر سحب إعدادات الراوتر."
                    _routerCloudBackupStatus.value = null
                    _routerCloudBackupError.value = err
                    return@launch
                }
                val backup = exportRes.getOrThrow()
                _routerCloudBackupStatus.value = "جارٍ تشفير النسخة ورفعها (استبدال النسخة السابقة)..."
                val uploadRes = syncManager.uploadRouterConfigurationBackupOverwriteLatest(
                    uid = uid,
                    routerId = routerId,
                    backup = backup,
                    userEmail = userEmail,
                    customPassphrase = customPassphrase
                )
                if (uploadRes.isSuccess) {
                    val meta = uploadRes.getOrThrow()
                    _routerCloudBackupMeta.value = meta
                    _routerCloudBackupError.value = null
                    val msg = "تم حفظ وتشفير نسخة (${meta.identity}) بنجاح (${meta.sizeKbFormatted} • ${meta.hotspotUsersCount} كرت)."
                    _routerCloudBackupStatus.value = msg
                    _userMessage.emit(msg)
                } else {
                    val err = uploadRes.exceptionOrNull()?.message ?: "تعذر رفع النسخة السحابية المشفرة."
                    _routerCloudBackupStatus.value = null
                    _routerCloudBackupError.value = err
                }
            } finally {
                _isRouterCloudBackupBusy.value = false
            }
        }
    }

    fun exportDecryptedRouterBackupRsc(context: Context, customPassphrase: String? = null) {
        if (_isRouterCloudBackupBusy.value) return
        val uid = resolveRouterBackupUid()
        if (uid.isBlank()) {
            _routerCloudBackupError.value = "يرجى تسجيل الدخول بحساب Google أولاً لاستعادة نسخة الراوتر."
            return
        }
        val routerId = _routerCloudBackupMeta.value?.routerId?.takeIf { it.isNotBlank() }
            ?: resolveActiveRouterBackupId()
        val userEmail = currentUser.value?.email
        viewModelScope.launch {
            _isRouterCloudBackupBusy.value = true
            _routerCloudBackupError.value = null
            _routerCloudBackupStatus.value = "جارٍ تنزيل وفك تشفير ملف (.rsc)..."
            try {
                val downloadRes = syncManager.downloadAndDecryptRouterBackup(
                    uid = uid,
                    routerId = routerId,
                    userEmail = userEmail,
                    customPassphrase = customPassphrase
                )
                if (downloadRes.isFailure) {
                    val err = downloadRes.exceptionOrNull()?.message ?: "تعذر تنزيل أو فك تشفير نسخة الراوتر."
                    _routerCloudBackupStatus.value = null
                    _routerCloudBackupError.value = err
                    return@launch
                }
                val restored = downloadRes.getOrThrow()
                val scriptsDir = java.io.File(context.cacheDir, "scripts").apply { mkdirs() }
                val safeIdentity = syncManager.normalizeRouterBackupId(restored.meta.identity)
                val outFile = java.io.File(scriptsDir, "SamMikrotik_${safeIdentity}_backup.rsc")
                outFile.writeText(restored.rscScript, Charsets.UTF_8)

                val authority = "${context.packageName}.fileprovider"
                val contentUri = androidx.core.content.FileProvider.getUriForFile(context, authority, outFile)
                val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_STREAM, contentUri)
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "نسخة إعدادات راوتر MikroTik (${restored.meta.identity}).rsc")
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = android.content.Intent.createChooser(shareIntent, "تصدير / مشاركة ملف (.rsc)").apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
                val msg = "تم فك تشفير وتصدير ملف (${outFile.name}) بنجاح وجاهز للاستيراد على أي راوتر بديل."
                _routerCloudBackupStatus.value = msg
                _userMessage.emit(msg)
            } catch (e: Exception) {
                val err = e.message ?: "تعذر تصدير ملف (.rsc)"
                _routerCloudBackupStatus.value = null
                _routerCloudBackupError.value = err
            } finally {
                _isRouterCloudBackupBusy.value = false
            }
        }
    }

    /**
     * Saves the brand-new tenant's Network Identity during initial onboarding:
     * updates NetworkRepository, Room OrganizationEntity (`isInitialized = true`),
     * populates blank CardStudio default templates, and pushes identity to Firestore.
     */
    fun saveInitialNetworkIdentity(
        networkName: String,
        ownerName: String,
        supportPhone: String,
        baseCurrency: CurrencyCode = CurrencyCode.YER,
        rateZone: RateZone = RateZone.SANAA,
        onComplete: () -> Unit = {}
    ) {
        val cleanNetName = networkName.trim()
        val cleanOwnerName = ownerName.trim()
        val cleanPhone = supportPhone.trim()
        if (cleanNetName.isBlank()) return

        viewModelScope.launch {
            try {
                val currentCfg = networkRepository.config.value
                val updatedCfg = currentCfg.copy(
                    networkName = cleanNetName,
                    ownerName = cleanOwnerName.ifBlank { currentUser.value?.displayName.orEmpty() },
                    supportPhone = cleanPhone,
                    supportWhatsapp = cleanPhone,
                    baseCurrency = baseCurrency,
                    rateZone = rateZone,
                    updatedAt = System.currentTimeMillis()
                )
                networkRepository.saveConfig(updatedCfg)

                val existingOrg = db.organizationDao().getOrganizationSync()
                val updatedOrg = (existingOrg ?: com.example.data.local.entity.OrganizationEntity(
                    id = "DEFAULT_ORG",
                    name = cleanNetName,
                    functionalCurrency = baseCurrency.name,
                    primaryRateZone = rateZone.name,
                    isInitialized = true
                )).copy(
                    name = cleanNetName,
                    functionalCurrency = baseCurrency.name,
                    primaryRateZone = rateZone.name,
                    isInitialized = true
                )
                if (existingOrg != null) {
                    db.organizationDao().updateOrganization(updatedOrg)
                } else {
                    db.organizationDao().insertOrganization(updatedOrg)
                }

                runCatching {
                    com.example.data.card.CardStudioRepository
                        .getInstance(getApplication())
                        .applyNetworkIdentityToBlankTemplates(cleanNetName, cleanPhone)
                }

                val user = currentUser.value
                val uid = runCatching {
                    if (com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                        com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
                    } else ""
                }.getOrDefault("").ifBlank { user?.uid.orEmpty() }
                if (uid.isNotBlank() && !uid.startsWith("LOCAL_")) {
                    runCatching {
                        syncManager.pushNetworkIdentityAndConfig(uid, user?.email.orEmpty())
                    }
                    cloudAuthViewModel.recordActiveUserHeartbeat(
                        uidOverride = uid,
                        emailOverride = user?.email,
                        networkNameOverride = cleanNetName,
                        ownerDisplayNameOverride = cleanOwnerName.ifBlank { user?.displayName }
                    )
                }

                reportsViewModel.refreshDashboard()
                _userMessage.emit("تم حفظ هوية شبكتك ($cleanNetName) بنجاح")
                onComplete()
            } catch (e: Exception) {
                _userMessage.emit("تعذر حفظ هوية الشبكة: ${e.message}")
            }
        }
    }

    override fun onCleared() {
        routerMonitoringViewModel.release()
        cloudAuthViewModel.release()
        posWalletViewModel.release()
        super.onCleared()
    }
}

@androidx.annotation.Keep
data class FullRouterRscExportUiState(
    val isPulling: Boolean = false,
    val result: com.example.data.network.FullRouterRscExportResult? = null,
    val errorMessage: String? = null
)

