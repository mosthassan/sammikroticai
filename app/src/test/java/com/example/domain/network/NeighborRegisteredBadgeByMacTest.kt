package com.example.domain.network

import com.example.data.network.NetworkDevice
import com.example.data.network.RouterNeighborDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeighborRegisteredBadgeByMacTest {

    @Test
    fun `annotateNeighbors marks neighbor as registered via normalized MAC even when IP changed`() {
        val registered = listOf(
            NetworkDevice(
                id = "reg-1",
                name = "برج السوق - سكتور 1",
                ipAddress = "10.20.1.10",
                macAddress = "DC:9F:DB:AA:BB:CC"
            ),
            NetworkDevice(
                id = "reg-2",
                name = "سويتش بدون ماك",
                ipAddress = "10.20.1.20",
                macAddress = ""
            )
        )

        val neighbors = listOf(
            RouterNeighborDevice(
                id = "n-mac-match",
                identity = "UBNT",
                ipAddress = "10.20.1.99", // DHCP changed IP
                macAddress = "dc-9f-db-aa-bb-cc", // Different formatting
                interfaceName = "ether2",
                platform = "Ubiquiti",
                board = "RocketM5",
                uptime = "1d",
                version = "6.3.6"
            ),
            RouterNeighborDevice(
                id = "n-ip-fallback",
                identity = "CRS-Switch",
                ipAddress = "10.20.1.20",
                macAddress = "",
                interfaceName = "ether3",
                platform = "MikroTik",
                board = "CRS326",
                uptime = "5d",
                version = "7.14"
            ),
            RouterNeighborDevice(
                id = "n-new",
                identity = "BrandNewAP",
                ipAddress = "10.20.1.55",
                macAddress = "11:22:33:44:55:66",
                interfaceName = "ether4",
                platform = "MikroTik",
                board = "LHG5",
                uptime = "12h",
                version = "6.49"
            )
        )

        val annotated = NetworkDeviceCatalog.annotateNeighbors(neighbors, registered)
        assertEquals(3, annotated.size)

        assertTrue(annotated[0].isRegistered)
        assertEquals("reg-1", annotated[0].registeredDevice?.id)
        assertEquals("برج السوق - سكتور 1", annotated[0].registeredDevice?.name)

        assertTrue(annotated[1].isRegistered)
        assertEquals("reg-2", annotated[1].registeredDevice?.id)

        assertFalse(annotated[2].isRegistered)
        assertNull(annotated[2].registeredDevice)
    }
}
