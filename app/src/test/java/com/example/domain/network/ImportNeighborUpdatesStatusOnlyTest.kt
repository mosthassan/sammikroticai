package com.example.domain.network

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.DeviceSaveResult
import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterNeighborDevice
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportNeighborUpdatesStatusOnlyTest {

    private lateinit var app: Application
    private lateinit var repository: NetworkRepository

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        repository = NetworkRepository(app)
        repository.resetForNewTenant()
    }

    @After
    fun tearDown() {
        repository.resetForNewTenant()
    }

    @Test
    fun `importFromNeighbor matches existing device by MAC across IP change and updates live status without overwriting user edits`() = runBlocking {
        val original = NetworkDevice(
            id = "dev-registered-01",
            name = "سكتور برج الشمال المخصص",
            ipAddress = "10.10.1.15",
            macAddress = "DC:9F:DB:AA:11:22",
            towerLocation = "برج الشمال - ارتفاع 25م",
            notes = "ملاحظة فنية خاصة بالمستخدم",
            model = "Rocket M5 Titanium",
            credentials = "admin_tower",
            password = "MyTowerSecret#2026",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            deviceType = DeviceType.ACCESS_POINT,
            wirelessInterface = "ath0",
            status = DeviceStatus.UNCHECKED,
            userEditedFields = setOf(
                DeviceIdentityResolver.FIELD_NAME,
                DeviceIdentityResolver.FIELD_TOWER_LOCATION,
                DeviceIdentityResolver.FIELD_NOTES,
                DeviceIdentityResolver.FIELD_PASSWORD
            )
        )
        assertTrue(repository.addOrUpdateDevice(original) is DeviceSaveResult.Success)
        assertEquals(1, repository.getAllDevices().size)

        // Router neighbor reports same MAC (different formatting) with a new DHCP IP
        val discoveredNeighbor = RouterNeighborDevice(
            id = "nbr-1",
            identity = "UBNT-Factory-Name",
            ipAddress = "10.10.1.88",
            macAddress = "dc-9f-db-aa-11-22",
            interfaceName = "ether4",
            platform = "MikroTik",
            board = "GenericBoard",
            uptime = "3d",
            version = "6.49.10"
        )

        val result = repository.importFromNeighbor(discoveredNeighbor)
        assertTrue("Expected smart merge Success instead of IpConflict/Error, got: $result", result is DeviceSaveResult.Success)

        val allDevices = repository.getAllDevices()
        assertEquals("Must NOT create a duplicate device record", 1, allDevices.size)

        val updated = allDevices.first()
        assertEquals("dev-registered-01", updated.id)
        assertEquals(DeviceStatus.ONLINE, updated.status)
        assertEquals("10.10.1.88", updated.ipAddress)
        assertEquals("ether4", updated.uplinkPort)

        // All user-authored fields must remain untouched
        assertEquals("سكتور برج الشمال المخصص", updated.name)
        assertEquals("برج الشمال - ارتفاع 25م", updated.towerLocation)
        assertEquals("ملاحظة فنية خاصة بالمستخدم", updated.notes)
        assertEquals("Rocket M5 Titanium", updated.model)
        assertEquals("admin_tower", updated.credentials)
        assertEquals("MyTowerSecret#2026", updated.password)
        assertEquals(DeviceVendorProtocol.UBIQUITI_AIROS, updated.vendor)
        assertEquals("ath0", updated.wirelessInterface)
    }
}
