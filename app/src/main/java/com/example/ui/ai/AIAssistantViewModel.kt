package com.example.ui.ai

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiTrainingRepository
import com.example.data.auth.AuthManager
import com.example.data.local.AppDatabase
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterOSCopilotExecutor
import com.example.data.network.RouterProfilesRepository
import com.example.domain.ai.AiChatTurn
import com.example.domain.ai.AiToolExecutor
import com.example.domain.ai.CopilotActionType
import com.example.domain.ai.CopilotCommandPlan
import com.example.domain.ai.CopilotCommandSeverity
import com.example.domain.ai.CopilotParseOutcome
import com.example.domain.ai.FirebaseErpAssistant
import com.example.domain.ai.FirebaseNetworkAgent
import com.example.domain.ai.LiveRouterContextCollector
import com.example.domain.ai.LiveRouterContextSnapshot
import com.example.domain.ai.RouterOSCopilotEngine
import com.example.domain.subscription.AdminAuthPolicy
import com.example.domain.usecase.StatementOfAccountUseCase
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

enum class AssistantMode(val titleAr: String, val subtitleAr: String) {
    NETWORK_COPILOT("مهندس الشبكة", "RouterOS الذكي + سياق حي"),
    ERP_ACCOUNTING("المساعد المحاسبي", "Sammi ERP • قراءة فقط")
}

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
    val suggestedPrompts: List<String> = emptyList(),
    val feedbackRating: Int? = null,
    val sourceQuery: String? = null,
    val mode: AssistantMode = AssistantMode.NETWORK_COPILOT
)

class AIAssistantViewModel internal constructor(
    application: Application,
    private val networkAgent: FirebaseNetworkAgent = FirebaseNetworkAgent(),
    private val commandExecutor: suspend (RouterConnectionProfile, CopilotCommandPlan) -> Result<com.example.data.network.CopilotExecutionReport> = { profile, plan ->
        RouterOSCopilotExecutor.execute(profile, plan)
    }
) : AndroidViewModel(application) {

    @JvmOverloads
    constructor(
        application: Application,
        networkAgent: FirebaseNetworkAgent = FirebaseNetworkAgent()
    ) : this(
        application = application,
        networkAgent = networkAgent,
        commandExecutor = { profile, plan -> RouterOSCopilotExecutor.execute(profile, plan) }
    )

    private val routerProfilesRepository = RouterProfilesRepository.getInstance(application)
    private val db = AppDatabase.getInstance(application)
    private val networkRepository = NetworkRepository.getInstance(application)
    private val statementOfAccountUseCase = StatementOfAccountUseCase(db)
    private val authManager = AuthManager(application)
    private val trainingRepository = AiTrainingRepository(application, db)
    private val erpAssistant = FirebaseErpAssistant(
        toolExecutor = AiToolExecutor(
            db = db,
            networkRepository = networkRepository,
            statementOfAccountUseCase = statementOfAccountUseCase
        )
    )

    private val _activeMode = MutableStateFlow(AssistantMode.NETWORK_COPILOT)
    val activeMode: StateFlow<AssistantMode> = _activeMode.asStateFlow()

    private val _activeRouterProfile = MutableStateFlow(resolveCurrentRouterProfile())
    val activeRouterProfile: StateFlow<RouterConnectionProfile?> = _activeRouterProfile.asStateFlow()

    private val _liveRouterContext = MutableStateFlow<LiveRouterContextSnapshot?>(null)
    val liveRouterContext: StateFlow<LiveRouterContextSnapshot?> = _liveRouterContext.asStateFlow()

    private val _isFetchingRouterContext = MutableStateFlow(false)
    val isFetchingRouterContext: StateFlow<Boolean> = _isFetchingRouterContext.asStateFlow()

    private val _networkMessages = MutableStateFlow(getInitialWelcomeMessages(AssistantMode.NETWORK_COPILOT))
    private val _erpMessages = MutableStateFlow(getInitialWelcomeMessages(AssistantMode.ERP_ACCOUNTING))

    val messages: StateFlow<List<ChatMessage>> = combine(
        _activeMode,
        _networkMessages,
        _erpMessages
    ) { mode, netMsgs, erpMsgs ->
        if (mode == AssistantMode.NETWORK_COPILOT) netMsgs else erpMsgs
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = _networkMessages.value
    )

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _loadingStatusText = MutableStateFlow("جاري التحليل...")
    val loadingStatusText: StateFlow<String> = _loadingStatusText.asStateFlow()

    private val _usingOfflineFallback = MutableStateFlow(false)
    val usingOfflineFallback: StateFlow<Boolean> = _usingOfflineFallback.asStateFlow()

    private val _preferLocalOnlyMode = MutableStateFlow(false)
    val preferLocalOnlyMode: StateFlow<Boolean> = _preferLocalOnlyMode.asStateFlow()

    private val _offlineFallbackReason = MutableStateFlow<String?>(null)
    val offlineFallbackReason: StateFlow<String?> = _offlineFallbackReason.asStateFlow()

    private val _isSuperAdmin = MutableStateFlow(isCurrentUserSuperAdmin())
    val isSuperAdmin: StateFlow<Boolean> = _isSuperAdmin.asStateFlow()

    val pendingSyncCount: StateFlow<Int> = trainingRepository.observePendingSyncCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _isSyncingTraining = MutableStateFlow(false)
    val isSyncingTraining: StateFlow<Boolean> = _isSyncingTraining.asStateFlow()

    private val _feedbackNotice = MutableStateFlow<String?>(null)
    val feedbackNotice: StateFlow<String?> = _feedbackNotice.asStateFlow()

    private var lastNetworkPrompt: String? = null
    private var lastErpPrompt: String? = null
    private var activeNetworkQueryJob: Job? = null
    private var activeErpQueryJob: Job? = null
    private var activeNetworkPrompt: String? = null

    private fun resolveCurrentRouterProfile(): RouterConnectionProfile? {
        return routerProfilesRepository.activeProfile.value
            ?: routerProfilesRepository.profiles.value.firstOrNull { it.isActive }
            ?: routerProfilesRepository.profiles.value.firstOrNull { it.isDefault }
            ?: routerProfilesRepository.profiles.value.firstOrNull()
    }

    fun switchMode(mode: AssistantMode) {
        if (_isLoading.value) return
        _activeMode.value = mode
        if (mode == AssistantMode.NETWORK_COPILOT) {
            refreshLiveRouterContext(forceRefresh = false)
        }
    }

    fun refreshActiveRouter() {
        _activeRouterProfile.value = resolveCurrentRouterProfile()
    }

    fun refreshLiveRouterContext(forceRefresh: Boolean = false) {
        refreshActiveRouter()
        val profile = _activeRouterProfile.value
        if (profile == null || !profile.isConnectable) {
            _liveRouterContext.value = null
            return
        }
        viewModelScope.launch {
            _isFetchingRouterContext.value = true
            LiveRouterContextCollector.getOrFetchContext(profile, forceRefresh = forceRefresh)
                .onSuccess { snapshot -> _liveRouterContext.value = snapshot }
            _isFetchingRouterContext.value = false
        }
    }

    fun clearFeedbackNotice() {
        _feedbackNotice.value = null
    }

    fun clearChat() {
        if (_activeMode.value == AssistantMode.NETWORK_COPILOT) {
            activeNetworkQueryJob?.cancel()
            activeNetworkQueryJob = null
            activeNetworkPrompt = null
            _networkMessages.value = getInitialWelcomeMessages(AssistantMode.NETWORK_COPILOT)
            lastNetworkPrompt = null
        } else {
            activeErpQueryJob?.cancel()
            activeErpQueryJob = null
            _erpMessages.value = getInitialWelcomeMessages(AssistantMode.ERP_ACCOUNTING)
            lastErpPrompt = null
        }
        _isLoading.value = false
    }

    override fun onCleared() {
        activeNetworkQueryJob?.cancel()
        activeErpQueryJob?.cancel()
        super.onCleared()
    }

    fun sendMessage(promptText: String) {
        val prompt = promptText.trim()
        if (prompt.isBlank() || _isLoading.value) return

        val mode = _activeMode.value
        if (mode == AssistantMode.NETWORK_COPILOT) {
            sendNetworkMessage(prompt)
        } else {
            sendErpMessage(prompt)
        }
    }

    fun toggleLocalOnlyMode() {
        setLocalOnlyMode(!_preferLocalOnlyMode.value)
    }

    fun setLocalOnlyMode(enabled: Boolean) {
        _preferLocalOnlyMode.value = enabled
        if (!enabled) {
            _usingOfflineFallback.value = false
            _offlineFallbackReason.value = null
        }
    }

    /**
     * Immediately cancels an in-flight cloud AI request and delivers a fast local answer
     * grounded in the live RouterOS telemetry snapshot.
     */
    fun cancelCloudAndAnswerLocally() {
        val pendingPrompt = activeNetworkPrompt ?: lastNetworkPrompt
        activeNetworkQueryJob?.cancel()
        activeNetworkQueryJob = null
        activeNetworkPrompt = null
        if (!_isLoading.value && pendingPrompt.isNullOrBlank()) return

        _isLoading.value = false
        if (!pendingPrompt.isNullOrBlank() && _activeMode.value == AssistantMode.NETWORK_COPILOT) {
            val outcome = buildContextAwareLocalOutcome(pendingPrompt, _liveRouterContext.value, cancelledCloud = true)
            val assistantMessage = outcomeToChatMessage(outcome, pendingPrompt)
            _networkMessages.value = _networkMessages.value + assistantMessage
            maybeAutoExecuteReadOnly(assistantMessage)
        }
    }

    private fun sendNetworkMessage(prompt: String) {
        lastNetworkPrompt = prompt
        refreshActiveRouter()
        com.example.data.analytics.AnalyticsTracker.logAiCopilotUsed(getApplication())

        val userMessage = ChatMessage(
            role = MessageRole.USER,
            content = prompt,
            mode = AssistantMode.NETWORK_COPILOT
        )
        _networkMessages.value = _networkMessages.value + userMessage

        // 1. Local-First Fast-Path (< 5ms): deterministic RouterOS commands execute locally with ZERO cloud wait!
        val fastLocalOutcome = RouterOSCopilotEngine.parse(prompt)
        if (fastLocalOutcome is CopilotParseOutcome.CommandReady) {
            val assistantMessage = outcomeToChatMessage(fastLocalOutcome, prompt)
            _networkMessages.value = _networkMessages.value + assistantMessage
            _isLoading.value = false
            maybeAutoExecuteReadOnly(assistantMessage)
            return
        }

        // 2. Manual Local-Only Mode: respond instantaneously using live router telemetry without calling cloud
        if (_preferLocalOnlyMode.value) {
            val localOutcome = buildContextAwareLocalOutcome(prompt, _liveRouterContext.value, cancelledCloud = false)
            val assistantMessage = outcomeToChatMessage(localOutcome, prompt)
            _networkMessages.value = _networkMessages.value + assistantMessage
            _isLoading.value = false
            maybeAutoExecuteReadOnly(assistantMessage)
            return
        }

        // 3. Open-ended / complex engineering question -> Fast Firebase AI Logic with staged Lite fallback
        _isLoading.value = true
        _loadingStatusText.value = "جاري التحليل بالسحابة بسياق الراوتر..."
        activeNetworkPrompt = prompt

        activeNetworkQueryJob?.cancel()
        activeNetworkQueryJob = viewModelScope.launch {
            try {
                // Use cached live router context immediately (never block chat waiting on slow LAN/Firestore)
                val routerCtx = _liveRouterContext.value

                // Instant cached knowledge rules + non-blocking background refresh (max 2.5s)
                val curatedKnowledge = trainingRepository.getCachedKnowledgeRulesInstant()
                viewModelScope.launch {
                    runCatching { trainingRepository.fetchActiveKnowledgeRules() }
                }

                val recentTurns = _networkMessages.value.dropLast(1).takeLast(4).map { msg ->
                    if (msg.role == MessageRole.USER) AiChatTurn.User(msg.content) else AiChatTurn.Assistant(msg.content)
                }

                val cloudResult = networkAgent.resolveQueryWithStatus(
                    userPrompt = prompt,
                    history = recentTurns,
                    routerContext = routerCtx,
                    curatedKnowledge = curatedKnowledge,
                    onStatusUpdate = { status -> _loadingStatusText.value = status }
                )

                _isSuperAdmin.value = isCurrentUserSuperAdmin()

                val outcome = cloudResult.getOrElse { err ->
                    Log.w(TAG, "Cloud AI network agent failed, using local context-aware fallback: ${err.message}", err)
                    _usingOfflineFallback.value = true
                    _offlineFallbackReason.value = if (_isSuperAdmin.value) {
                        formatTechnicalCloudError(err)
                    } else null
                    buildContextAwareLocalOutcome(prompt, routerCtx, cancelledCloud = false)
                }

                if (cloudResult.isSuccess) {
                    _usingOfflineFallback.value = false
                    _offlineFallbackReason.value = null
                }

                val assistantMessage = outcomeToChatMessage(outcome, prompt)
                _networkMessages.value = _networkMessages.value + assistantMessage
                _isLoading.value = false
                activeNetworkPrompt = null
                maybeAutoExecuteReadOnly(assistantMessage)
            } catch (e: CancellationException) {
                _isLoading.value = false
                throw e
            } catch (e: Exception) {
                _networkMessages.value = _networkMessages.value + ChatMessage(
                    role = MessageRole.ASSISTANT,
                    content = "تعذر تحليل طلب الشبكة حالياً: ${e.localizedMessage ?: "خطأ غير متوقع"}",
                    status = MessageStatus.ERROR,
                    sourceQuery = prompt,
                    mode = AssistantMode.NETWORK_COPILOT
                )
                _isLoading.value = false
                activeNetworkPrompt = null
            }
        }
    }

    private fun outcomeToChatMessage(outcome: CopilotParseOutcome, sourcePrompt: String): ChatMessage {
        return when (outcome) {
            is CopilotParseOutcome.CommandReady -> ChatMessage(
                role = MessageRole.ASSISTANT,
                content = outcome.assistantSummaryArabic,
                commandCard = CopilotCommandCardState(plan = outcome.plan),
                sourceQuery = sourcePrompt,
                mode = AssistantMode.NETWORK_COPILOT
            )
            is CopilotParseOutcome.ClarificationOrHelp -> ChatMessage(
                role = MessageRole.ASSISTANT,
                content = outcome.messageArabic,
                suggestedPrompts = outcome.suggestedPrompts,
                sourceQuery = sourcePrompt,
                mode = AssistantMode.NETWORK_COPILOT
            )
        }
    }

    /**
     * Auto-executes strictly READ_ONLY inspection plans directly against the active LAN router
     * so users receive immediate results without an extra tap.
     * STANDARD_WRITE and SENSITIVE_DESTRUCTIVE plans NEVER auto-execute.
     */
    private fun maybeAutoExecuteReadOnly(message: ChatMessage) {
        val plan = message.commandCard?.plan ?: return
        if (plan.severity != CopilotCommandSeverity.READ_ONLY) return
        val profile = _activeRouterProfile.value
        if (profile != null && profile.host.isNotBlank()) {
            executeCommand(message.id)
        }
    }

    internal fun buildContextAwareLocalOutcome(
        prompt: String,
        routerCtx: LiveRouterContextSnapshot?,
        cancelledCloud: Boolean
    ): CopilotParseOutcome {
        val localParsed = RouterOSCopilotEngine.parse(prompt)
        if (localParsed is CopilotParseOutcome.CommandReady) return localParsed

        val intro = if (cancelledCloud) {
            "تم التحويل للرد المحلي الفوري بدون انتظار السحابة."
        } else if (_preferLocalOnlyMode.value) {
            "تعمل الآن على **الوضع المحلي الفوري** (بدون انتظار الإنترنت)."
        } else {
            "تعذر الوصول للذكاء السحابي حالياً، لكن المحرك المحلي للراوتر جاهز بالكامل."
        }

        val liveSummary = if (routerCtx != null) {
            val healthWord = if (routerCtx.isHighLoad) "⚠️ ضغط مرتفع" else "✅ مستقر"
            """

**قراءة الراوتر الحية الآن (${routerCtx.boardName}):**
* **الحالة:** $healthWord • **المعالج:** `${routerCtx.cpuLoadPercent}%` • **الذاكرة:** `${routerCtx.ramUsedPercent}%`
* **المتصلون النشطون:** `${routerCtx.activeHotspotUsers}` من أصل `${routerCtx.totalHotspotUsers}` • **مدة التشغيل:** `${routerCtx.uptime}`
            """.trimIndent()
        } else {
            ""
        }

        val body = """
$intro$liveSummary

يمكنك تنفيذ أي فحص أو إجراء فوري على الراوتر مباشرة بالأوامر التالية (تعمل محلياً خلال ثانية بدون إنترنت):
* `فحص حالة الراوتر` أو `فحص شامل للأعطال`
* `حالة الفيلانات وضغط الشبكة` أو `أكثر 5 سحباً للسرعة`
* `كم باقي رصيد في الكرت 123456` أو `أوقف الكرت 123456`
* `افتح موقع su.edu.ye مجاناً` أو `مين متصل على الماك AA:BB:CC:DD:EE:FF`
        """.trimIndent()

        return CopilotParseOutcome.ClarificationOrHelp(
            messageArabic = body,
            suggestedPrompts = listOf(
                "فحص حالة الراوتر",
                "حالة الفيلانات وضغط الشبكة",
                "أكثر 5 سحباً للسرعة",
                "فحص شامل للأعطال"
            )
        )
    }

    private fun sendErpMessage(prompt: String) {
        lastErpPrompt = prompt
        val userMessage = ChatMessage(
            role = MessageRole.USER,
            content = prompt,
            mode = AssistantMode.ERP_ACCOUNTING
        )
        _erpMessages.value = _erpMessages.value + userMessage
        _isLoading.value = true
        _loadingStatusText.value = "جاري فحص الدفتر المحاسبي (قراءة فقط)..."

        activeErpQueryJob?.cancel()
        activeErpQueryJob = viewModelScope.launch {
            try {
                val recentTurns = _erpMessages.value.dropLast(1).takeLast(6).map { msg ->
                    if (msg.role == MessageRole.USER) AiChatTurn.User(msg.content) else AiChatTurn.Assistant(msg.content)
                }

                val result = erpAssistant.askReadOnlyErp(
                    userPrompt = prompt,
                    history = recentTurns,
                    onToolProgress = { progressText -> _loadingStatusText.value = progressText }
                )

                val assistantMessage = result.fold(
                    onSuccess = { markdown ->
                        ChatMessage(
                            role = MessageRole.ASSISTANT,
                            content = markdown,
                            sourceQuery = prompt,
                            mode = AssistantMode.ERP_ACCOUNTING
                        )
                    },
                    onFailure = { err ->
                        ChatMessage(
                            role = MessageRole.ASSISTANT,
                            content = "تعذر تشغيل المساعد المحاسبي حالياً: ${err.localizedMessage ?: "تأكد من الاتصال بالإنترنت."}",
                            status = MessageStatus.ERROR,
                            sourceQuery = prompt,
                            mode = AssistantMode.ERP_ACCOUNTING
                        )
                    }
                )
                _erpMessages.value = _erpMessages.value + assistantMessage
                _isLoading.value = false
            } catch (e: CancellationException) {
                _isLoading.value = false
                throw e
            } catch (e: Exception) {
                _erpMessages.value = _erpMessages.value + ChatMessage(
                    role = MessageRole.ASSISTANT,
                    content = "حدث خطأ أثناء قراءة التقارير: ${e.localizedMessage ?: "خطأ غير متوقع"}",
                    status = MessageStatus.ERROR,
                    sourceQuery = prompt,
                    mode = AssistantMode.ERP_ACCOUNTING
                )
                _isLoading.value = false
            }
        }
    }

    fun executeCommand(messageId: String) {
        val targetMessage = _networkMessages.value.firstOrNull { it.id == messageId } ?: return
        val cardState = targetMessage.commandCard ?: return
        if (cardState.executionStatus == CommandExecutionStatus.EXECUTING) return

        refreshActiveRouter()
        val profile = _activeRouterProfile.value
        if (profile == null || !profile.isConnectable) {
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
                val result = commandExecutor(profile, cardState.plan)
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
                    if (cardState.plan.severity != CopilotCommandSeverity.READ_ONLY) {
                        LiveRouterContextCollector.invalidate(profile.id)
                        refreshLiveRouterContext(forceRefresh = true)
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

    fun submitMessageFeedback(
        message: ChatMessage,
        isPositive: Boolean,
        correctionText: String = "",
        expectedActionType: CopilotActionType? = null,
        category: String = "GENERAL"
    ) {
        if (message.role != MessageRole.ASSISTANT || message.sourceQuery.isNullOrBlank()) return
        val roleName = authManager.activeRole.value.name
        viewModelScope.launch {
            val res = trainingRepository.submitFeedback(
                mode = if (message.mode == AssistantMode.NETWORK_COPILOT) "NETWORK" else "ERP",
                rawQuery = message.sourceQuery,
                rawResponse = message.content,
                plannedActionType = message.commandCard?.plan?.actionType?.name,
                plannedPreview = message.commandCard?.plan?.previewCommand,
                isPositive = isPositive,
                correctionText = correctionText,
                expectedActionType = expectedActionType?.name,
                category = category,
                sourceRole = roleName
            )
            res.onSuccess {
                val ratingVal = if (isPositive) 1 else -1
                updateMessageFeedbackRating(message.mode, message.id, ratingVal)
                _feedbackNotice.value = if (isPositive) {
                    "تم حفظ تقييمك الإيجابي (منقّى أمنياً) محلياً."
                } else {
                    "تم حفظ التصحيح بعد إخفاء البيانات الحساسة؛ يمكنك مزامنته للمراجعة من الشريط العلوي."
                }
            }.onFailure { err ->
                _feedbackNotice.value = "تعذر حفظ التقييم: ${err.localizedMessage ?: "خطأ"}"
            }
        }
    }

    fun syncPendingTrainingBatch() {
        if (_isSyncingTraining.value) return
        viewModelScope.launch {
            _isSyncingTraining.value = true
            trainingRepository.syncPendingBatchToCloud()
                .onSuccess { count ->
                    _feedbackNotice.value = if (count > 0) {
                        "تمت مزامنة $count حالة تدريب منقاة إلى السحابة لمراجعة المسؤول."
                    } else {
                        "لا توجد حالات تدريب معلقة للمزامنة."
                    }
                }
                .onFailure { err ->
                    _feedbackNotice.value = err.localizedMessage ?: "تعذرت المزامنة السحابية حالياً."
                }
            _isSyncingTraining.value = false
        }
    }

    fun retryLastMessage() {
        val mode = _activeMode.value
        val prompt = if (mode == AssistantMode.NETWORK_COPILOT) lastNetworkPrompt else lastErpPrompt
        if (prompt.isNullOrBlank()) return
        val listFlow = if (mode == AssistantMode.NETWORK_COPILOT) _networkMessages else _erpMessages
        if (listFlow.value.isNotEmpty() && listFlow.value.last().status == MessageStatus.ERROR) {
            listFlow.value = listFlow.value.dropLast(1)
        }
        if (listFlow.value.isNotEmpty() && listFlow.value.last().role == MessageRole.USER) {
            listFlow.value = listFlow.value.dropLast(1)
        }
        sendMessage(prompt)
    }

    private fun updateMessageFeedbackRating(mode: AssistantMode, messageId: String, rating: Int) {
        val listFlow = if (mode == AssistantMode.NETWORK_COPILOT) _networkMessages else _erpMessages
        listFlow.value = listFlow.value.map { msg ->
            if (msg.id == messageId) msg.copy(feedbackRating = rating) else msg
        }
    }

    private fun updateCommandCard(
        messageId: String,
        transform: (CopilotCommandCardState) -> CopilotCommandCardState
    ) {
        _networkMessages.value = _networkMessages.value.map { msg ->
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

    private fun isCurrentUserSuperAdmin(): Boolean {
        val fbUser = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
        if (fbUser != null && fbUser.isEmailVerified && AdminAuthPolicy.isAdmin(fbUser.email)) {
            return true
        }
        return com.example.BuildConfig.DEBUG && AdminAuthPolicy.isAdmin(authManager.currentUser.value?.email)
    }

    internal fun formatTechnicalCloudError(err: Throwable): String {
        val cls = err::class.java.simpleName.ifBlank { "Exception" }
        val primary = err.localizedMessage?.trim().orEmpty()
        val causeMsg = err.cause?.localizedMessage?.trim()
            ?.takeIf { it.isNotBlank() && it != primary }
        val raw = buildString {
            append(cls)
            if (primary.isNotBlank()) append(": ").append(primary)
            if (!causeMsg.isNullOrBlank()) append(" | ").append(causeMsg)
        }
        val tag = when {
            raw.contains("AppCheck", ignoreCase = true) ||
                raw.contains("App Check", ignoreCase = true) ||
                raw.contains("403") -> "[AppCheck/403] "
            raw.contains("location", ignoreCase = true) ||
                raw.contains("region", ignoreCase = true) ||
                raw.contains("country", ignoreCase = true) ||
                raw.contains("geo", ignoreCase = true) -> "[Geo-blocked] "
            raw.contains("model", ignoreCase = true) ||
                raw.contains("404") ||
                raw.contains("not found", ignoreCase = true) -> "[Model error] "
            raw.contains("timeout", ignoreCase = true) ||
                raw.contains("timed out", ignoreCase = true) -> "[Timeout] "
            raw.contains("network", ignoreCase = true) ||
                raw.contains("UnknownHost", ignoreCase = true) ||
                raw.contains("Unable to resolve host", ignoreCase = true) -> "[Network] "
            else -> "[FirebaseAI] "
        }
        val extraHint = if (tag == "[AppCheck/403] ") {
            val provider = com.example.core.firebase.AppCheckDiagnostics.providerLabel
            if (com.example.BuildConfig.DEBUG) {
                val localSecret = com.example.core.firebase.AppCheckDiagnostics.readLocalDebugTokenHint(getApplication())
                if (!localSecret.isNullOrBlank()) {
                    " | [$provider] Debug Token: $localSecret (سجّله في Firebase App Check)"
                } else {
                    " | [$provider] شغّل التطبيق مع Debug Token مسجل في Firebase Console -> App Check"
                }
            } else {
                " | [$provider] تأكد من تفعيل Play Integrity في Firebase App Check ومطابقة SHA-256"
            }
        } else {
            ""
        }
        val limit = if (tag == "[AppCheck/403] ") 420 else 240
        return (tag + raw + extraHint).take(limit)
    }

    private fun getInitialWelcomeMessages(mode: AssistantMode): List<ChatMessage> {
        return when (mode) {
            AssistantMode.NETWORK_COPILOT -> listOf(
                ChatMessage(
                    role = MessageRole.ASSISTANT,
                    mode = AssistantMode.NETWORK_COPILOT,
                    content = """
                        أهلاً بك في **المهندس سام الذكي (RouterOS Copilot)**!

                        مدعوم بسياق الراوتر الحي و**Firebase AI Logic** (بدون الحاجة لأي مفتاح API) مع محرك محلي عند انقطاع الإنترنت:
                        * **الكروت:** `أوقف الإنترنت عن الكرت 123456` أو `كم باقي رصيد في الكرت 8899؟`
                        * **الفحص والأعطال:** `فحص شامل للأعطال` أو `أكثر 5 سحباً للسرعة` أو `فحص حالة الراوتر`
                        * **الفيلانات والأكسسات:** `حالة الفيلانات` أو `أكثر فيلان عليه ضغط` أو `كم متصل في فيلان 20؟`
                        * **المواقع المجانية:** `افتح موقع su.edu.ye مجاناً` أو `خلي موقع بنك الكريمي يفتح بدون كرت`
                        * **التحكم الحساس:** `احظر الماك ...` أو `أعد تشغيل الراوتر` (محمي ببوابة تأكيد أمان)
                    """.trimIndent(),
                    suggestedPrompts = listOf(
                        "فحص حالة الراوتر",
                        "حالة الفيلانات وضغط الشبكة",
                        "أكثر 5 سحباً للسرعة",
                        "فحص شامل للأعطال"
                    )
                )
            )
            AssistantMode.ERP_ACCOUNTING -> listOf(
                ChatMessage(
                    role = MessageRole.ASSISTANT,
                    mode = AssistantMode.ERP_ACCOUNTING,
                    content = """
                        أهلاً بك في **مساعد سامي المحاسبي (Sammi ERP)**!

                        يعمل هذا الوضع بصلاحية **قراءة فقط (Read-Only)** مباشرة على دفتر الأستاذ والتقارير المعتمدة بمعايير IFRS (بدون أي مفاتيح API):
                        * `كم صافي أرباح هذا الشهر؟`
                        * `اعرض التدفقات النقدية ورصيد الصندوق`
                        * `ملخص الأصول الثابتة والإهلاك`
                        * `حالة أجهزة الشبكة والأبراج`
                    """.trimIndent(),
                    suggestedPrompts = listOf(
                        "كم صافي أرباح هذا الشهر؟",
                        "اعرض التدفقات النقدية",
                        "ملخص الأصول الثابتة"
                    )
                )
            )
        }
    }

    companion object {
        private const val TAG = "AIAssistantViewModel"
    }
}
