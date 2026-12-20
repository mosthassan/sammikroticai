package com.example.wifi

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AppUserRole
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterConnectionProfile
import com.example.data.wifi.EvaluationReadiness
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.RemoteNoiseFloorSnapshot
import com.example.data.wifi.remote.RemoteScanIntensity
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteSpectrumResult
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApplyChannelRoutingTest {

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
    fun `REMOTE_DEVICE with scanned device opens direct confirm dialog without sector picker`() = runTest {
        val powerBeam = NetworkDevice(
            id = "pbe-direct",
            name = "PowerBeam M5 North",
            ipAddress = "10.10.1.80",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            model = "PowerBeam M5",
            frequency = "5500 MHz",
            uplinkPort = "ether9",
            wirelessInterface = "ath0"
        )
        NetworkRepository.getInstance(app).overwriteAllDevices(listOf(powerBeam))

        val target = RemoteScanTarget.fromNetworkDevice(powerBeam)
        RemoteSpectrumSessionCache.put(
            RemoteSpectrumResult(
                targetId = target.id,
                band = WifiBand.BAND_5_GHZ,
                accessPoints = emptyList(),
                noiseFloor = RemoteNoiseFloorSnapshot(
                    deviceName = target.displayName,
                    vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                    interfaceName = "ath0",
                    band = WifiBand.BAND_5_GHZ,
                    noiseFloorDbm = -95,
                    currentChannel = 100,
                    currentFrequencyMhz = 5500,
                    channelWidthMhz = 20,
                    transportPath = com.example.data.wifi.remote.RemoteScanTransportPath.DIRECT_LAN_HTTP,
                    readiness = EvaluationReadiness.READY_FULL_SCAN
                ),
                detectedInterfaces = listOf("ath0"),
                readiness = EvaluationReadiness.READY_FULL_SCAN,
                scanIntensity = RemoteScanIntensity.SAFE_PASSIVE
            )
        )

        val vm = WifiSpectrumViewModel(app)
        vm.setScanSource(SpectrumScanSource.REMOTE_DEVICE)
        vm.selectRemoteTarget(target)

        vm.requestApplyChannel(channel = 149, frequencyMhz = 5745)

        val state = vm.uiState.value
        assertNull("Sector picker must NOT open in REMOTE_DEVICE mode", state.showSectorPickerForApply)
        assertNotNull("Direct confirmation dialog must open immediately", state.pendingApplyConfirm)
        assertEquals(powerBeam.id, state.pendingApplyConfirm!!.device.id)
        assertEquals(5500, state.pendingApplyConfirm!!.currentFrequencyMhz)
        assertEquals(5745, state.pendingApplyConfirm!!.frequencyMhz)
        assertEquals("ath0", state.pendingApplyConfirm!!.wirelessInterface)
    }

    @Test
    fun `REMOTE_DEVICE with main router profile routes directly to confirmation without sector picker`() = runTest {
        val profile = RouterConnectionProfile(
            id = "main-rt-1",
            name = "Main CCR Router",
            host = "192.168.88.1",
            apiPort = 8728,
            username = "admin",
            password = "secret"
        )
        val mainTarget = RemoteScanTarget.fromMainRouterProfile(profile)

        val vm = WifiSpectrumViewModel(app)
        vm.setScanSource(SpectrumScanSource.REMOTE_DEVICE)
        vm.selectRemoteTarget(mainTarget)

        vm.requestApplyChannel(channel = 36, frequencyMhz = 5180)

        val state = vm.uiState.value
        assertNull("Sector picker must NOT open for main router profile", state.showSectorPickerForApply)
        assertNotNull(state.pendingApplyConfirm)
        assertTrue(state.pendingApplyConfirm!!.isMainRouter)
        assertEquals("192.168.88.1", state.pendingApplyConfirm!!.device.ipAddress)
    }

    @Test
    fun `LOCAL_PHONE mode opens sector picker instead of direct confirmation`() = runTest {
        val vm = WifiSpectrumViewModel(app)
        vm.setScanSource(SpectrumScanSource.LOCAL_PHONE)

        vm.requestApplyChannel(channel = 6, frequencyMhz = 2437)

        val state = vm.uiState.value
        assertNull(state.pendingApplyConfirm)
        assertEquals(6 to 2437, state.showSectorPickerForApply)
    }
}
