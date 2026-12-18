package com.example.data.network.remote

import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudMonitoringThrottlePolicyTest {

    @Test
    fun `live traffic and router logs intervals slow down cleanly on cloud route`() {
        assertEquals(1_500L, CloudMonitoringThrottlePolicy.liveTrafficIntervalMs(isCloudRoute = false))
        assertEquals(5_000L, CloudMonitoringThrottlePolicy.liveTrafficIntervalMs(isCloudRoute = true))

        assertEquals(6_000L, CloudMonitoringThrottlePolicy.routerLogsIntervalMs(isCloudRoute = false))
        assertEquals(15_000L, CloudMonitoringThrottlePolicy.routerLogsIntervalMs(isCloudRoute = true))
    }

    @Test
    fun `diagnostics auto refresh clamps minimum to 45s on cloud route`() {
        assertEquals(15_000L, CloudMonitoringThrottlePolicy.diagnosticsAutoRefreshIntervalMs(10, isCloudRoute = false))
        assertEquals(30_000L, CloudMonitoringThrottlePolicy.diagnosticsAutoRefreshIntervalMs(30, isCloudRoute = false))

        assertEquals(45_000L, CloudMonitoringThrottlePolicy.diagnosticsAutoRefreshIntervalMs(15, isCloudRoute = true))
        assertEquals(60_000L, CloudMonitoringThrottlePolicy.diagnosticsAutoRefreshIntervalMs(60, isCloudRoute = true))
    }

    @Test
    fun `outage watchdog scales foreground and WorkManager intervals on cloud route`() {
        // LAN preserves user foreground config within [1..15]m and 15m WorkManager
        assertEquals(2 * 60_000L, CloudMonitoringThrottlePolicy.watchdogForegroundIntervalMs(2, isCloudRoute = false))
        assertEquals(15L, CloudMonitoringThrottlePolicy.watchdogWorkManagerIntervalMinutes(isCloudRoute = false))

        // Cloud scales up to [10..30]m foreground (3x multiplier) and 30m WorkManager
        assertEquals(10 * 60_000L, CloudMonitoringThrottlePolicy.watchdogForegroundIntervalMs(2, isCloudRoute = true))
        assertEquals(15 * 60_000L, CloudMonitoringThrottlePolicy.watchdogForegroundIntervalMs(5, isCloudRoute = true))
        assertEquals(30 * 60_000L, CloudMonitoringThrottlePolicy.watchdogForegroundIntervalMs(15, isCloudRoute = true))
        assertEquals(30L, CloudMonitoringThrottlePolicy.watchdogWorkManagerIntervalMinutes(isCloudRoute = true))
    }

    @Test
    fun `isProfileLikelyUsingCloudRoute detects explicit CLOUD cellular fast-path and cached cloud route`() {
        val lanOnlyProfile = RouterConnectionProfile(
            id = "r1",
            connectionType = RouterConnectionType.IP,
            host = "192.168.88.1",
            cloudTunnelEnabled = false
        )
        assertFalse(CloudMonitoringThrottlePolicy.isProfileLikelyUsingCloudRoute(lanOnlyProfile, null))

        val pairedProfile = RouterConnectionProfile(
            id = "r2",
            connectionType = RouterConnectionType.IP,
            host = "192.168.88.1",
            cloudRouterId = "sam-r2",
            cloudRelayEndpoint = "wss://relay.sammikrotik.com",
            cloudTunnelEnabled = true
        )

        val wifiReachableResolver = SmartAutoRouteResolver(
            transportDetector = { NetworkTransportKind.WIFI_OR_LAN to "wifi1" },
            lanProber = { _, _, _ -> true }
        )
        assertFalse(CloudMonitoringThrottlePolicy.isProfileLikelyUsingCloudRoute(pairedProfile, wifiReachableResolver))

        val wifiUnreachableResolver = SmartAutoRouteResolver(
            transportDetector = { NetworkTransportKind.WIFI_OR_LAN to "wifi2" },
            lanProber = { _, _, _ -> false }
        )
        // Populates cache with CLOUD_RELAY
        wifiUnreachableResolver.resolveForRouter(pairedProfile)
        assertTrue(CloudMonitoringThrottlePolicy.isProfileLikelyUsingCloudRoute(pairedProfile, wifiUnreachableResolver))

        val cellularResolver = SmartAutoRouteResolver(
            transportDetector = { NetworkTransportKind.CELLULAR_ONLY to "cell1" },
            lanProber = { _, _, _ -> true }
        )
        assertTrue(CloudMonitoringThrottlePolicy.isProfileLikelyUsingCloudRoute(pairedProfile, cellularResolver))

        val explicitCloudProfile = pairedProfile.copy(connectionType = RouterConnectionType.CLOUD)
        assertTrue(CloudMonitoringThrottlePolicy.isProfileLikelyUsingCloudRoute(explicitCloudProfile, wifiReachableResolver))
    }
}
