package com.example.ui.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.network.MikrotikApiClient
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterProfilesRepository
import com.example.domain.network.RouterLogDomain
import com.example.domain.network.RouterLogEntry
import com.example.domain.network.RouterLogSeverity
import com.example.domain.network.RouterLogsParser
import com.example.domain.network.RouterLogsSnapshot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class RouterLogsUiState(
    val activeRouterLabel: String = "",
    val hasActiveRouter: Boolean = false,
    val isLoading: Boolean = false,
    val isLivePolling: Boolean = true,
    val autoPausedReason: String? = null,
    val loadedLimit: Int = RouterLogsParser.DEFAULT_LIVE_LOG_LIMIT,
    val snapshot: RouterLogsSnapshot? = null,
    val errorMessage: String? = null
) {
    val entries: List<RouterLogEntry> get() = snapshot?.entries.orEmpty()
    val totalOnRouter: Int get() = snapshot?.totalOnRouter ?: 0
    val cpuLoadPercent: Int get() = snapshot?.cpuLoadPercent ?: 0
    val uptime: String get() = snapshot?.uptime?.takeIf { it.isNotBlank() } ?: "--"
    val hasMoreOlderLogs: Boolean get() = snapshot?.hasMoreOlderLogs == true
}

class RouterLogsViewModel(application: Application) : AndroidViewModel(application) {

    private val routerProfilesRepository = RouterProfilesRepository.getInstance(application)

    private val _uiState = MutableStateFlow(RouterLogsUiState())
    val uiState: StateFlow<RouterLogsUiState> = _uiState.asStateFlow()

    private var pollingJob: Job? = null
    private var isScreenVisible = false

    companion object {
        private const val LIVE_POLL_INTERVAL_MS = 6_000L
        private const val CPU_SAFETY_PAUSE_THRESHOLD = 85
    }

    private fun resolveActiveProfile(): RouterConnectionProfile? {
        return routerProfilesRepository.resolveActiveProfile()
            ?: routerProfilesRepository.profiles.value.firstOrNull()
    }

    private fun buildClient(profile: RouterConnectionProfile): MikrotikApiClient {
        return com.example.data.network.remote.MikrotikClientFactory.createForProfile(
            profile = profile,
            context = getApplication()
        )
    }

    fun setScreenVisible(visible: Boolean) {
        isScreenVisible = visible
        if (visible) {
            refreshLogs(silent = false)
            restartPollingIfNeeded()
        } else {
            pollingJob?.cancel()
            pollingJob = null
        }
    }

    fun toggleLivePolling() {
        val next = !_uiState.value.isLivePolling
        _uiState.update { it.copy(isLivePolling = next, autoPausedReason = null) }
        if (next) {
            refreshLogs(silent = true)
            restartPollingIfNeeded()
        } else {
            pollingJob?.cancel()
            pollingJob = null
        }
    }

    fun loadOlderLogs() {
        _uiState.update {
            it.copy(
                loadedLimit = RouterLogsParser.EXTENDED_LOG_LIMIT,
                isLivePolling = false,
                autoPausedReason = "تم إيقاف التحديث الحي مؤقتاً أثناء استعراض السجلات الأقدم (1000) لتخفيف الحمل على الراوتر."
            )
        }
        pollingJob?.cancel()
        pollingJob = null
        refreshLogs(silent = false)
    }

    fun returnToLiveCompactLimit() {
        _uiState.update {
            it.copy(
                loadedLimit = RouterLogsParser.DEFAULT_LIVE_LOG_LIMIT,
                isLivePolling = true,
                autoPausedReason = null
            )
        }
        refreshLogs(silent = false)
        restartPollingIfNeeded()
    }

    private fun restartPollingIfNeeded() {
        pollingJob?.cancel()
        if (!isScreenVisible || !_uiState.value.isLivePolling) return
        pollingJob = viewModelScope.launch {
            val resolver = com.example.data.network.remote.SmartAutoRouteResolver.default(getApplication())
            while (isActive && isScreenVisible && _uiState.value.isLivePolling) {
                val isCloud = com.example.data.network.remote.CloudMonitoringThrottlePolicy
                    .isProfileLikelyUsingCloudRoute(resolveActiveProfile(), resolver)
                val pollDelayMs = com.example.data.network.remote.CloudMonitoringThrottlePolicy
                    .routerLogsIntervalMs(isCloud)
                delay(pollDelayMs)
                if (isScreenVisible && _uiState.value.isLivePolling) {
                    refreshLogs(silent = true)
                }
            }
        }
    }

    fun refreshLogs(silent: Boolean = false) {
        val profile = resolveActiveProfile()
        if (profile == null || !profile.isConnectable) {
            _uiState.update {
                it.copy(
                    hasActiveRouter = false,
                    activeRouterLabel = "",
                    isLoading = false,
                    isLivePolling = false,
                    errorMessage = "لا يوجد راوتر مربوط حالياً. يرجى تسجيل الدخول إلى الراوتر أولاً."
                )
            }
            return
        }

        val label = profile.name.takeIf { it.isNotBlank() && it != profile.host }
            ?.let { "$it (${profile.host})" }
            ?: profile.host
        val limit = _uiState.value.loadedLimit

        viewModelScope.launch {
            if (!silent) {
                _uiState.update {
                    it.copy(
                        hasActiveRouter = true,
                        activeRouterLabel = label,
                        isLoading = true,
                        errorMessage = null
                    )
                }
            }
            val result = buildClient(profile).fetchRouterLogsSnapshot(maxEntries = limit)
            result.fold(
                onSuccess = { snap ->
                    val shouldPauseForCpu = snap.cpuLoadPercent >= CPU_SAFETY_PAUSE_THRESHOLD && _uiState.value.isLivePolling
                    if (shouldPauseForCpu) {
                        pollingJob?.cancel()
                        pollingJob = null
                    }
                    _uiState.update {
                        it.copy(
                            hasActiveRouter = true,
                            activeRouterLabel = label,
                            isLoading = false,
                            snapshot = snap,
                            errorMessage = null,
                            isLivePolling = if (shouldPauseForCpu) false else it.isLivePolling,
                            autoPausedReason = if (shouldPauseForCpu) {
                                "تم إيقاف التحديث الحي تلقائياً لأن حمل معالج الراوتر مرتفع (${snap.cpuLoadPercent}%)."
                            } else {
                                it.autoPausedReason
                            }
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            hasActiveRouter = true,
                            activeRouterLabel = label,
                            isLoading = false,
                            errorMessage = err.message ?: "تعذر جلب سجلات النظام من الراوتر."
                        )
                    }
                }
            )
        }
    }

    override fun onCleared() {
        pollingJob?.cancel()
        super.onCleared()
    }
}
