package com.example.ui.ai

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterOSCopilotExecutor
import com.example.data.network.RouterProfilesRepository
import com.example.domain.ai.CentralCloudCopilotResolver
import com.example.domain.ai.CopilotCommandPlan
import com.example.domain.ai.CopilotParseOutcome
import com.example.domain.ai.DisabledCentralCloudCopilotResolver
import com.example.domain.ai.RouterOSCopilotEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

enum class MessageRole {
    USER, ASSISTANT
}

enum class MessageStatus {
    SENT, ERROR
}

enum class CommandExecutionStatus {
    IDLE, EXECUTING, SUCCESS, ERROR
}

data class CopilotCommandCardState(
    val plan: CopilotCommandPlan,
    val executionStatus: CommandExecutionStatus = CommandExecutionStatus.IDLE,
    val executionSummary: String? = null,
    val executionResultMarkdown: String? = null,
    val executionError: String? = null,
    val executedRouterLabel: String? = null
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: MessageRole,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val status: MessageStatus = MessageStatus.SENT,
    val commandCard: CopilotCommandCardState? = null,
    val suggestedPrompts: List<String> = emptyList()
)

class AIAssistantViewModel(application: Application) : AndroidViewModel(application) {

    private val routerProfilesRepository = RouterProfilesRepository.getInstance(application)
    private val cloudFallbackResolver: CentralCloudCopilotResolver = DisabledCentralCloudCopilotResolver

    private val _activeRouterProfile = MutableStateFlow<RouterConnectionProfile?>(
        resolveCurrentRouterProfile()
    )
    val activeRouterProfile: StateFlow<RouterConnectionProfile?> = _activeRouterProfile.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(getInitialWelcomeMessages())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private var lastUserPrompt: String? = null

    private fun resolveCurrentRouterProfile(): RouterConnectionProfile? {
        return routerProfilesRepository.activeProfile.value
            ?: routerProfilesRepository.profiles.value.firstOrNull { it.isActive }
            ?: routerProfilesRepository.profiles.value.firstOrNull { it.isDefault }
            ?: routerProfilesRepository.profiles.value.firstOrNull()
    }

    fun refreshActiveRouter() {
        _activeRouterProfile.value = resolveCurrentRouterProfile()
    }

    fun clearChat() {
        _messages.value = getInitialWelcomeMessages()
        _isLoading.value = false
        lastUserPrompt = null
    }

    fun sendMessage(promptText: String) {
        val prompt = promptText.trim()
        if (prompt.isBlank() || _isLoading.value) return

        lastUserPrompt = prompt
        refreshActiveRouter()
        com.example.data.analytics.AnalyticsTracker.logAiCopilotUsed(getApplication())

        val userMessage = ChatMessage(
            role = MessageRole.USER,
            content = prompt
        )
        _messages.value = _messages.value + userMessage
        _isLoading.value = true

        viewModelScope.launch {
            try {
                var outcome = RouterOSCopilotEngine.parse(prompt)
                if (outcome is CopilotParseOutcome.ClarificationOrHelp) {
                    val cloudOutcome = cloudFallbackResolver.tryResolveFallback(prompt)
                    if (cloudOutcome != null) {
                        outcome = cloudOutcome
                    }
                }

                val assistantMessage = when (outcome) {
                    is CopilotParseOutcome.CommandReady -> ChatMessage(
                        role = MessageRole.ASSISTANT,
                        content = outcome.assistantSummaryArabic,
                        commandCard = CopilotCommandCardState(plan = outcome.plan)
                    )
                    is CopilotParseOutcome.ClarificationOrHelp -> ChatMessage(
                        role = MessageRole.ASSISTANT,
                        content = outcome.messageArabic,
                        suggestedPrompts = outcome.suggestedPrompts
                    )
                }

                _isLoading.value = false
                _messages.value = _messages.value + assistantMessage
            } catch (e: CancellationException) {
                _isLoading.value = false
                throw e
            } catch (e: Exception) {
                _isLoading.value = false
                _messages.value = _messages.value + ChatMessage(
                    role = MessageRole.ASSISTANT,
                    content = "تعذر تحليل الطلب حالياً: ${e.localizedMessage ?: "خطأ غير متوقع"}",
                    status = MessageStatus.ERROR
                )
            }
        }
    }

    fun executeCommand(messageId: String) {
        val targetMessage = _messages.value.firstOrNull { it.id == messageId } ?: return
        val cardState = targetMessage.commandCard ?: return
        if (cardState.executionStatus == CommandExecutionStatus.EXECUTING) return

        refreshActiveRouter()
        val profile = _activeRouterProfile.value
        if (profile == null || profile.host.isBlank()) {
            updateCommandCard(messageId) { card ->
                card.copy(
                    executionStatus = CommandExecutionStatus.ERROR,
                    executionError = "لا يوجد ملف راوتر متصل مضبوط حالياً. يرجى تحديد الراوتر من بوابة الراوترات أولاً."
                )
            }
            return
        }

        updateCommandCard(messageId) { card ->
            card.copy(
                executionStatus = CommandExecutionStatus.EXECUTING,
                executionError = null
            )
        }

        viewModelScope.launch {
            try {
                val result = RouterOSCopilotExecutor.execute(profile, cardState.plan)
                result.onSuccess { report ->
                    updateCommandCard(messageId) { card ->
                        card.copy(
                            executionStatus = CommandExecutionStatus.SUCCESS,
                            executionSummary = report.summaryArabic,
                            executionResultMarkdown = report.detailsMarkdown,
                            executionError = null,
                            executedRouterLabel = report.routerLabel
                        )
                    }
                }.onFailure { err ->
                    updateCommandCard(messageId) { card ->
                        card.copy(
                            executionStatus = CommandExecutionStatus.ERROR,
                            executionError = formatRouterExecutionError(err)
                        )
                    }
                }
            } catch (e: CancellationException) {
                updateCommandCard(messageId) { card ->
                    card.copy(executionStatus = CommandExecutionStatus.IDLE)
                }
                throw e
            } catch (e: Exception) {
                updateCommandCard(messageId) { card ->
                    card.copy(
                        executionStatus = CommandExecutionStatus.ERROR,
                        executionError = formatRouterExecutionError(e)
                    )
                }
            }
        }
    }

    fun retryLastMessage() {
        val prompt = lastUserPrompt ?: return
        if (_messages.value.isNotEmpty() && _messages.value.last().status == MessageStatus.ERROR) {
            _messages.value = _messages.value.dropLast(1)
        }
        if (_messages.value.isNotEmpty() && _messages.value.last().role == MessageRole.USER) {
            _messages.value = _messages.value.dropLast(1)
        }
        sendMessage(prompt)
    }

    private fun updateCommandCard(
        messageId: String,
        transform: (CopilotCommandCardState) -> CopilotCommandCardState
    ) {
        _messages.value = _messages.value.map { msg ->
            if (msg.id == messageId && msg.commandCard != null) {
                msg.copy(commandCard = transform(msg.commandCard))
            } else {
                msg
            }
        }
    }

    private fun formatRouterExecutionError(err: Throwable): String {
        val msg = err.localizedMessage?.trim().orEmpty()
        return when {
            msg.contains("timed out", ignoreCase = true) || msg.contains("timeout", ignoreCase = true) ->
                "انتهت مهلة الاتصال بالراوتر. تأكد من الاتصال بالشبكة وتفعيل خدمة API على المنفذ الصحيح."
            msg.contains("ECONNREFUSED", ignoreCase = true) || msg.contains("Connection refused", ignoreCase = true) ->
                "رفض الراوتر الاتصال على منفذ API. تأكد من تفعيل `/ip service enable api` في الميكروتك."
            msg.contains("login", ignoreCase = true) || msg.contains("user name or password", ignoreCase = true) ->
                "فشل تسجيل الدخول للراوتر: اسم المستخدم أو كلمة المرور غير صحيحة."
            msg.isNotBlank() -> msg
            else -> "تعذر تنفيذ الأمر على الراوتر."
        }
    }

    private fun getInitialWelcomeMessages(): List<ChatMessage> {
        return listOf(
            ChatMessage(
                role = MessageRole.ASSISTANT,
                content = """
                    أهلاً بك في **مساعد سام الذكي (RouterOS Copilot)**!
                    
                    يعمل المساعد مباشرة **بدون الحاجة لأي مفتاح API** — فقط اكتب ما تريده بالعربية وسأجهز لك أمر الميكروتك للمعاينة قبل تنفيذه بأمان (متوافق مع v6 و v7):
                    * **الكروت:** `أوقف الإنترنت عن الكرت 123456` أو `فعّل الكرت 123456` أو `كم باقي رصيد في الكرت 8899؟`
                    * **المواقع المجانية:** `افتح موقع su.edu.ye مجاناً` أو `خلي موقع بنك الكريمي يفتح بدون كرت`
                    * **الأداء والفحص:** `أكثر 5 سحباً للسرعة` أو `فحص حالة الراوتر` أو `مين متصل على الماك AA:BB:CC:DD:EE:FF`
                    * **التحكم الحساس:** `احظر الماك ...` أو `أعد تشغيل الراوتر` (مع تحذير أمان واضح)
                    
                    اختر أحد الأزرار السريعة بالأسفل أو اكتب طلبك مباشرة!
                """.trimIndent()
            )
        )
    }
}
