package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.CurrencyCode
import com.example.core.model.RateZone
import com.example.data.auth.AppUserRole
import com.example.data.auth.TenantIsolationManager
import com.example.data.auth.UserSession
import com.example.data.local.AppDatabase
import com.example.data.local.entity.AiTrainingExampleEntity
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.DocumentEntity
import com.example.data.local.entity.DocumentItemEntity
import com.example.data.local.entity.FiscalPeriodEntity
import com.example.data.local.entity.IdempotencyKeyEntity
import com.example.data.local.entity.NumberSequenceEntity
import com.example.data.local.entity.OrganizationEntity
import com.example.data.local.entity.TreasuryAccountEntity
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.network.remote.FirebaseCloudTunnelAuthProvider
import com.example.data.network.remote.RemoteAccessProvisioner
import com.example.data.reseller.AppResellerRepository
import com.example.data.reseller.ResellerTransactionEngine
import com.example.data.sync.FirestoreSyncManager
import com.example.data.wallet.PendingWalletVoucherDispatch
import com.example.data.wallet.PosWalletReservationPolicy
import com.example.data.wallet.WalletVoucher
import com.example.data.wallet.WalletVoucherStatus
import com.example.domain.ai.AiPiiSanitizer
import com.example.domain.network.RouterOsTerminalEngine
import com.example.domain.subscription.ActivationVoucher
import com.example.domain.subscription.ActivationVoucherStatus
import com.example.domain.subscription.ResellerQuotaKey
import com.example.domain.subscription.SubscriptionTier
import com.example.domain.usecase.BackupRestoreUseCase
import com.example.ui.cardstudio.CardStudioViewModel
import com.example.ui.viewmodel.CloudAuthSessionViewModel
import com.example.util.AppBackupData
import com.example.util.DataJsonHelper
import com.example.util.LicenseManager
import com.example.util.PdfDocumentGenerator
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuditRemediationVerificationTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.createInMemory(context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun migration3To4_deduplicatesEntryNumbersAndUpdatesNextValueColumn() {
        val dbName = "migration_3_4_audit_test.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(sdb: SupportSQLiteDatabase) {
                        sdb.execSQL("CREATE TABLE organizations (id TEXT NOT NULL PRIMARY KEY)")
                        sdb.execSQL("CREATE TABLE documents (id TEXT NOT NULL PRIMARY KEY)")
                        sdb.execSQL(
                            """
                            CREATE TABLE journal_entries (
                                id TEXT NOT NULL PRIMARY KEY,
                                entryNumber INTEGER NOT NULL,
                                dateEpochDay INTEGER NOT NULL,
                                fiscalYear INTEGER NOT NULL,
                                documentId TEXT,
                                description TEXT NOT NULL,
                                isReversal INTEGER NOT NULL DEFAULT 0,
                                reversesEntryId TEXT,
                                createdAt INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        sdb.execSQL(
                            """
                            CREATE TABLE number_sequences (
                                docType TEXT NOT NULL,
                                fiscalYear INTEGER NOT NULL,
                                nextValue INTEGER NOT NULL,
                                PRIMARY KEY(docType, fiscalYear)
                            )
                            """.trimIndent()
                        )
                        // Insert duplicate entryNumber values (10, 10, 11) to test collision-free deduplication
                        sdb.execSQL("INSERT INTO journal_entries VALUES ('e1', 10, 20000, 2026, NULL, 'First', 0, NULL, 100)")
                        sdb.execSQL("INSERT INTO journal_entries VALUES ('e2', 10, 20000, 2026, NULL, 'Second', 0, NULL, 200)")
                        sdb.execSQL("INSERT INTO journal_entries VALUES ('e3', 11, 20000, 2026, NULL, 'Third', 0, NULL, 300)")
                        sdb.execSQL("INSERT INTO journal_entries VALUES ('e4', 10, 20000, 2026, NULL, 'Fourth', 0, NULL, 400)")
                    }

                    override fun onUpgrade(sdb: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sdb = helper.writableDatabase
            AppDatabase.MIGRATION_3_4.migrate(sdb)

            val numbers = mutableListOf<Long>()
            sdb.query("SELECT entryNumber FROM journal_entries ORDER BY entryNumber ASC").use { c ->
                while (c.moveToNext()) numbers.add(c.getLong(0))
            }
            assertEquals(4, numbers.size)
            assertEquals(4, numbers.toSet().size)

            val nextSeq = sdb.query("SELECT nextValue FROM number_sequences WHERE docType = 'JOURNAL_ENTRY' AND fiscalYear = 0").use { c ->
                assertTrue(c.moveToFirst())
                c.getLong(0)
            }
            assertEquals(numbers.max() + 1L, nextSeq)
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun backupExport_includesInactiveTreasuriesAndRollbackProtectsNonSqliteFiles() = runTest {
        db.treasuryDao().insertTreasury(
            TreasuryAccountEntity(
                id = "TR_ARCHIVED_USD",
                name = "خزينة دولار مؤرشفة",
                currency = CurrencyCode.USD.name,
                glAccountCode = "1101",
                isActive = false,
                allowNegative = false
            )
        )
        val useCase = BackupRestoreUseCase(db = db, context = context)
        val exportedJson = useCase.exportDatabaseToJson()
        val exportedRoot = JSONObject(exportedJson)
        val treasuriesArr = exportedRoot.getJSONArray("treasuries")
        var foundArchived = false
        for (i in 0 until treasuriesArr.length()) {
            val t = treasuriesArr.getJSONObject(i)
            if (t.optString("id") == "TR_ARCHIVED_USD" && !t.optBoolean("isActive", true)) {
                foundArchived = true
            }
        }
        assertTrue("Archived inactive treasury must be included in backup export", foundArchived)

        // Verify that a corrupted backup aborts restore BEFORE touching non-SQLite prefs
        val profilePrefs = context.getSharedPreferences("sammikrotik_network_prefs", Context.MODE_PRIVATE)
        profilePrefs.edit().putString("network_name", "OriginalSafeNet").commit()

        val corruptJson = JSONObject(exportedJson).apply {
            put("sha256", "0000000000000000000000000000000000000000000000000000000000000000")
            put("network_profile", JSONObject().put("networkName", "CorruptedNet"))
        }.toString()

        val restoreResult = useCase.restoreDatabaseFromJson(corruptJson)
        assertTrue(restoreResult.isFailure)
        assertEquals("OriginalSafeNet", profilePrefs.getString("network_name", ""))
    }

    @Test
    fun tenantIsolationManager_wipesWalletQueuesCacheDirsAiCacheAndLicense() = runTest {
        val pendingVouchers = File(context.filesDir, "pending_wallet_vouchers_queue.json").apply { writeText("[]") }
        val pendingTransfers = File(context.filesDir, "pending_voucher_transfers_queue.json").apply { writeText("[]") }
        val backupsCache = File(context.cacheDir, "backups").apply { mkdirs() }
        val backupMarker = File(backupsCache, "secret.json").apply { writeText("{}") }
        val scriptsCache = File(context.cacheDir, "scripts").apply { mkdirs() }
        val scriptMarker = File(scriptsCache, "router.rsc").apply { writeText("/export") }
        val aiCache = context.getSharedPreferences("sam_ai_knowledge_cache", Context.MODE_PRIVATE)
        aiCache.edit().putString("rules_json", "[{\"id\":\"1\"}]").commit()
        val licenseBefore = LicenseManager(context)
        licenseBefore.applyCloudSubscription(
            tierName = SubscriptionTier.ENTERPRISE.name,
            expirationEpochMs = System.currentTimeMillis() + 30L * 24L * 60L * 60L * 1000L,
            customerName = "Tenant A"
        )
        assertEquals(SubscriptionTier.ENTERPRISE, licenseBefore.subscriptionStatus.value.tier)

        TenantIsolationManager.wipeLocalTenantWorkspace(context, db)

        assertFalse(pendingVouchers.exists())
        assertFalse(pendingTransfers.exists())
        assertFalse(backupMarker.exists())
        assertFalse(scriptMarker.exists())
        assertTrue(aiCache.all.isEmpty())
        val licenseAfter = LicenseManager(context)
        assertEquals(SubscriptionTier.FREE, licenseAfter.subscriptionStatus.value.tier)
    }

    @Test
    fun aiPiiSanitizer_redactsEmailsAndHyphenatedRouterOsSecrets() {
        val raw = "user@example.com /interface/wireguard/peers/add preshared-key=MySecretKey123 private-key=\"PrivKeyXYZ\" shared-secret=RadSec99 passphrase=WifiPass2026"
        val sanitized = AiPiiSanitizer.sanitize(raw)

        assertFalse(sanitized.contains("user@example.com"))
        assertTrue(sanitized.contains("<EMAIL>"))
        assertFalse(sanitized.contains("MySecretKey123"))
        assertFalse(sanitized.contains("PrivKeyXYZ"))
        assertFalse(sanitized.contains("RadSec99"))
        assertFalse(sanitized.contains("WifiPass2026"))
        assertTrue(sanitized.contains("preshared-key=<SECRET>"))
        assertTrue(sanitized.contains("private-key=<SECRET>"))
        assertTrue(sanitized.contains("shared-secret=<SECRET>"))
        assertTrue(sanitized.contains("passphrase=<SECRET>"))
    }

    @Test
    fun routerConnectionProfile_isConnectableAcceptsCloudOnlyProfiles() {
        val cloudOnly = RouterConnectionProfile(
            name = "Cloud Router",
            connectionType = RouterConnectionType.CLOUD,
            host = "",
            cloudRouterId = "rtr_cloud_01",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )
        val unconfigured = RouterConnectionProfile(
            name = "Empty Router",
            connectionType = RouterConnectionType.IP,
            host = ""
        )

        assertTrue(cloudOnly.isConnectable)
        assertFalse(unconfigured.isConnectable)
    }

    @Test
    fun appResellerRepository_rejectsUnsupportedDirectDeviceActivation() = runTest {
        val repo = AppResellerRepository(context)
        val res = repo.issueVoucherOrDirectActivate(
            resellerUid = "reseller_uid_1",
            quotaKey = com.example.domain.subscription.ResellerQuotaKey.PRO_3M,
            salePriceSar = 45L,
            directDeviceId = "DEVICE-12345"
        )
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("كود"))
    }

    @Test
    fun dataJsonHelper_parsesMonetaryDecimalsWithoutFloatingPointDrift() {
        val json = """
            [
              {
                "vendorName": "Upstream Fiber Co",
                "currency": "USD",
                "exchangeRate": 535.0,
                "items": [
                  { "description": "Fiber Link", "quantity": 1, "unit_price": 19.99 }
                ]
              }
            ]
        """.trimIndent()
        val drafts = DataJsonHelper.parsePurchasesFromJson(json)
        assertEquals(1, drafts.size)
        assertEquals(1999L, drafts.first().items.first().unitPriceMinor)
    }

    @Test
    fun firestoreRulesAndIndexes_enforceHardenedSecurityInvariants() {
        val repoRoot = resolveRepoRoot()
        val rulesFile = File(repoRoot, "firestore.rules")
        assertTrue("firestore.rules must exist at repo root", rulesFile.exists())
        val rules = rulesFile.readText()

        assertTrue(rules.contains("request.auth.token.get('email_verified', false) == true"))
        assertTrue(rules.contains("function isTargetMemberOfNetwork(targetUid, netId)"))
        assertTrue(rules.contains("function isValidResellerQuotaSpec(quotaKey, tier, durationMonths)"))
        assertTrue(rules.contains("affectedKeys().hasOnly(['status', 'soldAt', 'soldBy', 'soldByName', 'customerPhone'])"))
        assertTrue(rules.contains(".hasOnly(['status', 'usedByUid', 'usedByDeviceId', 'usedAtEpochMs'])"))
        assertFalse(
            "Self-claim !exists(.../users/...) bypass must be removed",
            rules.contains("!exists(/databases/\$(database)/documents/users/\$(request.auth.uid))")
        )

        val indexesFile = File(repoRoot, "firestore.indexes.json")
        assertTrue("firestore.indexes.json must exist at repo root", indexesFile.exists())
        val indexesJson = JSONObject(indexesFile.readText())
        assertTrue(indexesJson.getJSONArray("indexes").length() >= 5)

        // Direct field access in allow list (no resource.data.get(...) which breaks Firestore query validation)
        assertTrue(rules.contains("resource.data.userId == request.auth.uid"))
        assertTrue(rules.contains("resource.data.issuedByResellerUid == request.auth.uid"))
        assertTrue(rules.contains("resource.data.usedByUid == request.auth.uid"))
        assertTrue(rules.contains("resource.data.resellerUid == request.auth.uid"))
        assertFalse(rules.contains("allow list: if isSystemAdmin() || resource.data.get("))
        // Activation voucher timestamp bounded by server request.time
        assertTrue(rules.contains("request.time.toMillis() - 86400000"))
        assertTrue(rules.contains("request.time.toMillis() + 300000"))
        // Composite index for agent issuedByUid voucher_transfers query
        assertTrue(indexesFile.readText().contains("\"fieldPath\": \"issuedByUid\""))
    }

    @Test
    fun cloudSessionVerification_acceptsRealUidAndLegacySanitizedEmailUidInRelease() {
        val email = "admin@samtecai.com"
        val realUidSession = UserSession(
            email = email,
            displayName = "Admin",
            uid = "firebase_uid_real_123",
            role = AppUserRole.NETWORK_OWNER,
            networkId = "firebase_uid_real_123"
        )
        val legacySanitizedSession = UserSession(
            email = email,
            displayName = "Admin",
            uid = "admin_at_samtecai_com",
            role = AppUserRole.NETWORK_OWNER,
            networkId = "admin_at_samtecai_com"
        )
        val localPlaceholderSession = UserSession(
            email = email,
            displayName = "Admin",
            uid = "LOCAL_ABC123",
            role = AppUserRole.NETWORK_OWNER,
            networkId = "DEFAULT_ORG"
        )

        assertTrue(
            CloudAuthSessionViewModel.evaluateVerifiedCloudSession(
                session = realUidSession,
                fbUid = "firebase_uid_real_123",
                fbEmail = email,
                fbEmailVerified = true,
                isDebugBuild = false
            )
        )
        assertTrue(
            CloudAuthSessionViewModel.evaluateVerifiedCloudSession(
                session = legacySanitizedSession,
                fbUid = "firebase_uid_real_123",
                fbEmail = email,
                fbEmailVerified = true,
                isDebugBuild = false
            )
        )
        assertFalse(
            "Unverified email must be rejected in Release",
            CloudAuthSessionViewModel.evaluateVerifiedCloudSession(
                session = realUidSession,
                fbUid = "firebase_uid_real_123",
                fbEmail = email,
                fbEmailVerified = false,
                isDebugBuild = false
            )
        )
        assertFalse(
            "Mismatched email must be rejected in Release",
            CloudAuthSessionViewModel.evaluateVerifiedCloudSession(
                session = legacySanitizedSession,
                fbUid = "firebase_uid_real_123",
                fbEmail = "other@samtecai.com",
                fbEmailVerified = true,
                isDebugBuild = false
            )
        )
        assertFalse(
            "LOCAL_* placeholder session must be rejected in Release",
            CloudAuthSessionViewModel.evaluateVerifiedCloudSession(
                session = localPlaceholderSession,
                fbUid = "firebase_uid_real_123",
                fbEmail = email,
                fbEmailVerified = true,
                isDebugBuild = false
            )
        )
    }

    @Test
    fun backupRestore_wipesPreviouslyUnwipedTablesAndSyncsFunctionalCurrency() = runTest {
        val originalCurrency = CurrencyCode.FUNCTIONAL
        val originalZone = RateZone.DEFAULT
        try {
            // Export a clean SAR/ADEN organization snapshot
            val existingOrg = db.organizationDao().getOrganizationSync()
            if (existingOrg != null) {
                db.organizationDao().updateOrganization(
                    existingOrg.copy(
                        name = "Test Restored Net",
                        functionalCurrency = CurrencyCode.SAR.name,
                        primaryRateZone = RateZone.ADEN.name
                    )
                )
            } else {
                db.organizationDao().insertOrganization(
                    OrganizationEntity(
                        id = "ORG_DEFAULT",
                        name = "Test Restored Net",
                        functionalCurrency = CurrencyCode.SAR.name,
                        primaryRateZone = RateZone.ADEN.name,
                        createdAt = 1000L
                    )
                )
            }
            val useCase = BackupRestoreUseCase(db = db, context = context)
            val cleanBackupJson = useCase.exportDatabaseToJson()

            // Pollute local DB with extra treasury + reset organization to YER/SANAA
            db.treasuryDao().insertTreasury(
                TreasuryAccountEntity(
                    id = "TR_STALE_EXTRA",
                    name = "Stale Extra Vault",
                    currency = CurrencyCode.USD.name,
                    glAccountCode = "1101",
                    isActive = true,
                    allowNegative = false
                )
            )
            CurrencyCode.FUNCTIONAL = CurrencyCode.YER
            RateZone.DEFAULT = RateZone.SANAA

            val restoreResult = useCase.restoreDatabaseFromJson(cleanBackupJson)
            assertTrue("Restore must succeed: ${restoreResult.exceptionOrNull()}", restoreResult.isSuccess)

            val remainingTreasuries = db.treasuryDao().getAllTreasuriesIncludingInactiveSync()
            assertFalse(
                "Stale treasury not present in backup must be wiped on restore",
                remainingTreasuries.any { it.id == "TR_STALE_EXTRA" }
            )
            assertEquals(CurrencyCode.SAR, CurrencyCode.FUNCTIONAL)
            assertEquals(RateZone.ADEN, RateZone.DEFAULT)

            // Static guardrail: BackupRestoreUseCase must never use INSERT OR REPLACE
            val repoRoot = resolveRepoRoot()
            val backupSource = File(
                repoRoot,
                "app/src/main/java/com/example/domain/usecase/BackupRestoreUseCase.kt"
            ).readText()
            assertFalse(backupSource.contains("INSERT OR REPLACE", ignoreCase = true))
        } finally {
            CurrencyCode.FUNCTIONAL = originalCurrency
            RateZone.DEFAULT = originalZone
        }
    }

    @Test
    fun routerOsTerminalEngine_flagsHighRiskCommandsAsDestructive() {
        val dangerousCommands = listOf(
            "/system backup load name=old.backup",
            "/disk format-drive 0",
            "/import file-name=config.rsc",
            "/system script run script1",
            "/user set admin password=newpass",
            "/ip service set api disabled=yes"
        )
        dangerousCommands.forEach { cmd ->
            val assessment = RouterOsTerminalEngine.assessCommandRisk(cmd)
            assertEquals(
                "Expected DESTRUCTIVE risk level for command: $cmd",
                RouterOsTerminalEngine.CommandRiskLevel.DESTRUCTIVE,
                assessment.level
            )
        }
    }

    @Test
    fun posWalletReconciliation_clearsPendingWhenVoucherDisappearsFromCloudList() {
        val pending = PendingWalletVoucherDispatch(
            voucherId = "v_missing",
            code = "12345678",
            profileName = "500",
            price = 500L,
            networkId = "net_1",
            holderId = "merchant_1",
            formattedMessage = "msg"
        )
        val otherVoucher = WalletVoucher(
            id = "v_other",
            code = "87654321",
            profileName = "500",
            price = 500L,
            networkId = "net_1",
            holderId = "merchant_1",
            status = WalletVoucherStatus.AVAILABLE
        )
        assertNull(
            PosWalletReservationPolicy.reconcilePendingWithCloud(
                pending = pending,
                cloudVouchers = listOf(otherVoucher),
                activeHolderId = "merchant_1",
                activeNetworkId = "net_1"
            )
        )
        // Still preserved when cloud list is empty (offline / initial sync)
        assertNotNull(
            PosWalletReservationPolicy.reconcilePendingWithCloud(
                pending = pending,
                cloudVouchers = emptyList(),
                activeHolderId = "merchant_1",
                activeNetworkId = "net_1"
            )
        )
    }

    @Test
    fun resellerVoucherRedemption_isIdempotentForSameUserAndDeviceOnly() {
        val usedVoucher = ActivationVoucher(
            voucherCode = "ABCD1234EFGH",
            quotaKey = ResellerQuotaKey.PRO_3M.key,
            tier = SubscriptionTier.PRO,
            durationMonths = 3,
            issuedByResellerUid = "reseller_1",
            status = ActivationVoucherStatus.USED,
            usedByUid = "user_1",
            usedByDeviceId = "dev_1",
            usedAtEpochMs = 1_700_000_000_000L
        )
        val retrySame = ResellerTransactionEngine.executeVoucherRedemption(
            voucher = usedVoucher,
            redeemerUid = "user_1",
            hardwareDeviceId = "dev_1"
        )
        assertTrue("Same user+device retry must succeed idempotently", retrySame.isSuccess)

        val retryOtherUser = ResellerTransactionEngine.executeVoucherRedemption(
            voucher = usedVoucher,
            redeemerUid = "user_2",
            hardwareDeviceId = "dev_1"
        )
        assertTrue("Different user must be rejected", retryOtherUser.isFailure)
    }

    @Test
    fun dataJsonHelper_classifiesPurchasesByExplicitFieldsNotKeywords() {
        val json = """
            [
              {
                "vendorName": "Hardware Vendor",
                "currency": "YER",
                "exchangeRate": 1.0,
                "items": [
                  { "description": "صيانة راوتر رئيسي", "quantity": 1, "unit_price": 5000, "isAsset": false },
                  { "description": "MikroTik CCR2004", "quantity": 1, "unit_price": 100000, "isAsset": true }
                ]
              }
            ]
        """.trimIndent()
        val drafts = DataJsonHelper.parsePurchasesFromJson(json)
        assertEquals(1, drafts.size)
        val items = drafts.first().items
        assertEquals(2, items.size)
        assertFalse("Explicit isAsset=false must override keyword matching", items[0].isAsset)
        assertEquals("5101", items[0].accountCode)
        assertTrue("Explicit isAsset=true must classify as fixed asset", items[1].isAsset)
        assertEquals("1501", items[1].accountCode)
    }

    @Test
    fun remoteAccessProvisioner_sanitizeRouterIdMatchesCloudRelayContract() {
        val sanitized = RemoteAccessProvisioner.sanitizeRouterId("rtr.bad/id:01!")
        assertTrue(
            "Sanitized routerId '$sanitized' must match ^[A-Za-z0-9_-]{3,64}$",
            Regex("^[A-Za-z0-9_-]{3,64}$").matches(sanitized)
        )
        assertFalse(sanitized.contains("."))
    }

    @Test
    fun firestoreSyncManager_sourceGuardrailsVerifyExplicitTargetUidAndNetworkScopedAgentQueries() {
        val repoRoot = resolveRepoRoot()
        val syncSource = File(
            repoRoot,
            "app/src/main/java/com/example/data/sync/FirestoreSyncManager.kt"
        ).readText()
        assertTrue(
            "fetchRedeemedVouchersForUser must prefer explicit uid parameter over currentAuthUid",
            syncSource.contains("val effectiveUid = uid.trim().ifBlank { adapter.currentAuthUid()?.trim().orEmpty() }")
        )
        assertTrue(
            "Agent voucher_transfers queries must scope by networkId",
            syncSource.contains(".whereEqualTo(\"networkId\", safeNetId)")
        )
    }

    @Test
    fun cloudAuthSessionViewModel_stopsListenersWhenSessionIsNullEvenIfFirebaseUserExists() {
        // Simulates performProtectedLogout calling authManager.signOut() before googleAuthManager.signOut()
        val uidWhenLoggedOut = CloudAuthSessionViewModel.resolveActiveListenerUid(
            session = null,
            authenticatedFirebaseUid = "firebase_uid_still_signing_out"
        )
        assertEquals(
            "Null session must always return empty UID so realtime listeners tear down immediately",
            "",
            uidWhenLoggedOut
        )

        val activeSession = UserSession(
            email = "owner@isp.com",
            displayName = "Owner",
            uid = "owner_at_isp_com",
            role = AppUserRole.NETWORK_OWNER,
            networkId = "firebase_uid_real_999"
        )
        assertEquals(
            "firebase_uid_real_999",
            CloudAuthSessionViewModel.resolveActiveListenerUid(
                session = activeSession,
                authenticatedFirebaseUid = "firebase_uid_real_999"
            )
        )
        assertEquals(
            "owner_at_isp_com",
            CloudAuthSessionViewModel.resolveActiveListenerUid(
                session = activeSession,
                authenticatedFirebaseUid = ""
            )
        )
    }

    @Test
    fun firebaseCloudTunnelAuthProvider_doesNotCacheBlankAppCheckToken() {
        var nowMs = 1_000_000L
        var appCheckCalls = 0
        var idTokenCalls = 0
        var nextAppCheckToken = ""

        val provider = FirebaseCloudTunnelAuthProvider(
            contextProvider = { null },
            uidFetcher = { "uid_tunnel_1" },
            idTokenFetcher = {
                idTokenCalls++
                "valid_id_token"
            },
            appCheckTokenFetcher = {
                appCheckCalls++
                nextAppCheckToken
            },
            clockMs = { nowMs }
        )

        // First call: transient App Check timeout produces blank token -> must NOT poison the 60s cache
        val first = provider.resolveAuthHeadersBlocking()
        assertEquals("valid_id_token", first.firebaseIdToken)
        assertEquals("", first.appCheckToken)
        assertEquals(1, appCheckCalls)

        // Immediate retry 1s later must fetch again instead of serving cached empty appCheckToken
        nowMs += 1_000L
        nextAppCheckToken = "fresh_app_check_token"
        val second = provider.resolveAuthHeadersBlocking()
        assertEquals("fresh_app_check_token", second.appCheckToken)
        assertEquals(2, appCheckCalls)
        assertEquals(2, idTokenCalls)

        // Now that both tokens are non-blank, a call 5s later MUST hit the 60s cache
        nowMs += 5_000L
        val third = provider.resolveAuthHeadersBlocking()
        assertEquals("fresh_app_check_token", third.appCheckToken)
        assertEquals(2, appCheckCalls)
        assertEquals(2, idTokenCalls)
    }

    @Test
    fun cardStudioViewModel_digitalWalletHandoffKeepsLockHeldUntilExplicitReleaseAndReleasesOnThrow() {
        val app = context.applicationContext as android.app.Application
        val vm = CardStudioViewModel(app)

        // 1. Successful handoff to async digital wallet callback keeps isSubmissionLocked = true
        val handedOff = vm.runPostInjectionHandoffForLockLifecycle {
            // Async upload started; does not release lock synchronously
        }
        assertTrue(handedOff)
        assertTrue("Lock must remain held during async digital wallet upload", vm.uiState.value.isSubmissionLocked)
        assertFalse("Router injection spinner should stop after handoff", vm.uiState.value.isInjectingToRouter)
        // Re-acquiring while handed off must be rejected
        assertFalse("Duplicate submission must be blocked while lock is handed off", vm.runPostInjectionHandoffForLockLifecycle {})

        // Explicit release frees the lock cleanly
        vm.releaseSubmissionLock()
        assertFalse(vm.uiState.value.isSubmissionLocked)

        // Reset debounce window for next batch and verify throwing callback releases lock immediately in finally
        vm.startNewBatch()
        var threw = false
        try {
            vm.runPostInjectionHandoffForLockLifecycle {
                throw IllegalStateException("Simulated wallet handoff failure")
            }
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertFalse("Lock must be released immediately when handoff callback throws", vm.uiState.value.isSubmissionLocked)
    }

    @Test
    fun backupRestore_rollsBackOnInvariantViolationPreservingDiskAndWipesAllSixTablesAndBlocksAppBackupData() = runTest {
        val useCase = BackupRestoreUseCase(db = db, context = context)
        val cleanBackupJson = useCase.exportDatabaseToJson()

        // 1. Pollute all 6 previously-unwiped tables + verify restore wipes every single one
        db.treasuryDao().insertTreasury(
            TreasuryAccountEntity(
                id = "TR_POLLUTED_6",
                name = "Polluted Vault",
                currency = CurrencyCode.USD.name,
                glAccountCode = "1101",
                isActive = true,
                allowNegative = false
            )
        )
        db.fiscalPeriodDao().insertPeriod(
            FiscalPeriodEntity(
                id = "FP_POLLUTED_2099_01",
                year = 2099,
                month = 1,
                isClosed = false
            )
        )
        db.numberSequenceDao().insertSequence(
            NumberSequenceEntity(docType = "POLLUTED_SEQ", fiscalYear = 2099, nextValue = 99L)
        )
        db.idempotencyDao().insertKey(
            IdempotencyKeyEntity(key = "IDEM_POLLUTED_1", docId = "DOC_X", createdAt = 1000L)
        )
        db.auditLogDao().insertLog(
            AuditLogEntity(
                id = "AUD_POLLUTED_1",
                entityType = "TEST",
                entityId = "E1",
                action = "POLLUTE",
                timestamp = 1000L
            )
        )
        db.openHelper.writableDatabase.execSQL(
            """
            INSERT INTO ai_training_examples
            (id, mode, userQuerySanitized, assistantResponseSanitized, rating, adminCorrectionText, category, approvalStatus, syncStatus, sourceRole, createdAtEpochMs, updatedAtEpochMs)
            VALUES ('AI_POLLUTED_1', 'NETWORK', 'stale', 'stale', 1, '', 'GENERAL', 'LOCAL_DRAFT', 'PENDING', 'NETWORK_OWNER', 1000, 1000)
            """.trimIndent()
        )

        val cleanRestoreRes = useCase.restoreDatabaseFromJson(cleanBackupJson)
        assertTrue("Clean restore must succeed: ${cleanRestoreRes.exceptionOrNull()}", cleanRestoreRes.isSuccess)
        assertFalse(db.treasuryDao().getAllTreasuriesIncludingInactiveSync().any { it.id == "TR_POLLUTED_6" })
        assertNull(db.fiscalPeriodDao().getPeriod(2099, 1))
        assertNull(db.numberSequenceDao().getSequence("POLLUTED_SEQ", 2099))
        assertNull(db.idempotencyDao().getDocIdForKey("IDEM_POLLUTED_1"))
        val auditCount = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM audit_log WHERE id = 'AUD_POLLUTED_1'").use { c ->
            c.moveToFirst(); c.getInt(0)
        }
        val aiCount = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM ai_training_examples WHERE id = 'AI_POLLUTED_1'").use { c ->
            c.moveToFirst(); c.getInt(0)
        }
        assertEquals(0, auditCount)
        assertEquals(0, aiCount)

        // 2. Unbalanced journal entry in backup MUST fail invariants.verifyAll(), roll back SQLite, AND leave disk prefs untouched
        val profilePrefs = context.getSharedPreferences("sammikrotik_network_prefs", Context.MODE_PRIVATE)
        profilePrefs.edit().putString("network_name", "SafeBeforeInvariantFail").commit()

        val unbalancedRoot = JSONObject(cleanBackupJson).apply {
            put(
                "journal_entries",
                JSONArray().put(
                    JSONObject().apply {
                        put("id", "JE_UNBALANCED_1")
                        put("docId", "DOC_UNBALANCED_1")
                        put("entryNumber", 1)
                        put("entryDateEpochDay", 20000L)
                        put("type", "NORMAL")
                        put("memo", "Broken unbalanced entry")
                        put("reversalOfEntryId", JSONObject.NULL)
                        put("createdAt", 1000L)
                    }
                )
            )
            put(
                "journal_lines",
                JSONArray().put(
                    JSONObject().apply {
                        put("id", "JL_UNBALANCED_1")
                        put("entryId", "JE_UNBALANCED_1")
                        put("lineNo", 1)
                        put("accountCode", "1101")
                        put("partyId", JSONObject.NULL)
                        put("treasuryId", JSONObject.NULL)
                        put("origMinor", 5000L)
                        put("currency", "YER")
                        put("exchangeRateMicros", 1_000_000L)
                        put("baseDebitMinor", 5000L)
                        put("baseCreditMinor", 0L)
                        put("memo", "Unbalanced debit")
                    }
                )
            )
            put("network_profile", JSONObject().put("networkName", "OverwrittenByBrokenBackup"))
            remove("sha256")
        }

        val failedRestore = useCase.restoreDatabaseFromJson(unbalancedRoot.toString())
        assertTrue("Unbalanced backup must fail LedgerInvariants.verifyAll()", failedRestore.isFailure)
        assertEquals(
            "Disk prefs must remain untouched when SQLite invariants fail",
            "SafeBeforeInvariantFail",
            profilePrefs.getString("network_name", "")
        )
        assertTrue(
            "Unbalanced journal entry must be rolled back from SQLite",
            db.journalDao().getAllEntriesSync().none { it.id == "JE_UNBALANCED_1" }
        )

        // 3. Disabled AppBackupData overload must throw UnsupportedOperationException
        var unsupportedThrown = false
        try {
            @Suppress("DEPRECATION")
            useCase.restoreBackup(AppBackupData())
        } catch (_: UnsupportedOperationException) {
            unsupportedThrown = true
        }
        assertTrue("restoreBackup(AppBackupData) must throw UnsupportedOperationException", unsupportedThrown)
    }

    @Test
    fun pdfGeneratorsAndWhatsAppDispatcher_enforceSafeClosingPaginationAndClipData() {
        val repoRoot = resolveRepoRoot()
        val waSource = File(repoRoot, "app/src/main/java/com/example/util/WhatsAppDispatcher.kt").readText()
        assertTrue(
            "WhatsAppDispatcher must attach ClipData.newRawUri for Android 12+ FileProvider sharing",
            waSource.contains("clipData = ClipData.newRawUri(file.name, contentUri)")
        )

        val pdfSource = File(repoRoot, "app/src/main/java/com/example/util/PdfDocumentGenerator.kt").readText()
        assertTrue(
            "PdfDocumentGenerator must finish activePage before closing PdfDocument in finally",
            pdfSource.contains("activePage?.let { runCatching { document.finishPage(it) } }")
        )
        assertTrue(
            "generateSalesInvoicePdf must paginate multi-page invoices",
            pdfSource.contains("fun startNextInvoicePage(redrawTableHeaders: Boolean)")
        )

        val reportsPdfSource = File(repoRoot, "app/src/main/java/com/example/util/ReportsPdfGenerator.kt").readText()
        assertTrue(
            "ReportsPdfGenerator must finish activePage before closing PdfDocument in finally",
            reportsPdfSource.contains("activePage?.let { runCatching { document.finishPage(it) } }")
        )
        assertTrue(
            "generateChangesInEquityPdf must paginate multi-page reports",
            reportsPdfSource.contains("fun startNextEquityPage(redrawHeaders: Boolean)")
        )
        assertTrue(
            "generateCashFlowStatementPdf must paginate multi-page reports",
            reportsPdfSource.contains("fun startNextCashFlowPage(redrawHeaders: Boolean)")
        )

        val cardPdfSource = File(repoRoot, "app/src/main/java/com/example/util/CardPdfDocumentGenerator.kt").readText()
        assertTrue(
            "CardPdfDocumentGenerator must finish activePage before closing PdfDocument in finally",
            cardPdfSource.contains("activePage?.let { runCatching { document.finishPage(it) } }")
        )
    }

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(5) {
            if (dir != null && File(dir, "firestore.rules").exists()) return dir!!
            dir = dir?.parentFile
        }
        return File(".")
    }
}
