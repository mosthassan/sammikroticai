package com.example.wifi

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AppUserRole
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.wifi.RfMath
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.SpectrumScanSource
import com.example.domain.wifi.SectorBandCompat
import com.example.ui.wifi.ChannelApplyUiState
import com.example.ui.wifi.WifiSpectrumViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class SectorPickerFiltersByBandTest {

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
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `5 GHz sector is excluded for 2442 MHz 2_4 GHz channel while 2_4 GHz and dual-band sectors remain compatible`() {
        val powerBeam5g = NetworkDevice(
            id = "sec-5g",
            name = "PowerBeam M5",
            ipAddress = "10.10.1.11",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            model = "PowerBeam M5",
            frequency = "5500 MHz"
        )
        val rocket24g = NetworkDevice(
            id = "sec-24g",
            name = "Rocket M2",
            ipAddress = "10.10.1.12",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            model = "Rocket M2",
            frequency = "2437 MHz"
        )
        val hapAcDual = NetworkDevice(
            id = "sec-dual",
            name = "hAP ac2 Lobby",
            ipAddress = "10.10.1.13",
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            model = "MikroTik hAP ac2"
        )

        val targetBand24 = RfMath.frequencyToBand(2442)
        assertEquals(WifiBand.BAND_2_4_GHZ, targetBand24)

        val allSectors = listOf(powerBeam5g, rocket24g, hapAcDual)
        val filteredFor24 = allSectors.filter { SectorBandCompat.supports(it, targetBand24) }

        assertFalse("5 GHz PowerBeam must NOT be supported for 2442 MHz", SectorBandCompat.supports(powerBeam5g, targetBand24))
        assertTrue(SectorBandCompat.supports(rocket24g, targetBand24))
        assertTrue(SectorBandCompat.supports(hapAcDual, targetBand24))
        assertEquals(listOf("sec-24g", "sec-dual"), filteredFor24.map { it.id })
    }

    @Test
    fun `selectSectorFromPicker blocks incompatible 5 GHz sector with localized error`() = runTest {
        val powerBeam5g = NetworkDevice(
            id = "sec-5g-block",
            name = "PowerBeam M5",
            ipAddress = "10.10.1.14",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            model = "PowerBeam M5",
            frequency = "5500 MHz"
        )

        val vm = WifiSpectrumViewModel(app)
        vm.setScanSource(SpectrumScanSource.LOCAL_PHONE)
        vm.requestApplyChannel(channel = 7, frequencyMhz = 2442)
        vm.selectSectorFromPicker(powerBeam5g)

        val state = vm.uiState.value
        assertNull(state.pendingApplyConfirm)
        assertNull(state.showSectorPickerForApply)
        assertTrue(state.channelApplyState is ChannelApplyUiState.Error)
        assertTrue((state.channelApplyState as ChannelApplyUiState.Error).messageArabic.contains("لا يطابق نطاق الجهاز"))
    }
}
