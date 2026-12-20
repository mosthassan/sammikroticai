package com.example.wifi

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.DeviceSaveResult
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterNeighborDevice
import com.example.domain.network.DeepDeviceDiscoveryEngine
import com.example.domain.network.RawRouterDiscoveryBundle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportNeighborSplitsUplinkTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `importFromNeighbor splits comma uplink port leaves wirelessInterface empty and drops bridge-LAN fallback`() = runTest {
        val repo = NetworkRepository(app)
        repo.overwriteAllDevices(emptyList())

        val neighborWithComma = RouterNeighborDevice(
            id = "nbr-1",
            identity = "PowerBeam-East",
            ipAddress = "10.20.30.15",
            macAddress = "DC:9F:DB:11:22:33",
            interfaceName = "ether9,bridge-LAN",
            platform = "Ubiquiti",
            version = "XW.v6.3.6",
            board = "PowerBeam M5 400",
            uptime = "1d2h"
        )
        val res1 = repo.importFromNeighbor(neighborWithComma)
        assertTrue(res1 is DeviceSaveResult.Success)

        val neighborBlankIface = RouterNeighborDevice(
            id = "nbr-2",
            identity = "Sector-West",
            ipAddress = "10.20.30.16",
            macAddress = "4C:5E:0C:44:55:66",
            interfaceName = "",
            platform = "MikroTik",
            version = "7.15",
            board = "NetMetal 5",
            uptime = "3d4h"
        )
        val res2 = repo.importFromNeighbor(neighborBlankIface)
        assertTrue(res2 is DeviceSaveResult.Success)

        val imported1 = repo.devices.value.first { it.ipAddress == "10.20.30.15" }
        assertEquals("ether9", imported1.uplinkPort)
        assertEquals("", imported1.wirelessInterface)
        assertEquals("ether9", imported1.interfaceName)

        val imported2 = repo.devices.value.first { it.ipAddress == "10.20.30.16" }
        assertEquals("", imported2.uplinkPort)
        assertEquals("", imported2.wirelessInterface)
        assertEquals("", imported2.interfaceName)
    }

    @Test
    fun `DeepDeviceDiscoveryEngine splits comma uplink port and omits bridge-LAN default`() {
        val snapshot = DeepDeviceDiscoveryEngine.correlate(
            bundle = RawRouterDiscoveryBundle(
                neighborRows = listOf(
                    mapOf(
                        "address" to "10.10.2.20",
                        "mac-address" to "DC:9F:DB:AA:BB:CC",
                        "interface" to "ether9,bridge-LAN",
                        "identity" to "PBE-North",
                        "platform" to "Ubiquiti",
                        "board" to "PowerBeam M5"
                    ),
                    mapOf(
                        "address" to "10.10.2.21",
                        "mac-address" to "4C:5E:0C:AA:BB:DD",
                        "interface" to "",
                        "identity" to "AP-BlankPort",
                        "platform" to "MikroTik"
                    )
                )
            ),
            registeredDevices = emptyList()
        )

        val pbe = snapshot.candidates.first { it.ipAddress == "10.10.2.20" }
        assertEquals("ether9", pbe.interfaceName)

        val blankPort = snapshot.candidates.first { it.ipAddress == "10.10.2.21" }
        assertEquals("", blankPort.interfaceName)
    }
}
