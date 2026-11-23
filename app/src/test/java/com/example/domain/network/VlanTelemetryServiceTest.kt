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
    fun buildSnapshotDeduplicatesClientsByNormalizedMacAcrossHotspotDhcpAndArp() {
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
                    "running" to "false",
                    "disabled" to "false",
                    "tx-byte" to "20971520",
                    "rx-byte" to "5242880",
                    "link-downs" to "4"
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
                )
            ),
            ipAddresses = listOf(
                mapOf("address" to "10.20.0.1/24", "interface" to "vlan20-Hotspot", "disabled" to "false"),
                mapOf("address" to "10.30.0.1/24", "interface" to "vlan30-Cafe", "disabled" to "false")
            ),
            hotspotServers = listOf(
                mapOf("name" to "hs-vlan20", "interface" to "vlan20-Hotspot")
            ),
            dhcpServers = listOf(
                mapOf("name" to "dhcp-v20", "interface" to "vlan20-Hotspot")
            ),
            hotspotActive = listOf(
                // Same MAC appears in Hotspot, DHCP, and ARP -> must count as 1 HOTSPOT_DHCP client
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
            dhcpLeases = listOf(
                // Duplicate MAC of VIP-101 -> enriches hostName & upgrades source to HOTSPOT_DHCP
                mapOf(
                    "address" to "10.20.0.10",
                    "mac-address" to "AA:BB:CC:11:22:33",
                    "host-name" to "Galaxy-S24",
                    "status" to "bound",
                    "server" to "dhcp-v20"
                ),
                // Direct DHCP-only device on vlan20
                mapOf(
                    "address" to "10.20.0.77",
                    "mac-address" to "DE:AD:BE:EF:00:01",
                    "host-name" to "Mikrotik-AP-Sector",
                    "status" to "bound",
                    "server" to "dhcp-v20"
                ),
                // Waiting/unbound lease must NOT be counted as active connected client
                mapOf(
                    "address" to "10.20.0.88",
                    "mac-address" to "FE:ED:FA:CE:00:02",
                    "status" to "waiting",
                    "server" to "dhcp-v20"
                )
            ),
            arpEntries = listOf(
                // Duplicate MAC of VIP-101 -> must still stay count = 1
                mapOf(
                    "address" to "10.20.0.10",
                    "mac-address" to "AA:BB:CC:11:22:33",
                    "interface" to "vlan20-Hotspot",
                    "status" to "reachable"
                ),
                // Direct static IP / ARP-only device on vlan30 mapped via CIDR fallback
                mapOf(
                    "address" to "10.30.0.44",
                    "mac-address" to "00:AA:BB:CC:DD:EE",
                    "interface" to "bridge-main",
                    "status" to "stale"
                ),
                // Failed ARP entry must be ignored
                mapOf(
                    "address" to "10.30.0.99",
                    "mac-address" to "00:11:22:33:44:99",
                    "interface" to "vlan30-Cafe",
                    "status" to "failed"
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

        assertEquals(2, snapshot.vlans.size)
        assertEquals(1, snapshot.runningVlansCount)
        assertEquals(4, snapshot.totalUniqueClients) // 3 on vlan20 + 1 on vlan30

        val v20 = snapshot.vlans.first { it.vlanId == 20 }
        assertTrue(v20.isActiveHealthy)
        assertEquals(5_368_709_120L, v20.downloadBytes)
        assertEquals(1_073_741_824L, v20.uploadBytes)
        assertEquals("nov/20/2026 08:12:00", v20.lastLinkUpTime)
        assertEquals(1, v20.linkDowns)
        assertEquals("AP Sector North", v20.linkedAccessPointName)
        assertEquals("10.20.0.2", v20.linkedAccessPointIp)
        assertEquals(3, v20.totalConnectedCount)
        assertEquals(2, v20.hotspotClientCount)
        assertEquals(1, v20.dhcpArpClientCount)

        val vipClient = v20.connectedClients.firstOrNull { it.macAddress == "AA:BB:CC:11:22:33" }
        assertNotNull(vipClient)
        assertEquals(ClientConnectionSource.HOTSPOT_DHCP, vipClient?.source)
        assertEquals("VIP-101", vipClient?.voucherOrUser)
        assertEquals("Galaxy-S24", vipClient?.hostName)

        val v30 = snapshot.vlans.first { it.vlanId == 30 }
        assertFalse(v30.isActiveHealthy)
        assertEquals("Cafe-RB951", v30.linkedAccessPointName)
        assertEquals(1, v30.totalConnectedCount)
        assertEquals(ClientConnectionSource.ARP, v30.connectedClients.single().source)
        assertEquals("10.30.0.44", v30.connectedClients.single().ipAddress)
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
