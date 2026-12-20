package com.example.wifi

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AppUserRole
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteSpectrumSessionCache
import com.example.data.wifi.remote.SpectrumScanSource
import com.example.ui.wifi.WifiSpectrumViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BandAutoSelectForPowerBeamM5Test {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var app: Application

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("user_role", AppUserRole.NETWORK_OWNER.name)
            .commit()
        RemoteSpectrumSessionCache.clearAll()
    }

    @After
    fun tearDown() {
        RemoteSpectrumSessionCache.clearAll()
        Dispatchers.resetMain()
    }

    @Test
    fun `selecting PowerBeam M5 auto-selects 5 GHz locks out 2_4 GHz and keeps availableRemoteInterfaces unpolluted`() = runTest {
        val powerBeam = NetworkDevice(
            id = "pbe-m5-1",
            name = "PowerBeam M5 East",
            ipAddress = "10.10.1.70",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            model = "PowerBeam M5 400",
            uplinkPort = "ether9",
            wirelessInterface = ""
        )
        NetworkRepository.getInstance(app).overwriteAllDevices(listOf(powerBeam))

        val vm = WifiSpectrumViewModel(app)
        assertEquals(WifiBand.BAND_2_4_GHZ, vm.uiState.value.selectedBand)

        vm.setScanSource(SpectrumScanSource.REMOTE_DEVICE)
        val target = RemoteScanTarget.fromNetworkDevice(powerBeam)
        vm.selectRemoteTarget(target)

        val state = vm.uiState.value
        assertEquals(WifiBand.BAND_5_GHZ, state.selectedBand)
        assertEquals(setOf(WifiBand.BAND_5_GHZ), state.supportedBandsForSelectedTarget)
        assertTrue(
            "Unverified preferredInterface must not be injected into availableRemoteInterfaces before scan",
            state.availableRemoteInterfaces.isEmpty()
        )

        // Attempting to switch to unsupported 2.4 GHz band must be blocked for PowerBeam M5
        vm.setSelectedBand(WifiBand.BAND_2_4_GHZ)
        assertEquals(WifiBand.BAND_5_GHZ, vm.uiState.value.selectedBand)
    }
}
