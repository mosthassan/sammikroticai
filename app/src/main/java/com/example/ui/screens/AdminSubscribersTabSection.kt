package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.example.domain.subscription.AdminCustomerInspectionResult
import com.example.domain.subscription.AdminSubscriberPlanFilter
import com.example.domain.subscription.AdminSubscriberRecord
import com.example.domain.subscription.RepeatTrialConfirmationRequiredException
import com.example.domain.subscription.SubscriptionTier
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.viewmodel.AppViewModel
import com.example.util.TransactionDateUtils

/**
 * Super Admin tab: "المشتركون وحالة الحسابات"
 * Allows instant inspection of any customer by Google Email or Firebase UID,
 * side-by-side comparison of Cloud Subscription vs Phone Heartbeat, quick activate/extend/suspend,
 * and viewing the full list of cloud-activated subscribers.
 */
@Composable
fun AdminSubscribersTabSection(
    viewModel: AppViewModel
) {
    val context = LocalContext.current
    val activeSubscribers by viewModel.adminActiveSubscribers.collectAsState()
    val isLoadingSubscribers by viewModel.isLoadingActiveSubscribers.collectAsState()
    val subscribersError by viewModel.adminActiveSubscribersError.collectAsState()

    val inspectedCustomer by viewModel.inspectedCustomer.collectAsState()
    val isInspecting by viewModel.isInspectingCustomer.collectAsState()
    val inspectError by viewModel.inspectCustomerError.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var directoryFilter by remember { mutableStateOf(AdminSubscriberPlanFilter.ALL) }
    var directorySearchQuery by remember { mutableStateOf("") }
    var isActionBusy by remember { mutableStateOf(false) }
    var pendingSuspendTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingResetDeviceTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingMaxDevicesTarget by remember { mutableStateOf<Triple<String, String, Int>?>(null) }
    var pendingTrial7dTarget by remember { mutableStateOf<Triple<String, String, String>?>(null) } // uid, label, customerName
    var pendingRepeatTrial7dTarget by remember { mutableStateOf<Triple<String, String, RepeatTrialConfirmationRequiredException>?>(null) }
    var pairPrefillEmail by remember { mutableStateOf("") }
    var pairPrefillUid by remember { mutableStateOf("") }
    var pairPrefillRouterName by remember { mutableStateOf("") }
    var pairPrefillTrigger by remember { mutableStateOf(0) }

    val proMaxCount = remember(activeSubscribers) {
        activeSubscribers.count { AdminSubscriberPlanFilter.PRO_MAX.matches(it) }
    }
    val proCount = remember(activeSubscribers) {
        activeSubscribers.count { AdminSubscriberPlanFilter.PRO.matches(it) }
    }
    val trial7dCount = remember(activeSubscribers) {
        activeSubscribers.count { AdminSubscriberPlanFilter.TRIAL_7D.matches(it) }
    }
    val inactiveCount = remember(activeSubscribers) {
        activeSubscribers.count { AdminSubscriberPlanFilter.INACTIVE.matches(it) }
    }
    val filteredSubscribers = remember(activeSubscribers, directoryFilter, directorySearchQuery) {
        activeSubscribers.filter { sub ->
            directoryFilter.matches(sub) && sub.matchesSearch(directorySearchQuery)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.loadAdminActiveSubscribers()
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. Instant Customer Inspection Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "فحص حالة اشتراك عميل (بالبريد أو UID)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = BrandCyanPrimary
                )
                Text(
                    text = "أدخل بريد Google للعميل أو معرّف Firebase UID للتحقق من تفعيله السحابي ومقارنته بآخر نبضة من هاتفه.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.LightGray
                )

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("البريد الإلكتروني (Google) أو Firebase UID") },
                    placeholder = { Text("example@gmail.com") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_admin_inspect_customer"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BrandCyanPrimary,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )

                Button(
                    onClick = { viewModel.inspectCustomerSubscription(searchQuery) },
                    enabled = !isInspecting && searchQuery.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("btn_inspect_customer_sub")
                ) {
                    if (isInspecting) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.Black, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Default.Search, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("فحص حالة الحساب الآن", color = Color.Black, fontWeight = FontWeight.Bold)
                }

                inspectError?.let { err ->
                    Surface(
                        color = SemanticExpenseRed.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, SemanticExpenseRed)
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(18.dp))
                                Text(err, color = SemanticExpenseRed, style = MaterialTheme.typography.bodySmall)
                            }
                            if (searchQuery.isNotBlank() && !isInspecting) {
                                OutlinedButton(
                                    onClick = { viewModel.inspectCustomerSubscription(searchQuery) },
                                    border = BorderStroke(1.dp, SemanticExpenseRed),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("btn_retry_inspect_customer")
                                ) {
                                    Text("إعادة المحاولة", color = SemanticExpenseRed, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                inspectedCustomer?.let { inspected ->
                    InspectedCustomerDetailCard(
                        result = inspected,
                        isActionBusy = isActionBusy,
                        onQuickActivate = { tier, months ->
                            isActionBusy = true
                            viewModel.setCloudSubscriptionForUser(
                                targetUid = inspected.resolvedUid,
                                tier = tier.name,
                                months = months,
                                customerName = inspected.cloudCustomerName.ifBlank { inspected.resolvedEmail }
                            ) { _, msg ->
                                isActionBusy = false
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                viewModel.inspectCustomerSubscription(inspected.resolvedUid)
                            }
                        },
                        onRequestTrial7Days = {
                            pendingTrial7dTarget = Triple(
                                inspected.resolvedUid,
                                inspected.resolvedEmail.ifBlank { inspected.resolvedUid },
                                inspected.cloudCustomerName.ifBlank { inspected.ownerDisplayName.ifBlank { inspected.resolvedEmail } }
                            )
                        },
                        onRequestSuspend = {
                            pendingSuspendTarget = inspected.resolvedUid to (inspected.resolvedEmail.ifBlank { inspected.resolvedUid })
                        },
                        onRequestResetDevice = {
                            pendingResetDeviceTarget = inspected.resolvedUid to (inspected.resolvedEmail.ifBlank { inspected.resolvedUid })
                        },
                        onRequestSetMaxDevices = { nextMax ->
                            pendingMaxDevicesTarget = Triple(
                                inspected.resolvedUid,
                                inspected.resolvedEmail.ifBlank { inspected.resolvedUid },
                                nextMax
                            )
                        },
                        onPrefillRemotePairing = {
                            pairPrefillEmail = inspected.resolvedEmail
                            pairPrefillUid = inspected.resolvedUid
                            pairPrefillRouterName = inspected.networkName.ifBlank {
                                inspected.ownerDisplayName.ifBlank { inspected.cloudCustomerName }
                            }
                            pairPrefillTrigger++
                            Toast.makeText(context, "تم تعبئة بيانات العميل في بطاقة الوصول عن بُعد", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }
        }

        // 1.5 Super Admin Remote Pairing Card (RouterOS v6 / v7)
        AdminRemotePairingCard(
            prefilledEmail = pairPrefillEmail,
            prefilledUid = pairPrefillUid,
            prefilledRouterName = pairPrefillRouterName,
            prefillTriggerKey = pairPrefillTrigger
        )

        // 2. Active Cloud Subscribers Directory
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "المشتركون المفعّلون سحابياً",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFFD700)
                )
                val validCount = activeSubscribers.count { it.isCurrentlyValid }
                Text(
                    text = "النشطون حالياً: $validCount • إجمالي السجلات: ${activeSubscribers.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.LightGray
                )
            }
            OutlinedButton(
                onClick = { viewModel.loadAdminActiveSubscribers() },
                enabled = !isLoadingSubscribers,
                border = BorderStroke(1.dp, BrandCyanPrimary),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("btn_refresh_active_subscribers")
            ) {
                if (isLoadingSubscribers) {
                    CircularProgressIndicator(
                        color = BrandCyanPrimary,
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "تحديث المشتركين", tint = BrandCyanPrimary, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text("تحديث", color = BrandCyanPrimary, fontSize = 12.sp)
            }
        }

        if (activeSubscribers.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val filterChips = listOf(
                    Triple(AdminSubscriberPlanFilter.ALL, activeSubscribers.size, BrandCyanPrimary),
                    Triple(AdminSubscriberPlanFilter.PRO_MAX, proMaxCount, BrandCyanPrimary),
                    Triple(AdminSubscriberPlanFilter.PRO, proCount, Color(0xFFFFD700)),
                    Triple(AdminSubscriberPlanFilter.TRIAL_7D, trial7dCount, SemanticWarningAmber),
                    Triple(AdminSubscriberPlanFilter.INACTIVE, inactiveCount, Color.Gray)
                )
                filterChips.forEach { (filter, count, accent) ->
                    val selected = directoryFilter == filter
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) accent.copy(alpha = 0.22f) else CyberDarkSurface,
                        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) accent else Color.White.copy(alpha = 0.16f)),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { directoryFilter = filter }
                            .testTag("filter_admin_subscribers_${filter.name}")
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${filter.labelArabic} ($count)",
                                color = if (selected) accent else Color.LightGray,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = directorySearchQuery,
                onValueChange = { directorySearchQuery = it },
                label = { Text("بحث سريع بالاسم أو الشبكة أو البريد") },
                placeholder = { Text("ابحث في المشتركين...") },
                singleLine = true,
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(18.dp))
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_admin_subscribers_search"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BrandCyanPrimary,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )
        }

        if (subscribersError != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SemanticExpenseRed.copy(alpha = 0.14f)),
                border = BorderStroke(1.dp, SemanticExpenseRed),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = subscribersError ?: "تعذر تحميل قائمة المشتركين",
                        color = SemanticExpenseRed,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedButton(
                        onClick = { viewModel.loadAdminActiveSubscribers() },
                        border = BorderStroke(1.dp, SemanticExpenseRed),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("إعادة المحاولة", color = SemanticExpenseRed, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else if (isLoadingSubscribers && activeSubscribers.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(28.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = Color(0xFFFFD700))
            }
        } else if (activeSubscribers.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.People, contentDescription = null, tint = Color(0xFFFFD700), modifier = Modifier.size(34.dp))
                    Text("لا يوجد مشتركون مسجلون في فهرس السحابة بعد", fontWeight = FontWeight.Bold, color = Color.White)
                    Text(
                        text = "سيظهر هنا كل عميل يتم تفعيله مباشرة أو عبر اعتماد طلبات التحويل مع حالة مزامنة هاتفه.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                }
            }
        } else if (filteredSubscribers.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("لا توجد نتائج مطابقة للفلتر أو البحث الحالي", fontWeight = FontWeight.Bold, color = Color.White)
                    TextButton(
                        onClick = {
                            directoryFilter = AdminSubscriberPlanFilter.ALL
                            directorySearchQuery = ""
                        },
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("إظهار جميع المشتركين", color = BrandCyanPrimary, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            filteredSubscribers.forEach { sub ->
                AdminSubscriberListCard(
                    subscriber = sub,
                    isBusy = isActionBusy,
                    onInspect = {
                        searchQuery = sub.email.ifBlank { sub.uid }
                        viewModel.inspectCustomerSubscription(sub.uid)
                    },
                    onExtend3Months = {
                        isActionBusy = true
                        viewModel.setCloudSubscriptionForUser(
                            targetUid = sub.uid,
                            tier = if (sub.tier.isPaidTier) sub.tier.name else SubscriptionTier.ENTERPRISE.name,
                            months = 3,
                            customerName = sub.customerName.ifBlank { sub.ownerDisplayName }
                        ) { _, msg ->
                            isActionBusy = false
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    onSuspend = {
                        pendingSuspendTarget = sub.uid to (sub.email.ifBlank { sub.uid })
                    },
                    onResetDevice = {
                        pendingResetDeviceTarget = sub.uid to (sub.email.ifBlank { sub.uid })
                    },
                    onToggleMaxDevices = { nextMax ->
                        pendingMaxDevicesTarget = Triple(
                            sub.uid,
                            sub.email.ifBlank { sub.uid },
                            nextMax
                        )
                    },
                    onPrefillRemotePairing = {
                        pairPrefillEmail = sub.email
                        pairPrefillUid = sub.uid
                        pairPrefillRouterName = sub.networkName.ifBlank {
                            sub.ownerDisplayName.ifBlank { sub.customerName }
                        }
                        pairPrefillTrigger++
                        Toast.makeText(context, "تم تعبئة بيانات العميل في بطاقة الوصول عن بُعد أعلاه", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }

    pendingSuspendTarget?.let { (uid, label) ->
        AlertDialog(
            onDismissRequest = { if (!isActionBusy) pendingSuspendTarget = null },
            title = { Text("تأكيد إيقاف الاشتراك", fontWeight = FontWeight.Bold) },
            text = {
                Text("هل تريد إيقاف الاشتراك السحابي للحساب ($label) وإرجاعه إلى الباقة المجانية (Starter)؟ سيتم إشعار العميل تلقائياً.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        isActionBusy = true
                        viewModel.suspendCloudSubscriptionForUser(uid) { _, msg ->
                            isActionBusy = false
                            pendingSuspendTarget = null
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            if (inspectedCustomer?.resolvedUid == uid) {
                                viewModel.inspectCustomerSubscription(uid)
                            }
                        }
                    },
                    enabled = !isActionBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed)
                ) {
                    Text("تأكيد الإيقاف", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingSuspendTarget = null },
                    enabled = !isActionBusy
                ) {
                    Text("إلغاء")
                }
            }
        )
    }
    pendingResetDeviceTarget?.let { (uid, label) ->
        AlertDialog(
            onDismissRequest = { if (!isActionBusy) pendingResetDeviceTarget = null },
            title = { Text("فك ارتباط الجهاز", fontWeight = FontWeight.Bold) },
            text = {
                Text("سيتم مسح الجهاز المرتبط بالحساب ($label) وتصفير مؤقت النقل حتى يتمكن العميل من ربط جهازه الجديد فوراً. هل تريد المتابعة؟")
            },
            confirmButton = {
                Button(
                    onClick = {
                        isActionBusy = true
                        viewModel.adminResetDeviceBinding(uid) { _, msg ->
                            isActionBusy = false
                            pendingResetDeviceTarget = null
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            if (inspectedCustomer?.resolvedUid == uid) {
                                viewModel.inspectCustomerSubscription(uid)
                            }
                        }
                    },
                    enabled = !isActionBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticWarningAmber)
                ) {
                    Text("تأكيد فك الارتباط", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingResetDeviceTarget = null }, enabled = !isActionBusy) {
                    Text("إلغاء")
                }
            }
        )
    }

    pendingMaxDevicesTarget?.let { (uid, label, nextMax) ->
        AlertDialog(
            onDismissRequest = { if (!isActionBusy) pendingMaxDevicesTarget = null },
            title = { Text("تعديل حد الأجهزة المسموح بها", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (nextMax == 2) {
                        "هل تريد السماح للحساب ($label) باستخدام جهازين (2) في نفس الوقت؟"
                    } else {
                        "هل تريد إرجاع الحد الأقصى للحساب ($label) إلى جهاز واحد (1) فقط؟"
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        isActionBusy = true
                        viewModel.adminSetMaxDevicesForUser(uid, nextMax) { _, msg ->
                            isActionBusy = false
                            pendingMaxDevicesTarget = null
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            if (inspectedCustomer?.resolvedUid == uid) {
                                viewModel.inspectCustomerSubscription(uid)
                            }
                        }
                    },
                    enabled = !isActionBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary)
                ) {
                    Text("تأكيد التحديث", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingMaxDevicesTarget = null }, enabled = !isActionBusy) {
                    Text("إلغاء")
                }
            }
        )
    }
    pendingTrial7dTarget?.let { (uid, label, customerName) ->
        AlertDialog(
            onDismissRequest = { if (!isActionBusy) pendingTrial7dTarget = null },
            title = { Text("منح تجربة Pro Max (7 أيام)", fontWeight = FontWeight.Bold) },
            text = {
                Text("هل تريد تفعيل باقة Pro Max تجريبياً لمدة 7 أيام للحساب ($label)؟\n\nملاحظة: تنتهي التجربة تلقائياً بعد 7 أيام دقيقة بدون أي فترة سماح إضافية (Zero Grace Period) في التطبيق والسحابة، ولن تُستبدل إذا كان للعميل اشتراك مدفوع نشط.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        isActionBusy = true
                        pendingTrial7dTarget = null
                        viewModel.setCloudSubscriptionForUser(
                            targetUid = uid,
                            tier = SubscriptionTier.ENTERPRISE.name,
                            months = 0,
                            customerName = customerName,
                            isTrial = true,
                            allowRepeatTrial = false,
                            onRepeatTrialConfirmationRequired = { repeatErr ->
                                pendingRepeatTrial7dTarget = Triple(uid, label, repeatErr)
                            }
                        ) { _, msg ->
                            isActionBusy = false
                            if (msg.isNotBlank()) Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            if (inspectedCustomer?.resolvedUid == uid) {
                                viewModel.inspectCustomerSubscription(uid)
                            }
                        }
                    },
                    enabled = !isActionBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticWarningAmber)
                ) {
                    Text("تفعيل التجربة (7 أيام)", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingTrial7dTarget = null }, enabled = !isActionBusy) {
                    Text("إلغاء")
                }
            }
        )
    }

    pendingRepeatTrial7dTarget?.let { (uid, label, repeatErr) ->
        AlertDialog(
            onDismissRequest = { if (!isActionBusy) pendingRepeatTrial7dTarget = null },
            title = { Text("تأكيد تكرار التجربة للعميل", fontWeight = FontWeight.Bold, color = SemanticWarningAmber) },
            text = {
                Text(
                    buildString {
                        append(repeatErr.message ?: "حصل هذا الحساب سابقاً على تجربة Pro Max.")
                        if (repeatErr.lastTrialGrantedAtMs > 0L) {
                            append("\nآخر تجربة: ${TransactionDateUtils.formatDateTime(repeatErr.lastTrialGrantedAtMs)} (عدد المرات: ${repeatErr.trialCount})")
                        }
                        append("\n\nهل تريد منح الحساب ($label) تجربة Pro Max إضافية لمدة 7 أيام؟")
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        isActionBusy = true
                        pendingRepeatTrial7dTarget = null
                        viewModel.setCloudSubscriptionForUser(
                            targetUid = uid,
                            tier = SubscriptionTier.ENTERPRISE.name,
                            months = 0,
                            customerName = inspectedCustomer?.cloudCustomerName.orEmpty(),
                            isTrial = true,
                            allowRepeatTrial = true
                        ) { _, msg ->
                            isActionBusy = false
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            if (inspectedCustomer?.resolvedUid == uid) {
                                viewModel.inspectCustomerSubscription(uid)
                            }
                        }
                    },
                    enabled = !isActionBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticWarningAmber)
                ) {
                    Text("نعم، امنح تجربة إضافية", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRepeatTrial7dTarget = null }, enabled = !isActionBusy) {
                    Text("إلغاء")
                }
            }
        )
    }
}

@Composable
private fun InspectedCustomerDetailCard(
    result: AdminCustomerInspectionResult,
    isActionBusy: Boolean,
    onQuickActivate: (SubscriptionTier, Int) -> Unit,
    onRequestTrial7Days: () -> Unit,
    onRequestSuspend: () -> Unit,
    onRequestResetDevice: () -> Unit,
    onRequestSetMaxDevices: (Int) -> Unit,
    onPrefillRemotePairing: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = CyberDarkCanvas,
        border = BorderStroke(
            1.2.dp,
            if (result.isCloudSubscriptionCurrentlyActive) SemanticIncomeGreen.copy(alpha = 0.7f) else SemanticWarningAmber.copy(alpha = 0.6f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inspected_customer_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val cleanNet = result.networkName.trim()
                    val primaryTitle = when {
                        cleanNet.isNotBlank() -> if (cleanNet.startsWith("شبكة")) cleanNet else "شبكة $cleanNet"
                        result.ownerDisplayName.isNotBlank() -> result.ownerDisplayName
                        result.cloudCustomerName.isNotBlank() -> result.cloudCustomerName
                        result.resolvedEmail.isNotBlank() -> result.resolvedEmail
                        else -> "حساب عميل"
                    }
                    Text(
                        text = primaryTitle,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontSize = 14.sp
                    )
                    val ownerText = result.ownerDisplayName.ifBlank { result.cloudCustomerName }
                    if (ownerText.isNotBlank() && ownerText != primaryTitle) {
                        Text("المالك: $ownerText", color = Color.LightGray, fontSize = 11.sp)
                    }
                    if (result.resolvedEmail.isNotBlank()) {
                        Text(result.resolvedEmail, color = BrandCyanPrimary, fontSize = 12.sp)
                    }
                    Text("UID: ${result.resolvedUid}", color = Color.Gray, fontSize = 11.sp)
                }
                val syncColor = if (result.isPhoneInSyncWithCloud) SemanticIncomeGreen else SemanticWarningAmber
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = syncColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, syncColor)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (result.isPhoneInSyncWithCloud) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = null,
                            tint = syncColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (result.isPhoneInSyncWithCloud) "متزامن" else "بانتظار المزامنة",
                            color = syncColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.1f))

            // Side-by-side comparison: Cloud vs Phone Heartbeat
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .background(Color.White.copy(alpha = 0.04f), RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Default.CloudDone, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(14.dp))
                        Text("السحابة (Firestore)", fontWeight = FontWeight.Bold, color = BrandCyanPrimary, fontSize = 11.sp)
                    }
                    Text(
                        text = when {
                            !result.hasCloudSubscriptionDoc -> "غير مسجل بعد (FREE)"
                            result.isCloudTrialAccount -> "تجربة Pro Max (7 أيام)"
                            else -> result.cloudTier.titleAr
                        },
                        color = when {
                            result.isCloudTrialAccount && result.isCloudSubscriptionCurrentlyActive -> SemanticWarningAmber
                            result.isCloudSubscriptionCurrentlyActive -> Color(0xFFFFD700)
                            else -> Color.LightGray
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    Text(
                        text = when {
                            !result.isCloudSubscriptionCurrentlyActive -> "الحالة: غير نشط / مجاني"
                            result.cloudExpirationEpochMs <= 0L -> "الصلاحية: دائم مدى الحياة"
                            else -> "ينتهي: ${TransactionDateUtils.formatDateTime(result.cloudExpirationEpochMs)}"
                        },
                        color = Color.LightGray,
                        fontSize = 10.sp
                    )
                    if (result.cloudTrialCount > 0) {
                        Text(
                            text = "تجارب سابقة: ${result.cloudTrialCount}",
                            color = SemanticWarningAmber,
                            fontSize = 10.sp
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .background(Color.White.copy(alpha = 0.04f), RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Default.PhoneAndroid, contentDescription = null, tint = Color(0xFFFFD700), modifier = Modifier.size(14.dp))
                        Text("هاتف العميل (Heartbeat)", fontWeight = FontWeight.Bold, color = Color(0xFFFFD700), fontSize = 11.sp)
                    }
                    Text(
                        text = if (result.hasHeartbeatDoc) {
                            result.phoneCurrentPlan.ifBlank { "FREE" }
                        } else "لا توجد نبضة بعد",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    Text(
                        text = if (result.phoneLastActiveAtMs > 0L) {
                            "آخر ظهور: ${TransactionDateUtils.formatDateTime(result.phoneLastActiveAtMs)}"
                        } else "لم يتصل بالتطبيق بعد",
                        color = Color.LightGray,
                        fontSize = 10.sp
                    )
                    if (result.phoneAppVersion.isNotBlank() || result.phoneDeviceModel.isNotBlank()) {
                        Text(
                            text = "${result.phoneDeviceModel} (${result.phoneAppVersion})".trim(),
                            color = Color.Gray,
                            fontSize = 10.sp
                        )
                    }
                }
            }

            if (result.redeemedVouchers.isNotEmpty()) {
                Text(
                    text = "أكواد الوكلاء المستخدمة: ${result.redeemedVouchers.size} (الأحدث: ${result.redeemedVouchers.first().tier.shortBadgeAr})",
                    color = SemanticIncomeGreen,
                    fontSize = 11.sp
                )
            }

            // Device binding status summary
            val inspectedDeviceLabels = result.boundDeviceIds.map { id ->
                result.boundDeviceModels[id]?.takeIf { it.isNotBlank() } ?: id.take(8)
            }
            Text(
                text = "الأجهزة المرتبطة: ${result.boundDeviceIds.size}/${result.maxDevices}" +
                    if (inspectedDeviceLabels.isNotEmpty()) " (${inspectedDeviceLabels.joinToString("، ")})" else " (غير مقفل على جهاز بعد)",
                color = if (result.boundDeviceIds.isNotEmpty()) BrandCyanPrimary else Color.LightGray,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )

            // Quick Admin Actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = onRequestTrial7Days,
                    enabled = !isActionBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticWarningAmber),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("btn_admin_grant_trial_7d_inspected")
                ) {
                    Text("تجربة Pro Max (7 أيام)", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                Button(
                    onClick = { onQuickActivate(SubscriptionTier.ENTERPRISE, 12) },
                    enabled = !isActionBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("تفعيل Pro Max (12م)", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                Button(
                    onClick = { onQuickActivate(SubscriptionTier.PRO, 12) },
                    enabled = !isActionBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD700)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("تفعيل Pro (12م)", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = {
                        val extendTier = if (result.cloudTier.isPaidTier) result.cloudTier else SubscriptionTier.ENTERPRISE
                        onQuickActivate(extendTier, 3)
                    },
                    enabled = !isActionBusy,
                    border = BorderStroke(1.dp, SemanticIncomeGreen),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("تمديد +3 شهور", color = SemanticIncomeGreen, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = onRequestResetDevice,
                    enabled = !isActionBusy,
                    border = BorderStroke(1.dp, SemanticWarningAmber),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("btn_admin_reset_device_inspected")
                ) {
                    Text("فك ارتباط الجهاز", color = SemanticWarningAmber, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                val nextMax = if (result.maxDevices >= 2) 1 else 2
                OutlinedButton(
                    onClick = { onRequestSetMaxDevices(nextMax) },
                    enabled = !isActionBusy,
                    border = BorderStroke(1.dp, BrandCyanPrimary),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("btn_admin_toggle_max_devices_inspected")
                ) {
                    Text(
                        text = if (nextMax == 2) "السماح بجهازين (2)" else "إرجاع لجهاز واحد (1)",
                        color = BrandCyanPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                }
                OutlinedButton(
                    onClick = onPrefillRemotePairing,
                    enabled = !isActionBusy,
                    border = BorderStroke(1.dp, Color(0xFFFFD700)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("btn_admin_prefill_remote_inspected")
                ) {
                    Text("تفعيل عن بُعد", color = Color(0xFFFFD700), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = onRequestSuspend,
                    enabled = !isActionBusy,
                    border = BorderStroke(1.dp, SemanticExpenseRed),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("إيقاف (FREE)", color = SemanticExpenseRed, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun AdminSubscriberListCard(
    subscriber: AdminSubscriberRecord,
    isBusy: Boolean,
    onInspect: () -> Unit,
    onExtend3Months: () -> Unit,
    onSuspend: () -> Unit,
    onResetDevice: () -> Unit,
    onToggleMaxDevices: (Int) -> Unit,
    onPrefillRemotePairing: () -> Unit
) {
    val accent = when {
        !subscriber.isCurrentlyValid -> Color.Gray
        subscriber.tier == SubscriptionTier.ENTERPRISE -> BrandCyanPrimary
        else -> Color(0xFFFFD700)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_subscriber_card_${subscriber.uid}"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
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
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val displayNetwork = subscriber.networkName.trim()
                    val displayOwner = subscriber.ownerDisplayName.ifBlank { subscriber.customerName }.trim()
                    val headline = displayNetwork.ifBlank {
                        displayOwner.ifBlank { subscriber.email.ifBlank { subscriber.uid } }
                    }
                    Text(
                        text = headline,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (displayNetwork.isNotBlank() && displayOwner.isNotBlank() && displayOwner != displayNetwork) {
                        Text(
                            text = "المالك: $displayOwner",
                            color = Color.LightGray,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (subscriber.email.isNotBlank()) {
                        Text(
                            text = subscriber.email,
                            color = BrandCyanPrimary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val badgeColor = if (subscriber.isCurrentlyValid && subscriber.isTrialAccount) SemanticWarningAmber else accent
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeColor.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, badgeColor)
                ) {
                    Text(
                        text = when {
                            !subscriber.isCurrentlyValid -> "متوقف/منتهي"
                            subscriber.isTrialAccount -> "تجريبي 7 أيام"
                            else -> subscriber.tier.shortBadgeAr
                        },
                        color = badgeColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = when {
                    !subscriber.isCurrentlyValid -> "الحالة: غير نشط"
                    subscriber.expirationEpochMs <= 0L -> "الصلاحية: دائم مدى الحياة"
                    else -> "ينتهي في: ${TransactionDateUtils.formatDateTime(subscriber.expirationEpochMs)}"
                } + " • الهاتف: ${subscriber.phoneLastPlan.ifBlank { "لم يتزامن بعد" }}",
                color = if (subscriber.isSyncedOnPhone) Color.LightGray else SemanticWarningAmber,
                fontSize = 11.sp
            )

            val listDeviceLabels = subscriber.boundDeviceIds.map { id ->
                subscriber.boundDeviceModels[id]?.takeIf { it.isNotBlank() } ?: id.take(8)
            }
            Text(
                text = "الأجهزة: ${subscriber.boundDeviceIds.size}/${subscriber.maxDevices}" +
                    if (listDeviceLabels.isNotEmpty()) " • ${listDeviceLabels.joinToString("، ")}" else " • لم يُربط بعد",
                color = BrandCyanPrimary,
                fontSize = 11.sp
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = onInspect,
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, BrandCyanPrimary),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("فحص", color = BrandCyanPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onExtend3Months,
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, SemanticIncomeGreen),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("تمديد +3م", color = SemanticIncomeGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onResetDevice,
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, SemanticWarningAmber),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("فك الجهاز", color = SemanticWarningAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                val nextMax = if (subscriber.maxDevices >= 2) 1 else 2
                OutlinedButton(
                    onClick = { onToggleMaxDevices(nextMax) },
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, BrandCyanPrimary),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text(
                        text = if (nextMax == 2) "السماح بـ2" else "إرجاع لـ1",
                        color = BrandCyanPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = onPrefillRemotePairing,
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, Color(0xFFFFD700)),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("btn_admin_prefill_remote_${subscriber.uid}")
                ) {
                    Text("تفعيل عن بُعد", color = Color(0xFFFFD700), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                if (subscriber.isCurrentlyValid) {
                    OutlinedButton(
                        onClick = onSuspend,
                        enabled = !isBusy,
                        border = BorderStroke(1.dp, SemanticExpenseRed),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("إيقاف", color = SemanticExpenseRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
