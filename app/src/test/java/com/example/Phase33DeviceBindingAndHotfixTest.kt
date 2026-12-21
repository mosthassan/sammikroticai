package com.example

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthManager
import com.example.data.auth.GoogleAuthManager
import com.example.data.local.AppDatabase
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.network.RouterProfilesRepository
import com.example.data.network.remote.RemoteAccessProvisioner
import com.example.data.notifications.NotificationRepository
import com.example.data.reseller.AppResellerRepository
import com.example.data.reseller.ResellerEmailUidResolver
import com.example.data.sync.FirestoreAdapter
import com.example.data.sync.FirestoreSyncManager
import com.example.domain.subscription.AdminAuthPolicy
import com.example.domain.subscription.AdminCustomerInspectionResult
import com.example.domain.subscription.AdminSubscriberRecord
import com.example.domain.subscription.DeviceBindingDecision
import com.example.domain.subscription.DeviceBindingPolicy
import com.example.domain.subscription.SubscriptionDeviceBinding
import com.example.domain.subscription.SubscriptionTier
import com.example.domain.usecase.BackupRestoreUseCase
import com.example.ui.viewmodel.CloudAuthSessionViewModel
import com.example.util.LicenseManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase33DeviceBindingAndHotfixTest {

    @Test
    fun generateFreshCloudRouterId_neverReturnsDefaultCollision() {
        val ids = (1..20).map { RemoteAccessProvisioner.generateFreshCloudRouterId() }
        assertTrue(ids.all { it.startsWith("rtr_") && it.length == 20 })
        assertTrue(ids.none { it == "default-router-1" })
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun resolveProvisioningRouterId_replacesLegacyDefaultRouter1AndSurfaces403ServerError() {
        val replacedLower = RemoteAccessProvisioner.resolveProvisioningRouterId("default-router-1")
        assertTrue(replacedLower.startsWith("rtr_") && replacedLower.length == 20)
        assertFalse(replacedLower.equals("default-router-1", ignoreCase = true))

        val replacedUpper = RemoteAccessProvisioner.resolveProvisioningRouterId("  DEFAULT-ROUTER-1 ")
        assertTrue(replacedUpper.startsWith("rtr_") && replacedUpper.length == 20)

        val preserved = RemoteAccessProvisioner.resolveProvisioningRouterId("rtr_a1b2c3d4e5f60708")
        assertEquals("rtr_a1b2c3d4e5f60708", preserved)

        val serverMismatchMsg = "هذا الاشتراك مرتبط بجهاز آخر. افتح شاشة الاشتراك لنقل الاشتراك إلى هذا الجهاز."
        assertEquals(
            serverMismatchMsg,
            RemoteAccessProvisioner.formatCloudTunnelErrorArabic(serverMismatchMsg, httpCode = 403)
        )

        val expiredPassMsg = "كود تصريح الدعم الفني غير صالح أو منتهي الصلاحية."
        assertEquals(
            expiredPassMsg,
            RemoteAccessProvisioner.formatCloudTunnelErrorArabic(expiredPassMsg, httpCode = 403)
        )

        val fallback403 = RemoteAccessProvisioner.formatCloudTunnelErrorArabic("", httpCode = 403)
        assertTrue(fallback403.contains("403"))
    }

    @Test
    fun ephemeralSupportPassAndUnrememberedPassword_stayInMemoryButNeverTouchDisk() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = RouterProfilesRepository(ctx)
        repo.resetForNewTenant()

        val loginProfile = RouterConnectionProfile(
            id = "ephem-router-1",
            name = "Client Cloud Router",
            connectionType = RouterConnectionType.CLOUD,
            host = "rtr_1122334455667788",
            username = "tech_admin",
            password = "ephemeral-secret-pass",
            isRememberPassword = false,
            isActive = true,
            cloudRouterId = "rtr_1122334455667788",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true,
            cloudSupportPass = "ENG-ABCD-5678"
        )

        val saved = repo.saveAndMergeProfile(loginProfile)
        repo.setEphemeralSessionCreds(
            profileId = saved.id,
            sessionPassword = if (!loginProfile.isRememberPassword) loginProfile.password else null,
            cloudSupportPass = loginProfile.cloudSupportPass,
            clearOthers = true
        )
        val active = repo.setActiveProfile(saved.id)

        assertNotNull(active)
        assertEquals("ENG-ABCD-5678", active?.cloudSupportPass)
        assertEquals("ephemeral-secret-pass", active?.password)
        assertEquals("ENG-ABCD-5678", repo.activeProfile.value?.cloudSupportPass)
        assertEquals("ephemeral-secret-pass", repo.activeProfile.value?.password)
        assertEquals("ENG-ABCD-5678", repo.resolveActiveProfile()?.cloudSupportPass)

        // Persisted list & raw disk JSON must NEVER contain either transient secret
        val persisted = repo.profiles.value.first { it.id == saved.id }
        assertEquals("", persisted.cloudSupportPass)
        assertEquals("", persisted.password)

        val diskJson = File(ctx.filesDir, "router_connection_profiles.json").readText()
        assertFalse(diskJson.contains("ENG-ABCD-5678"))
        assertFalse(diskJson.contains("ephemeral-secret-pass"))

        // Clearing ephemeral credentials strips both from memory immediately
        repo.clearEphemeralSessionCreds()
        assertEquals("", repo.activeProfile.value?.cloudSupportPass)
        assertEquals("", repo.activeProfile.value?.password)

        repo.resetForNewTenant()
    }

    @Test
    fun resellerEmailUidResolver_rejectsLegacySanitizedEmailIds() {
        assertTrue(ResellerEmailUidResolver.isLegacySanitizedEmailId("ahmed_at_gmail_com"))
        assertFalse(ResellerEmailUidResolver.isValidFirebaseAuthUid("ahmed_at_gmail_com"))
        assertTrue(ResellerEmailUidResolver.isValidFirebaseAuthUid("k9A2xPq8LmN4zR7vT1wY3bC5dE6f"))

        val extracted = ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(
            data = mapOf("uid" to "ahmed_at_gmail_com")
        )
        assertTrue(extracted is ResellerEmailUidResolver.UidCandidate.LocalPlaceholderOnly)
    }

    @Test
    fun deviceBindingPolicy_blocksDay0TransferAllowsSecondSlotAfterPriorTransferAndExemptsAdmin() {
        val now = 1_750_000_000_000L
        val oneDayMs = 24L * 60L * 60L * 1000L

        // Initial bind when null
        val initial = DeviceBindingPolicy.evaluate(null, "DEV-A", "owner@isp.com", now)
        assertEquals(DeviceBindingDecision.NeedsInitialOrSlotBind, initial)

        // Day-0 self-transfer MUST be blocked when boundAtEpochMs is today (even with lastTransferAt == 0)
        val day0Bound = SubscriptionDeviceBinding(
            boundDeviceIds = listOf("DEV-A"),
            boundDeviceModels = mapOf("DEV-A" to "Pixel 8"),
            maxDevices = 1,
            boundAtEpochMs = now,
            lastTransferAtEpochMs = 0L,
            transferCount = 0
        )
        val blockedDay0 = DeviceBindingPolicy.evaluate(day0Bound, "DEV-B", "owner@isp.com", now)
        assertTrue(blockedDay0 is DeviceBindingDecision.Blocked)
        blockedDay0 as DeviceBindingDecision.Blocked
        assertFalse(blockedDay0.conflict.canSelfTransferNow)
        assertEquals(30, blockedDay0.conflict.remainingCooldownDays)

        // After 31 days from boundAt (with no prior transfer), self-transfer becomes allowed
        val after30FromBoundAt = day0Bound.copy(boundAtEpochMs = now - (31 * oneDayMs))
        val canTransferAfter30 = DeviceBindingPolicy.evaluate(after30FromBoundAt, "DEV-B", "owner@isp.com", now)
        assertTrue(canTransferAfter30 is DeviceBindingDecision.Blocked)
        assertTrue((canTransferAfter30 as DeviceBindingDecision.Blocked).conflict.canSelfTransferNow)

        // Matching device allowed
        val boundAfterRecentTransfer = SubscriptionDeviceBinding(
            boundDeviceIds = listOf("DEV-A"),
            boundDeviceModels = mapOf("DEV-A" to "Pixel 8"),
            maxDevices = 1,
            boundAtEpochMs = now - (45 * oneDayMs),
            lastTransferAtEpochMs = now - (5 * oneDayMs),
            transferCount = 1
        )
        assertEquals(
            DeviceBindingDecision.Allowed,
            DeviceBindingPolicy.evaluate(boundAfterRecentTransfer, "dev-a", "owner@isp.com", now)
        )

        // Second device blocked during 30-day cooldown after lastTransferAt
        val blockedCooldown = DeviceBindingPolicy.evaluate(boundAfterRecentTransfer, "DEV-B", "owner@isp.com", now)
        assertTrue(blockedCooldown is DeviceBindingDecision.Blocked)
        blockedCooldown as DeviceBindingDecision.Blocked
        assertFalse(blockedCooldown.conflict.canSelfTransferNow)
        assertEquals(25, blockedCooldown.conflict.remainingCooldownDays)

        // Admin raised maxDevices to 2 -> 2nd device slot bind allowed EVEN after a recent self-transfer
        val twoSlotsAfterTransfer = boundAfterRecentTransfer.copy(maxDevices = 2)
        assertEquals(
            DeviceBindingDecision.NeedsInitialOrSlotBind,
            DeviceBindingPolicy.evaluate(twoSlotsAfterTransfer, "DEV-B", "owner@isp.com", now)
        )

        // Super Admin is always exempt
        assertTrue(AdminAuthPolicy.isAdmin("mosthassan.ye@gmail.com"))
        assertEquals(
            DeviceBindingDecision.Allowed,
            DeviceBindingPolicy.evaluate(boundAfterRecentTransfer, "DEV-ADMIN", "mosthassan.ye@gmail.com", now)
        )
    }

    @Test
    fun deviceBindingVerification_failsClosedAndBlocksResellerVoucherWithoutVerifiedCloudBinding() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val backupUseCase = BackupRestoreUseCase(db)
            val syncManager = FirestoreSyncManager(
                context = app,
                db = db,
                backupRestoreUseCase = backupUseCase
            )
            syncManager.clearVerifiedDeviceBindingCache()

            // When Firestore is unavailable and device has no prior offline grace, must fail closed (VerificationError)
            val decision = syncManager.registerOrVerifyDeviceBinding(
                uid = "uid-unverified-1",
                deviceId = "DEV-NEW-001",
                deviceModel = "Pixel 9",
                userEmail = "owner@isp.com"
            )
            assertTrue(
                "Expected fail-closed VerificationError when cloud unavailable, got $decision",
                decision is DeviceBindingDecision.VerificationError
            )

            // Reseller voucher redemption must NOT activate license if device binding check fails
            val authManager = AuthManager(app)
            authManager.signInDirectly(
                email = "owner@isp.com",
                displayName = "Owner",
                authUidHint = "uid-unverified-1"
            )
            val licenseManager = LicenseManager.getInstance(app)
            licenseManager.deactivateLicense()

            val vm = CloudAuthSessionViewModel(
                application = app,
                db = db,
                authManager = authManager,
                syncManager = syncManager,
                googleAuthManager = GoogleAuthManager(app),
                notificationRepository = NotificationRepository(app),
                appResellerRepository = AppResellerRepository(app),
                licenseManager = licenseManager,
                showSubscriptionLimitDialog = MutableStateFlow(false),
                resolveCurrentNetworkId = { "net-1" },
                resolveCurrentNetworkName = { "شبكة الاختبار" },
                onRefreshDashboard = {},
                onRunInvariantCheck = {},
                onRefreshActivePosNetworkData = {},
                onSyncPosOrdersAndTickets = {},
                onLoadStatementOfAccount = { _, _, _, _ -> },
                sharedUserMessage = MutableSharedFlow(extraBufferCapacity = 8),
                externalScope = testScope
            )

            val latch = CountDownLatch(1)
            val outcomeRef = AtomicReference<Result<*>>()
            vm.redeemResellerActivationVoucher("SAM-TEST-1234") { res ->
                outcomeRef.set(res)
                latch.countDown()
            }
            assertTrue("Voucher redemption callback timed out", latch.await(5, TimeUnit.SECONDS))
            assertTrue("Expected failure when device binding verification fails", outcomeRef.get().isFailure)
            assertFalse("License must remain inactive on verification failure", licenseManager.subscriptionStatus.value.isPro)
        } finally {
            testScope.cancel()
            db.close()
        }
    }

    @Test
    fun adminSubscribers_keepsExistingCardsDuringErrorRefreshAndClearsLoadingSpinner() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var shouldFailFetch = false
        val fakeAdapter = object : FirestoreAdapter {
            override fun isAvailable(): Boolean = true
            override suspend fun get(path: String): Map<String, Any?>? = null
            override suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean) = Unit
            override suspend fun listCollectionResult(collectionPath: String): Result<List<Pair<String, Map<String, Any?>>>> {
                if (collectionPath == "admin_active_subscriptions") {
                    if (shouldFailFetch) {
                        return Result.failure(IllegalStateException("انتهت مهلة الاتصال بالخادم"))
                    }
                    return Result.success(
                        listOf(
                            "uid-sub-1" to mapOf(
                                "uid" to "uid-sub-1",
                                "userEmail" to "isp1@example.com",
                                "customerName" to "شبكة المستقبل",
                                "networkName" to "شبكة المستقبل",
                                "tier" to "ENTERPRISE",
                                "isActive" to true,
                                "expirationEpochMs" to (System.currentTimeMillis() + 86_400_000L * 30L)
                            )
                        )
                    )
                }
                return Result.success(emptyList())
            }
        }
        try {
            val syncManager = FirestoreSyncManager(
                context = app,
                db = db,
                backupRestoreUseCase = BackupRestoreUseCase(db),
                firestoreAdapter = fakeAdapter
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
                resolveCurrentNetworkId = { "net-1" },
                resolveCurrentNetworkName = { "شبكة الاختبار" },
                onRefreshDashboard = {},
                onRunInvariantCheck = {},
                onRefreshActivePosNetworkData = {},
                onSyncPosOrdersAndTickets = {},
                onLoadStatementOfAccount = { _, _, _, _ -> },
                sharedUserMessage = MutableSharedFlow(extraBufferCapacity = 8),
                externalScope = testScope
            )

            // 1. Initial load succeeds and populates subscriber cards
            vm.loadAdminActiveSubscribers()
            waitUntil { !vm.isLoadingActiveSubscribers.value && vm.adminActiveSubscribers.value.isNotEmpty() }
            assertEquals(1, vm.adminActiveSubscribers.value.size)
            assertEquals("شبكة المستقبل", vm.adminActiveSubscribers.value.first().networkName)
            assertFalse(vm.isLoadingActiveSubscribers.value)

            // 2. Refresh fails/times out -> loading spinner MUST stop and existing cards MUST remain visible
            shouldFailFetch = true
            vm.loadAdminActiveSubscribers()
            waitUntil { !vm.isLoadingActiveSubscribers.value && vm.adminActiveSubscribersError.value != null }
            assertFalse(vm.isLoadingActiveSubscribers.value)
            assertNotNull(vm.adminActiveSubscribersError.value)
            assertEquals(1, vm.adminActiveSubscribers.value.size)
            assertEquals("شبكة المستقبل", vm.adminActiveSubscribers.value.first().networkName)
        } finally {
            testScope.cancel()
            db.close()
        }
    }

    @Test
    fun subscriberAndInspectionModels_keepDeviceBindingMetadataAndSupportPassTransient() {
        val sub = AdminSubscriberRecord(
            uid = "u-1",
            networkName = "شبكة النور",
            tier = SubscriptionTier.ENTERPRISE,
            isActive = true,
            boundDeviceIds = listOf("DEV-1"),
            boundDeviceModels = mapOf("DEV-1" to "Samsung S24"),
            maxDevices = 2
        )
        assertEquals(1, sub.boundDeviceIds.size)
        assertEquals(2, sub.maxDevices)

        val inspected = AdminCustomerInspectionResult(
            resolvedUid = "u-1",
            networkName = "شبكة النور",
            boundDeviceIds = listOf("DEV-1"),
            maxDevices = 1
        )
        assertEquals("Samsung S24", sub.boundDeviceModels["DEV-1"])
        assertEquals(1, inspected.maxDevices)

        val ephemeral = RouterConnectionProfile(
            id = "p-1",
            name = "Main",
            connectionType = RouterConnectionType.CLOUD,
            host = "rtr_1234567890abcdef",
            username = "admin",
            password = "secret",
            isRememberPassword = false,
            cloudSupportPass = "ENG-ABCD-1234"
        )
        assertEquals("ENG-ABCD-1234", ephemeral.cloudSupportPass)
        assertEquals("secret", ephemeral.password)
    }

    private suspend fun waitUntil(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            delay(20L)
        }
    }
}
