package com.example.ui.wifi

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.auth.AppUserRole
import com.example.data.auth.RoleAccessPolicy
import com.example.data.network.ChannelApplierService
import com.example.data.network.ChannelApplyResult
import com.example.data.network.DeviceSaveResult
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterProfilesRepository
import com.example.data.network.SubnetRange
import com.example.data.wifi.ChannelChangeHistoryStore
import com.example.data.wifi.ChannelChangeRecord
import com.example.data.wifi.ChannelRecommendation
import com.example.data.wifi.ChannelRecommendationEngine
import com.example.data.wifi.CurrentWifiConnection
import com.example.data.wifi.EvaluationReadiness
import com.example.data.wifi.NeighborApFilter
import com.example.data.wifi.NeighborApSort
import com.example.data.wifi.RegulatoryDomainPolicy
import com.example.data.wifi.RegulatoryDomainPreference
import com.example.data.wifi.RegulatoryResolution
import com.example.data.wifi.RfMath
import com.example.data.wifi.ScanRefreshInterval
import com.example.data.wifi.ScanState
import com.example.data.wifi.SignalHistoryPoint
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import com.example.data.wifi.WifiScannerManager
import com.example.data.wifi.remote.FrequencyOccupancySample
import com.example.data.wifi.remote.PrivateIpGuard
import com.example.data.wifi.remote.RemoteNoiseFloorSnapshot
import com.example.data.wifi.remote.RemoteScanIntensity
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteSecretSanitizer
import com.example.data.wifi.remote.RemoteSpectrumProvider
import com.example.data.wifi.remote.RemoteSpectrumResult
import com.example.data.wifi.remote.RemoteSpectrumSessionCache
import com.example.data.wifi.remote.SpectralPsdPoint
import com.example.data.wifi.remote.SpectrumScanSource
import com.example.domain.ai.FirebaseAiModelPolicy
import com.example.domain.network.DeepDiscoverySnapshot
import com.example.domain.network.DeviceSortOption
import com.example.domain.network.DeviceSortingAndSearch
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.math.abs

sealed interface ChannelApplyUiState {
    data object Idle : ChannelApplyUiState
    data class Applying(val deviceName: String, val channel: Int, val frequencyMhz: Int) : ChannelApplyUiState
    data class Success(val messageArabic: String) : ChannelApplyUiState
    data class WebFallback(
        val reasonArabic: String,
        val webUrl: String,
        val frequencyCopyText: String
    ) : ChannelApplyUiState
    data class Error(
        val messageArabic: String,
        val webUrl: String,
        val frequencyCopyText: String
    ) : ChannelApplyUiState
}

sealed interface AiRfAdvisorUiState {
    data object Idle : AiRfAdvisorUiState
    data object Loading : AiRfAdvisorUiState
    data class Success(val adviceArabic: String) : AiRfAdvisorUiState
    data class Error(val messageArabic: String) : AiRfAdvisorUiState
}

@androidx.annotation.Keep
data class PendingChannelApplyConfirm(
    val device: NetworkDevice,
    val channel: Int,
    val frequencyMhz: Int,
    val currentFrequencyMhz: Int? = null,
    val wirelessInterface: String = "",
    val isMainRouter: Boolean = false
)

data class WifiSpectrumUiState(
    val scanState: ScanState = ScanState.Empty,
    val isScanning: Boolean = false,
    val allAccessPoints: List<WifiAccessPoint> = emptyList(),
    val filteredAccessPoints: List<WifiAccessPoint> = emptyList(),
    val selectedBand: WifiBand = WifiBand.BAND_2_4_GHZ,
    val recommendation: ChannelRecommendation? = null,
    val selectedApForMeter: WifiAccessPoint? = null,
    val signalHistory: List<SignalHistoryPoint> = emptyList(),
    val refreshInterval: ScanRefreshInterval = ScanRefreshInterval.SECONDS_5,
    val searchQuery: String = "",
    val hasPermissions: Boolean = false,
    val isWifiEnabled: Boolean = true,
    val isLocationEnabled: Boolean = true,
    val lastScanTime: Long = 0L,
    val minRssiDbm: Int = -100,
    val maxRssiDbm: Int = -30,
    val avgRssiDbm: Int = -60,
    val currentConnection: CurrentWifiConnection = CurrentWifiConnection(),
    val selectedViewTab: WifiSpectrumViewTab = WifiSpectrumViewTab.CHANNEL_RATING,
    val isScanThrottlingEnabled: Boolean = true,
    val throttleWaitSeconds: Int = 0,
    val isFreeQuotaExhausted: Boolean = false,
    val remainingFreeScans: Int = 3,
    val availableSectors: List<NetworkDevice> = emptyList(),
    val channelApplyState: ChannelApplyUiState = ChannelApplyUiState.Idle,
    val aiRfAdvisorState: AiRfAdvisorUiState = AiRfAdvisorUiState.Idle,
    // Remote Spectrum & Noise Analysis State (NETWORK_OWNER only)
    val scanSource: SpectrumScanSource = SpectrumScanSource.LOCAL_PHONE,
    val canUseRemoteSpectrum: Boolean = false,
    val remoteTargets: List<RemoteScanTarget> = emptyList(),
    val filteredRemoteTargets: List<RemoteScanTarget> = emptyList(),
    val remoteTargetSearchQuery: String = "",
    val remoteTargetVendorFilter: DeviceVendorProtocol? = null,
    val remoteTargetSortOption: DeviceSortOption = DeviceSortOption.IP_ASC,
    val selectedRemoteTarget: RemoteScanTarget? = null,
    val isRemoteScanning: Boolean = false,
    val remoteNoiseFloor: RemoteNoiseFloorSnapshot? = null,
    val remoteErrorMessage: String? = null,
    val remoteScanIntensity: RemoteScanIntensity = RemoteScanIntensity.SAFE_PASSIVE,
    val includeNeighborScan: Boolean = true,
    val includeSpectralScan: Boolean = false,
    val showDisruptiveScanConfirmDialog: Boolean = false,
    val occupancySamples: List<FrequencyOccupancySample> = emptyList(),
    val spectralSamples: List<SpectralPsdPoint> = emptyList(),
    val evaluationReadiness: EvaluationReadiness = EvaluationReadiness.INSUFFICIENT_DATA,
    val isCachedSnapshotExpired: Boolean = false,
    val snapshotAgeSeconds: Long = 0L,
    // Regulatory Domain Policy (Decision 2)
    val regulatoryPreference: RegulatoryDomainPreference = RegulatoryDomainPreference.AUTO_FROM_ROUTER,
    val regulatoryResolution: RegulatoryResolution = RegulatoryDomainPolicy.resolve(
        RegulatoryDomainPreference.AUTO_FROM_ROUTER,
        null
    ),
    // Upgraded Spectrum Controls & Safe History/Rollback State
    val selectedChannelWidthMhz: Int = 20,
    val availableRemoteInterfaces: List<String> = emptyList(),
    val selectedRemoteInterface: String = "",
    val neighborFilter: NeighborApFilter = NeighborApFilter.ALL,
    val neighborSort: NeighborApSort = NeighborApSort.SIGNAL_DESC,
    val inspectedChannel: Int? = null,
    val channelChangeHistory: List<ChannelChangeRecord> = emptyList(),
    val latestRollbackCandidate: ChannelChangeRecord? = null,
    // Phase 2 & 3: Supported bands for active remote target & direct apply confirmation state
    val supportedBandsForSelectedTarget: Set<WifiBand> = emptySet(),
    val pendingApplyConfirm: PendingChannelApplyConfirm? = null,
    val showSectorPickerForApply: Pair<Int, Int>? = null,
    // Phase 5: Automatic passive post-channel-change verifier (90s & 5m)
    val postChangeVerification: com.example.domain.network.PostChangeVerificationResult? = null
)

enum class WifiSpectrumViewTab(val titleAr: String, val titleEn: String) {
    CHANNEL_RATING("تقييم القنوات", "Channel Rating"),
    CHANNEL_GRAPH("مخطط الطيف", "Channel Graph"),
    TIME_GRAPH("مقياس الإشارة", "Time Graph"),
    ACCESS_POINTS("نقاط البث", "Access Points")
}

class WifiSpectrumViewModel(application: Application) : AndroidViewModel(application) {

    private val scannerManager = WifiScannerManager(application)
    private val licenseManager = com.example.util.LicenseManager.getInstance(application)
    private val networkRepository = NetworkRepository.getInstance(application)
    private val routerProfilesRepository = RouterProfilesRepository.getInstance(application)
    private val historyStore = ChannelChangeHistoryStore.getInstance(application)
    val deviceCatalog = com.example.domain.network.NetworkDeviceCatalog(networkRepository)

    val networkDevices: StateFlow<List<NetworkDevice>> = deviceCatalog.devices
    val cloudSyncState = deviceCatalog.cloudSyncState
    val isRouterReachable = deviceCatalog.isRouterReachable
    val activeRouterHost = deviceCatalog.activeRouterHost
    val lastSyncTimeText = deviceCatalog.lastSyncTimeText
    val configuredSubnets: StateFlow<List<SubnetRange>> = networkRepository.subnets
    val deepDiscoverySnapshot: StateFlow<DeepDiscoverySnapshot?> = networkRepository.deepDiscoverySnapshot

    private val _selectedTargetId = MutableStateFlow<String?>(null)
    val selectedTargetId: StateFlow<String?> = _selectedTargetId.asStateFlow()

    private val rfAdvisorPrimaryModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI())
            .generativeModel(FirebaseAiModelPolicy.PRIMARY_MODEL)
    }

    private val rfAdvisorFallbackModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI())
            .generativeModel(FirebaseAiModelPolicy.FALLBACK_MODEL)
    }

    private val initialRole = resolveActiveRole()
    private val initialRemoteTargets = buildRemoteTargets()
    private val initialHistory = historyStore.records.value
    private var postChangeVerifyJob: Job? = null

    private val _uiState = MutableStateFlow(
        WifiSpectrumUiState(
            hasPermissions = scannerManager.hasRequiredPermissions(),
            isWifiEnabled = scannerManager.isWifiEnabled(),
            isScanThrottlingEnabled = scannerManager.isScanThrottleEnabledCompat(),
            refreshInterval = if (licenseManager.isPro()) ScanRefreshInterval.SECONDS_5 else ScanRefreshInterval.MANUAL,
            remainingFreeScans = licenseManager.remainingFreeSpectrumScans(),
            isFreeQuotaExhausted = !licenseManager.canPerformWifiSpectrumScan(),
            availableSectors = buildEligibleSectors(),
            canUseRemoteSpectrum = RoleAccessPolicy.canAccessRemoteSpectrum(initialRole),
            remoteTargets = initialRemoteTargets,
            filteredRemoteTargets = initialRemoteTargets,
            selectedRemoteTarget = initialRemoteTargets.firstOrNull(),
            channelChangeHistory = initialHistory,
            latestRollbackCandidate = initialHistory.firstOrNull { it.canRollback }
        )
    )
    val uiState: StateFlow<WifiSpectrumUiState> = _uiState.asStateFlow()

    private var autoRefreshJob: Job? = null
    private var remoteScanJob: Job? = null
    private var scanObserverJob: Job? = null
    @Volatile
    private var pendingLocalQuotaConsume: Boolean = false

    init {
        _selectedTargetId.value = initialRemoteTargets.firstOrNull()?.id
        viewModelScope.launch {
            combine(
                deviceCatalog.remoteScanTargets(
                    activeProfileFlow = routerProfilesRepository.activeProfile,
                    profilesFlow = routerProfilesRepository.profiles
                ),
                deviceCatalog.eligibleSectors,
                _selectedTargetId
            ) { targets, sectors, pinnedTargetId ->
                Triple(targets, sectors, pinnedTargetId)
            }
                .drop(1)
                .collect { (targets, sectors, pinnedTargetId) ->
                    projectCatalogToUiState(
                        targets = targets,
                        sectors = sectors,
                        pinnedTargetId = pinnedTargetId
                    )
                }
        }
        viewModelScope.launch {
            historyStore.records.collect { records ->
                _uiState.update { current ->
                    current.copy(
                        channelChangeHistory = records,
                        latestRollbackCandidate = records.firstOrNull { it.canRollback }
                    )
                }
            }
        }
        startLocalScanObserver()
        checkPermissionsAndScan()
        if (licenseManager.isPro()) {
            startAutoRefreshLoop()
        }
    }

    fun triggerCloudSync(onComplete: (Result<String>) -> Unit = {}) {
        viewModelScope.launch {
            val res = networkRepository.syncDevicesToCloudNow()
            onComplete(res)
        }
    }

    private fun projectCatalogToUiState(
        targets: List<RemoteScanTarget>,
        sectors: List<NetworkDevice>,
        pinnedTargetId: String?
    ) {
        val canUseRemote = RoleAccessPolicy.canAccessRemoteSpectrum(resolveActiveRole())
        _uiState.update { current ->
            val effectiveTargetId = pinnedTargetId ?: current.selectedRemoteTarget?.id
            val retainedTarget = targets.firstOrNull { it.id == effectiveTargetId }
                ?: targets.firstOrNull()
            val filteredTargets = DeviceSortingAndSearch.filterAndSortRemoteTargets(
                targets = targets,
                query = current.remoteTargetSearchQuery,
                vendorFilter = current.remoteTargetVendorFilter,
                sortOption = current.remoteTargetSortOption
            )
            val updatedSupportedBands = if (retainedTarget != null && current.scanSource == SpectrumScanSource.REMOTE_DEVICE) {
                com.example.domain.wifi.SectorBandCompat.detectTargetSupportedBands(retainedTarget)
            } else {
                current.supportedBandsForSelectedTarget
            }
            val safePref = retainedTarget?.let {
                com.example.domain.wifi.WirelessInterfaceSanitizer.pick(it.preferredInterface)
            }.orEmpty()
            val updatedInterface = when {
                safePref.isNotBlank() && retainedTarget?.id == current.selectedRemoteTarget?.id &&
                    current.availableRemoteInterfaces.isEmpty() -> safePref
                else -> current.selectedRemoteInterface
            }
            current.copy(
                availableSectors = sectors,
                canUseRemoteSpectrum = canUseRemote,
                remoteTargets = targets,
                filteredRemoteTargets = filteredTargets,
                selectedRemoteTarget = retainedTarget,
                supportedBandsForSelectedTarget = updatedSupportedBands,
                selectedRemoteInterface = updatedInterface,
                scanSource = if (!canUseRemote) SpectrumScanSource.LOCAL_PHONE else current.scanSource
            )
        }
    }

    private fun startLocalScanObserver() {
        scanObserverJob?.cancel()
        scanObserverJob = viewModelScope.launch {
            scannerManager.observeScanState().collect { state ->
                if (_uiState.value.scanSource == SpectrumScanSource.LOCAL_PHONE) {
                    applyLocalScanState(state, consumeQuotaOnFresh = pendingLocalQuotaConsume)
                }
            }
        }
    }

    private fun buildEligibleSectors(): List<NetworkDevice> {
        return com.example.domain.network.NetworkDeviceCatalog.buildEligibleSectors(
            networkRepository.devices.value
        )
    }

    suspend fun saveEditedRemoteDevice(device: NetworkDevice): DeviceSaveResult {
        val result = networkRepository.addOrUpdateDevice(device)
        if (result is DeviceSaveResult.Success) {
            refreshSectors()
        }
        return result
    }

    private fun resolveActiveRole(): AppUserRole {
        val prefs = getApplication<Application>()
            .getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE)
        return AppUserRole.fromNameOrDefault(
            prefs.getString("user_role", AppUserRole.NETWORK_OWNER.name)
        )
    }

    private fun resolveActiveMainRouter() =
        routerProfilesRepository.resolveActiveProfile()
            ?: routerProfilesRepository.activeProfile.value
            ?: routerProfilesRepository.profiles.value.firstOrNull { it.isActive }
            ?: routerProfilesRepository.profiles.value.firstOrNull { it.isDefault }
            ?: routerProfilesRepository.profiles.value.firstOrNull()

    private fun buildRemoteTargets(): List<RemoteScanTarget> {
        return com.example.domain.network.NetworkDeviceCatalog.buildRemoteScanTargets(
            devices = networkRepository.devices.value,
            activeProfile = resolveActiveMainRouter(),
            allProfiles = routerProfilesRepository.profiles.value
        )
    }

    fun refreshSectors() {
        projectCatalogToUiState(
            targets = buildRemoteTargets(),
            sectors = buildEligibleSectors(),
            pinnedTargetId = _selectedTargetId.value
        )
    }

    /**
     * ID-based shortcut navigation (Phase 4): opens/selects a specific registered device
     * by its stable `deviceId` in Remote Spectrum mode without passing full device copies.
     */
    fun selectRemoteTargetByDeviceId(deviceId: String, switchToRemoteMode: Boolean = true): Boolean {
        val cleanId = deviceId.trim()
        if (cleanId.isBlank()) return false
        val targets = buildRemoteTargets()
        val match = targets.firstOrNull { target ->
            target.sourceDevice?.id == cleanId ||
                target.id == cleanId ||
                target.id == "device_$cleanId"
        } ?: return false

        _selectedTargetId.value = match.id
        if (switchToRemoteMode && RoleAccessPolicy.canAccessRemoteSpectrum(resolveActiveRole())) {
            setScanSource(SpectrumScanSource.REMOTE_DEVICE)
        }
        selectRemoteTarget(match)
        return true
    }

    /**
     * Deep-link entry point from `NotificationChannels.DEEP_LINK_SPECTRUM_DEVICE`:
     * resolves a target by stable `deviceId`, `target.id`, or literal IP address
     * and focuses it in Remote Spectrum mode immediately.
     */
    fun focusRemoteTargetByIdOrIp(referenceId: String, switchToRemoteMode: Boolean = true): Boolean {
        val clean = referenceId.trim()
        if (clean.isBlank()) return false
        val targets = buildRemoteTargets()
        var matchedCloudInterface: String? = null
        val match = targets.firstOrNull { target ->
            val directMatch = target.sourceDevice?.id == clean ||
                target.id == clean ||
                target.id == "device_$clean" ||
                target.id == "dev_$clean" ||
                target.ipAddress.trim().equals(clean, ignoreCase = true) ||
                target.sourceDevice?.ipAddress?.trim()?.equals(clean, ignoreCase = true) == true
            if (directMatch) return@firstOrNull true

            val cloudId = target.sourceRouterProfile?.cloudRouterId?.trim().orEmpty()
            if (cloudId.isNotEmpty()) {
                if (clean.equals(cloudId, ignoreCase = true)) {
                    return@firstOrNull true
                }
                val prefix = "${cloudId}_"
                if (clean.startsWith(prefix, ignoreCase = true)) {
                    val suffix = clean.substring(prefix.length)
                    matchedCloudInterface = com.example.domain.wifi.WirelessInterfaceSanitizer.pick(suffix)
                    return@firstOrNull true
                }
            }
            false
        } ?: return false

        _selectedTargetId.value = match.id
        if (switchToRemoteMode && RoleAccessPolicy.canAccessRemoteSpectrum(resolveActiveRole())) {
            setScanSource(SpectrumScanSource.REMOTE_DEVICE)
        }
        selectRemoteTarget(match)
        matchedCloudInterface?.let { selectRemoteInterface(it) }
        return true
    }

    fun updateRemoteTargetSearchQuery(query: String) {
        _uiState.update { current ->
            current.copy(
                remoteTargetSearchQuery = query,
                filteredRemoteTargets = DeviceSortingAndSearch.filterAndSortRemoteTargets(
                    targets = current.remoteTargets,
                    query = query,
                    vendorFilter = current.remoteTargetVendorFilter,
                    sortOption = current.remoteTargetSortOption
                )
            )
        }
    }

    fun setRemoteTargetVendorFilter(vendor: DeviceVendorProtocol?) {
        _uiState.update { current ->
            val nextVendor = if (current.remoteTargetVendorFilter == vendor) null else vendor
            current.copy(
                remoteTargetVendorFilter = nextVendor,
                filteredRemoteTargets = DeviceSortingAndSearch.filterAndSortRemoteTargets(
                    targets = current.remoteTargets,
                    query = current.remoteTargetSearchQuery,
                    vendorFilter = nextVendor,
                    sortOption = current.remoteTargetSortOption
                )
            )
        }
    }

    fun setRemoteTargetSortOption(option: DeviceSortOption) {
        _uiState.update { current ->
            current.copy(
                remoteTargetSortOption = option,
                filteredRemoteTargets = DeviceSortingAndSearch.filterAndSortRemoteTargets(
                    targets = current.remoteTargets,
                    query = current.remoteTargetSearchQuery,
                    vendorFilter = current.remoteTargetVendorFilter,
                    sortOption = option
                )
            )
        }
    }

    fun clearRemoteTargetFilters() {
        _uiState.update { current ->
            current.copy(
                remoteTargetSearchQuery = "",
                remoteTargetVendorFilter = null,
                filteredRemoteTargets = DeviceSortingAndSearch.filterAndSortRemoteTargets(
                    targets = current.remoteTargets,
                    query = "",
                    vendorFilter = null,
                    sortOption = current.remoteTargetSortOption
                )
            )
        }
    }

    fun setScanSource(source: SpectrumScanSource) {
        val activeRole = resolveActiveRole()
        if (source == SpectrumScanSource.REMOTE_DEVICE && !RoleAccessPolicy.canAccessRemoteSpectrum(activeRole)) {
            _uiState.update {
                it.copy(
                    canUseRemoteSpectrum = false,
                    scanSource = SpectrumScanSource.LOCAL_PHONE,
                    remoteErrorMessage = "ميزة فحص الطيف عن بُعد حصرية لمالك الشبكة فقط."
                )
            }
            return
        }

        if (source == SpectrumScanSource.REMOTE_DEVICE) {
            autoRefreshJob?.cancel()
            val refreshedTargets = buildRemoteTargets()
            val chosen = _uiState.value.selectedRemoteTarget?.let { prev ->
                refreshedTargets.firstOrNull { it.id == prev.id }
            } ?: refreshedTargets.firstOrNull()

            val derivedBand = chosen?.let {
                com.example.domain.wifi.SectorBandCompat.derivePreferredBand(it)
            } ?: _uiState.value.selectedBand
            val cached = chosen?.let {
                RemoteSpectrumSessionCache.get(it.id, derivedBand)
                    ?: RemoteSpectrumSessionCache.get(it.id, _uiState.value.selectedBand)
            }
            if (cached != null && chosen != null) {
                applyRemoteResultToState(
                    result = cached,
                    targets = refreshedTargets,
                    selectedTarget = chosen,
                    source = SpectrumScanSource.REMOTE_DEVICE
                )
            } else {
                val supportedBands = chosen?.let {
                    com.example.domain.wifi.SectorBandCompat.detectTargetSupportedBands(it)
                }.orEmpty()
                val safePref = chosen?.let {
                    com.example.domain.wifi.WirelessInterfaceSanitizer.pick(it.preferredInterface)
                }.orEmpty()
                _uiState.update { current ->
                    val filteredTargets = DeviceSortingAndSearch.filterAndSortRemoteTargets(
                        targets = refreshedTargets,
                        query = current.remoteTargetSearchQuery,
                        vendorFilter = current.remoteTargetVendorFilter,
                        sortOption = current.remoteTargetSortOption
                    )
                    current.copy(
                        scanSource = SpectrumScanSource.REMOTE_DEVICE,
                        canUseRemoteSpectrum = true,
                        remoteTargets = refreshedTargets,
                        filteredRemoteTargets = filteredTargets,
                        selectedRemoteTarget = chosen,
                        selectedBand = derivedBand,
                        selectedChannelWidthMhz = clampWidthForBand(derivedBand, current.selectedChannelWidthMhz),
                        supportedBandsForSelectedTarget = supportedBands,
                        availableRemoteInterfaces = emptyList(),
                        selectedRemoteInterface = safePref,
                        remoteErrorMessage = null
                    )
                }
            }
        } else {
            cancelRemoteScan()
            _uiState.update {
                it.copy(
                    scanSource = SpectrumScanSource.LOCAL_PHONE,
                    supportedBandsForSelectedTarget = emptySet(),
                    pendingApplyConfirm = null,
                    remoteErrorMessage = null
                )
            }
            checkPermissionsAndScan()
            if (licenseManager.isPro()) {
                startAutoRefreshLoop()
            }
        }
    }

    fun selectRemoteTarget(target: RemoteScanTarget) {
        _selectedTargetId.value = target.id
        val currentBand = _uiState.value.selectedBand
        val cachedForCurrent = RemoteSpectrumSessionCache.get(target.id, currentBand)
        val cachedOtherBand = if (cachedForCurrent == null) {
            val altBand = if (currentBand == WifiBand.BAND_5_GHZ) WifiBand.BAND_2_4_GHZ else WifiBand.BAND_5_GHZ
            RemoteSpectrumSessionCache.get(target.id, altBand)
        } else {
            null
        }
        val derivedBand = com.example.domain.wifi.SectorBandCompat.derivePreferredBand(
            target = target,
            cachedResult = cachedForCurrent ?: cachedOtherBand
        ) ?: currentBand
        val cached = RemoteSpectrumSessionCache.get(target.id, derivedBand) ?: cachedForCurrent ?: cachedOtherBand
        if (cached != null) {
            applyRemoteResultToState(
                result = cached,
                targets = _uiState.value.remoteTargets,
                selectedTarget = target,
                source = SpectrumScanSource.REMOTE_DEVICE
            )
        } else {
            val supportedBands = com.example.domain.wifi.SectorBandCompat.detectTargetSupportedBands(target)
            val safePreferred = com.example.domain.wifi.WirelessInterfaceSanitizer
                .pick(target.preferredInterface)
                .orEmpty()
            _uiState.update { current ->
                val effectiveWidth = clampWidthForBand(derivedBand, current.selectedChannelWidthMhz)
                val targetChanged = current.selectedRemoteTarget?.id != target.id
                current.copy(
                    selectedRemoteTarget = target,
                    selectedBand = derivedBand,
                    selectedChannelWidthMhz = effectiveWidth,
                    supportedBandsForSelectedTarget = supportedBands,
                    // Never inject unverified preferredInterface into availableRemoteInterfaces
                    availableRemoteInterfaces = emptyList(),
                    selectedRemoteInterface = safePreferred,
                    remoteNoiseFloor = if (targetChanged) null else current.remoteNoiseFloor,
                    pendingApplyConfirm = if (targetChanged) null else current.pendingApplyConfirm,
                    remoteErrorMessage = null
                )
            }
        }
    }

    fun selectRemoteInterface(interfaceName: String) {
        val clean = com.example.domain.wifi.WirelessInterfaceSanitizer.pick(interfaceName) ?: return
        _uiState.update {
            it.copy(
                selectedRemoteInterface = clean,
                remoteErrorMessage = null
            )
        }
        if (_uiState.value.scanSource == SpectrumScanSource.REMOTE_DEVICE) {
            performRemoteScan()
        }
    }

    fun setRegulatoryPreference(preference: RegulatoryDomainPreference) {
        _uiState.update { current ->
            val routerCountry = if (current.scanSource == SpectrumScanSource.REMOTE_DEVICE) {
                current.remoteNoiseFloor?.countryCode
            } else {
                null
            }
            val resolution = RegulatoryDomainPolicy.resolve(preference, routerCountry)
            val rec = recomputeRecommendation(current.copy(
                regulatoryPreference = preference,
                regulatoryResolution = resolution
            ))
            current.copy(
                regulatoryPreference = preference,
                regulatoryResolution = resolution,
                recommendation = rec,
                evaluationReadiness = rec.readiness
            )
        }
    }

    fun requestDeepDisruptiveScan() {
        val activeRole = resolveActiveRole()
        if (!RoleAccessPolicy.canAccessRemoteSpectrum(activeRole)) return
        _uiState.update { it.copy(showDisruptiveScanConfirmDialog = true) }
    }

    fun dismissDeepDisruptiveScanDialog() {
        _uiState.update { it.copy(showDisruptiveScanConfirmDialog = false) }
    }

    fun confirmDeepDisruptiveScan(
        includeNeighborScan: Boolean = false,
        includeSpectralScan: Boolean = false
    ) {
        _uiState.update {
            it.copy(
                showDisruptiveScanConfirmDialog = false,
                remoteScanIntensity = RemoteScanIntensity.DEEP_DISRUPTIVE,
                includeNeighborScan = includeNeighborScan,
                includeSpectralScan = includeSpectralScan
            )
        }
        performRemoteScan(
            intensityOverride = RemoteScanIntensity.DEEP_DISRUPTIVE,
            includeNeighborScan = includeNeighborScan,
            includeSpectralScan = includeSpectralScan
        )
    }

    fun performRemoteScan(
        intensityOverride: RemoteScanIntensity = RemoteScanIntensity.SAFE_PASSIVE,
        includeNeighborScan: Boolean = false,
        includeSpectralScan: Boolean = false
    ) {
        val activeRole = resolveActiveRole()
        if (!RoleAccessPolicy.canAccessRemoteSpectrum(activeRole)) {
            _uiState.update {
                it.copy(
                    canUseRemoteSpectrum = false,
                    scanSource = SpectrumScanSource.LOCAL_PHONE,
                    isRemoteScanning = false,
                    remoteErrorMessage = "ميزة فحص الطيف عن بُعد متاحة لمالك الشبكة فقط."
                )
            }
            return
        }

        val target = _uiState.value.selectedRemoteTarget ?: buildRemoteTargets().firstOrNull()
        if (target == null) {
            _uiState.update {
                it.copy(remoteErrorMessage = "يرجى اختيار جهاز لاسلكي أو ربط الراوتر الرئيسي أولاً.")
            }
            return
        }

        remoteScanJob?.cancel()
        val requestedBand = _uiState.value.selectedBand
        val requestedInterface = _uiState.value.selectedRemoteInterface
            .takeIf { it.isNotBlank() && it in _uiState.value.availableRemoteInterfaces }
            ?.let { com.example.domain.wifi.WirelessInterfaceSanitizer.pick(it) }
        remoteScanJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRemoteScanning = true,
                    isScanning = true,
                    remoteErrorMessage = null,
                    remoteScanIntensity = intensityOverride
                )
            }

            try {
                val result = RemoteSpectrumProvider.scanRemoteDevice(
                    target = target,
                    band = requestedBand,
                    activeRole = activeRole,
                    mainRouterProfile = resolveActiveMainRouter(),
                    preferredInterfaceOverride = requestedInterface,
                    scanIntensity = intensityOverride,
                    includeNeighborScan = includeNeighborScan,
                    includeSpectralScan = includeSpectralScan
                )

                result.onSuccess { spectrumResult ->
                    applyRemoteResultToState(
                        result = spectrumResult,
                        targets = _uiState.value.remoteTargets,
                        selectedTarget = target,
                        source = SpectrumScanSource.REMOTE_DEVICE
                    )
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isRemoteScanning = false,
                            isScanning = false,
                            evaluationReadiness = EvaluationReadiness.ERROR,
                            remoteErrorMessage = err.message ?: "تعذر إكمال الفحص عن بُعد."
                        )
                    }
                }
            } catch (ce: CancellationException) {
                _uiState.update {
                    it.copy(
                        isRemoteScanning = false,
                        isScanning = false
                    )
                }
                throw ce
            }
        }
    }

    fun cancelRemoteScan() {
        remoteScanJob?.cancel()
        remoteScanJob = null
        _uiState.update {
            it.copy(
                isRemoteScanning = false,
                isScanning = false
            )
        }
    }

    private fun applyRemoteResultToState(
        result: RemoteSpectrumResult,
        targets: List<RemoteScanTarget>,
        selectedTarget: RemoteScanTarget,
        source: SpectrumScanSource
    ) {
        val effectiveBand = result.band
        val rawAps = result.accessPoints
        val currentState = _uiState.value
        val effectiveWidth = clampWidthForBand(effectiveBand, currentState.selectedChannelWidthMhz)
        val resolution = RegulatoryDomainPolicy.resolve(
            preference = currentState.regulatoryPreference,
            routerCountryRaw = result.noiseFloor.countryCode
        )
        val filtered = filterAndSortAps(
            all = rawAps,
            band = effectiveBand,
            query = currentState.searchQuery,
            filter = currentState.neighborFilter,
            sort = currentState.neighborSort,
            referenceChannel = result.noiseFloor.currentChannel,
            referenceWidthMhz = result.noiseFloor.channelWidthMhz ?: effectiveWidth
        )
        val excludedBssids = collectExcludedBssidsForRemote(selectedTarget, result.noiseFloor)
        val recommendation = ChannelRecommendationEngine.evaluateBand(
            accessPoints = rawAps,
            band = effectiveBand,
            targetWidthMhz = effectiveWidth,
            remoteNoiseFloorDbm = result.noiseFloor.noiseFloorDbm,
            remoteChannelUtilizationPercent = result.noiseFloor.channelUtilizationPercent,
            currentChannel = result.noiseFloor.currentChannel,
            occupancySamples = result.occupancySamples,
            regulatoryResolution = resolution,
            readinessOverride = result.readiness,
            errorMessage = result.streamTrapError,
            excludedBssids = excludedBssids,
            ownConnectedClientsCount = result.noiseFloor.connectedStationCount ?: 0
        )
        val selectedMeter = filtered.firstOrNull { it.hasMeasuredRssi } ?: filtered.firstOrNull()
        val now = result.noiseFloor.scannedAtEpochMs
        val initialHistory = selectedMeter?.takeIf { it.hasMeasuredRssi }
            ?.let { listOf(SignalHistoryPoint(now, it.rssiDbm)) } ?: emptyList()
        val detectedList = result.detectedInterfaces
            .ifEmpty { listOfNotNull(result.noiseFloor.interfaceName.takeIf { it.isNotBlank() }) }
            .mapNotNull { com.example.domain.wifi.WirelessInterfaceSanitizer.pick(it) }
            .distinct()
        val supportedBands = com.example.domain.wifi.SectorBandCompat.detectTargetSupportedBands(
            target = selectedTarget,
            cachedNoiseFloor = result.noiseFloor
        )
        val ageSec = (result.ageMs() / 1000L).coerceAtLeast(0L)
        val isExpired = result.isExpired()

        _uiState.update { current ->
            val filteredTargets = DeviceSortingAndSearch.filterAndSortRemoteTargets(
                targets = targets,
                query = current.remoteTargetSearchQuery,
                vendorFilter = current.remoteTargetVendorFilter,
                sortOption = current.remoteTargetSortOption
            )
            current.copy(
                scanSource = source,
                canUseRemoteSpectrum = true,
                remoteTargets = targets,
                filteredRemoteTargets = filteredTargets,
                selectedRemoteTarget = selectedTarget,
                isRemoteScanning = false,
                isScanning = false,
                scanState = if (result.readiness == EvaluationReadiness.ERROR) {
                    ScanState.Error(result.streamTrapError ?: "فشل جلب قياسات الراوتر.")
                } else {
                    ScanState.Ready(rawAps, resultsUpdated = result.readiness == EvaluationReadiness.READY_FULL_SCAN, capturedAtEpochMs = now)
                },
                selectedBand = effectiveBand,
                selectedChannelWidthMhz = effectiveWidth,
                supportedBandsForSelectedTarget = supportedBands,
                allAccessPoints = rawAps,
                filteredAccessPoints = filtered,
                recommendation = recommendation,
                selectedApForMeter = selectedMeter,
                signalHistory = initialHistory,
                minRssiDbm = selectedMeter?.rssiDbm ?: -95,
                maxRssiDbm = selectedMeter?.rssiDbm ?: -30,
                avgRssiDbm = selectedMeter?.rssiDbm ?: -60,
                lastScanTime = now,
                remoteNoiseFloor = result.noiseFloor,
                availableRemoteInterfaces = detectedList,
                selectedRemoteInterface = com.example.domain.wifi.WirelessInterfaceSanitizer
                    .pick(result.noiseFloor.interfaceName)
                    ?: detectedList.firstOrNull().orEmpty(),
                occupancySamples = result.occupancySamples,
                spectralSamples = result.spectralSamples,
                evaluationReadiness = result.readiness,
                remoteScanIntensity = result.scanIntensity,
                regulatoryResolution = resolution,
                isCachedSnapshotExpired = isExpired,
                snapshotAgeSeconds = ageSec,
                inspectedChannel = null,
                remoteErrorMessage = result.streamTrapError
            )
        }
    }

    fun checkPermissionsAndScan() {
        val hasPerms = scannerManager.hasRequiredPermissions()
        val wifiEnabled = scannerManager.isWifiEnabled()
        val locationEnabled = scannerManager.isLocationEnabled()
        _uiState.update {
            it.copy(
                hasPermissions = hasPerms,
                isWifiEnabled = wifiEnabled,
                isLocationEnabled = locationEnabled
            )
        }
        if (_uiState.value.scanSource == SpectrumScanSource.LOCAL_PHONE) {
            performScan(consumeFreeQuota = false)
        }
    }

    fun onPermissionsGranted() {
        _uiState.update {
            it.copy(
                hasPermissions = scannerManager.hasRequiredPermissions(),
                isLocationEnabled = scannerManager.isLocationEnabled()
            )
        }
        if (_uiState.value.scanSource == SpectrumScanSource.LOCAL_PHONE) {
            performScan()
        }
    }

    private fun clampWidthForBand(band: WifiBand, requestedWidth: Int): Int {
        return when (band) {
            WifiBand.BAND_2_4_GHZ, WifiBand.SUPERCHANNEL_2G -> when {
                requestedWidth >= 40 -> 40
                requestedWidth <= 5 -> 5
                requestedWidth <= 10 -> 10
                else -> 20
            }
            WifiBand.BAND_5_GHZ, WifiBand.SUPERCHANNEL_5G -> when {
                requestedWidth >= 160 -> 160
                requestedWidth >= 80 -> 80
                requestedWidth >= 40 -> 40
                requestedWidth <= 5 -> 5
                requestedWidth <= 10 -> 10
                else -> 20
            }
            WifiBand.BAND_6_GHZ -> when {
                requestedWidth >= 320 -> 320
                requestedWidth >= 160 -> 160
                requestedWidth >= 80 -> 80
                requestedWidth >= 40 -> 40
                else -> 20
            }
        }
    }

    private fun collectExcludedBssidsForRemote(
        target: RemoteScanTarget?,
        nf: RemoteNoiseFloorSnapshot?
    ): Set<String> {
        return buildSet {
            target?.macAddress?.takeIf { it.isNotBlank() }?.let { add(it) }
            target?.sourceDevice?.macAddress?.takeIf { it.isNotBlank() }?.let { add(it) }
            nf?.ownInterfaceMacs?.forEach { mac ->
                if (mac.isNotBlank()) add(mac)
            }
        }
    }

    private fun recomputeRecommendation(
        state: WifiSpectrumUiState,
        bandOverride: WifiBand = state.selectedBand,
        widthOverride: Int = clampWidthForBand(bandOverride, state.selectedChannelWidthMhz)
    ): ChannelRecommendation {
        val isRemote = state.scanSource == SpectrumScanSource.REMOTE_DEVICE
        val nf = if (isRemote) state.remoteNoiseFloor else null
        val localConn = state.currentConnection
        val currentCh = if (isRemote) {
            nf?.currentChannel
        } else {
            localConn.takeIf { it.isConnected && it.channel > 0 }?.channel
        }
        val excludedBssids = if (isRemote) {
            collectExcludedBssidsForRemote(state.selectedRemoteTarget, nf)
        } else {
            setOfNotNull(localConn.bssid.takeIf { localConn.isConnected && it.isNotBlank() })
        }
        return ChannelRecommendationEngine.evaluateBand(
            accessPoints = state.allAccessPoints,
            band = bandOverride,
            targetWidthMhz = widthOverride,
            remoteNoiseFloorDbm = nf?.noiseFloorDbm,
            remoteChannelUtilizationPercent = nf?.channelUtilizationPercent,
            currentChannel = currentCh,
            occupancySamples = if (isRemote) state.occupancySamples else emptyList(),
            regulatoryResolution = state.regulatoryResolution,
            readinessOverride = if (isRemote) nf?.readiness else null,
            errorMessage = if (isRemote) state.remoteErrorMessage else null,
            excludedBssids = excludedBssids,
            ownConnectedClientsCount = if (isRemote) (nf?.connectedStationCount ?: 0) else 0
        )
    }

    private fun resolveReferenceChannelAndWidth(state: WifiSpectrumUiState): Pair<Int?, Int> {
        return if (state.scanSource == SpectrumScanSource.REMOTE_DEVICE) {
            val nf = state.remoteNoiseFloor
            nf?.currentChannel to (nf?.channelWidthMhz ?: state.selectedChannelWidthMhz)
        } else {
            val ch = state.currentConnection.takeIf { it.isConnected && it.channel > 0 }?.channel
            ch to state.selectedChannelWidthMhz
        }
    }

    fun setSelectedBand(band: WifiBand) {
        val current = _uiState.value
        if (current.scanSource == SpectrumScanSource.REMOTE_DEVICE) {
            val supported = current.supportedBandsForSelectedTarget
            val normalizedBand = com.example.domain.wifi.SectorBandCompat.normalizeBand(band)
            if (supported.isNotEmpty() && normalizedBand !in supported) {
                return
            }
            val target = current.selectedRemoteTarget
            val cached = target?.let { RemoteSpectrumSessionCache.get(it.id, band) }
            if (cached != null) {
                applyRemoteResultToState(
                    result = cached,
                    targets = current.remoteTargets,
                    selectedTarget = target,
                    source = SpectrumScanSource.REMOTE_DEVICE
                )
                return
            }
        }

        _uiState.update { currentState ->
            val effectiveWidth = clampWidthForBand(band, currentState.selectedChannelWidthMhz)
            val recommendation = recomputeRecommendation(currentState, bandOverride = band, widthOverride = effectiveWidth)
            val (refCh, refWidth) = resolveReferenceChannelAndWidth(currentState)
            val filtered = filterAndSortAps(
                all = currentState.allAccessPoints,
                band = band,
                query = currentState.searchQuery,
                filter = currentState.neighborFilter,
                sort = currentState.neighborSort,
                referenceChannel = refCh,
                referenceWidthMhz = refWidth
            )
            val selectedMeterAp = if (currentState.selectedApForMeter?.band != band) {
                filtered.firstOrNull()
            } else {
                currentState.selectedApForMeter
            }

            currentState.copy(
                selectedBand = band,
                selectedChannelWidthMhz = effectiveWidth,
                recommendation = recommendation,
                evaluationReadiness = recommendation.readiness,
                filteredAccessPoints = filtered,
                selectedApForMeter = selectedMeterAp,
                inspectedChannel = null
            )
        }
    }

    fun setChannelWidthMhz(widthMhz: Int) {
        _uiState.update { currentState ->
            val effectiveWidth = clampWidthForBand(currentState.selectedBand, widthMhz)
            val recommendation = recomputeRecommendation(currentState, widthOverride = effectiveWidth)
            currentState.copy(
                selectedChannelWidthMhz = effectiveWidth,
                recommendation = recommendation,
                evaluationReadiness = recommendation.readiness
            )
        }
    }

    fun setInspectedChannel(channel: Int?) {
        _uiState.update { current ->
            current.copy(inspectedChannel = if (current.inspectedChannel == channel) null else channel)
        }
    }

    fun setRefreshInterval(interval: ScanRefreshInterval) {
        _uiState.update { it.copy(refreshInterval = interval) }
        if (_uiState.value.scanSource == SpectrumScanSource.LOCAL_PHONE) {
            startAutoRefreshLoop()
        }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { currentState ->
            val (refCh, refWidth) = resolveReferenceChannelAndWidth(currentState)
            val filtered = filterAndSortAps(
                all = currentState.allAccessPoints,
                band = currentState.selectedBand,
                query = query,
                filter = currentState.neighborFilter,
                sort = currentState.neighborSort,
                referenceChannel = refCh,
                referenceWidthMhz = refWidth
            )
            currentState.copy(
                searchQuery = query,
                filteredAccessPoints = filtered
            )
        }
    }

    fun setNeighborFilter(filter: NeighborApFilter) {
        _uiState.update { currentState ->
            val (refCh, refWidth) = resolveReferenceChannelAndWidth(currentState)
            val filtered = filterAndSortAps(
                all = currentState.allAccessPoints,
                band = currentState.selectedBand,
                query = currentState.searchQuery,
                filter = filter,
                sort = currentState.neighborSort,
                referenceChannel = refCh,
                referenceWidthMhz = refWidth
            )
            currentState.copy(
                neighborFilter = filter,
                filteredAccessPoints = filtered
            )
        }
    }

    fun setNeighborSort(sort: NeighborApSort) {
        _uiState.update { currentState ->
            val (refCh, refWidth) = resolveReferenceChannelAndWidth(currentState)
            val filtered = filterAndSortAps(
                all = currentState.allAccessPoints,
                band = currentState.selectedBand,
                query = currentState.searchQuery,
                filter = currentState.neighborFilter,
                sort = sort,
                referenceChannel = refCh,
                referenceWidthMhz = refWidth
            )
            currentState.copy(
                neighborSort = sort,
                filteredAccessPoints = filtered
            )
        }
    }

    fun selectApForMeter(ap: WifiAccessPoint) {
        _uiState.update { currentState ->
            val initialHistory = listOf(SignalHistoryPoint(System.currentTimeMillis(), ap.rssiDbm))
            currentState.copy(
                selectedApForMeter = ap,
                signalHistory = initialHistory,
                minRssiDbm = ap.rssiDbm,
                maxRssiDbm = ap.rssiDbm,
                avgRssiDbm = ap.rssiDbm
            )
        }
    }

    fun performScan(consumeFreeQuota: Boolean = true) {
        if (_uiState.value.scanSource == SpectrumScanSource.REMOTE_DEVICE) {
            performRemoteScan(intensityOverride = RemoteScanIntensity.SAFE_PASSIVE)
            return
        }

        viewModelScope.launch {
            val isPro = licenseManager.isPro()
            if (!isPro && consumeFreeQuota && !licenseManager.canPerformWifiSpectrumScan()) {
                _uiState.update {
                    it.copy(
                        isScanning = false,
                        isFreeQuotaExhausted = true,
                        remainingFreeScans = 0
                    )
                }
                return@launch
            }

            val hasPerms = scannerManager.hasRequiredPermissions()
            val locationEnabled = scannerManager.isLocationEnabled()
            val wifiEnabled = scannerManager.isWifiEnabled()
            if (!hasPerms) {
                applyLocalScanState(ScanState.NoPermission, consumeQuotaOnFresh = false)
                return@launch
            }
            if (!locationEnabled) {
                applyLocalScanState(ScanState.LocationServicesDisabled, consumeQuotaOnFresh = false)
                return@launch
            }
            if (!wifiEnabled) {
                applyLocalScanState(ScanState.WifiDisabled, consumeQuotaOnFresh = false)
                return@launch
            }

            pendingLocalQuotaConsume = !isPro && consumeFreeQuota
            _uiState.update { it.copy(isScanning = true, throttleWaitSeconds = 0) }

            // H5: Inspect real boolean return from startScan() instead of ignoring it
            val scanStarted = scannerManager.triggerHardwareScan()
            if (!scanStarted) {
                val waitSec = scannerManager.estimateThrottleWaitSeconds().coerceAtLeast(15)
                val cached = (scannerManager.scan() as? ScanState.Ready)?.accessPoints
                    ?: _uiState.value.allAccessPoints
                pendingLocalQuotaConsume = false
                applyLocalScanState(
                    ScanState.Throttled(cachedAccessPoints = cached, retryAfterSeconds = waitSec),
                    consumeQuotaOnFresh = false
                )
            } else {
                // BroadcastReceiver via observeScanState() will deliver EXTRA_RESULTS_UPDATED
                // Keep a short fallback readout if receiver hasn't fired within 5s
                delay(4_500L)
                if (_uiState.value.isScanning) {
                    applyLocalScanState(scannerManager.scan(), consumeQuotaOnFresh = false)
                }
            }
        }
    }

    private fun applyLocalScanState(state: ScanState, consumeQuotaOnFresh: Boolean) {
        val hasPerms = scannerManager.hasRequiredPermissions()
        val wifiEnabled = scannerManager.isWifiEnabled()
        val locationEnabled = scannerManager.isLocationEnabled()
        val currentState = _uiState.value
        val currentBand = currentState.selectedBand
        val currentConn = scannerManager.getCurrentConnectionInfo()
        val isPro = licenseManager.isPro()

        val resultsUpdated = (state as? ScanState.Ready)?.resultsUpdated == true
        val throttleWait = (state as? ScanState.Throttled)?.retryAfterSeconds ?: 0

        // L3: Consume free scan quota ONLY when Android confirms fresh scan results arrived
        if (consumeQuotaOnFresh && !isPro && resultsUpdated && hasPerms && wifiEnabled && locationEnabled) {
            licenseManager.consumeFreeSpectrumScan()
            pendingLocalQuotaConsume = false
            com.example.data.analytics.AnalyticsTracker.logWifiSpectrumScanned(getApplication())
        }

        val rawAps = when (state) {
            is ScanState.Ready -> state.accessPoints
            is ScanState.Throttled -> state.cachedAccessPoints.ifEmpty { currentState.allAccessPoints }
            else -> currentState.allAccessPoints
        }

        val currentWidth = clampWidthForBand(currentBand, currentState.selectedChannelWidthMhz)
        val localReg = RegulatoryDomainPolicy.resolve(
            preference = currentState.regulatoryPreference,
            routerCountryRaw = null
        )
        val recommendation = ChannelRecommendationEngine.evaluateBand(
            accessPoints = rawAps,
            band = currentBand,
            targetWidthMhz = currentWidth,
            currentChannel = currentConn.takeIf { it.isConnected && it.channel > 0 }?.channel,
            regulatoryResolution = localReg,
            readinessOverride = when {
                !hasPerms || !wifiEnabled || !locationEnabled -> EvaluationReadiness.INSUFFICIENT_DATA
                rawAps.isEmpty() -> EvaluationReadiness.INSUFFICIENT_DATA
                else -> EvaluationReadiness.READY_FULL_SCAN
            },
            excludedBssids = setOfNotNull(currentConn.bssid.takeIf { currentConn.isConnected && it.isNotBlank() })
        )
        val filtered = filterAndSortAps(
            all = rawAps,
            band = currentBand,
            query = currentState.searchQuery,
            filter = currentState.neighborFilter,
            sort = currentState.neighborSort,
            referenceChannel = currentConn.takeIf { it.isConnected && it.channel > 0 }?.channel,
            referenceWidthMhz = currentWidth
        )

        val currentSelected = currentState.selectedApForMeter
        val updatedSelected = if (currentSelected != null) {
            rawAps.find { it.bssid == currentSelected.bssid } ?: currentSelected
        } else {
            filtered.firstOrNull()
        }

        val now = System.currentTimeMillis()
        // H5: Append signalHistory ONLY when resultsUpdated == true (no fake duplicate points during throttle)
        val newHistory = currentState.signalHistory.toMutableList()
        if (resultsUpdated && updatedSelected != null) {
            newHistory.add(SignalHistoryPoint(now, updatedSelected.rssiDbm))
            while (newHistory.size > 25) {
                newHistory.removeAt(0)
            }
        }

        val minRssi = newHistory.minOfOrNull { it.rssiDbm } ?: -95
        val maxRssi = newHistory.maxOfOrNull { it.rssiDbm } ?: -30
        val avgRssi = if (newHistory.isNotEmpty()) newHistory.map { it.rssiDbm }.average().toInt() else -60

        val remainingAfter = licenseManager.remainingFreeSpectrumScans()
        val quotaExhausted = !isPro && remainingAfter <= 0
        val sectors = buildEligibleSectors()

        _uiState.update {
            it.copy(
                scanState = state,
                isScanning = false,
                hasPermissions = hasPerms,
                isWifiEnabled = wifiEnabled,
                isLocationEnabled = locationEnabled,
                isScanThrottlingEnabled = scannerManager.isScanThrottleEnabledCompat(),
                throttleWaitSeconds = throttleWait,
                allAccessPoints = rawAps,
                filteredAccessPoints = filtered,
                recommendation = recommendation,
                evaluationReadiness = recommendation.readiness,
                regulatoryResolution = localReg,
                selectedApForMeter = updatedSelected,
                signalHistory = newHistory,
                lastScanTime = if (resultsUpdated || it.lastScanTime == 0L) now else it.lastScanTime,
                minRssiDbm = minRssi,
                maxRssiDbm = maxRssi,
                avgRssiDbm = avgRssi,
                currentConnection = currentConn,
                remainingFreeScans = remainingAfter,
                isFreeQuotaExhausted = quotaExhausted,
                availableSectors = sectors,
                occupancySamples = emptyList(),
                spectralSamples = emptyList()
            )
        }
    }

    private fun resolvePreviousChannelAndFreq(device: NetworkDevice): Pair<Int?, Int?> {
        val currentState = _uiState.value
        val nf = currentState.remoteNoiseFloor
        val targetMatches = nf != null && (
            currentState.selectedRemoteTarget?.sourceDevice?.id == device.id ||
                currentState.selectedRemoteTarget?.ipAddress?.trim() == device.ipAddress.trim()
            )
        if (targetMatches && nf != null && nf.currentChannel != null && nf.currentFrequencyMhz != null) {
            return nf.currentChannel to nf.currentFrequencyMhz
        }
        val parsed = WifiFrequencyHelper.parseChannelAndFrequency(device.frequency)
        if (parsed.first != null && parsed.second != null) {
            return parsed
        }
        val latest = historyStore.records.value.firstOrNull { it.deviceId == device.id }
        if (latest != null) {
            return latest.newChannel to latest.newFrequencyMhz
        }
        return null to null
    }

    private fun resolveTargetDeviceForRemoteApply(target: RemoteScanTarget, selectedInterface: String): NetworkDevice? {
        target.sourceDevice?.let { return it }
        if (target.isMainRouterProfile) {
            val profile = target.sourceRouterProfile ?: return null
            val safeWireless = com.example.domain.wifi.WirelessInterfaceSanitizer.pick(selectedInterface).orEmpty()
            return NetworkDevice(
                id = "router_${profile.id}",
                name = profile.name.ifBlank { "الراوتر الرئيسي" },
                ipAddress = target.ipAddress.ifBlank { profile.host.trim() },
                deviceType = DeviceType.ROUTER,
                vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
                model = target.model,
                managementPort = profile.apiPort.takeIf { it in 1..65535 } ?: 8728,
                webManagementPort = profile.webPort.takeIf { it in 1..65535 } ?: 80,
                credentials = profile.username.trim(),
                password = profile.password,
                wirelessInterface = safeWireless
            )
        }
        return null
    }

    /**
     * Phase 3 unified apply entry point:
     * - In [SpectrumScanSource.REMOTE_DEVICE] mode with an active target (saved device OR main
     *   router profile), routes directly to the short confirmation dialog for THAT target without
     *   showing the sector picker list, after validating band compatibility.
     * - In [SpectrumScanSource.LOCAL_PHONE] mode, opens the filtered sector picker dialog.
     */
    fun requestApplyChannel(channel: Int, frequencyMhz: Int) {
        val current = _uiState.value
        val activeTarget = current.selectedRemoteTarget
        if (current.scanSource == SpectrumScanSource.REMOTE_DEVICE && activeTarget != null) {
            val effectiveInterface = com.example.domain.wifi.WirelessInterfaceSanitizer
                .pick(current.selectedRemoteInterface)
                ?: com.example.domain.wifi.WirelessInterfaceSanitizer.pick(activeTarget.preferredInterface)
            val targetDevice = resolveTargetDeviceForRemoteApply(activeTarget, effectiveInterface.orEmpty())
            if (targetDevice != null) {
                val matchingNoiseFloor = current.remoteNoiseFloor
                val bandError = com.example.domain.wifi.SectorBandCompat.validateApplyBand(
                    device = targetDevice,
                    targetFrequencyMhz = frequencyMhz,
                    detectedBand = matchingNoiseFloor?.band,
                    detectedInterfaceName = effectiveInterface,
                    cachedNoiseFloor = matchingNoiseFloor,
                    requireKnownBand = false
                )
                if (bandError != null) {
                    _uiState.update {
                        it.copy(
                            pendingApplyConfirm = null,
                            showSectorPickerForApply = null,
                            channelApplyState = ChannelApplyUiState.Error(
                                messageArabic = bandError,
                                webUrl = ChannelApplierService.buildDeviceWebUrl(targetDevice),
                                frequencyCopyText = "$frequencyMhz"
                            )
                        )
                    }
                    return
                }
                val currentFreq = matchingNoiseFloor?.currentFrequencyMhz
                    ?: WifiFrequencyHelper.parseChannelAndFrequency(targetDevice.frequency).second
                _uiState.update {
                    it.copy(
                        showSectorPickerForApply = null,
                        pendingApplyConfirm = PendingChannelApplyConfirm(
                            device = targetDevice,
                            channel = channel,
                            frequencyMhz = frequencyMhz,
                            currentFrequencyMhz = currentFreq,
                            wirelessInterface = effectiveInterface.orEmpty(),
                            isMainRouter = activeTarget.isMainRouterProfile
                        )
                    )
                }
                return
            }
        }

        // Local Phone mode (or no selected remote target): open sector picker dialog
        refreshSectors()
        _uiState.update {
            it.copy(
                pendingApplyConfirm = null,
                showSectorPickerForApply = channel to frequencyMhz
            )
        }
    }

    fun selectSectorFromPicker(device: NetworkDevice) {
        val current = _uiState.value
        val pending = current.showSectorPickerForApply ?: return
        val (targetCh, targetFreq) = pending
        val matchingNoiseFloor = current.remoteNoiseFloor?.takeIf {
            current.selectedRemoteTarget?.sourceDevice?.id == device.id ||
                current.selectedRemoteTarget?.ipAddress?.trim() == device.ipAddress.trim()
        }
        val effectiveInterface = if (matchingNoiseFloor != null) {
            com.example.domain.wifi.WirelessInterfaceSanitizer.pick(current.selectedRemoteInterface)
        } else {
            null
        } ?: com.example.domain.wifi.WirelessInterfaceSanitizer.pick(device.wirelessInterface)

        val bandError = com.example.domain.wifi.SectorBandCompat.validateApplyBand(
            device = device,
            targetFrequencyMhz = targetFreq,
            detectedBand = matchingNoiseFloor?.band,
            detectedInterfaceName = effectiveInterface,
            cachedNoiseFloor = matchingNoiseFloor,
            requireKnownBand = false
        )
        if (bandError != null) {
            _uiState.update {
                it.copy(
                    showSectorPickerForApply = null,
                    pendingApplyConfirm = null,
                    channelApplyState = ChannelApplyUiState.Error(
                        messageArabic = bandError,
                        webUrl = ChannelApplierService.buildDeviceWebUrl(device),
                        frequencyCopyText = "$targetFreq"
                    )
                )
            }
            return
        }

        val currentFreq = matchingNoiseFloor?.currentFrequencyMhz
            ?: WifiFrequencyHelper.parseChannelAndFrequency(device.frequency).second
        _uiState.update {
            it.copy(
                showSectorPickerForApply = null,
                pendingApplyConfirm = PendingChannelApplyConfirm(
                    device = device,
                    channel = targetCh,
                    frequencyMhz = targetFreq,
                    currentFrequencyMhz = currentFreq,
                    wirelessInterface = effectiveInterface.orEmpty(),
                    isMainRouter = false
                )
            )
        }
    }

    fun dismissApplyConfirm() {
        _uiState.update { it.copy(pendingApplyConfirm = null) }
    }

    fun dismissSectorPicker() {
        _uiState.update { it.copy(showSectorPickerForApply = null) }
    }

    fun applyChannelToSector(device: NetworkDevice, channel: Int, frequencyMhz: Int) {
        viewModelScope.launch {
            val activeRole = resolveActiveRole()
            if (!RoleAccessPolicy.canAccessRemoteSpectrum(activeRole)) {
                _uiState.update {
                    it.copy(
                        pendingApplyConfirm = null,
                        channelApplyState = ChannelApplyUiState.Error(
                            messageArabic = "تعديل ترددات الأجهزة حصري لمالك الشبكة (NETWORK_OWNER) فقط.",
                            webUrl = "",
                            frequencyCopyText = "$frequencyMhz"
                        )
                    )
                }
                return@launch
            }

            val currentState = _uiState.value
            val targetMatchesScanned = currentState.remoteNoiseFloor != null && (
                currentState.selectedRemoteTarget?.sourceDevice?.id == device.id ||
                    currentState.selectedRemoteTarget?.ipAddress?.trim() == device.ipAddress.trim()
                )
            val matchingNoiseFloor = if (targetMatchesScanned) currentState.remoteNoiseFloor else null
            val effectiveInterface = if (targetMatchesScanned) {
                com.example.domain.wifi.WirelessInterfaceSanitizer.pick(currentState.selectedRemoteInterface)
            } else {
                null
            } ?: com.example.domain.wifi.WirelessInterfaceSanitizer.pick(device.wirelessInterface)

            // Phase 3 Logic Layer Guard: Reject band mismatch (or unknown unscanned device) BEFORE any connection
            val bandError = com.example.domain.wifi.SectorBandCompat.validateApplyBand(
                device = device,
                targetFrequencyMhz = frequencyMhz,
                detectedBand = matchingNoiseFloor?.band,
                detectedInterfaceName = effectiveInterface,
                cachedNoiseFloor = matchingNoiseFloor,
                requireKnownBand = matchingNoiseFloor == null
            )
            if (bandError != null) {
                _uiState.update {
                    it.copy(
                        pendingApplyConfirm = null,
                        channelApplyState = ChannelApplyUiState.Error(
                            messageArabic = bandError,
                            webUrl = ChannelApplierService.buildDeviceWebUrl(device),
                            frequencyCopyText = "$frequencyMhz"
                        )
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    pendingApplyConfirm = null,
                    channelApplyState = ChannelApplyUiState.Applying(
                        deviceName = device.name,
                        channel = channel,
                        frequencyMhz = frequencyMhz
                    )
                )
            }

            val (prevCh, prevFreq) = resolvePreviousChannelAndFreq(device)
            val prevWidth = matchingNoiseFloor?.channelWidthMhz
            val prevLayout = matchingNoiseFloor?.extensionLayout
            val targetBand = RfMath.frequencyToBand(frequencyMhz)
            val targetWidth = clampWidthForBand(targetBand, currentState.selectedChannelWidthMhz)
            val mainProfile = resolveActiveMainRouter()

            val result = ChannelApplierService.applyChannel(
                device = device,
                channel = channel,
                frequencyMhz = frequencyMhz,
                mainRouterProfile = mainProfile,
                preferredInterfaceOverride = effectiveInterface,
                band = targetBand,
                widthMhz = targetWidth,
                extensionLayout = null,
                detectedDeviceBand = matchingNoiseFloor?.band,
                requireKnownBand = matchingNoiseFloor == null
            )

            when (result) {
                is ChannelApplyResult.Success -> {
                    networkRepository.updateDeviceFrequency(device.id, result.updatedFrequencyLabel)
                    val changeRecord = ChannelChangeRecord(
                        deviceId = device.id,
                        deviceName = device.name.ifBlank { device.ipAddress },
                        deviceIp = device.ipAddress.trim(),
                        vendor = device.vendor,
                        interfaceName = effectiveInterface.orEmpty(),
                        band = targetBand,
                        previousChannel = prevCh,
                        previousFrequencyMhz = prevFreq,
                        previousChannelWidthMhz = prevWidth,
                        previousExtensionLayout = prevLayout,
                        newChannel = channel,
                        newFrequencyMhz = frequencyMhz,
                        channelWidthMhz = targetWidth,
                        newExtensionLayout = null,
                        isRollback = false,
                        transportSummary = device.vendor.labelArabic,
                        statusMessage = result.messageArabic
                    )
                    historyStore.recordChange(changeRecord)
                    refreshSectors()

                    // Phase 5: Capture BeforeSnapshot and schedule passive 90s & 5m verification checks
                    val existingBaseline = com.example.domain.network.RfDegradationWatchdog.getBaseline(
                        getApplication(),
                        device.id
                    )
                    val beforeSample = com.example.domain.network.SafeLinkTelemetrySample(
                        deviceId = device.id,
                        deviceName = device.name.ifBlank { device.ipAddress },
                        deviceIp = device.ipAddress.trim(),
                        vendor = device.vendor,
                        interfaceName = effectiveInterface.orEmpty(),
                        band = targetBand,
                        channel = prevCh,
                        frequencyMhz = prevFreq,
                        noiseFloorDbm = matchingNoiseFloor?.noiseFloorDbm ?: existingBaseline?.lastNoiseFloorDbm,
                        txCcqPercent = matchingNoiseFloor?.txCcqPercent ?: existingBaseline?.lastTxCcqPercent,
                        rttAvgMs = device.pingLatencyMs ?: existingBaseline?.lastRttAvgMs,
                        connectedClientsCount = matchingNoiseFloor?.connectedStationCount ?: existingBaseline?.lastConnectedClientsCount
                    )
                    val beforeScore = com.example.domain.network.RfDegradationEvaluator.computeStandaloneHealthScore(
                        sample = beforeSample,
                        referenceBaseline = existingBaseline
                    )
                    val beforeSnapshot = com.example.domain.network.BeforeChannelChangeSnapshot(
                        deviceId = device.id,
                        deviceName = device.name.ifBlank { device.ipAddress },
                        deviceIp = device.ipAddress.trim(),
                        previousChannel = prevCh,
                        newChannel = channel,
                        noiseFloorDbm = beforeSample.noiseFloorDbm,
                        txCcqPercent = beforeSample.txCcqPercent,
                        rttAvgMs = beforeSample.rttAvgMs,
                        healthScore = beforeScore
                    )
                    val pendingVerification = com.example.domain.network.PostChannelChangeVerifier.createPendingResult(
                        before = beforeSnapshot,
                        rollbackRecord = changeRecord
                    )
                    _uiState.update {
                        it.copy(
                            channelApplyState = ChannelApplyUiState.Success(result.messageArabic),
                            postChangeVerification = pendingVerification
                        )
                    }
                    schedulePostChannelChangeVerification(
                        device = device,
                        before = beforeSnapshot,
                        rollbackRecord = changeRecord,
                        mainProfile = mainProfile
                    )
                }
                is ChannelApplyResult.RequiresWebFallback -> {
                    _uiState.update {
                        it.copy(
                            channelApplyState = ChannelApplyUiState.WebFallback(
                                reasonArabic = result.reasonArabic,
                                webUrl = result.webUrl,
                                frequencyCopyText = result.frequencyCopyText
                            )
                        )
                    }
                }
                is ChannelApplyResult.Error -> {
                    _uiState.update {
                        it.copy(
                            channelApplyState = ChannelApplyUiState.Error(
                                messageArabic = result.messageArabic,
                                webUrl = result.webUrl,
                                frequencyCopyText = result.frequencyCopyText
                            )
                        )
                    }
                }
            }
        }
    }

    fun dismissPostChangeVerification() {
        postChangeVerifyJob?.cancel()
        postChangeVerifyJob = null
        _uiState.update { it.copy(postChangeVerification = null) }
    }

    private fun schedulePostChannelChangeVerification(
        device: NetworkDevice,
        before: com.example.domain.network.BeforeChannelChangeSnapshot,
        rollbackRecord: ChannelChangeRecord,
        mainProfile: com.example.data.network.RouterConnectionProfile?
    ) {
        postChangeVerifyJob?.cancel()
        postChangeVerifyJob = viewModelScope.launch {
            val stages = listOf(
                com.example.domain.network.PostChannelChangeVerifier.FIRST_CHECK_DELAY_MS to "فحص الاستقرار الأول (90 ثانية)",
                (com.example.domain.network.PostChannelChangeVerifier.SECOND_CHECK_DELAY_MS -
                    com.example.domain.network.PostChannelChangeVerifier.FIRST_CHECK_DELAY_MS) to "فحص الاستقرار النهائي (5 دقائق)"
            )
            var alertSent = false
            for ((waitMs, stageLabel) in stages) {
                delay(waitMs)
                val app = getApplication<Application>()
                val mainClient = mainProfile?.takeIf { it.isConnectable }?.let {
                    com.example.data.network.remote.MikrotikClientFactory.createForProfile(it, app)
                }
                val transport = if (mainProfile?.hasCloudRelayConfig == true) {
                    com.example.data.network.remote.MikrotikClientFactory.resolveLanHttpTransport(mainProfile)
                } else {
                    com.example.data.wifi.remote.PrivateLanHttpClient
                }
                val isMainRouter = mainProfile != null &&
                    device.ipAddress.trim().equals(mainProfile.host.trim(), ignoreCase = true)
                val sample = com.example.domain.network.SafeLinkTelemetryCollector.collectForDevice(
                    device = device,
                    mainRouterClient = mainClient,
                    devicePassword = device.password,
                    isMainRouterTarget = isMainRouter,
                    httpTransport = transport,
                    mainRouterProfile = mainProfile
                ).getOrNull() ?: continue

                val baseline = com.example.domain.network.RfDegradationWatchdog.getBaseline(app, device.id)
                val verification = com.example.domain.network.PostChannelChangeVerifier.evaluatePostChangeOutcome(
                    before = before,
                    afterSample = sample,
                    referenceBaseline = baseline,
                    checkStageLabelAr = stageLabel,
                    rollbackRecord = rollbackRecord
                )
                _uiState.update { it.copy(postChangeVerification = verification) }

                if (verification.verdict == com.example.domain.network.PostChangeVerdict.DEGRADED_ROLLBACK_RECOMMENDED && !alertSent) {
                    alertSent = true
                    runCatching {
                        com.example.data.notifications.NotificationRepository(app).dispatchLocalRfAlert(
                            title = verification.titleAr,
                            body = verification.summaryAr,
                            isRecovery = false,
                            deviceReferenceId = device.id
                        )
                    }
                }
            }
        }
    }

    fun rollbackChannelChange(record: ChannelChangeRecord) {
        viewModelScope.launch {
            val activeRole = resolveActiveRole()
            if (!RoleAccessPolicy.canAccessRemoteSpectrum(activeRole)) {
                _uiState.update {
                    it.copy(
                        channelApplyState = ChannelApplyUiState.Error(
                            messageArabic = "التراجع عن القناة حصري لمالك الشبكة (NETWORK_OWNER) فقط.",
                            webUrl = "",
                            frequencyCopyText = ""
                        )
                    )
                }
                return@launch
            }

            val prevChannel = record.previousChannel
            val prevFreq = record.previousFrequencyMhz
            if (!record.canRollback || prevChannel == null || prevFreq == null) {
                _uiState.update {
                    it.copy(
                        channelApplyState = ChannelApplyUiState.Error(
                            messageArabic = "لا تتوفر قناة سابقة صالحة للتراجع عن هذا التغيير.",
                            webUrl = "",
                            frequencyCopyText = ""
                        )
                    )
                }
                return@launch
            }

            val safeIp = try {
                PrivateIpGuard.requirePrivateIpv4(record.deviceIp)
            } catch (sec: SecurityException) {
                _uiState.update {
                    it.copy(
                        channelApplyState = ChannelApplyUiState.Error(
                            messageArabic = sec.message
                                ?: "تم رفض التراجع أمنياً: عنوان الجهاز ليس ضمن الشبكة المحلية الخاصة (RFC1918).",
                            webUrl = "",
                            frequencyCopyText = "$prevFreq"
                        )
                    )
                }
                return@launch
            }

            val device = networkRepository.devices.value.firstOrNull { it.id == record.deviceId }
                ?: networkRepository.devices.value.firstOrNull { it.ipAddress.trim() == safeIp }

            if (device == null) {
                _uiState.update {
                    it.copy(
                        channelApplyState = ChannelApplyUiState.Error(
                            messageArabic = "تعذر العثور على الجهاز '${record.deviceName}' في قائمة الأجهزة الحالية لتنفيذ التراجع.",
                            webUrl = "",
                            frequencyCopyText = "$prevFreq"
                        )
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    channelApplyState = ChannelApplyUiState.Applying(
                        deviceName = device.name,
                        channel = prevChannel,
                        frequencyMhz = prevFreq
                    )
                )
            }

            val result = ChannelApplierService.applyChannel(
                device = device,
                channel = prevChannel,
                frequencyMhz = prevFreq,
                mainRouterProfile = resolveActiveMainRouter(),
                preferredInterfaceOverride = com.example.domain.wifi.WirelessInterfaceSanitizer.pick(record.interfaceName),
                band = record.band,
                widthMhz = record.previousChannelWidthMhz,
                extensionLayout = record.previousExtensionLayout
            )

            when (result) {
                is ChannelApplyResult.Success -> {
                    networkRepository.updateDeviceFrequency(device.id, result.updatedFrequencyLabel)
                    val rollbackRec = historyStore.recordChange(
                        ChannelChangeRecord(
                            deviceId = device.id,
                            deviceName = device.name.ifBlank { safeIp },
                            deviceIp = safeIp,
                            vendor = device.vendor,
                            interfaceName = record.interfaceName,
                            band = record.band,
                            previousChannel = record.newChannel,
                            previousFrequencyMhz = record.newFrequencyMhz,
                            previousChannelWidthMhz = record.channelWidthMhz,
                            previousExtensionLayout = record.newExtensionLayout,
                            newChannel = prevChannel,
                            newFrequencyMhz = prevFreq,
                            channelWidthMhz = record.previousChannelWidthMhz ?: record.channelWidthMhz,
                            newExtensionLayout = record.previousExtensionLayout,
                            isRollback = true,
                            transportSummary = "تراجع آمن • ${device.vendor.labelArabic}",
                            statusMessage = "تمت استعادة القناة السابقة CH $prevChannel ($prevFreq MHz)"
                        )
                    )
                    historyStore.markRolledBack(record.id, rollbackRec.id)
                    refreshSectors()
                    _uiState.update {
                        it.copy(
                            channelApplyState = ChannelApplyUiState.Success(
                                "تم التراجع بنجاح وإعادة (${device.name}) إلى القناة السابقة CH $prevChannel ($prevFreq MHz)."
                            )
                        )
                    }
                }
                is ChannelApplyResult.RequiresWebFallback -> {
                    _uiState.update {
                        it.copy(
                            channelApplyState = ChannelApplyUiState.WebFallback(
                                reasonArabic = result.reasonArabic,
                                webUrl = result.webUrl,
                                frequencyCopyText = result.frequencyCopyText
                            )
                        )
                    }
                }
                is ChannelApplyResult.Error -> {
                    _uiState.update {
                        it.copy(
                            channelApplyState = ChannelApplyUiState.Error(
                                messageArabic = result.messageArabic,
                                webUrl = result.webUrl,
                                frequencyCopyText = result.frequencyCopyText
                            )
                        )
                    }
                }
            }
        }
    }

    fun dismissChannelApplyState() {
        _uiState.update { it.copy(channelApplyState = ChannelApplyUiState.Idle) }
    }

    fun analyzeSpectrumWithAi() {
        val snapshot = _uiState.value
        // M11: Prevent misleading Gemini advice when spectrum data is incomplete, passive-only, or errored
        if (snapshot.evaluationReadiness != EvaluationReadiness.READY_FULL_SCAN) {
            _uiState.update {
                it.copy(
                    aiRfAdvisorState = AiRfAdvisorUiState.Error(
                        "لا يمكن تشغيل مستشار الذكاء الاصطناعي حالياً لأن حالة القياس هي (${snapshot.evaluationReadiness.labelAr}). " +
                            "شغّل مسحاً كاملاً للترددات أولاً للحصول على توصية دقيقة."
                    )
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(aiRfAdvisorState = AiRfAdvisorUiState.Loading) }

            val sensitiveTokens = listOfNotNull(
                snapshot.selectedRemoteTarget?.resolveCredentialPassword()?.takeIf { it.isNotBlank() },
                snapshot.selectedRemoteTarget?.username?.takeIf { it.isNotBlank() },
                snapshot.selectedRemoteTarget?.ipAddress?.takeIf { it.isNotBlank() }
            )
            val prompt = buildSanitizedAiRfPrompt(snapshot, sensitiveTokens)

            try {
                val response = withTimeout(60_000L) {
                    FirebaseAiModelPolicy.executeWithFallback(
                        tag = "WifiSpectrumViewModel",
                        primaryModel = FirebaseAiModelPolicy.PRIMARY_MODEL,
                        fallbackModel = FirebaseAiModelPolicy.FALLBACK_MODEL
                    ) { modelName ->
                        val activeModel = if (modelName == FirebaseAiModelPolicy.PRIMARY_MODEL) {
                            rfAdvisorPrimaryModel
                        } else {
                            rfAdvisorFallbackModel
                        }
                        activeModel.generateContent(prompt)
                    }
                }
                val advice = response.text?.trim().orEmpty()
                if (advice.isBlank()) {
                    _uiState.update {
                        it.copy(
                            aiRfAdvisorState = AiRfAdvisorUiState.Error(
                                "لم يُرجع مستشار الذكاء الاصطناعي نصاً تحليلياً. حاول مرة أخرى."
                            )
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(aiRfAdvisorState = AiRfAdvisorUiState.Success(advice))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        aiRfAdvisorState = AiRfAdvisorUiState.Error(
                            "تعذر الاتصال بمستشار الذكاء الاصطناعي: ${RemoteSecretSanitizer.sanitizeErrorMessage(e, sensitiveTokens)}"
                        )
                    )
                }
            }
        }
    }

    fun dismissAiRfAdvisor() {
        _uiState.update { it.copy(aiRfAdvisorState = AiRfAdvisorUiState.Idle) }
    }

    fun selectViewTab(tab: WifiSpectrumViewTab) {
        _uiState.update { it.copy(selectedViewTab = tab) }
    }

    fun refreshSubscriptionQuotaState() {
        val remaining = licenseManager.remainingFreeSpectrumScans()
        val isPro = licenseManager.isPro()
        _uiState.update {
            it.copy(
                remainingFreeScans = remaining,
                isFreeQuotaExhausted = !isPro && remaining <= 0
            )
        }
        if (isPro && autoRefreshJob == null && _uiState.value.scanSource == SpectrumScanSource.LOCAL_PHONE) {
            startAutoRefreshLoop()
        }
    }

    override fun onCleared() {
        super.onCleared()
        autoRefreshJob?.cancel()
        remoteScanJob?.cancel()
        scanObserverJob?.cancel()
    }

    private fun startAutoRefreshLoop() {
        autoRefreshJob?.cancel()
        if (!licenseManager.isPro()) return
        if (_uiState.value.scanSource != SpectrumScanSource.LOCAL_PHONE) return
        val interval = _uiState.value.refreshInterval
        if (interval == ScanRefreshInterval.MANUAL) return

        autoRefreshJob = viewModelScope.launch {
            while (isActive) {
                delay(interval.seconds * 1000L)
                if (_uiState.value.scanSource == SpectrumScanSource.LOCAL_PHONE) {
                    performScan(consumeFreeQuota = false)
                }
            }
        }
    }

    private fun filterAndSortAps(
        all: List<WifiAccessPoint>,
        band: WifiBand,
        query: String,
        filter: NeighborApFilter = NeighborApFilter.ALL,
        sort: NeighborApSort = NeighborApSort.SIGNAL_DESC,
        referenceChannel: Int? = null,
        referenceWidthMhz: Int = 20
    ): List<WifiAccessPoint> {
        val base = all
            .filter { it.band == band }
            .filter { ap ->
                if (query.isBlank()) true
                else ap.ssid.contains(query, ignoreCase = true) ||
                    ap.bssid.contains(query, ignoreCase = true) ||
                    ap.channel.toString() == query.trim()
            }
            .filter { ap ->
                when (filter) {
                    NeighborApFilter.ALL -> true
                    NeighborApFilter.WIDE_CHANNEL -> ap.channelWidthMhz >= 40
                    NeighborApFilter.INTERFERING_WITH_CURRENT -> {
                        if (referenceChannel == null || referenceChannel <= 0) true
                        else classifyApInterference(ap, referenceChannel, referenceWidthMhz) != ApInterferenceRelation.CLEAR
                    }
                }
            }

        return when (sort) {
            NeighborApSort.SIGNAL_DESC -> base.sortedByDescending { it.rssiDbm }
            NeighborApSort.CHANNEL_ASC -> base.sortedWith(
                compareBy<WifiAccessPoint> { it.channel }.thenByDescending { it.rssiDbm }
            )
            NeighborApSort.INTERFERENCE_DESC -> base.sortedWith(
                compareByDescending<WifiAccessPoint> { ap ->
                    val relBoost = when (classifyApInterference(ap, referenceChannel, referenceWidthMhz)) {
                        ApInterferenceRelation.CO_CHANNEL -> 200
                        ApInterferenceRelation.ADJACENT -> 100
                        ApInterferenceRelation.CLEAR -> 0
                    }
                    relBoost + ap.rssiDbm
                }.thenByDescending { it.rssiDbm }
            )
        }
    }

    companion object {
        enum class ApInterferenceRelation(val labelAr: String) {
            CO_CHANNEL("تطابق قناة"),
            ADJACENT("تداخل مجاور"),
            CLEAR("")
        }

        fun classifyApInterference(
            ap: WifiAccessPoint,
            referenceChannel: Int?,
            referenceWidthMhz: Int = 20
        ): ApInterferenceRelation {
            if (referenceChannel == null || referenceChannel <= 0) return ApInterferenceRelation.CLEAR
            if (ap.channel == referenceChannel) return ApInterferenceRelation.CO_CHANNEL

            val refBand = WifiFrequencyHelper.getBandForChannel(referenceChannel)
            val refPrimaryFreq = RfMath.channelToFrequency(referenceChannel, refBand) ?: return ApInterferenceRelation.CLEAR
            val refCenterFreq = RfMath.resolveCenterFreq0Mhz(refPrimaryFreq, referenceWidthMhz).toDouble()
            val apCenters = buildList {
                add(ap.centerFreq0Mhz.toDouble())
                ap.centerFreq1Mhz?.let { add(it.toDouble()) }
            }
            val apSliceW = if (ap.centerFreq1Mhz != null) ap.channelWidthMhz / 2 else ap.channelWidthMhz

            // H4 fix: Any passband overlap (including wide 40/80/160 MHz sub-channels) is true CO_CHANNEL / OBSS
            if (apCenters.any { RfMath.hasPassbandOverlap(it, apSliceW, refCenterFreq, referenceWidthMhz) }) {
                return ApInterferenceRelation.CO_CHANNEL
            }
            // Adjacent channel if OFDM mask coupling is significant
            val hasAci = apCenters.any { apC ->
                abs(apC - refCenterFreq) <= (apSliceW + referenceWidthMhz) * 1.25 &&
                    RfMath.computeSpectralMaskCouplingFactor(apC, apSliceW, refCenterFreq, referenceWidthMhz) >= 0.002
            }
            return if (hasAci) ApInterferenceRelation.ADJACENT else ApInterferenceRelation.CLEAR
        }

        /**
         * Builds a strictly sanitized, physically accurate RF analysis prompt for Firebase AI Logic (M11).
         * Guarantees zero device IPs, passwords, usernames, cookies, fake APs, or 10/10 empty evaluations.
         */
        internal fun buildSanitizedAiRfPrompt(
            snapshot: WifiSpectrumUiState,
            sensitiveTokens: Collection<String> = emptyList()
        ): String {
            val rec = snapshot.recommendation
            val rawPrompt = buildString {
                appendLine("أنت مهندس شبكات لاسلكية (RF Engineer) متخصص في أبراج MikroTik وUbiquiti وOpenWrt.")
                appendLine("حلّل قياسات RF الفيزيائية التالية وقدّم توصية هندسية عربية مختصرة وعملية (بحد أقصى 5 نقاط):")
                appendLine("1. أفضل قناة مقترحة مع تفسير قيم I+N (dBm) وCINR (dB) ونسبة إشغال الهواء (%).")
                appendLine("2. عرض النطاق الأنسب (5/10/20/40/80 MHz) بناءً على مستوى التداخل الحقيقي.")
                appendLine("3. تنبيهات التداخل (CCI/OBSS مقابل ACI) وتحذيرات DFS/CAC التنظيمية.")
                appendLine()
                appendLine("مصدر المسح: ${snapshot.scanSource.labelAr}")
                appendLine("حالة جاهزية التقييم: ${snapshot.evaluationReadiness.labelAr}")
                appendLine("المجال التنظيمي: ${snapshot.regulatoryResolution.shortBadgeAr}")
                appendLine("النطاق المفحوص: ${snapshot.selectedBand.title} | العرض المستهدف: ${snapshot.selectedChannelWidthMhz} MHz")

                val nf = snapshot.remoteNoiseFloor
                if (snapshot.scanSource == SpectrumScanSource.REMOTE_DEVICE && nf != null) {
                    appendLine("النظام: ${nf.vendor.labelArabic} (${nf.routerOsStack?.labelAr ?: "N/A"} ${nf.routerOsVersion.orEmpty()})".trim())
                    appendLine("وضع المسح: ${nf.scanIntensity.labelAr}")
                    nf.noiseFloorDbm?.let { appendLine("أرضية الضوضاء (Noise Floor): $it dBm (${nf.quality.labelAr})") }
                    nf.currentChannel?.let { ch ->
                        val freqPart = nf.currentFrequencyMhz?.let { " ($it MHz)" }.orEmpty()
                        val wPart = nf.channelWidthMhz?.let { " / ${it}MHz" }.orEmpty()
                        appendLine("القناة الحالية للجهاز: CH $ch$freqPart$wPart")
                    }
                    nf.txCcqPercent?.let { appendLine("جودة الإرسال CCQ: $it%") }
                    nf.channelUtilizationPercent?.let { appendLine("نسبة إشغال الهواء الحالية (منفصلة عن dBm): $it%") }
                } else if (snapshot.currentConnection.isConnected) {
                    appendLine(
                        "الشبكة المتصلة حالياً: قناة ${snapshot.currentConnection.channel} " +
                            "(${snapshot.currentConnection.frequencyMhz} MHz) بإشارة ${snapshot.currentConnection.rssiDbm} dBm"
                    )
                }

                if (snapshot.occupancySamples.isNotEmpty()) {
                    appendLine("عينات إشغال الترددات (${snapshot.occupancySamples.size} تردد):")
                    snapshot.occupancySamples.take(18).forEach { s ->
                        val nfPart = s.noiseFloorDbm?.let { " | NF=$it dBm" }.orEmpty()
                        appendLine(" - ${s.freqMhz} MHz: إشغال ${s.usagePercent.toInt()}%$nfPart")
                    }
                }

                if (rec != null && rec.readiness == EvaluationReadiness.READY_FULL_SCAN) {
                    val top3 = rec.topRecommendedChannels.joinToString(", ") {
                        "CH ${it.channel} (${it.frequencyMhz}MHz - ${it.starRating}/10 - I+N=${it.noisePlusInterferenceDbm?.toInt() ?: 0}dBm)"
                    }
                    appendLine("أفضل 3 قنوات محسوبة: $top3")
                    rec.dfsNoticeArabic?.let { appendLine("ملاحظة تنظيمية/DFS: $it") }
                    rec.allChannelScores.take(14).forEach { s ->
                        val utilPart = s.measuredUtilizationPercent?.let { " | إشغال $it%" }.orEmpty()
                        val inPart = s.noisePlusInterferenceDbm?.let { " | I+N=${it.toInt()}dBm" }.orEmpty()
                        val cinrPart = s.estimatedCinrDb?.let { " | CINR=${it.toInt()}dB" }.orEmpty()
                        appendLine(" - CH ${s.channel}: CCI=${s.coChannelCount}، ACI=${s.adjacentChannelCount}، ${s.starRating}/10$inPart$cinrPart$utilPart")
                    }
                }
                val realAps = snapshot.filteredAccessPoints.filter { it.hasMeasuredRssi && !WifiFrequencyHelper.isMikrotikOccupancyMarker(it) }
                if (realAps.isNotEmpty()) {
                    appendLine("أقوى نقاط الوصول الحقيقية المقاسة (${realAps.size}):")
                    realAps.take(12).forEachIndexed { idx, ap ->
                        appendLine(" - AP#${idx + 1} | CH ${ap.channel} (${ap.centerFreq0Mhz}MHz) | ${ap.channelWidthMhz}MHz | ${ap.rssiDbm} dBm")
                    }
                }
            }
            return RemoteSecretSanitizer.redactSecrets(
                rawText = rawPrompt,
                sensitiveTokens = sensitiveTokens,
                redactIpAddresses = true
            )
        }
    }
}

