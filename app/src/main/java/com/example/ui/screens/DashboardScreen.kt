package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Money
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.model.CurrencyCode
import com.example.core.model.Money
import com.example.data.notifications.LocalNotificationDispatcher
import com.example.ui.components.AmountSemanticType
import com.example.ui.components.AmountText
import com.example.ui.components.InvariantBanner
import com.example.ui.components.NetworkConsultationCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatCard
import com.example.ui.components.shouldShowNetworkConsultationCard
import com.example.ui.theme.AiGeminiPurple
import com.example.ui.theme.BrandCyanContainer
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SamPrimaryBlue
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.viewmodel.AppViewModel
import com.example.ui.viewmodel.PeriodFilter

/**
 * Pure Executive Financial & IFRS Accounting Dashboard.
 * Strictly dedicated to financial KPIs, quick financial actions (Sale, Receipt, Payment),
 * multi-currency treasuries, real-time ledger cashflow trend, and accounting health.
 *
 * Non-financial tools (Cloud Sync, MikroTik Terminal, WiFi Spectrum, Card Studio, POS Inbox)
 * now live exclusively in their respective domains (MikroTik Hub, Sales, and App Settings).
 */
@Composable
fun DashboardScreen(
    viewModel: AppViewModel,
    onNavigateToQuickSale: () -> Unit,
    onNavigateToSales: () -> Unit,
    onNavigateToReceipts: () -> Unit,
    onNavigateToPayments: () -> Unit,
    onNavigateToReports: () -> Unit,
    onNavigateToWifiSpectrum: () -> Unit = {},
    onNavigateToAiAssistant: () -> Unit = {},
    onNavigateToTerminal: () -> Unit = {},
    onNavigateToCardStudio: () -> Unit = {},
    onOpenPosInbox: (Int) -> Unit = {},
    onNavigateToSubscription: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    onOpenResellerPortal: () -> Unit = {},
    onOpenNetworkIdentitySetup: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val summary by viewModel.dashboardSummary.collectAsState()
    val periodFilter by viewModel.selectedPeriodFilter.collectAsState()
    val invariantResult by viewModel.invariantResult.collectAsState()
    val activeRole by viewModel.activeRole.collectAsState()
    val currentResellerProfile by viewModel.currentResellerProfile.collectAsState()
    val subscriptionStatus by viewModel.subscriptionStatus.collectAsState()
    val subscriptionSettings by viewModel.subscriptionSettings.collectAsState()
    val monthlyInvoicesCount by viewModel.monthlyActiveInvoicesCount.collectAsState()
    val networkDevices by viewModel.networkRepository.devices.collectAsState()
    val networkConfig by viewModel.networkRepository.config.collectAsState()
    val organization by viewModel.organization.collectAsState()

    val resolvedNetworkTitle = networkConfig.networkName.trim()
        .ifBlank { organization?.name?.trim().orEmpty() }
        .ifBlank { "اللوحة المالية لشبكتي" }
    val needsNetworkIdentitySetup = activeRole == com.example.data.auth.AppUserRole.NETWORK_OWNER &&
        networkConfig.networkName.isBlank() &&
        organization?.name.isNullOrBlank()
    val isBalanced = invariantResult?.isValid ?: true
    val context = LocalContext.current

    var hasNotifPermission by remember {
        mutableStateOf(LocalNotificationDispatcher.hasNotificationPermission(context))
    }
    var notifPromptDismissed by rememberSaveable { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
        if (!granted) {
            notifPromptDismissed = true
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (needsNetworkIdentitySetup) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_network_identity_onboarding"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = BrandCyanContainer),
                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.6f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "أكمل إعداد هوية شبكتك",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "أضف اسم شبكتك ورقم الدعم ليظهر في الفواتير وسندات القبض والصرف وكشوفات الحساب.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onOpenNetworkIdentitySetup,
                            colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("btn_open_network_identity_setup")
                        ) {
                            Text("إعداد هوية الشبكة الآن", fontWeight = FontWeight.Bold, color = Color.Black)
                        }
                    }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission && !notifPromptDismissed) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_notification_permission_prompt"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(BrandCyanPrimary.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.NotificationsActive,
                                contentDescription = "تفعيل الإشعارات الفورية",
                                tint = BrandCyanPrimary
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "تفعيل التنبيهات الفورية",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "استلم إشعاراً فورياً عند وصول طلبات كروت أو شكاوى أو انخفاض المخزون.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_allow_notifications")
                                ) {
                                    Text("تفعيل الإشعارات", fontWeight = FontWeight.Bold, color = Color.Black)
                                }
                                TextButton(
                                    onClick = { notifPromptDismissed = true },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_dismiss_notifications_prompt")
                                ) {
                                    Text("لاحقاً", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            com.example.ui.components.SubscriptionCapacityBanner(
                subscriptionStatus = subscriptionStatus,
                monthlyInvoicesCount = monthlyInvoicesCount,
                devicesCount = networkDevices.size,
                onUpgradeClick = onNavigateToSubscription
            )
        }

        if (com.example.domain.subscription.AdminAuthPolicy.isActiveReseller(currentResellerProfile)) {
            item {
                val reseller = currentResellerProfile
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onOpenResellerPortal() }
                        .testTag("card_dashboard_reseller_portal"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    border = BorderStroke(1.2.dp, Color(0xFFFFD700).copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "بوابة وكيل التوزيع المعتمد",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFFFFD700)
                            )
                            Text(
                                text = "الحصص المتبقية: ${reseller?.totalRemainingQuotas() ?: 0} اشتراك • أرباحك: ${reseller?.totalCommissionEarned ?: 0L} ر.س",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = "فتح بوابة وكيل التوزيع",
                            tint = Color(0xFFFFD700),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Executive Financial Overview Header Card (100% Pure Accounting Identity)
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dashboard_app_title_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                border = BorderStroke(1.dp, CyberBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, CyberBorder, RoundedCornerShape(12.dp))
                                .background(SamPrimaryBlue),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.app_logo),
                                contentDescription = "شعار التطبيق",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Fit
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = resolvedNetworkTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "المحاسبة المزدوجة وإدارة الخزائن وفق معيار IFRS",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Live Financial Badges + Compact Contextual Accounting AI Trigger
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isBalanced) StatusOnlineBg else StatusOfflineBg,
                            border = BorderStroke(
                                1.dp,
                                if (isBalanced) StatusOnline.copy(alpha = 0.45f) else SemanticExpenseRed.copy(alpha = 0.55f)
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = if (isBalanced) Icons.Default.CheckCircle else Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = if (isBalanced) StatusOnline else SemanticExpenseRed,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = if (isBalanced) "دفتر IFRS متزن" else "يتطلب مراجعة",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isBalanced) StatusOnline else SemanticExpenseRed,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = BrandCyanPrimary.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.35f)),
                            modifier = Modifier.weight(0.85f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CurrencyExchange,
                                    contentDescription = null,
                                    tint = MikroTikCyan,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = networkConfig.baseCurrency.name,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimaryDark,
                                    maxLines = 1
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = AiGeminiPurple.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, AiGeminiPurple.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .weight(1.05f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onNavigateToAiAssistant() }
                                .testTag("dashboard_ask_accounting_ai_chip")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = "فتح مساعد سام المحاسبي",
                                    tint = AiGeminiPurple,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "سام المحاسبي",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = AiGeminiPurple,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // Quick Financial Actions Row (Fixed padding & single-line text to prevent clipping)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onNavigateToQuickSale,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MikroTikPrimary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("action_quick_sale")
                ) {
                    Icon(Icons.Default.FlashOn, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "بيع سريع",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Button(
                    onClick = onNavigateToReceipts,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SemanticIncomeGreen,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("action_receipt_voucher")
                ) {
                    Icon(Icons.Default.TrendingUp, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "سند قبض",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Button(
                    onClick = onNavigateToPayments,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SemanticExpenseRed,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("action_payment_voucher")
                ) {
                    Icon(Icons.Default.TrendingDown, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "سند صرف",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Period Filters
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PeriodFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = periodFilter == filter,
                        onClick = { viewModel.setPeriodFilter(filter) },
                        label = { Text(filter.title, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )
                }
            }
        }

        // Financial KPIs Cards
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatCard(
                    title = "مبيعات الفترة",
                    amount = Money(summary.totalSalesPeriodMinor, CurrencyCode.FUNCTIONAL),
                    icon = Icons.Default.Receipt,
                    semanticType = AmountSemanticType.INCOME,
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    title = "مصروفات وتكاليف",
                    amount = Money(summary.totalExpensesPeriodMinor, CurrencyCode.FUNCTIONAL),
                    icon = Icons.Default.Payments,
                    semanticType = AmountSemanticType.EXPENSE,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatCard(
                    title = "صافي ربح النشاط",
                    amount = Money(summary.netCashFlowMinor, CurrencyCode.FUNCTIONAL),
                    icon = Icons.Default.AccountBalance,
                    semanticType = AmountSemanticType.AUTO,
                    subtitle = "وفق معيار تكلفة الخدمة IFRS",
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onNavigateToReports() }
                )
                StatCard(
                    title = "ديون الوكلاء (الذمم)",
                    amount = Money(summary.totalReceivablesMinor, CurrencyCode.FUNCTIONAL),
                    icon = Icons.Default.Money,
                    semanticType = AmountSemanticType.AUTO,
                    subtitle = "إجمالي مستحقات الشبكة",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Multi-Currency Treasury Balances
        item {
            SectionHeader(title = "أرصدة الخزائن والصناديق")
            Card(
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dashboard_treasury_balances_card")
                    .border(1.dp, CyberBorder, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val yer = summary.treasuryBalancesByCurrency["YER"] ?: 0L
                    val usd = summary.treasuryBalancesByCurrency["USD"] ?: 0L
                    val sar = summary.treasuryBalancesByCurrency["SAR"] ?: 0L

                    TreasuryBalanceRow("صندوق الريال اليمني (YER)", Money(yer, CurrencyCode.YER), SemanticIncomeGreen, Modifier.testTag("row_vault_yer"))
                    TreasuryBalanceRow("خزينة الدولار الأمريكي (USD)", Money(usd, CurrencyCode.USD), MikroTikPrimary, Modifier.testTag("row_vault_usd"))
                    TreasuryBalanceRow("خزينة الريال السعودي (SAR)", Money(sar, CurrencyCode.SAR), SemanticWarningAmber, Modifier.testTag("row_vault_sar"))
                }
            }
        }

        // Financial Trend Flow (Executive Canvas Chart)
        item {
            SectionHeader(title = "مؤشر التدفق المالي اللحظي")
            Card(
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, CyberBorder, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "منحنى التدفق التشغيلي",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = BrandCyanPrimary.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = "مباشر من دفتر الأستاذ",
                                fontSize = 10.sp,
                                color = MikroTikCyan,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    FinancialTrendCanvas(
                        sales = summary.totalSalesPeriodMinor,
                        expenses = summary.totalExpensesPeriodMinor,
                        profit = summary.netCashFlowMinor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(90.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF10B981)))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("المبيعات", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFEF4444)))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("المصروفات", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF0284C7)))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("صافي الأرباح", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // Invariant Status & Verification Banner (Pure Accounting Control)
        item {
            InvariantBanner(
                isValid = isBalanced,
                violationsCount = invariantResult?.violations?.size ?: 0,
                debitTotal = invariantResult?.trialBalanceDebit ?: 0L,
                creditTotal = invariantResult?.trialBalanceCredit ?: 0L,
                onRunCheck = { viewModel.runInvariantCheck() }
            )
        }

        // Compact Engineering Consultation Card (NETWORK_OWNER only, dynamically enabled)
        if (shouldShowNetworkConsultationCard(activeRole, subscriptionSettings)) {
            item {
                NetworkConsultationCard(
                    networkName = networkConfig.networkName.ifBlank { organization?.name.orEmpty() },
                    devicesCount = networkDevices.size,
                    planLabelAr = subscriptionStatus.badgeLabelAr,
                    consultationWhatsAppNumber = subscriptionSettings.consultationWhatsAppNumber
                )
            }
        }
    }
}

@Composable
fun TreasuryBalanceRow(
    title: String,
    money: Money,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(accentColor)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
        AmountText(money = money, semanticType = AmountSemanticType.AUTO, fontSize = 14)
    }
}

@Composable
fun FinancialTrendCanvas(
    sales: Long,
    expenses: Long,
    profit: Long,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val width = size.width
        val height = size.height

        val maxVal = maxOf(sales, expenses, kotlin.math.abs(profit), 1000L).toFloat()
        val salesY = height - (sales.toFloat() / maxVal * (height * 0.8f))
        val expY = height - (expenses.toFloat() / maxVal * (height * 0.8f))
        val profitY = height - ((profit.toFloat() + maxVal) / (maxVal * 2f) * (height * 0.8f))

        drawLine(
            color = Color.Gray.copy(alpha = 0.3f),
            start = Offset(0f, height - 2f),
            end = Offset(width, height - 2f),
            strokeWidth = 2f
        )

        val path = Path().apply {
            moveTo(0f, height * 0.7f)
            cubicTo(
                width * 0.3f, salesY,
                width * 0.6f, expY,
                width, profitY
            )
        }

        drawPath(
            path = path,
            color = Color(0xFF06B6D4),
            style = Stroke(width = 4f, cap = StrokeCap.Round)
        )

        drawCircle(color = Color(0xFF10B981), radius = 6f, center = Offset(width * 0.3f, salesY))
        drawCircle(color = Color(0xFFEF4444), radius = 6f, center = Offset(width * 0.6f, expY))
        drawCircle(color = Color(0xFF3B82F6), radius = 6f, center = Offset(width, profitY))
    }
}
