package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.CurrencyCode
import com.example.data.auth.AppUserRole
import com.example.data.auth.RoleAccessPolicy
import com.example.data.sync.SyncState
import com.example.domain.subscription.AdminAuthPolicy
import com.example.domain.subscription.ResellerApplicationStatus
import com.example.ui.components.BiometricSecuritySettingsCard
import com.example.ui.components.FullRouterRscExportOptionsDialog
import com.example.ui.components.FullRouterRscResultSheet
import com.example.ui.components.RemoteAccessSettingsCard
import com.example.ui.components.RouterCloudBackupCard
import com.example.util.BackupShareHelper
import com.example.util.RouterRscFileExporter
import kotlinx.coroutines.launch
import com.example.ui.theme.BrandCyanContainer
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.LocalAppThemeMode
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.theme.ThemeAppearanceSelectorCard
import com.example.ui.viewmodel.AppViewModel
import com.example.util.AppLockManager
import com.example.util.WhatsAppDispatchTarget
import com.example.util.WhatsAppDispatcher
import com.example.util.findActivity
import kotlinx.coroutines.launch

private enum class SettingsSubPage(val titleAr: String) {
    MAIN("الإعدادات"),
    NETWORK_IDENTITY("هوية الشبكة والتهيئة"),
    EXCHANGE_RATES("أسعار الصرف والعملات")
}

/**
 * Dedicated, market-grade App Settings hub consolidating:
 * 1) Account, Subscription, Reseller & Admin Console
 * 2) Network Identity, Exchange Rates & Team Access Codes (Owner)
 * 3) Firebase Cloud Sync & Encrypted MikroTik RouterOS Backup (.rsc) (Owner)
 * 4) Theme Appearance, Biometric App Lock & WhatsApp Dispatch Preferences
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSettingsScreen(
    viewModel: AppViewModel,
    appLockManager: AppLockManager,
    onNavigateBack: () -> Unit,
    onOpenCloudSyncSheet: () -> Unit,
    onOpenSubscription: () -> Unit,
    onOpenTeamAccessCodes: () -> Unit,
    onOpenAdminDashboard: () -> Unit,
    onOpenResellerPortal: () -> Unit,
    onSwitchAccountOrLogout: () -> Unit,
    onOpenRouterBackupManager: () -> Unit = {},
    onOpenYearEndClosing: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()

    val currentUser by viewModel.currentUser.collectAsState()
    val activeRole by viewModel.activeRole.collectAsState()
    val isAdmin by viewModel.isAdmin.collectAsState()
    val pendingAdminRequestsCount by viewModel.pendingAdminSubscriptionRequestsCount.collectAsState()
    val currentResellerProfile by viewModel.currentResellerProfile.collectAsState()
    val currentResellerApplication by viewModel.currentResellerApplication.collectAsState()
    val subscriptionSettings by viewModel.subscriptionSettings.collectAsState()
    val subscriptionStatus by viewModel.subscriptionStatus.collectAsState()
    val syncState by viewModel.syncState.collectAsState()
    val autoSyncEnabled by viewModel.autoSyncEnabled.collectAsState()
    val autoBackupStatus by viewModel.autoBackupStatus.collectAsState()
    val networkConfig by viewModel.networkRepository.config.collectAsState()
    val organization by viewModel.organization.collectAsState()
    val activeRouter by viewModel.activeRouterProfile.collectAsState()
    val routerCloudBackupMeta by viewModel.routerCloudBackupMeta.collectAsState()
    val isRouterCloudBackupBusy by viewModel.isRouterCloudBackupBusy.collectAsState()
    val routerCloudBackupStatus by viewModel.routerCloudBackupStatus.collectAsState()
    val routerCloudBackupError by viewModel.routerCloudBackupError.collectAsState()
    val fullRscExportState by viewModel.fullRouterRscExportState.collectAsState()
    val activeThemeMode = LocalAppThemeMode.current

    val isOwner = activeRole == AppUserRole.NETWORK_OWNER
    val canAccessOwnerSettings = RoleAccessPolicy.canAccessRouterOsSettings(activeRole)

    var subPage by rememberSaveable { mutableStateOf(SettingsSubPage.MAIN) }
    var showResellerApplicationSheet by rememberSaveable { mutableStateOf(false) }
    var showResellerStatusDialog by remember { mutableStateOf(false) }
    var showFullRscOptionsDialog by remember { mutableStateOf(false) }

    val saveFullRscDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val exportResult = fullRscExportState.result
        if (uri != null && exportResult != null) {
            scope.launch {
                val writeRes = RouterRscFileExporter.writeToSafUri(
                    context = context,
                    uri = uri,
                    rscContent = exportResult.rscScript
                )
                writeRes.onSuccess { writtenBytes ->
                    val sizeLabel = BackupShareHelper.formatFileSize(writtenBytes)
                    Toast.makeText(
                        context,
                        "تم حفظ ملف النسخة النصية بنجاح ($sizeLabel)",
                        Toast.LENGTH_LONG
                    ).show()
                }.onFailure { err ->
                    Toast.makeText(
                        context,
                        err.message ?: "تعذر حفظ الملف على الجهاز",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }
    var preferredWhatsApp by remember {
        mutableStateOf(WhatsAppDispatcher.getPreferredTarget(context))
    }
    val installedWhatsApps = remember(context) {
        WhatsAppDispatcher.detectInstalledWhatsAppApps(context)
    }

    LaunchedEffect(activeRouter?.id, isOwner) {
        if (isOwner) {
            viewModel.refreshRouterCloudBackupMeta()
            viewModel.refreshCurrentResellerApplication()
        }
    }

    BackHandler {
        if (subPage != SettingsSubPage.MAIN) {
            subPage = SettingsSubPage.MAIN
        } else {
            onNavigateBack()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CyberDarkCanvas,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = subPage.titleAr,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (subPage != SettingsSubPage.MAIN) {
                                subPage = SettingsSubPage.MAIN
                            } else {
                                onNavigateBack()
                            }
                        },
                        modifier = Modifier.testTag("settings_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع",
                            tint = TextPrimaryDark
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = CyberDarkSurface
                )
            )
        }
    ) { innerPadding ->
        when (subPage) {
            SettingsSubPage.NETWORK_IDENTITY -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(16.dp)
                ) {
                    NetworkConfigTab(
                        config = networkConfig,
                        currentThemeMode = activeThemeMode,
                        onSelectThemeMode = { viewModel.setThemeMode(it) },
                        onSave = { updated ->
                            scope.launch {
                                viewModel.networkRepository.saveConfig(updated)
                                viewModel.recordActiveUserHeartbeat(
                                    networkNameOverride = updated.networkName,
                                    ownerDisplayNameOverride = updated.ownerName
                                )
                                val today = com.example.core.time.AppClock.todayEpochDay()
                                viewModel.addExchangeRate(
                                    currency = CurrencyCode.USD,
                                    zone = updated.rateZone,
                                    rateMicros = updated.defaultUsdRateMicros,
                                    effectiveDateEpochDay = today,
                                    reason = "تحديث أسعار صرف هوية الشبكة",
                                    confirmSignificantChange = true
                                )
                                viewModel.addExchangeRate(
                                    currency = CurrencyCode.SAR,
                                    zone = updated.rateZone,
                                    rateMicros = updated.defaultSarRateMicros,
                                    effectiveDateEpochDay = today,
                                    reason = "تحديث أسعار صرف هوية الشبكة",
                                    confirmSignificantChange = true
                                )
                                Toast.makeText(context, "تم حفظ بيانات تهيئة الشبكة بنجاح!", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
            }

            SettingsSubPage.EXCHANGE_RATES -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(16.dp)
                ) {
                    RatesHubTab(viewModel = viewModel)
                }
            }

            SettingsSubPage.MAIN -> {
                val activeEmail = currentUser?.email?.takeIf {
                    it.isNotBlank() && !it.endsWith("@sammikrotik.local")
                } ?: "حساب محلي غير مرتبط ببريد"
                val networkDisplayName = networkConfig.networkName.trim()
                    .ifBlank { organization?.name?.trim().orEmpty() }
                    .ifBlank { "لم يتم تعيين اسم الشبكة بعد" }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // =====================================================
                    // GROUP 1: الحساب والاشتراك
                    // =====================================================
                    item {
                        SettingsGroupHeader(title = "الحساب والاشتراك")
                        Spacer(modifier = Modifier.height(8.dp))
                        SettingsGroupCard {
                            // Active Account Summary Row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(BrandCyanPrimary.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AccountCircle,
                                        contentDescription = "الحساب النشط",
                                        tint = BrandCyanPrimary,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = currentUser?.displayName?.takeIf { it.isNotBlank() } ?: activeRole.badgeAr,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimaryDark,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = activeEmail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondaryDark,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = BrandCyanPrimary.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = activeRole.badgeAr,
                                            color = BrandCyanPrimary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = onSwitchAccountOrLogout,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.55f)),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("settings_btn_switch_account")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SwapHoriz,
                                        contentDescription = null,
                                        tint = SemanticExpenseRed,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "تبديل / خروج",
                                        color = SemanticExpenseRed,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }

                            if (canAccessOwnerSettings) {
                                val isPaidActive = subscriptionStatus.isPro && !subscriptionStatus.isExpired
                                val badgeColor = when {
                                    subscriptionStatus.isGracePeriod -> SemanticWarningAmber
                                    isPaidActive -> Color(0xFFFFD700)
                                    else -> BrandCyanPrimary
                                }
                                HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                                SettingsRowItem(
                                    title = "الاشتراك والباقات",
                                    subtitle = if (isPaidActive) {
                                        "باقة ${subscriptionStatus.tier.titleAr} مفعّلة"
                                    } else {
                                        "عرض الباقات وتفعيل Pro أو تجربة 7 أيام"
                                    },
                                    icon = Icons.Default.WorkspacePremium,
                                    iconTint = badgeColor,
                                    badgeText = subscriptionStatus.badgeLabelAr,
                                    badgeColor = badgeColor,
                                    onClick = onOpenSubscription,
                                    testTag = "settings_row_subscription"
                                )
                            }

                            if (AdminAuthPolicy.isActiveReseller(currentResellerProfile)) {
                                HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                                SettingsRowItem(
                                    title = "بوابة وكيل التوزيع المعتمد",
                                    subtitle = "الحصص المتبقية: ${currentResellerProfile?.totalRemainingQuotas() ?: 0} اشتراك",
                                    icon = Icons.Default.Storefront,
                                    iconTint = Color(0xFFFFD700),
                                    onClick = onOpenResellerPortal,
                                    testTag = "settings_row_reseller_portal"
                                )
                            } else if (canAccessOwnerSettings) {
                                val appStatus = currentResellerApplication?.status
                                val badgeText = when (appStatus) {
                                    ResellerApplicationStatus.PENDING -> "قيد المراجعة"
                                    ResellerApplicationStatus.APPROVED -> "معتمد"
                                    ResellerApplicationStatus.REJECTED -> "مرفوض"
                                    null -> "عمولة ${subscriptionSettings.resellerCommissionMinPercent}%–${subscriptionSettings.resellerCommissionMaxPercent}%"
                                }
                                val badgeColor = when (appStatus) {
                                    ResellerApplicationStatus.PENDING -> SemanticWarningAmber
                                    ResellerApplicationStatus.APPROVED -> SemanticIncomeGreen
                                    ResellerApplicationStatus.REJECTED -> SemanticExpenseRed
                                    null -> Color(0xFFFFD700)
                                }
                                HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                                SettingsRowItem(
                                    title = "كن وكيلاً معتمداً",
                                    subtitle = when (appStatus) {
                                        ResellerApplicationStatus.PENDING -> "طلب الوكالة الخاص بك قيد المراجعة الإدارية حالياً"
                                        ResellerApplicationStatus.APPROVED -> "تمت الموافقة على طلبك — افتح بوابة الوكيل"
                                        ResellerApplicationStatus.REJECTED -> "اضغط لمراجعة حالة الطلب أو إعادة التقديم"
                                        null -> "اربح عمولة فورية على توزيع اشتراكات SamMikrotik في منطقتك"
                                    },
                                    icon = Icons.Default.Storefront,
                                    iconTint = Color(0xFFFFD700),
                                    badgeText = badgeText,
                                    badgeColor = badgeColor,
                                    onClick = {
                                        when (appStatus) {
                                            ResellerApplicationStatus.APPROVED -> onOpenResellerPortal()
                                            ResellerApplicationStatus.PENDING -> showResellerStatusDialog = true
                                            ResellerApplicationStatus.REJECTED -> {
                                                if (currentResellerApplication?.canReapplyAt() == true) {
                                                    showResellerApplicationSheet = true
                                                } else {
                                                    showResellerStatusDialog = true
                                                }
                                            }
                                            null -> showResellerApplicationSheet = true
                                        }
                                    },
                                    testTag = "settings_row_become_reseller"
                                )
                            }

                            if (isAdmin && canAccessOwnerSettings) {
                                HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                                SettingsRowItem(
                                    title = "لوحة تحكم المسؤول (Super Admin)",
                                    subtitle = if (pendingAdminRequestsCount > 0) {
                                        "لديك $pendingAdminRequestsCount طلب تفعيل اشتراك بانتظار المراجعة"
                                    } else {
                                        "إدارة المنصة والوكلاء وتدريب سام الذكي"
                                    },
                                    icon = Icons.Default.AdminPanelSettings,
                                    iconTint = Color(0xFFFFD700),
                                    badgeText = if (pendingAdminRequestsCount > 0) "$pendingAdminRequestsCount معلق" else null,
                                    badgeColor = SemanticWarningAmber,
                                    onClick = onOpenAdminDashboard,
                                    testTag = "settings_row_admin_dashboard"
                                )
                            }
                        }
                    }

                    // =====================================================
                    // GROUP 2: هوية الشبكة والتهيئة المالية (Owner Only)
                    // =====================================================
                    if (canAccessOwnerSettings) {
                        item {
                            SettingsGroupHeader(title = "هوية الشبكة والتهيئة المالية")
                            Spacer(modifier = Modifier.height(8.dp))
                            SettingsGroupCard {
                                SettingsRowItem(
                                    title = "هوية الشبكة وبيانات التواصل",
                                    subtitle = networkDisplayName,
                                    icon = Icons.Default.Badge,
                                    iconTint = MikroTikCyan,
                                    onClick = { subPage = SettingsSubPage.NETWORK_IDENTITY },
                                    testTag = "settings_row_network_identity"
                                )
                                HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                                SettingsRowItem(
                                    title = "أسعار الصرف والعملات",
                                    subtitle = "ضبط أسعار USD و SAR ومنطقة الصرف",
                                    icon = Icons.Default.CurrencyExchange,
                                    iconTint = SemanticIncomeGreen,
                                    onClick = { subPage = SettingsSubPage.EXCHANGE_RATES },
                                    testTag = "settings_row_exchange_rates"
                                )
                                if (RoleAccessPolicy.canAccessTeamAndCodesManager(activeRole)) {
                                    HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                                    SettingsRowItem(
                                        title = "إدارة الوكلاء وأكواد نقاط البيع",
                                        subtitle = "إنشاء أكواد الربط وصلاحيات الموزعين والبقالات",
                                        icon = Icons.Default.Groups,
                                        iconTint = BrandCyanPrimary,
                                        onClick = onOpenTeamAccessCodes,
                                        testTag = "settings_row_team_codes"
                                    )
                                }
                                if (RoleAccessPolicy.canAccessYearEndClosing(activeRole)) {
                                    HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                                    SettingsRowItem(
                                        title = "الإقفال السنوي وقفل الفترات المالية",
                                        subtitle = "فحص الجاهزية، إعادة التقييم، ترحيل الأرباح (3301)، وقفل السنة",
                                        icon = Icons.Default.Lock,
                                        iconTint = SemanticWarningAmber,
                                        onClick = onOpenYearEndClosing,
                                        testTag = "settings_row_year_end_closing"
                                    )
                                }
                            }
                        }
                    }

                    // =====================================================
                    // GROUP 3: النسخ الاحتياطي والمزامنة السحابية (Owner Only)
                    // =====================================================
                    if (canAccessOwnerSettings) {
                        item {
                            SettingsGroupHeader(title = "النسخ الاحتياطي والمزامنة السحابية")
                            Spacer(modifier = Modifier.height(8.dp))

                            val fbAuthUser = runCatching {
                                if (com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()) {
                                    com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
                                } else null
                            }.getOrNull()
                            val isSyncing = syncState is SyncState.InProgress
                            val isOnline = fbAuthUser != null
                            val hasLocalEmail = currentUser != null

                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                // Firebase Cloud Sync Card (Relocated from Finance Dashboard)
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("settings_cloud_sync_card"),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                                    border = BorderStroke(1.dp, CyberBorder)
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
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(40.dp)
                                                        .clip(RoundedCornerShape(11.dp))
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
                                                Spacer(modifier = Modifier.width(10.dp))
                                                Column {
                                                    Text(
                                                        text = "مزامنة بيانات التطبيق السحابية",
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = TextPrimaryDark
                                                    )
                                                    val subtitleText = when {
                                                        fbAuthUser == null && hasLocalEmail -> "بانتظار توثيق حساب Google"
                                                        fbAuthUser == null -> "غير متصل بحساب Google"
                                                        autoBackupStatus.phase == com.example.data.sync.AutoCloudBackupPhase.UPLOADING || isSyncing ->
                                                            "جاري النسخ التلقائي الآن..."
                                                        autoBackupStatus.phase == com.example.data.sync.AutoCloudBackupPhase.WAITING_FOR_NETWORK ->
                                                            "تعديلات بانتظار توفر الإنترنت (واي فاي أو بيانات)"
                                                        autoBackupStatus.hasPendingChanges && autoSyncEnabled ->
                                                            "تعديلات بانتظار الرفع التلقائي..."
                                                        else -> fbAuthUser.email ?: currentUser?.email ?: "حساب Google موثق"
                                                    }
                                                    Text(
                                                        text = subtitleText,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = if (isOnline) MikroTikCyan else SemanticWarningAmber,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            val badgePhase = autoBackupStatus.phase
                                            val badgeLabel = when {
                                                isSyncing || badgePhase == com.example.data.sync.AutoCloudBackupPhase.UPLOADING -> "جاري الرفع..."
                                                !isOnline && hasLocalEmail -> "توثيق مطلوب"
                                                !isOnline -> "غير متصل"
                                                !autoSyncEnabled -> "تلقائي متوقف"
                                                badgePhase == com.example.data.sync.AutoCloudBackupPhase.WAITING_FOR_NETWORK -> "بانتظار الإنترنت"
                                                autoBackupStatus.hasPendingChanges -> "بانتظار الرفع"
                                                badgePhase == com.example.data.sync.AutoCloudBackupPhase.SYNCED -> "متزامن تلقائياً"
                                                else -> "متصل"
                                            }
                                            val badgeBg = when {
                                                isSyncing || badgePhase == com.example.data.sync.AutoCloudBackupPhase.UPLOADING -> BrandCyanContainer
                                                !isOnline && !hasLocalEmail -> StatusOfflineBg
                                                !isOnline || !autoSyncEnabled || autoBackupStatus.hasPendingChanges -> StatusWarningBg
                                                else -> StatusOnlineBg
                                            }
                                            val badgeAccent = when {
                                                isSyncing || badgePhase == com.example.data.sync.AutoCloudBackupPhase.UPLOADING -> MikroTikCyan
                                                !isOnline && !hasLocalEmail -> SemanticExpenseRed
                                                !isOnline || !autoSyncEnabled || autoBackupStatus.hasPendingChanges -> SemanticWarningAmber
                                                else -> StatusOnline
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = badgeBg,
                                                border = BorderStroke(1.dp, badgeAccent.copy(alpha = 0.5f)),
                                                modifier = Modifier.testTag("settings_auto_backup_badge")
                                            ) {
                                                Text(
                                                    text = badgeLabel,
                                                    color = badgeAccent,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 11.sp,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                )
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                onClick = {
                                                    if (fbAuthUser == null) {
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
                                                    .heightIn(min = 48.dp)
                                                    .testTag("settings_btn_sync_now")
                                            ) {
                                                Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("مزامنة الآن", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                                            }

                                            OutlinedButton(
                                                onClick = onOpenCloudSyncSheet,
                                                border = BorderStroke(1.dp, CyberBorder),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 48.dp)
                                                    .testTag("settings_btn_open_sync_sheet")
                                            ) {
                                                Icon(Icons.Default.CloudSync, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("خيارات الاستعادة", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = TextPrimaryDark, maxLines = 1)
                                            }
                                        }
                                    }
                                }

                                // Remote Access over SamMikrotik Cloud Relay (Behind Starlink / CGNAT)
                                RemoteAccessSettingsCard(
                                    activeRouter = activeRouter,
                                    profilesRepository = viewModel.routerProfilesRepository,
                                    onOpenSubscription = onOpenSubscription
                                )

                                // On-Router MikroTik Backup Manager (.backup, User Manager, .rsc on router disk)
                                SettingsGroupCard {
                                    SettingsRowItem(
                                        title = "إدارة النسخ الاحتياطي للراوتر",
                                        subtitle = "نسخ النظام (.backup) و User Manager وسكربت (.rsc) على قرص الراوتر",
                                        icon = Icons.Default.SdStorage,
                                        iconTint = BrandCyanPrimary,
                                        badgeText = activeRouter?.host?.takeIf { it.isNotBlank() },
                                        badgeColor = BrandCyanPrimary,
                                        onClick = onOpenRouterBackupManager,
                                        testTag = "settings_row_router_local_backups"
                                    )
                                }

                                // Encrypted MikroTik RouterOS Backup (.rsc) — Relocated from MikrotikOperationsScreen
                                RouterCloudBackupCard(
                                    backupMeta = routerCloudBackupMeta,
                                    activeRouterName = activeRouter?.let { it.name.ifBlank { it.host } },
                                    isBusy = isRouterCloudBackupBusy,
                                    statusMessage = routerCloudBackupStatus,
                                    errorMessage = routerCloudBackupError,
                                    onBackupNow = { viewModel.backupActiveRouterToCloud() },
                                    onExportRsc = { viewModel.exportDecryptedRouterBackupRsc(context) },
                                    darkSurfaceStyle = true,
                                    isPullingFullRsc = fullRscExportState.isPulling,
                                    fullRscErrorMessage = fullRscExportState.errorMessage,
                                    onPullFullTextRsc = {
                                        viewModel.clearFullRouterRscExportError()
                                        showFullRscOptionsDialog = true
                                    }
                                )
                            }
                        }
                    }

                    // =====================================================
                    // GROUP 4: المظهر والأمان وتفضيلات التطبيق
                    // =====================================================
                    item {
                        SettingsGroupHeader(title = "المظهر والأمان وتفضيلات الإرسال")
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            ThemeAppearanceSelectorCard(
                                currentMode = activeThemeMode,
                                onSelectMode = { viewModel.setThemeMode(it) }
                            )

                            BiometricSecuritySettingsCard(
                                appLockManager = appLockManager
                            )

                            // WhatsApp Default Dispatch Preference Card
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_whatsapp_pref_card"),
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
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(Color(0xFF25D366).copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                painter = painterResource(id = com.example.R.drawable.ic_whatsapp),
                                                contentDescription = "تفضيل واتساب",
                                                tint = Color(0xFF25D366),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        Column {
                                            Text(
                                                text = "تطبيق الإرسال الافتراضي (واتساب)",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = TextPrimaryDark
                                            )
                                            Text(
                                                text = if (installedWhatsApps.hasBothWhatsApps) {
                                                    "تم اكتشاف واتساب الرسمي وواتساب الأعمال في جهازك"
                                                } else {
                                                    "حدد كيفية إرسال الفواتير والسندات والكروت للعملاء"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = TextSecondaryDark
                                            )
                                        }
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        WhatsAppDispatchTarget.persistablePreferences.chunked(2).forEach { rowTargets ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                rowTargets.forEach { target ->
                                                    val isSelected = preferredWhatsApp == target
                                                    Surface(
                                                        shape = RoundedCornerShape(10.dp),
                                                        color = if (isSelected) Color(0xFF25D366).copy(alpha = 0.18f) else CyberDarkSurface,
                                                        border = BorderStroke(
                                                            1.dp,
                                                            if (isSelected) Color(0xFF25D366) else CyberBorder
                                                        ),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .heightIn(min = 48.dp)
                                                            .clip(RoundedCornerShape(10.dp))
                                                            .clickable {
                                                                preferredWhatsApp = target
                                                                WhatsAppDispatcher.setPreferredTarget(context, target)
                                                                Toast.makeText(
                                                                    context,
                                                                    "تم ضبط الإرسال الافتراضي: ${target.shortLabelAr}",
                                                                    Toast.LENGTH_SHORT
                                                                ).show()
                                                            }
                                                            .testTag("settings_wa_pref_${target.code.lowercase()}")
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 8.dp, vertical = 10.dp),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Text(
                                                                text = target.shortLabelAr,
                                                                color = if (isSelected) Color(0xFF25D366) else TextPrimaryDark,
                                                                fontSize = 12.sp,
                                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                                maxLines = 1,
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
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }

    if (showResellerApplicationSheet) {
        val applicantEmail = currentUser?.email?.takeIf {
            it.isNotBlank() && !it.endsWith("@sammikrotik.local")
        }.orEmpty()
        ResellerApplicationBottomSheet(
            initialFullName = currentUser?.displayName?.takeIf { it.isNotBlank() }
                ?: networkConfig.ownerName,
            initialPhone = networkConfig.supportPhone,
            applicantEmail = applicantEmail,
            subscriptionConfig = subscriptionSettings,
            onDismiss = { showResellerApplicationSheet = false },
            onSubmit = { fullName, phone, country, region, businessType, estNetworks, notes, onRes ->
                viewModel.submitResellerApplication(
                    fullName = fullName,
                    phone = phone,
                    country = country,
                    region = region,
                    businessType = businessType,
                    estimatedNetworksCount = estNetworks,
                    notes = notes,
                    onResult = onRes
                )
            }
        )
    }

    if (showResellerStatusDialog) {
        val app = currentResellerApplication
        AlertDialog(
            onDismissRequest = { showResellerStatusDialog = false },
            containerColor = CyberDarkSurface,
            title = {
                Text(
                    text = if (app?.status == ResellerApplicationStatus.PENDING) {
                        "طلب الوكالة قيد المراجعة"
                    } else {
                        "حالة طلب الوكالة السابق"
                    },
                    color = Color(0xFFFFD700),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = if (app?.status == ResellerApplicationStatus.PENDING) {
                        "تم استلام طلبك بنجاح وهو قيد المراجعة الإدارية حالياً. سيتم إشعارك فور الاعتماد."
                    } else {
                        val remainingDays = app?.remainingCooldownDaysAt() ?: 30L
                        val reasonLine = app?.rejectionReason?.takeIf { it.isNotBlank() }
                            ?.let { "\nالسبب: $it" }.orEmpty()
                        "لم يتم قبول الطلب السابق.$reasonLine\nيمكنك إعادة التقديم بعد $remainingDays يوم."
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(onClick = { showResellerStatusDialog = false }) {
                    Text("حسناً", color = BrandCyanPrimary, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showFullRscOptionsDialog && isOwner) {
        FullRouterRscExportOptionsDialog(
            activeRouterLabel = activeRouter?.let { it.name.ifBlank { it.host } },
            onDismiss = { showFullRscOptionsDialog = false },
            onConfirmPull = { showSensitive, includeUserManagerAppendix ->
                showFullRscOptionsDialog = false
                viewModel.pullFullRouterTextRsc(
                    showSensitive = showSensitive,
                    includeUserManagerAppendix = includeUserManagerAppendix
                )
            }
        )
    }

    val readyFullRsc = fullRscExportState.result
    if (readyFullRsc != null && isOwner) {
        FullRouterRscResultSheet(
            result = readyFullRsc,
            onDismiss = { viewModel.clearFullRouterRscExportResult() },
            onSaveToDevice = {
                val suggestedName = RouterRscFileExporter.buildSuggestedFileName(
                    identity = readyFullRsc.identity,
                    timestampEpochMs = readyFullRsc.timestampEpochMs
                )
                saveFullRscDocumentLauncher.launch(suggestedName)
            },
            onShareExternal = {
                val suggestedName = RouterRscFileExporter.buildSuggestedFileName(
                    identity = readyFullRsc.identity,
                    timestampEpochMs = readyFullRsc.timestampEpochMs
                )
                val shareRes = RouterRscFileExporter.createCacheShareFile(
                    context = context,
                    fileName = suggestedName,
                    rscContent = readyFullRsc.rscScript
                ).mapCatching { file ->
                    RouterRscFileExporter.shareRscFile(
                        context = context,
                        file = file,
                        routerIdentity = readyFullRsc.identity
                    ).getOrThrow()
                }
                shareRes.onFailure { err ->
                    Toast.makeText(
                        context,
                        err.message ?: "تعذر فتح نافذة المشاركة الخارجية",
                        Toast.LENGTH_LONG
                    ).show()
                }
            },
            onCopyText = {
                if (readyFullRsc.sizeBytes <= BackupShareHelper.SAFE_CLIPBOARD_MAX_BYTES) {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(
                        ClipData.newPlainText("MikroTik Full Export (.rsc)", readyFullRsc.rscScript)
                    )
                    Toast.makeText(context, "تم نسخ النص الكامل (.rsc) إلى الحافظة", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        context,
                        "حجم الملف أكبر من حد الحافظة (256 KB) — استخدم الحفظ في الجهاز أو المشاركة",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
    }
}

@Composable
private fun SettingsGroupHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.ExtraBold,
        color = BrandCyanPrimary,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun SettingsGroupCard(
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, CyberBorder)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun SettingsRowItem(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconTint: Color,
    onClick: () -> Unit,
    testTag: String,
    badgeText: String? = null,
    badgeColor: Color = BrandCyanPrimary
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(iconTint.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = iconTint,
                modifier = Modifier.size(21.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = TextPrimaryDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondaryDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!badgeText.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = badgeColor.copy(alpha = 0.18f),
                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.55f))
            ) {
                Text(
                    text = badgeText,
                    color = badgeColor,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
            contentDescription = null,
            tint = TextSecondaryDark,
            modifier = Modifier.size(14.dp)
        )
    }
}
