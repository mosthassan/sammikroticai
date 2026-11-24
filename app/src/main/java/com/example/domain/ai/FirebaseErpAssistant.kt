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
class FirebaseErpAssistant(
    private val toolExecutor: AiToolExecutor
) {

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

    private val plannerModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-2.5-flash",
            generationConfig = generationConfig {
                temperature = 0.0f
                responseMimeType = "application/json"
                responseSchema = plannerSchema
            },
            systemInstruction = content { text(AiToolDefinitions.SYSTEM_INSTRUCTION) }
        )
    }

    private val presenterModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-2.5-flash",
            generationConfig = generationConfig {
                temperature = 0.2f
            },
            systemInstruction = content { text(AiToolDefinitions.SYSTEM_INSTRUCTION) }
        )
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

        return try {
            // Phase 1: Deterministic read-only tool selection
            val plannerResponse = withTimeout(45_000L) {
                val recentHistory = history.takeLast(4).joinToString("\n") { turn ->
                    when (turn) {
                        is AiChatTurn.User -> "المستخدم: ${turn.text}"
                        is AiChatTurn.Assistant -> "المساعد: ${turn.text.take(240)}"
                    }
                }
                plannerModel.generateContent(
                    content("user") {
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
                        text("السؤال الحالي: $trimmed")
                    }
                )
            }

            val planJson = JSONObject(
                plannerResponse.text?.takeIf { it.isNotBlank() }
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
                if (!planJson.isNull("start_date")) put("start_date", planJson.optString("start_date"))
                if (!planJson.isNull("end_date")) put("end_date", planJson.optString("end_date"))
                if (!planJson.isNull("party_name")) put("party_name", planJson.optString("party_name"))
            }

            val toolOutput = toolExecutor.execute(selectedTool, args)

            // Phase 2: Stream or synthesize clean Arabic report from verified DB figures only
            val synthesis = StringBuilder()
            withTimeout(60_000L) {
                presenterModel.generateContentStream(
                    content("user") {
                        text(
                            """
                            ${AiToolDefinitions.SYSTEM_INSTRUCTION}

                            سؤال المستخدم:
                            $trimmed

                            الأداة المنفذة (قراءة فقط): $selectedTool
                            النتائج الموثوقة من دفتر الأستاذ IFRS (استخدم هذه الأرقام حرفياً دون أي تخمين أو تعديل):
                            $toolOutput

                            قدّم إجابة عربية منظمة تستخدم جداول Markdown للمقارنات، الخط العريض للأرقام الرئيسية، ونقاطاً موجزة.
                            """.trimIndent()
                        )
                    }
                ).collect { chunk ->
                    synthesis.append(chunk.text.orEmpty())
                }
            }

            val finalReport = synthesis.toString().trim()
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
    }
}
