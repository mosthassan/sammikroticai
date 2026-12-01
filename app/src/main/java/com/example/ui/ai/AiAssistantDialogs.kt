package com.example.ui.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.ai.CopilotActionType
import com.example.domain.ai.CopilotCommandPlan
import com.example.domain.ai.LiveRouterContextSnapshot
import com.example.ui.theme.SamAccentCyan
import com.example.ui.theme.SamAccentGreen
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticWarningAmber

@Composable
fun LiveRouterContextBanner(
    snapshot: LiveRouterContextSnapshot?,
    isFetching: Boolean,
    usingOfflineFallback: Boolean,
    pendingSyncCount: Int,
    isSyncingTraining: Boolean,
    onRefreshContext: () -> Unit,
    onSyncTrainingBatch: () -> Unit,
    modifier: Modifier = Modifier,
    offlineFallbackError: String? = null,
    showTechnicalError: Boolean = false,
    preferLocalOnlyMode: Boolean = false,
    onToggleLocalOnlyMode: (() -> Unit)? = null
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        border = BorderStroke(
            1.dp,
            if (snapshot?.isHighLoad == true) SemanticWarningAmber.copy(alpha = 0.6f)
            else if (preferLocalOnlyMode) SamAccentGreen.copy(alpha = 0.45f)
            else SamAccentCyan.copy(alpha = 0.35f)
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        snapshot != null -> "${snapshot.boardName} (${snapshot.routerOsVersion}) • CPU ${snapshot.cpuLoadPercent}% • متصل: ${snapshot.activeHotspotUsers}"
                        isFetching -> "جاري قراءة سياق الراوتر الحي..."
                        else -> "السياق الحي غير متصل — يعمل المساعد بالأوامر العامة"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (snapshot?.isHighLoad == true) SemanticWarningAmber else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = onRefreshContext,
                    enabled = !isFetching,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("ai_refresh_router_context_btn")
                ) {
                    if (isFetching) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "تحديث سياق الراوتر",
                            tint = SamAccentCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onToggleLocalOnlyMode != null) {
                    val modeColor = if (preferLocalOnlyMode) SamAccentGreen else SamAccentCyan
                    Surface(
                        onClick = onToggleLocalOnlyMode,
                        shape = RoundedCornerShape(10.dp),
                        color = modeColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, modeColor.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .heightIn(min = 34.dp)
                            .testTag("ai_toggle_local_mode_btn")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (preferLocalOnlyMode) Icons.Default.Bolt else Icons.Default.Cloud,
                                contentDescription = "تبديل وضع الذكاء المحلي والسحابي",
                                tint = modeColor,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (preferLocalOnlyMode) {
                                    "محلي فوري (الأوامر بدون إنترنت)"
                                } else {
                                    "تلقائي: أوامر فورية + سحابي ذكي"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = modeColor,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                if (pendingSyncCount > 0) {
                    Surface(
                        onClick = { if (!isSyncingTraining) onSyncTrainingBatch() },
                        shape = RoundedCornerShape(8.dp),
                        color = SamAccentGreen.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, SamAccentGreen.copy(alpha = 0.45f)),
                        modifier = Modifier.testTag("ai_sync_training_batch_btn")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudSync,
                                contentDescription = "مزامنة أمثلة التدريب",
                                tint = SamAccentGreen,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isSyncingTraining) "جاري المزامنة..." else "مزامنة $pendingSyncCount تقييم",
                                style = MaterialTheme.typography.labelSmall,
                                color = SamAccentGreen,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (usingOfflineFallback && !preferLocalOnlyMode) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "تعذر الاتصال بالسحابة — تم التحويل للمحرك المحلي السريع",
                        style = MaterialTheme.typography.labelSmall,
                        color = SemanticWarningAmber,
                        fontWeight = FontWeight.Medium
                    )
                    if (showTechnicalError && !offlineFallbackError.isNullOrBlank()) {
                        Text(
                            text = "السبب التقني: $offlineFallbackError",
                            style = MaterialTheme.typography.labelSmall,
                            color = SemanticExpenseRed,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .testTag("ai_offline_technical_error_text")
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SensitiveCommandConfirmDialog(
    plan: CopilotCommandPlan,
    onDismiss: () -> Unit,
    onConfirmExecute: () -> Unit
) {
    var safePreFlightChecked by remember { mutableStateOf(true) }
    var confirmationText by remember { mutableStateOf("") }
    val isConfirmed = confirmationText.trim() == "أوافق"

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = SemanticExpenseRed,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text(
                text = "تأكيد تنفيذ أمر حساس",
                fontWeight = FontWeight.Bold,
                color = SemanticExpenseRed
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = plan.warningMessageArabic
                        ?: "هذا الإجراء يؤثر مباشرة على اتصال المشتركين في الراوتر.",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = plan.previewCommand,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Checkbox(
                        checked = safePreFlightChecked,
                        onCheckedChange = { safePreFlightChecked = it }
                    )
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = SamAccentGreen,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "تفعيل حارس الأمان وفحص الحالة قبل التنفيذ",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                OutlinedTextField(
                    value = confirmationText,
                    onValueChange = { confirmationText = it },
                    label = { Text("اكتب كلمة: أوافق") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sensitive_confirm_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmExecute,
                enabled = isConfirmed && safePreFlightChecked,
                colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("sensitive_confirm_execute_btn")
            ) {
                Text("تأكيد التنفيذ الآن", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("إلغاء")
            }
        }
    )
}

@Composable
fun AiCorrectionFeedbackDialog(
    targetMessage: ChatMessage,
    onDismiss: () -> Unit,
    onSubmitCorrection: (correctionText: String, actionType: CopilotActionType?, category: String) -> Unit
) {
    var correctionText by remember { mutableStateOf("") }
    var selectedAction by remember { mutableStateOf(targetMessage.commandCard?.plan?.actionType) }
    var selectedCategory by remember { mutableStateOf("GENERAL") }

    val categories = listOf(
        "GENERAL" to "عام",
        "VOUCHER" to "كروت",
        "WALLED_GARDEN" to "مواقع مجانية",
        "PERFORMANCE" to "أداء وسرعة",
        "MAC_CONTROL" to "ماك وأمان",
        "DIAGNOSTICS" to "أعطال وفحص"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Edit,
                contentDescription = null,
                tint = SamAccentCyan
            )
        },
        title = {
            Text("تصحيح وتدريب سام الذكي", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "سيتم إخفاء أي IP أو MAC أو رقم كرت تلقائياً قبل حفظ التصحيح أو مزامنته.",
                    style = MaterialTheme.typography.labelSmall,
                    color = SamAccentGreen
                )

                OutlinedTextField(
                    value = correctionText,
                    onValueChange = { correctionText = it },
                    label = { Text("ما الإجابة أو التوجيه الصحيح؟") },
                    placeholder = { Text("مثال: هذا السحب المرتفع غالباً بسبب جلسة متجمدة، افحص أعلى المستهلكين...") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_correction_text_input")
                )

                Text("التصنيف:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    categories.forEach { (code, label) ->
                        FilterChip(
                            selected = selectedCategory == code,
                            onClick = { selectedCategory = code },
                            label = { Text(label, fontSize = 11.sp) }
                        )
                    }
                }

                if (targetMessage.mode == AssistantMode.NETWORK_COPILOT) {
                    Text(
                        text = "الأداة المقترحة الصحيحة (اختياري):",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = selectedAction == null,
                            onClick = { selectedAction = null },
                            label = { Text("إجابة نصية فقط", fontSize = 11.sp) }
                        )
                        CopilotActionType.entries.forEach { act ->
                            FilterChip(
                                selected = selectedAction == act,
                                onClick = { selectedAction = act },
                                label = { Text(act.name, fontSize = 10.sp) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (correctionText.isNotBlank()) {
                        onSubmitCorrection(correctionText.trim(), selectedAction, selectedCategory)
                    }
                },
                enabled = correctionText.isNotBlank(),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("ai_correction_submit_btn")
            ) {
                Text("حفظ بعد التنقية")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("إلغاء")
            }
        }
    )
}
