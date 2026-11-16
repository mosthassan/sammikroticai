package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Engineering
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.AuditMetricItem
import com.example.data.network.AuditSeverity
import com.example.data.network.RogueIpFinding
import com.example.data.network.RouterHealthAuditReport
import com.example.data.network.RouterInterfaceOption
import com.example.data.network.SafeFixActionType
import com.example.data.network.SafeFixProposalItem
import com.example.data.network.SmartEngineerExecutionLogEntry
import com.example.data.network.SmartEngineerToolType
import com.example.ui.theme.AiGeminiBlue
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun SmartEngineerAuditHeroCard(
    routerHost: String?,
    report: RouterHealthAuditReport?,
    isAuditing: Boolean,
    isAutoFixing: Boolean,
    isBusy: Boolean,
    onRunAudit: () -> Unit,
    onAutoFix: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("card_smart_engineer_health_audit"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.horizontalGradient(listOf(MikroTikCyan.copy(alpha = 0.7f), AiGeminiBlue.copy(alpha = 0.5f)))
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(MikroTikCyan.copy(alpha = 0.14f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Engineering,
                        contentDescription = "مهندس سام الذكي",
                        tint = MikroTikCyan,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "الفحص الشامل لصحة الشبكة",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark
                    )
                    Text(
                        text = if (routerHost.isNullOrBlank()) {
                            "غير متصل براوتر — يرجى تسجيل الدخول إلى راوتر الميكروتك أولاً"
                        } else {
                            "الراوتر النشط: $routerHost • فحص فعلي عبر RouterOS API"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondaryDark
                    )
                }
            }

            Button(
                onClick = onRunAudit,
                enabled = !isBusy,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MikroTikCyan,
                    contentColor = Color(0xFF04101A)
                ),
                contentPadding = PaddingValues(vertical = 14.dp, horizontal = 16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("btn_run_health_audit")
            ) {
                if (isAuditing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF04101A)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("جاري فحص الراوتر الآن...", fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("فحص صحة الشبكة الآن", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                }
            }

            if (report != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CyberDarkCardElevated,
                    border = BorderStroke(1.dp, CyberBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = report.boardName,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimaryDark
                            )
                            Text(
                                text = "${report.routerOsVersionRaw} • التشغيل: ${report.uptime}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondaryDark
                            )
                        }
                        SeverityStatusPill(report.overallSeverity)
                    }
                }

                val metrics = remember(report) { report.toMetricItems() }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    metrics.forEach { metric ->
                        AuditMetricRowCard(metric)
                    }
                }

                if (report.excludedWanInterfaces.isNotEmpty()) {
                    Text(
                        text = "نطاقات WAN المستبعدة بأمان من فحص الرادار: ${report.excludedWanInterfaces.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMutedDark
                    )
                }

                if (report.rogueDhcpServers.isNotEmpty() || report.foreignSubnetIps.isNotEmpty()) {
                    RogueFindingsPanel(
                        rogueDhcp = report.rogueDhcpServers,
                        foreignIps = report.foreignSubnetIps
                    )
                }

                if (report.hasAutoFixableIssues) {
                    Button(
                        onClick = onAutoFix,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SemanticIncomeGreen,
                            contentColor = Color(0xFF031B12)
                        ),
                        contentPadding = PaddingValues(vertical = 13.dp, horizontal = 16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("btn_preview_safe_fixes")
                    ) {
                        if (isAutoFixing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFF031B12)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("جاري تنفيذ الإجراءات المحددة...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("معاينة وتأكيد الإجراءات الآمنة", fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeverityStatusPill(severity: AuditSeverity) {
    val (label, color) = when (severity) {
        AuditSeverity.HEALTHY -> "الحالة ممتازة" to SemanticIncomeGreen
        AuditSeverity.WARNING -> "يحتاج صيانة" to SemanticWarningAmber
        AuditSeverity.CRITICAL -> "تنبيه عاجل" to SemanticExpenseRed
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.5f))
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun AuditMetricRowCard(metric: AuditMetricItem) {
    val accent = when (metric.severity) {
        AuditSeverity.HEALTHY -> SemanticIncomeGreen
        AuditSeverity.WARNING -> SemanticWarningAmber
        AuditSeverity.CRITICAL -> SemanticExpenseRed
    }
    val icon = when (metric.severity) {
        AuditSeverity.HEALTHY -> Icons.Rounded.CheckCircle
        AuditSeverity.WARNING -> Icons.Rounded.WarningAmber
        AuditSeverity.CRITICAL -> Icons.Rounded.ErrorOutline
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CyberDarkCardElevated,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("audit_metric_${metric.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = metric.title,
                tint = accent,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = metric.title,
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondaryDark
                )
                Text(
                    text = metric.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimaryDark
                )
                Text(
                    text = metric.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMutedDark
                )
            }
        }
    }
}

@Composable
private fun RogueFindingsPanel(
    rogueDhcp: List<RogueIpFinding>,
    foreignIps: List<RogueIpFinding>
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SemanticExpenseRed.copy(alpha = 0.1f),
        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("panel_rogue_findings")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Radar,
                    contentDescription = "رادار الشبكة الداخلية",
                    tint = SemanticExpenseRed,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "رصد رادار الشبكة الداخلية (${rogueDhcp.size} Rogue DHCP • ${foreignIps.size} LAN غريب)",
                    color = SemanticExpenseRed,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelLarge
                )
            }
            if (rogueDhcp.isNotEmpty()) {
                Text(
                    text = "خوادم Rogue DHCP المرصودة (unknown-server):",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = SemanticWarningAmber
                )
                rogueDhcp.forEach { finding ->
                    Text(
                        text = "• MAC: ${finding.macAddress} | IP: ${finding.ipAddress} | الواجهة: ${finding.interfaceName}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = TextPrimaryDark
                    )
                }
            }
            if (foreignIps.isNotEmpty()) {
                Text(
                    text = "أجهزة داخلية خارج نطاق LAN المحلي:",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextSecondaryDark
                )
                foreignIps.take(8).forEach { finding ->
                    Text(
                        text = "• IP: ${finding.ipAddress} | MAC: ${finding.macAddress} | الواجهة: ${finding.interfaceName}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = TextPrimaryDark
                    )
                }
            }
        }
    }
}

@Composable
internal fun SmartEngineerToolCard(
    tool: SmartEngineerToolType,
    isRunningThisTool: Boolean,
    isBusy: Boolean,
    onActionClick: () -> Unit
) {
    val (icon, accent) = toolIconAndColor(tool)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("card_${tool.tag}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(1.dp, CyberBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(accent.copy(alpha = 0.15f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = tool.titleAr,
                        tint = accent,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tool.titleAr,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark
                    )
                    Text(
                        text = tool.subtitleEn,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = accent
                    )
                }
            }

            Text(
                text = "المشكلة: ${tool.problemDescAr}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondaryDark
            )
            Text(
                text = "الإجراء: ${tool.actionSummaryAr}",
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimaryDark
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Button(
                    onClick = onActionClick,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent.copy(alpha = 0.18f),
                        contentColor = accent
                    ),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("btn_exec_${tool.tag}")
                ) {
                    if (isRunningThisTool) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = accent
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("جاري التنفيذ...", fontWeight = FontWeight.Bold)
                    } else {
                        Text(
                            text = if (tool.requiresWizard) "فتح المعالج" else "تنفيذ الآن",
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SmartEngineerExecutionLogCard(
    logs: List<SmartEngineerExecutionLogEntry>,
    onClearLogs: () -> Unit
) {
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("smart_engineer_execution_log"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(1.dp, CyberBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "سجل التنفيذ الفوري (${logs.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimaryDark
                )
                if (logs.isNotEmpty()) {
                    TextButton(
                        onClick = onClearLogs,
                        modifier = Modifier.testTag("btn_clear_smart_engineer_log")
                    ) {
                        Text("مسح السجل", color = MikroTikCyan, fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (logs.isEmpty()) {
                Text(
                    text = "لم يتم تنفيذ أي أوامر بعد. اضغط على «فحص صحة الشبكة الآن» أو أي أداة صيانة لمتابعة الأوامر المنفذة هنا.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMutedDark
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    logs.forEach { entry ->
                        val statusColor = if (entry.success) SemanticIncomeGreen else SemanticExpenseRed
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = CyberDarkCardElevated,
                            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.3f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(statusColor, CircleShape)
                                    )
                                    Text(
                                        text = entry.toolTitle,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimaryDark,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = timeFormatter.format(Date(entry.timestampMillis)),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = TextMutedDark
                                    )
                                }
                                Text(
                                    text = entry.messageAr,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (entry.success) TextSecondaryDark else SemanticExpenseRed
                                )
                                Text(
                                    text = entry.commandText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MikroTikCyan.copy(alpha = 0.85f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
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
internal fun ConfirmSmartEngineerToolDialog(
    tool: SmartEngineerToolType,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Text(
                text = "تأكيد تنفيذ: ${tool.titleAr}",
                fontWeight = FontWeight.ExtraBold,
                color = TextPrimaryDark
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = tool.actionSummaryAr,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondaryDark
                )
                Text(
                    text = "تأكد من أخذ نسخة احتياطية للراوتر قبل التطبيق. ستتم إضافة أي قواعد بوسم (comment=\"SamSmartEngineer\") لسهولة المراجعة والتراجع.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MikroTikCyan
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan, contentColor = Color(0xFF04101A)),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("btn_confirm_smart_tool_dialog")
            ) {
                Text("تأكيد والتنفيذ", fontWeight = FontWeight.ExtraBold)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("btn_cancel_smart_tool_dialog")
            ) {
                Text("إلغاء", color = TextSecondaryDark)
            }
        }
    )
}

@Composable
internal fun SafeFixPreviewDialog(
    proposals: List<SafeFixProposalItem>,
    onConfirmSelected: (Set<SafeFixActionType>) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedActions by remember(proposals) {
        mutableStateOf(
            proposals.filter { it.isSelectedByDefault }.map { it.actionType }.toSet()
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Text(
                text = "معاينة وتأكيد الإجراءات الآمنة",
                fontWeight = FontWeight.ExtraBold,
                color = TextPrimaryDark
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "حدد البنود التي ترغب في تنفيذها فقط. لن يتم تنفيذ أي أمر قبل تأكيدك:",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondaryDark
                )
                proposals.forEach { proposal ->
                    val checked = proposal.actionType in selectedActions
                    Surface(
                        onClick = {
                            selectedActions = if (checked) {
                                selectedActions - proposal.actionType
                            } else {
                                selectedActions + proposal.actionType
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = CyberDarkCardElevated,
                        border = BorderStroke(
                            1.dp,
                            if (checked) SemanticIncomeGreen.copy(alpha = 0.6f) else CyberBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("safe_fix_item_${proposal.actionType.name}")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        selectedActions = if (isChecked) {
                                            selectedActions + proposal.actionType
                                        } else {
                                            selectedActions - proposal.actionType
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = SemanticIncomeGreen,
                                        checkmarkColor = Color(0xFF031B12)
                                    )
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = proposal.titleAr,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimaryDark
                                    )
                                    Text(
                                        text = proposal.detailAr,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondaryDark
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF0A111D),
                                border = BorderStroke(1.dp, CyberBorder.copy(alpha = 0.7f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    proposal.routerCommandsPreview.forEach { cmd ->
                                        Text(
                                            text = cmd,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MikroTikCyan
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmSelected(selectedActions) },
                enabled = selectedActions.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SemanticIncomeGreen,
                    contentColor = Color(0xFF031B12)
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("btn_confirm_selected_safe_fixes")
            ) {
                Text("تأكيد وتنفيذ المحدد (${selectedActions.size})", fontWeight = FontWeight.ExtraBold)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("btn_cancel_safe_fixes_preview")
            ) {
                Text("إلغاء", color = TextSecondaryDark)
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MultiWanPccWizardDialog(
    availableInterfaces: List<RouterInterfaceOption>,
    onExecute: (wan1: String, wan2: String) -> Unit,
    onDismiss: () -> Unit
) {
    val options = remember(availableInterfaces) {
        if (availableInterfaces.isNotEmpty()) {
            availableInterfaces.map { it.name }
        } else {
            listOf("ether1", "ether2", "ether3", "pppoe-out1", "pppoe-out2")
        }
    }
    var wan1 by remember(options) { mutableStateOf(options.getOrNull(0) ?: "ether1") }
    var wan2 by remember(options) {
        mutableStateOf(options.firstOrNull { !it.equals(wan1, ignoreCase = true) } ?: "ether2")
    }
    var expandWan1 by remember { mutableStateOf(false) }
    var expandWan2 by remember { mutableStateOf(false) }

    val sameInterfaceError = wan1.isBlank() || wan2.isBlank() || wan1.equals(wan2, ignoreCase = true)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Text(
                text = "معالج الموازنة بين الخطوط (Multi-WAN PCC)",
                fontWeight = FontWeight.ExtraBold,
                color = TextPrimaryDark
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "اختر منفذي الإنترنت (WAN1 و WAN2) ليقوم المهندس الذكي بتوليد قواعد PCC Mangle و NAT والمسارات مع Failover (Ping) تلقائياً.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondaryDark
                )

                ExposedDropdownMenuBox(
                    expanded = expandWan1,
                    onExpandedChange = { expandWan1 = !expandWan1 }
                ) {
                    OutlinedTextField(
                        value = wan1,
                        onValueChange = { wan1 = it },
                        readOnly = availableInterfaces.isNotEmpty(),
                        label = { Text("منفذ الخط الأول (WAN1)") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandWan1) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark
                        ),
                        modifier = Modifier
                            .menuAnchor()
                            .fillMaxWidth()
                            .testTag("dropdown_multiwan_wan1")
                    )
                    ExposedDropdownMenu(
                        expanded = expandWan1,
                        onDismissRequest = { expandWan1 = false }
                    ) {
                        options.forEach { name ->
                            DropdownMenuItem(
                                text = { Text(name) },
                                onClick = {
                                    wan1 = name
                                    expandWan1 = false
                                }
                            )
                        }
                    }
                }

                ExposedDropdownMenuBox(
                    expanded = expandWan2,
                    onExpandedChange = { expandWan2 = !expandWan2 }
                ) {
                    OutlinedTextField(
                        value = wan2,
                        onValueChange = { wan2 = it },
                        readOnly = availableInterfaces.isNotEmpty(),
                        label = { Text("منفذ الخط الثاني (WAN2)") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandWan2) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark
                        ),
                        modifier = Modifier
                            .menuAnchor()
                            .fillMaxWidth()
                            .testTag("dropdown_multiwan_wan2")
                    )
                    ExposedDropdownMenu(
                        expanded = expandWan2,
                        onDismissRequest = { expandWan2 = false }
                    ) {
                        options.forEach { name ->
                            DropdownMenuItem(
                                text = { Text(name) },
                                onClick = {
                                    wan2 = name
                                    expandWan2 = false
                                }
                            )
                        }
                    }
                }

                if (sameInterfaceError) {
                    Text(
                        text = "يجب اختيار منفذين مختلفين للموازنة بين الخطوط.",
                        style = MaterialTheme.typography.labelSmall,
                        color = SemanticExpenseRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onExecute(wan1, wan2) },
                enabled = !sameInterfaceError,
                colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan, contentColor = Color(0xFF04101A)),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("btn_confirm_multiwan_pcc")
            ) {
                Text("تطبيق الموازنة الآن", fontWeight = FontWeight.ExtraBold)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("btn_cancel_multiwan_pcc")
            ) {
                Text("إلغاء", color = TextSecondaryDark)
            }
        }
    )
}

private fun toolIconAndColor(tool: SmartEngineerToolType): Pair<ImageVector, Color> {
    return when (tool) {
        SmartEngineerToolType.ANTI_BUFFERBLOAT -> Icons.Rounded.Speed to Color(0xFF22D3EE)
        SmartEngineerToolType.DATABASE_CLEANER -> Icons.Rounded.CleaningServices to Color(0xFF34D399)
        SmartEngineerToolType.ROGUE_DHCP_RADAR -> Icons.Rounded.Radar to Color(0xFFF59E0B)
        SmartEngineerToolType.FASTTRACK_DNS_TURBO -> Icons.Rounded.Dns to Color(0xFF38BDF8)
        SmartEngineerToolType.STEALTH_PORT_GUARD -> Icons.Rounded.Security to Color(0xFFF43F5E)
        SmartEngineerToolType.NTP_AUTO_SYNC -> Icons.Rounded.Schedule to Color(0xFFA78BFA)
        SmartEngineerToolType.MULTI_WAN_PCC -> Icons.Rounded.AccountTree to MikroTikPrimary
    }
}
