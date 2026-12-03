package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import com.example.ui.components.ReportExportButtons
import com.example.util.ReportExportManager
import com.example.util.ReportsCsvGenerator
import com.example.util.ReportsPdfGenerator
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.CurrencyCode
import com.example.core.model.Money
import com.example.core.time.FiscalCalendar
import com.example.domain.report.MonthClosingStatus
import com.example.domain.report.MonthlyComparisonResult
import com.example.domain.report.MonthlyProfitItem
import com.example.domain.report.MonthlyProfitReport
import com.example.domain.report.MonthlyProfitStatus
import com.example.domain.report.calculateMonthlyComparison
import com.example.ui.components.AmountSemanticType
import com.example.ui.components.AmountText
import com.example.ui.components.ReconciliationStatusBadge
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.viewmodel.AppViewModel
import com.example.core.time.AppClock
import java.time.LocalDate

@Composable
fun MonthlyProfitReportView(
    viewModel: AppViewModel,
    modifier: Modifier = Modifier
) {
    val currentYear = remember { AppClock.todayLocalDate().year }
    var selectedFiscalYear by remember { mutableIntStateOf(currentYear) }
    var selectedMonthIndex by remember { mutableIntStateOf(AppClock.todayLocalDate().monthValue) }
    var statusDialogMonth by remember { mutableStateOf<MonthlyProfitItem?>(null) }

    val reportState by viewModel.monthlyProfitReport.collectAsState()

    LaunchedEffect(selectedFiscalYear) {
        viewModel.loadMonthlyProfitReport(selectedFiscalYear)
    }

    val report = reportState

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("monthly_profit_report_view")
    ) {
        // Fiscal Year + Month Selector Top Header
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, CyberBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.ReceiptLong,
                                contentDescription = null,
                                tint = MikroTikCyan,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "التقرير الشهري وتوزيع الأرباح",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimaryDark
                            )
                        }

                        // Year Selector Controls
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { selectedFiscalYear-- },
                                modifier = Modifier.testTag("prev_year_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "السنة السابقة")
                            }
                            Text(
                                text = "$selectedFiscalYear",
                                fontWeight = FontWeight.Black,
                                fontSize = 16.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextPrimaryDark,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                            IconButton(
                                onClick = { selectedFiscalYear++ },
                                modifier = Modifier.testTag("next_year_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "السنة التالية")
                            }
                        }
                    }

                    if (report != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        // Top Month Selector Chips (Easy Month + Year selection right at the top)
                        val monthChipsScroll = rememberScrollState()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(monthChipsScroll),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            report.months.forEach { m ->
                                FilterChip(
                                    selected = m.monthIndex == selectedMonthIndex,
                                    onClick = { selectedMonthIndex = m.monthIndex },
                                    label = { Text(m.monthName, fontSize = 11.sp) },
                                    modifier = Modifier.testTag("month_chip_${m.monthIndex}")
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "حالة سلامة واتزان الأشهر:",
                                fontSize = 12.sp,
                                color = TextSecondaryDark
                            )
                            ReconciliationStatusBadge(reconciliation = report.reconciliation)
                        }
                    }
                }
            }
        }

        if (report != null) {
            val selectedItem = report.months.find { it.monthIndex == selectedMonthIndex } ?: report.months.first()
            val prevMonthItem = if (selectedItem.monthIndex > 1) {
                report.months.find { it.monthIndex == selectedItem.monthIndex - 1 }
            } else null

            item {
                val context = LocalContext.current
                ReportExportButtons(
                    onExportPdf = {
                        val pdf = ReportsPdfGenerator.generateMonthlyProfitPdf(
                            context = context,
                            report = report,
                            selectedMonthIndex = selectedItem.monthIndex
                        )
                        ReportExportManager.sharePdf(
                            context,
                            pdf,
                            "تقرير شهر ${selectedItem.monthName} ${report.fiscalYear}"
                        )
                    },
                    onExportCsv = {
                        val csv = ReportsCsvGenerator.generateMonthlyProfitCsv(
                            context = context,
                            report = report,
                            selectedMonthIndex = selectedItem.monthIndex
                        )
                        ReportExportManager.shareCsv(
                            context,
                            csv,
                            "تقرير شهر ${selectedItem.monthName} ${report.fiscalYear}"
                        )
                    },
                    tagPrefix = "monthly_profit"
                )
            }

            // Selected Month Executive Summary (Sales, Expenses, Receivables/Debt, Net Profit/Loss)
            item {
                SelectedMonthSummaryCard(
                    selectedMonth = selectedItem,
                    previousMonth = prevMonthItem,
                    onStatusClick = { statusDialogMonth = selectedItem }
                )
            }

            // Selected Month Partner Distribution Table (Share %, Month Profit/Loss Share, Month Drawings, Net Due)
            item {
                MonthlyPartnerDistributionCard(selectedMonth = selectedItem)
            }

            // Full Year Summary Hero Card
            item {
                YearSummaryHeroCard(report = report)
            }

            // Month Comparison Details
            item {
                MonthComparisonSection(
                    selectedMonth = selectedItem,
                    previousMonth = prevMonthItem,
                    onStatusClick = { statusDialogMonth = selectedItem }
                )
            }

            // 12-Month Matrix
            item {
                TwelveMonthMatrixSection(
                    months = report.months,
                    selectedMonthIndex = selectedMonthIndex,
                    onMonthClicked = { selectedMonthIndex = it },
                    onStatusClicked = { statusDialogMonth = it }
                )
            }

            // Annual Partner Share Estimation Card
            item {
                PartnerShareEstimationCard(
                    totalNetProfitMinor = report.yearTotalNetProfitMinor,
                    selectedMonthProfitMinor = selectedItem.netProfitMinor,
                    partnerShares = report.partnerShares,
                    selectedMonthName = selectedItem.monthName
                )
            }
        } else {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("جاري استخراج تفكيك الأرباح الشهرية للشبكة...", color = TextSecondaryDark)
                }
            }
        }
    }

    statusDialogMonth?.let { item ->
        MonthStatusDetailsDialog(
            item = item,
            onDismiss = { statusDialogMonth = null }
        )
    }
}

@Composable
private fun YearSummaryHeroCard(report: MonthlyProfitReport) {
    val isProfit = report.yearTotalNetProfitMinor >= 0L
    val statusColor = if (isProfit) SemanticIncomeGreen else SemanticExpenseRed

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, statusColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isProfit) "إجمالي صافي أرباح السنة المالية" else "إجمالي صافي خسائر السنة المالية",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = TextPrimaryDark
                )
                Icon(
                    imageVector = if (isProfit) Icons.Default.TrendingUp else Icons.Default.TrendingDown,
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            AmountText(
                money = Money(report.yearTotalNetProfitMinor, CurrencyCode.FUNCTIONAL),
                semanticType = if (isProfit) AmountSemanticType.INCOME else AmountSemanticType.EXPENSE,
                fontSize = 26,
                fontWeight = FontWeight.Black
            )

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = CyberBorder)
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("إجمالي الإيرادات الصافية", fontSize = 11.sp, color = TextSecondaryDark)
                    Text(
                        Money(report.yearTotalNetRevenueMinor, CurrencyCode.FUNCTIONAL).format(),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextPrimaryDark
                    )
                }

                Column {
                    Text("تكلفة اشتراكات الإنترنت (5101)", fontSize = 11.sp, color = TextSecondaryDark)
                    Text(
                        Money(report.yearTotalDirectIspCostMinor, CurrencyCode.FUNCTIONAL).format(),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        color = SemanticExpenseRed
                    )
                }

                Column {
                    Text("مجمل الربح", fontSize = 11.sp, color = TextSecondaryDark)
                    Text(
                        Money(report.yearTotalGrossProfitMinor, CurrencyCode.FUNCTIONAL).format(),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        color = BrandCyanPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectedMonthSummaryCard(
    selectedMonth: MonthlyProfitItem,
    previousMonth: MonthlyProfitItem?,
    onStatusClick: (() -> Unit)? = null
) {
    val isProfit = selectedMonth.netProfitMinor >= 0L
    val profitColor = if (isProfit) SemanticIncomeGreen else SemanticExpenseRed

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, MikroTikCyan.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("selected_month_summary_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "ملخص المشروع — ${selectedMonth.monthName} ${selectedMonth.fiscalYear}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = TextPrimaryDark
                    )
                    Text(
                        text = "المبيعات • المصروفات • المديونية (1201) • صافي النتيجة",
                        fontSize = 10.sp,
                        color = TextSecondaryDark
                    )
                }
                MonthStatusChip(status = selectedMonth.status, onClick = onStatusClick)
            }

            // Row 1: Total Sales & Total Expenses
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CyberDarkCardElevated,
                    border = androidx.compose.foundation.BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("selected_month_sales")
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("إجمالي المبيعات", fontSize = 10.sp, color = TextSecondaryDark)
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = Money(selectedMonth.netRevenueMinor, CurrencyCode.FUNCTIONAL).format(),
                            fontWeight = FontWeight.Black,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            color = SemanticIncomeGreen
                        )
                        Text(
                            text = "صافي إيرادات الشهر",
                            fontSize = 9.sp,
                            color = TextMutedDark
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CyberDarkCardElevated,
                    border = androidx.compose.foundation.BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("selected_month_expenses")
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("إجمالي المصروفات", fontSize = 10.sp, color = TextSecondaryDark)
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = Money(selectedMonth.totalExpensesMinor, CurrencyCode.FUNCTIONAL).format(),
                            fontWeight = FontWeight.Black,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            color = SemanticExpenseRed
                        )
                        Text(
                            text = "إنترنت + تشغيل + إهلاك",
                            fontSize = 9.sp,
                            color = TextMutedDark
                        )
                    }
                }
            }

            // Row 2: Monthly & Cumulative Receivables (1201) + Monthly Net Profit/Loss
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CyberDarkCardElevated,
                    border = androidx.compose.foundation.BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("selected_month_receivables")
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("إجمالي المديونية (الشهر)", fontSize = 10.sp, color = TextSecondaryDark)
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = Money(selectedMonth.monthlyReceivablesNetMinor, CurrencyCode.FUNCTIONAL).format(),
                            fontWeight = FontWeight.Black,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            color = SemanticWarningAmber
                        )
                        Text(
                            text = "التراكمي بنهاية الشهر: ${Money(selectedMonth.cumulativeReceivablesMinor, CurrencyCode.FUNCTIONAL).format()}",
                            fontSize = 9.sp,
                            color = TextMutedDark
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isProfit) CyberDarkCardElevated else SemanticExpenseRed.copy(alpha = 0.14f),
                    border = androidx.compose.foundation.BorderStroke(1.2.dp, profitColor.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("selected_month_net_profit")
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = if (isProfit) "إجمالي صافي الأرباح" else "صافي خسارة الشهر",
                            fontSize = 10.sp,
                            fontWeight = if (isProfit) FontWeight.Normal else FontWeight.Bold,
                            color = if (isProfit) TextSecondaryDark else SemanticExpenseRed
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = Money(selectedMonth.netProfitMinor, CurrencyCode.FUNCTIONAL).format(),
                            fontWeight = FontWeight.Black,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            color = profitColor
                        )
                        val deltaText = if (previousMonth != null) {
                            val diff = selectedMonth.netProfitMinor - previousMonth.netProfitMinor
                            "عن السابق: ${if (diff >= 0) "+" else ""}${Money(diff, CurrencyCode.FUNCTIONAL).format()}"
                        } else {
                            "الهامش: ${formatBps(selectedMonth.netMarginBasisPoints)}"
                        }
                        Text(
                            text = deltaText,
                            fontSize = 9.sp,
                            color = TextMutedDark
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthlyPartnerDistributionCard(
    selectedMonth: MonthlyProfitItem
) {
    val isLossMonth = selectedMonth.netProfitMinor < 0L
    val distributions = selectedMonth.partnerDistributions

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = if (isLossMonth) SemanticExpenseRed.copy(alpha = 0.55f) else CyberBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("monthly_partner_distribution_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Group,
                        contentDescription = null,
                        tint = if (isLossMonth) SemanticExpenseRed else MikroTikCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isLossMonth) {
                            "توزيع خسارة شهر ${selectedMonth.monthName} على الشركاء"
                        } else {
                            "توزيع أرباح شهر ${selectedMonth.monthName} على الشركاء"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimaryDark
                    )
                }

                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isLossMonth) SemanticExpenseRed.copy(alpha = 0.16f) else MikroTikCyan.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = if (isLossMonth) "شهر خسارة" else "Hare-Niemeyer",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isLossMonth) SemanticExpenseRed else MikroTikCyan,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (isLossMonth) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SemanticExpenseRed.copy(alpha = 0.12f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = SemanticExpenseRed,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "هذا الشهر سجل صافي خسارة (${Money(selectedMonth.netProfitMinor, CurrencyCode.FUNCTIONAL).format()})؛ يظهر نصيب كل شريك من الخسارة منفصلاً عن مسحوباته الجارية دون المساس برأس المال.",
                            fontSize = 10.sp,
                            color = SemanticExpenseRed
                        )
                    }
                }
            }

            if (distributions.isEmpty()) {
                Text(
                    text = "لا يوجد شركاء نشطون مسجلون لعرض جدول التوزيع الشهري.",
                    fontSize = 12.sp,
                    color = TextMutedDark,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
            } else {
                // Header Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(CyberDarkCardElevated)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("الشريك (%)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TextSecondaryDark, modifier = Modifier.weight(1.3f))
                    Text(
                        if (isLossMonth) "نصيب الخسارة" else "نصيب الأرباح",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextSecondaryDark,
                        modifier = Modifier.weight(1f)
                    )
                    Text("مسحوبات الشهر", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TextSecondaryDark, modifier = Modifier.weight(1f))
                    Text("صافي الشهر", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TextSecondaryDark, modifier = Modifier.weight(1.1f))
                }

                distributions.forEach { dist ->
                    val shareColor = if (dist.monthProfitShareMinor >= 0L) SemanticIncomeGreen else SemanticExpenseRed
                    val netColor = if (dist.netDueForMonthMinor >= 0L) MikroTikCyan else SemanticExpenseRed

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .testTag("monthly_dist_row_${dist.partnerPartyId}")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1.3f)) {
                                Text(dist.partnerName, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = TextPrimaryDark)
                                Text(formatBps(dist.equityPercentageBasisPoints), fontSize = 10.sp, color = MikroTikCyan, fontFamily = FontFamily.Monospace)
                            }
                            Text(
                                text = Money(dist.monthProfitShareMinor, CurrencyCode.FUNCTIONAL).format(false),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = shareColor,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = Money(dist.monthDrawingsMinor, CurrencyCode.FUNCTIONAL).format(false),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                                color = if (dist.monthDrawingsMinor > 0L) SemanticWarningAmber else TextSecondaryDark,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = Money(dist.netDueForMonthMinor, CurrencyCode.FUNCTIONAL).format(false),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = netColor,
                                modifier = Modifier.weight(1.1f)
                            )
                        }
                        if (dist.isOverdrawnForMonth || dist.isLossMonth) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = dist.statusLabelAr,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = SemanticExpenseRed
                            )
                        }
                    }
                    HorizontalDivider(color = CyberBorder.copy(alpha = 0.35f), thickness = 0.5.dp)
                }

                // Totals Verification Footer
                val totalShares = distributions.sumOf { it.monthProfitShareMinor }
                val totalDrawings = distributions.sumOf { it.monthDrawingsMinor }
                val totalNet = distributions.sumOf { it.netDueForMonthMinor }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(MikroTikCyan.copy(alpha = 0.10f))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("الإجمالي", fontSize = 11.sp, fontWeight = FontWeight.Black, color = TextPrimaryDark, modifier = Modifier.weight(1.3f))
                    Text(
                        text = Money(totalShares, CurrencyCode.FUNCTIONAL).format(false),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = if (totalShares >= 0L) SemanticIncomeGreen else SemanticExpenseRed,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = Money(totalDrawings, CurrencyCode.FUNCTIONAL).format(false),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = SemanticWarningAmber,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = Money(totalNet, CurrencyCode.FUNCTIONAL).format(false),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        color = if (totalNet >= 0L) MikroTikCyan else SemanticExpenseRed,
                        modifier = Modifier.weight(1.1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun MonthComparisonSection(
    selectedMonth: MonthlyProfitItem,
    previousMonth: MonthlyProfitItem?,
    onStatusClick: (() -> Unit)? = null
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, CyberBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.SwapVert, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "مقارنة أرباح شهر: ${selectedMonth.monthName}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = TextPrimaryDark
                    )
                }

                MonthStatusChip(status = selectedMonth.status, onClick = onStatusClick)
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Comparison Details
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Current Month Box
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = CyberDarkCardElevated,
                    border = androidx.compose.foundation.BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.weight(1f).padding(end = 4.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("ربح الشهر الحالي", fontSize = 11.sp, color = TextSecondaryDark)
                        Text(
                            Money(selectedMonth.netProfitMinor, CurrencyCode.FUNCTIONAL).format(),
                            fontWeight = FontWeight.Black,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (selectedMonth.netProfitMinor >= 0) SemanticIncomeGreen else SemanticExpenseRed
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "الهامش: ${formatBps(selectedMonth.netMarginBasisPoints)}",
                            fontSize = 10.sp,
                            color = TextMutedDark
                        )
                    }
                }

                // Previous Month Box
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = CyberDarkCardElevated,
                    border = androidx.compose.foundation.BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("الشهر السابق", fontSize = 11.sp, color = TextSecondaryDark)
                        val prevAmount = previousMonth?.netProfitMinor
                        Text(
                            if (prevAmount != null) Money(prevAmount, CurrencyCode.FUNCTIONAL).format() else "لا يوجد",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            color = TextPrimaryDark
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        if (previousMonth != null) {
                            val diff = selectedMonth.netProfitMinor - previousMonth.netProfitMinor
                            val isPos = diff >= 0
                            Text(
                                "الفارق: ${if (isPos) "+" else ""}${Money(diff, CurrencyCode.FUNCTIONAL).format()}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isPos) SemanticIncomeGreen else SemanticExpenseRed,
                                fontFamily = FontFamily.Monospace
                            )
                        } else {
                            Text("-", fontSize = 10.sp, color = TextMutedDark)
                        }
                    }
                }

                // Cumulative Up to Month Box
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = CyberDarkCardElevated,
                    border = androidx.compose.foundation.BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.weight(1f).padding(start = 4.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("التراكمي حتى الشهر", fontSize = 11.sp, color = TextSecondaryDark)
                        Text(
                            Money(selectedMonth.cumulativeProfitMinor, CurrencyCode.FUNCTIONAL).format(),
                            fontWeight = FontWeight.Black,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (selectedMonth.cumulativeProfitMinor >= 0) BrandCyanPrimary else SemanticExpenseRed
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("من بداية السنة", fontSize = 10.sp, color = TextMutedDark)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "ملاحظة الحالة: ${selectedMonth.status.reason}",
                fontSize = 11.sp,
                color = TextSecondaryDark
            )
        }
    }
}

@Composable
private fun TwelveMonthMatrixSection(
    months: List<MonthlyProfitItem>,
    selectedMonthIndex: Int,
    onMonthClicked: (Int) -> Unit,
    onStatusClicked: (MonthlyProfitItem) -> Unit = {}
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, CyberBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "مصفوفة الشهور الـ 12 والأرباح التراكمية",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = TextPrimaryDark
            )
            Text(
                text = "اضغط على أي شهر لعرض تحليله المقارن وتفاصيله، أو على شارة الحالة لعرض أسبابها",
                fontSize = 11.sp,
                color = TextSecondaryDark
            )

            Spacer(modifier = Modifier.height(10.dp))

            months.forEach { month ->
                MonthlyRowItem(
                    item = month,
                    isSelected = month.monthIndex == selectedMonthIndex,
                    onClick = { onMonthClicked(month.monthIndex) },
                    onStatusClick = { onStatusClicked(month) }
                )
                HorizontalDivider(color = CyberBorder.copy(alpha = 0.5f), thickness = 0.5.dp)
            }
        }
    }
}

@Composable
private fun MonthlyRowItem(
    item: MonthlyProfitItem,
    isSelected: Boolean,
    onClick: () -> Unit,
    onStatusClick: (() -> Unit)? = null
) {
    val isProfit = item.netProfitMinor >= 0L
    val bgColor = if (isSelected) MikroTikCyan.copy(alpha = 0.10f) else Color.Transparent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 6.dp)
            .testTag("month_row_${item.monthIndex}"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1.2f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.monthName,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = if (isSelected) MikroTikCyan else TextPrimaryDark
                )
                Spacer(modifier = Modifier.width(6.dp))
                MonthStatusBadgeMini(status = item.status.status, onClick = onStatusClick)
            }
            Text(
                text = "إيراد: ${Money(item.netRevenueMinor, CurrencyCode.FUNCTIONAL).format()} • تكلفة: ${Money(item.directIspCostMinor, CurrencyCode.FUNCTIONAL).format()}",
                fontSize = 10.sp,
                color = TextSecondaryDark,
                fontFamily = FontFamily.Monospace
            )
        }

        Column(horizontalAlignment = Alignment.End, modifier = Modifier.weight(1f)) {
            Text(
                text = Money(item.netProfitMinor, CurrencyCode.FUNCTIONAL).format(),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                color = if (isProfit) SemanticIncomeGreen else SemanticExpenseRed
            )
            Text(
                text = "تراكمي: ${Money(item.cumulativeProfitMinor, CurrencyCode.FUNCTIONAL).format()}",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = if (item.cumulativeProfitMinor >= 0) TextSecondaryDark else SemanticExpenseRed
            )
        }
    }
}

@Composable
private fun PartnerShareEstimationCard(
    totalNetProfitMinor: Long,
    selectedMonthProfitMinor: Long,
    partnerShares: List<com.example.domain.report.PartnerProfitShare>,
    selectedMonthName: String
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, CyberBorder),
        modifier = Modifier.fillMaxWidth().testTag("partner_estimation_card")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Group, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "تقدير حصص الشركاء (معادلة أكبر البواقي)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimaryDark
                    )
                }

                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = CyberDarkCardElevated
                ) {
                    Text(
                        text = "إحصائي فقط",
                        fontSize = 10.sp,
                        color = TextMutedDark,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "توزيع تقريبي لصافي أرباح السنة (${Money(totalNetProfitMinor, CurrencyCode.FUNCTIONAL).format()}) على الشركاء بدون أي باقي تدوير.",
                fontSize = 11.sp,
                color = TextSecondaryDark
            )

            Spacer(modifier = Modifier.height(10.dp))

            if (partnerShares.isEmpty()) {
                Text(
                    text = "لم يتم تسجيل أي شركاء أو حصص ملكية في النظام بعد.",
                    fontSize = 12.sp,
                    color = TextMutedDark,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                partnerShares.forEach { share ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(share.partnerName, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = TextPrimaryDark)
                            Text("نسبة الحصة: ${formatBps(share.equityPercentageBasisPoints)}", fontSize = 10.sp, color = TextMutedDark)
                        }

                        Text(
                            Money(share.estimatedShareMinor, CurrencyCode.FUNCTIONAL).format(),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (share.estimatedShareMinor >= 0) SemanticIncomeGreen else SemanticExpenseRed
                        )
                    }
                    HorizontalDivider(color = CyberBorder.copy(alpha = 0.3f), thickness = 0.5.dp)
                }
            }
        }
    }
}

@Composable
private fun MonthStatusChip(
    status: MonthlyProfitStatus,
    onClick: (() -> Unit)? = null
) {
    val (text, color) = when (status.status) {
        MonthClosingStatus.FINAL -> "نهائي ✓" to SemanticIncomeGreen
        MonthClosingStatus.PROVISIONAL -> "مؤقت ⚠️" to SemanticWarningAmber
        MonthClosingStatus.IN_PROGRESS -> "قيد التشغيل ⚡" to BrandCyanPrimary
        MonthClosingStatus.DRAFT -> "مؤقت ⚠️" to SemanticWarningAmber
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.15f),
        border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = 0.4f)),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = text,
                color = color,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            if (onClick != null) {
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = "عرض أسباب الحالة",
                    tint = color,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@Composable
private fun MonthStatusBadgeMini(
    status: MonthClosingStatus,
    onClick: (() -> Unit)? = null
) {
    val (text, color) = when (status) {
        MonthClosingStatus.FINAL -> "✓" to SemanticIncomeGreen
        MonthClosingStatus.PROVISIONAL -> "!" to SemanticWarningAmber
        MonthClosingStatus.IN_PROGRESS -> "•" to BrandCyanPrimary
        MonthClosingStatus.DRAFT -> "!" to SemanticWarningAmber
    }

    Surface(
        shape = RoundedCornerShape(4.dp),
        color = color.copy(alpha = 0.2f),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

@Composable
private fun MonthStatusDetailsDialog(
    item: MonthlyProfitItem,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = MikroTikCyan,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "حالة إقفال ${item.monthName} ${item.fiscalYear}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("التصنيف:", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    MonthStatusChip(status = item.status)
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Text(
                    text = "الأسباب ومحددات الاعتماد المحاسبي:",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )

                val reasons = item.status.reasonsList.ifEmpty { listOf(item.status.reason) }
                reasons.forEach { r ->
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (item.status.status == MonthClosingStatus.FINAL) "✓" else "⚠️",
                            color = if (item.status.status == MonthClosingStatus.FINAL) SemanticIncomeGreen else SemanticWarningAmber,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        Text(
                            text = r,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("إغلاق", fontWeight = FontWeight.Bold)
            }
        }
    )
}

private fun formatBps(bps: Int): String {
    val isNeg = bps < 0
    val absBps = if (isNeg) -bps else bps
    val whole = absBps / 100
    val frac = absBps % 100
    val fracStr = if (frac < 10) "0$frac" else "$frac"
    return "${if (isNeg) "-" else ""}$whole.$fracStr%"
}
