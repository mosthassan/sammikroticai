package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ledger.AccountConstants
import com.example.core.ledger.OpeningBalanceLineSpec
import com.example.core.ledger.PartnerDividendSpec
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.data.auth.AccessCodeEntry
import com.example.data.auth.AppUserRole
import com.example.data.auth.CloudUserIdentityBinding
import com.example.data.ledger.InKindAssetItem
import com.example.data.ledger.LedgerWriter
import com.example.data.ledger.PurchaseItemSpec
import com.example.data.ledger.SalesItemSpec
import com.example.data.local.AppDatabase
import com.example.data.local.entity.FiscalPeriodEntity
import com.example.data.local.entity.PartyEntity
import com.example.data.local.entity.TreasuryAccountEntity
import com.example.data.sync.FirestoreSyncManager
import com.example.data.sync.LocalDataOverwriteBlockedException
import com.example.domain.usecase.BackupRestoreUseCase
import com.example.util.RouterCredentialsCryptoHelper
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecurityAuditHardeningTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var writer: LedgerWriter

    private val todayEpochDay = LocalDate.of(2026, 5, 10).toEpochDay()
    private val fiscalYear = 2026
    private val yerParity = ExchangeRate.parity(CurrencyCode.YER)

    @Before
    fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sammikrotik_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        db = AppDatabase.createInMemory(context)
        AppDatabase.installTriggers(db.openHelper.writableDatabase)
        AppDatabase.seedDefaultData(db.openHelper.writableDatabase)

        db.treasuryDao().insertTreasury(
            TreasuryAccountEntity(
                id = "TR_BANK_YER",
                name = "حساب البنك",
                currency = "YER",
                glAccountCode = AccountConstants.BANKS_WALLETS,
                allowNegative = false
            )
        )
        db.partyDao().insertParty(
            PartyEntity(
                id = "WALK_IN",
                name = "عميل نقدي",
                isCustomer = true
            )
        )
        db.partyDao().insertParty(
            PartyEntity(
                id = "PARTNER_1",
                name = "الشريك المؤسس",
                isPartner = true,
                equityPercentageBasisPoints = 10000
            )
        )
        db.partyDao().insertParty(
            PartyEntity(
                id = "VENDOR_1",
                name = "مورد رئيسي",
                isVendor = true
            )
        )
        for (m in 1..12) {
            db.fiscalPeriodDao().insertPeriod(
                FiscalPeriodEntity(
                    id = "FP_2026_${m.toString().padStart(2, '0')}",
                    year = 2026,
                    month = m,
                    isClosed = false
                )
            )
        }

        writer = LedgerWriter(db, enableInvariantValidation = true)
    }

    @After
    fun tearDown() {
        db.close()
    }

    // =========================================================================
    // Fix #1: Firestore Privilege Escalation Prevention & Salted PIN Hashing
    // =========================================================================

    @Test
    fun `attacker cannot self-create or self-promote DISTRIBUTOR_AGENT in global_role_directory or users_by_email`() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(
            authUid = "uid_attacker",
            authEmail = "attacker@evil.com"
        )
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )

        // 1. Self-create DISTRIBUTOR_AGENT on global_role_directory -> MUST FAIL
        var selfAgentGlobalRejected = false
        try {
            adapter.set(
                "global_role_directory/attacker@evil.com",
                mapOf(
                    "email" to "attacker@evil.com",
                    "role" to "DISTRIBUTOR_AGENT",
                    "networkId" to "victim_owner_uid",
                    "ownerUid" to "uid_attacker",
                    "isActive" to true
                ),
                merge = false
            )
        } catch (_: SecurityException) {
            selfAgentGlobalRejected = true
        }
        assertTrue("Self-registering as DISTRIBUTOR_AGENT on global_role_directory must throw SecurityException", selfAgentGlobalRejected)

        // 2. Self-create DISTRIBUTOR_AGENT on users_by_email without owner authorization -> MUST FAIL
        var selfAgentUsersRejected = false
        try {
            adapter.set(
                "users_by_email/attacker_at_evil_com",
                mapOf(
                    "sanitizedEmail" to "attacker_at_evil_com",
                    "email" to "attacker@evil.com",
                    "role" to "DISTRIBUTOR_AGENT",
                    "networkId" to "victim_owner_uid",
                    "uid" to "uid_attacker"
                ),
                merge = false
            )
        } catch (_: SecurityException) {
            selfAgentUsersRejected = true
        }
        assertTrue("Self-registering DISTRIBUTOR_AGENT on users_by_email without authorization must throw SecurityException", selfAgentUsersRejected)

        // 3. Self-register as NETWORK_OWNER then attempt update to DISTRIBUTOR_AGENT on another network -> MUST FAIL
        adapter.set(
            "global_role_directory/attacker@evil.com",
            mapOf(
                "email" to "attacker@evil.com",
                "role" to "NETWORK_OWNER",
                "networkId" to "uid_attacker",
                "ownerUid" to "uid_attacker",
                "isActive" to true
            ),
            merge = false
        )
        var promotionRejected = false
        try {
            adapter.set(
                "global_role_directory/attacker@evil.com",
                mapOf(
                    "role" to "DISTRIBUTOR_AGENT",
                    "networkId" to "victim_owner_uid"
                ),
                merge = true
            )
        } catch (_: SecurityException) {
            promotionRejected = true
        }
        assertTrue("Self-promotion from NETWORK_OWNER to DISTRIBUTOR_AGENT on another network must be blocked", promotionRejected)

        // 4. FirestoreSyncManager.bindUserEmailIdentityToCloud refuses to create missing DISTRIBUTOR_AGENT directory record
        val res = syncManager.bindUserEmailIdentityToCloud(
            CloudUserIdentityBinding(
                email = "rogue@evil.com",
                role = AppUserRole.DISTRIBUTOR_AGENT,
                networkId = "victim_owner_uid",
                networkName = "Victim Net",
                displayName = "Rogue",
                uid = "uid_rogue"
            )
        )
        assertFalse(adapter.docs.containsKey("global_role_directory/rogue@evil.com"))
        assertTrue(res.isFailure)
    }

    @Test
    fun `salted SHA-256 PIN produces unique random hashes and strips plain agentPin from serialization`() {
        val code = "AGT-9X2K"
        val hash1 = AccessCodeEntry.computePinHash(code, "5544")
        val hash2 = AccessCodeEntry.computePinHash(code, "5544")

        assertTrue(hash1.startsWith("v2$"))
        assertTrue(hash2.startsWith("v2$"))
        assertNotEquals("Salted hashes for same PIN must differ due to random salt", hash1, hash2)
        assertTrue(AccessCodeEntry.verifyPinHash(code, "5544", hash1))
        assertTrue(AccessCodeEntry.verifyPinHash(code, "5544", hash2))
        assertFalse(AccessCodeEntry.verifyPinHash(code, "1234", hash1))

        val entry = AccessCodeEntry(
            code = code,
            role = AppUserRole.DISTRIBUTOR_AGENT,
            networkId = "NET_1",
            networkName = "شبكة آمنة",
            agentName = "مندوب 1",
            agentPin = "5544",
            agentPinHash = hash1,
            ownerUid = "owner_1"
        )
        assertFalse("toMap must not leak plain agentPin", entry.toMap().containsKey("agentPin"))
        assertFalse("toPublicCloudMap must not leak plain agentPin", entry.toPublicCloudMap().containsKey("agentPin"))
        assertFalse("toJson must not leak plain agentPin", entry.toJson().has("agentPin"))
        assertTrue(entry.matchesPinOrName("5544"))
        assertFalse("agentName must NEVER act as PIN substitute", entry.matchesPinOrName("مندوب 1"))
    }

    // =========================================================================
    // Fix #2: Local Data Loss Protection During Cloud Sync Pull
    // =========================================================================

    @Test
    fun `syncPull with allowOverwriteWithNewerLocalData false blocks overwrite when newer local records exist`() = runBlocking {
        val adapter = CloudBackupChunkedRestoreTest.TestFirestoreAdapter()
        val backupUseCase = BackupRestoreUseCase(db, context = context)
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = backupUseCase,
            firestoreAdapter = adapter
        )

        // 1. Seed initial capital and push baseline backup to cloud
        writer.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = "PARTNER_1",
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            amountOrigMinor = 100_000_00L,
            currency = CurrencyCode.YER,
            exchangeRate = yerParity,
            notes = "رأس مال مبدئي"
        )
        val testPassphrase = "TestSyncPass!2026"
        val pushRes = syncManager.syncPush("uid_owner_sync", "owner@sync.com", passphrase = testPassphrase)
        assertTrue("Baseline push failed: ${pushRes.exceptionOrNull()?.message}", pushRes.isSuccess)
        val baselineSyncTime = syncManager.syncMetadata.value?.lastSyncedAt ?: 0L
        assertTrue(baselineSyncTime > 0L)

        // 2. Create a newer local sales invoice AFTER the last sync timestamp
        Thread.sleep(5)
        val newerInvoice = writer.postSalesInvoice(
            partyId = "WALK_IN",
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            currency = CurrencyCode.YER,
            exchangeRate = yerParity,
            cardItems = listOf(SalesItemSpec("كرت 500", 2, 500_00L)),
            serviceItems = emptyList(),
            notes = "فاتورة محلية أحدث من آخر مزامنة"
        )
        val localDocsBefore = db.documentDao().getAllDocumentsSync()
        assertEquals(2, localDocsBefore.size)

        // 3. Automatic syncPull (allowOverwriteWithNewerLocalData = false) MUST block overwrite
        val blockedPull = syncManager.syncPull(
            uid = "uid_owner_sync",
            userEmail = "owner@sync.com",
            passphrase = testPassphrase,
            allowOverwriteWithNewerLocalData = false
        )
        assertTrue(blockedPull.isFailure)
        assertTrue(
            "Expected LocalDataOverwriteBlockedException, got ${blockedPull.exceptionOrNull()}",
            blockedPull.exceptionOrNull() is LocalDataOverwriteBlockedException
        )

        // Verify local invoice is STILL intact in Room DB
        val localDocsAfterBlock = db.documentDao().getAllDocumentsSync()
        assertEquals(2, localDocsAfterBlock.size)
        assertNotNull(db.documentDao().getDocumentById(newerInvoice.id))

        // 4. Explicit user confirmation (allowOverwriteWithNewerLocalData = true) succeeds
        val confirmedPull = syncManager.syncPull(
            uid = "uid_owner_sync",
            userEmail = "owner@sync.com",
            passphrase = testPassphrase,
            allowOverwriteWithNewerLocalData = true
        )
        assertTrue("Confirmed overwrite pull must succeed: ${confirmedPull.exceptionOrNull()?.message}", confirmedPull.isSuccess)
        assertEquals(1, db.documentDao().getAllDocumentsSync().size)
    }

    // =========================================================================
    // Fix #3: Idempotency Across LedgerWriter Methods & Exact Overflow Math
    // =========================================================================

    @Test
    fun `all LedgerWriter posting methods enforce idempotencyKey and prevent duplicate postings`() = runBlocking {
        // 1. Capital Receipt
        val cap1 = writer.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = "PARTNER_1",
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            amountOrigMinor = 500_000_00L,
            currency = CurrencyCode.YER,
            exchangeRate = yerParity,
            idempotencyKey = "idem_cap_1"
        )
        val cap2 = writer.postCapitalReceipt(
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = "PARTNER_1",
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            amountOrigMinor = 500_000_00L,
            currency = CurrencyCode.YER,
            exchangeRate = yerParity,
            idempotencyKey = "idem_cap_1"
        )
        assertEquals(cap1.id, cap2.id)

        // 2. Treasury Transfer
        val tr1 = writer.postTreasuryTransfer(
            sourceTreasuryId = "TR_MAIN_YER",
            sourceAmountOrigMinor = 50_000_00L,
            sourceCurrency = CurrencyCode.YER,
            sourceRate = yerParity,
            destTreasuryId = "TR_BANK_YER",
            destAmountOrigMinor = 50_000_00L,
            destCurrency = CurrencyCode.YER,
            destRate = yerParity,
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            idempotencyKey = "idem_tr_1"
        )
        val tr2 = writer.postTreasuryTransfer(
            sourceTreasuryId = "TR_MAIN_YER",
            sourceAmountOrigMinor = 50_000_00L,
            sourceCurrency = CurrencyCode.YER,
            sourceRate = yerParity,
            destTreasuryId = "TR_BANK_YER",
            destAmountOrigMinor = 50_000_00L,
            destCurrency = CurrencyCode.YER,
            destRate = yerParity,
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            idempotencyKey = "idem_tr_1"
        )
        assertEquals(tr1.id, tr2.id)

        // 3. Purchase Invoice (with Asset)
        val pur1 = writer.postPurchaseInvoice(
            vendorPartyId = "VENDOR_1",
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            currency = CurrencyCode.YER,
            exchangeRate = yerParity,
            items = listOf(PurchaseItemSpec("راوتر رئيسي", AccountConstants.FIXED_ASSETS_NETWORK, 1, 80_000_00L, isAsset = true, usefulLifeMonths = 24)),
            idempotencyKey = "idem_pur_1"
        )
        val pur2 = writer.postPurchaseInvoice(
            vendorPartyId = "VENDOR_1",
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            currency = CurrencyCode.YER,
            exchangeRate = yerParity,
            items = listOf(PurchaseItemSpec("راوتر رئيسي", AccountConstants.FIXED_ASSETS_NETWORK, 1, 80_000_00L, isAsset = true, usefulLifeMonths = 24)),
            idempotencyKey = "idem_pur_1"
        )
        assertEquals(pur1.id, pur2.id)
        assertEquals(1, db.assetDao().getAllAssetsSync().size)

        // 4. Quick Sale
        val qs1 = writer.postQuickSale(
            partyId = "WALK_IN",
            packageId = null,
            description = "بيع سريع",
            quantity = 3,
            unitPriceMinor = 500_00L,
            cashPaidMinor = 1_500_00L,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            idempotencyKey = "idem_qs_1"
        )
        val qs2 = writer.postQuickSale(
            partyId = "WALK_IN",
            packageId = null,
            description = "بيع سريع",
            quantity = 3,
            unitPriceMinor = 500_00L,
            cashPaidMinor = 1_500_00L,
            treasuryId = "TR_MAIN_YER",
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            idempotencyKey = "idem_qs_1"
        )
        assertEquals(qs1.invoice.id, qs2.invoice.id)
        assertEquals(qs1.receipt?.id, qs2.receipt?.id)

        // 5. Credit Note
        val cn1 = writer.postCreditNote(
            partyId = "WALK_IN",
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            currency = CurrencyCode.YER,
            exchangeRate = yerParity,
            amountOrigMinor = 500_00L,
            idempotencyKey = "idem_cn_1"
        )
        val cn2 = writer.postCreditNote(
            partyId = "WALK_IN",
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            currency = CurrencyCode.YER,
            exchangeRate = yerParity,
            amountOrigMinor = 500_00L,
            idempotencyKey = "idem_cn_1"
        )
        assertEquals(cn1.id, cn2.id)

        // 6. Cash Reconciliation
        val rec1 = writer.reconcileTreasuryCash(
            treasuryId = "TR_MAIN_YER",
            actualCountMinor = 450_000_00L,
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            idempotencyKey = "idem_rec_1"
        )
        val rec2 = writer.reconcileTreasuryCash(
            treasuryId = "TR_MAIN_YER",
            actualCountMinor = 450_000_00L,
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            idempotencyKey = "idem_rec_1"
        )
        assertNotNull(rec1)
        assertEquals(rec1?.id, rec2?.id)

        // 7. Dividend Distribution
        val div1 = writer.distributeDividends(
            totalDividendMinor = 10_000_00L,
            partnerShares = listOf(PartnerDividendSpec("PARTNER_1", "الشريك المؤسس", 10_000_00L)),
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            idempotencyKey = "idem_div_1"
        )
        val div2 = writer.distributeDividends(
            totalDividendMinor = 10_000_00L,
            partnerShares = listOf(PartnerDividendSpec("PARTNER_1", "الشريك المؤسس", 10_000_00L)),
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            idempotencyKey = "idem_div_1"
        )
        assertEquals(div1.id, div2.id)

        // 8. Asset Disposal
        val assetId = db.assetDao().getAllAssetsSync().first().id
        val disp1 = writer.disposeAsset(
            assetId = assetId,
            disposalDateEpochDay = todayEpochDay,
            salvageProceedsMinor = 20_000_00L,
            treasuryId = "TR_MAIN_YER",
            idempotencyKey = "idem_disp_1"
        )
        val disp2 = writer.disposeAsset(
            assetId = assetId,
            disposalDateEpochDay = todayEpochDay,
            salvageProceedsMinor = 20_000_00L,
            treasuryId = "TR_MAIN_YER",
            idempotencyKey = "idem_disp_1"
        )
        assertEquals(disp1.id, disp2.id)

        // 9. Year-End Closing
        val close1 = writer.executeYearEndClosing(
            fiscalYear = fiscalYear,
            closingDateEpochDay = LocalDate.of(2026, 12, 31).toEpochDay(),
            idempotencyKey = "idem_close_1"
        )
        val close2 = writer.executeYearEndClosing(
            fiscalYear = fiscalYear,
            closingDateEpochDay = LocalDate.of(2026, 12, 31).toEpochDay(),
            idempotencyKey = "idem_close_1"
        )
        assertEquals(close1.id, close2.id)

        // Ledger remains balanced across all operations
        val check = writer.invariants.verifyAll()
        assertTrue("Ledger invariants failed: ${check.violations}", check.isValid)
    }

    @Test(expected = ArithmeticException::class)
    fun `exact integer multiplication rejects monetary overflow in PurchaseItemSpec`() {
        PurchaseItemSpec(
            description = "Overflow Test",
            accountCode = AccountConstants.OPERATING_EXPENSES,
            quantity = 10_000,
            unitPriceMinor = Long.MAX_VALUE / 100L
        ).totalMinor
    }

    @Test(expected = ArithmeticException::class)
    fun `exact integer multiplication rejects monetary overflow in InKindAssetItem`() {
        InKindAssetItem(
            name = "Overflow Asset",
            quantity = 10_000,
            unitValueMinor = Long.MAX_VALUE / 100L
        ).totalMinor
    }

    @Test(expected = ArithmeticException::class)
    fun `exact integer arithmetic rejects overflow in postSalesInvoice`() = runBlocking {
        writer.postSalesInvoice(
            partyId = "WALK_IN",
            fiscalYear = fiscalYear,
            dateEpochDay = todayEpochDay,
            currency = CurrencyCode.YER,
            exchangeRate = yerParity,
            cardItems = listOf(
                SalesItemSpec("Item A", 1_000, Long.MAX_VALUE / 10L)
            ),
            serviceItems = emptyList()
        )
        Unit
    }

    // =========================================================================
    // Fix #4: Network & Key Hardening
    // =========================================================================

    @Test
    fun `RouterCredentialsCryptoHelper encrypts with ENC v1 AES-GCM and decrypts round-trip cleanly`() {
        val secret = "S@mMikrotik#RouterPass!2026"
        val enc1 = RouterCredentialsCryptoHelper.encrypt(secret)
        val enc2 = RouterCredentialsCryptoHelper.encrypt(secret)

        assertTrue("Encrypted value must use AES-GCM ENC:v1: prefix", enc1.startsWith("ENC:v1:"))
        assertFalse("Must never fall back to plaintext B64: encoding", enc1.startsWith("B64:"))
        assertNotEquals("Random IV must produce distinct ciphertexts", enc1, enc2)
        assertTrue(RouterCredentialsCryptoHelper.isEncrypted(enc1))
        assertEquals(secret, RouterCredentialsCryptoHelper.decrypt(enc1))
        assertEquals(secret, RouterCredentialsCryptoHelper.decrypt(enc2))

        // Legacy read-only migration compatibility for pre-existing B64 records
        val legacyB64 = "B64:" + android.util.Base64.encodeToString(secret.toByteArray(), android.util.Base64.NO_WRAP)
        assertEquals(secret, RouterCredentialsCryptoHelper.decrypt(legacyB64))
    }

    @Test
    fun `priv_b64 key file is removed, gitignored, and cleartext traffic is globally disabled`() {
        val projectRoot = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").exists() }
        assertNotNull("Could not locate project root", projectRoot)
        val root = projectRoot!!

        assertFalse("Exposed priv.b64 private key file must be deleted", File(root, "priv.b64").exists())
        val gitignoreText = File(root, ".gitignore").readText()
        assertTrue("priv.b64 must be listed in .gitignore", gitignoreText.contains("priv.b64"))

        val manifestText = File(root, "app/src/main/AndroidManifest.xml").readText()
        assertTrue(
            "AndroidManifest.xml must set usesCleartextTraffic=\"false\"",
            manifestText.contains("android:usesCleartextTraffic=\"false\"")
        )
        assertTrue(
            "AndroidManifest.xml must reference networkSecurityConfig",
            manifestText.contains("android:networkSecurityConfig=\"@xml/network_security_config\"")
        )

        val nscFile = File(root, "app/src/main/res/xml/network_security_config.xml")
        assertTrue("network_security_config.xml must exist", nscFile.exists())
        val nscText = nscFile.readText()
        assertTrue(
            "network_security_config.xml must disable cleartext in base-config",
            nscText.contains("<base-config cleartextTrafficPermitted=\"false\">")
        )
    }
}
