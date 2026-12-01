package com.example.domain.ai

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.CopilotExecutionReport
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterProfilesRepository
import com.example.ui.ai.AIAssistantViewModel
import com.example.ui.ai.CommandExecutionStatus
import com.example.ui.ai.MessageRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
class SamAiFastPathAndFallbackTest {

    private lateinit var app: Application
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        app = ApplicationProvider.getApplicationContext()
        val repo = RouterProfilesRepository.getInstance(app)
        runBlocking {
            repo.saveProfile(
                RouterConnectionProfile(
                    id = "test_active_router",
                    name = "Main RB1100",
                    host = "10.0.0.1",
                    apiPort = 8728,
                    username = "admin",
                    password = "secret",
                    isActive = true,
                    isDefault = true
                )
            )
            repo.setActiveProfile("test_active_router")
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun deterministicReadOnlyCommandBypassesCloudAndAutoExecutesImmediately() = runBlocking {
        var cloudCalls = 0
        val fakeAgent = FirebaseNetworkAgent(
            modelInvoker = { _, _, _, _ ->
                cloudCalls++
                error("Cloud MUST NOT be called for deterministic local RouterOS commands")
            }
        )
        val executedPlans = mutableListOf<CopilotCommandPlan>()
        val vm = AIAssistantViewModel(
            application = app,
            networkAgent = fakeAgent,
            commandExecutor = { _, plan ->
                executedPlans.add(plan)
                Result.success(
                    CopilotExecutionReport(
                        routerLabel = "Main RB1100 (10.0.0.1)",
                        summaryArabic = "حالة الراوتر ممتازة (CPU 16%)",
                        detailsMarkdown = "* **المعالج:** 16%"
                    )
                )
            }
        )

        vm.sendMessage("فحص حالة الراوتر")
        delay(50)

        assertEquals("Cloud must not be invoked on local fast-path", 0, cloudCalls)
        assertFalse(vm.isLoading.value)
        assertFalse(vm.usingOfflineFallback.value)
        assertEquals("Safe READ_ONLY command must auto-execute immediately", 1, executedPlans.size)
        assertEquals(CopilotActionType.SYSTEM_RESOURCE_HEALTH, executedPlans.first().actionType)

        val lastMsg = vm.messages.value.last()
        assertEquals(MessageRole.ASSISTANT, lastMsg.role)
        assertNotNull(lastMsg.commandCard)
        assertEquals(CommandExecutionStatus.SUCCESS, lastMsg.commandCard?.executionStatus)
        assertTrue(lastMsg.commandCard?.executionSummary?.contains("CPU 16%") == true)
    }

    @Test
    fun writeAndDestructiveCommandsBypassCloudButNeverAutoExecute() = runBlocking {
        var cloudCalls = 0
        val fakeAgent = FirebaseNetworkAgent(
            modelInvoker = { _, _, _, _ ->
                cloudCalls++
                error("Cloud must not be called")
            }
        )
        val executedPlans = mutableListOf<CopilotCommandPlan>()
        val vm = AIAssistantViewModel(
            application = app,
            networkAgent = fakeAgent,
            commandExecutor = { _, plan ->
                executedPlans.add(plan)
                Result.success(CopilotExecutionReport("Main", "ok", ""))
            }
        )

        vm.sendMessage("أوقف الإنترنت عن الكرت 123456")
        vm.sendMessage("أعد تشغيل الراوتر")
        delay(50)

        assertEquals(0, cloudCalls)
        assertTrue("STANDARD_WRITE and SENSITIVE_DESTRUCTIVE MUST NEVER auto-execute", executedPlans.isEmpty())

        val cards = vm.messages.value.mapNotNull { it.commandCard }
        assertEquals(2, cards.size)
        assertEquals(CopilotActionType.DISABLE_HOTSPOT_USER, cards[0].plan.actionType)
        assertEquals(CommandExecutionStatus.IDLE, cards[0].executionStatus)
        assertEquals(CopilotActionType.REBOOT_ROUTER, cards[1].plan.actionType)
        assertEquals(CommandExecutionStatus.IDLE, cards[1].executionStatus)
    }

    @Test
    fun stagedTimeoutSwitchesPrimaryToFlashLiteAndReportsStatus() = runBlocking {
        val triedModels = mutableListOf<String>()
        val statusUpdates = mutableListOf<String>()
        val agent = FirebaseNetworkAgent(
            primaryTimeoutMs = 120L,
            liteFallbackTimeoutMs = 1_500L,
            modelInvoker = { modelName, _, _, _ ->
                triedModels.add(modelName)
                if (modelName == FirebaseNetworkAgent.DEFAULT_MODEL_NAME) {
                    delay(500L) // Exceeds primaryTimeoutMs -> triggers fast Lite fallback
                }
                """{"replyArabic":"نصيحة هندسية سريعة من نموذج Lite لتحسين استقرار ستارلينك.","actionType":"NONE","suggestedPrompts":["فحص حالة الراوتر"]}"""
            }
        )

        val result = agent.resolveQueryWithStatus(
            userPrompt = "لماذا يرتفع البنق في وقت الذروة على خط ستارلينك؟",
            history = emptyList(),
            routerContext = null,
            curatedKnowledge = emptyList(),
            onStatusUpdate = { statusUpdates.add(it) }
        )

        assertTrue("Expected Lite fallback recovery", result.isSuccess)
        assertEquals(
            listOf(FirebaseNetworkAgent.DEFAULT_MODEL_NAME, FirebaseNetworkAgent.FALLBACK_MODEL_NAME),
            triedModels
        )
        assertTrue(statusUpdates.any { it.contains("Lite") })
        val outcome = result.getOrThrow() as CopilotParseOutcome.ClarificationOrHelp
        assertTrue(outcome.messageArabic.contains("Lite"))
    }

    @Test
    fun appCheck403AndGeoBlockStillFailFastWithoutRetryingLite() = runBlocking {
        val triedModels = mutableListOf<String>()
        val agent = FirebaseNetworkAgent(
            primaryTimeoutMs = 1_000L,
            liteFallbackTimeoutMs = 1_000L,
            modelInvoker = { modelName, _, _, _ ->
                triedModels.add(modelName)
                throw IllegalStateException("HTTP 403 AppCheck token rejected")
            }
        )

        val result = agent.resolveQuery(
            userPrompt = "كيف أضبط توزيع الأحمال بين خطين؟",
            history = emptyList(),
            routerContext = null,
            curatedKnowledge = emptyList()
        )

        assertTrue(result.isFailure)
        assertEquals(listOf(FirebaseNetworkAgent.DEFAULT_MODEL_NAME), triedModels)
        assertTrue(result.exceptionOrNull()?.message?.contains("403") == true)
    }

    @Test
    fun localOnlyModeAndCancelCloudDeliverImmediateLocalResponseWithoutCloudWait() = runBlocking {
        var cloudCalls = 0
        val slowAgent = FirebaseNetworkAgent(
            primaryTimeoutMs = 5_000L,
            liteFallbackTimeoutMs = 5_000L,
            modelInvoker = { _, _, _, _ ->
                cloudCalls++
                delay(4_000L)
                """{"replyArabic":"متأخر","actionType":"NONE"}"""
            }
        )

        val vm = AIAssistantViewModel(application = app, networkAgent = slowAgent)

        // 1. Toggle Local-Only mode -> zero cloud calls for open-ended question
        vm.setLocalOnlyMode(true)
        vm.sendMessage("ما أفضل طريقة لتوزيع الأحمال على الأبراج؟")
        assertEquals(0, cloudCalls)
        assertFalse(vm.isLoading.value)
        assertTrue(vm.messages.value.last().content.contains("الوضع المحلي الفوري"))

        // 2. Back to Auto mode -> start slow cloud query, then cancel immediately to local
        vm.setLocalOnlyMode(false)
        vm.sendMessage("كيف أحسن البنق في الشبكة؟")
        assertTrue(vm.isLoading.value)
        vm.cancelCloudAndAnswerLocally()

        assertFalse(vm.isLoading.value)
        assertTrue(vm.messages.value.last().content.contains("التحويل للرد المحلي الفوري"))
    }
}
