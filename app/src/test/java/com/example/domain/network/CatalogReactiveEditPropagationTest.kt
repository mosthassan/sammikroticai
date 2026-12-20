package com.example.domain.network

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.DeviceSaveResult
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterConnectionProfile
import com.example.data.wifi.WifiBand
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
class CatalogReactiveEditPropagationTest {

    private lateinit var app: Application
    private lateinit var repository: NetworkRepository
    private lateinit var catalog: NetworkDeviceCatalog

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        repository = NetworkRepository(app)
        repository.resetForNewTenant()
        catalog = NetworkDeviceCatalog(repository)
    }

    @After
    fun tearDown() {
        repository.resetForNewTenant()
    }

    @Test
    fun `editing a device in NetworkRepository propagates immediately through NetworkDeviceCatalog flows`() = runBlocking {
        val initial = NetworkDevice(
            id = "cat-ap-1",
            name = "سكتور 5G قديم",
            ipAddress = "10.10.5.10",
            macAddress = "DC:9F:DB:55:66:77",
            model = "PowerBeam M5",
            credentials = "ubnt",
            password = "old_password",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            deviceType = DeviceType.ACCESS_POINT,
            wirelessInterface = "ath0",
            frequency = "5 GHz"
        )
        assertTrue(repository.addOrUpdateDevice(initial) is DeviceSaveResult.Success)

        val activeRouterFlow = MutableStateFlow<RouterConnectionProfile?>(null)
        val allRoutersFlow = MutableStateFlow<List<RouterConnectionProfile>>(emptyList())

        val sectors5GInitial = catalog.sectorsFor(WifiBand.BAND_5_GHZ).first()
        assertEquals(1, sectors5GInitial.size)
        assertEquals("سكتور 5G قديم", sectors5GInitial.first().name)
        assertTrue(catalog.sectorsFor(WifiBand.BAND_2_4_GHZ).first().isEmpty())

        val initialTargets = catalog.remoteScanTargets(activeRouterFlow, allRoutersFlow).first()
        assertEquals(1, initialTargets.size)
        assertEquals("10.10.5.10", initialTargets.first().ipAddress)
        assertEquals("old_password", initialTargets.first().resolveCredentialPassword())

        // Edit device in repository (name, IP, password, wirelessInterface)
        val edited = initial.copy(
            name = "سكتور 5G بعد التحديث",
            ipAddress = "10.10.5.99",
            password = "new_password_99",
            wirelessInterface = "ath1"
        )
        assertTrue(repository.addOrUpdateDevice(edited) is DeviceSaveResult.Success)

        val updatedTargets = catalog.remoteScanTargets(activeRouterFlow, allRoutersFlow).first()
        assertEquals(1, updatedTargets.size)
        val target = updatedTargets.first()
        assertEquals("cat-ap-1", target.sourceDevice?.id)
        assertEquals("سكتور 5G بعد التحديث", target.displayName)
        assertEquals("10.10.5.99", target.ipAddress)
        assertEquals("new_password_99", target.resolveCredentialPassword())
        assertEquals("ath1", target.preferredInterface)

        val lookedUp = catalog.deviceById("cat-ap-1").first()
        assertEquals("سكتور 5G بعد التحديث", lookedUp?.name)
    }
}
