package com.example.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.data.ai.AiKnowledgeRule
import com.example.data.ai.AiTrainingSubmission
import com.example.data.local.entity.AiTrainingExampleEntity
import com.example.domain.ai.CopilotActionType
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.viewmodel.AppViewModel

@Composable
fun AdminAiTrainingTabSection(
    viewModel: AppViewModel
) {
    val context = LocalContext.current
    val submissions by viewModel.adminTrainingSubmissions.collectAsState()
    val knowledgeRules by viewModel.adminKnowledgeRules.collectAsState()
    val isLoading by viewModel.isLoadingAiTraining.collectAsState()
    val remoteActionMessage by viewModel.aiTrainingActionMessage.collectAsState()

    var statusFilter by remember { mutableStateOf(AiTrainingExampleEntity.STATUS_SYNCED_PENDING_REVIEW) }
    var feedbackBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var isProcessingAction by remember { mutableStateOf(false) }

    var reviewTarget by remember { mutableStateOf<AiTrainingSubmission?>(null) }
    var editingRuleTarget by remember { mutableStateOf<AiKnowledgeRule?>(null) }
    var showRuleDialog by remember { mutableStateOf(false) }
    var deleteRuleTarget by remember { mutableStateOf<AiKnowledgeRule?>(null) }

    LaunchedEffect(Unit) {
        viewModel.loadAdminAiTrainingData()
    }

    val pendingCount = remember(submissions) {
        submissions.count { it.approvalStatus == AiTrainingExampleEntity.STATUS_SYNCED_PENDING_REVIEW }
    }
    val approvedCount = remember(submissions) {
        submissions.count { it.approvalStatus == AiTrainingExampleEntity.STATUS_APPROVED_GOLDEN }
    }
    val activeRulesCount = remember(knowledgeRules) {
        knowledgeRules.count { it.isActive }
    }

    val filteredSubmissions = remember(submissions, statusFilter) {
        if (statusFilter == "ALL") {
            submissions
        } else {
            submissions.filter { it.approvalStatus == statusFilter }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Overview & Export Card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_ai_training_summary_card"),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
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
                            imageVector = Icons.Default.Psychology,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "مركز تدريب ومعرفة سام الذكي",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFFFFD700)
                            )
                            Text(
                                text = "مراجعة التصحيحات المنقّاة واعتماد الأمثلة الذهبية عبر Firebase AI Logic",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.72f)
                            )
                        }
                    }
                    IconButton(
                        onClick = { viewModel.loadAdminAiTrainingData() },
                        modifier = Modifier.testTag("admin_ai_refresh_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث بيانات التدريب", tint = BrandCyanPrimary)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TrainingMetricChip("قيد المراجعة", "$pendingCount", SemanticWarningAmber, Modifier.weight(1f))
                    TrainingMetricChip("معتمد ذهبي", "$approvedCount", SemanticIncomeGreen, Modifier.weight(1f))
                    TrainingMetricChip("قواعد نشطة", "$activeRulesCount", BrandCyanPrimary, Modifier.weight(1f))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            editingRuleTarget = null
                            showRuleDialog = true
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("admin_ai_add_rule_btn"),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD700)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("إضافة قاعدة/مثال", color = Color.Black, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                    }

                    OutlinedButton(
                        onClick = {
                            isProcessingAction = true
                            viewModel.exportAdminTrainingJsonlFile { res ->
                                isProcessingAction = false
                                res.fold(
                                    onSuccess = { outFile ->
                                        runCatching {
                                            val authority = "${context.packageName}.fileprovider"
                                            val uri = FileProvider.getUriForFile(context, authority, outFile)
                                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "application/jsonl"
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                                putExtra(Intent.EXTRA_SUBJECT, "SamMikrotik AI Sanitized Dataset (.jsonl)")
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(
                                                Intent.createChooser(sendIntent, "تصدير حزمة التدريب المنقّاة (JSONL)")
                                            )
                                            feedbackBanner = false to "تم تجهيز ملف JSONL المنقّى (${outFile.name}) بنجاح."
                                        }.onFailure { shareErr ->
                                            feedbackBanner = true to (shareErr.message ?: "تعذر مشاركة ملف التصدير")
                                        }
                                    },
                                    onFailure = { err ->
                                        feedbackBanner = true to (err.message ?: "لا توجد أمثلة جاهزة للتصدير")
                                    }
                                )
                            }
                        },
                        enabled = !isProcessingAction,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("admin_ai_export_jsonl_btn"),
                        border = BorderStroke(1.dp, BrandCyanPrimary),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("تصدير JSONL منقّى", color = BrandCyanPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }

                val banner = feedbackBanner ?: remoteActionMessage?.let { true to it }
                banner?.let { (isErr, msg) ->
                    Surface(
                        color = if (isErr) SemanticExpenseRed.copy(alpha = 0.16f) else SemanticIncomeGreen.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (isErr) SemanticExpenseRed else SemanticIncomeGreen)
                    ) {
                        Text(
                            text = msg,
                            color = if (isErr) SemanticExpenseRed else SemanticIncomeGreen,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }

        // 2. Review Queue Header & Filters
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "صف مراجعة الملاحظات والتصحيحات (${filteredSubmissions.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = BrandCyanPrimary)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                AiTrainingExampleEntity.STATUS_SYNCED_PENDING_REVIEW to "قيد المراجعة ($pendingCount)",
                "ALL" to "الكل (${submissions.size})",
                AiTrainingExampleEntity.STATUS_APPROVED_GOLDEN to "معتمد ذهبي ($approvedCount)",
                AiTrainingExampleEntity.STATUS_REJECTED to "مرفوض"
            ).forEach { (key, label) ->
                FilterChip(
                    selected = statusFilter == key,
                    onClick = { statusFilter = key },
                    label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandCyanPrimary,
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.testTag("admin_ai_filter_$key")
                )
            }
        }

        if (filteredSubmissions.isEmpty() && !isLoading) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = "لا توجد ملاحظات أو تصحيحات مطابقة لهذا التصنيف حالياً.",
                    color = Color.White.copy(alpha = 0.72f),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            filteredSubmissions.forEach { sub ->
                SubmissionReviewCard(
                    submission = sub,
                    isBusy = isProcessingAction,
                    onEditAndApprove = { reviewTarget = sub },
                    onReject = {
                        isProcessingAction = true
                        viewModel.rejectAdminTrainingSubmission(sub.id) { res ->
                            isProcessingAction = false
                            res.fold(
                                onSuccess = {
                                    feedbackBanner = false to "تم رفض وحفظ حالة المثال (${sub.id.take(10)})."
                                },
                                onFailure = { err ->
                                    feedbackBanner = true to (err.message ?: "تعذر رفض المثال")
                                }
                            )
                        }
                    }
                )
            }
        }

        // 3. Active Knowledge Rules & Golden Examples Section
        HorizontalDivider(color = CyberBorder, modifier = Modifier.padding(vertical = 4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "قواعد المعرفة والأمثلة الذهبية المعتمدة (${knowledgeRules.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFFD700)
                )
                Text(
                    text = "يتم حقن القواعد النشطة مباشرة في سياق سام الذكي لتوجيه الاستجابة والأدوات.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.65f)
                )
            }
        }

        if (knowledgeRules.isEmpty() && !isLoading) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = "لم تُضف قواعد معرفة سحابية بعد. أضف قاعدة إرشادية أو اعتمد مثالاً من صف المراجعة ليبدأ التعلم الفوري.",
                    color = Color.White.copy(alpha = 0.72f),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            knowledgeRules.forEach { rule ->
                KnowledgeRuleCard(
                    rule = rule,
                    isBusy = isProcessingAction,
                    onToggleActive = { newActive ->
                        isProcessingAction = true
                        viewModel.toggleAdminKnowledgeRule(rule.id, newActive) { res ->
                            isProcessingAction = false
                            res.onFailure { err ->
                                feedbackBanner = true to (err.message ?: "تعذر تحديث حالة القاعدة")
                            }
                        }
                    },
                    onEdit = {
                        editingRuleTarget = rule
                        showRuleDialog = true
                    },
                    onDelete = { deleteRuleTarget = rule }
                )
            }
        }
    }

    // Dialog 1: Edit & Approve Submission as Golden Example
    reviewTarget?.let { target ->
        EditApproveSubmissionDialog(
            submission = target,
            isBusy = isProcessingAction,
            onDismiss = { reviewTarget = null },
            onConfirm = { q, a, actionType, category ->
                isProcessingAction = true
                viewModel.approveAdminTrainingSubmission(target, q, a, actionType, category) { res ->
                    isProcessingAction = false
                    res.fold(
                        onSuccess = { saved ->
                            reviewTarget = null
                            feedbackBanner = false to "تم اعتماد المثال الذهبي (${saved.title}) ونشره في قاعدة المعرفة."
                            Toast.makeText(context, "تم اعتماد القاعدة الذهبية بنجاح", Toast.LENGTH_SHORT).show()
                        },
                        onFailure = { err ->
                            feedbackBanner = true to (err.message ?: "تعذر اعتماد المثال")
                        }
                    )
                }
            }
        )
    }

    // Dialog 2: Create or Edit Knowledge Rule
    if (showRuleDialog) {
        UpsertKnowledgeRuleDialog(
            initial = editingRuleTarget,
            isBusy = isProcessingAction,
            onDismiss = { showRuleDialog = false },
            onSave = { rule ->
                isProcessingAction = true
                viewModel.upsertAdminKnowledgeRule(rule) { res ->
                    isProcessingAction = false
                    res.fold(
                        onSuccess = { saved ->
                            showRuleDialog = false
                            editingRuleTarget = null
                            feedbackBanner = false to "تم حفظ القاعدة (${saved.title}) وتحديث سياق سام الذكي."
                        },
                        onFailure = { err ->
                            feedbackBanner = true to (err.message ?: "تعذر حفظ القاعدة")
                        }
                    )
                }
            }
        )
    }

    // Dialog 3: Delete Confirmation
    deleteRuleTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteRuleTarget = null },
            containerColor = CyberDarkSurface,
            title = {
                Text("حذف قاعدة المعرفة", color = SemanticExpenseRed, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    text = "هل تريد حذف القاعدة (${target.title}) نهائياً من السحابة؟ لن يعود سام الذكي يسترشد بها.",
                    color = Color.White
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = target.id
                        deleteRuleTarget = null
                        isProcessingAction = true
                        viewModel.deleteAdminKnowledgeRule(id) { res ->
                            isProcessingAction = false
                            res.fold(
                                onSuccess = { feedbackBanner = false to "تم حذف القاعدة بنجاح." },
                                onFailure = { err -> feedbackBanner = true to (err.message ?: "تعذر الحذف") }
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed)
                ) {
                    Text("حذف", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteRuleTarget = null }) {
                    Text("إلغاء", color = Color.White)
                }
            }
        )
    }
}

@Composable
private fun TrainingMetricChip(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.13f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, fontSize = 10.sp, color = Color.White.copy(alpha = 0.78f), maxLines = 1)
            Text(value, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = color)
        }
    }
}

@Composable
private fun SubmissionReviewCard(
    submission: AiTrainingSubmission,
    isBusy: Boolean,
    onEditAndApprove: () -> Unit,
    onReject: () -> Unit
) {
    val isPending = submission.approvalStatus == AiTrainingExampleEntity.STATUS_SYNCED_PENDING_REVIEW
    val statusColor = when (submission.approvalStatus) {
        AiTrainingExampleEntity.STATUS_APPROVED_GOLDEN -> SemanticIncomeGreen
        AiTrainingExampleEntity.STATUS_REJECTED -> SemanticExpenseRed
        else -> SemanticWarningAmber
    }
    val statusLabel = when (submission.approvalStatus) {
        AiTrainingExampleEntity.STATUS_APPROVED_GOLDEN -> "معتمد ذهبي"
        AiTrainingExampleEntity.STATUS_REJECTED -> "مرفوض"
        else -> "قيد المراجعة"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_ai_submission_${submission.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (submission.rating > 0) Icons.Default.ThumbUp else Icons.Default.ThumbDown,
                        contentDescription = null,
                        tint = if (submission.rating > 0) SemanticIncomeGreen else SemanticExpenseRed,
                        modifier = Modifier.size(16.dp)
                    )
                    Surface(
                        color = BrandCyanPrimary.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (submission.mode == "ERP") "محاسبة ERP" else "مساعد الشبكة",
                            color = BrandCyanPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Surface(
                        color = statusColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = statusLabel,
                            color = statusColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = submission.category,
                    fontSize = 10.sp,
                    color = Color.White.copy(alpha = 0.65f)
                )
            }

            Text(
                text = "سؤال المستخدم (منقّى):",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFFFD700)
            )
            Text(
                text = submission.userQuerySanitized.ifBlank { "—" },
                style = MaterialTheme.typography.bodySmall,
                color = Color.White
            )

            if (submission.correctionText.isNotBlank()) {
                Surface(
                    color = SemanticIncomeGreen.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.3f))
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Text(
                            text = "تصحيح المشغل المقترح:",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = SemanticIncomeGreen
                        )
                        Text(
                            text = submission.correctionText,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White
                        )
                    }
                }
            }

            Text(
                text = "رد المساعد الأصلي:",
                fontSize = 10.sp,
                color = Color.White.copy(alpha = 0.65f)
            )
            Text(
                text = submission.assistantResponseSanitized.take(260),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.8f)
            )

            val actionHint = submission.expectedActionType ?: submission.plannedActionType
            if (!actionHint.isNullOrBlank()) {
                Text(
                    text = "الأداة المقترحة: $actionHint",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = BrandCyanPrimary
                )
            }

            if (isPending) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onEditAndApprove,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1.3f)
                            .height(48.dp)
                            .testTag("admin_ai_approve_${submission.id}"),
                        colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("تعديل واعتماد كمثال", color = Color.Black, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp)
                    }

                    OutlinedButton(
                        onClick = onReject,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(0.7f)
                            .height(48.dp)
                            .testTag("admin_ai_reject_${submission.id}"),
                        border = BorderStroke(1.dp, SemanticExpenseRed),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("رفض", color = SemanticExpenseRed, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun KnowledgeRuleCard(
    rule: AiKnowledgeRule,
    isBusy: Boolean,
    onToggleActive: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_ai_rule_${rule.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(
            1.dp,
            if (rule.isActive) BrandCyanPrimary.copy(alpha = 0.45f) else CyberBorder
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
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
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = if (rule.ruleType == AiKnowledgeRule.TYPE_RULE) Color(0xFFFFD700) else BrandCyanPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Column {
                        Text(
                            text = rule.title.ifBlank { rule.category },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "${if (rule.ruleType == AiKnowledgeRule.TYPE_RULE) "قاعدة إرشادية" else "مثال ذهبي"} • أولوية ${rule.priority} • ${rule.category}",
                            fontSize = 10.sp,
                            color = BrandCyanPrimary
                        )
                    }
                }
                Switch(
                    checked = rule.isActive,
                    onCheckedChange = { if (!isBusy) onToggleActive(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = SemanticIncomeGreen
                    )
                )
            }

            if (rule.questionSanitized.isNotBlank()) {
                Text(
                    text = "عندما يسأل المستخدم: ${rule.questionSanitized}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFFD700)
                )
            }
            Text(
                text = rule.answerOrRuleSanitized,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.9f)
            )
            if (!rule.actionType.isNullOrBlank()) {
                Text(
                    text = "ربط الأداة: ${rule.actionType}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = SemanticIncomeGreen
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onEdit,
                    enabled = !isBusy,
                    modifier = Modifier.testTag("admin_ai_edit_rule_${rule.id}")
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("تعديل", color = BrandCyanPrimary)
                }
                TextButton(
                    onClick = onDelete,
                    enabled = !isBusy,
                    modifier = Modifier.testTag("admin_ai_delete_rule_${rule.id}")
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("حذف", color = SemanticExpenseRed)
                }
            }
        }
    }
}

@Composable
private fun EditApproveSubmissionDialog(
    submission: AiTrainingSubmission,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (question: String, answer: String, actionType: String?, category: String) -> Unit
) {
    var question by remember(submission.id) { mutableStateOf(submission.userQuerySanitized) }
    var answer by remember(submission.id) {
        mutableStateOf(submission.correctionText.ifBlank { submission.assistantResponseSanitized })
    }
    var actionType by remember(submission.id) {
        mutableStateOf(submission.expectedActionType ?: submission.plannedActionType ?: "NONE")
    }
    var category by remember(submission.id) { mutableStateOf(submission.category.ifBlank { "GENERAL" }) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Text(
                text = "تنقيح واعتماد مثال ذهبي",
                color = Color(0xFFFFD700),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "سيتم تنقية النصوص تلقائياً قبل النشر لضمان خلوها من أي IPs أو MAC أو أسرار:",
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.72f)
                )
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    label = { Text("صيغة السؤال النموذجية") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = darkFieldColors()
                )
                OutlinedTextField(
                    value = answer,
                    onValueChange = { answer = it },
                    label = { Text("الإجابة أو التوجيه المعتمد") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                    colors = darkFieldColors()
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it },
                    label = { Text("التصنيف (مثل HOTSPOT / AUDIT / ERP)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = darkFieldColors()
                )
                ActionTypePickerRow(
                    selectedAction = actionType,
                    onSelect = { actionType = it }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        question,
                        answer,
                        actionType.takeIf { it != "NONE" },
                        category
                    )
                },
                enabled = !isBusy && question.isNotBlank() && answer.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen)
            ) {
                Text("اعتماد ونشر لسام الذكي", color = Color.Black, fontWeight = FontWeight.ExtraBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء", color = Color.White)
            }
        }
    )
}

@Composable
private fun UpsertKnowledgeRuleDialog(
    initial: AiKnowledgeRule?,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onSave: (AiKnowledgeRule) -> Unit
) {
    var ruleType by remember(initial?.id) {
        mutableStateOf(initial?.ruleType ?: AiKnowledgeRule.TYPE_RULE)
    }
    var title by remember(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
    var category by remember(initial?.id) { mutableStateOf(initial?.category ?: "HOTSPOT") }
    var question by remember(initial?.id) { mutableStateOf(initial?.questionSanitized.orEmpty()) }
    var answer by remember(initial?.id) { mutableStateOf(initial?.answerOrRuleSanitized.orEmpty()) }
    var actionType by remember(initial?.id) { mutableStateOf(initial?.actionType ?: "NONE") }
    var priorityText by remember(initial?.id) { mutableStateOf((initial?.priority ?: 70).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Text(
                text = if (initial == null) "إضافة قاعدة معرفة أو مثال تدريبي" else "تعديل قاعدة المعرفة",
                color = BrandCyanPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = ruleType == AiKnowledgeRule.TYPE_RULE,
                        onClick = { ruleType = AiKnowledgeRule.TYPE_RULE },
                        label = { Text("قاعدة إرشادية", fontSize = 11.sp) }
                    )
                    FilterChip(
                        selected = ruleType == AiKnowledgeRule.TYPE_EXAMPLE,
                        onClick = { ruleType = AiKnowledgeRule.TYPE_EXAMPLE },
                        label = { Text("مثال سؤال وجواب", fontSize = 11.sp) }
                    )
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("عنوان القاعدة") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = darkFieldColors()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("التصنيف") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = darkFieldColors()
                    )
                    OutlinedTextField(
                        value = priorityText,
                        onValueChange = { priorityText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("الأولوية (1-100)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.8f),
                        colors = darkFieldColors()
                    )
                }

                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    label = { Text("عبارة السؤال (اختياري للقواعد العامة)") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = darkFieldColors()
                )

                OutlinedTextField(
                    value = answer,
                    onValueChange = { answer = it },
                    label = { Text("نص القاعدة أو الإجابة المطلوبة *") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                    colors = darkFieldColors()
                )

                ActionTypePickerRow(
                    selectedAction = actionType,
                    onSelect = { actionType = it }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val rule = AiKnowledgeRule(
                        id = initial?.id.orEmpty(),
                        ruleType = ruleType,
                        category = category.ifBlank { "GENERAL" },
                        title = title,
                        questionSanitized = question,
                        answerOrRuleSanitized = answer,
                        actionType = actionType.takeIf { it != "NONE" },
                        priority = (priorityText.toIntOrNull() ?: 50).coerceIn(1, 100),
                        isActive = initial?.isActive ?: true
                    )
                    onSave(rule)
                },
                enabled = !isBusy && answer.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary)
            ) {
                Text("حفظ ونشر القاعدة", color = Color.Black, fontWeight = FontWeight.ExtraBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء", color = Color.White)
            }
        }
    )
}

@Composable
private fun ActionTypePickerRow(
    selectedAction: String,
    onSelect: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "الأداة المرتبطة (Allowlist):",
            fontSize = 11.sp,
            color = BrandCyanPrimary,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val options = remember {
                listOf("NONE") + CopilotActionType.entries.map { it.name }
            }
            options.forEach { opt ->
                FilterChip(
                    selected = selectedAction == opt,
                    onClick = { onSelect(opt) },
                    label = {
                        Text(
                            text = if (opt == "NONE") "بدون أداة (نص فقط)" else opt,
                            fontSize = 10.sp
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandCyanPrimary,
                        selectedLabelColor = Color.Black
                    )
                )
            }
        }
    }
}

@Composable
private fun darkFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = BrandCyanPrimary,
    unfocusedBorderColor = Color.Gray,
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White
)
