package com.example.domain.network

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.NetworkRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoadDevicesCorruptEntryTest {

    private lateinit var app: Application
    private lateinit var repository: NetworkRepository

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        repository = NetworkRepository(app)
        repository.resetForNewTenant()
        cleanupCorruptFiles()
    }

    @After
    fun tearDown() {
        repository.resetForNewTenant()
        cleanupCorruptFiles()
    }

    private fun cleanupCorruptFiles() {
        app.filesDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("network_devices.json.corrupt-")) {
                file.delete()
            }
        }
    }

    @Test
    fun `loadDevices skips corrupt entries and preserves valid devices plus backs up corrupt source file`() {
        val devicesFile = File(app.filesDir, "network_devices.json")
        val mixedJson = """
            [
              {
                "id": "valid-1",
                "name": "سكتور الشمال",
                "ipAddress": "10.10.1.11",
                "deviceType": "ACCESS_POINT",
                "vendor": "UBIQUITI_AIROS",
                "status": "ONLINE"
              },
              "NOT_A_JSON_OBJECT_CORRUPT_ENTRY",
              {
                "id": "corrupt-empty",
                "name": "",
                "ipAddress": "",
                "macAddress": ""
              },
              {
                "id": "valid-2",
                "name": "سكتور الجنوب",
                "ipAddress": "10.10.1.12",
                "deviceType": "STATION",
                "vendor": "MIKROTIK_ROUTEROS",
                "status": "UNCHECKED"
              }
            ]
        """.trimIndent()
        devicesFile.writeText(mixedJson, StandardCharsets.UTF_8)

        val loaded = repository.reloadDevicesFromDiskForTest()

        assertEquals(2, loaded.size)
        assertTrue(loaded.any { it.id == "valid-1" && it.name == "سكتور الشمال" })
        assertTrue(loaded.any { it.id == "valid-2" && it.name == "سكتور الجنوب" })

        val corruptBackups = app.filesDir.listFiles()?.filter {
            it.name.startsWith("network_devices.json.corrupt-")
        }.orEmpty()
        assertTrue("Corrupt source JSON must be backed up to .corrupt-<ts>", corruptBackups.isNotEmpty())
    }

    @Test
    fun `loadDevices backs up completely malformed JSON to corrupt file and returns empty list safely`() {
        val devicesFile = File(app.filesDir, "network_devices.json")
        val brokenRaw = "{ broken truncated json [[["
        devicesFile.writeText(brokenRaw, StandardCharsets.UTF_8)

        val loaded = repository.reloadDevicesFromDiskForTest()

        assertTrue(loaded.isEmpty())
        val corruptBackups = app.filesDir.listFiles()?.filter {
            it.name.startsWith("network_devices.json.corrupt-")
        }.orEmpty()
        assertEquals(1, corruptBackups.size)
        assertEquals(brokenRaw, corruptBackups.first().readText(StandardCharsets.UTF_8))
    }
}
