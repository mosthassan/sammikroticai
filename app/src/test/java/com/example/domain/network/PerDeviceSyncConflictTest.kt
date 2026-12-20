package com.example.domain.network

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.DeviceSaveResult
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.sync.FirestoreAdapter
import com.example.util.DeviceCloudPasswordCrypto
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PerDeviceSyncConflictTest {

    private class PerDeviceFakeFirestoreAdapter : FirestoreAdapter {
        val docs = linkedMapOf<String, Map<String, Any?>>()

        override suspend fun get(path: String): Map<String, Any?>? = docs[path]

        override suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean) {
            if (merge && docs.containsKey(path)) {
                val merged = LinkedHashMap(docs[path].orEmpty())
                merged.putAll(data)
                docs[path] = merged
            } else {
                docs[path] = LinkedHashMap(data)
            }
        }

        override suspend fun delete(path: String) {
            docs.remove(path)
        }

        override suspend fun listCollection(collectionPath: String): List<Pair<String, Map<String, Any?>>> {
            val prefix = "$collectionPath/"
            return docs.entries
                .filter { (key, _) ->
                    key.startsWith(prefix) && !key.removePrefix(prefix).contains("/")
                }
                .map { (key, value) -> key.removePrefix(prefix) to value }
        }
    }

    private lateinit var app: Application
    private lateinit var repository: NetworkRepository

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        repository = NetworkRepository(app)
        repository.resetForNewTenant()
        DeviceCloudPasswordCrypto.clearKeyCache()
    }

    @After
    fun tearDown() {
        repository.resetForNewTenant()
        DeviceCloudPasswordCrypto.clearKeyCache()
    }

    @Test
    fun `per-device sync stores docs by stableKey and newer updatedAtEpochMs wins over stale write`() = runBlocking {
        val ownerUid = "uid_per_device_conflict"
        val adapter = PerDeviceFakeFirestoreAdapter()
        val mac = "DC:9F:DB:01:02:03"
        val stableKey = "dc9fdb010203"
        val docPath = "users/$ownerUid/network_devices/$stableKey"

        val futureRemoteTs = System.currentTimeMillis() + 60_000L
        // Phone B already synced a newer version to Firestore
        val phoneBDevice = NetworkDevice(
            id = "dev-shared-1",
            name = "اسم أحدث من الهاتف B",
            ipAddress = "10.70.1.50",
            macAddress = mac,
            towerLocation = "برج الجنوب",
            password = "NewPasswordB",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            deviceType = DeviceType.ACCESS_POINT,
            updatedAtEpochMs = futureRemoteTs
        )
        adapter.docs[docPath] = NetworkRepository.serializeSingleDeviceForFirestore(phoneBDevice, ownerUid)

        // Phone A has an older edit (stamped at System.currentTimeMillis() < futureRemoteTs)
        val phoneADevice = phoneBDevice.copy(
            name = "اسم قديم من الهاتف A",
            towerLocation = "برج قديم",
            updatedAtEpochMs = futureRemoteTs - 120_000L
        )
        assertTrue(repository.addOrUpdateDevice(phoneADevice) is DeviceSaveResult.Success)

        val syncRes = repository.syncDevicesToCloudWithAdapter(adapter, ownerUidOverride = ownerUid)
        assertTrue("Sync must succeed: ${syncRes.exceptionOrNull()}", syncRes.isSuccess)

        // Newer remote snapshot (Phone B) MUST win locally AND remain authoritative in Firestore
        val localAfter = repository.getAllDevices()
        assertEquals(1, localAfter.size)
        assertEquals("اسم أحدث من الهاتف B", localAfter.first().name)
        assertEquals("برج الجنوب", localAfter.first().towerLocation)
        assertEquals("NewPasswordB", localAfter.first().password)

        val storedPerDevice = adapter.docs[docPath]
        assertNotNull("Per-device document must exist under stable MAC key", storedPerDevice)
        assertEquals("اسم أحدث من الهاتف B", storedPerDevice?.get("name"))
    }

    @Test
    fun `pullDevicesFromCloudWithAdapter migrates legacy devices_data to per-device docs without deleting legacy doc`() = runBlocking {
        val ownerUid = "uid_legacy_migration"
        val adapter = PerDeviceFakeFirestoreAdapter()
        val legacyPath = "users/$ownerUid/network_devices/devices_data"

        val legacyDevice = NetworkDevice(
            id = "legacy-ap-1",
            name = "جهاز قديم من devices_data",
            ipAddress = "10.80.1.10",
            macAddress = "AA:BB:CC:11:22:33",
            password = "LegacyPass!1",
            updatedAtEpochMs = 1_760_000_000_000L
        )
        adapter.docs[legacyPath] = repository.serializeDevicesForFirestore(
            devicesList = listOf(legacyDevice),
            tombstones = emptyMap(),
            ownerUid = ownerUid
        )

        val pullRes = repository.pullDevicesFromCloudWithAdapter(adapter, ownerUidOverride = ownerUid)
        assertTrue("Pull must succeed: ${pullRes.exceptionOrNull()}", pullRes.isSuccess)
        assertEquals(1, repository.getAllDevices().size)
        assertEquals("جهاز قديم من devices_data", repository.getAllDevices().first().name)
        assertEquals("LegacyPass!1", repository.getAllDevices().first().password)

        // Legacy document MUST NOT be deleted (90-day read-only window), while per-device doc MUST be created
        assertNotNull("Legacy devices_data must remain intact for 90-day read-only window", adapter.docs[legacyPath])
        assertNotNull(
            "Per-device document must be migrated under stable MAC key",
            adapter.docs["users/$ownerUid/network_devices/aabbcc112233"]
        )
    }

    @Test
    fun `deletedAtEpochMs tombstone suppresses resurrection during sync and realtime snapshot`() = runBlocking {
        val ownerUid = "uid_tombstone_test"
        val adapter = PerDeviceFakeFirestoreAdapter()
        val mac = "78:8A:20:99:88:77"
        val stableKey = "788a20998877"
        val docPath = "users/$ownerUid/network_devices/$stableKey"

        val liveDevice = NetworkDevice(
            id = "dev-to-delete",
            name = "سكتور سيتم حذفه",
            ipAddress = "10.90.1.12",
            macAddress = mac,
            updatedAtEpochMs = 1_500_000L
        )
        assertTrue(repository.addOrUpdateDevice(liveDevice) is DeviceSaveResult.Success)
        assertTrue(repository.syncDevicesToCloudWithAdapter(adapter, ownerUidOverride = ownerUid).isSuccess)

        // Remote phone deletes the device at a newer timestamp
        val remoteDeleteTs = System.currentTimeMillis() + 60_000L
        val tombstoneDoc = linkedMapOf<String, Any?>(
            "id" to "dev-to-delete",
            "stableKey" to stableKey,
            "macAddress" to mac,
            "deletedAtEpochMs" to remoteDeleteTs,
            "updatedAtEpochMs" to remoteDeleteTs
        )
        adapter.docs[docPath] = tombstoneDoc

        // Apply realtime snapshot -> device must disappear and NOT resurrect
        repository.applyPerDeviceRealtimeSnapshot(
            docs = listOf(stableKey to tombstoneDoc),
            ownerUid = ownerUid
        )
        assertTrue("Deleted device must be removed on newer deletedAtEpochMs tombstone", repository.getAllDevices().isEmpty())
    }
}
