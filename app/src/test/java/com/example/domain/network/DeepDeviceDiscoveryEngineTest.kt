package com.example.domain.network

import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepDeviceDiscoveryEngineTest {

    @Test
    fun `detects multiple hidden APs sharing Ubiquiti NanoStation MAC behind non-WDS bridge`() {
        val nanoMac = "DC:9F:DB:11:22:33" // Ubiquiti OUI
        val bundle = RawRouterDiscoveryBundle(
            neighborRows = emptyList(), // Non-WDS NanoStation hides downstream APs from /ip/neighbor/print
            arpRows = listOf(
                mapOf(
                    "address" to "10.0.0.30",
                    "mac-address" to nanoMac,
                    "interface" to "ether2-south",
                    "dynamic" to "true",
                    "complete" to "true",
                    "status" to "reachable"
                ),
                mapOf(
                    "address" to "10.0.0.31",
                    "mac-address" to nanoMac,
                    "interface" to "ether2-south",
                    "dynamic" to "true",
                    "complete" to "true",
                    "status" to "reachable"
                ),
                mapOf(
                    "address" to "10.0.0.32",
                    "mac-address" to nanoMac,
                    "interface" to "ether2-south",
                    "dynamic" to "false",
                    "complete" to "true",
                    "comment" to "AP-شارع-المدرسة"
                )
            ),
            dhcpLeaseRows = listOf(
                mapOf(
                    "address" to "10.0.0.31",
                    "mac-address" to nanoMac,
                    "host-name" to "TL-WA801ND-School",
                    "status" to "bound",
                    "dynamic" to "false"
                )
            ),
            ipAddressRows = listOf(
                mapOf("address" to "10.0.0.1/24", "interface" to "bridge-mgmt")
            ),
            routerCpuLoad = 14
        )

        val snapshot = DeepDeviceDiscoveryEngine.correlate(
            bundle = bundle,
            registeredDevices = emptyList()
        )

        assertEquals(3, snapshot.candidates.size)
        assertEquals(3, snapshot.hiddenBehindNanoCount)
        assertEquals(3, snapshot.infraCandidateCount)
        assertEquals(0, snapshot.subscriberFilteredCount)
        assertTrue(snapshot.routerSelfIps.contains("10.0.0.1"))
        assertTrue(snapshot.routerSubnets.contains("10.0.0.0/24"))

        // All 3 IPs MUST remain separate candidates (never collapsed by MAC!)
        val ips = snapshot.candidates.map { it.ipAddress }.toSet()
        assertEquals(setOf("10.0.0.30", "10.0.0.31", "10.0.0.32"), ips)

        snapshot.candidates.forEach { candidate ->
            assertTrue("Expected behind non-WDS bridge for ${candidate.ipAddress}", candidate.isBehindNonWdsBridge)
            assertEquals(3, candidate.sharedBridgeMacCount)
            assertTrue(candidate.isInfrastructureLikely)
            assertFalse(candidate.isHotspotSubscriber)
            assertEquals("ether2-south", candidate.interfaceName)
        }

        val c31 = snapshot.candidates.first { it.ipAddress == "10.0.0.31" }
        assertEquals("TL-WA801ND-School", c31.suggestedName)
        assertTrue(DiscoverySourceType.ARP in c31.sources)
        assertTrue(DiscoverySourceType.DHCP_LEASE in c31.sources)

        val c32 = snapshot.candidates.first { it.ipAddress == "10.0.0.32" }
        assertEquals("AP-شارع-المدرسة", c32.suggestedName)
        val preFilled = c32.toPreFilledNetworkDevice()
        assertEquals("ether2-south", preFilled.interfaceName)
        assertTrue(preFilled.notes.contains("خلف رابط نانو بدون WDS"))
    }

    @Test
    fun `isolates active hotspot subscribers while keeping bypassed infrastructure and neighbors`() {
        val bundle = RawRouterDiscoveryBundle(
            neighborRows = listOf(
                mapOf(
                    "address" to "10.10.1.10",
                    "mac-address" to "48:8F:5A:AA:BB:CC",
                    "interface" to "ether1-core",
                    "identity" to "CRS326-Tower1",
                    "platform" to "MikroTik",
                    "board" to "CRS326-24G-2S+"
                )
            ),
            arpRows = listOf(
                // Regular subscriber phone on Hotspot
                mapOf(
                    "address" to "10.50.0.120",
                    "mac-address" to "AA:BB:CC:DD:EE:01",
                    "interface" to "bridge-hotspot",
                    "dynamic" to "true",
                    "status" to "reachable"
                ),
                // Bypassed AP IP in same hotspot range
                mapOf(
                    "address" to "10.50.0.5",
                    "mac-address" to "00:15:6D:11:22:33",
                    "interface" to "bridge-hotspot",
                    "dynamic" to "true",
                    "status" to "reachable"
                )
            ),
            hotspotBindingRows = listOf(
                mapOf(
                    "address" to "10.50.0.5",
                    "mac-address" to "00:15:6D:11:22:33",
                    "type" to "bypassed",
                    "comment" to "AP-الحي-الشرقي"
                )
            ),
            hotspotActiveRows = listOf(
                mapOf(
                    "address" to "10.50.0.120",
                    "mac-address" to "AA:BB:CC:DD:EE:01",
                    "user" to "88776655"
                )
            ),
            ipAddressRows = listOf(
                mapOf("address" to "10.10.1.1/24", "interface" to "bridge-mgmt"),
                mapOf("address" to "10.50.0.1/24", "interface" to "bridge-hotspot")
            ),
            pingResponsiveIps = setOf("10.10.1.25")
        )

        val registered = listOf(
            NetworkDevice(id = "reg-1", name = "سويتش البرج 1", ipAddress = "10.10.1.10")
        )

        val snapshot = DeepDeviceDiscoveryEngine.correlate(
            bundle = bundle,
            registeredDevices = registered
        )

        // Router own IPs appear in liveOccupancyByIp as isRouterSelfIp = true, NOT in candidates
        assertNotNull(snapshot.liveOccupancyByIp["10.10.1.1"])
        assertTrue(snapshot.liveOccupancyByIp["10.10.1.1"]!!.isRouterSelfIp)
        assertTrue(snapshot.candidates.none { it.ipAddress == "10.10.1.1" })

        // Active subscriber phone is strictly marked as subscriber & NOT infrastructure
        val subscriber = snapshot.candidates.first { it.ipAddress == "10.50.0.120" }
        assertTrue(subscriber.isHotspotSubscriber)
        assertFalse(subscriber.isInfrastructureLikely)

        // Bypassed AP is infrastructure
        val bypassedAp = snapshot.candidates.first { it.ipAddress == "10.50.0.5" }
        assertTrue(bypassedAp.isInfrastructureLikely)
        assertFalse(bypassedAp.isHotspotSubscriber)
        assertTrue(DiscoverySourceType.HOTSPOT_BYPASS in bypassedAp.sources)
        assertEquals(DeviceVendorProtocol.UBIQUITI_AIROS, bypassedAp.inferredProtocol)

        // Registered neighbor is marked already registered
        val switchCandidate = snapshot.candidates.first { it.ipAddress == "10.10.1.10" }
        assertTrue(switchCandidate.isAlreadyRegistered)
        assertEquals("سويتش البرج 1", switchCandidate.registeredDeviceName)

        // Ping-sweep responsive management IP appears as infrastructure
        val pingCandidate = snapshot.candidates.first { it.ipAddress == "10.10.1.25" }
        assertTrue(DiscoverySourceType.PING_SWEEP in pingCandidate.sources)
        assertTrue(pingCandidate.isInfrastructureLikely)

        assertEquals(3, snapshot.infraCandidateCount)
        assertEquals(1, snapshot.subscriberFilteredCount)
    }
}
