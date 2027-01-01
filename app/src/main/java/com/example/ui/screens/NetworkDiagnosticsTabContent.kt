package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.AuditSeverity
import com.example.data.network.DiagnosticFinding
import com.example.data.network.DiagnosticSeverity
import com.example.data.network.InterfaceBroadcastStat
import com.example.data.network.NetworkDiagnosticsReport
import com.example.data.network.NetworkDiagnosticsUiState
import com.example.data.network.NetworkNeighborDevice
import com.example.data.network.SnapshotDiffReport
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "لوحة الفني الميداني — الطبيب الذكي للشبكة" (Safe Network Diagnostics — 100% Read-Only).
 */
@Composable
fun NetworkDiagnosticsTabContent(
    state: NetworkDiagnosticsUiState,
    routerHost: String?,
    onRunScanNow: () -> Unit,
    onToggleAutoRefresh: (Boolean) -> Unit,
    onToggleShowDiff: () -> Unit,
    onToggleTrustedMac: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val report = state.lastReport

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Read-Only Safety Guardrail Banner & Controls
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("diagnostics_control_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.HealthAndSafety,
                                contentDescription = "الطبيب الذكي للشبكة",
                                tint = MikroTikCyan,
                                modifier = Modifier.size(22.dp)
                            )
                            Column {
                                Text(
                                    text = "الطبيب الذكي للشبكة",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = TextPrimaryDark
                                )
                                Text(
                                    text = "قراءة فقط 100% • تحليل محلي آمن بدون أي تعديل تلقائي",
                                    fontSize = 11.sp,
                                    color = SemanticIncomeGreen,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = SemanticIncomeGreen.copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "READ-ONLY",
                                color = SemanticIncomeGreen,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = onRunScanNow,
                            enabled = !state.isScanning && !routerHost.isNullOrBlank(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MikroTikCyan,
                                contentColor = CyberDarkCanvas
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("btn_run_network_diagnostics")
                        ) {
                            if (state.isScanning) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = CyberDarkCanvas,
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("جاري الفحص...", fontWeight = FontWeight.ExtraBold)
                            } else {
                                Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("فحص الشبكة الآن", fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }

                    // Lifecycle-aware Auto-Refresh Toggle (>= 15s)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CyberDarkCardElevated,
                        border = BorderStroke(1.dp, CyberBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "فحص دوري آمن (كل ${state.autoRefreshIntervalSeconds} ثانية)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimaryDark
                                )
                                Text(
                                    text = "يتوقف تلقائياً عند مغادرة الشاشة أو إذا تجاوز معالج الراوتر 85%",
                                    fontSize = 10.sp,
                                    color = TextSecondaryDark
                                )
                            }
                            Switch(
                                checked = state.autoRefreshEnabled,
                                onCheckedChange = onToggleAutoRefresh,
                                enabled = !routerHost.isNullOrBlank(),
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = CyberDarkCanvas,
                                    checkedTrackColor = MikroTikCyan
                                ),
                                modifier = Modifier.testTag("switch_diagnostics_auto_refresh")
                            )
                        }
                    }
                }
            }
        }

        // Error or CPU Guard Warning Banners
        if (!state.cpuGuardPausedMessage.isNullOrBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SemanticWarningAmber.copy(alpha = 0.16f),
                    border = BorderStroke(1.5.dp, SemanticWarningAmber.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("diagnostics_cpu_guard_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Memory,
                            contentDescription = "حماية المعالج",
                            tint = SemanticWarningAmber,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = state.cpuGuardPausedMessage,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimaryDark
                        )
                    }
                }
            }
        }

        if (!state.errorMessage.isNullOrBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SemanticExpenseRed.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = SemanticExpenseRed)
                        Text(state.errorMessage, style = MaterialTheme.typography.bodySmall, color = TextPrimaryDark)
                    }
                }
            }
        }

        if (report == null) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CyberDarkSurface,
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Radar,
                            contentDescription = null,
                            tint = MikroTikCyan.copy(alpha = 0.7f),
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = "جاهز للفحص الميداني الآمن",
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimaryDark,
                            fontSize = 15.sp
                        )
                        Text(
                            text = "اضغط «فحص الشبكة الآن» لكشف سيرفرات DHCP الدخيلة، تذبذب MAC (اللوب)، عواصف البرودكاست، والجيران مع مقارنة زمنية فورية.",
                            color = TextSecondaryDark,
                            fontSize = 12.sp
                        )
                    }
                }
            }
            return@LazyColumn
        }

        // 2. Network Health Score Card (0-100%) + Compare With Last Healthy Snapshot Button
        item {
            NetworkHealthScoreHeroCard(
                report = report,
                savedSnapshotsCount = state.savedSnapshotsCount,
                showDiff = state.showDiffWithHealthy,
                onToggleShowDiff = onToggleShowDiff
            )
        }

        // 3. Temporal Snapshot Diff Panel ("ما الذي تغيّر؟")
        item {
            AnimatedVisibility(visible = state.showDiffWithHealthy) {
                SnapshotDiffCard(diff = report.diffWithLastHealthy)
            }
        }

        // 4. Active Diagnostic Findings (Ordered by Severity)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "التشخيصات والمشاكل النشطة (${report.findings.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimaryDark
                )
                if (report.findings.none { it.severity == DiagnosticSeverity.CRITICAL || it.severity == DiagnosticSeverity.WARNING }) {
                    Text(
                        text = "لا توجد أعطال حرجة ✓",
                        color = SemanticIncomeGreen,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (report.findings.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SemanticIncomeGreen.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = SemanticIncomeGreen)
                        Text(
                            text = "الشبكة مستقرة تماماً — لا يوجد لوب MAC أو DHCP دخيل أو عاصفة برودكاست.",
                            color = TextPrimaryDark,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        } else {
            itemsIndexed(report.findings, key = { index, item -> safeLazyKey(item.id, index) }) { _, finding ->
                DiagnosticFindingCard(
                    finding = finding,
                    onCopyCommand = { cmd ->
                        clipboard.setText(AnnotatedString(cmd))
                        Toast.makeText(context, "تم نسخ أمر RouterOS للحافظة", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }

        // 5. Broadcast Rates per Active Port
        if (report.interfaceStats.isNotEmpty()) {
            item {
                InterfaceBroadcastStatsCard(stats = report.interfaceStats.take(8))
            }
        }

        // 6. MNDP Neighbors & ARP Devices with Offline OUI & Whitelist
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.Devices, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(18.dp))
                    Text(
                        text = "الجيران والأجهزة المتصلة (${report.neighbors.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark
                    )
                }
                Text(
                    text = "الموثوقة: ${state.trustedMacs.size}",
                    fontSize = 11.sp,
                    color = MikroTikCyan,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        itemsIndexed(report.neighbors.take(30), key = { index, item -> safeLazyKey("${item.macAddress}_${item.interfaceName}", index) }) { _, device ->
            NeighborDeviceRowCard(
                device = device,
                hasWhitelistConfigured = state.trustedMacs.isNotEmpty(),
                onToggleTrusted = { onToggleTrustedMac(device.macAddress) }
            )
        }
    }
}

@Composable
private fun NetworkHealthScoreHeroCard(
    report: NetworkDiagnosticsReport,
    savedSnapshotsCount: Int,
    showDiff: Boolean,
    onToggleShowDiff: () -> Unit
) {
    val accentColor = when (report.healthSeverity) {
        AuditSeverity.HEALTHY -> SemanticIncomeGreen
        AuditSeverity.WARNING -> SemanticWarningAmber
        AuditSeverity.CRITICAL -> SemanticExpenseRed
    }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(1.2.dp, accentColor.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diagnostics_health_hero_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Health Score Gauge (0-100%)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(76.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val stroke = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                        drawArc(
                            color = Color.White.copy(alpha = 0.1f),
                            startAngle = 135f,
                            sweepAngle = 270f,
                            useCenter = false,
                            style = stroke
                        )
                        drawArc(
                            color = accentColor,
                            startAngle = 135f,
                            sweepAngle = 270f * (report.healthScore / 100f),
                            useCenter = false,
                            style = stroke
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${report.healthScore}%",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp,
                            color = accentColor,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = report.healthStatusAr,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextSecondaryDark
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "صحة الشبكة الميدانية: ${report.healthStatusAr}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = accentColor
                    )
                    Text(
                        text = "المعالج: ${report.cpuLoadPercent}% • الجيران/الأجهزة: ${report.neighbors.size} • Leases: ${report.dhcpLeaseCount}",
                        fontSize = 11.5.sp,
                        color = TextPrimaryDark
                    )
                    Text(
                        text = "آخر فحص: ${timeFormat.format(Date(report.capturedAtMillis))} • اللقطات المحفوظة: $savedSnapshotsCount / 24",
                        fontSize = 10.5.sp,
                        color = TextSecondaryDark
                    )
                }
            }

            OutlinedButton(
                onClick = onToggleShowDiff,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.55f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MikroTikCyan),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .testTag("btn_toggle_snapshot_diff")
            ) {
                Icon(Icons.Rounded.CompareArrows, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (showDiff) "إخفاء المقارنة الزمنية" else "قارن مع آخر لقطة سليمة (ما الذي تغيّر؟)",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun SnapshotDiffCard(diff: SnapshotDiffReport?) {
    val dateFmt = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US) }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diagnostics_snapshot_diff_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "المقارنة الزمنية — ما الذي تغيّر؟",
                fontWeight = FontWeight.ExtraBold,
                color = MikroTikCyan,
                fontSize = 13.5.sp
            )

            if (diff == null) {
                Text(
                    text = "هذه هي اللقطة المرجعية الأولى لهذا الراوتر. عند إجراء فحص آخر لاحقاً ستظهر الفروقات هنا تلقائياً.",
                    color = TextSecondaryDark,
                    fontSize = 12.sp
                )
                return@Column
            }

            Text(
                text = "مقارنة مع لقطة ${dateFmt.format(Date(diff.baselineCapturedAtMillis))} • تغيّر الجيران: ${if (diff.neighborDelta >= 0) "+${diff.neighborDelta}" else "${diff.neighborDelta}"} • تغيّر Leases: ${if (diff.leaseDelta >= 0) "+${diff.leaseDelta}" else "${diff.leaseDelta}"}",
                color = TextSecondaryDark,
                fontSize = 11.sp
            )

            if (!diff.hasChanges) {
                Text(
                    text = "لا توجد تغييرات ملحوظة في البورتات أو الأجهزة أو البرودكاست مقارنة بآخر لقطة سليمة ✓",
                    color = SemanticIncomeGreen,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            } else {
                if (diff.broadcastSpikes.isNotEmpty()) {
                    Text("• ارتفاع برودكاست غير طبيعي:", color = SemanticExpenseRed, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    diff.broadcastSpikes.forEach { spike ->
                        Text(
                            text = "  - ${spike.interfaceName}: ارتفع من ${spike.baselinePps} إلى ${spike.currentPps} حزمة/ث",
                            color = TextPrimaryDark,
                            fontSize = 11.5.sp
                        )
                    }
                }
                if (diff.newDevices.isNotEmpty()) {
                    Text("• أجهزة جديدة ظهرت (${diff.newDevices.size}):", color = SemanticWarningAmber, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    diff.newDevices.take(8).forEach { dev ->
                        Text(
                            text = "  - ${dev.macAddress} (${dev.vendor}) على بورت ${dev.currentPort ?: "غير محدد"}",
                            color = TextPrimaryDark,
                            fontSize = 11.5.sp
                        )
                    }
                }
                if (diff.movedDevices.isNotEmpty()) {
                    Text("• أجهزة تغيّر بورتها (${diff.movedDevices.size}):", color = MikroTikCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    diff.movedDevices.take(8).forEach { dev ->
                        Text(
                            text = "  - ${dev.macAddress} (${dev.vendor}): ${dev.previousPort} ← ${dev.currentPort}",
                            color = TextPrimaryDark,
                            fontSize = 11.5.sp
                        )
                    }
                }
                if (diff.missingDevices.isNotEmpty()) {
                    Text("• أجهزة اختفت (${diff.missingDevices.size}):", color = TextSecondaryDark, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    diff.missingDevices.take(8).forEach { dev ->
                        Text(
                            text = "  - ${dev.macAddress} (${dev.vendor}) كان على ${dev.previousPort ?: "غير محدد"}",
                            color = TextSecondaryDark,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticFindingCard(
    finding: DiagnosticFinding,
    onCopyCommand: (String) -> Unit
) {
    val accent = when (finding.severity) {
        DiagnosticSeverity.CRITICAL -> SemanticExpenseRed
        DiagnosticSeverity.WARNING -> SemanticWarningAmber
        DiagnosticSeverity.INFO -> MikroTikCyan
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(1.2.dp, accent.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diagnostic_finding_${finding.category.name}")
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
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = when (finding.severity) {
                            DiagnosticSeverity.CRITICAL -> Icons.Rounded.ErrorOutline
                            DiagnosticSeverity.WARNING -> Icons.Rounded.WarningAmber
                            DiagnosticSeverity.INFO -> Icons.Rounded.Info
                        },
                        contentDescription = finding.severity.labelAr,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = finding.titleAr,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark,
                        fontSize = 13.5.sp
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = accent.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = finding.severity.labelAr,
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            HorizontalDivider(color = CyberBorder)

            // The 4 Field Technician Questions
            FieldQuestionRow(label = "1. ما المشكلة؟", value = finding.whatProblemAr)
            FieldQuestionRow(label = "2. أين تقع بالضبط؟", value = finding.whereLocationAr, valueColor = MikroTikCyan)
            FieldQuestionRow(label = "3. ما الجهاز المسبب؟", value = finding.suspectDeviceAr)
            FieldQuestionRow(label = "4. الإجراء الميداني المقترح:", value = finding.recommendedActionAr, valueColor = SemanticIncomeGreen)

            // Copyable RouterOS Command (Manual execution ONLY)
            if (!finding.copyableCommand.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CyberDarkCanvas,
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = finding.copyableCommand,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MikroTikCyan,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        IconButton(
                            onClick = { onCopyCommand(finding.copyableCommand) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("btn_copy_cmd_${finding.category.name}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "نسخ الأمر",
                                tint = TextPrimaryDark,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FieldQuestionRow(
    label: String,
    value: String,
    valueColor: Color = TextPrimaryDark
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = TextSecondaryDark
        )
        Text(
            text = value,
            fontSize = 12.sp,
            color = valueColor,
            lineHeight = 17.sp
        )
    }
}

@Composable
private fun InterfaceBroadcastStatsCard(stats: List<InterfaceBroadcastStat>) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(1.dp, CyberBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Rounded.Router, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(18.dp))
                Text(
                    text = "معدل البرودكاست لكل بورت نشط",
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimaryDark,
                    fontSize = 13.sp
                )
            }
            stats.forEach { stat ->
                val ppsColor = when {
                    stat.totalBroadcastPps >= 150L -> SemanticExpenseRed
                    stat.totalBroadcastPps >= 40L -> SemanticWarningAmber
                    else -> SemanticIncomeGreen
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(if (stat.running) SemanticIncomeGreen else TextMutedDark, CircleShape)
                        )
                        Text(stat.name, color = TextPrimaryDark, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    Text(
                        text = "${stat.totalBroadcastPps} حزمة/ث (RX ${stat.rxBroadcastPps} • TX ${stat.txBroadcastPps})",
                        color = ppsColor,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun NeighborDeviceRowCard(
    device: NetworkNeighborDevice,
    hasWhitelistConfigured: Boolean,
    onToggleTrusted: () -> Unit
) {
    val showUnknownBadge = hasWhitelistConfigured && !device.isTrusted
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(
            1.dp,
            if (showUnknownBadge) SemanticWarningAmber.copy(alpha = 0.6f)
            else if (device.isTrusted) SemanticIncomeGreen.copy(alpha = 0.4f)
            else CyberBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = device.identity.ifBlank { device.vendor },
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (showUnknownBadge) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = SemanticWarningAmber.copy(alpha = 0.18f)
                        ) {
                            Text(
                                text = "جهاز جديد / غير معروف",
                                color = SemanticWarningAmber,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "البورت: ${device.interfaceName} • ${device.vendor}" +
                        if (device.ipAddress.isNotBlank()) " • ${device.ipAddress}" else "",
                    color = MikroTikCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "${device.macAddress} • ${device.source}" +
                        if (device.version.isNotBlank()) " • v${device.version}" else "",
                    color = TextSecondaryDark,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp
                )
            }

            IconButton(
                onClick = onToggleTrusted,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("btn_trust_mac_${device.macAddress}")
            ) {
                Icon(
                    imageVector = if (device.isTrusted) Icons.Rounded.VerifiedUser else Icons.Rounded.Shield,
                    contentDescription = if (device.isTrusted) "جهاز موثوق" else "تمييز كموثوق",
                    tint = if (device.isTrusted) SemanticIncomeGreen else TextMutedDark,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
