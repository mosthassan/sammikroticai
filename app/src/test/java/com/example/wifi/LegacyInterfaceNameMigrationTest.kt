package com.example.wifi

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.NetworkRepository
import com.example.domain.network.DeviceBackupMerger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LegacyInterfaceNameMigrationTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `loadDevices migrates legacy interfaceName with comma to uplinkPort and keeps valid wirelessInterface`() {
        val file = File(app.filesDir, "network_devices.json")
        val arr = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("id", "dev-wired")
                    put("name", "PowerBeam M5")
                    put("ipAddress", "10.10.1.30")
                    put("interfaceName", "ether9,bridge-LAN")
                }
            )
            put(
                JSONObject().apply {
                    put("id", "dev-wireless")
                    put("name", "Sector-5G")
                    put("ipAddress", "10.10.1.31")
                    put("interfaceName", "ath0")
                }
            )
        }
        file.writeText(arr.toString(2))

        val repo = NetworkRepository(app)
        val wired = repo.devices.value.first { it.id == "dev-wired" }
        assertEquals("ether9", wired.uplinkPort)
        assertEquals("", wired.wirelessInterface)

        val wireless = repo.devices.value.first { it.id == "dev-wireless" }
        assertEquals("", wireless.uplinkPort)
        assertEquals("ath0", wireless.wirelessInterface)
    }

    @Test
    fun `parseCloudDeviceMap and DeviceBackupMerger migrate legacy interfaceName cleanly and round-trip v2 fields`() {
        val cloudWired = NetworkRepository.parseCloudDeviceMap(
            mapOf(
                "id" to "cloud-1",
                "name" to "Ubnt Tower",
                "ipAddress" to "10.10.1.40",
                "interfaceName" to "ether9,bridge-LAN"
            )
        )
        assertNotNull(cloudWired)
        assertEquals("ether9", cloudWired!!.uplinkPort)
        assertEquals("", cloudWired.wirelessInterface)

        val legacyBackupJson = """
            {
              "format": "MIKROTIK_DEVICE_BACKUP",
              "version": 1,
              "devices": [
                {
                  "id": "v1-dev",
                  "name": "Legacy AP",
                  "ipAddress": "10.10.1.41",
                  "interfaceName": "ether5,bridge-LAN"
                },
                {
                  "id": "v1-wifi",
                  "name": "Radio AP",
                  "ipAddress": "10.10.1.42",
                  "interfaceName": "wlan1"
                }
              ]
            }
        """.trimIndent()

        val parsed = DeviceBackupMerger.parseBackupJson(legacyBackupJson)
        val v1Dev = parsed.devices.first { it.id == "v1-dev" }
        assertEquals("ether5", v1Dev.uplinkPort)
        assertEquals("", v1Dev.wirelessInterface)

        val v1Wifi = parsed.devices.first { it.id == "v1-wifi" }
        assertEquals("", v1Wifi.uplinkPort)
        assertEquals("wlan1", v1Wifi.wirelessInterface)

        // Export as v2 and verify lossless round-trip of separated fields
        val v2Export = DeviceBackupMerger.exportBackupJson(
            listOf(v1Dev.copy(wirelessInterface = "ath0")),
            networkName = "TestNet"
        )
        val reParsed = DeviceBackupMerger.parseBackupJson(v2Export)
        assertEquals(2, reParsed.formatVersion)
        val roundTripped = reParsed.devices.first()
        assertEquals("ether5", roundTripped.uplinkPort)
        assertEquals("ath0", roundTripped.wirelessInterface)
    }
}
