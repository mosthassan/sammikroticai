package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.subscription.DynamicSubscriptionConfig
import com.example.domain.subscription.ResellerApplication
import com.example.domain.subscription.ResellerApplicationStatus
import com.example.domain.subscription.ResellerBusinessType
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.util.TransactionDateUtils

/**
 * Promotional & status-aware card inviting network owners / distributors to apply
 * to become an approved SamMikrotik App Reseller.
 */
@Composable
fun ResellerApplicationPromoCard(
    subscriptionConfig: DynamicSubscriptionConfig,
    existingApplication: ResellerApplication?,
    onOpenApplicationSheet: () -> Unit,
    onOpenResellerPortal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val gold = Color(0xFFFFD700)
    val nowMs = System.currentTimeMillis()
    val commissionRangeText = "${subscriptionConfig.resellerCommissionMinPercent}%–${subscriptionConfig.resellerCommissionMaxPercent}%"

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("card_become_reseller_promo"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A11)),
        border = BorderStroke(1.5.dp, gold.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = gold.copy(alpha = 0.18f),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Storefront,
                            contentDescription = "وكالة SamMikrotik",
                            tint = gold,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "كن وكيلاً معتمداً لتطبيق SamMikrotik واربح عمولة فورية",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = gold
                    )
                    Surface(
                        color = SemanticIncomeGreen.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "عمولة فورية $commissionRangeText لكل اشتراك",
                            color = SemanticIncomeGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                ResellerBenefitBullet("إصدار أكواد تفعيل فورية لباقات Pro و Pro Max (3 / 6 / 12 شهراً).")
                ResellerBenefitBullet("أرباح مجزية وتسوية مالية شفافة ومؤتمتة من داخل التطبيق.")
                ResellerBenefitBullet("بوابة وكيل مخصصة لمتابعة رصيد الحصص والمبيعات والأكواد.")
            }

            when (existingApplication?.status) {
                ResellerApplicationStatus.PENDING -> {
                    Surface(
                        color = SemanticWarningAmber.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, SemanticWarningAmber),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("badge_reseller_app_pending")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.HourglassTop, contentDescription = null, tint = SemanticWarningAmber, modifier = Modifier.size(20.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "طلبك قيد المراجعة الإدارية حالياً",
                                    color = SemanticWarningAmber,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = "تم الإرسال في ${TransactionDateUtils.formatDateTime(existingApplication.createdAtEpochMs)} — سيتم إشعارك فور الاعتماد.",
                                    color = Color.LightGray,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                ResellerApplicationStatus.APPROVED -> {
                    Surface(
                        color = SemanticIncomeGreen.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, SemanticIncomeGreen),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("badge_reseller_app_approved")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Verified, contentDescription = null, tint = SemanticIncomeGreen, modifier = Modifier.size(20.dp))
                                Text(
                                    text = "تم اعتمادك كوكيل رسمي لـ SamMikrotik!",
                                    color = SemanticIncomeGreen,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                            Button(
                                onClick = onOpenResellerPortal,
                                colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("btn_open_reseller_portal_from_promo")
                            ) {
                                Text("فتح بوابة الوكيل المعتمد", color = Color.Black, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }
                }

                ResellerApplicationStatus.REJECTED -> {
                    val canReapply = existingApplication.canReapplyAt(nowMs)
                    val remainingDays = existingApplication.remainingCooldownDaysAt(nowMs)
                    Surface(
                        color = SemanticExpenseRed.copy(alpha = 0.13f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("badge_reseller_app_rejected")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "لم يتم قبول الطلب السابق",
                                    color = SemanticExpenseRed,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                            if (existingApplication.rejectionReason.isNotBlank()) {
                                Text(
                                    text = "السبب: ${existingApplication.rejectionReason}",
                                    color = Color.White.copy(alpha = 0.9f),
                                    fontSize = 11.sp
                                )
                            }
                            if (!canReapply) {
                                Text(
                                    text = "يمكنك إعادة التقديم بعد $remainingDays يوم.",
                                    color = SemanticWarningAmber,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp
                                )
                            } else {
                                Button(
                                    onClick = onOpenApplicationSheet,
                                    colors = ButtonDefaults.buttonColors(containerColor = gold),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("btn_reapply_reseller")
                                ) {
                                    Text("إعادة تقديم طلب الوكالة", color = Color.Black, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }
                    }
                }

                null -> {
                    Button(
                        onClick = onOpenApplicationSheet,
                        colors = ButtonDefaults.buttonColors(containerColor = gold),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("btn_apply_become_reseller")
                    ) {
                        Icon(Icons.Default.Storefront, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("تقديم طلب وكالة معتمد", color = Color.Black, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ResellerBenefitBullet(text: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = null,
            tint = SemanticIncomeGreen,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(14.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFFE2E8F0)
        )
    }
}

/**
 * Governed ModalBottomSheet for submitting a new (or post-cooldown) App Reseller application.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResellerApplicationBottomSheet(
    initialFullName: String,
    initialPhone: String,
    applicantEmail: String,
    subscriptionConfig: DynamicSubscriptionConfig,
    onDismiss: () -> Unit,
    onSubmit: (
        fullName: String,
        phone: String,
        country: String,
        region: String,
        businessType: ResellerBusinessType,
        estimatedNetworksCount: Int,
        notes: String,
        onResult: (Result<ResellerApplication>) -> Unit
    ) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val gold = Color(0xFFFFD700)

    var fullName by rememberSaveable(initialFullName) { mutableStateOf(initialFullName) }
    var phone by rememberSaveable(initialPhone) { mutableStateOf(initialPhone) }
    var country by rememberSaveable { mutableStateOf("اليمن") }
    var region by rememberSaveable { mutableStateOf("") }
    var businessTypeName by rememberSaveable { mutableStateOf(ResellerBusinessType.NETWORK_OWNER.name) }
    val businessType = remember(businessTypeName) {
        runCatching { ResellerBusinessType.valueOf(businessTypeName) }.getOrDefault(ResellerBusinessType.NETWORK_OWNER)
    }
    var estimatedNetworksText by rememberSaveable { mutableStateOf("10") }
    var notes by rememberSaveable { mutableStateOf("") }
    var acceptedTerms by rememberSaveable { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val canSubmit = !isSubmitting &&
        acceptedTerms &&
        fullName.trim().length >= 3 &&
        phone.trim().length >= 7 &&
        country.trim().isNotBlank() &&
        region.trim().isNotBlank() &&
        (estimatedNetworksText.toIntOrNull() ?: 0) >= 1

    ModalBottomSheet(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "تقديم طلب وكالة معتمدة — SamMikrotik",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = gold
            )
            Text(
                text = "حساب التقديم: ${applicantEmail.ifBlank { "يجب تسجيل الدخول بحساب Google أولاً" }} • العمولة: ${subscriptionConfig.resellerCommissionMinPercent}%–${subscriptionConfig.resellerCommissionMaxPercent}%",
                style = MaterialTheme.typography.labelSmall,
                color = BrandCyanPrimary
            )

            OutlinedTextField(
                value = fullName,
                onValueChange = { fullName = it },
                label = { Text("الاسم الكامل / اسم النشاط *") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_reseller_app_fullname"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = gold,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )

            OutlinedTextField(
                value = phone,
                onValueChange = { phone = it },
                label = { Text("رقم الهاتف / واتساب للتواصل *") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_reseller_app_phone"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BrandCyanPrimary,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = country,
                    onValueChange = { country = it },
                    label = { Text("الدولة *") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("input_reseller_app_country"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BrandCyanPrimary,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                OutlinedTextField(
                    value = region,
                    onValueChange = { region = it },
                    label = { Text("المحافظة / المدينة *") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("input_reseller_app_region"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BrandCyanPrimary,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
            }

            Text(
                text = "طبيعة النشاط التجاري:",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ResellerBusinessType.entries.forEach { bt ->
                    FilterChip(
                        selected = businessType == bt,
                        onClick = { businessTypeName = bt.name },
                        label = { Text(bt.labelAr, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BrandCyanPrimary,
                            selectedLabelColor = Color.Black
                        ),
                        modifier = Modifier.testTag("chip_reseller_btype_${bt.name}")
                    )
                }
            }

            OutlinedTextField(
                value = estimatedNetworksText,
                onValueChange = { estimatedNetworksText = it.filter { ch -> ch.isDigit() }.take(4) },
                label = { Text("عدد الشبكات المستهدفة تقريباً *") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_reseller_app_networks"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BrandCyanPrimary,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it.take(400) },
                label = { Text("نبذة عن خبرتك في شبكات MikroTik أو التوزيع (اختياري)") },
                maxLines = 3,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_reseller_app_notes"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BrandCyanPrimary,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )

            // Agency Charter Summary Box
            Surface(
                color = CyberDarkCanvas,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, CyberBorder)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "ميثاق وضوابط الوكالة المعتمدة:",
                        fontWeight = FontWeight.Bold,
                        color = gold,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "• الالتزام بأسعار الاشتراك الرسمية المعتمدة من الإدارة.\n• يُمنع تفعيل الأكواد لحساب الوكيل الشخصي (يُرفض تلقائياً).\n• صلاحية كل كود غير مستخدم 60 يوماً من تاريخ الإصدار.\n• الالتزام بسقف التسوية المالية المتفق عليه مع الإدارة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.LightGray,
                        fontSize = 11.sp
                    )
                }
            }

            // Mandatory Terms Agreement Row (>= 48dp touch target)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.04f))
                    .clickable { acceptedTerms = !acceptedTerms }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("checkbox_reseller_app_terms"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = acceptedTerms,
                    onCheckedChange = { acceptedTerms = it },
                    colors = CheckboxDefaults.colors(
                        checkedColor = gold,
                        checkmarkColor = Color.Black
                    )
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "أقرّ بموافقتي على ميثاق وضوابط الوكالة الموضحة أعلاه والالتزام بالأسعار الرسمية.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White
                )
            }

            errorMessage?.let { err ->
                Surface(
                    color = SemanticExpenseRed.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, SemanticExpenseRed)
                ) {
                    Text(
                        text = err,
                        color = SemanticExpenseRed,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Button(
                onClick = {
                    isSubmitting = true
                    errorMessage = null
                    onSubmit(
                        fullName.trim(),
                        phone.trim(),
                        country.trim(),
                        region.trim(),
                        businessType,
                        estimatedNetworksText.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                        notes.trim()
                    ) { result ->
                        isSubmitting = false
                        result.fold(
                            onSuccess = {
                                Toast.makeText(context, "تم إرسال طلب الوكالة بنجاح!", Toast.LENGTH_LONG).show()
                                onDismiss()
                            },
                            onFailure = { err ->
                                errorMessage = err.message ?: "تعذر إرسال طلب الوكالة. أعد المحاولة."
                            }
                        )
                    }
                },
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(containerColor = gold),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("btn_submit_reseller_application")
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.Black)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text("إرسال طلب الوكالة للمراجعة", color = Color.Black, fontWeight = FontWeight.ExtraBold)
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
