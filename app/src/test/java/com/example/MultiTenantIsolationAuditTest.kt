package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.CurrencyCode
import com.example.data.auth.AgentPermissions
import com.example.data.auth.AuthManager
import com.example.data.auth.TenantIsolationManager
import com.example.data.card.CardStudioRepository
import com.example.data.card.CardTemplate
import com.example.data.local.AppDatabase
import com.example.data.local.entity.DocumentEntity
import com.example.data.local.entity.PartyEntity
import com.example.data.network.DeviceType
import com.example.data.network.NetworkConfig
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterProfilesRepository
import com.example.data.network.SubnetRange
import com.example.data.notifications.NotificationRepository
import com.example.util.QrCodeGenerator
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MultiTenantIsolationAuditTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(object : androidx.room.RoomDatabase.Callback() {
                override fun onCreate(sdb: androidx.sqlite.db.SupportSQLiteDatabase) {
                    AppDatabase.installTriggers(sdb)
                    AppDatabase.seedDefaultData(sdb)
                }
            })
            .build()
        TenantIsolationManager.clearActiveTenantUid(context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun freshInstall_hasZeroHardcodedDeveloperIdentityOrDemoData() = runBlocking {
        // 1. Clean Organization in Room (blank name, uninitialized, standard IFRS accounts ready)
        val org = db.organizationDao().getOrganizationSync()
        assertNotNull(org)
        assertEquals("", org!!.name)
        assertFalse("Fresh tenant org must start uninitialized for onboarding", org.isInitialized)
        assertTrue("Standard IFRS accounts must still be seeded", db.accountDao().getAllAccountsSync().size >= 20)
        assertEquals(0, db.documentDao().getAllDocumentsSync().size)

        // 2. Clean NetworkConfig & NetworkRepository (0 demo devices, 0 demo subnets)
        val defaultCfg = NetworkConfig()
        assertEquals("", defaultCfg.networkName)
        assertEquals("", defaultCfg.supportPhone)
        assertEquals("", defaultCfg.supportWhatsapp)
        assertEquals("", defaultCfg.approvedSubnet)
        assertFalse(defaultCfg.networkName.contains("طلقة"))

        val netRepo = NetworkRepository(context)
        netRepo.resetForNewTenant()
        val freshNetRepo = NetworkRepository(context)
        assertEquals("", freshNetRepo.config.value.networkName)
        assertTrue("Fresh tenant must start with 0 demo devices", freshNetRepo.devices.value.isEmpty())
        assertTrue("Fresh tenant must start with 0 demo subnets", freshNetRepo.subnets.value.isEmpty())

        // 3. Clean RouterProfilesRepository (0 hardcoded 10.0.0.1 / 192.168.88.1 profiles)
        val routerRepo = RouterProfilesRepository(context)
        routerRepo.resetForNewTenant()
        val freshRouterRepo = RouterProfilesRepository(context)
        assertTrue("Fresh tenant must start with 0 demo router profiles", freshRouterRepo.profiles.value.isEmpty())
        assertNull(freshRouterRepo.activeProfile.value)

        val defaultProfile = RouterConnectionProfile()
        assertEquals("", defaultProfile.host)
        assertEquals("", defaultProfile.name)
        assertEquals("", defaultProfile.username)

        // 4. Clean CardTemplate & CardStudioRepository (no 770446040, no 10.50.7.1, no طلقة نت)
        val defaultTemplate = CardTemplate()
        assertEquals("", defaultTemplate.networkName)
        assertEquals("", defaultTemplate.supportPhone)
        assertEquals("", defaultTemplate.hotspotLoginUrl)

        val studioRepo = CardStudioRepository(context)
        studioRepo.resetForNewTenant()
        studioRepo.getTemplatesSync().forEach { tpl ->
            assertEquals("", tpl.networkName)
            assertEquals("", tpl.supportPhone)
            assertEquals("", tpl.hotspotLoginUrl)
            assertFalse(tpl.supportPhone.contains("770446040"))
            assertFalse(tpl.hotspotLoginUrl.contains("10.50.7.1"))
            assertFalse(tpl.networkName.contains("طلقة"))
        }

        // 5. Clean QrCodeGenerator fallback matrix (no developer IP 10.50.7.1)
        val matrix = QrCodeGenerator.encodeToMatrix("")
        assertTrue("QR encoder must handle blank URL cleanly", matrix.isNotEmpty())
    }

    @Test
    fun crossTenantSwitch_atomicallyWipesPreviousTenantRoomFilesAndPrefs() = runBlocking {
        val netRepo = NetworkRepository(context)
        val routerRepo = RouterProfilesRepository(context)
        val studioRepo = CardStudioRepository(context)
        val notifRepo = NotificationRepository(context)

        // Bind workspace to Tenant A
        val firstSwitch = TenantIsolationManager.ensureWorkspaceBoundToTenant(
            context = context,
            newUid = "UID_TENANT_A",
            db = db,
            networkRepository = netRepo,
            routerProfilesRepository = routerRepo,
            cardStudioRepository = studioRepo,
            notificationRepository = notifRepo
        )
        assertFalse("Initial binding must not trigger cross-tenant wipe", firstSwitch)
        assertEquals("UID_TENANT_A", TenantIsolationManager.getActiveTenantUid(context))

        // Populate Tenant A data across Room, NetworkRepo, RouterProfiles, SharedPreferences
        db.organizationDao().updateOrganization(
            db.organizationDao().getOrganizationSync()!!.copy(name = "شبكة المالك الأول", isInitialized = true)
        )
        db.partyDao().insertParty(
            PartyEntity(
                id = "PARTY_TENANT_A",
                name = "بقالة المالك الأول",
                phone = "771111111",
                isCustomer = true
            )
        )
        db.documentDao().insertDocument(
            DocumentEntity(
                id = "DOC_TENANT_A",
                type = "SALES_INVOICE",
                docNumber = 1,
                fiscalYear = 2026,
                dateEpochDay = 20500L,
                partyId = "PARTY_TENANT_A",
                currency = CurrencyCode.YER.name,
                exchangeRateMicros = 1_000_000L,
                totalMinor = 50000L,
                totalBaseMinor = 50000L,
                status = "POSTED"
            )
        )
        netRepo.saveConfig(NetworkConfig(networkName = "شبكة المالك الأول", supportPhone = "771111111"))
        netRepo.addOrUpdateDevice(
            NetworkDevice(
                name = "برج المالك الأول",
                ipAddress = "10.90.1.10",
                deviceType = DeviceType.ACCESS_POINT
            )
        )
        netRepo.addOrUpdateSubnet(
            SubnetRange(
                name = "رينج A",
                cidr = "10.90.0.0/24",
                gateway = "10.90.0.1",
                dhcpRangeStart = "10.90.0.2",
                dhcpRangeEnd = "10.90.0.250",
                purpose = "LAN"
            )
        )
        routerRepo.saveProfile(
            RouterConnectionProfile(
                name = "راوتر المالك الأول",
                host = "10.90.0.1",
                username = "ownerA",
                password = "secretA",
                isActive = true
            )
        )
        context.getSharedPreferences("sam_router_terminal_prefs", Context.MODE_PRIVATE)
            .edit().putString("history", "/ip address print").commit()

        // Same UID re-login must NOT wipe Tenant A's data
        val sameUidSwitch = TenantIsolationManager.ensureWorkspaceBoundToTenant(
            context = context,
            newUid = "UID_TENANT_A",
            db = db,
            networkRepository = netRepo,
            routerProfilesRepository = routerRepo,
            cardStudioRepository = studioRepo,
            notificationRepository = notifRepo
        )
        assertFalse("Same UID login must preserve workspace", sameUidSwitch)
        assertEquals(1, netRepo.devices.value.size)
        assertEquals(1, db.documentDao().getAllDocumentsSync().size)

        // Now Tenant B logs in on the same device -> MUST wipe all Tenant A data atomically!
        val crossTenantWiped = TenantIsolationManager.ensureWorkspaceBoundToTenant(
            context = context,
            newUid = "UID_TENANT_B",
            db = db,
            networkRepository = netRepo,
            routerProfilesRepository = routerRepo,
            cardStudioRepository = studioRepo,
            notificationRepository = notifRepo
        )
        assertTrue("Different UID login must trigger atomic workspace wipe", crossTenantWiped)
        assertEquals("UID_TENANT_B", TenantIsolationManager.getActiveTenantUid(context))

        // Verify Tenant B sees ZERO records from Tenant A
        val orgAfterWipe = db.organizationDao().getOrganizationSync()
        assertNotNull(orgAfterWipe)
        assertEquals("", orgAfterWipe!!.name)
        assertFalse(orgAfterWipe.isInitialized)
        assertEquals(0, db.documentDao().getAllDocumentsSync().size)
        assertNull(db.partyDao().getPartyById("PARTY_TENANT_A"))
        assertNotNull("WALK_IN_CASH system party must be preserved", db.partyDao().getPartyById(AppDatabase.WALK_IN_CASH_PARTY_ID))
        assertTrue("IFRS Chart of Accounts must be intact after wipe", db.accountDao().getAllAccountsSync().size >= 20)

        assertEquals("", netRepo.config.value.networkName)
        assertTrue(netRepo.devices.value.isEmpty())
        assertTrue(netRepo.subnets.value.isEmpty())
        assertTrue(routerRepo.profiles.value.isEmpty())
        assertNull(routerRepo.activeProfile.value)
        assertNull(
            context.getSharedPreferences("sam_router_terminal_prefs", Context.MODE_PRIVATE)
                .getString("history", null)
        )
        assertFalse(File(context.filesDir, "network_devices.json").exists())
        assertFalse(File(context.filesDir, "router_connection_profiles.json").exists())
    }

    @Test
    fun authManagerSignOut_wipesTenantAccessCodesOrdersAndVerifications() = runBlocking {
        val auth = AuthManager(context)
        auth.completeOwnerOnboarding(
            email = "ownerA@example.com",
            displayName = "المالك أ",
            networkId = "UID_TENANT_A",
            networkName = "شبكة أ"
        )
        auth.createOrUpdateAgentInviteCode(
            agentName = "مندوب سري",
            permissions = AgentPermissions(canCreateSalesInvoices = true),
            networkId = "UID_TENANT_A"
        )
        assertEquals(1, auth.accessCodes.value.size)

        // Production sign-out (default flag = false) must wipe all tenant caches
        auth.signOut()

        assertTrue("Access codes must be wiped on sign-out", auth.accessCodes.value.isEmpty())
        assertTrue(auth.posRestockOrders.value.isEmpty())
        assertTrue(auth.posSupportTickets.value.isEmpty())
        assertTrue(auth.documentVerifications.value.isEmpty())
        assertTrue(auth.emailIdentityBindings.value.isEmpty())

        // Even after app restart (new AuthManager instance), zero codes leak to Tenant B
        val relaunched = AuthManager(context)
        assertTrue("Relaunched AuthManager must have zero leaked access codes", relaunched.accessCodes.value.isEmpty())
    }
}
