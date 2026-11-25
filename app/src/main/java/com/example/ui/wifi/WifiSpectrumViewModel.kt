package com.example.ui.wifi

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.network.ChannelApplierService
import com.example.data.network.ChannelApplyResult
import com.example.data.network.DeviceType
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterProfilesRepository
import com.example.data.wifi.ChannelRecommendation
import com.example.data.wifi.ChannelRecommendationEngine
import com.example.data.wifi.CurrentWifiConnection
import com.example.data.wifi.ScanRefreshInterval
import com.example.data.wifi.ScanState
import com.example.data.wifi.SignalHistoryPoint
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiScannerManager
import com.example.domain.ai.FirebaseAiModelPolicy
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val aiRfAdvisorState: AiRfAdvisorUiState = AiRfAdvisorUiState.Idle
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
    private val networkRepository = NetworkRepository(application)
    private val routerProfilesRepository = RouterProfilesRepository(application)

    private val rfAdvisorPrimaryModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI())
            .generativeModel(FirebaseAiModelPolicy.PRIMARY_MODEL)
    }

    private val rfAdvisorFallbackModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI())
            .generativeModel(FirebaseAiModelPolicy.FALLBACK_MODEL)
    }

    private val _uiState = MutableStateFlow(
        WifiSpectrumUiState(
            hasPermissions = scannerManager.hasRequiredPermissions(),
            isWifiEnabled = scannerManager.isWifiEnabled(),
            refreshInterval = if (licenseManager.isPro()) ScanRefreshInterval.SECONDS_5 else ScanRefreshInterval.MANUAL,
            remainingFreeScans = licenseManager.remainingFreeSpectrumScans(),
            isFreeQuotaExhausted = !licenseManager.canPerformWifiSpectrumScan(),
            availableSectors = networkRepository.devices.value.filter { it.deviceType == DeviceType.ACCESS_POINT }
        )
    )
    val uiState: StateFlow<WifiSpectrumUiState> = _uiState.asStateFlow()

    private var autoRefreshJob: Job? = null

    init {
        checkPermissionsAndScan()
        if (licenseManager.isPro()) {
            startAutoRefreshLoop()
        }
    }

    fun refreshSectors() {
        val sectors = networkRepository.devices.value.filter { it.deviceType == DeviceType.ACCESS_POINT }
        _uiState.update { it.copy(availableSectors = sectors) }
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
        performScan()
    }

    fun onPermissionsGranted() {
        _uiState.update { it.copy(hasPermissions = true) }
        performScan()
    }

    fun setSelectedBand(band: WifiBand) {
        _uiState.update { currentState ->
            val recommendation = ChannelRecommendationEngine.evaluateBand(
                accessPoints = currentState.allAccessPoints,
                band = band,
                excludedBssid = currentState.currentConnection.bssid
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
        startAutoRefreshLoop()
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

            val mainProfile = routerProfilesRepository.activeProfile.value
                ?: routerProfilesRepository.profiles.value.firstOrNull { it.isActive }
                ?: routerProfilesRepository.profiles.value.firstOrNull { it.isDefault }
                ?: routerProfilesRepository.profiles.value.firstOrNull()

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
            val rec = snapshot.recommendation
            _uiState.update { it.copy(aiRfAdvisorState = AiRfAdvisorUiState.Loading) }

            val prompt = buildString {
                appendLine("أنت مهندس شبكات لاسلكية (RF Engineer) متخصص في أبراج MikroTik وUbiquiti وOpenWrt.")
                appendLine("حلّل ملخص مسح طيف الواي فاي التالي وقدّم توصية هندسية عربية مختصرة وعملية (بحد أقصى 5 نقاط):")
                appendLine("1. أفضل قناة مقترحة ولماذا.")
                appendLine("2. عرض النطاق الأنسب (20MHz أم 40MHz) بناءً على مستوى الازدحام.")
                appendLine("3. تنبيهات التداخل القريب (Co-Channel / Adjacent) وخطوة عملية فورية للتحسين.")
                appendLine()
                appendLine("النطاق المفحوص: ${snapshot.selectedBand.title}")
                if (snapshot.currentConnection.isConnected) {
                    appendLine(
                        "الشبكة المتصلة حالياً (مستثناة من التداخل): ${snapshot.currentConnection.ssid} " +
                            "على قناة ${snapshot.currentConnection.channel} (${snapshot.currentConnection.frequencyMhz} MHz) " +
                            "بإشارة ${snapshot.currentConnection.rssiDbm} dBm"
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
                appendLine("أقوى الشبكات المجاورة (${snapshot.filteredAccessPoints.size} إجمالاً):")
                snapshot.filteredAccessPoints.take(12).forEach { ap ->
                    appendLine(" - ${ap.displaySsid} | CH ${ap.channel} | ${ap.channelWidthMhz}MHz | ${ap.rssiDbm} dBm")
                }
            }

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
                            "تعذر الاتصال بمستشار الذكاء الاصطناعي: ${e.localizedMessage ?: "خطأ غير متوقع"}"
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
        if (isPro && autoRefreshJob == null) {
            startAutoRefreshLoop()
        }
    }

    private fun startAutoRefreshLoop() {
        autoRefreshJob?.cancel()
        if (!licenseManager.isPro()) return
        val interval = _uiState.value.refreshInterval
        if (interval == ScanRefreshInterval.MANUAL) return

        autoRefreshJob = viewModelScope.launch {
            while (isActive) {
                delay(interval.seconds * 1000L)
                performScan(consumeFreeQuota = false)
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
}
