package com.example.domain.network

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.DeviceSaveResult
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.domain.subscription.SubscriptionLimits
import com.example.util.LicenseManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetworkRepositoryRestoreTest {

    private lateinit var app: Application
    private lateinit var repository: NetworkRepository

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        val lm = LicenseManager.getInstance(app)
        lm.deactivateLicense()
        assertFalse("Test requires Free (non-Pro) account", lm.isPro())
        repository = NetworkRepository.getInstance(app)
        repository.resetForNewTenant()
    }

    @After
    fun tearDown() {
        repository.resetForNewTenant()
        LicenseManager.getInstance(app).deactivateLicense()
    }

    private fun buildDevices(count: Int, prefix: String = "dev"): List<NetworkDevice> {
        return (1..count).map { idx ->
            NetworkDevice(
                id = "$prefix-$idx",
                name = "سكتور رقم $idx",
                ipAddress = "10.20.1.$idx",
                deviceType = DeviceType.ACCESS_POINT,
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                towerLocation = "البرج $idx",
                updatedAtEpochMs = 1_760_000_000_000L + idx
            )
        }
    }

    @Test
    fun `free account restores all 10 cloud devices without clipping to FREE_MAX_DEVICES`() = runBlocking {
        val cloudDevices = buildDevices(10, prefix = "cloud")

        val mergeResult = repository.mergeDevicesFromCloud(cloudDevices)

        assertEquals(10, mergeResult.mergedDevices.size)
        assertEquals(10, repository.getAllDevices().size)
        assertTrue(
            "Free restore must exceed FREE_MAX_DEVICES (${SubscriptionLimits.FREE_MAX_DEVICES})",
            repository.getAllDevices().size > SubscriptionLimits.FREE_MAX_DEVICES
        )
    }

    @Test
    fun `free account imports all 10 JSON devices without clipping while addOrUpdateDevice still enforces Free limit`() = runBlocking {
        val backupDevices = buildDevices(10, prefix = "json")
        val json = DeviceBackupMerger.exportBackupJson(backupDevices, networkName = "شبكة الاختبار")

        val report = repository.importDevicesFromJsonWithReport(json, replaceExisting = false)
        assertEquals(10, report.mergedDevices.size)
        assertEquals(10, repository.getAllDevices().size)

        // Creating a NEW device on Free tier must still be blocked by FREE_MAX_DEVICES
        val extraNew = NetworkDevice(
            id = "new-11",
            name = "جهاز جديد إضافي",
            ipAddress = "10.20.1.99",
            deviceType = DeviceType.ACCESS_POINT
        )
        val createResult = repository.addOrUpdateDevice(extraNew)
        assertTrue("Creating a new device above Free limit must return LimitReached", createResult is DeviceSaveResult.LimitReached)
        assertEquals(10, repository.getAllDevices().size)

        // Updating an EXISTING restored device must remain allowed
        val editedExisting = repository.getAllDevices().first().copy(name = "سكتور معدّل")
        val editResult = repository.addOrUpdateDevice(editedExisting)
        assertTrue("Editing an existing device must succeed", editResult is DeviceSaveResult.Success)
    }

    @Test
    fun `overwriteAllDevices and insertAll set pending cloud sync flag when devices actually change`() = runBlocking {
        assertFalse(repository.hasPendingCloudSync())

        val initial = buildDevices(2, prefix = "ov")
        repository.overwriteAllDevices(initial, stampMissingTimestamp = false)
        assertTrue("overwriteAllDevices must mark pending sync on actual change", repository.hasPendingCloudSync())

        // Clear flag via external sync marker, then overwrite with identical list -> stays false
        repository.markCloudSyncedFromExternalPush()
        assertFalse(repository.hasPendingCloudSync())

        repository.overwriteAllDevices(initial, stampMissingTimestamp = false)
        assertFalse("Unchanged overwriteAllDevices must not set pending flag unnecessarily", repository.hasPendingCloudSync())

        // insertAll with a new device -> must set pending flag
        val additional = buildDevices(1, prefix = "ins").map { it.copy(ipAddress = "10.20.2.50") }
        repository.insertAll(additional)
        assertEquals(3, repository.getAllDevices().size)
        assertTrue("insertAll must mark pending sync on actual change", repository.hasPendingCloudSync())
    }
}
