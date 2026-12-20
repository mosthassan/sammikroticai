package com.example.domain.network

import com.example.data.network.NetworkDevice
import com.example.data.network.RouterNeighborDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceIdentityResolverTest {

    @Test
    fun `normalizeFullMac and normalizeMacCompact unify colon hyphen and case formats`() {
        assertEquals("AA:BB:CC:DD:EE:FF", DeviceIdentityResolver.normalizeFullMac("aa-bb-cc-dd-ee-ff"))
        assertEquals("AA:BB:CC:DD:EE:FF", DeviceIdentityResolver.normalizeFullMac(" AA:bb:CC:dd:EE:ff "))
        assertEquals("aabbccddeeff", DeviceIdentityResolver.normalizeMacCompact("AA:BB:CC:DD:EE:FF"))
        assertEquals("aabbccddeeff", DeviceIdentityResolver.normalizeMacCompact("aa-bb-cc-dd-ee-ff"))
        assertEquals("aabbccddeeff", DeviceIdentityResolver.normalizeMacCompact("aabb.ccdd.eeff"))
    }

    @Test
    fun `normalizeFullMac rejects zero broadcast and partial MACs`() {
        assertEquals("", DeviceIdentityResolver.normalizeFullMac("00:00:00:00:00:00"))
        assertEquals("", DeviceIdentityResolver.normalizeFullMac("FF:FF:FF:FF:FF:FF"))
        assertEquals("", DeviceIdentityResolver.normalizeFullMac("ff-ff-ff-ff-ff-ff"))
        assertEquals("", DeviceIdentityResolver.normalizeFullMac("AA:BB:CC"))
        assertEquals("", DeviceIdentityResolver.normalizeFullMac(""))
        assertEquals("", DeviceIdentityResolver.normalizeFullMac(null))
    }

    @Test
    fun `stableCloudKey prefers compact lowercase MAC and falls back to sanitized device id`() {
        val withMac = NetworkDevice(
            id = "dev-uuid-123",
            name = "Sector A",
            ipAddress = "10.10.1.5",
            macAddress = "DC:9F:DB:11:22:33"
        )
        assertEquals("dc9fdb112233", DeviceIdentityResolver.stableCloudKey(withMac))

        val withoutMac = NetworkDevice(
            id = "dev/legacy 99",
            name = "Legacy AP",
            ipAddress = "10.10.1.6",
            macAddress = ""
        )
        assertEquals("dev_legacy_99", DeviceIdentityResolver.stableCloudKey(withoutMac))
    }

    @Test
    fun `findMatch prioritizes MAC over IP over ID`() {
        val devByMac = NetworkDevice(
            id = "id-1",
            name = "Tower North Sector 1",
            ipAddress = "10.10.1.10",
            macAddress = "DC:9F:DB:AA:BB:CC"
        )
        val devByIpNoMac = NetworkDevice(
            id = "id-2",
            name = "Legacy Device",
            ipAddress = "10.10.1.20",
            macAddress = ""
        )
        val devByIdOnly = NetworkDevice(
            id = "id-3",
            name = "No IP Device",
            ipAddress = "",
            macAddress = ""
        )
        val existing = listOf(devByMac, devByIpNoMac, devByIdOnly)

        // Same MAC with different IP & hyphen formatting must still match devByMac
        val incomingChangedIp = NetworkDevice(
            id = "other-id",
            name = "ubnt-default",
            ipAddress = "10.10.1.99",
            macAddress = "dc-9f-db-aa-bb-cc"
        )
        val macMatch = DeviceIdentityResolver.findMatch(incomingChangedIp, existing)
        assertEquals("id-1", macMatch?.id)

        // Different valid MAC on the same IP must NOT falsely match devByMac
        val incomingDifferentMacSameIp = NetworkDevice(
            id = "other-id-2",
            name = "Replaced Hardware",
            ipAddress = "10.10.1.10",
            macAddress = "11:22:33:44:55:66"
        )
        assertNull(DeviceIdentityResolver.findMatch(incomingDifferentMacSameIp, existing))

        // No MAC on existing -> falls back to IP match
        val incomingWithIp = NetworkDevice(
            id = "other-id-3",
            name = "Discovered",
            ipAddress = "10.10.1.20",
            macAddress = "AA:11:22:33:44:55"
        )
        assertEquals("id-2", DeviceIdentityResolver.findMatch(incomingWithIp, existing)?.id)

        // No MAC, no IP -> falls back to ID
        val incomingById = NetworkDevice(
            id = "id-3",
            name = "Updated Name",
            ipAddress = "",
            macAddress = ""
        )
        assertEquals("id-3", DeviceIdentityResolver.findMatch(incomingById, existing)?.id)
    }

    @Test
    fun `findMatchForNeighbor matches by MAC across IP change and falls back to IP when MAC absent`() {
        val existing = listOf(
            NetworkDevice(
                id = "sec-1",
                name = "برج الشرق - سكتور 1",
                ipAddress = "10.20.0.11",
                macAddress = "78:8A:20:AA:BB:CC"
            ),
            NetworkDevice(
                id = "sec-2",
                name = "برج الغرب - قديم",
                ipAddress = "10.20.0.12",
                macAddress = ""
            )
        )

        val neighborByMac = RouterNeighborDevice(
            id = "n1",
            identity = "RocketM5",
            ipAddress = "10.20.0.99",
            macAddress = "78-8a-20-aa-bb-cc",
            interfaceName = "ether3",
            platform = "Ubiquiti",
            board = "RocketM5",
            uptime = "1d",
            version = "6.3.6"
        )
        val matched1 = DeviceIdentityResolver.findMatchForNeighbor(neighborByMac, existing)
        assertNotNull(matched1)
        assertEquals("sec-1", matched1?.id)

        val neighborByIp = RouterNeighborDevice(
            id = "n2",
            identity = "LiteBeam",
            ipAddress = "10.20.0.12",
            macAddress = "00:00:00:00:00:00",
            interfaceName = "ether4",
            platform = "Ubiquiti",
            board = "LiteBeam",
            uptime = "2d",
            version = "8.7.1"
        )
        val matched2 = DeviceIdentityResolver.findMatchForNeighbor(neighborByIp, existing)
        assertNotNull(matched2)
        assertEquals("sec-2", matched2?.id)
    }
}
