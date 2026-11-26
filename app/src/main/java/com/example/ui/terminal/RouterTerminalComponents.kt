package com.example.ui.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.network.RouterOsTerminalEngine
import com.example.ui.theme.AiGeminiPurple
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark

private val TerminalCodeSurface = Color(0xFF0A101D)
private val TerminalErrorSurface = Color(0xFF230E14)
private val TerminalPromptGreen = Color(0xFF34D399)

@Composable
internal fun TerminalConsoleEntryItem(
    entry: TerminalConsoleEntry,
    onAnalyzeErrorWithSamAi: (commandText: String, errorMessage: String) -> Unit,
    onCopiedNotice: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current

    when (entry) {
        is TerminalConsoleEntry.CommandEcho -> {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "[${entry.timestamp}]",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = TextMutedDark
                        )
                        Text(
                            text = "owner@mikrotik >",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = TerminalPromptGreen
                        )
                        Text(
                            text = entry.commandText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimaryDark,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (entry.apiPreview.isNotBlank() && entry.apiPreview != entry.commandText) {
                        Text(
                            text = "API -> ${entry.apiPreview}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = BrandCyanPrimary.copy(alpha = 0.72f),
                            modifier = Modifier.padding(start = 6.dp, top = 2.dp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        is TerminalConsoleEntry.TableOutput -> {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = TerminalCodeSurface,
                border = BorderStroke(1.dp, CyberBorder.copy(alpha = 0.75f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (entry.isKeyValue) "استجابة الراوتر (سجل واحد)" else "النتائج: ${entry.rowCount} صف",
                            style = MaterialTheme.typography.labelSmall,
                            color = BrandCyanPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        IconButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(entry.formattedText))
                                onCopiedNotice("تم نسخ المخرجات")
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "نسخ المخرجات",
                                tint = TextSecondaryDark,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            SelectionContainer {
                                Text(
                                    text = entry.formattedText,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    color = Color(0xFFE2E8F0),
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }

        is TerminalConsoleEntry.StreamOutput -> {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = TerminalCodeSurface,
                border = BorderStroke(
                    1.dp,
                    if (entry.isRunning) StatusOnline.copy(alpha = 0.55f) else CyberBorder.copy(alpha = 0.7f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (entry.isRunning) StatusOnline else TextMutedDark)
                        )
                        Text(
                            text = if (entry.isRunning) "بث مباشر (!re) — اضغط Ctrl+C للإيقاف" else "انتهى البث (${entry.lines.size} سطر)",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (entry.isRunning) StatusOnline else TextSecondaryDark,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            SelectionContainer {
                                Text(
                                    text = if (entry.lines.isEmpty()) "Waiting for router response..."
                                    else entry.lines.joinToString("\n"),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    color = Color(0xFFCBD5E1),
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }

        is TerminalConsoleEntry.TrapError -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = TerminalErrorSurface,
                border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("terminal_trap_error_card")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = "خطأ من الراوتر",
                            tint = SemanticExpenseRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "خطأ من الراوتر (!trap)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = SemanticExpenseRed
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = entry.timestamp,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = TextMutedDark
                        )
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        SelectionContainer {
                            Text(
                                text = entry.errorMessage,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = Color(0xFFFCA5A5)
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { onAnalyzeErrorWithSamAi(entry.commandText, entry.errorMessage) },
                        border = BorderStroke(1.dp, AiGeminiPurple.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = AiGeminiPurple.copy(alpha = 0.14f),
                            contentColor = Color(0xFFD8B4FE)
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("terminal_analyze_error_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "تحليل الخطأ مع سام الذكي",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        is TerminalConsoleEntry.InfoNotice -> {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (entry.isWarning) SemanticWarningAmber.copy(alpha = 0.12f) else CyberDarkCardElevated.copy(alpha = 0.65f),
                border = BorderStroke(
                    1.dp,
                    if (entry.isWarning) SemanticWarningAmber.copy(alpha = 0.45f) else CyberBorder.copy(alpha = 0.55f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = entry.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (entry.isWarning) SemanticWarningAmber else TextSecondaryDark,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                )
            }
        }
    }
}

@Composable
internal fun TerminalQuickAccessoryBar(
    isRunningCommand: Boolean,
    isAssistantLoading: Boolean,
    onInsertToken: (String) -> Unit,
    onCtrlC: () -> Unit,
    onHistoryUp: () -> Unit,
    onHistoryDown: () -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenSnippets: () -> Unit
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(CyberDarkSurface)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                TerminalKeyChip(
                    label = "/",
                    tag = "terminal_key_slash",
                    onClick = { onInsertToken("/") }
                )
            }
            item {
                TerminalKeyChip(
                    label = "=",
                    tag = "terminal_key_equals",
                    onClick = { onInsertToken("=") }
                )
            }
            item {
                TerminalKeyChip(
                    label = "\"",
                    tag = "terminal_key_quote",
                    onClick = { onInsertToken("\"") }
                )
            }
            item {
                TerminalKeyChip(
                    label = "where",
                    tag = "terminal_key_where",
                    onClick = { onInsertToken("where") }
                )
            }
            item {
                TerminalKeyChip(
                    label = "print",
                    tag = "terminal_key_print",
                    onClick = { onInsertToken("print") }
                )
            }
            item {
                Surface(
                    onClick = onCtrlC,
                    shape = RoundedCornerShape(8.dp),
                    color = if (isRunningCommand) SemanticExpenseRed.copy(alpha = 0.25f) else CyberDarkCardElevated,
                    border = BorderStroke(
                        1.dp,
                        if (isRunningCommand) SemanticExpenseRed else CyberBorder
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("terminal_key_ctrl_c")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.StopCircle,
                            contentDescription = "إيقاف الأمر Ctrl+C",
                            tint = if (isRunningCommand) SemanticExpenseRed else TextSecondaryDark,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Ctrl+C",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isRunningCommand) SemanticExpenseRed else TextPrimaryDark
                        )
                    }
                }
            }
            item {
                Surface(
                    onClick = onHistoryUp,
                    shape = RoundedCornerShape(8.dp),
                    color = CyberDarkCardElevated,
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("terminal_key_up")
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowUp,
                            contentDescription = "الأمر السابق",
                            tint = TextPrimaryDark,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            item {
                Surface(
                    onClick = onHistoryDown,
                    shape = RoundedCornerShape(8.dp),
                    color = CyberDarkCardElevated,
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("terminal_key_down")
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "الأمر التالي",
                            tint = TextPrimaryDark,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            item {
                Surface(
                    onClick = onOpenAssistant,
                    shape = RoundedCornerShape(8.dp),
                    color = AiGeminiPurple.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, AiGeminiPurple.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("terminal_btn_command_assistant")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (isAssistantLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = AiGeminiPurple
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "مساعد الأوامر",
                                tint = Color(0xFFD8B4FE),
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Text(
                            text = "مساعد الأوامر",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFE9D5FF)
                        )
                    }
                }
            }
            item {
                Surface(
                    onClick = onOpenSnippets,
                    shape = RoundedCornerShape(8.dp),
                    color = BrandCyanPrimary.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("terminal_btn_quick_snippets")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = "أوامر سريعة",
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "أوامر سريعة",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = BrandCyanPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalKeyChip(
    label: String,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = CyberDarkCardElevated,
        border = BorderStroke(1.dp, CyberBorder),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(tag)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = BrandCyanPrimary
            )
        }
    }
}

@Composable
internal fun TerminalCommandAssistantDialog(
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onGenerateCommand: (String) -> Unit
) {
    var arabicQuery by remember { mutableStateOf("") }
    val examples = remember {
        listOf(
            "اعرض الكروت الفعالة في بروفايل 2500",
            "استورد ملف cards.rsc",
            "اعرض المتصلين حالياً في الهوتسبوت",
            "اعمل بنق على 8.8.8.8 عدد 4 مرات"
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkCardElevated,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = Color(0xFFD8B4FE)
                )
                Text(
                    text = "مساعد أوامر RouterOS",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimaryDark
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "اكتب ما تريد بالعربية وسنحوّله إلى أمر RouterOS جاهز في سطر الإدخال (لن يتم تنفيذه تلقائياً).",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondaryDark
                )
                OutlinedTextField(
                    value = arabicQuery,
                    onValueChange = { arabicQuery = it },
                    placeholder = { Text("مثال: اعرض الكروت الفعالة في بروفايل 2500") },
                    singleLine = false,
                    maxLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AiGeminiPurple,
                        unfocusedBorderColor = CyberBorder,
                        focusedTextColor = TextPrimaryDark,
                        unfocusedTextColor = TextPrimaryDark
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("terminal_assistant_input")
                )
                Text(
                    text = "أمثلة سريعة:",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMutedDark,
                    fontWeight = FontWeight.Bold
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    examples.forEach { sample ->
                        Surface(
                            onClick = { arabicQuery = sample },
                            shape = RoundedCornerShape(8.dp),
                            color = CyberDarkSurface,
                            border = BorderStroke(1.dp, CyberBorder.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = sample,
                                style = MaterialTheme.typography.bodySmall,
                                color = BrandCyanPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (arabicQuery.isNotBlank()) {
                        onGenerateCommand(arabicQuery.trim())
                        onDismiss()
                    }
                },
                enabled = arabicQuery.isNotBlank() && !isLoading,
                colors = ButtonDefaults.buttonColors(containerColor = AiGeminiPurple),
                modifier = Modifier.testTag("terminal_assistant_generate_btn")
            ) {
                Text("توليد الأمر", fontWeight = FontWeight.Bold, color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء", color = TextSecondaryDark)
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TerminalSnippetsBottomSheet(
    onDismiss: () -> Unit,
    onSelectSnippet: (String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CyberDarkCardElevated
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Terminal,
                    contentDescription = null,
                    tint = BrandCyanPrimary
                )
                Column {
                    Text(
                        text = "أوامر سريعة جاهزة (قابلة للتعديل)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimaryDark
                    )
                    Text(
                        text = "اختر أي أمر لوضعه في سطر الإدخال وتعديله قبل الإرسال",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondaryDark
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = CyberBorder)
            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(RouterOsTerminalEngine.DEFAULT_SNIPPETS, key = { it.id }) { snippet ->
                    Surface(
                        onClick = {
                            onSelectSnippet(snippet.command)
                            onDismiss()
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = CyberDarkSurface,
                        border = BorderStroke(1.dp, CyberBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("terminal_snippet_${snippet.id}")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = snippet.titleAr,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimaryDark
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = BrandCyanPrimary.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = snippet.categoryAr,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = BrandCyanPrimary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = snippet.descriptionAr,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondaryDark
                            )
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Text(
                                    text = snippet.command,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = TerminalPromptGreen,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(TerminalCodeSurface)
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DestructiveCommandConfirmDialog(
    pending: PendingDestructiveConfirmation,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var typedWord by remember(pending.rawCommand) { mutableStateOf("") }
    val isMatch = typedWord.trim() == RouterOsTerminalEngine.DESTRUCTIVE_CONFIRMATION_WORD
    val safePreview = remember(pending.rawCommand) {
        RouterOsTerminalEngine.sanitizeCommandForHistory(pending.rawCommand)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1A1016),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = "تحذير أمر خطير",
                    tint = SemanticExpenseRed
                )
                Text(
                    text = pending.assessment.titleAr,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = SemanticExpenseRed
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = pending.assessment.warningAr,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimaryDark,
                    lineHeight = 19.sp
                )
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = TerminalCodeSurface,
                        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = safePreview,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = Color(0xFFFCA5A5),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                Text(
                    text = "للمتابعة وتنفيذ الأمر، اكتب كلمة «${RouterOsTerminalEngine.DESTRUCTIVE_CONFIRMATION_WORD}» في الحقل أدناه:",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = SemanticWarningAmber
                )
                OutlinedTextField(
                    value = typedWord,
                    onValueChange = { typedWord = it },
                    singleLine = true,
                    placeholder = { Text("اكتب: ${RouterOsTerminalEngine.DESTRUCTIVE_CONFIRMATION_WORD}") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = if (isMatch) StatusOnline else SemanticExpenseRed,
                        unfocusedBorderColor = CyberBorder,
                        focusedTextColor = TextPrimaryDark,
                        unfocusedTextColor = TextPrimaryDark
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("terminal_destructive_confirm_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(typedWord) },
                enabled = isMatch,
                colors = ButtonDefaults.buttonColors(
                    containerColor = SemanticExpenseRed,
                    disabledContainerColor = SemanticExpenseRed.copy(alpha = 0.25f)
                ),
                modifier = Modifier.testTag("terminal_destructive_confirm_btn")
            ) {
                Text("تنفيذ الأمر", fontWeight = FontWeight.Bold, color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء وحماية الراوتر", color = TextSecondaryDark)
            }
        }
    )
}
