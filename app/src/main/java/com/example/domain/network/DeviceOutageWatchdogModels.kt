package com.example.domain.network

import androidx.annotation.Keep

@Keep
data class OutageWatchdogConfig(
    val enabled: Boolean = false,
    val backgroundWorkerEnabled: Boolean = true,
    val failureThreshold: Int = 3,
    val foregroundIntervalMinutes: Int = 2,
    val includeNeighbors: Boolean = true,
    val notifyOnRecovery: Boolean = true,
    val mutedTargetKeys: Set<String> = emptySet()
)

@Keep
data class MonitoredTargetState(
    val targetKey: String,
    val name: String,
    val ipAddress: String,
    val consecutiveFailures: Int = 0,
    val isOutageActive: Boolean = false,
    val outageStartedAtEpochMs: Long = 0L,
    val lastCheckedAtEpochMs: Long = 0L,
    val lastLatencyMs: Double? = null
)

@Keep
data class WatchdogRuntimeSummary(
    val isCheckingNow: Boolean = false,
    val lastRunAtEpochMs: Long = 0L,
    val watchedInfraCount: Int = 0,
    val excludedSubscriberCount: Int = 0,
    val activeOutageCount: Int = 0,
    val suspectedCount: Int = 0,
    val lastError: String? = null
)

sealed interface OutageTransitionEvent {
    data class OutageConfirmed(
        val target: WatchableInfraTarget,
        val consecutiveFailures: Int,
        val lastKnownLatencyMs: Double?
    ) : OutageTransitionEvent

    data class Recovered(
        val target: WatchableInfraTarget,
        val downtimeMs: Long,
        val latencyMs: Double?
    ) : OutageTransitionEvent
}
