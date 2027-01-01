package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.auth.AppUserRole
import com.example.domain.subscription.BillingCycle
import com.example.domain.subscription.PaymentMethodConfig
import com.example.domain.subscription.PricingCurrency
import com.example.domain.subscription.SubscriptionLimits
import com.example.domain.subscription.SubscriptionRequest
import com.example.domain.subscription.SubscriptionTier
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.viewmodel.AppViewModel
import com.example.util.ReceiptImageCodec
import com.example.util.TransactionDateUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionScreen(
    viewModel: AppViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToAdmin: () -> Unit = {},
    onOpenResellerPortal: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val subscriptionStatus by viewModel.subscriptionStatus.collectAsState()
    val monthlyInvoices by viewModel.monthlyActiveInvoicesCount.collectAsState()
    val networkDevices by viewModel.networkRepository.devices.collectAsState()
    val networkConfig by viewModel.networkRepository.config.collectAsState()
    val accessCodes by viewModel.accessCodes.collectAsState()
    val subscriptionConfig by viewModel.subscriptionSettings.collectAsState()
    val userRequests by viewModel.userSubscriptionRequests.collectAsState()
    val isAdmin by viewModel.isAdmin.collectAsState()
    val pendingAdminRequestsCount by viewModel.pendingAdminSubscriptionRequestsCount.collectAsState()
    val currentUser by viewModel.currentUser.collectAsState()
    val currentResellerProfile by viewModel.currentResellerProfile.collectAsState()
    val currentResellerApplication by viewModel.currentResellerApplication.collectAsState()
    val deviceLockConflict by viewModel.deviceLockConflict.collectAsState()
    var isTransferringDevice by remember { mutableStateOf(false) }
    var showResellerApplicationSheet by rememberSaveable { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    val isActiveReseller = com.example.domain.subscription.AdminAuthPolicy.isActiveReseller(currentResellerProfile)
    val userGoogleEmail = currentUser?.email?.trim().orEmpty()
    val userFirebaseUid = currentUser?.uid?.trim().orEmpty()
    val currentNetworkName = networkConfig.networkName.trim()

    val totalDevices = networkDevices.size
    val activeAgentsCount = remember(accessCodes) {
        accessCodes.count { it.role == AppUserRole.DISTRIBUTOR_AGENT && it.isActive }
    }

    val isPaidActive = subscriptionStatus.isPro && !subscriptionStatus.isExpired
    val hardwareId = viewModel.licenseManager.hardwareDeviceId
    val entitlements = subscriptionStatus.entitlements

    var selectedCurrency by remember { mutableStateOf(PricingCurrency.SAR) }
    var selectedCycle by remember { mutableStateOf(BillingCycle.ANNUAL_12M) }

    // Paywall Payment BottomSheet state (survives Activity recreation via rememberSaveable)
    var showPaymentSheet by rememberSaveable { mutableStateOf(false) }
    var sheetTargetTierName by rememberSaveable { mutableStateOf(SubscriptionTier.PRO.name) }
    val sheetTargetTier = remember(sheetTargetTierName) {
        runCatching { SubscriptionTier.valueOf(sheetTargetTierName) }.getOrDefault(SubscriptionTier.PRO)
    }
    var sheetPaymentTab by rememberSaveable { mutableIntStateOf(1) } // 0: Electronic Instant, 1: Manual Transfer (Most Popular)
    val activePaymentMethods = remember(subscriptionConfig) {
        subscriptionConfig.paymentMethods.filter { it.isActive }
            .ifEmpty { subscriptionConfig.paymentMethods }
    }
    var selectedMethodId by remember(activePaymentMethods) {
        mutableStateOf(activePaymentMethods.firstOrNull()?.id.orEmpty())
    }
    var senderReferenceInput by rememberSaveable { mutableStateOf("") }
    var stagedReceiptPath by rememberSaveable { mutableStateOf<String?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isStagingReceipt by remember { mutableStateOf(false) }
    var isSubmittingRequest by remember { mutableStateOf(false) }
    var sheetFeedback by remember { mutableStateOf<String?>(null) }
    var isSheetError by remember { mutableStateOf(false) }
    var showResetLicenseConfirmDialog by remember { mutableStateOf(false) }

    val handlePickedUri: (Uri?) -> Unit = { uri ->
        if (uri != null) {
            isStagingReceipt = true
            sheetFeedback = null
            isSheetError = false
            val oldPath = stagedReceiptPath
            coroutineScope.launch {
                val res = ReceiptImageCodec.stageUriToCache(context, uri)
                isStagingReceipt = false
                res.fold(
                    onSuccess = { stagedFile ->
                        ReceiptImageCodec.deleteStagedFile(oldPath)
                        stagedReceiptPath = stagedFile.absolutePath
                    },
                    onFailure = { err ->
                        isSheetError = true
                        sheetFeedback = err.message ?: "تعذر قراءة صورة الإيصال المختارة. أعد الاختيار."
                    }
                )
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = handlePickedUri
    )

    val safDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = handlePickedUri
    )

    // Decode preview bitmap asynchronously on Dispatchers.IO whenever stagedReceiptPath changes
    LaunchedEffect(stagedReceiptPath) {
        previewBitmap = if (stagedReceiptPath.isNullOrBlank()) {
            null
        } else {
            ReceiptImageCodec.decodeStagedPreview(stagedReceiptPath, maxDimension = 640)
        }
    }

    var activationKeyInput by remember { mutableStateOf("") }
    var resellerVoucherInput by remember { mutableStateOf("") }
    var isRedeemingVoucher by remember { mutableStateOf(false) }
    var voucherFeedback by remember { mutableStateOf<String?>(null) }
    var isVoucherError by remember { mutableStateOf(false) }
    var isCheckingCloud by remember { mutableStateOf(false) }
    var actionMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.syncSubscriptionFromCloud(silentIfFree = true)
        viewModel.refreshDynamicSubscriptionSettings()
        viewModel.refreshUserSubscriptionRequests()
        viewModel.refreshCurrentResellerProfile()
        viewModel.refreshCurrentResellerApplication()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CyberDarkCanvas,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "الاشتراك والباقات",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        val subtitleText = if (
                            subscriptionStatus.tier.titleAr.contains(subscriptionStatus.badgeLabelAr, ignoreCase = true)
                        ) {
                            subscriptionStatus.tier.titleAr
                        } else {
                            "${subscriptionStatus.tier.titleAr} • ${subscriptionStatus.badgeLabelAr}"
                        }
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isPaidActive) Color(0xFFFFD700) else BrandCyanPrimary
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("subscription_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع",
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CyberDarkSurface)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 0. Super Admin Control Card
            if (isAdmin) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("super_admin_card"),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E2113)),
                        border = BorderStroke(1.5.dp, Color(0xFFFFD700))
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0xFFFFD700).copy(alpha = 0.2f),
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.AdminPanelSettings,
                                            contentDescription = null,
                                            tint = Color(0xFFFFD700),
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "حساب المسؤول الأعلى (Super Admin)",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFFFD700)
                                    )
                                    Text(
                                        text = currentUser?.email ?: "المسؤول الأعلى",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.8f)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "إدارة طرق الدفع والحوالات، تعديل أسعار الباقات، ومراجعة طلبات التفعيل الواردة.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.LightGray
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = onNavigateToAdmin,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("open_admin_dashboard_btn"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFFFD700),
                                    contentColor = Color.Black
                                ),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.AdminPanelSettings, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (pendingAdminRequestsCount > 0) {
                                        "فتح لوحة تحكم المسؤول ($pendingAdminRequestsCount طلب معلق)"
                                    } else {
                                        "فتح لوحة تحكم المسؤول والمدفوعات"
                                    },
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // Device-Bound Subscription Lock Warning Card
            deviceLockConflict?.let { conflict ->
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("card_device_lock_conflict"),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = SemanticExpenseRed.copy(alpha = 0.14f)),
                        border = BorderStroke(1.5.dp, SemanticExpenseRed)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = SemanticExpenseRed
                                )
                                Text(
                                    text = "الاشتراك مرتبط بجهاز آخر (${conflict.boundDeviceCount}/${conflict.maxDevices})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = SemanticExpenseRed
                                )
                            }
                            Text(
                                text = conflict.messageArabic,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White
                            )
                            if (conflict.canSelfTransferNow) {
                                Button(
                                    enabled = !isTransferringDevice,
                                    onClick = {
                                        isTransferringDevice = true
                                        viewModel.transferSubscriptionToThisDevice { ok, msg ->
                                            isTransferringDevice = false
                                            actionMessage = msg
                                            isError = !ok
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = BrandCyanPrimary,
                                        contentColor = Color.Black
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("btn_transfer_subscription_device")
                                ) {
                                    if (isTransferringDevice) {
                                        CircularProgressIndicator(
                                            color = Color.Black,
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Text("نقل الاشتراك إلى هذا الجهاز", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    val supportPhone = SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER
                                    val msg = "مرحباً دعم SamMikrotik، أحتاج المساعدة في فك ارتباط جهازي.\nالبريد: ${currentUser?.email.orEmpty()}\nUID: ${currentUser?.uid.orEmpty()}"
                                    com.example.util.WhatsAppDispatcher.sendTextMessage(
                                        context = context,
                                        phoneNumber = supportPhone,
                                        message = msg,
                                        pickerTitleAr = "التواصل مع الدعم الفني"
                                    )
                                },
                                border = BorderStroke(1.dp, SemanticWarningAmber),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("btn_device_lock_support_whatsapp")
                            ) {
                                Text("طلب فك الارتباط عبر واتساب الدعم", color = SemanticWarningAmber, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 1. Hero Status Card + 7-Day Free Pro Trial CTA
            item {
                val heroAccent = when {
                    subscriptionStatus.isGracePeriod -> SemanticWarningAmber
                    isPaidActive -> Color(0xFFFFD700)
                    else -> BrandCyanPrimary
                }
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("subscription_hero_card"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isPaidActive) Color(0xFF16251E) else Color(0xFF131B24)
                    ),
                    border = BorderStroke(1.5.dp, heroAccent.copy(alpha = 0.75f))
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = CircleShape,
                                color = heroAccent.copy(alpha = 0.2f),
                                modifier = Modifier.size(52.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPaidActive) Icons.Default.WorkspacePremium else Icons.Default.Router,
                                        contentDescription = null,
                                        tint = heroAccent,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = subscriptionStatus.tier.titleAr,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isPaidActive) Color(0xFFFFD700) else Color.White
                                )
                                Text(
                                    text = when {
                                        subscriptionStatus.isGracePeriod -> "فترة سماح مجانية بعد الانتهاء — جدد الآن دون انقطاع"
                                        subscriptionStatus.isTempReceiptActive -> "تفعيل مؤقت 24 ساعة قيد المراجعة الإدارية"
                                        subscriptionStatus.isTrial && subscriptionStatus.tier == SubscriptionTier.ENTERPRISE ->
                                            "تجربة Pro Max الشاملة نشطة لمدة 7 أيام (بدون فترة سماح إضافية)"
                                        subscriptionStatus.isTrial -> "تجربة Pro المجانية نشطة لمدة 7 أيام"
                                        isPaidActive -> "اشتراك مفعّل بالكامل بدون علامة مائية"
                                        else -> "150 فاتورة شهرياً • 3 أجهزة • وكيل واحد • 3 فحوصات Wi-Fi"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.LightGray
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = heroAccent.copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, heroAccent.copy(alpha = 0.7f))
                            ) {
                                Text(
                                    text = subscriptionStatus.badgeLabelAr,
                                    color = heroAccent,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        if (isPaidActive) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.Black.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (subscriptionStatus.isLifetime) {
                                        "الصلاحية: دائم مدى الحياة"
                                    } else {
                                        val targetMs = if (subscriptionStatus.isGracePeriod) subscriptionStatus.gracePeriodEndsAtMs else subscriptionStatus.expirationEpochMs
                                        val prefix = if (subscriptionStatus.isGracePeriod) "تنتهي المهلة:" else "ينتهي في:"
                                        "$prefix ${targetMs?.let { TransactionDateUtils.formatDateTime(it) } ?: "غير محدد"}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFE0E0E0)
                                )
                                subscriptionStatus.remainingDays?.let { days ->
                                    Text(
                                        text = "$days يوم متبقي",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (days < 7) SemanticWarningAmber else SemanticIncomeGreen
                                    )
                                }
                            }
                        } else if (!subscriptionStatus.hasUsedTrial) {
                            Button(
                                onClick = {
                                    viewModel.startProTrial { success, msg ->
                                        isError = !success
                                        actionMessage = msg
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("btn_start_pro_trial")
                            ) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "جرّب باقة Pro مجاناً لمدة 7 أيام",
                                    color = Color.Black,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // 2. Resource Consumption Tracker
            item {
                Text(
                    text = "مؤشرات استهلاك الباقة الحالية",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = BrandCyanPrimary
                )
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkSurface)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        QuotaProgressRow(
                            icon = Icons.Default.ReceiptLong,
                            label = "فواتير هذا الشهر (تتجدد شهرياً)",
                            used = monthlyInvoices,
                            limit = if (entitlements.isUnlimitedInvoices) null else entitlements.maxMonthlyInvoices
                        )
                        QuotaProgressRow(
                            icon = Icons.Default.Devices,
                            label = "أجهزة الشبكة والمايكروتك",
                            used = totalDevices,
                            limit = if (entitlements.isUnlimitedDevices) null else entitlements.maxDevices
                        )
                        QuotaProgressRow(
                            icon = Icons.Default.People,
                            label = "الوكلاء والموزعون النشطون",
                            used = activeAgentsCount,
                            limit = if (entitlements.isUnlimitedAgents) null else entitlements.maxAgents
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "محلل طيف الواي فاي الميداني",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.LightGray
                            )
                            Text(
                                text = if (isPaidActive) "مفتوح بلا حدود" else "متبقي ${subscriptionStatus.freeSpectrumScansRemaining} من 3 فحوصات",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = if (isPaidActive) SemanticIncomeGreen else BrandCyanPrimary
                            )
                        }
                    }
                }
            }

            // 3. Multi-Currency & Billing Cycle Paywall Controls
            item {
                Text(
                    text = "خطط الترقية والأسعار",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFFD700)
                )
                Spacer(modifier = Modifier.height(6.dp))
                // Currency Switcher
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PricingCurrency.entries.forEach { cur ->
                        FilterChip(
                            selected = selectedCurrency == cur,
                            onClick = { selectedCurrency = cur },
                            label = {
                                Text(
                                    text = "${cur.nameAr} (${cur.symbolAr})",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = BrandCyanPrimary,
                                selectedLabelColor = Color.Black
                            ),
                            modifier = Modifier.testTag("currency_chip_${cur.code}")
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                // Billing Cycle Switcher
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BillingCycle.entries.forEach { cycle ->
                        val savings = subscriptionConfig.savingsPercent(SubscriptionTier.PRO, cycle)
                        val labelText = if (savings > 0) {
                            "${cycle.titleAr} (وفّر $savings%)"
                        } else {
                            cycle.titleAr
                        }
                        FilterChip(
                            selected = selectedCycle == cycle,
                            onClick = { selectedCycle = cycle },
                            label = {
                                Text(labelText, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFFFFD700),
                                selectedLabelColor = Color.Black
                            ),
                            modifier = Modifier.testTag("cycle_chip_${cycle.months}m")
                        )
                    }
                }
            }

            // 4. Plan Cards: Pro ISP ("الأكثر طلباً") & Enterprise & Starter
            item {
                val proPriceText = subscriptionConfig.formatPrice(SubscriptionTier.PRO, selectedCycle, selectedCurrency)
                val proSavings = subscriptionConfig.savingsPercent(SubscriptionTier.PRO, selectedCycle)
                PlanOfferCard(
                    title = "الباقة الاحترافية (Pro ISP)",
                    badgeText = "الأكثر طلباً",
                    badgeColor = Color(0xFFFFD700),
                    priceText = "$proPriceText / ${selectedCycle.titleAr}",
                    savingsText = if (proSavings > 0) "توفير $proSavings% مقارنة بالاشتراك ربع السنوي" else "مناسب لأصحاب الشبكات المتنامية",
                    features = listOf(
                        "فواتير وأجهزة راوتر غير محدودة",
                        "حتى 10 وكلاء وموزعين ميدانيين",
                        "محلل طيف وقنوات الواي فاي بالكامل بدون قيود",
                        "نسخ احتياطي سحابي مشفر تلقائي (AES-256)",
                        "إزالة العلامة المائية من جميع الفواتير والتقارير"
                    ),
                    isCurrentPlan = isPaidActive && subscriptionStatus.tier == SubscriptionTier.PRO,
                    ctaLabel = "ترقية إلى Pro الآن",
                    ctaColor = Color(0xFFFFD700),
                    testTag = "plan_card_pro",
                    onSelectPlan = {
                        sheetTargetTierName = SubscriptionTier.PRO.name
                        sheetFeedback = null
                        showPaymentSheet = true
                    }
                )
            }

            item {
                val entPriceText = subscriptionConfig.formatPrice(SubscriptionTier.ENTERPRISE, selectedCycle, selectedCurrency)
                val entSavings = subscriptionConfig.savingsPercent(SubscriptionTier.ENTERPRISE, selectedCycle)
                PlanOfferCard(
                    title = SubscriptionTier.ENTERPRISE.titleAr,
                    badgeText = "شامل ومتكامل",
                    badgeColor = BrandCyanPrimary,
                    priceText = "$entPriceText / ${selectedCycle.titleAr}",
                    savingsText = if (entSavings > 0) "توفير $entSavings% للشبكات متعددة الفروع" else "أقصى قدرة تشغيلية ومالية",
                    features = listOf(
                        "جميع ميزات باقة Pro ISP",
                        "ربط الراوتر والدخول عن بُعد عبر نفق سحابي آمن (حصرياً بهذه الباقة)",
                        "إدارة الراوتر والأكسسات من أي مكان خلف Starlink أو NAT بدون IP ثابت",
                        "عدد وكلاء وموزعين وفروع غير محدود",
                        "تقارير مالية ومحاسبية متقدمة كاملة (IFRS)",
                        "دعم فني ومراجعة تفعيل بأولوية قصوى"
                    ),
                    highlightNotice = "ميزة ربط الراوتر والدخول عن بُعد متاحة حصرياً لمشتركي الباقة الشاملة Pro Max فقط.",
                    isCurrentPlan = isPaidActive && subscriptionStatus.tier == SubscriptionTier.ENTERPRISE,
                    ctaLabel = "ترقية إلى Pro Max الآن",
                    ctaColor = BrandCyanPrimary,
                    testTag = "plan_card_enterprise",
                    onSelectPlan = {
                        sheetTargetTierName = SubscriptionTier.ENTERPRISE.name
                        sheetFeedback = null
                        showPaymentSheet = true
                    }
                )
            }

            item {
                PlanOfferCard(
                    title = "الباقة المجانية (Starter)",
                    badgeText = "مجاني",
                    badgeColor = Color.Gray,
                    priceText = "0 ${selectedCurrency.symbolAr}",
                    savingsText = "تجديد تلقائي لعداد الفواتير بداية كل شهر ميلادي",
                    features = listOf(
                        "150 فاتورة شهرياً + تمديد طوارئ 48 ساعة عند الحاجة",
                        "حتى 3 راوترات/أجهزة شبكة",
                        "وكيل ميداني واحد",
                        "3 فحوصات مجانية لمحلل طيف الواي فاي",
                        "علامة مائية خفيفة في أسفل ملفات PDF"
                    ),
                    isCurrentPlan = !isPaidActive,
                    ctaLabel = "مفعّلة حالياً",
                    ctaColor = Color.Gray,
                    testTag = "plan_card_free",
                    onSelectPlan = {}
                )
            }

            // 4b. Become an Approved App Reseller Promo Card (shown to non-resellers)
            if (!isActiveReseller) {
                item {
                    ResellerApplicationPromoCard(
                        subscriptionConfig = subscriptionConfig,
                        existingApplication = currentResellerApplication,
                        onOpenApplicationSheet = { showResellerApplicationSheet = true },
                        onOpenResellerPortal = onOpenResellerPortal
                    )
                }
            }

            // 5. User's Manual Transfer Requests History (if any)
            if (userRequests.isNotEmpty()) {
                item {
                    Text(
                        text = "طلبات التفعيل المرسلة",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = BrandCyanPrimary
                    )
                }
                items(userRequests.size) { idx ->
                    val req = userRequests[idx]
                    UserSubscriptionRequestCard(req)
                }
            }

            // 6. WhatsApp Direct Activation Card
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("whatsapp_activation_card"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF0F2417)),
                    border = BorderStroke(1.5.dp, Color(0xFF25D366))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = CircleShape,
                                color = Color(0xFF25D366).copy(alpha = 0.2f),
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        painter = painterResource(id = com.example.R.drawable.ic_whatsapp),
                                        contentDescription = "WhatsApp",
                                        tint = Color(0xFF25D366),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "دعم وتفعيل سريع عبر واتساب",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Text(
                                    text = "للتفعيل المباشر راسلنا وتساب: 770446040",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF25D366)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val copyPayload = userGoogleEmail.ifBlank { hardwareId }
                                clipboard.setPrimaryClip(ClipData.newPlainText("SamMikrotik Account", copyPayload))
                                com.example.util.WhatsAppDispatcher.sendTextMessage(
                                    context = context,
                                    phoneNumber = SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER,
                                    message = SubscriptionLimits.buildActivationWhatsAppMessage(
                                        userEmail = userGoogleEmail,
                                        userUid = userFirebaseUid,
                                        networkName = currentNetworkName,
                                        hardwareDeviceId = hardwareId
                                    )
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("btn_request_activation_whatsapp"),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366), contentColor = Color.White),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                painter = painterResource(id = com.example.R.drawable.ic_whatsapp),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("راسلنا وتساب على الرقم 770446040", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // 7. Account Identity & Hardware ID Card (Prioritizes Google Email for Instant Cloud Activation)
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                    border = BorderStroke(1.dp, Color(0xFF2C3E50))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (userGoogleEmail.isNotBlank()) {
                            Text(
                                text = "البريد الإلكتروني للتفعيل السحابي الفوري (Google)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = SemanticIncomeGreen
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                    .border(1.dp, SemanticIncomeGreen.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = userGoogleEmail,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        modifier = Modifier.testTag("subscription_google_email_text")
                                    )
                                    if (userFirebaseUid.isNotBlank()) {
                                        Text(
                                            text = "UID: $userFirebaseUid",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.Gray
                                        )
                                    }
                                }
                                Button(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("Google Email", userGoogleEmail))
                                        Toast.makeText(context, "تم نسخ البريد الإلكتروني بنجاح", Toast.LENGTH_SHORT).show()
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("copy_google_email_btn")
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.Black)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("نسخ البريد", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Text(
                            text = "بصمة الجهاز (Hardware ID — للمفاتيح غير المتصلة فقط)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = BrandCyanPrimary
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                .border(1.dp, Color(0xFF37474F), RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = hardwareId,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFFE082),
                                modifier = Modifier.testTag("hardware_id_text")
                            )
                            Button(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("Hardware ID", hardwareId))
                                    Toast.makeText(context, "تم نسخ معرف الجهاز بنجاح", Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("copy_hardware_id_btn")
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.Black)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("نسخ", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 7b. Approved Reseller 12-Char Activation Voucher Redemption
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_reseller_voucher_redemption"),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                    border = BorderStroke(1.2.dp, Color(0xFFFFD700).copy(alpha = 0.55f))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "لديك كود تفعيل من وكيل معتمد؟",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFFFFD700)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "أدخل كود التفعيل المكوّن من 12 خانة الصادر من أحد وكلاء SamMikrotik المعتمدين لتفعيل باقتك فوراً.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = resellerVoucherInput,
                            onValueChange = { resellerVoucherInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reseller_voucher_input"),
                            label = { Text("كود تفعيل الوكيل (XXXX-XXXX-XXXX)") },
                            singleLine = true,
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val clip = clipboard.primaryClip
                                        if (clip != null && clip.itemCount > 0) {
                                            resellerVoucherInput = clip.getItemAt(0).text?.toString() ?: ""
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.ContentPaste, contentDescription = "لصق الكود", tint = Color(0xFFFFD700))
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color(0xFFFFD700),
                                unfocusedBorderColor = Color.Gray,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            )
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = {
                                isRedeemingVoucher = true
                                voucherFeedback = null
                                viewModel.redeemResellerActivationVoucher(resellerVoucherInput) { res ->
                                    isRedeemingVoucher = false
                                    res.fold(
                                        onSuccess = { status ->
                                            isVoucherError = false
                                            voucherFeedback = "تم تفعيل باقة (${status.tier.titleAr}) بنجاح وربطها بجهازك!"
                                            resellerVoucherInput = ""
                                        },
                                        onFailure = { err ->
                                            isVoucherError = true
                                            voucherFeedback = err.message ?: "تعذر التحقق من كود التفعيل"
                                        }
                                    )
                                }
                            },
                            enabled = !isRedeemingVoucher && resellerVoucherInput.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("btn_redeem_reseller_voucher"),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD700)),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            if (isRedeemingVoucher) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.Black)
                            } else {
                                Icon(Icons.Default.Verified, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("تفعيل كود الوكيل الآن", color = Color.Black, fontWeight = FontWeight.ExtraBold)
                            }
                        }

                        voucherFeedback?.let { msg ->
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                color = if (isVoucherError) SemanticExpenseRed.copy(alpha = 0.2f) else SemanticIncomeGreen.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, if (isVoucherError) SemanticExpenseRed else SemanticIncomeGreen)
                            ) {
                                Text(
                                    text = msg,
                                    color = if (isVoucherError) SemanticExpenseRed else SemanticIncomeGreen,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 8. Offline RSA-2048 License Key Activation
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.3f))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "تفعيل المفتاح الرقمي (Offline License RSA-2048)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = BrandCyanPrimary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = activationKeyInput,
                            onValueChange = { activationKeyInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("activation_key_input"),
                            label = { Text("رمز التفعيل (License Key)") },
                            maxLines = 3,
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val clip = clipboard.primaryClip
                                        if (clip != null && clip.itemCount > 0) {
                                            activationKeyInput = clip.getItemAt(0).text?.toString() ?: ""
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.ContentPaste, contentDescription = "لصق من الحافظة", tint = BrandCyanPrimary)
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = BrandCyanPrimary,
                                unfocusedBorderColor = Color.Gray,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            )
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = {
                                actionMessage = null
                                viewModel.activateLicenseKey(activationKeyInput) { result ->
                                    if (result.isSuccess) {
                                        isError = false
                                        actionMessage = "تم تفعيل الترخيص بنجاح!"
                                        activationKeyInput = ""
                                    } else {
                                        isError = true
                                        actionMessage = result.exceptionOrNull()?.message ?: "فشل التحقق من رمز التفعيل"
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("activate_license_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("تفعيل المفتاح الرقمي الآن", color = Color.Black, fontWeight = FontWeight.Bold)
                        }

                        actionMessage?.let { msg ->
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                color = if (isError) SemanticExpenseRed.copy(alpha = 0.2f) else SemanticIncomeGreen.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, if (isError) SemanticExpenseRed else SemanticIncomeGreen)
                            ) {
                                Text(
                                    text = msg,
                                    color = if (isError) SemanticExpenseRed else SemanticIncomeGreen,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 9. Cloud Auto-Renewal Check
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkSurface)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CloudSync, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(22.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text("التحقق من التفعيل السحابي (Firebase)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color.White)
                                Text("مزامنة الاشتراك المعتمد لحسابك تلقائياً", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        val triggerCloudCheck = {
                            isCheckingCloud = true
                            actionMessage = null
                            viewModel.syncSubscriptionFromCloud { success, msg ->
                                isCheckingCloud = false
                                isError = !success
                                actionMessage = msg
                            }
                            viewModel.refreshUserSubscriptionRequests()
                        }
                        OutlinedButton(
                            onClick = triggerCloudCheck,
                            enabled = !isCheckingCloud,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("check_cloud_subscription_btn"),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = BrandCyanPrimary),
                            border = BorderStroke(1.dp, BrandCyanPrimary)
                        ) {
                            if (isCheckingCloud) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = BrandCyanPrimary, strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(if (isCheckingCloud) "جاري التحقق من السحابة..." else "مزامنة والتحقق من الاشتراك عبر السحاب")
                        }
                        if (isError && actionMessage != null && !isCheckingCloud) {
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = triggerCloudCheck,
                                border = BorderStroke(1.dp, SemanticExpenseRed),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("btn_retry_cloud_subscription_sync")
                            ) {
                                Text("إعادة المحاولة الآن", color = SemanticExpenseRed, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 10. Deactivate Option: restricted strictly to Debug builds or Super Admin with confirmation dialog
            if (isPaidActive && (com.example.BuildConfig.DEBUG || isAdmin)) {
                item {
                    OutlinedButton(
                        onClick = { showResetLicenseConfirmDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("deactivate_license_btn"),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SemanticExpenseRed),
                        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f))
                    ) {
                        Text("إلغاء التفعيل المحلي والرجوع للمجاني (للمطور/المسؤول)")
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }

    if (showResetLicenseConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showResetLicenseConfirmDialog = false },
            title = { Text("تأكيد إلغاء التفعيل المحلي", fontWeight = FontWeight.Bold) },
            text = {
                Text("سيتم مسح حالة الاشتراك المخزنة محلياً على هذا الجهاز والرجوع للخطة المجانية مؤقتاً حتى تتم المزامنة السحابية التالية. هل تريد المتابعة؟")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetLicenseConfirmDialog = false
                        viewModel.deactivateLicense()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed)
                ) {
                    Text("تأكيد الإلغاء", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetLicenseConfirmDialog = false }) {
                    Text("إلغاء")
                }
            }
        )
    }

    if (showResellerApplicationSheet) {
        ResellerApplicationBottomSheet(
            initialFullName = currentUser?.displayName?.takeIf { it.isNotBlank() } ?: networkConfig.ownerName,
            initialPhone = networkConfig.supportPhone,
            applicantEmail = userGoogleEmail,
            subscriptionConfig = subscriptionConfig,
            onDismiss = { showResellerApplicationSheet = false },
            onSubmit = { fullName, phone, country, region, businessType, estimatedNetworksCount, notes, onResult ->
                viewModel.submitResellerApplication(
                    fullName = fullName,
                    phone = phone,
                    country = country,
                    region = region,
                    businessType = businessType,
                    estimatedNetworksCount = estimatedNetworksCount,
                    notes = notes,
                    onResult = onResult
                )
            }
        )
    }

    // =========================================================================
    // PAYMENT & MANUAL TRANSFER BOTTOM SHEET
    // =========================================================================
    if (showPaymentSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val expectedAmount = subscriptionConfig.priceInCurrency(sheetTargetTier, selectedCycle, selectedCurrency)
        val formattedExpected = subscriptionConfig.formatPrice(sheetTargetTier, selectedCycle, selectedCurrency)
        val selectedMethod = activePaymentMethods.firstOrNull { it.id == selectedMethodId }
            ?: activePaymentMethods.firstOrNull()

        ModalBottomSheet(
            onDismissRequest = { if (!isSubmittingRequest) showPaymentSheet = false },
            sheetState = sheetState,
            containerColor = CyberDarkSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "إتمام ترقية ${sheetTargetTier.titleAr}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFFD700)
                )
                Text(
                    text = "المدة: ${selectedCycle.titleAr} • المبلغ المطلوب: $formattedExpected",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = BrandCyanPrimary
                )

                // Payment Channel Tabs: Electronic vs Manual Transfer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = sheetPaymentTab == 1,
                        onClick = { sheetPaymentTab = 1 },
                        label = { Text("التحويل اليدوي / المحافظ (الأكثر استخداماً)", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFFFFD700),
                            selectedLabelColor = Color.Black
                        ),
                        modifier = Modifier.weight(1.3f).testTag("tab_manual_transfer")
                    )
                    FilterChip(
                        selected = sheetPaymentTab == 0,
                        onClick = { sheetPaymentTab = 0 },
                        label = { Text("دفع إلكتروني فوري", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BrandCyanPrimary,
                            selectedLabelColor = Color.Black
                        ),
                        modifier = Modifier.weight(1f).testTag("tab_electronic_payment")
                    )
                }

                if (sheetPaymentTab == 0) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = CyberDarkCanvas),
                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CreditCard, contentDescription = null, tint = BrandCyanPrimary)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("الدفع الإلكتروني الفوري والبطاقات", fontWeight = FontWeight.Bold, color = Color.White)
                            }
                            Text(
                                text = "لطلب رابط الدفع الإلكتروني الفوري (بطاقات فيزا / مدى / Apple Pay) واستلام مفتاح التفعيل التلقائي، تواصل عبر قناة التفعيل الفوري أو استخدم التحويل اليدوي المحلي لتفعيل فوري مؤقت 24 ساعة من داخل التطبيق.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.LightGray
                            )
                            Button(
                                onClick = {
                                    com.example.util.WhatsAppDispatcher.sendTextMessage(
                                        context = context,
                                        phoneNumber = SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER,
                                        message = SubscriptionLimits.buildActivationWhatsAppMessage(
                                            userEmail = userGoogleEmail,
                                            userUid = userFirebaseUid,
                                            networkName = currentNetworkName,
                                            hardwareDeviceId = hardwareId,
                                            planSummary = "${sheetTargetTier.shortBadgeAr} لمدة ${selectedCycle.titleAr} ($formattedExpected)"
                                        )
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text("طلب رابط دفع إلكتروني فوري", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    Text(
                        text = "1. اختر حساب التحويل أو المحفظة المحلية:",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    activePaymentMethods.forEach { method ->
                        val isSelected = selectedMethod?.id == method.id
                        PaymentMethodSelectableCard(
                            method = method,
                            isSelected = isSelected,
                            onSelect = { selectedMethodId = method.id },
                            onCopyAccount = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Account Number", method.accountNumber))
                                Toast.makeText(context, "تم نسخ رقم الحساب: ${method.accountNumber}", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }

                    OutlinedTextField(
                        value = senderReferenceInput,
                        onValueChange = { senderReferenceInput = it },
                        label = { Text("اسم المحوّل أو رقم الحوالة المرجعي (اختياري)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("input_sender_reference"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFFFFD700),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )

                    Text(
                        text = "2. أرفق صورة إيصال التحويل:",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    if (sheetTargetTier == SubscriptionTier.ENTERPRISE) {
                        Surface(
                            color = BrandCyanPrimary.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "ملاحظة لباقة Pro Max: يُفعَّل الوصول السحابي عن بُعد للراوتر تلقائياً فور مراجعة الإدارة واعتماد الحوالة في السحابة.",
                                style = MaterialTheme.typography.labelSmall,
                                color = BrandCyanPrimary,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            runCatching {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            }.onFailure {
                                safDocumentLauncher.launch(arrayOf("image/*"))
                            }
                        },
                        enabled = !isStagingReceipt && !isSubmittingRequest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("btn_pick_receipt_photo"),
                        border = BorderStroke(1.dp, BrandCyanPrimary),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = BrandCyanPrimary),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        if (isStagingReceipt) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandCyanPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("جاري تجهيز الصورة...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (!stagedReceiptPath.isNullOrBlank()) "تغيير صورة سند التحويل ✓" else "اختيار صورة سند التحويل من المعرض",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    TextButton(
                        onClick = { safDocumentLauncher.launch(arrayOf("image/*")) },
                        enabled = !isStagingReceipt && !isSubmittingRequest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("btn_pick_receipt_saf_fallback")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, tint = Color.LightGray, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "أو اختيار صورة الإيصال من مدير الملفات (بديل للأجهزة القديمة)",
                            color = Color.LightGray,
                            fontSize = 11.sp
                        )
                    }

                    previewBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "معاينة إيصال التحويل",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, SemanticIncomeGreen, RoundedCornerShape(10.dp))
                        )
                    }

                    if (stagedReceiptPath.isNullOrBlank() && !isStagingReceipt) {
                        Text(
                            text = "يرجى إرفاق صورة سند التحويل أولاً لتفعيل زر الإرسال.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SemanticWarningAmber
                        )
                    }

                    sheetFeedback?.let { fb ->
                        Surface(
                            color = if (isSheetError) SemanticExpenseRed.copy(alpha = 0.2f) else SemanticIncomeGreen.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (isSheetError) SemanticExpenseRed else SemanticIncomeGreen),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = fb,
                                    color = if (isSheetError) SemanticExpenseRed else SemanticIncomeGreen,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    val submitAction = {
                        val method = selectedMethod
                        if (method != null && !stagedReceiptPath.isNullOrBlank()) {
                            isSubmittingRequest = true
                            sheetFeedback = null
                            viewModel.submitManualTransferRequest(
                                tier = sheetTargetTier,
                                durationMonths = selectedCycle.months,
                                currency = selectedCurrency,
                                expectedAmount = expectedAmount,
                                paymentMethod = method,
                                senderReference = senderReferenceInput,
                                receiptUri = null,
                                stagedReceiptFilePath = stagedReceiptPath
                            ) { success, msg ->
                                isSubmittingRequest = false
                                isSheetError = !success
                                sheetFeedback = msg
                                if (success) {
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    stagedReceiptPath = null
                                    previewBitmap = null
                                    senderReferenceInput = ""
                                    showPaymentSheet = false
                                }
                            }
                        }
                    }

                    Button(
                        onClick = submitAction,
                        enabled = !isSubmittingRequest && !isStagingReceipt && selectedMethod != null && !stagedReceiptPath.isNullOrBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD700)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("btn_submit_manual_transfer")
                    ) {
                        if (isSubmittingRequest) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.Black, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = if (isSheetError && !stagedReceiptPath.isNullOrBlank()) {
                                "إعادة محاولة إرسال طلب التفعيل"
                            } else {
                                "إرسال طلب التفعيل للمراجعة"
                            },
                            color = Color.Black,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun QuotaProgressRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    used: Int,
    limit: Int?
) {
    val isUnlimited = limit == null
    val ratio = if (limit == null) 0.15f else com.example.ui.components.safeProgressRatio(used, limit.coerceAtLeast(1))
    val isNear = !isUnlimited && ratio >= 0.8f
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.bodySmall, color = Color.White)
            }
            Text(
                text = if (isUnlimited) "$used / غير محدود" else "$used / $limit",
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = if (isNear) SemanticWarningAmber else Color.White
            )
        }
        Spacer(modifier = Modifier.height(5.dp))
        LinearProgressIndicator(
            progress = { ratio },
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = if (isUnlimited) Color(0xFFFFD700) else if (isNear) SemanticWarningAmber else BrandCyanPrimary,
            trackColor = Color.DarkGray.copy(alpha = 0.5f)
        )
    }
}

@Composable
private fun PlanOfferCard(
    title: String,
    badgeText: String,
    badgeColor: Color,
    priceText: String,
    savingsText: String,
    features: List<String>,
    highlightNotice: String? = null,
    isCurrentPlan: Boolean,
    ctaLabel: String,
    ctaColor: Color,
    testTag: String,
    onSelectPlan: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(if (isCurrentPlan) 1.5.dp else 1.dp, badgeColor.copy(alpha = 0.7f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color.White)
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.2f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.7f))
                ) {
                    Text(
                        text = badgeText,
                        color = badgeColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(priceText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = badgeColor)
            Text(savingsText, style = MaterialTheme.typography.labelSmall, color = Color.LightGray)
            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Spacer(modifier = Modifier.height(10.dp))

            features.forEach { feat ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 2.dp)
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = badgeColor, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(feat, style = MaterialTheme.typography.bodySmall, color = Color(0xFFE2E8F0))
                }
            }

            if (!highlightNotice.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = badgeColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = badgeColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = highlightNotice,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor
                        )
                    }
                }
            }

            if (ctaColor != Color.Gray) {
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onSelectPlan,
                    colors = ButtonDefaults.buttonColors(containerColor = ctaColor),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Default.Star, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(ctaLabel, color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PaymentMethodSelectableCard(
    method: PaymentMethodConfig,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onCopyAccount: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect() }
            .testTag("payment_method_${method.id}"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = if (isSelected) Color(0xFF1A2639) else CyberDarkCanvas),
        border = BorderStroke(1.2.dp, if (isSelected) Color(0xFFFFD700) else Color.White.copy(alpha = 0.14f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    RadioButton(
                        selected = isSelected,
                        onClick = onSelect,
                        colors = RadioButtonDefaults.colors(selectedColor = Color(0xFFFFD700))
                    )
                    Column {
                        Text(method.providerName, fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp)
                        if (method.recipientName.isNotBlank()) {
                            Text("المستلم: ${method.recipientName} (${method.currency})", color = Color.LightGray, fontSize = 11.sp)
                        }
                    }
                }
                OutlinedButton(
                    onClick = onCopyAccount,
                    border = BorderStroke(1.dp, BrandCyanPrimary),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("copy_account_${method.id}")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "نسخ", tint = BrandCyanPrimary, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("نسخ الرقم", fontSize = 11.sp, color = BrandCyanPrimary)
                }
            }
            Text(
                text = "رقم الحساب / المحفظة: ${method.accountNumber}",
                color = Color(0xFFFFE082),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp)
            )
            if (method.notes.isNotBlank()) {
                Text(
                    text = method.notes,
                    color = Color.Gray,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(start = 12.dp, top = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun UserSubscriptionRequestCard(req: SubscriptionRequest) {
    val (statusLabel, statusColor) = when (req.status) {
        SubscriptionRequest.STATUS_APPROVED -> "تم الاعتماد والتفعيل ✅" to SemanticIncomeGreen
        SubscriptionRequest.STATUS_REJECTED -> "مرفوض ❌" to SemanticExpenseRed
        else -> "قيد المراجعة (مفعّل مؤقتاً 24س) ⏳" to SemanticWarningAmber
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = "${req.requestedTier.shortBadgeAr} (${req.durationMonths} شهور) • ${req.expectedAmount} ${req.currencyCode}",
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    fontSize = 12.sp
                )
                Text(statusLabel, color = statusColor, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
            Text("الوسيلة: ${req.paymentMethodName}", color = Color.LightGray, fontSize = 11.sp)
            if (req.status == SubscriptionRequest.STATUS_REJECTED && req.rejectionReason.isNotBlank()) {
                Text("سبب الرفض: ${req.rejectionReason}", color = SemanticExpenseRed, fontSize = 11.sp)
            }
        }
    }
}
