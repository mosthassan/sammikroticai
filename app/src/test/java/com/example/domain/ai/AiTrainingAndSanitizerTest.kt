package com.example.domain.ai

import android.app.Application
import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.AiKnowledgeRule
import com.example.data.local.AppDatabase
import com.example.data.local.entity.AiTrainingExampleEntity
import com.example.ui.ai.AIAssistantViewModel
import com.example.ui.ai.AssistantMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiTrainingAndSanitizerTest {

    private lateinit var context: Context
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun sanitizerMasksNetworkSecretsIpsMacsPhonesAndVouchers() {
        val dirtyPrompt = """
            فصل الكرت: 987654 على الراوتر 192.168.88.1/24
            وماك AA:BB:CC:DD:EE:FF أو 00-11-22-33-44-55 و 1122.3344.5566
            مع IPv6 2001:db8:85a3:0:0:8a2e:370:7334
            كلمة السر: Pass@1234 password=RouterSecret99
            Authorization: Bearer sk-1234567890abcdef123456
            AIzaSyFakeKeyValue1234567890123456789012
            رقم العميل 771234567
        """.trimIndent()

        val clean = AiPiiSanitizer.sanitize(dirtyPrompt)

        assertFalse(clean.contains("987654"))
        assertFalse(clean.contains("192.168.88.1"))
        assertFalse(clean.contains("AA:BB:CC:DD:EE:FF"))
        assertFalse(clean.contains("00-11-22-33-44-55"))
        assertFalse(clean.contains("1122.3344.5566"))
        assertFalse(clean.contains("2001:db8:85a3"))
        assertFalse(clean.contains("Pass@1234"))
        assertFalse(clean.contains("RouterSecret99"))
        assertFalse(clean.contains("sk-1234567890abcdef"))
        assertFalse(clean.contains("AIzaSyFakeKey"))
        assertFalse(clean.contains("771234567"))

        assertTrue(clean.contains("<CARD_CODE>"))
        assertTrue(clean.contains("<IP>"))
        assertTrue(clean.contains("<MAC>"))
        assertTrue(clean.contains("<IPv6>"))
        assertTrue(clean.contains("<SECRET>"))
        assertTrue(clean.contains("<ID_OR_PHONE>"))
    }

    @Test
    fun routerFullAuditIntentAndTypedToolBuilderProduceSafePlans() {
        val auditOutcome = RouterOSCopilotEngine.parse("اعمل فحص شامل لأعطال الراوتر")
        assertTrue(auditOutcome is CopilotParseOutcome.CommandReady)
        val auditPlan = (auditOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.ROUTER_FULL_AUDIT, auditPlan.actionType)
        assertEquals(CopilotCommandSeverity.READ_ONLY, auditPlan.severity)

        val typedDisable = RouterOSCopilotEngine.buildPlanForTypedTool(
            actionType = CopilotActionType.DISABLE_HOTSPOT_USER,
            voucherCode = "554433"
        )
        assertNotNull(typedDisable)
        assertEquals(CopilotCommandSeverity.STANDARD_WRITE, typedDisable?.severity)
        assertEquals("554433", typedDisable?.voucherCode)

        val typedBlockMac = RouterOSCopilotEngine.buildPlanForTypedTool(
            actionType = CopilotActionType.BLOCK_MAC_ADDRESS,
            macAddress = "aa-bb-cc-dd-ee-ff"
        )
        assertNotNull(typedBlockMac)
        assertEquals(CopilotCommandSeverity.SENSITIVE_DESTRUCTIVE, typedBlockMac?.severity)
        assertEquals("AA:BB:CC:DD:EE:FF", typedBlockMac?.macAddress)
    }

    @Test
    fun roomMigration5To6CreatesAiTrainingTableIdempotentlyAndDaoWorks() = runBlocking {
        // 1. Verify raw MIGRATION_5_6 SQLite execution & idempotency
        val dbName = "test_mig_5_6_${System.nanoTime()}.db"
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                override fun onCreate(db: SupportSQLiteDatabase) {}
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val rawDb = helper.writableDatabase
        try {
            AppDatabase.MIGRATION_5_6.migrate(rawDb)
            AppDatabase.MIGRATION_5_6.migrate(rawDb)
        } finally {
            rawDb.close()
            helper.close()
            context.deleteDatabase(dbName)
        }

        // 2. Verify AiTrainingDao operations on in-memory Room v6 DB
        val db = AppDatabase.createInMemory(context)
        try {
            val dao = db.aiTrainingDao()
            val row = AiTrainingExampleEntity(
                id = "ait_test_1",
                mode = "NETWORK",
                userQuerySanitized = "أوقف الكرت <CARD_CODE>",
                assistantResponseSanitized = "تم تجهيز أمر إيقاف الكرت",
                plannedActionType = CopilotActionType.DISABLE_HOTSPOT_USER.name,
                rating = 1,
                category = "HOTSPOT",
                approvalStatus = AiTrainingExampleEntity.STATUS_LOCAL_DRAFT,
                syncStatus = AiTrainingExampleEntity.SYNC_PENDING,
                createdAtEpochMs = 1000L,
                updatedAtEpochMs = 1000L
            )
            dao.insert(row)

            val pending = dao.getPendingSyncBatch()
            assertEquals(1, pending.size)
            assertEquals("ait_test_1", pending.first().id)

            dao.updateSyncState(
                ids = listOf("ait_test_1"),
                syncStatus = AiTrainingExampleEntity.SYNC_SYNCED,
                approvalStatus = AiTrainingExampleEntity.STATUS_SYNCED_PENDING_REVIEW,
                updatedAt = 2000L
            )
            assertEquals(0, dao.getPendingSyncBatch().size)

            dao.updateApproval(
                id = "ait_test_1",
                approvalStatus = AiTrainingExampleEntity.STATUS_APPROVED_GOLDEN,
                correctionText = "الإجابة الذهبية",
                expectedActionType = CopilotActionType.DISABLE_HOTSPOT_USER.name,
                updatedAt = 3000L
            )
            val all = dao.getAllSnapshot()
            assertEquals(AiTrainingExampleEntity.STATUS_APPROVED_GOLDEN, all.first().approvalStatus)
            assertEquals("الإجابة الذهبية", all.first().adminCorrectionText)
        } finally {
            db.close()
        }
    }

    @Test
    fun viewModelDualModeSeparatesConversationsAndSubmitsSanitizedFeedback() = runBlocking {
        val app = context as Application
        val vm = AIAssistantViewModel(app)

        assertEquals(AssistantMode.NETWORK_COPILOT, vm.activeMode.value)
        val initialNetworkCount = vm.messages.value.size
        vm.sendMessage("فحص حالة الراوتر")
        val sendDeadline = System.currentTimeMillis() + 8_000L
        while (vm.isLoading.value && System.currentTimeMillis() < sendDeadline) {
            kotlinx.coroutines.delay(25)
        }
        assertTrue(vm.messages.value.size > initialNetworkCount)

        // Switch to ERP Read-Only mode -> separate conversation stream
        vm.switchMode(AssistantMode.ERP_ACCOUNTING)
        assertEquals(AssistantMode.ERP_ACCOUNTING, vm.activeMode.value)
        assertEquals(1, vm.messages.value.size)
        assertTrue(vm.messages.value.first().content.contains("قراءة فقط"))

        // Switch back to Network Copilot and record thumbs-up feedback
        vm.switchMode(AssistantMode.NETWORK_COPILOT)
        val lastNetMsg = vm.messages.value.last()
        vm.submitMessageFeedback(lastNetMsg, isPositive = true)

        val deadline = System.currentTimeMillis() + 3_000L
        while (vm.messages.value.last().feedbackRating == null && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(25)
        }
        val updatedNetMsg = vm.messages.value.last()
        assertEquals(1, updatedNetMsg.feedbackRating)
    }

    @Test
    fun firebaseNetworkAgentInjectsRulesIntoSystemInstructionAndFormatsAdminErrors() {
        assertEquals("gemini-3.8-flash", FirebaseNetworkAgent.DEFAULT_MODEL_NAME)
        assertEquals("gemini-3.5-flash-lite", FirebaseNetworkAgent.FALLBACK_MODEL_NAME)

        val agent = FirebaseNetworkAgent()
        val rules = listOf(
            AiKnowledgeRule(
                id = "r1",
                ruleType = AiKnowledgeRule.TYPE_RULE,
                title = "تشخيص تذبذب ستارلينك",
                answerOrRuleSanitized = "افحص مخرج الإيثرنت من التلف وفعّل Failover مع خط بديل أو مضبط Ping Watchdog.",
                isActive = true
            ),
            AiKnowledgeRule(
                id = "ex1",
                ruleType = AiKnowledgeRule.TYPE_EXAMPLE,
                title = "مثال فيلانات",
                questionSanitized = "كم متصل في فيلان 20؟",
                answerOrRuleSanitized = "اعرض إحصائية فيلان 20 من الكاش",
                actionType = CopilotActionType.VLAN_STATUS_OVERVIEW.name,
                isActive = true
            ),
            AiKnowledgeRule(
                id = "inactive_1",
                ruleType = AiKnowledgeRule.TYPE_RULE,
                title = "قاعدة معطلة",
                answerOrRuleSanitized = "يجب عدم حقن هذه القاعدة",
                isActive = false
            )
        )
        val routerSnapshot = LiveRouterContextSnapshot(
            profileId = "r_main",
            routerLabel = "Main CCR",
            boardName = "RB1100AHx4",
            routerOsVersion = "7.24.5",
            cpuLoadPercent = 14,
            ramUsedPercent = 50,
            uptime = "5d",
            activeHotspotUsers = 78,
            totalHotspotUsers = 120,
            blockedMacCount = 3,
            walledGardenCount = 4,
            capturedAtEpochMs = System.currentTimeMillis()
        )

        val sysPrompt = agent.buildSystemPrompt(routerSnapshot, rules)
        assertTrue(sysPrompt.contains("تشخيص تذبذب ستارلينك"))
        assertTrue(sysPrompt.contains("Failover"))
        assertTrue(sysPrompt.contains("كم متصل في فيلان 20؟"))
        assertTrue(sysPrompt.contains("VLAN_STATUS_OVERVIEW"))
        assertTrue(sysPrompt.contains("RB1100AHx4"))
        assertFalse(sysPrompt.contains("يجب عدم حقن هذه القاعدة"))

        val vm = AIAssistantViewModel(context as Application)
        val appCheckErr = vm.formatTechnicalCloudError(IllegalStateException("HTTP 403 AppCheck token rejected"))
        assertTrue(appCheckErr.startsWith("[AppCheck/403]"))
        assertTrue(appCheckErr.contains("App Check") || appCheckErr.contains("Debug Token"))

        val geoErr = vm.formatTechnicalCloudError(IllegalStateException("User location is not supported for the API use."))
        assertTrue(geoErr.startsWith("[Geo-blocked]"))

        val modelErr = vm.formatTechnicalCloudError(IllegalStateException("404 models/gemini-x is not found"))
        assertTrue(modelErr.startsWith("[Model error]"))
    }
}
