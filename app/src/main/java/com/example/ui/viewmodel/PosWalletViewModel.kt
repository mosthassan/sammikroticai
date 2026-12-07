package com.example.ui.viewmodel

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.ledger.AccountConstants
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.core.model.UuidUtils
import com.example.core.time.AppClock
import com.example.data.analytics.AnalyticsTracker
import com.example.data.auth.AccessCodeEntry
import com.example.data.auth.AgentPermissions
import com.example.data.auth.AppUserRole
import com.example.data.auth.AuthManager
import com.example.data.auth.DocumentVerificationRecord
import com.example.data.auth.DocumentVerificationStatus
import com.example.data.auth.LinkedPosNetwork
import com.example.data.auth.PosPortalDocumentDto
import com.example.data.auth.PosPortalDocumentItemDto
import com.example.data.auth.PosPortalPackageDto
import com.example.data.auth.PosPortalSnapshot
import com.example.data.auth.PosPortalSnapshotPackager
import com.example.data.auth.PosPortalStatementLineDto
import com.example.data.auth.PosRestockOrder
import com.example.data.auth.PosRestockOrderItem
import com.example.data.auth.PosSupportTicket
import com.example.data.auth.RestockOrderStatus
import com.example.data.auth.RoleAccessPolicy
import com.example.data.auth.TicketCategory
import com.example.data.auth.TicketStatus
import com.example.data.auth.UserSession
import com.example.data.card.CardBatch
import com.example.data.ledger.InvoiceAllocationSpec
import com.example.data.ledger.LedgerWriter
import com.example.data.ledger.SalesItemSpec
import com.example.data.local.AppDatabase
import com.example.data.local.entity.CardPackageEntity
import com.example.data.local.entity.OrganizationEntity
import com.example.data.local.entity.PartyEntity
import com.example.data.network.NetworkRepository
import com.example.data.notifications.AppNotification
import com.example.data.notifications.NotificationChannels
import com.example.data.notifications.NotificationRepository
import com.example.data.notifications.NotificationType
import com.example.data.sync.CloudResult
import com.example.data.sync.FirestoreSyncManager
import com.example.data.wallet.DigitalWalletGenerationSummary
import com.example.data.wallet.ParsedVoucherCandidate
import com.example.data.wallet.PendingWalletDispatchStore
import com.example.data.wallet.PendingWalletVoucherDispatch
import com.example.data.wallet.PosWalletReservationPolicy
import com.example.data.wallet.SmartVoucherParser
import com.example.data.wallet.VoucherInspectionReport
import com.example.data.wallet.VoucherTransferPaymentMode
import com.example.data.wallet.VoucherTransferRecord
import com.example.data.wallet.WalletHolderRole
import com.example.data.wallet.WalletVoucher
import com.example.domain.subscription.SubscriptionLimits
import com.example.domain.usecase.StatementOfAccountUseCase
import com.example.util.LicenseManager
import com.example.util.WhatsAppDispatchTarget
import com.example.util.WhatsAppDispatcher
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Specialized ViewModel responsible for:
 * - Hierarchical Digital Voucher Wallet (vault ingestion, agent/POS distribution, atomic 1-tap WhatsApp sale)
 * - POS Portal snapshots, multi-network linking, and mutual document verification (digital handshake)
 * - POS Restock Orders & Support Tickets inbox and cloud synchronization
 * - Agent Invite Codes & POS Transparency Codes management
 */
class PosWalletViewModel(
    application: Application,
    private val db: AppDatabase = AppDatabase.getInstance(application),
    private val writer: LedgerWriter,
    private val networkRepository: NetworkRepository,
    private val notificationRepository: NotificationRepository,
    private val authManager: AuthManager,
    private val syncManager: FirestoreSyncManager,
    private val licenseManager: LicenseManager,
    private val statementOfAccountUseCase: StatementOfAccountUseCase = StatementOfAccountUseCase(db),
    private val organization: StateFlow<OrganizationEntity?> = MutableStateFlow(null),
    private val showSubscriptionLimitDialog: MutableStateFlow<Boolean> = MutableStateFlow(false),
    private val subscriptionLimitReason: MutableStateFlow<String> = MutableStateFlow("INVOICE"),
    private val onRefreshDashboard: () -> Unit = {},
    private val onCheckLowStockNotifications: () -> Unit = {},
    private val onLoadStatementOfAccount: (String, String, Long?, Long?) -> Unit = { _, _, _, _ -> },
    private val onClearCurrentPartyStatement: () -> Unit = {},
    private val sharedUserMessage: MutableSharedFlow<String> = MutableSharedFlow(extraBufferCapacity = 16),
    private val externalScope: CoroutineScope? = null
) : AndroidViewModel(application) {

    private val workScope: CoroutineScope
        get() = externalScope ?: viewModelScope

    val currentUser: StateFlow<UserSession?> = authManager.currentUser
    val activeRole: StateFlow<AppUserRole> = authManager.activeRole
    val activeAgentPermissions: StateFlow<AgentPermissions> = authManager.activeAgentPermissions
    val isOnboardingComplete: StateFlow<Boolean> = authManager.isOnboardingComplete
    val accessCodes: StateFlow<List<AccessCodeEntry>> = authManager.accessCodes
    val linkedPosNetworks: StateFlow<List<LinkedPosNetwork>> = authManager.linkedPosNetworks
    val documentVerifications: StateFlow<Map<String, DocumentVerificationRecord>> = authManager.documentVerifications

    private val allPartiesFlow: StateFlow<List<PartyEntity>> = db.partyDao().getAllPartiesFlow()
        .stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val posRestockOrders: StateFlow<List<PosRestockOrder>> = combine(
        authManager.posRestockOrders,
        activeRole,
        currentUser,
        allPartiesFlow
    ) { orders, role, session, parties ->
        val agentIds = resolveAgentIdsForSession(role, session)
        val assignedPartyIds = if (role == AppUserRole.DISTRIBUTOR_AGENT && agentIds.isNotEmpty()) {
            parties.filter { p ->
                val assigned = p.assignedAgentId?.trim().orEmpty()
                assigned.isNotBlank() && agentIds.any { it.equals(assigned, ignoreCase = true) }
            }.map { it.id }.toSet()
        } else emptySet()
        orders.filter { order ->
            order.isVisibleToRole(
                role = role,
                currentAgentIds = agentIds,
                currentUid = session?.uid,
                boundPartyId = session?.boundPartyId,
                assignedPartyIds = assignedPartyIds
            )
        }
    }.stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val posSupportTickets: StateFlow<List<PosSupportTicket>> = combine(
        authManager.posSupportTickets,
        activeRole,
        currentUser,
        allPartiesFlow
    ) { tickets, role, session, parties ->
        val agentIds = resolveAgentIdsForSession(role, session)
        val assignedPartyIds = if (role == AppUserRole.DISTRIBUTOR_AGENT && agentIds.isNotEmpty()) {
            parties.filter { p ->
                val assigned = p.assignedAgentId?.trim().orEmpty()
                assigned.isNotBlank() && agentIds.any { it.equals(assigned, ignoreCase = true) }
            }.map { it.id }.toSet()
        } else emptySet()
        tickets.filter { ticket ->
            ticket.isVisibleToRole(
                role = role,
                currentAgentIds = agentIds,
                currentUid = session?.uid,
                boundPartyId = session?.boundPartyId,
                assignedPartyIds = assignedPartyIds
            )
        }
    }.stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pendingPosInboxCount: StateFlow<Int> = combine(
        posRestockOrders,
        posSupportTickets,
        activeRole
    ) { orders, tickets, role ->
        val actionableOrders = if (role == AppUserRole.DISTRIBUTOR_AGENT) {
            orders.filter { !it.isFromAgent }
        } else orders
        val actionableTickets = if (role == AppUserRole.DISTRIBUTOR_AGENT) {
            tickets.filter { !it.isFromAgent }
        } else tickets
        val pendingOrders = actionableOrders.count {
            it.status == RestockOrderStatus.PENDING || it.status == RestockOrderStatus.PREPARING
        }
        val openTickets = actionableTickets.count {
            it.status == TicketStatus.OPEN || it.status == TicketStatus.IN_PROGRESS
        }
        pendingOrders + openTickets
    }.stateIn(workScope, SharingStarted.WhileSubscribed(5000), 0)

    internal val _cloudPortalSnapshot = MutableStateFlow<PosPortalSnapshot?>(null)
    val cloudPortalSnapshot: StateFlow<PosPortalSnapshot?> = _cloudPortalSnapshot.asStateFlow()

    private val _isLoadingPortalArchive = MutableStateFlow(false)
    val isLoadingPortalArchive: StateFlow<Boolean> = _isLoadingPortalArchive.asStateFlow()

    private val _isBulkRepublishingPosSnapshots = MutableStateFlow(false)
    val isBulkRepublishingPosSnapshots: StateFlow<Boolean> = _isBulkRepublishingPosSnapshots.asStateFlow()

    private var portalSnapshotListener: com.google.firebase.firestore.ListenerRegistration? = null
    private var portalSnapshotListenerScopeKey: String? = null

    private val _isLinkingPosNetwork = MutableStateFlow(false)
    val isLinkingPosNetwork: StateFlow<Boolean> = _isLinkingPosNetwork.asStateFlow()

    private val _posCloudSyncStatusByCode = MutableStateFlow<Map<String, String>>(emptyMap())
    val posCloudSyncStatusByCode: StateFlow<Map<String, String>> = _posCloudSyncStatusByCode.asStateFlow()

    val walletVouchers: StateFlow<List<WalletVoucher>> = syncManager.walletVouchersFlow

    val voucherTransfers: StateFlow<List<VoucherTransferRecord>> = combine(
        syncManager.voucherTransfersFlow,
        activeRole,
        currentUser
    ) { transfers, role, session ->
        val agentIds = resolveAgentIdsForSession(role, session)
        transfers.filter { transfer ->
            transfer.isVisibleToRole(
                role = role,
                currentAgentIds = agentIds,
                currentUid = session?.uid,
                boundPartyId = session?.boundPartyId
            )
        }
    }.stateIn(workScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val networkCloudPackages: StateFlow<List<CardPackageEntity>> = syncManager.networkPackagesFlow

    private val _isWalletSyncing = MutableStateFlow(false)
    val isWalletSyncing: StateFlow<Boolean> = _isWalletSyncing.asStateFlow()

    private val _walletSyncError = MutableStateFlow<String?>(null)
    val walletSyncError: StateFlow<String?> = _walletSyncError.asStateFlow()

    private val pendingDispatchStore = PendingWalletDispatchStore(application)
    private val _pendingVoucherDispatch = MutableStateFlow<PendingWalletVoucherDispatch?>(
        pendingDispatchStore.load()
    )
    val pendingVoucherDispatch: StateFlow<PendingWalletVoucherDispatch?> = _pendingVoucherDispatch.asStateFlow()

    private val _isConfirmingPendingVoucher = MutableStateFlow(false)
    val isConfirmingPendingVoucher: StateFlow<Boolean> = _isConfirmingPendingVoucher.asStateFlow()

    init {
        syncManager.activeAgentIdProvider = {
            resolveAgentIdsForSession(activeRole.value, currentUser.value).firstOrNull()
        }
        // Automatically reconcile any persisted pending reservation against live cloud voucher updates
        workScope.launch {
            walletVouchers.collect { latestVouchers ->
                val currentPending = _pendingVoucherDispatch.value ?: return@collect
                val reconciled = PosWalletReservationPolicy.reconcilePendingWithCloud(
                    pending = currentPending,
                    cloudVouchers = latestVouchers,
                    activeHolderId = resolveCurrentWalletHolderId(),
                    activeNetworkId = resolveCurrentNetworkId()
                )
                if (reconciled == null) {
                    _pendingVoucherDispatch.value = null
                    pendingDispatchStore.clear()
                }
            }
        }
    }

    fun resolveAgentIdsForSession(
        role: AppUserRole = activeRole.value,
        session: UserSession? = currentUser.value
    ): Set<String> {
        if (role != AppUserRole.DISTRIBUTOR_AGENT || session == null) return emptySet()
        return buildSet {
            session.agentId?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
            session.accessCode?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
    }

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
            workScope.launch {
                sharedUserMessage.emit("عذراً، إدارة الوكلاء متاحة لمالك الشبكة فقط.")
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
                workScope.launch {
                    sharedUserMessage.emit(SubscriptionLimits.AGENT_LIMIT_EXCEEDED_MESSAGE_AR)
                }
                return
            }
        }
        val netId = resolveCurrentNetworkId()
        val netName = resolveCurrentNetworkName()
        val oldEntry = existingCode?.let { code ->
            authManager.accessCodes.value.firstOrNull { it.code.equals(code, ignoreCase = true) }
        }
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
        workScope.launch {
            if (!oldEmail.isNullOrBlank() && oldEmail != newEmail) {
                syncManager.revokeAccessCodeInCloud(netId, entry.code, oldEmail)
            }
            val res = syncManager.syncAccessCodeToCloud(netId, entry)
            if (res.isSuccess) {
                if (agentEmail.isNotBlank()) {
                    sharedUserMessage.emit("☁️ تم تفعيل صلاحيات البريد ($agentEmail) سحابياً بنجاح")
                } else {
                    sharedUserMessage.emit("تم حفظ ملف الوكيل (${entry.agentName}) وإصدار الكود: ${entry.code}")
                }
            } else {
                val reason = res.exceptionOrNull()?.message ?: "تعذر حفظ بيانات الوكيل سحابياً"
                sharedUserMessage.emit("❌ خطأ في تفعيل السحابة: $reason")
            }
        }
    }

    fun updateAgentPermissions(code: String, permissions: AgentPermissions) {
        if (!RoleAccessPolicy.canAccessTeamAndCodesManager(activeRole.value)) {
            workScope.launch {
                sharedUserMessage.emit("عذراً، تعديل صلاحيات الوكلاء متاح لمالك الشبكة فقط.")
            }
            return
        }
        val updated = authManager.updateAgentPermissions(code, permissions) ?: return
        val netId = resolveCurrentNetworkId()
        workScope.launch {
            val res = syncManager.syncAccessCodeToCloud(netId, updated)
            if (res.isSuccess) {
                sharedUserMessage.emit("تم تحديث صلاحيات الوكيل (${updated.agentName}) بنجاح")
            } else {
                val reason = res.exceptionOrNull()?.message ?: "تعذر تحديث الصلاحيات سحابياً"
                sharedUserMessage.emit("❌ خطأ في تفعيل السحابة: $reason")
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
            workScope.launch {
                sharedUserMessage.emit("عذراً، ليس لديك صلاحية إصدار أكواد الشفافية لنقاط البيع.")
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
        workScope.launch {
            val res = syncManager.syncAccessCodeToCloud(netId, entry)
            if (res.isSuccess) {
                _posCloudSyncStatusByCode.value = _posCloudSyncStatusByCode.value + (entry.code to "SYNCED")
                publishPosPortalSnapshotForParty(partyId)
                if (partyEmail.isNotBlank()) {
                    sharedUserMessage.emit("☁️ تم تفعيل صلاحيات البريد ($partyEmail) سحابياً بنجاح")
                } else {
                    sharedUserMessage.emit("☁️ تم تفعيل كود الشفافية (${entry.code}) سحابياً لنقطة البيع (${entry.partyName})")
                }
            } else {
                val reason = res.exceptionOrNull()?.message ?: "تعذر حفظ كود نقطة البيع سحابياً"
                _posCloudSyncStatusByCode.value = _posCloudSyncStatusByCode.value + (entry.code to "FAILED:$reason")
                sharedUserMessage.emit("❌ خطأ في تفعيل السحابة: $reason")
            }
            onCloudSyncResult?.invoke(res)
        }
        return entry
    }

    fun setAccessCodeActive(code: String, isActive: Boolean) {
        if (!RoleAccessPolicy.canAccessTeamAndCodesManager(activeRole.value)) return
        val updated = authManager.setAccessCodeActive(code, isActive) ?: return
        val netId = resolveCurrentNetworkId()
        workScope.launch {
            if (isActive) {
                syncManager.syncAccessCodeToCloud(netId, updated)
                sharedUserMessage.emit("تم تفعيل الكود ${updated.code}")
            } else {
                syncManager.revokeAccessCodeInCloud(netId, updated.code, updated.email)
                sharedUserMessage.emit("تم إيقاف الكود ${updated.code}")
            }
        }
    }

    fun deleteAccessCode(code: String) {
        if (!RoleAccessPolicy.canAccessTeamAndCodesManager(activeRole.value)) return
        val deleted = authManager.deleteAccessCode(code) ?: return
        val netId = resolveCurrentNetworkId()
        workScope.launch {
            syncManager.revokeAccessCodeInCloud(netId, deleted.code, deleted.email)
            sharedUserMessage.emit("تم حذف الكود ${deleted.code} نهائياً وإلغاء صلاحياته السحابية")
        }
    }

    fun syncAccessCodesWithCloud() {
        val netId = resolveCurrentNetworkId()
        workScope.launch {
            val remote = syncManager.pullAllAccessCodes(netId)
            if (remote.isNotEmpty()) {
                authManager.mergeRemoteAccessCodes(remote)
            }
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
        workScope.launch {
            val res = authManager.loginWithAgentInviteCode(
                codeInput = codeInput,
                nameOrPinInput = nameOrPinInput,
                emailInput = emailInput,
                cloudLookup = { cleanCode -> syncManager.fetchAccessCodeFromCloud(netId, cleanCode) },
                cloudResultLookup = { cleanCode -> syncManager.fetchAccessCodeResultFromCloud(netId, cleanCode) }
            )
            if (res.isSuccess) {
                val session = res.getOrThrow()
                authManager.buildCloudBindingForSession(session)?.let { binding ->
                    syncManager.bindUserEmailIdentityToCloud(binding)
                }
                syncPosOrdersAndTicketsWithCloud()
                sharedUserMessage.emit("تم الدخول بوضع الوكيل الميداني: ${session.agentName ?: session.displayName}")
                onSuccess(session)
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر الدخول بكود الوكيل"
                sharedUserMessage.emit(err)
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
        workScope.launch {
            val res = authManager.loginWithPosTransparencyCode(
                codeInput = codeInput,
                emailInput = emailInput,
                cloudLookup = { cleanCode -> syncManager.fetchAccessCodeFromCloud(netId, cleanCode) },
                cloudResultLookup = { cleanCode -> syncManager.fetchAccessCodeResultFromCloud(netId, cleanCode) }
            )
            if (res.isSuccess) {
                val session = res.getOrThrow()
                val pid = session.boundPartyId
                if (!pid.isNullOrBlank()) {
                    val firebaseUid = runCatching {
                        if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                            FirebaseAuth.getInstance().currentUser?.uid
                        } else null
                    }.getOrNull()?.trim().orEmpty().ifBlank { session.uid }
                    val linkRes = syncManager.ensurePosNetworkLinkInCloud(
                        uid = firebaseUid,
                        networkId = session.networkId,
                        networkName = session.networkName,
                        partyId = pid,
                        partyName = session.boundPartyName ?: session.displayName,
                        accessCode = session.accessCode ?: codeInput
                    )
                    linkRes.getOrNull()?.let { link ->
                        authManager.upsertLinkedPosNetworkAndSwitch(link)
                    }
                    authManager.buildCloudBindingForSession(session)?.let { binding ->
                        syncManager.bindUserEmailIdentityToCloud(binding)
                    }
                    onLoadStatementOfAccount(pid, AccountConstants.ACCOUNTS_RECEIVABLE, null, null)
                    syncPartyVerificationsWithCloud(pid)
                    syncPosOrdersAndTicketsWithCloud(pid)
                    startSmartWalletRealtimeSync()
                }
                sharedUserMessage.emit("مرحباً بك في بوابة الشفافية الرقمية: ${session.boundPartyName ?: session.displayName}")
                onSuccess(session)
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر الدخول بكود نقطة البيع"
                sharedUserMessage.emit(err)
                onError(err)
            }
        }
    }

    fun linkNewPosNetworkByCode(
        codeInput: String,
        onSuccess: (LinkedPosNetwork) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        workScope.launch {
            _isLinkingPosNetwork.value = true
            try {
                val firebaseUid = runCatching {
                    if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                        FirebaseAuth.getInstance().currentUser?.uid
                    } else null
                }.getOrNull()?.trim().orEmpty()
                val effectiveUid = firebaseUid.ifBlank { currentUser.value?.uid.orEmpty() }

                when (val res = syncManager.linkPosNetworkByCode(effectiveUid, codeInput)) {
                    is CloudResult.Found -> {
                        val link = res.value
                        authManager.upsertLinkedPosNetworkAndSwitch(link)
                        refreshActivePosNetworkData()
                        sharedUserMessage.emit("✅ تم ربط شبكة (${link.networkName}) بنجاح")
                        onSuccess(link)
                    }
                    is CloudResult.NotFound -> {
                        onError("كود الشفافية غير موجود على الخادم. تأكد من كتابته أو اطلب من المالك/الوكيل إعادة المزامنة.")
                    }
                    is CloudResult.PermissionDenied -> {
                        onError("تعذر التحقق من الكود بسبب صلاحيات السحابة. تأكد من اتصالك وأبلغ مالك الشبكة.")
                    }
                    is CloudResult.Offline -> {
                        onError("لا يوجد اتصال بالإنترنت حالياً للتحقق من الكود على الخادم.")
                    }
                    is CloudResult.Failure -> {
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
        onClearCurrentPartyStatement()
        refreshActivePosNetworkData()
    }

    fun refreshActivePosNetworkData() {
        workScope.launch {
            val session = currentUser.value ?: return@launch
            if (session.role != AppUserRole.POS_MERCHANT) return@launch
            val firebaseUid = runCatching {
                if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                    FirebaseAuth.getInstance().currentUser?.uid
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
                onLoadStatementOfAccount(pid, AccountConstants.ACCOUNTS_RECEIVABLE, null, null)
                syncPartyVerificationsWithCloud(pid)
                syncPosOrdersAndTicketsWithCloud(pid)
                startSmartWalletRealtimeSync()
            }
        }
    }

    private suspend fun buildAndPublishPackagedSnapshotSync(
        partyId: String,
        netId: String,
        netName: String,
        publisherRole: AppUserRole
    ): Result<Unit> {
        val party = db.partyDao().getPartyById(partyId)
            ?: return Result.failure(IllegalArgumentException("لم يتم العثور على نقطة البيع"))
        val statement = statementOfAccountUseCase.generateStatement(
            partyId = partyId,
            controlAccountCode = AccountConstants.ACCOUNTS_RECEIVABLE,
            startDateEpochDay = null,
            endDateEpochDay = null
        )
        val docs = db.documentDao().getDocumentsByPartySync(partyId)
        val docIds = docs.map { it.id }
        val itemsByDocId = if (docIds.isNotEmpty()) {
            db.documentDao().getItemsForDocuments(docIds).groupBy { it.docId }
        } else {
            emptyMap()
        }
        val treasuriesById = db.treasuryDao().getAllTreasuriesSync().associateBy { it.id }
        val activeAllocations = db.allocationDao().getAllActiveAllocationsSync()
        val allocsByInvoiceId = activeAllocations.groupBy { it.invoiceDocId }
        val allocsByPaymentId = activeAllocations.groupBy { it.paymentDocId }
        val docNumberById = docs.associate { it.id to it.docNumber }
        val pkgs = db.cardPackageDao().getAllPackagesSync().filter { it.isActive }

        val allLinesChronological = statement.items.map { item ->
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
        }
        val allDocsNewestFirst = docs.sortedByDescending { it.createdAt }.map { doc ->
            val entries = db.journalDao().getEntriesForDocument(doc.id)
            val normalEntry = entries.firstOrNull { it.type == "NORMAL" } ?: entries.firstOrNull()
            val entryLines = normalEntry?.let { db.journalDao().getLinesForEntry(it.id) }.orEmpty()
            val treasuryLine = entryLines.firstOrNull {
                !it.treasuryId.isNullOrBlank() && it.accountCode in setOf("1101", "1102")
            } ?: entryLines.firstOrNull { !it.treasuryId.isNullOrBlank() }
            val treasuryName = treasuryLine?.treasuryId
                ?.let { treasuriesById[it]?.name }
                ?.takeIf { it.isNotBlank() }
                .orEmpty()
            val settledBaseMinor = when (doc.type) {
                "SALES_INVOICE" -> (allocsByInvoiceId[doc.id]?.sumOf { it.allocatedBaseMinor } ?: 0L)
                    .coerceAtMost(doc.totalBaseMinor)
                "RECEIPT_VOUCHER" -> doc.totalBaseMinor
                else -> 0L
            }
            val allocationNote = when (doc.type) {
                "RECEIPT_VOUCHER" -> {
                    val invNums = allocsByPaymentId[doc.id].orEmpty()
                        .mapNotNull { docNumberById[it.invoiceDocId] }
                        .distinct()
                    if (invNums.isNotEmpty()) {
                        "تخصيص سداد لفاتورة: " + invNums.joinToString("، ") { "#$it" }
                    } else {
                        ""
                    }
                }
                else -> ""
            }
            val docItems = itemsByDocId[doc.id].orEmpty().map { item ->
                PosPortalDocumentItemDto(
                    description = item.description.ifBlank { "كروت إنترنت" },
                    quantity = item.quantity,
                    unitPriceMinor = item.unitPriceMinor,
                    totalMinor = item.totalMinor
                )
            }
            PosPortalDocumentDto(
                docId = doc.id,
                docType = doc.type,
                docNumber = doc.docNumber,
                docDateEpochDay = doc.dateEpochDay,
                currency = doc.currency,
                totalOrigMinor = doc.totalMinor,
                totalBaseMinor = doc.totalBaseMinor,
                status = doc.status,
                memo = doc.notes.ifBlank { normalEntry?.memo.orEmpty() },
                exchangeRateMicros = doc.exchangeRateMicros,
                items = docItems,
                settledBaseMinor = settledBaseMinor,
                treasuryName = treasuryName,
                allocationNote = allocationNote
            )
        }
        val pkgDtos = pkgs.map { pkg ->
            PosPortalPackageDto(
                id = pkg.id,
                name = pkg.name,
                priceMinor = pkg.wholesalePriceMinor.takeIf { it > 0L } ?: pkg.retailPriceMinor,
                currencyCode = CurrencyCode.FUNCTIONAL.name
            )
        }

        val packaged = PosPortalSnapshotPackager.packageFullHistory(
            networkId = netId,
            networkName = netName,
            partyId = party.id,
            partyName = party.name,
            publisherRole = publisherRole,
            baseOpeningBalanceMinor = statement.openingBalanceMinor,
            closingBalanceMinor = statement.closingBalanceMinor,
            totalDebitMinor = statement.totalDebitMinor,
            totalCreditMinor = statement.totalCreditMinor,
            allStatementLinesChronological = allLinesChronological,
            allDocumentsNewestFirst = allDocsNewestFirst,
            packages = pkgDtos
        )
        return syncManager.publishPackagedPartyPortalSnapshot(
            networkId = netId,
            packaged = packaged,
            publisherRole = publisherRole
        )
    }

    fun publishPosPortalSnapshotForParty(partyId: String) {
        if (partyId.isBlank()) return
        val role = activeRole.value
        if (role != AppUserRole.NETWORK_OWNER && role != AppUserRole.DISTRIBUTOR_AGENT) return
        val netId = resolveCurrentNetworkId()
        val netName = resolveCurrentNetworkName()
        workScope.launch(Dispatchers.IO) {
            runCatching {
                buildAndPublishPackagedSnapshotSync(partyId, netId, netName, role)
            }
        }
    }

    /**
     * Network Owner bulk action: republishes full paginated historical snapshots (latest + archive pages)
     * for all active POS transparency code parties and any queued offline retries.
     */
    fun republishAllPosPortalSnapshots(onComplete: (succeeded: Int, total: Int) -> Unit = { _, _ -> }) {
        val role = activeRole.value
        if (role != AppUserRole.NETWORK_OWNER) {
            workScope.launch {
                sharedUserMessage.emit("هذه العملية متاحة لمالك الشبكة فقط.")
            }
            return
        }
        if (_isBulkRepublishingPosSnapshots.value) return
        val netId = resolveCurrentNetworkId()
        val netName = resolveCurrentNetworkName()

        workScope.launch(Dispatchers.IO) {
            _isBulkRepublishingPosSnapshots.value = true
            try {
                val posPartyIds = (
                    accessCodes.value
                        .filter { it.role == AppUserRole.POS_MERCHANT && it.isActive }
                        .mapNotNull { it.partyId?.takeIf { id -> id.isNotBlank() } } +
                        syncManager.getPendingPortalSnapshotParties()
                    ).distinct()

                if (posPartyIds.isEmpty()) {
                    sharedUserMessage.emit("لا توجد نقاط بيع مفعّلة بأكواد شفافية لإعادة نشر كشوفاتها.")
                    onComplete(0, 0)
                    return@launch
                }

                var succeeded = 0
                posPartyIds.forEach { pid ->
                    val res = runCatching {
                        buildAndPublishPackagedSnapshotSync(pid, netId, netName, AppUserRole.NETWORK_OWNER)
                    }.getOrNull()
                    if (res?.isSuccess == true) {
                        succeeded++
                    }
                }
                sharedUserMessage.emit("☁️ تم مزامنة ونشر السجل الكامل لـ $succeeded من ${posPartyIds.size} نقطة بيع بنجاح")
                onComplete(succeeded, posPartyIds.size)
            } finally {
                _isBulkRepublishingPosSnapshots.value = false
            }
        }
    }

    /**
     * Starts local Offline Cache hydration + Realtime Firestore Snapshot Listener on `portal_snapshot/latest`
     * for the active POS merchant session.
     */
    fun startPosPortalSnapshotRealtimeSync(onSnapshotUpdated: (PosPortalSnapshot) -> Unit = {}) {
        val session = currentUser.value ?: return
        if (session.role != AppUserRole.POS_MERCHANT) return
        val netId = resolveCurrentNetworkId()
        val pid = session.boundPartyId?.trim().orEmpty()
        if (netId.isBlank() || pid.isBlank()) return

        val scopeKey = "$netId|$pid"
        // Hydrate from local Offline Cache immediately so POS never sees a blank screen offline
        val cached = syncManager.loadLocalPortalSnapshotCache(netId, pid)
        if (cached != null && (_cloudPortalSnapshot.value == null || _cloudPortalSnapshot.value?.partyId != pid)) {
            _cloudPortalSnapshot.value = cached
            onSnapshotUpdated(cached)
        }

        if (portalSnapshotListenerScopeKey == scopeKey && portalSnapshotListener != null) return
        stopPosPortalSnapshotRealtimeSync()
        portalSnapshotListenerScopeKey = scopeKey
        portalSnapshotListener = syncManager.observePartyPortalSnapshot(netId, pid) { freshSnapshot ->
            _cloudPortalSnapshot.value = freshSnapshot
            onSnapshotUpdated(freshSnapshot)
        }
    }

    fun stopPosPortalSnapshotRealtimeSync() {
        runCatching { portalSnapshotListener?.remove() }
        portalSnapshotListener = null
        portalSnapshotListenerScopeKey = null
    }

    /**
     * Loads the next older archived history page (`archive_p{loaded + 1}`) for the active POS merchant,
     * merges it into [_cloudPortalSnapshot], and saves the enriched snapshot to local Offline Cache.
     */
    fun loadNextPosPortalArchivePage(onMerged: (PosPortalSnapshot) -> Unit = {}) {
        val current = _cloudPortalSnapshot.value ?: return
        if (!current.hasMoreArchivePages || _isLoadingPortalArchive.value) return
        val nextPageNumber = current.loadedArchivePages + 1
        workScope.launch(Dispatchers.IO) {
            _isLoadingPortalArchive.value = true
            try {
                val page = syncManager.fetchPartyPortalArchivePage(
                    networkId = current.networkId,
                    partyId = current.partyId,
                    pageNumber = nextPageNumber
                )
                if (page != null) {
                    val merged = current.mergeArchivePage(page)
                    _cloudPortalSnapshot.value = merged
                    syncManager.saveLocalPortalSnapshotCache(merged.networkId, merged.partyId, merged)
                    onMerged(merged)
                } else {
                    sharedUserMessage.emit("تعذر تحميل الصفحة الأرشيفية رقم $nextPageNumber. تأكد من الاتصال بالإنترنت.")
                }
            } finally {
                _isLoadingPortalArchive.value = false
            }
        }
    }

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
        workScope.launch {
            syncManager.syncDocumentVerificationToCloud(netId, effectivePartyId, record)
            sharedUserMessage.emit("✅ تم تأكيد الاستلام والمطابقة الرقمية للمستند بنجاح")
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
        workScope.launch {
            syncManager.syncDocumentVerificationToCloud(netId, effectivePartyId, record)
            sharedUserMessage.emit("⚠️ تم تسجيل الملاحظة / الاعتراض وإشعار إدارة الشبكة")
        }
    }

    fun syncPartyVerificationsWithCloud(partyId: String) {
        if (partyId.isBlank()) return
        val netId = resolveCurrentNetworkId()
        workScope.launch {
            val remote = syncManager.pullPartyDocumentVerifications(netId, partyId)
            if (remote.isNotEmpty()) {
                authManager.mergeRemoteDocumentVerifications(remote)
            }
            documentVerifications.value.values
                .filter { it.partyId == partyId && it.status != DocumentVerificationStatus.PENDING_POS_CONFIRMATION }
                .forEach { localRec ->
                    syncManager.syncDocumentVerificationToCloud(netId, partyId, localRec)
                }
        }
    }

    fun submitPosRestockOrder(
        partyId: String,
        partyName: String,
        items: List<PosRestockOrderItem>,
        note: String? = null,
        onSubmitted: (PosRestockOrder) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val session = currentUser.value
        val effectivePartyId = partyId.ifBlank { session?.boundPartyId.orEmpty() }
        val effectivePartyName = partyName.ifBlank {
            session?.boundPartyName ?: session?.displayName ?: "نقطة بيع"
        }
        val matchedAccessCode = accessCodes.value.firstOrNull {
            it.role == AppUserRole.POS_MERCHANT && it.partyId == effectivePartyId && it.isActive
        }
        val matchedParty = allPartiesFlow.value.firstOrNull { it.id == effectivePartyId }
        val assignedAgentId = session?.assignedAgentId?.takeIf { it.isNotBlank() }
            ?: matchedParty?.assignedAgentId?.takeIf { it.isNotBlank() }
            ?: matchedAccessCode?.assignedAgentId?.takeIf { it.isNotBlank() }
        val assignedAgentUid = session?.assignedAgentUid?.takeIf { it.isNotBlank() }
            ?: matchedAccessCode?.assignedAgentUid?.takeIf { it.isNotBlank() }
        val targetRecipientUid = NotificationRepository.resolvePosNotificationRecipient(
            assignedAgentUid = assignedAgentUid,
            assignedAgentId = assignedAgentId,
            networkOwnerUid = netId
        )

        try {
            val senderUid = session?.uid?.trim().orEmpty()
            val order = authManager.createPosRestockOrder(
                partyId = effectivePartyId,
                partyName = effectivePartyName,
                items = items,
                note = note,
                networkId = netId,
                assignedAgentId = assignedAgentId,
                targetRecipientUid = targetRecipientUid,
                senderRole = AppUserRole.POS_MERCHANT,
                senderUid = senderUid.takeIf { it.isNotBlank() },
                senderAgentId = null,
                targetRole = if (!assignedAgentId.isNullOrBlank()) AppUserRole.DISTRIBUTOR_AGENT else AppUserRole.NETWORK_OWNER
            )
            onSubmitted(order)
            workScope.launch {
                syncManager.syncPosRestockOrderToCloud(netId, order)
                val totalQty = items.sumOf { it.requestedQuantity }
                if (targetRecipientUid.isNotBlank()) {
                    notificationRepository.sendNotification(
                        targetUid = targetRecipientUid,
                        notification = AppNotification(
                            recipientUid = targetRecipientUid,
                            senderUid = senderUid,
                            networkId = netId,
                            title = "طلب كروت جديد من $effectivePartyName",
                            body = "طلب رقم #${order.orderId} بإجمالي $totalQty كرت.${if (!note.isNullOrBlank()) " ملاحظة: $note" else ""}",
                            type = NotificationType.POS_ORDER.name,
                            deepLinkTarget = NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS,
                            referenceId = order.orderId
                        ),
                        dispatchLocallyIfSelf = (targetRecipientUid == senderUid)
                    )
                }
                sharedUserMessage.emit("📦 تم إرسال طلب دفعة الكروت (#${order.orderId}) بنجاح")
            }
        } catch (e: Exception) {
            workScope.launch {
                sharedUserMessage.emit("تعذر إرسال الطلب: ${e.message}")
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
        workScope.launch {
            syncManager.syncPosRestockOrderToCloud(netId, updated)
            if (newStatus == RestockOrderStatus.FULFILLED || newStatus == RestockOrderStatus.PREPARING || newStatus == RestockOrderStatus.CANCELLED) {
                val targetUid = if (updated.isFromAgent) {
                    updated.senderUid?.trim()?.takeIf { it.isNotBlank() }
                        ?: updated.senderAgentId?.trim()?.takeIf { it.isNotBlank() }
                        ?: netId
                } else {
                    updated.senderUid?.trim()?.takeIf { it.isNotBlank() }
                        ?: updated.partyId.trim().ifBlank { netId }
                }
                val senderUid = currentUser.value?.uid?.trim().orEmpty()
                val statusTitle = when (newStatus) {
                    RestockOrderStatus.FULFILLED -> "تم اعتماد وتسليم طلب الكروت #${updated.orderId}"
                    RestockOrderStatus.PREPARING -> "جاري تجهيز طلب الكروت #${updated.orderId}"
                    RestockOrderStatus.CANCELLED -> "تم الاعتذار عن طلب الكروت #${updated.orderId}"
                    else -> "تحديث طلب الكروت #${updated.orderId}"
                }
                notificationRepository.sendNotification(
                    targetUid = targetUid,
                    notification = AppNotification(
                        recipientUid = targetUid,
                        senderUid = senderUid,
                        networkId = netId,
                        title = statusTitle,
                        body = "تم تحديث حالة طلب (${updated.partyName}) بواسطة $actorName إلى: ${newStatus.labelAr}.",
                        type = NotificationType.VOUCHER_APPROVED.name,
                        deepLinkTarget = NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS,
                        referenceId = updated.orderId
                    ),
                    dispatchLocallyIfSelf = (targetUid == senderUid)
                )
            }
            sharedUserMessage.emit("تم تحديث حالة الطلب (#${updated.orderId}) إلى: ${newStatus.badgeAr}")
        }
    }

    /**
     * Appends an in-app message/reply to a [PosRestockOrder] thread and sends a real-time
     * notification to the peer (Owner/Agent -> POS/Agent, or POS/Agent -> Agent/Owner).
     */
    fun replyToPosRestockOrder(
        orderId: String,
        messageText: String,
        newStatus: RestockOrderStatus? = null,
        onUpdated: (PosRestockOrder) -> Unit = {}
    ) {
        val cleanText = messageText.trim()
        if (cleanText.isBlank()) {
            workScope.launch { sharedUserMessage.emit("يرجى كتابة نص الرسالة أو الرد أولاً") }
            return
        }
        val netId = resolveCurrentNetworkId()
        val role = activeRole.value
        val session = currentUser.value
        val existingOrder = posRestockOrders.value.firstOrNull { it.orderId == orderId.trim() } ?: return
        val isResponder = (role == AppUserRole.NETWORK_OWNER) ||
            (role == AppUserRole.DISTRIBUTOR_AGENT && !existingOrder.isFromAgent)
        val senderName = when (role) {
            AppUserRole.NETWORK_OWNER -> session?.displayName?.takeIf { it.isNotBlank() }
                ?: session?.networkName?.takeIf { it.isNotBlank() }
                ?: "مالك الشبكة"
            AppUserRole.DISTRIBUTOR_AGENT -> session?.agentName?.takeIf { it.isNotBlank() }
                ?: session?.displayName?.takeIf { it.isNotBlank() }
                ?: "وكيل التوزيع"
            AppUserRole.POS_MERCHANT -> session?.boundPartyName?.takeIf { it.isNotBlank() }
                ?: existingOrder.partyName.ifBlank { "نقطة البيع" }
        }
        val senderUid = session?.uid?.trim().orEmpty()
        val updated = authManager.addPosRestockOrderMessage(
            orderId = orderId,
            senderRole = role,
            senderName = senderName,
            messageText = cleanText,
            isAdminResponder = isResponder,
            newStatus = newStatus,
            senderUid = senderUid.takeIf { it.isNotBlank() }
        ) ?: return
        onUpdated(updated)
        workScope.launch {
            syncManager.syncPosRestockOrderToCloud(netId, updated)
            val targetUid = if (isResponder) {
                updated.senderUid?.trim()?.takeIf { it.isNotBlank() }
                    ?: if (updated.isFromAgent) {
                        updated.senderAgentId?.trim()?.takeIf { it.isNotBlank() } ?: netId
                    } else {
                        updated.partyId.trim().ifBlank { netId }
                    }
            } else {
                if (role == AppUserRole.DISTRIBUTOR_AGENT) {
                    netId
                } else {
                    updated.targetRecipientUid?.trim()?.takeIf { it.isNotBlank() }
                        ?: updated.assignedAgentId?.trim()?.takeIf { it.isNotBlank() }
                        ?: netId
                }
            }
            if (targetUid.isNotBlank()) {
                val statusSuffix = if (newStatus != null) " (${newStatus.labelAr})" else ""
                val title = if (isResponder) {
                    "رد جديد على طلب الكروت #${updated.orderId}$statusSuffix"
                } else {
                    "رسالة من ${updated.partyName} بخصوص طلب #${updated.orderId}"
                }
                notificationRepository.sendNotification(
                    targetUid = targetUid,
                    notification = AppNotification(
                        recipientUid = targetUid,
                        senderUid = senderUid,
                        networkId = netId,
                        title = title,
                        body = "$senderName: ${cleanText.take(150)}",
                        type = NotificationType.POS_ORDER.name,
                        deepLinkTarget = NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS,
                        referenceId = updated.orderId
                    ),
                    dispatchLocallyIfSelf = (targetUid == senderUid)
                )
            }
            sharedUserMessage.emit("💬 تم إرسال الرسالة على طلب الكروت (#${updated.orderId}) بنجاح")
        }
    }

    /**
     * Allows a [AppUserRole.DISTRIBUTOR_AGENT] to independently submit a card restock order
     * directly upward to the [AppUserRole.NETWORK_OWNER].
     */
    fun submitAgentRestockOrderToOwner(
        items: List<PosRestockOrderItem>,
        note: String? = null,
        onSubmitted: (PosRestockOrder) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val session = currentUser.value
        val agentId = session?.agentId?.takeIf { it.isNotBlank() }
            ?: session?.accessCode?.takeIf { it.isNotBlank() }
            ?: session?.uid?.takeIf { it.isNotBlank() }
            ?: "AGENT"
        val agentName = session?.agentName?.takeIf { it.isNotBlank() }
            ?: session?.displayName?.takeIf { it.isNotBlank() }
            ?: "وكيل التوزيع"
        val senderUid = session?.uid?.trim().orEmpty()

        try {
            val order = authManager.createPosRestockOrder(
                partyId = agentId,
                partyName = agentName,
                items = items,
                note = note,
                networkId = netId,
                assignedAgentId = null,
                targetRecipientUid = netId,
                senderRole = AppUserRole.DISTRIBUTOR_AGENT,
                senderUid = senderUid.takeIf { it.isNotBlank() },
                senderAgentId = agentId,
                targetRole = AppUserRole.NETWORK_OWNER
            )
            onSubmitted(order)
            workScope.launch {
                syncManager.syncPosRestockOrderToCloud(netId, order)
                val totalQty = items.sumOf { it.requestedQuantity }
                if (netId.isNotBlank()) {
                    notificationRepository.sendNotification(
                        targetUid = netId,
                        notification = AppNotification(
                            recipientUid = netId,
                            senderUid = senderUid,
                            networkId = netId,
                            title = "طلب كروت جديد من الوكيل $agentName",
                            body = "طلب رقم #${order.orderId} بإجمالي $totalQty كرت.${if (!note.isNullOrBlank()) " ملاحظة: $note" else ""}",
                            type = NotificationType.POS_ORDER.name,
                            deepLinkTarget = NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS,
                            referenceId = order.orderId
                        ),
                        dispatchLocallyIfSelf = (netId == senderUid)
                    )
                }
                sharedUserMessage.emit("📦 تم إرسال طلب الكروت (#${order.orderId}) إلى مالك الشبكة بنجاح")
            }
        } catch (e: Exception) {
            workScope.launch {
                sharedUserMessage.emit("تعذر إرسال الطلب: ${e.message}")
            }
        }
    }

    /**
     * Allows a [AppUserRole.DISTRIBUTOR_AGENT] to independently submit a complaint or support message
     * directly upward to the [AppUserRole.NETWORK_OWNER].
     */
    fun submitAgentSupportTicketToOwner(
        category: TicketCategory,
        message: String,
        voucherCode: String? = null,
        onSubmitted: (PosSupportTicket) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val session = currentUser.value
        val agentId = session?.agentId?.takeIf { it.isNotBlank() }
            ?: session?.accessCode?.takeIf { it.isNotBlank() }
            ?: session?.uid?.takeIf { it.isNotBlank() }
            ?: "AGENT"
        val agentName = session?.agentName?.takeIf { it.isNotBlank() }
            ?: session?.displayName?.takeIf { it.isNotBlank() }
            ?: "وكيل التوزيع"
        val senderUid = session?.uid?.trim().orEmpty()

        try {
            val ticket = authManager.createPosSupportTicket(
                partyId = agentId,
                partyName = agentName,
                category = category,
                message = message,
                voucherCode = voucherCode,
                networkId = netId,
                assignedAgentId = null,
                targetRecipientUid = netId,
                senderRole = AppUserRole.DISTRIBUTOR_AGENT,
                senderUid = senderUid.takeIf { it.isNotBlank() },
                senderAgentId = agentId,
                targetRole = AppUserRole.NETWORK_OWNER
            )
            onSubmitted(ticket)
            workScope.launch {
                syncManager.syncPosSupportTicketToCloud(netId, ticket)
                if (netId.isNotBlank()) {
                    notificationRepository.sendNotification(
                        targetUid = netId,
                        notification = AppNotification(
                            recipientUid = netId,
                            senderUid = senderUid,
                            networkId = netId,
                            title = "رسالة / شكوى جديدة من الوكيل $agentName",
                            body = "${category.labelAr}: ${message.take(140)}",
                            type = NotificationType.COMPLAINT.name,
                            deepLinkTarget = NotificationChannels.DEEP_LINK_POS_INBOX_TICKETS,
                            referenceId = ticket.ticketId
                        ),
                        dispatchLocallyIfSelf = (netId == senderUid)
                    )
                }
                sharedUserMessage.emit("💬 تم إرسال الرسالة / الشكوى (#${ticket.ticketId}) إلى مالك الشبكة بنجاح")
            }
        } catch (e: Exception) {
            workScope.launch {
                sharedUserMessage.emit("تعذر إرسال الشكوى: ${e.message}")
            }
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
        val session = currentUser.value
        val effectivePartyId = partyId.ifBlank { session?.boundPartyId.orEmpty() }
        val effectivePartyName = partyName.ifBlank {
            session?.boundPartyName ?: session?.displayName ?: "نقطة بيع"
        }
        val matchedAccessCode = accessCodes.value.firstOrNull {
            it.role == AppUserRole.POS_MERCHANT && it.partyId == effectivePartyId && it.isActive
        }
        val matchedParty = allPartiesFlow.value.firstOrNull { it.id == effectivePartyId }
        val assignedAgentId = session?.assignedAgentId?.takeIf { it.isNotBlank() }
            ?: matchedParty?.assignedAgentId?.takeIf { it.isNotBlank() }
            ?: matchedAccessCode?.assignedAgentId?.takeIf { it.isNotBlank() }
        val assignedAgentUid = session?.assignedAgentUid?.takeIf { it.isNotBlank() }
            ?: matchedAccessCode?.assignedAgentUid?.takeIf { it.isNotBlank() }
        val targetRecipientUid = NotificationRepository.resolvePosNotificationRecipient(
            assignedAgentUid = assignedAgentUid,
            assignedAgentId = assignedAgentId,
            networkOwnerUid = netId
        )

        try {
            val senderUid = session?.uid?.trim().orEmpty()
            val ticket = authManager.createPosSupportTicket(
                partyId = effectivePartyId,
                partyName = effectivePartyName,
                category = category,
                message = message,
                voucherCode = voucherCode,
                networkId = netId,
                assignedAgentId = assignedAgentId,
                targetRecipientUid = targetRecipientUid,
                senderRole = AppUserRole.POS_MERCHANT,
                senderUid = senderUid.takeIf { it.isNotBlank() },
                senderAgentId = null,
                targetRole = if (!assignedAgentId.isNullOrBlank()) AppUserRole.DISTRIBUTOR_AGENT else AppUserRole.NETWORK_OWNER
            )
            onSubmitted(ticket)
            workScope.launch {
                syncManager.syncPosSupportTicketToCloud(netId, ticket)
                if (targetRecipientUid.isNotBlank()) {
                    notificationRepository.sendNotification(
                        targetUid = targetRecipientUid,
                        notification = AppNotification(
                            recipientUid = targetRecipientUid,
                            senderUid = senderUid,
                            networkId = netId,
                            title = "بلاغ وشكوى جديدة من $effectivePartyName",
                            body = "${category.labelAr}: ${message.take(140)}",
                            type = NotificationType.COMPLAINT.name,
                            deepLinkTarget = NotificationChannels.DEEP_LINK_POS_INBOX_TICKETS,
                            referenceId = ticket.ticketId
                        ),
                        dispatchLocallyIfSelf = (targetRecipientUid == senderUid)
                    )
                }
                sharedUserMessage.emit("💬 تم إرسال البلاغ (#${ticket.ticketId}) بنجاح")
            }
        } catch (e: Exception) {
            workScope.launch {
                sharedUserMessage.emit("تعذر إرسال البلاغ: ${e.message}")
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
        workScope.launch {
            syncManager.syncPosSupportTicketToCloud(netId, updated)
            if (updated.isFromAgent) {
                val targetUid = updated.senderUid?.trim()?.takeIf { it.isNotBlank() }
                    ?: updated.senderAgentId?.trim()?.takeIf { it.isNotBlank() }
                    ?: ""
                val senderUid = currentUser.value?.uid?.trim().orEmpty()
                if (targetUid.isNotBlank()) {
                    notificationRepository.sendNotification(
                        targetUid = targetUid,
                        notification = AppNotification(
                            recipientUid = targetUid,
                            senderUid = senderUid,
                            networkId = netId,
                            title = "رد مالك الشبكة على البلاغ #${updated.ticketId}",
                            body = updated.adminReply?.take(140) ?: "تم تحديث حالة البلاغ إلى: ${newStatus.labelAr}",
                            type = NotificationType.COMPLAINT.name,
                            deepLinkTarget = NotificationChannels.DEEP_LINK_POS_INBOX_TICKETS,
                            referenceId = updated.ticketId
                        ),
                        dispatchLocallyIfSelf = (targetUid == senderUid)
                    )
                }
            }
            sharedUserMessage.emit("تم تحديث حالة البلاغ (#${updated.ticketId}) إلى: ${newStatus.badgeAr}")
        }
    }

    fun syncPosOrdersAndTicketsWithCloud(partyId: String? = null) {
        val netId = resolveCurrentNetworkId()
        val role = activeRole.value
        val session = currentUser.value
        val agentIds = resolveAgentIdsForSession(role, session)
        val currentUid = session?.uid
        workScope.launch {
            val remoteOrders = syncManager.pullPosRestockOrders(
                networkId = netId,
                partyId = partyId,
                role = role,
                agentIds = agentIds,
                currentUid = currentUid
            )
            if (remoteOrders.isNotEmpty()) {
                authManager.mergeRemotePosRestockOrders(remoteOrders)
            }
            posRestockOrders.value
                .filter { partyId.isNullOrBlank() || it.partyId == partyId }
                .forEach { localOrder ->
                    syncManager.syncPosRestockOrderToCloud(netId, localOrder)
                }

            val remoteTickets = syncManager.pullPosSupportTickets(
                networkId = netId,
                partyId = partyId,
                role = role,
                agentIds = agentIds,
                currentUid = currentUid
            )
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

    fun resolveCurrentWalletHolderRole(): WalletHolderRole {
        return when (activeRole.value) {
            AppUserRole.NETWORK_OWNER -> WalletHolderRole.ADMIN
            AppUserRole.DISTRIBUTOR_AGENT -> WalletHolderRole.AGENT
            AppUserRole.POS_MERCHANT -> WalletHolderRole.POS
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

    fun syncNetworkPackagesForActiveRole() {
        val netId = resolveCurrentNetworkId()
        if (netId.isBlank() || netId == "DEFAULT_ORG") return
        val role = activeRole.value
        workScope.launch {
            if (role == AppUserRole.NETWORK_OWNER) {
                val localPackages = runCatching { db.cardPackageDao().getAllPackagesSync() }.getOrDefault(emptyList())
                if (localPackages.isNotEmpty()) {
                    syncManager.syncAllCardPackagesToCloud(netId, localPackages)
                }
            } else {
                syncManager.pullNetworkCardPackages(netId)
            }
        }
    }

    fun startSmartWalletRealtimeSync() {
        val session = currentUser.value
        val role = activeRole.value
        if (role == AppUserRole.POS_MERCHANT && session?.boundPartyId.isNullOrBlank()) {
            _walletSyncError.value = null
            return
        }
        val netId = resolveCurrentNetworkId()
        if (netId.isBlank() || (role == AppUserRole.POS_MERCHANT && netId == "DEFAULT_ORG")) {
            return
        }
        val agentIds = resolveAgentIdsForSession(role, session)
        val currentUid = session?.uid
        val boundPartyId = session?.boundPartyId
        syncNetworkPackagesForActiveRole()
        workScope.launch {
            _isWalletSyncing.value = true
            _walletSyncError.value = null
            if (role == AppUserRole.POS_MERCHANT && !boundPartyId.isNullOrBlank() && session != null) {
                // Self-heal users/{firebaseUid}/linked_pos_networks/{netId} BEFORE querying wallet_vouchers
                val firebaseUid = runCatching {
                    if (FirebaseApp.getApps(getApplication()).isNotEmpty()) {
                        FirebaseAuth.getInstance().currentUser?.uid
                    } else null
                }.getOrNull()?.trim().orEmpty().ifBlank { session.uid }
                if (firebaseUid.isNotBlank()) {
                    syncManager.ensurePosNetworkLinkInCloud(
                        uid = firebaseUid,
                        networkId = netId,
                        networkName = session.networkName,
                        partyId = boundPartyId,
                        partyName = session.boundPartyName ?: session.displayName,
                        accessCode = session.accessCode.orEmpty()
                    )
                }
            }
            syncManager.attachWalletRealtimeListeners(
                networkId = netId,
                role = role,
                agentIds = agentIds,
                currentUid = currentUid,
                boundPartyId = boundPartyId
            )
            val res = syncManager.refreshWalletVouchersFromCloud(
                networkId = netId,
                role = role,
                agentIds = agentIds,
                currentUid = currentUid,
                boundPartyId = boundPartyId
            )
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
        onResult: (VoucherInspectionReport) -> Unit,
        onError: (String) -> Unit
    ) {
        val netId = resolveCurrentNetworkId()
        workScope.launch {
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
                sharedUserMessage.emit(err)
                onError(err)
            }
        }
    }

    fun saveVouchersBatchToVault(
        candidates: List<ParsedVoucherCandidate>,
        profileName: String,
        packageId: String,
        unitPrice: Long,
        onSuccess: (Int) -> Unit,
        onError: (String) -> Unit
    ) {
        val netId = resolveCurrentNetworkId()
        workScope.launch {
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
                        val today = AppClock.todayLocalDate().toEpochDay()
                        writer.receiveCardStock(
                            packageId = packageId,
                            quantity = savedCount,
                            dateEpochDay = today,
                            notes = "تغذية خزينة الكروت السحابية ($profileName)"
                        )
                    }
                }
                sharedUserMessage.emit("✅ تم حفظ $savedCount كرت ($profileName) في الخزينة السحابية بنجاح")
                onSuccess(savedCount)
            } else {
                val err = res.exceptionOrNull()?.message ?: "فشل حفظ الكروت في الخزينة السحابية"
                sharedUserMessage.emit(err)
                onError(err)
            }
        }
    }

    fun distributeVouchersToHolder(
        toHolderId: String,
        toHolderName: String,
        toHolderRole: WalletHolderRole,
        partyId: String?,
        packageId: String,
        profileName: String,
        unitPrice: Long,
        quantity: Int,
        paymentMode: VoucherTransferPaymentMode,
        treasuryId: String = "TR_MAIN_YER",
        onSuccess: (VoucherTransferRecord) -> Unit,
        onError: (String) -> Unit
    ) {
        val netId = resolveCurrentNetworkId()
        val fromHolderId = resolveCurrentWalletHolderId()
        val fromHolderName = resolveCurrentWalletHolderName()
        val fromHolderRole = resolveCurrentWalletHolderRole()

        workScope.launch {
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
                if (effectiveAccountingUnitPriceMinor > 0L) {
                    runCatching {
                        val now = AppClock.todayLocalDate()
                        val fiscalYear = now.year
                        val today = now.toEpochDay()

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
                            description = "تغذية محفظة كروت ($profileName) - $toHolderName",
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

                        if (paymentMode == VoucherTransferPaymentMode.CASH) {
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
                        onRefreshDashboard()
                        publishPosPortalSnapshotForParty(targetParty.id)
                    }.onFailure { ledgerErr ->
                        Log.w("PosWalletViewModel", "Ledger link on voucher transfer warning: ${ledgerErr.message}")
                    }
                }
                val senderUid = currentUser.value?.uid?.trim().orEmpty()
                val recipientUid = toHolderId.trim().ifBlank { partyId?.trim().orEmpty() }.ifBlank { netId }
                if (recipientUid.isNotBlank()) {
                    notificationRepository.sendNotification(
                        targetUid = recipientUid,
                        notification = AppNotification(
                            recipientUid = recipientUid,
                            senderUid = senderUid,
                            networkId = netId,
                            title = "تم إيداع $quantity كرت في محفظتك",
                            body = "تم اعتماد وتحويل $quantity كرت من باقة ($profileName) إلى محفظة ($toHolderName) بنجاح.",
                            type = NotificationType.VOUCHER_APPROVED.name,
                            deepLinkTarget = NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS,
                            referenceId = record.transferId
                        ),
                        dispatchLocallyIfSelf = true
                    )
                }
                onCheckLowStockNotifications()
                AnalyticsTracker.logPosVoucherTransferred(
                    context = getApplication(),
                    quantity = quantity
                )
                sharedUserMessage.emit("🔄 تم تحويل $quantity كرت ($profileName) إلى محفظة ($toHolderName) بنجاح")
                onSuccess(record)
            } else {
                val err = res.exceptionOrNull()?.message ?: "تعذر تحويل الكروت إلى المحفظة"
                sharedUserMessage.emit(err)
                onError(err)
            }
        }
    }

    fun completeInjectedBatchToDigitalWallet(
        batch: CardBatch,
        stockPackageId: String,
        recipientHolderId: String,
        recipientHolderName: String,
        recipientHolderRole: WalletHolderRole,
        recipientPartyId: String? = null,
        recipientPhone: String = "",
        paymentMode: VoucherTransferPaymentMode = VoucherTransferPaymentMode.CREDIT,
        treasuryId: String = "TR_MAIN_YER",
        onSuccess: (DigitalWalletGenerationSummary) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        workScope.launch {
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
                    AnalyticsTracker.logVouchersGenerated(
                        context = getApplication(),
                        quantity = injectedCards.size
                    )
                }

                val candidates = injectedCards.mapIndexed { idx, card ->
                    ParsedVoucherCandidate(
                        code = card.username.trim(),
                        password = if (card.password.trim() == card.username.trim()) "" else card.password.trim(),
                        lineIndex = idx + 1
                    )
                }

                if (candidates.isEmpty()) {
                    val err = "لا توجد كروت مولّدة في الدفعة لحفظها في المحفظة"
                    sharedUserMessage.emit(err)
                    onError(err)
                    return@launch
                }

                val isOwnerVault = recipientHolderRole == WalletHolderRole.ADMIN
                val isPosRecipient = recipientHolderRole == WalletHolderRole.POS
                val resolvedPosPartyId = recipientPartyId?.trim()?.takeIf { it.isNotBlank() }
                    ?: recipientHolderId.trim().takeIf { it.isNotBlank() && !it.startsWith("POS-", ignoreCase = true) && !it.equals("POS", ignoreCase = true) }
                val cleanRecipientId = when {
                    isOwnerVault -> "ADMIN"
                    isPosRecipient -> resolvedPosPartyId.orEmpty()
                    else -> recipientHolderId.trim().ifBlank { resolvedPosPartyId.orEmpty() }.ifBlank { "AGENT" }
                }
                if (isPosRecipient && cleanRecipientId.isBlank()) {
                    val err = "يرجى اختيار نقطة بيع مرتبطة بطرف مالي صالح قبل التوليد للمحفظة"
                    sharedUserMessage.emit(err)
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
                    VoucherTransferRecord(
                        networkId = netId,
                        fromHolderId = "ADMIN",
                        fromHolderName = resolveCurrentWalletHolderName(),
                        fromHolderRole = WalletHolderRole.ADMIN,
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
                    sharedUserMessage.emit(err)
                    onError(err)
                    return@launch
                }

                val queuedOffline = syncManager.lastWalletSaveQueuedOffline

                if (!batch.isStockAdded && resolvedPackageId.isNotBlank()) {
                    runCatching {
                        val stockDocId = "CARD_BATCH_INJECTION:${batch.id}"
                        val existingMovement = db.cardPackageDao().getStockMovementByDocId(stockDocId)
                        if (existingMovement == null) {
                            val today = AppClock.todayLocalDate().toEpochDay()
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

                if (!isOwnerVault && wholesalePriceMinor > 0L) {
                    val now = AppClock.todayLocalDate()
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

                    if (paymentMode == VoucherTransferPaymentMode.CASH && totalWholesaleMinor > 0L) {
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

                onRefreshDashboard()
                if (!isOwnerVault) {
                    publishPosPortalSnapshotForParty(recipientPartyId?.takeIf { it.isNotBlank() } ?: cleanRecipientId)
                }

                val summary = DigitalWalletGenerationSummary(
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

                sharedUserMessage.emit(
                    if (queuedOffline) {
                        "✅ تم حقن $quantity كرت في الميكروتك وحفظها في طابور المزامنة المحلي لمحفظة ($cleanRecipientName)"
                    } else {
                        "✅ تم حقن $quantity كرت في الميكروتك وإيداعها في محفظة ($cleanRecipientName) بنجاح"
                    }
                )
                onSuccess(summary)
            } catch (e: Exception) {
                val err = "تعذر إتمام إيداع الدفعة في المحفظة الرقمية أو القيد المحاسبي: ${e.message}"
                sharedUserMessage.emit(err)
                onError(err)
            }
        }
    }

    fun sellAndDispatchVoucherViaWhatsApp(
        context: Context,
        profileName: String,
        packageId: String = "",
        customerPhone: String = "",
        onSold: (WalletVoucher, String) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val sellerId = resolveCurrentWalletHolderId()
        val sellerName = resolveCurrentWalletHolderName()
        if (sellerId.isBlank()) {
            val err = "يرجى ربط حساب نقطة البيع بالشبكة عبر كود الشفافية أولاً لتفعيل المحفظة"
            workScope.launch { sharedUserMessage.emit(err) }
            onError(err)
            return
        }

        workScope.launch {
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
        onSold: (WalletVoucher, String) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        val netId = resolveCurrentNetworkId()
        val sellerId = resolveCurrentWalletHolderId()
        val sellerName = resolveCurrentWalletHolderName()
        if (sellerId.isBlank()) {
            val err = "يرجى ربط حساب نقطة البيع بالشبكة عبر كود الشفافية أولاً لتفعيل المحفظة"
            workScope.launch { sharedUserMessage.emit(err) }
            onError(err)
            return
        }

        workScope.launch {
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
        res: Result<WalletVoucher>,
        customerPhone: String,
        onSold: (WalletVoucher, String) -> Unit,
        onError: (String) -> Unit
    ) {
        val netConfig = networkRepository.config.value
        val netName = resolveCurrentNetworkName()
        if (res.isSuccess) {
            val soldVoucher = res.getOrThrow()
            runCatching {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = ClipData.newPlainText("Voucher Code", soldVoucher.code)
                clipboard?.setPrimaryClip(clip)
            }

            val message = SmartVoucherParser.buildWhatsAppVoucherMessage(
                voucher = soldVoucher,
                networkName = netName,
                hotspotDomain = netConfig.hotspotDomain,
                supportPhone = netConfig.supportPhone
            )

            runCatching {
                WhatsAppDispatcher.sendTextMessage(
                    context = context,
                    phoneNumber = customerPhone,
                    message = message
                )
            }

            sharedUserMessage.emit("✅ تم بيع الكرت (${soldVoucher.code}) ونسخه للحافظة وفتح واتساب")
            onSold(soldVoucher, message)
        } else {
            val err = res.exceptionOrNull()?.message ?: "فشل سحب الكرت من المحفظة السحابية"
            sharedUserMessage.emit(err)
            onError(err)
        }
    }

    /**
     * Step 1 of Safe 2-Phase POS WhatsApp Sale (Category Auto-Pick):
     * Locally reserves the next `AVAILABLE` voucher in [profileName] WITHOUT burning it in Firestore yet,
     * then launches the flexible WhatsApp / Business / Share picker.
     */
    fun reserveAndDispatchCategoryVoucher(
        context: Context,
        profileName: String,
        packageId: String = "",
        customerPhone: String = "",
        forcePicker: Boolean = false,
        onReservedAndDispatched: (PendingWalletVoucherDispatch) -> Unit = {},
        onExistingPendingConflict: (PendingWalletVoucherDispatch) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val sellerId = resolveCurrentWalletHolderId()
        if (sellerId.isBlank()) {
            val err = "يرجى ربط حساب نقطة البيع بالشبكة عبر كود الشفافية أولاً لتفعيل المحفظة"
            workScope.launch { sharedUserMessage.emit(err) }
            onError(err)
            return
        }

        val existingPending = _pendingVoucherDispatch.value
        if (existingPending != null) {
            onExistingPendingConflict(existingPending)
            return
        }

        val candidate = PosWalletReservationPolicy.selectNextAvailableVoucher(
            vouchers = walletVouchers.value,
            holderId = sellerId,
            activeRole = activeRole.value,
            profileName = profileName,
            packageId = packageId,
            excludedVoucherId = null
        )
        if (candidate == null) {
            val err = "نفد رصيد الكروت المتاحة لهذه الباقة ($profileName) في محفظتك"
            workScope.launch { sharedUserMessage.emit(err) }
            onError(err)
            return
        }

        beginPendingVoucherDispatch(
            context = context,
            voucher = candidate,
            customerPhone = customerPhone,
            isSpecificSelection = false,
            forcePicker = forcePicker,
            onDispatched = onReservedAndDispatched
        )
    }

    /**
     * Step 1 of Safe 2-Phase POS WhatsApp Sale (Specific Voucher Selection):
     * Locally reserves [voucherId] WITHOUT burning it in Firestore yet,
     * then launches the flexible WhatsApp / Business / Share picker.
     */
    fun reserveAndDispatchSpecificVoucher(
        context: Context,
        voucherId: String,
        customerPhone: String = "",
        forcePicker: Boolean = false,
        onReservedAndDispatched: (PendingWalletVoucherDispatch) -> Unit = {},
        onExistingPendingConflict: (PendingWalletVoucherDispatch) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val sellerId = resolveCurrentWalletHolderId()
        if (sellerId.isBlank()) {
            val err = "يرجى ربط حساب نقطة البيع بالشبكة عبر كود الشفافية أولاً لتفعيل المحفظة"
            workScope.launch { sharedUserMessage.emit(err) }
            onError(err)
            return
        }

        val existingPending = _pendingVoucherDispatch.value
        if (existingPending != null) {
            onExistingPendingConflict(existingPending)
            return
        }

        val candidate = walletVouchers.value.firstOrNull { v ->
            v.id == voucherId.trim() &&
                PosWalletReservationPolicy.isOwnedAndAvailable(v, sellerId, activeRole.value)
        }
        if (candidate == null) {
            val err = "هذا الكرت لم يعد متاحاً للبيع في محفظتك"
            workScope.launch { sharedUserMessage.emit(err) }
            onError(err)
            return
        }

        beginPendingVoucherDispatch(
            context = context,
            voucher = candidate,
            customerPhone = customerPhone,
            isSpecificSelection = true,
            forcePicker = forcePicker,
            onDispatched = onReservedAndDispatched
        )
    }

    private fun beginPendingVoucherDispatch(
        context: Context,
        voucher: WalletVoucher,
        customerPhone: String,
        isSpecificSelection: Boolean,
        forcePicker: Boolean,
        onDispatched: (PendingWalletVoucherDispatch) -> Unit
    ) {
        val netId = resolveCurrentNetworkId()
        val sellerId = resolveCurrentWalletHolderId()
        val netConfig = networkRepository.config.value
        val netName = resolveCurrentNetworkName()
        val formattedMessage = SmartVoucherParser.buildWhatsAppVoucherMessage(
            voucher = voucher,
            networkName = netName,
            hotspotDomain = netConfig.hotspotDomain,
            supportPhone = netConfig.supportPhone
        )
        val initialPending = PendingWalletVoucherDispatch(
            voucherId = voucher.id,
            code = voucher.code,
            password = voucher.password,
            profileName = voucher.profileName,
            packageId = voucher.packageId,
            price = voucher.price,
            networkId = netId,
            holderId = sellerId,
            customerPhone = customerPhone.trim(),
            formattedMessage = formattedMessage,
            reservedAtMillis = System.currentTimeMillis(),
            dispatchedAtMillis = null,
            dispatchTargetCode = null,
            isSpecificSelection = isSpecificSelection
        )
        _pendingVoucherDispatch.value = initialPending
        pendingDispatchStore.save(initialPending)

        WhatsAppDispatcher.sendTextMessage(
            context = context,
            phoneNumber = customerPhone,
            message = formattedMessage,
            forcePicker = forcePicker,
            pickerTitleAr = "اختر تطبيق إرسال الكرت",
            pickerSubtitleAr = "${voucher.profileName} • الكرت ${voucher.code}",
            onDispatched = { chosenTarget ->
                val updated = (_pendingVoucherDispatch.value ?: initialPending).copy(
                    dispatchedAtMillis = System.currentTimeMillis(),
                    dispatchTargetCode = chosenTarget.code
                )
                _pendingVoucherDispatch.value = updated
                pendingDispatchStore.save(updated)
                onDispatched(updated)
            },
            onCancelled = {
                // User cancelled the target picker BEFORE launching WhatsApp: release reservation cleanly!
                val current = _pendingVoucherDispatch.value
                if (current != null && current.voucherId == voucher.id && !current.hasBeenDispatchedExternally) {
                    _pendingVoucherDispatch.value = null
                    pendingDispatchStore.clear()
                }
            }
        )
    }

    /**
     * Re-opens the WhatsApp/Business/Share picker for the currently reserved pending voucher
     * without releasing or duplicating the reservation.
     */
    fun resendPendingVoucherViaWhatsApp(
        context: Context,
        forcePicker: Boolean = true,
        onDispatched: (PendingWalletVoucherDispatch) -> Unit = {}
    ) {
        val current = _pendingVoucherDispatch.value ?: return
        WhatsAppDispatcher.sendTextMessage(
            context = context,
            phoneNumber = current.customerPhone,
            message = current.formattedMessage,
            forcePicker = forcePicker,
            pickerTitleAr = "إعادة إرسال الكرت المحجوز",
            pickerSubtitleAr = "${current.profileName} • الكرت ${current.code}",
            onDispatched = { chosenTarget ->
                val updated = current.copy(
                    dispatchedAtMillis = System.currentTimeMillis(),
                    dispatchTargetCode = chosenTarget.code
                )
                _pendingVoucherDispatch.value = updated
                pendingDispatchStore.save(updated)
                onDispatched(updated)
            },
            onCancelled = {
                // Keep the reservation intact so the merchant can still confirm or cancel explicitly
            }
        )
    }

    /**
     * Step 2A (Confirm): Permanently deducts/burns the reserved voucher (`AVAILABLE -> SOLD`)
     * via the atomic Firestore Transaction only AFTER the merchant confirms delivery.
     */
    fun confirmPendingVoucherSale(
        context: Context,
        onSold: (WalletVoucher, String) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        val pending = _pendingVoucherDispatch.value ?: return
        if (_isConfirmingPendingVoucher.value) return

        val netId = pending.networkId.ifBlank { resolveCurrentNetworkId() }
        val sellerId = pending.holderId.ifBlank { resolveCurrentWalletHolderId() }
        val sellerName = resolveCurrentWalletHolderName()

        workScope.launch {
            _isConfirmingPendingVoucher.value = true
            try {
                val res = syncManager.popAndSellSpecificVoucherAtomically(
                    networkId = netId,
                    voucherId = pending.voucherId,
                    sellerHolderId = sellerId,
                    sellerName = sellerName,
                    customerPhone = pending.customerPhone
                )
                if (res.isSuccess) {
                    val soldVoucher = res.getOrThrow()
                    runCatching {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Voucher Code", soldVoucher.code))
                    }
                    _pendingVoucherDispatch.value = null
                    pendingDispatchStore.clear()
                    sharedUserMessage.emit("✅ تم تأكيد بيع الكرت (${soldVoucher.code}) وخصمه من المحفظة بنجاح")
                    onSold(soldVoucher, pending.formattedMessage)
                } else {
                    val err = res.exceptionOrNull()?.message ?: "تعذر تأكيد خصم الكرت سحابياً، حاول مرة أخرى"
                    // If the cloud reports the voucher was already sold/transferred elsewhere, clear stale reservation
                    if (err.contains("لم يعد متاحاً") || err.contains("غير موجود")) {
                        _pendingVoucherDispatch.value = null
                        pendingDispatchStore.clear()
                    }
                    sharedUserMessage.emit(err)
                    onError(err)
                }
            } finally {
                _isConfirmingPendingVoucher.value = false
            }
        }
    }

    /**
     * Step 2B (Cancel / Rollback): Releases the local temporary reservation with ZERO cloud deduction.
     * The voucher remains `AVAILABLE` in the merchant's wallet stock immediately.
     */
    fun cancelPendingVoucherDispatch() {
        val current = _pendingVoucherDispatch.value ?: return
        _pendingVoucherDispatch.value = null
        pendingDispatchStore.clear()
        workScope.launch {
            sharedUserMessage.emit("↩️ تم التراجع وإرجاع الكرت (${current.code}) إلى الرصيد المتاح دون خصم")
        }
    }

    fun release() {
        stopPosPortalSnapshotRealtimeSync()
        syncManager.detachWalletRealtimeListeners()
    }

    override fun onCleared() {
        release()
        super.onCleared()
    }
}
