package com.example.ui.terminal

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.auth.AppUserRole
import com.example.data.auth.AuthManager
import com.example.data.auth.RoleAccessPolicy
import com.example.data.network.MikrotikApiClient
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterProfilesRepository
import com.example.data.network.TerminalExecutionHandle
import com.example.domain.ai.RouterOsTerminalCommandHelper
import com.example.domain.network.RouterOsTerminalEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

sealed class TerminalConsoleEntry {
    abstract val id: String
    abstract val timestamp: String

    data class CommandEcho(
        override val id: String = UUID.randomUUID().toString(),
        override val timestamp: String = currentTimestamp(),
        val commandText: String,
        val apiPreview: String
    ) : TerminalConsoleEntry()

    data class TableOutput(
        override val id: String = UUID.randomUUID().toString(),
        override val timestamp: String = currentTimestamp(),
        val formattedText: String,
        val rowCount: Int,
        val isKeyValue: Boolean
    ) : TerminalConsoleEntry()

    data class StreamOutput(
        override val id: String = UUID.randomUUID().toString(),
        override val timestamp: String = currentTimestamp(),
        val lines: List<String>,
        val isRunning: Boolean
    ) : TerminalConsoleEntry()

    data class TrapError(
        override val id: String = UUID.randomUUID().toString(),
        override val timestamp: String = currentTimestamp(),
        val commandText: String,
        val errorMessage: String
    ) : TerminalConsoleEntry()

    data class InfoNotice(
        override val id: String = UUID.randomUUID().toString(),
        override val timestamp: String = currentTimestamp(),
        val message: String,
        val isWarning: Boolean = false
    ) : TerminalConsoleEntry()
}

data class PendingDestructiveConfirmation(
    val rawCommand: String,
    val parsed: RouterOsTerminalEngine.ParsedTerminalCommand,
    val assessment: RouterOsTerminalEngine.CommandRiskAssessment
)

data class RouterTerminalUiState(
    val activeRouter: RouterConnectionProfile? = null,
    val activeRole: AppUserRole = AppUserRole.NETWORK_OWNER,
    val isOwnerAuthorized: Boolean = false,
    val entries: List<TerminalConsoleEntry> = emptyList(),
    val inputCommand: String = "",
    val isRunningCommand: Boolean = false,
    val history: List<String> = emptyList(),
    val historyCursor: Int = -1,
    val pendingDestructive: PendingDestructiveConfirmation? = null,
    val isAssistantLoading: Boolean = false,
    val assistantBannerAr: String? = null,
    val assistantSourceBadge: String? = null
)

class RouterTerminalViewModel(application: Application) : AndroidViewModel(application) {

    private companion object {
        const val PREFS_NAME = "sam_router_terminal_prefs"
        const val KEY_HISTORY = "sanitized_command_history_v1"
        const val MAX_HISTORY_ITEMS = 50
        const val MAX_CONSOLE_ENTRIES = 120
        const val MAX_STREAM_LINES = 150
    }

    private val routerProfilesRepository = RouterProfilesRepository.getInstance(application)
    private val authManager = AuthManager(application)
    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(RouterTerminalUiState())
    val uiState: StateFlow<RouterTerminalUiState> = _uiState.asStateFlow()

    private var activeExecutionJob: Job? = null
    @Volatile
    private var activeExecutionHandle: TerminalExecutionHandle? = null

    init {
        val loadedHistory = loadSanitizedHistory()
        val currentRole = authManager.activeRole.value
        val activeProfile = resolveActiveRouterProfile()
        _uiState.value = RouterTerminalUiState(
            activeRouter = activeProfile,
            activeRole = currentRole,
            isOwnerAuthorized = RoleAccessPolicy.canAccessRouterOsTerminal(currentRole),
            entries = buildWelcomeEntries(activeProfile),
            history = loadedHistory
        )

        viewModelScope.launch {
            authManager.activeRole.collect { role ->
                val authorized = RoleAccessPolicy.canAccessRouterOsTerminal(role)
                if (!authorized) {
                    cancelRunningCommand()
                }
                _uiState.update { state ->
                    state.copy(
                        activeRole = role,
                        isOwnerAuthorized = authorized,
                        pendingDestructive = if (authorized) state.pendingDestructive else null
                    )
                }
            }
        }

        viewModelScope.launch {
            routerProfilesRepository.activeProfile.collect { profile ->
                val resolved = profile ?: resolveActiveRouterProfile()
                _uiState.update { it.copy(activeRouter = resolved) }
            }
        }
    }

    fun refreshSession() {
        val role = authManager.activeRole.value
        val profile = resolveActiveRouterProfile()
        _uiState.update {
            it.copy(
                activeRole = role,
                isOwnerAuthorized = RoleAccessPolicy.canAccessRouterOsTerminal(role),
                activeRouter = profile
            )
        }
    }

    fun onInputChanged(newText: String) {
        _uiState.update {
            it.copy(
                inputCommand = newText,
                historyCursor = -1
            )
        }
    }

    fun insertShortcutToken(token: String) {
        _uiState.update { state ->
            val current = state.inputCommand
            val next = when (token) {
                "/", "=", "\"" -> current + token
                "where", "print" -> {
                    val needsSpace = current.isNotEmpty() && !current.last().isWhitespace()
                    if (needsSpace) "$current $token " else "$current$token "
                }
                else -> current + token
            }
            state.copy(inputCommand = next, historyCursor = -1)
        }
    }

    /**
     * Populates the input bar with a ready snippet for owner review/editing — NEVER auto-executes.
     */
    fun applySnippet(command: String) {
        _uiState.update {
            it.copy(
                inputCommand = command,
                historyCursor = -1,
                assistantBannerAr = null,
                assistantSourceBadge = null
            )
        }
    }

    fun navigateHistoryUp() {
        val state = _uiState.value
        if (state.history.isEmpty()) return
        val nextCursor = (state.historyCursor + 1).coerceAtMost(state.history.lastIndex)
        _uiState.update {
            it.copy(
                historyCursor = nextCursor,
                inputCommand = state.history[nextCursor]
            )
        }
    }

    fun navigateHistoryDown() {
        val state = _uiState.value
        if (state.history.isEmpty() || state.historyCursor < 0) return
        val nextCursor = state.historyCursor - 1
        _uiState.update {
            it.copy(
                historyCursor = nextCursor,
                inputCommand = if (nextCursor >= 0) state.history[nextCursor] else ""
            )
        }
    }

    fun submitCommand() {
        val state = _uiState.value
        if (!state.isOwnerAuthorized) {
            appendEntry(
                TerminalConsoleEntry.InfoNotice(
                    message = "غير مصرح: هذه الشاشة مخصصة لمالك الشبكة فقط.",
                    isWarning = true
                )
            )
            return
        }
        if (state.isRunningCommand) {
            appendEntry(
                TerminalConsoleEntry.InfoNotice(
                    message = "يوجد أمر قيد التنفيذ حالياً. اضغط Ctrl+C لإيقافه قبل إرسال أمر جديد.",
                    isWarning = true
                )
            )
            return
        }

        val rawCommand = state.inputCommand.trim()
        if (rawCommand.isBlank()) return

        // Built-in local convenience commands
        if (rawCommand.equals("clear", ignoreCase = true) || rawCommand.equals("cls", ignoreCase = true)) {
            clearConsole()
            _uiState.update { it.copy(inputCommand = "", historyCursor = -1) }
            return
        }

        val parseResult = RouterOsTerminalEngine.parseCliToApi(rawCommand)
        val parsed = parseResult.getOrElse { err ->
            appendEntry(
                TerminalConsoleEntry.TrapError(
                    commandText = RouterOsTerminalEngine.sanitizeCommandForHistory(rawCommand),
                    errorMessage = err.message ?: "صيغة الأمر غير صالحة."
                )
            )
            return
        }

        val risk = RouterOsTerminalEngine.assessCommandRisk(rawCommand, parsed)
        if (risk.requiresExplicitConfirmation) {
            _uiState.update {
                it.copy(
                    pendingDestructive = PendingDestructiveConfirmation(
                        rawCommand = rawCommand,
                        parsed = parsed,
                        assessment = risk
                    )
                )
            }
            return
        }

        executeParsedCommand(rawCommand, parsed)
    }

    fun confirmDestructiveAndExecute(typedConfirmation: String): Boolean {
        val pending = _uiState.value.pendingDestructive ?: return false
        if (!_uiState.value.isOwnerAuthorized) {
            dismissDestructiveDialog()
            return false
        }
        if (typedConfirmation.trim() != RouterOsTerminalEngine.DESTRUCTIVE_CONFIRMATION_WORD) {
            return false
        }
        _uiState.update { it.copy(pendingDestructive = null) }
        executeParsedCommand(pending.rawCommand, pending.parsed)
        return true
    }

    fun dismissDestructiveDialog() {
        _uiState.update { it.copy(pendingDestructive = null) }
    }

    fun cancelRunningCommand() {
        val handle = activeExecutionHandle
        if (handle != null) {
            handle.cancel()
            appendEntry(
                TerminalConsoleEntry.InfoNotice(
                    message = "^C — تم إرسال أمر الإيقاف (!cancel) إلى الراوتر...",
                    isWarning = true
                )
            )
        } else {
            activeExecutionJob?.cancel()
            _uiState.update { it.copy(isRunningCommand = false) }
        }
    }

    /**
     * Hybrid Command Assistant: translates Arabic intent into a RouterOS CLI command
     * and places it into the input bar ONLY (NEVER auto-executes).
     */
    fun requestCommandAssistant(arabicQuery: String) {
        val trimmed = arabicQuery.trim()
        if (trimmed.isBlank() || !_uiState.value.isOwnerAuthorized) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isAssistantLoading = true,
                    assistantBannerAr = null,
                    assistantSourceBadge = null
                )
            }
            val suggestion = RouterOsTerminalCommandHelper.suggestCommand(trimmed)
            val badge = if (suggestion.fromCloud) {
                "سام الذكي (${suggestion.modelUsed ?: "gemini-3.8-flash"})"
            } else {
                "محرك الأوامر المحلي الفوري"
            }
            _uiState.update {
                it.copy(
                    isAssistantLoading = false,
                    inputCommand = suggestion.command,
                    historyCursor = -1,
                    assistantBannerAr = suggestion.explanationAr,
                    assistantSourceBadge = badge
                )
            }
        }
    }

    fun dismissAssistantBanner() {
        _uiState.update { it.copy(assistantBannerAr = null, assistantSourceBadge = null) }
    }

    fun clearConsole() {
        val profile = _uiState.value.activeRouter
        _uiState.update {
            it.copy(entries = buildWelcomeEntries(profile))
        }
    }

    fun buildSanitizedSamAiErrorPrompt(command: String, errorText: String): String {
        return RouterOsTerminalEngine.buildSanitizedErrorAnalysisPrompt(command, errorText)
    }

    private fun executeParsedCommand(
        rawCommand: String,
        parsed: RouterOsTerminalEngine.ParsedTerminalCommand
    ) {
        val profile = _uiState.value.activeRouter ?: resolveActiveRouterProfile()
        if (profile == null || profile.host.isBlank()) {
            appendEntry(
                TerminalConsoleEntry.TrapError(
                    commandText = RouterOsTerminalEngine.sanitizeCommandForHistory(rawCommand),
                    errorMessage = "لا يوجد راوتر نشط متصل حالياً. سجّل الدخول إلى الراوتر أولاً من بوابة الراوترات."
                )
            )
            return
        }

        val sanitizedDisplayCmd = RouterOsTerminalEngine.sanitizeCommandForHistory(rawCommand)
        val sanitizedApiPreview = RouterOsTerminalEngine.sanitizeCommandForHistory(
            parsed.apiWords.joinToString(" ")
        )
        recordSanitizedHistory(sanitizedDisplayCmd)

        _uiState.update {
            it.copy(
                inputCommand = "",
                historyCursor = -1,
                isRunningCommand = true,
                assistantBannerAr = null,
                assistantSourceBadge = null
            )
        }

        appendEntry(
            TerminalConsoleEntry.CommandEcho(
                commandText = sanitizedDisplayCmd,
                apiPreview = sanitizedApiPreview
            )
        )

        val streamEntryId = if (parsed.isContinuousCommand || parsed.apiPath == "/ping") {
            val entry = TerminalConsoleEntry.StreamOutput(lines = emptyList(), isRunning = true)
            appendEntry(entry)
            entry.id
        } else {
            null
        }

        val client = MikrotikApiClient(
            host = profile.host,
            apiPort = profile.apiPort,
            username = profile.username,
            password = profile.password
        )

        activeExecutionJob = viewModelScope.launch {
            try {
                val result = client.executeTerminalCommandStreaming(
                    parsed = parsed,
                    onHandleReady = { handle -> activeExecutionHandle = handle },
                    onRow = { row ->
                        if (streamEntryId != null) {
                            val line = RouterOsTerminalEngine.formatStreamRow(row)
                            if (line.isNotBlank()) {
                                appendLineToStreamEntry(streamEntryId, line)
                            }
                        }
                    },
                    onTrap = { trapMsg ->
                        appendEntry(
                            TerminalConsoleEntry.TrapError(
                                commandText = sanitizedDisplayCmd,
                                errorMessage = trapMsg
                            )
                        )
                    },
                    onInfo = { infoMsg ->
                        appendEntry(TerminalConsoleEntry.InfoNotice(message = infoMsg))
                    }
                )

                if (streamEntryId != null) {
                    markStreamCompleted(streamEntryId)
                }

                result.onSuccess { summary ->
                    if (summary.wasCancelled) {
                        appendEntry(
                            TerminalConsoleEntry.InfoNotice(
                                message = "تم إيقاف الأمر بنجاح (!cancel).",
                                isWarning = true
                            )
                        )
                    } else if (streamEntryId == null && summary.trapError == null) {
                        if (summary.rows.isNotEmpty()) {
                            val formatted = RouterOsTerminalEngine.formatMonospaceOutput(summary.rows)
                            appendEntry(
                                TerminalConsoleEntry.TableOutput(
                                    formattedText = formatted.text,
                                    rowCount = formatted.rowCount,
                                    isKeyValue = formatted.isKeyValue
                                )
                            )
                        } else if (!parsed.requiresIdResolution && parsed.actionVerb == "print") {
                            appendEntry(
                                TerminalConsoleEntry.InfoNotice(
                                    message = "(لا توجد نتائج مطابقة — 0 صفوف)"
                                )
                            )
                        } else if (!parsed.requiresIdResolution && parsed.actionVerb != "print") {
                            appendEntry(
                                TerminalConsoleEntry.InfoNotice(
                                    message = "تم تنفيذ الأمر (${parsed.apiPath}) بنجاح."
                                )
                            )
                        }
                    }
                }.onFailure { err ->
                    appendEntry(
                        TerminalConsoleEntry.TrapError(
                            commandText = sanitizedDisplayCmd,
                            errorMessage = err.message ?: "تعذر الاتصال بالراوتر عبر RouterOS API."
                        )
                    )
                }
            } finally {
                activeExecutionHandle = null
                _uiState.update { it.copy(isRunningCommand = false) }
            }
        }
    }

    private fun appendEntry(entry: TerminalConsoleEntry) {
        _uiState.update { state ->
            val updated = (state.entries + entry).takeLast(MAX_CONSOLE_ENTRIES)
            state.copy(entries = updated)
        }
    }

    private fun appendLineToStreamEntry(entryId: String, line: String) {
        _uiState.update { state ->
            val updated = state.entries.map { item ->
                if (item is TerminalConsoleEntry.StreamOutput && item.id == entryId) {
                    item.copy(lines = (item.lines + line).takeLast(MAX_STREAM_LINES))
                } else {
                    item
                }
            }
            state.copy(entries = updated)
        }
    }

    private fun markStreamCompleted(entryId: String) {
        _uiState.update { state ->
            val updated = state.entries.map { item ->
                if (item is TerminalConsoleEntry.StreamOutput && item.id == entryId) {
                    item.copy(isRunning = false)
                } else {
                    item
                }
            }
            state.copy(entries = updated)
        }
    }

    private fun recordSanitizedHistory(sanitizedCommand: String) {
        if (sanitizedCommand.isBlank()) return
        val current = _uiState.value.history.toMutableList()
        current.remove(sanitizedCommand)
        current.add(0, sanitizedCommand)
        val trimmed = current.take(MAX_HISTORY_ITEMS)
        _uiState.update { it.copy(history = trimmed) }
        saveSanitizedHistory(trimmed)
    }

    private fun loadSanitizedHistory(): List<String> {
        val raw = prefs.getString(KEY_HISTORY, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val item = RouterOsTerminalEngine.sanitizeCommandForHistory(arr.optString(i, ""))
                    if (item.isNotBlank()) add(item)
                }
            }.take(MAX_HISTORY_ITEMS)
        }.getOrDefault(emptyList())
    }

    private fun saveSanitizedHistory(items: List<String>) {
        val arr = JSONArray()
        items.take(MAX_HISTORY_ITEMS).forEach { cmd ->
            arr.put(RouterOsTerminalEngine.sanitizeCommandForHistory(cmd))
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    private fun resolveActiveRouterProfile(): RouterConnectionProfile? {
        return routerProfilesRepository.activeProfile.value
            ?: routerProfilesRepository.profiles.value.firstOrNull { it.isActive }
            ?: routerProfilesRepository.profiles.value.firstOrNull { it.isDefault }
            ?: routerProfilesRepository.profiles.value.firstOrNull()
    }

    private fun buildWelcomeEntries(profile: RouterConnectionProfile?): List<TerminalConsoleEntry> {
        val routerLine = if (profile != null && profile.host.isNotBlank()) {
            "متصل بالراوتر: ${profile.name.ifBlank { profile.host }} (${profile.host}:${profile.apiPort})"
        } else {
            "لم يتم تحديد راوتر نشط بعد — افتح بوابة الراوترات لتحديد الاتصال."
        }
        return listOf(
            TerminalConsoleEntry.InfoNotice(
                message = "SamMikrotik RouterOS API Terminal (لمالك الشبكة فقط)\n$routerLine\nاكتب أمراً مثل /system resource print أو اختر من الأوامر السريعة أو مساعد الأوامر."
            )
        )
    }

    override fun onCleared() {
        activeExecutionHandle?.cancel()
        activeExecutionJob?.cancel()
        super.onCleared()
    }
}

private fun currentTimestamp(): String {
    return SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
}
