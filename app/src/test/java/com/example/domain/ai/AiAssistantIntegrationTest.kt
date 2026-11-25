package com.example.domain.ai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ledger.AccountConstants
import com.example.core.model.CurrencyCode
import com.example.data.local.AppDatabase
import com.example.data.local.entity.AssetEntity
import com.example.data.local.entity.PartyEntity
import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.domain.usecase.StatementOfAccountUseCase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiAssistantIntegrationTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var networkRepository: NetworkRepository
    private lateinit var statementOfAccountUseCase: StatementOfAccountUseCase
    private lateinit var toolExecutor: AiToolExecutor

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.createInMemory(context)
        AppDatabase.installTriggers(db.openHelper.writableDatabase)
        AppDatabase.seedDefaultData(db.openHelper.writableDatabase)

        networkRepository = NetworkRepository(context)
        statementOfAccountUseCase = StatementOfAccountUseCase(db)
        toolExecutor = AiToolExecutor(
            db = db,
            networkRepository = networkRepository,
            statementOfAccountUseCase = statementOfAccountUseCase
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun testToolDefinitionsContainsAllFiveTools() {
        val toolsArray = AiToolDefinitions.getToolsJsonArray()
        assertEquals(1, toolsArray.length())

        val toolObj = toolsArray.getJSONObject(0)
        val declarations = toolObj.getJSONArray("functionDeclarations")
        assertEquals(5, declarations.length())

        val names = (0 until declarations.length()).map { index: Int ->
            declarations.getJSONObject(index).getString("name")
        }.toSet()

        assertTrue(names.contains("get_monthly_profit_report"))
        assertTrue(names.contains("get_cash_flow_statement"))
        assertTrue(names.contains("get_party_ledger"))
        assertTrue(names.contains("get_assets_summary"))
        assertTrue(names.contains("get_network_devices_status"))

        // Verify system instruction mentions Read-Only and clean Arabic
        assertTrue(AiToolDefinitions.SYSTEM_INSTRUCTION.contains("Read-Only"))
        assertTrue(AiToolDefinitions.SYSTEM_INSTRUCTION.contains("Sammi ERP Assistant"))
    }

    @Test
    fun testGetMonthlyProfitReportDefaultsToCurrentMonthWhenOmitted(): Unit = runBlocking {
        val initialDocsCount = db.documentDao().getAllDocumentsSync().size
        val initialEntriesCount = db.journalDao().getAllEntriesSync().size

        // Call tool with empty args
        val result = toolExecutor.execute("get_monthly_profit_report", JSONObject())

        assertNotNull(result)
        val today = LocalDate.now()
        assertEquals(today.year, result.getInt("fiscalYear"))
        assertEquals(today.monthValue, result.getInt("monthIndex"))
        assertTrue(result.has("netRevenue"))
        assertTrue(result.has("grossProfit"))
        assertTrue(result.has("netProfit"))
        assertTrue(result.has("reconciliation"))

        // Verify strictly read-only: no changes to documents or journal entries
        assertEquals(initialDocsCount, db.documentDao().getAllDocumentsSync().size)
        assertEquals(initialEntriesCount, db.journalDao().getAllEntriesSync().size)
    }

    @Test
    fun testGetCashFlowStatementDefaultsToCurrentMonthWhenOmitted(): Unit = runBlocking {
        val result = toolExecutor.execute("get_cash_flow_statement", JSONObject())

        assertNotNull(result)
        assertTrue(result.has("period"))
        assertTrue(result.has("openingCash"))
        assertTrue(result.has("cashReceiptsOperating"))
        assertTrue(result.has("cashDisbursementsOperating"))
        assertTrue(result.has("netOperatingCashFlow"))
        assertTrue(result.has("closingCashBalance"))
        assertTrue(result.has("reconciliation"))
    }

    @Test
    fun testGetPartyLedgerSummaryAndSingleParty(): Unit = runBlocking {
        // Insert sample party
        val testParty = PartyEntity(
            id = "party_ai_test_1",
            name = "وكيل المحطة الشمالية",
            phone = "771122334",
            isCustomer = true
        )
        db.partyDao().insertParty(testParty)

        // 1. General ledger summary
        val generalResult = toolExecutor.execute("get_party_ledger", JSONObject())
        assertTrue(generalResult.has("totalReceivables"))
        assertTrue(generalResult.has("totalPayables"))
        assertTrue(generalResult.has("balancesList"))

        // 2. Specific party inquiry
        val singlePartyArgs = JSONObject().apply {
            put("party_id", "party_ai_test_1")
        }
        val partyResult = toolExecutor.execute("get_party_ledger", singlePartyArgs)
        assertEquals("party_ai_test_1", partyResult.getString("partyId"))
        assertEquals("وكيل المحطة الشمالية", partyResult.getString("partyName"))
        assertTrue(partyResult.has("closingBalance"))

        // 3. Specific party inquiry by party_name (as emitted by Sammi ERP planner)
        val partyByNameResult = toolExecutor.execute(
            "get_party_ledger",
            JSONObject().apply { put("party_name", "المحطة الشمالية") }
        )
        assertEquals("party_ai_test_1", partyByNameResult.getString("partyId"))
        assertEquals("وكيل المحطة الشمالية", partyByNameResult.getString("partyName"))
        assertTrue(partyByNameResult.has("closingBalance"))
    }

    @Test
    fun testGetAssetsSummaryReturnsAccurateValuations(): Unit = runBlocking {
        // Insert sample asset
        val asset = AssetEntity(
            id = "asset_router_1",
            docId = "doc_init_1",
            name = "راوتر مايكروتك CCR2004",
            purchaseDateEpochDay = LocalDate.now().toEpochDay(),
            purchaseCostMinor = 350_000_00L, // 350,000 YER
            salvageValueMinor = 0L,
            usefulLifeMonths = 36,
            accumulatedDepreciationMinor = 50_000_00L, // 50,000 YER
            isDisposed = false
        )
        db.assetDao().insertAsset(asset)

        val result = toolExecutor.execute("get_assets_summary", JSONObject())

        assertTrue(result.getInt("totalAssetsCount") >= 1)
        assertTrue(result.getInt("activeAssetsCount") >= 1)
        assertTrue(result.has("totalPurchaseCost"))
        assertTrue(result.has("totalAccumulatedDepreciation"))
        assertTrue(result.has("totalNetBookValue"))

        val activeAssets = result.getJSONArray("activeAssets")
        assertTrue(activeAssets.length() >= 1)
        val firstAsset = activeAssets.getJSONObject(0)
        assertEquals("راوتر مايكروتك CCR2004", firstAsset.getString("name"))
    }

    @Test
    fun testGetNetworkDevicesStatus(): Unit = runBlocking {
        // Add sample network devices
        networkRepository.insertDevice(
            NetworkDevice(
                id = "dev_1",
                name = "Sector North AP",
                ipAddress = "10.10.1.10",
                deviceType = DeviceType.ACCESS_POINT,
                status = DeviceStatus.ONLINE,
                towerLocation = "برج الشمال"
            )
        )
        networkRepository.insertDevice(
            NetworkDevice(
                id = "dev_2",
                name = "Station South Client",
                ipAddress = "10.10.1.20",
                deviceType = DeviceType.STATION,
                status = DeviceStatus.OFFLINE,
                towerLocation = "برج الجنوب"
            )
        )

        val result = toolExecutor.execute("get_network_devices_status", JSONObject())

        assertTrue(result.getInt("totalDevicesCount") >= 2)
        assertTrue(result.getInt("offlineCount") >= 1)
        assertTrue(result.has("devicesList"))
        assertTrue(result.has("offlineOrWarningAlerts"))

        val alerts = result.getJSONArray("offlineOrWarningAlerts")
        assertTrue(alerts.length() >= 1)
    }

    @Test
    fun testOpenAiToolsFormatMatchesSpecification() {
        val openAiTools = AiToolDefinitions.getOpenAiToolsJsonArray()
        assertEquals(5, openAiTools.length())

        for (i in 0 until openAiTools.length()) {
            val tool = openAiTools.getJSONObject(i)
            assertEquals("function", tool.getString("type"))
            val fn = tool.getJSONObject("function")
            assertTrue(fn.has("name"))
            assertTrue(fn.has("description"))
            assertTrue(fn.has("parameters"))
            assertEquals("object", fn.getJSONObject("parameters").getString("type"))
        }
    }

    @Test
    fun testAiSettingsDefaultsAndCustomResolution() {
        // 1. Default Gemini settings
        val geminiSettings = AiSettings(provider = AiProvider.GEMINI)
        assertEquals("gemini-3.8-flash", geminiSettings.model)
        assertEquals("gemini-3.5-flash-lite", geminiSettings.fallbackModel)
        assertEquals(AiProvider.GEMINI.defaultBaseUrl, geminiSettings.effectiveBaseUrl)

        // 2. Custom OpenAI settings with custom URL
        val openAiSettings = AiSettings(
            provider = AiProvider.OPENAI_COMPATIBLE,
            model = "gpt-4o-mini",
            fallbackModel = "gpt-3.5-turbo",
            customBaseUrl = "https://api.groq.com/openai/v1/"
        )
        assertEquals("https://api.groq.com/openai/v1", openAiSettings.effectiveBaseUrl)
        assertEquals("gpt-4o-mini", openAiSettings.model)
        assertEquals("gpt-3.5-turbo", openAiSettings.fallbackModel)
    }

    @Test
    fun testModelSanitizationStripsQuotesAndPrefixes() {
        assertEquals("gemini-3.5-flash-lite", AiSettings.sanitizeModel("\"gemini-3.5-flash-lite\""))
        assertEquals("gemini-3.8-flash", AiSettings.sanitizeModel("'models/gemini-3.8-flash'"))
        assertEquals("gemini-3.8-flash", AiSettings.sanitizeModel("  models/gemini-3.8-flash  "))
        assertEquals("gpt-4o-mini", AiSettings.sanitizeModel(" `gpt-4o-mini` "))

        val settingsWithMessyInputs = AiSettings(
            apiKey = "  AIzaSyTestKey  ",
            model = " \"models/gemini-3.8-flash\" ",
            fallbackModel = " 'gemini-3.5-flash-lite' "
        )
        assertEquals("gemini-3.8-flash", settingsWithMessyInputs.cleanModel)
        assertEquals("gemini-3.5-flash-lite", settingsWithMessyInputs.cleanFallbackModel)
        assertEquals("AIzaSyTestKey", settingsWithMessyInputs.cleanApiKey)
    }

    @Test
    fun testNativeGeminiGenerateContentUrlFormatting() {
        val settings = AiSettings(
            provider = AiProvider.GEMINI,
            apiKey = "AIzaSySecret",
            model = "gemini-3.8-flash"
        )
        val expectedUrl = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent"
        val actualUrl = settings.getGeminiGenerateContentUrl()
        assertEquals(expectedUrl, actualUrl)
        assertFalse("Gemini URL must not leak apiKey query parameter", actualUrl.contains("key="))
        assertFalse("Gemini URL must not contain the raw secret key", actualUrl.contains("AIzaSySecret"))
    }

    @Test
    fun testRedactRemovesSensitiveTokensAndKeys() {
        val sample1 = "Request to https://example.com/api?key=AIzaSyTest123456789012345678901234567890 failed"
        val redacted1 = GeminiApiClient.redact(sample1)
        assertFalse(redacted1.contains("AIzaSyTest123456789012345678901234567890"))
        assertTrue(redacted1.contains("key=[REDACTED]"))

        val sample2 = "Authorization: Bearer sk-test1234567890abcdef1234567890"
        val redacted2 = GeminiApiClient.redact(sample2)
        assertFalse(redacted2.contains("sk-test1234567890abcdef1234567890"))
        assertTrue(redacted2.contains("Bearer [REDACTED]"))

        val sample3 = "Header x-goog-api-key: AIzaSyTestKey12345678901234567890123456"
        val redacted3 = GeminiApiClient.redact(sample3)
        assertFalse(redacted3.contains("AIzaSyTestKey12345678901234567890123456"))
        assertTrue(redacted3.contains("x-goog-api-key: [REDACTED]"))

        val sample4 = "Raw key is AIzaSyDirectValue123456789012345678901 and OpenAI is sk-99887766554433221100"
        val redacted4 = GeminiApiClient.redact(sample4)
        assertFalse(redacted4.contains("AIzaSyDirectValue123456789012345678901"))
        assertFalse(redacted4.contains("sk-99887766554433221100"))
        assertTrue(redacted4.contains("AIza...[REDACTED]"))
        assertTrue(redacted4.contains("sk-...[REDACTED]"))
    }

    @Test
    fun testOpenAiChatCompletionsUrlDynamicAppend() {
        // Standard OpenRouter base URL without trailing slash
        val openRouterSettings = AiSettings(
            provider = AiProvider.OPENAI_COMPATIBLE,
            customBaseUrl = "https://openrouter.ai/api/v1"
        )
        assertEquals(
            "https://openrouter.ai/api/v1/chat/completions",
            openRouterSettings.getOpenAiChatCompletionsUrl()
        )

        // Base URL with trailing slash
        val withTrailingSlash = AiSettings(
            provider = AiProvider.OPENAI_COMPATIBLE,
            customBaseUrl = "https://openrouter.ai/api/v1/"
        )
        assertEquals(
            "https://openrouter.ai/api/v1/chat/completions",
            withTrailingSlash.getOpenAiChatCompletionsUrl()
        )

        // Base URL that already specifies /chat/completions (avoid duplicate)
        val alreadyHasEndpoint = AiSettings(
            provider = AiProvider.OPENAI_COMPATIBLE,
            customBaseUrl = "https://openrouter.ai/api/v1/chat/completions"
        )
        assertEquals(
            "https://openrouter.ai/api/v1/chat/completions",
            alreadyHasEndpoint.getOpenAiChatCompletionsUrl()
        )
    }

    @Test
    fun testTestConnectionWithoutApiKeyFailsGracefully(): Unit = runBlocking {
        val settings = AiSettings(apiKey = "", model = "gemini-3.8-flash")
        val client = GeminiApiClient(toolExecutor = toolExecutor)
        val res = client.testConnection(settings)
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message?.contains("مفتاح API") == true)
    }

    @Test
    fun testTestConnectionWithBlankModelFailsGracefully(): Unit = runBlocking {
        val settings = AiSettings(apiKey = "dummy_key", model = "")
        val client = GeminiApiClient(toolExecutor = toolExecutor)
        val res = client.testConnection(settings)
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message?.contains("اسم النموذج") == true)
    }

    @Test
    fun testGeminiPresetsContainOnlySupportedModels() {
        val geminiPresets = AiProvider.GEMINI.popularModels
        assertTrue(geminiPresets.contains("gemini-3.8-flash"))
        assertTrue(geminiPresets.contains("gemini-3.5-flash-lite"))
        // Ensure retired/deprecated identifiers are NOT in the presets
        assertFalse(geminiPresets.contains("gemini-2.5-flash"))
        assertFalse(geminiPresets.contains("gemini-2.0-flash"))
        assertFalse(geminiPresets.contains("gemini-1.5-flash"))
        assertFalse(geminiPresets.contains("gemini-1.5-pro"))
    }

    @Test
    fun testViewModelWorksZeroConfigWithoutApiKey() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val viewModel = com.example.ui.ai.AIAssistantViewModel(app)

        assertTrue(viewModel.messages.value.isNotEmpty())
        assertTrue(viewModel.messages.value.first().content.contains("بدون الحاجة لأي مفتاح API"))

        viewModel.sendMessage("فحص حالة الراوتر")
        val deadline = System.currentTimeMillis() + 8_000L
        while (viewModel.isLoading.value && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(25)
        }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        val lastMessage = viewModel.messages.value.last()
        assertEquals(com.example.ui.ai.MessageRole.ASSISTANT, lastMessage.role)
        assertNotNull(lastMessage.commandCard)
        assertEquals(CopilotActionType.SYSTEM_RESOURCE_HEALTH, lastMessage.commandCard?.plan?.actionType)
    }
}
