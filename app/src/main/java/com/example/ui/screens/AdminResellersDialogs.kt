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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.example.domain.subscription.ActivationVoucher
import com.example.domain.subscription.ActivationVoucherStatus
import com.example.domain.subscription.AppResellerProfile
import com.example.domain.subscription.ResellerApplication
import com.example.domain.subscription.ResellerQuotaKey
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.util.TransactionDateUtils

@Composable
internal fun AdminQuotaDeltaField(
    label: String,
    value: String,
    testTag: String,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.filter { ch -> ch.isDigit() }) },
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = BrandCyanPrimary,
            unfocusedBorderColor = Color.Gray,
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White
        )
    )
}

@Composable
internal fun AdminRechargeResellerDialog(
    target: AppResellerProfile,
    onDismiss: () -> Unit,
    onConfirm: (Map<String, Int>) -> Unit
) {
    var addPro3m by remember { mutableStateOf("0") }
    var addPro6m by remember { mutableStateOf("0") }
    var addPro1y by remember { mutableStateOf("10") }
    var addEnt3m by remember { mutableStateOf("0") }
    var addEnt6m by remember { mutableStateOf("0") }
    var addEnt1y by remember { mutableStateOf("0") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Text(
                text = "شحن حصص الأكواد — ${target.name}",
                color = Color(0xFFFFD700),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "أدخل عدد الاشتراكات الإضافية لكل باقة (Pro و Pro Max):",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.75f)
                )
                AdminQuotaDeltaField("Pro 3 شهور (PRO_3M)", addPro3m, "input_recharge_pro_3m") { addPro3m = it }
                AdminQuotaDeltaField("Pro 6 شهور (PRO_6M)", addPro6m, "input_recharge_pro_6m") { addPro6m = it }
                AdminQuotaDeltaField("Pro سنوي (PRO_1Y)", addPro1y, "input_recharge_pro_1y") { addPro1y = it }
                AdminQuotaDeltaField("Pro Max 3 شهور (ENTERPRISE_3M)", addEnt3m, "input_recharge_ent_3m") { addEnt3m = it }
                AdminQuotaDeltaField("Pro Max 6 شهور (ENTERPRISE_6M)", addEnt6m, "input_recharge_ent_6m") { addEnt6m = it }
                AdminQuotaDeltaField("Pro Max سنوي (ENTERPRISE_1Y)", addEnt1y, "input_recharge_ent_1y") { addEnt1y = it }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val deltas = mapOf(
                        ResellerQuotaKey.PRO_3M.key to (addPro3m.toIntOrNull() ?: 0),
                        ResellerQuotaKey.PRO_6M.key to (addPro6m.toIntOrNull() ?: 0),
                        ResellerQuotaKey.PRO_1Y.key to (addPro1y.toIntOrNull() ?: 0),
                        ResellerQuotaKey.ENTERPRISE_3M.key to (addEnt3m.toIntOrNull() ?: 0),
                        ResellerQuotaKey.ENTERPRISE_6M.key to (addEnt6m.toIntOrNull() ?: 0),
                        ResellerQuotaKey.ENTERPRISE_1Y.key to (addEnt1y.toIntOrNull() ?: 0)
                    )
                    onConfirm(deltas)
                },
                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_confirm_recharge_reseller")
            ) {
                Text("شحن الرصيد الآن", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("إلغاء", color = Color.White)
            }
        }
    )
}

@Composable
internal fun AdminEditResellerDialog(
    target: AppResellerProfile,
    onDismiss: () -> Unit,
    onSave: (name: String, phone: String, region: String, commissionPercent: String, maxUnsettledSar: Long) -> Unit
) {
    var name by remember(target.resellerUid) { mutableStateOf(target.name) }
    var phone by remember(target.resellerUid) { mutableStateOf(target.phone) }
    var region by remember(target.resellerUid) { mutableStateOf(target.region) }
    val initialCommission = remember(target.commissionPercentBps) {
        val whole = target.commissionPercentBps / 100
        val frac = target.commissionPercentBps % 100
        if (frac == 0) whole.toString() else "$whole.${frac.toString().padStart(2, '0')}"
    }
    var commission by remember(target.resellerUid) { mutableStateOf(initialCommission) }
    var debtLimit by remember(target.resellerUid) {
        mutableStateOf(if (target.maxUnsettledBalanceSar > 0L) target.maxUnsettledBalanceSar.toString() else "0")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Text(
                text = "تعديل بيانات الوكيل",
                color = BrandCyanPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("اسم الوكيل") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("input_edit_reseller_name"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BrandCyanPrimary,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("رقم الجوال") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth().testTag("input_edit_reseller_phone"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BrandCyanPrimary,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                OutlinedTextField(
                    value = region,
                    onValueChange = { region = it },
                    label = { Text("المنطقة / المحافظة") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("input_edit_reseller_region"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BrandCyanPrimary,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                OutlinedTextField(
                    value = commission,
                    onValueChange = { commission = it },
                    label = { Text("نسبة العمولة %") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("input_edit_reseller_commission"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SemanticIncomeGreen,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                OutlinedTextField(
                    value = debtLimit,
                    onValueChange = { debtLimit = it.filter { ch -> ch.isDigit() } },
                    label = { Text("سقف المستحقات (ر.س — 0 بلا حد)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("input_edit_reseller_debt_limit"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SemanticWarningAmber,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        name.trim(),
                        phone.trim(),
                        region.trim(),
                        commission.trim(),
                        debtLimit.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                modifier = Modifier.heightIn(min = 48.dp).testTag("btn_save_edit_reseller")
            ) {
                Text("حفظ التعديلات", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("إلغاء", color = Color.White)
            }
        }
    )
}

@Composable
internal fun AdminInspectResellerVouchersDialog(
    reseller: AppResellerProfile,
    vouchers: List<ActivationVoucher>,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onRevokeVoucher: (ActivationVoucher) -> Unit
) {
    var revokeConfirmTarget by remember { mutableStateOf<ActivationVoucher?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Text(
                text = "أكواد الوكيل — ${reseller.name}",
                color = Color(0xFFFFD700),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isLoading) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = BrandCyanPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("جاري تحميل الأكواد الصادرة...", color = Color.White, fontSize = 12.sp)
                    }
                } else if (vouchers.isEmpty()) {
                    Text(
                        text = "لم يُصدر هذا الوكيل أي أكواد تفعيل حتى الآن.",
                        color = Color.White.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    vouchers.forEach { voucher ->
                        val isExpired = voucher.isExpiredAt()
                        val statusColor = when {
                            voucher.status == ActivationVoucherStatus.USED -> SemanticIncomeGreen
                            voucher.status == ActivationVoucherStatus.REVOKED -> SemanticExpenseRed
                            isExpired -> SemanticWarningAmber
                            else -> BrandCyanPrimary
                        }
                        val statusText = when {
                            voucher.status == ActivationVoucherStatus.USED -> "مستخدم"
                            voucher.status == ActivationVoucherStatus.REVOKED -> "ملغي"
                            isExpired -> "منتهي الصلاحية"
                            else -> "متاح"
                        }
                        Surface(
                            color = CyberDarkCardElevated,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CyberBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = voucher.voucherCode,
                                        color = Color.White,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 12.sp
                                    )
                                    Surface(
                                        color = statusColor.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = statusText,
                                            color = statusColor,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "${voucher.quotaKey} • ${voucher.salePriceSar} ر.س • صدر: ${TransactionDateUtils.formatDate(voucher.createdAtEpochMs)}",
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontSize = 10.5.sp
                                )
                                if (voucher.expiresAtEpochMs > 0L && voucher.status == ActivationVoucherStatus.UNUSED) {
                                    Text(
                                        text = "صالح حتى: ${TransactionDateUtils.formatDate(voucher.expiresAtEpochMs)}",
                                        color = if (isExpired) SemanticExpenseRed else SemanticWarningAmber,
                                        fontSize = 10.5.sp
                                    )
                                }
                                if (voucher.status == ActivationVoucherStatus.UNUSED) {
                                    OutlinedButton(
                                        onClick = { revokeConfirmTarget = voucher },
                                        border = BorderStroke(1.dp, SemanticExpenseRed),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("btn_revoke_voucher_${voucher.voucherCode}")
                                    ) {
                                        Icon(Icons.Default.Block, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("إلغاء الكود وإعادة الحصة", color = SemanticExpenseRed, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("إغلاق", color = BrandCyanPrimary, fontWeight = FontWeight.Bold)
            }
        }
    )

    revokeConfirmTarget?.let { targetVoucher ->
        AlertDialog(
            onDismissRequest = { revokeConfirmTarget = null },
            containerColor = CyberDarkSurface,
            title = { Text("تأكيد إلغاء كود التفعيل", color = SemanticExpenseRed, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "هل تريد إلغاء الكود (${targetVoucher.voucherCode})؟\nلن يتمكن أي مستخدم من تفعيله وسيتم إعادة الحصة تلقائياً لرصيد الوكيل (${reseller.name}).",
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRevokeVoucher(targetVoucher)
                        revokeConfirmTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("btn_confirm_revoke_voucher")
                ) {
                    Text("تأكيد الإلغاء", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { revokeConfirmTarget = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("تراجع", color = Color.White)
                }
            }
        )
    }
}

@Composable
internal fun AdminApproveResellerApplicationDialog(
    application: ResellerApplication,
    onDismiss: () -> Unit,
    onApprove: (commissionPercent: String, maxUnsettledSar: Long, initialQuotas: Map<String, Int>) -> Unit
) {
    var commission by remember { mutableStateOf("25") }
    var debtLimit by remember { mutableStateOf("0") }
    var pro3m by remember { mutableStateOf("0") }
    var pro6m by remember { mutableStateOf("0") }
    var pro1y by remember { mutableStateOf("5") }
    var ent3m by remember { mutableStateOf("0") }
    var ent6m by remember { mutableStateOf("0") }
    var ent1y by remember { mutableStateOf("0") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Text(
                text = "اعتماد طلب وكالة — ${application.fullName}",
                color = SemanticIncomeGreen,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = CyberDarkCanvas,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, CyberBorder)
                ) {
                    Text(
                        text = "${application.applicantEmail}\n${application.country} - ${application.region} • ${application.phone}",
                        color = Color.LightGray,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                OutlinedTextField(
                    value = commission,
                    onValueChange = { commission = it },
                    label = { Text("نسبة العمولة %") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("input_approve_app_commission"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SemanticIncomeGreen,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                OutlinedTextField(
                    value = debtLimit,
                    onValueChange = { debtLimit = it.filter { ch -> ch.isDigit() } },
                    label = { Text("سقف المستحقات (ر.س — 0 بلا حد)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("input_approve_app_debt_limit"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SemanticWarningAmber,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                HorizontalDivider(color = CyberBorder)
                Text("الحصص الافتتاحية:", color = BrandCyanPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                AdminQuotaDeltaField("Pro 3 شهور (PRO_3M)", pro3m, "input_approve_pro_3m") { pro3m = it }
                AdminQuotaDeltaField("Pro 6 شهور (PRO_6M)", pro6m, "input_approve_pro_6m") { pro6m = it }
                AdminQuotaDeltaField("Pro سنوي (PRO_1Y)", pro1y, "input_approve_pro_1y") { pro1y = it }
                AdminQuotaDeltaField("Pro Max 3 شهور (ENTERPRISE_3M)", ent3m, "input_approve_ent_3m") { ent3m = it }
                AdminQuotaDeltaField("Pro Max 6 شهور (ENTERPRISE_6M)", ent6m, "input_approve_ent_6m") { ent6m = it }
                AdminQuotaDeltaField("Pro Max سنوي (ENTERPRISE_1Y)", ent1y, "input_approve_ent_1y") { ent1y = it }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val quotas = mapOf(
                        ResellerQuotaKey.PRO_3M.key to (pro3m.toIntOrNull() ?: 0),
                        ResellerQuotaKey.PRO_6M.key to (pro6m.toIntOrNull() ?: 0),
                        ResellerQuotaKey.PRO_1Y.key to (pro1y.toIntOrNull() ?: 0),
                        ResellerQuotaKey.ENTERPRISE_3M.key to (ent3m.toIntOrNull() ?: 0),
                        ResellerQuotaKey.ENTERPRISE_6M.key to (ent6m.toIntOrNull() ?: 0),
                        ResellerQuotaKey.ENTERPRISE_1Y.key to (ent1y.toIntOrNull() ?: 0)
                    )
                    onApprove(
                        commission.trim(),
                        debtLimit.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                        quotas
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                modifier = Modifier.heightIn(min = 48.dp).testTag("btn_confirm_approve_reseller_app")
            ) {
                Text("اعتماد وتفعيل الوكالة", color = Color.Black, fontWeight = FontWeight.ExtraBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("إلغاء", color = Color.White)
            }
        }
    )
}

@Composable
internal fun AdminRejectResellerApplicationDialog(
    application: ResellerApplication,
    onDismiss: () -> Unit,
    onReject: (reason: String) -> Unit
) {
    var reason by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Text(
                text = "رفض طلب وكالة — ${application.fullName}",
                color = SemanticExpenseRed,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "اذكر سبب الرفض ليظهر لمقدم الطلب (لن يتمكن من إعادة التقديم لمدة 30 يوماً):",
                    color = Color.White.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it.take(300) },
                    label = { Text("سبب الرفض *") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("input_reject_reseller_app_reason"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SemanticExpenseRed,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onReject(reason.trim()) },
                enabled = reason.trim().length >= 3,
                colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed),
                modifier = Modifier.heightIn(min = 48.dp).testTag("btn_confirm_reject_reseller_app")
            ) {
                Text("تأكيد الرفض", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("تراجع", color = Color.White)
            }
        }
    )
}
