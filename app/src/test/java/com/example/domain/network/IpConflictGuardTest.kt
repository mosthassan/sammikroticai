package com.example.domain.network

import com.example.data.network.NetworkDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IpConflictGuardTest {

    private val registered = listOf(
        NetworkDevice(id = "d1", name = "سكتور 1", ipAddress = "10.0.0.2"),
        NetworkDevice(id = "d2", name = "سكتور 2", ipAddress = "10.0.0.3")
    )

    private val liveOccupancy = mapOf(
        "10.0.0.1" to LiveRouterIpOccupancy(
            ipAddress = "10.0.0.1",
            vendorName = "MikroTik",
            interfaceName = "bridge-mgmt",
            hostName = "الراوتر الرئيسي",
            sources = setOf(DiscoverySourceType.ROUTER_SELF),
            isRouterSelfIp = true
        ),
        "10.0.0.4" to LiveRouterIpOccupancy(
            ipAddress = "10.0.0.4",
            macAddress = "DC:9F:DB:AA:BB:CC",
            vendorName = "Ubiquiti",
            interfaceName = "ether3",
            hostName = "Nano-North",
            sources = setOf(DiscoverySourceType.ARP, DiscoverySourceType.DHCP_LEASE),
            isRouterSelfIp = false
        )
    )

    @Test
    fun `checkIp enforces hard conflict on registered devices and allows editing same device`() {
        val conflict = IpConflictGuard.checkIp(
            ip = "10.0.0.2",
            excludeDeviceId = null,
            registeredDevices = registered,
            liveOccupancy = liveOccupancy
        )
        assertTrue(conflict is IpCheckOutcome.RegisteredConflict)
        assertEquals("سكتور 1", (conflict as IpCheckOutcome.RegisteredConflict).device.name)

        // Editing the same device keeps its own IP valid
        val selfEdit = IpConflictGuard.checkIp(
            ip = "10.0.0.2",
            excludeDeviceId = "d1",
            registeredDevices = registered,
            liveOccupancy = liveOccupancy
        )
        assertEquals(IpCheckOutcome.Available, selfEdit)
    }

    @Test
    fun `checkIp flags router self IP and live router occupied IP accurately`() {
        val routerSelf = IpConflictGuard.checkIp(
            ip = "10.0.0.1",
            excludeDeviceId = null,
            registeredDevices = registered,
            liveOccupancy = liveOccupancy
        )
        assertTrue(routerSelf is IpCheckOutcome.LiveRouterOccupied)
        assertTrue((routerSelf as IpCheckOutcome.LiveRouterOccupied).occupancy.isRouterSelfIp)

        val arpOccupied = IpConflictGuard.checkIp(
            ip = "10.0.0.4",
            excludeDeviceId = null,
            registeredDevices = registered,
            liveOccupancy = liveOccupancy
        )
        assertTrue(arpOccupied is IpCheckOutcome.LiveRouterOccupied)
        assertFalse((arpOccupied as IpCheckOutcome.LiveRouterOccupied).occupancy.isRouterSelfIp)
        assertTrue(arpOccupied.occupancy.buildArabicDescription().contains("Nano-North"))

        val free = IpConflictGuard.checkIp(
            ip = "10.0.0.5",
            excludeDeviceId = null,
            registeredDevices = registered,
            liveOccupancy = liveOccupancy
        )
        assertEquals(IpCheckOutcome.Available, free)

        assertEquals(IpCheckOutcome.InvalidFormat, IpConflictGuard.checkIp("10.0.0.999", null, registered))
        assertEquals(IpCheckOutcome.Empty, IpConflictGuard.checkIp("   ", null, registered))
    }

    @Test
    fun `suggestNextFreeIp skips gateway registered devices and live router tables`() {
        val suggested = IpConflictGuard.suggestNextFreeIp(
            subnetCidr = "10.0.0.0/24",
            registeredDevices = registered,
            liveOccupancy = liveOccupancy
        )
        // .1 is router/gateway, .2 & .3 are registered, .4 is in live ARP -> first free is .5
        assertEquals("10.0.0.5", suggested)

        // Small /30 where .1 is gateway and .2 is registered -> no free host left
        val exhausted = IpConflictGuard.suggestNextFreeIp(
            subnetCidr = "10.0.0.0/30",
            registeredDevices = registered,
            liveOccupancy = liveOccupancy
        )
        assertNull(exhausted)
    }

    @Test
    fun `enumerateCidrHosts caps at 254 hosts and excludes router IPs`() {
        val slash24 = IpConflictGuard.enumerateCidrHosts(
            subnetCidr = "10.10.1.0/24",
            maxHosts = 254,
            excludeIps = setOf("10.10.1.1")
        )
        assertEquals(253, slash24.size)
        assertFalse(slash24.contains("10.10.1.1"))
        assertEquals("10.10.1.2", slash24.first())
        assertEquals("10.10.1.254", slash24.last())

        val slash16Capped = IpConflictGuard.enumerateCidrHosts(
            subnetCidr = "10.20.0.0/16",
            maxHosts = 500
        )
        assertEquals(254, slash16Capped.size)
        assertEquals("10.0.0.0/24", IpConflictGuard.toCanonicalSubnetCidr("10.0.0.1/24"))
    }
}
