package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.domain.subscription.DynamicSubscriptionConfig
import com.example.domain.subscription.PaymentMethodConfig
import com.example.domain.subscription.PricingCurrency
import com.example.domain.subscription.RepeatTrialConfirmationRequiredException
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
import com.example.core.model.UuidUtils
import java.math.BigDecimal

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminDashboardScreen(
    viewModel: AppViewModel,
    onNavigateBack: () -> Unit,
    onOpenTeamAccessCodes: (() -> Unit)? = null,
    initialTab: Int = 4,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val currentUser by viewModel.currentUser.collectAsState()
    val adminRequests by viewModel.adminSubscriptionRequests.collectAsState()
    val isLoadingRequests by viewModel.isLoadingSubscriptionRequests.collectAsState()
    val adminRequestsError by viewModel.adminSubscriptionRequestsError.collectAsState()
    val livePendingCount by viewModel.pendingAdminSubscriptionRequestsCount.collectAsState()
    val subscriptionSettings by viewModel.subscriptionSettings.collectAsState()
    val platformStats by viewModel.platformUserStats.collectAsState()

    val pendingRequestsCount = remember(adminRequests, livePendingCount) {
        maxOf(livePendingCount, adminRequests.count { it.status == SubscriptionRequest.STATUS_PENDING })
    }

    // 4: Incoming Requests (Default), 8: Subscribers & Account Status, 5: Dynamic Payment Methods & Prices, 1: Direct Cloud Activation, 6: Resellers, 7: AI Training, 3: Inspector, 2: History, 0: Security Notice
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab) }
    var requestStatusFilter by remember { mutableStateOf("ALL") }

    // Tab 1: Direct Cloud Activation inputs (defaults to Pro Max / ENTERPRISE)
    var cloudTargetUid by remember { mutableStateOf("") }
    var cloudCustomerName by remember { mutableStateOf("") }
    var cloudTier by remember { mutableStateOf(SubscriptionTier.ENTERPRISE) }
    var cloudDurationMonths by remember { mutableIntStateOf(12) }
    var isCloudTrial7Days by remember { mutableStateOf(false) }
    var pendingRepeatTrialWarning by remember { mutableStateOf<RepeatTrialConfirmationRequiredException?>(null) }
    var isSubmittingCloud by remember { mutableStateOf(false) }
    var cloudActionMessage by remember { mutableStateOf<String?>(null) }
    var isCloudError by remember { mutableStateOf(false) }

    // Tab 3: Inspector inputs
    var inspectKeyInput by remember { mutableStateOf("") }
    var inspectionResult by remember { mutableStateOf<String?>(null) }
    var isInspectionValid by remember { mutableStateOf(false) }

    // Tab 4: Request inspection & rejection dialogs
    var previewBitmapDialog by remember { mutableStateOf<Bitmap?>(null) }
    var rejectingRequest by remember { mutableStateOf<SubscriptionRequest?>(null) }
    var rejectionReasonInput by remember { mutableStateOf("") }
    var isProcessingRequestAction by remember { mutableStateOf(false) }

    // Tab 5: Dynamic Payment & Pricing Editor state
    var editingMethods by remember(subscriptionSettings) {
        mutableStateOf(subscriptionSettings.paymentMethods)
    }
    var pro3mText by remember(subscriptionSettings) { mutableStateOf(subscriptionSettings.pro3mSar.toString()) }
    var pro6mText by remember(subscriptionSettings) { mutableStateOf(subscriptionSettings.pro6mSar.toString()) }
    var pro12mText by remember(subscriptionSettings) { mutableStateOf(subscriptionSettings.pro12mSar.toString()) }
    var ent3mText by remember(subscriptionSettings) { mutableStateOf(subscriptionSettings.enterprise3mSar.toString()) }
    var ent6mText by remember(subscriptionSettings) { mutableStateOf(subscriptionSettings.enterprise6mSar.toString()) }
    var ent12mText by remember(subscriptionSettings) { mutableStateOf(subscriptionSettings.enterprise12mSar.toString()) }
    var usdRateText by remember(subscriptionSettings) {
        mutableStateOf(formatMicrosToPlain(subscriptionSettings.usdPerSarMicros))
    }
    var yerRateText by remember(subscriptionSettings) {
        mutableStateOf(formatMicrosToPlain(subscriptionSettings.yerPerSarMicros))
    }
    var consultationEnabledEdit by remember(subscriptionSettings) {
        mutableStateOf(subscriptionSettings.consultationEnabled)
    }
    var consultationWhatsAppText by remember(subscriptionSettings) {
        mutableStateOf(subscriptionSettings.consultationWhatsAppNumber)
    }
    var isSavingSettings by remember { mutableStateOf(false) }
    var settingsFeedback by remember { mutableStateOf<String?>(null) }
    var isSettingsError by remember { mutableStateOf(false) }
    var methodDialogTarget by remember { mutableStateOf<PaymentMethodConfig?>(null) }
    var showMethodDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.loadPlatformUserStats()
        viewModel.loadAdminSubscriptionRequests()
        viewModel.refreshDynamicSubscriptionSettings()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CyberDarkCanvas,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "لوحة المسؤول",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFFD700),
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(
                            text = currentUser?.email ?: "المسؤول الأعلى للنظام",
                            style = MaterialTheme.typography.labelSmall,
                            color = BrandCyanPrimary,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("admin_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع",
                            tint = Color.White
                        )
                    }
                },
                actions = {
                    Surface(
                        color = Color(0xFFFFD700).copy(alpha = 0.2f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Text(
                            text = "SUPER ADMIN",
                            color = Color(0xFFFFD700),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CyberDarkSurface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            // Platform & Users Statistics Top Card
            AdminPlatformStatsCard(
                stats = platformStats,
                onRefresh = { viewModel.loadPlatformUserStats() }
            )
            if (onOpenTeamAccessCodes != null) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onOpenTeamAccessCodes,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("admin_open_team_codes_btn"),
                    border = BorderStroke(1.dp, BrandCyanPrimary),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "إدارة الوكلاء والأكواد",
                        color = BrandCyanPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))

            // Scrollable Tab Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedTab == 4,
                    onClick = {
                        selectedTab = 4
                        viewModel.loadAdminSubscriptionRequests(
                            statusFilter = requestStatusFilter.takeUnless { it == "ALL" }
                        )
                    },
                    label = {
                        Text(
                            text = if (pendingRequestsCount > 0) "طلبات التفعيل ($pendingRequestsCount)" else "طلبات التفعيل",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFFFFD700),
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.testTag("admin_tab_requests")
                )
                FilterChip(
                    selected = selectedTab == 8,
                    onClick = {
                        selectedTab = 8
                    },
                    label = { Text("المشتركون وحالة الحسابات", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SemanticIncomeGreen,
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.testTag("admin_tab_subscribers")
                )
                FilterChip(
                    selected = selectedTab == 5,
                    onClick = { selectedTab = 5 },
                    label = { Text("إدارة طرق الدفع والحوالات", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandCyanPrimary,
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.testTag("admin_tab_payment_methods")
                )
                FilterChip(
                    selected = selectedTab == 6,
                    onClick = {
                        selectedTab = 6
                        viewModel.loadAdminResellers()
                        viewModel.loadAdminResellerApplications()
                    },
                    label = { Text("وكلاء توزيع التطبيق", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFFFFD700),
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.testTag("admin_tab_resellers")
                )
                FilterChip(
                    selected = selectedTab == 7,
                    onClick = {
                        selectedTab = 7
                        viewModel.loadAdminAiTrainingData()
                    },
                    label = { Text("تدريب سام الذكي", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandCyanPrimary,
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.testTag("admin_tab_ai_training")
                )
                FilterChip(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    label = { Text("تفعيل سحابي مباشر", fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandCyanPrimary,
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.testTag("admin_tab_cloud")
                )
                FilterChip(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    label = { Text("فحص مفتاح RSA", fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandCyanPrimary,
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.testTag("admin_tab_inspector")
                )
                FilterChip(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    label = { Text("سياسة التوقيع", fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandCyanPrimary,
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.testTag("admin_tab_history")
                )
                FilterChip(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    label = { Text("أمن التراخيص", fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFFFFD700),
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.testTag("admin_tab_security")
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (selectedTab) {
                    8 -> {
                        item {
                            AdminSubscribersTabSection(viewModel = viewModel)
                        }
                    }
                    6 -> {
                        item {
                            AdminResellersTabSection(viewModel = viewModel)
                        }
                    }
                    7 -> {
                        item {
                            AdminAiTrainingTabSection(viewModel = viewModel)
                        }
                    }
                    // =============================================================
                    // TAB 4: INCOMING MANUAL TRANSFER REQUESTS
                    // =============================================================
                    4 -> {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = "طلبات التفعيل الواردة (Hawal/Transfer)",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFFFFD700)
                                        )
                                        Text(
                                            text = "الطلبات المعلقة: $pendingRequestsCount • المعروضة: ${adminRequests.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.LightGray
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.loadAdminSubscriptionRequests(
                                                statusFilter = requestStatusFilter.takeUnless { it == "ALL" }
                                            )
                                        },
                                        border = BorderStroke(1.dp, BrandCyanPrimary),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("btn_refresh_admin_requests")
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = "تحديث", tint = BrandCyanPrimary, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("تحديث", color = BrandCyanPrimary, fontSize = 12.sp)
                                    }
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        "ALL" to "الكل",
                                        SubscriptionRequest.STATUS_PENDING to "معلق",
                                        SubscriptionRequest.STATUS_APPROVED to "معتمد",
                                        SubscriptionRequest.STATUS_REJECTED to "مرفوض"
                                    ).forEach { (filterKey, label) ->
                                        FilterChip(
                                            selected = requestStatusFilter == filterKey,
                                            onClick = {
                                                requestStatusFilter = filterKey
                                                viewModel.loadAdminSubscriptionRequests(
                                                    statusFilter = filterKey.takeUnless { it == "ALL" }
                                                )
                                            },
                                            label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = Color(0xFFFFD700),
                                                selectedLabelColor = Color.Black
                                            ),
                                            modifier = Modifier.testTag("admin_req_filter_$filterKey")
                                        )
                                    }
                                }
                            }
                        }

                        if (isLoadingRequests) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(32.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(color = BrandCyanPrimary)
                                }
                            }
                        } else if (adminRequestsError != null) {
                            item {
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("admin_requests_error_card"),
                                    colors = CardDefaults.cardColors(containerColor = SemanticExpenseRed.copy(alpha = 0.14f)),
                                    border = BorderStroke(1.2.dp, SemanticExpenseRed),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "تعذر تحميل طلبات التفعيل من السحابة",
                                            fontWeight = FontWeight.Bold,
                                            color = SemanticExpenseRed
                                        )
                                        Text(
                                            text = adminRequestsError.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White
                                        )
                                        Button(
                                            onClick = {
                                                viewModel.loadAdminSubscriptionRequests(
                                                    statusFilter = requestStatusFilter.takeUnless { it == "ALL" }
                                                )
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("btn_retry_admin_requests")
                                        ) {
                                            Text("إعادة المحاولة", color = Color.White, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        } else if (adminRequests.isEmpty()) {
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(28.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.Inbox, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(36.dp))
                                        Text("لا توجد طلبات مطابقة للفلتر الحالي", fontWeight = FontWeight.Bold, color = Color.White)
                                        Text(
                                            text = "عندما يرسل العملاء إيصالات التحويل اليدوي ستظهر هنا للمراجعة والاعتماد الفوري.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.Gray
                                        )
                                    }
                                }
                            }
                        } else {
                            itemsIndexed(adminRequests, key = { index, req -> safeLazyKey(req.id, index) }) { _, req ->
                                AdminSubscriptionRequestCard(
                                    request = req,
                                    isProcessing = isProcessingRequestAction,
                                    onZoomReceipt = { bmp -> previewBitmapDialog = bmp },
                                    onApprove = { tier, months ->
                                        isProcessingRequestAction = true
                                        viewModel.approveAdminSubscriptionRequest(req, tier, months) { _, msg ->
                                            isProcessingRequestAction = false
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onRejectClick = {
                                        rejectionReasonInput = ""
                                        rejectingRequest = req
                                    }
                                )
                            }
                        }
                    }

                    // =============================================================
                    // TAB 5: DYNAMIC PAYMENT METHODS & PRICING
                    // =============================================================
                    5 -> {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "الحسابات والمحافظ المعتمدة للتحويل",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = BrandCyanPrimary
                                )
                                Button(
                                    onClick = {
                                        methodDialogTarget = null
                                        showMethodDialog = true
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD700)),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.testTag("btn_add_payment_method")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("إضافة حساب", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }

                        if (editingMethods.isEmpty()) {
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = CyberDarkSurface)
                                ) {
                                    Text(
                                        text = "لا توجد طرق تحويل مضافة. اضغط 'إضافة حساب' لإضافة حساب بنكي أو محفظة محلية.",
                                        color = Color.LightGray,
                                        modifier = Modifier.padding(16.dp)
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(editingMethods, key = { index, method -> safeLazyKey(method.id, index) }) { _, method ->
                                AdminPaymentMethodCard(
                                    method = method,
                                    onToggleActive = { enabled ->
                                        editingMethods = editingMethods.map {
                                            if (it.id == method.id) it.copy(isActive = enabled) else it
                                        }
                                    },
                                    onEdit = {
                                        methodDialogTarget = method
                                        showMethodDialog = true
                                    },
                                    onDelete = {
                                        editingMethods = editingMethods.filterNot { it.id == method.id }
                                    }
                                )
                            }
                        }

                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                                border = BorderStroke(1.dp, Color(0xFFFFD700).copy(alpha = 0.45f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "أسعار الباقات (بالريال السعودي) وأسعار الصرف",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFFFD700)
                                    )
                                    Text(
                                        text = "يتم تحويل الأسعار تلقائياً إلى الدولار والريال اليمني في شاشة الدفع بناءً على معامل الصرف المحدد هنا.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.LightGray
                                    )

                                    Text("باقة Pro ISP (ر.س):", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 12.sp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PriceNumberField(value = pro3mText, onValueChange = { pro3mText = it }, label = "3 شهور", modifier = Modifier.weight(1f))
                                        PriceNumberField(value = pro6mText, onValueChange = { pro6mText = it }, label = "6 شهور", modifier = Modifier.weight(1f))
                                        PriceNumberField(value = pro12mText, onValueChange = { pro12mText = it }, label = "12 شهراً", modifier = Modifier.weight(1f))
                                    }

                                    Text("الباقة الشاملة Pro Max (ر.س):", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 12.sp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PriceNumberField(value = ent3mText, onValueChange = { ent3mText = it }, label = "3 شهور", modifier = Modifier.weight(1f))
                                        PriceNumberField(value = ent6mText, onValueChange = { ent6mText = it }, label = "6 شهور", modifier = Modifier.weight(1f))
                                        PriceNumberField(value = ent12mText, onValueChange = { ent12mText = it }, label = "12 شهراً", modifier = Modifier.weight(1f))
                                    }

                                    Text("أسعار الصرف مقابل 1 ريال سعودي:", fontWeight = FontWeight.Bold, color = BrandCyanPrimary, fontSize = 12.sp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PriceNumberField(
                                            value = usdRateText,
                                            onValueChange = { usdRateText = it },
                                            label = "دولار لكل 1 ر.س",
                                            isDecimal = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                        PriceNumberField(
                                            value = yerRateText,
                                            onValueChange = { yerRateText = it },
                                            label = "ريال يمني لكل 1 ر.س",
                                            isDecimal = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }

                                    HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

                                    Text(
                                        text = "إعدادات بطاقة «خبير شبكتك تحت الطلب» (الاستشارات الهندسية)",
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF25D366),
                                        fontSize = 12.sp
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "تفعيل بطاقة الاستشارة الهندسية لملاك الشبكات",
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = "تظهر حصرياً لمالك الشبكة لتحويله إلى واتساب المهندسين",
                                                color = Color.LightGray,
                                                fontSize = 10.5.sp
                                            )
                                        }
                                        Switch(
                                            checked = consultationEnabledEdit,
                                            onCheckedChange = { consultationEnabledEdit = it },
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = Color.Black,
                                                checkedTrackColor = Color(0xFF25D366)
                                            ),
                                            modifier = Modifier.testTag("switch_admin_consultation_enabled")
                                        )
                                    }
                                    OutlinedTextField(
                                        value = consultationWhatsAppText,
                                        onValueChange = { consultationWhatsAppText = it.filter { ch -> ch.isDigit() || ch == '+' }.take(20) },
                                        label = { Text("رقم واتساب الاستشارات الهندسية (مع مفتاح الدولة)") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("input_admin_consultation_whatsapp"),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = Color(0xFF25D366),
                                            unfocusedBorderColor = Color.Gray,
                                            focusedTextColor = Color.White,
                                            unfocusedTextColor = Color.White
                                        )
                                    )

                                    settingsFeedback?.let { fb ->
                                        Text(
                                            text = fb,
                                            color = if (isSettingsError) SemanticExpenseRed else SemanticIncomeGreen,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    Button(
                                        onClick = {
                                            val newConfig = DynamicSubscriptionConfig(
                                                pro3mSar = pro3mText.toLongOrNull()?.takeIf { it > 0L } ?: subscriptionSettings.pro3mSar,
                                                pro6mSar = pro6mText.toLongOrNull()?.takeIf { it > 0L } ?: subscriptionSettings.pro6mSar,
                                                pro12mSar = pro12mText.toLongOrNull()?.takeIf { it > 0L } ?: subscriptionSettings.pro12mSar,
                                                enterprise3mSar = ent3mText.toLongOrNull()?.takeIf { it > 0L } ?: subscriptionSettings.enterprise3mSar,
                                                enterprise6mSar = ent6mText.toLongOrNull()?.takeIf { it > 0L } ?: subscriptionSettings.enterprise6mSar,
                                                enterprise12mSar = ent12mText.toLongOrNull()?.takeIf { it > 0L } ?: subscriptionSettings.enterprise12mSar,
                                                usdPerSarMicros = parsePlainToMicros(usdRateText) ?: subscriptionSettings.usdPerSarMicros,
                                                yerPerSarMicros = parsePlainToMicros(yerRateText) ?: subscriptionSettings.yerPerSarMicros,
                                                paymentMethods = editingMethods,
                                                resellerCommissionMinPercent = subscriptionSettings.resellerCommissionMinPercent,
                                                resellerCommissionMaxPercent = subscriptionSettings.resellerCommissionMaxPercent,
                                                consultationEnabled = consultationEnabledEdit,
                                                consultationWhatsAppNumber = consultationWhatsAppText.trim()
                                                    .ifBlank { SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER },
                                                updatedAtEpochMs = System.currentTimeMillis()
                                            )
                                            isSavingSettings = true
                                            settingsFeedback = null
                                            viewModel.saveAdminSubscriptionSettings(newConfig) { success, msg ->
                                                isSavingSettings = false
                                                isSettingsError = !success
                                                settingsFeedback = msg
                                            }
                                        },
                                        enabled = !isSavingSettings,
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp)
                                            .testTag("btn_save_admin_subscription_settings")
                                    ) {
                                        if (isSavingSettings) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.Black, strokeWidth = 2.dp)
                                            Spacer(modifier = Modifier.width(8.dp))
                                        }
                                        Text("حفظ ونشر طرق الدفع والأسعار في السحابة", color = Color.Black, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    // =============================================================
                    // TAB 1: DIRECT CLOUD ACTIVATION IN FIRESTORE
                    // =============================================================
                    1 -> {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                                border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        text = "تفعيل الاشتراك السحابي المباشر (Firestore)",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = BrandCyanPrimary
                                    )
                                    Text(
                                        text = "أدخل البريد الإلكتروني لحساب Google للعميل (أو Firebase UID). يتم التحقق التلقائي من المعرّف، تمديد المدة تراكمياً، وإرسال إشعار فوري لهاتف العميل:",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.LightGray
                                    )

                                    Spacer(modifier = Modifier.height(14.dp))

                                    OutlinedTextField(
                                        value = cloudTargetUid,
                                        onValueChange = { cloudTargetUid = it.trim() },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("input_direct_cloud_target"),
                                        label = { Text("البريد الإلكتروني (Google) أو معرّف Firebase UID") },
                                        placeholder = { Text("customer@gmail.com — لا تدخل بصمة الجهاز SAM-") },
                                        singleLine = true,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = BrandCyanPrimary,
                                            focusedTextColor = Color.White,
                                            unfocusedTextColor = Color.White
                                        )
                                    )

                                    Spacer(modifier = Modifier.height(10.dp))

                                    OutlinedTextField(
                                        value = cloudCustomerName,
                                        onValueChange = { cloudCustomerName = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("اسم العميل / الشبكة (اختياري)") },
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = BrandCyanPrimary,
                                            focusedTextColor = Color.White,
                                            unfocusedTextColor = Color.White
                                        )
                                    )

                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text("اختر الباقة:", style = MaterialTheme.typography.labelMedium, color = Color.White)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf(SubscriptionTier.ENTERPRISE, SubscriptionTier.PRO).forEach { tierOpt ->
                                            FilterChip(
                                                selected = if (isCloudTrial7Days) tierOpt == SubscriptionTier.ENTERPRISE else cloudTier == tierOpt,
                                                enabled = !isCloudTrial7Days || tierOpt == SubscriptionTier.ENTERPRISE,
                                                onClick = { cloudTier = tierOpt },
                                                label = { Text(tierOpt.titleAr, fontWeight = FontWeight.Bold, fontSize = 11.sp) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = Color(0xFFFFD700),
                                                    selectedLabelColor = Color.Black
                                                ),
                                                modifier = Modifier.testTag("direct_cloud_tier_${tierOpt.name}")
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text("مدة الاشتراك:", style = MaterialTheme.typography.labelMedium, color = Color.White)
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        FilterChip(
                                            selected = isCloudTrial7Days,
                                            onClick = {
                                                isCloudTrial7Days = true
                                                cloudTier = SubscriptionTier.ENTERPRISE
                                                cloudDurationMonths = 0
                                            },
                                            label = { Text("تجربة Pro Max (7 أيام)", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = SemanticWarningAmber,
                                                selectedLabelColor = Color.Black
                                            ),
                                            modifier = Modifier.testTag("direct_cloud_duration_trial_7d")
                                        )
                                        listOf(3 to "3 شهور", 6 to "6 شهور", 12 to "12 شهراً", 0 to "مدى الحياة").forEach { (m, label) ->
                                            FilterChip(
                                                selected = !isCloudTrial7Days && cloudDurationMonths == m,
                                                onClick = {
                                                    isCloudTrial7Days = false
                                                    cloudDurationMonths = m
                                                },
                                                label = { Text(label, fontSize = 12.sp) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = BrandCyanPrimary,
                                                    selectedLabelColor = Color.Black
                                                )
                                            )
                                        }
                                    }

                                    if (isCloudTrial7Days) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Surface(
                                            color = SemanticWarningAmber.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.65f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "تُفعّل باقة Pro Max تجريبياً لمدة 7 أيام دقيقة بدون أي فترة سماح إضافية (Zero Grace Period) في التطبيق أو السحابة، مع حماية كاملة تمنع استبدال أي اشتراك مدفوع نشط.",
                                                color = SemanticWarningAmber,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontSize = 11.sp,
                                                modifier = Modifier.padding(10.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))

                                    val triggerDirectCloudActivation: (Boolean) -> Unit = { allowRepeat ->
                                        if (cloudTargetUid.isBlank()) {
                                            cloudActionMessage = "يرجى إدخال البريد الإلكتروني لحساب Google أو معرّف Firebase UID."
                                            isCloudError = true
                                        } else {
                                            isSubmittingCloud = true
                                            cloudActionMessage = null
                                            viewModel.setCloudSubscriptionForUser(
                                                targetUid = cloudTargetUid,
                                                tier = if (isCloudTrial7Days) SubscriptionTier.ENTERPRISE.name else cloudTier.name,
                                                months = if (isCloudTrial7Days) 0 else cloudDurationMonths,
                                                customerName = cloudCustomerName,
                                                isTrial = isCloudTrial7Days,
                                                allowRepeatTrial = allowRepeat,
                                                onRepeatTrialConfirmationRequired = { repeatErr ->
                                                    pendingRepeatTrialWarning = repeatErr
                                                }
                                            ) { success, msg ->
                                                isSubmittingCloud = false
                                                isCloudError = !success
                                                cloudActionMessage = msg
                                            }
                                        }
                                    }

                                    Button(
                                        onClick = { triggerDirectCloudActivation(false) },
                                        enabled = !isSubmittingCloud,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("btn_direct_cloud_activate"),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (isCloudTrial7Days) SemanticWarningAmber else BrandCyanPrimary
                                        ),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        if (isSubmittingCloud) {
                                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.Black, strokeWidth = 2.dp)
                                            Spacer(modifier = Modifier.width(8.dp))
                                        }
                                        Text(
                                            text = if (isCloudTrial7Days) "منح تجربة Pro Max (7 أيام) الآن" else "تفعيل الاشتراك السحابي في Firestore",
                                            color = Color.Black,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    cloudActionMessage?.let { msg ->
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Surface(
                                            color = if (isCloudError) SemanticExpenseRed.copy(alpha = 0.14f) else SemanticIncomeGreen.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, if (isCloudError) SemanticExpenseRed else SemanticIncomeGreen),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = msg,
                                                    color = if (isCloudError) SemanticExpenseRed else SemanticIncomeGreen,
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                                if (isCloudError && !isSubmittingCloud) {
                                                    OutlinedButton(
                                                        onClick = { triggerDirectCloudActivation(false) },
                                                        border = BorderStroke(1.dp, SemanticExpenseRed),
                                                        modifier = Modifier
                                                            .height(48.dp)
                                                            .testTag("btn_retry_direct_cloud_activation")
                                                    ) {
                                                        Text("إعادة المحاولة", color = SemanticExpenseRed, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // =============================================================
                    // TAB 2: CLIENT SIGNER DECOUPLED SECURITY NOTICE
                    // =============================================================
                    2 -> {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                                border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.4f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "تم تحصين التراخيص بالكامل (Verify-Only APK)",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = SemanticIncomeGreen
                                    )
                                    Text(
                                        text = "تم حذف أداة التوقيع المحلي نهائياً من تطبيق الأندرويد لحماية المفاتيح الخاصة من الهندسة العكسية. لإصدار التراخيص اعتمد على التفعيل السحابي المباشر أو نظام أكواد الوكلاء المعتمدين أو أداة لوحة الإدارة المستقلة (admin-panel).",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color(0xFFCBD5E1)
                                    )
                                }
                            }
                        }
                    }

                    // =============================================================
                    // TAB 3: KEY INSPECTOR & VERIFIER
                    // =============================================================
                    3 -> {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = CyberDarkSurface)
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        text = "فحص والتحقق من صحة مفتاح تفعيل RSA-2048",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = BrandCyanPrimary
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))

                                    OutlinedTextField(
                                        value = inspectKeyInput,
                                        onValueChange = { inspectKeyInput = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("الصق رمز التفعيل هنا") },
                                        maxLines = 4,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = BrandCyanPrimary,
                                            focusedTextColor = Color.White,
                                            unfocusedTextColor = Color.White
                                        )
                                    )

                                    Spacer(modifier = Modifier.height(12.dp))

                                    Button(
                                        onClick = {
                                            val res = viewModel.licenseManager.activateLicenseKey(inspectKeyInput)
                                            if (res.isSuccess) {
                                                val st = res.getOrThrow()
                                                isInspectionValid = true
                                                inspectionResult = "المفتاح سليم وموقّع رقمياً!\nالجهاز: ${st.hardwareDeviceId}\nالخطة: ${st.tier.name}\nالعميل: ${st.customerName ?: "غير محدد"}"
                                            } else {
                                                isInspectionValid = false
                                                inspectionResult = "غير صالح: ${res.exceptionOrNull()?.message}"
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                    ) {
                                        Text("فحص التوقيع وصلاحية المفتاح", color = Color.Black, fontWeight = FontWeight.Bold)
                                    }

                                    inspectionResult?.let { resText ->
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Surface(
                                            color = if (isInspectionValid) SemanticIncomeGreen.copy(alpha = 0.15f) else SemanticExpenseRed.copy(alpha = 0.15f),
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, if (isInspectionValid) SemanticIncomeGreen else SemanticExpenseRed)
                                        ) {
                                            Text(
                                                text = resText,
                                                color = if (isInspectionValid) SemanticIncomeGreen else SemanticExpenseRed,
                                                style = MaterialTheme.typography.bodySmall,
                                                modifier = Modifier.padding(12.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // =============================================================
                    // TAB 0: HARDENED SECURITY NOTICE
                    // =============================================================
                    0 -> {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1A14)),
                                border = BorderStroke(1.dp, Color(0xFFFFD700).copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        text = "توليد التراخيص وإدارتها (تحصين أمني)",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFFFD700)
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "لحماية نظام التراخيص ومنع تسريب المفتاح الخاص، تم إزالة التوليد المحلي من حزمة APK وتفويض التفعيل حصرياً عبر تبويب 'طلبات التفعيل' أو 'التفعيل السحابي المباشر'.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.LightGray
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Button(
                                        onClick = { selectedTab = 4 },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary)
                                    ) {
                                        Text("الانتقال إلى طلبات التفعيل الواردة", color = Color.Black, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(20.dp)) }
            }
        }
    }

    // Repeat 7-Day Trial Confirmation Dialog (Tab 1)
    pendingRepeatTrialWarning?.let { repeatErr ->
        AlertDialog(
            onDismissRequest = { if (!isSubmittingCloud) pendingRepeatTrialWarning = null },
            containerColor = CyberDarkSurface,
            title = {
                Text("تأكيد تكرار التجربة المجانية (7 أيام)", color = SemanticWarningAmber, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = repeatErr.message ?: "حصل هذا العميل سابقاً على تجربة Pro Max.",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (repeatErr.lastTrialGrantedAtMs > 0L) {
                        Text(
                            text = "تاريخ آخر تجربة: ${TransactionDateUtils.formatDateTime(repeatErr.lastTrialGrantedAtMs)} (عدد المرات: ${repeatErr.trialCount})",
                            color = Color.LightGray,
                            fontSize = 11.sp
                        )
                    }
                    Text(
                        text = "هل تريد بالتأكيد منح هذا الحساب تجربة Pro Max إضافية لمدة 7 أيام بدون فترة سماح؟",
                        color = SemanticWarningAmber,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingRepeatTrialWarning = null
                        isSubmittingCloud = true
                        cloudActionMessage = null
                        viewModel.setCloudSubscriptionForUser(
                            targetUid = cloudTargetUid,
                            tier = SubscriptionTier.ENTERPRISE.name,
                            months = 0,
                            customerName = cloudCustomerName,
                            isTrial = true,
                            allowRepeatTrial = true
                        ) { success, msg ->
                            isSubmittingCloud = false
                            isCloudError = !success
                            cloudActionMessage = msg
                        }
                    },
                    enabled = !isSubmittingCloud,
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticWarningAmber)
                ) {
                    Text("نعم، امنح تجربة إضافية", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingRepeatTrialWarning = null },
                    enabled = !isSubmittingCloud
                ) {
                    Text("إلغاء", color = Color.White)
                }
            }
        )
    }

    // Fullscreen Receipt Image Zoom Dialog
    previewBitmapDialog?.let { bmp ->
        Dialog(onDismissRequest = { previewBitmapDialog = null }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CyberDarkSurface,
                border = BorderStroke(1.dp, BrandCyanPrimary)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("معاينة إيصال التحويل", fontWeight = FontWeight.Bold, color = Color.White)
                        IconButton(onClick = { previewBitmapDialog = null }) {
                            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = Color.White)
                        }
                    }
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "صورة إيصال التحويل المكبرة",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(420.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                }
            }
        }
    }

    // Reject Request Reason Dialog
    rejectingRequest?.let { req ->
        AlertDialog(
            onDismissRequest = { if (!isProcessingRequestAction) rejectingRequest = null },
            title = { Text("رفض طلب التفعيل", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("العميل: ${req.customerName.ifBlank { req.userEmail }}")
                    OutlinedTextField(
                        value = rejectionReasonInput,
                        onValueChange = { rejectionReasonInput = it },
                        label = { Text("سبب الرفض (سيظهر للعميل)") },
                        placeholder = { Text("مثال: صورة الإيصال غير واضحة أو المبلغ غير مطابق") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        isProcessingRequestAction = true
                        viewModel.rejectAdminSubscriptionRequest(
                            requestId = req.id,
                            reason = rejectionReasonInput,
                            targetUserId = req.userId
                        ) { _, msg ->
                            isProcessingRequestAction = false
                            rejectingRequest = null
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = !isProcessingRequestAction,
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed)
                ) {
                    Text("تأكيد الرفض", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { rejectingRequest = null },
                    enabled = !isProcessingRequestAction
                ) {
                    Text("إلغاء")
                }
            }
        )
    }

    // Add / Edit Payment Method Dialog
    if (showMethodDialog) {
        PaymentMethodEditorDialog(
            initial = methodDialogTarget,
            onDismiss = { showMethodDialog = false },
            onSave = { saved ->
                editingMethods = if (methodDialogTarget == null) {
                    editingMethods + saved
                } else {
                    editingMethods.map { if (it.id == saved.id) saved else it }
                }
                showMethodDialog = false
            }
        )
    }
}

@Composable
private fun AdminSubscriptionRequestCard(
    request: SubscriptionRequest,
    isProcessing: Boolean,
    onZoomReceipt: (Bitmap) -> Unit,
    onApprove: (SubscriptionTier, Int) -> Unit,
    onRejectClick: () -> Unit
) {
    val receiptBitmap = remember(request.id, request.receiptImageBase64) {
        ReceiptImageCodec.decodeBase64ToBitmap(request.receiptImageBase64)
    }
    var chosenTier by remember(request.id) { mutableStateOf(request.requestedTier) }
    var chosenMonths by remember(request.id) { mutableIntStateOf(request.durationMonths) }

    val (statusLabel, statusColor) = when (request.status) {
        SubscriptionRequest.STATUS_APPROVED -> "معتمد ومفعّل" to SemanticIncomeGreen
        SubscriptionRequest.STATUS_REJECTED -> "مرفوض" to SemanticExpenseRed
        else -> "بانتظار المراجعة" to SemanticWarningAmber
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_request_card_${request.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(1.2.dp, statusColor.copy(alpha = 0.6f))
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = request.customerName.ifBlank { "عميل بدون اسم" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = request.userEmail.ifBlank { request.userId },
                        style = MaterialTheme.typography.bodySmall,
                        color = BrandCyanPrimary
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, statusColor)
                ) {
                    Text(
                        text = statusLabel,
                        color = statusColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            Text(
                text = "الباقة المطلوبة: ${request.requestedTier.titleAr} • المدة: ${request.durationMonths} شهور • المبلغ: ${request.expectedAmount} ${request.currencyCode}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFFFE082)
            )
            Text(
                text = "الوسيلة: ${request.paymentMethodName}" +
                    if (request.senderReference.isNotBlank()) " • المرجع: ${request.senderReference}" else "",
                style = MaterialTheme.typography.bodySmall,
                color = Color.LightGray
            )
            Text(
                text = "الجهاز: ${request.hardwareDeviceId} • التاريخ: ${TransactionDateUtils.formatDateTime(request.createdAtEpochMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = Color.Gray
            )

            if (receiptBitmap != null) {
                Image(
                    bitmap = receiptBitmap.asImageBitmap(),
                    contentDescription = "صورة إيصال التحويل (اضغط للتكبير)",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, BrandCyanPrimary.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .clickable { onZoomReceipt(receiptBitmap) }
                )
                Text(
                    text = "اضغط على الصورة لتكبير الإيصال وفحصه",
                    style = MaterialTheme.typography.labelSmall,
                    color = BrandCyanPrimary
                )
            }

            if (request.status == SubscriptionRequest.STATUS_PENDING) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(SubscriptionTier.PRO, SubscriptionTier.ENTERPRISE).forEach { t ->
                        FilterChip(
                            selected = chosenTier == t,
                            onClick = { chosenTier = t },
                            label = { Text(t.shortBadgeAr, fontSize = 11.sp) }
                        )
                    }
                    listOf(3 to "3م", 6 to "6م", 12 to "12م", 0 to "دائم").forEach { (m, lbl) ->
                        FilterChip(
                            selected = chosenMonths == m,
                            onClick = { chosenMonths = m },
                            label = { Text(lbl, fontSize = 11.sp) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onApprove(chosenTier, chosenMonths) },
                        enabled = !isProcessing,
                        colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1.3f)
                            .height(48.dp)
                            .testTag("btn_approve_request_${request.id}")
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("اعتماد وتفعيل الاشتراك", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onRejectClick,
                        enabled = !isProcessing,
                        border = BorderStroke(1.dp, SemanticExpenseRed),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(0.7f)
                            .height(48.dp)
                            .testTag("btn_reject_request_${request.id}")
                    ) {
                        Text("رفض الطلب", color = SemanticExpenseRed, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            } else {
                val reviewedAtText = request.reviewedAtEpochMs?.let { TransactionDateUtils.formatDateTime(it) } ?: ""
                Text(
                    text = "تمت المراجعة بواسطة ${request.reviewedBy} $reviewedAtText",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.Gray
                )
                if (request.status == SubscriptionRequest.STATUS_REJECTED && request.rejectionReason.isNotBlank()) {
                    Text(
                        text = "سبب الرفض: ${request.rejectionReason}",
                        style = MaterialTheme.typography.bodySmall,
                        color = SemanticExpenseRed
                    )
                }
            }
        }
    }
}

@Composable
private fun AdminPaymentMethodCard(
    method: PaymentMethodConfig,
    onToggleActive: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_method_card_${method.id}"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(1.dp, if (method.isActive) BrandCyanPrimary.copy(alpha = 0.5f) else Color.Gray.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.AccountBalance, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(method.providerName, fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp)
                        Text("${method.recipientName} • ${method.currency}", color = Color.LightGray, fontSize = 11.sp)
                    }
                }
                Switch(
                    checked = method.isActive,
                    onCheckedChange = onToggleActive,
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = BrandCyanPrimary)
                )
            }
            Text(
                text = "الحساب/المحفظة: ${method.accountNumber}",
                color = Color(0xFFFFE082),
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
            if (method.notes.isNotBlank()) {
                Text(method.notes, color = Color.Gray, fontSize = 11.sp)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "تعديل", tint = BrandCyanPrimary)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "حذف", tint = SemanticExpenseRed)
                }
            }
        }
    }
}

@Composable
private fun PaymentMethodEditorDialog(
    initial: PaymentMethodConfig?,
    onDismiss: () -> Unit,
    onSave: (PaymentMethodConfig) -> Unit
) {
    var providerName by remember { mutableStateOf(initial?.providerName.orEmpty()) }
    var recipientName by remember { mutableStateOf(initial?.recipientName ?: "إدارة SamMikrotik") }
    var accountNumber by remember { mutableStateOf(initial?.accountNumber.orEmpty()) }
    var currency by remember { mutableStateOf(initial?.currency ?: "SAR") }
    var notes by remember { mutableStateOf(initial?.notes.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initial == null) "إضافة وسيلة دفع / حوالة" else "تعديل وسيلة الدفع",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = providerName,
                    onValueChange = { providerName = it },
                    label = { Text("اسم البنك أو المحفظة (مثال: بنك الكريمي / الراجحي)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = recipientName,
                    onValueChange = { recipientName = it },
                    label = { Text("اسم المستلم") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = accountNumber,
                    onValueChange = { accountNumber = it },
                    label = { Text("رقم الحساب أو المحفظة") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PricingCurrency.entries.forEach { cur ->
                        FilterChip(
                            selected = currency == cur.code,
                            onClick = { currency = cur.code },
                            label = { Text(cur.code, fontSize = 11.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("ملاحظات التحويل (اختياري)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (providerName.isNotBlank() && accountNumber.isNotBlank()) {
                        onSave(
                            PaymentMethodConfig(
                                id = initial?.id ?: "pm_${UuidUtils.newTimeOrderedId()}",
                                providerName = providerName.trim(),
                                recipientName = recipientName.trim(),
                                accountNumber = accountNumber.trim(),
                                currency = currency,
                                notes = notes.trim(),
                                isActive = initial?.isActive ?: true
                            )
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary)
            ) {
                Text("حفظ الوسيلة", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        }
    )
}

@Composable
private fun PriceNumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isDecimal: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = { raw ->
            val filtered = if (isDecimal) {
                raw.filter { it.isDigit() || it == '.' }
            } else {
                raw.filter { it.isDigit() }
            }
            onValueChange(filtered)
        },
        label = { Text(label, fontSize = 11.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (isDecimal) KeyboardType.Decimal else KeyboardType.Number
        ),
        modifier = modifier,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = BrandCyanPrimary,
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White
        )
    )
}

private fun formatMicrosToPlain(micros: Long): String {
    return runCatching {
        BigDecimal(micros).divide(BigDecimal(1_000_000L)).stripTrailingZeros().toPlainString()
    }.getOrDefault("1")
}

private fun parsePlainToMicros(text: String): Long? {
    val clean = text.trim()
    if (clean.isBlank()) return null
    return runCatching {
        val bd = BigDecimal(clean)
        if (bd <= BigDecimal.ZERO) return null
        bd.multiply(BigDecimal(1_000_000L)).toLong()
    }.getOrNull()
}


@Composable
private fun AdminPlatformStatsCard(
    stats: com.example.data.analytics.PlatformUserStats,
    onRefresh: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_platform_stats_card"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f))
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "إحصائيات المنصة والمستخدمين 📊",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White
                    )
                    Text(
                        text = "نبض الحسابات النشطة وتوزيع الباقات (إحصائيات مجهولة)",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.65f)
                    )
                }
                if (stats.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = BrandCyanPrimary
                    )
                } else {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("admin_refresh_platform_stats_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "تحديث إحصائيات المنصة",
                            tint = BrandCyanPrimary
                        )
                    }
                }
            }

            if (!stats.error.isNullOrBlank()) {
                Text(
                    text = stats.error,
                    style = MaterialTheme.typography.labelSmall,
                    color = SemanticWarningAmber
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AdminStatTile(
                    label = "إجمالي الحسابات",
                    value = "${stats.totalAccounts}",
                    accentColor = BrandCyanPrimary,
                    modifier = Modifier.weight(1f)
                )
                AdminStatTile(
                    label = "نشط آخر 24 ساعة",
                    value = "${stats.activeLast24Hours}",
                    accentColor = SemanticIncomeGreen,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AdminStatTile(
                    label = "نشط آخر 7 أيام",
                    value = "${stats.activeLast7Days}",
                    accentColor = Color(0xFF64B5F6),
                    modifier = Modifier.weight(1f)
                )
                AdminStatTile(
                    label = "المدفوع / المجاني",
                    value = "${stats.paidSubscribers} / ${stats.freeSubscribers}",
                    accentColor = Color(0xFFFFD700),
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun AdminStatTile(
    label: String,
    value: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = accentColor.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.78f),
                maxLines = 1
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = accentColor
            )
        }
    }
}

