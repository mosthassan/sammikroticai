package com.example.domain.network

import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceBackupMergerTest {

    @Test
    fun `export v2 roundtrip preserves all metadata and excludes plaintext passwords`() {
        val original = listOf(
            NetworkDevice(
                id = "dev-1",
                name = "سكتور برج الشمال",
                ipAddress = "10.10.1.25",
                deviceType = DeviceType.ACCESS_POINT,
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                model = "NanoStation M5",
                managementPort = 80,
                webManagementPort = 8080,
                subnet = "10.10.1.0/24",
                macAddress = "DC:9F:DB:AA:BB:CC",
                towerLocation = "البرج الشمالي - السطح",
                frequency = "5580 MHz",
                channelWidth = "20 MHz",
                interfaceName = "ether3-north-vlan",
                status = DeviceStatus.ONLINE,
                source = "يدوي",
                notes = "مركب على ماسورة 4 متر",
                credentials = "ubnt",
                password = "TOP_SECRET_PASSWORD_123"
            )
        )

        val json = DeviceBackupMerger.exportBackupJson(original, networkName = "شبكة طلقة نت")
        assertFalse("Exported backup MUST NOT leak plaintext password", json.contains("TOP_SECRET_PASSWORD_123"))
        assertTrue(json.contains("\"version\": 2"))
        assertTrue(json.contains("MIKROTIK_DEVICE_BACKUP"))

        val parsed = DeviceBackupMerger.parseBackupJson(json)
        assertEquals("شبكة طلقة نت", parsed.networkName)
        assertEquals(2, parsed.formatVersion)
        assertEquals(1, parsed.devices.size)
        assertEquals(0, parsed.invalidCount)

        val restored = parsed.devices.first()
        assertEquals("سكتور برج الشمال", restored.name)
        assertEquals("10.10.1.25", restored.ipAddress)
        assertEquals(DeviceType.ACCESS_POINT, restored.deviceType)
        assertEquals(DeviceVendorProtocol.UBIQUITI_AIROS, restored.vendor)
        assertEquals("NanoStation M5", restored.model)
        assertEquals(80, restored.managementPort)
        assertEquals(8080, restored.webManagementPort)
        assertEquals("10.10.1.0/24", restored.subnet)
        assertEquals("DC:9F:DB:AA:BB:CC", restored.macAddress)
        assertEquals("البرج الشمالي - السطح", restored.towerLocation)
        assertEquals("ether3-north-vlan", restored.interfaceName)
        assertEquals("5580 MHz", restored.frequency)
        assertEquals("20 MHz", restored.channelWidth)
        assertEquals("مركب على ماسورة 4 متر", restored.notes)
        assertEquals("", restored.password)
    }

    @Test
    fun `parse legacy multi-version Arabic and English aliases ignores null strings and deduplicates intra-file IPs`() {
        val legacyJson = """
            {
              "format": "MIKROTIK_DEVICE_BACKUP",
              "version": 1,
              "networkName": "شبكة طلقة نت",
              "devices": [
                {
                  "name": "مرسل المسجد",
                  "ip": "10.0.0.15",
                  "type": "مرسل",
                  "locationArea": "حارة المسجد",
                  "port": "ether2",
                  "mac": "dc-9f-db-11-22-33",
                  "notes": null,
                  "model": "null"
                },
                {
                  "title": "مرسل المسجد مكرر",
                  "address": "10.0.0.15",
                  "comment": "تغطية الشارع الرئيسي",
                  "model": "NanoStation M5"
                },
                {
                  "الاسم": "لاقط السوق القديم",
                  "العنوان": "10.0.0.16",
                  "النوع": "لاقط",
                  "المكان": "عمارة السوق",
                  "المنفذ": "ether4-vlan20"
                },
                {
                  "name": "جهاز بآي بي تالف",
                  "ipAddress": "999.999.1.1"
                }
              ]
            }
        """.trimIndent()

        val parsed = DeviceBackupMerger.parseBackupJson(legacyJson)
        assertEquals("شبكة طلقة نت", parsed.networkName)
        assertEquals(2, parsed.devices.size)
        assertEquals(1, parsed.duplicateInFileCount)
        assertEquals(1, parsed.invalidCount)

        val d1 = parsed.devices.first { it.ipAddress == "10.0.0.15" }
        assertEquals("مرسل المسجد", d1.name)
        assertEquals(DeviceType.ACCESS_POINT, d1.deviceType)
        assertEquals("حارة المسجد", d1.towerLocation)
        assertEquals("ether2", d1.interfaceName)
        assertEquals("DC:9F:DB:11:22:33", d1.macAddress)
        assertEquals("تغطية الشارع الرئيسي", d1.notes)
        assertEquals("NanoStation M5", d1.model)
        assertEquals(DeviceVendorProtocol.UBIQUITI_AIROS, d1.vendor)

        val d2 = parsed.devices.first { it.ipAddress == "10.0.0.16" }
        assertEquals("لاقط السوق القديم", d2.name)
        assertEquals(DeviceType.STATION, d2.deviceType)
        assertEquals("عمارة السوق", d2.towerLocation)
        assertEquals("ether4-vlan20", d2.interfaceName)
    }

    @Test
    fun `smartMerge enriches blank fields without overwriting customized user data and skips exact duplicates`() {
        val existing = listOf(
            NetworkDevice(
                id = "existing-1",
                name = "أكسس بيت أحمد (مخصص)",
                ipAddress = "10.10.1.30",
                deviceType = DeviceType.ACCESS_POINT,
                vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
                model = "MikroTik RouterBOARD",
                macAddress = "",
                towerLocation = "شارع التحرير - مبنى 5",
                interfaceName = "bridge-LAN",
                notes = ""
            ),
            NetworkDevice(
                id = "existing-2",
                name = "سويتش البرج الرئيسي",
                ipAddress = "10.10.1.31",
                deviceType = DeviceType.SWITCH,
                vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
                model = "CRS326-24G-2S+",
                macAddress = "48:8F:5A:01:02:03",
                towerLocation = "البرج الرئيسي - غرفة السيرفر",
                interfaceName = "sfp-sfpplus1",
                notes = "الربط المركزي"
            )
        )

        val incoming = listOf(
            // Matching IP 10.10.1.30 -> should ONLY fill blank mac/notes and default interface/model, NEVER overwrite name/location
            NetworkDevice(
                id = "inc-1",
                name = "اسم قديم من النسخة",
                ipAddress = "10.10.1.30",
                deviceType = DeviceType.ACCESS_POINT,
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                model = "NanoStation Loco M2",
                macAddress = "DC:9F:DB:55:66:77",
                towerLocation = "موقع قديم",
                interfaceName = "ether5-south",
                notes = "ملاحظة من النسخة الاحتياطية"
            ),
            // Exact duplicate IP 10.10.1.31 with no missing fields to enrich -> skipped
            NetworkDevice(
                id = "inc-2",
                name = "اسم مختلف",
                ipAddress = "10.10.1.31",
                deviceType = DeviceType.SWITCH,
                model = "CRS326",
                macAddress = "48:8F:5A:01:02:03",
                towerLocation = "موقع آخر",
                interfaceName = "ether1",
                notes = "ملاحظة أخرى"
            ),
            // Brand new IP -> added
            NetworkDevice(
                id = "inc-3",
                name = "باوربيم التل",
                ipAddress = "10.10.1.40",
                deviceType = DeviceType.ANTENNA,
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                model = "PowerBeam 5AC",
                towerLocation = "التل الغربي",
                interfaceName = "ether2-west"
            )
        )

        val result = DeviceBackupMerger.smartMerge(existing = existing, incoming = incoming)

        assertEquals(3, result.mergedDevices.size)
        assertEquals(1, result.addedCount)
        assertEquals(1, result.enrichedCount)
        assertEquals(1, result.skippedDuplicateCount)
        assertEquals(0, result.invalidCount)

        val d30 = result.mergedDevices.first { it.ipAddress == "10.10.1.30" }
        assertEquals("أكسس بيت أحمد (مخصص)", d30.name)
        assertEquals("شارع التحرير - مبنى 5", d30.towerLocation)
        assertEquals("DC:9F:DB:55:66:77", d30.macAddress)
        assertEquals("ether5-south", d30.interfaceName)
        assertEquals("NanoStation Loco M2", d30.model)
        assertEquals(DeviceVendorProtocol.UBIQUITI_AIROS, d30.vendor)
        assertEquals("ملاحظة من النسخة الاحتياطية", d30.notes)

        val d31 = result.mergedDevices.first { it.ipAddress == "10.10.1.31" }
        assertEquals("سويتش البرج الرئيسي", d31.name)
        assertEquals("البرج الرئيسي - غرفة السيرفر", d31.towerLocation)
        assertEquals("sfp-sfpplus1", d31.interfaceName)

        assertNotNull(result.mergedDevices.firstOrNull { it.ipAddress == "10.10.1.40" })
        assertTrue(result.toArabicSummary().contains("إضافة 1 جديد"))
        assertTrue(result.toArabicSummary().contains("إكمال حقول 1 جهاز"))
    }

    @Test
    fun `smartMerge matches by ID first when IP is edited without creating duplicate entries`() {
        val localUpdated = NetworkDevice(
            id = "dev-uuid-100",
            name = "سكتور البرج المحدث",
            ipAddress = "10.10.2.88",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            towerLocation = "برج الجنوب",
            interfaceName = "ether4",
            password = "LocalEncryptedSecret!",
            updatedAtEpochMs = 20_000L
        )
        val staleCloud = NetworkDevice(
            id = "dev-uuid-100",
            name = "سكتور البرج القديم",
            ipAddress = "10.10.2.10",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            towerLocation = "برج قديم",
            interfaceName = "ether1",
            password = "",
            updatedAtEpochMs = 10_000L
        )

        val resultKeepLocal = DeviceBackupMerger.smartMerge(
            existing = listOf(localUpdated),
            incoming = listOf(staleCloud)
        )
        assertEquals(1, resultKeepLocal.mergedDevices.size)
        val kept = resultKeepLocal.mergedDevices.first()
        assertEquals("dev-uuid-100", kept.id)
        assertEquals("10.10.2.88", kept.ipAddress)
        assertEquals("سكتور البرج المحدث", kept.name)
        assertEquals("LocalEncryptedSecret!", kept.password)

        val newerRemote = staleCloud.copy(
            name = "سكتور من السحابة",
            ipAddress = "10.10.2.99",
            towerLocation = "برج الشمال",
            updatedAtEpochMs = 30_000L
        )
        val resultTakeNewer = DeviceBackupMerger.smartMerge(
            existing = listOf(localUpdated),
            incoming = listOf(newerRemote)
        )
        assertEquals(1, resultTakeNewer.mergedDevices.size)
        val updated = resultTakeNewer.mergedDevices.first()
        assertEquals("dev-uuid-100", updated.id)
        assertEquals("10.10.2.99", updated.ipAddress)
        assertEquals("سكتور من السحابة", updated.name)
        assertEquals("برج الشمال", updated.towerLocation)
        // Must NEVER wipe local password when remote has blank secret
        assertEquals("LocalEncryptedSecret!", updated.password)
    }

    @Test
    fun `smartMerge excludes deleted devices recorded in deletedTombstones`() {
        val localRemaining = NetworkDevice(
            id = "dev-keep",
            name = "سكتور نشط",
            ipAddress = "10.10.1.5",
            updatedAtEpochMs = 5_000L
        )
        val deletedFromCloud = NetworkDevice(
            id = "dev-deleted-yesterday",
            name = "جهاز محذوف محلياً",
            ipAddress = "10.10.1.66",
            updatedAtEpochMs = 4_000L
        )
        val tombstones = mapOf("dev-deleted-yesterday" to 10_000L)

        val result = DeviceBackupMerger.smartMerge(
            existing = listOf(localRemaining, deletedFromCloud),
            incoming = listOf(deletedFromCloud, localRemaining),
            deletedTombstones = tombstones
        )
        assertEquals(1, result.mergedDevices.size)
        assertEquals("dev-keep", result.mergedDevices.first().id)
        assertTrue(result.deletedCount >= 1)
    }
}
