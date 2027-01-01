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
import com.example.data.notifications.NotificationChannels
import com.example.data.notifications.NotificationRepository
import com.example.data.notifications.NotificationType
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
import com.example.domain.subscription.AdminCustomerInspectionResult
import com.example.domain.subscription.AdminSubscriberRecord
import com.example.domain.subscription.AppResellerProfile
import com.example.domain.subscription.DynamicSubscriptionConfig
import com.example.domain.subscription.PaymentMethodConfig
import com.example.domain.subscription.PricingCurrency
import com.example.domain.subscription.RepeatTrialConfirmationRequiredException
import com.example.domain.subscription.ResellerApplication
import com.example.domain.subscription.ResellerBusinessType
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
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val resolveCurrentOwnerName: () -> String = { "" },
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

    private val _adminSubscriptionRequestsError = MutableStateFlow<String?>(null)
    val adminSubscriptionRequestsError: StateFlow<String?> = _adminSubscriptionRequestsError.asStateFlow()

    private val _pendingAdminSubscriptionRequestsCount = MutableStateFlow(0)
    val pendingAdminSubscriptionRequestsCount: StateFlow<Int> = _pendingAdminSubscriptionRequestsCount.asStateFlow()

    private val _adminActiveSubscribers = MutableStateFlow<List<AdminSubscriberRecord>>(emptyList())
    val adminActiveSubscribers: StateFlow<List<AdminSubscriberRecord>> = _adminActiveSubscribers.asStateFlow()

    private val _isLoadingActiveSubscribers = MutableStateFlow(false)
    val isLoadingActiveSubscribers: StateFlow<Boolean> = _isLoadingActiveSubscribers.asStateFlow()

    private val _adminActiveSubscribersError = MutableStateFlow<String?>(null)
    val adminActiveSubscribersError: StateFlow<String?> = _adminActiveSubscribersError.asStateFlow()

    private val _inspectedCustomer = MutableStateFlow<AdminCustomerInspectionResult?>(null)
    val inspectedCustomer: StateFlow<AdminCustomerInspectionResult?> = _inspectedCustomer.asStateFlow()

    private val _isInspectingCustomer = MutableStateFlow(false)
    val isInspectingCustomer: StateFlow<Boolean> = _isInspectingCustomer.asStateFlow()

    private val _inspectCustomerError = MutableStateFlow<String?>(null)
    val inspectCustomerError: StateFlow<String?> = _inspectCustomerError.asStateFlow()

    private val _deviceLockConflict = MutableStateFlow<com.example.domain.subscription.DeviceLockConflictState?>(null)
    val deviceLockConflict: StateFlow<com.example.domain.subscription.DeviceLockConflictState?> = _deviceLockConflict.asStateFlow()

    private var subscriptionListenerRegistration: ListenerRegistration? = null
    private var deviceBindingListenerRegistration: ListenerRegistration? = null
    private var activeSubscriptionListenerUid: String? = null
    private var adminPendingRequestsListenerRegistration: ListenerRegistration? = null
    private var adminPendingInitialProcessed = false
    private val notifiedAdminRequestIds = mutableSetOf<String>()
    private val syncSubscriptionMutex = Mutex()
    private val deviceBindingMutex = Mutex()

    companion object {
        internal fun evaluateVerifiedCloudSession(
            session: UserSession?,
            fbUid: String?,
            fbEmail: String?,
            fbEmailVerified: Boolean,
            isDebugBuild: Boolean
        ): Boolean {
            if (session == null) return false
            val uid = session.uid.trim()
            val email = session.email.trim()
            if (uid.isBlank() || email.isBlank()) return false
            if (isDebugBuild) return true
            if (uid.startsWith("LOCAL_", ignoreCase = true) || uid.equals("OWNER_LOCAL", ignoreCase = true)) {
                return false
            }
            val cleanFbUid = fbUid?.trim().orEmpty()
            val cleanFbEmail = fbEmail?.trim().orEmpty()
            if (cleanFbUid.isBlank() || cleanFbEmail.isBlank() || !fbEmailVerified) return false
            if (!cleanFbEmail.equals(email, ignoreCase = true)) return false
            val sanitizedEmailKey = com.example.data.auth.CloudUserIdentityBinding.sanitizeEmailKey(cleanFbEmail)
            return uid == cleanFbUid || uid.equals(sanitizedEmailKey, ignoreCase = true)
        }

        internal fun resolveActiveListenerUid(
            session: UserSession?,
            authenticatedFirebaseUid: String
        ): String {
            if (session == null) return ""
            return authenticatedFirebaseUid.trim().ifBlank { session.uid.trim() }
        }
    }

    private fun resolveAuthenticatedFirebaseUid(): String {
        return runCatching {
            val appCtx = getApplication<Application>()
            if (FirebaseApp.getApps(appCtx).isNotEmpty()) {
                FirebaseAuth.getInstance().currentUser?.uid?.trim().orEmpty()
            } else ""
        }.getOrDefault("")
    }

    private fun isVerifiedCloudSession(session: UserSession?): Boolean {
        val fbUser = runCatching {
            val appCtx = getApplication<Application>()
            if (FirebaseApp.getApps(appCtx).isNotEmpty()) FirebaseAuth.getInstance().currentUser else null
        }.getOrNull()
        return evaluateVerifiedCloudSession(
            session = session,
            fbUid = fbUser?.uid,
            fbEmail = fbUser?.email,
            fbEmailVerified = fbUser?.isEmailVerified == true,
            isDebugBuild = BuildConfig.DEBUG
        )
    }

    private fun isVerifiedAdminSession(session: UserSession? = currentUser.value): Boolean {
        return isVerifiedCloudSession(session) && AdminAuthPolicy.isAdmin(session?.email)
    }

    val isAdmin: StateFlow<Boolean> = currentUser.map { user ->
        isVerifiedAdminSession(user)
    }.stateIn(workScope, SharingStarted.WhileSubscribed(5000), false)

    private val _platformUserStats = MutableStateFlow(PlatformUserStats())
    val platformUserStats: StateFlow<PlatformUserStats> = _platformUserStats.asStateFlow()

    private val _currentResellerProfile = MutableStateFlow<AppResellerProfile?>(null)
    val currentResellerProfile: StateFlow<AppResellerProfile?> = _currentResellerProfile.asStateFlow()

    private val _adminResellersList = MutableStateFlow<List<AppResellerProfile>>(emptyList())
    val adminResellersList: StateFlow<List<AppResellerProfile>> = _adminResellersList.asStateFlow()

    private val _isLoadingResellers = MutableStateFlow(false)
    val isLoadingResellers: StateFlow<Boolean> = _isLoadingResellers.asStateFlow()

    private val _adminResellersError = MutableStateFlow<String?>(null)
    val adminResellersError: StateFlow<String?> = _adminResellersError.asStateFlow()

    private val _resellerVouchers = MutableStateFlow<List<ActivationVoucher>>(emptyList())
    val resellerVouchers: StateFlow<List<ActivationVoucher>> = _resellerVouchers.asStateFlow()

    private val _adminInspectedResellerVouchers = MutableStateFlow<List<ActivationVoucher>>(emptyList())
    val adminInspectedResellerVouchers: StateFlow<List<ActivationVoucher>> = _adminInspectedResellerVouchers.asStateFlow()

    private val _isLoadingAdminResellerVouchers = MutableStateFlow(false)
    val isLoadingAdminResellerVouchers: StateFlow<Boolean> = _isLoadingAdminResellerVouchers.asStateFlow()

    private val _currentResellerApplication = MutableStateFlow<ResellerApplication?>(null)
    val currentResellerApplication: StateFlow<ResellerApplication?> = _currentResellerApplication.asStateFlow()

    private val _adminResellerApplications = MutableStateFlow<List<ResellerApplication>>(emptyList())
    val adminResellerApplications: StateFlow<List<ResellerApplication>> = _adminResellerApplications.asStateFlow()

    private val _isLoadingResellerApplications = MutableStateFlow(false)
    val isLoadingResellerApplications: StateFlow<Boolean> = _isLoadingResellerApplications.asStateFlow()

    private val _adminResellerApplicationsError = MutableStateFlow<String?>(null)
    val adminResellerApplicationsError: StateFlow<String?> = _adminResellerApplicationsError.asStateFlow()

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
                val verifiedSession = isVerifiedCloudSession(session)
                licenseManager.currentUserEmail = if (verifiedSession) session?.email else null
                val uid = resolveActiveListenerUid(session, resolveAuthenticatedFirebaseUid())
                if (uid.isNotBlank()) {
                    notificationRepository.startRealtimeListener(uid)
                    startSubscriptionRealtimeListener(uid)
                    launch { syncSubscriptionFromCloud(silentIfFree = true) }
                    launch { notificationRepository.syncCurrentFcmToken(uid) }
                    launch { recordActiveUserHeartbeat(uid) }
                    launch { refreshCurrentResellerProfile(uid) }
                    launch { refreshCurrentResellerApplication(uid) }
                    if (verifiedSession && AdminAuthPolicy.isAdmin(session?.email)) {
                        startAdminPendingRequestsListener()
                    } else {
                        stopAdminPendingRequestsListener()
                    }
                } else {
                    notificationRepository.stopRealtimeListener()
                    stopSubscriptionRealtimeListener()
                    stopAdminPendingRequestsListener()
                    _currentResellerProfile.value = null
                    _currentResellerApplication.value = null
                    _resellerVouchers.value = emptyList()
                    _adminInspectedResellerVouchers.value = emptyList()
                    _adminResellerApplications.value = emptyList()
                    _adminResellerApplicationsError.value = null
                    _adminResellersError.value = null
                    _adminSubscriptionRequests.value = emptyList()
                    _adminSubscriptionRequestsError.value = null
                    _adminActiveSubscribers.value = emptyList()
                    _adminActiveSubscribersError.value = null
                    _inspectedCustomer.value = null
                    _inspectCustomerError.value = null
                }
            }
        }
    }

    private fun resolveFirestoreInstance(): FirebaseFirestore? {
        return try {
            val appCtx = getApplication<Application>()
            FirebaseInitializer.ensureInitialized(appCtx)
            if (FirebaseApp.getApps(appCtx).isNotEmpty()) {
                val dbIdRes = appCtx.resources.getIdentifier("firestore_database_id", "string", appCtx.packageName)
                val dbId = if (dbIdRes != 0) runCatching { appCtx.getString(dbIdRes) }.getOrNull() else null
                if (!dbId.isNullOrBlank() && dbId != "(default)") {
                    FirebaseFirestore.getInstance(FirebaseApp.getInstance(), dbId)
                } else {
                    FirebaseFirestore.getInstance()
                }
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w("CloudAuthSessionVM", "Firestore unavailable for realtime listener: ${e.message}")
            null
        }
    }

    private fun startSubscriptionRealtimeListener(uid: String) {
        val cleanUid = resolveAuthenticatedFirebaseUid().ifBlank { uid.trim() }
        if (cleanUid.isBlank()) return
        if (activeSubscriptionListenerUid == cleanUid && subscriptionListenerRegistration != null) return

        stopSubscriptionRealtimeListener()
        val fs = resolveFirestoreInstance() ?: return
        activeSubscriptionListenerUid = cleanUid

        runCatching {
            subscriptionListenerRegistration = fs.collection("users")
                .document(cleanUid)
                .collection("subscription")
                .document("status")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w("CloudAuthSessionVM", "Subscription SnapshotListener error: ${error.message}")
                        return@addSnapshotListener
                    }
                    if (snapshot == null || !snapshot.exists()) return@addSnapshotListener
                    val data = snapshot.data ?: return@addSnapshotListener
                    val tierStr = data["tier"]?.toString()?.trim().orEmpty()
                    if (tierStr.isBlank()) return@addSnapshotListener

                    val expiry = (data["expirationEpochMs"] as? Number)?.toLong()
                    val name = data["customerName"]?.toString()
                    val isActive = data["isActive"] as? Boolean
                    val isTrial = (data["isTrial"] as? Boolean) == true
                    val source = data["source"]?.toString().orEmpty()

                    val previousStatus = licenseManager.subscriptionStatus.value
                    workScope.launch {
                        try {
                            val parsedTier = runCatching { SubscriptionTier.valueOf(tierStr.uppercase()) }
                                .getOrDefault(SubscriptionTier.FREE)
                            val sessionUser = currentUser.value
                            val verifiedAdmin = isVerifiedAdminSession(sessionUser)
                            val shouldEnforceBinding = parsedTier.isPaidTier &&
                                (isActive ?: true) &&
                                !verifiedAdmin
                            if (shouldEnforceBinding) {
                                val decision = deviceBindingMutex.withLock {
                                    syncManager.registerOrVerifyDeviceBinding(
                                        uid = cleanUid,
                                        deviceId = licenseManager.hardwareDeviceId,
                                        deviceModel = AnalyticsTracker.resolveDeviceModel(),
                                        userEmail = if (verifiedAdmin) sessionUser?.email else null
                                    )
                                }
                                when (decision) {
                                    is com.example.domain.subscription.DeviceBindingDecision.Blocked -> {
                                        _deviceLockConflict.value = decision.conflict
                                        if (licenseManager.subscriptionStatus.value.isPro) {
                                            licenseManager.deactivateLicense()
                                        }
                                        sharedUserMessage.emit(decision.conflict.messageArabic)
                                        return@launch
                                    }
                                    is com.example.domain.subscription.DeviceBindingDecision.VerificationError -> {
                                        sharedUserMessage.emit(decision.messageArabic)
                                        return@launch
                                    }
                                    else -> Unit
                                }
                            }
                            _deviceLockConflict.value = null
                            licenseManager.applyCloudSubscription(
                                tierName = tierStr,
                                expirationEpochMs = expiry,
                                customerName = name,
                                isActive = isActive,
                                isTrial = isTrial,
                                source = source
                            )
                            val updatedStatus = licenseManager.subscriptionStatus.value
                            recordActiveUserHeartbeat(cleanUid)

                            val newlyActivatedPaid = updatedStatus.isPro && !updatedStatus.isExpired && (
                                !previousStatus.isPro ||
                                    previousStatus.isTempReceiptActive ||
                                    previousStatus.tier != updatedStatus.tier ||
                                    previousStatus.isTrial != updatedStatus.isTrial
                            )
                            if (newlyActivatedPaid) {
                                val planLabel = if (updatedStatus.isTrial && updatedStatus.tier == SubscriptionTier.ENTERPRISE) {
                                    "تجربة Pro Max (7 أيام)"
                                } else {
                                    updatedStatus.tier.titleAr
                                }
                                sharedUserMessage.emit("مبارك! تم تفعيل $planLabel لحسابك بنجاح.")
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            Log.w("CloudAuthSessionVM", "Subscription SnapshotListener processing failed: ${t.message}")
                        }
                    }
                }
            deviceBindingListenerRegistration = fs.collection("users")
                .document(cleanUid)
                .collection("subscription")
                .document("device_binding")
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) return@addSnapshotListener
                    val sessionUser = currentUser.value
                    val verifiedAdmin = isVerifiedAdminSession(sessionUser)
                    if (verifiedAdmin) {
                        _deviceLockConflict.value = null
                        return@addSnapshotListener
                    }
                    if (!snapshot.exists()) {
                        // Document deleted by Admin Reset -> unlock and re-sync immediately.
                        val wasBlocked = _deviceLockConflict.value != null
                        _deviceLockConflict.value = null
                        if (wasBlocked || !licenseManager.subscriptionStatus.value.isPro) {
                            syncSubscriptionFromCloud(silentIfFree = true)
                        }
                        return@addSnapshotListener
                    }
                    val binding = syncManager.parseSubscriptionDeviceBinding(snapshot.data)
                    val decision = com.example.domain.subscription.DeviceBindingPolicy.evaluate(
                        binding = binding,
                        currentDeviceId = licenseManager.hardwareDeviceId,
                        userEmail = null
                    )
                    when (decision) {
                        is com.example.domain.subscription.DeviceBindingDecision.Blocked -> {
                            _deviceLockConflict.value = decision.conflict
                            if (licenseManager.subscriptionStatus.value.isPro) {
                                licenseManager.deactivateLicense()
                                workScope.launch {
                                    sharedUserMessage.emit(decision.conflict.messageArabic)
                                }
                            }
                        }
                        com.example.domain.subscription.DeviceBindingDecision.NeedsInitialOrSlotBind -> {
                            // Admin cleared boundDeviceIds or raised maxDevices -> re-sync to bind slot immediately.
                            _deviceLockConflict.value = null
                            syncSubscriptionFromCloud(silentIfFree = true)
                        }
                        com.example.domain.subscription.DeviceBindingDecision.Allowed -> {
                            _deviceLockConflict.value = null
                        }
                        is com.example.domain.subscription.DeviceBindingDecision.VerificationError -> Unit
                    }
                }
        }.onFailure {
            Log.w("CloudAuthSessionVM", "Failed to attach subscription listener: ${it.message}")
        }
    }

    private fun stopSubscriptionRealtimeListener() {
        runCatching { subscriptionListenerRegistration?.remove() }
        subscriptionListenerRegistration = null
        runCatching { deviceBindingListenerRegistration?.remove() }
        deviceBindingListenerRegistration = null
        activeSubscriptionListenerUid = null
    }

    private fun startAdminPendingRequestsListener() {
        if (adminPendingRequestsListenerRegistration != null) return
        val fs = resolveFirestoreInstance() ?: return
        adminPendingInitialProcessed = false

        runCatching {
            adminPendingRequestsListenerRegistration = fs.collection("subscription_requests")
                .whereEqualTo("status", SubscriptionRequest.STATUS_PENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w("CloudAuthSessionVM", "Admin pending requests listener error: ${error.message}")
                        return@addSnapshotListener
                    }
                    if (snapshot == null) return@addSnapshotListener
                    val pendingList = snapshot.documents
                        .map { doc -> SubscriptionRequest.fromMap(doc.id, doc.data.orEmpty()) }
                        .sortedByDescending { it.createdAtEpochMs }

                    _pendingAdminSubscriptionRequestsCount.value = pendingList.size

                    if (!adminPendingInitialProcessed) {
                        adminPendingInitialProcessed = true
                        pendingList.forEach { req ->
                            notifiedAdminRequestIds.add(req.id)
                        }
                        // Notify admin on fresh launch if there are unreviewed pending requests
                        pendingList.firstOrNull()?.let { latest ->
                            val countSuffix = if (pendingList.size > 1) " (+${pendingList.size - 1} طلبات أخرى)" else ""
                            workScope.launch {
                                notificationRepository.sendNotification(
                                    targetUid = "",
                                    notification = AppNotification(
                                        id = "admin_pending_req_${latest.id}",
                                        recipientUid = currentUser.value?.uid.orEmpty(),
                                        senderUid = latest.userId,
                                        networkId = "",
                                        title = "يوجد طلب تفعيل جديد بانتظار المراجعة",
                                        body = "${latest.customerName.ifBlank { latest.userEmail }} طلب باقة ${latest.requestedTier.shortBadgeAr} (${latest.expectedAmount} ${latest.currencyCode})$countSuffix.",
                                        type = NotificationType.SUBSCRIPTION_ALERT.name,
                                        deepLinkTarget = NotificationChannels.DEEP_LINK_ADMIN_SUBSCRIPTION_REQUESTS,
                                        referenceId = latest.id
                                    ),
                                    dispatchLocallyIfSelf = true
                                )
                            }
                        }
                    } else {
                        pendingList.forEach { req ->
                            if (req.id !in notifiedAdminRequestIds) {
                                notifiedAdminRequestIds.add(req.id)
                                workScope.launch {
                                    notificationRepository.sendNotification(
                                        targetUid = "",
                                        notification = AppNotification(
                                            id = "admin_pending_req_${req.id}",
                                            recipientUid = currentUser.value?.uid.orEmpty(),
                                            senderUid = req.userId,
                                            networkId = "",
                                            title = "طلب تفعيل اشتراك جديد!",
                                            body = "${req.customerName.ifBlank { req.userEmail }} أرسل سند تحويل لباقة ${req.requestedTier.shortBadgeAr} (${req.expectedAmount} ${req.currencyCode}).",
                                            type = NotificationType.SUBSCRIPTION_ALERT.name,
                                            deepLinkTarget = NotificationChannels.DEEP_LINK_ADMIN_SUBSCRIPTION_REQUESTS,
                                            referenceId = req.id
                                        ),
                                        dispatchLocallyIfSelf = true
                                    )
                                }
                            }
                        }
                    }
                }
        }.onFailure {
            Log.w("CloudAuthSessionVM", "Failed to attach admin pending requests listener: ${it.message}")
        }
    }

    private fun stopAdminPendingRequestsListener() {
        runCatching { adminPendingRequestsListenerRegistration?.remove() }
        adminPendingRequestsListenerRegistration = null
        adminPendingInitialProcessed = false
        notifiedAdminRequestIds.clear()
        _pendingAdminSubscriptionRequestsCount.value = 0
    }

    fun refreshCurrentResellerProfile(uidOverride: String? = null) {
        val uid = uidOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: resolveAuthenticatedFirebaseUid().ifBlank { currentUser.value?.uid?.trim().orEmpty() }
        if (uid.isBlank()) {
            _currentResellerProfile.value = null
            return
        }
        workScope.launch {
            runCatching {
                _currentResellerProfile.value = appResellerRepository.fetchResellerProfile(uid)
            }
        }
    }

    fun refreshCurrentResellerApplication(uidOverride: String? = null) {
        val uid = uidOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: resolveAuthenticatedFirebaseUid().ifBlank { currentUser.value?.uid?.trim().orEmpty() }
        if (uid.isBlank()) {
            _currentResellerApplication.value = null
            return
        }
        workScope.launch {
            runCatching {
                _currentResellerApplication.value = appResellerRepository.fetchResellerApplication(uid)
            }
        }
    }

    fun refreshCurrentResellerPortal() {
        val uid = resolveAuthenticatedFirebaseUid().ifBlank { currentUser.value?.uid?.trim().orEmpty() }
        if (uid.isBlank()) return
        workScope.launch {
            runCatching {
                val profile = appResellerRepository.fetchResellerProfile(uid)
                _currentResellerProfile.value = profile
                if (profile != null) {
                    _resellerVouchers.value = appResellerRepository.fetchResellerVouchers(uid)
                }
            }
        }
    }

    fun loadAdminResellers() {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) return
        workScope.launch {
            _isLoadingResellers.value = true
            _adminResellersError.value = null
            try {
                appResellerRepository.fetchAllResellers().fold(
                    onSuccess = { list -> _adminResellersList.value = list },
                    onFailure = { err ->
                        _adminResellersError.value = err.message ?: "تعذر تحميل قائمة الوكلاء."
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _adminResellersError.value = t.message ?: "حدث خطأ غير متوقع أثناء تحميل الوكلاء."
            } finally {
                _isLoadingResellers.value = false
            }
        }
    }

    fun upsertAppReseller(
        emailOrUid: String,
        name: String,
        phone: String,
        region: String,
        commissionPercentText: String,
        initialQuotas: Map<String, Int>,
        maxUnsettledBalanceSar: Long = 0L,
        onResult: (Result<AppResellerProfile>) -> Unit
    ) {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية إدارة الوكلاء محصورة بالمشرف الأعلى فقط.")))
            return
        }
        workScope.launch {
            val res = try {
                val bps = ResellerCommissionCalculator.percentToBps(commissionPercentText)
                appResellerRepository.upsertResellerByEmailOrUid(
                    emailOrUid = emailOrUid,
                    name = name,
                    phone = phone,
                    region = region,
                    commissionPercentBps = bps,
                    initialQuotas = initialQuotas,
                    isActive = true,
                    maxUnsettledBalanceSar = maxUnsettledBalanceSar
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (res.isSuccess) loadAdminResellers()
            onResult(res)
        }
    }

    fun setAppResellerActiveStatus(
        resellerUid: String,
        isActive: Boolean,
        onResult: (Result<AppResellerProfile>) -> Unit
    ) {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية تجميد/تفعيل الوكلاء محصورة بالمشرف الأعلى فقط.")))
            return
        }
        workScope.launch {
            val res = try {
                appResellerRepository.setResellerActiveStatus(resellerUid, isActive)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (res.isSuccess) loadAdminResellers()
            onResult(res)
        }
    }

    fun updateAppResellerDetails(
        resellerUid: String,
        name: String,
        phone: String,
        region: String,
        commissionPercentText: String,
        maxUnsettledBalanceSar: Long,
        onResult: (Result<AppResellerProfile>) -> Unit
    ) {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية تعديل بيانات الوكلاء محصورة بالمشرف الأعلى فقط.")))
            return
        }
        workScope.launch {
            val res = try {
                val bps = ResellerCommissionCalculator.percentToBps(commissionPercentText)
                appResellerRepository.updateResellerDetails(
                    resellerUid = resellerUid,
                    name = name,
                    phone = phone,
                    region = region,
                    commissionPercentBps = bps,
                    maxUnsettledBalanceSar = maxUnsettledBalanceSar
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (res.isSuccess) loadAdminResellers()
            onResult(res)
        }
    }

    fun loadResellerVouchersForAdmin(resellerUid: String) {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) return
        workScope.launch {
            _isLoadingAdminResellerVouchers.value = true
            try {
                _adminInspectedResellerVouchers.value = appResellerRepository.fetchResellerVouchers(resellerUid)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                _adminInspectedResellerVouchers.value = emptyList()
            } finally {
                _isLoadingAdminResellerVouchers.value = false
            }
        }
    }

    fun revokeAdminActivationVoucher(
        voucherCode: String,
        resellerUid: String,
        onResult: (Result<ActivationVoucher>) -> Unit
    ) {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية إلغاء أكواد التفعيل محصورة بالمشرف الأعلى فقط.")))
            return
        }
        workScope.launch {
            val res = try {
                appResellerRepository.revokeActivationVoucher(voucherCode)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (res.isSuccess && resellerUid.isNotBlank()) {
                loadResellerVouchersForAdmin(resellerUid)
            }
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
            val res = try {
                appResellerRepository.rechargeResellerQuotas(resellerUid, quotaDeltas)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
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
            val res = try {
                appResellerRepository.settleResellerAccount(resellerUid)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (res.isSuccess) loadAdminResellers()
            onResult(res)
        }
    }

    fun submitResellerApplication(
        fullName: String,
        phone: String,
        country: String,
        region: String,
        businessType: ResellerBusinessType,
        estimatedNetworksCount: Int,
        notes: String,
        onResult: (Result<ResellerApplication>) -> Unit
    ) {
        val session = currentUser.value
        val uid = resolveAuthenticatedFirebaseUid().ifBlank { session?.uid?.trim().orEmpty() }
        val email = session?.email?.trim().orEmpty()
        if (uid.isBlank() || email.isBlank() || !email.contains("@")) {
            onResult(Result.failure(IllegalStateException("يرجى تسجيل الدخول بحساب Google الموثّق أولاً لتقديم طلب الوكالة.")))
            return
        }
        workScope.launch {
            val res = try {
                val appModel = ResellerApplication(
                    applicantUid = uid,
                    applicantEmail = email,
                    fullName = fullName.trim(),
                    phone = phone.trim(),
                    country = country.trim(),
                    region = region.trim(),
                    businessType = businessType,
                    estimatedNetworksCount = estimatedNetworksCount.coerceAtLeast(1),
                    notes = notes.trim(),
                    acceptedTermsVersion = ResellerApplication.RESELLER_TERMS_VERSION,
                    createdAtEpochMs = System.currentTimeMillis()
                )
                appResellerRepository.submitResellerApplication(appModel)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
            res.onSuccess { saved ->
                _currentResellerApplication.value = saved
                sharedUserMessage.emit("تم استلام طلب الوكالة بنجاح! سيتم مراجعته وإشعارك فور الاعتماد.")
            }
            onResult(res)
        }
    }

    fun loadAdminResellerApplications() {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) return
        workScope.launch {
            _isLoadingResellerApplications.value = true
            _adminResellerApplicationsError.value = null
            try {
                appResellerRepository.fetchAllResellerApplications().fold(
                    onSuccess = { list -> _adminResellerApplications.value = list },
                    onFailure = { err ->
                        _adminResellerApplicationsError.value = err.message ?: "تعذر تحميل طلبات الوكالة."
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _adminResellerApplicationsError.value = t.message ?: "حدث خطأ غير متوقع أثناء تحميل طلبات الوكالة."
            } finally {
                _isLoadingResellerApplications.value = false
            }
        }
    }

    fun approveResellerApplication(
        application: ResellerApplication,
        commissionPercentText: String,
        maxUnsettledBalanceSar: Long,
        initialQuotas: Map<String, Int>,
        onResult: (Result<AppResellerProfile>) -> Unit
    ) {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية اعتماد طلبات الوكالة محصورة بالمشرف الأعلى فقط.")))
            return
        }
        val adminEmail = currentUser.value?.email.orEmpty()
        workScope.launch {
            val res = try {
                val bps = ResellerCommissionCalculator.percentToBps(commissionPercentText)
                appResellerRepository.approveResellerApplication(
                    application = application,
                    commissionPercentBps = bps,
                    maxUnsettledBalanceSar = maxUnsettledBalanceSar,
                    initialQuotas = initialQuotas,
                    adminEmail = adminEmail
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (res.isSuccess) {
                loadAdminResellerApplications()
                loadAdminResellers()
                sharedUserMessage.emit("تم اعتماد الوكيل (${application.fullName}) بنجاح وإرسال إشعار فوري له.")
            }
            onResult(res)
        }
    }

    fun rejectResellerApplication(
        applicantUid: String,
        reason: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        if (!AdminAuthPolicy.canManageAppResellers(currentUser.value?.email)) {
            onResult(Result.failure(SecurityException("صلاحية رفض طلبات الوكالة محصورة بالمشرف الأعلى فقط.")))
            return
        }
        val adminEmail = currentUser.value?.email.orEmpty()
        workScope.launch {
            val res = try {
                appResellerRepository.rejectResellerApplication(
                    applicantUid = applicantUid,
                    reason = reason,
                    adminEmail = adminEmail
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (res.isSuccess) {
                loadAdminResellerApplications()
                sharedUserMessage.emit("تم رفض طلب الوكالة وإشعار المتقدم بالسبب.")
            }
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
        val uid = resolveAuthenticatedFirebaseUid().ifBlank { currentUser.value?.uid?.trim().orEmpty() }
        if (uid.isBlank()) {
            onResult(Result.failure(IllegalStateException("يرجى تسجيل الدخول بحساب الوكيل أولاً.")))
            return
        }
        workScope.launch {
            val res = try {
                val salePriceSar = subscriptionSettings.value.priceInSar(quotaKey.tier, quotaKey.cycle)
                appResellerRepository.issueVoucherOrDirectActivate(
                    resellerUid = uid,
                    quotaKey = quotaKey,
                    salePriceSar = salePriceSar,
                    directDeviceId = directDeviceId
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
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
        val sessionUser = currentUser.value
        val uid = resolveAuthenticatedFirebaseUid().ifBlank { sessionUser?.uid?.trim().orEmpty() }
        if (uid.isBlank()) {
            onResult(Result.failure(IllegalStateException("يرجى تسجيل الدخول بحساب Google أولاً لتفعيل كود الوكيل.")))
            return
        }
        workScope.launch {
            try {
                val deviceId = licenseManager.hardwareDeviceId
                val verifiedAdmin = isVerifiedAdminSession(sessionUser)
                if (!verifiedAdmin) {
                    val bindingDecision = deviceBindingMutex.withLock {
                        syncManager.registerOrVerifyDeviceBinding(
                            uid = uid,
                            deviceId = deviceId,
                            deviceModel = AnalyticsTracker.resolveDeviceModel(),
                            userEmail = null
                        )
                    }
                    when (bindingDecision) {
                        is com.example.domain.subscription.DeviceBindingDecision.Blocked -> {
                            _deviceLockConflict.value = bindingDecision.conflict
                            if (licenseManager.subscriptionStatus.value.isPro) {
                                licenseManager.deactivateLicense()
                            }
                            sharedUserMessage.emit(bindingDecision.conflict.messageArabic)
                            onResult(Result.failure(IllegalStateException(bindingDecision.conflict.messageArabic)))
                            return@launch
                        }
                        is com.example.domain.subscription.DeviceBindingDecision.VerificationError -> {
                            sharedUserMessage.emit(bindingDecision.messageArabic)
                            onResult(Result.failure(IllegalStateException(bindingDecision.messageArabic)))
                            return@launch
                        }
                        else -> _deviceLockConflict.value = null
                    }
                }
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
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                onResult(Result.failure(t))
            }
        }
    }

    fun recordActiveUserHeartbeat(
        uidOverride: String? = null,
        emailOverride: String? = null,
        networkNameOverride: String? = null,
        ownerDisplayNameOverride: String? = null
    ) {
        val uid = uidOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: currentUser.value?.uid?.trim().orEmpty()
        if (uid.isBlank()) return
        val email = emailOverride?.trim()?.takeIf { it.contains("@") }
            ?: currentUser.value?.email?.trim()?.takeIf { it.contains("@") }
        val rawNetwork = networkNameOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: runCatching { resolveCurrentNetworkName().trim() }.getOrNull()?.takeIf { it.isNotBlank() }
        val networkName = rawNetwork?.takeUnless { it == "الشبكة الرئيسية" }
        val ownerDisplayName = ownerDisplayNameOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: runCatching { resolveCurrentOwnerName().trim() }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: currentUser.value?.displayName?.trim()?.takeIf { it.isNotBlank() }
        workScope.launch(Dispatchers.IO) {
            runCatching {
                val planName = runCatching { licenseManager.subscriptionStatus.value.tier.name }.getOrDefault("FREE")
                syncManager.recordUserHeartbeat(
                    uid = uid,
                    currentPlan = planName,
                    appVersion = BuildConfig.VERSION_NAME,
                    deviceModel = AnalyticsTracker.resolveDeviceModel(),
                    email = email,
                    networkName = networkName,
                    ownerDisplayName = ownerDisplayName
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
        if (!BuildConfig.DEBUG) {
            workScope.launch {
                sharedUserMessage.emit("يرجى تسجيل الدخول عبر حساب Google الرسمي للتحقق من الهوية.")
            }
            return
        }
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
        _deviceLockConflict.value = null
        syncManager.clearVerifiedDeviceBindingCache()
        runCatching {
            com.example.data.network.RouterProfilesRepository.getInstance(getApplication())
                .clearEphemeralSessionCreds()
        }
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
                        val user = authManager.signInDirectly(
                            email = profile.email,
                            displayName = profile.displayName,
                            photoUrl = profile.photoUrl,
                            authUidHint = profile.uid
                        )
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
        if (!BuildConfig.DEBUG) {
            workScope.launch {
                sharedUserMessage.emit("يرجى تسجيل الدخول عبر حساب Google الرسمي للتحقق من الهوية.")
            }
            return
        }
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

    fun syncSubscriptionFromCloud(
        silentIfFree: Boolean = false,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val user = currentUser.value
        val resolvedUid = resolveAuthenticatedFirebaseUid().ifBlank { user?.uid?.trim().orEmpty() }
        if (user == null || resolvedUid.isBlank()) {
            onComplete(false, "يجب تسجيل الدخول أولاً للتحقق من الاشتراك السحابي.")
            return
        }
        if (silentIfFree && syncSubscriptionMutex.isLocked) {
            return
        }
        workScope.launch {
            syncSubscriptionMutex.withLock {
                try {
                    val previousStatus = licenseManager.subscriptionStatus.value
                    val data = syncManager.getCloudSubscriptionStatus(resolvedUid, user.email)
                    if (data != null && data["tier"] != null) {
                        val tierStr = data["tier"].toString()
                        val expiry = (data["expirationEpochMs"] as? Number)?.toLong()
                        val name = data["customerName"]?.toString()
                        val isActive = data["isActive"] as? Boolean
                        val isTrial = (data["isTrial"] as? Boolean) == true
                        val source = data["source"]?.toString().orEmpty()
                        val parsedTier = runCatching { SubscriptionTier.valueOf(tierStr.uppercase()) }
                            .getOrDefault(SubscriptionTier.FREE)
                        val verifiedAdmin = isVerifiedAdminSession(user)
                        if (parsedTier.isPaidTier && (isActive ?: true) && !verifiedAdmin) {
                            val bindingDecision = deviceBindingMutex.withLock {
                                syncManager.registerOrVerifyDeviceBinding(
                                    uid = resolvedUid,
                                    deviceId = licenseManager.hardwareDeviceId,
                                    deviceModel = AnalyticsTracker.resolveDeviceModel(),
                                    userEmail = null
                                )
                            }
                            when (bindingDecision) {
                                is com.example.domain.subscription.DeviceBindingDecision.Blocked -> {
                                    _deviceLockConflict.value = bindingDecision.conflict
                                    if (licenseManager.subscriptionStatus.value.isPro) {
                                        licenseManager.deactivateLicense()
                                    }
                                    if (!silentIfFree) {
                                        sharedUserMessage.emit(bindingDecision.conflict.messageArabic)
                                    }
                                    onComplete(false, bindingDecision.conflict.messageArabic)
                                    return@withLock
                                }
                                is com.example.domain.subscription.DeviceBindingDecision.VerificationError -> {
                                    if (!silentIfFree) {
                                        sharedUserMessage.emit(bindingDecision.messageArabic)
                                    }
                                    onComplete(false, bindingDecision.messageArabic)
                                    return@withLock
                                }
                                else -> Unit
                            }
                        }
                        _deviceLockConflict.value = null
                        licenseManager.applyCloudSubscription(
                            tierName = tierStr,
                            expirationEpochMs = expiry,
                            customerName = name,
                            isActive = isActive,
                            isTrial = isTrial,
                            source = source
                        )
                        val updated = licenseManager.subscriptionStatus.value
                        recordActiveUserHeartbeat(resolvedUid)

                        if (updated.isPro && !updated.isExpired) {
                            val planLabel = if (updated.isTrial && updated.tier == SubscriptionTier.ENTERPRISE) {
                                "تجربة Pro Max (7 أيام)"
                            } else {
                                updated.tier.titleAr
                            }
                            val msg = "مبارك! تم تفعيل $planLabel لحسابك بنجاح."
                            if (!silentIfFree || !previousStatus.isPro || previousStatus.isTempReceiptActive || previousStatus.tier != updated.tier || previousStatus.isTrial != updated.isTrial) {
                                sharedUserMessage.emit(msg)
                            }
                            onComplete(true, msg)
                            return@withLock
                        }
                    }

                    // Fallback recovery: check if the user redeemed a Reseller Activation Voucher previously
                    val redeemedVouchers = syncManager.fetchRedeemedVouchersForUser(resolvedUid)
                    val now = System.currentTimeMillis()
                    val validVoucher = redeemedVouchers.firstOrNull { voucher ->
                        val months = voucher.durationMonths.coerceAtLeast(1)
                        val baseTime = (voucher.usedAtEpochMs ?: 0L).takeIf { it > 0L } ?: now
                        val expiryMs = baseTime + (months.toLong() * 30L * 24L * 60L * 60L * 1000L)
                        expiryMs > now
                    }
                    if (validVoucher != null) {
                        val verifiedAdmin = isVerifiedAdminSession(user)
                        if (!verifiedAdmin) {
                            val bindingDecision = deviceBindingMutex.withLock {
                                syncManager.registerOrVerifyDeviceBinding(
                                    uid = resolvedUid,
                                    deviceId = licenseManager.hardwareDeviceId,
                                    deviceModel = AnalyticsTracker.resolveDeviceModel(),
                                    userEmail = null
                                )
                            }
                            when (bindingDecision) {
                                is com.example.domain.subscription.DeviceBindingDecision.Blocked -> {
                                    _deviceLockConflict.value = bindingDecision.conflict
                                    if (licenseManager.subscriptionStatus.value.isPro) {
                                        licenseManager.deactivateLicense()
                                    }
                                    if (!silentIfFree) {
                                        sharedUserMessage.emit(bindingDecision.conflict.messageArabic)
                                    }
                                    onComplete(false, bindingDecision.conflict.messageArabic)
                                    return@withLock
                                }
                                is com.example.domain.subscription.DeviceBindingDecision.VerificationError -> {
                                    if (!silentIfFree) {
                                        sharedUserMessage.emit(bindingDecision.messageArabic)
                                    }
                                    onComplete(false, bindingDecision.messageArabic)
                                    return@withLock
                                }
                                else -> _deviceLockConflict.value = null
                            }
                        }
                        val recovered = licenseManager.activateFromResellerVoucher(validVoucher)
                        if (recovered.isSuccess) {
                            val updated = recovered.getOrThrow()
                            recordActiveUserHeartbeat(resolvedUid)
                            val msg = "تم استعادة اشتراك كود الوكيل (${updated.tier.titleAr}) تلقائياً بنجاح."
                            if (!silentIfFree || !previousStatus.isPro || previousStatus.tier != updated.tier) {
                                sharedUserMessage.emit(msg)
                            }
                            onComplete(true, msg)
                            return@withLock
                        }
                    }

                    val freeMsg = "لا يوجد اشتراك مدفوع نشط مسجل في السحابة لهذا الحساب حالياً."
                    if (!silentIfFree) {
                        sharedUserMessage.emit(freeMsg)
                    }
                    onComplete(false, freeMsg)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    val err = t.message?.takeIf { it.isNotBlank() } ?: "فشل التحقق من السحابة. تحقق من اتصال الإنترنت ثم أعد المحاولة."
                    if (!silentIfFree) {
                        sharedUserMessage.emit(err)
                    }
                    onComplete(false, err)
                }
            }
        }
    }

    fun setCloudSubscriptionForUser(
        targetUid: String,
        tier: String = "ENTERPRISE",
        months: Int = 12,
        customerName: String = "",
        isTrial: Boolean = false,
        allowRepeatTrial: Boolean = false,
        onRepeatTrialConfirmationRequired: ((RepeatTrialConfirmationRequiredException) -> Unit)? = null,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val adminEmail = currentUser.value?.email.orEmpty()
        workScope.launch {
            try {
                val effectiveTier = if (isTrial) SubscriptionTier.ENTERPRISE.name else tier
                val effectiveMonths = if (isTrial) 0 else months
                val effectiveSource = if (isTrial) "ADMIN_TRIAL_7D" else "DIRECT_ADMIN"
                val res = syncManager.setCloudSubscriptionDetailed(
                    targetEmailOrUid = targetUid,
                    tier = effectiveTier,
                    durationMonths = effectiveMonths,
                    explicitExpirationEpochMs = null,
                    customerName = customerName,
                    adminEmail = adminEmail,
                    source = effectiveSource,
                    sendClientNotification = true,
                    isTrial = isTrial,
                    allowRepeatTrial = allowRepeatTrial
                )
                res.fold(
                    onSuccess = { outcome ->
                        val identityLabel = outcome.resolvedEmail.ifBlank { outcome.resolvedUid }
                        val msg = when {
                            outcome.isTrial && outcome.isActive ->
                                "تم تفعيل تجربة Pro Max (7 أيام بدون فترة سماح إضافية) للحساب ($identityLabel) وإرسال إشعار فوري للعميل."
                            outcome.isActive -> {
                                val extText = if (outcome.extendedFromExisting) " (تم تمديد المدة فوق اشتراكه السابق)" else ""
                                "تم تفعيل ${outcome.tier.titleAr} للحساب ($identityLabel) وإرسال إشعار فوري للعميل$extText."
                            }
                            else ->
                                "تم إيقاف الاشتراك وإرجاع الحساب ($identityLabel) للباقة المجانية."
                        }
                        loadAdminActiveSubscribers()
                        loadPlatformUserStats()
                        sharedUserMessage.emit(msg)
                        onComplete(true, msg)
                    },
                    onFailure = { err ->
                        if (err is RepeatTrialConfirmationRequiredException && onRepeatTrialConfirmationRequired != null) {
                            onRepeatTrialConfirmationRequired(err)
                            onComplete(false, err.message.orEmpty())
                        } else {
                            val msg = err.message ?: "فشل تحديث الاشتراك السحابي في Firestore."
                            sharedUserMessage.emit(msg)
                            onComplete(false, msg)
                        }
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val msg = t.message ?: "حدث خطأ غير متوقع أثناء تحديث الاشتراك السحابي."
                sharedUserMessage.emit(msg)
                onComplete(false, msg)
            }
        }
    }

    fun suspendCloudSubscriptionForUser(
        targetEmailOrUid: String,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        setCloudSubscriptionForUser(
            targetUid = targetEmailOrUid,
            tier = SubscriptionTier.FREE.name,
            months = 0,
            customerName = "",
            onComplete = onComplete
        )
    }

    fun transferSubscriptionToThisDevice(
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val user = currentUser.value
        val uid = resolveAuthenticatedFirebaseUid().ifBlank { user?.uid.orEmpty() }
        if (uid.isBlank()) {
            onComplete(false, "يجب تسجيل الدخول بحساب Google أولاً.")
            return
        }
        workScope.launch {
            val res = syncManager.transferSubscriptionToThisDevice(
                uid = uid,
                deviceId = licenseManager.hardwareDeviceId,
                deviceModel = AnalyticsTracker.resolveDeviceModel()
            )
            res.fold(
                onSuccess = {
                    _deviceLockConflict.value = null
                    syncSubscriptionFromCloud(silentIfFree = false, onComplete = onComplete)
                },
                onFailure = { err ->
                    val msg = err.message ?: "تعذر نقل الاشتراك إلى هذا الجهاز."
                    sharedUserMessage.emit(msg)
                    onComplete(false, msg)
                }
            )
        }
    }

    fun adminResetDeviceBinding(
        targetUid: String,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val adminEmail = currentUser.value?.email.orEmpty()
        workScope.launch {
            val res = syncManager.adminResetDeviceBinding(targetUid, adminEmail)
            res.fold(
                onSuccess = {
                    loadAdminActiveSubscribers()
                    val msg = "تم فك ارتباط الجهاز للعميل بنجاح."
                    sharedUserMessage.emit(msg)
                    onComplete(true, msg)
                },
                onFailure = { err ->
                    val msg = err.message ?: "تعذر فك ارتباط الجهاز."
                    sharedUserMessage.emit(msg)
                    onComplete(false, msg)
                }
            )
        }
    }

    fun adminSetMaxDevicesForUser(
        targetUid: String,
        maxDevices: Int,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val adminEmail = currentUser.value?.email.orEmpty()
        workScope.launch {
            val res = syncManager.adminSetMaxDevicesForUser(targetUid, maxDevices, adminEmail)
            res.fold(
                onSuccess = { saved ->
                    loadAdminActiveSubscribers()
                    val msg = "تم تحديث الحد الأقصى للأجهزة إلى $saved."
                    sharedUserMessage.emit(msg)
                    onComplete(true, msg)
                },
                onFailure = { err ->
                    val msg = err.message ?: "تعذر تحديث حد الأجهزة."
                    sharedUserMessage.emit(msg)
                    onComplete(false, msg)
                }
            )
        }
    }

    fun loadAdminActiveSubscribers() {
        if (_isLoadingActiveSubscribers.value) return
        workScope.launch {
            _isLoadingActiveSubscribers.value = true
            _adminActiveSubscribersError.value = null
            try {
                val res = syncManager.fetchActiveCloudSubscriptions()
                res.fold(
                    onSuccess = { list ->
                        _adminActiveSubscribers.value = list
                    },
                    onFailure = { err ->
                        _adminActiveSubscribersError.value = err.message ?: "تعذر تحميل قائمة المشتركين."
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _adminActiveSubscribersError.value = t.message ?: "حدث خطأ غير متوقع أثناء تحميل المشتركين."
            } finally {
                _isLoadingActiveSubscribers.value = false
            }
        }
    }

    fun inspectCustomerSubscription(emailOrUid: String) {
        workScope.launch {
            _isInspectingCustomer.value = true
            _inspectCustomerError.value = null
            try {
                val res = syncManager.inspectCustomerSubscription(emailOrUid)
                res.fold(
                    onSuccess = { result ->
                        _inspectedCustomer.value = result
                    },
                    onFailure = { err ->
                        _inspectedCustomer.value = null
                        _inspectCustomerError.value = err.message ?: "تعذر فحص حالة حساب العميل."
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _inspectedCustomer.value = null
                _inspectCustomerError.value = t.message ?: "حدث خطأ غير متوقع أثناء فحص حساب العميل."
            } finally {
                _isInspectingCustomer.value = false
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
        stagedReceiptFilePath: String? = null,
        onComplete: (Boolean, String) -> Unit
    ) {
        val user = currentUser.value
        if (user == null || user.uid.isBlank()) {
            onComplete(false, "يرجى تسجيل الدخول بحساب Google أولاً لإرسال طلب التفعيل.")
            return
        }
        workScope.launch {
            try {
                // Guard against duplicate pending requests (prevents abusing 24h temp access)
                if (syncManager.hasPendingSubscriptionRequest(user.uid)) {
                    val dupMsg = "لديك طلب تفعيل قيد المراجعة حالياً. يرجى انتظار اعتماد الإدارة قبل إرسال طلب جديد."
                    sharedUserMessage.emit(dupMsg)
                    onComplete(false, dupMsg)
                    return@launch
                }

                val encRes: Result<String> = when {
                    !stagedReceiptFilePath.isNullOrBlank() ->
                        ReceiptImageCodec.encodeStagedFileToBase64(File(stagedReceiptFilePath))
                    receiptUri != null ->
                        ReceiptImageCodec.encodeUriToBase64Suspend(getApplication(), receiptUri)
                    else ->
                        Result.failure(IllegalArgumentException("يرجى إرفاق صورة إيصال التحويل قبل الإرسال."))
                }

                if (encRes.isFailure) {
                    val imgErr = encRes.exceptionOrNull()?.message ?: "فشل تجهيز صورة الإيصال"
                    onComplete(false, imgErr)
                    return@launch
                }
                val base64 = encRes.getOrThrow()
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
                    ReceiptImageCodec.deleteStagedFile(stagedReceiptFilePath)
                    val tempResult = licenseManager.tryActivateTemporaryReceiptAccess(tier)
                    refreshUserSubscriptionRequests()
                    val remoteNote = if (tier == SubscriptionTier.ENTERPRISE) {
                        " (ملاحظة: ميزة الدخول عن بُعد للراوتر تُفعَّل سحابياً فور اعتماد الإدارة لطلبك)"
                    } else ""
                    val msg = if (tempResult.isSuccess) {
                        "تم إرسال طلبك بنجاح وتفعيل الباقة مؤقتاً لمدة 24 ساعة لحين مراجعة الإدارة.$remoteNote"
                    } else {
                        "تم إرسال طلبك بنجاح للمراجعة الإدارية وسيتم تفعيل باقتك فور الاعتماد.$remoteNote"
                    }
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

    fun loadAdminSubscriptionRequests(statusFilter: String? = null) {
        workScope.launch {
            _isLoadingSubscriptionRequests.value = true
            _adminSubscriptionRequestsError.value = null
            try {
                val res = syncManager.fetchAllSubscriptionRequests(statusFilter = statusFilter)
                res.fold(
                    onSuccess = { list ->
                        _adminSubscriptionRequests.value = list
                        if (statusFilter.isNullOrBlank() || statusFilter.equals("ALL", ignoreCase = true)) {
                            _pendingAdminSubscriptionRequestsCount.value =
                                list.count { it.status == SubscriptionRequest.STATUS_PENDING }
                        }
                    },
                    onFailure = { err ->
                        val errMsg = err.message ?: "تعذر جلب طلبات التفعيل من السحابة"
                        _adminSubscriptionRequestsError.value = errMsg
                        sharedUserMessage.emit(errMsg)
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = t.message ?: "حدث خطأ غير متوقع أثناء جلب الطلبات."
                _adminSubscriptionRequestsError.value = errMsg
                sharedUserMessage.emit(errMsg)
            } finally {
                _isLoadingSubscriptionRequests.value = false
            }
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
            try {
                val res = syncManager.approveSubscriptionRequest(request, approvedTier, durationMonths, adminEmail)
                if (res.isSuccess) {
                    loadAdminSubscriptionRequests()
                    loadAdminActiveSubscribers()
                    loadPlatformUserStats()
                    val msg = "تم اعتماد الطلب وتفعيل ${approvedTier.titleAr} للعميل وإشعاره بنجاح."
                    sharedUserMessage.emit(msg)
                    onComplete(true, msg)
                } else {
                    val err = res.exceptionOrNull()?.message ?: "فشل اعتماد الطلب"
                    sharedUserMessage.emit(err)
                    onComplete(false, err)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val err = t.message ?: "حدث خطأ غير متوقع أثناء اعتماد الطلب"
                sharedUserMessage.emit(err)
                onComplete(false, err)
            }
        }
    }

    fun rejectAdminSubscriptionRequest(
        requestId: String,
        reason: String,
        targetUserId: String = "",
        onComplete: (Boolean, String) -> Unit
    ) {
        val adminEmail = currentUser.value?.email ?: "admin"
        workScope.launch {
            try {
                val res = syncManager.rejectSubscriptionRequest(
                    requestId = requestId,
                    reason = reason,
                    adminEmail = adminEmail,
                    targetUserId = targetUserId
                )
                if (res.isSuccess) {
                    loadAdminSubscriptionRequests()
                    val msg = "تم رفض الطلب وإشعار العميل فوراً."
                    sharedUserMessage.emit(msg)
                    onComplete(true, msg)
                } else {
                    val err = res.exceptionOrNull()?.message ?: "فشل رفض الطلب"
                    sharedUserMessage.emit(err)
                    onComplete(false, err)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val err = t.message ?: "حدث خطأ غير متوقع أثناء رفض الطلب"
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
        val fbUid = resolveAuthenticatedFirebaseUid()
        val session = authManager.completeOwnerOnboarding(
            email = email,
            displayName = displayName,
            networkId = fbUid.ifBlank { resolveCurrentNetworkId() },
            networkName = resolveCurrentNetworkName(),
            authUidHint = fbUid
        )
        workScope.launch {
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
        stopSubscriptionRealtimeListener()
        stopAdminPendingRequestsListener()
    }

    override fun onCleared() {
        release()
        super.onCleared()
    }
}
