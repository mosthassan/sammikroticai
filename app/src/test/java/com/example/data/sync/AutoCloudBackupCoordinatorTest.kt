package com.example.data.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.data.auth.AppUserRole
import com.example.data.auth.TenantIsolationManager
import com.example.data.ledger.LedgerWriter
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PartyEntity
import com.example.data.network.NetworkRepository
import com.example.domain.usecase.BackupRestoreUseCase
import kotlinx.coroutines.delay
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
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoCloudBackupCoordinatorTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var networkRepository: NetworkRepository
    private lateinit var backupRestoreUseCase: BackupRestoreUseCase

    class FakeFirestoreAdapter : FirestoreAdapter {
        val store = linkedMapOf<String, Map<String, Any?>>()
        var failWrites = false

        override fun isAvailable(): Boolean = true

        override suspend fun get(path: String): Map<String, Any?>? = store[path]

        override suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean) {
            if (failWrites) {
                throw IOException("Simulated offline network")
            }
            if (merge && store.containsKey(path)) {
                val merged = LinkedHashMap<String, Any?>(store[path].orEmpty())
                merged.putAll(data)
                store[path] = merged
            } else {
                store[path] = data
            }
        }

        override suspend fun delete(path: String) {
            store.remove(path)
        }

        override suspend fun listCollection(collectionPath: String): List<Pair<String, Map<String, Any?>>> {
            val prefix = collectionPath.trim('/') + "/"
            return store.filterKeys { key ->
                if (key.startsWith(prefix)) {
                    !key.removePrefix(prefix).contains("/")
                } else false
            }.map { (k, v) -> k.substringAfterLast("/") to v }
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AutoCloudBackupCoordinator.resetTestHooks()
        AutoCloudBackupCoordinator.resetForTenantSwitch(context)
        context.getSharedPreferences("firebase_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sammikrotik_secure_passphrase_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        TenantIsolationManager.clearActiveTenantUid(context)

        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(object : androidx.room.RoomDatabase.Callback() {
                override fun onCreate(sdb: androidx.sqlite.db.SupportSQLiteDatabase) {
                    AppDatabase.installTriggers(sdb)
                    AppDatabase.seedDefaultData(sdb)
                }
            })
            .build()
        // Trigger DB creation before attaching observer
        runBlocking { db.organizationDao().getOrganizationSync() }

        networkRepository = NetworkRepository(context)
        backupRestoreUseCase = BackupRestoreUseCase(
            db = db,
            deviceDao = networkRepository,
            networkRepository = networkRepository,
            context = context
        )
    }

    @After
    fun tearDown() {
        AutoCloudBackupCoordinator.resetTestHooks()
        AutoCloudBackupCoordinator.resetForTenantSwitch(context)
        db.close()
    }

    private fun setupOwnerSession(uid: String = "owner_uid_1", email: String = "owner@example.com") {
        TenantIsolationManager.setActiveTenantUid(context, uid)
        context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("user_role", AppUserRole.NETWORK_OWNER.name)
            .putString("user_email", email)
            .putString("user_uid", uid)
            .putBoolean("onboarding_complete", true)
            .commit()
        AutoCloudBackupCoordinator.authUserUidOverride = { uid }
        AutoCloudBackupCoordinator.authUserEmailOverride = { email }
    }

    @Test
    fun roomVoucherMutation_triggersInvalidationTrackerAndDebouncedAutoBackup() = runBlocking {
        setupOwnerSession()
        val scheduledWorkers = AtomicInteger(0)
        val executedUploads = AtomicInteger(0)
        AutoCloudBackupCoordinator.debounceDelayMs = 80L
        AutoCloudBackupCoordinator.workSchedulerOverride = { _, _ -> scheduledWorkers.incrementAndGet() }
        AutoCloudBackupCoordinator.syncExecutorOverride = { _, _ ->
            executedUploads.incrementAndGet()
            Result.success("ok")
        }

        AutoCloudBackupCoordinator.attachDatabaseObserver(context, db)
        db.invalidationTracker.refreshVersionsSync()

        // Insert party and post a receipt voucher via LedgerWriter (unchanged IFRS pipeline)
        val party = PartyEntity(
            id = "pos_party_1",
            name = "بقالة الأمل",
            phone = "771234567",
            isCustomer = true
        )
        db.partyDao().insertParty(party)
        val writer = LedgerWriter(db, enableInvariantValidation = false)
        writer.postCustomerReceipt(
            partyId = party.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = 2026,
            dateEpochDay = 20500L,
            amountOrigMinor = 10_000L,
            currency = CurrencyCode.YER,
            exchangeRate = ExchangeRate.parity(CurrencyCode.YER),
            notes = "سند قبض اختبار"
        )

        db.invalidationTracker.refreshVersionsSync()
        delay(250L)

        assertTrue("Room mutations should schedule background safety worker", scheduledWorkers.get() >= 1)
        assertEquals("Rapid Room commits should coalesce into 1 debounced upload", 1, executedUploads.get())
        assertFalse("Dirty flag must clear after successful debounced upload", AutoCloudBackupCoordinator.isDirty(context))
        assertEquals(AutoCloudBackupPhase.SYNCED, AutoCloudBackupCoordinator.status.value.phase)
    }

    @Test
    fun concurrentEditDuringUpload_preservesDirtyFlagAndTriggersFollowUpSync() = runBlocking {
        setupOwnerSession()
        val uploadCount = AtomicInteger(0)
        AutoCloudBackupCoordinator.debounceDelayMs = 60L
        AutoCloudBackupCoordinator.workSchedulerOverride = { _, _ -> }
        AutoCloudBackupCoordinator.syncExecutorOverride = { ctx, _ ->
            val attempt = uploadCount.incrementAndGet()
            if (attempt == 1) {
                // Simulate user saving another record while upload #1 is still in flight
                AutoCloudBackupCoordinator.markDirty(ctx, "concurrent_voucher", scheduleDebounce = false)
            }
            Result.success("ok_$attempt")
        }

        AutoCloudBackupCoordinator.markDirty(context, "initial_voucher", scheduleDebounce = true)
        delay(350L)

        assertTrue("Concurrent edit during upload #1 must cause a second upload", uploadCount.get() >= 2)
        assertFalse("Dirty flag must clear only after latest sequence completes", AutoCloudBackupCoordinator.isDirty(context))
        assertEquals(AutoCloudBackupPhase.SYNCED, AutoCloudBackupCoordinator.status.value.phase)
    }

    @Test
    fun customEncryptionEnabledWithoutSavedPassphrase_fallsBackToAccountKeyForAutoSyncAndRestoresCleanly() = runBlocking {
        val uid = "owner_uid_fallback"
        val email = "fallback@example.com"
        setupOwnerSession(uid, email)

        // Default state: isEncryptionEnabled == true, NO passphrase saved on device
        val passphraseStorage = BackupPassphraseStorage(context)
        assertTrue(passphraseStorage.isEncryptionEnabled(email))
        assertFalse(passphraseStorage.hasSavedPassphrase(email))

        val adapter = FakeFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = backupRestoreUseCase,
            networkRepository = networkRepository,
            firestoreAdapter = adapter,
            activeRoleProvider = { AppUserRole.NETWORK_OWNER },
            authUidProvider = { uid }
        )

        // Post a receipt voucher that must survive uninstall/reinstall
        val posParty = PartyEntity(id = "pos_1", name = "نقطة السلام", phone = "770001122", isCustomer = true)
        db.partyDao().insertParty(posParty)
        val writer = LedgerWriter(db, enableInvariantValidation = false)
        val receipt = writer.postCustomerReceipt(
            partyId = posParty.id,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = 2026,
            dateEpochDay = 20505L,
            amountOrigMinor = 50_000L,
            currency = CurrencyCode.YER,
            exchangeRate = ExchangeRate.parity(CurrencyCode.YER),
            notes = "سند قبض نقطة السلام"
        )

        // Push WITHOUT explicit passphrase (automatic sync path)
        val pushRes = syncManager.syncPush(
            uid = uid,
            userEmail = email,
            passphrase = "",
            allowAccountKeyFallbackOnMissingPassphrase = true
        )
        assertTrue("Auto push should succeed using account-bound fallback: ${pushRes.exceptionOrNull()}", pushRes.isSuccess)

        val remoteMeta = syncManager.checkRemoteBackup(uid, email)
        assertNotNull(remoteMeta)
        assertFalse("Manifest isEncrypted must be false for account-derived key auto-restore", remoteMeta!!.isEncrypted)

        // Simulate fresh reinstall (wipe local workspace)
        TenantIsolationManager.wipeLocalTenantWorkspace(
            context = context,
            db = db,
            networkRepository = networkRepository
        )
        assertEquals(0, db.documentDao().getAllDocumentsSync().size)

        // Restore using same Google account without passphrase prompt
        setupOwnerSession(uid, email)
        val pullRes = syncManager.syncPull(uid = uid, userEmail = email, passphrase = "")
        assertTrue("Auto restore should decrypt account-bound backup: ${pullRes.exceptionOrNull()}", pullRes.isSuccess)

        val restoredDocs = db.documentDao().getAllDocumentsSync()
        assertTrue("Restored DB must contain the receipt voucher", restoredDocs.any { it.id == receipt.id && it.totalMinor == 50_000L })
        assertFalse("Restoring from cloud must not re-mark workspace dirty", AutoCloudBackupCoordinator.isDirty(context))
    }

    @Test
    fun offlinePushFailure_setsWaitingForNetworkStateAndPreservesDirtyFlag() = runBlocking {
        val uid = "owner_offline"
        val email = "offline@example.com"
        setupOwnerSession(uid, email)

        val adapter = FakeFirestoreAdapter().apply { failWrites = true }
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = backupRestoreUseCase,
            networkRepository = networkRepository,
            firestoreAdapter = adapter,
            activeRoleProvider = { AppUserRole.NETWORK_OWNER },
            authUidProvider = { uid }
        )

        AutoCloudBackupCoordinator.workSchedulerOverride = { _, _ -> }
        AutoCloudBackupCoordinator.markDirty(context, "offline_voucher", scheduleDebounce = false)
        assertTrue(AutoCloudBackupCoordinator.isDirty(context))

        val res = syncManager.syncPush(uid = uid, userEmail = email, allowAccountKeyFallbackOnMissingPassphrase = true)
        assertTrue(res.isFailure)
        assertTrue("Dirty flag must survive offline failure", AutoCloudBackupCoordinator.isDirty(context))
        assertEquals(AutoCloudBackupPhase.WAITING_FOR_NETWORK, AutoCloudBackupCoordinator.status.value.phase)
    }

    @Test
    fun nonOwnerOrDisabledAutoSync_neverExecutesAutoUpload() = runBlocking {
        val uploads = AtomicInteger(0)
        AutoCloudBackupCoordinator.debounceDelayMs = 40L
        AutoCloudBackupCoordinator.workSchedulerOverride = { _, _ -> }
        AutoCloudBackupCoordinator.syncExecutorOverride = { _, _ ->
            uploads.incrementAndGet()
            Result.success("ok")
        }

        // Case A: POS Merchant role
        TenantIsolationManager.setActiveTenantUid(context, "pos_uid")
        context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("user_role", AppUserRole.POS_MERCHANT.name)
            .putString("user_email", "pos@example.com")
            .putBoolean("onboarding_complete", true)
            .commit()

        AutoCloudBackupCoordinator.markDirty(context, "pos_action", scheduleDebounce = true)
        delay(100L)
        assertEquals(0, uploads.get())
        assertFalse(AutoCloudBackupCoordinator.isDirty(context))

        // Case B: Network Owner with autoSync disabled
        setupOwnerSession("owner_disabled", "disabled@example.com")
        context.getSharedPreferences("firebase_sync_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("auto_sync_enabled", false)
            .commit()

        AutoCloudBackupCoordinator.markDirty(context, "owner_edit_when_disabled", scheduleDebounce = true)
        delay(100L)
        assertEquals("Disabled auto-sync must not upload", 0, uploads.get())
        assertTrue("Dirty marker still records unsynced local state", AutoCloudBackupCoordinator.isDirty(context))
        assertEquals(AutoCloudBackupPhase.DISABLED, AutoCloudBackupCoordinator.status.value.phase)
    }
}
