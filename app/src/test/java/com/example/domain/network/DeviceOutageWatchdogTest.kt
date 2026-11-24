package com.example.domain.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterNeighborDevice
import com.example.data.network.SubnetRange
import com.example.data.notifications.AppNotification
import com.example.data.notifications.NotificationChannels
import com.example.data.notifications.NotificationRepository
import com.example.data.notifications.NotificationType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceOutageWatchdogTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `classifier strictly excludes hotspot dhcp arp and subscriber subnet hosts`() {
        val saved = listOf(
            NetworkDevice(
                id = "ap1",
                name = "Sector-North-1",
                ipAddress = "172.16.10.21",
                macAddress = "AA:BB:CC:11:22:33",
                deviceType = DeviceType.ACCESS_POINT,
                source = "MANUAL"
            ),
            NetworkDevice(
                id = "arpSub",
                name = "Android-Phone",
                ipAddress = "10.20.0.55",
                macAddress = "11:22:33:44:55:66",
                deviceType = DeviceType.STATION,
                source = "ARP",
                isArpDiscovered = true
            ),
            NetworkDevice(
                id = "hotSub",
                name = "Mistaken-Client",
                ipAddress = "10.20.0.50",
                macAddress = "22:33:44:55:66:77",
                deviceType = DeviceType.ACCESS_POINT,
                source = "MANUAL"
            )
        )

        val neighbors = listOf(
            RouterNeighborDevice(
                id = "nb_valid",
                identity = "Tower-Switch-CRS326",
                ipAddress = "172.16.10.2",
                macAddress = "CC:2D:E0:11:22:33",
                platform = "MikroTik",
                board = "CRS326-24G-2S+",
                interfaceName = "ether1",
                uptime = "4d",
                version = "7.14"
            ),
            RouterNeighborDevice(
                id = "nb_client_in_hotspot_cidr",
                identity = "Guest-Router",
                ipAddress = "10.20.0.99",
                macAddress = "DD:EE:FF:00:11:22",
                platform = "TP-Link",
                board = "WR840N",
                interfaceName = "vlan20",
                uptime = "1h",
                version = "1.0"
            ),
            RouterNeighborDevice(
                id = "nb_dhcp_matched",
                identity = "Home-AP",
                ipAddress = "192.168.50.14",
                macAddress = "AA:00:00:00:00:14",
                platform = "MikroTik",
                board = "hAP mini",
                interfaceName = "bridge",
                uptime = "2h",
                version = "6.49"
            )
        )

        val subnets = listOf(
            SubnetRange(
                id = "sub1",
                name = "Hotspot Clients",
                cidr = "10.20.0.0/24",
                gateway = "10.20.0.1",
                dhcpRangeStart = "10.20.0.10",
                dhcpRangeEnd = "10.20.0.250",
                purpose = "hotspot"
            ),
            SubnetRange(
                id = "inf1",
                name = "Management Towers",
                cidr = "172.16.10.0/24",
                gateway = "172.16.10.1",
                dhcpRangeStart = "172.16.10.10",
                dhcpRangeEnd = "172.16.10.50",
                purpose = "management"
            )
        )

        val result = InfrastructureOutageClassifier.classify(
            savedDevices = saved,
            neighbors = neighbors,
            subnets = subnets,
            exclusionContext = SubscriberExclusionContext(
                hotspotActiveIps = setOf("10.20.0.50"),
                hotspotActiveMacs = setOf("22:33:44:55:66:77"),
                dhcpLeaseIps = setOf("10.20.0.55", "192.168.50.14"),
                dhcpLeaseMacs = setOf("11:22:33:44:55:66", "AA:00:00:00:00:14"),
                arpClientIps = setOf("10.20.0.88")
            ),
            includeNeighbors = true
        )

        val targetIps = result.targets.map { it.ipAddress }.toSet()
        assertEquals(setOf("172.16.10.21", "172.16.10.2"), targetIps)
        assertFalse("10.20.0.50" in targetIps)
        assertFalse("10.20.0.55" in targetIps)
        assertFalse("10.20.0.99" in targetIps)
        assertFalse("192.168.50.14" in targetIps)
        assertTrue(result.excludedSubscriberCount >= 4)

        val neighborTarget = result.targets.first { it.ipAddress == "172.16.10.2" }
        assertEquals(DeviceType.SWITCH, neighborTarget.deviceType)
        assertEquals(InfraTargetSource.MIKROTIK_NEIGHBOR, neighborTarget.source)
    }

    @Test
    fun `classifier respects muted target keys without triggering outage checks`() {
        val saved = listOf(
            NetworkDevice(id = "d1", name = "AP-1", ipAddress = "172.16.10.10", status = DeviceStatus.ONLINE),
            NetworkDevice(id = "d2", name = "AP-2", ipAddress = "172.16.10.11", status = DeviceStatus.ONLINE)
        )
        val result = InfrastructureOutageClassifier.classify(
            savedDevices = saved,
            neighbors = emptyList(),
            subnets = emptyList(),
            exclusionContext = SubscriberExclusionContext(),
            includeNeighbors = false,
            mutedTargetKeys = setOf("dev_d2")
        )
        assertEquals(1, result.targets.size)
        assertEquals("172.16.10.10", result.targets.single().ipAddress)
        assertEquals(1, result.skippedMutedCount)
    }

    @Test
    fun `debounce requires consecutive threshold failures emits once and emits recovery with downtime`() {
        val target = WatchableInfraTarget(
            targetKey = "dev_ap1",
            savedDeviceId = "ap1",
            name = "Tower-South-AP",
            ipAddress = "172.16.10.30",
            deviceType = DeviceType.ACCESS_POINT
        )

        // Failure 1 -> silent Suspected state
        val (s1, e1) = DeviceOutageWatchdog.evaluateCheckOutcome(
            previous = null,
            target = target,
            isReachable = false,
            latencyMs = null,
            nowMs = 1_000L,
            failureThreshold = 3,
            notifyOnRecovery = true
        )
        assertNull(e1)
        assertFalse(s1.isOutageActive)
        assertEquals(1, s1.consecutiveFailures)

        // Failure 2 -> still silent
        val (s2, e2) = DeviceOutageWatchdog.evaluateCheckOutcome(
            previous = s1,
            target = target,
            isReachable = false,
            latencyMs = null,
            nowMs = 2_000L,
            failureThreshold = 3,
            notifyOnRecovery = true
        )
        assertNull(e2)
        assertFalse(s2.isOutageActive)
        assertEquals(2, s2.consecutiveFailures)

        // Failure 3 -> OutageConfirmed!
        val (s3, e3) = DeviceOutageWatchdog.evaluateCheckOutcome(
            previous = s2,
            target = target,
            isReachable = false,
            latencyMs = null,
            nowMs = 60_000L,
            failureThreshold = 3,
            notifyOnRecovery = true
        )
        assertTrue(e3 is OutageTransitionEvent.OutageConfirmed)
        assertTrue(s3.isOutageActive)
        assertEquals(3, s3.consecutiveFailures)
        assertEquals(60_000L, s3.outageStartedAtEpochMs)

        // Failure 4 -> remains active outage, NO duplicate notification spam
        val (s4, e4) = DeviceOutageWatchdog.evaluateCheckOutcome(
            previous = s3,
            target = target,
            isReachable = false,
            latencyMs = null,
            nowMs = 120_000L,
            failureThreshold = 3,
            notifyOnRecovery = true
        )
        assertNull(e4)
        assertTrue(s4.isOutageActive)
        assertEquals(60_000L, s4.outageStartedAtEpochMs)

        // Recovery -> emits Recovered with exact downtime & resets failure counter
        val (s5, e5) = DeviceOutageWatchdog.evaluateCheckOutcome(
            previous = s4,
            target = target,
            isReachable = true,
            latencyMs = 4.5,
            nowMs = 360_000L,
            failureThreshold = 3,
            notifyOnRecovery = true
        )
        assertTrue(e5 is OutageTransitionEvent.Recovered)
        val recovered = e5 as OutageTransitionEvent.Recovered
        assertEquals(300_000L, recovered.downtimeMs)
        assertEquals(4.5, recovered.latencyMs!!, 0.01)
        assertFalse(s5.isOutageActive)
        assertEquals(0, s5.consecutiveFailures)
        assertEquals(0L, s5.outageStartedAtEpochMs)
    }

    @Test
    fun `notification channel deep link and repository local dispatch work properly`() = runBlocking {
        val outageNotif = AppNotification(
            id = "outage_1",
            type = NotificationType.DEVICE_OUTAGE.name,
            title = "انقطاع Sector-1",
            body = "لا يستجيب",
            deepLinkTarget = NotificationChannels.DEEP_LINK_DEVICE_MONITOR
        )
        assertEquals(NotificationChannels.CHANNEL_NETWORK_OUTAGES, outageNotif.resolvedChannelId())
        assertEquals(NotificationType.DEVICE_OUTAGE, outageNotif.notificationType())

        val repo = NotificationRepository(context)
        repo.dispatchLocalDeviceAlert(
            title = "انقطاع جهاز شبكة: Tower-1",
            body = "أكسس بوينت (172.16.10.21) لا يستجيب",
            isRecovery = false,
            deviceKey = "dev_ap1"
        )

        val stored = repo.notifications.value.firstOrNull { it.type == NotificationType.DEVICE_OUTAGE.name }
        assertNotNull(stored)
        assertEquals(NotificationChannels.DEEP_LINK_DEVICE_MONITOR, stored!!.deepLinkTarget)
        assertEquals(NotificationChannels.CHANNEL_NETWORK_OUTAGES, stored.resolvedChannelId())
        assertFalse(stored.isRead)
    }
}
