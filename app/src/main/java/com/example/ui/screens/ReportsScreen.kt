package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.platform.LocalContext
import com.example.data.sync.SyncStatus
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.example.ui.components.FintechTabItem
import com.example.ui.components.ModernFintechScrollableTabs
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.AssetPurple
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import com.example.util.findActivity
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.CurrencyCode
import com.example.core.model.Money
import com.example.domain.usecase.AgingReport
import com.example.domain.usecase.BalanceSheetReport
import com.example.domain.usecase.IncomeStatementReport
import com.example.ui.components.AmountSemanticType
import com.example.ui.components.AmountText
import com.example.ui.components.SectionHeader
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.viewmodel.AppViewModel

@Composable
fun ReportsScreen(
    viewModel: AppViewModel,
    onOpenYearEndClosing: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val activeRole by viewModel.activeRole.collectAsState()
    val incomeReport by viewModel.incomeStatement.collectAsState()
    val balanceReport by viewModel.balanceSheet.collectAsState()
    val agingReport by viewModel.agingReport.collectAsState()

    val todayEpoch = remember { com.example.core.time.AppClock.todayEpochDay() }
    val todayDate = remember { com.example.core.time.AppClock.todayLocalDate() }

    LaunchedEffect(selectedTab) {
        when (selectedTab) {
            0 -> viewModel.loadMonthlyProfitReport(todayDate.year)
            1 -> {
                val yStart = java.time.LocalDate.of(todayDate.year, 1, 1).toEpochDay()
                viewModel.loadChangesInEquity(yStart, todayEpoch)
            }
            2 -> {
                val mStart = java.time.LocalDate.of(todayDate.year, todayDate.monthValue, 1).toEpochDay()
                viewModel.loadCashFlowStatement(mStart, todayEpoch)
            }
            3 -> {
                val mStart = java.time.LocalDate.of(todayDate.year, todayDate.monthValue, 1).toEpochDay()
                viewModel.allTreasuries.value.firstOrNull()?.id?.let { trId ->
                    viewModel.loadDailyCashRegister(trId, mStart, todayEpoch)
                }
            }
            4 -> viewModel.loadIncomeStatement(todayEpoch - 30, todayEpoch)
            5 -> viewModel.loadBalanceSheet(todayEpoch)
            6 -> viewModel.loadAgingReport(todayEpoch)
            7 -> {
                val yStart = java.time.LocalDate.of(todayDate.year, 1, 1).toEpochDay()
                viewModel.loadIncomeStatement(yStart, todayEpoch)
                viewModel.loadBalanceSheet(todayEpoch)
                viewModel.refreshRetainedEarningsBalance()
            }
        }
    }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        if (com.example.data.auth.RoleAccessPolicy.canAccessYearEndClosing(activeRole)) {
            Surface(
                color = CyberDarkCardElevated,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpenYearEndClosing() }
                    .testTag("btn_reports_year_end_closing")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = "الإقفال السنوي وقفل الفترات",
                            tint = SemanticWarningAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "معالج الإقفال السنوي وقفل الفترات المالية",
                                color = TextPrimaryDark,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            Text(
                                text = "فحص الجاهزية ← إعادة التقييم ← ترحيل الأرباح (3301) ← قفل السنة",
                                color = TextSecondaryDark,
                                fontSize = 10.5.sp
                            )
                        }
                    }
                    Text(
                        text = "فتح المعالج",
                        color = MikroTikCyan,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 11.5.sp
                    )
                }
            }
        }
        ModernFintechScrollableTabs(
            items = listOf(
                FintechTabItem(
                    title = "الأرباح الشهرية (12 شهراً)",
                    icon = Icons.Default.ReceiptLong,
                    accentColor = MikroTikCyan
                ),
                FintechTabItem(
                    title = "كشف الشريك وحقوق الملكية",
                    icon = Icons.Default.Group,
                    accentColor = AssetPurple
                ),
                FintechTabItem(
                    title = "قائمة التدفقات النقدية",
                    icon = Icons.Default.AccountBalanceWallet,
                    accentColor = SemanticIncomeGreen
                ),
                FintechTabItem(
                    title = "سجل الصندوق اليومي",
                    icon = Icons.Default.PointOfSale,
                    accentColor = BrandCyanPrimary
                ),
                FintechTabItem(
                    title = "قائمة الدخل (P&L)",
                    icon = Icons.Default.Analytics,
                    accentColor = StatusOnline
                ),
                FintechTabItem(
                    title = "الميزانية العمومية",
                    icon = Icons.Default.AccountBalance,
                    accentColor = MikroTikCyan
                ),
                FintechTabItem(
                    title = "أعمار الديون",
                    icon = Icons.Default.HourglassBottom,
                    accentColor = StatusWarning
                ),
                FintechTabItem(
                    title = "توزيع أرباح الشركاء",
                    icon = Icons.Default.Payments,
                    accentColor = MikroTikCyan
                ),
                FintechTabItem(
                    title = "سحابة Firebase وحساب Google",
                    icon = Icons.Default.CloudSync,
                    accentColor = MikroTikCyan
                )
            ),
            selectedIndex = selectedTab,
            onTabSelected = { selectedTab = it }
        )

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
        ) {
            when (selectedTab) {
                0 -> MonthlyProfitReportView(viewModel = viewModel)
                1 -> PartnerEquityReportView(viewModel = viewModel)
                2 -> CashFlowStatementView(viewModel = viewModel)
                3 -> DailyCashRegisterView(viewModel = viewModel)
                4 -> IncomeStatementView(incomeReport, onPeriodSelected = { start, end ->
                    viewModel.loadIncomeStatement(start, end)
                })
                5 -> BalanceSheetView(balanceReport, onRefresh = {
                    viewModel.loadBalanceSheet(todayEpoch)
                })
                6 -> AgingReportView(agingReport, onRefresh = {
                    viewModel.loadAgingReport(todayEpoch)
                })
                7 -> PartnerDividendsView(incomeReport, balanceReport, viewModel)
                8 -> CloudSyncAndBackupView(viewModel)
            }
        }
    }
}

@Composable
private fun IncomeStatementView(
    report: IncomeStatementReport?,
    onPeriodSelected: (Long?, Long?) -> Unit
) {
    var periodMode by remember { mutableIntStateOf(1) } // 0: Today, 1: Month, 2: All time
    val todayEpoch = remember { com.example.core.time.AppClock.todayEpochDay() }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = periodMode == 0,
                    onClick = {
                        periodMode = 0
                        onPeriodSelected(todayEpoch, todayEpoch)
                    },
                    label = { Text("اليوم") }
                )
                FilterChip(
                    selected = periodMode == 1,
                    onClick = {
                        periodMode = 1
                        onPeriodSelected(todayEpoch - 30, todayEpoch)
                    },
                    label = { Text("آخر 30 يوماً") }
                )
                FilterChip(
                    selected = periodMode == 2,
                    onClick = {
                        periodMode = 2
                        onPeriodSelected(null, todayEpoch)
                    },
                    label = { Text("كل الفترات") }
                )
            }
        }

        if (report == null) {
            item {
                Text("جاري استخراج قائمة الدخل وتكلفة الخدمة...", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            // Reconciliation Status Badge
            item {
                val breakdown = remember(report) {
                    com.example.domain.report.calculateProfitBreakdown(
                        rows = report.allLineDetails,
                        fromEpochDay = report.startDateEpochDay ?: 0L,
                        toEpochDay = report.endDateEpochDay ?: todayEpoch
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "فحص الاتزان وسلامة الدخل:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    com.example.ui.components.ReconciliationStatusBadge(reconciliation = breakdown.reconciliation)
                }
            }

            // Net Profit Hero Banner
            item {
                val isProfit = report.netProfitMinor >= 0
                val netColor = if (isProfit) SemanticIncomeGreen else SemanticExpenseRed
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.5.dp, netColor, RoundedCornerShape(14.dp))
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isProfit) "صافي أرباح النشاط" else "صافي الخسائر للفترة",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Icon(
                                imageVector = if (isProfit) Icons.Default.TrendingUp else Icons.Default.TrendingDown,
                                contentDescription = null,
                                tint = netColor,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        AmountText(
                            money = Money(report.netProfitMinor, CurrencyCode.FUNCTIONAL),
                            semanticType = if (isProfit) AmountSemanticType.INCOME else AmountSemanticType.EXPENSE,
                            fontSize = 26,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        val marginPercent = if (report.netRevenueMinor > 0) {
                            (report.netProfitMinor * 100) / report.netRevenueMinor
                        } else 0
                        Text(
                            text = "هامش صافي الربح: $marginPercent% من صافي الإيرادات",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Section 1: Revenues
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader(title = "1. الإيرادات التشغيلية (Revenues)")
                        ReportLineRow("مبيعات كروت المايكروتك (4101)", report.cardRevenueMinor, isPositive = true)
                        ReportLineRow("إيرادات الاشتراكات المباشرة والألياف (4201)", report.serviceRevenueMinor, isPositive = true)
                        if (report.salesReturnsMinor > 0) {
                            ReportLineRow("مردودات ومسموحات المبيعات (4102)", -report.salesReturnsMinor, isPositive = false)
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        ReportSubtotalRow("صافي الإيرادات (Net Revenue)", report.netRevenueMinor, isHighlight = true)
                    }
                }
            }

            // Section 2: Direct ISP Service Cost (Starlink / Wholesale Fiber)
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader(title = "2. تكلفة الخدمة المباشرة (Direct ISP Cost)")
                        Text(
                            text = "تكلفة خطوط الإنترنت الرئيسية وحزم البيانات المباشرة (Starlink، فايبر الجملة)",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        ReportLineRow("اشتراكات الإنترنت المباشرة (5101)", report.directIspCostMinor, isPositive = false)
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        ReportSubtotalRow("مجمل الربح (Gross Profit)", report.grossProfitMinor, isHighlight = true)
                    }
                }
            }

            // Section 3: Operating Expenses & Depreciation
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader(title = "3. المصاريف التشغيلية والإهلاك")
                        ReportLineRow("مصاريف ديزل ومولدات وكهرباء (5201)", report.operatingExpensesMinor, isPositive = false)
                        ReportLineRow("صيانة وقطع غيار وأسلاك (5202)", report.maintenanceExpensesMinor, isPositive = false)
                        ReportLineRow("رواتب فنيين وعمال الشبكة (5204)", report.salariesExpensesMinor, isPositive = false)
                        ReportLineRow("مصاريف نثرية ومتنوعة (5299)", report.miscExpensesMinor, isPositive = false)
                        ReportLineRow("إهلاك أجهزة ومعدات الشبكة (5203)", report.depreciationExpenseMinor, isPositive = false)
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        val totalOpex = report.totalOperatingExpensesMinor + report.depreciationExpenseMinor
                        ReportSubtotalRow("إجمالي مصاريف التشغيل والإهلاك", totalOpex, isPositive = false)
                    }
                }
            }

            // Section 4: FX Gains / Losses (IAS 21 Realized & Unrealized FX)
            if (report.realizedFxGainMinor > 0 || report.realizedFxLossMinor > 0 || report.unrealizedFxGainMinor > 0 || report.unrealizedFxLossMinor > 0) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SectionHeader(title = "4. فروق أسعار صرف العملات (IAS 21 FX Effects)")
                            if (report.realizedFxGainMinor > 0) {
                                ReportLineRow("أرباح فروق صرف العملة المحققة (4901)", report.realizedFxGainMinor, isPositive = true)
                            }
                            if (report.realizedFxLossMinor > 0) {
                                ReportLineRow("خسائر فروق صرف العملة المحققة (5901)", report.realizedFxLossMinor, isPositive = false)
                            }
                            if (report.unrealizedFxGainMinor > 0) {
                                ReportLineRow("أرباح تقييم العملة غير المحققة (4902)", report.unrealizedFxGainMinor, isPositive = true)
                            }
                            if (report.unrealizedFxLossMinor > 0) {
                                ReportLineRow("خسائر تقييم العملة غير المحققة (5902)", report.unrealizedFxLossMinor, isPositive = false)
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                            ReportSubtotalRow("صافي أثر فروق العملات (Net FX)", report.totalFxNetMinor, isHighlight = true, isPositive = report.totalFxNetMinor >= 0)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BalanceSheetView(
    report: BalanceSheetReport?,
    onRefresh: () -> Unit
) {
    if (report == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("جاري توليد الميزانية العمومية IFRS...")
        }
        return
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Balance Status Banner
        item {
            val statusColor = if (report.isBalanced) SemanticIncomeGreen else SemanticExpenseRed
            Card(
                colors = CardDefaults.cardColors(containerColor = statusColor.copy(alpha = 0.15f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, statusColor, RoundedCornerShape(12.dp))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val balanceChecks = remember(report) {
                        listOf(
                            com.example.domain.report.ReconciliationCheck(
                                name = "معادلة الميزانية (الأصول = الخصوم + حقوق الملكية)",
                                expectedMinor = report.totalAssetsMinor,
                                actualMinor = report.totalLiabilitiesAndEquityMinor,
                                passed = (report.totalAssetsMinor == report.totalLiabilitiesAndEquityMinor),
                                note = "تطابق إجمالي الأصول مع مجموع الالتزامات وحقوق الشركاء"
                            ),
                            com.example.domain.report.ReconciliationCheck(
                                name = "صافي الأصول الثابتة الدفترية",
                                expectedMinor = report.netFixedAssetsMinor,
                                actualMinor = report.fixedAssetsCostMinor - report.accumulatedDepreciationMinor,
                                passed = (report.netFixedAssetsMinor == report.fixedAssetsCostMinor - report.accumulatedDepreciationMinor),
                                note = "تكلفة الأصول التاريخية ناقص مجمع الإهلاك المتراكم"
                            )
                        )
                    }
                    val balanceReconciliation = remember(balanceChecks) {
                        com.example.domain.report.ReconciliationSummary(balanceChecks)
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (report.isBalanced) "الميزانية متطابقة رياضياً (IFRS متوافقة)" else "تنبيه: عدم اتزان بين الأصول والخصوم",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = statusColor
                        )
                        Text(
                            text = "إجمالي الأصول = إجمالي الخصوم وحقوق الملكية (${Money(report.totalAssetsMinor, CurrencyCode.FUNCTIONAL).format()})",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    com.example.ui.components.ReconciliationStatusBadge(reconciliation = balanceReconciliation)
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث")
                    }
                }
            }
        }

        // 1. Assets (الأصول)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(title = "الأصول (Assets)")

                    Text("الأصول المتداولة (Current Assets):", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = BrandCyanPrimary)
                    ReportLineRow("النقدية بالصناديق والبنوك والمحافظ (1101 / 1102)", report.currentAssetsMinor, isPositive = true)
                    
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("الأصول غير المتداولة (Fixed Assets):", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = BrandCyanPrimary)
                    ReportLineRow("تكلفة أجهزة وأبراج الشبكة (1501)", report.fixedAssetsCostMinor, isPositive = true)
                    ReportLineRow("مجمع إهلاك الأصول (1599)", -report.accumulatedDepreciationMinor, isPositive = false)
                    ReportSubtotalRow("صافي الأصول الثابتة الدفترية", report.netFixedAssetsMinor, isHighlight = false)

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    ReportSubtotalRow("إجمالي الأصول (Total Assets)", report.totalAssetsMinor, isHighlight = true)
                }
            }
        }

        // 2. Liabilities (الخصوم)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(title = "الخصوم والالتزامات (Liabilities)")
                    ReportLineRow("أرصدة الموردين ومزودي الخدمة (2101)", report.currentLiabilitiesMinor, isPositive = false)
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    ReportSubtotalRow("إجمالي الخصوم (Total Liabilities)", report.totalLiabilitiesMinor, isHighlight = false)
                }
            }
        }

        // 3. Equity (حقوق الملكية)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(title = "حقوق الملكية (Equity)")
                    ReportLineRow("رأس المال التأسيسي (3101)", report.capitalMinor, isPositive = true)
                    ReportLineRow("جاري الشركاء والمساهمين (3201)", report.partnerCurrentMinor, isPositive = true)
                    ReportLineRow("الأرباح المحتجزة / المرحّلة (3301)", report.retainedEarningsMinor, isPositive = true)
                    ReportLineRow("أرباح / خسائر غير مقفلة (Unclosed Profit/Loss)", report.unclosedProfitMinor, isPositive = report.unclosedProfitMinor >= 0)
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    ReportSubtotalRow("إجمالي حقوق الملكية (Total Equity)", report.totalEquityMinor, isHighlight = false)
                }
            }
        }

        // Total Liabilities & Equity Check
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    ReportSubtotalRow("إجمالي الخصوم وحقوق الملكية", report.totalLiabilitiesAndEquityMinor, isHighlight = true)
                }
            }
        }
    }
}

@Composable
private fun AgingReportView(
    report: AgingReport?,
    onRefresh: () -> Unit
) {
    if (report == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("جاري استخراج تقرير أعمار الديون...")
        }
        return
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("إجمالي المديونيات المعلقة:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AmountText(
                        money = Money(report.totalReceivablesMinor, CurrencyCode.FUNCTIONAL),
                        semanticType = AmountSemanticType.INCOME,
                        fontSize = 22,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "تحديث")
                }
            }
        }

        item {
            AgingBucketCard(
                title = report.current0to30.bucketName,
                amountMinor = report.current0to30.amountMinor,
                count = report.current0to30.invoiceCount,
                color = SemanticIncomeGreen,
                description = "فواتير نظامية ضمن المهلة الائتمانية"
            )
        }

        item {
            AgingBucketCard(
                title = report.aging31to60.bucketName,
                amountMinor = report.aging31to60.amountMinor,
                count = report.aging31to60.invoiceCount,
                color = BrandCyanPrimary,
                description = "فواتير تحتاج متابعة أولية مع الوكلاء"
            )
        }

        item {
            AgingBucketCard(
                title = report.aging61to90.bucketName,
                amountMinor = report.aging61to90.amountMinor,
                count = report.aging61to90.invoiceCount,
                color = SemanticWarningAmber,
                description = "فواتير متأخرة تتطلب إيقاف منح كروت جديدة"
            )
        }

        item {
            AgingBucketCard(
                title = report.agingOver90.bucketName,
                amountMinor = report.agingOver90.amountMinor,
                count = report.agingOver90.invoiceCount,
                color = SemanticExpenseRed,
                description = "فواتير حرجة جداً معرضة لمخصص الديون المشكوك فيها"
            )
        }
    }
}

@Composable
private fun AgingBucketCard(
    title: String,
    amountMinor: Long,
    count: Int,
    color: Color,
    description: String
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(color)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                Surface(
                    color = color.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = "$count فاتورة",
                        fontSize = 11.sp,
                        color = color,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            AmountText(
                money = Money(amountMinor, CurrencyCode.FUNCTIONAL),
                semanticType = AmountSemanticType.NEUTRAL,
                fontSize = 18,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(description, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PartnerDividendsView(
    incomeReport: IncomeStatementReport?,
    balanceReport: BalanceSheetReport?,
    viewModel: AppViewModel
) {
    val netProfit = incomeReport?.netProfitMinor ?: 0L
    val retainedEarningsMinor by viewModel.retainedEarningsBalanceMinor.collectAsState()
    val org by viewModel.organization.collectAsState(initial = null)
    val partners by viewModel.allPartners.collectAsState(initial = emptyList())
    val activePartners = remember(partners) { partners.filter { it.isPartner && it.isActive } }

    val currentMode = com.example.core.model.EquityShareMode.fromString(org?.equityShareMode)

    var equitySummary by remember { mutableStateOf<com.example.domain.usecase.PartnerEquitySummary?>(null) }
    LaunchedEffect(activePartners, currentMode) {
        equitySummary = viewModel.partnerEquityUseCase.getEquitySummary()
        viewModel.refreshRetainedEarningsBalance()
    }

    val suggestedDistributableMinor = if (retainedEarningsMinor > 0L) retainedEarningsMinor else netProfit.coerceAtLeast(0L)
    var profitToDistributeText by remember(suggestedDistributableMinor) {
        mutableStateOf(if (suggestedDistributableMinor > 0L) (suggestedDistributableMinor / 100L).toString() else "0")
    }
    var distributionNotes by remember { mutableStateOf("توزيع أرباح دوري وفق معايير المحاسبة IFRS") }
    var isPosting by remember { mutableStateOf(false) }

    val parsedProfitMinor = (profitToDistributeText.toLongOrNull() ?: 0L) * 100L

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Hero Information Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("نظام توزيع أرباح الشركاء (Hare-Niemeyer)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        "تطبيق رياضي صارم لطريقة أكبر البواقي يضمن صفر بواقي تقريب وتوزيع الأرباح بالريال الكامل إلى جاري الشركاء (3201).",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("رصيد الأرباح المبقاة القابل للتوزيع (3301):", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        AmountText(
                            money = Money(retainedEarningsMinor, CurrencyCode.FUNCTIONAL),
                            semanticType = if (retainedEarningsMinor >= 0L) AmountSemanticType.INCOME else AmountSemanticType.EXPENSE,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("صافي أرباح السنة المالية الجارية (غير المقفلة):", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        AmountText(
                            money = Money(netProfit, CurrencyCode.FUNCTIONAL),
                            semanticType = if (netProfit >= 0L) AmountSemanticType.INCOME else AmountSemanticType.EXPENSE,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13
                        )
                    }
                }
            }
        }

        // Equity Mode Switcher
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(title = "نمط احتساب حصص الملكية (Equity Share Mode)")
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.example.core.model.EquityShareMode.values().forEach { mode ->
                            val isSelected = currentMode == mode
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { viewModel.setEquityShareMode(mode) }
                                    .border(
                                        BorderStroke(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                        RoundedCornerShape(10.dp)
                                    ),
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = mode.title,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        fontSize = 11.sp,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Profit Distribution Configuration & Partners Simulation
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeader(title = "المبلغ المراد توزيعه بالريال اليمني (YER)")

                    OutlinedTextField(
                        value = profitToDistributeText,
                        onValueChange = { profitToDistributeText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("المبلغ الإجمالي للتوزيع (DR 3301 / CR 3201)") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = distributionNotes,
                        onValueChange = { distributionNotes = it },
                        label = { Text("بيان قيد توزيع الأرباح") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Text("محاكاة الحصص لجميع الشركاء النشطين (${activePartners.size}):", fontWeight = FontWeight.Bold, fontSize = 13.sp)

                    if (activePartners.isEmpty()) {
                        Text("لا يوجد شركاء نشطون مسجلون في النظام.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    } else {
                        // Compute shares using PartnerEquityUseCase Hare-Niemeyer logic
                        val weights = activePartners.map { p ->
                            val weight = if (currentMode == com.example.core.model.EquityShareMode.DERIVED_FROM_CAPITAL) {
                                // Dynamic capital weight
                                val cap = equitySummary?.partners?.find { it.partnerId == p.id }?.historicalCapitalMinor ?: 0L
                                if (cap > 0L) cap else 1L
                            } else {
                                p.equityPercentageBasisPoints.toLong().coerceAtLeast(1L)
                            }
                            com.example.domain.usecase.PartnerWeight(p.id, p.name, weight)
                        }

                        val computedShares = if (parsedProfitMinor > 0L && weights.sumOf { it.weight } > 0L) {
                            try {
                                viewModel.partnerEquityUseCase.calculateHareNiemeyerDistribution(parsedProfitMinor, weights)
                            } catch (e: Exception) {
                                emptyList()
                            }
                        } else emptyList()

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            activePartners.forEach { partner ->
                                val share = computedShares.find { it.partnerPartyId == partner.id }
                                val shareAmountMinor = share?.amountMinor ?: 0L

                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text(partner.name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                            val bps = partner.equityPercentageBasisPoints
                                            val whole = bps / 100
                                            val frac = kotlin.math.abs(bps % 100)
                                            val pctStr = if (frac == 0) "$whole%" else "$whole.${frac.toString().padStart(2, '0')}%"
                                            Text(
                                                if (currentMode == com.example.core.model.EquityShareMode.DERIVED_FROM_CAPITAL) "حصة ديناميكية من رأس المال" else "نسبة متفق عليها: $pctStr",
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }

                                        AmountText(
                                            money = Money(shareAmountMinor, CurrencyCode.FUNCTIONAL),
                                            semanticType = AmountSemanticType.INCOME,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Button(
                            onClick = {
                                if (parsedProfitMinor > 0L) {
                                    isPosting = true
                                    val year = com.example.core.time.AppClock.todayLocalDate().year
                                    viewModel.executeProfitDistribution(
                                        fiscalYear = year,
                                        totalProfitMinor = parsedProfitMinor,
                                        notes = distributionNotes,
                                        onSuccess = { isPosting = false }
                                    )
                                }
                            },
                            enabled = parsedProfitMinor > 0L && !isPosting,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("ترحيل سند توزيع الأرباح إلى جاري الشركاء (DR 3301 / CR 3201)", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudSyncAndBackupView(viewModel: AppViewModel) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val profile by viewModel.currentUserProfile.collectAsState()
    val syncStatus by viewModel.syncStatus.collectAsState()
    val lastSyncTime by viewModel.lastSyncTimestamp.collectAsState()
    val autoSync by viewModel.autoSyncEnabled.collectAsState()
    val lastLocalBackupTime by viewModel.lastLocalBackupTime.collectAsState()
    val isBackupExporting by viewModel.isBackupExporting.collectAsState()
    val localBackupState by viewModel.localBackupState.collectAsState()

    var backupJson by remember { mutableStateOf("") }
    var restoreJsonText by remember { mutableStateOf("") }
    var showRestoreDialog by remember { mutableStateOf(false) }
    var showFileRestoreConfirmDialog by remember { mutableStateOf(false) }
    var selectedFileRestoreUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: android.net.Uri? ->
        if (uri != null) {
            selectedFileRestoreUri = uri
            showFileRestoreConfirmDialog = true
        }
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // 1. Google Account & Multi-Tenant ID Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.5f)), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(MikroTikCyan.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = null,
                                    tint = MikroTikCyan,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = if (profile != null) "حساب Google ومعرّف المزامنة (Tenant ID)" else "تسجيل الدخول بحساب Google",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = TextPrimaryDark
                                )
                                Text(
                                    text = "البريد الإلكتروني هو المعرّف الوحيد لعزل وتشفير بيانات شبكتك",
                                    fontSize = 11.sp,
                                    color = TextSecondaryDark
                                )
                            }
                        }

                        if (profile != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = StatusOnline.copy(alpha = 0.2f)
                            ) {
                                Text(
                                    "متصل ✓",
                                    color = StatusOnline,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = CyberBorder)

                    if (profile != null) {
                        // User Signed In Display
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("اسم الحساب:", color = TextSecondaryDark, fontSize = 12.sp)
                                Text(profile?.displayName ?: "", color = TextPrimaryDark, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("البريد الإلكتروني (المعرّف):", color = TextSecondaryDark, fontSize = 12.sp)
                                Text(
                                    profile?.email ?: "",
                                    color = MikroTikCyan,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("مسار العزل السحابي (Firestore):", color = TextSecondaryDark, fontSize = 11.sp)
                                Text(
                                    "users/${profile?.uid?.takeIf { it.isNotBlank() } ?: "غير مسجل"}",
                                    color = TextMutedDark,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }

                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedButton(
                                onClick = { viewModel.signOutGoogle() },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = SemanticExpenseRed),
                                border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.ExitToApp, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("تسجيل الخروج / تبديل الحساب")
                            }
                        }
                    } else {
                        // User Not Signed In - Prominent One-Tap Google Options
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "اضغط للدخول بحساب Google بنقرة واحدة لربط قاعدة بياناتك بسحابة Firebase المخصصة لك تلقائياً:",
                                fontSize = 12.sp,
                                color = TextSecondaryDark
                            )

                            Button(
                                onClick = {
                                    val activity = context.findActivity()
                                    if (activity != null) {
                                        viewModel.signInWithGoogle(activity)
                                    } else {
                                        viewModel.signInWithGoogleOneTap(context)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("btn_reports_google_one_tap")
                            ) {
                                Icon(Icons.Default.Person, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("الدخول بنقرة واحدة عبر حساب Google", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        // 2. Firebase Cloud Sync Hub Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(BorderStroke(1.dp, CyberBorder), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(StatusOnline.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.CloudSync, contentDescription = null, tint = StatusOnline, modifier = Modifier.size(22.dp))
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text("مركز المزامنة السحابية (Firebase Firestore)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimaryDark)
                                Text("مزامنة فورية ودقيقة للسندات، الفواتير، الأطراف، واليومية", fontSize = 11.sp, color = TextSecondaryDark)
                            }
                        }
                    }

                    // Sync Status Badge & Progress
                    Surface(
                        color = CyberDarkCardElevated,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("آخر مزامنة ناجحة:", color = TextSecondaryDark, fontSize = 12.sp)
                                Text(
                                    lastSyncTime ?: "لم تتم المزامنة بعد",
                                    color = if (lastSyncTime != null) StatusOnline else TextMutedDark,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }

                            when (val status = syncStatus) {
                                is SyncStatus.InProgress -> {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                        color = MikroTikCyan,
                                        trackColor = CyberBorder
                                    )
                                    Text(
                                        status.message,
                                        color = MikroTikCyan,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                is SyncStatus.Success -> {
                                    Text(
                                        "✓ اكتملت المزامنة بنجاح (${status.recordsSynced} سجل في سحابة Firebase)",
                                        color = StatusOnline,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                is SyncStatus.Error -> {
                                    Text(
                                        "⚠ ${status.errorMessage}",
                                        color = SemanticExpenseRed,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                is SyncStatus.Idle -> {
                                    Text(
                                        "الحالة: جاهز للمزامنة مع مسار المستأجر الخاص بك",
                                        color = TextSecondaryDark,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }

                    // Primary Full Cloud Sync Button
                    Button(
                        onClick = { viewModel.performCloudSync() },
                        colors = ButtonDefaults.buttonColors(containerColor = StatusOnline),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("مزامنة سحابية شاملة الآن (Full Cloud Sync)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }

                    // Directional Push and Pull Actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.performCloudSync() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.5f))
                        ) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("رفع للسحاب", color = MikroTikCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }

                        OutlinedButton(
                            onClick = { viewModel.performCloudPull() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFF3B82F6).copy(alpha = 0.5f))
                        ) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, tint = Color(0xFF3B82F6), modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("جلب من السحاب", color = Color(0xFF3B82F6), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    // Auto-sync Toggle Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("المزامنة التلقائية (Auto-Sync)", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = TextPrimaryDark)
                            Text("رفع السندات والفواتير والحركات إلى Firebase تلقائياً", fontSize = 10.sp, color = TextSecondaryDark)
                        }
                        Switch(
                            checked = autoSync,
                            onCheckedChange = { viewModel.setAutoSync(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = StatusOnline,
                                checkedTrackColor = StatusOnline.copy(alpha = 0.3f)
                            )
                        )
                    }
                }
            }
        }

        // 3. Local JSON Disaster Recovery Export & Share Section
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.35f)), RoundedCornerShape(16.dp))
                    .testTag("local_backup_share_card_reports")
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(MikroTikCyan.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Security, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(20.dp))
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "النسخ الاحتياطي المحلي والمشاركة (Offline Backup)",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = TextPrimaryDark
                                )
                                Text(
                                    text = "تأمين شامل بدون إنترنت كبديل آمن عند تعذر السحابة",
                                    fontSize = 11.sp,
                                    color = TextSecondaryDark
                                )
                            }
                        }
                    }

                    // Status Badge for Last Local Backup
                    Surface(
                        color = CyberDarkCardElevated,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("آخر نسخة محلية:", color = TextSecondaryDark, fontSize = 11.sp)
                            val backupTime = lastLocalBackupTime
                            if (backupTime != null && backupTime > 0) {
                                val formattedDate = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(backupTime))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = StatusOnline.copy(alpha = 0.15f)
                                ) {
                                    Text(
                                        text = "مؤمّن محلياً ✓ ($formattedDate)",
                                        color = StatusOnline,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = SemanticWarningAmber.copy(alpha = 0.15f)
                                ) {
                                    Text(
                                        text = "يوصى بإنشاء نسخة محلية لحفظ بياناتك",
                                        color = SemanticWarningAmber,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = "يشمل التصدير المضغوط (.json.gz): دليل الحسابات IFRS، الأطراف والوكلاء، الباقات، الخزائن، الفواتير، السندات، الأصول الثابتة، سجل اليومية، وأكواد وقوالب الكروت (دون الصور الثقيلة) مع التوقيع الرقمي SHA-256.",
                        fontSize = 11.sp,
                        color = TextSecondaryDark,
                        lineHeight = 16.sp
                    )

                    val activeLocalProgress = localBackupState
                    if (activeLocalProgress is com.example.ui.viewmodel.LocalBackupProgressState.InProgress) {
                        Surface(
                            color = MikroTikCyan.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = activeLocalProgress.message,
                                        color = MikroTikCyan,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    val safeLocalProgress = if (activeLocalProgress.progress.isFinite()) {
                                        activeLocalProgress.progress.coerceIn(0f, 1f)
                                    } else {
                                        0f
                                    }
                                    Text(
                                        text = "${(safeLocalProgress * 100).toInt()}%",
                                        color = MikroTikCyan,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                val safeLocalBarProgress = if (activeLocalProgress.progress.isFinite()) {
                                    activeLocalProgress.progress.coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                                LinearProgressIndicator(
                                    progress = { safeLocalBarProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp),
                                    color = MikroTikCyan,
                                    trackColor = MikroTikCyan.copy(alpha = 0.2f)
                                )
                            }
                        }
                    }

                    val appLockManager = remember(context) { com.example.util.AppLockManager.getInstance(context) }

                    // One-Tap Share Compressed Local Backup File
                    Button(
                        onClick = {
                            appLockManager.runWithSensitiveActionAuth(
                                context = context,
                                title = "تصدير النسخة الاحتياطية",
                                subtitle = "تحقق بالبصمة أو رمز قفل الهاتف لتصدير ومشاركة النسخة الاحتياطية",
                                onError = { err ->
                                    statusIsError = true
                                    statusMessage = err
                                },
                                onAuthorized = {
                                    statusIsError = false
                                    viewModel.exportAndShareLocalBackup(context) { success, msg ->
                                        statusIsError = !success
                                        statusMessage = msg
                                    }
                                }
                            )
                        },
                        enabled = !isBackupExporting,
                        colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("btn_share_local_backup_reports")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isBackupExporting) "جاري التجهيز بالخلفية..." else "نسخة مضغوطة ومشاركة (GZIP Backup)",
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }

                    // Secondary Action: Safe Copy JSON Text
                    OutlinedButton(
                        onClick = {
                            appLockManager.runWithSensitiveActionAuth(
                                context = context,
                                title = "تصدير النسخة الاحتياطية",
                                subtitle = "تحقق بالبصمة أو رمز قفل الهاتف لنسخ كود النسخة الاحتياطية",
                                onError = { err ->
                                    statusIsError = true
                                    statusMessage = err
                                },
                                onAuthorized = {
                                    viewModel.exportBackupForClipboard(
                                        onCopySafe = { json ->
                                            backupJson = json
                                            clipboard.setText(AnnotatedString(json))
                                            statusIsError = false
                                            statusMessage = "تم إنشاء النسخة ونسخها إلى الحافظة بنجاح (${json.length} حرف)"
                                        },
                                        onTooLarge = { warnMsg ->
                                            statusIsError = true
                                            statusMessage = warnMsg
                                        }
                                    )
                                }
                            )
                        },
                        enabled = !isBackupExporting,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("btn_copy_backup_json_reports")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("نسخ كود النسخة (JSON) إلى الحافظة", color = MikroTikCyan, fontSize = 12.sp)
                    }

                    if (backupJson.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = backupJson.take(250) + "...",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
            }
        }

        // 4. Local JSON Disaster Recovery Import Section
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(BorderStroke(1.dp, CyberBorder), RoundedCornerShape(16.dp))
                    .testTag("local_restore_card_reports")
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(title = "استعادة نسخة احتياطية محلية (.json.gz / .json)")
                    Text(
                        text = "تنبيه: ستخضع النسخة المسترجعة لفحص التوازن الرياضي IFRS والتحقق من التوقيع الرقمي تلقائياً قبل الحفظ.",
                        fontSize = 11.sp,
                        color = TextSecondaryDark
                    )

                    // Primary Restore: File Picker
                    Button(
                        onClick = { filePickerLauncher.launch("*/*") },
                        enabled = !isBackupExporting,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .testTag("btn_restore_file_reports")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("استعادة من ملف النسخة (.json.gz / .json)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }

                    HorizontalDivider(color = CyberBorder, modifier = Modifier.padding(vertical = 4.dp))

                    Text("أو لصق كود النسخة يدوياً:", fontSize = 11.sp, color = TextMutedDark)

                    OutlinedTextField(
                        value = restoreJsonText,
                        onValueChange = { restoreJsonText = it },
                        label = { Text("الصق نص النسخة الاحتياطية هنا") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedButton(
                        onClick = { showRestoreDialog = true },
                        enabled = !isBackupExporting && restoreJsonText.isNotBlank(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("بدء استعادة النسخة من النص الملصق", fontSize = 12.sp)
                    }
                }
            }
        }

        statusMessage?.let { msg ->
            item {
                val msgColor = if (statusIsError) SemanticExpenseRed else SemanticIncomeGreen
                Surface(
                    color = msgColor.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        color = msgColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }
    }

    if (showRestoreDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreDialog = false },
            title = { Text("تأكيد استعادة البيانات") },
            text = { Text("هل أنت متأكد من استعادة هذه النسخة؟ سيتم دمج أو استبدال البيانات والتحقق من صحة دفتر الأستاذ والتوقيع الرقمي.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.restoreBackup(restoreJsonText) {
                            showRestoreDialog = false
                            statusMessage = "تمت استعادة البيانات وتحديث أرصدة الخزائن بنجاح"
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticWarningAmber)
                ) { Text("تأكيد الاستعادة") }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreDialog = false }) { Text("إلغاء") }
            }
        )
    }

    val currentFileRestoreUri = selectedFileRestoreUri
    if (showFileRestoreConfirmDialog && currentFileRestoreUri != null) {
        val uri = currentFileRestoreUri
        AlertDialog(
            onDismissRequest = {
                showFileRestoreConfirmDialog = false
                selectedFileRestoreUri = null
            },
            icon = { Icon(Icons.Default.Security, contentDescription = null, tint = MikroTikCyan) },
            title = { Text("استعادة من ملف النسخة الاحتياطية", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("سيتم استيراد كافة السجلات وفحص مطابقة التوازن المحاسبي IFRS والتوقيع الرقمي للبيانات.")
                    Text(
                        text = "الملف: ${uri.lastPathSegment ?: "backup.json"}",
                        fontSize = 11.sp,
                        color = MikroTikCyan,
                        fontFamily = FontFamily.Monospace
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val currentUri = uri
                        showFileRestoreConfirmDialog = false
                        selectedFileRestoreUri = null
                        viewModel.restoreBackupFromUri(context, currentUri) { success, msg ->
                            statusIsError = !success
                            statusMessage = msg
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticWarningAmber)
                ) {
                    Text("بدء الاستعادة والتحقق")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showFileRestoreConfirmDialog = false
                    selectedFileRestoreUri = null
                }) {
                    Text("إلغاء")
                }
            }
        )
    }
}

@Composable
private fun ReportLineRow(
    title: String,
    amountMinor: Long,
    isPositive: Boolean = true
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        AmountText(
            money = Money(if (isPositive) amountMinor else -amountMinor, CurrencyCode.FUNCTIONAL),
            semanticType = if (isPositive) AmountSemanticType.INCOME else AmountSemanticType.EXPENSE,
            fontSize = 13,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun ReportSubtotalRow(
    title: String,
    amountMinor: Long,
    isHighlight: Boolean = false,
    isPositive: Boolean = true
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontWeight = if (isHighlight) FontWeight.Bold else FontWeight.SemiBold,
            fontSize = if (isHighlight) 15.sp else 13.sp,
            color = if (isHighlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
        AmountText(
            money = Money(if (isPositive) amountMinor else -amountMinor, CurrencyCode.FUNCTIONAL),
            semanticType = if (isHighlight) AmountSemanticType.INCOME else AmountSemanticType.NEUTRAL,
            fontSize = if (isHighlight) 16 else 14,
            fontWeight = FontWeight.Bold
        )
    }
}
