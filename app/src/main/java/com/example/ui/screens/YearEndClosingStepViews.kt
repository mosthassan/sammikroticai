package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PlaylistAddCheck
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.core.model.Money
import com.example.domain.usecase.FiscalPeriodMonthState
import com.example.domain.usecase.ReadinessSeverity
import com.example.domain.usecase.TreasurySnapshotItem
import com.example.domain.usecase.YearEndClosingExecutionResult
import com.example.domain.usecase.YearEndClosingOverview
import com.example.ui.theme.BrandCyanContainer
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark

// =========================================================================
// STEP 1: فحص الجاهزية، الجرد، الإهلاك، وملخص الأرصدة الدائمة
// =========================================================================
@Composable
internal fun YearEndReadinessStepView(
    overview: YearEndClosingOverview,
    isBusy: Boolean,
    onRunRemainingDepreciation: () -> Unit,
    onOpenTreasuryReconcile: (TreasurySnapshotItem) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Readiness Checklist Card
        WizardSectionCard(
            title = "فحص الجاهزية المحاسبية (${overview.fiscalYear})",
            icon = Icons.Default.PlaylistAddCheck,
            accent = MikroTikCyan
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                overview.readinessChecks.forEach { check ->
                    val (tint, bg, icon) = when (check.severity) {
                        ReadinessSeverity.PASS -> Triple(StatusOnline, StatusOnlineBg, Icons.Default.CheckCircle)
                        ReadinessSeverity.WARNING -> Triple(SemanticWarningAmber, StatusWarningBg, Icons.Default.Warning)
                        ReadinessSeverity.BLOCKER -> Triple(SemanticExpenseRed, StatusOfflineBg, Icons.Default.Error)
                    }
                    Surface(
                        color = bg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, tint.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ye_check_${check.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = check.titleAr,
                                    color = TextPrimaryDark,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = check.detailAr,
                                    color = TextSecondaryDark,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }

                if (overview.pendingDepreciationAssets.isNotEmpty() && !overview.isFullyClosed) {
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = onRunRemainingDepreciation,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("ye_btn_run_depreciation")
                    ) {
                        Text(
                            text = "ترحيل إهلاك نهاية العام لـ ${overview.pendingDepreciationAssets.size} أصل الآن",
                            color = SemanticWarningAmber,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.5.sp
                        )
                    }
                }
            }
        }

        // Treasuries Cash Count & Reconciliation Card
        WizardSectionCard(
            title = "جرد ومطابقة الصناديق والبنوك",
            icon = Icons.Default.AccountBalanceWallet,
            accent = SemanticIncomeGreen
        ) {
            if (overview.treasuries.isEmpty()) {
                Text(
                    text = "لا توجد صناديق نشطة مسجّلة.",
                    color = TextSecondaryDark,
                    fontSize = 12.sp
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    overview.treasuries.forEach { tr ->
                        Surface(
                            color = CyberDarkSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CyberBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tr.name,
                                        color = TextPrimaryDark,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "الدفتري: ${Money(tr.origBalanceMinor, tr.currency).format()}",
                                        color = MikroTikCyan,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (tr.currency != CurrencyCode.FUNCTIONAL) {
                                        Text(
                                            text = "المقابل المحلي: ${Money(tr.baseBalanceMinor, CurrencyCode.FUNCTIONAL).format()}",
                                            color = TextMutedDark,
                                            fontSize = 10.5.sp
                                        )
                                    }
                                }
                                if (!overview.isFullyClosed) {
                                    OutlinedButton(
                                        onClick = { onOpenTreasuryReconcile(tr) },
                                        enabled = !isBusy,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.6f)),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("ye_btn_reconcile_${tr.treasuryId}")
                                    ) {
                                        Text("مطابقة جرد", color = BrandCyanPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Permanent Accounts Automatic Carry-Forward Preview
        WizardSectionCard(
            title = "الأرصدة الدائمة المرحّلة تلقائياً إلى ${overview.nextFiscalYear}",
            icon = Icons.Default.Inventory2,
            accent = BrandCyanPrimary
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "بفضل معمارية دفتر الأستاذ المستمر، تنتقل أرصدة الصناديق والعملاء والموردين والأصول وكميات مخزون الكروت تلقائياً إلى سنة ${overview.nextFiscalYear} دون الحاجة لإدخال قيد افتتاحي يدوي أو تكرار الأرصدة.",
                    color = TextSecondaryDark,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp
                )
                SummaryMetricRow("ذمم العملاء والوكلاء (1201)", Money(overview.totalReceivablesMinor, CurrencyCode.FUNCTIONAL).format(), MikroTikCyan)
                SummaryMetricRow("ذمم الموردين (2101)", Money(overview.totalPayablesMinor, CurrencyCode.FUNCTIONAL).format(), SemanticWarningAmber)
                SummaryMetricRow("صافي الأصول الثابتة (1501 - 1599)", Money(overview.netFixedAssetsMinor, CurrencyCode.FUNCTIONAL).format(), TextPrimaryDark)
                val totalCardsQty = overview.cardStocks.sumOf { it.remainingQty }
                SummaryMetricRow(
                    label = "مخزون الكروت المرحّل (${overview.cardStocks.size} فئة)",
                    value = "$totalCardsQty كرت",
                    valueColor = SemanticIncomeGreen
                )
            }
        }
    }
}

// =========================================================================
// STEP 2: إعادة تقييم العملات الأجنبية (IAS 21)
// =========================================================================
@Composable
internal fun YearEndRevaluationStepView(
    overview: YearEndClosingOverview,
    isBusy: Boolean,
    onRunPeriodicRevaluation: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        WizardSectionCard(
            title = "إعادة تقييم البنود النقدية بالعملات الأجنبية (IAS 21)",
            icon = Icons.Default.CurrencyExchange,
            accent = SemanticWarningAmber
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "يُعيد النظام تقييم الصناديق الأجنبية وذمم العملاء والموردين بالعملات الأجنبية فقط وفق أسعار الصرف المعتمدة لمنطقة (${overview.activeRateZone.arabicName} - ${overview.activeRateZone.name}) بتاريخ نهاية ${overview.fiscalYear}، ولا يمس الأصول الثابتة أو رأس المال التاريخي.",
                    color = TextSecondaryDark,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp
                )

                Surface(
                    color = CyberDarkSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ye_reval_rates_summary")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "منطقة التقييم المعتمدة: ${overview.activeRateZone.arabicName} (${overview.activeRateZone.name})",
                            color = MikroTikCyan,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        overview.activeUsdRateMicros?.let { usdMicros ->
                            SummaryMetricRow(
                                label = "الدولار (USD):",
                                value = "${ExchangeRate.formatRateMicros(usdMicros)} ر.ي",
                                valueColor = TextPrimaryDark
                            )
                        }
                        overview.activeSarRateMicros?.let { sarMicros ->
                            SummaryMetricRow(
                                label = "السعودي (SAR):",
                                value = "${ExchangeRate.formatRateMicros(sarMicros)} ر.ي",
                                valueColor = TextPrimaryDark
                            )
                        }
                    }
                }

                if (overview.revaluationItems.isEmpty()) {
                    Surface(
                        color = StatusOnlineBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, StatusOnline.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = StatusOnline)
                            Text(
                                text = "لا توجد أرصدة نقدية أو ذمم مفتوحة بعملات أجنبية في نهاية ${overview.fiscalYear}. يمكنك الانتقال مباشرة للخطوة التالية.",
                                color = TextPrimaryDark,
                                fontSize = 12.sp
                            )
                        }
                    }
                } else {
                    overview.revaluationItems.forEach { item ->
                        val deltaColor = when {
                            item.deltaMinor > 0L -> SemanticIncomeGreen
                            item.deltaMinor < 0L -> SemanticExpenseRed
                            else -> TextMutedDark
                        }
                        Surface(
                            color = CyberDarkSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CyberBorder),
                            modifier = Modifier.fillMaxWidth()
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
                                        text = item.labelAr,
                                        color = TextPrimaryDark,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.5.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = Money(item.foreignBalanceMinor, item.currency).format(),
                                        color = MikroTikCyan,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                                Text(
                                    text = "السعر المعتمد: ${ExchangeRate.formatRateMicros(item.rateMicros)} • الدفتري: ${Money(item.bookBaseMinor, CurrencyCode.FUNCTIONAL).format()} ← السوقي: ${Money(item.marketBaseMinor, CurrencyCode.FUNCTIONAL).format()}",
                                    color = TextSecondaryDark,
                                    fontSize = 10.5.sp
                                )
                                if (item.foreignBalanceMinor == 0L && item.bookBaseMinor != 0L) {
                                    Text(
                                        text = "تصفير مقابل محلي متبقٍ (الرصيد الأجنبي 0.00)",
                                        color = SemanticWarningAmber,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("فارق التقييم المتوقع:", color = TextMutedDark, fontSize = 11.sp)
                                    Text(
                                        text = if (item.deltaMinor == 0L) "مطابق (0)" else Money(item.deltaMinor, CurrencyCode.FUNCTIONAL).format(),
                                        color = deltaColor,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.5.sp
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = CyberBorder)
                    SummaryMetricRow(
                        label = "صافي أثر إعادة التقييم المتوقع:",
                        value = Money(overview.totalRevaluationDeltaMinor, CurrencyCode.FUNCTIONAL).format(),
                        valueColor = if (overview.totalRevaluationDeltaMinor >= 0L) SemanticIncomeGreen else SemanticExpenseRed
                    )

                    val hasPendingDelta = overview.revaluationItems.any { it.deltaMinor != 0L }
                    Button(
                        onClick = onRunPeriodicRevaluation,
                        enabled = !isBusy && hasPendingDelta && !overview.isFullyClosed,
                        colors = ButtonDefaults.buttonColors(containerColor = MikroTikPrimary),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("ye_btn_run_revaluation")
                    ) {
                        Icon(Icons.Default.CurrencyExchange, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (hasPendingDelta) "تنفيذ إعادة التقييم (IAS 21) الآن" else "تمت المطابقة — لا توجد فروق معلقة",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

// =========================================================================
// STEP 3: معاينة ترحيل النتيجة إلى الأرباح المبقاة (3301) وتوزيع الشركاء
// =========================================================================
@Composable
internal fun YearEndProfitTransferStepView(
    overview: YearEndClosingOverview,
    isBusy: Boolean,
    onDistributeDividends: (Long, String) -> Unit
) {
    var showAccountBreakdown by remember { mutableStateOf(false) }
    var distributionAmountText by remember(overview.currentRetainedEarningsMinor) {
        val defaultAmt = overview.currentRetainedEarningsMinor.coerceAtLeast(0L) / 100L
        mutableStateOf(if (defaultAmt > 0L) defaultAmt.toString() else "")
    }
    var distributionNotes by remember(overview.fiscalYear) {
        mutableStateOf("توزيع أرباح الشركاء من الأرباح المبقاة لسنة ${overview.fiscalYear}")
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Simulation Summary Card
        WizardSectionCard(
            title = "معاينة ترحيل نتيجة السنة المالية ${overview.fiscalYear}",
            icon = Icons.Default.AccountBalance,
            accent = MikroTikCyan
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryMetricRow(
                    label = "إجمالي الإيرادات غير المقفلة (4xxx)",
                    value = Money(overview.totalClosingRevenueMinor, CurrencyCode.FUNCTIONAL).format(),
                    valueColor = SemanticIncomeGreen
                )
                SummaryMetricRow(
                    label = "إجمالي المصاريف غير المقفلة (5xxx)",
                    value = Money(overview.totalClosingExpenseMinor, CurrencyCode.FUNCTIONAL).format(),
                    valueColor = SemanticExpenseRed
                )
                HorizontalDivider(color = CyberBorder)
                SummaryMetricRow(
                    label = if (overview.simulatedNetProfitMinor >= 0L) "صافي الربح المرحّل إلى (3301)" else "صافي الخسارة المرحّلة إلى (3301)",
                    value = Money(overview.simulatedNetProfitMinor, CurrencyCode.FUNCTIONAL).format(),
                    valueColor = if (overview.simulatedNetProfitMinor >= 0L) SemanticIncomeGreen else SemanticExpenseRed
                )
                SummaryMetricRow(
                    label = "رصيد الأرباح المبقاة (3301) الحالي",
                    value = Money(overview.currentRetainedEarningsMinor, CurrencyCode.FUNCTIONAL).format(),
                    valueColor = TextSecondaryDark
                )
                SummaryMetricRow(
                    label = "رصيد الأرباح المبقاة (3301) المتوقع بعد الإقفال",
                    value = Money(overview.projectedRetainedEarningsMinor, CurrencyCode.FUNCTIONAL).format(),
                    valueColor = MikroTikCyan
                )

                if (overview.closingAccountPreviews.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showAccountBreakdown = !showAccountBreakdown }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "تفاصيل الحسابات الاسمية التي سيتم تصفيرها (${overview.closingAccountPreviews.size})",
                            color = BrandCyanPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp
                        )
                        Icon(
                            imageVector = if (showAccountBreakdown) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = BrandCyanPrimary
                        )
                    }
                    AnimatedVisibility(visible = showAccountBreakdown) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            overview.closingAccountPreviews.forEach { acc ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(CyberDarkSurface)
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${acc.accountCode} • ${acc.accountName}",
                                        color = TextPrimaryDark,
                                        fontSize = 11.5.sp,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${if (acc.isCreditBalance) "مدين " else "دائن "}${Money(acc.absoluteAmountMinor, CurrencyCode.FUNCTIONAL).format()}",
                                        color = if (acc.isCreditBalance) SemanticIncomeGreen else SemanticExpenseRed,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        color = BrandCyanContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "جميع حسابات الإيرادات والمصاريف حتى نهاية ${overview.fiscalYear} متوازنة بصفر حالياً؛ سيكتفي الإقفال بقفل الفترات الـ 12 بأمان.",
                            color = TextPrimaryDark,
                            fontSize = 11.5.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }

        // Optional Partner Dividends Card (DR 3301 / CR 3201)
        val activePartners = overview.partnersSummary.partners
        if (activePartners.isNotEmpty()) {
            WizardSectionCard(
                title = "توزيع الأرباح على الشركاء (اختياري • 3301 ← 3201)",
                icon = Icons.Default.Payments,
                accent = SemanticIncomeGreen
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "يمكنك إبقاء الأرباح في حساب الأرباح المبقاة (3301) أو توزيع جزء/كامل الرصيد المتاح إلى جاري الشركاء (3201) عبر خوارزمية Hare-Niemeyer. ملاحظة: التوزيع يُسجّل بتاريخ اليوم دون التأثير على الأرصدة الدائمة للصناديق.",
                        color = TextSecondaryDark,
                        fontSize = 11.5.sp,
                        lineHeight = 16.5.sp
                    )
                    SummaryMetricRow(
                        label = "الرصيد الحالي القابل للتوزيع في (3301)",
                        value = Money(overview.currentRetainedEarningsMinor, CurrencyCode.FUNCTIONAL).format(),
                        valueColor = if (overview.currentRetainedEarningsMinor > 0L) SemanticIncomeGreen else TextMutedDark
                    )

                    val parsedAmountMinor = (distributionAmountText.toLongOrNull() ?: 0L) * 100L
                    OutlinedTextField(
                        value = distributionAmountText,
                        onValueChange = { distributionAmountText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("المبلغ المراد توزيعه (ريال)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ye_input_dividend_amount")
                    )
                    OutlinedTextField(
                        value = distributionNotes,
                        onValueChange = { distributionNotes = it },
                        label = { Text("بيان التوزيع") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            if (parsedAmountMinor > 0L) {
                                onDistributeDividends(parsedAmountMinor, distributionNotes)
                            }
                        },
                        enabled = !isBusy && parsedAmountMinor > 0L && overview.currentRetainedEarningsMinor > 0L,
                        colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("ye_btn_distribute_dividends")
                    ) {
                        Text(
                            text = "ترحيل توزيع الأرباح إلى جاري الشركاء (${activePartners.size} شريك)",
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.5.sp
                        )
                    }
                }
            }
        }
    }
}

// =========================================================================
// STEP 4: الاعتماد النهائي، تنفيذ الإقفال، وقفل الفترات الشهرية (1..12)
// =========================================================================
@Composable
internal fun YearEndLockAndExecuteStepView(
    overview: YearEndClosingOverview,
    lastResult: YearEndClosingExecutionResult?,
    closingMemo: String,
    onClosingMemoChange: (String) -> Unit,
    isBusy: Boolean,
    onRequestExecuteClosing: () -> Unit,
    onSyncCloudNow: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (lastResult != null && lastResult.fiscalYear == overview.fiscalYear) {
            Surface(
                color = StatusOnlineBg,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.5.dp, StatusOnline),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ye_closing_success_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Verified, contentDescription = null, tint = StatusOnline, modifier = Modifier.size(24.dp))
                        Text(
                            text = "تم إقفال السنة المالية ${lastResult.fiscalYear} بنجاح!",
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp
                        )
                    }
                    if (lastResult.closingDoc != null) {
                        SummaryMetricRow("رقم سند الإقفال", "CLS-${lastResult.fiscalYear}-${lastResult.closingDoc.docNumber}", MikroTikCyan)
                        SummaryMetricRow("النتيجة المرحّلة إلى (3301)", Money(lastResult.netProfitTransferredMinor, CurrencyCode.FUNCTIONAL).format(), SemanticIncomeGreen)
                    } else {
                        Text(
                            text = "تم قفل جميع الأشهر الـ 12 للسنة المالية بدون الحاجة لقيد إقفال صفري.",
                            color = TextSecondaryDark,
                            fontSize = 12.sp
                        )
                    }
                    SummaryMetricRow("رصيد الأرباح المبقاة (3301) الحالي", Money(lastResult.newRetainedEarningsMinor, CurrencyCode.FUNCTIONAL).format(), MikroTikCyan)
                    SummaryMetricRow("الفترات المقفلة", "${lastResult.closedMonthsCount} / 12 شهراً", StatusOnline)

                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = onSyncCloudNow,
                        colors = ButtonDefaults.buttonColors(containerColor = MikroTikPrimary),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("ye_btn_sync_after_closing")
                    ) {
                        Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("رفع النسخة المقفلة إلى السحابة الآن", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        WizardSectionCard(
            title = "تنفيذ الإقفال السنوي وقفل السنة المالية ${overview.fiscalYear}",
            icon = Icons.Default.Lock,
            accent = if (overview.isFullyClosed) StatusOnline else SemanticExpenseRed
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (overview.isFullyClosed) {
                    Surface(
                        color = StatusOnlineBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, StatusOnline.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = StatusOnline)
                            Column {
                                Text(
                                    text = "السنة المالية ${overview.fiscalYear} مقفلة بالكامل (12/12)",
                                    color = TextPrimaryDark,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = overview.existingClosingDoc?.let {
                                        "سند الإقفال المعتمد: #${it.docNumber} • جميع قيود السنة محمية ضد التعديل أو الإلغاء."
                                    } ?: "جميع الفترات الشهرية لهذه السنة محمية ضد أي تعديل بأثر رجعي.",
                                    color = TextSecondaryDark,
                                    fontSize = 11.5.sp
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = "سيقوم هذا الإجراء ذرياً (Atomic Transaction) بترحيل قيد الإقفال السنوي إلى الأرباح المبقاة (3301) وقفل جميع الأشهر الـ 12 للسنة المالية ${overview.fiscalYear} لمنع أي إضافة أو عكس قيد بتاريخ ضمن هذه السنة.",
                        color = TextSecondaryDark,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp
                    )

                    OutlinedTextField(
                        value = closingMemo,
                        onValueChange = onClosingMemoChange,
                        label = { Text("بيان قيد الإقفال السنوي") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ye_input_closing_memo")
                    )

                    if (overview.hasBlockers) {
                        Surface(
                            color = StatusOfflineBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "توجد عوائق محاسبية في الخطوة 1 يجب معالجتها أولاً قبل تنفيذ الإقفال.",
                                color = SemanticExpenseRed,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    Button(
                        onClick = onRequestExecuteClosing,
                        enabled = !isBusy && overview.canExecuteClosing,
                        colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("ye_btn_execute_closing")
                    ) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (overview.hasUnclosedNominalBalances) {
                                "اعتماد وترحيل الإقفال السنوي وقفل ${overview.fiscalYear}"
                            } else {
                                "قفل جميع فترات السنة المالية ${overview.fiscalYear}"
                            },
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

// =========================================================================
// SHARED: شبكة إدارة قفل/فتح الفترات الشهرية (1..12)
// =========================================================================
@Composable
internal fun FiscalPeriodsLockGridCard(
    fiscalYear: Int,
    periods: List<FiscalPeriodMonthState>,
    isBusy: Boolean,
    onRequestTogglePeriod: (FiscalPeriodMonthState) -> Unit
) {
    WizardSectionCard(
        title = "إدارة قفل الفترات الشهرية ($fiscalYear)",
        icon = Icons.Default.Lock,
        accent = BrandCyanPrimary
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "اضغط على أي شهر لقفل الفترة ومنع التعديل بأثر رجعي أو إعادة فتحها (يتطلب تأكيد مالك الشبكة بكتابة «أوافق»).",
                color = TextSecondaryDark,
                fontSize = 11.sp
            )
            periods.chunked(3).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowItems.forEach { period ->
                        val tint = if (period.isClosed) SemanticExpenseRed else StatusOnline
                        val bg = if (period.isClosed) StatusOfflineBg else StatusOnlineBg
                        Surface(
                            color = bg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, tint.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !isBusy) { onRequestTogglePeriod(period) }
                                .testTag("ye_period_${period.year}_${period.month}")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = if (period.isClosed) Icons.Default.Lock else Icons.Default.LockOpen,
                                    contentDescription = if (period.isClosed) "مقفل" else "مفتوح",
                                    tint = tint,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = period.monthNameAr,
                                    color = TextPrimaryDark,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.5.sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1
                                )
                                Text(
                                    text = if (period.isClosed) "مقفل" else "مفتوح",
                                    color = tint,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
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
internal fun WizardSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, CyberBorder)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                }
                Text(
                    text = title,
                    color = TextPrimaryDark,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.5.sp,
                    modifier = Modifier.weight(1f)
                )
            }
            content()
        }
    }
}

@Composable
internal fun SummaryMetricRow(
    label: String,
    value: String,
    valueColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = TextSecondaryDark,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            color = valueColor,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 12.5.sp
        )
    }
}
