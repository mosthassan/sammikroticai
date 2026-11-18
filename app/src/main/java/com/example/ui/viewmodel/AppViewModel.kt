package com.example.ui.viewmodel

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import com.example.core.ledger.AccountConstants
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.core.model.Money
import com.example.data.auth.AccessCodeEntry
import com.example.data.auth.AgentPermissions
import com.example.data.auth.AppUserRole
import com.example.data.auth.AuthManager
import com.example.data.auth.DocumentVerificationRecord
import com.example.data.auth.DocumentVerificationStatus
import com.example.data.auth.GoogleAuthManager
import com.example.data.auth.LinkedPosNetwork
import com.example.data.auth.PosPortalDocumentDto
import com.example.data.auth.PosPortalPackageDto
import com.example.data.auth.PosPortalSnapshot
import com.example.data.auth.PosPortalStatementLineDto
import com.example.data.auth.PosRestockOrder
import com.example.data.auth.PosRestockOrderItem
import com.example.data.auth.PosSupportTicket
import com.example.data.auth.RestockOrderStatus
import com.example.data.auth.RoleAccessPolicy
import com.example.data.auth.TicketCategory
import com.example.data.auth.TicketStatus
import com.example.data.auth.UserProfile
import com.example.data.auth.UserSession
import com.example.data.sync.FirebaseSyncManager
import com.example.data.sync.FirestoreSyncManager
import com.example.data.sync.SyncLogItem
import com.example.data.sync.SyncMetadata
import com.example.data.sync.SyncState
import com.example.data.sync.SyncStatus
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
import com.example.data.local.entity.PartyEntity
import com.example.data.local.entity.StockMovementEntity
import com.example.data.local.entity.TreasuryAccountEntity
import com.example.data.repository.AccountingRepository
import com.example.data.network.NetworkRepository
import com.example.util.DataJsonHelper
import com.example.core.model.UuidUtils
import com.example.core.model.RateZone
import com.example.core.model.SignificantRateChangeException
import com.example.data.local.entity.OrganizationEntity
import com.example.domain.usecase.ExchangeRateResolver
import android.net.Uri
import java.io.File
import com.example.domain.usecase.AgingReport
import com.example.domain.usecase.BackupRestoreUseCase
import com.example.domain.usecase.BalanceSheetReport
import com.example.domain.usecase.BatchImportUseCase
import com.example.domain.usecase.FinancialStatementsUseCase
import com.example.domain.usecase.ImportBatchReport
import com.example.domain.usecase.IncomeStatementReport
import com.example.domain.usecase.StatementOfAccountReport
import com.example.domain.usecase.StatementOfAccountUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
    val remoteMeta: com.example.data.sync.CloudBackupMeta,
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
    val runningTool: com.example.data.network.SmartEngineerToolType? = null,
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

class AppViewModel(application: Application) : AndroidViewModel(application) {
    val db = AppDatabase.getInstance(application)
    val repository = AccountingRepository(db)
    val writer = repository.ledgerWriter
    val invariants = repository.invariants
    val networkRepository = NetworkRepository(application)
    val notificationRepository = com.example.data.notifications.NotificationRepository(application)
    val appResellerRepository = com.example.data.reseller.AppResellerRepository(application)
    val notifications: StateFlow<List<com.example.data.notifications.AppNotification>> = notificationRepository.notifications
    val unreadNotificationsCount: StateFlow<Int> = notificationRepository.unreadCount
    val themePreferencesRepository = com.example.ui.theme.ThemePreferencesRepository(application)
    private val _themeMode = MutableStateFlow(themePreferencesRepository.getInitialThemeMode())
    val themeMode: StateFlow<com.example.ui.theme.AppThemeMode> = _themeMode.asStateFlow()

    init {
        com.example.ui.theme.SamThemeController.applyMode(_themeMode.value)
        viewModelScope.launch {
            themePreferencesRepository.themeModeFlow.collect { mode ->
                _themeMode.value = mode
                com.example.ui.theme.SamThemeController.applyMode(mode)
            }
        }
    }

    fun setThemeMode(mode: com.example.ui.theme.AppThemeMode) {
        _themeMode.value = mode
        com.example.ui.theme.SamThemeController.applyMode(mode)
        viewModelScope.launch {
            themePreferencesRepository.setThemeMode(mode)
        }
    }

    val routerProfilesRepository = com.example.data.network.RouterProfilesRepository(application)
    val routerProfiles: StateFlow<List<com.example.data.network.RouterConnectionProfile>> = routerProfilesRepository.profiles
    val activeRouterProfile: StateFlow<com.example.data.network.RouterConnectionProfile?> = routerProfilesRepository.activeProfile

    suspend fun fetchHotspotUsers(): Result<List<com.example.data.network.HotspotUser>> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val active = activeRouterProfile.value
                ?: return@withContext Result.failure(Exception("لا يوجد راوتر نشط. اختر راوتراً أولاً."))
            com.example.data.network.MikrotikApiClient(
                host = active.host,
                apiPort = active.apiPort,
                httpPort = active.webPort,
                username = active.username,
                password = active.password
            ).fetchHotspotUsers()
        }

    suspend fun safelyDeleteExpiredHotspotUsers(
        profileName: String,
        expectedIds: Set<String>
    ): Result<Int> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val active = activeRouterProfile.value
            ?: return@withContext Result.failure(Exception("لا يوجد راوتر نشط. لم يتم حذف أي كرت."))
        com.example.data.network.MikrotikApiClient(
            host = active.host,
            apiPort = active.apiPort,
            httpPort = active.webPort,
            username = active.username,
            password = active.password
        ).safelyDeleteExpiredHotspotUsers(profileName, expectedIds)
    }

    fun selectActiveRouter(profileId: String, onConnected: () -> Unit = {}) {
        viewModelScope.launch {
            val active = routerProfilesRepository.setActiveProfile(profileId)
            if (active != null) {
                networkRepository.saveConfig(
                    networkRepository.config.value.copy(
                        mainRouterModel = active.name,
                        adminPort = active.apiPort
                    )
                )
                _userMessage.emit("تم تفعيل الاتصال بالراوتر: ${active.name} (${active.host}:${active.apiPort})")
                refreshRealRouterData()
            }
            onConnected()
        }
    }

    val liveTrafficManager = com.example.data.network.LiveTrafficManager(viewModelScope)
    val liveInterfaces: StateFlow<List<com.example.data.network.NetworkInterfaceTraffic>> = liveTrafficManager.interfaces
    val selectedInterfaceTraffic: StateFlow<com.example.data.network.NetworkInterfaceTraffic> = liveTrafficManager.selectedInterface
    val cardQuotaTelemetry: StateFlow<com.example.data.network.CardAndQuotaTelemetry> = liveTrafficManager.cardQuota
    val isRouterLiveConnected: StateFlow<Boolean> = liveTrafficManager.isLiveConnected
    val routerConnectionStatusText: StateFlow<String> = liveTrafficManager.connectionStatusMessage

    private val trafficLifecycleObserver = object : androidx.lifecycle.DefaultLifecycleObserver {
        override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
            liveTrafficManager.setAppForeground(true)
        }

        override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
            liveTrafficManager.setAppForeground(false)
        }
    }

    init {
        runCatching {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(trafficLifecycleObserver)
        }
    }

    fun selectTrafficInterface(interfaceId: String) {
        liveTrafficManager.selectInterface(interfaceId)
    }

    fun setRouterTrafficMonitoringActive(active: Boolean) {
        liveTrafficManager.setMonitoringActive(active)
    }

    suspend fun verifyAndConnectRouter(profile: com.example.data.network.RouterConnectionProfile): Result<com.example.data.network.MikrotikApiClient.QuickVerifyResult> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        liveTrafficManager.setConnectingState("جاري الاتصال والتحقق من الراوتر ${profile.host}:${profile.apiPort}...")
        val client = com.example.data.network.MikrotikApiClient(
            host = profile.host,
            apiPort = profile.apiPort,
            httpPort = profile.webPort,
            username = profile.username,
            password = profile.password
        )
        // Keep the quick check bounded; bulk hotspot reads run only after authentication.
        val result = try {
            kotlinx.coroutines.withTimeout(15_000L) {
                client.quickVerifyLogin()
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Result.failure(Exception("انتهت مهلة التحقق من الراوتر."))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "تعذر التحقق من الراوتر"))
        }

        if (result.isSuccess) {
            val quickData = result.getOrThrow()
            val updatedProfile = profile.copy(
                name = if (quickData.identityName.isNotBlank() && quickData.identityName != profile.host) quickData.identityName else profile.name,
                status = com.example.data.network.DeviceStatus.ONLINE,
                lastLatencyMs = quickData.latencyMs,
                lastConnectedAt = System.currentTimeMillis(),
                isActive = true
            )
            liveTrafficManager.setAuthenticatedState(
                "تم التحقق من بيانات الدخول إلى ${profile.host}. جاري مزامنة بيانات الراوتر في الخلفية..."
            )
            com.example.data.analytics.AnalyticsTracker.logRouterConnected(
                context = getApplication(),
                routerModel = quickData.boardName
            )
            if (!_userMessage.tryEmit("✅ تم التحقق من بيانات الدخول إلى الراوتر ${profile.host}")) {
                android.util.Log.w("AppViewModel", "Login success message was skipped because the snackbar consumer is busy")
            }

            // Return authentication success without waiting for local persistence or router synchronization.
            viewModelScope.launch(Dispatchers.IO) {
                var persistenceWarning: String? = null
                try {
                    routerProfilesRepository.saveProfile(updatedProfile)
                    routerProfilesRepository.setActiveProfile(updatedProfile.id)
                    networkRepository.saveConfig(
                        networkRepository.config.value.copy(adminPort = updatedProfile.apiPort)
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    persistenceWarning =
                        "تم تسجيل الدخول، لكن تعذر حفظ ملف الراوتر: ${e.message ?: "خطأ غير معروف"}"
                }

                try {
                    val fullData = client.fetchRealRouterState().getOrThrow()
                    networkRepository.updateRealTelemetry(fullData.telemetry)
                    if (fullData.arpDevices.isNotEmpty()) {
                        networkRepository.updateArpDevices(fullData.arpDevices)
                    }
                    liveTrafficManager.updateRealData(
                        realInterfaces = fullData.interfaces,
                        realCardQuota = fullData.cardQuota,
                        isLive = true,
                        desc = fullData.dataSourceDescription
                    )
                    val primaryName = liveTrafficManager.selectedInterface.value.name
                    liveTrafficManager.startRealInterfacePolling(client, primaryName)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val syncWarning = "تم تسجيل الدخول إلى ${profile.host}؛ تعذرت المزامنة الأولية: " +
                        (e.message ?: "خطأ غير معروف")
                    persistenceWarning = listOfNotNull(persistenceWarning, syncWarning).joinToString(" ")
                }

                persistenceWarning?.let { warning ->
                    liveTrafficManager.setLiveSyncWarning(warning)
                    _userMessage.emit(warning)
                }
            }
            Result.success(quickData)
        } else {
            val errorMsg = result.exceptionOrNull()?.message ?: "فشل الاتصال بالراوتر"
            val failedProfile = profile.copy(
                status = com.example.data.network.DeviceStatus.OFFLINE,
                lastLatencyMs = null,
                isActive = false
            )
            routerProfilesRepository.saveProfile(failedProfile)
            liveTrafficManager.setOfflineState("فشل الاتصال بالراوتر (${profile.host}:${profile.apiPort}): $errorMsg")
            Result.failure(Exception(errorMsg))
        }
    }

    fun refreshRealRouterData() {
        viewModelScope.launch(Dispatchers.IO) {
            val active = activeRouterProfile.value
            if (active == null) {
                liveTrafficManager.setOfflineState("لا يوجد ملف راوتر نشط محدد")
                return@launch
            }
            liveTrafficManager.setConnectingState("جاري الاتصال وقراءة البيانات الحقيقية من ${active.host}:${active.apiPort}...")
            val client = com.example.data.network.MikrotikApiClient(
                host = active.host,
                apiPort = active.apiPort,
                httpPort = active.webPort,
                username = active.username,
                password = active.password
            )
            val result = client.fetchRealRouterState()
            if (result.isSuccess) {
                val realData = result.getOrThrow()
                networkRepository.updateRealTelemetry(realData.telemetry)
                if (realData.arpDevices.isNotEmpty()) {
                    networkRepository.updateArpDevices(realData.arpDevices)
                }
                liveTrafficManager.updateRealData(
                    realInterfaces = realData.interfaces,
                    realCardQuota = realData.cardQuota,
                    isLive = true,
                    desc = realData.dataSourceDescription
                )
                val primaryName = liveTrafficManager.selectedInterface.value.name
                liveTrafficManager.startRealInterfacePolling(client, primaryName)
                _userMessage.emit("✅ تم استلام بيانات الراوتر الحقيقية (${realData.interfaces.size} واجهات، ${realData.cardQuota.totalGeneratedCards} كرت، ${realData.cardQuota.onlineUsersNow} متصل)")
            } else {
                val errorMsg = result.exceptionOrNull()?.message ?: "فشل الاتصال"
                liveTrafficManager.setOfflineState("تعذر الاتصال بالراوتر (${active.host}:${active.apiPort}): $errorMsg")
            }
        }
    }

    val statementsUseCase = FinancialStatementsUseCase(db)
    val statementOfAccountUseCase = StatementOfAccountUseCase(db)
    val backupRestoreUseCase = BackupRestoreUseCase(db, deviceDao = networkRepository, networkRepository = networkRepository, context = application)
    val batchImportUseCase = BatchImportUseCase(db, writer)
    val exchangeRateResolver = ExchangeRateResolver(db)
    val partnerEquityUseCase = com.example.domain.usecase.PartnerEquityUseCase(db, writer)
    val periodicRevaluationUseCase = com.example.domain.usecase.PeriodicRevaluationUseCase(db, writer, exchangeRateResolver)

    // Organization & Exchange Rates
    val organization: StateFlow<OrganizationEntity?> = db.organizationDao().getOrganizationFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val allRates: StateFlow<List<CurrencyRateEntity>> = db.currencyRateDao().getAllRatesFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Auth & Firebase Sync
    val authManager = AuthManager(application)
    val syncManager = FirestoreSyncManager(application, db, backupRestoreUseCase, networkRepository = networkRepository, deviceDao = networkRepository)
    val googleAuthManager = GoogleAuthManager(application)
    val firebaseSyncManager = FirebaseSyncManager(application, db)

    val currentUser: StateFlow<UserSession?> = authManager.currentUser
    val activeRole: StateFlow<AppUserRole> = authManager.activeRole

    private val _platformUserStats = MutableStateFlow(com.example.data.analytics.PlatformUserStats())
    val platformUserStats: StateFlow<com.example.data.analytics.PlatformUserStats> = _platformUserStats.asStateFlow()

    private val _currentResellerProfile = MutableStateFlow<com.example.domain.subscription.AppResellerProfile?>(null)
    val currentResellerProfile: StateFlow<com.example.domain.subscription.AppResellerProfile?> = _currentResellerProfile.asStateFlow()

    private val _adminResellersList = MutableStateFlow<List<com.example.domain.subscription.AppResellerProfile>>(emptyList())
    val adminResellersList: StateFlow<List<com.example.domain.subscription.AppResellerProfile>> = _adminResellersList.asStateFlow()

    private val _isLoadingResellers = MutableStateFlow(false)
    val isLoadingResellers: StateFlow<Boolean> = _isLoadingResellers.asStateFlow()

    private val _resellerVouchers = MutableStateFlow<List<com.example.domain.subscription.ActivationVoucher>>(emptyList())
    val resellerVouchers: StateFlow<List<com.example.domain.subscription.ActivationVoucher>> = _resellerVouchers.asStateFlow()

    init {
        viewModelScope.launch {
            currentUser.collect { session ->
                val uid = session?.uid?.trim().orEmpty()
                if (uid.isNotBlank()) {
                    notificationRepository.startRealtimeListener(uid)
                    launch { notificationRepository.syncCurrentFcmToken(uid) }
                    launch { recordActiveUserHeartbeat(uid) }
                    launch { refreshCurrentResellerProfile(uid) }
                } else {
                    notificationRepository.stopRealtimeListener()
                    _currentResellerProfile.value = null
                    _resellerVouchers.value = emptyList()
                }
            }
        }
    }

    fun refreshCurrentResellerProfile(uidOverride: String? = null) {
        val uid = uidOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: currentUser.value?.uid?.trim().orEmpty()
        if (uid.isBlank()) {
            _currentResellerProfile.value = null
            return
        }
        viewModelScope.launch {
            _currentResellerProfile.value = appResellerRepository.fetchResellerProfile(uid)
        }
    }

    fun refreshCurrentResellerPortal() {
        val uid = currentUser.value?.uid?.trim().orEmpty()
        if (uid.isBlank()) return
        viewModelScope.launch {
            val profile = appResellerRepository.fetchResellerProfile(uid)
            _currentResellerProfile.value = profile
            if (profile != null) {
                _resellerVouchers.value = appResellerRepository.fetchResellerVouchers(uid)
            }
        }
    }

    fun loadAdminResellers() {
        if (!com.example.domain.subscription.AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) return
        viewModelScope.launch {
            _isLoadingResellers.value = true
            appResellerRepository.fetchAllResellers().onSuccess { list ->
                _adminResellersList.value = list
            }
            _isLoadingResellers.value = false
        }
    }

    fun upsertAppReseller(
        emailOrUid: String,
        name: String,
        phone: String,
        region: String,
        commissionPercentText: String,
        initialQuotas: Map<String, Int>,
        onResult: (Result<com.example.domain.subscription.AppResellerProfile>) -> Unit
    ) {
        if (!com.example.domain.subscription.AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية إدارة الوكلاء محصورة بالمشرف الأعلى فقط.")))
            return
        }
        viewModelScope.launch {
            val bps = com.example.domain.subscription.ResellerCommissionCalculator.percentToBps(commissionPercentText)
            val res = appResellerRepository.upsertResellerByEmailOrUid(
                emailOrUid = emailOrUid,
                name = name,
                phone = phone,
                region = region,
                commissionPercentBps = bps,
                initialQuotas = initialQuotas,
                isActive = true
            )
            if (res.isSuccess) {
                loadAdminResellers()
            }
            onResult(res)
        }
    }

    fun rechargeAppResellerQuotas(
        resellerUid: String,
        quotaDeltas: Map<String, Int>,
        onResult: (Result<com.example.domain.subscription.AppResellerProfile>) -> Unit
    ) {
        if (!com.example.domain.subscription.AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية شحن الحصص محصورة بالمشرف الأعلى فقط.")))
            return
        }
        viewModelScope.launch {
            val res = appResellerRepository.rechargeResellerQuotas(resellerUid, quotaDeltas)
            if (res.isSuccess) {
                loadAdminResellers()
            }
            onResult(res)
        }
    }

    fun settleAppResellerAccount(
        resellerUid: String,
        onResult: (Result<com.example.domain.subscription.AppResellerProfile>) -> Unit
    ) {
        if (!com.example.domain.subscription.AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية تسوية المستحقات محصورة بالمشرف الأعلى فقط.")))
            return
        }
        viewModelScope.launch {
            val res = appResellerRepository.settleResellerAccount(resellerUid)
            if (res.isSuccess) {
                loadAdminResellers()
            }
            onResult(res)
        }
    }

    fun issueResellerVoucher(
        quotaKey: com.example.domain.subscription.ResellerQuotaKey,
        directDeviceId: String?,
        onResult: (Result<com.example.data.reseller.ResellerIssuanceOutcome>) -> Unit
    ) {
        val uid = currentUser.value?.uid?.trim().orEmpty()
        if (uid.isBlank()) {
            onResult(Result.failure(IllegalStateException("يرجى تسجيل الدخول بحساب الوكيل أولاً.")))
            return
        }
        viewModelScope.launch {
            val salePriceSar = subscriptionSettings.value.priceInSar(quotaKey.tier, quotaKey.cycle)
            val res = appResellerRepository.issueVoucherOrDirectActivate(
                resellerUid = uid,
                quotaKey = quotaKey,
                salePriceSar = salePriceSar,
                directDeviceId = directDeviceId
            )
            res.onSuccess { outcome ->
                _currentResellerProfile.value = outcome.updatedProfile
                _resellerVouchers.value = listOf(outcome.voucher) + _resellerVouchers.value.filterNot { it.voucherCode == outcome.voucher.voucherCode }
            }
            onResult(res)
        }
    }

    fun redeemResellerActivationVoucher(
        rawCode: String,
        onResult: (Result<com.example.domain.subscription.SubscriptionStatus>) -> Unit
    ) {
        val uid = currentUser.value?.uid?.trim().orEmpty()
        if (uid.isBlank()) {
            onResult(Result.failure(IllegalStateException("يرجى تسجيل الدخول بحساب Google أولاً لتفعيل كود الوكيل.")))
            return
        }
        viewModelScope.launch {
            val deviceId = licenseManager.hardwareDeviceId
            val redeemRes = appResellerRepository.redeemActivationVoucher(
                rawCode = rawCode,
                userUid = uid,
                hardwareDeviceId = deviceId
            )
            val finalResult = redeemRes.fold(
                onSuccess = { redeemedVoucher ->
                    val localRes = licenseManager.activateFromResellerVoucher(redeemedVoucher)
                    if (localRes.isSuccess) {
                        recordActiveUserHeartbeat(uid)
                    }
                    localRes
                },
                onFailure = { err -> Result.failure(err) }
            )
            onResult(finalResult)
        }
    }

    fun recordActiveUserHeartbeat(uidOverride: String? = null) {
        val uid = uidOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: currentUser.value?.uid?.trim().orEmpty()
        if (uid.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val planName = runCatching { licenseManager.subscriptionStatus.value.tier.name }.getOrDefault("FREE")
                syncManager.recordUserHeartbeat(
                    uid = uid,
                    currentPlan = planName,
                    appVersion = com.example.BuildConfig.VERSION_NAME,
                    deviceModel = com.example.data.analytics.AnalyticsTracker.resolveDeviceModel()
                )
            }
        }
    }

    fun loadPlatformUserStats() {
        viewModelScope.launch {
            _platformUserStats.value = _platformUserStats.value.copy(isLoading = true, error = null)
            val result = syncManager.fetchPlatformUserStats()
            _platformUserStats.value = result.fold(
                onSuccess = { it },
                onFailure = { err ->
                    _platformUserStats.value.copy(
                        isLoading = false,
                        error = err.message ?: "تعذر تحميل إحصائيات المنصة"
                    )
                }
            )
        }
    }

    fun markNotificationRead(notificationId: String) {
        val uid = currentUser.value?.uid?.trim().orEmpty()
        viewModelScope.launch {
            notificationRepository.markAsRead(uid, notificationId)
        }
    }

    fun markAllNotificationsRead() {
        val uid = currentUser.value?.uid?.trim().orEmpty()
        viewModelScope.launch {
            notificationRepository.markAllAsRead(uid)
        }
    }

    fun checkLowStockNotifications() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val ownerUid = currentUser.value?.uid?.trim().orEmpty()
                    .ifBlank { resolveCurrentNetworkId() }
                val netId = resolveCurrentNetworkId()
                val packages = db.cardPackageDao().getAllPackagesSync()
                val stockPairs = packages.map { pkg ->
                    pkg.name to db.cardPackageDao().getStockBalance(pkg.id)
                }
                notificationRepository.checkLowStockAndNotify(
                    ownerUid = ownerUid,
                    networkId = netId,
                    packagesWithStock = stockPairs,
                    threshold = com.example.data.notifications.NotificationRepository.DEFAULT_LOW_STOCK_THRESHOLD
                )
            }
        }
    }
    val activeAgentPermissions: StateFlow<AgentPermissions> = authManager.activeAgentPermissions
    val isOnboardingComplete: StateFlow<Boolean> = authManager.isOnboardingComplete
    val accessCodes: StateFlow<List<AccessCodeEntry>> = authManager.accessCodes
    val linkedPosNetworks: StateFlow<List<LinkedPosNetwork>> = authManager.linkedPosNetworks
    val documentVerifications: StateFlow<Map<String, DocumentVerificationRecord>> = authManager.documentVerifications
    val posRestockOrders: StateFlow<List<PosRestockOrder>> = authManager.posRestockOrders
    val posSupportTickets: StateFlow<List<PosSupportTicket>> = authManager.posSupportTickets
    val pendingPosInboxCount: StateFlow<Int> = combine(posRestockOrders, posSupportTickets) { orders, tickets ->
        val pendingOrders = orders.count {
            it.status == RestockOrderStatus.PENDING || it.status == RestockOrderStatus.PREPARING
        }
        val activeTickets = tickets.count {
            it.status == TicketStatus.OPEN || it.status == TicketStatus.IN_PROGRESS
        }
        pendingOrders + activeTickets
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val authError: StateFlow<String?> = authManager.authError
    val isAuthLoading: StateFlow<Boolean> = authManager.isLoading

    private val _cloudPortalSnapshot = MutableStateFlow<PosPortalSnapshot?>(null)
    val cloudPortalSnapshot: StateFlow<PosPortalSnapshot?> = _cloudPortalSnapshot.asStateFlow()

    private val _isLinkingPosNetwork = MutableStateFlow(false)
    val isLinkingPosNetwork: StateFlow<Boolean> = _isLinkingPosNetwork.asStateFlow()

    private val _posCloudSyncStatusByCode = MutableStateFlow<Map<String, String>>(emptyMap())
    val posCloudSyncStatusByCode: StateFlow<Map<String, String>> = _posCloudSyncStatusByCode.asStateFlow()

    val currentUserProfile: StateFlow<UserProfile?> = googleAuthManager.userProfile
    val syncStatus: StateFlow<SyncStatus> = firebaseSyncManager.syncStatus
    val lastSyncTimestamp: StateFlow<String?> = firebaseSyncManager.lastSyncTimestamp
    val autoSyncEnabled: StateFlow<Boolean> = firebaseSyncManager.autoSyncEnabled

    val syncState: StateFlow<SyncState> = syncManager.syncState
    val syncMetadata: StateFlow<SyncMetadata?> = syncManager.syncMetadata
    val syncHistory: StateFlow<List<SyncLogItem>> = syncManager.syncHistory

    // Local Full Backup State
    private val localBackupPrefs = application.getSharedPreferences("local_backup_prefs", Context.MODE_PRIVATE)
    private val _lastLocalBackupTime = MutableStateFlow<Long?>(
        localBackupPrefs.getLong("last_local_backup_epoch", -1L).takeIf { it > 0L }
    )
    val lastLocalBackupTime: StateFlow<Long?> = _lastLocalBackupTime.asStateFlow()

    private val _isBackupExporting = MutableStateFlow(false)
    val isBackupExporting: StateFlow<Boolean> = _isBackupExporting.asStateFlow()

    private val _localBackupState = MutableStateFlow<LocalBackupProgressState>(LocalBackupProgressState.Idle)
    val localBackupState: StateFlow<LocalBackupProgressState> = _localBackupState.asStateFlow()

    // Freemium & Subscription Management
    val licenseManager = com.example.util.LicenseManager.getInstance(application)
    val subscriptionStatus = licenseManager.subscriptionStatus
    val totalActiveInvoicesCount: StateFlow<Int> = db.documentDao().countActiveInvoicesFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val monthlyActiveInvoicesCount: StateFlow<Int> = db.documentDao()
        .countActiveInvoicesSinceFlow(currentMonthStartEpochDay())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val showSubscriptionLimitDialog = MutableStateFlow(false)
    val subscriptionLimitReason = MutableStateFlow("INVOICE") // "INVOICE", "DEVICE", "AGENT"

    private val _subscriptionSettings = MutableStateFlow(licenseManager.loadCachedSubscriptionSettings())
    val subscriptionSettings: StateFlow<com.example.domain.subscription.DynamicSubscriptionConfig> =
        _subscriptionSettings.asStateFlow()

    private val _userSubscriptionRequests = MutableStateFlow<List<com.example.domain.subscription.SubscriptionRequest>>(emptyList())
    val userSubscriptionRequests: StateFlow<List<com.example.domain.subscription.SubscriptionRequest>> =
        _userSubscriptionRequests.asStateFlow()

    private val _adminSubscriptionRequests = MutableStateFlow<List<com.example.domain.subscription.SubscriptionRequest>>(emptyList())
    val adminSubscriptionRequests: StateFlow<List<com.example.domain.subscription.SubscriptionRequest>> =
        _adminSubscriptionRequests.asStateFlow()

    private val _isLoadingSubscriptionRequests = MutableStateFlow(false)
    val isLoadingSubscriptionRequests: StateFlow<Boolean> = _isLoadingSubscriptionRequests.asStateFlow()

    // Admin Authority
    val isAdmin: StateFlow<Boolean> = currentUser.map { user ->
        com.example.domain.subscription.AdminAuthPolicy.isAdmin(user?.email)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun dismissSubscriptionLimitDialog() {
        showSubscriptionLimitDialog.value = false
    }

    private fun currentMonthStartEpochDay(): Long {
        return java.time.LocalDate.now().withDayOfMonth(1).toEpochDay()
    }

    // Base Flows
    val allParties: StateFlow<List<PartyEntity>> = repository.allParties
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allPartners: StateFlow<List<PartyEntity>> = db.partyDao().getPartnersFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allPackages: StateFlow<List<CardPackageEntity>> = repository.allPackages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allTreasuries: StateFlow<List<TreasuryAccountEntity>> = repository.allTreasuries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allDocuments: StateFlow<List<DocumentEntity>> = repository.allDocuments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allAllocations: StateFlow<List<AllocationEntity>> = db.allocationDao().getAllActiveAllocationsFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allAssets: StateFlow<List<AssetEntity>> = repository.allAssets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allPeriods: StateFlow<List<FiscalPeriodEntity>> = db.fiscalPeriodDao().getAllPeriodsFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allStockMovements: StateFlow<List<StockMovementEntity>> = db.cardPackageDao().getAllStockMovementsFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val trialBalance: StateFlow<List<AccountBalanceRow>> = repository.trialBalance
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allAccounts: StateFlow<List<AccountEntity>> = repository.allAccounts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Dashboard State
    val selectedPeriodFilter = MutableStateFlow(PeriodFilter.THIS_MONTH)

    private val _dashboardSummary = MutableStateFlow(DashboardSummary())
    val dashboardSummary: StateFlow<DashboardSummary> = _dashboardSummary.asStateFlow()

    // Generated Reports State
    private val _incomeStatement = MutableStateFlow<IncomeStatementReport?>(null)
    val incomeStatement: StateFlow<IncomeStatementReport?> = _incomeStatement.asStateFlow()

    private val _monthlyProfitReport = MutableStateFlow<com.example.domain.report.MonthlyProfitReport?>(null)
    val monthlyProfitReport: StateFlow<com.example.domain.report.MonthlyProfitReport?> = _monthlyProfitReport.asStateFlow()

    private val _partnerStatement = MutableStateFlow<com.example.domain.report.PartnerStatementReport?>(null)
    val partnerStatement: StateFlow<com.example.domain.report.PartnerStatementReport?> = _partnerStatement.asStateFlow()

    private val _changesInEquity = MutableStateFlow<com.example.domain.report.StatementOfChangesInEquityReport?>(null)
    val changesInEquity: StateFlow<com.example.domain.report.StatementOfChangesInEquityReport?> = _changesInEquity.asStateFlow()

    private val _cashFlowStatement = MutableStateFlow<com.example.domain.report.CashFlowStatement?>(null)
    val cashFlowStatement: StateFlow<com.example.domain.report.CashFlowStatement?> = _cashFlowStatement.asStateFlow()

    private val _dailyCashRegister = MutableStateFlow<com.example.domain.report.DailyCashRegisterStatement?>(null)
    val dailyCashRegister: StateFlow<com.example.domain.report.DailyCashRegisterStatement?> = _dailyCashRegister.asStateFlow()

    private val _balanceSheet = MutableStateFlow<BalanceSheetReport?>(null)
    val balanceSheet: StateFlow<BalanceSheetReport?> = _balanceSheet.asStateFlow()

    private val _agingReport = MutableStateFlow<AgingReport?>(null)
    val agingReport: StateFlow<AgingReport?> = _agingReport.asStateFlow()

    private val _currentPartyStatement = MutableStateFlow<StatementOfAccountReport?>(null)
    val currentPartyStatement: StateFlow<StatementOfAccountReport?> = _currentPartyStatement.asStateFlow()

    private val _invariantResult = MutableStateFlow<InvariantCheckResult?>(null)
    val invariantResult: StateFlow<InvariantCheckResult?> = _invariantResult.asStateFlow()

    // UI Feedback Messages
    private val _userMessage = MutableSharedFlow<String>()
    val userMessage: SharedFlow<String> = _userMessage.asSharedFlow()

    // Prompt for restoring remote backup on empty/fresh app
    val pendingCloudRestorePrompt = MutableStateFlow<com.example.data.sync.CloudBackupMeta?>(null)

    // Prompt when newer local documents/entries exist before automatic cloud overwrite
    val pendingSyncOverwriteConflictPrompt = MutableStateFlow<CloudSyncConflictPrompt?>(null)

    init {
        viewModelScope.launch {
            networkRepository.config.collect { conf ->
                com.example.core.model.CurrencyCode.FUNCTIONAL = conf.baseCurrency
            }
        }
        refreshDashboard()
        runInvariantCheck()
        if (activeRouterProfile.value?.isActive == true) {
            refreshRealRouterData()
        }
        licenseManager.currentUserEmail = currentUser.value?.email
        viewModelScope.launch {
            currentUser.collect { u ->
                licenseManager.currentUserEmail = u?.email
            }
        }
        val user = currentUser.value
        if (user != null && user.isSignedIn) {
            when (user.role) {
                AppUserRole.NETWORK_OWNER -> triggerInitialCloudSyncOnLogin(user)
                AppUserRole.POS_MERCHANT -> refreshActivePosNetworkData()
                AppUserRole.DISTRIBUTOR_AGENT -> syncPosOrdersAndTicketsWithCloud()
            }
        } else {
            checkForRemoteBackupIfEmpty()
        }
    }

    fun triggerInitialCloudSyncOnLogin(user: UserSession) {
        viewModelScope.launch {
            try {
                val safeUid = user.uid.ifBlank {
                    runCatching {
                        if (com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
                        } else null
                    }.getOrNull() ?: ""
                }
                if (safeUid.isBlank()) return@launch
                val (docCount, linesCount) = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    db.documentDao().getAllDocumentsSync().size to db.journalDao().getAllLinesSync().size
                }
                val isNewDeviceOrEmpty = docCount == 0 && linesCount == 0

                val remoteMeta = syncManager.checkRemoteBackup(safeUid, user.email)
                if (remoteMeta != null && remoteMeta.totalRecords > 0) {
                    if (isNewDeviceOrEmpty) {
                        _userMessage.emit("تم اكتشاف نسخة سحابية سابقة (${remoteMeta.totalRecords} سجلاً). جاري الاستعادة التلقائية...")
                        val pullRes = syncManager.syncPull(safeUid, user.email)
                        if (pullRes.isSuccess) {
                            _userMessage.emit("تمت استعادة كافة البيانات السحابية تلقائياً بنجاح ومطابقتها محلياً 100%")
                            refreshDashboard()
                            runInvariantCheck()
                        } else {
                            pendingCloudRestorePrompt.value = remoteMeta
                            _userMessage.emit("تنبيه: تعذرت الاستعادة التلقائية: ${pullRes.exceptionOrNull()?.localizedMessage}")
                        }
                    } else {
                        val lastLocalSync = syncManager.syncMetadata.value?.lastSyncedAt ?: 0L
                        if (remoteMeta.timestamp > lastLocalSync && autoSyncEnabled.value) {
                            val localChanges = syncManager.checkLocalChangesSinceLastSync()
                            if (localChanges.hasNewerLocalData) {
                                pendingSyncOverwriteConflictPrompt.value = CloudSyncConflictPrompt(
                                    remoteMeta = remoteMeta,
                                    localReport = localChanges
                                )
                                _userMessage.emit("تنبيه حماية البيانات: توجد ${localChanges.newerDocumentsCount} فواتير/مستندات و ${localChanges.newerJournalEntriesCount} قيود محلية أحدث من آخر مزامنة. تم إيقاف الاستبدال التلقائي لحين تأكيدك.")
                            } else {
                                _userMessage.emit("جاري مزامنة السجلات السحابية المحدثة...")
                                val pullRes = syncManager.syncPull(
                                    uid = safeUid,
                                    userEmail = user.email,
                                    allowOverwriteWithNewerLocalData = false
                                )
                                if (pullRes.isSuccess) {
                                    refreshDashboard()
                                    runInvariantCheck()
                                } else {
                                    val ex = pullRes.exceptionOrNull()
                                    if (ex is com.example.data.sync.LocalDataOverwriteBlockedException) {
                                        pendingSyncOverwriteConflictPrompt.value = CloudSyncConflictPrompt(
                                            remoteMeta = remoteMeta,
                                            localReport = ex.report
                                        )
                                        _userMessage.emit(ex.message ?: "تم إيقاف السحب التلقائي لحماية البيانات المحلية")
                                    }
                                }
                            }
                        }
                    }
                } else if (!isNewDeviceOrEmpty && docCount > 0 && autoSyncEnabled.value) {
                    syncManager.syncPush(safeUid, user.email)
                }
            } catch (e: Exception) {
                android.util.Log.w("AppViewModel", "triggerInitialCloudSyncOnLogin failed: ${e.message}")
            }
        }
    }

    fun checkForRemoteBackupIfEmpty() {
        val user = currentUser.value
        if (user != null && user.isSignedIn) {
            triggerInitialCloudSyncOnLogin(user)
        }
    }

    fun dismissCloudRestorePrompt() {
        pendingCloudRestorePrompt.value = null
    }

    fun restorePendingCloudBackup() {
        val prompt = pendingCloudRestorePrompt.value ?: return
        pendingCloudRestorePrompt.value = null
        restoreFromCloud(prompt.uid, prompt.userEmail)
    }

    fun dismissSyncConflictPrompt() {
        pendingSyncOverwriteConflictPrompt.value = null
    }

    fun confirmOverwriteLocalWithCloudBackup() {
        val prompt = pendingSyncOverwriteConflictPrompt.value ?: return
        pendingSyncOverwriteConflictPrompt.value = null
        viewModelScope.launch {
            try {
                val res = syncManager.syncPull(
                    uid = prompt.remoteMeta.uid,
                    userEmail = prompt.remoteMeta.userEmail,
                    allowOverwriteWithNewerLocalData = true
                )
                if (res.isSuccess) {
                    _userMessage.emit(res.getOrNull() ?: "تمت استعادة النسخة السحابية وتحديث البيانات المحلية بنجاح")
                    refreshDashboard()
                    runInvariantCheck()
                } else {
                    _userMessage.emit(res.exceptionOrNull()?.localizedMessage ?: "تعذر استعادة النسخة السحابية")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                _userMessage.emit("خطأ أثناء الاستعادة من السحابة: ${t.localizedMessage ?: t.message}")
            }
        }
    }

    fun pushLocalChangesInsteadOfPull() {
        pendingSyncOverwriteConflictPrompt.value = null
        syncPushToFirebase()
    }

    fun refreshDashboard() {
        viewModelScope.launch {
            try {
                val todayEpoch = com.example.core.time.AppClock.todayEpochDay()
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

                // Treasury balances (native currency units for each vault/safe)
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

                // Invariant check
                val invRes = repository.runInvariantCheck()
                _invariantResult.value = invRes

                _dashboardSummary.value = DashboardSummary(
                    totalSalesPeriodMinor = income.netRevenueMinor,
                    totalReceiptsPeriodMinor = 0L, // Derived
                    totalExpensesPeriodMinor = income.directIspCostMinor + income.totalOperatingExpensesMinor,
                    netCashFlowMinor = income.netProfitMinor,
                    totalReceivablesMinor = receivables,
                    totalPayablesMinor = payables,
                    treasuryBalancesByCurrency = trMap,
                    openInvoiceCount = 0,
                    isBalanced = invRes.isValid
                )
            } catch (e: Exception) {
                android.util.Log.e("AppViewModel", "refreshDashboard failed: ${e.message}", e)
            }
        }
    }

    fun setPeriodFilter(filter: PeriodFilter) {
        selectedPeriodFilter.value = filter
        refreshDashboard()
    }

    fun runInvariantCheck() {
        viewModelScope.launch {
            try {
                val result = repository.runInvariantCheck()
                _invariantResult.value = result
            } catch (e: Exception) {
                android.util.Log.e("AppViewModel", "runInvariantCheck failed: ${e.message}", e)
            }
        }
    }

    // --- Action Methods ---

    private fun getLocalNow(): java.time.LocalDate {
        return com.example.core.time.AppClock.todayLocalDate()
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
        viewModelScope.launch {
            try {
                val monthlyInvoices = db.documentDao().countActiveInvoicesSince(currentMonthStartEpochDay())
                if (!licenseManager.canCreateInvoice(monthlyInvoices)) {
                    subscriptionLimitReason.value = "INVOICE"
                    _userMessage.emit(com.example.domain.subscription.SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR)
                    showSubscriptionLimitDialog.value = true
                    return@launch
                }
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()
                writer.postQuickSale(
                    partyId = partyId,
                    packageId = packageId,
                    description = description,
                    quantity = quantity,
                    unitPriceMinor = unitPriceMinor,
                    cashPaidMinor = cashPaidMinor,
                    treasuryId = treasuryId,
                    fiscalYear = fiscalYear,
                    dateEpochDay = today,
                    idempotencyKey = opKey
                )
                _userMessage.emit("تم تسجيل البيع السريع وترحيله بنجاح")
                refreshDashboard()
                publishPosPortalSnapshotForParty(partyId)
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("خطأ في البيع السريع: ${e.message}")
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
        viewModelScope.launch {
            try {
                val monthlyInvoices = db.documentDao().countActiveInvoicesSince(currentMonthStartEpochDay())
                if (!licenseManager.canCreateInvoice(monthlyInvoices)) {
                    subscriptionLimitReason.value = "INVOICE"
                    _userMessage.emit(com.example.domain.subscription.SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR)
                    showSubscriptionLimitDialog.value = true
                    return@launch
                }
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()
                writer.postSalesInvoice(
                    partyId = partyId,
                    fiscalYear = fiscalYear,
                    dateEpochDay = today,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    cardItems = cardItems,
                    serviceItems = serviceItems,
                    notes = notes,
                    idempotencyKey = opKey
                )
                _userMessage.emit("تم ترحيل فاتورة المبيعات بنجاح")
                refreshDashboard()
                checkLowStockNotifications()
                publishPosPortalSnapshotForParty(partyId)
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل إصدار الفاتورة: ${e.message}")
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
        viewModelScope.launch {
            try {
                val monthlyInvoices = db.documentDao().countActiveInvoicesSince(currentMonthStartEpochDay())
                if (!licenseManager.canCreateInvoice(monthlyInvoices)) {
                    subscriptionLimitReason.value = "INVOICE"
                    _userMessage.emit(com.example.domain.subscription.SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR)
                    showSubscriptionLimitDialog.value = true
                    return@launch
                }
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()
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
                _userMessage.emit("تم إصدار الفاتورة وخصم المخزن بنجاح")
                refreshDashboard()
                checkLowStockNotifications()
                publishPosPortalSnapshotForParty(partyId)
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل إصدار الفاتورة: ${e.message}")
            }
        }
    }

    fun getCustomerReceivableBalances(onResult: (Map<String, Long>) -> Unit) {
        viewModelScope.launch {
            try {
                val rows = db.journalDao().getPartyBalancesForControlAccount(AccountConstants.ACCOUNTS_RECEIVABLE)
                val map = rows.associate { it.partyId to (it.totalDebitMinor - it.totalCreditMinor) }
                onResult(map)
            } catch (e: Exception) {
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
        rateSource: com.example.core.model.RateSource = com.example.core.model.RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null,
        onError: (String) -> Unit = {},
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_rcpt_${UuidUtils.newTimeOrderedId()}"
        viewModelScope.launch {
            try {
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()
                writer.postCustomerReceipt(
                    partyId = partyId,
                    treasuryId = treasuryId,
                    fiscalYear = fiscalYear,
                    dateEpochDay = today,
                    amountOrigMinor = amountOrigMinor,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    allocations = allocations,
                    notes = notes,
                    rateZone = rateZone,
                    rateSource = rateSource,
                    idempotencyKey = opKey
                )
                _userMessage.emit("تم ترحيل سند القبض وتخصيصه بنجاح")
                refreshDashboard()
                publishPosPortalSnapshotForParty(partyId)
                onSuccess()
            } catch (e: Exception) {
                val msg = e.message ?: "فشل تسجيل سند القبض"
                _userMessage.emit("فشل تسجيل سند القبض: $msg")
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
        rateSource: com.example.core.model.RateSource = com.example.core.model.RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null,
        onError: (String) -> Unit = {},
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_pmt_${UuidUtils.newTimeOrderedId()}"
        viewModelScope.launch {
            try {
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()
                writer.postPaymentVoucher(
                    recipientPartyId = recipientPartyId,
                    treasuryId = treasuryId,
                    fiscalYear = fiscalYear,
                    dateEpochDay = today,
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
                _userMessage.emit("تم ترحيل سند الصرف بنجاح")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                val msg = e.message ?: "فشل تسجيل سند الصرف"
                _userMessage.emit("فشل تسجيل سند الصرف: $msg")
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
        rateSource: com.example.core.model.RateSource = com.example.core.model.RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null,
        onError: (String) -> Unit = {},
        onSuccess: () -> Unit
    ) {
        val opKey = idempotencyKey ?: "vm_fx_${UuidUtils.newTimeOrderedId()}"
        viewModelScope.launch {
            try {
                val sourceTreasury = db.treasuryDao().getTreasuryById(sourceTreasuryId) ?: error("Source not found")
                val destTreasury = db.treasuryDao().getTreasuryById(destTreasuryId) ?: error("Dest not found")

                if (sourceTreasury.currency == destTreasury.currency) {
                    val rate = ExchangeRate.parity(CurrencyCode.fromString(sourceTreasury.currency))
                    repository.ledgerWriter.postTreasuryTransfer(
                        sourceTreasuryId = sourceTreasuryId,
                        sourceAmountOrigMinor = sourceAmountOrigMinor,
                        sourceCurrency = CurrencyCode.fromString(sourceTreasury.currency),
                        sourceRate = rate,
                        destTreasuryId = destTreasuryId,
                        destAmountOrigMinor = destAmountOrigMinor,
                        destCurrency = CurrencyCode.fromString(destTreasury.currency),
                        destRate = rate,
                        fiscalYear = com.example.core.time.FiscalCalendar.DEFAULT.fiscalYearOf(com.example.core.time.AppClock.todayEpochDay()),
                        dateEpochDay = com.example.core.time.AppClock.todayEpochDay(),
                        notes = notes,
                        rateZone = rateZone,
                        rateSource = rateSource,
                        idempotencyKey = opKey
                    )
                } else {
                    repository.ledgerWriter.postCurrencyExchange(
                        sourceTreasuryId = sourceTreasuryId,
                        sourceAmountOrigMinor = sourceAmountOrigMinor,
                        destTreasuryId = destTreasuryId,
                        destAmountOrigMinor = destAmountOrigMinor,
                        fiscalYear = com.example.core.time.FiscalCalendar.DEFAULT.fiscalYearOf(com.example.core.time.AppClock.todayEpochDay()),
                        dateEpochDay = com.example.core.time.AppClock.todayEpochDay(),
                        notes = notes,
                        rateZone = rateZone,
                        rateSource = rateSource,
                        idempotencyKey = opKey
                    )
                }
                _userMessage.emit("تم ترحيل العملية بنجاح")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                val msg = e.message ?: "فشل مصارفة / تحويل العملة"
                _userMessage.emit("فشل العملية: $msg")
                onError(msg)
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
        viewModelScope.launch {
            try {
                val now = com.example.core.time.AppClock.todayLocalDate()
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
                _userMessage.emit("تم تسجيل سند مساهمة رأس المال بنجاح")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل تسجيل سند المساهمة: ${e.message}")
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
        viewModelScope.launch {
            try {
                val now = com.example.core.time.AppClock.todayLocalDate()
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
                _userMessage.emit("تم ترحيل المساهمة العينية وقيد الأصل الثابت بنجاح")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل تسجيل المساهمة العينية: ${e.message}")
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
        viewModelScope.launch {
            try {
                val now = com.example.core.time.AppClock.todayLocalDate()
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
                _userMessage.emit("تم ترحيل سند المساهمة العينية متعددة الأصول وقيد الأصول الثابتة بنجاح")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل تسجيل المساهمة العينية: ${e.message}")
            }
        }
    }

    fun getPartnerCapitalBalanceFlow(partnerId: String): Flow<Long> {
        return db.journalDao().getPartnerCapitalBalanceFlow(partnerId)
    }

    fun getPartnerCurrentBalanceFlow(partnerId: String): Flow<Long> {
        return db.journalDao().getPartnerCurrentBalanceFlow(partnerId)
    }

    fun getTotalCapitalBalanceFlow(): Flow<Long> {
        return db.journalDao().getTotalCapitalBalanceFlow()
    }

    fun setEquityShareMode(mode: com.example.core.model.EquityShareMode) {
        viewModelScope.launch {
            try {
                partnerEquityUseCase.setEquityShareMode(mode)
                _userMessage.emit("تم تحديث نمط احتساب حصص الملكية إلى: ${mode.title}")
            } catch (e: Exception) {
                _userMessage.emit("فشل تحديث نمط احتساب الحصص: ${e.message}")
            }
        }
    }

    fun executeProfitDistribution(
        fiscalYear: Int,
        totalProfitMinor: Long,
        notes: String = "",
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            try {
                val today = getLocalNow().toEpochDay()
                val doc = partnerEquityUseCase.executeProfitDistribution(
                    fiscalYear = fiscalYear,
                    dateEpochDay = today,
                    totalProfitMinor = totalProfitMinor,
                    notes = notes
                )
                _userMessage.emit("تم توزيع الأرباح بنجاح بسند رقم #${doc.docNumber} بدون أي فواقد رياضية")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("تعذر توزيع الأرباح: ${e.message}")
            }
        }
    }

    fun getDocumentsByPartyFlow(partyId: String): Flow<List<DocumentEntity>> {
        return db.documentDao().getDocumentsByPartyFlow(partyId)
    }

    fun runPeriodicRevaluation(
        fiscalYear: Int = getLocalNow().year,
        dateEpochDay: Long = getLocalNow().toEpochDay(),
        rateZone: RateZone = RateZone.SANAA,
        notes: String? = null
    ) {
        viewModelScope.launch {
            try {
                val docs = periodicRevaluationUseCase.executePeriodicRevaluationRun(
                    fiscalYear = fiscalYear,
                    dateEpochDay = dateEpochDay,
                    rateZone = rateZone,
                    notes = notes
                )
                _userMessage.emit("تم تنفيذ إعادة التقييم الدوري بنجاح (${docs.size} قيد تم ترحيله)")
                refreshDashboard()
            } catch (e: Exception) {
                _userMessage.emit("فشل إعادة التقييم الدوري: ${e.message}")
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
        viewModelScope.launch {
            try {
                val monthlyInvoices = db.documentDao().countActiveInvoicesSince(currentMonthStartEpochDay())
                if (!licenseManager.canCreateInvoice(monthlyInvoices)) {
                    subscriptionLimitReason.value = "INVOICE"
                    _userMessage.emit(com.example.domain.subscription.SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR)
                    showSubscriptionLimitDialog.value = true
                    return@launch
                }
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()
                writer.postPurchaseInvoice(
                    vendorPartyId = vendorPartyId,
                    fiscalYear = fiscalYear,
                    dateEpochDay = today,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    items = items,
                    notes = notes,
                    rateZone = rateZone,
                    idempotencyKey = opKey
                )
                _userMessage.emit("تم ترحيل فاتورة المشتريات وتسجيل الأصول إن وُجدت")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل تسجيل فاتورة المشتريات: ${e.message}")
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
        viewModelScope.launch {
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
                _userMessage.emit("تم إضافة وتحديث سعر الصرف بنجاح")
                onSuccess()
            } catch (e: Throwable) {
                onError(e)
                if (e !is SignificantRateChangeException) {
                    _userMessage.emit("خطأ في تحديث سعر الصرف: ${e.message}")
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
        viewModelScope.launch {
            try {
                val monthlyInvoices = db.documentDao().countActiveInvoicesSince(currentMonthStartEpochDay())
                if (!licenseManager.canCreateInvoice(monthlyInvoices)) {
                    subscriptionLimitReason.value = "INVOICE"
                    _userMessage.emit(com.example.domain.subscription.SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR)
                    showSubscriptionLimitDialog.value = true
                    return@launch
                }
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()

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

                val doc = writer.postPurchaseInvoice(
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
                        invoiceAllocations = listOf(InvoiceAllocationSpec(invoiceDocId = doc.id, allocatedOrigMinor = totalOrig)),
                        notes = "سداد نقدي فوري لفاتورة المشتريات #${doc.docNumber}",
                        idempotencyKey = "${opKey}_pmt"
                    )
                    _userMessage.emit("تم ترحيل فاتورة المشتريات #${doc.docNumber} وسدادها نقداً بنجاح")
                } else {
                    _userMessage.emit("تم ترحيل فاتورة المشتريات الآجلة #${doc.docNumber} في حساب المورد '${vendor.name}' بنجاح")
                }

                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل تسجيل فاتورة المشتريات: ${e.message}")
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
        viewModelScope.launch {
            try {
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()
                writer.postCreditNote(
                    partyId = partyId,
                    fiscalYear = fiscalYear,
                    dateEpochDay = today,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    amountOrigMinor = amountOrigMinor,
                    returnPackageId = returnPackageId,
                    returnQty = returnQty,
                    notes = notes,
                    idempotencyKey = opKey
                )
                _userMessage.emit("تم ترحيل الإشعار الدائن وإعادة الكميات إن وُجدت")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل ترحيل الإشعار الدائن: ${e.message}")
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
        viewModelScope.launch {
            try {
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()
                writer.postTreasuryTransfer(
                    sourceTreasuryId = sourceTreasuryId,
                    sourceAmountOrigMinor = sourceAmountOrigMinor,
                    sourceCurrency = sourceCurrency,
                    sourceRate = sourceRate,
                    destTreasuryId = destTreasuryId,
                    destAmountOrigMinor = destAmountOrigMinor,
                    destCurrency = destCurrency,
                    destRate = destRate,
                    fiscalYear = fiscalYear,
                    dateEpochDay = today,
                    notes = notes,
                    idempotencyKey = opKey
                )
                _userMessage.emit("تم التحويل بين الخزائن وتسجيل فروق الصرف بنجاح")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل التحويل: ${e.message}")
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
        viewModelScope.launch {
            try {
                val now = getLocalNow()
                val fiscalYear = now.year
                val today = now.toEpochDay()
                writer.postCurrencyExchange(
                    sourceTreasuryId = sourceTreasuryId,
                    sourceAmountOrigMinor = sourceAmountOrigMinor,
                    destTreasuryId = destTreasuryId,
                    destAmountOrigMinor = destAmountOrigMinor,
                    fiscalYear = fiscalYear,
                    dateEpochDay = today,
                    notes = notes,
                    idempotencyKey = opKey
                )
                _userMessage.emit("تمت مصارفة العملات بنجاح")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشلت المصارفة: ${e.message}")
            }
        }
    }

    fun runDepreciation(assetId: String, year: Int, month: Int) {
        viewModelScope.launch {
            try {
                val today = getLocalNow().toEpochDay()
                val success = writer.runMonthlyDepreciation(assetId, year, month, today)
                if (success) {
                    _userMessage.emit("تم ترحيل قيد الإهلاك الشهري للأصل بنجاح")
                } else {
                    _userMessage.emit("تنبيه: تم إهلاك هذا الأصل مسبقاً لهذه الفترة أو تم استبعاده بالكامل")
                }
                refreshDashboard()
            } catch (e: Exception) {
                _userMessage.emit("فشل الإهلاك: ${e.message}")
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
        viewModelScope.launch {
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
                _userMessage.emit("تم استبعاد الأصل وترحيل قيود التخريد والأرباح/الخسائر الرأسمالية بنجاح")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل استبعاد الأصل: ${e.message}")
            }
        }
    }

    fun voidDocument(docId: String, reason: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                val today = getLocalNow().toEpochDay()
                val success = writer.voidDocument(docId, today, reason)
                if (success) {
                    _userMessage.emit("تم إلغاء المستند وإدراج قيد عكسي تعويضي بنجاح")
                    refreshDashboard()
                    onSuccess()
                } else {
                    _userMessage.emit("المستند ملغي مسبقاً")
                }
            } catch (e: Exception) {
                _userMessage.emit("فشل الإلغاء: ${e.message}")
            }
        }
    }

    fun getDocumentItems(docId: String, onResult: (List<DocumentItemEntity>) -> Unit) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val items = db.documentDao().getItemsForDocument(docId)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onResult(items)
                }
            } catch (e: Exception) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onResult(emptyList())
                }
            }
        }
    }

    fun receiveCardStock(packageId: String, quantity: Int, notes: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                val today = getLocalNow().toEpochDay()
                writer.receiveCardStock(packageId, quantity, today, notes)
                _userMessage.emit("تم تسجيل استلام دفعة الكروت وزيادة الرصيد")
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل استلام الكروت: ${e.message}")
            }
        }
    }

    fun adjustCardStock(packageId: String, adjustmentQty: Int, reason: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                val today = getLocalNow().toEpochDay()
                writer.adjustCardStock(packageId, adjustmentQty, today, reason)
                _userMessage.emit("تم تسجيل تسوية رصيد الكروت")
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل تسوية الرصيد: ${e.message}")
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
        viewModelScope.launch {
            try {
                val today = com.example.core.time.AppClock.todayEpochDay()
                val fy = com.example.core.time.FiscalCalendar.fiscalYearOf(today)
                val doc = writer.reconcileTreasuryCash(treasuryId, actualCountMinor, fy, today, notes, idempotencyKey = opKey)
                if (doc != null) {
                    _userMessage.emit("تم تسجيل قيد تسوية فارق جرد الصندوق بنجاح")
                } else {
                    _userMessage.emit("الرصيد الفعلي مطابق تماماً للرصيد الدفتري، لا يلزم قيد")
                }
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل تسوية جرد الخزينة: ${e.message}")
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
        viewModelScope.launch {
            try {
                val org = db.organizationDao().getOrganizationSync()
                val calendar = com.example.core.time.FiscalCalendar(org?.fiscalYearStartMonth ?: 1)
                val closingDate = calendar.yearEnd(fiscalYear)
                writer.executeYearEndClosing(fiscalYear, closingDate, memo, idempotencyKey = opKey)
                _userMessage.emit("تم الإقفال السنوي وترحيل الأرباح والخسائر لحساب الأرباح المرحّلة 3301")
                refreshDashboard()
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل الإقفال السنوي: ${e.message}")
            }
        }
    }

    fun setPeriodClosed(year: Int, month: Int, isClosed: Boolean) {
        viewModelScope.launch {
            try {
                db.fiscalPeriodDao().setPeriodClosed(year, month, isClosed, if (isClosed) System.currentTimeMillis() else null)
                _userMessage.emit("تم ${if (isClosed) "قفل" else "فتح"} الفترة المالية بنجاح")
            } catch (e: Exception) {
                _userMessage.emit("فشل تعديل حالة الفترة: ${e.message}")
            }
        }
    }

    fun loadStatementOfAccount(partyId: String, controlAccountCode: String, startEpoch: Long?, endEpoch: Long?) {
        if (partyId.isBlank()) {
            _currentPartyStatement.value = null
            _cloudPortalSnapshot.value = null
            return
        }
        viewModelScope.launch {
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
                    val remoteSnapshot = syncManager.fetchPartyPortalSnapshot(netId, partyId)
                    if (remoteSnapshot != null) {
                        _cloudPortalSnapshot.value = remoteSnapshot
                        if (localReport == null || (localReport.items.isEmpty() && remoteSnapshot.statementLines.isNotEmpty())) {
                            _currentPartyStatement.value = remoteSnapshot.toStatementOfAccountReport()
                        }
                    } else if (localReport == null) {
                        _cloudPortalSnapshot.value = null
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
                    _userMessage.emit("فشل توليد كشف الحساب: ${e.message}")
                }
            }
        }
    }

    fun loadIncomeStatement(startEpoch: Long?, endEpoch: Long?) {
        viewModelScope.launch {
            try {
                val rep = statementsUseCase.generateIncomeStatement(startEpoch, endEpoch)
                _incomeStatement.value = rep
            } catch (e: Exception) {
                _userMessage.emit("تعذر تحميل قائمة الدخل: ${e.message}")
            }
        }
    }

    fun loadMonthlyProfitReport(fiscalYear: Int) {
        viewModelScope.launch {
            try {
                val rep = com.example.domain.report.generateMonthlyProfitReport(db, fiscalYear)
                _monthlyProfitReport.value = rep
            } catch (e: Exception) {
                _userMessage.emit("تعذر تحميل تقرير الأرباح الشهرية: ${e.message}")
            }
        }
    }

    fun loadPartnerStatement(partnerPartyId: String, fromEpochDay: Long, toEpochDay: Long) {
        viewModelScope.launch {
            try {
                val rep = com.example.domain.report.generatePartnerStatementReport(db, partnerPartyId, fromEpochDay, toEpochDay)
                _partnerStatement.value = rep
            } catch (e: Exception) {
                _userMessage.emit("تعذر تحميل كشف حساب الشريك: ${e.message}")
            }
        }
    }

    fun loadChangesInEquity(fromEpochDay: Long, toEpochDay: Long) {
        viewModelScope.launch {
            try {
                val rep = com.example.domain.report.generateStatementOfChangesInEquityReport(db, fromEpochDay, toEpochDay)
                _changesInEquity.value = rep
            } catch (e: Exception) {
                _userMessage.emit("تعذر تحميل قائمة التغير في حقوق الملكية: ${e.message}")
            }
        }
    }

    fun loadCashFlowStatement(fromEpochDay: Long, toEpochDay: Long) {
        viewModelScope.launch {
            try {
                val rep = com.example.domain.report.generateCashFlowStatement(db, fromEpochDay, toEpochDay)
                _cashFlowStatement.value = rep
            } catch (e: Exception) {
                _userMessage.emit("تعذر تحميل قائمة التدفقات النقدية: ${e.message}")
            }
        }
    }

    fun loadDailyCashRegister(treasuryId: String, fromEpochDay: Long, toEpochDay: Long) {
        viewModelScope.launch {
            try {
                val rep = com.example.domain.report.generateDailyCashRegister(db, treasuryId, fromEpochDay, toEpochDay)
                _dailyCashRegister.value = rep
            } catch (e: Exception) {
                _userMessage.emit("تعذر تحميل سجل الصندوق اليومي: ${e.message}")
            }
        }
    }

    fun loadBalanceSheet(asOfDateEpoch: Long) {
        viewModelScope.launch {
            try {
                val rep = statementsUseCase.generateBalanceSheet(asOfDateEpoch)
                _balanceSheet.value = rep
            } catch (e: Exception) {
                _userMessage.emit("تعذر تحميل الميزانية العمومية: ${e.message}")
            }
        }
    }

    fun loadAgingReport(asOfDateEpoch: Long) {
        viewModelScope.launch {
            try {
                val rep = statementsUseCase.generateAgingReport(asOfDateEpoch)
                _agingReport.value = rep
            } catch (e: Exception) {
                _userMessage.emit("تعذر تحميل تقرير أعمار الديون: ${e.message}")
            }
        }
    }

    fun insertParty(party: PartyEntity, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                repository.insertParty(party)
                _userMessage.emit("تمت إضافة الطرف بنجاح")
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل إضافة الطرف: ${e.message}")
            }
        }
    }

    fun updateParty(party: PartyEntity, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                repository.updateParty(party)
                _userMessage.emit("تم تحديث بيانات الطرف بنجاح")
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل تحديث بيانات الطرف: ${e.message}")
            }
        }
    }

    fun setPartyActive(partyId: String, isActive: Boolean) {
        viewModelScope.launch {
            try {
                db.partyDao().setPartyActive(partyId, isActive)
                _userMessage.emit(if (isActive) "تم تنشيط الطرف" else "تمت أرشفة الطرف")
            } catch (e: Exception) {
                _userMessage.emit("فشل تعديل حالة الطرف: ${e.message}")
            }
        }
    }

    fun insertPackage(pkg: CardPackageEntity, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                repository.insertPackage(pkg)
                _userMessage.emit("تم حفظ الباقة بنجاح")
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل حفظ الباقة: ${e.message}")
            }
        }
    }

    fun updatePackage(pkg: CardPackageEntity, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                repository.updatePackage(pkg)
                _userMessage.emit("تم تعديل بيانات الباقة بنجاح")
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل تعديل الباقة: ${e.message}")
            }
        }
    }

    fun setPackageActive(packageId: String, isActive: Boolean) {
        viewModelScope.launch {
            try {
                db.cardPackageDao().setPackageActive(packageId, isActive)
                _userMessage.emit(if (isActive) "تم تنشيط الباقة" else "تمت أرشفة الباقة")
            } catch (e: Exception) {
                _userMessage.emit("فشل تعديل حالة الباقة: ${e.message}")
            }
        }
    }

    fun insertTreasury(treasury: TreasuryAccountEntity, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                repository.insertTreasury(treasury)
                _userMessage.emit("تمت إضافة الخزينة بنجاح")
                onSuccess()
            } catch (e: Exception) {
                _userMessage.emit("فشل إضافة الخزينة: ${e.message}")
            }
        }
    }

    fun exportBackup(onExported: (String) -> Unit) {
        if (_isBackupExporting.value) return
        viewModelScope.launch {
            _isBackupExporting.value = true
            _localBackupState.value = LocalBackupProgressState.InProgress("جاري تجهيز بيانات النسخة الاحتياطية...", 0.25f)
            try {
                val exportResult = backupRestoreUseCase.exportDatabaseWithMetadata { msg, p ->
                    _localBackupState.value = LocalBackupProgressState.InProgress(msg, p)
                }
                _localBackupState.value = LocalBackupProgressState.Success("تم تجهيز النسخة الاحتياطية بنجاح")
                onExported(exportResult.json)
                _userMessage.emit("تم تصدير النسخة الاحتياطية بنجاح")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = if (t is OutOfMemoryError) {
                    "حجم البيانات كبير جداً على الحافظة، استخدم المشاركة المضغوطة"
                } else {
                    t.message ?: "خطأ غير متوقع"
                }
                _localBackupState.value = LocalBackupProgressState.Error("فشل تصدير النسخة: $errMsg")
                _userMessage.emit("فشل تصدير النسخة: $errMsg")
            } finally {
                _isBackupExporting.value = false
            }
        }
    }

    /**
     * Safely prepares a JSON backup for clipboard copy, blocking oversized payloads (> 256 KB)
     * before Android Binder IPC throws TransactionTooLargeException.
     */
    fun exportBackupForClipboard(
        onCopySafe: (String) -> Unit,
        onTooLarge: (String) -> Unit
    ) {
        if (_isBackupExporting.value) return
        viewModelScope.launch {
            _isBackupExporting.value = true
            _localBackupState.value = LocalBackupProgressState.InProgress("جاري فحص حجم النسخة للنسخ الآمن...", 0.2f)
            try {
                val exportResult = backupRestoreUseCase.exportDatabaseWithMetadata { msg, p ->
                    _localBackupState.value = LocalBackupProgressState.InProgress(msg, p * 0.9f)
                }
                if (com.example.util.BackupShareHelper.isSafeForClipboard(exportResult.json)) {
                    val sizeStr = com.example.util.BackupShareHelper.formatFileSize(
                        exportResult.json.toByteArray(Charsets.UTF_8).size.toLong()
                    )
                    val okMsg = "تم نسخ كود النسخة الاحتياطية إلى الحافظة بنجاح ($sizeStr)"
                    _localBackupState.value = LocalBackupProgressState.Success(okMsg)
                    onCopySafe(exportResult.json)
                    _userMessage.emit(okMsg)
                } else {
                    val sizeBytes = exportResult.json.toByteArray(Charsets.UTF_8).size.toLong()
                    val sizeStr = com.example.util.BackupShareHelper.formatFileSize(sizeBytes)
                    val warnMsg = "حجم النسخة ($sizeStr) يتجاوز الحد الآمن للحافظة في أندرويد (256 KB). استخدم زر 'نسخة مضغوطة ومشاركة' بدلاً من النسخ النصي لحماية التطبيق."
                    _localBackupState.value = LocalBackupProgressState.Error(warnMsg)
                    onTooLarge(warnMsg)
                    _userMessage.emit(warnMsg)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = if (t is OutOfMemoryError) {
                    "حجم النسخة يتجاوز الذاكرة المتاحة للنسخ النصي؛ استخدم خيار المشاركة المضغوطة"
                } else {
                    t.message ?: "تعذر تجهيز النسخة"
                }
                _localBackupState.value = LocalBackupProgressState.Error(errMsg)
                onTooLarge(errMsg)
                _userMessage.emit(errMsg)
            } finally {
                _isBackupExporting.value = false
            }
        }
    }

    fun restoreBackup(json: String, onComplete: () -> Unit) {
        if (_isBackupExporting.value) return
        viewModelScope.launch {
            _isBackupExporting.value = true
            _localBackupState.value = LocalBackupProgressState.InProgress("جاري التحقق من النسخة واستعادتها في الخلفية...", 0.2f)
            try {
                val res = backupRestoreUseCase.restoreDatabaseFromJson(json) { msg, p ->
                    _localBackupState.value = LocalBackupProgressState.InProgress(msg, p)
                }
                if (res.isSuccess) {
                    val okMsg = res.getOrNull() ?: "تمت الاستعادة بنجاح"
                    _localBackupState.value = LocalBackupProgressState.Success(okMsg)
                    _userMessage.emit(okMsg)
                    refreshDashboard()
                    runInvariantCheck()
                    onComplete()
                } else {
                    val err = "فشل استعادة النسخة: ${res.exceptionOrNull()?.message}"
                    _localBackupState.value = LocalBackupProgressState.Error(err)
                    _userMessage.emit(err)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                val err = "خطأ أثناء الاستعادة: ${t.message ?: "خطأ غير متوقع"}"
                _localBackupState.value = LocalBackupProgressState.Error(err)
                _userMessage.emit(err)
            } finally {
                _isBackupExporting.value = false
            }
        }
    }

    /**
     * Creates a full offline-first IFRS compliant database backup in background (Dispatchers.IO),
     * streams it to a GZIP compressed cache file (.json.gz), and opens the system share chooser.
     */
    fun exportAndShareLocalBackup(context: Context, onResult: ((Boolean, String) -> Unit)? = null) {
        if (_isBackupExporting.value) return
        viewModelScope.launch {
            _isBackupExporting.value = true
            _localBackupState.value = LocalBackupProgressState.InProgress("تحضير السجلات المحاسبية والكروت...", 0.1f)
            try {
                val exportResult = backupRestoreUseCase.exportDatabaseWithMetadata { msg, p ->
                    _localBackupState.value = LocalBackupProgressState.InProgress(msg, p * 0.65f)
                }
                _localBackupState.value = LocalBackupProgressState.InProgress("ضغط النسخة الاحتياطية (GZIP)...", 0.78f)
                val file = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    localBackupPrefs.edit().putLong("last_local_backup_epoch", now).apply()
                    _lastLocalBackupTime.value = now
                    com.example.util.BackupShareHelper.createCompressedBackupFile(context, exportResult.json)
                }

                _localBackupState.value = LocalBackupProgressState.InProgress("فتح خيارات المشاركة...", 0.94f)
                val shareRes = com.example.util.BackupShareHelper.shareBackupFile(context, file)
                if (shareRes.isSuccess) {
                    val sizeLabel = com.example.util.BackupShareHelper.formatFileSize(file.length())
                    val msg = "تم تجهيز النسخة المضغوطة ($sizeLabel) وفتح خيارات المشاركة ✓"
                    _localBackupState.value = LocalBackupProgressState.Success(msg)
                    _userMessage.emit(msg)
                    onResult?.invoke(true, msg)
                } else {
                    val errMsg = shareRes.exceptionOrNull()?.message ?: "فشلت مشاركة الملف"
                    _localBackupState.value = LocalBackupProgressState.Error("تعذر فتح مشاركة الملف: $errMsg")
                    _userMessage.emit("تعذر فتح مشاركة الملف: $errMsg")
                    onResult?.invoke(false, errMsg)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = if (t is OutOfMemoryError) {
                    "الذاكرة المتاحة غير كافية أثناء تجهيز النسخة الاحتياطية"
                } else {
                    t.message ?: "خطأ غير متوقع أثناء النسخ الاحتياطي"
                }
                _localBackupState.value = LocalBackupProgressState.Error("فشل تصدير النسخة: $errMsg")
                _userMessage.emit("فشل تصدير النسخة: $errMsg")
                onResult?.invoke(false, errMsg)
            } finally {
                _isBackupExporting.value = false
            }
        }
    }

    /**
     * Reads a local backup file (.json.gz or .json) on Dispatchers.IO, verifies SHA-256 & IFRS balance,
     * and restores all accounts, documents, ledger, and network configurations safely.
     */
    fun restoreBackupFromUri(context: Context, uri: Uri, onComplete: ((Boolean, String) -> Unit)? = null) {
        if (_isBackupExporting.value) return
        viewModelScope.launch {
            _isBackupExporting.value = true
            _localBackupState.value = LocalBackupProgressState.InProgress("قراءة وفك ضغط ملف النسخة المحلية...", 0.15f)
            try {
                val readRes = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    com.example.util.BackupShareHelper.readTextFromUri(context, uri)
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
                        _userMessage.emit(msg)
                        refreshDashboard()
                        runInvariantCheck()
                        onComplete?.invoke(true, msg)
                    } else {
                        val err = res.exceptionOrNull()?.message ?: "فشلت استعادة البيانات"
                        _localBackupState.value = LocalBackupProgressState.Error("فشل استعادة النسخة: $err")
                        _userMessage.emit("فشل استعادة النسخة: $err")
                        onComplete?.invoke(false, err)
                    }
                } else {
                    val err = readRes.exceptionOrNull()?.message ?: "تعذر قراءة الملف"
                    _localBackupState.value = LocalBackupProgressState.Error("خطأ في قراءة ملف النسخة: $err")
                    _userMessage.emit("خطأ في قراءة ملف النسخة: $err")
                    onComplete?.invoke(false, err)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = if (t is OutOfMemoryError) {
                    "حجم ملف النسخة يتجاوز الذاكرة المتاحة للجهاز"
                } else {
                    t.message ?: "خطأ أثناء استعادة النسخة"
                }
                _localBackupState.value = LocalBackupProgressState.Error(errMsg)
                _userMessage.emit(errMsg)
                onComplete?.invoke(false, errMsg)
            } finally {
                _isBackupExporting.value = false
            }
        }
    }

    fun importInvoicesBatch(jsonString: String, onReport: (ImportBatchReport) -> Unit) {
        viewModelScope.launch {
            try {
                val report = batchImportUseCase.importInvoicesBatch(jsonString)
                onReport(report)
                _userMessage.emit("اكتمل الاستيراد: نجح ${report.successCount}، تخطي ${report.duplicateSkippedCount}، أخطاء ${report.errorCount}")
                refreshDashboard()
            } catch (e: Exception) {
                _userMessage.emit("فشل استيراد الدفعة: ${e.message}")
            }
        }
    }

    fun importPartiesList(parties: List<PartyEntity>) {
        viewModelScope.launch {
            try {
                val existing = db.partyDao().getAllPartiesSync().map { it.name.trim().lowercase() }.toSet()
                var added = 0
                for (p in parties) {
                    if (p.name.trim().lowercase() !in existing) {
                        repository.insertParty(p)
                        added++
                    }
                }
                _userMessage.emit("تم استيراد $added طرف بنجاح")
            } catch (e: Exception) {
                _userMessage.emit("فشل استيراد الأطراف: ${e.message}")
            }
        }
    }

    fun postImportedPurchases(drafts: List<DataJsonHelper.ImportedPurchaseDraft>) {
        viewModelScope.launch {
            try {
                var postedCount = 0
                val now = com.example.core.time.AppClock.todayLocalDate()
                val todayEpoch = now.toEpochDay()
                val currentYear = com.example.core.time.FiscalCalendar.fiscalYearOf(todayEpoch)
                val allVendors = db.partyDao().getAllPartiesSync()

                for (draft in drafts) {
                    var vendor = allVendors.find { it.name.trim().equals(draft.vendorName.trim(), ignoreCase = true) }
                    if (vendor == null) {
                        val newVendor = PartyEntity(
                            id = UuidUtils.newTimeOrderedId(),
                            name = draft.vendorName.trim(),
                            isVendor = true,
                            createdAt = System.currentTimeMillis()
                        )
                        db.partyDao().insertParty(newVendor)
                        vendor = newVendor
                    }

                    val rate = ExchangeRate(draft.currencyCode, CurrencyCode.YER, draft.exchangeRateMicros)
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
                _userMessage.emit("تم ترحيل $postedCount فاتورة مشتريات إلى الأستاذ بنجاح")
                refreshDashboard()
            } catch (e: Exception) {
                _userMessage.emit("فشل ترحيل فواتير المشتريات: ${e.message}")
            }
        }
    }

    // --- Google Auth & Firebase Sync Operations ---

    fun signInWithGoogle(activityOrContext: Context) {
        viewModelScope.launch {
            try {
                val res = authManager.signInWithGoogleCredentialManager(activityOrContext)
                if (res.isSuccess) {
                    val user = res.getOrNull()
                    _userMessage.emit("تم تسجيل الدخول بنجاح بحساب Google: ${user?.email}")
                    if (user != null) {
                        googleAuthManager.signInDirectWithEmail(user.email, user.displayName, user.uid)
                        triggerInitialCloudSyncOnLogin(user)
                    }
                } else {
                    val err = res.exceptionOrNull()?.localizedMessage ?: "فشل تسجيل الدخول"
                    _userMessage.emit(err)
                }
            } catch (e: Exception) {
                _userMessage.emit("خطأ في تسجيل الدخول: ${e.localizedMessage ?: e.message}")
            }
        }
    }

    private var pendingGatewayRole: AppUserRole? = null
    private var pendingGatewayOnResult: ((com.example.data.auth.EmailIdentityResolution) -> Unit)? = null
    private var pendingGatewayOnError: ((String) -> Unit)? = null
    private var isPendingRoleGatewayGoogleSignIn: Boolean = false

    fun handleLegacyGoogleSignInResult(task: com.google.android.gms.tasks.Task<com.google.android.gms.auth.api.signin.GoogleSignInAccount>) {
        viewModelScope.launch {
            try {
                val account = task.getResult(com.google.android.gms.common.api.ApiException::class.java)
                val idToken = account?.idToken
                if (!idToken.isNullOrBlank()) {
                    com.example.core.firebase.FirebaseInitializer.ensureInitialized(getApplication())
                    val credential = com.google.firebase.auth.GoogleAuthProvider.getCredential(idToken, null)
                    val authResult = if (com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                        com.google.firebase.auth.FirebaseAuth.getInstance().signInWithCredential(credential).await()
                    } else null
                    val fbUser = authResult?.user ?: com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
                    if (fbUser == null || fbUser.uid.isBlank()) {
                        val err = "فشلت مصادقة الحساب في Firebase Authentication (currentUser=null). تحقق من شهادة SHA-1 واتصال الإنترنت."
                        pendingGatewayOnError?.invoke(err)
                        _userMessage.emit(err)
                        return@launch
                    }
                    val email = (fbUser.email ?: account.email ?: "").trim().lowercase()
                    val displayName = fbUser.displayName ?: account.displayName ?: email.substringBefore("@")
                    val photoUrl = fbUser.photoUrl?.toString() ?: account.photoUrl?.toString()
                    val uid = fbUser.uid

                    googleAuthManager.signInDirectWithEmail(email, displayName, uid)

                    if (isPendingRoleGatewayGoogleSignIn || !authManager.isOnboardingComplete.value) {
                        isPendingRoleGatewayGoogleSignIn = false
                        val targetRole = pendingGatewayRole
                        val resultCb = pendingGatewayOnResult
                        val errorCb = pendingGatewayOnError
                        recoverOrBindEmailIdentity(
                            email = email,
                            displayName = displayName,
                            selectedRole = targetRole,
                            onResult = { res -> resultCb?.invoke(res) },
                            onError = { err -> errorCb?.invoke(err) }
                        )
                    } else {
                        val session = UserSession(
                            email = email,
                            displayName = displayName,
                            photoUrl = photoUrl,
                            uid = uid,
                            isSignedIn = true
                        )
                        authManager.saveSessionDirectly(session)
                        triggerInitialCloudSyncOnLogin(session)
                        _userMessage.emit("تم تسجيل الدخول بنجاح بحساب Google: $email")
                    }
                } else {
                    val err = "تعذر الحصول على رمز Google ID Token لمصادقة Firebase"
                    pendingGatewayOnError?.invoke(err)
                    _userMessage.emit(err)
                }
            } catch (e: com.google.android.gms.common.api.ApiException) {
                val statusCode = e.statusCode
                android.util.Log.w("AppViewModel", "GoogleSignIn ApiException statusCode=$statusCode: ${e.message}")
                val err = if (statusCode == 10 || statusCode == 12500) {
                    "فشل مطابقة شهادة SHA-1 في Firebase Console (Error $statusCode)."
                } else if (statusCode == 12501) {
                    "تم إلغاء اختيار حساب Google"
                } else {
                    "فشل تسجيل الدخول عبر Google: ${e.message ?: "خطأ $statusCode"}"
                }
                pendingGatewayOnError?.invoke(err)
                _userMessage.emit(err)
            } catch (e: Exception) {
                android.util.Log.e("AppViewModel", "GoogleSignIn error: ${e.message}", e)
                val err = "خطأ في مصادقة Firebase عبر Google: ${e.localizedMessage ?: e.message}"
                pendingGatewayOnError?.invoke(err)
                _userMessage.emit(err)
            }
        }
    }

    fun signInDirectly(email: String, displayName: String = "") {
        val user = authManager.signInDirectly(email, displayName)
        googleAuthManager.signInDirectWithEmail(email, displayName, user.uid)
        viewModelScope.launch {
            try {
                _userMessage.emit("تم تفعيل الحساب: ${user.email}")
                triggerInitialCloudSyncOnLogin(user)
            } catch (e: Exception) {
                android.util.Log.w("AppViewModel", "signInDirectly post-action failed: ${e.message}")
            }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            try {
                authManager.signOut()
                googleAuthManager.signOut()
                pendingCloudRestorePrompt.value = null
                pendingSyncOverwriteConflictPrompt.value = null
                _userMessage.emit("تم تسجيل الخروج")
            } catch (e: Exception) {
                _userMessage.emit("خطأ أثناء تسجيل الخروج: ${e.message}")
            }
        }
    }

    fun restoreFromCloud(targetUid: String? = null, targetEmail: String? = null) {
        val user = currentUser.value
        val fbUser = runCatching {
            if (com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
            } else null
        }.getOrNull()
        val uid = targetUid ?: fbUser?.uid ?: user?.uid ?: ""
        val email = targetEmail ?: fbUser?.email ?: user?.email ?: ""
        if (fbUser == null && uid.isBlank() && email.isBlank()) {
            viewModelScope.launch {
                try {
                    _userMessage.emit("يرجى تسجيل الدخول بحساب Google أولاً لتحديد النسخة السحابية")
                } catch (e: Exception) {
                    // Ignored
                }
            }
            return
        }
        viewModelScope.launch {
            try {
                val res = syncManager.syncPull(uid, email)
                if (res.isSuccess) {
                    _userMessage.emit(res.getOrNull() ?: "تمت استعادة البيانات من السحابة بنجاح")
                    refreshDashboard()
                    runInvariantCheck()
                } else {
                    _userMessage.emit(res.exceptionOrNull()?.localizedMessage ?: "فشل استعادة البيانات السحابية")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                _userMessage.emit("خطأ أثناء استعادة البيانات: ${t.localizedMessage ?: t.message}")
            }
        }
    }

    fun restoreFromCloudWithPassphrase(passphrase: String, targetUid: String? = null, targetEmail: String? = null, onComplete: ((Boolean, String) -> Unit)? = null) {
        val fbUser = runCatching {
            if (com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
            } else null
        }.getOrNull()
        val user = currentUser.value
        val uid = targetUid ?: fbUser?.uid ?: user?.uid ?: ""
        val email = targetEmail ?: fbUser?.email ?: user?.email ?: ""
        if (fbUser == null && uid.isBlank() && email.isBlank()) {
            val msg = "يرجى تسجيل الدخول بحساب Google أولاً لتحديد النسخة السحابية"
            viewModelScope.launch { _userMessage.emit(msg) }
            onComplete?.invoke(false, msg)
            return
        }
        viewModelScope.launch {
            try {
                val res = syncManager.syncPull(uid, email, passphrase)
                if (res.isSuccess) {
                    val msg = res.getOrNull() ?: "تمت استعادة البيانات من السحابة بنجاح"
                    _userMessage.emit(msg)
                    refreshDashboard()
                    runInvariantCheck()
                    onComplete?.invoke(true, msg)
                } else {
                    val msg = res.exceptionOrNull()?.localizedMessage ?: "فشل استعادة البيانات السحابية"
                    _userMessage.emit(msg)
                    onComplete?.invoke(false, msg)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                val msg = "خطأ أثناء استعادة البيانات: ${t.localizedMessage ?: t.message}"
                _userMessage.emit(msg)
                onComplete?.invoke(false, msg)
            }
        }
    }

    fun syncPushToFirebase(passphrase: String = "") {
        val fbUser = runCatching {
            if (com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
            } else null
        }.getOrNull()
        val user = currentUser.value
        val uid = fbUser?.uid ?: user?.uid ?: ""
        val email = fbUser?.email ?: user?.email ?: ""
        val hasFirebaseApp = runCatching { com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty() }.getOrDefault(false)

        if (hasFirebaseApp && fbUser == null) {
            viewModelScope.launch {
                try {
                    _userMessage.emit("يرجى الضغط على زر 'دخول Google بنقرة' أولاً لتوثيق صلاحيات السحابة في Firebase")
                } catch (e: Exception) {
                    // Ignored
                }
            }
            return
        }

        if (uid.isBlank() && email.isBlank()) {
            viewModelScope.launch {
                try {
                    _userMessage.emit("يرجى تسجيل الدخول بحساب Google أولاً لرفع النسخة السحابية")
                } catch (e: Exception) {
                    // Ignored
                }
            }
            return
        }
        viewModelScope.launch {
            try {
                val res = syncManager.syncPush(uid, email, passphrase)
                if (res.isSuccess) {
                    _userMessage.emit(res.getOrNull() ?: "تمت المزامنة السحابية بنجاح")
                } else {
                    _userMessage.emit(res.exceptionOrNull()?.localizedMessage ?: "فشل الرفع السحابي")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                val detail = if (t is OutOfMemoryError) "حجم البيانات يتجاوز الذاكرة المتاحة" else (t.localizedMessage ?: t.message)
                _userMessage.emit("خطأ أثناء الرفع السحابي: $detail")
            }
        }
    }

    fun syncPullFromFirebase(passphrase: String = "") {
        if (passphrase.isNotBlank()) {
            restoreFromCloudWithPassphrase(passphrase)
        } else {
            restoreFromCloud()
        }
    }

    fun restorePreAttemptState() {
        viewModelScope.launch {
            val res = syncManager.restorePreAttemptState()
            if (res.isSuccess) {
                _userMessage.emit("تمت استعادة حالة ما قبل المحاولة بنجاح")
                refreshDashboard()
                runInvariantCheck()
            } else {
                _userMessage.emit(res.exceptionOrNull()?.localizedMessage ?: "فشل استعادة نقطة الأمان")
            }
        }
    }

    suspend fun checkRemoteCloudBackup(): com.example.data.sync.CloudBackupMeta? {
        val fbUser = runCatching {
            if (com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
            } else null
        }.getOrNull()
        val user = currentUser.value
        val uid = fbUser?.uid ?: user?.uid ?: ""
        val email = fbUser?.email ?: user?.email ?: ""
        return syncManager.checkRemoteBackup(uid, email)
    }

    fun pushNetworkDevices() {
        val user = currentUser.value
        val uid = user?.uid ?: ""
        val email = user?.email ?: ""
        if (uid.isBlank() && email.isBlank()) {
            viewModelScope.launch {
                try {
                    _userMessage.emit("يرجى تسجيل الدخول أولاً")
                } catch (e: Exception) {
                    // Ignored
                }
            }
            return
        }
        viewModelScope.launch {
            try {
                val res = syncManager.pushNetworkDevices(uid, email)
                if (res.isSuccess) {
                    _userMessage.emit("تم رفع ${res.getOrNull()} جهاز شبكة إلى السحابة بنجاح")
                } else {
                    _userMessage.emit("فشل رفع أجهزة الشبكة: ${res.exceptionOrNull()?.localizedMessage}")
                }
            } catch (e: Exception) {
                _userMessage.emit("خطأ في رفع أجهزة الشبكة: ${e.message}")
            }
        }
    }

    fun pullNetworkDevices() {
        val user = currentUser.value
        val uid = user?.uid ?: ""
        val email = user?.email ?: ""
        if (uid.isBlank() && email.isBlank()) {
            viewModelScope.launch {
                try {
                    _userMessage.emit("يرجى تسجيل الدخول أولاً")
                } catch (e: Exception) {
                    // Ignored
                }
            }
            return
        }
        viewModelScope.launch {
            try {
                val res = syncManager.pullNetworkDevices(uid, email)
                if (res.isSuccess) {
                    _userMessage.emit("تمت استعادة ${res.getOrNull()} جهاز شبكة من السحابة بنجاح")
                } else {
                    _userMessage.emit("فشل استعادة أجهزة الشبكة: ${res.exceptionOrNull()?.localizedMessage}")
                }
            } catch (e: Exception) {
                _userMessage.emit("خطأ في استعادة أجهزة الشبكة: ${e.message}")
            }
        }
    }

    fun pushExchangeRates() {
        val user = currentUser.value
        val uid = user?.uid ?: ""
        val email = user?.email ?: ""
        if (uid.isBlank() && email.isBlank()) {
            viewModelScope.launch {
                try {
                    _userMessage.emit("يرجى تسجيل الدخول أولاً")
                } catch (e: Exception) {
                    // Ignored
                }
            }
            return
        }
        viewModelScope.launch {
            try {
                val res = syncManager.pushExchangeRates(uid, email)
                if (res.isSuccess) {
                    _userMessage.emit("تم رفع ${res.getOrNull()} سعر صرف إلى السحابة بنجاح")
                } else {
                    _userMessage.emit("فشل رفع أسعار الصرف: ${res.exceptionOrNull()?.localizedMessage}")
                }
            } catch (e: Exception) {
                _userMessage.emit("خطأ في رفع أسعار الصرف: ${e.message}")
            }
        }
    }

    fun pullExchangeRates() {
        val user = currentUser.value
        val uid = user?.uid ?: ""
        val email = user?.email ?: ""
        if (uid.isBlank() && email.isBlank()) {
            viewModelScope.launch {
                try {
                    _userMessage.emit("يرجى تسجيل الدخول أولاً")
                } catch (e: Exception) {
                    // Ignored
                }
            }
            return
        }
        viewModelScope.launch {
            try {
                val res = syncManager.pullExchangeRates(uid, email)
                if (res.isSuccess) {
                    _userMessage.emit("تمت استعادة ${res.getOrNull()} سعر صرف من السحابة بنجاح")
                } else {
                    _userMessage.emit("فشل استعادة أسعار الصرف: ${res.exceptionOrNull()?.localizedMessage}")
                }
            } catch (e: Exception) {
                _userMessage.emit("خطأ في استعادة أسعار الصرف: ${e.message}")
            }
        }
    }

    fun pushNetworkIdentity() {
        val user = currentUser.value
        val uid = user?.uid ?: ""
        val email = user?.email ?: ""
        if (uid.isBlank() && email.isBlank()) {
            viewModelScope.launch {
                try {
                    _userMessage.emit("يرجى تسجيل الدخول أولاً")
                } catch (e: Exception) {
                    // Ignored
                }
            }
            return
        }
        viewModelScope.launch {
            try {
                val res = syncManager.pushNetworkIdentityAndConfig(uid, email)
                _userMessage.emit(res.getOrNull() ?: "فشل رفع هوية الشبكة")
            } catch (e: Exception) {
                _userMessage.emit("خطأ في رفع هوية الشبكة: ${e.message}")
            }
        }
    }

    fun pullNetworkIdentity() {
        val user = currentUser.value
        val uid = user?.uid ?: ""
        val email = user?.email ?: ""
        if (uid.isBlank() && email.isBlank()) {
            viewModelScope.launch {
                try {
                    _userMessage.emit("يرجى تسجيل الدخول أولاً")
                } catch (e: Exception) {
                    // Ignored
                }
            }
            return
        }
        viewModelScope.launch {
            try {
                val res = syncManager.pullNetworkIdentityAndConfig(uid, email)
                _userMessage.emit(res.getOrNull() ?: "فشل استعادة هوية الشبكة")
            } catch (e: Exception) {
                _userMessage.emit("خطأ في استعادة هوية الشبكة: ${e.message}")
            }
        }
    }

    fun setAutoSync(enabled: Boolean) {
        firebaseSyncManager.setAutoSync(enabled)
    }

    fun signInWithGoogleOneTap(context: android.content.Context) {
        viewModelScope.launch {
            try {
                val res = googleAuthManager.signInWithGoogleOneTap(context)
                if (res.isSuccess) {
                    val profile = res.getOrNull()
                    if (profile != null) {
                        val user = authManager.signInDirectly(profile.email, profile.displayName)
                        _userMessage.emit("تم تسجيل الدخول بنجاح بحساب Google: ${profile.email}")
                        triggerInitialCloudSyncOnLogin(user)
                    }
                } else {
                    val err = res.exceptionOrNull()?.localizedMessage ?: "فشل تسجيل الدخول عبر Google"
                    _userMessage.emit(err)
                }
            } catch (e: Exception) {
                _userMessage.emit("خطأ في تسجيل الدخول عبر Google: ${e.message}")
            }
        }
    }

    fun signInDirectWithEmail(email: String, displayName: String = "") {
        googleAuthManager.signInDirectWithEmail(email, displayName)
        signInDirectly(email, displayName)
    }

    fun signOutGoogle() {
        viewModelScope.launch {
            try {
                googleAuthManager.signOut()
                authManager.signOut()
                _userMessage.emit("تم تسجيل الخروج بنجاح")
            } catch (e: Exception) {
                _userMessage.emit("خطأ أثناء تسجيل الخروج: ${e.message}")
            }
        }
    }

    fun performCloudSync() {
        syncPushToFirebase()
    }

    fun performCloudPull() {
        syncPullFromFirebase()
    }

    fun activateLicenseKey(token: String, onResult: (Result<com.example.domain.subscription.SubscriptionStatus>) -> Unit = {}) {
        val res = licenseManager.activateLicenseKey(token)
        res.onSuccess {
            viewModelScope.launch {
                _userMessage.emit("تهانينا! تم تفعيل الخطة الاحترافية (Pro) بنجاح.")
            }
        }.onFailure { e ->
            viewModelScope.launch {
                _userMessage.emit("فشل التفعيل: ${e.message}")
            }
        }
        onResult(res)
    }

    fun deactivateLicense() {
        licenseManager.deactivateLicense()
        viewModelScope.launch {
            _userMessage.emit("تم إلغاء تفعيل الترخيص والعودة إلى الخطة المجانية.")
        }
    }

    fun syncSubscriptionFromCloud(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        val user = currentUser.value
        if (user == null || user.uid.isBlank()) {
            onComplete(false, "يجب تسجيل الدخول أولاً للتحقق من الاشتراك السحابي.")
            return
        }
        viewModelScope.launch {
            try {
                val data = syncManager.getCloudSubscriptionStatus(user.uid, user.email)
                if (data != null && data["tier"] != null) {
                    val tierStr = data["tier"].toString()
                    val expiry = (data["expirationEpochMs"] as? Number)?.toLong()
                    val name = data["customerName"]?.toString()
                    licenseManager.applyCloudSubscription(tierStr, expiry, name)
                    val msg = "تم مزامنة الاشتراك السحابي بنجاح: $tierStr"
                    _userMessage.emit(msg)
                    onComplete(true, msg)
                } else {
                    onComplete(false, "لا يوجد اشتراك نشط مسجل في السحابة لهذا الحساب.")
                }
            } catch (e: Exception) {
                val err = "فشل التحقق من السحابة: ${e.message}"
                _userMessage.emit(err)
                onComplete(false, err)
            }
        }
    }


    fun setCloudSubscriptionForUser(
        targetUid: String,
        tier: String = "PRO",
        months: Int = 12,
        customerName: String = "",
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val now = System.currentTimeMillis()
        val expiryMs = if (months > 0) now + (months.toLong() * 30L * 24L * 60L * 60L * 1000L) else null
        viewModelScope.launch {
            val success = syncManager.setCloudSubscription(targetUid, tier, expiryMs, customerName)
            if (success) {
                val msg = "تم تفعيل الاشتراك السحابي للمستخدم [$targetUid] بنجاح."
                _userMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = "فشل تحديث الاشتراك السحابي في Firestore."
                _userMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun startProTrial(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        val res = licenseManager.startProTrial()
        viewModelScope.launch {
            if (res.isSuccess) {
                val msg = "تم تفعيل تجربة Pro المجانية لمدة 7 أيام بنجاح!"
                _userMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر تفعيل التجربة المجانية"
                _userMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun activateEmergencyInvoiceExtension(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        val res = licenseManager.activateEmergencyExtension()
        viewModelScope.launch {
            if (res.isSuccess) {
                showSubscriptionLimitDialog.value = false
                val msg = "تم تفعيل تمديد الطوارئ لمدة 48 ساعة لإتمام فواتيرك فوراً."
                _userMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر تفعيل تمديد الطوارئ"
                _userMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun refreshDynamicSubscriptionSettings() {
        viewModelScope.launch {
            val loaded = syncManager.fetchSubscriptionSettings()
            _subscriptionSettings.value = loaded
        }
    }

    fun refreshUserSubscriptionRequests() {
        val uid = currentUser.value?.uid ?: return
        viewModelScope.launch {
            _userSubscriptionRequests.value = syncManager.fetchUserSubscriptionRequests(uid)
        }
    }

    fun submitManualTransferRequest(
        tier: com.example.domain.subscription.SubscriptionTier,
        durationMonths: Int,
        currency: com.example.domain.subscription.PricingCurrency,
        expectedAmount: Long,
        paymentMethod: com.example.domain.subscription.PaymentMethodConfig,
        senderReference: String,
        receiptUri: Uri?,
        onComplete: (Boolean, String) -> Unit
    ) {
        val user = currentUser.value
        if (user == null || user.uid.isBlank()) {
            onComplete(false, "يرجى تسجيل الدخول بحساب Google أولاً لإرسال طلب التفعيل.")
            return
        }
        viewModelScope.launch {
            try {
                val base64 = if (receiptUri != null) {
                    val encRes = com.example.util.ReceiptImageCodec.encodeUriToBase64(getApplication(), receiptUri)
                    if (encRes.isFailure) {
                        val err = encRes.exceptionOrNull()?.message ?: "فشل تجهيز صورة الإيصال"
                        onComplete(false, err)
                        return@launch
                    }
                    encRes.getOrThrow()
                } else {
                    ""
                }

                if (base64.isBlank()) {
                    onComplete(false, "يرجى إرفاق صورة إيصال التحويل قبل الإرسال.")
                    return@launch
                }

                val req = com.example.domain.subscription.SubscriptionRequest(
                    id = UuidUtils.newTimeOrderedId(),
                    userId = user.uid,
                    userEmail = user.email,
                    hardwareDeviceId = licenseManager.hardwareDeviceId,
                    customerName = resolveCurrentNetworkName().ifBlank { user.displayName },
                    requestedTier = tier,
                    durationMonths = durationMonths,
                    currencyCode = currency.code,
                    expectedAmount = expectedAmount,
                    paymentMethodId = paymentMethod.id,
                    paymentMethodName = paymentMethod.providerName,
                    senderReference = senderReference.trim(),
                    receiptImageBase64 = base64
                )

                val res = syncManager.submitSubscriptionRequest(req)
                if (res.isSuccess) {
                    licenseManager.activateTemporaryReceiptAccess(tier)
                    refreshUserSubscriptionRequests()
                    val msg = "تم إرسال طلبك بنجاح وتفعيل الباقة مؤقتاً لمدة 24 ساعة لحين مراجعة الإدارة."
                    _userMessage.emit(msg)
                    onComplete(true, msg)
                } else {
                    val err = res.exceptionOrNull()?.message ?: "تعذر رفع طلب التفعيل إلى السحابة"
                    _userMessage.emit(err)
                    onComplete(false, err)
                }
            } catch (e: Exception) {
                val err = "فشل إرسال الطلب: ${e.message}"
                _userMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun saveAdminSubscriptionSettings(
        config: com.example.domain.subscription.DynamicSubscriptionConfig,
        onComplete: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            val res = syncManager.saveSubscriptionSettings(config)
            if (res.isSuccess) {
                _subscriptionSettings.value = config
                val msg = "تم حفظ إعدادات الدفع والأسعار في السحابة بنجاح."
                _userMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = res.exceptionOrNull()?.message ?: "فشل حفظ إعدادات الاشتراك"
                _userMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun loadAdminSubscriptionRequests() {
        viewModelScope.launch {
            _isLoadingSubscriptionRequests.value = true
            val res = syncManager.fetchAllSubscriptionRequests()
            if (res.isSuccess) {
                _adminSubscriptionRequests.value = res.getOrDefault(emptyList())
            } else {
                _userMessage.emit(res.exceptionOrNull()?.message ?: "تعذر جلب طلبات التفعيل")
            }
            _isLoadingSubscriptionRequests.value = false
        }
    }

    fun approveAdminSubscriptionRequest(
        request: com.example.domain.subscription.SubscriptionRequest,
        approvedTier: com.example.domain.subscription.SubscriptionTier,
        durationMonths: Int,
        onComplete: (Boolean, String) -> Unit
    ) {
        val adminEmail = currentUser.value?.email ?: "admin"
        viewModelScope.launch {
            val res = syncManager.approveSubscriptionRequest(request, approvedTier, durationMonths, adminEmail)
            if (res.isSuccess) {
                loadAdminSubscriptionRequests()
                val msg = "تم اعتماد الطلب وتفعيل باقة ${approvedTier.shortBadgeAr} للعميل بنجاح."
                _userMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = res.exceptionOrNull()?.message ?: "فشل اعتماد الطلب"
                _userMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun rejectAdminSubscriptionRequest(
        requestId: String,
        reason: String,
        onComplete: (Boolean, String) -> Unit
    ) {
        val adminEmail = currentUser.value?.email ?: "admin"
        viewModelScope.launch {
            val res = syncManager.rejectSubscriptionRequest(requestId, reason, adminEmail)
            if (res.isSuccess) {
                loadAdminSubscriptionRequests()
                val msg = "تم رفض الطلب وإشعار العميل."
                _userMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = res.exceptionOrNull()?.message ?: "فشل رفض الطلب"
                _userMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    // =========================================================================
    // SaaS Multi-Role Access Control (RBAC) & Invite/Transparency Codes
    // =========================================================================

    fun resolveCurrentNetworkId(): String {
        val orgId = organization.value?.id?.takeIf { it.isNotBlank() }
        return authManager.resolveActiveNetworkId().takeIf { it != "DEFAULT_ORG" }
            ?: orgId
            ?: "DEFAULT_ORG"
    }

    fun resolveCurrentNetworkName(): String {
        val netName = networkRepository.config.value.networkName.trim()
        val orgName = organization.value?.name?.trim().orEmpty()
        return netName.ifBlank { orgName.ifBlank { "الشبكة الرئيسية" } }
    }

    fun createOrUpdateAgentInviteCode(
        agentName: String,
        agentEmail: String = "",
        agentPin: String = "",
        agentPhone: String = "",
        permissions: AgentPermissions = AgentPermissions(),
        existingCode: String? = null,
        onCreated: (AccessCodeEntry) -> Unit = {}
    ) {
        if (!RoleAccessPolicy.canAccessTeamAndCodesManager(activeRole.value)) {
            viewModelScope.launch {
                _userMessage.emit("عذراً، إدارة الوكلاء متاحة لمالك الشبكة فقط.")
            }
            return
        }
        if (existingCode == null) {
            val currentAgents = authManager.accessCodes.value.count {
                it.role == AppUserRole.DISTRIBUTOR_AGENT && it.isActive
            }
            if (!licenseManager.canCreateAgent(currentAgents)) {
                subscriptionLimitReason.value = "AGENT"
                showSubscriptionLimitDialog.value = true
                viewModelScope.launch {
                    _userMessage.emit(com.example.domain.subscription.SubscriptionLimits.AGENT_LIMIT_EXCEEDED_MESSAGE_AR)
                }
                return
            }
        }
        val netId = resolveCurrentNetworkId()
        val netName = resolveCurrentNetworkName()
        val oldEntry = existingCode?.let { code -> authManager.accessCodes.value.firstOrNull { it.code.equals(code, ignoreCase = true) } }
        val oldEmail = oldEntry?.email?.trim()?.lowercase()
        val newEmail = agentEmail.trim().lowercase()

        val entry = authManager.createOrUpdateAgentInviteCode(
            agentName = agentName,
            agentEmail = agentEmail,
            agentPin = agentPin,
            agentPhone = agentPhone,
            permissions = permissions,
            networkId = netId,
            networkName = netName,
            existingCode = existingCode
        )
        onCreated(entry)
        viewModelScope.launch {
            if (!oldEmail.isNullOrBlank() && oldEmail != newEmail) {
                syncManager.revokeAccessCodeInCloud(netId, entry.code, oldEmail)
            }
            val res = syncManager.syncAccessCodeToCloud(netId, entry)
            if (res.isSuccess) {
                if (agentEmail.isNotBlank()) {
                    _userMessage.emit("☁️ تم تفعيل صلاحيات البريد ($agentEmail) سحابياً بنجاح")
                } else {
                    _userMessage.emit("تم حفظ ملف الوكيل (${entry.agentName}) وإصدار الكود: ${entry.code}")
                }
            } else {
                val reason = res.exceptionOrNull()?.message ?: "تعذر حفظ بيانات الوكيل سحابياً"
                _userMessage.emit("❌ خطأ في تفعيل السحابة: $reason")
            }
        }
    }

    fun updateAgentPermissions(
        code: String,
        permissions: AgentPermissions
    ) {
        if (!RoleAccessPolicy.canAccessTeamAndCodesManager(activeRole.value)) {
            viewModelScope.launch {
                _userMessage.emit("عذراً، تعديل صلاحيات الوكلاء متاح لمالك الشبكة فقط.")
            }
            return
        }
        val updated = authManager.updateAgentPermissions(code, permissions) ?: return
        val netId = resolveCurrentNetworkId()
        viewModelScope.launch {
            val res = syncManager.syncAccessCodeToCloud(netId, updated)
            if (res.isSuccess) {
                _userMessage.emit("تم تحديث صلاحيات الوكيل (${updated.agentName}) بنجاح")
            } else {
                val reason = res.exceptionOrNull()?.message ?: "تعذر تحديث الصلاحيات سحابياً"
                _userMessage.emit("❌ خطأ في تفعيل السحابة: $reason")
            }
        }
    }

    fun generateOrGetPosTransparencyCode(
        partyId: String,
        partyName: String,
        partyPhone: String = "",
        partyEmail: String = "",
        forceNew: Boolean = false,
        onGenerated: (AccessCodeEntry) -> Unit = {},
        onCloudSyncResult: ((Result<Unit>) -> Unit)? = null
    ): AccessCodeEntry? {
        if (!RoleAccessPolicy.canGeneratePosCodes(activeRole.value, activeAgentPermissions.value)) {
            viewModelScope.launch {
                _userMessage.emit("عذراً، ليس لديك صلاحية إصدار أكواد الشفافية لنقاط البيع.")
            }
            return null
        }
        val netId = resolveCurrentNetworkId()
        val netName = resolveCurrentNetworkName()
        val entry = authManager.generateOrGetPosCode(
            partyId = partyId,
            partyName = partyName,
            partyPhone = partyPhone,
            partyEmail = partyEmail,
            networkId = netId,
            networkName = netName,
            forceNew = forceNew
        )
        _posCloudSyncStatusByCode.value = _posCloudSyncStatusByCode.value + (entry.code to "SYNCING")
        onGenerated(entry)
        viewModelScope.launch {
            val res = syncManager.syncAccessCodeToCloud(netId, entry)
            if (res.isSuccess) {
                _posCloudSyncStatusByCode.value = _posCloudSyncStatusByCode.value + (entry.code to "SYNCED")
                publishPosPortalSnapshotForParty(partyId)
                if (partyEmail.isNotBlank()) {
                    _userMessage.emit("☁️ تم تفعيل صلاحيات البريد ($partyEmail) سحابياً بنجاح")
                } else {
                    _userMessage.emit("☁️ تم تفعيل كود الشفافية (${entry.code}) سحابياً لنقطة البيع (${entry.partyName})")
                }
            } else {
                val reason = res.exceptionOrNull()?.message ?: "تعذر حفظ كود نقطة البيع سحابياً"
                _posCloudSyncStatusByCode.value = _posCloudSyncStatusByCode.value + (entry.code to "FAILED:$reason")
                _userMessage.emit("❌ خطأ في تفعيل السحابة: $reason")
            }
            onCloudSyncResult?.invoke(res)
        }
        return entry
    }

    fun setAccessCodeActive(code: String, isActive: Boolean) {
        if (!RoleAccessPolicy.canAccessTeamAndCodesManager(activeRole.value)) return
        val updated = authManager.setAccessCodeActive(code, isActive) ?: return
        val netId = resolveCurrentNetworkId()
        viewModelScope.launch {
            if (isActive) {
                syncManager.syncAccessCodeToCloud(netId, updated)
                _userMessage.emit("تم تفعيل الكود ${updated.code}")
            } else {
                syncManager.revokeAccessCodeInCloud(netId, updated.code, updated.email)
                _userMessage.emit("تم إيقاف الكود ${updated.code}")
            }
        }
    }

    fun deleteAccessCode(code: String) {
        if (!RoleAccessPolicy.canAccessTeamAndCodesManager(activeRole.value)) return
        val deleted = authManager.deleteAccessCode(code) ?: return
        val netId = resolveCurrentNetworkId()
        viewModelScope.launch {
            syncManager.revokeAccessCodeInCloud(netId, deleted.code, deleted.email)
            _userMessage.emit("تم حذف الكود ${deleted.code} نهائياً وإلغاء صلاحياته السحابية")
        }
    }

    fun syncAccessCodesWithCloud() {
        val netId = resolveCurrentNetworkId()
        viewModelScope.launch {
            val remote = syncManager.pullAllAccessCodes(netId)
            if (remote.isNotEmpty()) {
                authManager.mergeRemoteAccessCodes(remote)
            }
            // Push any local active codes to ensure cloud parity
            accessCodes.value.forEach { localEntry ->
                syncManager.syncAccessCodeToCloud(netId, localEntry)
            }
        }
    }

    fun loginWithAgentInviteCode(
        codeInput: String,
        nameOrPinInput: String,
        emailInput: String = "",
        onSuccess: (UserSession) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        viewModelScope.launch {
            val res = authManager.loginWithAgentInviteCode(
                codeInput = codeInput,
                nameOrPinInput = nameOrPinInput,
                emailInput = emailInput,
                cloudLookup = { cleanCode ->
                    syncManager.fetchAccessCodeFromCloud(netId, cleanCode)
                },
                cloudResultLookup = { cleanCode ->
                    syncManager.fetchAccessCodeResultFromCloud(netId, cleanCode)
                }
            )
            if (res.isSuccess) {
                val session = res.getOrThrow()
                authManager.buildCloudBindingForSession(session)?.let { binding ->
                    syncManager.bindUserEmailIdentityToCloud(binding)
                }
                syncPosOrdersAndTicketsWithCloud()
                _userMessage.emit("تم الدخول بوضع الوكيل الميداني: ${session.agentName ?: session.displayName}")
                onSuccess(session)
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر الدخول بكود الوكيل"
                _userMessage.emit(err)
                onError(err)
            }
        }
    }

    fun loginWithPosTransparencyCode(
        codeInput: String,
        emailInput: String = "",
        onSuccess: (UserSession) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        viewModelScope.launch {
            val res = authManager.loginWithPosTransparencyCode(
                codeInput = codeInput,
                emailInput = emailInput,
                cloudLookup = { cleanCode ->
                    syncManager.fetchAccessCodeFromCloud(netId, cleanCode)
                },
                cloudResultLookup = { cleanCode ->
                    syncManager.fetchAccessCodeResultFromCloud(netId, cleanCode)
                }
            )
            if (res.isSuccess) {
                val session = res.getOrThrow()
                authManager.buildCloudBindingForSession(session)?.let { binding ->
                    syncManager.bindUserEmailIdentityToCloud(binding)
                }
                val pid = session.boundPartyId
                if (!pid.isNullOrBlank()) {
                    loadStatementOfAccount(pid, AccountConstants.ACCOUNTS_RECEIVABLE, null, null)
                    syncPartyVerificationsWithCloud(pid)
                    syncPosOrdersAndTicketsWithCloud(pid)
                }
                _userMessage.emit("مرحباً بك في بوابة الشفافية الرقمية: ${session.boundPartyName ?: session.displayName}")
                onSuccess(session)
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر الدخول بكود نقطة البيع"
                _userMessage.emit(err)
                onError(err)
            }
        }
    }

    fun linkNewPosNetworkByCode(
        codeInput: String,
        onSuccess: (LinkedPosNetwork) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isLinkingPosNetwork.value = true
            try {
                val firebaseUid = runCatching {
                    if (com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                        com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
                    } else null
                }.getOrNull()?.trim().orEmpty()
                val effectiveUid = firebaseUid.ifBlank { currentUser.value?.uid.orEmpty() }

                when (val res = syncManager.linkPosNetworkByCode(effectiveUid, codeInput)) {
                    is com.example.data.sync.CloudResult.Found -> {
                        val link = res.value
                        authManager.upsertLinkedPosNetworkAndSwitch(link)
                        refreshActivePosNetworkData()
                        _userMessage.emit("✅ تم ربط شبكة (${link.networkName}) بنجاح")
                        onSuccess(link)
                    }
                    is com.example.data.sync.CloudResult.NotFound -> {
                        val err = "كود الشفافية غير موجود على الخادم. تأكد من كتابته أو اطلب من المالك/الوكيل إعادة المزامنة."
                        onError(err)
                    }
                    is com.example.data.sync.CloudResult.PermissionDenied -> {
                        val err = "تعذر التحقق من الكود بسبب صلاحيات السحابة. تأكد من اتصالك وأبلغ مالك الشبكة."
                        onError(err)
                    }
                    is com.example.data.sync.CloudResult.Offline -> {
                        val err = "لا يوجد اتصال بالإنترنت حالياً للتحقق من الكود على الخادم."
                        onError(err)
                    }
                    is com.example.data.sync.CloudResult.Failure -> {
                        onError(res.message)
                    }
                }
            } finally {
                _isLinkingPosNetwork.value = false
            }
        }
    }

    fun switchPosNetwork(link: LinkedPosNetwork) {
        authManager.switchActivePosNetwork(link)
        _cloudPortalSnapshot.value = null
        _currentPartyStatement.value = null
        refreshActivePosNetworkData()
    }

    fun refreshActivePosNetworkData() {
        viewModelScope.launch {
            val session = currentUser.value ?: return@launch
            if (session.role != AppUserRole.POS_MERCHANT) return@launch
            val firebaseUid = runCatching {
                if (com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                    com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
                } else null
            }.getOrNull()?.trim().orEmpty().ifBlank { session.uid }
            if (firebaseUid.isNotBlank()) {
                val remoteLinks = syncManager.fetchLinkedPosNetworks(firebaseUid)
                if (remoteLinks.isNotEmpty()) {
                    authManager.setLinkedPosNetworks(remoteLinks, preferredNetworkId = session.networkId)
                }
            }
            val updated = currentUser.value ?: return@launch
            val pid = updated.boundPartyId.orEmpty()
            if (pid.isNotBlank()) {
                loadStatementOfAccount(pid, AccountConstants.ACCOUNTS_RECEIVABLE, null, null)
                syncPartyVerificationsWithCloud(pid)
                syncPosOrdersAndTicketsWithCloud(pid)
                startSmartWalletRealtimeSync()
            }
        }
    }

    fun publishPosPortalSnapshotForParty(partyId: String) {
        if (partyId.isBlank()) return
        val role = activeRole.value
        if (role != AppUserRole.NETWORK_OWNER && role != AppUserRole.DISTRIBUTOR_AGENT) return
        val netId = resolveCurrentNetworkId()
        val netName = resolveCurrentNetworkName()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val party = db.partyDao().getPartyById(partyId) ?: return@runCatching
                val statement = statementOfAccountUseCase.generateStatement(
                    partyId = partyId,
                    controlAccountCode = AccountConstants.ACCOUNTS_RECEIVABLE,
                    startDateEpochDay = null,
                    endDateEpochDay = null
                )
                val docs = db.documentDao().getDocumentsByPartySync(partyId)
                val pkgs = db.cardPackageDao().getAllPackagesSync().filter { it.isActive }
                val snapshot = PosPortalSnapshot(
                    networkId = netId,
                    networkName = netName,
                    partyId = party.id,
                    partyName = party.name,
                    closingBalanceMinor = statement.closingBalanceMinor,
                    totalDebitMinor = statement.totalDebitMinor,
                    totalCreditMinor = statement.totalCreditMinor,
                    statementLines = statement.items.takeLast(80).map { item ->
                        PosPortalStatementLineDto(
                            entryId = item.entryId,
                            docId = item.docId,
                            entryDateEpochDay = item.entryDateEpochDay,
                            docType = item.docType,
                            docNumber = item.docNumber,
                            memo = item.memo,
                            baseDebitMinor = item.baseDebitMinor,
                            baseCreditMinor = item.baseCreditMinor,
                            origMinor = item.origMinor,
                            currency = item.currency,
                            runningBalanceMinor = item.runningBalanceMinor
                        )
                    },
                    documents = docs.sortedByDescending { it.createdAt }.take(60).map { doc ->
                        PosPortalDocumentDto(
                            docId = doc.id,
                            docType = doc.type,
                            docNumber = doc.docNumber,
                            docDateEpochDay = doc.dateEpochDay,
                            currency = doc.currency,
                            totalOrigMinor = doc.totalMinor,
                            totalBaseMinor = doc.totalBaseMinor,
                            status = doc.status,
                            memo = doc.notes
                        )
                    },
                    packages = pkgs.map { pkg ->
                        PosPortalPackageDto(
                            id = pkg.id,
                            name = pkg.name,
                            priceMinor = pkg.wholesalePriceMinor.takeIf { it > 0L } ?: pkg.retailPriceMinor,
                            currencyCode = CurrencyCode.FUNCTIONAL.name
                        )
                    },
                    updatedAtEpochMs = System.currentTimeMillis()
                )
                syncManager.publishPartyPortalSnapshot(netId, snapshot)
            }
        }
    }

    /**
     * Checks `users_by_email/{sanitizedEmail}` in Firestore for a returning user or binds a new session:
     * - If a bound profile is found in Firestore, automatically restores their role, networkId, and code!
     * - Otherwise creates a new Owner session or requests the Agent/POS code for first-time binding.
     */
    fun recoverOrBindEmailIdentity(
        email: String,
        displayName: String = "",
        selectedRole: AppUserRole? = null,
        onResult: (com.example.data.auth.EmailIdentityResolution) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val netIdHint = resolveCurrentNetworkId()
        val netNameHint = resolveCurrentNetworkName()
        val firebaseUidHint = runCatching {
            if (com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            } else ""
        }.getOrDefault("")
        viewModelScope.launch {
            val res = authManager.recoverOrBindSessionByEmail(
                email = email,
                displayName = displayName,
                selectedRole = selectedRole,
                networkIdHint = netIdHint,
                networkNameHint = netNameHint,
                cloudIdentityLookup = { cleanEmail ->
                    syncManager.fetchUserEmailIdentityFromCloud(cleanEmail)
                },
                cloudAccessCodeLookup = { netId, code ->
                    syncManager.fetchAccessCodeFromCloud(netId, code)
                },
                cloudIdentityResultLookup = { cleanEmail ->
                    syncManager.fetchUserEmailIdentityResultFromCloud(cleanEmail)
                },
                cloudAccessCodeResultLookup = { netId, code ->
                    syncManager.fetchAccessCodeResultFromCloud(netId, code)
                },
                authUidHint = firebaseUidHint
            )
            if (res.isSuccess) {
                val resolution = res.getOrThrow()
                when (resolution) {
                    is com.example.data.auth.EmailIdentityResolution.RestoredFromCloud -> {
                        syncManager.bindUserEmailIdentityToCloud(resolution.binding)
                        val s = resolution.session
                        if (s.role == AppUserRole.POS_MERCHANT) {
                            refreshActivePosNetworkData()
                        } else if (s.role == AppUserRole.NETWORK_OWNER) {
                            triggerInitialCloudSyncOnLogin(s)
                            syncPosOrdersAndTicketsWithCloud()
                        } else {
                            syncPosOrdersAndTicketsWithCloud()
                        }
                        _userMessage.emit("☁️ تم استرجاع هويتك السحابية تلقائياً (${s.role.badgeAr} • ${s.displayName})")
                    }
                    is com.example.data.auth.EmailIdentityResolution.NewOwnerSessionCreated -> {
                        syncManager.bindUserEmailIdentityToCloud(resolution.binding)
                        triggerInitialCloudSyncOnLogin(resolution.session)
                        _userMessage.emit("👑 تم ربط البريد الإلكتروني (${resolution.session.email}) بحساب مالك الشبكة")
                    }
                    is com.example.data.auth.EmailIdentityResolution.NewPosSessionCreated -> {
                        refreshActivePosNetworkData()
                        _userMessage.emit("🏪 تم تسجيل الدخول بنجاح لبوابة نقطة البيع (${resolution.session.email})")
                    }
                    is com.example.data.auth.EmailIdentityResolution.RequiresRoleCode -> {
                        // User needs to enter their AGT-XXXX code once to bind it to their email
                    }
                }
                onResult(resolution)
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر التحقق من البريد الإلكتروني"
                _userMessage.emit(err)
                onError(err)
            }
        }
    }

    /**
     * One-Tap Google Sign-In directly from the Splash Role Gateway, followed by automatic cloud profile recovery/binding.
     */
    fun signInWithGoogleForRoleGateway(
        context: android.content.Context,
        selectedRole: AppUserRole? = null,
        onResult: (com.example.data.auth.EmailIdentityResolution) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        pendingGatewayRole = selectedRole
        pendingGatewayOnResult = onResult
        pendingGatewayOnError = onError
        isPendingRoleGatewayGoogleSignIn = true
        viewModelScope.launch {
            try {
                val res = googleAuthManager.signInWithGoogleOneTap(context)
                if (res.isSuccess) {
                    isPendingRoleGatewayGoogleSignIn = false
                    val profile = res.getOrNull()
                    if (profile != null && profile.uid.isNotBlank()) {
                        recoverOrBindEmailIdentity(
                            email = profile.email,
                            displayName = profile.displayName,
                            selectedRole = selectedRole,
                            onResult = onResult,
                            onError = onError
                        )
                    } else {
                        onError("لم يتم العثور على جلسة FirebaseAuth صالحة بعد تسجيل دخول Google.")
                    }
                } else {
                    val err = res.exceptionOrNull()?.localizedMessage ?: "تعذر تسجيل الدخول بحساب Google عبر FirebaseAuth"
                    if (!err.contains("جاري فتح نافذة اختيار حساب Google")) {
                        isPendingRoleGatewayGoogleSignIn = false
                        onError(err)
                    }
                }
            } catch (e: Exception) {
                isPendingRoleGatewayGoogleSignIn = false
                val err = e.localizedMessage ?: "تعذر تسجيل الدخول بحساب Google عبر FirebaseAuth"
                onError(err)
            }
        }
    }

    fun completeOwnerOnboarding(
        email: String = "",
        displayName: String = "",
        onCompleted: (UserSession) -> Unit = {}
    ) {
        val session = authManager.completeOwnerOnboarding(
            email = email,
            displayName = displayName,
            networkId = resolveCurrentNetworkId(),
            networkName = resolveCurrentNetworkName()
        )
        viewModelScope.launch {
            authManager.buildCloudBindingForSession(session)?.let { binding ->
                syncManager.bindUserEmailIdentityToCloud(binding)
            }
        }
        onCompleted(session)
    }

    fun logoutAndReturnToRoleGateway(onLoggedOut: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                googleAuthManager.signOut()
                authManager.signOut()
                _userMessage.emit("تم تسجيل الخروج والعودة لبوابة اختيار الدور")
            } catch (e: Exception) {
                authManager.signOut()
            }
            onLoggedOut()
        }
    }

    fun previewRoleFromAccessCode(entry: AccessCodeEntry, onActivated: () -> Unit = {}) {
        val session = authManager.activateRoleSessionFromEntry(entry)
        if (session.role == AppUserRole.POS_MERCHANT && !session.boundPartyId.isNullOrBlank()) {
            loadStatementOfAccount(session.boundPartyId, AccountConstants.ACCOUNTS_RECEIVABLE, null, null)
        }
        viewModelScope.launch {
            _userMessage.emit("تم التبديل إلى وضع المعاينة: ${entry.role.badgeAr} (${session.displayName})")
        }
        onActivated()
    }

    fun switchToNetworkOwnerRole(onSwitched: () -> Unit = {}) {
        authManager.switchToNetworkOwnerRole()
        viewModelScope.launch {
            _userMessage.emit("تمت العودة إلى وضع مالك الشبكة (صلاحيات كاملة)")
        }
        onSwitched()
    }

    // --- Phase 2: Mutual Invoice & Receipt Verification (Digital Handshake) ---

    fun getDocumentVerificationStatus(documentId: String, partyId: String = ""): DocumentVerificationRecord {
        return authManager.getDocumentVerification(
            documentId = documentId,
            partyId = partyId,
            networkId = resolveCurrentNetworkId()
        )
    }

    fun confirmDocumentReceiptByPos(
        documentId: String,
        partyId: String,
        onConfirmed: (DocumentVerificationRecord) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val effectivePartyId = partyId.ifBlank { currentUser.value?.boundPartyId.orEmpty() }
        val record = authManager.confirmDocumentByPos(
            documentId = documentId,
            partyId = effectivePartyId,
            networkId = netId
        )
        onConfirmed(record)
        viewModelScope.launch {
            syncManager.syncDocumentVerificationToCloud(netId, effectivePartyId, record)
            _userMessage.emit("✅ تم تأكيد الاستلام والمطابقة الرقمية للمستند بنجاح")
        }
    }

    fun disputeDocumentByPos(
        documentId: String,
        partyId: String,
        disputeNote: String,
        onDisputed: (DocumentVerificationRecord) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val effectivePartyId = partyId.ifBlank { currentUser.value?.boundPartyId.orEmpty() }
        val record = authManager.disputeDocumentByPos(
            documentId = documentId,
            partyId = effectivePartyId,
            disputeNote = disputeNote,
            networkId = netId
        )
        onDisputed(record)
        viewModelScope.launch {
            syncManager.syncDocumentVerificationToCloud(netId, effectivePartyId, record)
            _userMessage.emit("⚠️ تم تسجيل الملاحظة / الاعتراض وإشعار إدارة الشبكة")
        }
    }

    fun syncPartyVerificationsWithCloud(partyId: String) {
        if (partyId.isBlank()) return
        val netId = resolveCurrentNetworkId()
        viewModelScope.launch {
            val remote = syncManager.pullPartyDocumentVerifications(netId, partyId)
            if (remote.isNotEmpty()) {
                authManager.mergeRemoteDocumentVerifications(remote)
            }
            // Push any local non-pending verifications for this party to cloud
            documentVerifications.value.values
                .filter { it.partyId == partyId && it.status != DocumentVerificationStatus.PENDING_POS_CONFIRMATION }
                .forEach { localRec ->
                    syncManager.syncDocumentVerificationToCloud(netId, partyId, localRec)
                }
        }
    }

    // --- Phase 3: In-App POS Restock Orders, Support Tickets & Owner/Distributor Inbox ---

    fun submitPosRestockOrder(
        partyId: String,
        partyName: String,
        items: List<PosRestockOrderItem>,
        note: String? = null,
        onSubmitted: (PosRestockOrder) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val effectivePartyId = partyId.ifBlank { currentUser.value?.boundPartyId.orEmpty() }
        val effectivePartyName = partyName.ifBlank {
            currentUser.value?.boundPartyName ?: currentUser.value?.displayName ?: "نقطة بيع"
        }
        try {
            val order = authManager.createPosRestockOrder(
                partyId = effectivePartyId,
                partyName = effectivePartyName,
                items = items,
                note = note,
                networkId = netId
            )
            onSubmitted(order)
            viewModelScope.launch {
                syncManager.syncPosRestockOrderToCloud(netId, order)
                val totalQty = items.sumOf { it.requestedQuantity }
                val senderUid = currentUser.value?.uid?.trim().orEmpty()
                if (netId.isNotBlank()) {
                    notificationRepository.sendNotification(
                        targetUid = netId,
                        notification = com.example.data.notifications.AppNotification(
                            recipientUid = netId,
                            senderUid = senderUid,
                            networkId = netId,
                            title = "طلب كروت جديد من $effectivePartyName",
                            body = "طلب رقم #${order.orderId} بإجمالي $totalQty كرت.${if (!note.isNullOrBlank()) " ملاحظة: $note" else ""}",
                            type = com.example.data.notifications.NotificationType.POS_ORDER.name,
                            deepLinkTarget = com.example.data.notifications.NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS,
                            referenceId = order.orderId
                        ),
                        dispatchLocallyIfSelf = true
                    )
                }
                _userMessage.emit("📦 تم إرسال طلب دفعة الكروت (#${order.orderId}) إلى إدارة الشبكة بنجاح")
            }
        } catch (e: Exception) {
            viewModelScope.launch {
                _userMessage.emit("تعذر إرسال الطلب: ${e.message}")
            }
        }
    }

    fun updatePosRestockOrderStatus(
        orderId: String,
        newStatus: RestockOrderStatus,
        handledBy: String? = null,
        onUpdated: (PosRestockOrder) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val actorName = handledBy?.takeIf { it.isNotBlank() }
            ?: currentUser.value?.agentName?.takeIf { it.isNotBlank() }
            ?: currentUser.value?.displayName?.takeIf { it.isNotBlank() }
            ?: activeRole.value.titleAr
        val updated = authManager.updatePosRestockOrderStatus(
            orderId = orderId,
            newStatus = newStatus,
            handledBy = actorName
        ) ?: return
        onUpdated(updated)
        viewModelScope.launch {
            syncManager.syncPosRestockOrderToCloud(netId, updated)
            if (newStatus == RestockOrderStatus.FULFILLED || newStatus == RestockOrderStatus.PREPARING) {
                val targetUid = updated.partyId.trim().ifBlank { netId }
                val senderUid = currentUser.value?.uid?.trim().orEmpty()
                val statusTitle = if (newStatus == RestockOrderStatus.FULFILLED) {
                    "تم اعتماد وتسليم طلب الكروت #${updated.orderId}"
                } else {
                    "جاري تجهيز طلب الكروت #${updated.orderId}"
                }
                notificationRepository.sendNotification(
                    targetUid = targetUid,
                    notification = com.example.data.notifications.AppNotification(
                        recipientUid = targetUid,
                        senderUid = senderUid,
                        networkId = netId,
                        title = statusTitle,
                        body = "تم تحديث حالة طلب (${updated.partyName}) بواسطة $actorName إلى: ${newStatus.labelAr}.",
                        type = com.example.data.notifications.NotificationType.VOUCHER_APPROVED.name,
                        deepLinkTarget = com.example.data.notifications.NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS,
                        referenceId = updated.orderId
                    ),
                    dispatchLocallyIfSelf = true
                )
            }
            _userMessage.emit("تم تحديث حالة الطلب (#${updated.orderId}) إلى: ${newStatus.badgeAr}")
        }
    }

    fun submitPosSupportTicket(
        partyId: String,
        partyName: String,
        category: TicketCategory,
        message: String,
        voucherCode: String? = null,
        onSubmitted: (PosSupportTicket) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val effectivePartyId = partyId.ifBlank { currentUser.value?.boundPartyId.orEmpty() }
        val effectivePartyName = partyName.ifBlank {
            currentUser.value?.boundPartyName ?: currentUser.value?.displayName ?: "نقطة بيع"
        }
        try {
            val ticket = authManager.createPosSupportTicket(
                partyId = effectivePartyId,
                partyName = effectivePartyName,
                category = category,
                message = message,
                voucherCode = voucherCode,
                networkId = netId
            )
            onSubmitted(ticket)
            viewModelScope.launch {
                syncManager.syncPosSupportTicketToCloud(netId, ticket)
                val senderUid = currentUser.value?.uid?.trim().orEmpty()
                if (netId.isNotBlank()) {
                    notificationRepository.sendNotification(
                        targetUid = netId,
                        notification = com.example.data.notifications.AppNotification(
                            recipientUid = netId,
                            senderUid = senderUid,
                            networkId = netId,
                            title = "بلاغ وشكوى جديدة من $effectivePartyName",
                            body = "${category.labelAr}: ${message.take(140)}",
                            type = com.example.data.notifications.NotificationType.COMPLAINT.name,
                            deepLinkTarget = com.example.data.notifications.NotificationChannels.DEEP_LINK_POS_INBOX_TICKETS,
                            referenceId = ticket.ticketId
                        ),
                        dispatchLocallyIfSelf = true
                    )
                }
                _userMessage.emit("💬 تم إرسال البلاغ (#${ticket.ticketId}) إلى إدارة الشبكة بنجاح")
            }
        } catch (e: Exception) {
            viewModelScope.launch {
                _userMessage.emit("تعذر إرسال البلاغ: ${e.message}")
            }
        }
    }

    fun updatePosSupportTicketStatus(
        ticketId: String,
        newStatus: TicketStatus,
        adminReply: String? = null,
        onUpdated: (PosSupportTicket) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val updated = authManager.updatePosSupportTicketStatus(
            ticketId = ticketId,
            newStatus = newStatus,
            adminReply = adminReply
        ) ?: return
        onUpdated(updated)
        viewModelScope.launch {
            syncManager.syncPosSupportTicketToCloud(netId, updated)
            _userMessage.emit("تم تحديث حالة البلاغ (#${updated.ticketId}) إلى: ${newStatus.badgeAr}")
        }
    }

    fun syncPosOrdersAndTicketsWithCloud(partyId: String? = null) {
        val netId = resolveCurrentNetworkId()
        viewModelScope.launch {
            val remoteOrders = syncManager.pullPosRestockOrders(netId, partyId)
            if (remoteOrders.isNotEmpty()) {
                authManager.mergeRemotePosRestockOrders(remoteOrders)
            }
            posRestockOrders.value
                .filter { partyId.isNullOrBlank() || it.partyId == partyId }
                .forEach { localOrder ->
                    syncManager.syncPosRestockOrderToCloud(netId, localOrder)
                }

            val remoteTickets = syncManager.pullPosSupportTickets(netId, partyId)
            if (remoteTickets.isNotEmpty()) {
                authManager.mergeRemotePosSupportTickets(remoteTickets)
            }
            posSupportTickets.value
                .filter { partyId.isNullOrBlank() || it.partyId == partyId }
                .forEach { localTicket ->
                    syncManager.syncPosSupportTicketToCloud(netId, localTicket)
                }
        }
    }

    // =========================================================================
    // SMART HIERARCHICAL VOUCHER WALLET & 1-TAP WHATSAPP DISPATCH
    // =========================================================================

    val walletVouchers: StateFlow<List<com.example.data.wallet.WalletVoucher>> = syncManager.walletVouchersFlow
    val voucherTransfers: StateFlow<List<com.example.data.wallet.VoucherTransferRecord>> = syncManager.voucherTransfersFlow

    private val _isWalletSyncing = MutableStateFlow(false)
    val isWalletSyncing: StateFlow<Boolean> = _isWalletSyncing.asStateFlow()

    private val _walletSyncError = MutableStateFlow<String?>(null)
    val walletSyncError: StateFlow<String?> = _walletSyncError.asStateFlow()

    fun resolveCurrentWalletHolderId(): String {
        val session = currentUser.value
        return when (activeRole.value) {
            AppUserRole.NETWORK_OWNER -> "ADMIN"
            AppUserRole.DISTRIBUTOR_AGENT -> {
                session?.agentId?.takeIf { it.isNotBlank() }
                    ?: session?.accessCode?.takeIf { it.isNotBlank() }
                    ?: "AGENT"
            }
            AppUserRole.POS_MERCHANT -> {
                session?.boundPartyId?.takeIf { it.isNotBlank() }.orEmpty()
            }
        }
    }

    fun resolveCurrentWalletHolderRole(): com.example.data.wallet.WalletHolderRole {
        return when (activeRole.value) {
            AppUserRole.NETWORK_OWNER -> com.example.data.wallet.WalletHolderRole.ADMIN
            AppUserRole.DISTRIBUTOR_AGENT -> com.example.data.wallet.WalletHolderRole.AGENT
            AppUserRole.POS_MERCHANT -> com.example.data.wallet.WalletHolderRole.POS
        }
    }

    fun resolveCurrentWalletHolderName(): String {
        val session = currentUser.value
        return when (activeRole.value) {
            AppUserRole.NETWORK_OWNER -> "خزينة المالك (${resolveCurrentNetworkName()})"
            AppUserRole.DISTRIBUTOR_AGENT -> session?.agentName?.takeIf { it.isNotBlank() }
                ?: session?.displayName?.takeIf { it.isNotBlank() }
                ?: "محفظة الوكيل"
            AppUserRole.POS_MERCHANT -> session?.boundPartyName?.takeIf { it.isNotBlank() }
                ?: session?.displayName?.takeIf { it.isNotBlank() }
                ?: "محفظة نقطة البيع"
        }
    }

    fun startSmartWalletRealtimeSync() {
        val session = currentUser.value
        if (activeRole.value == AppUserRole.POS_MERCHANT && session?.boundPartyId.isNullOrBlank()) {
            _walletSyncError.value = null
            return
        }
        val netId = resolveCurrentNetworkId()
        if (netId.isBlank() || (activeRole.value == AppUserRole.POS_MERCHANT && netId == "DEFAULT_ORG")) {
            return
        }
        syncManager.attachWalletRealtimeListeners(netId)
        viewModelScope.launch {
            _isWalletSyncing.value = true
            _walletSyncError.value = null
            val res = syncManager.refreshWalletVouchersFromCloud(netId)
            _isWalletSyncing.value = false
            if (res.isFailure) {
                _walletSyncError.value = res.exceptionOrNull()?.message ?: "تعذر تحديث المحفظة السحابية"
            }
        }
    }

    fun inspectVoucherCandidates(
        rawText: String,
        profileName: String,
        packageId: String,
        unitPrice: Long,
        onResult: (com.example.data.wallet.VoucherInspectionReport) -> Unit,
        onError: (String) -> Unit
    ) {
        val netId = resolveCurrentNetworkId()
        viewModelScope.launch {
            val res = syncManager.inspectVoucherCandidatesInCloud(
                networkId = netId,
                rawText = rawText,
                profileName = profileName,
                packageId = packageId,
                unitPrice = unitPrice
            )
            if (res.isSuccess) {
                onResult(res.getOrThrow())
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر فحص الكروت سحابياً"
                _userMessage.emit(err)
                onError(err)
            }
        }
    }

    fun saveVouchersBatchToVault(
        candidates: List<com.example.data.wallet.ParsedVoucherCandidate>,
        profileName: String,
        packageId: String,
        unitPrice: Long,
        onSuccess: (Int) -> Unit,
        onError: (String) -> Unit
    ) {
        val netId = resolveCurrentNetworkId()
        viewModelScope.launch {
            val res = syncManager.saveWalletVouchersBatchToCloud(
                networkId = netId,
                candidates = candidates,
                profileName = profileName,
                packageId = packageId,
                unitPrice = unitPrice
            )
            if (res.isSuccess) {
                val savedCount = res.getOrThrow()
                if (packageId.isNotBlank()) {
                    runCatching {
                        val today = getLocalNow().toEpochDay()
                        writer.receiveCardStock(
                            packageId = packageId,
                            quantity = savedCount,
                            dateEpochDay = today,
                            notes = "تغذية خزينة الكروت السحابية ($profileName)"
                        )
                    }
                }
                _userMessage.emit("✅ تم حفظ $savedCount كرت ($profileName) في الخزينة السحابية بنجاح")
                onSuccess(savedCount)
            } else {
                val err = res.exceptionOrNull()?.message ?: "فشل حفظ الكروت في الخزينة السحابية"
                _userMessage.emit(err)
                onError(err)
            }
        }
    }

    fun distributeVouchersToHolder(
        toHolderId: String,
        toHolderName: String,
        toHolderRole: com.example.data.wallet.WalletHolderRole,
        partyId: String?,
        packageId: String,
        profileName: String,
        unitPrice: Long,
        quantity: Int,
        paymentMode: com.example.data.wallet.VoucherTransferPaymentMode,
        treasuryId: String = "TR_MAIN_YER",
        onSuccess: (com.example.data.wallet.VoucherTransferRecord) -> Unit,
        onError: (String) -> Unit
    ) {
        val netId = resolveCurrentNetworkId()
        val fromHolderId = resolveCurrentWalletHolderId()
        val fromHolderName = resolveCurrentWalletHolderName()
        val fromHolderRole = resolveCurrentWalletHolderRole()

        viewModelScope.launch {
            val matchedPkg = runCatching {
                val allPkgs = db.cardPackageDao().getAllPackagesSync()
                allPkgs.firstOrNull { packageId.isNotBlank() && it.id == packageId }
                    ?: allPkgs.firstOrNull { it.name.equals(profileName.trim(), ignoreCase = true) }
            }.getOrNull()
            val effectiveAccountingUnitPriceMinor = matchedPkg?.wholesalePriceMinor?.takeIf { it > 0L }
                ?: matchedPkg?.retailPriceMinor?.takeIf { it > 0L }
                ?: (unitPrice * 100L)
            val effectiveTransferUnitPrice = (effectiveAccountingUnitPriceMinor / 100L).takeIf { it > 0L } ?: unitPrice

            val res = syncManager.distributeWalletVouchersInCloud(
                networkId = netId,
                fromHolderId = fromHolderId,
                fromHolderName = fromHolderName,
                fromHolderRole = fromHolderRole,
                toHolderId = toHolderId,
                toHolderName = toHolderName,
                toHolderRole = toHolderRole,
                partyId = partyId,
                packageId = matchedPkg?.id ?: packageId,
                profileName = profileName,
                unitPrice = effectiveTransferUnitPrice,
                quantity = quantity,
                paymentMode = paymentMode
            )
            if (res.isSuccess) {
                val record = res.getOrThrow()
                // Link transfer with IFRS accounting ledger & party statement if effectiveAccountingUnitPriceMinor > 0
                if (effectiveAccountingUnitPriceMinor > 0L) {
                    runCatching {
                        val now = getLocalNow()
                        val fiscalYear = now.year
                        val today = now.toEpochDay()

                        // Resolve or create local PartyEntity for accounting statement
                        val allLocalParties = db.partyDao().getAllPartiesSync()
                        var targetParty = allLocalParties.firstOrNull { p ->
                            (!partyId.isNullOrBlank() && p.id == partyId) ||
                                p.id == toHolderId ||
                                p.name.trim().equals(toHolderName.trim(), ignoreCase = true)
                        }
                        if (targetParty == null) {
                            val newParty = PartyEntity(
                                id = partyId?.takeIf { it.isNotBlank() } ?: UuidUtils.newTimeOrderedId(),
                                name = toHolderName.trim().ifBlank { "مستلم محفظة كروت" },
                                isCustomer = true,
                                createdAt = System.currentTimeMillis()
                            )
                            db.partyDao().insertParty(newParty)
                            targetParty = newParty
                        }

                        val resolvedPkgId = matchedPkg?.id ?: packageId
                        val unitPriceMinor = effectiveAccountingUnitPriceMinor
                        val totalMinor = Math.multiplyExact(unitPriceMinor, quantity.toLong())
                        val hasLocalPackageStock = if (resolvedPkgId.isNotBlank()) {
                            db.cardPackageDao().getStockBalance(resolvedPkgId) >= quantity
                        } else false

                        val itemSpec = SalesItemSpec(
                            description = "تغذية محفظة كروت ($profileName) - ${toHolderName}",
                            quantity = quantity,
                            unitPriceMinor = unitPriceMinor,
                            packageId = if (hasLocalPackageStock) resolvedPkgId else null
                        )

                        val doc = writer.postSalesInvoice(
                            partyId = targetParty.id,
                            fiscalYear = fiscalYear,
                            dateEpochDay = today,
                            currency = CurrencyCode.YER,
                            exchangeRate = ExchangeRate.parity(CurrencyCode.YER),
                            cardItems = if (hasLocalPackageStock) listOf(itemSpec) else emptyList(),
                            serviceItems = if (!hasLocalPackageStock) listOf(itemSpec) else emptyList(),
                            notes = "تحويل محفظة كروت رقم #${record.transferId} (${paymentMode.labelAr})",
                            idempotencyKey = "wallet_transfer_${record.transferId}_inv"
                        )

                        if (paymentMode == com.example.data.wallet.VoucherTransferPaymentMode.CASH) {
                            writer.postCustomerReceipt(
                                partyId = targetParty.id,
                                treasuryId = treasuryId,
                                fiscalYear = fiscalYear,
                                dateEpochDay = today,
                                amountOrigMinor = totalMinor,
                                currency = CurrencyCode.YER,
                                exchangeRate = ExchangeRate.parity(CurrencyCode.YER),
                                allocations = listOf(InvoiceAllocationSpec(doc.id, totalMinor)),
                                notes = "سداد نقدي لتغذية محفظة الكروت #${record.transferId}",
                                idempotencyKey = "wallet_transfer_${record.transferId}_rcv"
                            )
                        }
                        refreshDashboard()
                        publishPosPortalSnapshotForParty(targetParty.id)
                    }.onFailure { ledgerErr ->
                        android.util.Log.w("AppViewModel", "Ledger link on voucher transfer warning: ${ledgerErr.message}")
                    }
                }
                val senderUid = currentUser.value?.uid?.trim().orEmpty()
                val recipientUid = toHolderId.trim().ifBlank { partyId?.trim().orEmpty() }.ifBlank { netId }
                if (recipientUid.isNotBlank()) {
                    notificationRepository.sendNotification(
                        targetUid = recipientUid,
                        notification = com.example.data.notifications.AppNotification(
                            recipientUid = recipientUid,
                            senderUid = senderUid,
                            networkId = netId,
                            title = "تم إيداع $quantity كرت في محفظتك",
                            body = "تم اعتماد وتحويل $quantity كرت من باقة ($profileName) إلى محفظة ($toHolderName) بنجاح.",
                            type = com.example.data.notifications.NotificationType.VOUCHER_APPROVED.name,
                            deepLinkTarget = com.example.data.notifications.NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS,
                            referenceId = record.transferId
                        ),
                        dispatchLocallyIfSelf = true
                    )
                }
                checkLowStockNotifications()
                com.example.data.analytics.AnalyticsTracker.logPosVoucherTransferred(
                    context = getApplication(),
                    quantity = quantity
                )
                _userMessage.emit("🔄 تم تحويل $quantity كرت ($profileName) إلى محفظة ($toHolderName) بنجاح")
                onSuccess(record)
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر تحويل الكروت إلى المحفظة"
                _userMessage.emit(err)
                onError(err)
            }
        }
    }

    /**
     * Post-Injection Digital Wallet Workflow for Quick Card Generator:
     * 1. Receives a batch that has already been injected into the MikroTik router (`addBatchStockToInventory` completed).
     * 2. Saves the generated vouchers in a single batch (`Firestore WriteBatch`) to `wallet_vouchers` with the target
     *    recipient (`ADMIN` vault, `AGENT` wallet, or `POS` wallet), using the local offline retry queue if internet drops.
     * 3. If the target recipient is an Agent (`AGENT`) or POS (`POS`), fetches `wholesalePriceMinor` of the selected
     *    package from Room (`cardPackageDao`), calculates `quantity * wholesalePriceMinor`, and posts an automatic
     *    IFRS accounting entry (`postSalesInvoice` + `postCustomerReceipt` if `CASH`, or Accounts Receivable debt if `CREDIT`).
     */
    fun completeInjectedBatchToDigitalWallet(
        batch: com.example.data.card.CardBatch,
        stockPackageId: String,
        recipientHolderId: String,
        recipientHolderName: String,
        recipientHolderRole: com.example.data.wallet.WalletHolderRole,
        recipientPartyId: String? = null,
        recipientPhone: String = "",
        paymentMode: com.example.data.wallet.VoucherTransferPaymentMode = com.example.data.wallet.VoucherTransferPaymentMode.CREDIT,
        treasuryId: String = "TR_MAIN_YER",
        onSuccess: (com.example.data.wallet.DigitalWalletGenerationSummary) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        viewModelScope.launch {
            try {
                val allPkgs = db.cardPackageDao().getAllPackagesSync()
                val targetPackageName = batch.templateSnapshot.targetPackageName
                    .ifBlank { batch.templateSnapshot.name.ifBlank { batch.profileName } }
                val matchedPkg = allPkgs.firstOrNull { stockPackageId.isNotBlank() && it.id == stockPackageId }
                    ?: allPkgs.firstOrNull { !batch.inventoryPackageId.isNullOrBlank() && it.id == batch.inventoryPackageId }
                    ?: allPkgs.firstOrNull { it.name.equals(targetPackageName, ignoreCase = true) }
                    ?: allPkgs.firstOrNull { it.durationOrQuota.contains(batch.profileName, ignoreCase = true) }

                val resolvedPackageId = matchedPkg?.id ?: stockPackageId.ifBlank { batch.inventoryPackageId.orEmpty() }
                val resolvedPackageName = matchedPkg?.name ?: targetPackageName

                val plan = batch.getEffectivePlan()
                val parsedTemplatePriceMinor = batch.templateSnapshot.priceText
                    .filter { it in '0'..'9' }
                    .toLongOrNull()
                    ?.times(100L) ?: 0L

                val retailPriceMinor = matchedPkg?.retailPriceMinor?.takeIf { it > 0L }
                    ?: plan.retailPriceMinor.takeIf { it > 0L }
                    ?: parsedTemplatePriceMinor
                val retailUnitPriceMajor = retailPriceMinor / 100L

                val wholesalePriceMinor = matchedPkg?.wholesalePriceMinor?.takeIf { it > 0L }
                    ?: plan.wholesalePriceMinor.takeIf { it > 0L }
                    ?: retailPriceMinor
                val wholesaleUnitPriceMajor = wholesalePriceMinor / 100L

                val injectedCards = if (batch.injectedCardIds.isNotEmpty()) {
                    val injectedSet = batch.injectedCardIds.toSet()
                    batch.cards.filter { it.id in injectedSet }.ifEmpty { batch.cards }
                } else {
                    batch.cards
                }
                if (injectedCards.isNotEmpty()) {
                    com.example.data.analytics.AnalyticsTracker.logVouchersGenerated(
                        context = getApplication(),
                        quantity = injectedCards.size
                    )
                }

                val candidates = injectedCards.mapIndexed { idx, card ->
                    com.example.data.wallet.ParsedVoucherCandidate(
                        code = card.username.trim(),
                        password = if (card.password.trim() == card.username.trim()) "" else card.password.trim(),
                        lineIndex = idx + 1
                    )
                }

                if (candidates.isEmpty()) {
                    val err = "لا توجد كروت مولّدة في الدفعة لحفظها في المحفظة"
                    _userMessage.emit(err)
                    onError(err)
                    return@launch
                }

                val isOwnerVault = recipientHolderRole == com.example.data.wallet.WalletHolderRole.ADMIN
                val isPosRecipient = recipientHolderRole == com.example.data.wallet.WalletHolderRole.POS
                val resolvedPosPartyId = recipientPartyId?.trim()?.takeIf { it.isNotBlank() }
                    ?: recipientHolderId.trim().takeIf { it.isNotBlank() && !it.startsWith("POS-", ignoreCase = true) && !it.equals("POS", ignoreCase = true) }
                val cleanRecipientId = when {
                    isOwnerVault -> "ADMIN"
                    isPosRecipient -> resolvedPosPartyId.orEmpty()
                    else -> recipientHolderId.trim().ifBlank { resolvedPosPartyId.orEmpty() }.ifBlank { "AGENT" }
                }
                if (isPosRecipient && cleanRecipientId.isBlank()) {
                    val err = "يرجى اختيار نقطة بيع مرتبطة بطرف مالي صالح قبل التوليد للمحفظة"
                    _userMessage.emit(err)
                    onError(err)
                    return@launch
                }
                val cleanRecipientName = if (isOwnerVault) {
                    "خزينة المالك الرئيسية"
                } else {
                    recipientHolderName.trim().ifBlank { "محفظة مستلم" }
                }

                val quantity = candidates.size
                val totalWholesaleMinor = Math.multiplyExact(wholesalePriceMinor, quantity.toLong())

                val transferRecord = if (!isOwnerVault) {
                    com.example.data.wallet.VoucherTransferRecord(
                        networkId = netId,
                        fromHolderId = "ADMIN",
                        fromHolderName = resolveCurrentWalletHolderName(),
                        fromHolderRole = com.example.data.wallet.WalletHolderRole.ADMIN,
                        toHolderId = cleanRecipientId,
                        toHolderName = cleanRecipientName,
                        toHolderRole = recipientHolderRole,
                        partyId = if (isPosRecipient) cleanRecipientId else recipientPartyId,
                        packageId = resolvedPackageId,
                        profileName = batch.profileName,
                        unitPrice = wholesaleUnitPriceMajor,
                        unitPriceMinor = wholesalePriceMinor,
                        quantity = quantity,
                        totalAmountMinor = totalWholesaleMinor,
                        paymentMode = paymentMode,
                        createdAt = System.currentTimeMillis()
                    )
                } else null

                val saveRes = syncManager.saveWalletVouchersBatchToCloud(
                    networkId = netId,
                    candidates = candidates,
                    profileName = batch.profileName,
                    packageId = resolvedPackageId,
                    unitPrice = retailUnitPriceMajor,
                    holderId = cleanRecipientId,
                    holderName = cleanRecipientName,
                    holderRole = recipientHolderRole,
                    partyId = if (isPosRecipient) cleanRecipientId else recipientPartyId,
                    transferRecord = transferRecord,
                    enqueueOnOfflineFailure = true
                )

                if (saveRes.isFailure) {
                    val err = saveRes.exceptionOrNull()?.message ?: "تعذر حفظ الكروت في المحفظة الرقمية"
                    _userMessage.emit(err)
                    onError(err)
                    return@launch
                }

                val queuedOffline = syncManager.lastWalletSaveQueuedOffline

                // Ensure RECEIVE stock movement exists if batch wasn't marked stock-added yet
                if (!batch.isStockAdded && resolvedPackageId.isNotBlank()) {
                    runCatching {
                        val stockDocId = "CARD_BATCH_INJECTION:${batch.id}"
                        val existingMovement = db.cardPackageDao().getStockMovementByDocId(stockDocId)
                        if (existingMovement == null) {
                            val today = getLocalNow().toEpochDay()
                            writer.receiveCardStock(
                                packageId = resolvedPackageId,
                                quantity = quantity,
                                dateEpochDay = today,
                                notes = "توليد وحقن دفعة كروت رقمية #${batch.batchNumber} (${batch.profileName})"
                            )
                        }
                    }
                }

                var postedDocNumber: Long? = null

                // If recipient is an Agent or POS, post automatic IFRS accounting entry at Wholesale Price
                if (!isOwnerVault && wholesalePriceMinor > 0L) {
                    val now = getLocalNow()
                    val fiscalYear = now.year
                    val today = now.toEpochDay()

                    val allLocalParties = db.partyDao().getAllPartiesSync()
                    var targetParty = allLocalParties.firstOrNull { p ->
                        (!recipientPartyId.isNullOrBlank() && p.id == recipientPartyId) ||
                            p.id == cleanRecipientId ||
                            p.name.trim().equals(cleanRecipientName, ignoreCase = true)
                    }
                    if (targetParty == null) {
                        val newParty = PartyEntity(
                            id = recipientPartyId?.takeIf { it.isNotBlank() } ?: UuidUtils.newTimeOrderedId(),
                            name = cleanRecipientName,
                            phone = recipientPhone.trim(),
                            isCustomer = true,
                            createdAt = System.currentTimeMillis()
                        )
                        db.partyDao().insertParty(newParty)
                        targetParty = newParty
                    }

                    val hasLocalPackageStock = if (resolvedPackageId.isNotBlank()) {
                        db.cardPackageDao().getStockBalance(resolvedPackageId) >= quantity
                    } else false

                    val itemSpec = SalesItemSpec(
                        description = "توليد وتغذية محفظة رقمية ($resolvedPackageName / ${batch.profileName}) - $cleanRecipientName",
                        quantity = quantity,
                        unitPriceMinor = wholesalePriceMinor,
                        packageId = if (hasLocalPackageStock) resolvedPackageId else null
                    )

                    val doc = writer.postSalesInvoice(
                        partyId = targetParty.id,
                        fiscalYear = fiscalYear,
                        dateEpochDay = today,
                        currency = CurrencyCode.YER,
                        exchangeRate = ExchangeRate.parity(CurrencyCode.YER),
                        cardItems = if (hasLocalPackageStock) listOf(itemSpec) else emptyList(),
                        serviceItems = if (!hasLocalPackageStock) listOf(itemSpec) else emptyList(),
                        notes = "توليد كروت رقمية للمحفظة دفعة #${batch.batchNumber} بسعر الجملة (${paymentMode.labelAr})",
                        idempotencyKey = "wallet_batch_${batch.id}_inv"
                    )
                    postedDocNumber = doc.docNumber

                    if (paymentMode == com.example.data.wallet.VoucherTransferPaymentMode.CASH && totalWholesaleMinor > 0L) {
                        writer.postCustomerReceipt(
                            partyId = targetParty.id,
                            treasuryId = treasuryId,
                            fiscalYear = fiscalYear,
                            dateEpochDay = today,
                            amountOrigMinor = totalWholesaleMinor,
                            currency = CurrencyCode.YER,
                            exchangeRate = ExchangeRate.parity(CurrencyCode.YER),
                            allocations = listOf(InvoiceAllocationSpec(doc.id, totalWholesaleMinor)),
                            notes = "تحصيل نقدي فوري لتغذية المحفظة الرقمية دفعة #${batch.batchNumber}",
                            idempotencyKey = "wallet_batch_${batch.id}_rcv"
                        )
                    }
                }

                refreshDashboard()
                if (!isOwnerVault) {
                    publishPosPortalSnapshotForParty(recipientPartyId?.takeIf { it.isNotBlank() } ?: cleanRecipientId)
                }

                val summary = com.example.data.wallet.DigitalWalletGenerationSummary(
                    batchId = batch.id,
                    quantity = quantity,
                    packageId = resolvedPackageId,
                    packageName = resolvedPackageName,
                    profileName = batch.profileName,
                    recipientId = cleanRecipientId,
                    recipientName = cleanRecipientName,
                    recipientRole = recipientHolderRole,
                    recipientPhone = recipientPhone.trim(),
                    retailUnitPriceMinor = retailPriceMinor,
                    wholesaleUnitPriceMinor = wholesalePriceMinor,
                    totalWholesaleAmountMinor = if (isOwnerVault) 0L else totalWholesaleMinor,
                    paymentMode = paymentMode,
                    isQueuedOffline = queuedOffline,
                    accountingDocNumber = postedDocNumber
                )

                _userMessage.emit(
                    if (queuedOffline) {
                        "✅ تم حقن $quantity كرت في الميكروتك وحفظها في طابور المزامنة المحلي لمحفظة ($cleanRecipientName)"
                    } else {
                        "✅ تم حقن $quantity كرت في الميكروتك وإيداعها في محفظة ($cleanRecipientName) بنجاح"
                    }
                )
                onSuccess(summary)
            } catch (e: Exception) {
                val err = "تعذر إتمام إيداع الدفعة في المحفظة الرقمية أو القيد المحاسبي: ${e.message}"
                _userMessage.emit(err)
                onError(err)
            }
        }
    }

    fun sellAndDispatchVoucherViaWhatsApp(
        context: Context,
        profileName: String,
        packageId: String = "",
        customerPhone: String = "",
        onSold: (com.example.data.wallet.WalletVoucher, String) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val sellerId = resolveCurrentWalletHolderId()
        val sellerName = resolveCurrentWalletHolderName()
        if (sellerId.isBlank()) {
            val err = "يرجى ربط حساب نقطة البيع بالشبكة عبر كود الشفافية أولاً لتفعيل المحفظة"
            viewModelScope.launch { _userMessage.emit(err) }
            onError(err)
            return
        }

        viewModelScope.launch {
            val res = syncManager.popAndSellVoucherAtomically(
                networkId = netId,
                sellerHolderId = sellerId,
                sellerName = sellerName,
                profileName = profileName,
                packageId = packageId,
                customerPhone = customerPhone
            )
            handleVoucherSaleResult(
                context = context,
                res = res,
                customerPhone = customerPhone,
                onSold = onSold,
                onError = onError
            )
        }
    }

    fun sellSpecificVoucherViaWhatsApp(
        context: Context,
        voucherId: String,
        customerPhone: String = "",
        onSold: (com.example.data.wallet.WalletVoucher, String) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val sellerId = resolveCurrentWalletHolderId()
        val sellerName = resolveCurrentWalletHolderName()
        if (sellerId.isBlank()) {
            val err = "يرجى ربط حساب نقطة البيع بالشبكة عبر كود الشفافية أولاً لتفعيل المحفظة"
            viewModelScope.launch { _userMessage.emit(err) }
            onError(err)
            return
        }

        viewModelScope.launch {
            val res = syncManager.popAndSellSpecificVoucherAtomically(
                networkId = netId,
                voucherId = voucherId,
                sellerHolderId = sellerId,
                sellerName = sellerName,
                customerPhone = customerPhone
            )
            handleVoucherSaleResult(
                context = context,
                res = res,
                customerPhone = customerPhone,
                onSold = onSold,
                onError = onError
            )
        }
    }

    private suspend fun handleVoucherSaleResult(
        context: Context,
        res: Result<com.example.data.wallet.WalletVoucher>,
        customerPhone: String,
        onSold: (com.example.data.wallet.WalletVoucher, String) -> Unit,
        onError: (String) -> Unit
    ) {
        val netConfig = networkRepository.config.value
        val netName = resolveCurrentNetworkName()
        if (res.isSuccess) {
            val soldVoucher = res.getOrThrow()
            runCatching {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                val clip = android.content.ClipData.newPlainText("Voucher Code", soldVoucher.code)
                clipboard?.setPrimaryClip(clip)
            }

            val message = com.example.data.wallet.SmartVoucherParser.buildWhatsAppVoucherMessage(
                voucher = soldVoucher,
                networkName = netName,
                hotspotDomain = netConfig.hotspotDomain,
                supportPhone = netConfig.supportPhone
            )

            runCatching {
                com.example.util.WhatsAppDispatcher.sendTextMessage(
                    context = context,
                    phoneNumber = customerPhone,
                    message = message
                )
            }

            _userMessage.emit("✅ تم بيع الكرت (${soldVoucher.code}) ونسخه للحافظة وفتح واتساب")
            onSold(soldVoucher, message)
        } else {
            val err = res.exceptionOrNull()?.message ?: "فشل سحب الكرت من المحفظة السحابية"
            _userMessage.emit(err)
            onError(err)
        }
    }

    private val _smartEngineerState = MutableStateFlow(SmartEngineerUiState())
    val smartEngineerState: StateFlow<SmartEngineerUiState> = _smartEngineerState.asStateFlow()

    private fun buildSmartEngineerService(): com.example.data.network.MikrotikSmartEngineerService? {
        val active = activeRouterProfile.value ?: return null
        val client = com.example.data.network.MikrotikApiClient(
            host = active.host,
            apiPort = active.apiPort,
            httpPort = active.webPort,
            username = active.username,
            password = active.password
        )
        return com.example.data.network.MikrotikSmartEngineerService(client)
    }

    fun runSmartEngineerHealthAudit() {
        val service = buildSmartEngineerService()
        if (service == null) {
            _smartEngineerState.value = _smartEngineerState.value.copy(
                isAuditing = false,
                errorMessage = "لا يوجد راوتر نشط متصل. يرجى تسجيل الدخول إلى الراوتر أولاً من بوابة الراوترات."
            )
            return
        }
        if (_smartEngineerState.value.isBusy) return
        _smartEngineerState.value = _smartEngineerState.value.copy(
            isAuditing = true,
            errorMessage = null,
            statusMessage = "جاري فحص صحة الراوتر وقراءة البيانات الحقيقية..."
        )
        viewModelScope.launch {
            val result = service.runHealthAudit()
            result.fold(
                onSuccess = { (report, interfaces) ->
                    val auditLog = com.example.data.network.SmartEngineerExecutionLogEntry(
                        id = java.util.UUID.randomUUID().toString(),
                        timestampMillis = System.currentTimeMillis(),
                        toolTitle = "فحص صحة الشبكة الشامل",
                        commandText = "/system/resource/print & /ip/hotspot/user/print & /system/ntp/client/print & /ip/service/print",
                        success = true,
                        messageAr = "اكتمل الفحص (${report.majorVersion.labelAr}): CPU ${report.cpuLoadPercent}%، كروت عالقة ${report.exhaustedHotspotUsersCount}، منافذ مفتوحة ${report.insecureEnabledServices.size}."
                    )
                    _smartEngineerState.value = _smartEngineerState.value.copy(
                        isAuditing = false,
                        auditReport = report,
                        routerInterfaces = interfaces,
                        executionLogs = (listOf(auditLog) + _smartEngineerState.value.executionLogs).take(60),
                        statusMessage = "تم تحديث تقرير صحة الشبكة (${report.routerOsVersionRaw})",
                        errorMessage = null
                    )
                },
                onFailure = { err ->
                    val errMsg = err.message ?: "تعذر قراءة بيانات الصحة من الراوتر"
                    val failLog = com.example.data.network.SmartEngineerExecutionLogEntry(
                        id = java.util.UUID.randomUUID().toString(),
                        timestampMillis = System.currentTimeMillis(),
                        toolTitle = "فحص صحة الشبكة الشامل",
                        commandText = "/system/resource/print",
                        success = false,
                        messageAr = errMsg
                    )
                    _smartEngineerState.value = _smartEngineerState.value.copy(
                        isAuditing = false,
                        executionLogs = (listOf(failLog) + _smartEngineerState.value.executionLogs).take(60),
                        errorMessage = errMsg,
                        statusMessage = null
                    )
                }
            )
        }
    }

    fun executeSelectedSmartEngineerFixes(
        selectedActions: Set<com.example.data.network.SafeFixActionType>
    ) {
        val currentReport = _smartEngineerState.value.auditReport ?: return
        if (selectedActions.isEmpty()) return
        val service = buildSmartEngineerService()
        if (service == null) {
            _smartEngineerState.value = _smartEngineerState.value.copy(
                errorMessage = "لا يوجد راوتر نشط متصل لتنفيذ الإجراءات المحددة."
            )
            return
        }
        if (_smartEngineerState.value.isBusy) return
        _smartEngineerState.value = _smartEngineerState.value.copy(
            isAutoFixing = true,
            errorMessage = null,
            statusMessage = "جاري تنفيذ الإجراءات الآمنة المحددة على الراوتر..."
        )
        viewModelScope.launch {
            val result = service.executeSelectedFixes(currentReport, selectedActions)
            result.fold(
                onSuccess = { (updatedAudit, newLogs) ->
                    val allSucceeded = newLogs.all { it.success }
                    val msg = if (allSucceeded) {
                        "تم تنفيذ الإجراءات المحددة وتحديث تقرير الراوتر بنجاح"
                    } else {
                        "تم تنفيذ الإجراءات مع وجود ملاحظات؛ راجع سجل التنفيذ"
                    }
                    _smartEngineerState.value = _smartEngineerState.value.copy(
                        isAutoFixing = false,
                        auditReport = updatedAudit,
                        executionLogs = (newLogs.reversed() + _smartEngineerState.value.executionLogs).take(60),
                        statusMessage = msg,
                        errorMessage = if (allSucceeded) null else msg
                    )
                    _userMessage.emit(msg)
                },
                onFailure = { err ->
                    val errMsg = err.message ?: "فشل تنفيذ الإجراءات المحددة على الراوتر"
                    val failLog = com.example.data.network.SmartEngineerExecutionLogEntry(
                        id = java.util.UUID.randomUUID().toString(),
                        timestampMillis = System.currentTimeMillis(),
                        toolTitle = "تنفيذ الإجراءات الآمنة المحددة",
                        commandText = selectedActions.joinToString(",") { it.name },
                        success = false,
                        messageAr = errMsg
                    )
                    _smartEngineerState.value = _smartEngineerState.value.copy(
                        isAutoFixing = false,
                        executionLogs = (listOf(failLog) + _smartEngineerState.value.executionLogs).take(60),
                        errorMessage = errMsg,
                        statusMessage = null
                    )
                    _userMessage.emit(errMsg)
                }
            )
        }
    }

    fun executeSmartEngineerTool(
        tool: com.example.data.network.SmartEngineerToolType,
        wan1: String? = null,
        wan2: String? = null
    ) {
        val service = buildSmartEngineerService()
        if (service == null) {
            _smartEngineerState.value = _smartEngineerState.value.copy(
                errorMessage = "لا يوجد راوتر نشط متصل لتنفيذ (${tool.titleAr})."
            )
            return
        }
        if (_smartEngineerState.value.isBusy) return
        _smartEngineerState.value = _smartEngineerState.value.copy(
            runningTool = tool,
            errorMessage = null,
            statusMessage = "جاري تنفيذ: ${tool.titleAr}..."
        )
        viewModelScope.launch {
            val result = service.executeTool(tool = tool, wan1 = wan1, wan2 = wan2)
            result.fold(
                onSuccess = { exec ->
                    _smartEngineerState.value = _smartEngineerState.value.copy(
                        runningTool = null,
                        auditReport = exec.updatedAudit ?: _smartEngineerState.value.auditReport,
                        executionLogs = (exec.logs.reversed() + _smartEngineerState.value.executionLogs).take(60),
                        statusMessage = exec.summaryAr,
                        errorMessage = if (exec.success) null else exec.summaryAr
                    )
                    _userMessage.emit(exec.summaryAr)
                },
                onFailure = { err ->
                    val errMsg = err.message ?: "تعذر تنفيذ (${tool.titleAr})"
                    val failLog = com.example.data.network.SmartEngineerExecutionLogEntry(
                        id = java.util.UUID.randomUUID().toString(),
                        timestampMillis = System.currentTimeMillis(),
                        toolTitle = tool.titleAr,
                        commandText = tool.subtitleEn,
                        success = false,
                        messageAr = errMsg
                    )
                    _smartEngineerState.value = _smartEngineerState.value.copy(
                        runningTool = null,
                        executionLogs = (listOf(failLog) + _smartEngineerState.value.executionLogs).take(60),
                        errorMessage = errMsg,
                        statusMessage = null
                    )
                    _userMessage.emit(errMsg)
                }
            )
        }
    }

    fun clearSmartEngineerExecutionLogs() {
        _smartEngineerState.value = _smartEngineerState.value.copy(
            executionLogs = emptyList(),
            statusMessage = null,
            errorMessage = null
        )
    }

    override fun onCleared() {
        liveTrafficManager.setMonitoringActive(false)
        runCatching {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.removeObserver(trafficLifecycleObserver)
        }
        notificationRepository.stopRealtimeListener()
        super.onCleared()
    }
}



