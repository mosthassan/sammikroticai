package com.example

import com.example.data.network.RouterConnectMode
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.network.remote.MikrotikClientFactory
import com.example.data.network.remote.NetworkTransportKind
import com.example.data.network.remote.SmartAutoRouteResolver
import com.example.domain.subscription.AdminSubscriberPlanFilter
import com.example.domain.subscription.AdminSubscriberRecord
import com.example.domain.subscription.SubscriptionTier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrePlayStoreFinalFixesTest {

    @After
    fun tearDown() {
        MikrotikClientFactory.clearActiveSessionConnectModes()
    }

    @Test
    fun `activeSessionConnectModeByRouterId persists per router and isolates clear`() {
        MikrotikClientFactory.setActiveSessionConnectMode("router-1", RouterConnectMode.LOCAL_ONLY)
        MikrotikClientFactory.setActiveSessionConnectMode("router-2", RouterConnectMode.CLOUD_ONLY)

        assertEquals(RouterConnectMode.LOCAL_ONLY, MikrotikClientFactory.getActiveSessionConnectMode("router-1"))
        assertEquals(RouterConnectMode.CLOUD_ONLY, MikrotikClientFactory.getActiveSessionConnectMode("router-2"))

        MikrotikClientFactory.clearActiveSessionConnectModes(exceptRouterId = "router-1")
        assertEquals(RouterConnectMode.LOCAL_ONLY, MikrotikClientFactory.getActiveSessionConnectMode("router-1"))
        assertNull(MikrotikClientFactory.getActiveSessionConnectMode("router-2"))

        // Setting AUTO clears override
        MikrotikClientFactory.setActiveSessionConnectMode("router-1", RouterConnectMode.AUTO)
        assertNull(MikrotikClientFactory.getActiveSessionConnectMode("router-1"))

        val dualProfile = RouterConnectionProfile(
            id = "dual-session",
            name = "Dual Tower",
            connectionType = RouterConnectionType.CLOUD,
            host = "10.0.0.1",
            apiPort = 8728,
            cloudRouterId = "12121212-3434-5656-7878-909090909090",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )
        MikrotikClientFactory.setActiveSessionConnectMode("dual-session", RouterConnectMode.LOCAL_ONLY)
        val localClient = MikrotikClientFactory.createForProfile(
            profile = dualProfile,
            resolverOverride = SmartAutoRouteResolver(
                transportDetector = { NetworkTransportKind.CELLULAR_ONLY to "cell" }
            ),
            connectMode = RouterConnectMode.AUTO
        )
        assertFalse(localClient.isCurrentlyUsingCloudTunnel)

        MikrotikClientFactory.setActiveSessionConnectMode("dual-session", RouterConnectMode.CLOUD_ONLY)
        val cloudClient = MikrotikClientFactory.createForProfile(
            profile = dualProfile,
            resolverOverride = SmartAutoRouteResolver(
                transportDetector = { NetworkTransportKind.WIFI_OR_LAN to "wifi" }
            ),
            connectMode = RouterConnectMode.AUTO
        )
        assertTrue(cloudClient.isCurrentlyUsingCloudTunnel)
    }

    @Test
    fun `AdminSubscriberRecord supports networkName, ownerDisplayName, filtering, and search`() {
        val future = System.currentTimeMillis() + 86_400_000L
        val proMaxSub = AdminSubscriberRecord(
            uid = "u1",
            email = "ali@example.com",
            customerName = "Ali",
            networkName = "شبكة النور",
            ownerDisplayName = "علي أحمد",
            tier = SubscriptionTier.ENTERPRISE,
            isActive = true,
            expirationEpochMs = future
        )
        val proSub = AdminSubscriberRecord(
            uid = "u2",
            email = "omar@example.com",
            networkName = "شبكة السرعة",
            ownerDisplayName = "عمر سالم",
            tier = SubscriptionTier.PRO,
            isActive = true,
            expirationEpochMs = future
        )
        val inactiveSub = AdminSubscriberRecord(
            uid = "u3",
            email = "old@example.com",
            networkName = "شبكة قديمة",
            ownerDisplayName = "سعيد",
            tier = SubscriptionTier.PRO,
            isActive = false,
            expirationEpochMs = -1L
        )
        val all = listOf(proMaxSub, proSub, inactiveSub)

        assertEquals(3, all.count { AdminSubscriberPlanFilter.ALL.matches(it) })
        assertEquals(listOf("u1"), all.filter { AdminSubscriberPlanFilter.PRO_MAX.matches(it) }.map { it.uid })
        assertEquals(listOf("u2"), all.filter { AdminSubscriberPlanFilter.PRO.matches(it) }.map { it.uid })
        assertEquals(listOf("u3"), all.filter { AdminSubscriberPlanFilter.INACTIVE.matches(it) }.map { it.uid })

        assertTrue(proMaxSub.matchesSearch("النور"))
        assertTrue(proMaxSub.matchesSearch("علي"))
        assertTrue(proMaxSub.matchesSearch("ALI@EXAMPLE.COM"))
        assertFalse(proMaxSub.matchesSearch("السرعة"))
    }
}
