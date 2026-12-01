package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AccessCodeEntry
import com.example.data.auth.AgentPermissions
import com.example.data.auth.AppUserRole
import com.example.data.auth.AuthManager
import com.example.data.auth.RoleAccessPolicy
import com.example.data.auth.UserSession
import com.example.data.local.AppDatabase
import com.example.data.sync.FirestoreAdapter
import com.example.data.sync.FirestoreSyncManager
import com.example.domain.usecase.BackupRestoreUseCase
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SaasRbacAndAccessCodesTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    private class InMemoryFirestoreAdapter : FirestoreAdapter {
        val docs = mutableMapOf<String, Map<String, Any?>>()

        override fun isAvailable(): Boolean = true

        override suspend fun get(path: String): Map<String, Any?>? = docs[path]

        override suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean) {
            if (merge && docs.containsKey(path)) {
                val merged = docs[path]!!.toMutableMap()
                merged.putAll(data)
                docs[path] = merged
            } else {
                docs[path] = data
            }
        }

        override suspend fun delete(path: String) {
            docs.remove(path)
        }

        override suspend fun listCollection(collectionPath: String): List<Pair<String, Map<String, Any?>>> {
            val prefix = collectionPath.trimEnd('/') + "/"
            return docs.entries
                .filter { (k, _) ->
                    k.startsWith(prefix) && !k.removePrefix(prefix).contains("/")
                }
                .map { (k, v) -> k.removePrefix(prefix) to v }
        }

        override suspend fun queryCollectionGroup(collectionId: String, field: String, value: Any): List<Map<String, Any?>> {
            return docs.entries
                .filter { (path, data) ->
                    path.contains("/$collectionId/") && data[field] == value
                }
                .map { it.value }
        }

        override suspend fun queryCollection(collectionPath: String, field: String, value: Any): List<Map<String, Any?>> {
            val prefix = collectionPath.trimEnd('/') + "/"
            return docs.entries
                .filter { (k, data) ->
                    k.startsWith(prefix) && !k.removePrefix(prefix).contains("/") && data[field] == value
                }
                .map { it.value }
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `default UserSession and AuthManager preserve NETWORK_OWNER role`() {
        val defaultSession = UserSession(
            email = "owner@sammikrotik.com",
            displayName = "مالك الشبكة"
        )
        assertEquals(AppUserRole.NETWORK_OWNER, defaultSession.role)
        assertEquals(AgentPermissions.FULL_OWNER, defaultSession.agentPermissions)

        val authManager = AuthManager(context)
        assertEquals(AppUserRole.NETWORK_OWNER, authManager.activeRole.value)
        assertTrue(RoleAccessPolicy.canAccessRouterOsSettings(authManager.activeRole.value))
        assertTrue(RoleAccessPolicy.canAccessPartnerEquityAndCapital(authManager.activeRole.value))
        assertTrue(RoleAccessPolicy.canAccessNetProfitReports(authManager.activeRole.value))
    }

    @Test
    fun `RoleAccessPolicy enforces hard restrictions and granular agent permissions`() {
        // 1. NETWORK_OWNER has 100% full access
        val owner = AppUserRole.NETWORK_OWNER
        assertTrue(RoleAccessPolicy.canAccessRouterOsSettings(owner))
        assertTrue(RoleAccessPolicy.canAccessWifiSpectrum(owner))
        assertTrue(RoleAccessPolicy.canAccessPartnerEquityAndCapital(owner))
        assertTrue(RoleAccessPolicy.canAccessNetProfitReports(owner))
        assertTrue(RoleAccessPolicy.canAccessPurchasesAndAssets(owner))
        assertTrue(RoleAccessPolicy.canAccessTeamAndCodesManager(owner))

        // 2. DISTRIBUTOR_AGENT is strictly blocked from Owner-only capabilities
        val agent = AppUserRole.DISTRIBUTOR_AGENT
        assertFalse(RoleAccessPolicy.canAccessRouterOsSettings(agent))
        assertFalse(RoleAccessPolicy.canAccessWifiSpectrum(agent))
        assertFalse(RoleAccessPolicy.canAccessPartnerEquityAndCapital(agent))
        assertFalse(RoleAccessPolicy.canAccessNetProfitReports(agent))
        assertFalse(RoleAccessPolicy.canAccessPurchasesAndAssets(agent))
        assertFalse(RoleAccessPolicy.canAccessTeamAndCodesManager(agent))
        assertFalse(RoleAccessPolicy.canAccessCardStudioGeneration(agent))

        // Default AgentPermissions
        val defaultPerms = AgentPermissions()
        assertTrue(RoleAccessPolicy.canCreateSalesInvoices(agent, defaultPerms))
        assertTrue(RoleAccessPolicy.canCollectReceipts(agent, defaultPerms))
        assertFalse(RoleAccessPolicy.canCreateDisbursements(agent, defaultPerms))
        assertTrue(RoleAccessPolicy.canViewAssignedStock(agent, defaultPerms))
        assertTrue(RoleAccessPolicy.canGeneratePosCodes(agent, defaultPerms))

        // Customized AgentPermissions
        val customPerms = AgentPermissions(
            canCreateSalesInvoices = false,
            canCollectReceipts = true,
            canCreateDisbursements = true,
            canViewAssignedStock = false,
            canGeneratePosCodes = false
        )
        assertFalse(RoleAccessPolicy.canCreateSalesInvoices(agent, customPerms))
        assertTrue(RoleAccessPolicy.canCollectReceipts(agent, customPerms))
        assertTrue(RoleAccessPolicy.canCreateDisbursements(agent, customPerms))
        assertFalse(RoleAccessPolicy.canViewAssignedStock(agent, customPerms))
        assertFalse(RoleAccessPolicy.canGeneratePosCodes(agent, customPerms))

        // 3. POS_MERCHANT is strictly read-only for their own boundPartyId
        val pos = AppUserRole.POS_MERCHANT
        assertFalse(RoleAccessPolicy.canAccessRouterOsSettings(pos))
        assertFalse(RoleAccessPolicy.canAccessWifiSpectrum(pos))
        assertFalse(RoleAccessPolicy.canAccessPartnerEquityAndCapital(pos))
        assertFalse(RoleAccessPolicy.canAccessNetProfitReports(pos))
        assertFalse(RoleAccessPolicy.canAccessPurchasesAndAssets(pos))
        assertFalse(RoleAccessPolicy.canCreateSalesInvoices(pos, AgentPermissions.FULL_OWNER))
        assertFalse(RoleAccessPolicy.canCollectReceipts(pos, AgentPermissions.FULL_OWNER))
        assertFalse(RoleAccessPolicy.canCreateDisbursements(pos, AgentPermissions.FULL_OWNER))
        assertFalse(RoleAccessPolicy.canViewAssignedStock(pos, AgentPermissions.FULL_OWNER))
        assertFalse(RoleAccessPolicy.canGeneratePosCodes(pos, AgentPermissions.FULL_OWNER))
        assertTrue(RoleAccessPolicy.canViewPartyStatement(pos, targetPartyId = "PARTY_101", boundPartyId = "PARTY_101"))
        assertFalse(RoleAccessPolicy.canViewPartyStatement(pos, targetPartyId = "PARTY_202", boundPartyId = "PARTY_101"))
    }

    @Test
    fun `AccessCodeEntry generates valid AGT and POS formats and official WhatsApp message`() {
        val agentCode4 = AccessCodeEntry.generateAgentCodeFormat()
        assertTrue("Agent code should match AGT-XXXX: $agentCode4", agentCode4.matches(Regex("^AGT-[A-Z0-9]{4}$")))

        val agentCode8 = AccessCodeEntry.generateAgentCodeFormat(suffixLength = 8)
        assertTrue("Agent 8-char code should match AGT-XXXX-XXXX: $agentCode8", agentCode8.matches(Regex("^AGT-[A-Z0-9]{4}-[A-Z0-9]{4}$")))

        val posCode = AccessCodeEntry.generatePosCodeFormat()
        assertTrue("POS code should match POS-XXXXXX: $posCode", posCode.matches(Regex("^POS-[A-Z0-9]{6}$")))

        val msg = AccessCodeEntry.buildPosWhatsAppMessage("شبكة النور الذكية", "POS-7K9M2P")
        assertEquals(
            "مرحباً بك في بوابة الشفافية الرقمية لشبكة شبكة النور الذكية. كود الدخول الخاص بنقطة البيع لمتابعة كشف حسابك وفواتيرك لحظياً هو: POS-7K9M2P",
            msg
        )
    }

    @Test
    fun `MainTab visibleTabsForRole dynamically gates tabs per role and permissions`() {
        val ownerTabs = MainTab.visibleTabsForRole(AppUserRole.NETWORK_OWNER)
        assertEquals(10, ownerTabs.size)

        val defaultAgentTabs = MainTab.visibleTabsForRole(AppUserRole.DISTRIBUTOR_AGENT, AgentPermissions())
        val defaultAgentTabObjects = defaultAgentTabs.map { it.second }
        assertEquals(
            listOf(MainTab.Sales, MainTab.Vouchers, MainTab.CardsAndPackages, MainTab.Parties),
            defaultAgentTabObjects
        )
        assertFalse(defaultAgentTabObjects.contains(MainTab.Operations))
        assertFalse(defaultAgentTabObjects.contains(MainTab.Dashboard))
        assertFalse(defaultAgentTabObjects.contains(MainTab.Purchases))
        assertFalse(defaultAgentTabObjects.contains(MainTab.Reports))
        assertFalse(defaultAgentTabObjects.contains(MainTab.Audit))

        val restrictedAgentTabs = MainTab.visibleTabsForRole(
            AppUserRole.DISTRIBUTOR_AGENT,
            AgentPermissions(
                canCreateSalesInvoices = true,
                canCollectReceipts = false,
                canCreateDisbursements = false,
                canViewAssignedStock = false,
                canGeneratePosCodes = false
            )
        ).map { it.second }
        assertEquals(listOf(MainTab.Sales, MainTab.Parties), restrictedAgentTabs)

        val posTabs = MainTab.visibleTabsForRole(AppUserRole.POS_MERCHANT)
        assertTrue(posTabs.isEmpty())
    }

    @Test
    fun `AuthManager and FirestoreSyncManager sync and authenticate Agent and POS codes`() = runBlocking {
        val authManager = AuthManager(context)
        val adapter = InMemoryFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )

        val agentEntry = authManager.createOrUpdateAgentInviteCode(
            agentName = "أحمد الموزع",
            agentPin = "4321",
            agentPhone = "771122334",
            permissions = AgentPermissions(
                canCreateSalesInvoices = true,
                canCollectReceipts = true,
                canCreateDisbursements = true,
                canViewAssignedStock = true,
                canGeneratePosCodes = false
            ),
            networkId = "NET_01",
            networkName = "شبكة المجد"
        )
        assertTrue(agentEntry.code.startsWith("AGT-"))

        val posEntry = authManager.generateOrGetPosCode(
            partyId = "PARTY_GROCERY_1",
            partyName = "بقالة الأمانة",
            partyPhone = "775566778",
            networkId = "NET_01",
            networkName = "شبكة المجد"
        )
        assertTrue(posEntry.code.startsWith("POS-"))
        assertEquals("PARTY_GROCERY_1", posEntry.partyId)

        // Sync both codes to Firestore under networks/NET_01/access_codes/{code}
        assertTrue(syncManager.syncAccessCodeToCloud("NET_01", agentEntry).isSuccess)
        assertTrue(syncManager.syncAccessCodeToCloud("NET_01", posEntry).isSuccess)
        assertNotNull(adapter.docs["networks/NET_01/access_codes/${agentEntry.code}"])
        assertNotNull(adapter.docs["networks/NET_01/access_codes/${posEntry.code}"])

        // Authenticate with Agent Code (wrong PIN should fail, correct PIN should succeed)
        val failedAgentLogin = authManager.loginWithAgentInviteCode(agentEntry.code, "0000")
        assertTrue(failedAgentLogin.isFailure)

        val successAgentLogin = authManager.loginWithAgentInviteCode(agentEntry.code, "4321")
        assertTrue(successAgentLogin.isSuccess)
        assertEquals(AppUserRole.DISTRIBUTOR_AGENT, authManager.activeRole.value)
        assertEquals("أحمد الموزع", authManager.currentUser.value?.agentName)
        assertTrue(authManager.activeAgentPermissions.value.canCreateDisbursements)
        assertFalse(authManager.activeAgentPermissions.value.canGeneratePosCodes)

        // Authenticate with POS Code
        val successPosLogin = authManager.loginWithPosTransparencyCode(posEntry.code)
        assertTrue(successPosLogin.isSuccess)
        assertEquals(AppUserRole.POS_MERCHANT, authManager.activeRole.value)
        assertEquals("PARTY_GROCERY_1", authManager.currentUser.value?.boundPartyId)
        assertEquals("بقالة الأمانة", authManager.currentUser.value?.boundPartyName)

        // Switch back to NETWORK_OWNER
        authManager.switchToNetworkOwnerRole()
        assertEquals(AppUserRole.NETWORK_OWNER, authManager.activeRole.value)
        assertEquals(AgentPermissions.FULL_OWNER, authManager.activeAgentPermissions.value)
    }

    @Test
    fun `Global Role Directory Sync and Email Authentication`() = runBlocking {
        val adapter = InMemoryFirestoreAdapter()
        val authManager = AuthManager(context)
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )

        val agentEmail = "testagent@gmail.com"
        val permissions = AgentPermissions(canCreateSalesInvoices = true, canCreateDisbursements = false)

        val agentEntry = authManager.createOrUpdateAgentInviteCode(
            agentName = "Test Agent",
            agentEmail = agentEmail,
            permissions = permissions,
            networkId = "NET_123",
            networkName = "My Test Net"
        )

        val result = syncManager.syncAccessCodeToCloud("NET_123", agentEntry)
        assertTrue(result.isSuccess)

        // Verify it was written to global_role_directory
        val globalPayload = adapter.docs["global_role_directory/$agentEmail"]
        assertNotNull(globalPayload)
        assertEquals(agentEmail, (globalPayload as Map<String, Any?>)["email"])
        assertEquals("DISTRIBUTOR_AGENT", globalPayload["role"])
        assertEquals("NET_123", globalPayload["networkId"])
        assertEquals(true, globalPayload["isActive"])

        val savedPerms = globalPayload["permissions"] as Map<String, Any?>
        assertEquals(true, savedPerms["canCreateSalesInvoices"])
        assertEquals(false, savedPerms["canCreateDisbursements"])
        
        // Authenticate with that email
        val cleanAuthManager = AuthManager(context)
        val res = cleanAuthManager.recoverOrBindSessionByEmail(
            email = agentEmail,
            cloudIdentityLookup = { syncManager.fetchUserEmailIdentityFromCloud(it) }
        )
        assertTrue(res.isSuccess)

        val resolution = res.getOrThrow()
        assertTrue(resolution is com.example.data.auth.EmailIdentityResolution.RestoredFromCloud)

        val restoredSession = (resolution as com.example.data.auth.EmailIdentityResolution.RestoredFromCloud).session
        assertEquals(AppUserRole.DISTRIBUTOR_AGENT, restoredSession.role)
        assertEquals("NET_123", restoredSession.networkId)
        
        // Disable the agent in cloud
        val disabledPayload = globalPayload.toMutableMap()
        disabledPayload["isActive"] = false
        adapter.docs["global_role_directory/$agentEmail"] = disabledPayload
        
        val freshAuth = AuthManager(context)
        val res2 = freshAuth.recoverOrBindSessionByEmail(
            email = agentEmail,
            cloudIdentityLookup = { syncManager.fetchUserEmailIdentityFromCloud(it) }
        )
        assertTrue(res2.isFailure)
        assertEquals("تم إيقاف صلاحية هذا البريد من قبل مالك الشبكة", res2.exceptionOrNull()?.message)
    }

    @Test
    fun `Editing and Deleting Agent Updates and Revokes Email Authorization`() = runBlocking {
        val adapter = InMemoryFirestoreAdapter()
        val authManager = AuthManager(context)
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )

        val oldEmail = "oldagent@gmail.com"
        val newEmail = "newagent@gmail.com"

        // 1. Create agent with old email
        val entry1 = authManager.createOrUpdateAgentInviteCode(
            agentName = "Agent One",
            agentEmail = oldEmail,
            networkId = "NET_TEST"
        )
        syncManager.syncAccessCodeToCloud("NET_TEST", entry1)

        val oldGlobalPayload = adapter.docs["global_role_directory/$oldEmail"] as Map<String, Any?>
        assertNotNull(oldGlobalPayload)
        assertEquals(true, oldGlobalPayload["isActive"])

        // 2. Edit agent to update to new email
        val entry2 = authManager.createOrUpdateAgentInviteCode(
            agentName = "Agent One Updated",
            agentEmail = newEmail,
            existingCode = entry1.code,
            networkId = "NET_TEST"
        )
        // Simulate what ViewModel does: revoke old email & sync new entry
        syncManager.revokeAccessCodeInCloud("NET_TEST", entry1.code, oldEmail)
        syncManager.syncAccessCodeToCloud("NET_TEST", entry2)

        val revokedOldPayload = adapter.docs["global_role_directory/$oldEmail"] as Map<String, Any?>
        assertEquals(false, revokedOldPayload["isActive"])

        val newGlobalPayload = adapter.docs["global_role_directory/$newEmail"] as Map<String, Any?>
        assertNotNull(newGlobalPayload)
        assertEquals(true, newGlobalPayload["isActive"])

        // 3. Delete agent
        val deleted = authManager.deleteAccessCode(entry2.code)
        assertNotNull(deleted)
        syncManager.revokeAccessCodeInCloud("NET_TEST", deleted!!.code, deleted.email)

        val deletedPayload = adapter.docs["global_role_directory/$newEmail"] as Map<String, Any?>
        assertEquals(false, deletedPayload["isActive"])
    }

    @Test
    fun `Full database backup and restore is strictly blocked for AGENT and POS roles`() = runBlocking {
        val adapter = InMemoryFirestoreAdapter()
        var currentRole = AppUserRole.DISTRIBUTOR_AGENT
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter,
            activeRoleProvider = { currentRole }
        )

        // 1. Agent role push/pull/checkRemoteBackup should be blocked
        val checkRes = syncManager.checkRemoteBackup("UID_123", "agent@gmail.com")
        assertNull(checkRes)

        val pushRes = syncManager.syncPush("UID_123", "agent@gmail.com")
        assertTrue(pushRes.isFailure)
        assertTrue(pushRes.exceptionOrNull()?.message?.contains("مالك الشبكة") == true)

        val pullRes = syncManager.syncPull("UID_123", "agent@gmail.com")
        assertTrue(pullRes.isFailure)
        assertTrue(pullRes.exceptionOrNull()?.message?.contains("مالك الشبكة") == true)

        // 2. POS role push/pull should also be blocked
        currentRole = AppUserRole.POS_MERCHANT
        val posPushRes = syncManager.syncPush("UID_456", "pos@gmail.com")
        assertTrue(posPushRes.isFailure)

        // 3. NETWORK_OWNER should be allowed
        currentRole = AppUserRole.NETWORK_OWNER
        val ownerPushRes = syncManager.syncPush("UID_789", "owner@gmail.com")
        // Will proceed past role guard
        assertFalse(ownerPushRes.exceptionOrNull()?.message?.contains("مالك الشبكة") == true)
    }

    @Test
    fun `Phase 2 - DocumentVerificationStatus transitions have ZERO side effects on LedgerWriter balances`() = runBlocking {
        val ledgerDb = AppDatabase.createInMemory(context)
        try {
            AppDatabase.installTriggers(ledgerDb.openHelper.writableDatabase)
            AppDatabase.seedDefaultData(ledgerDb.openHelper.writableDatabase)

            val writer = com.example.data.ledger.LedgerWriter(ledgerDb, enableInvariantValidation = true)
            val invariants = com.example.data.ledger.LedgerInvariants(ledgerDb)
            val authManager = AuthManager(context)

            val posParty = com.example.data.local.entity.PartyEntity(
                id = "POS_GROCERY_202",
                name = "بقالة التوفيق",
                phone = "770123456",
                isCustomer = true
            )
            ledgerDb.partyDao().insertParty(posParty)
            val rate = com.example.core.model.ExchangeRate.parity(com.example.core.model.CurrencyCode.YER)

            // 1. Post Sales Invoice: 50,000 YER (5,000,000 minor)
            val invoice = writer.postSalesInvoice(
                partyId = posParty.id,
                fiscalYear = 2026,
                dateEpochDay = 20100L,
                currency = com.example.core.model.CurrencyCode.YER,
                exchangeRate = rate,
                cardItems = listOf(com.example.data.ledger.SalesItemSpec("كروت 2 جيجا", 50, 100000L)),
                serviceItems = emptyList()
            )

            // 2. Post Receipt Voucher: 30,000 YER (3,000,000 minor)
            val receipt = writer.postCustomerReceipt(
                partyId = posParty.id,
                treasuryId = "TR_MAIN_YER",
                fiscalYear = 2026,
                dateEpochDay = 20101L,
                amountOrigMinor = 3000000L,
                currency = com.example.core.model.CurrencyCode.YER,
                exchangeRate = rate,
                allocations = listOf(com.example.data.ledger.InvoiceAllocationSpec(invoice.id, 3000000L))
            )

            // Snapshot ledger balances BEFORE any POS verification or dispute
            val arBefore = ledgerDb.journalDao().getNetDebitBalanceForAccount(com.example.core.ledger.AccountConstants.ACCOUNTS_RECEIVABLE)
            val revBefore = ledgerDb.journalDao().getNetDebitBalanceForAccount(com.example.core.ledger.AccountConstants.CARD_SALES_REVENUE)
            val cashBefore = ledgerDb.journalDao().getNetDebitBalanceForAccount(com.example.core.ledger.AccountConstants.CASH_VAULT)
            val entriesCountBefore = ledgerDb.journalDao().getAllEntriesSync().size
            assertEquals(2000000L, arBefore) // 50,000 - 30,000 = 20,000 YER (2,000,000 minor)

            // 3. Initial state is PENDING_POS_CONFIRMATION
            val initialInvVer = authManager.getDocumentVerification(invoice.id, posParty.id, "NET_01")
            assertEquals(com.example.data.auth.DocumentVerificationStatus.PENDING_POS_CONFIRMATION, initialInvVer.status)
            assertEquals("⏳ بانتظار تأكيد البقالة", initialInvVer.status.posBadgeAr)

            // 4. Transition Invoice: PENDING -> CONFIRMED_BY_POS
            val confirmedInv = authManager.confirmDocumentByPos(
                documentId = invoice.id,
                partyId = posParty.id,
                networkId = "NET_01",
                accessCode = "POS-998877",
                verifiedAtEpochMs = 1760000001000L
            )
            assertEquals(com.example.data.auth.DocumentVerificationStatus.CONFIRMED_BY_POS, confirmedInv.status)
            assertEquals("✅ مؤكد من نقطة البيع", confirmedInv.status.posBadgeAr)
            assertEquals("✅ مؤكد من البقالة", confirmedInv.status.ownerBadgeAr)
            assertEquals(1760000001000L, confirmedInv.verifiedAtEpochMs)

            // 5. Transition Receipt: PENDING -> DISPUTED_BY_POS with note
            val disputedReceipt = authManager.disputeDocumentByPos(
                documentId = receipt.id,
                partyId = posParty.id,
                disputeNote = "المبلغ المسلم للموزع 50,000 وليس 30,000",
                networkId = "NET_01",
                accessCode = "POS-998877",
                verifiedAtEpochMs = 1760000002000L
            )
            assertEquals(com.example.data.auth.DocumentVerificationStatus.DISPUTED_BY_POS, disputedReceipt.status)
            assertEquals("المبلغ المسلم للموزع 50,000 وليس 30,000", disputedReceipt.disputeNote)
            assertEquals("⚠️ يوجد ملاحظة / اعتراض", disputedReceipt.status.posBadgeAr)
            assertEquals("⚠️ اعتراض من البقالة", disputedReceipt.status.ownerBadgeAr)

            // 6. Verify ZERO mutation to LedgerWriter balances, journal lines, or accounting invariants
            val arAfter = ledgerDb.journalDao().getNetDebitBalanceForAccount(com.example.core.ledger.AccountConstants.ACCOUNTS_RECEIVABLE)
            val revAfter = ledgerDb.journalDao().getNetDebitBalanceForAccount(com.example.core.ledger.AccountConstants.CARD_SALES_REVENUE)
            val cashAfter = ledgerDb.journalDao().getNetDebitBalanceForAccount(com.example.core.ledger.AccountConstants.CASH_VAULT)
            val entriesCountAfter = ledgerDb.journalDao().getAllEntriesSync().size

            assertEquals(arBefore, arAfter)
            assertEquals(revBefore, revAfter)
            assertEquals(cashBefore, cashAfter)
            assertEquals(entriesCountBefore, entriesCountAfter)
            assertTrue(invariants.verifyAll(failFast = true).isValid)
        } finally {
            ledgerDb.close()
        }
    }

    @Test
    fun `Phase 2 - FirestoreSyncManager syncs POS verifications under networks_networkId_parties_partyId_verifications_docId with local fallback`() = runBlocking {
        val adapter = InMemoryFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )
        val authManager = AuthManager(context)

        val confirmedRecord = authManager.confirmDocumentByPos(
            documentId = "DOC_INV_501",
            partyId = "PARTY_POS_1",
            networkId = "NET_MAIN",
            accessCode = "POS-ABC123",
            verifiedAtEpochMs = 1765000000000L
        )
        val disputedRecord = authManager.disputeDocumentByPos(
            documentId = "DOC_RCV_502",
            partyId = "PARTY_POS_1",
            disputeNote = "فرق 10,000 ريال في السند",
            networkId = "NET_MAIN",
            accessCode = "POS-ABC123",
            verifiedAtEpochMs = 1765000005000L
        )

        // Sync to Firestore under networks/{networkId}/parties/{partyId}/verifications/{documentId}
        assertTrue(syncManager.syncDocumentVerificationToCloud("NET_MAIN", "PARTY_POS_1", confirmedRecord).isSuccess)
        assertTrue(syncManager.syncDocumentVerificationToCloud("NET_MAIN", "PARTY_POS_1", disputedRecord).isSuccess)

        assertNotNull(adapter.docs["networks/NET_MAIN/parties/PARTY_POS_1/verifications/DOC_INV_501"])
        assertNotNull(adapter.docs["networks/NET_MAIN/parties/PARTY_POS_1/verifications/DOC_RCV_502"])

        val pulled = syncManager.pullPartyDocumentVerifications("NET_MAIN", "PARTY_POS_1")
        assertEquals(2, pulled.size)
        val pulledDispute = pulled.first { it.documentId == "DOC_RCV_502" }
        assertEquals(com.example.data.auth.DocumentVerificationStatus.DISPUTED_BY_POS, pulledDispute.status)
        assertEquals("فرق 10,000 ريال في السند", pulledDispute.disputeNote)
    }

    @Test
    fun `Phase 3 - PosRestockOrder and PosSupportTicket lifecycle transitions and Firestore sync have ZERO side effects on LedgerWriter`() = runBlocking {
        val ledgerDb = AppDatabase.createInMemory(context)
        try {
            AppDatabase.installTriggers(ledgerDb.openHelper.writableDatabase)
            AppDatabase.seedDefaultData(ledgerDb.openHelper.writableDatabase)

            val writer = com.example.data.ledger.LedgerWriter(ledgerDb, enableInvariantValidation = true)
            val invariants = com.example.data.ledger.LedgerInvariants(ledgerDb)
            val authManager = AuthManager(context)
            val adapter = InMemoryFirestoreAdapter()
            val syncManager = FirestoreSyncManager(
                context = context,
                db = ledgerDb,
                backupRestoreUseCase = BackupRestoreUseCase(ledgerDb, context = context),
                firestoreAdapter = adapter
            )

            val posParty = com.example.data.local.entity.PartyEntity(
                id = "POS_GROCERY_303",
                name = "بقالة البركة",
                phone = "773344556",
                isCustomer = true
            )
            ledgerDb.partyDao().insertParty(posParty)
            val rate = com.example.core.model.ExchangeRate.parity(com.example.core.model.CurrencyCode.YER)

            // Post initial invoice to establish baseline ledger state
            writer.postSalesInvoice(
                partyId = posParty.id,
                fiscalYear = 2026,
                dateEpochDay = 20110L,
                currency = com.example.core.model.CurrencyCode.YER,
                exchangeRate = rate,
                cardItems = listOf(com.example.data.ledger.SalesItemSpec("كرت 500 ريال", 20, 50000L)),
                serviceItems = emptyList()
            )

            val arBefore = ledgerDb.journalDao().getNetDebitBalanceForAccount(com.example.core.ledger.AccountConstants.ACCOUNTS_RECEIVABLE)
            val revBefore = ledgerDb.journalDao().getNetDebitBalanceForAccount(com.example.core.ledger.AccountConstants.CARD_SALES_REVENUE)
            val entriesBefore = ledgerDb.journalDao().getAllEntriesSync().size
            assertEquals(1000000L, arBefore) // 10,000 YER = 1,000,000 minor

            // 1. Create POS Restock Order (PENDING)
            val orderItems = listOf(
                com.example.data.auth.PosRestockOrderItem(
                    packageId = "PKG_200",
                    packageName = "كرت 200 ريال - 1 جيجا",
                    unitPrice = 20000L,
                    requestedQuantity = 50
                ),
                com.example.data.auth.PosRestockOrderItem(
                    packageId = "PKG_500",
                    packageName = "كرت 500 ريال - 3 جيجا",
                    unitPrice = 50000L,
                    requestedQuantity = 20
                )
            )
            val createdOrder = authManager.createPosRestockOrder(
                partyId = posParty.id,
                partyName = posParty.name,
                items = orderItems,
                note = "يرجى إرسالها مع الموزع صباحاً",
                networkId = "NET_MAIN"
            )
            assertEquals(com.example.data.auth.RestockOrderStatus.PENDING, createdOrder.status)
            assertEquals("⏳ قيد الانتظار", createdOrder.status.badgeAr)
            assertEquals(2000000L, createdOrder.estimatedTotal) // (50*200 + 20*500) YER = 20,000 YER = 2,000,000 minor

            // Sync order to Firestore under networks/NET_MAIN/pos_orders/{orderId}
            assertTrue(syncManager.syncPosRestockOrderToCloud("NET_MAIN", createdOrder).isSuccess)
            assertNotNull(adapter.docs["networks/NET_MAIN/pos_orders/${createdOrder.orderId}"])

            // 2. Transition Order: PENDING -> PREPARING -> FULFILLED
            val preparingOrder = authManager.updatePosRestockOrderStatus(
                orderId = createdOrder.orderId,
                newStatus = com.example.data.auth.RestockOrderStatus.PREPARING,
                handledBy = "المالك"
            )
            assertNotNull(preparingOrder)
            assertEquals(com.example.data.auth.RestockOrderStatus.PREPARING, preparingOrder?.status)
            assertEquals("📦 جاري التجهيز", preparingOrder?.status?.badgeAr)

            val fulfilledOrder = authManager.updatePosRestockOrderStatus(
                orderId = createdOrder.orderId,
                newStatus = com.example.data.auth.RestockOrderStatus.FULFILLED,
                handledBy = "أحمد الموزع"
            )
            assertNotNull(fulfilledOrder)
            assertEquals(com.example.data.auth.RestockOrderStatus.FULFILLED, fulfilledOrder?.status)
            assertEquals("✅ تم التسليم", fulfilledOrder?.status?.badgeAr)
            assertEquals("أحمد الموزع", fulfilledOrder?.handledBy)

            assertTrue(syncManager.syncPosRestockOrderToCloud("NET_MAIN", fulfilledOrder!!).isSuccess)
            val pulledOrders = syncManager.pullPosRestockOrders("NET_MAIN")
            assertEquals(1, pulledOrders.size)
            assertEquals(com.example.data.auth.RestockOrderStatus.FULFILLED, pulledOrders.first().status)

            // 3. Create POS Support Ticket (OPEN) & transition to IN_PROGRESS -> RESOLVED with adminReply
            val createdTicket = authManager.createPosSupportTicket(
                partyId = posParty.id,
                partyName = posParty.name,
                category = com.example.data.auth.TicketCategory.VOUCHER_ISSUE,
                message = "الكرت لا يعمل لدى الزبون",
                voucherCode = "77889911",
                networkId = "NET_MAIN"
            )
            assertEquals(com.example.data.auth.TicketStatus.OPEN, createdTicket.status)
            assertEquals("77889911", createdTicket.voucherCode)
            assertEquals("مشكلة في كرت", createdTicket.category.labelAr)

            assertTrue(syncManager.syncPosSupportTicketToCloud("NET_MAIN", createdTicket).isSuccess)
            assertNotNull(adapter.docs["networks/NET_MAIN/pos_tickets/${createdTicket.ticketId}"])

            val resolvedTicket = authManager.updatePosSupportTicketStatus(
                ticketId = createdTicket.ticketId,
                newStatus = com.example.data.auth.TicketStatus.RESOLVED,
                adminReply = "تم تفعيل الكرت وإعادة ضبط الجلسة في المايكروتك"
            )
            assertNotNull(resolvedTicket)
            assertEquals(com.example.data.auth.TicketStatus.RESOLVED, resolvedTicket?.status)
            assertEquals("✅ تم الحل", resolvedTicket?.status?.badgeAr)
            assertEquals("تم تفعيل الكرت وإعادة ضبط الجلسة في المايكروتك", resolvedTicket?.adminReply)

            assertTrue(syncManager.syncPosSupportTicketToCloud("NET_MAIN", resolvedTicket!!).isSuccess)
            val pulledTickets = syncManager.pullPosSupportTickets("NET_MAIN")
            assertEquals(1, pulledTickets.size)
            assertEquals(com.example.data.auth.TicketStatus.RESOLVED, pulledTickets.first().status)
            assertEquals("تم تفعيل الكرت وإعادة ضبط الجلسة في المايكروتك", pulledTickets.first().adminReply)

            // 4. Verify ZERO side effects on LedgerWriter balances and journal entries
            val arAfter = ledgerDb.journalDao().getNetDebitBalanceForAccount(com.example.core.ledger.AccountConstants.ACCOUNTS_RECEIVABLE)
            val revAfter = ledgerDb.journalDao().getNetDebitBalanceForAccount(com.example.core.ledger.AccountConstants.CARD_SALES_REVENUE)
            val entriesAfter = ledgerDb.journalDao().getAllEntriesSync().size

            assertEquals(arBefore, arAfter)
            assertEquals(revBefore, revAfter)
            assertEquals(entriesBefore, entriesAfter)
            assertTrue(invariants.verifyAll(failFast = true).isValid)
        } finally {
            ledgerDb.close()
        }
    }

    @Test
    fun splashGatewayRouting_andPersistentAutoLogin_andSignOutReset() = runBlocking {
        context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        // 1. First-time launch: no active session saved -> SHOW_ROLE_SELECTION_GATEWAY
        val initialAuth = AuthManager(context)
        assertTrue(initialAuth.isFirstTimeOrLoggedOut)
        assertFalse(initialAuth.isOnboardingComplete.value)
        assertEquals(
            com.example.ui.screens.SplashGatewayDestination.SHOW_ROLE_SELECTION_GATEWAY,
            com.example.ui.screens.resolveSplashGatewayDestination(
                isOnboardingComplete = initialAuth.isOnboardingComplete.value,
                currentUser = initialAuth.currentUser.value,
                activeRole = initialAuth.activeRole.value
            )
        )

        // 2. Complete Owner onboarding -> subsequent app launch auto-routes to AUTO_ROUTE_OWNER
        val ownerSession = initialAuth.completeOwnerOnboarding(
            email = "owner@sammikrotik.com",
            displayName = "مالك الشبكة الرئيسي",
            networkId = "NET_CLOUD_1"
        )
        assertTrue(initialAuth.isOnboardingComplete.value)
        assertEquals(AppUserRole.NETWORK_OWNER, ownerSession.role)

        val relaunchedOwnerAuth = AuthManager(context)
        assertTrue(relaunchedOwnerAuth.isOnboardingComplete.value)
        assertFalse(relaunchedOwnerAuth.isFirstTimeOrLoggedOut)
        assertEquals("owner@sammikrotik.com", relaunchedOwnerAuth.currentUser.value?.email)
        assertEquals(
            com.example.ui.screens.SplashGatewayDestination.AUTO_ROUTE_OWNER,
            com.example.ui.screens.resolveSplashGatewayDestination(
                isOnboardingComplete = relaunchedOwnerAuth.isOnboardingComplete.value,
                currentUser = relaunchedOwnerAuth.currentUser.value,
                activeRole = relaunchedOwnerAuth.activeRole.value
            )
        )

        // Generate Agent & POS codes while logged in as Owner
        val agentRecord = relaunchedOwnerAuth.createOrUpdateAgentInviteCode(
            agentName = "الموزع خالد",
            permissions = AgentPermissions(canCreateSalesInvoices = true, canCollectReceipts = true),
            networkId = "NET_CLOUD_1"
        )
        val posRecord = relaunchedOwnerAuth.generateOrGetPosCode(
            partyId = "PARTY_88",
            partyName = "بقالة الأمل",
            networkId = "NET_CLOUD_1"
        )

        // 3. Explicit sign-out resets to SHOW_ROLE_SELECTION_GATEWAY
        relaunchedOwnerAuth.signOut(preserveLocalRoleCodesForSameDeviceSwitch = true)
        assertFalse(relaunchedOwnerAuth.isOnboardingComplete.value)
        assertTrue(relaunchedOwnerAuth.isFirstTimeOrLoggedOut)
        assertEquals(
            com.example.ui.screens.SplashGatewayDestination.SHOW_ROLE_SELECTION_GATEWAY,
            com.example.ui.screens.resolveSplashGatewayDestination(
                isOnboardingComplete = relaunchedOwnerAuth.isOnboardingComplete.value,
                currentUser = relaunchedOwnerAuth.currentUser.value,
                activeRole = relaunchedOwnerAuth.activeRole.value
            )
        )

        // Verify relaunching after sign-out still shows the Role Selection Gateway
        val relaunchedAfterSignOut = AuthManager(context)
        assertFalse(relaunchedAfterSignOut.isOnboardingComplete.value)
        assertEquals(
            com.example.ui.screens.SplashGatewayDestination.SHOW_ROLE_SELECTION_GATEWAY,
            com.example.ui.screens.resolveSplashGatewayDestination(
                isOnboardingComplete = relaunchedAfterSignOut.isOnboardingComplete.value,
                currentUser = relaunchedAfterSignOut.currentUser.value,
                activeRole = relaunchedAfterSignOut.activeRole.value
            )
        )

        // 4. Login as Distributor Agent with Email -> subsequent app launch auto-routes to AUTO_ROUTE_AGENT
        val agentLogin = relaunchedAfterSignOut.loginWithAgentInviteCode(
            codeInput = agentRecord.code,
            nameOrPinInput = "الموزع خالد",
            emailInput = "khaled.agent@sammikrotik.com"
        )
        assertTrue(agentLogin.isSuccess)
        val relaunchedAgentAuth = AuthManager(context)
        assertTrue(relaunchedAgentAuth.isOnboardingComplete.value)
        assertEquals(AppUserRole.DISTRIBUTOR_AGENT, relaunchedAgentAuth.activeRole.value)
        assertEquals("khaled.agent@sammikrotik.com", relaunchedAgentAuth.currentUser.value?.email)
        assertEquals(
            com.example.ui.screens.SplashGatewayDestination.AUTO_ROUTE_AGENT,
            com.example.ui.screens.resolveSplashGatewayDestination(
                isOnboardingComplete = relaunchedAgentAuth.isOnboardingComplete.value,
                currentUser = relaunchedAgentAuth.currentUser.value,
                activeRole = relaunchedAgentAuth.activeRole.value
            )
        )

        // 5. Switch to POS Merchant with Email -> subsequent app launch auto-routes to AUTO_ROUTE_POS
        relaunchedAgentAuth.signOut(preserveLocalRoleCodesForSameDeviceSwitch = true)
        val posLogin = relaunchedAgentAuth.loginWithPosTransparencyCode(
            codeInput = posRecord.code,
            emailInput = "amal.pos@sammikrotik.com"
        )
        assertTrue(posLogin.isSuccess)
        val relaunchedPosAuth = AuthManager(context)
        assertTrue(relaunchedPosAuth.isOnboardingComplete.value)
        assertEquals(AppUserRole.POS_MERCHANT, relaunchedPosAuth.activeRole.value)
        assertEquals("PARTY_88", relaunchedPosAuth.currentUser.value?.boundPartyId)
        assertEquals(
            com.example.ui.screens.SplashGatewayDestination.AUTO_ROUTE_POS,
            com.example.ui.screens.resolveSplashGatewayDestination(
                isOnboardingComplete = relaunchedPosAuth.isOnboardingComplete.value,
                currentUser = relaunchedPosAuth.currentUser.value,
                activeRole = relaunchedPosAuth.activeRole.value
            )
        )
    }

    @Test
    fun cloudEmailIdentityBinding_andNewDeviceRecovery_restoresOwnerAgentAndPosSessions() = runBlocking {
        context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sammikrotik_cloud_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        val adapter = InMemoryFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter
        )
        val deviceOneAuth = AuthManager(context)

        // 1. Setup Owner, Agent, and POS on Device 1 and sync their access codes + email bindings to Firestore
        val ownerSession = deviceOneAuth.completeOwnerOnboarding(
            email = "admin@isp-network.com",
            displayName = "المهندس سام",
            networkId = "NET_ISP_99"
        )
        val ownerBinding = deviceOneAuth.buildCloudBindingForSession(ownerSession)!!
        assertTrue(syncManager.bindUserEmailIdentityToCloud(ownerBinding).isSuccess)
        assertNotNull(adapter.docs["users_by_email/${ownerBinding.sanitizedEmail}"])

        val agentRecord = deviceOneAuth.createOrUpdateAgentInviteCode(
            agentName = "الموزع ياسر",
            permissions = AgentPermissions(
                canCreateSalesInvoices = true,
                canCollectReceipts = true,
                canCreateDisbursements = true,
                canViewAssignedStock = true,
                canGeneratePosCodes = false
            ),
            networkId = "NET_ISP_99"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("NET_ISP_99", agentRecord).isSuccess)

        val posRecord = deviceOneAuth.generateOrGetPosCode(
            partyId = "PARTY_402",
            partyName = "سوبرماركت النخيل",
            networkId = "NET_ISP_99"
        )
        assertTrue(syncManager.syncAccessCodeToCloud("NET_ISP_99", posRecord).isSuccess)

        // Agent logs in on Device 1 with email -> bind to users_by_email
        val agentSession = deviceOneAuth.loginWithAgentInviteCode(
            codeInput = agentRecord.code,
            nameOrPinInput = "الموزع ياسر",
            emailInput = "yasser.agent@isp-network.com"
        ).getOrThrow()
        val agentBinding = deviceOneAuth.buildCloudBindingForSession(agentSession)!!
        assertEquals(agentRecord.code, agentBinding.agentCode)
        assertTrue(syncManager.bindUserEmailIdentityToCloud(agentBinding).isSuccess)
        assertNotNull(adapter.docs["users_by_email/${agentBinding.sanitizedEmail}"])

        // POS logs in on Device 1 with email -> bind to users_by_email
        val posSession = deviceOneAuth.loginWithPosTransparencyCode(
            codeInput = posRecord.code,
            emailInput = "nakheel.pos@isp-network.com"
        ).getOrThrow()
        val posBinding = deviceOneAuth.buildCloudBindingForSession(posSession)!!
        assertEquals(posRecord.code, posBinding.posCode)
        assertTrue(syncManager.bindUserEmailIdentityToCloud(posBinding).isSuccess)
        assertNotNull(adapter.docs["users_by_email/${posBinding.sanitizedEmail}"])

        // 2. Simulate New Device (Wipe local SharedPreferences completely; keep only cloud adapter)
        context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sammikrotik_cloud_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        val newDeviceAuth = AuthManager(context)
        assertTrue(newDeviceAuth.isFirstTimeOrLoggedOut)
        assertTrue(newDeviceAuth.accessCodes.value.isEmpty())

        // 2a. Recover POS Merchant on New Device by Email ONLY (no manual POS-XXXXXX code entry needed!)
        val posRecovery = newDeviceAuth.recoverOrBindSessionByEmail(
            email = "NAKHEEL.POS@isp-network.com",
            selectedRole = AppUserRole.POS_MERCHANT,
            cloudIdentityLookup = { email -> syncManager.fetchUserEmailIdentityFromCloud(email) },
            cloudAccessCodeLookup = { netId, code -> syncManager.fetchAccessCodeFromCloud(netId, code) }
        ).getOrThrow()
        assertTrue(posRecovery is com.example.data.auth.EmailIdentityResolution.RestoredFromCloud)
        val restoredPosSession = (posRecovery as com.example.data.auth.EmailIdentityResolution.RestoredFromCloud).session
        assertEquals(AppUserRole.POS_MERCHANT, restoredPosSession.role)
        assertEquals("NET_ISP_99", restoredPosSession.networkId)
        assertEquals(posRecord.code, restoredPosSession.accessCode)
        assertEquals("PARTY_402", restoredPosSession.boundPartyId)
        assertTrue(newDeviceAuth.isOnboardingComplete.value)

        // 2b. Recover Distributor Agent on New Device by Email ONLY (no manual AGT-XXXX code entry needed!)
        newDeviceAuth.signOut()
        val agentRecovery = newDeviceAuth.recoverOrBindSessionByEmail(
            email = "yasser.agent@isp-network.com",
            selectedRole = AppUserRole.DISTRIBUTOR_AGENT,
            cloudIdentityLookup = { email -> syncManager.fetchUserEmailIdentityFromCloud(email) },
            cloudAccessCodeLookup = { netId, code -> syncManager.fetchAccessCodeFromCloud(netId, code) }
        ).getOrThrow()
        assertTrue(agentRecovery is com.example.data.auth.EmailIdentityResolution.RestoredFromCloud)
        val restoredAgentSession = (agentRecovery as com.example.data.auth.EmailIdentityResolution.RestoredFromCloud).session
        assertEquals(AppUserRole.DISTRIBUTOR_AGENT, restoredAgentSession.role)
        assertEquals("NET_ISP_99", restoredAgentSession.networkId)
        assertEquals(agentRecord.code, restoredAgentSession.accessCode)
        assertEquals(agentRecord.agentId, restoredAgentSession.agentId)
        assertTrue(restoredAgentSession.agentPermissions.canCreateDisbursements)
        assertFalse(restoredAgentSession.agentPermissions.canGeneratePosCodes)

        // 2c. Recover Network Owner on New Device by Email ONLY
        newDeviceAuth.signOut()
        val ownerRecovery = newDeviceAuth.recoverOrBindSessionByEmail(
            email = "admin@isp-network.com",
            selectedRole = AppUserRole.NETWORK_OWNER,
            cloudIdentityLookup = { email -> syncManager.fetchUserEmailIdentityFromCloud(email) },
            cloudAccessCodeLookup = { netId, code -> syncManager.fetchAccessCodeFromCloud(netId, code) }
        ).getOrThrow()
        assertTrue(ownerRecovery is com.example.data.auth.EmailIdentityResolution.RestoredFromCloud)
        val restoredOwnerSession = (ownerRecovery as com.example.data.auth.EmailIdentityResolution.RestoredFromCloud).session
        assertEquals(AppUserRole.NETWORK_OWNER, restoredOwnerSession.role)
        assertEquals("NET_ISP_99", restoredOwnerSession.networkId)
        assertEquals("المهندس سام", restoredOwnerSession.displayName)

        // 2d. Unknown Email for Agent requires first-time AGT-XXXX code entry
        newDeviceAuth.signOut()
        val unknownAgentResolution = newDeviceAuth.recoverOrBindSessionByEmail(
            email = "new.agent@isp-network.com",
            selectedRole = AppUserRole.DISTRIBUTOR_AGENT,
            cloudIdentityLookup = { email -> syncManager.fetchUserEmailIdentityFromCloud(email) },
            cloudAccessCodeLookup = { netId, code -> syncManager.fetchAccessCodeFromCloud(netId, code) }
        ).getOrThrow()
        assertTrue(unknownAgentResolution is com.example.data.auth.EmailIdentityResolution.RequiresRoleCode)
    }

    @Test
    fun `Data Isolation - VoucherTransferRecord strictly isolates Distributor Agents from Owner-to-OtherPOS and other Agents transfers`() {
        val tOwnerToOtherPos = com.example.data.wallet.VoucherTransferRecord(
            transferId = "TRF_1",
            networkId = "NET_1",
            fromHolderId = "ADMIN",
            fromHolderName = "خزينة المالك",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.ADMIN,
            toHolderId = "PARTY_OSAMA",
            toHolderName = "اسامة",
            toHolderRole = com.example.data.wallet.WalletHolderRole.POS,
            issuedByUid = "OWNER_UID",
            profileName = "200",
            quantity = 10,
            unitPrice = 200L,
            unitPriceMinor = 20000L,
            totalAmountMinor = 200000L
        )
        val tOtherAgentToPos = com.example.data.wallet.VoucherTransferRecord(
            transferId = "TRF_2",
            networkId = "NET_1",
            fromHolderId = "AGENT_MOHAMMED",
            fromHolderName = "محمد المرادي",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.AGENT,
            toHolderId = "CASH_CUSTOMER",
            toHolderName = "عميل نقدي",
            toHolderRole = com.example.data.wallet.WalletHolderRole.POS,
            issuedByUid = "UID_MOHAMMED",
            profileName = "200",
            quantity = 1,
            unitPrice = 200L,
            unitPriceMinor = 20000L,
            totalAmountMinor = 20000L
        )
        val tOwnerToAgentAnir = com.example.data.wallet.VoucherTransferRecord(
            transferId = "TRF_3",
            networkId = "NET_1",
            fromHolderId = "ADMIN",
            fromHolderName = "خزينة المالك",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.ADMIN,
            toHolderId = "AGENT_ANIR",
            toHolderName = "انير",
            toHolderRole = com.example.data.wallet.WalletHolderRole.AGENT,
            issuedByUid = "OWNER_UID",
            profileName = "200",
            quantity = 50,
            unitPrice = 160L,
            unitPriceMinor = 16000L,
            totalAmountMinor = 800000L
        )
        val tAgentAnirToPos = com.example.data.wallet.VoucherTransferRecord(
            transferId = "TRF_4",
            networkId = "NET_1",
            fromHolderId = "AGENT_ANIR",
            fromHolderName = "انير",
            fromHolderRole = com.example.data.wallet.WalletHolderRole.AGENT,
            toHolderId = "PARTY_ANIR_POS",
            toHolderName = "بقالة الوكيل انير",
            toHolderRole = com.example.data.wallet.WalletHolderRole.POS,
            issuedByUid = "UID_ANIR",
            profileName = "200",
            quantity = 5,
            unitPrice = 180L,
            unitPriceMinor = 18000L,
            totalAmountMinor = 90000L
        )

        val allTransfers = listOf(tOwnerToOtherPos, tOtherAgentToPos, tOwnerToAgentAnir, tAgentAnirToPos)

        // 1. Network Owner sees ALL 4 transfers
        val ownerVisible = allTransfers.filter {
            it.isVisibleToRole(AppUserRole.NETWORK_OWNER, emptySet(), "OWNER_UID", null)
        }
        assertEquals(4, ownerVisible.size)

        // 2. Agent "انير" sees ONLY transfers received from Owner (TRF_3) or executed by himself (TRF_4)
        val anirVisible = allTransfers.filter {
            it.isVisibleToRole(
                role = AppUserRole.DISTRIBUTOR_AGENT,
                currentAgentIds = setOf("AGENT_ANIR"),
                currentUid = "UID_ANIR",
                boundPartyId = null
            )
        }
        assertEquals(listOf("TRF_3", "TRF_4"), anirVisible.map { it.transferId })
        assertFalse(anirVisible.any { it.transferId == "TRF_1" || it.transferId == "TRF_2" })

        // 3. POS "اسامة" sees ONLY transfers addressed to PARTY_OSAMA (TRF_1)
        val osamaVisible = allTransfers.filter {
            it.isVisibleToRole(AppUserRole.POS_MERCHANT, emptySet(), "UID_OSAMA", "PARTY_OSAMA")
        }
        assertEquals(listOf("TRF_1"), osamaVisible.map { it.transferId })
    }

    @Test
    fun `Data Isolation - PosRestockOrder and PosSupportTicket scoping isolates Agents and syncs network packages`() = runBlocking {
        val adapter = InMemoryFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = BackupRestoreUseCase(db, context = context),
            firestoreAdapter = adapter,
            activeRoleProvider = { AppUserRole.DISTRIBUTOR_AGENT },
            activeAgentIdProvider = { "AGENT_ANIR" }
        )

        val ownerOrder = com.example.data.auth.PosRestockOrder(
            orderId = "ORD_OSAMA_1",
            networkId = "NET_1",
            partyId = "PARTY_OSAMA",
            partyName = "اسامة",
            assignedAgentId = null,
            targetRecipientUid = "OWNER_UID",
            items = listOf(com.example.data.auth.PosRestockOrderItem("PKG_200", "كرت 200", 200L, 50))
        )
        val otherAgentOrder = com.example.data.auth.PosRestockOrder(
            orderId = "ORD_OTHER_2",
            networkId = "NET_1",
            partyId = "PARTY_MOHAMMED_POS",
            partyName = "بقالة تابعة لمحمد",
            assignedAgentId = "AGENT_MOHAMMED",
            targetRecipientUid = "UID_MOHAMMED",
            items = listOf(com.example.data.auth.PosRestockOrderItem("PKG_200", "كرت 200", 200L, 20))
        )
        val anirOrder = com.example.data.auth.PosRestockOrder(
            orderId = "ORD_ANIR_3",
            networkId = "NET_1",
            partyId = "PARTY_ANIR_POS",
            partyName = "بقالة تابعة لانير",
            assignedAgentId = "AGENT_ANIR",
            targetRecipientUid = "UID_ANIR",
            items = listOf(com.example.data.auth.PosRestockOrderItem("PKG_500", "كرت 500", 500L, 10))
        )

        syncManager.syncPosRestockOrderToCloud("NET_1", ownerOrder)
        syncManager.syncPosRestockOrderToCloud("NET_1", otherAgentOrder)
        syncManager.syncPosRestockOrderToCloud("NET_1", anirOrder)

        // Agent "انير" pulls ONLY his assigned order (ORD_ANIR_3), NEVER Osama's or Mohammed's
        val agentPulledOrders = syncManager.pullPosRestockOrders(
            networkId = "NET_1",
            role = AppUserRole.DISTRIBUTOR_AGENT,
            agentIds = setOf("AGENT_ANIR"),
            currentUid = "UID_ANIR"
        )
        assertEquals(listOf("ORD_ANIR_3"), agentPulledOrders.map { it.orderId })

        // Network Owner pulls ALL 3 orders
        val ownerPulledOrders = syncManager.pullPosRestockOrders(
            networkId = "NET_1",
            role = AppUserRole.NETWORK_OWNER
        )
        assertEquals(3, ownerPulledOrders.size)

        // Same isolation for Support Tickets
        val ownerTicket = com.example.data.auth.PosSupportTicket(
            ticketId = "TCK_OWNER_1",
            networkId = "NET_1",
            partyId = "PARTY_OSAMA",
            partyName = "اسامة",
            assignedAgentId = null,
            targetRecipientUid = "OWNER_UID",
            message = "بلاغ خاص بالمالك"
        )
        val anirTicket = com.example.data.auth.PosSupportTicket(
            ticketId = "TCK_ANIR_2",
            networkId = "NET_1",
            partyId = "PARTY_ANIR_POS",
            partyName = "بقالة انير",
            assignedAgentId = "AGENT_ANIR",
            targetRecipientUid = "UID_ANIR",
            message = "بلاغ خاص بالوكيل انير"
        )
        syncManager.syncPosSupportTicketToCloud("NET_1", ownerTicket)
        syncManager.syncPosSupportTicketToCloud("NET_1", anirTicket)

        val agentPulledTickets = syncManager.pullPosSupportTickets(
            networkId = "NET_1",
            role = AppUserRole.DISTRIBUTOR_AGENT,
            agentIds = setOf("AGENT_ANIR"),
            currentUid = "UID_ANIR"
        )
        assertEquals(listOf("TCK_ANIR_2"), agentPulledTickets.map { it.ticketId })

        // Network Card Packages Auto-Sync (`networks/{networkId}/packages`)
        val pkg200 = com.example.data.local.entity.CardPackageEntity(
            id = "PKG_200",
            name = "كرت 200 ريال",
            durationOrQuota = "1GB / 24h",
            retailPriceMinor = 20000L,
            wholesalePriceMinor = 16000L,
            isActive = true
        )
        val pkg500 = com.example.data.local.entity.CardPackageEntity(
            id = "PKG_500",
            name = "كرت 500 ريال",
            durationOrQuota = "3GB / 72h",
            retailPriceMinor = 50000L,
            wholesalePriceMinor = 42000L,
            isActive = true
        )
        assertTrue(syncManager.syncCardPackageToCloud("NET_1", pkg200).isSuccess)
        assertTrue(syncManager.syncCardPackageToCloud("NET_1", pkg500).isSuccess)
        assertNotNull(adapter.docs["networks/NET_1/packages/PKG_200"])
        assertNotNull(adapter.docs["networks/NET_1/packages/PKG_500"])

        val pulledPackages = syncManager.pullNetworkCardPackages("NET_1")
        assertEquals(2, pulledPackages.size)
        val roomPackages = db.cardPackageDao().getAllPackagesSync()
        assertEquals(2, roomPackages.size)
        assertTrue(roomPackages.any { it.id == "PKG_200" && it.wholesalePriceMinor == 16000L })
    }

    @Test
    fun `firestore rules enforce strict agent row-level isolation and network packages read access`() {
        val candidates = listOf(java.io.File("firestore.rules"), java.io.File("../firestore.rules"))
        val rulesFile = candidates.firstOrNull { it.exists() }
        assertNotNull("firestore.rules must exist", rulesFile)
        val text = rulesFile?.readText().orEmpty()

        assertTrue(text.contains("function callerAgentId(netId)"))
        assertTrue(text.contains("match /networks/{networkId}/packages/{packageId}"))
        assertTrue(text.contains("match /networks/{networkId}/pos_transfers/{transferId}"))
        assertTrue(text.contains("match /networks/{networkId}/pos_complaints/{complaintId}"))
        assertTrue(text.contains("resource.data.get('assignedAgentId', '') == callerAgentId(networkId)"))
        assertTrue(text.contains("resource.data.get('fromHolderId', '') == callerAgentId("))
        assertTrue(text.contains("resource.data.get('toHolderId', '') == callerAgentId("))
    }
}
