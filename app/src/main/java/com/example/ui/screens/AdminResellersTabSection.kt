package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PersonAdd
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
import com.example.domain.subscription.ResellerQuotaKey
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.viewmodel.AppViewModel

@Composable
fun AdminResellersTabSection(
    viewModel: AppViewModel
) {
    val resellers by viewModel.adminResellersList.collectAsState()
    val isLoading by viewModel.isLoadingResellers.collectAsState()

    var emailOrUidInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    var phoneInput by remember { mutableStateOf("") }
    var regionInput by remember { mutableStateOf("") }
    var commissionInput by remember { mutableStateOf("25") }
    var initialPro1yInput by remember { mutableStateOf("5") }
    var isSavingReseller by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var isFeedbackError by remember { mutableStateOf(false) }

    var rechargeTarget by remember { mutableStateOf<AppResellerProfile?>(null) }
    var addPro3m by remember { mutableStateOf("0") }
    var addPro6m by remember { mutableStateOf("0") }
    var addPro1y by remember { mutableStateOf("10") }
    var addEnt1y by remember { mutableStateOf("0") }

    LaunchedEffect(Unit) {
        viewModel.loadAdminResellers()
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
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
                        onClick = { viewModel.loadAdminResellers() },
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
                        label = { Text("نسبة العمولة %") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(0.8f),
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
                        label = { Text("حصة Pro سنوي") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.8f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BrandCyanPrimary,
                            unfocusedBorderColor = Color.Gray,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                }

                Button(
                    onClick = {
                        isSavingReseller = true
                        feedbackMessage = null
                        val pro1yCount = initialPro1yInput.toIntOrNull()?.coerceAtLeast(0) ?: 0
                        viewModel.upsertAppReseller(
                            emailOrUid = emailOrUidInput,
                            name = nameInput,
                            phone = phoneInput,
                            region = regionInput,
                            commissionPercentText = commissionInput,
                            initialQuotas = mapOf(ResellerQuotaKey.PRO_1Y.key to pro1yCount)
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

        if (resellers.isEmpty() && !isLoading) {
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
                    border = BorderStroke(1.dp, CyberBorder)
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
                            Surface(
                                color = SemanticIncomeGreen.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "عمولة ${reseller.commissionPercentDisplay}",
                                    color = SemanticIncomeGreen,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        // Quotas summary row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ResellerQuotaKey.entries.forEach { qk ->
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
                                        Text(qk.key, fontSize = 9.sp, color = Color.White.copy(alpha = 0.65f))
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
                        Text(
                            text = "صافي المستحق للإدارة: ${reseller.unsettledBalanceDue} ر.س",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (reseller.unsettledBalanceDue > 0L) SemanticWarningAmber else SemanticIncomeGreen
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    rechargeTarget = reseller
                                    addPro3m = "0"
                                    addPro6m = "0"
                                    addPro1y = "10"
                                    addEnt1y = "0"
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("admin_recharge_reseller_${reseller.resellerUid}"),
                                border = BorderStroke(1.dp, BrandCyanPrimary)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("شحن حصص", color = BrandCyanPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                                    .testTag("admin_settle_reseller_${reseller.resellerUid}"),
                                colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("تسوية وتصفير المستحقات", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }
                }
            }
        }
    }

    // Recharge Quotas Dialog
    rechargeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { rechargeTarget = null },
            containerColor = CyberDarkSurface,
            title = {
                Text(
                    text = "شحن حصص الأكواد — ${target.name}",
                    color = Color(0xFFFFD700),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "أدخل عدد الاشتراكات الإضافية لشحنها لرصيد الوكيل:",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.75f)
                    )
                    QuotaDeltaField("Pro 3 شهور (PRO_3M)", addPro3m) { addPro3m = it }
                    QuotaDeltaField("Pro 6 شهور (PRO_6M)", addPro6m) { addPro6m = it }
                    QuotaDeltaField("Pro سنوي (PRO_1Y)", addPro1y) { addPro1y = it }
                    QuotaDeltaField("Enterprise سنوي (ENTERPRISE_1Y)", addEnt1y) { addEnt1y = it }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val deltas = mapOf(
                            ResellerQuotaKey.PRO_3M.key to (addPro3m.toIntOrNull() ?: 0),
                            ResellerQuotaKey.PRO_6M.key to (addPro6m.toIntOrNull() ?: 0),
                            ResellerQuotaKey.PRO_1Y.key to (addPro1y.toIntOrNull() ?: 0),
                            ResellerQuotaKey.ENTERPRISE_1Y.key to (addEnt1y.toIntOrNull() ?: 0)
                        )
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
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary)
                ) {
                    Text("شحن الرصيد الآن", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { rechargeTarget = null }) {
                    Text("إلغاء", color = Color.White)
                }
            }
        )
    }
}

@Composable
private fun QuotaDeltaField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.filter { ch -> ch.isDigit() }) },
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = BrandCyanPrimary,
            unfocusedBorderColor = Color.Gray,
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White
        )
    )
}
