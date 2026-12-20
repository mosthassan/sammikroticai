package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.core.firebase.FirebaseInitializer
import com.example.core.ledger.AccountConstants
import com.example.core.model.UuidUtils
import com.example.data.ai.AiKnowledgeRule
import com.example.data.ai.AiTrainingRepository
import com.example.data.ai.AiTrainingSubmission
import com.example.data.analytics.AnalyticsTracker
import com.example.data.analytics.PlatformUserStats
import com.example.data.auth.AccessCodeEntry
import com.example.data.auth.AppUserRole
import com.example.data.auth.AuthManager
import com.example.data.auth.EmailIdentityResolution
import com.example.data.auth.GoogleAuthManager
import com.example.data.auth.TenantIsolationManager
import com.example.data.auth.UserProfile
import com.example.data.auth.UserSession
import com.example.data.local.AppDatabase
import com.example.data.notifications.AppNotification
import com.example.data.notifications.NotificationRepository
import com.example.data.reseller.AppResellerRepository
import com.example.data.reseller.ResellerIssuanceOutcome
import com.example.data.sync.CloudBackupMeta
import com.example.data.sync.FirestoreSyncManager
import com.example.data.sync.LocalDataOverwriteBlockedException
import com.example.data.sync.SyncLogItem
import com.example.data.sync.SyncMetadata
import com.example.data.sync.SyncState
import com.example.data.sync.SyncStatus
import com.example.domain.subscription.ActivationVoucher
import com.example.domain.subscription.AdminAuthPolicy
import com.example.domain.subscription.AppResellerProfile
import com.example.domain.subscription.DynamicSubscriptionConfig
import com.example.domain.subscription.PaymentMethodConfig
import com.example.domain.subscription.PricingCurrency
import com.example.domain.subscription.ResellerCommissionCalculator
import com.example.domain.subscription.ResellerQuotaKey
import com.example.domain.subscription.SubscriptionRequest
import com.example.domain.subscription.SubscriptionStatus
import com.example.domain.subscription.SubscriptionTier
import com.example.util.AppSignatureDiagnosticsHelper
import com.example.util.LicenseManager
import com.example.util.ReceiptImageCodec
import com.example.util.SigningDiagnosticsReport
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

enum class LogoutActionType {
    SIGN_OUT,
    SIGN_OUT_GOOGLE,
    LOGOUT_TO_ROLE_GATEWAY,
    SWITCH_ACCOUNT
}

data class PendingLogoutUnsyncedPrompt(
    val errorMessage: String,
    val isRetrying: Boolean = false,
    val pendingAction: LogoutActionType
)

/**
 * Specialized ViewModel coordinating Authentication, Role Gateway recovery,
 * Firestore Cloud Sync & Conflict Resolution, Subscriptions, Reseller Portal,
 * Active User Telemetry, and In-App Notifications.
 */
class CloudAuthSessionViewModel(
    application: Application,
    private val db: AppDatabase,
    val authManager: AuthManager,
    val syncManager: FirestoreSyncManager,
    val googleAuthManager: GoogleAuthManager,
    val notificationRepository: NotificationRepository,
    val appResellerRepository: AppResellerRepository,
    val licenseManager: LicenseManager,
    private val showSubscriptionLimitDialog: MutableStateFlow<Boolean>,
    private val resolveCurrentNetworkId: () -> String,
    private val resolveCurrentNetworkName: () -> String,
    private val onRefreshDashboard: () -> Unit,
    private val onRunInvariantCheck: () -> Unit,
    private val onRefreshActivePosNetworkData: () -> Unit,
    private val onSyncPosOrdersAndTickets: (String?) -> Unit,
    private val onLoadStatementOfAccount: (String, String, Long?, Long?) -> Unit,
    private val onWipeLocalTenantWorkspace: suspend () -> Unit = {},
    private val onEnsureWorkspaceBoundToTenant: suspend (String) -> Boolean = { false },
    private val onFlushPendingDevicesBeforeSignOut: suspend (String?) -> Result<Boolean> = { Result.success(false) },
    private val sharedUserMessage: MutableSharedFlow<String>,
    private val externalScope: CoroutineScope? = null
) : AndroidViewModel(application) {

    private val workScope: CoroutineScope
        get() = externalScope ?: viewModelScope

    val currentUser: StateFlow<UserSession?> = authManager.currentUser
    val activeRole: StateFlow<AppUserRole> = authManager.activeRole
    val authError: StateFlow<String?> = authManager.authError
    val isAuthLoading: StateFlow<Boolean> = authManager.isLoading

    val currentUserProfile: StateFlow<UserProfile?> = googleAuthManager.userProfile
    val syncStatus: StateFlow<SyncStatus> = syncManager.syncStatus
    val lastSyncTimestamp: StateFlow<String?> = syncManager.lastSyncTimestamp
    val autoSyncEnabled: StateFlow<Boolean> = syncManager.autoSyncEnabled
    val autoBackupStatus: StateFlow<com.example.data.sync.AutoCloudBackupStatus> = syncManager.autoBackupStatus

    val syncState: StateFlow<SyncState> = syncManager.syncState
    val syncMetadata: StateFlow<SyncMetadata?> = syncManager.syncMetadata
    val syncHistory: StateFlow<List<SyncLogItem>> = syncManager.syncHistory

    val notifications: StateFlow<List<AppNotification>> = notificationRepository.notifications
    val unreadNotificationsCount: StateFlow<Int> = notificationRepository.unreadCount

    val subscriptionStatus = licenseManager.subscriptionStatus
    private val _subscriptionSettings = MutableStateFlow(licenseManager.loadCachedSubscriptionSettings())
    val subscriptionSettings: StateFlow<DynamicSubscriptionConfig> = _subscriptionSettings.asStateFlow()

    private val _userSubscriptionRequests = MutableStateFlow<List<SubscriptionRequest>>(emptyList())
    val userSubscriptionRequests: StateFlow<List<SubscriptionRequest>> = _userSubscriptionRequests.asStateFlow()

    private val _adminSubscriptionRequests = MutableStateFlow<List<SubscriptionRequest>>(emptyList())
    val adminSubscriptionRequests: StateFlow<List<SubscriptionRequest>> = _adminSubscriptionRequests.asStateFlow()

    private val _isLoadingSubscriptionRequests = MutableStateFlow(false)
    val isLoadingSubscriptionRequests: StateFlow<Boolean> = _isLoadingSubscriptionRequests.asStateFlow()

    val isAdmin: StateFlow<Boolean> = currentUser.map { user ->
        AdminAuthPolicy.isAdmin(user?.email)
    }.stateIn(workScope, SharingStarted.WhileSubscribed(5000), false)

    private val _platformUserStats = MutableStateFlow(PlatformUserStats())
    val platformUserStats: StateFlow<PlatformUserStats> = _platformUserStats.asStateFlow()

    private val _currentResellerProfile = MutableStateFlow<AppResellerProfile?>(null)
    val currentResellerProfile: StateFlow<AppResellerProfile?> = _currentResellerProfile.asStateFlow()

    private val _adminResellersList = MutableStateFlow<List<AppResellerProfile>>(emptyList())
    val adminResellersList: StateFlow<List<AppResellerProfile>> = _adminResellersList.asStateFlow()

    private val _isLoadingResellers = MutableStateFlow(false)
    val isLoadingResellers: StateFlow<Boolean> = _isLoadingResellers.asStateFlow()

    private val _resellerVouchers = MutableStateFlow<List<ActivationVoucher>>(emptyList())
    val resellerVouchers: StateFlow<List<ActivationVoucher>> = _resellerVouchers.asStateFlow()

    private data class PendingAccountSwitchContinuation(
        val previousUid: String,
        val targetUid: String,
        val continueAfterSwitch: suspend (switched: Boolean) -> Unit
    )

    val pendingCloudRestorePrompt = MutableStateFlow<CloudBackupMeta?>(null)
    val pendingSyncOverwriteConflictPrompt = MutableStateFlow<CloudSyncConflictPrompt?>(null)
    val pendingLogoutUnsyncedPrompt = MutableStateFlow<PendingLogoutUnsyncedPrompt?>(null)
    private var pendingLogoutOnComplete: (() -> Unit)? = null
    private var pendingAccountSwitch: PendingAccountSwitchContinuation? = null

    private var devicePullRetryJob: Job? = null
    private var devicePullNetworkCallback: ConnectivityManager.NetworkCallback? = null
    internal var devicePullRetryDelaysMs: List<Long> = listOf(5_000L, 15_000L, 60_000L)

    private val _signingDiagnostics = MutableStateFlow<SigningDiagnosticsReport?>(null)
    val signingDiagnostics: StateFlow<SigningDiagnosticsReport?> = _signingDiagnostics.asStateFlow()

    private val aiTrainingRepository: AiTrainingRepository by lazy {
        AiTrainingRepository(getApplication(), db)
    }

    private val _adminTrainingSubmissions = MutableStateFlow<List<AiTrainingSubmission>>(emptyList())
    val adminTrainingSubmissions: StateFlow<List<AiTrainingSubmission>> = _adminTrainingSubmissions.asStateFlow()

    private val _adminKnowledgeRules = MutableStateFlow<List<AiKnowledgeRule>>(emptyList())
    val adminKnowledgeRules: StateFlow<List<AiKnowledgeRule>> = _adminKnowledgeRules.asStateFlow()

    private val _isLoadingAiTraining = MutableStateFlow(false)
    val isLoadingAiTraining: StateFlow<Boolean> = _isLoadingAiTraining.asStateFlow()

    private val _aiTrainingActionMessage = MutableStateFlow<String?>(null)
    val aiTrainingActionMessage: StateFlow<String?> = _aiTrainingActionMessage.asStateFlow()

    private var pendingGatewayRole: AppUserRole? = null
    private var pendingGatewayOnResult: ((EmailIdentityResolution) -> Unit)? = null
    private var pendingGatewayOnError: ((String) -> Unit)? = null
    private var isPendingRoleGatewayGoogleSignIn: Boolean = false

    fun refreshSigningDiagnostics(): SigningDiagnosticsReport {
        val report = AppSignatureDiagnosticsHelper.collectDiagnostics(getApplication())
        _signingDiagnostics.value = report
        return report
    }

    init {
        workScope.launch {
            currentUser.collect { session ->
                licenseManager.currentUserEmail = session?.email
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
        workScope.launch {
            _currentResellerProfile.value = appResellerRepository.fetchResellerProfile(uid)
        }
    }

    fun refreshCurrentResellerPortal() {
        val uid = currentUser.value?.uid?.trim().orEmpty()
        if (uid.isBlank()) return
        workScope.launch {
            val profile = appResellerRepository.fetchResellerProfile(uid)
            _currentResellerProfile.value = profile
            if (profile != null) {
                _resellerVouchers.value = appResellerRepository.fetchResellerVouchers(uid)
            }
        }
    }

    fun loadAdminResellers() {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) return
        workScope.launch {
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
        onResult: (Result<AppResellerProfile>) -> Unit
    ) {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية إدارة الوكلاء محصورة بالمشرف الأعلى فقط.")))
            return
        }
        workScope.launch {
            val bps = ResellerCommissionCalculator.percentToBps(commissionPercentText)
            val res = appResellerRepository.upsertResellerByEmailOrUid(
                emailOrUid = emailOrUid,
                name = name,
                phone = phone,
                region = region,
                commissionPercentBps = bps,
                initialQuotas = initialQuotas,
                isActive = true
            )
            if (res.isSuccess) loadAdminResellers()
            onResult(res)
        }
    }

    fun rechargeAppResellerQuotas(
        resellerUid: String,
        quotaDeltas: Map<String, Int>,
        onResult: (Result<AppResellerProfile>) -> Unit
    ) {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية شحن الحصص محصورة بالمشرف الأعلى فقط.")))
            return
        }
        workScope.launch {
            val res = appResellerRepository.rechargeResellerQuotas(resellerUid, quotaDeltas)
            if (res.isSuccess) loadAdminResellers()
            onResult(res)
        }
    }

    fun settleAppResellerAccount(
        resellerUid: String,
        onResult: (Result<AppResellerProfile>) -> Unit
    ) {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية تسوية المستحقات محصورة بالمشرف الأعلى فقط.")))
            return
        }
        workScope.launch {
            val res = appResellerRepository.settleResellerAccount(resellerUid)
            if (res.isSuccess) loadAdminResellers()
            onResult(res)
        }
    }

    fun clearAiTrainingActionMessage() {
        _aiTrainingActionMessage.value = null
    }

    fun loadAdminAiTrainingData() {
        if (!AdminAuthPolicy.isAdmin(currentUser.value?.email)) return
        workScope.launch {
            _isLoadingAiTraining.value = true
            _aiTrainingActionMessage.value = null
            val subRes = aiTrainingRepository.fetchAdminSubmissions()
            val rulesRes = aiTrainingRepository.fetchAdminKnowledgeRules()
            subRes.onSuccess { _adminTrainingSubmissions.value = it }
            rulesRes.onSuccess { _adminKnowledgeRules.value = it }
            val errorMsg = subRes.exceptionOrNull()?.localizedMessage
                ?: rulesRes.exceptionOrNull()?.localizedMessage
            if (!errorMsg.isNullOrBlank()) {
                _aiTrainingActionMessage.value = "تعذر تحميل بيانات التدريب: $errorMsg"
            }
            _isLoadingAiTraining.value = false
        }
    }

    fun approveAdminTrainingSubmission(
        submission: AiTrainingSubmission,
        editedQuestion: String,
        editedAnswer: String,
        editedActionType: String?,
        editedCategory: String,
        onResult: (Result<AiKnowledgeRule>) -> Unit
    ) {
        if (!AdminAuthPolicy.isAdmin(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("هذه الصلاحية محصورة بالمسؤول الأعلى للنظام فقط.")))
            return
        }
        workScope.launch {
            val res = aiTrainingRepository.approveAndPromoteSubmission(
                submission = submission,
                editedQuestion = editedQuestion,
                editedAnswer = editedAnswer,
                editedActionType = editedActionType,
                editedCategory = editedCategory
            )
            if (res.isSuccess) {
                loadAdminAiTrainingData()
            }
            onResult(res)
        }
    }

    fun rejectAdminTrainingSubmission(
        submissionId: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        if (!AdminAuthPolicy.isAdmin(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("هذه الصلاحية محصورة بالمسؤول الأعلى للنظام فقط.")))
            return
        }
        workScope.launch {
            val res = aiTrainingRepository.rejectSubmission(submissionId)
            if (res.isSuccess) {
                loadAdminAiTrainingData()
            }
            onResult(res)
        }
    }

    fun upsertAdminKnowledgeRule(
        rule: AiKnowledgeRule,
        onResult: (Result<AiKnowledgeRule>) -> Unit
    ) {
        if (!AdminAuthPolicy.isAdmin(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("هذه الصلاحية محصورة بالمسؤول الأعلى للنظام فقط.")))
            return
        }
        workScope.launch {
            val res = aiTrainingRepository.upsertKnowledgeRule(rule)
            if (res.isSuccess) {
                loadAdminAiTrainingData()
            }
            onResult(res)
        }
    }

    fun toggleAdminKnowledgeRule(
        ruleId: String,
        isActive: Boolean,
        onResult: (Result<Unit>) -> Unit
    ) {
        if (!AdminAuthPolicy.isAdmin(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("هذه الصلاحية محصورة بالمسؤول الأعلى للنظام فقط.")))
            return
        }
        workScope.launch {
            val res = aiTrainingRepository.toggleKnowledgeRuleActive(ruleId, isActive)
            if (res.isSuccess) {
                loadAdminAiTrainingData()
            }
            onResult(res)
        }
    }

    fun deleteAdminKnowledgeRule(
        ruleId: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        if (!AdminAuthPolicy.isAdmin(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("هذه الصلاحية محصورة بالمسؤول الأعلى للنظام فقط.")))
            return
        }
        workScope.launch {
            val res = aiTrainingRepository.deleteKnowledgeRule(ruleId)
            if (res.isSuccess) {
                loadAdminAiTrainingData()
            }
            onResult(res)
        }
    }

    fun exportAdminTrainingJsonlFile(onReady: (Result<File>) -> Unit) {
        if (!AdminAuthPolicy.isAdmin(currentUser.value?.email)) {
            onReady(Result.failure(SecurityException("هذه الصلاحية محصورة بالمسؤول الأعلى للنظام فقط.")))
            return
        }
        workScope.launch {
            val rules = _adminKnowledgeRules.value.ifEmpty {
                aiTrainingRepository.fetchAdminKnowledgeRules().getOrDefault(emptyList())
            }
            val res = aiTrainingRepository.buildAndWriteSanitizedJsonlFile(rules)
            onReady(res)
        }
    }

    fun issueResellerVoucher(
        quotaKey: ResellerQuotaKey,
        directDeviceId: String?,
        onResult: (Result<ResellerIssuanceOutcome>) -> Unit
    ) {
        val uid = currentUser.value?.uid?.trim().orEmpty()
        if (uid.isBlank()) {
            onResult(Result.failure(IllegalStateException("يرجى تسجيل الدخول بحساب الوكيل أولاً.")))
            return
        }
        workScope.launch {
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
        onResult: (Result<SubscriptionStatus>) -> Unit
    ) {
        val uid = currentUser.value?.uid?.trim().orEmpty()
        if (uid.isBlank()) {
            onResult(Result.failure(IllegalStateException("يرجى تسجيل الدخول بحساب Google أولاً لتفعيل كود الوكيل.")))
            return
        }
        workScope.launch {
            val deviceId = licenseManager.hardwareDeviceId
            val redeemRes = appResellerRepository.redeemActivationVoucher(
                rawCode = rawCode,
                userUid = uid,
                hardwareDeviceId = deviceId
            )
            val finalResult = redeemRes.fold(
                onSuccess = { redeemedVoucher ->
                    val localRes = licenseManager.activateFromResellerVoucher(redeemedVoucher)
                    if (localRes.isSuccess) recordActiveUserHeartbeat(uid)
                    localRes
                },
                onFailure = { err -> Result.failure(err) }
            )
            onResult(finalResult)
        }
    }

    fun recordActiveUserHeartbeat(uidOverride: String? = null, emailOverride: String? = null) {
        val uid = uidOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: currentUser.value?.uid?.trim().orEmpty()
        if (uid.isBlank()) return
        val email = emailOverride?.trim()?.takeIf { it.contains("@") }
            ?: currentUser.value?.email?.trim()?.takeIf { it.contains("@") }
        workScope.launch(Dispatchers.IO) {
            runCatching {
                val planName = runCatching { licenseManager.subscriptionStatus.value.tier.name }.getOrDefault("FREE")
                syncManager.recordUserHeartbeat(
                    uid = uid,
                    currentPlan = planName,
                    appVersion = BuildConfig.VERSION_NAME,
                    deviceModel = AnalyticsTracker.resolveDeviceModel(),
                    email = email
                )
            }
        }
    }

    fun loadPlatformUserStats() {
        workScope.launch {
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
        workScope.launch { notificationRepository.markAsRead(uid, notificationId) }
    }

    fun markAllNotificationsRead() {
        val uid = currentUser.value?.uid?.trim().orEmpty()
        workScope.launch { notificationRepository.markAllAsRead(uid) }
    }

    fun checkLowStockNotifications() {
        workScope.launch(Dispatchers.IO) {
            runCatching {
                val ownerUid = currentUser.value?.uid?.trim().orEmpty().ifBlank { resolveCurrentNetworkId() }
                val netId = resolveCurrentNetworkId()
                val packages = db.cardPackageDao().getAllPackagesSync()
                val stockPairs = packages.map { pkg ->
                    pkg.name to db.cardPackageDao().getStockBalance(pkg.id)
                }
                notificationRepository.checkLowStockAndNotify(
                    ownerUid = ownerUid,
                    networkId = netId,
                    packagesWithStock = stockPairs,
                    threshold = NotificationRepository.DEFAULT_LOW_STOCK_THRESHOLD
                )
            }
        }
    }

    fun triggerInitialCloudSyncOnLogin(user: UserSession) {
        workScope.launch {
            try {
                val safeUid = user.uid.ifBlank {
                    runCatching {
                        if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                            FirebaseAuth.getInstance().currentUser?.uid
                        } else null
                    }.getOrNull() ?: ""
                }
                if (safeUid.isBlank()) return@launch
                val (docCount, linesCount) = withContext(Dispatchers.IO) {
                    db.documentDao().getAllDocumentsSync().size to db.journalDao().getAllLinesSync().size
                }
                val isNewDeviceOrEmpty = docCount == 0 && linesCount == 0

                var liveDevicesAlreadyPulledViaSyncPull = false
                runCatching {
                    val remoteMeta = syncManager.checkRemoteBackup(safeUid, user.email)
                    if (remoteMeta != null && remoteMeta.totalRecords > 0) {
                        if (isNewDeviceOrEmpty) {
                            sharedUserMessage.emit("تم اكتشاف نسخة سحابية سابقة (${remoteMeta.totalRecords} سجلاً). جاري الاستعادة التلقائية...")
                            val pullRes = syncManager.syncPull(safeUid, user.email)
                            if (pullRes.isSuccess) {
                                liveDevicesAlreadyPulledViaSyncPull = true
                                sharedUserMessage.emit("تمت استعادة كافة البيانات السحابية تلقائياً بنجاح ومطابقتها محلياً 100%")
                                onRefreshDashboard()
                                onRunInvariantCheck()
                            } else {
                                pendingCloudRestorePrompt.value = remoteMeta
                                sharedUserMessage.emit("تنبيه: تعذرت الاستعادة التلقائية: ${pullRes.exceptionOrNull()?.localizedMessage}")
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
                                    sharedUserMessage.emit("تنبيه حماية البيانات: توجد ${localChanges.newerDocumentsCount} فواتير/مستندات و ${localChanges.newerJournalEntriesCount} قيود محلية أحدث من آخر مزامنة. تم إيقاف الاستبدال التلقائي لحين تأكيدك.")
                                } else {
                                    sharedUserMessage.emit("جاري مزامنة السجلات السحابية المحدثة...")
                                    val pullRes = syncManager.syncPull(
                                        uid = safeUid,
                                        userEmail = user.email,
                                        allowOverwriteWithNewerLocalData = false
                                    )
                                    if (pullRes.isSuccess) {
                                        liveDevicesAlreadyPulledViaSyncPull = true
                                        onRefreshDashboard()
                                        onRunInvariantCheck()
                                    } else {
                                        val ex = pullRes.exceptionOrNull()
                                        if (ex is LocalDataOverwriteBlockedException) {
                                            pendingSyncOverwriteConflictPrompt.value = CloudSyncConflictPrompt(
                                                remoteMeta = remoteMeta,
                                                localReport = ex.report
                                            )
                                            sharedUserMessage.emit(ex.message ?: "تم إيقاف السحب التلقائي لحماية البيانات المحلية")
                                        }
                                    }
                                }
                            }
                        }
                    } else if (!isNewDeviceOrEmpty && docCount > 0 && autoSyncEnabled.value) {
                        syncManager.syncPush(safeUid, user.email)
                    }
                }.onFailure { err ->
                    Log.w("CloudAuthSessionVM", "checkRemoteBackup/syncPull failed during login: ${err.message}")
                }

                // Always pull & smart-merge the live Network Devices registry on sign-in
                // regardless of whether user.role has finished settling or checkRemoteBackup failed,
                // with explicit failure handling, user-facing feedback, backoff retry (5s/15s/60s),
                // and connectivity restoration retry.
                if (!liveDevicesAlreadyPulledViaSyncPull) {
                    pullNetworkDevicesWithRetry(safeUid, user.email)
                }
            } catch (e: Exception) {
                Log.w("CloudAuthSessionVM", "triggerInitialCloudSyncOnLogin failed: ${e.message}")
            }
        }
    }

    internal fun pullNetworkDevicesWithRetry(uid: String, email: String) {
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) return
        devicePullRetryJob?.cancel()
        unregisterDevicePullConnectivityCallback()

        val completed = AtomicBoolean(false)
        val attemptInFlight = AtomicBoolean(false)

        suspend fun attemptPullOnce(notifyOnSuccess: Boolean): Boolean {
            if (completed.get()) return true
            if (!attemptInFlight.compareAndSet(false, true)) return false
            return try {
                val res = syncManager.pullNetworkDevices(cleanUid, email)
                if (res.isSuccess) {
                    completed.set(true)
                    unregisterDevicePullConnectivityCallback()
                    if (notifyOnSuccess) {
                        sharedUserMessage.emit("تمت استعادة قائمة أجهزة الشبكة من السحابة بنجاح")
                    }
                    runCatching {
                        com.example.data.network.NetworkRepository.peekInstanceOrNull()
                            ?.startPerDeviceRealtimeSync(cleanUid)
                    }
                    true
                } else {
                    val err = res.exceptionOrNull()
                    Log.w(
                        "CloudAuthSessionVM",
                        "pullNetworkDevices failed for uid=$cleanUid: ${err?.message ?: "unknown error"}"
                    )
                    false
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w("CloudAuthSessionVM", "pullNetworkDevices threw for uid=$cleanUid: ${e.message}")
                false
            } finally {
                attemptInFlight.set(false)
            }
        }

        devicePullRetryJob = workScope.launch {
            val firstRes = try {
                attemptInFlight.set(true)
                syncManager.pullNetworkDevices(cleanUid, email)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                attemptInFlight.set(false)
            }

            if (firstRes.isSuccess) {
                completed.set(true)
                unregisterDevicePullConnectivityCallback()
                runCatching {
                    com.example.data.network.NetworkRepository.peekInstanceOrNull()
                        ?.startPerDeviceRealtimeSync(cleanUid)
                }
                return@launch
            }

            val firstErr = firstRes.exceptionOrNull()
            Log.w(
                "CloudAuthSessionVM",
                "Initial pullNetworkDevices failed for uid=$cleanUid: ${firstErr?.message ?: "unknown error"}"
            )
            sharedUserMessage.emit(
                "تعذر سحب أجهزة الشبكة من السحابة (${firstErr?.localizedMessage ?: "تحقق من اتصال الإنترنت"}). ستُعاد المحاولة تلقائياً..."
            )

            registerDevicePullConnectivityCallback(
                onNetworkAvailable = {
                    if (!completed.get()) {
                        workScope.launch {
                            attemptPullOnce(notifyOnSuccess = true)
                        }
                    }
                }
            )

            for (delayMs in devicePullRetryDelaysMs) {
                if (completed.get()) break
                delay(delayMs)
                if (completed.get()) break
                if (attemptPullOnce(notifyOnSuccess = true)) {
                    break
                }
            }

            if (!completed.get()) {
                sharedUserMessage.emit(
                    "تعذر سحب أجهزة الشبكة من السحابة بعد عدة محاولات. سيتم التحديث تلقائياً فور عودة الاتصال."
                )
            }
        }
    }

    private fun registerDevicePullConnectivityCallback(onNetworkAvailable: () -> Unit) {
        unregisterDevicePullConnectivityCallback()
        runCatching {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE)
                as? ConnectivityManager ?: return
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    onNetworkAvailable()
                }
            }
            cm.registerNetworkCallback(request, callback)
            devicePullNetworkCallback = callback
        }.onFailure { err ->
            Log.w("CloudAuthSessionVM", "Could not register device-pull connectivity callback: ${err.message}")
        }
    }

    internal fun unregisterDevicePullConnectivityCallback() {
        val cb = devicePullNetworkCallback ?: return
        devicePullNetworkCallback = null
        runCatching {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE)
                as? ConnectivityManager
            cm?.unregisterNetworkCallback(cb)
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
        workScope.launch {
            try {
                val res = syncManager.syncPull(
                    uid = prompt.remoteMeta.uid,
                    userEmail = prompt.remoteMeta.userEmail,
                    allowOverwriteWithNewerLocalData = true
                )
                if (res.isSuccess) {
                    sharedUserMessage.emit(res.getOrNull() ?: "تمت استعادة النسخة السحابية وتحديث البيانات المحلية بنجاح")
                    onRefreshDashboard()
                    onRunInvariantCheck()
                } else {
                    sharedUserMessage.emit(res.exceptionOrNull()?.localizedMessage ?: "تعذر استعادة النسخة السحابية")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                sharedUserMessage.emit("خطأ أثناء الاستعادة من السحابة: ${t.localizedMessage ?: t.message}")
            }
        }
    }

    fun pushLocalChangesInsteadOfPull() {
        pendingSyncOverwriteConflictPrompt.value = null
        syncPushToFirebase()
    }

    fun signInWithGoogle(activityOrContext: Context) {
        workScope.launch {
            try {
                val res = authManager.signInWithGoogleCredentialManager(activityOrContext)
                if (res.isSuccess) {
                    val user = res.getOrNull()
                    if (user != null) {
                        ensureWorkspaceBoundWithPendingSwitchGuard(user.uid) { _ ->
                            googleAuthManager.signInDirectWithEmail(user.email, user.displayName, user.uid)
                            triggerInitialCloudSyncOnLogin(user)
                            sharedUserMessage.emit("تم تسجيل الدخول بنجاح بحساب Google: ${user.email}")
                        }
                    } else {
                        sharedUserMessage.emit("تم تسجيل الدخول بنجاح بحساب Google")
                    }
                } else {
                    val err = res.exceptionOrNull()?.localizedMessage ?: "فشل تسجيل الدخول"
                    if (!err.contains("جاري فتح نافذة اختيار حساب Google")) {
                        refreshSigningDiagnostics()
                    }
                    sharedUserMessage.emit(err)
                }
            } catch (e: Exception) {
                refreshSigningDiagnostics()
                sharedUserMessage.emit("خطأ في تسجيل الدخول: ${e.localizedMessage ?: e.message}")
            }
        }
    }

    fun handleLegacyGoogleSignInResult(task: Task<GoogleSignInAccount>) {
        workScope.launch {
            try {
                val account = task.getResult(ApiException::class.java)
                val idToken = account?.idToken
                if (!idToken.isNullOrBlank()) {
                    FirebaseInitializer.ensureInitialized(getApplication())
                    val credential = GoogleAuthProvider.getCredential(idToken, null)
                    val authResult = if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                        FirebaseAuth.getInstance().signInWithCredential(credential).await()
                    } else null
                    val fbUser = authResult?.user ?: FirebaseAuth.getInstance().currentUser
                    if (fbUser == null || fbUser.uid.isBlank()) {
                        val err = "فشلت مصادقة الحساب في Firebase Authentication (currentUser=null). تحقق من شهادة SHA-1 واتصال الإنترنت."
                        pendingGatewayOnError?.invoke(err)
                        sharedUserMessage.emit(err)
                        return@launch
                    }
                    val email = (fbUser.email ?: account.email ?: "").trim().lowercase()
                    val displayName = fbUser.displayName ?: account.displayName ?: email.substringBefore("@")
                    val photoUrl = fbUser.photoUrl?.toString() ?: account.photoUrl?.toString()
                    val uid = fbUser.uid

                    ensureWorkspaceBoundWithPendingSwitchGuard(uid) { _ ->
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
                            sharedUserMessage.emit("تم تسجيل الدخول بنجاح بحساب Google: $email")
                        }
                    }
                } else {
                    val err = "تعذر الحصول على رمز Google ID Token لمصادقة Firebase"
                    pendingGatewayOnError?.invoke(err)
                    sharedUserMessage.emit(err)
                }
            } catch (e: ApiException) {
                val statusCode = e.statusCode
                Log.w("CloudAuthSessionVM", "GoogleSignIn ApiException statusCode=$statusCode: ${e.message}")
                val diag = refreshSigningDiagnostics()
                val err = if (statusCode == 10 || statusCode == 12500) {
                    val pkgHint = if (!diag.isRuntimeSha1MatchedInBundledConfig && diag.runtimeSha1ColonSeparated.contains(":")) {
                        "\nاضغط «فحص بصمة التطبيق (SHA-1)» أدناه لنسخ البصمة الفعلية والتحقق من ملف google-services.json."
                    } else ""
                    "فشل مطابقة شهادة SHA-1 في Firebase Console (Error $statusCode).$pkgHint"
                } else if (statusCode == 12501) {
                    "تم إلغاء اختيار حساب Google"
                } else {
                    "فشل تسجيل الدخول عبر Google: ${e.message ?: "خطأ $statusCode"}"
                }
                pendingGatewayOnError?.invoke(err)
                sharedUserMessage.emit(err)
            } catch (e: Exception) {
                Log.e("CloudAuthSessionVM", "GoogleSignIn error: ${e.message}", e)
                refreshSigningDiagnostics()
                val err = "خطأ في مصادقة Firebase عبر Google: ${e.localizedMessage ?: e.message}"
                pendingGatewayOnError?.invoke(err)
                sharedUserMessage.emit(err)
            }
        }
    }

    fun signInDirectly(email: String, displayName: String = "") {
        val user = authManager.signInDirectly(email, displayName)
        googleAuthManager.signInDirectWithEmail(email, displayName, user.uid)
        workScope.launch {
            try {
                sharedUserMessage.emit("تم تفعيل الحساب: ${user.email}")
                triggerInitialCloudSyncOnLogin(user)
            } catch (e: Exception) {
                Log.w("CloudAuthSessionVM", "signInDirectly post-action failed: ${e.message}")
            }
        }
    }

    private fun resetInMemoryCloudSessionCaches() {
        devicePullRetryJob?.cancel()
        devicePullRetryJob = null
        unregisterDevicePullConnectivityCallback()
        pendingCloudRestorePrompt.value = null
        pendingSyncOverwriteConflictPrompt.value = null
        pendingLogoutUnsyncedPrompt.value = null
        pendingLogoutOnComplete = null
        pendingAccountSwitch = null
        _currentResellerProfile.value = null
        _userSubscriptionRequests.value = emptyList()
        _adminSubscriptionRequests.value = emptyList()
        _adminResellersList.value = emptyList()
        _resellerVouchers.value = emptyList()
        _adminTrainingSubmissions.value = emptyList()
        _adminKnowledgeRules.value = emptyList()
    }

    /**
     * Guards cross-tenant account switches so local unsynced device edits are NEVER wiped
     * when flushing them to the previous account's cloud fails. Mirrors [performProtectedLogout].
     */
    internal suspend fun ensureWorkspaceBoundWithPendingSwitchGuard(
        targetUid: String,
        forceDiscardPending: Boolean = false,
        continueAfterSwitch: suspend (switched: Boolean) -> Unit = {}
    ): Boolean {
        val appCtx = getApplication<Application>()
        val cleanTarget = targetUid.trim()
        val isSwitch = TenantIsolationManager.isCrossTenantSwitch(appCtx, cleanTarget)
        if (isSwitch && !forceDiscardPending) {
            val previousUid = TenantIsolationManager.getActiveTenantUid(appCtx).orEmpty()
            val flushRes = onFlushPendingDevicesBeforeSignOut(previousUid.ifBlank { null })
            if (flushRes.isFailure) {
                val errMsg = flushRes.exceptionOrNull()?.localizedMessage
                    ?: "تعذر رفع تعديلات الأجهزة المعلقة في الحساب الحالي قبل تبديل الحساب."
                pendingAccountSwitch = PendingAccountSwitchContinuation(
                    previousUid = previousUid,
                    targetUid = cleanTarget,
                    continueAfterSwitch = continueAfterSwitch
                )
                pendingLogoutUnsyncedPrompt.value = PendingLogoutUnsyncedPrompt(
                    errorMessage = errMsg,
                    isRetrying = false,
                    pendingAction = LogoutActionType.SWITCH_ACCOUNT
                )
                sharedUserMessage.emit("تم إيقاف تبديل الحساب مؤقتاً لوجود تعديلات أجهزة لم تُرفع للسحابة بعد")
                return false
            }
        }

        pendingAccountSwitch = null
        if (pendingLogoutUnsyncedPrompt.value?.pendingAction == LogoutActionType.SWITCH_ACCOUNT) {
            pendingLogoutUnsyncedPrompt.value = null
        }

        val switched = onEnsureWorkspaceBoundToTenant(cleanTarget)
        if (switched) {
            onRefreshDashboard()
        }
        continueAfterSwitch(switched)
        return true
    }

    private fun resolveActiveOwnerUidForFlush(): String? {
        val role = activeRole.value
        if (role != AppUserRole.NETWORK_OWNER) return null
        val fbUid = runCatching {
            if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                FirebaseAuth.getInstance().currentUser?.uid
            } else null
        }.getOrNull()
        return (fbUid ?: currentUser.value?.uid)?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun performProtectedLogout(
        action: LogoutActionType,
        forceDiscardPending: Boolean = false,
        onLoggedOut: () -> Unit = {}
    ) {
        workScope.launch {
            try {
                if (!forceDiscardPending && activeRole.value == AppUserRole.NETWORK_OWNER) {
                    val flushOwnerUid = resolveActiveOwnerUidForFlush()
                    val flushRes = onFlushPendingDevicesBeforeSignOut(flushOwnerUid)
                    if (flushRes.isFailure) {
                        val errMsg = flushRes.exceptionOrNull()?.localizedMessage
                            ?: "تعذر رفع تعديلات الأجهزة المعلقة إلى السحابة بسبب انقطاع الاتصال."
                        pendingLogoutOnComplete = onLoggedOut
                        pendingLogoutUnsyncedPrompt.value = PendingLogoutUnsyncedPrompt(
                            errorMessage = errMsg,
                            isRetrying = false,
                            pendingAction = action
                        )
                        sharedUserMessage.emit("تم إيقاف تسجيل الخروج مؤقتاً لوجود تعديلات أجهزة لم تُرفع للسحابة بعد")
                        return@launch
                    }

                    val appCtx = getApplication<Application>()
                    if (syncManager.autoSyncEnabled.value &&
                        com.example.data.sync.AutoCloudBackupCoordinator.isDirty(appCtx)
                    ) {
                        val ownerUid = flushOwnerUid.orEmpty()
                        val ownerEmail = currentUser.value?.email?.trim().orEmpty()
                        if (ownerUid.isNotBlank()) {
                            val backupPushRes = syncManager.syncPush(
                                uid = ownerUid,
                                userEmail = ownerEmail,
                                passphrase = "",
                                allowAccountKeyFallbackOnMissingPassphrase = true
                            )
                            if (backupPushRes.isFailure &&
                                com.example.data.sync.AutoCloudBackupCoordinator.isDirty(appCtx)
                            ) {
                                val errMsg = backupPushRes.exceptionOrNull()?.localizedMessage
                                    ?: "توجد فواتير أو سندات محلية لم تُرفع بعد إلى السحابة بسبب انقطاع الاتصال."
                                pendingLogoutOnComplete = onLoggedOut
                                pendingLogoutUnsyncedPrompt.value = PendingLogoutUnsyncedPrompt(
                                    errorMessage = errMsg,
                                    isRetrying = false,
                                    pendingAction = action
                                )
                                sharedUserMessage.emit("تم إيقاف تسجيل الخروج مؤقتاً لوجود بيانات محلية لم تُرفع للسحابة بعد")
                                return@launch
                            }
                        }
                    }
                }

                pendingLogoutUnsyncedPrompt.value = null
                pendingLogoutOnComplete = null

                onWipeLocalTenantWorkspace()
                when (action) {
                    LogoutActionType.SIGN_OUT -> {
                        runCatching { authManager.signOut() }
                        runCatching { googleAuthManager.signOut() }
                    }
                    LogoutActionType.SIGN_OUT_GOOGLE,
                    LogoutActionType.LOGOUT_TO_ROLE_GATEWAY -> {
                        runCatching { googleAuthManager.signOut() }
                        runCatching { authManager.signOut() }
                    }
                    LogoutActionType.SWITCH_ACCOUNT -> Unit
                }
                resetInMemoryCloudSessionCaches()
                onRefreshDashboard()
                sharedUserMessage.emit("تم حفظ التعديلات وتسجيل الخروج ومسح بيانات الجلسة المحلية بأمان")
                if (action == LogoutActionType.LOGOUT_TO_ROLE_GATEWAY) {
                    onLoggedOut()
                }
            } catch (e: Exception) {
                if (action == LogoutActionType.LOGOUT_TO_ROLE_GATEWAY) {
                    runCatching { onWipeLocalTenantWorkspace() }
                    runCatching { authManager.signOut() }
                    resetInMemoryCloudSessionCaches()
                    onLoggedOut()
                } else {
                    sharedUserMessage.emit("خطأ أثناء تسجيل الخروج: ${e.message}")
                }
            }
        }
    }

    fun dismissLogoutUnsyncedPrompt() {
        pendingLogoutUnsyncedPrompt.value = null
        pendingLogoutOnComplete = null
        pendingAccountSwitch = null
    }

    fun retrySyncAndCompleteLogout() {
        val prompt = pendingLogoutUnsyncedPrompt.value ?: return
        if (prompt.pendingAction == LogoutActionType.SWITCH_ACCOUNT) {
            val cont = pendingAccountSwitch ?: run {
                pendingLogoutUnsyncedPrompt.value = null
                return
            }
            pendingLogoutUnsyncedPrompt.value = prompt.copy(isRetrying = true)
            workScope.launch {
                ensureWorkspaceBoundWithPendingSwitchGuard(
                    targetUid = cont.targetUid,
                    forceDiscardPending = false,
                    continueAfterSwitch = cont.continueAfterSwitch
                )
            }
            return
        }
        val callback = pendingLogoutOnComplete ?: {}
        pendingLogoutUnsyncedPrompt.value = prompt.copy(isRetrying = true)
        performProtectedLogout(
            action = prompt.pendingAction,
            forceDiscardPending = false,
            onLoggedOut = callback
        )
    }

    fun forceLogoutDiscardingUnsyncedDevices() {
        val prompt = pendingLogoutUnsyncedPrompt.value ?: return
        if (prompt.pendingAction == LogoutActionType.SWITCH_ACCOUNT) {
            val cont = pendingAccountSwitch ?: run {
                pendingLogoutUnsyncedPrompt.value = null
                return
            }
            workScope.launch {
                ensureWorkspaceBoundWithPendingSwitchGuard(
                    targetUid = cont.targetUid,
                    forceDiscardPending = true,
                    continueAfterSwitch = cont.continueAfterSwitch
                )
            }
            return
        }
        val callback = pendingLogoutOnComplete ?: {}
        performProtectedLogout(
            action = prompt.pendingAction,
            forceDiscardPending = true,
            onLoggedOut = callback
        )
    }

    fun signOut() {
        performProtectedLogout(LogoutActionType.SIGN_OUT)
    }

    fun restoreFromCloud(targetUid: String? = null, targetEmail: String? = null) {
        val user = currentUser.value
        val fbUser = runCatching {
            if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                FirebaseAuth.getInstance().currentUser
            } else null
        }.getOrNull()
        val uid = targetUid ?: fbUser?.uid ?: user?.uid ?: ""
        val email = targetEmail ?: fbUser?.email ?: user?.email ?: ""
        if (fbUser == null && uid.isBlank() && email.isBlank()) {
            workScope.launch {
                runCatching { sharedUserMessage.emit("يرجى تسجيل الدخول بحساب Google أولاً لتحديد النسخة السحابية") }
            }
            return
        }
        workScope.launch {
            try {
                val res = syncManager.syncPull(uid, email)
                if (res.isSuccess) {
                    sharedUserMessage.emit(res.getOrNull() ?: "تمت استعادة البيانات من السحابة بنجاح")
                    onRefreshDashboard()
                    onRunInvariantCheck()
                } else {
                    sharedUserMessage.emit(res.exceptionOrNull()?.localizedMessage ?: "فشل استعادة البيانات السحابية")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                sharedUserMessage.emit("خطأ أثناء استعادة البيانات: ${t.localizedMessage ?: t.message}")
            }
        }
    }

    fun restoreFromCloudWithPassphrase(
        passphrase: String,
        targetUid: String? = null,
        targetEmail: String? = null,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        val fbUser = runCatching {
            if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                FirebaseAuth.getInstance().currentUser
            } else null
        }.getOrNull()
        val user = currentUser.value
        val uid = targetUid ?: fbUser?.uid ?: user?.uid ?: ""
        val email = targetEmail ?: fbUser?.email ?: user?.email ?: ""
        if (fbUser == null && uid.isBlank() && email.isBlank()) {
            val msg = "يرجى تسجيل الدخول بحساب Google أولاً لتحديد النسخة السحابية"
            workScope.launch { sharedUserMessage.emit(msg) }
            onComplete?.invoke(false, msg)
            return
        }
        workScope.launch {
            try {
                val res = syncManager.syncPull(uid, email, passphrase)
                if (res.isSuccess) {
                    val msg = res.getOrNull() ?: "تمت استعادة البيانات من السحابة بنجاح"
                    sharedUserMessage.emit(msg)
                    onRefreshDashboard()
                    onRunInvariantCheck()
                    onComplete?.invoke(true, msg)
                } else {
                    val msg = res.exceptionOrNull()?.localizedMessage ?: "فشل استعادة البيانات السحابية"
                    sharedUserMessage.emit(msg)
                    onComplete?.invoke(false, msg)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val msg = "خطأ أثناء استعادة البيانات: ${t.localizedMessage ?: t.message}"
                sharedUserMessage.emit(msg)
                onComplete?.invoke(false, msg)
            }
        }
    }

    fun syncPushToFirebase(passphrase: String = "") {
        val fbUser = runCatching {
            if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                FirebaseAuth.getInstance().currentUser
            } else null
        }.getOrNull()
        val user = currentUser.value
        val uid = fbUser?.uid ?: user?.uid ?: ""
        val email = fbUser?.email ?: user?.email ?: ""
        val hasFirebaseApp = runCatching { FirebaseApp.getApps(getApplication()).isNotEmpty() }.getOrDefault(false)

        if (hasFirebaseApp && fbUser == null) {
            workScope.launch {
                runCatching { sharedUserMessage.emit("يرجى الضغط على زر 'دخول Google بنقرة' أولاً لتوثيق صلاحيات السحابة في Firebase") }
            }
            return
        }
        if (uid.isBlank() && email.isBlank()) {
            workScope.launch {
                runCatching { sharedUserMessage.emit("يرجى تسجيل الدخول بحساب Google أولاً لرفع النسخة السحابية") }
            }
            return
        }
        workScope.launch {
            try {
                val res = syncManager.syncPush(uid, email, passphrase)
                if (res.isSuccess) {
                    sharedUserMessage.emit(res.getOrNull() ?: "تمت المزامنة السحابية بنجاح")
                } else {
                    sharedUserMessage.emit(res.exceptionOrNull()?.localizedMessage ?: "فشل الرفع السحابي")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val detail = if (t is OutOfMemoryError) "حجم البيانات يتجاوز الذاكرة المتاحة" else (t.localizedMessage ?: t.message)
                sharedUserMessage.emit("خطأ أثناء الرفع السحابي: $detail")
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
        workScope.launch {
            val res = syncManager.restorePreAttemptState()
            if (res.isSuccess) {
                sharedUserMessage.emit("تمت استعادة حالة ما قبل المحاولة بنجاح")
                onRefreshDashboard()
                onRunInvariantCheck()
            } else {
                sharedUserMessage.emit(res.exceptionOrNull()?.localizedMessage ?: "فشل استعادة نقطة الأمان")
            }
        }
    }

    suspend fun checkRemoteCloudBackup(): CloudBackupMeta? {
        val fbUser = runCatching {
            if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                FirebaseAuth.getInstance().currentUser
            } else null
        }.getOrNull()
        val user = currentUser.value
        val uid = fbUser?.uid ?: user?.uid ?: ""
        val email = fbUser?.email ?: user?.email ?: ""
        return syncManager.checkRemoteBackup(uid, email)
    }

    fun pushNetworkDevices() = runUserScopedSync("رفع أجهزة الشبكة") { uid, email ->
        val res = syncManager.pushNetworkDevices(uid, email)
        if (res.isSuccess) "تم رفع ${res.getOrNull()} جهاز شبكة إلى السحابة بنجاح"
        else "فشل رفع أجهزة الشبكة: ${res.exceptionOrNull()?.localizedMessage}"
    }

    fun pullNetworkDevices() = runUserScopedSync("استعادة أجهزة الشبكة") { uid, email ->
        val res = syncManager.pullNetworkDevices(uid, email)
        if (res.isSuccess) "تمت استعادة ${res.getOrNull()} جهاز شبكة من السحابة بنجاح"
        else "فشل استعادة أجهزة الشبكة: ${res.exceptionOrNull()?.localizedMessage}"
    }

    fun pushExchangeRates() = runUserScopedSync("رفع أسعار الصرف") { uid, email ->
        val res = syncManager.pushExchangeRates(uid, email)
        if (res.isSuccess) "تم رفع ${res.getOrNull()} سعر صرف إلى السحابة بنجاح"
        else "فشل رفع أسعار الصرف: ${res.exceptionOrNull()?.localizedMessage}"
    }

    fun pullExchangeRates() = runUserScopedSync("استعادة أسعار الصرف") { uid, email ->
        val res = syncManager.pullExchangeRates(uid, email)
        if (res.isSuccess) "تمت استعادة ${res.getOrNull()} سعر صرف من السحابة بنجاح"
        else "فشل استعادة أسعار الصرف: ${res.exceptionOrNull()?.localizedMessage}"
    }

    fun pushNetworkIdentity() = runUserScopedSync("رفع هوية الشبكة") { uid, email ->
        val res = syncManager.pushNetworkIdentityAndConfig(uid, email)
        res.getOrNull() ?: "فشل رفع هوية الشبكة"
    }

    fun pullNetworkIdentity() = runUserScopedSync("استعادة هوية الشبكة") { uid, email ->
        val res = syncManager.pullNetworkIdentityAndConfig(uid, email)
        res.getOrNull() ?: "فشل استعادة هوية الشبكة"
    }

    private fun runUserScopedSync(label: String, block: suspend (String, String) -> String) {
        val user = currentUser.value
        val uid = user?.uid ?: ""
        val email = user?.email ?: ""
        if (uid.isBlank() && email.isBlank()) {
            workScope.launch { runCatching { sharedUserMessage.emit("يرجى تسجيل الدخول أولاً") } }
            return
        }
        workScope.launch {
            try {
                sharedUserMessage.emit(block(uid, email))
            } catch (e: Exception) {
                sharedUserMessage.emit("خطأ في $label: ${e.message}")
            }
        }
    }

    fun setAutoSync(enabled: Boolean) {
        syncManager.setAutoSync(enabled)
    }

    fun signInWithGoogleOneTap(context: Context) {
        workScope.launch {
            try {
                val res = googleAuthManager.signInWithGoogleOneTap(context)
                if (res.isSuccess) {
                    val profile = res.getOrNull()
                    if (profile != null) {
                        val user = authManager.signInDirectly(profile.email, profile.displayName)
                        sharedUserMessage.emit("تم تسجيل الدخول بنجاح بحساب Google: ${profile.email}")
                        triggerInitialCloudSyncOnLogin(user)
                    }
                } else {
                    sharedUserMessage.emit(res.exceptionOrNull()?.localizedMessage ?: "فشل تسجيل الدخول عبر Google")
                }
            } catch (e: Exception) {
                sharedUserMessage.emit("خطأ في تسجيل الدخول عبر Google: ${e.message}")
            }
        }
    }

    fun signInDirectWithEmail(email: String, displayName: String = "") {
        googleAuthManager.signInDirectWithEmail(email, displayName)
        signInDirectly(email, displayName)
    }

    fun signOutGoogle() {
        performProtectedLogout(LogoutActionType.SIGN_OUT_GOOGLE)
    }

    fun activateLicenseKey(token: String, onResult: (Result<SubscriptionStatus>) -> Unit = {}) {
        val res = licenseManager.activateLicenseKey(token)
        res.onSuccess {
            workScope.launch { sharedUserMessage.emit("تهانينا! تم تفعيل الخطة الاحترافية (Pro) بنجاح.") }
        }.onFailure { e ->
            workScope.launch { sharedUserMessage.emit("فشل التفعيل: ${e.message}") }
        }
        onResult(res)
    }

    fun deactivateLicense() {
        licenseManager.deactivateLicense()
        workScope.launch { sharedUserMessage.emit("تم إلغاء تفعيل الترخيص والعودة إلى الخطة المجانية.") }
    }

    fun syncSubscriptionFromCloud(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        val user = currentUser.value
        if (user == null || user.uid.isBlank()) {
            onComplete(false, "يجب تسجيل الدخول أولاً للتحقق من الاشتراك السحابي.")
            return
        }
        workScope.launch {
            try {
                val data = syncManager.getCloudSubscriptionStatus(user.uid, user.email)
                if (data != null && data["tier"] != null) {
                    val tierStr = data["tier"].toString()
                    val expiry = (data["expirationEpochMs"] as? Number)?.toLong()
                    val name = data["customerName"]?.toString()
                    licenseManager.applyCloudSubscription(tierStr, expiry, name)
                    val msg = "تم مزامنة الاشتراك السحابي بنجاح: $tierStr"
                    sharedUserMessage.emit(msg)
                    onComplete(true, msg)
                } else {
                    onComplete(false, "لا يوجد اشتراك نشط مسجل في السحابة لهذا الحساب.")
                }
            } catch (e: Exception) {
                val err = "فشل التحقق من السحابة: ${e.message}"
                sharedUserMessage.emit(err)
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
        workScope.launch {
            val success = syncManager.setCloudSubscription(targetUid, tier, expiryMs, customerName)
            if (success) {
                val msg = "تم تفعيل الاشتراك السحابي للمستخدم [$targetUid] بنجاح."
                sharedUserMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = "فشل تحديث الاشتراك السحابي في Firestore."
                sharedUserMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun startProTrial(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        val res = licenseManager.startProTrial()
        workScope.launch {
            if (res.isSuccess) {
                val msg = "تم تفعيل تجربة Pro المجانية لمدة 7 أيام بنجاح!"
                sharedUserMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر تفعيل التجربة المجانية"
                sharedUserMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun activateEmergencyInvoiceExtension(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        val res = licenseManager.activateEmergencyExtension()
        workScope.launch {
            if (res.isSuccess) {
                showSubscriptionLimitDialog.value = false
                val msg = "تم تفعيل تمديد الطوارئ لمدة 48 ساعة لإتمام فواتيرك فوراً."
                sharedUserMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر تفعيل تمديد الطوارئ"
                sharedUserMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun refreshDynamicSubscriptionSettings() {
        workScope.launch {
            _subscriptionSettings.value = syncManager.fetchSubscriptionSettings()
        }
    }

    fun refreshUserSubscriptionRequests() {
        val uid = currentUser.value?.uid ?: return
        workScope.launch {
            _userSubscriptionRequests.value = syncManager.fetchUserSubscriptionRequests(uid)
        }
    }

    fun submitManualTransferRequest(
        tier: SubscriptionTier,
        durationMonths: Int,
        currency: PricingCurrency,
        expectedAmount: Long,
        paymentMethod: PaymentMethodConfig,
        senderReference: String,
        receiptUri: Uri?,
        onComplete: (Boolean, String) -> Unit
    ) {
        val user = currentUser.value
        if (user == null || user.uid.isBlank()) {
            onComplete(false, "يرجى تسجيل الدخول بحساب Google أولاً لإرسال طلب التفعيل.")
            return
        }
        workScope.launch {
            try {
                val base64 = if (receiptUri != null) {
                    val encRes = ReceiptImageCodec.encodeUriToBase64(getApplication(), receiptUri)
                    if (encRes.isFailure) {
                        onComplete(false, encRes.exceptionOrNull()?.message ?: "فشل تجهيز صورة الإيصال")
                        return@launch
                    }
                    encRes.getOrThrow()
                } else ""

                if (base64.isBlank()) {
                    onComplete(false, "يرجى إرفاق صورة إيصال التحويل قبل الإرسال.")
                    return@launch
                }

                val req = SubscriptionRequest(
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
                    sharedUserMessage.emit(msg)
                    onComplete(true, msg)
                } else {
                    val err = res.exceptionOrNull()?.message ?: "تعذر رفع طلب التفعيل إلى السحابة"
                    sharedUserMessage.emit(err)
                    onComplete(false, err)
                }
            } catch (e: Exception) {
                val err = "فشل إرسال الطلب: ${e.message}"
                sharedUserMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun saveAdminSubscriptionSettings(
        config: DynamicSubscriptionConfig,
        onComplete: (Boolean, String) -> Unit
    ) {
        workScope.launch {
            val res = syncManager.saveSubscriptionSettings(config)
            if (res.isSuccess) {
                _subscriptionSettings.value = config
                val msg = "تم حفظ إعدادات الدفع والأسعار في السحابة بنجاح."
                sharedUserMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = res.exceptionOrNull()?.message ?: "فشل حفظ إعدادات الاشتراك"
                sharedUserMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun loadAdminSubscriptionRequests() {
        workScope.launch {
            _isLoadingSubscriptionRequests.value = true
            val res = syncManager.fetchAllSubscriptionRequests()
            if (res.isSuccess) {
                _adminSubscriptionRequests.value = res.getOrDefault(emptyList())
            } else {
                sharedUserMessage.emit(res.exceptionOrNull()?.message ?: "تعذر جلب طلبات التفعيل")
            }
            _isLoadingSubscriptionRequests.value = false
        }
    }

    fun approveAdminSubscriptionRequest(
        request: SubscriptionRequest,
        approvedTier: SubscriptionTier,
        durationMonths: Int,
        onComplete: (Boolean, String) -> Unit
    ) {
        val adminEmail = currentUser.value?.email ?: "admin"
        workScope.launch {
            val res = syncManager.approveSubscriptionRequest(request, approvedTier, durationMonths, adminEmail)
            if (res.isSuccess) {
                loadAdminSubscriptionRequests()
                val msg = "تم اعتماد الطلب وتفعيل باقة ${approvedTier.shortBadgeAr} للعميل بنجاح."
                sharedUserMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = res.exceptionOrNull()?.message ?: "فشل اعتماد الطلب"
                sharedUserMessage.emit(err)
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
        workScope.launch {
            val res = syncManager.rejectSubscriptionRequest(requestId, reason, adminEmail)
            if (res.isSuccess) {
                loadAdminSubscriptionRequests()
                val msg = "تم رفض الطلب وإشعار العميل."
                sharedUserMessage.emit(msg)
                onComplete(true, msg)
            } else {
                val err = res.exceptionOrNull()?.message ?: "فشل رفض الطلب"
                sharedUserMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun recoverOrBindEmailIdentity(
        email: String,
        displayName: String = "",
        selectedRole: AppUserRole? = null,
        onResult: (EmailIdentityResolution) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val netIdHint = resolveCurrentNetworkId()
        val netNameHint = resolveCurrentNetworkName()
        val firebaseUidHint = runCatching {
            if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            } else ""
        }.getOrDefault("")
        workScope.launch {
            val res = authManager.recoverOrBindSessionByEmail(
                email = email,
                displayName = displayName,
                selectedRole = selectedRole,
                networkIdHint = netIdHint,
                networkNameHint = netNameHint,
                cloudIdentityLookup = { cleanEmail -> syncManager.fetchUserEmailIdentityFromCloud(cleanEmail) },
                cloudAccessCodeLookup = { netId, code -> syncManager.fetchAccessCodeFromCloud(netId, code) },
                cloudIdentityResultLookup = { cleanEmail -> syncManager.fetchUserEmailIdentityResultFromCloud(cleanEmail) },
                cloudAccessCodeResultLookup = { netId, code -> syncManager.fetchAccessCodeResultFromCloud(netId, code) },
                authUidHint = firebaseUidHint
            )
            if (res.isSuccess) {
                val resolution = res.getOrThrow()
                when (resolution) {
                    is EmailIdentityResolution.RestoredFromCloud -> {
                        val s = resolution.session
                        val tenantUid = firebaseUidHint.ifBlank { s.uid }
                        ensureWorkspaceBoundWithPendingSwitchGuard(tenantUid) { _ ->
                            syncManager.bindUserEmailIdentityToCloud(resolution.binding)
                            if (s.role == AppUserRole.POS_MERCHANT) {
                                onRefreshActivePosNetworkData()
                            } else if (s.role == AppUserRole.NETWORK_OWNER) {
                                triggerInitialCloudSyncOnLogin(s)
                                onSyncPosOrdersAndTickets(null)
                            } else {
                                onSyncPosOrdersAndTickets(null)
                            }
                            sharedUserMessage.emit("☁️ تم استرجاع هويتك السحابية تلقائياً (${s.role.badgeAr} • ${s.displayName})")
                            onResult(resolution)
                        }
                    }
                    is EmailIdentityResolution.NewOwnerSessionCreated -> {
                        val tenantUid = firebaseUidHint.ifBlank { resolution.session.uid }
                        ensureWorkspaceBoundWithPendingSwitchGuard(tenantUid) { _ ->
                            syncManager.bindUserEmailIdentityToCloud(resolution.binding)
                            triggerInitialCloudSyncOnLogin(resolution.session)
                            sharedUserMessage.emit("👑 تم ربط البريد الإلكتروني (${resolution.session.email}) بحساب مالك الشبكة")
                            onResult(resolution)
                        }
                    }
                    is EmailIdentityResolution.NewPosSessionCreated -> {
                        val tenantUid = firebaseUidHint.ifBlank { resolution.session.uid }
                        ensureWorkspaceBoundWithPendingSwitchGuard(tenantUid) { _ ->
                            onRefreshActivePosNetworkData()
                            sharedUserMessage.emit("🏪 تم تسجيل الدخول بنجاح لبوابة نقطة البيع (${resolution.session.email})")
                            onResult(resolution)
                        }
                    }
                    is EmailIdentityResolution.RequiresRoleCode -> {
                        onResult(resolution)
                    }
                }
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر التحقق من البريد الإلكتروني"
                sharedUserMessage.emit(err)
                onError(err)
            }
        }
    }

    fun signInWithGoogleForRoleGateway(
        context: Context,
        selectedRole: AppUserRole? = null,
        onResult: (EmailIdentityResolution) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        pendingGatewayRole = selectedRole
        pendingGatewayOnResult = onResult
        pendingGatewayOnError = onError
        isPendingRoleGatewayGoogleSignIn = true
        workScope.launch {
            try {
                val res = googleAuthManager.signInWithGoogleOneTap(context)
                if (res.isSuccess) {
                    isPendingRoleGatewayGoogleSignIn = false
                    val profile = res.getOrNull()
                    if (profile != null && profile.uid.isNotBlank()) {
                        ensureWorkspaceBoundWithPendingSwitchGuard(profile.uid) { _ ->
                            recordActiveUserHeartbeat(
                                uidOverride = profile.uid,
                                emailOverride = profile.email
                            )
                            recoverOrBindEmailIdentity(
                                email = profile.email,
                                displayName = profile.displayName,
                                selectedRole = selectedRole,
                                onResult = onResult,
                                onError = onError
                            )
                        }
                    } else {
                        onError("لم يتم العثور على جلسة FirebaseAuth صالحة بعد تسجيل دخول Google.")
                    }
                } else {
                    val err = res.exceptionOrNull()?.localizedMessage ?: "تعذر تسجيل الدخول بحساب Google عبر FirebaseAuth"
                    if (!err.contains("جاري فتح نافذة اختيار حساب Google")) {
                        isPendingRoleGatewayGoogleSignIn = false
                        refreshSigningDiagnostics()
                        onError(err)
                    }
                }
            } catch (e: Exception) {
                isPendingRoleGatewayGoogleSignIn = false
                refreshSigningDiagnostics()
                onError(e.localizedMessage ?: "تعذر تسجيل الدخول بحساب Google عبر FirebaseAuth")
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
        workScope.launch {
            val fbUid = runCatching {
                if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                    FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
                } else ""
            }.getOrDefault("")
            ensureWorkspaceBoundWithPendingSwitchGuard(fbUid.ifBlank { session.uid }) { _ ->
                authManager.buildCloudBindingForSession(session)?.let { binding ->
                    syncManager.bindUserEmailIdentityToCloud(binding)
                }
            }
        }
        onCompleted(session)
    }

    fun logoutAndReturnToRoleGateway(onLoggedOut: () -> Unit = {}) {
        performProtectedLogout(
            action = LogoutActionType.LOGOUT_TO_ROLE_GATEWAY,
            forceDiscardPending = false,
            onLoggedOut = onLoggedOut
        )
    }

    fun previewRoleFromAccessCode(entry: AccessCodeEntry, onActivated: () -> Unit = {}) {
        val session = authManager.activateRoleSessionFromEntry(entry)
        if (session.role == AppUserRole.POS_MERCHANT && !session.boundPartyId.isNullOrBlank()) {
            onLoadStatementOfAccount(session.boundPartyId, AccountConstants.ACCOUNTS_RECEIVABLE, null, null)
        }
        workScope.launch {
            sharedUserMessage.emit("تم التبديل إلى وضع المعاينة: ${entry.role.badgeAr} (${session.displayName})")
        }
        onActivated()
    }

    fun switchToNetworkOwnerRole(onSwitched: () -> Unit = {}) {
        authManager.switchToNetworkOwnerRole()
        workScope.launch {
            sharedUserMessage.emit("تمت العودة إلى وضع مالك الشبكة (صلاحيات كاملة)")
        }
        onSwitched()
    }

    fun release() {
        devicePullRetryJob?.cancel()
        devicePullRetryJob = null
        unregisterDevicePullConnectivityCallback()
        notificationRepository.stopRealtimeListener()
    }

    override fun onCleared() {
        release()
        super.onCleared()
    }
}
