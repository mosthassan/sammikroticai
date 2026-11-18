package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.subscription.ActivationVoucher
import com.example.domain.subscription.ActivationVoucherCodeGenerator
import com.example.domain.subscription.ActivationVoucherStatus
import com.example.domain.subscription.ResellerCommissionCalculator
import com.example.domain.subscription.ResellerQuotaKey
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.viewmodel.AppViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResellerPortalScreen(
    viewModel: AppViewModel,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val resellerProfile by viewModel.currentResellerProfile.collectAsState()
    val resellerVouchers by viewModel.resellerVouchers.collectAsState()
    val subscriptionConfig by viewModel.subscriptionSettings.collectAsState()

    var selectedQuotaKey by rememberSaveable { mutableStateOf(ResellerQuotaKey.PRO_1Y) }
    var isDirectDeviceMode by rememberSaveable { mutableStateOf(false) }
    var directDeviceIdInput by rememberSaveable { mutableStateOf("") }
    var isIssuing by remember { mutableStateOf(false) }
    var lastIssuedVoucher by remember { mutableStateOf<ActivationVoucher?>(null) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var isFeedbackError by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshCurrentResellerPortal()
    }

    val selectedPriceSar = subscriptionConfig.priceInSar(selectedQuotaKey.tier, selectedQuotaKey.cycle)
    val commissionPreview = remember(selectedPriceSar, resellerProfile?.commissionPercentBps) {
        ResellerCommissionCalculator.calculateSaleBreakdown(
            saleAmountSar = selectedPriceSar,
            commissionPercentBps = resellerProfile?.commissionPercentBps ?: 2500
        )
    }

    Scaffold(
        containerColor = CyberDarkCanvas,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CyberDarkSurface),
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("btn_reseller_portal_back")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع",
                            tint = Color.White
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "بوابة وكيل التوزيع المعتمد",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFFD700)
                        )
                        Text(
                            text = resellerProfile?.let { "${it.name} • ${it.region.ifBlank { "وكيل نشط" }} (${it.commissionPercentDisplay})" }
                                ?: "جاري التحقق من حساب الوكيل...",
                            style = MaterialTheme.typography.labelSmall,
                            color = BrandCyanPrimary
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.refreshCurrentResellerPortal() },
                        modifier = Modifier.testTag("btn_reseller_portal_refresh")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "تحديث البيانات",
                            tint = BrandCyanPrimary
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        val profile = resellerProfile
        if (profile == null || !profile.isActive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Storefront,
                        contentDescription = null,
                        tint = SemanticWarningAmber,
                        modifier = Modifier.size(48.dp)
                    )
                    Text(
                        text = "حسابك غير مفعّل كوكيل توزيع نشط",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "تواصل مع إدارة SamMikrotik لاعتمادك كوكيل توزيع وشحن رصيد حصص الاشتراكات.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.7f)
                    )
                }
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Financial & Commission Summary Card
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("reseller_financial_summary_card"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    border = BorderStroke(1.dp, Color(0xFFFFD700).copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "الملخص المالي للوكيل",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFFFFD700)
                            )
                            Surface(
                                color = SemanticIncomeGreen.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "عمولتك: ${profile.commissionPercentDisplay}",
                                    color = SemanticIncomeGreen,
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
                            ResellerKpiBox(
                                label = "إجمالي أرباحك",
                                value = "${profile.totalCommissionEarned} ر.س",
                                color = SemanticIncomeGreen,
                                modifier = Modifier.weight(1f)
                            )
                            ResellerKpiBox(
                                label = "المستحق للإدارة",
                                value = "${profile.unsettledBalanceDue} ر.س",
                                color = SemanticWarningAmber,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ResellerKpiBox(
                                label = "إجمالي المبيعات",
                                value = "${profile.totalSoldAmount} ر.س",
                                color = BrandCyanPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            ResellerKpiBox(
                                label = "الأكواد المباعة",
                                value = "${profile.totalSoldCount} كود",
                                color = Color.White,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 2. Remaining Quotas Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                    border = BorderStroke(1.dp, CyberBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "رصيد الحصص المتبقية (${profile.totalRemainingQuotas()} اشتراك)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = BrandCyanPrimary
                        )
                        ResellerQuotaKey.entries.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                pair.forEach { qk ->
                                    val count = profile.quotaFor(qk)
                                    val isSelected = selectedQuotaKey == qk
                                    Surface(
                                        onClick = { selectedQuotaKey = qk },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("reseller_quota_card_${qk.key}"),
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isSelected) BrandCyanPrimary.copy(alpha = 0.18f) else CyberDarkCardElevated,
                                        border = BorderStroke(
                                            width = if (isSelected) 1.5.dp else 1.dp,
                                            color = if (isSelected) BrandCyanPrimary else CyberBorder
                                        )
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text(
                                                text = qk.titleAr,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White.copy(alpha = 0.85f),
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = "$count متاح",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = if (count > 0) SemanticIncomeGreen else SemanticExpenseRed
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Issue Activation Code or Direct Device Activation Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "إصدار اشتراك جديد (${selectedQuotaKey.titleAr})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = !isDirectDeviceMode,
                                onClick = { isDirectDeviceMode = false },
                                label = { Text("توليد كود 12 خانة", fontWeight = FontWeight.Bold) },
                                leadingIcon = {
                                    Icon(Icons.Default.ConfirmationNumber, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BrandCyanPrimary,
                                    selectedLabelColor = Color.Black
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("reseller_mode_voucher")
                            )
                            FilterChip(
                                selected = isDirectDeviceMode,
                                onClick = { isDirectDeviceMode = true },
                                label = { Text("تفعيل مباشر لجهاز", fontWeight = FontWeight.Bold) },
                                leadingIcon = {
                                    Icon(Icons.Default.Devices, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFFFFD700),
                                    selectedLabelColor = Color.Black
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("reseller_mode_direct")
                            )
                        }

                        if (isDirectDeviceMode) {
                            OutlinedTextField(
                                value = directDeviceIdInput,
                                onValueChange = { directDeviceIdInput = it },
                                label = { Text("معرف جهاز العميل (Hardware Device ID)") },
                                placeholder = { Text("SAM-XXXX-XXXX-XXXX") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("reseller_direct_device_input"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color(0xFFFFD700),
                                    unfocusedBorderColor = Color.Gray,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                )
                            )
                        }

                        Surface(
                            color = CyberDarkCardElevated,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CyberBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("السعر: $selectedPriceSar ر.س", fontSize = 12.sp, color = Color.White)
                                Text("عمولتك: ${commissionPreview.commissionEarnedSar} ر.س", fontSize = 12.sp, color = SemanticIncomeGreen, fontWeight = FontWeight.Bold)
                                Text("للإدارة: ${commissionPreview.netDueToAdminSar} ر.س", fontSize = 12.sp, color = SemanticWarningAmber, fontWeight = FontWeight.Bold)
                            }
                        }

                        val hasQuota = profile.quotaFor(selectedQuotaKey) >= 1
                        Button(
                            onClick = {
                                if (isDirectDeviceMode && directDeviceIdInput.trim().isBlank()) {
                                    isFeedbackError = true
                                    feedbackMessage = "يرجى إدخال معرف جهاز العميل (Hardware Device ID) أولاً."
                                    return@Button
                                }
                                isIssuing = true
                                feedbackMessage = null
                                viewModel.issueResellerVoucher(
                                    quotaKey = selectedQuotaKey,
                                    directDeviceId = if (isDirectDeviceMode) directDeviceIdInput.trim() else null
                                ) { result ->
                                    isIssuing = false
                                    result.fold(
                                        onSuccess = { outcome ->
                                            lastIssuedVoucher = outcome.voucher
                                            isFeedbackError = false
                                            feedbackMessage = if (isDirectDeviceMode) {
                                                "تم تسجيل التفعيل المباشر للجهاز بنجاح وخصم 1 من الحصة."
                                            } else {
                                                "تم توليد كود التفعيل بنجاح وخصم 1 من الحصة."
                                            }
                                            directDeviceIdInput = ""
                                        },
                                        onFailure = { err ->
                                            isFeedbackError = true
                                            feedbackMessage = err.message ?: "تعذر إصدار الكود"
                                        }
                                    )
                                }
                            },
                            enabled = !isIssuing && hasQuota,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("btn_reseller_issue_voucher"),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            if (isIssuing) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.Black)
                            } else {
                                Text(
                                    text = if (!hasQuota) "الرصيد غير كافٍ لهذه الباقة"
                                    else if (isDirectDeviceMode) "تفعيل مباشر للعميل الآن"
                                    else "توليد كود تفعيل (12 خانة)",
                                    color = Color.Black,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }

                        feedbackMessage?.let { msg ->
                            Surface(
                                color = if (isFeedbackError) SemanticExpenseRed.copy(alpha = 0.16f) else SemanticIncomeGreen.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, if (isFeedbackError) SemanticExpenseRed else SemanticIncomeGreen)
                            ) {
                                Text(
                                    text = msg,
                                    color = if (isFeedbackError) SemanticExpenseRed else SemanticIncomeGreen,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        lastIssuedVoucher?.let { issued ->
                            val formattedCode = ActivationVoucherCodeGenerator.formatDisplayCode(issued.voucherCode)
                            Surface(
                                color = Color(0xFF0F2B1D),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.5.dp, SemanticIncomeGreen)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "كود التفعيل الجاهز للعميل (${issued.tier.badge} — ${issued.durationMonths} شهر)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = SemanticIncomeGreen,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = formattedCode,
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.White,
                                        modifier = Modifier.testTag("reseller_issued_code_text")
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                clipboard.setPrimaryClip(ClipData.newPlainText("SamMikrotik Activation Code", formattedCode))
                                                Toast.makeText(context, "تم نسخ الكود: $formattedCode", Toast.LENGTH_SHORT).show()
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("btn_copy_issued_voucher"),
                                            border = BorderStroke(1.dp, BrandCyanPrimary)
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("نسخ الكود", color = BrandCyanPrimary, fontWeight = FontWeight.Bold)
                                        }
                                        Button(
                                            onClick = {
                                                val shareText = "كود تفعيل تطبيق SamMikrotik (${issued.tier.badge} - ${issued.durationMonths} شهر):\n$formattedCode\n\nافتح شاشة الاشتراك في التطبيق وأدخل الكود في خانة (لديك كود تفعيل من وكيل معتمد؟)."
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                                }
                                                runCatching {
                                                    context.startActivity(Intent.createChooser(shareIntent, "مشاركة كود التفعيل عبر واتساب"))
                                                }
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("btn_share_issued_voucher"),
                                            colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen)
                                        ) {
                                            Icon(Icons.Default.Share, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("مشاركة واتساب", color = Color.Black, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Recent Issued Vouchers
            item {
                Text(
                    text = "سجل الأكواد المُصدرة (${resellerVouchers.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }

            if (resellerVouchers.isEmpty()) {
                item {
                    Text(
                        text = "لم تقم بإصدار أي أكواد تفعيل بعد.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.65f)
                    )
                }
            } else {
                items(resellerVouchers, key = { it.voucherCode }) { voucher ->
                    val statusColor = when (voucher.status) {
                        ActivationVoucherStatus.UNUSED -> BrandCyanPrimary
                        ActivationVoucherStatus.USED -> SemanticIncomeGreen
                        ActivationVoucherStatus.REVOKED -> SemanticExpenseRed
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = ActivationVoucherCodeGenerator.formatDisplayCode(voucher.voucherCode),
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Text(
                                    text = "${voucher.tier.badge} • ${voucher.durationMonths} شهر • ${voucher.salePriceSar} ر.س",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.7f)
                                )
                                if (voucher.usedByDeviceId.isNotBlank()) {
                                    Text(
                                        text = "جهاز: ${voucher.usedByDeviceId}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SemanticIncomeGreen
                                    )
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Surface(
                                    color = statusColor.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = voucher.status.labelAr,
                                        color = statusColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(voucher.createdAtEpochMs)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.55f)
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
private fun ResellerKpiBox(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.75f))
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = color)
        }
    }
}
