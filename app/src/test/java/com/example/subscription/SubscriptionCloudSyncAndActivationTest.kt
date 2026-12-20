package com.example.subscription

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.CloudUserIdentityBinding
import com.example.data.local.AppDatabase
import com.example.data.sync.FirestoreAdapter
import com.example.data.sync.FirestoreSyncManager
import com.example.domain.subscription.SubscriptionRequest
import com.example.domain.subscription.SubscriptionTier
import com.example.domain.usecase.BackupRestoreUseCase
import com.example.util.LicenseManager
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubscriptionCloudSyncAndActivationTest {

    private lateinit var app: Application
    private lateinit var db: AppDatabase
    private lateinit var licenseManager: LicenseManager

    private class InMemorySubscriptionFirestoreAdapter(
        private val authUid: String = "admin_uid_001"
    ) : FirestoreAdapter {
        val docs = linkedMapOf<String, Map<String, Any?>>()
        var listRequestsException: Exception? = null

        override fun isAvailable(): Boolean = true
        override fun currentAuthUid(): String? = authUid

        override suspend fun get(path: String): Map<String, Any?>? = docs[path]

        override suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean) {
            if (merge) {
                val merged = docs[path].orEmpty().toMutableMap()
                merged.putAll(data)
                docs[path] = merged
            } else {
                docs[path] = data.toMap()
            }
        }

        override suspend fun delete(path: String) {
            docs.remove(path)
        }

        override suspend fun listCollection(collectionPath: String): List<Pair<String, Map<String, Any?>>> {
            val prefix = "$collectionPath/"
            return docs.entries
                .filter { (path, _) ->
                    path.startsWith(prefix) && !path.removePrefix(prefix).contains("/")
                }
                .map { (path, data) -> path.removePrefix(prefix) to data }
        }

        override suspend fun listSubscriptionRequestsResult(
            statusFilter: String?,
            limit: Long
        ): Result<List<Pair<String, Map<String, Any?>>>> {
            listRequestsException?.let { return Result.failure(it) }
            return super.listSubscriptionRequestsResult(statusFilter, limit)
        }

        override suspend fun queryCollection(
            collectionPath: String,
            field: String,
            value: Any
        ): List<Map<String, Any?>> {
            return listCollection(collectionPath)
                .map { it.second }
                .filter { it[field] == value }
        }

        override suspend fun queryCollectionWithIds(
            collectionPath: String,
            field: String,
            value: Any
        ): Result<List<Pair<String, Map<String, Any?>>>> {
            return Result.success(
                listCollection(collectionPath).filter { (_, data) -> data[field] == value }
            )
        }
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        // Reset license preferences cleanly before every test
        app.getSharedPreferences("sammikrotik_license_prefs_fallback", Application.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        app.getSharedPreferences("sammikrotik_secure_license_prefs", Application.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        licenseManager = LicenseManager(app)
        licenseManager.currentUserEmail = "customer@example.com"
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun applyCloudSubscription_enterprise_enablesRemoteAccess_andClearsTempReceipt() {
        val tempRes = licenseManager.tryActivateTemporaryReceiptAccess(SubscriptionTier.PRO)
        assertTrue(tempRes.isSuccess)
        assertTrue(licenseManager.subscriptionStatus.value.isTempReceiptActive)

        val futureExpiry = System.currentTimeMillis() + 90L * 24L * 60L * 60L * 1000L
        licenseManager.applyCloudSubscription(
            tierName = SubscriptionTier.ENTERPRISE.name,
            expirationEpochMs = futureExpiry,
            customerName = "شبكة الأفق",
            isActive = true
        )
        val applied = licenseManager.subscriptionStatus.value

        assertEquals(SubscriptionTier.ENTERPRISE, applied.tier)
        assertTrue(applied.isActive)
        assertTrue(applied.isPro)
        assertFalse("Temporary receipt access must be cleared once real cloud subscription is applied", applied.isTempReceiptActive)
        assertTrue("Pro Max (ENTERPRISE) must unlock remote router access", licenseManager.hasRemoteRouterAccess())
    }

    @Test
    fun setCloudSubscriptionDetailed_resolvesEmail_writesMirrorAndNotification_andExtendsCumulatively() = runBlocking {
        val adapter = InMemorySubscriptionFirestoreAdapter(authUid = "admin_uid_1")
        val customerUid = "firebaseUidCustomer1234567890"
        val customerEmail = "owner.net@gmail.com"
        val emailKey = CloudUserIdentityBinding.sanitizeEmailKey(customerEmail)
        adapter.docs["users_by_email/$emailKey"] = mapOf(
            "uid" to customerUid,
            "email" to customerEmail
        )

        val syncManager = FirestoreSyncManager(
            context = app,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = app),
            firestoreAdapter = adapter
        )

        // 1) Initial activation by email for 3 months
        val firstRes = syncManager.setCloudSubscriptionDetailed(
            targetEmailOrUid = customerEmail,
            tier = SubscriptionTier.ENTERPRISE.name,
            durationMonths = 3,
            customerName = "شبكة النور",
            adminEmail = "mosthassan.ye@gmail.com",
            source = "DIRECT_ADMIN"
        )
        assertTrue("Activation by email must succeed: ${firstRes.exceptionOrNull()}", firstRes.isSuccess)
        val first = firstRes.getOrThrow()
        assertEquals(customerUid, first.resolvedUid)
        assertEquals(SubscriptionTier.ENTERPRISE, first.tier)
        assertTrue(first.isActive)
        assertFalse(first.extendedFromExisting)

        val statusDoc = adapter.docs["users/$customerUid/subscription/status"]
        assertNotNull(statusDoc)
        assertEquals("ENTERPRISE", statusDoc?.get("tier"))
        assertEquals(true, statusDoc?.get("isActive"))

        val mirrorDoc = adapter.docs["admin_active_subscriptions/$customerUid"]
        assertNotNull("Mirror document in admin_active_subscriptions must be written", mirrorDoc)
        assertEquals(customerUid, mirrorDoc?.get("uid"))
        assertEquals(true, mirrorDoc?.get("isActive"))

        val clientNotifications = adapter.listCollection("users/$customerUid/notifications")
        assertTrue("Client activation notification must be written", clientNotifications.isNotEmpty())

        // 2) Renewal activation for 3 additional months -> cumulative extension
        val secondRes = syncManager.setCloudSubscriptionDetailed(
            targetEmailOrUid = customerEmail,
            tier = SubscriptionTier.ENTERPRISE.name,
            durationMonths = 3,
            customerName = "شبكة النور",
            adminEmail = "mosthassan.ye@gmail.com",
            source = "DIRECT_ADMIN"
        )
        assertTrue(secondRes.isSuccess)
        val second = secondRes.getOrThrow()
        assertTrue("Renewing an active subscription must extend cumulatively", second.extendedFromExisting)
        val addedDeltaMs = second.expirationEpochMs - first.expirationEpochMs
        val expected90DaysMs = 90L * 24L * 60L * 60L * 1000L
        assertTrue("Cumulative delta should be ~90 days, got $addedDeltaMs", addedDeltaMs >= expected90DaysMs - 5_000L)
    }

    @Test
    fun setCloudSubscriptionDetailed_rejectsHardwareIdAndLocalPlaceholder() = runBlocking {
        val adapter = InMemorySubscriptionFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = app,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = app),
            firestoreAdapter = adapter
        )

        val hwIdRes = syncManager.setCloudSubscriptionDetailed(
            targetEmailOrUid = "SAM-1234-ABCD-5678",
            tier = SubscriptionTier.ENTERPRISE.name,
            durationMonths = 3
        )
        assertTrue("Hardware ID SAM-* must be rejected", hwIdRes.isFailure)
        assertTrue(hwIdRes.exceptionOrNull()?.message.orEmpty().contains("SAM-"))

        val localRes = syncManager.setCloudSubscriptionDetailed(
            targetEmailOrUid = "LOCAL_998877",
            tier = SubscriptionTier.PRO.name,
            durationMonths = 3
        )
        assertTrue("LOCAL_* placeholder must be rejected", localRes.isFailure)
        assertTrue(adapter.docs.isEmpty())
    }

    @Test
    fun rejectSubscriptionRequest_updatesStatusAndWritesCustomerNotification() = runBlocking {
        val adapter = InMemorySubscriptionFirestoreAdapter(authUid = "admin_uid_1")
        val targetUid = "customer_uid_77"
        val reqId = "req_001"
        adapter.docs["subscription_requests/$reqId"] = SubscriptionRequest(
            id = reqId,
            userId = targetUid,
            userEmail = "client77@gmail.com",
            hardwareDeviceId = "SAM-AAAA-BBBB",
            customerName = "عميل 77",
            requestedTier = SubscriptionTier.ENTERPRISE,
            durationMonths = 3,
            currencyCode = "SAR",
            expectedAmount = 59L,
            paymentMethodId = "pm_1",
            paymentMethodName = "الكريمي",
            status = SubscriptionRequest.STATUS_PENDING
        ).toMap()

        val syncManager = FirestoreSyncManager(
            context = app,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = app),
            firestoreAdapter = adapter
        )

        val res = syncManager.rejectSubscriptionRequest(
            requestId = reqId,
            reason = "صورة الإيصال غير واضحة",
            adminEmail = "mosthassan.ye@gmail.com",
            targetUserId = targetUid
        )
        assertTrue(res.isSuccess)
        assertEquals(SubscriptionRequest.STATUS_REJECTED, adapter.docs["subscription_requests/$reqId"]?.get("status"))
        assertEquals("صورة الإيصال غير واضحة", adapter.docs["subscription_requests/$reqId"]?.get("rejectionReason"))

        val notifs = adapter.listCollection("users/$targetUid/notifications")
        assertEquals(1, notifs.size)
        assertTrue(notifs.first().second["body"].toString().contains("صورة الإيصال غير واضحة"))
    }

    @Test
    fun fetchAllSubscriptionRequests_propagatesErrors_neverReturnsSilentEmptyList() = runBlocking {
        val adapter = InMemorySubscriptionFirestoreAdapter()
        adapter.listRequestsException = FirebaseFirestoreException(
            "Missing or insufficient permissions",
            FirebaseFirestoreException.Code.PERMISSION_DENIED
        )
        val syncManager = FirestoreSyncManager(
            context = app,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = app),
            firestoreAdapter = adapter
        )

        val res = syncManager.fetchAllSubscriptionRequests(statusFilter = "PENDING")
        assertTrue("PERMISSION_DENIED must return Result.failure", res.isFailure)

        adapter.listRequestsException = FirebaseFirestoreException(
            "Service unavailable",
            FirebaseFirestoreException.Code.UNAVAILABLE
        )
        val res2 = syncManager.fetchAllSubscriptionRequests(statusFilter = "ALL")
        assertTrue("UNAVAILABLE must return Result.failure", res2.isFailure)
    }

    @Test
    fun temporaryReceiptCooldown_andDuplicatePendingRequestGuard_areEnforced() = runBlocking {
        // First 24h temporary unlock succeeds
        assertTrue(licenseManager.canGrantTemporaryReceiptAccess())
        val first = licenseManager.tryActivateTemporaryReceiptAccess(SubscriptionTier.PRO)
        assertTrue(first.isSuccess)
        assertTrue(first.getOrThrow().isTempReceiptActive)

        // Second attempt immediately afterwards must fail due to 30-day cooldown
        assertFalse(licenseManager.canGrantTemporaryReceiptAccess())
        val second = licenseManager.tryActivateTemporaryReceiptAccess(SubscriptionTier.PRO)
        assertTrue("Second 24h temp unlock within 30 days must fail", second.isFailure)

        // Duplicate PENDING request detection
        val adapter = InMemorySubscriptionFirestoreAdapter(authUid = "uid_pending_1")
        adapter.docs["subscription_requests/req_pending_1"] = SubscriptionRequest(
            id = "req_pending_1",
            userId = "uid_pending_1",
            userEmail = "pending@gmail.com",
            hardwareDeviceId = "SAM-1111-2222",
            customerName = "مستخدم",
            requestedTier = SubscriptionTier.PRO,
            durationMonths = 3,
            currencyCode = "SAR",
            expectedAmount = 29L,
            paymentMethodId = "pm_1",
            paymentMethodName = "الكريمي",
            status = SubscriptionRequest.STATUS_PENDING
        ).toMap()

        val syncManager = FirestoreSyncManager(
            context = app,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = app),
            firestoreAdapter = adapter
        )

        assertTrue(syncManager.hasPendingSubscriptionRequest("uid_pending_1"))
    }

    @Test
    fun inspectCustomerSubscription_andPlatformStats_detectMismatchAndCountPaidSubscribers() = runBlocking {
        val adapter = InMemorySubscriptionFirestoreAdapter(authUid = "admin_uid_1")
        val uid = "uid_pro_max_user_42"
        val email = "isp.owner@gmail.com"
        val now = System.currentTimeMillis()
        val futureExpiry = now + 60L * 24L * 60L * 60L * 1000L

        adapter.docs["users_by_email/${CloudUserIdentityBinding.sanitizeEmailKey(email)}"] = mapOf(
            "uid" to uid,
            "email" to email
        )
        // Phone heartbeat still reports FREE (hasn't synced yet)
        adapter.docs["users/$uid"] = mapOf(
            "email" to email,
            "currentPlan" to "FREE",
            "lastActiveAt" to now,
            "appVersion" to "7.1",
            "deviceModel" to "Samsung Galaxy A54"
        )
        // Cloud subscription is active ENTERPRISE
        adapter.docs["users/$uid/subscription/status"] = mapOf(
            "tier" to "ENTERPRISE",
            "isActive" to true,
            "expirationEpochMs" to futureExpiry,
            "customerName" to "شبكة السحاب",
            "userEmail" to email,
            "activatedBy" to "mosthassan.ye@gmail.com",
            "source" to "DIRECT_ADMIN",
            "updatedAt" to now
        )
        adapter.docs["admin_active_subscriptions/$uid"] = mapOf(
            "uid" to uid,
            "tier" to "ENTERPRISE",
            "isActive" to true,
            "expirationEpochMs" to futureExpiry,
            "customerName" to "شبكة السحاب",
            "userEmail" to email,
            "updatedAt" to now
        )

        val syncManager = FirestoreSyncManager(
            context = app,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = app),
            firestoreAdapter = adapter
        )

        val inspectionRes = syncManager.inspectCustomerSubscription(email)
        assertTrue(inspectionRes.isSuccess)
        val inspection = inspectionRes.getOrThrow()
        assertEquals(uid, inspection.resolvedUid)
        assertEquals(SubscriptionTier.ENTERPRISE, inspection.cloudTier)
        assertTrue(inspection.cloudIsActive)
        assertEquals("FREE", inspection.phoneCurrentPlan)
        assertFalse("Inspector must flag cloud ENTERPRISE vs phone FREE mismatch", inspection.isPhoneInSyncWithCloud)

        val activeListRes = syncManager.fetchActiveCloudSubscriptions()
        assertTrue(activeListRes.isSuccess)
        assertEquals(1, activeListRes.getOrThrow().size)
        assertEquals(uid, activeListRes.getOrThrow().first().uid)

        val statsRes = syncManager.fetchPlatformUserStats()
        assertTrue(statsRes.isSuccess)
        val stats = statsRes.getOrThrow()
        assertEquals(1, stats.totalAccounts)
        assertEquals("Platform paidSubscribers must count active mirror subscriptions even when heartbeat is FREE", 1, stats.paidSubscribers)
    }
}
