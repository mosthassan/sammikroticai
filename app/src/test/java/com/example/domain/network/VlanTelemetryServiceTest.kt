package com.example.domain.network

import com.example.data.network.ClientConnectionSource
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterNeighborDevice
import com.example.data.network.VlanRawRouterPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VlanTelemetryServiceTest {

    @Test
    fun hotspotVlanCountsExclusivelyActiveHotspotWhileNonHotspotCountsLiveOnly() {
        val payload = VlanRawRouterPayload(
            cpuLoadPercent = 18,
            routerUptime = "12d04:15:09",
            interfaces = listOf(
                mapOf(
                    ".id" to "*A",
                    "name" to "vlan20-Hotspot",
                    "type" to "vlan",
                    "running" to "true",
                    "disabled" to "false",
                    "tx-byte" to "5368709120", // 5 GiB subscriber download (TX)
                    "rx-byte" to "1073741824", // 1 GiB subscriber upload (RX)
                    "last-link-up-time" to "nov/20/2026 08:12:00",
                    "link-downs" to "1"
                ),
                mapOf(
                    ".id" to "*B",
                    "name" to "vlan30-Cafe",
                    "type" to "vlan",
                    "running" to "true",
                    "disabled" to "false",
                    "tx-byte" to "20971520",
                    "rx-byte" to "5242880",
                    "link-downs" to "4"
                ),
                mapOf(
                    ".id" to "*C",
                    "name" to "vlan40-Down",
                    "type" to "vlan",
                    "running" to "false",
                    "disabled" to "false",
                    "tx-byte" to "0",
                    "rx-byte" to "0"
                )
            ),
            vlans = listOf(
                mapOf(
                    ".id" to "*1",
                    "name" to "vlan20-Hotspot",
                    "vlan-id" to "20",
                    "interface" to "ether3-AP",
                    "comment" to "برج الشمال",
                    "disabled" to "false"
                ),
                mapOf(
                    ".id" to "*2",
                    "name" to "vlan30-Cafe",
                    "vlan-id" to "30",
                    "interface" to "ether4-Cafe",
                    "disabled" to "false"
                ),
                mapOf(
                    ".id" to "*3",
                    "name" to "vlan40-Down",
                    "vlan-id" to "40",
                    "interface" to "ether5-Spare",
                    "disabled" to "false"
                )
            ),
            ipAddresses = listOf(
                mapOf("address" to "10.20.0.1/24", "interface" to "vlan20-Hotspot", "disabled" to "false"),
                mapOf("address" to "10.30.0.1/24", "interface" to "vlan30-Cafe", "disabled" to "false"),
                mapOf("address" to "10.40.0.1/24", "interface" to "vlan40-Down", "disabled" to "false")
            ),
            hotspotServers = listOf(
                mapOf("name" to "hs-vlan20", "interface" to "vlan20-Hotspot", "disabled" to "false")
            ),
            dhcpServers = listOf(
                mapOf("name" to "dhcp-v20", "interface" to "vlan20-Hotspot", "disabled" to "false"),
                mapOf("name" to "dhcp-v30", "interface" to "vlan30-Cafe", "disabled" to "false")
            ),
            hotspotActive = listOf(
                // Same MAC appears in Hotspot, DHCP, and ARP -> enriches hostname, stays 1 HOTSPOT_DHCP
                mapOf(
                    "user" to "VIP-101",
                    "address" to "10.20.0.10",
                    "mac-address" to "aa-bb-cc-11-22-33",
                    "uptime" to "02:10:00",
                    "bytes-out" to "150000000",
                    "bytes-in" to "25000000",
                    "server" to "hs-vlan20"
                ),
                // Hotspot user mapped purely via CIDR subnet when server/interface omitted
                mapOf(
                    "user" to "CARD-202",
                    "address" to "10.20.0.55",
                    "mac-address" to "11:22:33:44:55:66",
                    "uptime" to "00:35:00",
                    "bytes-out" to "50000000",
                    "bytes-in" to "10000000"
                )
            ),
            bridgeHosts = listOf(
                // Bridge host on Hotspot VLAN must NOT be counted as active client
                mapOf(
                    "mac-address" to "DE:AD:BE:EF:00:01",
                    "on-interface" to "vlan20-Hotspot",
                    "local" to "false",
                    "invalid" to "false",
                    "disabled" to "false",
                    "age" to "10s"
                ),
                // Bridge host on Non-Hotspot VLAN -> LIVE active client
                mapOf(
                    "mac-address" to "00:BB:CC:DD:EE:01",
                    "on-interface" to "vlan30-Cafe",
                    "local" to "false",
                    "invalid" to "false",
                    "disabled" to "false",
                    "age" to "15s"
                ),
                // Duplicate roaming MAC on vlan30 -> globally deduplicated in snapshot.totalUniqueClients
                mapOf(
                    "mac-address" to "11:22:33:44:55:66",
                    "on-interface" to "vlan30-Cafe",
                    "local" to "false",
                    "invalid" to "false",
                    "disabled" to "false",
                    "age" to "8s"
                ),
                // Local router MAC must be ignored
                mapOf(
                    "mac-address" to "CC:2D:E0:00:00:01",
                    "on-interface" to "vlan30-Cafe",
                    "local" to "true",
                    "invalid" to "false",
                    "disabled" to "false"
                )
            ),
            dhcpLeases = listOf(
                // Duplicate MAC of VIP-101 -> enriches hostName & upgrades source to HOTSPOT_DHCP
                mapOf(
                    "address" to "10.20.0.10",
                    "mac-address" to "AA:BB:CC:11:22:33",
                    "host-name" to "Galaxy-S24",
                    "status" to "bound",
                    "server" to "dhcp-v20",
                    "last-seen" to "30s"
                ),
                // Unauthenticated bound DHCP device on Hotspot VLAN -> MUST NOT count as active (goes to waitingDhcpClients)
                mapOf(
                    "address" to "10.20.0.77",
                    "mac-address" to "DE:AD:BE:EF:00:01",
                    "host-name" to "Unlogged-Phone",
                    "status" to "bound",
                    "server" to "dhcp-v20",
                    "last-seen" to "20s"
                ),
                // Waiting lease on Hotspot VLAN -> goes to waitingDhcpClients
                mapOf(
                    "address" to "10.20.0.88",
                    "mac-address" to "FE:ED:FA:CE:00:02",
                    "status" to "waiting",
                    "server" to "dhcp-v20",
                    "last-seen" to "25m"
                ),
                // Non-Hotspot recent bound DHCP (< 3 minutes) -> ACTIVE client on vlan30
                mapOf(
                    "address" to "10.30.0.21",
                    "mac-address" to "00:BB:CC:DD:EE:02",
                    "host-name" to "Cafe-Laptop",
                    "status" to "bound",
                    "server" to "dhcp-v30",
                    "last-seen" to "1m45s"
                ),
                // Non-Hotspot stale bound DHCP (>= 3 minutes) and NOT in bridgeHosts -> waitingDhcpClients ONLY
                mapOf(
                    "address" to "10.30.0.22",
                    "mac-address" to "00:BB:CC:DD:EE:03",
                    "host-name" to "Old-Idle-Phone",
                    "status" to "bound",
                    "server" to "dhcp-v30",
                    "last-seen" to "15m"
                )
            ),
            arpEntries = listOf(
                // Unauthenticated reachable ARP on Hotspot VLAN -> MUST be ignored!
                mapOf(
                    "address" to "10.20.0.77",
                    "mac-address" to "DE:AD:BE:EF:00:01",
                    "interface" to "vlan20-Hotspot",
                    "status" to "reachable"
                ),
                // Non-Hotspot reachable ARP -> ACTIVE on vlan30
                mapOf(
                    "address" to "10.30.0.44",
                    "mac-address" to "00:AA:BB:CC:DD:EE",
                    "interface" to "vlan30-Cafe",
                    "status" to "reachable"
                ),
                // Stale ARP entry on non-Hotspot VLAN -> MUST NOT count as active!
                mapOf(
                    "address" to "10.30.0.45",
                    "mac-address" to "00:AA:BB:CC:DD:EF",
                    "interface" to "vlan30-Cafe",
                    "status" to "stale"
                ),
                // Failed ARP entry must be ignored
                mapOf(
                    "address" to "10.30.0.99",
                    "mac-address" to "00:11:22:33:44:99",
                    "interface" to "vlan30-Cafe",
                    "status" to "failed"
                ),
                // Reachable ARP on a Down VLAN (running=false) -> excluded from snapshot.totalUniqueClients
                mapOf(
                    "address" to "10.40.0.12",
                    "mac-address" to "99:88:77:66:55:44",
                    "interface" to "vlan40-Down",
                    "status" to "reachable"
                )
            )
        )

        val savedDevices = listOf(
            NetworkDevice(
                name = "AP Sector North",
                ipAddress = "10.20.0.2",
                interfaceName = "ether3-AP"
            )
        )
        val neighbors = listOf(
            RouterNeighborDevice(
                id = "*n1",
                identity = "Cafe-RB951",
                ipAddress = "10.30.0.2",
                macAddress = "44:55:66:77:88:99",
                platform = "MikroTik",
                board = "RB951Ui",
                interfaceName = "ether4-Cafe",
                uptime = "4d",
                version = "7.15"
            )
        )

        val snapshot = VlanTelemetryService.buildVlanTelemetrySnapshot(
            profileId = "p1",
            routerHost = "192.168.88.1",
            routerLabel = "Core Router",
            payload = payload,
            savedDevices = savedDevices,
            neighbors = neighbors,
            capturedAtEpochMs = 1_700_000_000_000L
        )

        assertEquals(3, snapshot.vlans.size)
        assertEquals(2, snapshot.runningVlansCount)
        // Active unique clients:
        // vlan20 (2): aa:bb:cc:11:22:33, 11:22:33:44:55:66
        // vlan30 (4): 00:bb:cc:dd:ee:01 (bridge), 11:22:33:44:55:66 (dup!), 00:bb:cc:dd:ee:02 (dhcp <3m), 00:aa:bb:cc:dd:ee (arp reachable)
        // vlan40Down excluded from totalUniqueClients because running=false!
        // Global deduplicated total = 2 + 4 - 1 duplicate = 5!
        assertEquals(5, snapshot.totalUniqueClients)

        val v20 = snapshot.vlans.first { it.vlanId == 20 }
        assertTrue(v20.isActiveHealthy)
        assertTrue(v20.hasHotspotServer)
        assertEquals(5_368_709_120L, v20.downloadBytes)
        assertEquals(1_073_741_824L, v20.uploadBytes)
        assertEquals("nov/20/2026 08:12:00", v20.lastLinkUpTime)
        assertEquals(1, v20.linkDowns)
        assertEquals("AP Sector North", v20.linkedAccessPointName)
        assertEquals("10.20.0.2", v20.linkedAccessPointIp)
        // STRICT HOTSPOT RULE: only 2 active Hotspot sessions, NOT 4!
        assertEquals(2, v20.totalConnectedCount)
        assertEquals(2, v20.hotspotClientCount)
        assertEquals(0, v20.dhcpArpClientCount)
        // Unauthenticated DHCP devices kept separately in waitingDhcpClients
        assertEquals(2, v20.waitingDhcpClients.size)

        val vipClient = v20.connectedClients.firstOrNull { it.macAddress == "AA:BB:CC:11:22:33" }
        assertNotNull(vipClient)
        assertEquals(ClientConnectionSource.HOTSPOT_DHCP, vipClient?.source)
        assertEquals("VIP-101", vipClient?.voucherOrUser)
        assertEquals("Galaxy-S24", vipClient?.hostName)

        val v30 = snapshot.vlans.first { it.vlanId == 30 }
        assertTrue(v30.isActiveHealthy)
        assertFalse(v30.hasHotspotServer)
        assertEquals("Cafe-RB951", v30.linkedAccessPointName)
        assertEquals(4, v30.totalConnectedCount)
        assertEquals(0, v30.hotspotClientCount)
        assertEquals(4, v30.dhcpArpClientCount)
        // 15m idle DHCP kept out of connectedClients in waitingDhcpClients
        assertEquals(1, v30.waitingDhcpClients.size)
        assertEquals("Old-Idle-Phone", v30.waitingDhcpClients.single().displayName)

        val v40 = snapshot.vlans.first { it.vlanId == 40 }
        assertFalse(v40.isActiveHealthy)
    }

    @Test
    fun parseRouterOsDurationToSecondsHandlesAllMikrotikFormats() {
        assertEquals(0L, VlanTelemetryService.parseRouterOsDurationToSeconds("now"))
        assertEquals(45L, VlanTelemetryService.parseRouterOsDurationToSeconds("45s"))
        assertEquals(179L, VlanTelemetryService.parseRouterOsDurationToSeconds("2m59s"))
        assertEquals(181L, VlanTelemetryService.parseRouterOsDurationToSeconds("3m1s"))
        assertEquals(130L, VlanTelemetryService.parseRouterOsDurationToSeconds("00:02:10"))
        assertEquals(3_900L, VlanTelemetryService.parseRouterOsDurationToSeconds("1h5m"))
        assertEquals(93_784L, VlanTelemetryService.parseRouterOsDurationToSeconds("1d02:03:04"))
        assertNull(VlanTelemetryService.parseRouterOsDurationToSeconds("never"))
        assertNull(VlanTelemetryService.parseRouterOsDurationToSeconds("-"))
        assertNull(VlanTelemetryService.parseRouterOsDurationToSeconds(""))
    }

    @Test
    fun ipMatchesCidrAndNormalizeMacWorkAccurately() {
        assertTrue(VlanTelemetryService.ipMatchesCidr("10.20.0.55", "10.20.0.1/24"))
        assertTrue(VlanTelemetryService.ipMatchesCidr("172.16.31.200", "172.16.16.0/20"))
        assertFalse(VlanTelemetryService.ipMatchesCidr("10.21.0.55", "10.20.0.1/24"))
        assertFalse(VlanTelemetryService.ipMatchesCidr("invalid", "10.20.0.1/24"))

        assertEquals("AA:BB:CC:DD:EE:FF", VlanTelemetryService.normalizeMac("aa-bb-cc-dd-ee-ff"))
        assertEquals("", VlanTelemetryService.normalizeMac("not-a-mac"))
        assertNull(VlanTelemetryService.getCachedSnapshotIfFresh("non-existent-profile"))
    }
}
