package com.example.ui.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.data.analytics.AnalyticsTracker
import com.example.data.network.CardAndQuotaTelemetry
import com.example.data.network.DeviceStatus
import com.example.data.network.HotspotUser
import com.example.data.network.LiveTrafficManager
import com.example.data.network.MacPortObservation
import com.example.data.network.MikrotikApiClient
import com.example.data.network.MikrotikSmartEngineerService
import com.example.data.network.NetworkDiagnosticsSnapshotStore
import com.example.data.network.NetworkDiagnosticsUiState
import com.example.data.network.NetworkInterfaceTraffic
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterProfilesRepository
import com.example.data.network.SafeFixActionType
import com.example.data.network.SafeNetworkDiagnosticsEngine
import com.example.data.network.SmartEngineerExecutionLogEntry
import com.example.data.network.SmartEngineerToolType
import com.example.data.network.UserManagerUser
import com.example.data.network.UserManagerVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.UUID

/**
 * Specialized ViewModel responsible for:
 * - MikroTik router connection profiles & authentication
 * - Lifecycle-aware live interface traffic polling (ProcessLifecycleOwner + screen visibility)
 * - Hotspot user session retrieval & safe expired-voucher cleanup
 * - Smart Engineer health audit, safe auto-fixes, and router diagnostic tools
 */
class RouterMonitoringViewModel(
    application: Application,
    private val networkRepository: NetworkRepository = NetworkRepository.getInstance(application),
    private val sharedUserMessage: MutableSharedFlow<String> = MutableSharedFlow(extraBufferCapacity = 16),
    private val externalScope: CoroutineScope? = null
) : AndroidViewModel(application) {

    private val workScope: CoroutineScope
        get() = externalScope ?: viewModelScope

    val routerProfilesRepository = RouterProfilesRepository.getInstance(application)
    val routerProfiles: StateFlow<List<RouterConnectionProfile>> = routerProfilesRepository.profiles
    val activeRouterProfile: StateFlow<RouterConnectionProfile?> = routerProfilesRepository.activeProfile

    val liveTrafficManager = LiveTrafficManager(workScope)
    val liveInterfaces: StateFlow<List<NetworkInterfaceTraffic>> = liveTrafficManager.interfaces
    val selectedInterfaceTraffic: StateFlow<NetworkInterfaceTraffic> = liveTrafficManager.selectedInterface
    val cardQuotaTelemetry: StateFlow<CardAndQuotaTelemetry> = liveTrafficManager.cardQuota
    val isRouterLiveConnected: StateFlow<Boolean> = liveTrafficManager.isLiveConnected
    val routerConnectionStatusText: StateFlow<String> = liveTrafficManager.connectionStatusMessage

    private val _smartEngineerState = MutableStateFlow(SmartEngineerUiState())
    val smartEngineerState: StateFlow<SmartEngineerUiState> = _smartEngineerState.asStateFlow()

    private val diagnosticsSnapshotStore = NetworkDiagnosticsSnapshotStore(application)
    private val diagnosticsEngine = SafeNetworkDiagnosticsEngine(diagnosticsSnapshotStore)
    private val _networkDiagnosticsState = MutableStateFlow(
        NetworkDiagnosticsUiState(
            trustedMacs = diagnosticsSnapshotStore.getTrustedMacs()
        )
    )
    val networkDiagnosticsState: StateFlow<NetworkDiagnosticsUiState> = _networkDiagnosticsState.asStateFlow()
    private var recentMacObservations: List<MacPortObservation> = emptyList()
    private var diagnosticsAutoRefreshJob: Job? = null
    private var isDiagnosticsScreenVisible: Boolean = false
    private var isAppInForeground: Boolean = true

    private val trafficLifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            isAppInForeground = true
            liveTrafficManager.setAppForeground(true)
            syncDiagnosticsAutoRefreshLoop()
        }

        override fun onStop(owner: LifecycleOwner) {
            isAppInForeground = false
            liveTrafficManager.setAppForeground(false)
            stopDiagnosticsAutoRefreshLoop()
        }
    }

    init {
        runCatching {
            ProcessLifecycleOwner.get().lifecycle.addObserver(trafficLifecycleObserver)
        }
    }

    private fun buildClient(
        profile: RouterConnectionProfile,
        connectMode: com.example.data.network.RouterConnectMode = com.example.data.network.RouterConnectMode.AUTO
    ): MikrotikApiClient {
        return com.example.data.network.remote.MikrotikClientFactory.createForProfile(
            profile = profile,
            context = getApplication(),
            connectMode = connectMode
        )
    }

    suspend fun fetchHotspotUsers(): Result<List<HotspotUser>> =
        withContext(Dispatchers.IO) {
            val active = activeRouterProfile.value
                ?: return@withContext Result.failure(Exception("لا يوجد راوتر نشط. اختر راوتراً أولاً."))
            buildClient(active).fetchHotspotUsers()
        }

    suspend fun safelyDeleteExpiredHotspotUsers(
        profileName: String,
        expectedIds: Set<String>
    ): Result<Int> = withContext(Dispatchers.IO) {
        val active = activeRouterProfile.value
            ?: return@withContext Result.failure(Exception("لا يوجد راوتر نشط. لم يتم حذف أي كرت."))
        buildClient(active).safelyDeleteExpiredHotspotUsers(profileName, expectedIds)
    }

    suspend fun fetchUserManagerUsers(): Result<List<UserManagerUser>> =
        withContext(Dispatchers.IO) {
            val active = activeRouterProfile.value
                ?: return@withContext Result.failure(Exception("لا يوجد راوتر نشط. اختر راوتراً أولاً."))
            buildClient(active).fetchUserManagerUsers()
        }

    suspend fun toggleUserManagerUserDisabled(
        userId: String,
        username: String,
        version: UserManagerVersion,
        disable: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val active = activeRouterProfile.value
            ?: return@withContext Result.failure(Exception("لا يوجد راوتر نشط."))
        buildClient(active).toggleUserManagerUserDisabled(
            userId = userId,
            username = username,
            version = version,
            disable = disable
        )
    }

    suspend fun safelyDeleteExpiredUserManagerUsers(
        profileName: String,
        expectedIds: Set<String>
    ): Result<Int> = withContext(Dispatchers.IO) {
        val active = activeRouterProfile.value
            ?: return@withContext Result.failure(Exception("لا يوجد راوتر نشط. لم يتم حذف أي كرت."))
        buildClient(active).safelyDeleteExpiredUserManagerUsers(profileName, expectedIds)
    }

    fun selectActiveRouter(profileId: String, onConnected: () -> Unit = {}) {
        workScope.launch {
            val active = routerProfilesRepository.setActiveProfile(profileId)
            if (active != null) {
                networkRepository.saveConfig(
                    networkRepository.config.value.copy(
                        mainRouterModel = active.name,
                        adminPort = active.apiPort
                    )
                )
                sharedUserMessage.emit("تم تفعيل الاتصال بالراوتر: ${active.name} (${active.host}:${active.apiPort})")
                refreshRealRouterData()
            }
            onConnected()
        }
    }

    fun selectTrafficInterface(interfaceId: String) {
        liveTrafficManager.selectInterface(interfaceId)
    }

    fun setRouterTrafficMonitoringActive(active: Boolean) {
        liveTrafficManager.setMonitoringActive(active)
    }

    suspend fun verifyAndConnectRouter(
        profile: RouterConnectionProfile,
        connectMode: com.example.data.network.RouterConnectMode = com.example.data.network.RouterConnectMode.AUTO
    ): Result<MikrotikApiClient.QuickVerifyResult> = withContext(Dispatchers.IO) {
        val modeSuffix = when (connectMode) {
            com.example.data.network.RouterConnectMode.LOCAL_ONLY -> " (محلي LAN)"
            com.example.data.network.RouterConnectMode.CLOUD_ONLY -> " (عن بُعد • كلاود)"
            com.example.data.network.RouterConnectMode.AUTO_PREFER_LAN -> " (تلقائي)"
            com.example.data.network.RouterConnectMode.AUTO -> ""
        }
        val targetLabel = if (connectMode == com.example.data.network.RouterConnectMode.CLOUD_ONLY) {
            profile.shortCloudId.ifBlank { profile.host }
        } else {
            profile.effectiveLanHost.ifBlank { profile.host }
        }
        liveTrafficManager.setConnectingState("جاري الاتصال والتحقق من الراوتر $targetLabel:${profile.apiPort}$modeSuffix...")
        val client = buildClient(profile, connectMode = connectMode)
        // Keep the quick check bounded; bulk hotspot reads run only after authentication.
        val result = try {
            withTimeout(15_000L) {
                client.quickVerifyLogin()
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(Exception("انتهت مهلة التحقق من الراوتر."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "تعذر التحقق من الراوتر"))
        }

        if (result.isSuccess) {
            val quickData = result.getOrThrow()
            val resolvedName = if (
                quickData.identityName.isNotBlank() &&
                (profile.name.isBlank() || profile.name == profile.host || profile.name == profile.cloudRouterId)
            ) {
                quickData.identityName
            } else {
                profile.name
            }
            val updatedProfile = profile.copy(
                name = resolvedName,
                status = DeviceStatus.ONLINE,
                lastLatencyMs = quickData.latencyMs,
                lastConnectedAt = System.currentTimeMillis(),
                isActive = true
            )
            // Persist active router & encrypted credentials immediately before returning success
            // so the home header and switcher reflect the connected router with zero race condition.
            runCatching {
                val saved = routerProfilesRepository.saveAndMergeProfile(updatedProfile)
                routerProfilesRepository.setEphemeralSessionCreds(
                    profileId = saved.id,
                    sessionPassword = if (!profile.isRememberPassword) profile.password else null,
                    cloudSupportPass = profile.cloudSupportPass,
                    clearOthers = true
                )
                routerProfilesRepository.setActiveProfile(saved.id)
                com.example.data.network.remote.MikrotikClientFactory.clearActiveSessionConnectModes(exceptRouterId = saved.id)
                com.example.data.network.remote.MikrotikClientFactory.setActiveSessionConnectMode(saved.id, connectMode)
                networkRepository.saveConfig(
                    networkRepository.config.value.copy(adminPort = saved.apiPort)
                )
            }
            val activeLabel = resolvedName.ifBlank { profile.host }
            liveTrafficManager.setAuthenticatedState(
                "تم التحقق من بيانات الدخول إلى $activeLabel. جاري مزامنة بيانات الراوتر في الخلفية..."
            )
            AnalyticsTracker.logRouterConnected(
                context = getApplication(),
                routerModel = quickData.boardName
            )
            if (!sharedUserMessage.tryEmit("✅ تم التحقق من بيانات الدخول إلى الراوتر $activeLabel")) {
                Log.w("RouterMonitoringVM", "Login success message was skipped because the snackbar consumer is busy")
            }

            // Load full telemetry & traffic stream in background without blocking login navigation.
            workScope.launch(Dispatchers.IO) {
                var persistenceWarning: String? = null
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
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val syncWarning = "تم تسجيل الدخول إلى ${profile.host}؛ تعذرت المزامنة الأولية: " +
                        (e.message ?: "خطأ غير معروف")
                    persistenceWarning = listOfNotNull(persistenceWarning, syncWarning).joinToString(" ")
                }

                persistenceWarning?.let { warning ->
                    liveTrafficManager.setLiveSyncWarning(warning)
                    sharedUserMessage.emit(warning)
                }
            }
            Result.success(quickData)
        } else {
            val errorMsg = result.exceptionOrNull()?.message ?: "فشل الاتصال بالراوتر"
            val failedProfile = profile.copy(
                status = DeviceStatus.OFFLINE,
                lastLatencyMs = null,
                isActive = false
            )
            routerProfilesRepository.saveProfile(failedProfile)
            liveTrafficManager.setOfflineState("فشل الاتصال بالراوتر (${profile.host}:${profile.apiPort}): $errorMsg")
            Result.failure(Exception(errorMsg))
        }
    }

    fun refreshRealRouterData() {
        workScope.launch(Dispatchers.IO) {
            val active = activeRouterProfile.value
            if (active == null) {
                liveTrafficManager.setOfflineState("لا يوجد ملف راوتر نشط محدد")
                return@launch
            }
            liveTrafficManager.setConnectingState("جاري الاتصال وقراءة البيانات الحقيقية من ${active.host}:${active.apiPort}...")
            val client = buildClient(active)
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
                sharedUserMessage.emit("✅ تم استلام بيانات الراوتر الحقيقية (${realData.interfaces.size} واجهات، ${realData.cardQuota.totalGeneratedCards} كرت، ${realData.cardQuota.onlineUsersNow} متصل)")
            } else {
                val errorMsg = result.exceptionOrNull()?.message ?: "فشل الاتصال"
                liveTrafficManager.setOfflineState("تعذر الاتصال بالراوتر (${active.host}:${active.apiPort}): $errorMsg")
            }
        }
    }

    private fun buildSmartEngineerService(): MikrotikSmartEngineerService? {
        val active = activeRouterProfile.value ?: return null
        val client = buildClient(active)
        return MikrotikSmartEngineerService(client)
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
        workScope.launch {
            val result = service.runHealthAudit()
            result.fold(
                onSuccess = { (report, interfaces) ->
                    val auditLog = SmartEngineerExecutionLogEntry(
                        id = UUID.randomUUID().toString(),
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
                    val failLog = SmartEngineerExecutionLogEntry(
                        id = UUID.randomUUID().toString(),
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

    fun executeSelectedSmartEngineerFixes(selectedActions: Set<SafeFixActionType>) {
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
        workScope.launch {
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
                    sharedUserMessage.emit(msg)
                },
                onFailure = { err ->
                    val errMsg = err.message ?: "فشل تنفيذ الإجراءات المحددة على الراوتر"
                    val failLog = SmartEngineerExecutionLogEntry(
                        id = UUID.randomUUID().toString(),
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
                    sharedUserMessage.emit(errMsg)
                }
            )
        }
    }

    fun executeSmartEngineerTool(
        tool: SmartEngineerToolType,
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
        workScope.launch {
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
                    sharedUserMessage.emit(exec.summaryAr)
                },
                onFailure = { err ->
                    val errMsg = err.message ?: "تعذر تنفيذ (${tool.titleAr})"
                    val failLog = SmartEngineerExecutionLogEntry(
                        id = UUID.randomUUID().toString(),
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
                    sharedUserMessage.emit(errMsg)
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

    // =========================================================================
    // SAFE NETWORK DIAGNOSTICS ("الطبيب الذكي للشبكة" — 100% Read-Only)
    // =========================================================================

    fun setNetworkDiagnosticsScreenVisible(visible: Boolean) {
        isDiagnosticsScreenVisible = visible
        if (visible) {
            val activeHost = activeRouterProfile.value?.host.orEmpty()
            _networkDiagnosticsState.value = _networkDiagnosticsState.value.copy(
                trustedMacs = diagnosticsSnapshotStore.getTrustedMacs(),
                savedSnapshotsCount = diagnosticsSnapshotStore.getSnapshotsForRouter(activeHost).size
            )
            syncDiagnosticsAutoRefreshLoop()
        } else {
            stopDiagnosticsAutoRefreshLoop()
        }
    }

    fun setNetworkDiagnosticsAutoRefresh(enabled: Boolean) {
        _networkDiagnosticsState.value = _networkDiagnosticsState.value.copy(
            autoRefreshEnabled = enabled,
            cpuGuardPausedMessage = if (enabled) null else _networkDiagnosticsState.value.cpuGuardPausedMessage
        )
        if (enabled) {
            syncDiagnosticsAutoRefreshLoop()
        } else {
            stopDiagnosticsAutoRefreshLoop()
        }
    }

    fun toggleShowDiffWithHealthy() {
        _networkDiagnosticsState.value = _networkDiagnosticsState.value.copy(
            showDiffWithHealthy = !_networkDiagnosticsState.value.showDiffWithHealthy
        )
    }

    fun toggleDiagnosticTrustedMac(macAddress: String) {
        val updatedTrusted = diagnosticsSnapshotStore.toggleTrustedMac(macAddress)
        val currentReport = _networkDiagnosticsState.value.lastReport
        val updatedReport = currentReport?.copy(
            neighbors = currentReport.neighbors.map { n ->
                n.copy(isTrusted = n.macAddress in updatedTrusted)
            }
        )
        _networkDiagnosticsState.value = _networkDiagnosticsState.value.copy(
            trustedMacs = updatedTrusted,
            lastReport = updatedReport,
            statusMessage = if (com.example.data.network.OuiVendorLookup.normalizeMac(macAddress) in updatedTrusted) {
                "تمت إضافة الجهاز ($macAddress) إلى قائمة الأجهزة الموثوقة."
            } else {
                "تمت إزالة الجهاز ($macAddress) من قائمة الأجهزة الموثوقة."
            }
        )
    }

    fun runNetworkDiagnosticsScan() {
        val active = activeRouterProfile.value
        if (active == null) {
            _networkDiagnosticsState.value = _networkDiagnosticsState.value.copy(
                isScanning = false,
                errorMessage = "لا يوجد راوتر نشط متصل. يرجى الاتصال بالراوتر أولاً من بوابة الراوترات."
            )
            return
        }
        if (_networkDiagnosticsState.value.isScanning) return

        _networkDiagnosticsState.value = _networkDiagnosticsState.value.copy(
            isScanning = true,
            errorMessage = null,
            statusMessage = "جاري الفحص الميداني الآمن (قراءة فقط)..."
        )

        val client = buildClient(active)

        workScope.launch {
            val result = diagnosticsEngine.runDiagnostics(
                client = client,
                routerHost = active.host,
                recentMacObservations = recentMacObservations
            )
            result.fold(
                onSuccess = { (report, updatedObservations) ->
                    recentMacObservations = updatedObservations
                    val snapshotsCount = diagnosticsSnapshotStore.getSnapshotsForRouter(active.host).size
                    val cpuPausedMsg = if (report.cpuGuardTriggered) {
                        "تم إيقاف الفحص الدوري مؤقتاً لأن استهلاك معالج الراوتر وصل إلى ${report.cpuLoadPercent}% (أعلى من 85%)."
                    } else {
                        null
                    }
                    if (report.cpuGuardTriggered) {
                        stopDiagnosticsAutoRefreshLoop()
                    }
                    _networkDiagnosticsState.value = _networkDiagnosticsState.value.copy(
                        isScanning = false,
                        autoRefreshEnabled = if (report.cpuGuardTriggered) false else _networkDiagnosticsState.value.autoRefreshEnabled,
                        cpuGuardPausedMessage = cpuPausedMsg,
                        lastReport = report,
                        trustedMacs = diagnosticsSnapshotStore.getTrustedMacs(),
                        savedSnapshotsCount = snapshotsCount,
                        errorMessage = null,
                        statusMessage = if (report.cpuGuardTriggered) {
                            cpuPausedMsg
                        } else {
                            "اكتمل الفحص الميداني الآمن • صحة الشبكة: ${report.healthScore}% (${report.healthStatusAr})"
                        }
                    )
                },
                onFailure = { err ->
                    _networkDiagnosticsState.value = _networkDiagnosticsState.value.copy(
                        isScanning = false,
                        errorMessage = err.message ?: "تعذر تنفيذ الفحص الميداني على الراوتر.",
                        statusMessage = null
                    )
                }
            )
        }
    }

    private fun syncDiagnosticsAutoRefreshLoop() {
        stopDiagnosticsAutoRefreshLoop()
        val state = _networkDiagnosticsState.value
        if (!state.autoRefreshEnabled || !isDiagnosticsScreenVisible || !isAppInForeground) return

        // Enforce strict minimum 15-second interval on LAN, or 45-second interval on Cloud Relay
        val resolver = com.example.data.network.remote.SmartAutoRouteResolver.default(getApplication())
        val isCloudRoute = com.example.data.network.remote.CloudMonitoringThrottlePolicy
            .isProfileLikelyUsingCloudRoute(activeRouterProfile.value, resolver)
        val intervalMs = com.example.data.network.remote.CloudMonitoringThrottlePolicy
            .diagnosticsAutoRefreshIntervalMs(state.autoRefreshIntervalSeconds, isCloudRoute)
        diagnosticsAutoRefreshJob = workScope.launch {
            while (isActive && _networkDiagnosticsState.value.autoRefreshEnabled && isDiagnosticsScreenVisible && isAppInForeground) {
                if (!_networkDiagnosticsState.value.isScanning) {
                    runNetworkDiagnosticsScan()
                }
                delay(intervalMs)
            }
        }
    }

    private fun stopDiagnosticsAutoRefreshLoop() {
        diagnosticsAutoRefreshJob?.cancel()
        diagnosticsAutoRefreshJob = null
    }

    fun release() {
        stopDiagnosticsAutoRefreshLoop()
        liveTrafficManager.setMonitoringActive(false)
        routerProfilesRepository.clearEphemeralSessionCreds()
        runCatching {
            ProcessLifecycleOwner.get().lifecycle.removeObserver(trafficLifecycleObserver)
        }
    }

    override fun onCleared() {
        release()
        super.onCleared()
    }
}
