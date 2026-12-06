package com.example.domain.network

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AppUserRole
import com.example.data.network.DeviceSaveResult
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.ui.wifi.WifiSpectrumViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceSyncAndReactiveSpectrumTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var app: Application
    private lateinit var repository: NetworkRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("user_role", AppUserRole.NETWORK_OWNER.name)
            .commit()
        repository = NetworkRepository.getInstance(app)
        repository.resetForNewTenant()
    }

    @After
    fun tearDown() {
        repository.resetForNewTenant()
        Dispatchers.resetMain()
    }

    @Test
    fun `NetworkRepository getInstance returns shared singleton instance across callers`() {
        val refA = NetworkRepository.getInstance(app)
        val refB = NetworkRepository.getInstance(app.applicationContext)
        assertSame(refA, refB)
        assertSame(repository, refA)
    }

    @Test
    fun `deleteDevice records tombstone and pending sync and prevents old cloud resurrection`() = runBlocking {
        val device = NetworkDevice(
            id = "dev-tombstone-1",
            name = "سكتور قديم",
            ipAddress = "10.20.1.50",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            credentials = "ubnt",
            password = "MySecretApPassword",
            updatedAtEpochMs = 1_000L
        )
        assertTrue(repository.addOrUpdateDevice(device) is DeviceSaveResult.Success)
        assertTrue(repository.hasPendingCloudSync())

        repository.deleteDevice(device.id)
        assertTrue(repository.getAllDevices().isEmpty())
        assertTrue(repository.getDeletedTombstones().containsKey(device.id))
        assertTrue(repository.hasPendingCloudSync())

        // Old cloud snapshot tries to restore the deleted device -> must be blocked by tombstone
        val report = repository.mergeDevicesFromCloud(
            remoteDevices = listOf(device.copy(updatedAtEpochMs = 500L)),
            remoteDeletedTombstones = emptyMap()
        )
        assertEquals(0, report.mergedDevices.size)
        assertTrue(repository.getAllDevices().isEmpty())
    }

    @Test
    fun `mergeDevicesFromCloud preserves newer local edit and local password while ignoring blank cloud defaults`() = runBlocking {
        val now = System.currentTimeMillis()
        val localDevice = NetworkDevice(
            id = "dev-merge-1",
            name = "نقطة برج النور (محلي أحدث)",
            ipAddress = "10.30.1.77",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            towerLocation = "السطح الغربي",
            interfaceName = "ether5",
            credentials = "admin_local",
            password = "SecretLocalPassword!",
            updatedAtEpochMs = now + 5_000L
        )
        assertTrue(repository.addOrUpdateDevice(localDevice) is DeviceSaveResult.Success)

        // Older cloud snapshot with different IP and empty optional fields -> local must win cleanly
        val staleCloud = NetworkDevice(
            id = "dev-merge-1",
            name = "اسم سحابي أقدم",
            ipAddress = "10.30.1.10",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            towerLocation = "",
            interfaceName = "",
            credentials = "",
            password = "",
            updatedAtEpochMs = now - 60_000L
        )
        repository.mergeDevicesFromCloud(listOf(staleCloud))

        val stored = repository.getAllDevices().firstOrNull { it.id == "dev-merge-1" }
        assertNotNull(stored)
        assertEquals("نقطة برج النور (محلي أحدث)", stored?.name)
        assertEquals("10.30.1.77", stored?.ipAddress)
        assertEquals("السطح الغربي", stored?.towerLocation)
        assertEquals("ether5", stored?.interfaceName)
        assertEquals("SecretLocalPassword!", stored?.password)

        // Ensure cloud parser does not force hardcoded fallback strings when cloud fields are blank
        val parsed = NetworkRepository.parseCloudDeviceMap(
            mapOf(
                "id" to "cloud-clean-1",
                "name" to "AP Clean",
                "ipAddress" to "10.30.1.88"
            )
        )
        assertNotNull(parsed)
        assertEquals("", parsed?.towerLocation)
        assertEquals("", parsed?.interfaceName)
        assertEquals("", parsed?.subnet)
        assertEquals("", parsed?.model)
        assertEquals("", parsed?.credentials)
        assertFalse(parsed?.towerLocation == "البرج الرئيسي")
    }

    @Test
    fun `WifiSpectrumViewModel updates remoteTargets and selectedRemoteTarget immediately on device edits`() = runBlocking {
        val initialAp = NetworkDevice(
            id = "ap-live-sync-1",
            name = "سيكتور الشمال",
            ipAddress = "10.40.1.20",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            towerLocation = "البرج 1",
            credentials = "ubnt",
            password = "Pass123!",
            updatedAtEpochMs = 1_000L
        )
        assertTrue(repository.addOrUpdateDevice(initialAp) is DeviceSaveResult.Success)

        val vm = WifiSpectrumViewModel(app)
        assertEquals("10.40.1.20", vm.uiState.value.selectedRemoteTarget?.ipAddress)
        assertEquals("سيكتور الشمال", vm.uiState.value.selectedRemoteTarget?.displayName)

        // Edit device from another screen (directly through shared singleton repository) -> ViewModel reflects changes instantly
        val edited = initialAp.copy(
            name = "سيكتور الشمال المحدث",
            ipAddress = "10.40.1.99",
            towerLocation = "البرج 2",
            updatedAtEpochMs = System.currentTimeMillis()
        )
        assertTrue(repository.addOrUpdateDevice(edited) is DeviceSaveResult.Success)

        val currentTargets = vm.uiState.value.remoteTargets
        assertEquals(1, currentTargets.count { it.id == "dev_ap-live-sync-1" && it.sourceDevice?.id == "ap-live-sync-1" })
        assertEquals("سيكتور الشمال المحدث", vm.uiState.value.selectedRemoteTarget?.displayName)
        assertEquals("10.40.1.99", vm.uiState.value.selectedRemoteTarget?.ipAddress)
        assertEquals("البرج 2", vm.uiState.value.selectedRemoteTarget?.towerLocation)

        // And Quick Edit through ViewModel also keeps target reactive
        val quickEdited = edited.copy(name = "سيكتور تعديل سريع", ipAddress = "10.40.1.105")
        assertTrue(vm.saveEditedRemoteDevice(quickEdited) is DeviceSaveResult.Success)
        assertEquals("سيكتور تعديل سريع", vm.uiState.value.selectedRemoteTarget?.displayName)
        assertEquals("10.40.1.105", vm.uiState.value.selectedRemoteTarget?.ipAddress)
    }
}
