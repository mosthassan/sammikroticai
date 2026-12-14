package com.example.domain.network

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AppUserRole
import com.example.data.auth.AuthManager
import com.example.data.auth.GoogleAuthManager
import com.example.data.local.AppDatabase
import com.example.data.network.DeviceSaveResult
import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.notifications.NotificationRepository
import com.example.data.reseller.AppResellerRepository
import com.example.data.sync.FirestoreAdapter
import com.example.data.sync.FirestoreSyncManager
import com.example.domain.usecase.BackupRestoreUseCase
import com.example.ui.viewmodel.CloudAuthSessionViewModel
import com.example.util.DeviceCloudPasswordCrypto
import com.example.util.LicenseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class DeviceCloudSyncRecoveryTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var app: Application
    private lateinit var db: AppDatabase
    private lateinit var repository: NetworkRepository

    private class InMemoryFirestoreAdapter : FirestoreAdapter {
        val store = linkedMapOf<String, Map<String, Any?>>()
        override suspend fun get(path: String): Map<String, Any?>? = store[path]
        override suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean) {
            if (merge && store.containsKey(path)) {
                val merged = LinkedHashMap(store[path].orEmpty())
                merged.putAll(data)
                store[path] = merged
            } else {
                store[path] = LinkedHashMap(data)
            }
        }
        override suspend fun delete(path: String) {
            store.remove(path)
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("user_role", AppUserRole.NETWORK_OWNER.name)
            .commit()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NetworkRepository.getInstance(app)
        repository.resetForNewTenant()
        DeviceCloudPasswordCrypto.clearKeyCache()
    }

    @After
    fun tearDown() {
        repository.resetForNewTenant()
        DeviceCloudPasswordCrypto.clearKeyCache()
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `DeviceCloudPasswordCrypto encrypts with random IV, binds to ownerUid and deviceId, and rejects cross-account decryption`() {
        val ownerA = "uid_owner_official_123"
        val ownerB = "uid_other_account_456"
        val devId = "dev-ubnt-1"
        val secret = "Ubnt@2026#StrongPass"

        val enc1 = DeviceCloudPasswordCrypto.encryptForAccount(secret, ownerA, devId)
        val enc2 = DeviceCloudPasswordCrypto.encryptForAccount(secret, ownerA, devId)

        assertTrue(DeviceCloudPasswordCrypto.isCloudEncrypted(enc1))
        assertFalse(enc1.contains(secret))
        assertNotEquals("Fresh random IV must produce distinct ciphertexts", enc1, enc2)

        // Exact account + deviceId decrypts cleanly even after clearing RAM key cache
        DeviceCloudPasswordCrypto.clearKeyCache()
        assertEquals(secret, DeviceCloudPasswordCrypto.decryptForAccount(enc1, ownerA, devId))
        assertEquals(secret, DeviceCloudPasswordCrypto.decryptForAccount(enc2, ownerA, devId))

        // Different account UID MUST fail cleanly and return empty string
        assertEquals("", DeviceCloudPasswordCrypto.decryptForAccount(enc1, ownerB, devId))

        // Transplanted ciphertext onto another deviceId MUST fail AAD verification
        assertEquals("", DeviceCloudPasswordCrypto.decryptForAccount(enc1, ownerA, "dev-other-2"))

        // Tampered payload MUST fail authentication
        val tampered = enc1.dropLast(4) + "AAAA"
        assertEquals("", DeviceCloudPasswordCrypto.decryptForAccount(tampered, ownerA, devId))
    }

    @Test
    fun `account switch followed by old full backup restore and live cloud pull restores latest vendor, credentials, and encrypted password`() = runBlocking {
        val ownerUid = "uid_official_owner"
        val otherUid = "uid_second_account"
        val ownerEmail = "owner@example.com"
        val adapter = InMemoryFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = app,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, repository, repository, app),
            deviceDao = repository,
            networkRepository = repository,
            firestoreAdapter = adapter
        )

        val editedTime = 1_760_000_500_000L
        val editedUbnt = NetworkDevice(
            id = "dev-nano-10",
            name = "NanoStation M2 قطاع 1",
            ipAddress = "10.0.0.22",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            towerLocation = "بيت حفرين",
            interfaceName = "ether3",
            credentials = "ubnt_admin",
            password = "NanoSecretPassword!99",
            managementPort = 443,
            updatedAtEpochMs = editedTime
        )
        assertTrue(repository.addOrUpdateDevice(editedUbnt) is DeviceSaveResult.Success)
        assertTrue(repository.hasPendingCloudSync())

        // 1. Push live devices to cloud -> must encrypt password and clear pending flag
        val pushRes = syncManager.pushNetworkDevices(ownerUid, ownerEmail)
        assertTrue(pushRes.isSuccess)
        assertFalse(repository.hasPendingCloudSync())

        val storedDoc = adapter.store["users/$ownerUid/network_devices/devices_data"]
        assertNotNull(storedDoc)
        @Suppress("UNCHECKED_CAST")
        val storedList = storedDoc!!["devices"] as List<Map<String, Any?>>
        assertEquals(1, storedList.size)
        assertNull("Plaintext password key must NEVER exist in Firestore", storedList[0]["password"])
        val encField = storedList[0]["passwordEnc"]?.toString().orEmpty()
        assertTrue(DeviceCloudPasswordCrypto.isCloudEncrypted(encField))
        assertFalse(encField.contains("NanoSecretPassword!99"))

        // 2. Simulate sign-out & switching to another account -> local workspace wiped
        repository.resetForNewTenant()
        DeviceCloudPasswordCrypto.clearKeyCache()
        assertTrue(repository.getAllDevices().isEmpty())

        // Verify another account cannot decrypt owner's cloud password map
        val parsedByOther = NetworkRepository.parseCloudDeviceMap(storedList[0], otherUid)
        assertEquals("", parsedByOther?.password)

        // 3. Simulate returning to official account:
        // First, an OLDER full backup restores stale defaults (vendor=MIKROTIK, credentials="", updatedAtEpochMs=0L)
        val staleBackupDevice = NetworkDevice(
            id = "dev-nano-10",
            name = "NanoStation M2 قطاع 1",
            ipAddress = "10.0.0.22",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            towerLocation = "",
            credentials = "",
            password = "",
            managementPort = 8728,
            updatedAtEpochMs = 0L
        )
        repository.overwriteAllDevices(listOf(staleBackupDevice), stampMissingTimestamp = false)
        assertEquals(0L, repository.getAllDevices().first().updatedAtEpochMs)
        assertEquals(DeviceVendorProtocol.MIKROTIK_ROUTEROS, repository.getAllDevices().first().vendor)

        // Second, live cloud devices pull runs automatically on login / after syncPull
        val pullRes = syncManager.pullNetworkDevices(ownerUid, ownerEmail)
        assertTrue(pullRes.isSuccess)

        val restored = repository.getAllDevices().firstOrNull { it.id == "dev-nano-10" }
        assertNotNull(restored)
        assertEquals(DeviceVendorProtocol.UBIQUITI_AIROS, restored?.vendor)
        assertEquals("ubnt_admin", restored?.credentials)
        assertEquals("NanoSecretPassword!99", restored?.password)
        assertEquals("بيت حفرين", restored?.towerLocation)
        assertEquals("ether3", restored?.interfaceName)
        assertEquals(443, restored?.managementPort)
        assertTrue((restored?.updatedAtEpochMs ?: 0L) >= editedTime)
    }

    @Test
    fun `smartMerge updates older local password when newer cloud snapshot has updated encrypted password and preserves local password when incoming is blank`() {
        val olderLocal = NetworkDevice(
            id = "dev-pass-merge",
            name = "AP East",
            ipAddress = "10.50.1.5",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.OPENWRT_KASDA,
            credentials = "root",
            password = "OldPassword123",
            updatedAtEpochMs = 1_000L
        )
        val newerWithPassword = olderLocal.copy(
            password = "NewCloudPassword456",
            updatedAtEpochMs = 2_000L
        )
        val merged1 = DeviceBackupMerger.smartMerge(
            existing = listOf(olderLocal),
            incoming = listOf(newerWithPassword)
        ).mergedDevices.first()
        assertEquals("NewCloudPassword456", merged1.password)

        // Newer snapshot with blank password (e.g., portable JSON import) must preserve local password
        val newerWithoutPassword = olderLocal.copy(
            name = "AP East Renamed",
            password = "",
            updatedAtEpochMs = 3_000L
        )
        val merged2 = DeviceBackupMerger.smartMerge(
            existing = listOf(merged1),
            incoming = listOf(newerWithoutPassword)
        ).mergedDevices.first()
        assertEquals("AP East Renamed", merged2.name)
        assertEquals("NewCloudPassword456", merged2.password)
    }

    @Test
    fun `protected logout pauses with warning when pending device upload fails and completes on retry or force`() = runBlocking {
        var shouldFlushFail = true
        var wipeCalls = 0
        var loggedOutCallbacks = 0

        val adapter = InMemoryFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = app,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, repository, repository, app),
            deviceDao = repository,
            networkRepository = repository,
            firestoreAdapter = adapter
        )
        val authManager = AuthManager(app)
        val googleAuthManager = GoogleAuthManager(app)
        val notificationRepo = NotificationRepository(app)
        val resellerRepo = AppResellerRepository(app)
        val licenseManager = LicenseManager.getInstance(app)

        val vm = CloudAuthSessionViewModel(
            application = app,
            db = db,
            authManager = authManager,
            syncManager = syncManager,
            googleAuthManager = googleAuthManager,
            notificationRepository = notificationRepo,
            appResellerRepository = resellerRepo,
            licenseManager = licenseManager,
            showSubscriptionLimitDialog = kotlinx.coroutines.flow.MutableStateFlow(false),
            resolveCurrentNetworkId = { "uid_owner" },
            resolveCurrentNetworkName = { "MyNet" },
            onRefreshDashboard = {},
            onRunInvariantCheck = {},
            onRefreshActivePosNetworkData = {},
            onSyncPosOrdersAndTickets = {},
            onLoadStatementOfAccount = { _, _, _, _ -> },
            onWipeLocalTenantWorkspace = { wipeCalls++ },
            onEnsureWorkspaceBoundToTenant = { false },
            onFlushPendingDevicesBeforeSignOut = {
                if (shouldFlushFail) Result.failure(IllegalStateException("لا يوجد اتصال بالإنترنت"))
                else Result.success(true)
            },
            sharedUserMessage = MutableSharedFlow(extraBufferCapacity = 16)
        )

        // 1. Offline logout attempt -> must pause, show warning prompt, and NOT wipe local workspace
        vm.logoutAndReturnToRoleGateway { loggedOutCallbacks++ }
        assertNotNull(vm.pendingLogoutUnsyncedPrompt.value)
        assertEquals(0, wipeCalls)
        assertEquals(0, loggedOutCallbacks)

        // 2. Dismiss warning -> stays signed in cleanly
        vm.dismissLogoutUnsyncedPrompt()
        assertNull(vm.pendingLogoutUnsyncedPrompt.value)
        assertEquals(0, wipeCalls)

        // 3. Offline again, then internet returns and user taps Retry -> uploads, wipes, and completes logout
        vm.logoutAndReturnToRoleGateway { loggedOutCallbacks++ }
        assertNotNull(vm.pendingLogoutUnsyncedPrompt.value)
        shouldFlushFail = false
        vm.retrySyncAndCompleteLogout()
        kotlinx.coroutines.withTimeout(5_000L) {
            while (loggedOutCallbacks < 1) kotlinx.coroutines.delay(15L)
        }
        assertNull(vm.pendingLogoutUnsyncedPrompt.value)
        assertEquals(1, wipeCalls)
        assertEquals(1, loggedOutCallbacks)

        // 4. Offline again and user taps Force Logout -> wipes and completes logout explicitly
        shouldFlushFail = true
        vm.logoutAndReturnToRoleGateway { loggedOutCallbacks++ }
        assertNotNull(vm.pendingLogoutUnsyncedPrompt.value)
        vm.forceLogoutDiscardingUnsyncedDevices()
        kotlinx.coroutines.withTimeout(5_000L) {
            while (loggedOutCallbacks < 2) kotlinx.coroutines.delay(15L)
        }
        assertNull(vm.pendingLogoutUnsyncedPrompt.value)
        assertEquals(2, wipeCalls)
        assertEquals(2, loggedOutCallbacks)
    }
}
