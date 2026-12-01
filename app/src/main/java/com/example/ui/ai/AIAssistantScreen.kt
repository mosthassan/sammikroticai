package com.example.ui.ai

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.domain.ai.CopilotCommandSeverity
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.SamAccentCyan
import com.example.ui.theme.SamAccentGreen
import com.example.ui.theme.SamPrimaryBlue
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AIAssistantScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialMode: AssistantMode? = null,
    initialPrompt: String? = null,
    onInitialPromptConsumed: () -> Unit = {},
    viewModel: AIAssistantViewModel = viewModel()
) {
    BackHandler { onNavigateBack() }

    val activeMode by viewModel.activeMode.collectAsState()
    val messages by viewModel.messages.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val loadingStatusText by viewModel.loadingStatusText.collectAsState()
    val activeRouter by viewModel.activeRouterProfile.collectAsState()
    val liveRouterContext by viewModel.liveRouterContext.collectAsState()
    val isFetchingRouterContext by viewModel.isFetchingRouterContext.collectAsState()
    val usingOfflineFallback by viewModel.usingOfflineFallback.collectAsState()
    val preferLocalOnlyMode by viewModel.preferLocalOnlyMode.collectAsState()
    val offlineFallbackReason by viewModel.offlineFallbackReason.collectAsState()
    val isSuperAdmin by viewModel.isSuperAdmin.collectAsState()
    val pendingSyncCount by viewModel.pendingSyncCount.collectAsState()
    val isSyncingTraining by viewModel.isSyncingTraining.collectAsState()
    val feedbackNotice by viewModel.feedbackNotice.collectAsState()

    var inputPrompt by rememberSaveable { mutableStateOf("") }
    var showClearChatDialog by rememberSaveable { mutableStateOf(false) }
    var pendingSensitiveConfirmMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var correctionTargetMessage by remember { mutableStateOf<ChatMessage?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0
    val lastExecutionStatus = messages.lastOrNull()?.commandCard?.executionStatus

    LaunchedEffect(Unit) {
        viewModel.refreshLiveRouterContext(forceRefresh = false)
    }

    LaunchedEffect(initialMode, initialPrompt) {
        val prompt = initialPrompt?.trim()
        if (!prompt.isNullOrBlank()) {
            viewModel.switchMode(AssistantMode.NETWORK_COPILOT)
            viewModel.sendMessage(prompt)
            onInitialPromptConsumed()
        } else if (initialMode != null) {
            viewModel.switchMode(initialMode)
        }
    }

    LaunchedEffect(feedbackNotice) {
        val note = feedbackNotice
        if (!note.isNullOrBlank()) {
            snackbarHostState.showSnackbar(note)
            viewModel.clearFeedbackNotice()
        }
    }

    LaunchedEffect(messages.size, isLoading, lastExecutionStatus, isImeVisible, activeMode) {
        if (messages.isNotEmpty()) {
            val targetIndex = if (isLoading) messages.size else messages.size - 1
            listState.animateScrollToItem(targetIndex.coerceAtMost(messages.size - if (isLoading) 0 else 1))
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val accentColor = if (activeMode == AssistantMode.NETWORK_COPILOT) SamAccentCyan else SamAccentGreen
                                Surface(
                                    shape = CircleShape,
                                    color = accentColor.copy(alpha = 0.16f),
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (activeMode == AssistantMode.NETWORK_COPILOT) Icons.Default.AutoAwesome else Icons.Default.AccountBalance,
                                            contentDescription = null,
                                            tint = accentColor,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = if (activeMode == AssistantMode.NETWORK_COPILOT) "مهندس سام الذكي" else "مساعد سامي المحاسبي",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = if (activeMode == AssistantMode.NETWORK_COPILOT) Icons.Default.Router else Icons.Default.AccountBalance,
                                            contentDescription = null,
                                            tint = if (activeMode == AssistantMode.NETWORK_COPILOT) {
                                                if (activeRouter != null && activeRouter?.host?.isNotBlank() == true) SamAccentGreen
                                                else MaterialTheme.colorScheme.onSurfaceVariant
                                            } else SamAccentGreen,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (activeMode == AssistantMode.NETWORK_COPILOT) {
                                                activeRouter?.let { profile ->
                                                    if (profile.name.isNotBlank() && profile.name != profile.host) {
                                                        "الراوتر النشط: ${profile.name} (${profile.host})"
                                                    } else {
                                                        "الراوتر النشط: ${profile.host}:${profile.apiPort}"
                                                    }
                                                } ?: "Firebase AI Logic • بدون مفاتيح API"
                                            } else {
                                                "وضع قراءة فقط (IFRS) • بدون مفاتيح API"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = accentColor,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = onNavigateBack,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("ai_assistant_back_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "رجوع"
                                )
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { showClearChatDialog = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("ai_assistant_clear_chat_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = "مسح المحادثة"
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )

                    // Mode Switcher Bar (Network Copilot <-> Read-Only ERP)
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = activeMode == AssistantMode.NETWORK_COPILOT,
                                onClick = { viewModel.switchMode(AssistantMode.NETWORK_COPILOT) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Router,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = {
                                    Text("مهندس الشبكة (RouterOS)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 42.dp)
                                    .testTag("ai_mode_network_btn")
                            )
                            FilterChip(
                                selected = activeMode == AssistantMode.ERP_ACCOUNTING,
                                onClick = { viewModel.switchMode(AssistantMode.ERP_ACCOUNTING) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.AccountBalance,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = {
                                    Text("المحاسبة (قراءة فقط)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 42.dp)
                                    .testTag("ai_mode_erp_btn")
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                }
            },
            bottomBar = {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .imePadding()
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        val quickPrompts = if (activeMode == AssistantMode.NETWORK_COPILOT) {
                            listOf(
                                Triple("أكثر 5 سحباً للسرعة", "copilot_quick_chip_top_consumers", true),
                                Triple("فحص حالة الراوتر", "copilot_quick_chip_router_health", true),
                                Triple("فحص شامل للأعطال", "copilot_quick_chip_full_audit", true),
                                Triple("فتح موقع مجاناً", "copilot_quick_chip_walled_garden", false),
                                Triple("إيقاف كرت محدد", "copilot_quick_chip_disable_voucher", false)
                            )
                        } else {
                            listOf(
                                Triple("كم صافي أرباح هذا الشهر؟", "erp_quick_chip_profit", true),
                                Triple("اعرض التدفقات النقدية", "erp_quick_chip_cashflow", true),
                                Triple("ملخص الأصول الثابتة", "erp_quick_chip_assets", true),
                                Triple("حالة أجهزة الشبكة", "erp_quick_chip_devices", true)
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            quickPrompts.forEach { (label, tag, sendImmediately) ->
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        if (sendImmediately) {
                                            viewModel.sendMessage(label)
                                        } else {
                                            inputPrompt = when (label) {
                                                "فتح موقع مجاناً" -> "افتح موقع su.edu.ye مجاناً"
                                                "إيقاف كرت محدد" -> "أوقف الإنترنت عن الكرت "
                                                else -> label
                                            }
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = label,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                        labelColor = MaterialTheme.colorScheme.onSurface
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = false,
                                        borderColor = (if (activeMode == AssistantMode.NETWORK_COPILOT) SamAccentCyan else SamAccentGreen).copy(alpha = 0.35f)
                                    ),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier
                                        .heightIn(min = 40.dp)
                                        .testTag(tag)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val activeAccent = if (activeMode == AssistantMode.NETWORK_COPILOT) SamAccentCyan else SamAccentGreen
                            OutlinedTextField(
                                value = inputPrompt,
                                onValueChange = { inputPrompt = it },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("ai_assistant_input_field"),
                                placeholder = {
                                    Text(
                                        text = if (activeMode == AssistantMode.NETWORK_COPILOT) {
                                            "اكتب طلبك للميكروتك بالعربية (كرت، موقع، ماك، فحص)..."
                                        } else {
                                            "اسأل عن الأرباح، الصندوق، كشف حساب عميل، أو الأصول..."
                                        },
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                    )
                                },
                                shape = RoundedCornerShape(24.dp),
                                maxLines = 4,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = activeAccent,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                                )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = CircleShape,
                                color = if (inputPrompt.isNotBlank() && !isLoading) {
                                    activeAccent
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        if (inputPrompt.isNotBlank() && !isLoading) {
                                            val prompt = inputPrompt
                                            inputPrompt = ""
                                            viewModel.sendMessage(prompt)
                                        }
                                    },
                                    enabled = inputPrompt.isNotBlank() && !isLoading,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("ai_assistant_send_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Send,
                                        contentDescription = "إرسال",
                                        tint = if (inputPrompt.isNotBlank() && !isLoading) {
                                            Color.White
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (activeMode == AssistantMode.NETWORK_COPILOT) {
                    LiveRouterContextBanner(
                        snapshot = liveRouterContext,
                        isFetching = isFetchingRouterContext,
                        usingOfflineFallback = usingOfflineFallback,
                        pendingSyncCount = pendingSyncCount,
                        isSyncingTraining = isSyncingTraining,
                        onRefreshContext = { viewModel.refreshLiveRouterContext(forceRefresh = true) },
                        onSyncTrainingBatch = { viewModel.syncPendingTrainingBatch() },
                        offlineFallbackError = offlineFallbackReason,
                        showTechnicalError = isSuperAdmin,
                        preferLocalOnlyMode = preferLocalOnlyMode,
                        onToggleLocalOnlyMode = { viewModel.toggleLocalOnlyMode() },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(messages, key = { it.id }) { message ->
                        ChatMessageItem(
                            message = message,
                            onExecuteCommand = {
                                if (message.commandCard?.plan?.severity == CopilotCommandSeverity.SENSITIVE_DESTRUCTIVE) {
                                    pendingSensitiveConfirmMessage = message
                                } else {
                                    viewModel.executeCommand(message.id)
                                }
                            },
                            onUseSuggestedPrompt = { prompt -> viewModel.sendMessage(prompt) },
                            onRetry = { viewModel.retryLastMessage() },
                            onThumbsUp = { viewModel.submitMessageFeedback(message, isPositive = true) },
                            onCorrectResponse = { correctionTargetMessage = message }
                        )
                    }

                    if (isLoading) {
                        item {
                            ActiveLoadingIndicator(
                                statusText = loadingStatusText,
                                onSwitchToLocalNow = if (activeMode == AssistantMode.NETWORK_COPILOT) {
                                    { viewModel.cancelCloudAndAnswerLocally() }
                                } else null
                            )
                        }
                    }
                }
            }
        }

        if (showClearChatDialog) {
            AlertDialog(
                onDismissRequest = { showClearChatDialog = false },
                title = { Text("مسح سجل المحادثة", fontWeight = FontWeight.Bold) },
                text = { Text("هل ترغب في مسح محادثة الوضع الحالي والبدء بجلسة جديدة؟") },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.clearChat()
                            showClearChatDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed)
                    ) {
                        Text("مسح", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showClearChatDialog = false }) {
                        Text("إلغاء")
                    }
                }
            )
        }

        pendingSensitiveConfirmMessage?.let { msg ->
            msg.commandCard?.plan?.let { sensitivePlan ->
                SensitiveCommandConfirmDialog(
                    plan = sensitivePlan,
                    onDismiss = { pendingSensitiveConfirmMessage = null },
                    onConfirmExecute = {
                        pendingSensitiveConfirmMessage = null
                        viewModel.executeCommand(msg.id)
                    }
                )
            }
        }

        correctionTargetMessage?.let { msg ->
            AiCorrectionFeedbackDialog(
                targetMessage = msg,
                onDismiss = { correctionTargetMessage = null },
                onSubmitCorrection = { correctionText, actionType, category ->
                    correctionTargetMessage = null
                    viewModel.submitMessageFeedback(
                        message = msg,
                        isPositive = false,
                        correctionText = correctionText,
                        expectedActionType = actionType,
                        category = category
                    )
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatMessageItem(
    message: ChatMessage,
    onExecuteCommand: () -> Unit,
    onUseSuggestedPrompt: (String) -> Unit,
    onRetry: () -> Unit,
    onThumbsUp: () -> Unit,
    onCorrectResponse: () -> Unit
) {
    val isUser = message.role == MessageRole.USER

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.Start else Arrangement.End
    ) {
        if (!isUser) {
            Surface(
                shape = CircleShape,
                color = SamAccentCyan.copy(alpha = 0.14f),
                modifier = Modifier
                    .size(34.dp)
                    .padding(top = 4.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = SamAccentCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
        }

        Column(
            modifier = Modifier.widthIn(max = 360.dp),
            horizontalAlignment = if (isUser) Alignment.Start else Alignment.End
        ) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 16.dp,
                    topEnd = 16.dp,
                    bottomStart = if (isUser) 4.dp else 16.dp,
                    bottomEnd = if (isUser) 16.dp else 4.dp
                ),
                color = when {
                    isUser -> SamPrimaryBlue
                    message.status == MessageStatus.ERROR -> MaterialTheme.colorScheme.errorContainer
                    else -> MaterialTheme.colorScheme.surface
                },
                border = if (!isUser && message.status != MessageStatus.ERROR) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                } else null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isUser) {
                        Text(
                            text = message.content,
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                    } else {
                        MarkdownFormattedText(markdown = message.content)

                        message.commandCard?.let { cardState ->
                            CopilotCommandPreviewCard(
                                messageId = message.id,
                                cardState = cardState,
                                onExecute = onExecuteCommand
                            )
                        }

                        if (message.suggestedPrompts.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                message.suggestedPrompts.forEach { suggestion ->
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = SamAccentCyan.copy(alpha = 0.12f),
                                        border = BorderStroke(1.dp, SamAccentCyan.copy(alpha = 0.35f)),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { onUseSuggestedPrompt(suggestion) }
                                    ) {
                                        Text(
                                            text = suggestion,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = SamAccentCyan,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (!isUser && !message.sourceQuery.isNullOrBlank() && message.status == MessageStatus.SENT) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                modifier = Modifier.padding(top = 2.dp)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val ratedUp = message.feedbackRating == 1
                                val ratedDown = message.feedbackRating == -1
                                TextButton(
                                    onClick = onThumbsUp,
                                    enabled = message.feedbackRating == null,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .heightIn(min = 36.dp)
                                        .testTag("ai_feedback_up_${message.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ThumbUp,
                                        contentDescription = "تقييم إيجابي",
                                        tint = if (ratedUp) SamAccentGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (ratedUp) "مفيد ✓" else "مفيد",
                                        fontSize = 11.sp,
                                        color = if (ratedUp) SamAccentGreen else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(
                                    onClick = onCorrectResponse,
                                    enabled = message.feedbackRating == null,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .heightIn(min = 36.dp)
                                        .testTag("ai_feedback_correct_${message.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "تصحيح وتدريب",
                                        tint = if (ratedDown) SamAccentCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (ratedDown) "تم التصحيح ✓" else "تصحيح وتدريب",
                                        fontSize = 11.sp,
                                        color = if (ratedDown) SamAccentCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (message.status == MessageStatus.ERROR) {
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onRetry,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("ai_assistant_retry_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("إعادة المحاولة", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun CopilotCommandPreviewCard(
    messageId: String,
    cardState: CopilotCommandCardState,
    onExecute: () -> Unit
) {
    val plan = cardState.plan
    val clipboardManager = LocalClipboardManager.current
    var copiedFeedback by remember { mutableStateOf(false) }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1_800)
            copiedFeedback = false
        }
    }

    val isSensitive = plan.severity == CopilotCommandSeverity.SENSITIVE_DESTRUCTIVE
    val isSuccess = cardState.executionStatus == CommandExecutionStatus.SUCCESS
    val isExecuting = cardState.executionStatus == CommandExecutionStatus.EXECUTING
    val isError = cardState.executionStatus == CommandExecutionStatus.ERROR

    val cardBorderColor = when {
        isSuccess -> SamAccentGreen.copy(alpha = 0.7f)
        isSensitive -> SemanticExpenseRed.copy(alpha = 0.65f)
        else -> SamAccentCyan.copy(alpha = 0.45f)
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        ),
        border = BorderStroke(1.dp, cardBorderColor),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("copilot_command_card_$messageId")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Card Header + Severity Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Terminal,
                        contentDescription = null,
                        tint = if (isSensitive) SemanticExpenseRed else SamAccentCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = plan.titleArabic,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                val badgeColor = when {
                    isSuccess -> SamAccentGreen
                    isSensitive -> SemanticExpenseRed
                    plan.severity == CopilotCommandSeverity.READ_ONLY -> SamAccentCyan
                    else -> SamPrimaryBlue
                }
                val badgeText = when {
                    isSuccess -> "تم التنفيذ بنجاح ✓"
                    isSensitive -> "أمر حساس"
                    plan.severity == CopilotCommandSeverity.READ_ONLY -> "فحص وقراءة"
                    else -> "تعديل بالراوتر"
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Arabic Explanation
            Text(
                text = plan.explanationArabic,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Red Sensitivity Warning Banner
            if (isSensitive && !plan.warningMessageArabic.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SemanticExpenseRed.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("copilot_sensitive_warning_$messageId")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "تحذير حساس",
                            tint = SemanticExpenseRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = plan.warningMessageArabic,
                            style = MaterialTheme.typography.labelMedium,
                            color = SemanticExpenseRed,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Monospace Command Preview Box (forced LTR for RouterOS commands)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF0B1220),
                    border = BorderStroke(1.dp, Color(0xFF283548)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            text = plan.previewCommand,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = Color(0xFF38BDF8),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            // Action Buttons: Green Execute + Secondary Copy
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val executeButtonColor = when {
                    isSuccess -> SamAccentGreen.copy(alpha = 0.85f)
                    isSensitive -> SemanticExpenseRed
                    else -> SemanticIncomeGreen
                }

                Button(
                    onClick = onExecute,
                    enabled = !isExecuting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = executeButtonColor,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .heightIn(min = 48.dp)
                        .testTag("copilot_execute_btn_$messageId")
                ) {
                    if (isExecuting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (plan.severity == CopilotCommandSeverity.READ_ONLY) "جاري الفحص..." else "جاري التنفيذ...",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Icon(
                            imageVector = if (isSuccess) Icons.Default.CheckCircle else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when {
                                isSuccess && plan.severity == CopilotCommandSeverity.READ_ONLY -> "تحديث الفحص"
                                isSuccess -> "تنفيذ مرة أخرى"
                                isError -> "إعادة التنفيذ"
                                else -> "تنفيذ في الراوتر"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(plan.previewCommand))
                        copiedFeedback = true
                    },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(0.95f)
                        .heightIn(min = 48.dp)
                        .testTag("copilot_copy_btn_$messageId")
                ) {
                    Icon(
                        imageVector = if (copiedFeedback) Icons.Default.CheckCircle else Icons.Default.ContentCopy,
                        contentDescription = "نسخ الأمر",
                        tint = if (copiedFeedback) SamAccentGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (copiedFeedback) "تم النسخ ✓" else "نسخ الأمر",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (copiedFeedback) SamAccentGreen else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Execution Result Banner & Formatted Details
            if (isSuccess) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SamAccentGreen.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, SamAccentGreen.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("copilot_execution_success_$messageId")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = SamAccentGreen,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "تم التنفيذ بنجاح ✓" +
                                    (cardState.executedRouterLabel?.let { " • $it" } ?: ""),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = SamAccentGreen
                            )
                        }

                        if (!cardState.executionSummary.isNullOrBlank()) {
                            Text(
                                text = cardState.executionSummary,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        if (!cardState.executionResultMarkdown.isNullOrBlank()) {
                            MarkdownFormattedText(markdown = cardState.executionResultMarkdown)
                        }
                    }
                }
            }

            if (isError && !cardState.executionError.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SemanticExpenseRed.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("copilot_execution_error_$messageId")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = SemanticExpenseRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = cardState.executionError,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = SemanticExpenseRed
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ActiveLoadingIndicator(
    statusText: String = "جاري تحليل الطلب وتجهيز الرد...",
    onSwitchToLocalNow: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.End
    ) {
        Surface(
            shape = CircleShape,
            color = SamAccentCyan.copy(alpha = 0.14f),
            modifier = Modifier.size(34.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = SamAccentCyan,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            ),
            modifier = Modifier.widthIn(max = 330.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = SamAccentCyan
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (onSwitchToLocalNow != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = onSwitchToLocalNow,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .testTag("ai_cancel_cloud_local_btn")
                        ) {
                            Text(
                                text = "رد محلي فوري بدون انتظار",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = SamAccentGreen
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MarkdownFormattedText(markdown: String) {
    val lines = markdown.lines()
    var i = 0

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        while (i < lines.size) {
            val line = lines[i].trim()

            if (line.startsWith("|") && line.endsWith("|")) {
                val tableLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith("|") && lines[i].trim().endsWith("|")) {
                    tableLines.add(lines[i].trim())
                    i++
                }
                RenderMarkdownTable(tableLines)
                continue
            }

            when {
                line.startsWith("### ") -> {
                    Text(
                        text = line.removePrefix("### "),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = BrandCyanPrimary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                line.startsWith("## ") -> {
                    Text(
                        text = line.removePrefix("## "),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = BrandCyanPrimary,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                line.startsWith("# ") -> {
                    Text(
                        text = line.removePrefix("# "),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = BrandCyanPrimary,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                line.startsWith("* ") || line.startsWith("- ") -> {
                    val bulletContent = line.substring(2).trim()
                    Row(
                        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "•",
                            color = BrandCyanPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        Text(
                            text = parseStyledMarkdown(bulletContent),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                line.matches(Regex("^\\d+\\.\\s+.*")) -> {
                    val number = line.substringBefore(".")
                    val content = line.substringAfter(".").trim()
                    Row(
                        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "$number.",
                            color = BrandCyanPrimary,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        Text(
                            text = parseStyledMarkdown(content),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                line.isNotBlank() -> {
                    Text(
                        text = parseStyledMarkdown(line),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                else -> {
                    Spacer(modifier = Modifier.height(2.dp))
                }
            }
            i++
        }
    }
}

@Composable
fun RenderMarkdownTable(tableLines: List<String>) {
    if (tableLines.size < 2) return

    val parsedRows = tableLines.map { row ->
        row.trim().removeSurrounding("|").split("|").map { it.trim() }
    }

    val contentRows = parsedRows.drop(1).filter { row ->
        !row.all { cell -> cell.matches(Regex("^:?-+:?$")) }
    }
    val headerRow = parsedRows.firstOrNull() ?: return

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SamAccentCyan.copy(alpha = 0.14f))
                    .padding(vertical = 8.dp, horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                headerRow.forEach { title ->
                    Text(
                        text = parseStyledMarkdown(title),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = SamAccentCyan,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Start
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            contentRows.forEachIndexed { index, rowCells ->
                val rowBg = if (index % 2 == 1) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                } else {
                    Color.Transparent
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(rowBg)
                        .padding(vertical = 7.dp, horizontal = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    rowCells.forEach { cellText ->
                        Text(
                            text = parseStyledMarkdown(cellText),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Start
                        )
                    }
                }

                if (index < contentRows.size - 1) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }
        }
    }
}

fun parseStyledMarkdown(text: String): AnnotatedString {
    return buildAnnotatedString {
        var cursor = 0
        val regex = Regex("""\*\*(.*?)\*\*|`([^`]+)`""")
        val matches = regex.findAll(text)

        for (match in matches) {
            val start = match.range.first
            val end = match.range.last + 1
            if (start > cursor) {
                append(text.substring(cursor, start))
            }
            val boldContent = match.groups[1]?.value
            val codeContent = match.groups[2]?.value
            if (boldContent != null) {
                val boldStart = length
                append(boldContent)
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), boldStart, length)
            } else if (codeContent != null) {
                val codeStart = length
                append(codeContent)
                addStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF00AEEF)
                    ),
                    codeStart,
                    length
                )
            }
            cursor = end
        }

        if (cursor < text.length) {
            append(text.substring(cursor))
        }
    }
}
