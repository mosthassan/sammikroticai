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
 * with fast staged timeout fallback to Gemini 3.5 Flash-Lite on slow links, model unavailability,
 * or overload. Injects Firestore `ai_knowledge_rules` and sanitized live RouterOS context into
 * `systemInstruction`, and produces structured, allowlisted RouterOS actions only.
 */
open class FirebaseNetworkAgent internal constructor(
    private val primaryTimeoutMs: Long = PRIMARY_MODEL_TIMEOUT_MS,
    private val liteFallbackTimeoutMs: Long = LITE_FALLBACK_TIMEOUT_MS,
    private val modelInvoker: (suspend (modelName: String, systemInstruction: String, history: List<Content>, prompt: String) -> String?)? = null
) {

    constructor() : this(
        primaryTimeoutMs = PRIMARY_MODEL_TIMEOUT_MS,
        liteFallbackTimeoutMs = LITE_FALLBACK_TIMEOUT_MS,
        modelInvoker = null
    )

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

    private suspend fun invokeSingleModel(
        modelName: String,
        systemInstructionText: String,
        sanitizedHistory: List<Content>,
        trimmedPrompt: String
    ): String? {
        val customInvoker = modelInvoker
        if (customInvoker != null) {
            return customInvoker(modelName, systemInstructionText, sanitizedHistory, trimmedPrompt)
        }
        val activeModel = getOrBuildModel(modelName, systemInstructionText)
        val response = if (sanitizedHistory.isNotEmpty()) {
            activeModel.startChat(history = sanitizedHistory).sendMessage(trimmedPrompt)
        } else {
            activeModel.generateContent(trimmedPrompt)
        }
        return response.text
    }

    open suspend fun resolveQuery(
        userPrompt: String,
        history: List<AiChatTurn>,
        routerContext: LiveRouterContextSnapshot?,
        curatedKnowledge: List<AiKnowledgeRule>
    ): Result<CopilotParseOutcome> = resolveQueryInternal(
        userPrompt = userPrompt,
        history = history,
        routerContext = routerContext,
        curatedKnowledge = curatedKnowledge,
        onStatusUpdate = null
    )

    open suspend fun resolveQueryWithStatus(
        userPrompt: String,
        history: List<AiChatTurn>,
        routerContext: LiveRouterContextSnapshot?,
        curatedKnowledge: List<AiKnowledgeRule>,
        onStatusUpdate: ((String) -> Unit)? = null
    ): Result<CopilotParseOutcome> {
        return if (this::class.java == FirebaseNetworkAgent::class.java) {
            resolveQueryInternal(userPrompt, history, routerContext, curatedKnowledge, onStatusUpdate)
        } else {
            resolveQuery(userPrompt, history, routerContext, curatedKnowledge)
        }
    }

    private suspend fun resolveQueryInternal(
        userPrompt: String,
        history: List<AiChatTurn>,
        routerContext: LiveRouterContextSnapshot?,
        curatedKnowledge: List<AiKnowledgeRule>,
        onStatusUpdate: ((String) -> Unit)?
    ): Result<CopilotParseOutcome> {
        val trimmed = userPrompt.trim()
        if (trimmed.isBlank()) {
            return Result.success(RouterOSCopilotEngine.parse(trimmed))
        }

        val systemInstructionText = buildSystemPrompt(routerContext, curatedKnowledge)
        val sanitizedHistory = buildAlternatingHistory(history)
        val sanitizedPromptForCloud = AiPiiSanitizer.sanitize(trimmed)

        return try {
            val rawJson = executeWithStagedLiteFallback(
                systemInstructionText = systemInstructionText,
                sanitizedHistory = sanitizedHistory,
                trimmedPrompt = sanitizedPromptForCloud,
                onStatusUpdate = onStatusUpdate
            )?.takeIf { it.isNotBlank() }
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
            Log.e(TAG, "Firebase AI network copilot timed out on both primary and Lite fallback", e)
            val totalSeconds = ((primaryTimeoutMs + liteFallbackTimeoutMs) / 1000L).coerceAtLeast(1L)
            Result.failure(
                IllegalStateException("انتهت مهلة الاتصال بالذكاء السحابي ($totalSeconds ثانية بعد تجربة نموذج Lite).", e)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI network copilot failed: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Stage 1: Try primary `gemini-3.8-flash` with a tight responsive window ([primaryTimeoutMs]).
     * Stage 2: On slowness/timeout OR eligible model unavailability/overload (404/429/503),
     * automatically switch to ultra-fast `gemini-3.5-flash-lite` ([liteFallbackTimeoutMs]).
     * App Check (403), geo-block, DNS/offline, and user cancellations fail fast immediately.
     */
    private suspend fun executeWithStagedLiteFallback(
        systemInstructionText: String,
        sanitizedHistory: List<Content>,
        trimmedPrompt: String,
        onStatusUpdate: ((String) -> Unit)?
    ): String? {
        return try {
            withTimeout(primaryTimeoutMs) {
                invokeSingleModel(
                    modelName = DEFAULT_MODEL_NAME,
                    systemInstructionText = systemInstructionText,
                    sanitizedHistory = sanitizedHistory,
                    trimmedPrompt = trimmedPrompt
                )
            }
        } catch (timeoutErr: TimeoutCancellationException) {
            Log.w(
                TAG,
                "Primary model '$DEFAULT_MODEL_NAME' timed out after ${primaryTimeoutMs}ms; switching quickly to '$FALLBACK_MODEL_NAME'."
            )
            onStatusUpdate?.invoke("الإنترنت بطيء — جاري التحويل السريع لنموذج Lite...")
            withTimeout(liteFallbackTimeoutMs) {
                invokeSingleModel(
                    modelName = FALLBACK_MODEL_NAME,
                    systemInstructionText = systemInstructionText,
                    sanitizedHistory = sanitizedHistory,
                    trimmedPrompt = trimmedPrompt
                )
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (primaryErr: Exception) {
            if (!FirebaseAiModelPolicy.shouldFallbackToSecondaryModel(primaryErr)) {
                throw primaryErr
            }
            Log.w(
                TAG,
                "Primary model '$DEFAULT_MODEL_NAME' unavailable/overloaded (${primaryErr::class.java.simpleName}); switching to '$FALLBACK_MODEL_NAME'."
            )
            onStatusUpdate?.invoke("جاري التحويل التلقائي لنموذج Lite السريع...")
            withTimeout(liteFallbackTimeoutMs) {
                invokeSingleModel(
                    modelName = FALLBACK_MODEL_NAME,
                    systemInstructionText = systemInstructionText,
                    sanitizedHistory = sanitizedHistory,
                    trimmedPrompt = trimmedPrompt
                )
            }
        }
    }

    /**
     * Gemini startChat(history) requires strictly alternating user/model turns starting with "user"
     * and ending with "model" before sending the next "user" message.
     * Kept compact (last 4 turns, 400 chars max each) to minimize latency on slow ISP links.
     */
    private fun buildAlternatingHistory(history: List<AiChatTurn>): List<Content> {
        val recent = history.takeLast(4)
        val result = mutableListOf<Content>()
        var expectUser = true
        for (turn in recent) {
            val sanitized = when (turn) {
                is AiChatTurn.User -> AiPiiSanitizer.sanitize(turn.text).trim().take(400)
                is AiChatTurn.Assistant -> AiPiiSanitizer.sanitize(turn.text).trim().take(400)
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
        const val PRIMARY_MODEL_TIMEOUT_MS = 12_000L
        const val LITE_FALLBACK_TIMEOUT_MS = 12_000L
    }
}
