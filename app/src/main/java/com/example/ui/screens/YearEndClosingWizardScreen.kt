package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.Money
import com.example.core.time.AppClock
import com.example.data.auth.RoleAccessPolicy
import com.example.domain.usecase.FiscalPeriodMonthState
import com.example.domain.usecase.TreasurySnapshotItem
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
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
import com.example.ui.viewmodel.AppViewModel

private const val CONFIRMATION_KEYWORD_AR = "أوافق"

private val WIZARD_STEP_TITLES = listOf(
    "1. الجاهزية",
    "2. التقييم",
    "3. النتيجة",
    "4. القفل"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YearEndClosingWizardScreen(
    viewModel: AppViewModel,
    onNavigateBack: () -> Unit,
    onOpenCloudSync: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val activeRole by viewModel.activeRole.collectAsState()
    val overview by viewModel.yearEndOverview.collectAsState()
    val isBusy by viewModel.isYearEndBusy.collectAsState()
    val lastClosingResult by viewModel.lastClosingResult.collectAsState()

    val defaultYear = remember { AppClock.todayLocalDate().year }
    var selectedYear by rememberSaveable { mutableIntStateOf(defaultYear) }
    var currentStep by rememberSaveable { mutableIntStateOf(0) }
    var closingMemo by rememberSaveable(selectedYear) {
        mutableStateOf("إقفال سنوي معتمد للسنة المالية $selectedYear")
    }

    var showClosingConfirmDialog by remember { mutableStateOf(false) }
    var pendingTogglePeriod by remember { mutableStateOf<FiscalPeriodMonthState?>(null) }
    var pendingReconcileTreasury by remember { mutableStateOf<TreasurySnapshotItem?>(null) }

    BackHandler {
        if (currentStep > 0) {
            currentStep -= 1
        } else {
            onNavigateBack()
        }
    }

    // Strict RBAC guard: Owner-only
    if (!RoleAccessPolicy.canAccessYearEndClosing(activeRole)) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = CyberDarkCanvas,
            topBar = {
                TopAppBar(
                    title = { Text("الإقفال السنوي وقفل الفترات", color = TextPrimaryDark, fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack, modifier = Modifier.testTag("ye_back_btn")) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", tint = TextPrimaryDark)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = CyberDarkSurface)
                )
            }
        ) { pad ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "هذه الشاشة مخصصة حصرياً لمالك الشبكة لإدارة الإقفال السنوي وقفل الفترات المالية.",
                    color = SemanticWarningAmber,
                    textAlign = TextAlign.Center,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        return
    }

    LaunchedEffect(selectedYear) {
        viewModel.loadYearEndOverview(selectedYear)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CyberDarkCanvas,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "معالج الإقفال السنوي وقفل الفترات",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimaryDark
                        )
                        Text(
                            text = "السنة المالية $selectedYear ← ترحيل آمن إلى ${selectedYear + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MikroTikCyan
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack, modifier = Modifier.testTag("ye_back_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", tint = TextPrimaryDark)
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.loadYearEndOverview(selectedYear) },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("ye_refresh_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث الفحص", tint = MikroTikCyan)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CyberDarkSurface)
            )
        },
        bottomBar = {
            Surface(
                color = CyberDarkSurface,
                border = BorderStroke(1.dp, CyberBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            if (currentStep > 0) currentStep -= 1 else onNavigateBack()
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CyberBorder),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("ye_btn_prev_step")
                    ) {
                        Text(
                            text = if (currentStep > 0) "الخطوة السابقة" else "إغلاق",
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (currentStep < 3) {
                        Button(
                            onClick = { currentStep = (currentStep + 1).coerceAtMost(3) },
                            colors = ButtonDefaults.buttonColors(containerColor = MikroTikPrimary),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1.4f)
                                .heightIn(min = 48.dp)
                                .testTag("ye_btn_next_step")
                        ) {
                            Text(
                                text = "التالي: ${WIZARD_STEP_TITLES[currentStep + 1]}",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        val canExecute = overview?.canExecuteClosing == true
                        Button(
                            onClick = { showClosingConfirmDialog = true },
                            enabled = !isBusy && canExecute,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (canExecute) SemanticExpenseRed else CyberDarkCardElevated
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1.4f)
                                .heightIn(min = 48.dp)
                                .testTag("ye_btn_footer_execute")
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (overview?.isFullyClosed == true) "السنة مقفلة" else "اعتماد وقفل $selectedYear",
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        val currentOverview = overview
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isBusy) {
                LinearProgressIndicator(
                    color = MikroTikCyan,
                    trackColor = CyberDarkSurface,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (currentOverview == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = MikroTikCyan)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "جاري فحص دفتر الأستاذ وتجهيز بيانات السنة المالية $selectedYear...",
                            color = TextSecondaryDark,
                            fontSize = 13.sp
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Fiscal Year Selector + Status Pill
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "اختر السنة المالية:",
                                    color = TextSecondaryDark,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                val (statusLabel, statusTint, statusBg) = when {
                                    currentOverview.isFullyClosed -> Triple("مقفلة بالكامل (12/12)", StatusOnline, StatusOnlineBg)
                                    currentOverview.closedMonthsCount > 0 -> Triple(
                                        "مقفلة جزئياً (${currentOverview.closedMonthsCount}/12)",
                                        SemanticWarningAmber,
                                        StatusWarningBg
                                    )
                                    else -> Triple("مفتوحة للتسجيل", MikroTikCyan, CyberDarkCardElevated)
                                }
                                Surface(
                                    color = statusBg,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, statusTint.copy(alpha = 0.55f)),
                                    modifier = Modifier.testTag("ye_year_status_badge")
                                ) {
                                    Text(
                                        text = statusLabel,
                                        color = statusTint,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(currentOverview.availableYears) { yr ->
                                    val isSel = yr == selectedYear
                                    FilterChip(
                                        selected = isSel,
                                        onClick = {
                                            if (yr != selectedYear) {
                                                viewModel.clearLastClosingResult()
                                                selectedYear = yr
                                                currentStep = 0
                                            }
                                        },
                                        label = {
                                            Text(
                                                text = "سنة $yr",
                                                fontWeight = if (isSel) FontWeight.ExtraBold else FontWeight.Medium
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MikroTikCyan.copy(alpha = 0.22f),
                                            selectedLabelColor = MikroTikCyan
                                        ),
                                        modifier = Modifier.testTag("ye_chip_year_$yr")
                                    )
                                }
                            }
                        }
                    }

                    // 4-Step Visual Stepper
                    item {
                        WizardStepperBar(
                            currentStep = currentStep,
                            onSelectStep = { currentStep = it }
                        )
                    }

                    // Active Step Body
                    item {
                        AnimatedContent(
                            targetState = currentStep,
                            label = "year_end_step_content"
                        ) { step ->
                            when (step) {
                                0 -> YearEndReadinessStepView(
                                    overview = currentOverview,
                                    isBusy = isBusy,
                                    onRunRemainingDepreciation = {
                                        viewModel.runRemainingDepreciationForYear(selectedYear)
                                    },
                                    onOpenTreasuryReconcile = { tr ->
                                        pendingReconcileTreasury = tr
                                    }
                                )

                                1 -> YearEndRevaluationStepView(
                                    overview = currentOverview,
                                    isBusy = isBusy,
                                    onRunPeriodicRevaluation = {
                                        viewModel.runYearEndPeriodicRevaluation(selectedYear)
                                    }
                                )

                                2 -> YearEndProfitTransferStepView(
                                    overview = currentOverview,
                                    isBusy = isBusy,
                                    onDistributeDividends = { amountMinor, notes ->
                                        viewModel.executeProfitDistribution(
                                            fiscalYear = selectedYear,
                                            totalProfitMinor = amountMinor,
                                            notes = notes,
                                            onSuccess = {
                                                viewModel.loadYearEndOverview(selectedYear)
                                            }
                                        )
                                    }
                                )

                                else -> YearEndLockAndExecuteStepView(
                                    overview = currentOverview,
                                    lastResult = lastClosingResult,
                                    closingMemo = closingMemo,
                                    onClosingMemoChange = { closingMemo = it },
                                    isBusy = isBusy,
                                    onRequestExecuteClosing = { showClosingConfirmDialog = true },
                                    onSyncCloudNow = {
                                        viewModel.syncPushToFirebase()
                                        onOpenCloudSync()
                                    }
                                )
                            }
                        }
                    }

                    // 12-Month Period Lock Management Grid (Always accessible at bottom)
                    item {
                        FiscalPeriodsLockGridCard(
                            fiscalYear = selectedYear,
                            periods = currentOverview.periodStates,
                            isBusy = isBusy,
                            onRequestTogglePeriod = { period ->
                                pendingTogglePeriod = period
                            }
                        )
                    }
                }
            }
        }
    }

    // Confirmation Gate ("أوافق") for Year-End Closing
    if (showClosingConfirmDialog && overview != null) {
        ConfirmKeywordActionDialog(
            title = "تأكيد الإقفال السنوي لسنة $selectedYear",
            description = "سيتم ترحيل صافي نتيجة سنة $selectedYear إلى الأرباح المبقاة (3301) وقفل جميع الأشهر الـ 12 لمنع أي تعديل بأثر رجعي. اكتب كلمة «$CONFIRMATION_KEYWORD_AR» للمتابعة:",
            confirmButtonLabel = "تنفيذ الإقفال وقفل السنة",
            confirmColor = SemanticExpenseRed,
            onConfirm = {
                showClosingConfirmDialog = false
                viewModel.executeWizardYearEndClosing(
                    fiscalYear = selectedYear,
                    memo = closingMemo
                )
            },
            onDismiss = { showClosingConfirmDialog = false }
        )
    }

    // Confirmation Gate ("أوافق") for Locking / Reopening Individual Month Period
    pendingTogglePeriod?.let { period ->
        val willClose = !period.isClosed
        ConfirmKeywordActionDialog(
            title = if (willClose) {
                "قفل فترة ${period.monthNameAr} ${period.year}"
            } else {
                "إعادة فتح فترة ${period.monthNameAr} ${period.year}"
            },
            description = if (willClose) {
                "قفل هذه الفترة يمنع إضافة أو إلغاء أي قيود أو فواتير بتاريخ خلال ${period.monthNameAr} ${period.year}. اكتب «$CONFIRMATION_KEYWORD_AR» للتأكيد:"
            } else {
                "تنبيه حساس: إعادة فتح فترة مقفلة يسمح بترحيل قيود أو تسويات داخل ${period.monthNameAr} ${period.year} ويُوثّق في سجل التدقيق. اكتب «$CONFIRMATION_KEYWORD_AR» للتأكيد:"
            },
            confirmButtonLabel = if (willClose) "قفل الفترة" else "إعادة فتح الفترة",
            confirmColor = if (willClose) MikroTikPrimary else SemanticWarningAmber,
            onConfirm = {
                pendingTogglePeriod = null
                viewModel.setPeriodClosed(
                    year = period.year,
                    month = period.month,
                    isClosed = willClose,
                    reason = if (willClose) "قفل يدوي عبر معالج الإقفال" else "إعادة فتح يدوية بموافقة المالك"
                )
            },
            onDismiss = { pendingTogglePeriod = null }
        )
    }

    // Quick Treasury Cash Reconciliation Dialog
    pendingReconcileTreasury?.let { tr ->
        QuickTreasuryReconcileDialog(
            treasury = tr,
            fiscalYear = selectedYear,
            onConfirm = { actualMinor, notes ->
                pendingReconcileTreasury = null
                viewModel.reconcileTreasuryForYearEnd(
                    fiscalYear = selectedYear,
                    treasuryId = tr.treasuryId,
                    actualCountMinor = actualMinor,
                    notes = notes
                )
            },
            onDismiss = { pendingReconcileTreasury = null }
        )
    }
}

@Composable
private fun WizardStepperBar(
    currentStep: Int,
    onSelectStep: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CyberDarkSurface)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        WIZARD_STEP_TITLES.forEachIndexed { idx, title ->
            val isActive = idx == currentStep
            val isCompleted = idx < currentStep
            val bg = when {
                isActive -> MikroTikCyan.copy(alpha = 0.22f)
                isCompleted -> StatusOnlineBg
                else -> Color.Transparent
            }
            val textColor = when {
                isActive -> MikroTikCyan
                isCompleted -> StatusOnline
                else -> TextMutedDark
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .clickable { onSelectStep(idx) }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .testTag("ye_step_tab_$idx"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = title,
                    color = textColor,
                    fontWeight = if (isActive || isCompleted) FontWeight.ExtraBold else FontWeight.Medium,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ConfirmKeywordActionDialog(
    title: String,
    description: String,
    confirmButtonLabel: String,
    confirmColor: Color,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    var typedKeyword by remember { mutableStateOf("") }
    val isMatched = typedKeyword.trim() == CONFIRMATION_KEYWORD_AR

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkCardElevated,
        icon = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(confirmColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Security, contentDescription = null, tint = confirmColor)
            }
        },
        title = {
            Text(
                text = title,
                color = TextPrimaryDark,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = description,
                    color = TextSecondaryDark,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                OutlinedTextField(
                    value = typedKeyword,
                    onValueChange = { typedKeyword = it },
                    label = { Text("اكتب: $CONFIRMATION_KEYWORD_AR") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ye_confirm_keyword_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = isMatched,
                colors = ButtonDefaults.buttonColors(containerColor = confirmColor),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("ye_confirm_keyword_btn")
            ) {
                Text(confirmButtonLabel, color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("إلغاء", color = TextSecondaryDark)
            }
        }
    )
}

@Composable
private fun QuickTreasuryReconcileDialog(
    treasury: TreasurySnapshotItem,
    fiscalYear: Int,
    onConfirm: (Long, String) -> Unit,
    onDismiss: () -> Unit
) {
    val initialWhole = (treasury.origBalanceMinor / 100L).toString()
    var actualAmountText by remember { mutableStateOf(initialWhole) }
    var notes by remember { mutableStateOf("جرد فعلي نهاية السنة المالية $fiscalYear") }

    val parsedMinor = (actualAmountText.trim().toLongOrNull() ?: 0L) * 100L
    val diffMinor = parsedMinor - treasury.origBalanceMinor

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkCardElevated,
        title = {
            Text(
                text = "جرد ومطابقة: ${treasury.name}",
                color = TextPrimaryDark,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SummaryMetricRow(
                    label = "الرصيد الدفتري الحالي",
                    value = Money(treasury.origBalanceMinor, treasury.currency).format(),
                    valueColor = MikroTikCyan
                )
                OutlinedTextField(
                    value = actualAmountText,
                    onValueChange = { actualAmountText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("الجرد الفعلي (${treasury.currency.name})") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ye_reconcile_input_actual")
                )
                Surface(
                    color = if (diffMinor == 0L) StatusOnlineBg else StatusWarningBg,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = when {
                            diffMinor == 0L -> "✓ مطابق تماماً للرصيد الدفتري (لا يلزم قيد تسوية)"
                            diffMinor > 0L -> "فائض جرد: +${Money(diffMinor, treasury.currency).format()} (سيُسجّل قيد تسوية تلقائياً)"
                            else -> "عجز جرد: ${Money(diffMinor, treasury.currency).format()} (سيُسجّل قيد تسوية تلقائياً)"
                        },
                        color = if (diffMinor == 0L) StatusOnline else SemanticWarningAmber,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(10.dp)
                    )
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("ملاحظات الجرد") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(parsedMinor, notes) },
                colors = ButtonDefaults.buttonColors(containerColor = MikroTikPrimary),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("ye_reconcile_confirm_btn")
            ) {
                Text("اعتماد الجرد", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("إلغاء", color = TextSecondaryDark)
            }
        }
    )
}
