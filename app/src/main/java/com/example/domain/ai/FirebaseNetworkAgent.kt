package com.example.domain.ai

import android.util.Log
import com.example.data.ai.AiKnowledgeRule
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/**
 * Firebase AI Logic Network Copilot powered by Gemini 3.8 Flash + App Check.
 * Produces structured, allowlisted RouterOS actions only (never arbitrary CLI injection).
 */
class FirebaseNetworkAgent {

    private val responseSchema = Schema.obj(
        properties = mapOf(
            "replyArabic" to Schema.string(
                description = "Concise, helpful Arabic engineer reply explaining the diagnosis or prepared RouterOS action."
            ),
            "actionType" to Schema.enumeration(
                values = listOf("NONE") + CopilotActionType.entries.map { it.name },
                description = "Selected allowlisted RouterOS action, or NONE if purely conversational diagnosis."
            ),
            "voucherCode" to Schema.string(
                description = "Hotspot voucher or username if applicable",
                nullable = true
            ),
            "domain" to Schema.string(
                description = "Website domain for Walled Garden rules if applicable",
                nullable = true
            ),
            "macAddress" to Schema.string(
                description = "Target MAC address (AA:BB:CC:DD:EE:FF) if applicable",
                nullable = true
            ),
            "topCount" to Schema.integer(
                description = "Count for top bandwidth consumers (1..50)",
                nullable = true
            ),
            "vlanFilter" to Schema.string(
                description = "Optional VLAN ID, VLAN interface name, or AP name filter (e.g. '20' or 'vlan20')",
                nullable = true
            ),
            "suggestedPrompts" to Schema.array(
                items = Schema.string(),
                description = "Up to 3 short Arabic follow-up prompts for quick chips"
            )
        ),
        optionalProperties = listOf("voucherCode", "domain", "macAddress", "topCount", "vlanFilter", "suggestedPrompts")
    )

    private val model by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                temperature = 0.2f
                responseMimeType = "application/json"
                responseSchema = this@FirebaseNetworkAgent.responseSchema
            }
        )
    }

    suspend fun resolveQuery(
        userPrompt: String,
        history: List<AiChatTurn>,
        routerContext: LiveRouterContextSnapshot?,
        curatedKnowledge: List<AiKnowledgeRule>
    ): Result<CopilotParseOutcome> {
        val trimmed = userPrompt.trim()
        if (trimmed.isBlank()) {
            return Result.success(RouterOSCopilotEngine.parse(trimmed))
        }

        val systemBlock = buildSystemPrompt(routerContext, curatedKnowledge)

        return try {
            val response = withTimeout(45_000L) {
                val promptContent = content("user") {
                    text(systemBlock)
                    if (history.isNotEmpty()) {
                        val recentHistory = history.takeLast(6).joinToString("\n") { turn ->
                            when (turn) {
                                is AiChatTurn.User -> "المشغل: ${AiPiiSanitizer.sanitize(turn.text)}"
                                is AiChatTurn.Assistant -> "المهندس: ${AiPiiSanitizer.sanitize(turn.text)}"
                            }
                        }
                        text("سياق الحوار الأخير (منقى):\n$recentHistory")
                    }
                    text("طلب المشغّل الحالي:\n$trimmed")
                }
                model.generateContent(promptContent)
            }

            val rawJson = response.text?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("استجاب النموذج السحابي بنتيجة فارغة.")

            val json = JSONObject(rawJson)
            val replyArabic = json.optString("replyArabic").trim()
                .ifBlank { "تم تحليل طلبك بنجاح." }
            val actionName = json.optString("actionType", "NONE").trim()
            val actionType = CopilotActionType.entries.find { it.name == actionName }

            val suggestionsJson = json.optJSONArray("suggestedPrompts")
            val suggestions = buildList {
                if (suggestionsJson != null) {
                    for (i in 0 until minOf(suggestionsJson.length(), 3)) {
                        val item = suggestionsJson.optString(i).trim()
                        if (item.isNotBlank()) add(item)
                    }
                }
            }

            if (actionType == null) {
                Result.success(
                    CopilotParseOutcome.ClarificationOrHelp(
                        messageArabic = replyArabic,
                        suggestedPrompts = suggestions
                    )
                )
            } else {
                val voucherCode = json.optString("voucherCode").takeIf { !json.isNull("voucherCode") && it.isNotBlank() }
                val domain = json.optString("domain").takeIf { !json.isNull("domain") && it.isNotBlank() }
                val mac = json.optString("macAddress").takeIf { !json.isNull("macAddress") && it.isNotBlank() }
                val topCount = if (!json.isNull("topCount")) json.optInt("topCount", 5) else 5
                val vlanFilter = json.optString("vlanFilter").takeIf { !json.isNull("vlanFilter") && it.isNotBlank() }

                val plan = RouterOSCopilotEngine.buildPlanForTypedTool(
                    actionType = actionType,
                    rawPrompt = trimmed,
                    voucherCode = voucherCode,
                    domain = domain,
                    macAddress = mac,
                    topCount = topCount,
                    vlanFilter = vlanFilter
                )

                if (plan != null) {
                    Result.success(
                        CopilotParseOutcome.CommandReady(
                            assistantSummaryArabic = replyArabic,
                            plan = plan
                        )
                    )
                } else {
                    // Model selected an action needing a required parameter (e.g. voucher code or MAC)
                    Result.success(
                        CopilotParseOutcome.ClarificationOrHelp(
                            messageArabic = replyArabic,
                            suggestedPrompts = suggestions.ifEmpty {
                                listOf("فحص حالة الراوتر", "أكثر 5 سحباً للسرعة", "فحص شامل للأعطال")
                            }
                        )
                    )
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Firebase AI network copilot timed out", e)
            Result.failure(IllegalStateException("انتهت مهلة الاتصال بالذكاء السحابي.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI network copilot failed", e)
            Result.failure(e)
        }
    }

    private fun buildSystemPrompt(
        routerContext: LiveRouterContextSnapshot?,
        curatedKnowledge: List<AiKnowledgeRule>
    ): String {
        val rulesText = curatedKnowledge
            .filter { it.isActive && it.ruleType == AiKnowledgeRule.TYPE_RULE }
            .take(8)
            .joinToString("\n") { "- ${it.title}: ${it.answerOrRuleSanitized}" }

        val examplesText = curatedKnowledge
            .filter { it.isActive && it.ruleType == AiKnowledgeRule.TYPE_EXAMPLE }
            .take(6)
            .joinToString("\n") { ex ->
                val act = ex.actionType?.let { " -> الأداة: $it" }.orEmpty()
                "- سؤال: \"${ex.questionSanitized}\" => التوجيه المعتمد: \"${ex.answerOrRuleSanitized}\"$act"
            }

        return buildString {
            appendLine("أنت «المهندس سام الذكي» الخبير في إدارة شبكات MikroTik RouterOS (v6 و v7) وأنظمة Hotspot باللغة العربية واللهجة اليمنية.")
            appendLine("قواعد صارمة:")
            appendLine("1. اختر أداة واحدة فقط من قائمة actionType المسموحة إذا طلب المشغل فحصاً أو إجراءً على الراوتر، أو اختر NONE للإجابة الاستشارية/التشخيصية.")
            appendLine("2. لا تخترع أي أوامر CLI عشوائية أو معلمات غير موجودة.")
            appendLine("3. إذا احتاج الأمر (كرت / موقع / عنوان MAC) ولم يذكره المشغل بوضوح، اختر actionType=NONE واطلب المعلومة الناقصة بلطف.")
            appendLine("4. عند السؤال عن حالة الفيلانات (VLANs) أو أكثر فيلان عليه ضغط سحب أو عدد المتصلين في فيلان معين أو الأكسس بوينت المرتبط، اختر VLAN_STATUS_OVERVIEW (قراءة فقط بالكاش الذكي) وضع رقم/اسم الفيلان في vlanFilter عند التحديد.")
            appendLine("5. أجب دائماً بعربية مهنية واضحة ومختصرة.")

            if (routerContext != null) {
                appendLine()
                appendLine("=== السياق الحي الحالي للراوتر (بيانات تقنية منقاة) ===")
                appendLine(routerContext.toSanitizedPromptSummary())
            }
            if (rulesText.isNotBlank()) {
                appendLine()
                appendLine("=== قواعد معرفية معتمدة من مدير النظام ===")
                appendLine(rulesText)
            }
            if (examplesText.isNotBlank()) {
                appendLine()
                appendLine("=== أمثلة تدريبية ذهبية معتمدة ===")
                appendLine(examplesText)
            }
        }
    }

    companion object {
        private const val TAG = "FirebaseNetworkAgent"
    }
}
