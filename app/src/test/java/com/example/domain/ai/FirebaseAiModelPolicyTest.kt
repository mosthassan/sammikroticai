package com.example.domain.ai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PartyEntity
import com.example.data.network.NetworkRepository
import com.example.domain.usecase.StatementOfAccountUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirebaseAiModelPolicyTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var toolExecutor: AiToolExecutor

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.createInMemory(context)
        AppDatabase.installTriggers(db.openHelper.writableDatabase)
        AppDatabase.seedDefaultData(db.openHelper.writableDatabase)

        toolExecutor = AiToolExecutor(
            db = db,
            networkRepository = NetworkRepository(context),
            statementOfAccountUseCase = StatementOfAccountUseCase(db)
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun primaryModelSucceedsWithoutInvokingFallback() = runBlocking {
        val attemptedModels = mutableListOf<String>()

        val result = FirebaseAiModelPolicy.executeWithFallback(tag = "Test") { modelName ->
            attemptedModels.add(modelName)
            "ok:$modelName"
        }

        assertEquals("ok:gemini-3.8-flash", result)
        assertEquals(listOf("gemini-3.8-flash"), attemptedModels)
    }

    @Test
    fun selectiveFallbackTriggersOnModelUnavailable404Quota429AndOverload503() = runBlocking {
        val eligibleErrors = listOf(
            IllegalStateException("This model models/gemini-3.8-flash is no longer available to new users."),
            IllegalStateException("HTTP 404 NOT_FOUND: model not found"),
            IllegalStateException("HTTP 429 RESOURCE_EXHAUSTED: quota exceeded"),
            IllegalStateException("HTTP 503 UNAVAILABLE: model is overloaded due to high demand")
        )

        for (error in eligibleErrors) {
            assertTrue("Expected fallback for: ${error.message}", FirebaseAiModelPolicy.shouldFallbackToSecondaryModel(error))
            val attempted = mutableListOf<String>()
            val result = FirebaseAiModelPolicy.executeWithFallback(tag = "Test") { modelName ->
                attempted.add(modelName)
                if (modelName == FirebaseAiModelPolicy.PRIMARY_MODEL) {
                    throw error
                }
                "recovered:$modelName"
            }
            assertEquals("recovered:gemini-3.5-flash-lite", result)
            assertEquals(listOf("gemini-3.8-flash", "gemini-3.5-flash-lite"), attempted)
        }
    }

    @Test
    fun failFastOnAppCheck403GeoBlockOfflineTimeoutAndCancellation() = runBlocking {
        val nonFallbackErrors = listOf(
            IllegalStateException("HTTP 403 AppCheck token rejected"),
            IllegalStateException("PERMISSION_DENIED: Play Integrity verification failed"),
            IllegalStateException("User location is not supported for the API use."),
            UnknownHostException("Unable to resolve host generativelanguage.googleapis.com"),
            IllegalStateException("Request timed out after 45s")
        )

        for (error in nonFallbackErrors) {
            assertFalse("Must NOT fallback for: ${error.message}", FirebaseAiModelPolicy.shouldFallbackToSecondaryModel(error))
            val attempted = mutableListOf<String>()
            try {
                FirebaseAiModelPolicy.executeWithFallback(tag = "Test") { modelName ->
                    attempted.add(modelName)
                    throw error
                }
                fail("Expected fail-fast exception for ${error.message}")
            } catch (thrown: Exception) {
                assertEquals(error, thrown)
            }
            assertEquals(listOf("gemini-3.8-flash"), attempted)
        }

        // Verify CancellationException is always rethrown immediately without fallback
        val cancelAttempted = mutableListOf<String>()
        try {
            FirebaseAiModelPolicy.executeWithFallback(tag = "Test") { modelName ->
                cancelAttempted.add(modelName)
                throw CancellationException("cancelled")
            }
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected
        }
        assertEquals(listOf("gemini-3.8-flash"), cancelAttempted)
    }

    @Test
    fun erpAssistantTwoPhaseFlowRecoversWithFallbackAndStaysStrictlyReadOnly() = runBlocking {
        db.partyDao().insertParty(
            PartyEntity(
                id = "party_erp_fallback_1",
                name = "وكيل السلام للشبكات",
                phone = "777001122",
                isCustomer = true
            )
        )
        val initialDocsCount = db.documentDao().getAllDocumentsSync().size
        val initialEntriesCount = db.journalDao().getAllEntriesSync().size

        val plannerModelsTried = mutableListOf<String>()
        val presenterModelsTried = mutableListOf<String>()
        var progressLabel = ""

        val assistant = FirebaseErpAssistant(
            toolExecutor = toolExecutor,
            plannerInvoker = { modelName, _ ->
                plannerModelsTried.add(modelName)
                if (modelName == FirebaseErpAssistant.PRIMARY_MODEL_NAME) {
                    throw IllegalStateException("HTTP 404 model not found")
                }
                """{"selectedTool":"get_party_ledger","party_name":"وكيل السلام"}"""
            },
            presenterStreamInvoker = { modelName, prompt, onChunk ->
                presenterModelsTried.add(modelName)
                if (modelName == FirebaseErpAssistant.PRIMARY_MODEL_NAME) {
                    // Emit a partial chunk before failing with 429 to verify buffer reset on fallback
                    onChunk("نص جزئي غير مكتمل...")
                    throw IllegalStateException("HTTP 429 RESOURCE_EXHAUSTED")
                }
                val promptText = prompt.parts.joinToString("\n") { part ->
                    (part as? com.google.firebase.ai.type.TextPart)?.text ?: part.toString()
                }
                assertTrue("Verified party must be resolved from IFRS ledger", promptText.contains("وكيل السلام للشبكات"))
                onChunk("### كشف حساب وكيل السلام للشبكات\n")
                onChunk("- الرصيد الختامي: **0.00 YER**")
            }
        )

        val result = assistant.askReadOnlyErp(
            userPrompt = "اعرض كشف حساب وكيل السلام",
            history = emptyList(),
            onToolProgress = { progressLabel = it }
        )

        assertTrue("ERP flow should succeed via fallback", result.isSuccess)
        val report = result.getOrThrow()
        assertFalse("Partial chunk from failed primary stream must be discarded", report.contains("نص جزئي"))
        assertTrue(report.contains("وكيل السلام للشبكات"))
        assertTrue(progressLabel.contains("get_party_ledger"))
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.5-flash-lite"), plannerModelsTried)
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.5-flash-lite"), presenterModelsTried)

        // Strictly Read-Only guarantee: zero financial records touched
        assertEquals(initialDocsCount, db.documentDao().getAllDocumentsSync().size)
        assertEquals(initialEntriesCount, db.journalDao().getAllEntriesSync().size)
    }

    @Test
    fun erpAssistantFailsFastOnAppCheck403WithoutFallback() = runBlocking {
        val modelsTried = mutableListOf<String>()
        val assistant = FirebaseErpAssistant(
            toolExecutor = toolExecutor,
            plannerInvoker = { modelName, _ ->
                modelsTried.add(modelName)
                throw IllegalStateException("HTTP 403 AppCheck token rejected")
            }
        )

        val result = assistant.askReadOnlyErp(
            userPrompt = "كم صافي أرباح هذا الشهر؟",
            history = emptyList()
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("403") == true)
        assertEquals(listOf("gemini-3.8-flash"), modelsTried)
    }

    @Test
    fun encryptedPrefsAutoMigratesLegacyDeprecatedGeminiModels() {
        val store = EncryptedAiPreferencesStore(context)
        store.saveSettings(
            AiSettings(
                provider = AiProvider.GEMINI,
                model = "gemini-2.5-flash",
                fallbackModel = "gemini-1.5-flash"
            )
        )

        val loaded = store.loadSettings()
        assertEquals("gemini-3.8-flash", loaded.model)
        assertEquals("gemini-3.5-flash-lite", loaded.fallbackModel)
    }
}
