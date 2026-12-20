package com.example.domain.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/**
 * Firebase AI Logic client for Sammi ERP Assistant (Strictly Read-Only Business Intelligence).
 * Operates via App Check with zero hardcoded/user API keys:
 * Phase 1: Structured tool routing -> selects exact read-only accounting function(s) + args.
 * Phase 2: Local AiToolExecutor queries AppDatabase IFRS ledgers -> Gemini synthesizes Markdown report.
 */
class FirebaseErpAssistant internal constructor(
    private val toolExecutor: AiToolExecutor,
    private val plannerInvoker: (suspend (modelName: String, prompt: com.google.firebase.ai.type.Content) -> String?)? = null,
    private val presenterStreamInvoker: (suspend (modelName: String, prompt: com.google.firebase.ai.type.Content, onChunk: (String) -> Unit) -> Unit)? = null
) {

    constructor(toolExecutor: AiToolExecutor) : this(toolExecutor, null, null)

    private val plannerSchema = Schema.obj(
        properties = mapOf(
            "selectedTool" to Schema.enumeration(
                values = listOf(
                    "get_monthly_profit_report",
                    "get_cash_flow_statement",
                    "get_party_ledger",
                    "get_assets_summary",
                    "get_network_devices_status",
                    "NONE"
                ),
                description = "Strict read-only ERP reporting tool to invoke, or NONE if clarification is required."
            ),
            "month" to Schema.integer(description = "Month 1..12 for monthly profit report", nullable = true),
            "year" to Schema.integer(description = "Fiscal year e.g. 2026", nullable = true),
            "start_date" to Schema.string(description = "YYYY-MM-DD start date", nullable = true),
            "end_date" to Schema.string(description = "YYYY-MM-DD end date", nullable = true),
            "party_name" to Schema.string(description = "Customer/vendor/agent name for ledger lookup", nullable = true),
            "clarificationArabic" to Schema.string(
                description = "Arabic clarification if selectedTool is NONE",
                nullable = true
            )
        ),
        optionalProperties = listOf("month", "year", "start_date", "end_date", "party_name", "clarificationArabic")
    )

    private val plannerConfig = generationConfig {
        temperature = 0.0f
        responseMimeType = "application/json"
        responseSchema = plannerSchema
    }

    private val presenterConfig = generationConfig {
        temperature = 0.2f
    }

    private val plannerModels = mutableMapOf<String, com.google.firebase.ai.GenerativeModel>()
    private val presenterModels = mutableMapOf<String, com.google.firebase.ai.GenerativeModel>()

    private fun getPlannerModel(modelName: String): com.google.firebase.ai.GenerativeModel {
        return synchronized(plannerModels) {
            plannerModels.getOrPut(modelName) {
                Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                    modelName = modelName,
                    generationConfig = plannerConfig,
                    systemInstruction = content { text(AiToolDefinitions.SYSTEM_INSTRUCTION) }
                )
            }
        }
    }

    private fun getPresenterModel(modelName: String): com.google.firebase.ai.GenerativeModel {
        return synchronized(presenterModels) {
            presenterModels.getOrPut(modelName) {
                Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                    modelName = modelName,
                    generationConfig = presenterConfig,
                    systemInstruction = content { text(AiToolDefinitions.SYSTEM_INSTRUCTION) }
                )
            }
        }
    }

    suspend fun askReadOnlyErp(
        userPrompt: String,
        history: List<AiChatTurn>,
        onToolProgress: (String) -> Unit = {}
    ): Result<String> {
        val trimmed = userPrompt.trim()
        if (trimmed.isBlank()) {
            return Result.failure(IllegalArgumentException("يرجى كتابة سؤالك المحاسبي أولاً."))
        }
        val sanitizedPrompt = AiPiiSanitizer.sanitize(trimmed)

        return try {
            // Phase 1: Deterministic read-only tool selection with selective model fallback
            val recentHistory = history.takeLast(4).joinToString("\n") { turn ->
                when (turn) {
                    is AiChatTurn.User -> "المستخدم: ${AiPiiSanitizer.sanitize(turn.text)}"
                    is AiChatTurn.Assistant -> "المساعد: ${AiPiiSanitizer.sanitize(turn.text).take(240)}"
                }
            }
            val plannerPrompt = content("user") {
                text(
                    """
                    ${AiToolDefinitions.SYSTEM_INSTRUCTION}

                    مهمتك الآن تحديد أداة القراءة المحاسبية المناسبة لسؤال المستخدم.
                    الأدوات المتاحة:
                    - get_monthly_profit_report (month, year): صافي الربح والمبيعات والمصاريف الشهرية.
                    - get_cash_flow_statement (start_date, end_date): التدفقات النقدية وأرصدة الصناديق.
                    - get_party_ledger (party_name, start_date, end_date): كشف حساب عميل أو وكيل أو مورد.
                    - get_assets_summary (): سجل الأصول الثابتة وإهلاكها.
                    - get_network_devices_status (): حالة أجهزة الشبكة والأبراج المسجلة.
                    إذا كان السؤال عن كشف حساب دون ذكر اسم، اختر NONE واطلب الاسم في clarificationArabic.
                    """.trimIndent()
                )
                if (recentHistory.isNotBlank()) {
                    text("المحادثة السابقة:\n$recentHistory")
                }
                text("السؤال الحالي: $sanitizedPrompt")
            }

            val plannerText = withTimeout(45_000L) {
                FirebaseAiModelPolicy.executeWithFallback(
                    tag = TAG,
                    primaryModel = PRIMARY_MODEL_NAME,
                    fallbackModel = FALLBACK_MODEL_NAME
                ) { modelName ->
                    val invoker = plannerInvoker
                    if (invoker != null) {
                        invoker(modelName, plannerPrompt)
                    } else {
                        getPlannerModel(modelName).generateContent(plannerPrompt).text
                    }
                }
            }

            val planJson = JSONObject(
                plannerText?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("تعذر تحليل الاستعلام المحاسبي.")
            )

            val selectedTool = planJson.optString("selectedTool", "NONE")
            if (selectedTool == "NONE") {
                val clarification = planJson.optString("clarificationArabic")
                    .ifBlank { "يرجى توضيح سؤالك المالي (مثال: أرباح هذا الشهر، التدفقات النقدية، كشف حساب عميل، أو ملخص الأصول)." }
                return Result.success(clarification)
            }

            onToolProgress("جاري استخراج البيانات المحاسبية ($selectedTool)...")

            val args = JSONObject().apply {
                if (!planJson.isNull("month")) put("month", planJson.optInt("month"))
                if (!planJson.isNull("year")) put("year", planJson.optInt("year"))
                planJson.optString("start_date")
                    .takeIf { !planJson.isNull("start_date") && it.isNotBlank() }
                    ?.let { put("start_date", it.trim()) }
                planJson.optString("end_date")
                    .takeIf { !planJson.isNull("end_date") && it.isNotBlank() }
                    ?.let { put("end_date", it.trim()) }
                planJson.optString("party_name")
                    .takeIf { !planJson.isNull("party_name") && it.isNotBlank() }
                    ?.let { put("party_name", it.trim()) }
            }

            val toolOutput = toolExecutor.execute(selectedTool, args)

            // Phase 2: Stream clean Arabic report from verified DB figures only, with clean fallback buffer reset
            val presenterPrompt = content("user") {
                text(
                    """
                    ${AiToolDefinitions.SYSTEM_INSTRUCTION}

                    سؤال المستخدم:
                    $sanitizedPrompt

                    الأداة المنفذة (قراءة فقط): $selectedTool
                    النتائج الموثوقة من دفتر الأستاذ IFRS (استخدم هذه الأرقام حرفياً دون أي تخمين أو تعديل):
                    $toolOutput

                    قدّم إجابة عربية منظمة تستخدم جداول Markdown للمقارنات، الخط العريض للأرقام الرئيسية، ونقاطاً موجزة.
                    """.trimIndent()
                )
            }

            val finalReport = withTimeout(60_000L) {
                FirebaseAiModelPolicy.executeWithFallback(
                    tag = TAG,
                    primaryModel = PRIMARY_MODEL_NAME,
                    fallbackModel = FALLBACK_MODEL_NAME
                ) { modelName ->
                    val synthesis = StringBuilder()
                    val streamInvoker = presenterStreamInvoker
                    if (streamInvoker != null) {
                        streamInvoker(modelName, presenterPrompt) { chunkText ->
                            synthesis.append(chunkText)
                        }
                    } else {
                        getPresenterModel(modelName).generateContentStream(presenterPrompt).collect { chunk ->
                            synthesis.append(chunk.text.orEmpty())
                        }
                    }
                    synthesis.toString().trim()
                }
            }

            if (finalReport.isBlank()) {
                throw IllegalStateException("لم يُرجع النموذج تقريراً نصياً.")
            }
            Result.success(finalReport)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "ERP AI query timed out", e)
            Result.failure(IllegalStateException("انتهت مهلة تحليل التقرير المحاسبي (60 ثانية). حاول مرة أخرى."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "ERP AI query failed", e)
            Result.failure(e)
        }
    }

    companion object {
        private const val TAG = "FirebaseErpAssistant"
        const val PRIMARY_MODEL_NAME = FirebaseAiModelPolicy.PRIMARY_MODEL
        const val FALLBACK_MODEL_NAME = FirebaseAiModelPolicy.FALLBACK_MODEL
    }
}
