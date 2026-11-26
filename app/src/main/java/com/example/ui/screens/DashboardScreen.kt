package com.example.ui.screens

import android.app.Activity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.example.R
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Money
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.CurrencyCode
import com.example.core.model.Money
import com.example.data.sync.SyncState
import com.example.ui.components.AmountSemanticType
import com.example.ui.components.AmountText
import com.example.ui.components.InvariantBanner
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatCard
import androidx.compose.ui.graphics.Brush
import com.example.ui.theme.AiGeminiPurple
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberBorderSubtle
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextPrimaryDark
import androidx.compose.runtime.remember
import com.example.ui.theme.BrandCyanContainer
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.SamPrimaryBlue
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.viewmodel.AppViewModel
import com.example.ui.viewmodel.PeriodFilter
import com.example.util.findActivity
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.SmartToy
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.example.data.notifications.LocalNotificationDispatcher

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
    modifier: Modifier = Modifier
) {
    val summary by viewModel.dashboardSummary.collectAsState()
    val periodFilter by viewModel.selectedPeriodFilter.collectAsState()
    val invariantResult by viewModel.invariantResult.collectAsState()
    val currentUser by viewModel.currentUser.collectAsState()
    val activeRole by viewModel.activeRole.collectAsState()
    val syncState by viewModel.syncState.collectAsState()
    val pendingPosInboxCount by viewModel.pendingPosInboxCount.collectAsState()
    val unreadNotificationsCount by viewModel.unreadNotificationsCount.collectAsState()
    val currentResellerProfile by viewModel.currentResellerProfile.collectAsState()
    val subscriptionStatus by viewModel.subscriptionStatus.collectAsState()
    val monthlyInvoicesCount by viewModel.monthlyActiveInvoicesCount.collectAsState()
    val networkDevices by viewModel.networkRepository.devices.collectAsState()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }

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
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission && !notifPromptDismissed) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_notification_permission_prompt"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    border = androidx.compose.foundation.BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f))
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
                                    modifier = Modifier.testTag("btn_allow_notifications")
                                ) {
                                    Text("تفعيل الإشعارات", fontWeight = FontWeight.Bold, color = Color.Black)
                                }
                                TextButton(
                                    onClick = { notifPromptDismissed = true },
                                    modifier = Modifier.testTag("btn_dismiss_notifications_prompt")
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
                    border = androidx.compose.foundation.BorderStroke(1.2.dp, Color(0xFFFFD700).copy(alpha = 0.6f))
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
        // Executive Station & Financial Overview Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dashboard_app_title_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = CyberDarkCardElevated
                ),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    CyberBorder
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(
                                    1.dp,
                                    CyberBorder,
                                    RoundedCornerShape(14.dp)
                                )
                                .background(SamPrimaryBlue),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.app_logo),
                                contentDescription = "شعار SAM MikroTik الرسمي",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(14.dp)),
                                contentScale = ContentScale.Fit
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "محطة شبكة طلقة نت",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(StatusOnline)
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "منظومة إدارة الميكروتك والمحاسبة المزدوجة IFRS",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onOpenNotifications,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (unreadNotificationsCount > 0) BrandCyanPrimary.copy(alpha = 0.16f)
                                    else CyberDarkSurface
                                )
                                .border(
                                    1.dp,
                                    if (unreadNotificationsCount > 0) BrandCyanPrimary.copy(alpha = 0.5f) else CyberBorder,
                                    RoundedCornerShape(12.dp)
                                )
                                .testTag("btn_dashboard_notifications")
                        ) {
                            BadgedBox(
                                badge = {
                                    if (unreadNotificationsCount > 0) {
                                        Badge(
                                            containerColor = SemanticExpenseRed,
                                            contentColor = Color.White
                                        ) {
                                            Text(
                                                text = if (unreadNotificationsCount > 99) "99+" else "$unreadNotificationsCount",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Notifications,
                                    contentDescription = "مركز الإشعارات",
                                    tint = if (unreadNotificationsCount > 0) BrandCyanPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Live Operational Telemetry Badges
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = BrandCyanPrimary.copy(alpha = 0.12f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.35f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Router,
                                    contentDescription = null,
                                    tint = MikroTikCyan,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "CCR2004 متصل",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextPrimaryDark
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = StatusOnlineBg,
                            border = androidx.compose.foundation.BorderStroke(1.dp, StatusOnline.copy(alpha = 0.4f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = StatusOnline,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "دفتر IFRS متزن",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextPrimaryDark
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = AiGeminiPurple.copy(alpha = 0.12f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, AiGeminiPurple.copy(alpha = 0.35f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Dns,
                                    contentDescription = null,
                                    tint = AiGeminiPurple,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "10.10.0.0/16",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextPrimaryDark
                                )
                            }
                        }
                    }
                }
            }
        }

        // Invariant Status Banner
        item {
            InvariantBanner(
                isValid = invariantResult?.isValid ?: true,
                violationsCount = invariantResult?.violations?.size ?: 0,
                debitTotal = invariantResult?.trialBalanceDebit ?: 0L,
                creditTotal = invariantResult?.trialBalanceCredit ?: 0L,
                onRunCheck = { viewModel.runInvariantCheck() }
            )
        }

        // Google Account & Cloud Sync Banner
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dashboard_cloud_sync_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = CyberDarkCardElevated
                ),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    CyberBorder
                )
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
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(BrandCyanContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDone,
                                    contentDescription = null,
                                    tint = MikroTikCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "مزامنة Firebase السحابية",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                val fbAuthUser = runCatching {
                                    if (com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()) com.google.firebase.auth.FirebaseAuth.getInstance().currentUser else null
                                }.getOrNull()
                                Text(
                                    text = if (fbAuthUser != null) (fbAuthUser.email ?: currentUser?.email ?: "حساب Google موثق")
                                           else if (currentUser != null) "${currentUser?.email} (بانتظار توثيق Google)"
                                           else "غير متصل بحساب Google",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (fbAuthUser != null) MikroTikCyan else if (currentUser != null) SemanticWarningAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        val isSyncing = syncState is SyncState.InProgress
                        val fbAuthUser = runCatching {
                            if (com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()) com.google.firebase.auth.FirebaseAuth.getInstance().currentUser else null
                        }.getOrNull()
                        val isOnline = fbAuthUser != null
                        val hasLocalEmail = currentUser != null
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isSyncing) BrandCyanContainer
                                    else if (isOnline) StatusOnlineBg
                                    else if (hasLocalEmail) StatusWarningBg
                                    else StatusOfflineBg,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (isSyncing) MikroTikCyan.copy(alpha = 0.5f)
                                else if (isOnline) StatusOnline.copy(alpha = 0.5f)
                                else if (hasLocalEmail) SemanticWarningAmber.copy(alpha = 0.5f)
                                else SemanticExpenseRed.copy(alpha = 0.5f)
                            )
                        ) {
                            Text(
                                text = if (isSyncing) "جاري الرفع..."
                                       else if (isOnline) "سحابة موثقة"
                                       else if (hasLocalEmail) "توثيق Google مطلوب"
                                       else "غير متصل",
                                color = if (isSyncing) MikroTikCyan
                                        else if (isOnline) StatusOnline
                                        else if (hasLocalEmail) SemanticWarningAmber
                                        else SemanticExpenseRed,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                val fbUser = runCatching {
                                    if (com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()) com.google.firebase.auth.FirebaseAuth.getInstance().currentUser else null
                                }.getOrNull()
                                if (fbUser == null) {
                                    viewModel.signInWithGoogle(activity ?: context)
                                } else {
                                    viewModel.syncPushToFirebase()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MikroTikPrimary,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("btn_dashboard_sync_now")
                        ) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("مزامنة الآن", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                viewModel.signInWithGoogle(activity ?: context)
                            },
                            border = androidx.compose.foundation.BorderStroke(1.dp, CyberBorder),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("btn_dashboard_google_login")
                        ) {
                            Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("دخول Google بنقرة", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Quick Actions Bar + POS Inbox Shortcut
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (pendingPosInboxCount > 0) MikroTikCyan.copy(alpha = 0.14f) else CyberDarkCardElevated,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (pendingPosInboxCount > 0) MikroTikCyan else CyberBorder
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenPosInbox(0) }
                        .testTag("dashboard_pos_inbox_btn")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "📦 صندوق طلبات الكروت وبلاغات نقاط البيع",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = TextPrimaryDark
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (pendingPosInboxCount > 0) SemanticWarningAmber.copy(alpha = 0.2f) else MikroTikCyan.copy(alpha = 0.15f)
                        ) {
                            Text(
                                text = if (pendingPosInboxCount > 0) "$pendingPosInboxCount قيد المتابعة" else "فتح الصندوق",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (pendingPosInboxCount > 0) SemanticWarningAmber else MikroTikCyan
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                Button(
                    onClick = onNavigateToQuickSale,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MikroTikPrimary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("action_quick_sale")
                ) {
                    Icon(Icons.Default.FlashOn, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("بيع سريع", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }

                Button(
                    onClick = onNavigateToReceipts,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SemanticIncomeGreen,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("action_receipt_voucher")
                ) {
                    Icon(Icons.Default.TrendingUp, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("سند قبض", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }

                Button(
                    onClick = onNavigateToPayments,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SemanticExpenseRed,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("action_payment_voucher")
                ) {
                    Icon(Icons.Default.TrendingDown, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("سند صرف", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                }
            }
        }

        // Owner-Only Quick Shortcut: Interactive RouterOS API Terminal
        if (com.example.data.auth.RoleAccessPolicy.canAccessRouterOsTerminal(activeRole)) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onNavigateToTerminal() }
                        .testTag("dashboard_router_terminal_card"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFF0A1220)
                    ),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        Color(0xFF34D399).copy(alpha = 0.45f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF34D399).copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Terminal,
                                contentDescription = "فتح تيرمينال RouterOS",
                                tint = Color(0xFF34D399),
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "تيرمينال RouterOS API",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFF34D399).copy(alpha = 0.14f),
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        Color(0xFF34D399).copy(alpha = 0.45f)
                                    )
                                ) {
                                    Text(
                                        text = "لمالك الشبكة",
                                        fontSize = 10.sp,
                                        color = Color(0xFF34D399),
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "تنفيذ أوامر CLI مباشرة عبر RouterOS API مع مساعد الأوامر وحماية الأوامر التدميرية.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            tint = Color(0xFF34D399),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Network Tool Banner: WiFi Spectrum & Channel Inspector
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigateToWifiSpectrum() }
                    .testTag("dashboard_wifi_inspector_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = CyberDarkCardElevated
                ),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    CyberBorder
                )
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MikroTikPrimary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.WifiTethering,
                            contentDescription = null,
                            tint = MikroTikPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "فاحص طيف وقنوات WiFi الميداني",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MikroTikPrimary.copy(alpha = 0.12f),
                                border = androidx.compose.foundation.BorderStroke(1.dp, MikroTikPrimary.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = "2.4G / 5G",
                                    fontSize = 10.sp,
                                    color = MikroTikPrimary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "تحليل الازدحام الراديوي، تقييم القنوات بالنجوم، وتوجيه الهوائيات اللحظي.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                        contentDescription = null,
                        tint = MikroTikPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // Hotspot Card Studio Banner
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigateToCardStudio() }
                    .testTag("dashboard_card_studio_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = CyberDarkCardElevated
                ),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    CyberBorder
                )
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MikroTikCyan.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Router,
                            contentDescription = null,
                            tint = MikroTikCyan,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "استوديو كروت الميكروتك الذكية",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = StatusWarningBg,
                                border = androidx.compose.foundation.BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = "جديد ⚡",
                                    fontSize = 10.sp,
                                    color = SemanticWarningAmber,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "محرر بصري متكامل، توليد بالدفعات، QR تلقائي، وحقن RouterOS فوري.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                        contentDescription = null,
                        tint = MikroTikCyan,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // AI Assistant (Copilot) Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigateToAiAssistant() }
                    .testTag("dashboard_ai_assistant_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = CyberDarkCardElevated
                ),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    CyberBorder
                )
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(AiGeminiPurple.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = AiGeminiPurple,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "مساعد سام الذكي",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = AiGeminiPurple.copy(alpha = 0.14f),
                                border = androidx.compose.foundation.BorderStroke(1.dp, AiGeminiPurple.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = "RouterOS Copilot",
                                    fontSize = 10.sp,
                                    color = AiGeminiPurple,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "أوامر الميكروتك الفورية بالعربية: إدارة الكروت، المواقع المجانية، وفحص الراوتر بدون مفاتيح.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                        contentDescription = null,
                        tint = AiGeminiPurple,
                        modifier = Modifier.size(16.dp)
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
                            border = androidx.compose.foundation.BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.35f))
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

        // Draw baseline
        drawLine(
            color = Color.Gray.copy(alpha = 0.3f),
            start = Offset(0f, height - 2f),
            end = Offset(width, height - 2f),
            strokeWidth = 2f
        )

        // Draw smooth bezier curve between points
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

        // Draw indicator points
        drawCircle(color = Color(0xFF10B981), radius = 6f, center = Offset(width * 0.3f, salesY))
        drawCircle(color = Color(0xFFEF4444), radius = 6f, center = Offset(width * 0.6f, expY))
        drawCircle(color = Color(0xFF3B82F6), radius = 6f, center = Offset(width, profitY))
    }
}
