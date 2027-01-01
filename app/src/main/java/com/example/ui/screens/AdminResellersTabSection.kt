package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.subscription.AppResellerProfile
import com.example.domain.subscription.ResellerApplication
import com.example.domain.subscription.ResellerApplicationStatus
import com.example.domain.subscription.ResellerQuotaKey
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.viewmodel.AppViewModel
import com.example.util.TransactionDateUtils

@Composable
fun AdminResellersTabSection(
    viewModel: AppViewModel
) {
    val resellers by viewModel.adminResellersList.collectAsState()
    val isLoading by viewModel.isLoadingResellers.collectAsState()
    val resellersError by viewModel.adminResellersError.collectAsState()

    val applications by viewModel.adminResellerApplications.collectAsState()
    val isLoadingApps by viewModel.isLoadingResellerApplications.collectAsState()
    val appsError by viewModel.adminResellerApplicationsError.collectAsState()

    val inspectedVouchers by viewModel.adminInspectedResellerVouchers.collectAsState()
    val isLoadingVouchers by viewModel.isLoadingAdminResellerVouchers.collectAsState()

    var emailOrUidInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    var phoneInput by remember { mutableStateOf("") }
    var regionInput by remember { mutableStateOf("") }
    var commissionInput by remember { mutableStateOf("25") }
    var initialPro1yInput by remember { mutableStateOf("5") }
    var debtCeilingInput by remember { mutableStateOf("0") }
    var isSavingReseller by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var isFeedbackError by remember { mutableStateOf(false) }

    var rechargeTarget by remember { mutableStateOf<AppResellerProfile?>(null) }
    var editTarget by remember { mutableStateOf<AppResellerProfile?>(null) }
    var vouchersTarget by remember { mutableStateOf<AppResellerProfile?>(null) }
    var toggleStatusTarget by remember { mutableStateOf<AppResellerProfile?>(null) }
    var approveAppTarget by remember { mutableStateOf<ResellerApplication?>(null) }
    var rejectAppTarget by remember { mutableStateOf<ResellerApplication?>(null) }

    LaunchedEffect(Unit) {
        viewModel.loadAdminResellers()
        viewModel.loadAdminResellerApplications()
    }

    val pendingAppsCount = remember(applications) {
        applications.count { it.status == ResellerApplicationStatus.PENDING }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0. Incoming Reseller Applications Review Queue
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_reseller_applications_card"),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
            border = BorderStroke(
                1.dp,
                if (pendingAppsCount > 0) SemanticWarningAmber.copy(alpha = 0.7f) else CyberBorder
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "طلبات الوكالة الواردة",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFFFFD700)
                        )
                        if (pendingAppsCount > 0) {
                            Surface(
                                color = SemanticWarningAmber.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, SemanticWarningAmber)
                            ) {
                                Text(
                                    text = "$pendingAppsCount معلق",
                                    color = SemanticWarningAmber,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { viewModel.loadAdminResellerApplications() },
                        modifier = Modifier.testTag("admin_refresh_reseller_apps_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث طلبات الوكالة", tint = BrandCyanPrimary)
                    }
                }

                if (isLoadingApps) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandCyanPrimary)
                        Text("جاري جلب طلبات الوكالة...", color = Color.LightGray, fontSize = 12.sp)
                    }
                } else if (!appsError.isNullOrBlank()) {
                    Surface(
                        color = SemanticExpenseRed.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, SemanticExpenseRed)
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(appsError.orEmpty(), color = SemanticExpenseRed, fontSize = 12.sp)
                            OutlinedButton(
                                onClick = { viewModel.loadAdminResellerApplications() },
                                border = BorderStroke(1.dp, SemanticExpenseRed),
                                modifier = Modifier.height(48.dp).testTag("btn_retry_reseller_apps")
                            ) {
                                Text("إعادة المحاولة", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else if (applications.isEmpty()) {
                    Text(
                        text = "لا توجد طلبات وكالة واردة حالياً.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.65f)
                    )
                } else {
                    applications.forEach { app ->
                        val statusColor = when (app.status) {
                            ResellerApplicationStatus.PENDING -> SemanticWarningAmber
                            ResellerApplicationStatus.APPROVED -> SemanticIncomeGreen
                            ResellerApplicationStatus.REJECTED -> SemanticExpenseRed
                        }
                        Surface(
                            color = CyberDarkCardElevated,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CyberBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_reseller_app_${app.applicantUid}")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = app.fullName,
                                            color = Color.White,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 13.sp
                                        )
                                        Text(
                                            text = "${app.applicantEmail} • ${app.phone}",
                                            color = BrandCyanPrimary,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Surface(
                                        color = statusColor.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = app.status.labelAr,
                                            color = statusColor,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "${app.country} - ${app.region} • ${app.businessType.labelAr} • شبكات مستهدفة: ${app.estimatedNetworksCount}",
                                    color = Color.White.copy(alpha = 0.8f),
                                    fontSize = 11.sp
                                )
                                if (app.notes.isNotBlank()) {
                                    Text(
                                        text = "ملاحظات: ${app.notes}",
                                        color = Color.LightGray,
                                        fontSize = 11.sp
                                    )
                                }
                                Text(
                                    text = "تاريخ التقديم: ${TransactionDateUtils.formatDateTime(app.createdAtEpochMs)}",
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = 10.sp
                                )
                                if (app.status == ResellerApplicationStatus.REJECTED && app.rejectionReason.isNotBlank()) {
                                    Text(
                                        text = "سبب الرفض: ${app.rejectionReason}",
                                        color = SemanticExpenseRed,
                                        fontSize = 11.sp
                                    )
                                }
                                if (app.status == ResellerApplicationStatus.PENDING) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = { approveAppTarget = app },
                                            colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("btn_approve_app_${app.applicantUid}")
                                        ) {
                                            Text("اعتماد كوكيل", color = Color.Black, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { rejectAppTarget = app },
                                            border = BorderStroke(1.dp, SemanticExpenseRed),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("btn_reject_app_${app.applicantUid}")
                                        ) {
                                            Text("رفض الطلب", color = SemanticExpenseRed, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 1. Add / Approve New Reseller Card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_add_reseller_card"),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
            border = BorderStroke(1.dp, Color(0xFFFFD700).copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "إضافة أو اعتماد وكيل توزيع تطبيق",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFFFFD700)
                    )
                    IconButton(
                        onClick = {
                            viewModel.loadAdminResellers()
                            viewModel.loadAdminResellerApplications()
                        },
                        modifier = Modifier.testTag("admin_refresh_resellers_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث الوكلاء", tint = BrandCyanPrimary)
                    }
                }

                OutlinedTextField(
                    value = emailOrUidInput,
                    onValueChange = { emailOrUidInput = it },
                    label = { Text("البريد الإلكتروني (Google) أو معرف UID") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_reseller_email_uid_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFFFD700),
                        unfocusedBorderColor = Color.Gray,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("اسم الوكيل") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandCyanPrimary,
                            unfocusedBorderColor = Color.Gray,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    OutlinedTextField(
                        value = regionInput,
                        onValueChange = { regionInput = it },
                        label = { Text("المنطقة / المحافظة") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandCyanPrimary,
                            unfocusedBorderColor = Color.Gray,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = phoneInput,
                        onValueChange = { phoneInput = it },
                        label = { Text("رقم الجوال") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandCyanPrimary,
                            unfocusedBorderColor = Color.Gray,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    OutlinedTextField(
                        value = commissionInput,
                        onValueChange = { commissionInput = it },
                        label = { Text("العمولة %") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(0.7f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SemanticIncomeGreen,
                            unfocusedBorderColor = Color.Gray,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    OutlinedTextField(
                        value = initialPro1yInput,
                        onValueChange = { initialPro1yInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Pro سنوي") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.7f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandCyanPrimary,
                            unfocusedBorderColor = Color.Gray,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                }

                OutlinedTextField(
                    value = debtCeilingInput,
                    onValueChange = { debtCeilingInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text("سقف المستحقات المسموح (ر.س — 0 بلا حد)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_reseller_debt_ceiling_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SemanticWarningAmber,
                        unfocusedBorderColor = Color.Gray,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )

                Button(
                    onClick = {
                        isSavingReseller = true
                        feedbackMessage = null
                        val pro1yCount = initialPro1yInput.toIntOrNull()?.coerceAtLeast(0) ?: 0
                        val debtCeiling = debtCeilingInput.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                        viewModel.upsertAppReseller(
                            emailOrUid = emailOrUidInput,
                            name = nameInput,
                            phone = phoneInput,
                            region = regionInput,
                            commissionPercentText = commissionInput,
                            initialQuotas = mapOf(ResellerQuotaKey.PRO_1Y.key to pro1yCount),
                            maxUnsettledBalanceSar = debtCeiling
                        ) { res ->
                            isSavingReseller = false
                            res.fold(
                                onSuccess = { saved ->
                                    isFeedbackError = false
                                    feedbackMessage = "تم اعتماد الوكيل (${saved.name}) بنجاح بنسبة عمولة ${saved.commissionPercentDisplay}."
                                    emailOrUidInput = ""
                                    nameInput = ""
                                    phoneInput = ""
                                    regionInput = ""
                                    debtCeilingInput = "0"
                                },
                                onFailure = { err ->
                                    isFeedbackError = true
                                    feedbackMessage = err.message ?: "تعذر حفظ بيانات الوكيل"
                                }
                            )
                        }
                    },
                    enabled = !isSavingReseller && emailOrUidInput.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("admin_save_reseller_btn"),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD700)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    if (isSavingReseller) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.Black)
                    } else {
                        Icon(Icons.Default.PersonAdd, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("اعتماد الوكيل وحفظ الحصة", color = Color.Black, fontWeight = FontWeight.ExtraBold)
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
            }
        }

        // 2. Registered Resellers List
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "الوكلاء المعتمدون (${resellers.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = BrandCyanPrimary)
            }
        }

        if (!resellersError.isNullOrBlank()) {
            Surface(
                color = SemanticExpenseRed.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, SemanticExpenseRed)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(resellersError.orEmpty(), color = SemanticExpenseRed, fontSize = 12.sp)
                    OutlinedButton(
                        onClick = { viewModel.loadAdminResellers() },
                        border = BorderStroke(1.dp, SemanticExpenseRed),
                        modifier = Modifier.height(48.dp).testTag("btn_retry_resellers_list")
                    ) {
                        Text("إعادة المحاولة", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (resellers.isEmpty() && !isLoading && resellersError.isNullOrBlank()) {
            Text(
                text = "لا يوجد وكلاء توزيع مسجلون حتى الآن.",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.65f)
            )
        } else {
            resellers.forEach { reseller ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_reseller_card_${reseller.resellerUid}"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    border = BorderStroke(
                        1.dp,
                        if (reseller.isActive) CyberBorder else SemanticExpenseRed.copy(alpha = 0.6f)
                    )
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
                                    text = reseller.name.ifBlank { reseller.email.ifBlank { reseller.resellerUid } },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White
                                )
                                Text(
                                    text = "${reseller.region.ifBlank { "بدون منطقة" }} • ${reseller.phone.ifBlank { reseller.email }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.7f)
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(
                                    color = if (reseller.isActive) SemanticIncomeGreen.copy(alpha = 0.16f) else SemanticExpenseRed.copy(alpha = 0.18f),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = if (reseller.isActive) "نشط" else "مجمّد",
                                        color = if (reseller.isActive) SemanticIncomeGreen else SemanticExpenseRed,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    color = SemanticIncomeGreen.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "عمولة ${reseller.commissionPercentDisplay}",
                                        color = SemanticIncomeGreen,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        // Quotas 2x3 grid covering all 6 ResellerQuotaKey entries
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ResellerQuotaKey.entries.chunked(3).forEach { rowKeys ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    rowKeys.forEach { qk ->
                                        Surface(
                                            modifier = Modifier.weight(1f),
                                            color = CyberDarkSurface,
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, CyberBorder)
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(6.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                                Text(qk.titleAr, fontSize = 9.5.sp, color = Color.White.copy(alpha = 0.72f), maxLines = 1)
                                                Text(
                                                    text = "${reseller.quotaFor(qk)}",
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = BrandCyanPrimary,
                                                    fontSize = 13.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = CyberBorder)

                        // Financial metrics
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("المباع: ${reseller.totalSoldCount}", fontSize = 11.sp, color = Color.White)
                            Text("المبيعات: ${reseller.totalSoldAmount} ر.س", fontSize = 11.sp, color = BrandCyanPrimary)
                            Text("العمولة: ${reseller.totalCommissionEarned} ر.س", fontSize = 11.sp, color = SemanticIncomeGreen)
                        }
                        val debtText = if (reseller.maxUnsettledBalanceSar > 0L) {
                            "صافي المستحق للإدارة: ${reseller.unsettledBalanceDue} / ${reseller.maxUnsettledBalanceSar} ر.س"
                        } else {
                            "صافي المستحق للإدارة: ${reseller.unsettledBalanceDue} ر.س (بلا سقف)"
                        }
                        val isOverDebtLimit = reseller.maxUnsettledBalanceSar > 0L &&
                            reseller.unsettledBalanceDue >= reseller.maxUnsettledBalanceSar
                        Text(
                            text = debtText,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isOverDebtLimit) SemanticExpenseRed
                            else if (reseller.unsettledBalanceDue > 0L) SemanticWarningAmber
                            else SemanticIncomeGreen
                        )

                        // Row 1 of actions: Recharge + Settle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { rechargeTarget = reseller },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("admin_recharge_reseller_${reseller.resellerUid}"),
                                border = BorderStroke(1.dp, BrandCyanPrimary)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("شحن حصص", color = BrandCyanPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = {
                                    viewModel.settleAppResellerAccount(reseller.resellerUid) { res ->
                                        res.fold(
                                            onSuccess = {
                                                isFeedbackError = false
                                                feedbackMessage = "تمت تسوية وتصفير مستحقات الوكيل (${reseller.name}) بنجاح."
                                            },
                                            onFailure = { err ->
                                                isFeedbackError = true
                                                feedbackMessage = err.message ?: "تعذر تصفير المستحقات"
                                            }
                                        )
                                    }
                                },
                                enabled = reseller.unsettledBalanceDue > 0L,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("admin_settle_reseller_${reseller.resellerUid}"),
                                colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("تسوية وتصفير", color = Color.Black, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }

                        // Row 2 of actions: Edit + Vouchers + Freeze/Reactivate
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = { editTarget = reseller },
                                border = BorderStroke(1.dp, CyberBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("admin_edit_reseller_${reseller.resellerUid}")
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("تعديل", color = Color.White, fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    vouchersTarget = reseller
                                    viewModel.loadResellerVouchersForAdmin(reseller.resellerUid)
                                },
                                border = BorderStroke(1.dp, Color(0xFFFFD700).copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("admin_vouchers_reseller_${reseller.resellerUid}")
                            ) {
                                Icon(Icons.Default.ConfirmationNumber, contentDescription = null, tint = Color(0xFFFFD700), modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("الأكواد", color = Color(0xFFFFD700), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { toggleStatusTarget = reseller },
                                border = BorderStroke(
                                    1.dp,
                                    if (reseller.isActive) SemanticExpenseRed else SemanticIncomeGreen
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("admin_toggle_reseller_${reseller.resellerUid}")
                            ) {
                                Icon(
                                    imageVector = if (reseller.isActive) Icons.Default.Block else Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = if (reseller.isActive) SemanticExpenseRed else SemanticIncomeGreen,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = if (reseller.isActive) "تجميد" else "تفعيل",
                                    color = if (reseller.isActive) SemanticExpenseRed else SemanticIncomeGreen,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Dialogs
    rechargeTarget?.let { target ->
        AdminRechargeResellerDialog(
            target = target,
            onDismiss = { rechargeTarget = null },
            onConfirm = { deltas ->
                viewModel.rechargeAppResellerQuotas(target.resellerUid, deltas) { res ->
                    res.fold(
                        onSuccess = {
                            isFeedbackError = false
                            feedbackMessage = "تم شحن الحصص بنجاح لرصيد الوكيل (${target.name})."
                        },
                        onFailure = { err ->
                            isFeedbackError = true
                            feedbackMessage = err.message ?: "تعذر شحن الحصص"
                        }
                    )
                }
                rechargeTarget = null
            }
        )
    }

    editTarget?.let { target ->
        AdminEditResellerDialog(
            target = target,
            onDismiss = { editTarget = null },
            onSave = { name, phone, region, commission, maxDebt ->
                viewModel.updateAppResellerDetails(
                    resellerUid = target.resellerUid,
                    name = name,
                    phone = phone,
                    region = region,
                    commissionPercentText = commission,
                    maxUnsettledBalanceSar = maxDebt
                ) { res ->
                    res.fold(
                        onSuccess = {
                            isFeedbackError = false
                            feedbackMessage = "تم تحديث بيانات الوكيل (${it.name}) بنجاح."
                        },
                        onFailure = { err ->
                            isFeedbackError = true
                            feedbackMessage = err.message ?: "تعذر تحديث بيانات الوكيل"
                        }
                    )
                }
                editTarget = null
            }
        )
    }

    vouchersTarget?.let { target ->
        AdminInspectResellerVouchersDialog(
            reseller = target,
            vouchers = inspectedVouchers,
            isLoading = isLoadingVouchers,
            onDismiss = { vouchersTarget = null },
            onRevokeVoucher = { voucher ->
                viewModel.revokeAdminActivationVoucher(voucher.voucherCode, target.resellerUid) { res ->
                    res.fold(
                        onSuccess = {
                            isFeedbackError = false
                            feedbackMessage = "تم إلغاء الكود (${voucher.voucherCode}) وإعادة الحصة للوكيل بنجاح."
                        },
                        onFailure = { err ->
                            isFeedbackError = true
                            feedbackMessage = err.message ?: "تعذر إلغاء الكود"
                        }
                    )
                }
            }
        )
    }

    toggleStatusTarget?.let { target ->
        val nextActive = !target.isActive
        AlertDialog(
            onDismissRequest = { toggleStatusTarget = null },
            containerColor = CyberDarkSurface,
            title = {
                Text(
                    text = if (nextActive) "إعادة تفعيل الوكيل" else "تجميد حساب الوكيل",
                    color = if (nextActive) SemanticIncomeGreen else SemanticExpenseRed,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = if (nextActive) {
                        "سيتم إعادة تفعيل بوابة الوكيل (${target.name}) والسماح له بإصدار أكواد من حصصه."
                    } else {
                        "سيتم تجميد حساب الوكيل (${target.name}) ومنعه فوراً من إصدار أكواد جديدة مع الحفاظ على سجل المستحقات."
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.setAppResellerActiveStatus(target.resellerUid, nextActive) { res ->
                            res.fold(
                                onSuccess = {
                                    isFeedbackError = false
                                    feedbackMessage = if (nextActive) {
                                        "تمت إعادة تفعيل الوكيل (${target.name})."
                                    } else {
                                        "تم تجميد حساب الوكيل (${target.name})."
                                    }
                                },
                                onFailure = { err ->
                                    isFeedbackError = true
                                    feedbackMessage = err.message ?: "تعذر تغيير حالة الوكيل"
                                }
                            )
                        }
                        toggleStatusTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (nextActive) SemanticIncomeGreen else SemanticExpenseRed
                    ),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("btn_confirm_toggle_reseller_status")
                ) {
                    Text(
                        text = if (nextActive) "تفعيل الآن" else "تجميد الآن",
                        color = if (nextActive) Color.Black else Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { toggleStatusTarget = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("إلغاء", color = Color.White)
                }
            }
        )
    }

    approveAppTarget?.let { app ->
        AdminApproveResellerApplicationDialog(
            application = app,
            onDismiss = { approveAppTarget = null },
            onApprove = { commission, debtLimit, quotas ->
                viewModel.approveResellerApplication(
                    application = app,
                    commissionPercentText = commission,
                    maxUnsettledBalanceSar = debtLimit,
                    initialQuotas = quotas
                ) { res ->
                    res.fold(
                        onSuccess = { created ->
                            isFeedbackError = false
                            feedbackMessage = "تم اعتماد (${created.name}) كوكيل معتمد بنجاح!"
                        },
                        onFailure = { err ->
                            isFeedbackError = true
                            feedbackMessage = err.message ?: "تعذر اعتماد طلب الوكالة"
                        }
                    )
                }
                approveAppTarget = null
            }
        )
    }

    rejectAppTarget?.let { app ->
        AdminRejectResellerApplicationDialog(
            application = app,
            onDismiss = { rejectAppTarget = null },
            onReject = { reason ->
                viewModel.rejectResellerApplication(app.applicantUid, reason) { res ->
                    res.fold(
                        onSuccess = {
                            isFeedbackError = false
                            feedbackMessage = "تم رفض طلب الوكالة المقدم من (${app.fullName})."
                        },
                        onFailure = { err ->
                            isFeedbackError = true
                            feedbackMessage = err.message ?: "تعذر رفض الطلب"
                        }
                    )
                }
                rejectAppTarget = null
            }
        )
    }
}
