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
class LogoutLoginRoundTripTest {

    private class InMemoryCloudAdapter : FirestoreAdapter {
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
        LicenseManager.getInstance(app).deactivateLicense()
        repository = NetworkRepository(app)
        repository.resetForNewTenant()
        DeviceCloudPasswordCrypto.clearKeyCache()
    }

    @After
    fun tearDown() {
        repository.resetForNewTenant()
        LicenseManager.getInstance(app).deactivateLicense()
        DeviceCloudPasswordCrypto.clearKeyCache()
    }

    @Test
    fun `logout wipe and re-login restores all devices with exact names locations MACs and DCV2 passwords without Free-tier truncation`() = runBlocking {
        val ownerUid = "uid_roundtrip_owner"
        val passphrase = "StrongNetworkVaultPass!2026"
        val adapter = InMemoryCloudAdapter()

        // Enable Pro temporarily while creating 5 devices so all 5 can be authored
        LicenseManager.getInstance(app).activateTemporaryReceiptAccess()

        // Setup per-account DCV2 DEK wrapped with user passphrase
        val dek = DeviceCloudPasswordCrypto.generateRandomAccountDek()
        val wrappedDek = DeviceCloudPasswordCrypto.wrapAccountDekWithPassphrase(
            dekBytes = dek,
            passphrase = passphrase,
            ownerUid = ownerUid,
            iterations = 20_000
        )
        DeviceCloudPasswordCrypto.registerAccountDek(ownerUid, dek)

        val authoredDevices = (1..5).map { idx ->
            NetworkDevice(
                id = "tower-dev-$idx",
                name = "برج السعادة - سكتور $idx",
                ipAddress = "10.55.1.$idx",
                macAddress = "DC:9F:DB:00:01:0$idx",
                towerLocation = "برج رقم $idx",
                notes = "ملاحظة خاصة $idx",
                model = "Rocket Prism 5AC",
                credentials = "admin$idx",
                password = "Pass#Tower$idx!",
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                deviceType = DeviceType.ACCESS_POINT,
                uplinkPort = "ether$idx",
                wirelessInterface = "ath0",
                updatedAtEpochMs = 1_760_000_000_000L + idx * 1000L
            )
        }
        authoredDevices.forEach { dev ->
            assertTrue(repository.addOrUpdateDevice(dev) is DeviceSaveResult.Success)
        }

        // Sync all 5 devices to cloud (per-device docs + DCV2 encrypted passwords)
        val pushResult = repository.syncDevicesToCloudWithAdapter(adapter, ownerUidOverride = ownerUid)
        assertTrue("Initial cloud sync must succeed: ${pushResult.exceptionOrNull()}", pushResult.isSuccess)
        assertFalse(repository.hasPendingCloudSync())

        // Verify cloud stores DCV2 ciphertext and NEVER plaintext passwords
        val storedDoc1 = adapter.docs["users/$ownerUid/network_devices/dc9fdb000101"]
        val storedCipher1 = storedDoc1?.get("passwordEnc")?.toString().orEmpty()
        assertTrue("Password must be DCV2 encrypted in Firestore", DeviceCloudPasswordCrypto.isV2Encrypted(storedCipher1))
        assertFalse(storedCipher1.contains("Pass#Tower1!"))

        // --- LOGOUT & FULL LOCAL WIPE (and switch to Free tier to prove restore never truncates!) ---
        repository.resetForNewTenant()
        DeviceCloudPasswordCrypto.clearKeyCache()
        LicenseManager.getInstance(app).deactivateLicense()
        assertTrue(repository.getAllDevices().isEmpty())
        assertFalse(LicenseManager.getInstance(app).isPro())

        // Verify initialPullCompleted guard: syncing with an empty local workspace does NOT wipe cloud
        val guardedSync = repository.syncDevicesToCloudWithAdapter(adapter, ownerUidOverride = ownerUid)
        assertTrue(guardedSync.isSuccess)
        assertTrue(adapter.docs.containsKey("users/$ownerUid/network_devices/dc9fdb000101"))

        // Wipe again and perform real re-login: unwrap DEK from passphrase, register, and pull
        repository.resetForNewTenant()
        DeviceCloudPasswordCrypto.clearKeyCache()
        val unlockedDek = DeviceCloudPasswordCrypto.unwrapAccountDekWithPassphrase(wrappedDek, passphrase, ownerUid)
        assertTrue(unlockedDek != null)
        DeviceCloudPasswordCrypto.registerAccountDek(ownerUid, unlockedDek!!)

        val pullResult = repository.pullDevicesFromCloudWithAdapter(adapter, ownerUidOverride = ownerUid)
        assertTrue("Re-login pull must succeed: ${pullResult.exceptionOrNull()}", pullResult.isSuccess)

        val restored = repository.getAllDevices().sortedBy { it.ipAddress }
        assertEquals("All 5 devices must be restored even on Free tier", 5, restored.size)
        for (idx in 1..5) {
            val match = restored.first { it.macAddress == "DC:9F:DB:00:01:0$idx" }
            assertEquals("برج السعادة - سكتور $idx", match.name)
            assertEquals("برج رقم $idx", match.towerLocation)
            assertEquals("10.55.1.$idx", match.ipAddress)
            assertEquals("admin$idx", match.credentials)
            assertEquals("Pass#Tower$idx!", match.password)
            assertEquals("ether$idx", match.uplinkPort)
            assertEquals("ath0", match.wirelessInterface)
        }
    }
}
