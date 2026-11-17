package com.example.domain.ai

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterProfilesRepository
import com.example.ui.ai.AIAssistantViewModel
import com.example.ui.ai.CommandExecutionStatus
import com.example.ui.ai.MessageRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RouterOSCopilotEngineTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun parseVoucherDisableEnableAndBalanceWithArabicAndAsciiDigits() {
        val disableOutcome = RouterOSCopilotEngine.parse("أوقف الإنترنت عن الكرت ١٢٣٤٥٦")
        assertTrue(disableOutcome is CopilotParseOutcome.CommandReady)
        val disablePlan = (disableOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.DISABLE_HOTSPOT_USER, disablePlan.actionType)
        assertEquals("123456", disablePlan.voucherCode)
        assertTrue(disablePlan.previewCommand.contains("/ip hotspot user disable"))
        assertTrue(disablePlan.previewCommand.contains("/ip hotspot active remove"))
        assertEquals(CopilotCommandSeverity.STANDARD_WRITE, disablePlan.severity)

        val kickOutcome = RouterOSCopilotEngine.parse("افصل الكرت 5544")
        assertTrue(kickOutcome is CopilotParseOutcome.CommandReady)
        assertEquals(
            CopilotActionType.DISABLE_HOTSPOT_USER,
            (kickOutcome as CopilotParseOutcome.CommandReady).plan.actionType
        )
        assertEquals("5544", kickOutcome.plan.voucherCode)

        val enableOutcome = RouterOSCopilotEngine.parse("فعّل الكرت 123456")
        assertTrue(enableOutcome is CopilotParseOutcome.CommandReady)
        val enablePlan = (enableOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.ENABLE_HOTSPOT_USER, enablePlan.actionType)
        assertEquals("123456", enablePlan.voucherCode)
        assertTrue(enablePlan.previewCommand.contains("/ip hotspot user enable"))

        val balanceOutcome = RouterOSCopilotEngine.parse("كم باقي رصيد في الكرت 8899؟")
        assertTrue(balanceOutcome is CopilotParseOutcome.CommandReady)
        val balancePlan = (balanceOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.CHECK_HOTSPOT_USER_BALANCE, balancePlan.actionType)
        assertEquals("8899", balancePlan.voucherCode)
        assertEquals(CopilotCommandSeverity.READ_ONLY, balancePlan.severity)
    }

    @Test
    fun parseWalledGardenAddAliasAndRemove() {
        val addDomainOutcome = RouterOSCopilotEngine.parse("افتح موقع su.edu.ye مجاناً")
        assertTrue(addDomainOutcome is CopilotParseOutcome.CommandReady)
        val addPlan = (addDomainOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.ADD_WALLED_GARDEN, addPlan.actionType)
        assertEquals("*su.edu.ye*", addPlan.dstHostPattern)
        assertTrue(addPlan.previewCommand.contains("/ip hotspot walled-garden add"))
        assertTrue(addPlan.previewCommand.contains("comment=\"SamCopilot\""))

        val addAliasOutcome = RouterOSCopilotEngine.parse("خلي موقع بنك الكريمي يفتح بدون كرت")
        assertTrue(addAliasOutcome is CopilotParseOutcome.CommandReady)
        val aliasPlan = (addAliasOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.ADD_WALLED_GARDEN, aliasPlan.actionType)
        assertEquals("*kuraimi*", aliasPlan.dstHostPattern)

        val removeOutcome = RouterOSCopilotEngine.parse("احذف موقع su.edu.ye من المجاني")
        assertTrue(removeOutcome is CopilotParseOutcome.CommandReady)
        val removePlan = (removeOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.REMOVE_WALLED_GARDEN, removePlan.actionType)
        assertEquals("*su.edu.ye*", removePlan.dstHostPattern)
        assertTrue(removePlan.previewCommand.contains("/ip hotspot walled-garden remove"))
    }

    @Test
    fun parseTopConsumersAndRouterHealth() {
        val top5Outcome = RouterOSCopilotEngine.parse("أكثر 5 سحباً للسرعة")
        assertTrue(top5Outcome is CopilotParseOutcome.CommandReady)
        val top5Plan = (top5Outcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.TOP_BANDWIDTH_CONSUMERS, top5Plan.actionType)
        assertEquals(5, top5Plan.topCount)
        assertEquals(CopilotCommandSeverity.READ_ONLY, top5Plan.severity)

        val top10Colloquial = RouterOSCopilotEngine.parse("مين يسحب سرعة أكثر ١٠ متصلين")
        assertTrue(top10Colloquial is CopilotParseOutcome.CommandReady)
        val top10Plan = (top10Colloquial as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.TOP_BANDWIDTH_CONSUMERS, top10Plan.actionType)
        assertEquals(10, top10Plan.topCount)

        val healthOutcome = RouterOSCopilotEngine.parse("فحص حالة الراوتر وحمل المعالج والرام")
        assertTrue(healthOutcome is CopilotParseOutcome.CommandReady)
        val healthPlan = (healthOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.SYSTEM_RESOURCE_HEALTH, healthPlan.actionType)
        assertEquals("/system resource print", healthPlan.previewCommand)
    }

    @Test
    fun parseMacLookupBlockUnblockAndSensitiveReboot() {
        val lookupOutcome = RouterOSCopilotEngine.parse("مين متصل على الماك aa-bb-cc-dd-ee-ff")
        assertTrue(lookupOutcome is CopilotParseOutcome.CommandReady)
        val lookupPlan = (lookupOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.LOOKUP_MAC_OWNER, lookupPlan.actionType)
        assertEquals("AA:BB:CC:DD:EE:FF", lookupPlan.macAddress)
        assertEquals(CopilotCommandSeverity.READ_ONLY, lookupPlan.severity)

        val blockOutcome = RouterOSCopilotEngine.parse("احظر الماك 00:11:22:33:44:55")
        assertTrue(blockOutcome is CopilotParseOutcome.CommandReady)
        val blockPlan = (blockOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.BLOCK_MAC_ADDRESS, blockPlan.actionType)
        assertEquals("00:11:22:33:44:55", blockPlan.macAddress)
        assertEquals(CopilotCommandSeverity.SENSITIVE_DESTRUCTIVE, blockPlan.severity)
        assertNotNull(blockPlan.warningMessageArabic)

        val unblockOutcome = RouterOSCopilotEngine.parse("فك الحظر عن الماك 00:11:22:33:44:55")
        assertTrue(unblockOutcome is CopilotParseOutcome.CommandReady)
        val unblockPlan = (unblockOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.UNBLOCK_MAC_ADDRESS, unblockPlan.actionType)
        assertEquals("00:11:22:33:44:55", unblockPlan.macAddress)

        val rebootOutcome = RouterOSCopilotEngine.parse("أعد تشغيل الراوتر")
        assertTrue(rebootOutcome is CopilotParseOutcome.CommandReady)
        val rebootPlan = (rebootOutcome as CopilotParseOutcome.CommandReady).plan
        assertEquals(CopilotActionType.REBOOT_ROUTER, rebootPlan.actionType)
        assertEquals("/system reboot", rebootPlan.previewCommand)
        assertEquals(CopilotCommandSeverity.SENSITIVE_DESTRUCTIVE, rebootPlan.severity)
        assertTrue(rebootPlan.warningMessageArabic?.contains("تحذير") == true)
    }

    @Test
    fun parseMissingParameterReturnsClarificationWithoutCommandPlan() {
        val missingVoucher = RouterOSCopilotEngine.parse("أوقف الكرت")
        assertTrue(missingVoucher is CopilotParseOutcome.ClarificationOrHelp)
        val help = missingVoucher as CopilotParseOutcome.ClarificationOrHelp
        assertTrue(help.suggestedPrompts.isNotEmpty())

        val unknown = RouterOSCopilotEngine.parse("مرحبا كيف الحال")
        assertTrue(unknown is CopilotParseOutcome.ClarificationOrHelp)
    }

    @Test
    fun viewModelPreviewsCommandWithoutSilentExecutionAndHandlesMissingRouterHost() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = RouterProfilesRepository(app)
        repo.saveProfile(
            RouterConnectionProfile(
                id = "test-empty-host",
                name = "راوتر اختبار فارغ",
                host = "",
                isActive = true
            )
        )
        repo.setActiveProfile("test-empty-host")

        val viewModel = AIAssistantViewModel(app)
        viewModel.sendMessage("أوقف الكرت 123456")

        val assistantMsg = viewModel.messages.value.last()
        assertEquals(MessageRole.ASSISTANT, assistantMsg.role)
        val card = assistantMsg.commandCard
        assertNotNull(card)
        assertEquals(CommandExecutionStatus.IDLE, card?.executionStatus)
        assertNull(card?.executionSummary)

        // Attempt execution with blank host -> reports clear Arabic error without crashing
        viewModel.executeCommand(assistantMsg.id)
        val updatedCard = viewModel.messages.value.last().commandCard
        assertEquals(CommandExecutionStatus.ERROR, updatedCard?.executionStatus)
        assertTrue(updatedCard?.executionError?.contains("ملف راوتر") == true)
    }
}
