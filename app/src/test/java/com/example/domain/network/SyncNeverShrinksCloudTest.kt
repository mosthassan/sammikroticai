package com.example.domain.network

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AppUserRole
import com.example.data.auth.AuthManager
import com.example.data.auth.GoogleAuthManager
import com.example.data.auth.PendingUnsyncedChangesOnSwitchException
import com.example.data.auth.TenantIsolationManager
import com.example.data.auth.UserSession
import com.example.data.local.AppDatabase
import com.example.data.network.DeviceSaveResult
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
import com.example.ui.viewmodel.LogoutActionType
import com.example.util.DeviceCloudPasswordCrypto
import com.example.util.LicenseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class SyncNeverShrinksCloudTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var app: Application
    private lateinit var db: AppDatabase
    private lateinit var repository: NetworkRepository

    private class ControllableFirestoreAdapter : FirestoreAdapter {
        val store = linkedMapOf<String, Map<String, Any?>>()
        var failDevicesGetCount = 0
        var devicesGetAttempts = 0

        override suspend fun get(path: String): Map<String, Any?>? {
            if (path.endsWith("network_devices/devices_data")) {
                devicesGetAttempts++
                if (failDevicesGetCount > 0) {
                    failDevicesGetCount--
                    throw IllegalStateException("انقطاع مؤقت في الاتصال بالسحابة")
                }
            }
            return store[path]
        }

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
        LicenseManager.getInstance(app).deactivateLicense()
        TenantIsolationManager.clearActiveTenantUid(app)
        app.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("user_role", AppUserRole.NETWORK_OWNER.name)
            .commit()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = NetworkRepository(app)
        repository.resetForNewTenant()
        DeviceCloudPasswordCrypto.clearKeyCache()
    }

    @After
    fun tearDown() {
        repository.resetForNewTenant()
        TenantIsolationManager.clearActiveTenantUid(app)
        LicenseManager.getInstance(app).deactivateLicense()
        DeviceCloudPasswordCrypto.clearKeyCache()
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `syncDevicesToCloudWithAdapter on Free account uploads full remote union local and never shrinks cloud`() = runBlocking {
        val ownerUid = "uid_free_owner_10"
        val adapter = ControllableFirestoreAdapter()
        val remoteDevices = (1..10).map { i ->
            NetworkDevice(
                id = "remote-$i",
                name = "جهاز سحابي $i",
                ipAddress = when (i) {
                    9 -> ""
                    10 -> "999.999.1.1"
                    else -> "10.30.1.$i"
                },
                deviceType = DeviceType.ACCESS_POINT,
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                updatedAtEpochMs = 1_760_000_000_000L + i
            )
        }
        val seedPayload = repository.serializeDevicesForFirestore(
            devicesList = remoteDevices,
            tombstones = emptyMap(),
            ownerUid = ownerUid
        )
        adapter.store["users/$ownerUid/network_devices/devices_data"] = seedPayload

        // Local Free device only has 2 brand-new local devices
        val local1 = NetworkDevice(
            id = "local-1",
            name = "جهاز محلي 1",
            ipAddress = "10.30.2.1",
            updatedAtEpochMs = 1_760_000_100_000L
        )
        val local2 = NetworkDevice(
            id = "local-2",
            name = "جهاز محلي 2",
            ipAddress = "10.30.2.2",
            updatedAtEpochMs = 1_760_000_200_000L
        )
        assertTrue(repository.addOrUpdateDevice(local1) is DeviceSaveResult.Success)
        assertTrue(repository.addOrUpdateDevice(local2) is DeviceSaveResult.Success)
        assertFalse(LicenseManager.getInstance(app).isPro())

        val syncRes = repository.syncDevicesToCloudWithAdapter(adapter, ownerUidOverride = ownerUid)
        assertTrue("Sync must succeed: ${syncRes.exceptionOrNull()}", syncRes.isSuccess)

        val uploadedDoc = adapter.store["users/$ownerUid/network_devices/devices_data"]
        assertNotNull(uploadedDoc)
        @Suppress("UNCHECKED_CAST")
        val uploadedList = uploadedDoc!!["devices"] as List<Map<String, Any?>>

        assertEquals("Cloud must contain full union (10 remote + 2 local = 12) and never shrink", 12, uploadedList.size)
        assertEquals(12, repository.getAllDevices().size)
        assertTrue(uploadedList.any { it["id"] == "remote-9" && it["ipAddress"] == "" })
        assertTrue(uploadedList.any { it["id"] == "remote-10" && it["ipAddress"] == "999.999.1.1" })
        assertFalse(repository.hasPendingCloudSync())
    }

    @Test
    fun `pullNetworkDevices failure emits Arabic message and retries with backoff until cloud recovers regardless of role`() = runBlocking {
        val ownerUid = "uid_retry_owner"
        val adapter = ControllableFirestoreAdapter()
        val remoteDevices = (1..4).map { i ->
            NetworkDevice(
                id = "cloud-retry-$i",
                name = "سكتور سحابي $i",
                ipAddress = "10.40.1.$i",
                updatedAtEpochMs = 1_760_000_000_000L + i
            )
        }
        adapter.store["users/$ownerUid/network_devices/devices_data"] =
            repository.serializeDevicesForFirestore(remoteDevices, emptyMap(), ownerUid)
        // First pull attempt fails, second attempt (retry 1) succeeds
        adapter.failDevicesGetCount = 1

        val syncManager = FirestoreSyncManager(
            context = app,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, repository, repository, app),
            deviceDao = repository,
            networkRepository = repository,
            firestoreAdapter = adapter
        )
        val messages = MutableSharedFlow<String>(replay = 16, extraBufferCapacity = 16)
        val vm = CloudAuthSessionViewModel(
            application = app,
            db = db,
            authManager = AuthManager(app),
            syncManager = syncManager,
            googleAuthManager = GoogleAuthManager(app),
            notificationRepository = NotificationRepository(app),
            appResellerRepository = AppResellerRepository(app),
            licenseManager = LicenseManager.getInstance(app),
            showSubscriptionLimitDialog = MutableStateFlow(false),
            resolveCurrentNetworkId = { ownerUid },
            resolveCurrentNetworkName = { "TestNet" },
            onRefreshDashboard = {},
            onRunInvariantCheck = {},
            onRefreshActivePosNetworkData = {},
            onSyncPosOrdersAndTickets = {},
            onLoadStatementOfAccount = { _, _, _, _ -> },
            sharedUserMessage = messages
        )
        vm.devicePullRetryDelaysMs = listOf(10L, 20L, 30L)

        // Trigger login sync even when role has not settled to NETWORK_OWNER yet
        val sessionWithNonOwnerRole = UserSession(
            email = "owner@example.com",
            displayName = "Owner",
            uid = ownerUid,
            role = AppUserRole.DISTRIBUTOR_AGENT,
            isSignedIn = true
        )
        vm.triggerInitialCloudSyncOnLogin(sessionWithNonOwnerRole)

        withTimeout(5_000L) {
            while (repository.getAllDevices().size < 4 ||
                messages.replayCache.none { it.contains("تمت استعادة قائمة أجهزة الشبكة") }
            ) {
                testDispatcher.scheduler.advanceTimeBy(50L)
                testDispatcher.scheduler.runCurrent()
                kotlinx.coroutines.delay(15L)
            }
        }

        assertEquals(4, repository.getAllDevices().size)
        val emitted = messages.replayCache
        assertTrue(
            "Expected Arabic failure notification before retry, got: $emitted",
            emitted.any { it.contains("تعذر سحب أجهزة الشبكة") }
        )
        assertTrue(
            "Expected Arabic recovery message after retry succeeded, got: $emitted",
            emitted.any { it.contains("تمت استعادة قائمة أجهزة الشبكة") }
        )
        vm.release()
    }

    @Test
    fun `account switch blocks local wipe when pending device sync fails and completes on retry or force`() = runBlocking {
        val uidA = "uid_tenant_alpha"
        val uidB = "uid_tenant_beta"
        TenantIsolationManager.setActiveTenantUid(app, uidA)

        val localDevice = NetworkDevice(
            id = "unsynced-a1",
            name = "سكتور معلق لم يُرفع",
            ipAddress = "10.60.1.5"
        )
        assertTrue(repository.addOrUpdateDevice(localDevice) is DeviceSaveResult.Success)
        assertTrue(repository.hasPendingCloudSync())

        // 1. Direct TenantIsolationManager guard with blockOnPendingDeviceSync = true MUST refuse wipe
        var caughtPendingException = false
        try {
            TenantIsolationManager.ensureWorkspaceBoundToTenant(
                context = app,
                newUid = uidB,
                db = db,
                networkRepository = repository,
                blockOnPendingDeviceSync = true
            )
        } catch (_: PendingUnsyncedChangesOnSwitchException) {
            caughtPendingException = true
        }
        assertTrue("TenantIsolationManager must block wipe when pending sync exists", caughtPendingException)
        assertEquals(uidA, TenantIsolationManager.getActiveTenantUid(app))
        assertEquals(1, repository.getAllDevices().size)

        // 2. CloudAuthSessionViewModel account-switch guard pauses with SWITCH_ACCOUNT prompt
        var shouldFlushFail = true
        var switchExecutedCount = 0
        var continuationCount = 0

        val adapter = ControllableFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = app,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, repository, repository, app),
            deviceDao = repository,
            networkRepository = repository,
            firestoreAdapter = adapter
        )
        val vm = CloudAuthSessionViewModel(
            application = app,
            db = db,
            authManager = AuthManager(app),
            syncManager = syncManager,
            googleAuthManager = GoogleAuthManager(app),
            notificationRepository = NotificationRepository(app),
            appResellerRepository = AppResellerRepository(app),
            licenseManager = LicenseManager.getInstance(app),
            showSubscriptionLimitDialog = MutableStateFlow(false),
            resolveCurrentNetworkId = { uidA },
            resolveCurrentNetworkName = { "NetA" },
            onRefreshDashboard = {},
            onRunInvariantCheck = {},
            onRefreshActivePosNetworkData = {},
            onSyncPosOrdersAndTickets = {},
            onLoadStatementOfAccount = { _, _, _, _ -> },
            onEnsureWorkspaceBoundToTenant = { newUid ->
                switchExecutedCount++
                TenantIsolationManager.ensureWorkspaceBoundToTenant(
                    context = app,
                    newUid = newUid,
                    db = db,
                    networkRepository = repository
                )
            },
            onFlushPendingDevicesBeforeSignOut = {
                if (shouldFlushFail) Result.failure(IllegalStateException("لا يوجد اتصال بالإنترنت"))
                else Result.success(true)
            },
            sharedUserMessage = MutableSharedFlow(extraBufferCapacity = 16)
        )

        val proceededWhileOffline = vm.ensureWorkspaceBoundWithPendingSwitchGuard(uidB) {
            continuationCount++
        }
        assertFalse(proceededWhileOffline)
        assertEquals(0, switchExecutedCount)
        assertEquals(0, continuationCount)
        assertEquals(1, repository.getAllDevices().size)
        assertEquals(LogoutActionType.SWITCH_ACCOUNT, vm.pendingLogoutUnsyncedPrompt.value?.pendingAction)

        // Retry after connectivity returns -> flushes, wipes, binds uidB, runs continuation
        shouldFlushFail = false
        vm.retrySyncAndCompleteLogout()
        withTimeout(5_000L) {
            while (continuationCount < 1) kotlinx.coroutines.delay(15L)
        }
        assertNull(vm.pendingLogoutUnsyncedPrompt.value)
        assertEquals(1, switchExecutedCount)
        assertEquals(uidB, TenantIsolationManager.getActiveTenantUid(app))
        assertTrue("Previous tenant's local devices must be wiped after safe switch", repository.getAllDevices().isEmpty())
        vm.release()
    }
}
