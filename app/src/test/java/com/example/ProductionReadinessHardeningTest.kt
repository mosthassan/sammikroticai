package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthManager
import com.example.data.auth.TenantIsolationManager
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PartyEntity
import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterOSCopilotExecutor
import com.example.domain.subscription.AdminAuthPolicy
import com.example.domain.usecase.BackupRestoreUseCase
import com.example.util.AppLockManager
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProductionReadinessHardeningTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.createInMemory(context)
        AppDatabase.installTriggers(db.openHelper.writableDatabase)
        AppDatabase.seedDefaultData(db.openHelper.writableDatabase)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun backupRestore_preservesAssignedAgentIdAndOverwritesDeviceTombstones() = runBlocking {
        val netRepo = NetworkRepository(context)
        val party = PartyEntity(
            id = "PARTY_POS_AGENT_1",
            name = "نقطة السلام",
            phone = "770000111",
            isCustomer = true,
            assignedAgentId = "AGT-9921"
        )
        db.partyDao().insertParty(party)

        val device = NetworkDevice(
            id = "dev_restore_tombstone_test",
            name = "سكتور المطار",
            ipAddress = "10.10.20.2",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            status = DeviceStatus.ONLINE,
            interfaceName = "ether2",
            webManagementPort = 443
        )
        netRepo.addOrUpdateDevice(device)

        val backupUseCase = BackupRestoreUseCase(
            db = db,
            deviceDao = netRepo,
            networkRepository = netRepo,
            context = context
        )
        val exportedJson = backupUseCase.exportDatabaseToJson()

        // Simulate local wipe where deleteAllDevices records tombstones in SharedPreferences
        db.openHelper.writableDatabase.execSQL("DELETE FROM parties")
        netRepo.deleteAllDevices()
        assertTrue(netRepo.getAllDevices().isEmpty())

        val restoreRes = backupUseCase.restoreDatabaseFromJson(exportedJson)
        assertTrue("Restore must succeed: ${restoreRes.exceptionOrNull()?.message}", restoreRes.isSuccess)

        val restoredParty = db.partyDao().getAllPartiesSync().firstOrNull { it.id == "PARTY_POS_AGENT_1" }
        assertNotNull(restoredParty)
        assertEquals("AGT-9921", restoredParty?.assignedAgentId)

        val restoredDevice = netRepo.getAllDevices().firstOrNull { it.id == "dev_restore_tombstone_test" }
        assertNotNull("Device must be restored cleanly despite prior deleteAllDevices tombstones", restoredDevice)
        assertEquals(DeviceVendorProtocol.UBIQUITI_AIROS, restoredDevice?.vendor)
        assertEquals("ether2", restoredDevice?.interfaceName)
        assertEquals(443, restoredDevice?.webManagementPort)
    }

    @Test
    fun walledGardenHostMatch_rejectsShortSubstringCollisionsAndAllowsExactOrSubdomain() {
        assertTrue(
            RouterOSCopilotExecutor.isWalledGardenHostMatch(
                entryDstHost = "*.whatsapp.net",
                expectedDstHostPattern = "*whatsapp.net*",
                cleanDomain = "whatsapp.net"
            )
        )
        assertTrue(
            RouterOSCopilotExecutor.isWalledGardenHostMatch(
                entryDstHost = "web.whatsapp.com",
                expectedDstHostPattern = "*.whatsapp.com",
                cleanDomain = "whatsapp.com"
            )
        )
        assertFalse(
            RouterOSCopilotExecutor.isWalledGardenHostMatch(
                entryDstHost = "payment.company.com",
                expectedDstHostPattern = "*.t.co",
                cleanDomain = "t.co"
            )
        )
        assertFalse(
            RouterOSCopilotExecutor.isWalledGardenHostMatch(
                entryDstHost = "myapp-portal.org",
                expectedDstHostPattern = "*.app",
                cleanDomain = "app"
            )
        )
    }

    @Test
    fun authManagerSignOut_completesPromptlyAndClearsSessionFlows() = runBlocking {
        val authManager = AuthManager(context)
        authManager.signInDirectly("owner@test.com", "Owner Test")
        assertNotNull(authManager.currentUser.value)

        withTimeout(4_000L) {
            authManager.signOut()
        }

        assertEquals(null, authManager.currentUser.value)
        assertTrue(authManager.accessCodes.value.isEmpty())
        assertTrue(authManager.linkedPosNetworks.value.isEmpty())
    }

    @Test
    fun adminAuthPolicy_usesSha256DigestsAndEnforcesAllowlist() {
        val projectRoot = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").exists() }
        assertNotNull(projectRoot)
        val sourceText = File(projectRoot, "app/src/main/java/com/example/domain/subscription/AdminAuthPolicy.kt").readText()
        assertFalse("Plaintext admin email must not be embedded in source", sourceText.contains("mosthassan.ye@gmail.com"))
        assertFalse("Plaintext admin email must not be embedded in source", sourceText.contains("mosthassan.ye4@gmail.com"))

        assertTrue(AdminAuthPolicy.isAdmin("mosthassan.ye@gmail.com"))
        assertTrue(AdminAuthPolicy.canManageAppResellers("mosthassan.ye4@gmail.com"))
        assertFalse(AdminAuthPolicy.isAdmin("attacker@gmail.com"))
    }

    @Test
    fun tenantIsolationManager_wipesAiPrefsAndTracksAppLockStorageMode() = runBlocking {
        val aiPrefs = context.getSharedPreferences("sam_ai_prefs_fallback", Context.MODE_PRIVATE)
        aiPrefs.edit().putString("ai_api_key", "temp_key_123").commit()

        val customLockPrefs = context.getSharedPreferences("test_lock_status_prefs", Context.MODE_PRIVATE)
        val lockManager = AppLockManager(context, customPrefs = customLockPrefs)
        assertTrue(lockManager.isUsingEncryptedStorage)

        TenantIsolationManager.wipeLocalTenantWorkspace(
            context = context,
            db = db
        )

        assertEquals("", aiPrefs.getString("ai_api_key", ""))
    }

    @Test
    fun firestoreRulesSimulation_blocksForgedPosLinkAndUnverifiedPosEmailBinding() = runBlocking {
        val adapter = RulesSimulatingFirestoreAdapter(
            authUid = "uid_attacker",
            authEmail = "attacker@evil.com"
        )

        // 1. Forged linked_pos_networks without active POS access_codes_index or global_role_directory proof -> blocked
        var linkRejected = false
        try {
            adapter.set(
                "users/uid_attacker/linked_pos_networks/victim_net_1",
                mapOf(
                    "networkId" to "victim_net_1",
                    "partyId" to "PARTY_VICTIM",
                    "accessCode" to "POS-FAKE99",
                    "isActive" to true
                ),
                merge = false
            )
        } catch (_: SecurityException) {
            linkRejected = true
        }
        assertTrue("Forged linked_pos_networks document must be rejected", linkRejected)

        // 2. Unverified POS_MERCHANT users_by_email creation on another network -> blocked
        var posEmailRejected = false
        try {
            adapter.set(
                "users_by_email/attacker_at_evil_com",
                mapOf(
                    "email" to "attacker@evil.com",
                    "role" to "POS_MERCHANT",
                    "networkId" to "victim_net_1",
                    "partyId" to "PARTY_VICTIM",
                    "uid" to "uid_attacker"
                ),
                merge = false
            )
        } catch (_: SecurityException) {
            posEmailRejected = true
        }
        assertTrue("Unverified POS_MERCHANT users_by_email claim must be rejected", posEmailRejected)
    }
}
