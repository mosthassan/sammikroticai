package com.example.domain.ai

import android.util.Log
import com.example.data.ai.AiKnowledgeRule
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/**
 * Firebase AI Logic Network Copilot powered by Gemini 3.8 Flash (Google AI backend) + App Check,
 * with selective automatic fallback to Gemini 3.5 Flash-Lite on model unavailability or overload.
 * Injects Firestore `ai_knowledge_rules` and sanitized live RouterOS context into `systemInstruction`,
 * and produces structured, allowlisted RouterOS actions only (never arbitrary CLI injection).
 */
open class FirebaseNetworkAgent {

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

    private val structuredConfig = generationConfig {
        temperature = 0.2f
        responseMimeType = "application/json"
        responseSchema = this@FirebaseNetworkAgent.responseSchema
    }

    @Volatile
    private var cachedSystemInstructionText: String? = null

    private val cachedModelsByName = mutableMapOf<String, GenerativeModel>()

    private fun getOrBuildModel(modelName: String, systemInstructionText: String): GenerativeModel {
        synchronized(this) {
            if (cachedSystemInstructionText != systemInstructionText) {
                cachedModelsByName.clear()
                cachedSystemInstructionText = systemInstructionText
            }
            return cachedModelsByName.getOrPut(modelName) {
                Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                    modelName = modelName,
                    generationConfig = structuredConfig,
                    systemInstruction = content { text(systemInstructionText) }
                )
            }
        }
    }

    open suspend fun resolveQuery(
        userPrompt: String,
        history: List<AiChatTurn>,
        routerContext: LiveRouterContextSnapshot?,
        curatedKnowledge: List<AiKnowledgeRule>
    ): Result<CopilotParseOutcome> {
        val trimmed = userPrompt.trim()
        if (trimmed.isBlank()) {
            return Result.success(RouterOSCopilotEngine.parse(trimmed))
        }

        val systemInstructionText = buildSystemPrompt(routerContext, curatedKnowledge)

        return try {
            val sanitizedHistory = buildAlternatingHistory(history)
            val response = withTimeout(45_000L) {
                FirebaseAiModelPolicy.executeWithFallback(
                    tag = TAG,
                    primaryModel = DEFAULT_MODEL_NAME,
                    fallbackModel = FALLBACK_MODEL_NAME
                ) { modelName ->
                    val activeModel = getOrBuildModel(modelName, systemInstructionText)
                    if (sanitizedHistory.isNotEmpty()) {
                        activeModel.startChat(history = sanitizedHistory).sendMessage(trimmed)
                    } else {
                        activeModel.generateContent(trimmed)
                    }
                }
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
            Result.failure(IllegalStateException("انتهت مهلة الاتصال بالذكاء السحابي (45 ثانية).", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI network copilot failed: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Gemini startChat(history) requires strictly alternating user/model turns starting with "user"
     * and ending with "model" before sending the next "user" message.
     */
    private fun buildAlternatingHistory(history: List<AiChatTurn>): List<Content> {
        val recent = history.takeLast(8)
        val result = mutableListOf<Content>()
        var expectUser = true
        for (turn in recent) {
            val sanitized = when (turn) {
                is AiChatTurn.User -> AiPiiSanitizer.sanitize(turn.text).trim()
                is AiChatTurn.Assistant -> AiPiiSanitizer.sanitize(turn.text).trim()
            }
            if (sanitized.isBlank()) continue
            if (expectUser && turn is AiChatTurn.User) {
                result.add(content("user") { text(sanitized) })
                expectUser = false
            } else if (!expectUser && turn is AiChatTurn.Assistant) {
                result.add(content("model") { text(sanitized) })
                expectUser = true
            }
        }
        // History sent to startChat must end with a "model" turn so sendMessage("user") alternates cleanly
        if (result.isNotEmpty() && !expectUser) {
            result.removeAt(result.lastIndex)
        }
        return result
    }

    internal fun buildSystemPrompt(
        routerContext: LiveRouterContextSnapshot?,
        curatedKnowledge: List<AiKnowledgeRule>
    ): String {
        val activeKnowledge = curatedKnowledge.filter { it.isActive }
        val rulesText = activeKnowledge
            .filter { !it.ruleType.equals(AiKnowledgeRule.TYPE_EXAMPLE, ignoreCase = true) }
            .take(15)
            .joinToString("\n") { rule ->
                val title = rule.title.ifBlank { "قاعدة" }
                val act = rule.actionType?.takeIf { it.isNotBlank() }?.let { " [الأداة المقترحة: $it]" }.orEmpty()
                "- $title: ${rule.answerOrRuleSanitized}$act"
            }

        val examplesText = activeKnowledge
            .filter { it.ruleType.equals(AiKnowledgeRule.TYPE_EXAMPLE, ignoreCase = true) }
            .take(12)
            .joinToString("\n") { ex ->
                val act = ex.actionType?.takeIf { it.isNotBlank() }?.let { " -> الأداة: $it" }.orEmpty()
                val q = ex.questionSanitized.ifBlank { ex.title }
                "- سؤال: \"$q\" => التوجيه المعتمد: \"${ex.answerOrRuleSanitized}\"$act"
            }

        return buildString {
            appendLine("أنت «المهندس سام الذكي» الخبير في إدارة شبكات MikroTik RouterOS (v6 و v7) وأنظمة Hotspot وStarlink باللغة العربية واللهجة اليمنية.")
            appendLine("قواعد صارمة:")
            appendLine("1. اختر أداة واحدة فقط من قائمة actionType المسموحة إذا طلب المشغل فحصاً أو إجراءً تنفيذياً على الراوتر، أو اختر NONE للإجابة الاستشارية/التشخيصية الهندسية.")
            appendLine("2. لا تخترع أي أوامر CLI عشوائية أو معلمات غير موجودة في RouterOS.")
            appendLine("3. إذا احتاج الأمر التنفيذي (كرت / موقع / عنوان MAC) ولم يذكره المشغل بوضوح، اختر actionType=NONE واطلب المعلومة الناقصة بلطف.")
            appendLine("4. عند السؤال عن حالة الفيلانات (VLANs) أو أكثر فيلان عليه ضغط سحب أو عدد المتصلين في فيلان معين أو الأكسس بوينت المرتبط، اختر VLAN_STATUS_OVERVIEW (قراءة فقط بالكاش الذكي) وضع رقم/اسم الفيلان في vlanFilter عند التحديد.")
            appendLine("5. طبّق القواعد المعرفية والأمثلة التدريبية المعتمدة أدناه بأولوية قصوى عند مطابقة أسئلة المشغّل.")
            appendLine("6. أجب دائماً بعربية مهنية واضحة ومختصرة.")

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
        const val DEFAULT_MODEL_NAME = FirebaseAiModelPolicy.PRIMARY_MODEL
        const val FALLBACK_MODEL_NAME = FirebaseAiModelPolicy.FALLBACK_MODEL
    }
}
