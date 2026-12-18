package com.example.data.network.remote

import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SmartAutoRouteResolverTest {

    private val cloudEnabledLanProfile = RouterConnectionProfile(
        id = "router-1",
        name = "Main Tower",
        connectionType = RouterConnectionType.IP,
        host = "192.168.88.1",
        apiPort = 8729,
        cloudRouterId = "cloud-r1",
        cloudRelayEndpoint = "wss://eu1-relay.sammikrotik.test",
        cloudTunnelEnabled = true
    )

    @Test
    fun `cellular only immediately skips LAN probe with zero probes`() {
        val probeCount = AtomicInteger(0)
        val resolver = SmartAutoRouteResolver(
            transportDetector = { NetworkTransportKind.CELLULAR_ONLY to "cell_1" },
            lanProber = { _, _, _ ->
                probeCount.incrementAndGet()
                true
            }
        )

        val route = resolver.resolveForRouter(cloudEnabledLanProfile)
        assertEquals(ResolvedRouteKind.CLOUD_RELAY, route.kind)
        assertEquals(0, probeCount.get())
        assertEquals("cloud-r1", route.cloudTarget?.routerId)
        assertEquals(CloudTunnelTarget.ROUTER_SELF_HOST, route.cloudTarget?.targetHost)
        assertEquals(8729, route.cloudTarget?.targetPort)
    }

    @Test
    fun `explicit CLOUD profile skips LAN probe even on WiFi`() {
        val probeCount = AtomicInteger(0)
        val resolver = SmartAutoRouteResolver(
            transportDetector = { NetworkTransportKind.WIFI_OR_LAN to "wifi_1" },
            lanProber = { _, _, _ ->
                probeCount.incrementAndGet()
                true
            }
        )

        val explicitCloud = cloudEnabledLanProfile.copy(connectionType = RouterConnectionType.CLOUD)
        val route = resolver.resolveForRouter(explicitCloud)
        assertEquals(ResolvedRouteKind.CLOUD_RELAY, route.kind)
        assertEquals(0, probeCount.get())
    }

    @Test
    fun `wifi reachable selects DIRECT_LAN and caches decision within TTL`() {
        val probeCount = AtomicInteger(0)
        var now = 1_000L
        val resolver = SmartAutoRouteResolver(
            transportDetector = { NetworkTransportKind.WIFI_OR_LAN to "wifi_home" },
            lanProber = { _, _, _ ->
                probeCount.incrementAndGet()
                true
            },
            clockMs = { now },
            cacheTtlMs = 60_000L
        )

        val first = resolver.resolveForRouter(cloudEnabledLanProfile)
        val second = resolver.resolveForRouter(cloudEnabledLanProfile)
        assertEquals(ResolvedRouteKind.DIRECT_LAN, first.kind)
        assertEquals(ResolvedRouteKind.DIRECT_LAN, second.kind)
        assertEquals("192.168.88.1", first.host)
        assertNull(first.cloudTarget)
        assertEquals(1, probeCount.get())

        // After TTL expires, probe runs again
        now += 61_000L
        resolver.resolveForRouter(cloudEnabledLanProfile)
        assertEquals(2, probeCount.get())
    }

    @Test
    fun `wifi unreachable fails over to CLOUD_RELAY and invalidates when network key changes`() {
        val probeCount = AtomicInteger(0)
        var currentNet = NetworkTransportKind.WIFI_OR_LAN to "wifi_cafe"
        var reachable = false
        val resolver = SmartAutoRouteResolver(
            transportDetector = { currentNet },
            lanProber = { _, _, _ ->
                probeCount.incrementAndGet()
                reachable
            }
        )

        val awayRoute = resolver.resolveForRouter(cloudEnabledLanProfile)
        assertEquals(ResolvedRouteKind.CLOUD_RELAY, awayRoute.kind)
        assertTrue(resolver.isCachedCloudRoute(cloudEnabledLanProfile))
        assertEquals(1, probeCount.get())

        // Switch WiFi network to office LAN where router IS reachable
        currentNet = NetworkTransportKind.WIFI_OR_LAN to "wifi_office"
        reachable = true
        val officeRoute = resolver.resolveForRouter(cloudEnabledLanProfile)
        assertEquals(ResolvedRouteKind.DIRECT_LAN, officeRoute.kind)
        assertEquals(2, probeCount.get())
    }

    @Test
    fun `resolveForLanDevice preserves targetHost targetPort and tlsUnwrapLan`() {
        val resolver = SmartAutoRouteResolver(
            transportDetector = { NetworkTransportKind.CELLULAR_ONLY to "cell_1" },
            lanProber = { _, _, _ -> false }
        )

        val apRoute = resolver.resolveForLanDevice(
            mainRouterProfile = cloudEnabledLanProfile,
            deviceIp = "10.10.2.50",
            devicePort = 443,
            tlsUnwrapLan = true
        )
        assertEquals(ResolvedRouteKind.CLOUD_RELAY, apRoute.kind)
        assertNotNull(apRoute.cloudTarget)
        assertEquals("10.10.2.50", apRoute.cloudTarget?.targetHost)
        assertEquals(443, apRoute.cloudTarget?.targetPort)
        assertEquals(true, apRoute.cloudTarget?.tlsUnwrapLan)
    }

    @Test
    fun `legacy non-cloud profile always stays DIRECT_LAN`() {
        val legacyProfile = RouterConnectionProfile(
            id = "legacy",
            name = "Local Only",
            connectionType = RouterConnectionType.IP,
            host = "10.0.0.1",
            cloudTunnelEnabled = false
        )
        val resolver = SmartAutoRouteResolver(
            transportDetector = { NetworkTransportKind.CELLULAR_ONLY to "cell_1" },
            lanProber = { _, _, _ -> false }
        )

        val route = resolver.resolveForRouter(legacyProfile)
        assertEquals(ResolvedRouteKind.DIRECT_LAN, route.kind)
        assertEquals("10.0.0.1", route.host)
        assertNull(route.cloudTarget)
    }

    @Test
    fun `routerTlsCertSha256 is skipped on plain API port 8728 and applied only on api-ssl 8729`() {
        val resolver = SmartAutoRouteResolver(
            transportDetector = { NetworkTransportKind.CELLULAR_ONLY to "cell_1" },
            lanProber = { _, _, _ -> false }
        )
        val pinnedProfile = cloudEnabledLanProfile.copy(
            apiPort = 8728,
            routerTlsCertSha256 = "deadbeef".repeat(8)
        )

        val plainRoute = resolver.resolveForRouter(pinnedProfile, targetPortOverride = 8728)
        assertEquals(ResolvedRouteKind.CLOUD_RELAY, plainRoute.kind)
        assertEquals("", plainRoute.cloudTarget?.routerTlsCertSha256)

        val sslRoute = resolver.resolveForRouter(pinnedProfile, targetPortOverride = 8729)
        assertEquals(ResolvedRouteKind.CLOUD_RELAY, sslRoute.kind)
        assertEquals("deadbeef".repeat(8), sslRoute.cloudTarget?.routerTlsCertSha256)
    }
}
