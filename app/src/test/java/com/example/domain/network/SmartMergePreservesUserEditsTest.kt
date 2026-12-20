package com.example.domain.network

import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartMergePreservesUserEditsTest {

    @Test
    fun `smartMerge matches by MAC when IP changes without creating duplicate and preserves userEditedFields`() {
        val localDevice = NetworkDevice(
            id = "dev-north-1",
            name = "برج الشمال - سكتور 5G الرئيسي",
            ipAddress = "10.10.1.21",
            macAddress = "DC:9F:DB:11:22:33",
            towerLocation = "برج الشمال - عمود 2",
            notes = "مربوط بكيبل Cat6",
            model = "Rocket Prism 5AC",
            credentials = "admin_isp",
            password = "SuperSecretPassword!99",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            deviceType = DeviceType.ACCESS_POINT,
            managementPort = 22,
            webManagementPort = 443,
            uplinkPort = "ether3",
            wirelessInterface = "ath0",
            frequency = "5 GHz",
            userEditedFields = setOf(
                DeviceIdentityResolver.FIELD_NAME,
                DeviceIdentityResolver.FIELD_TOWER_LOCATION,
                DeviceIdentityResolver.FIELD_NOTES,
                DeviceIdentityResolver.FIELD_PASSWORD,
                DeviceIdentityResolver.FIELD_WIRELESS_INTERFACE
            ),
            updatedAtEpochMs = 1_760_000_200_000L
        )

        val incomingSameMacChangedIp = NetworkDevice(
            id = "auto-discovered-999",
            name = "UBNT",
            ipAddress = "10.10.1.77",
            macAddress = "dc-9f-db-11-22-33",
            towerLocation = "",
            notes = "",
            model = "AirOS",
            credentials = "ubnt",
            password = "",
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            deviceType = DeviceType.ACCESS_POINT,
            uplinkPort = "ether3-vlan10",
            wirelessInterface = "",
            status = DeviceStatus.ONLINE,
            updatedAtEpochMs = 1_760_000_100_000L
        )

        val report = DeviceBackupMerger.smartMerge(
            existing = listOf(localDevice),
            incoming = listOf(incomingSameMacChangedIp),
            replaceExisting = false
        )

        assertEquals("Must NOT create duplicate device on MAC match", 1, report.mergedDevices.size)
        val merged = report.mergedDevices.first()
        assertEquals("dev-north-1", merged.id)
        assertEquals("برج الشمال - سكتور 5G الرئيسي", merged.name)
        assertEquals("برج الشمال - عمود 2", merged.towerLocation)
        assertEquals("مربوط بكيبل Cat6", merged.notes)
        assertEquals("admin_isp", merged.credentials)
        assertEquals("SuperSecretPassword!99", merged.password)
        assertEquals(DeviceVendorProtocol.UBIQUITI_AIROS, merged.vendor)
        assertEquals("ath0", merged.wirelessInterface)
        assertEquals(443, merged.webManagementPort)
        assertTrue(merged.userEditedFields.contains(DeviceIdentityResolver.FIELD_NAME))
    }

    @Test
    fun `mergeLiveTelemetryPreservingUserEdits updates live status and IP without clobbering user fields`() {
        val existing = NetworkDevice(
            id = "sec-east-2",
            name = "برج الشرق - قطاع 2",
            ipAddress = "10.20.2.15",
            macAddress = "78:8A:20:44:55:66",
            towerLocation = "سطح مبنى الإدارة",
            notes = "زاوية 120 درجة",
            model = "PowerBeam 5AC",
            credentials = "ubnt_ops",
            password = "KeepMyPassword123",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            wirelessInterface = "ath0",
            status = DeviceStatus.UNCHECKED,
            userEditedFields = setOf(
                DeviceIdentityResolver.FIELD_NAME,
                DeviceIdentityResolver.FIELD_TOWER_LOCATION,
                DeviceIdentityResolver.FIELD_NOTES
            ),
            updatedAtEpochMs = 1_760_000_000_000L
        )

        val updated = DeviceIdentityResolver.mergeLiveTelemetryPreservingUserEdits(
            existing = existing,
            liveStatus = DeviceStatus.ONLINE,
            livePingLatencyMs = 2.4,
            liveLastCheckedTime = "14:35:00",
            liveIpAddress = "10.20.2.99",
            liveMacAddress = "78-8a-20-44-55-66",
            liveUplinkPort = "ether2",
            liveModel = "GenericNeighborModel",
            allowIpUpdate = true,
            nowEpochMs = 1_760_000_500_000L
        )

        assertEquals(DeviceStatus.ONLINE, updated.status)
        assertEquals(2.4, updated.pingLatencyMs ?: 0.0, 0.001)
        assertEquals("14:35:00", updated.lastCheckedTime)
        assertEquals("10.20.2.99", updated.ipAddress)
        assertEquals("ether2", updated.uplinkPort)

        // All user-authored fields remain completely intact
        assertEquals("برج الشرق - قطاع 2", updated.name)
        assertEquals("سطح مبنى الإدارة", updated.towerLocation)
        assertEquals("زاوية 120 درجة", updated.notes)
        assertEquals("PowerBeam 5AC", updated.model)
        assertEquals("ubnt_ops", updated.credentials)
        assertEquals("KeepMyPassword123", updated.password)
        assertEquals(DeviceVendorProtocol.UBIQUITI_AIROS, updated.vendor)
        assertEquals("ath0", updated.wirelessInterface)
    }
}
