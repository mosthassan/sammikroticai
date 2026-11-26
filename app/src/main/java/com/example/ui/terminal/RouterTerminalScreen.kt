package com.example.ui.terminal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.theme.AiGeminiPurple
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import kotlinx.coroutines.launch

private val TerminalBackdrop = Color(0xFF060A12)

/**
 * Owner-Only Interactive RouterOS API Terminal Screen.
 *
 * Strictly gated to [com.example.data.auth.AppUserRole.NETWORK_OWNER] via [com.example.data.auth.RoleAccessPolicy].
 * Runs directly over native RouterOS API TCP binary socket without external libraries.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouterTerminalScreen(
    onNavigateBack: () -> Unit,
    onAnalyzeErrorWithSamAi: (sanitizedPrompt: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RouterTerminalViewModel = viewModel()
) {
    BackHandler { onNavigateBack() }

    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    var showSnippetsSheet by rememberSaveable { mutableStateOf(false) }
    var showAssistantDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshSession()
    }

    val lastStreamLineCount = (uiState.entries.lastOrNull() as? TerminalConsoleEntry.StreamOutput)?.lines?.size ?: 0
    LaunchedEffect(uiState.entries.size, lastStreamLineCount) {
        if (uiState.entries.isNotEmpty()) {
            listState.animateScrollToItem(uiState.entries.lastIndex)
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        if (!uiState.isOwnerAuthorized) {
            TerminalUnauthorizedGate(
                onNavigateBack = onNavigateBack,
                modifier = modifier
            )
            return@CompositionLocalProvider
        }

        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = TerminalBackdrop,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = CyberDarkSurface,
                        titleContentColor = TextPrimaryDark
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("terminal_back_btn")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "رجوع",
                                tint = TextPrimaryDark
                            )
                        }
                    },
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(BrandCyanPrimary.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Terminal,
                                    contentDescription = null,
                                    tint = BrandCyanPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "تيرمينال RouterOS",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = TextPrimaryDark,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val routerSubtitle = uiState.activeRouter?.let { r ->
                                    if (r.host.isNotBlank()) "${r.host}:${r.apiPort} • مالك الشبكة"
                                    else "غير متصل براوتر • مالك الشبكة"
                                } ?: "لا يوجد راوتر نشط • مالك الشبكة"
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (uiState.activeRouter?.host?.isNotBlank() == true) StatusOnline
                                                else SemanticExpenseRed
                                            )
                                    )
                                    Text(
                                        text = routerSubtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = BrandCyanPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { showSnippetsSheet = true },
                            modifier = Modifier.testTag("terminal_topbar_snippets_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = "أوامر سريعة جاهزة",
                                tint = BrandCyanPrimary
                            )
                        }
                        IconButton(
                            onClick = { showAssistantDialog = true },
                            modifier = Modifier.testTag("terminal_topbar_assistant_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "مساعد الأوامر",
                                tint = Color(0xFFD8B4FE)
                            )
                        }
                        IconButton(
                            onClick = { viewModel.clearConsole() },
                            modifier = Modifier.testTag("terminal_clear_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = "مسح الشاشة",
                                tint = TextSecondaryDark
                            )
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                // Live Console Output Area
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("terminal_console_list"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(uiState.entries, key = { it.id }) { entry ->
                        TerminalConsoleEntryItem(
                            entry = entry,
                            onAnalyzeErrorWithSamAi = { failedCmd, errorText ->
                                val sanitizedPrompt = viewModel.buildSanitizedSamAiErrorPrompt(failedCmd, errorText)
                                onAnalyzeErrorWithSamAi(sanitizedPrompt)
                            },
                            onCopiedNotice = { msg ->
                                coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )
                    }
                }

                // Assistant Suggestion Preview Notice (Never Auto-Executed)
                val assistantBanner = uiState.assistantBannerAr
                if (!assistantBanner.isNullOrBlank()) {
                    Surface(
                        color = AiGeminiPurple.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, AiGeminiPurple.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .testTag("terminal_assistant_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = Color(0xFFD8B4FE),
                                modifier = Modifier.size(16.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = uiState.assistantSourceBadge ?: "مساعد الأوامر",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFE9D5FF)
                                )
                                Text(
                                    text = "$assistantBanner — راجع الأمر ثم اضغط إرسال للتنفيذ.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimaryDark,
                                    fontSize = 11.sp
                                )
                            }
                            IconButton(
                                onClick = { viewModel.dismissAssistantBanner() },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "إغلاق الملاحظة",
                                    tint = TextSecondaryDark,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = CyberBorder.copy(alpha = 0.8f))

                // Keyboard Shortcut Accessory Bar
                TerminalQuickAccessoryBar(
                    isRunningCommand = uiState.isRunningCommand,
                    isAssistantLoading = uiState.isAssistantLoading,
                    onInsertToken = { viewModel.insertShortcutToken(it) },
                    onCtrlC = { viewModel.cancelRunningCommand() },
                    onHistoryUp = { viewModel.navigateHistoryUp() },
                    onHistoryDown = { viewModel.navigateHistoryDown() },
                    onOpenAssistant = { showAssistantDialog = true },
                    onOpenSnippets = { showSnippetsSheet = true }
                )

                // Monospace LTR Command Input Dock
                Surface(
                    color = CyberDarkSurface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = uiState.inputCommand,
                                onValueChange = { viewModel.onInputChanged(it) },
                                singleLine = true,
                                enabled = !uiState.isRunningCommand,
                                textStyle = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    color = TextPrimaryDark
                                ),
                                leadingIcon = {
                                    Text(
                                        text = ">",
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 16.sp,
                                        color = Color(0xFF34D399)
                                    )
                                },
                                placeholder = {
                                    Text(
                                        text = "/system resource print",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        color = TextMutedDark
                                    )
                                },
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.None,
                                    autoCorrectEnabled = false,
                                    imeAction = ImeAction.Send
                                ),
                                keyboardActions = KeyboardActions(
                                    onSend = { viewModel.submitCommand() }
                                ),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color(0xFF0A101D),
                                    unfocusedContainerColor = Color(0xFF0A101D),
                                    disabledContainerColor = Color(0xFF0A101D).copy(alpha = 0.6f),
                                    focusedBorderColor = BrandCyanPrimary,
                                    unfocusedBorderColor = CyberBorder,
                                    cursorColor = BrandCyanPrimary
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("terminal_command_input")
                            )

                            if (uiState.isRunningCommand) {
                                Surface(
                                    onClick = { viewModel.cancelRunningCommand() },
                                    shape = RoundedCornerShape(12.dp),
                                    color = SemanticExpenseRed,
                                    modifier = Modifier
                                        .size(50.dp)
                                        .testTag("terminal_stop_btn")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Stop,
                                            contentDescription = "إيقاف الأمر",
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            } else {
                                Surface(
                                    onClick = { viewModel.submitCommand() },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (uiState.inputCommand.isNotBlank()) BrandCyanPrimary else CyberDarkCardElevated,
                                    border = if (uiState.inputCommand.isBlank()) BorderStroke(1.dp, CyberBorder) else null,
                                    modifier = Modifier
                                        .size(50.dp)
                                        .testTag("terminal_send_btn")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (uiState.isAssistantLoading) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp,
                                                color = BrandCyanPrimary
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.Send,
                                                contentDescription = "تنفيذ الأمر",
                                                tint = if (uiState.inputCommand.isNotBlank()) Color.Black else TextMutedDark,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showSnippetsSheet) {
            TerminalSnippetsBottomSheet(
                onDismiss = { showSnippetsSheet = false },
                onSelectSnippet = { cmd -> viewModel.applySnippet(cmd) }
            )
        }

        if (showAssistantDialog) {
            TerminalCommandAssistantDialog(
                isLoading = uiState.isAssistantLoading,
                onDismiss = { showAssistantDialog = false },
                onGenerateCommand = { query -> viewModel.requestCommandAssistant(query) }
            )
        }

        val pendingDestructive = uiState.pendingDestructive
        if (pendingDestructive != null) {
            DestructiveCommandConfirmDialog(
                pending = pendingDestructive,
                onDismiss = { viewModel.dismissDestructiveDialog() },
                onConfirm = { typed -> viewModel.confirmDestructiveAndExecute(typed) }
            )
        }
    }
}

@Composable
private fun TerminalUnauthorizedGate(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = TerminalBackdrop
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(SemanticExpenseRed.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = "وصول مقيّد",
                    tint = SemanticExpenseRed,
                    modifier = Modifier.size(32.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "الوصول مقتصر على مالك الشبكة فقط",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = TextPrimaryDark
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "تيرمينال RouterOS API متاح حصرياً لدور مالك الشبكة لحماية إعدادات الراوتر والبيانات الحساسة.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondaryDark
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = onNavigateBack,
                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary)
            ) {
                Text("العودة", fontWeight = FontWeight.Bold, color = Color.Black)
            }
        }
    }
}
