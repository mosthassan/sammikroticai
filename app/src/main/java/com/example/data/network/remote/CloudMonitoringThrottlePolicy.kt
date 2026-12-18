package com.example.data.network.remote

import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType

/**
 * Adaptive polling throttle policy for background telemetry and watchdog monitoring
 * when operating over SamMikrotik Cloud Relay (`CLOUD_RELAY`) versus direct LAN (`DIRECT_LAN`).
 *
 * Keeps mobile cellular data consumption and VPS relay CPU usage low while maintaining
 * snappy 1.5s-6s updates when directly connected on the local router network.
 */
object CloudMonitoringThrottlePolicy {

    const val LAN_LIVE_TRAFFIC_INTERVAL_MS = 1_500L
    const val CLOUD_LIVE_TRAFFIC_INTERVAL_MS = 5_000L

    const val LAN_ROUTER_LOGS_INTERVAL_MS = 6_000L
    const val CLOUD_ROUTER_LOGS_INTERVAL_MS = 15_000L

    const val LAN_DIAGNOSTICS_MIN_INTERVAL_SEC = 15
    const val CLOUD_DIAGNOSTICS_MIN_INTERVAL_SEC = 45

    const val WATCHDOG_WORKMANAGER_LAN_MINUTES = 15L
    const val WATCHDOG_WORKMANAGER_CLOUD_MINUTES = 30L

    private const val WATCHDOG_CLOUD_MIN_FOREGROUND_MINUTES = 10
    private const val WATCHDOG_CLOUD_MAX_FOREGROUND_MINUTES = 30

    fun liveTrafficIntervalMs(isCloudRoute: Boolean): Long =
        if (isCloudRoute) CLOUD_LIVE_TRAFFIC_INTERVAL_MS else LAN_LIVE_TRAFFIC_INTERVAL_MS

    fun routerLogsIntervalMs(isCloudRoute: Boolean): Long =
        if (isCloudRoute) CLOUD_ROUTER_LOGS_INTERVAL_MS else LAN_ROUTER_LOGS_INTERVAL_MS

    fun diagnosticsAutoRefreshIntervalMs(requestedSeconds: Int, isCloudRoute: Boolean): Long {
        val minSeconds = if (isCloudRoute) CLOUD_DIAGNOSTICS_MIN_INTERVAL_SEC else LAN_DIAGNOSTICS_MIN_INTERVAL_SEC
        return requestedSeconds.coerceAtLeast(minSeconds) * 1_000L
    }

    fun watchdogForegroundIntervalMs(configuredMinutes: Int, isCloudRoute: Boolean): Long {
        val baseMinutes = configuredMinutes.coerceIn(1, 15)
        val effectiveMinutes = if (isCloudRoute) {
            (baseMinutes * 3).coerceIn(
                WATCHDOG_CLOUD_MIN_FOREGROUND_MINUTES,
                WATCHDOG_CLOUD_MAX_FOREGROUND_MINUTES
            )
        } else {
            baseMinutes
        }
        return effectiveMinutes * 60_000L
    }

    fun watchdogWorkManagerIntervalMinutes(isCloudRoute: Boolean): Long =
        if (isCloudRoute) WATCHDOG_WORKMANAGER_CLOUD_MINUTES else WATCHDOG_WORKMANAGER_LAN_MINUTES

    fun isProfileLikelyUsingCloudRoute(
        profile: RouterConnectionProfile?,
        resolver: SmartAutoRouteResolver?
    ): Boolean {
        if (profile == null || !profile.hasCloudRelayConfig) return false
        if (profile.connectionType == RouterConnectionType.CLOUD) return true
        if (resolver?.isCellularOnly() == true) return true
        if (resolver?.isCachedCloudRoute(profile) == true) return true
        return false
    }
}
