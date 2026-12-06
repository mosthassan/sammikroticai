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
import com.example.data.wifi.ChannelRecommendation
import com.example.data.wifi.ChannelRecommendationEngine
import com.example.data.wifi.CurrentWifiConnection
import com.example.data.wifi.ScanRefreshInterval
import com.example.data.wifi.ScanState
import com.example.data.wifi.SignalHistoryPoint
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiScannerManager
import com.example.data.wifi.remote.RemoteNoiseFloorSnapshot
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteSecretSanitizer
import com.example.data.wifi.remote.RemoteSpectrumProvider
import com.example.data.wifi.remote.RemoteSpectrumResult
import com.example.data.wifi.remote.RemoteSpectrumSessionCache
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
    val lastScanTime: Long = 0L,
    val minRssiDbm: Int = -100,
    val maxRssiDbm: Int = -30,
    val avgRssiDbm: Int = -60,
    val currentConnection: CurrentWifiConnection = CurrentWifiConnection(),
    val selectedViewTab: WifiSpectrumViewTab = WifiSpectrumViewTab.CHANNEL_RATING,
    val isScanThrottlingEnabled: Boolean = true,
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
    val remoteErrorMessage: String? = null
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

    val networkDevices: StateFlow<List<NetworkDevice>> = networkRepository.devices
    val configuredSubnets: StateFlow<List<SubnetRange>> = networkRepository.subnets
    val deepDiscoverySnapshot: StateFlow<DeepDiscoverySnapshot?> = networkRepository.deepDiscoverySnapshot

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

    private val _uiState = MutableStateFlow(
        WifiSpectrumUiState(
            hasPermissions = scannerManager.hasRequiredPermissions(),
            isWifiEnabled = scannerManager.isWifiEnabled(),
            refreshInterval = if (licenseManager.isPro()) ScanRefreshInterval.SECONDS_5 else ScanRefreshInterval.MANUAL,
            remainingFreeScans = licenseManager.remainingFreeSpectrumScans(),
            isFreeQuotaExhausted = !licenseManager.canPerformWifiSpectrumScan(),
            availableSectors = DeviceSortingAndSearch.sortNetworkDevices(
                networkRepository.devices.value.filter { it.deviceType == DeviceType.ACCESS_POINT }
            ),
            canUseRemoteSpectrum = RoleAccessPolicy.canAccessRemoteSpectrum(initialRole),
            remoteTargets = initialRemoteTargets,
            filteredRemoteTargets = initialRemoteTargets,
            selectedRemoteTarget = initialRemoteTargets.firstOrNull()
        )
    )
    val uiState: StateFlow<WifiSpectrumUiState> = _uiState.asStateFlow()

    private var autoRefreshJob: Job? = null
    private var remoteScanJob: Job? = null

    init {
        viewModelScope.launch {
            combine(
                networkRepository.devices,
                routerProfilesRepository.activeProfile,
                routerProfilesRepository.profiles
            ) { _, _, _ -> }
                .drop(1)
                .collect {
                    refreshSectors()
                }
        }
        checkPermissionsAndScan()
        if (licenseManager.isPro()) {
            startAutoRefreshLoop()
        }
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
        val list = mutableListOf<RemoteScanTarget>()
        val seenIps = HashSet<String>()

        val activeRouter = resolveActiveMainRouter()
        if (activeRouter != null && activeRouter.host.isNotBlank()) {
            val routerTarget = RemoteScanTarget.fromMainRouterProfile(activeRouter)
            list.add(routerTarget)
            seenIps.add(routerTarget.ipAddress.trim())
        }

        val wirelessDevices = networkRepository.devices.value
            .filter { it.deviceType in RemoteScanTarget.WIRELESS_ELIGIBLE_TYPES && it.ipAddress.isNotBlank() }
        for (device in wirelessDevices) {
            val target = RemoteScanTarget.fromNetworkDevice(device)
            if (seenIps.add(target.ipAddress.trim())) {
                list.add(target)
            }
        }
        return DeviceSortingAndSearch.sortRemoteTargets(list, DeviceSortOption.IP_ASC)
    }

    fun refreshSectors() {
        val sectors = DeviceSortingAndSearch.sortNetworkDevices(
            networkRepository.devices.value.filter { it.deviceType == DeviceType.ACCESS_POINT }
        )
        val targets = buildRemoteTargets()
        val canUseRemote = RoleAccessPolicy.canAccessRemoteSpectrum(resolveActiveRole())
        _uiState.update { current ->
            val retainedTarget = targets.firstOrNull { it.id == current.selectedRemoteTarget?.id }
                ?: targets.firstOrNull()
            val filteredTargets = DeviceSortingAndSearch.filterAndSortRemoteTargets(
                targets = targets,
                query = current.remoteTargetSearchQuery,
                vendorFilter = current.remoteTargetVendorFilter,
                sortOption = current.remoteTargetSortOption
            )
            current.copy(
                availableSectors = sectors,
                canUseRemoteSpectrum = canUseRemote,
                remoteTargets = targets,
                filteredRemoteTargets = filteredTargets,
                selectedRemoteTarget = retainedTarget,
                scanSource = if (!canUseRemote) SpectrumScanSource.LOCAL_PHONE else current.scanSource
            )
        }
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

            val cached = chosen?.let { RemoteSpectrumSessionCache.get(it.id, _uiState.value.selectedBand) }
            if (cached != null) {
                applyRemoteResultToState(
                    result = cached,
                    targets = refreshedTargets,
                    selectedTarget = chosen,
                    source = SpectrumScanSource.REMOTE_DEVICE
                )
            } else {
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
                        remoteErrorMessage = null
                    )
                }
            }
        } else {
            cancelRemoteScan()
            _uiState.update {
                it.copy(
                    scanSource = SpectrumScanSource.LOCAL_PHONE,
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
        val cached = RemoteSpectrumSessionCache.get(target.id, _uiState.value.selectedBand)
        if (cached != null) {
            applyRemoteResultToState(
                result = cached,
                targets = _uiState.value.remoteTargets,
                selectedTarget = target,
                source = SpectrumScanSource.REMOTE_DEVICE
            )
        } else {
            _uiState.update {
                it.copy(
                    selectedRemoteTarget = target,
                    remoteErrorMessage = null
                )
            }
        }
    }

    fun performRemoteScan() {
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
        remoteScanJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRemoteScanning = true,
                    isScanning = true,
                    remoteErrorMessage = null
                )
            }

            try {
                val result = RemoteSpectrumProvider.scanRemoteDevice(
                    target = target,
                    band = requestedBand,
                    activeRole = activeRole,
                    mainRouterProfile = resolveActiveMainRouter()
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
        val query = _uiState.value.searchQuery
        val filtered = filterAndSortAps(rawAps, effectiveBand, query)
        val recommendation = ChannelRecommendationEngine.evaluateBand(
            accessPoints = rawAps,
            band = effectiveBand,
            excludedBssid = null
        )
        val selectedMeter = filtered.firstOrNull()
        val now = result.noiseFloor.scannedAtEpochMs
        val initialHistory = selectedMeter?.let { listOf(SignalHistoryPoint(now, it.rssiDbm)) } ?: emptyList()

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
                scanState = if (rawAps.isNotEmpty()) ScanState.Ready(rawAps) else ScanState.Ready(emptyList()),
                selectedBand = effectiveBand,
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
                remoteErrorMessage = null
            )
        }
    }

    fun checkPermissionsAndScan() {
        val hasPerms = scannerManager.hasRequiredPermissions()
        val wifiEnabled = scannerManager.isWifiEnabled()
        _uiState.update {
            it.copy(
                hasPermissions = hasPerms,
                isWifiEnabled = wifiEnabled
            )
        }
        if (_uiState.value.scanSource == SpectrumScanSource.LOCAL_PHONE) {
            performScan()
        }
    }

    fun onPermissionsGranted() {
        _uiState.update { it.copy(hasPermissions = true) }
        if (_uiState.value.scanSource == SpectrumScanSource.LOCAL_PHONE) {
            performScan()
        }
    }

    fun setSelectedBand(band: WifiBand) {
        val current = _uiState.value
        if (current.scanSource == SpectrumScanSource.REMOTE_DEVICE) {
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
            val excludedBssid = if (currentState.scanSource == SpectrumScanSource.LOCAL_PHONE) {
                currentState.currentConnection.bssid
            } else {
                null
            }
            val recommendation = ChannelRecommendationEngine.evaluateBand(
                accessPoints = currentState.allAccessPoints,
                band = band,
                excludedBssid = excludedBssid
            )
            val filtered = filterAndSortAps(currentState.allAccessPoints, band, currentState.searchQuery)
            val selectedMeterAp = if (currentState.selectedApForMeter?.band != band) {
                filtered.firstOrNull()
            } else {
                currentState.selectedApForMeter
            }

            currentState.copy(
                selectedBand = band,
                recommendation = recommendation,
                filteredAccessPoints = filtered,
                selectedApForMeter = selectedMeterAp
            )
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
            val filtered = filterAndSortAps(currentState.allAccessPoints, currentState.selectedBand, query)
            currentState.copy(
                searchQuery = query,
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
            performRemoteScan()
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

            _uiState.update { it.copy(isScanning = true) }
            scannerManager.triggerHardwareScan()

            // Small delay for hardware scanner settling
            delay(300)

            val state = scannerManager.scan()
            com.example.data.analytics.AnalyticsTracker.logWifiSpectrumScanned(getApplication())
            val hasPerms = scannerManager.hasRequiredPermissions()
            val wifiEnabled = scannerManager.isWifiEnabled()
            val currentBand = _uiState.value.selectedBand
            val currentConn = scannerManager.getCurrentConnectionInfo()

            if (!isPro && consumeFreeQuota && hasPerms && wifiEnabled) {
                licenseManager.consumeFreeSpectrumScan()
            }

            // Use Sticky Cache fallback so stars do not vanish when Android throttles Wi-Fi scans
            val rawAps = when (state) {
                is ScanState.Ready -> state.accessPoints
                else -> _uiState.value.allAccessPoints
            }

            val recommendation = if (rawAps.isNotEmpty() || hasPerms && wifiEnabled) {
                ChannelRecommendationEngine.evaluateBand(
                    accessPoints = rawAps,
                    band = currentBand,
                    excludedBssid = currentConn.bssid
                )
            } else {
                _uiState.value.recommendation
            }
            val filtered = filterAndSortAps(rawAps, currentBand, _uiState.value.searchQuery)

            val currentSelected = _uiState.value.selectedApForMeter
            val updatedSelected = if (currentSelected != null) {
                rawAps.find { it.bssid == currentSelected.bssid } ?: currentSelected
            } else {
                filtered.firstOrNull()
            }

            val now = System.currentTimeMillis()
            val newHistory = _uiState.value.signalHistory.toMutableList()
            if (updatedSelected != null) {
                newHistory.add(SignalHistoryPoint(now, updatedSelected.rssiDbm))
                while (newHistory.size > 25) {
                    newHistory.removeAt(0)
                }
            }

            val minRssi = newHistory.minOfOrNull { it.rssiDbm } ?: -95
            val maxRssi = newHistory.maxOfOrNull { it.rssiDbm } ?: -30
            val avgRssi = if (newHistory.isNotEmpty()) newHistory.map { it.rssiDbm }.average().toInt() else -60

            val remainingAfter = licenseManager.remainingFreeSpectrumScans()
            val quotaExhausted = !licenseManager.isPro() && remainingAfter <= 0
            val sectors = networkRepository.devices.value.filter { it.deviceType == DeviceType.ACCESS_POINT }

            _uiState.update {
                it.copy(
                    scanState = if (rawAps.isNotEmpty() && state is ScanState.Empty) ScanState.Ready(rawAps) else state,
                    isScanning = false,
                    hasPermissions = hasPerms,
                    isWifiEnabled = wifiEnabled,
                    allAccessPoints = rawAps,
                    filteredAccessPoints = filtered,
                    recommendation = recommendation,
                    selectedApForMeter = updatedSelected,
                    signalHistory = newHistory,
                    lastScanTime = now,
                    minRssiDbm = minRssi,
                    maxRssiDbm = maxRssi,
                    avgRssiDbm = avgRssi,
                    currentConnection = currentConn,
                    remainingFreeScans = remainingAfter,
                    isFreeQuotaExhausted = quotaExhausted,
                    availableSectors = sectors
                )
            }
        }
    }

    fun applyChannelToSector(device: NetworkDevice, channel: Int, frequencyMhz: Int) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    channelApplyState = ChannelApplyUiState.Applying(
                        deviceName = device.name,
                        channel = channel,
                        frequencyMhz = frequencyMhz
                    )
                )
            }

            val mainProfile = resolveActiveMainRouter()

            val result = ChannelApplierService.applyChannel(
                device = device,
                channel = channel,
                frequencyMhz = frequencyMhz,
                mainRouterProfile = mainProfile
            )

            when (result) {
                is ChannelApplyResult.Success -> {
                    networkRepository.updateDeviceFrequency(device.id, result.updatedFrequencyLabel)
                    refreshSectors()
                    _uiState.update {
                        it.copy(channelApplyState = ChannelApplyUiState.Success(result.messageArabic))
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
        viewModelScope.launch {
            val snapshot = _uiState.value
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
        query: String
    ): List<WifiAccessPoint> {
        return all
            .filter { it.band == band }
            .filter {
                if (query.isBlank()) true
                else it.ssid.contains(query, ignoreCase = true) ||
                    it.bssid.contains(query, ignoreCase = true) ||
                    it.channel.toString() == query.trim()
            }
            .sortedByDescending { it.rssiDbm }
    }

    companion object {
        /**
         * Builds a strictly sanitized RF analysis prompt for Firebase AI Logic.
         * Guarantees zero device IPs, passwords, usernames, cookies, or session tokens are ever included.
         */
        internal fun buildSanitizedAiRfPrompt(
            snapshot: WifiSpectrumUiState,
            sensitiveTokens: Collection<String> = emptyList()
        ): String {
            val rec = snapshot.recommendation
            val rawPrompt = buildString {
                appendLine("أنت مهندس شبكات لاسلكية (RF Engineer) متخصص في أبراج MikroTik وUbiquiti وOpenWrt.")
                appendLine("حلّل ملخص مسح طيف الواي فاي التالي وقدّم توصية هندسية عربية مختصرة وعملية (بحد أقصى 5 نقاط):")
                appendLine("1. أفضل قناة مقترحة ولماذا.")
                appendLine("2. عرض النطاق الأنسب (20MHz أم 40MHz) بناءً على مستوى الازدحام.")
                appendLine("3. تنبيهات التداخل القريب (Co-Channel / Adjacent) وخطوة عملية فورية للتحسين.")
                appendLine()
                appendLine("مصدر المسح: ${snapshot.scanSource.labelAr}")
                appendLine("النطاق المفحوص: ${snapshot.selectedBand.title}")

                val nf = snapshot.remoteNoiseFloor
                if (snapshot.scanSource == SpectrumScanSource.REMOTE_DEVICE && nf != null) {
                    appendLine("نوع نظام الجهاز: ${nf.vendor.labelArabic}")
                    nf.noiseFloorDbm?.let { appendLine("مستوى التشويش الحقيقي (Noise Floor): $it dBm (${nf.quality.labelAr})") }
                    nf.currentChannel?.let { ch ->
                        val freqPart = nf.currentFrequencyMhz?.let { " ($it MHz)" }.orEmpty()
                        appendLine("القناة الحالية للجهاز: CH $ch$freqPart")
                    }
                    nf.channelWidthMhz?.let { appendLine("عرض النطاق الحالي: $it MHz") }
                    nf.txCcqPercent?.let { appendLine("جودة الإرسال CCQ: $it%") }
                    nf.channelUtilizationPercent?.let { appendLine("نسبة إشغال التردد: $it%") }
                } else if (snapshot.currentConnection.isConnected) {
                    appendLine(
                        "الشبكة المتصلة حالياً (مستثناة من التداخل): قناة ${snapshot.currentConnection.channel} " +
                            "(${snapshot.currentConnection.frequencyMhz} MHz) بإشارة ${snapshot.currentConnection.rssiDbm} dBm"
                    )
                }

                if (rec != null) {
                    val top3 = rec.topRecommendedChannels.joinToString(", ") {
                        "CH ${it.channel} (${it.frequencyMhz}MHz - ${it.starRating}/10 نجوم)"
                    }
                    appendLine("أفضل 3 قنوات محسوبة: $top3")
                    appendLine("تقييم القنوات:")
                    rec.allChannelScores.take(14).forEach { s ->
                        appendLine(" - CH ${s.channel}: ${s.coChannelCount} شبكات، تداخل مجاور ${s.adjacentChannelCount}، التقييم ${s.starRating}/10، الازدحام ${s.congestionPercent}%")
                    }
                }
                appendLine("أقوى الإشارات المجاورة (${snapshot.filteredAccessPoints.size} إجمالاً):")
                snapshot.filteredAccessPoints.take(12).forEachIndexed { idx, ap ->
                    appendLine(" - AP#${idx + 1} | CH ${ap.channel} | ${ap.channelWidthMhz}MHz | ${ap.rssiDbm} dBm")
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

