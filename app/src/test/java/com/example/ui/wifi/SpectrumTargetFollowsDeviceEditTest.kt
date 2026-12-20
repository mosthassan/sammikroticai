package com.example.ui.wifi

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.DeviceSaveResult
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.util.LicenseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpectrumTargetFollowsDeviceEditTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var app: Application
    private lateinit var repo: NetworkRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        LicenseManager.getInstance(app).activateTemporaryReceiptAccess()
        repo = NetworkRepository.getInstance(app)
        repo.resetForNewTenant()
    }

    @After
    fun tearDown() {
        repo.resetForNewTenant()
        LicenseManager.getInstance(app).deactivateLicense()
        Dispatchers.resetMain()
    }

    @Test
    fun `WifiSpectrumViewModel reacts immediately when selected target device is edited in NetworkRepository`() = runBlocking {
        val original = NetworkDevice(
            id = "spec-dev-01",
            name = "سكتور برج المدينة",
            ipAddress = "10.44.1.10",
            macAddress = "DC:9F:DB:88:77:66",
            model = "Rocket Prism 5AC",
            credentials = "ubnt",
            password = "InitialPassword1",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            deviceType = DeviceType.ACCESS_POINT,
            uplinkPort = "ether5",
            wirelessInterface = "ath0",
            frequency = "5 GHz"
        )
        assertTrue(repo.addOrUpdateDevice(original) is DeviceSaveResult.Success)

        val vm = WifiSpectrumViewModel(app)
        // Select by stable device ID (Phase 4 ID-based navigation contract)
        vm.selectRemoteTargetByDeviceId("spec-dev-01", switchToRemoteMode = true)

        withTimeout(3_000L) {
            while (vm.uiState.value.selectedRemoteTarget?.sourceDevice?.id != "spec-dev-01") {
                delay(20L)
            }
        }
        assertEquals("سكتور برج المدينة", vm.uiState.value.selectedRemoteTarget?.displayName)
        assertEquals("10.44.1.10", vm.uiState.value.selectedRemoteTarget?.ipAddress)
        assertEquals("InitialPassword1", vm.uiState.value.selectedRemoteTarget?.resolveCredentialPassword())
        assertEquals("ath0", vm.uiState.value.selectedRemoteTarget?.preferredInterface)

        // Edit the device directly in NetworkRepository WITHOUT reopening or manually calling refreshSectors()
        val edited = original.copy(
            name = "سكتور برج المدينة المحدّث",
            ipAddress = "10.44.1.77",
            password = "UpdatedPassword2!",
            wirelessInterface = "ath1"
        )
        assertTrue(repo.addOrUpdateDevice(edited) is DeviceSaveResult.Success)

        withTimeout(3_000L) {
            while (vm.uiState.value.selectedRemoteTarget?.ipAddress != "10.44.1.77") {
                delay(20L)
            }
        }

        val currentTarget = vm.uiState.value.selectedRemoteTarget
        assertNotNull(currentTarget)
        assertEquals("spec-dev-01", currentTarget?.sourceDevice?.id)
        assertEquals("سكتور برج المدينة المحدّث", currentTarget?.displayName)
        assertEquals("10.44.1.77", currentTarget?.ipAddress)
        assertEquals("UpdatedPassword2!", currentTarget?.resolveCredentialPassword())
        assertEquals("ath1", currentTarget?.preferredInterface)
    }
}
