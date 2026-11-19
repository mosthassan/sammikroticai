package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.auth.PosRestockOrder
import com.example.data.auth.PosRestockOrderItem
import com.example.data.auth.TicketCategory
import com.example.data.local.entity.CardPackageEntity
import com.example.data.local.entity.TreasuryEntity
import com.example.data.wallet.VoucherTransferPaymentMode
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber

/**
 * Dialog allowing a Distributor Agent (`DISTRIBUTOR_AGENT`) to independently request
 * card batches from the Network Owner (`NETWORK_OWNER`).
 */
@Composable
internal fun AgentNewRestockOrderDialog(
    packages: List<CardPackageEntity>,
    agentName: String,
    networkName: String,
    onDismiss: () -> Unit,
    onSubmit: (items: List<PosRestockOrderItem>, note: String?) -> Unit
) {
    val effectivePackages = remember(packages) {
        if (packages.isNotEmpty()) {
            packages
        } else {
            listOf(
                CardPackageEntity(
                    id = "PKG_200",
                    name = "كرت 200",
                    durationOrQuota = "1 جيجا",
                    wholesalePriceMinor = 18000L,
                    retailPriceMinor = 20000L,
                    isActive = true
                ),
                CardPackageEntity(
                    id = "PKG_500",
                    name = "كرت 500",
                    durationOrQuota = "3 جيجا",
                    wholesalePriceMinor = 45000L,
                    retailPriceMinor = 50000L,
                    isActive = true
                ),
                CardPackageEntity(
                    id = "PKG_1000",
                    name = "كرت 1000",
                    durationOrQuota = "8 جيجا",
                    wholesalePriceMinor = 90000L,
                    retailPriceMinor = 100000L,
                    isActive = true
                )
            )
        }
    }

    val quantitiesMap = remember(effectivePackages) {
        mutableStateMapOf<String, Int>().apply {
            effectivePackages.firstOrNull()?.let { put(it.id, 50) }
        }
    }
    var orderNote by remember { mutableStateOf("") }

    val selectedItems = remember(effectivePackages, quantitiesMap.toMap()) {
        effectivePackages.mapNotNull { pkg ->
            val qty = quantitiesMap[pkg.id] ?: 0
            if (qty > 0) {
                val unitPriceYer = (pkg.wholesalePriceMinor / 100L).takeIf { it > 0L }
                    ?: (pkg.retailPriceMinor / 100L).takeIf { it > 0L }
                    ?: 200L
                PosRestockOrderItem(
                    packageId = pkg.id,
                    packageName = pkg.name,
                    unitPrice = unitPriceYer,
                    requestedQuantity = qty
                )
            } else null
        }
    }

    val estimatedTotalYer = remember(selectedItems) {
        selectedItems.sumOf { it.lineTotal }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "طلب كروت من مالك الشبكة",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MikroTikCyan.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = "المُرسِل: الوكيل $agentName  •  المستلم: مالك الشبكة ($networkName)",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MikroTikCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                effectivePackages.forEach { pkg ->
                    val qty = quantitiesMap[pkg.id] ?: 0
                    val unitPriceYer = (pkg.wholesalePriceMinor / 100L).takeIf { it > 0L }
                        ?: (pkg.retailPriceMinor / 100L).takeIf { it > 0L }
                        ?: 200L

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (qty > 0) MikroTikCyan.copy(alpha = 0.1f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        border = BorderStroke(
                            1.dp,
                            if (qty > 0) MikroTikCyan.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pkg.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "$unitPriceYer ر.ي / كرت",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedIconButton(
                                    onClick = { quantitiesMap[pkg.id] = (qty - 10).coerceAtLeast(0) },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("agent_order_dec_${pkg.id}")
                                ) {
                                    Icon(Icons.Default.Remove, contentDescription = "إنقاص 10", modifier = Modifier.size(16.dp))
                                }
                                Text(
                                    text = qty.toString(),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.widthIn(min = 34.dp)
                                )
                                OutlinedIconButton(
                                    onClick = { quantitiesMap[pkg.id] = qty + 10 },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("agent_order_inc_${pkg.id}")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "زيادة 10", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SemanticIncomeGreen.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "الإجمالي التقديري (${selectedItems.sumOf { it.requestedQuantity }} كرت):",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "$estimatedTotalYer ر.ي",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            color = SemanticIncomeGreen
                        )
                    }
                }

                OutlinedTextField(
                    value = orderNote,
                    onValueChange = { orderNote = it },
                    label = { Text("ملاحظة لمالك الشبكة (اختياري)") },
                    placeholder = { Text("مثال: نحتاج تغذية عاجلة لمحفظة الوكيل اليوم") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("agent_order_note_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(selectedItems, orderNote.trim().ifBlank { null }) },
                enabled = selectedItems.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                modifier = Modifier.testTag("agent_order_submit_btn")
            ) {
                Text("إرسال الطلب للمالك", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        }
    )
}

/**
 * Dialog allowing a Distributor Agent (`DISTRIBUTOR_AGENT`) to independently submit
 * a support message or complaint upward to the Network Owner (`NETWORK_OWNER`).
 */
@Composable
internal fun AgentNewSupportTicketDialog(
    agentName: String,
    networkName: String,
    onDismiss: () -> Unit,
    onSubmit: (category: TicketCategory, voucherCode: String?, message: String) -> Unit
) {
    var selectedCategory by remember { mutableStateOf(TicketCategory.BILLING_INQUIRY) }
    var voucherCodeInput by remember { mutableStateOf("") }
    var messageInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "إرسال رسالة / شكوى لمالك الشبكة",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SemanticWarningAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = "المُرسِل: الوكيل $agentName  •  المستلم: مالك الشبكة ($networkName)",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = SemanticWarningAmber,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "تصنيف الرسالة أو الشكوى:",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TicketCategory.entries.forEach { cat ->
                        val selected = selectedCategory == cat
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) MikroTikCyan.copy(alpha = 0.15f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            border = BorderStroke(
                                1.dp,
                                if (selected) MikroTikCyan else MaterialTheme.colorScheme.outlineVariant
                            ),
                            onClick = { selectedCategory = cat },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("agent_ticket_cat_${cat.name}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = cat.labelAr,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) MikroTikCyan else MaterialTheme.colorScheme.onSurface
                                )
                                if (selected) {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = MikroTikCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = voucherCodeInput,
                    onValueChange = { voucherCodeInput = it },
                    label = { Text("رقم كرت مرجعي (اختياري)") },
                    placeholder = { Text("مثال: 77482910") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("agent_ticket_voucher_input")
                )

                OutlinedTextField(
                    value = messageInput,
                    onValueChange = { messageInput = it },
                    label = { Text("تفاصيل الرسالة أو الشكوى") },
                    placeholder = { Text("اكتب رسالتك أو تفاصيل المشكلة لإدارة الشبكة...") },
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("agent_ticket_message_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSubmit(
                        selectedCategory,
                        voucherCodeInput.trim().ifBlank { null },
                        messageInput.trim()
                    )
                },
                enabled = messageInput.trim().isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                modifier = Modifier.testTag("agent_ticket_submit_btn")
            ) {
                Text("إرسال لمالك الشبكة", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        }
    )
}

/**
 * Quick Action Dialog for the Network Owner (`NETWORK_OWNER`) to directly top up a requesting
 * Distributor Agent's digital wallet from the Owner's cloud voucher inventory.
 */
@Composable
internal fun OwnerDirectAgentWalletTopUpDialog(
    order: PosRestockOrder,
    treasuries: List<TreasuryEntity>,
    isSubmitting: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onConfirmTopUp: (paymentMode: VoucherTransferPaymentMode, treasuryId: String) -> Unit
) {
    var paymentMode by remember { mutableStateOf(VoucherTransferPaymentMode.CREDIT) }
    var selectedTreasuryId by remember(treasuries) {
        mutableStateOf(treasuries.firstOrNull()?.id ?: "TR_MAIN_YER")
    }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "تغذية محفظة الوكيل مباشرة",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "الوكيل: ${order.partyName} • طلب #${order.orderId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MikroTikCyan,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "الكروت المطلوبة للتغذية السحابية:",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        order.items.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${item.requestedQuantity} × ${item.packageName}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${item.lineTotal} ر.ي",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MikroTikCyan
                                )
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "الإجمالي (${order.totalRequestedCards} كرت):",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${order.estimatedTotal} ر.ي",
                                style = MaterialTheme.typography.labelLarge,
                                fontFamily = FontFamily.Monospace,
                                color = SemanticIncomeGreen,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }

                Text(
                    text = "نوع العملية المحاسبية:",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = paymentMode == VoucherTransferPaymentMode.CREDIT,
                        onClick = { paymentMode = VoucherTransferPaymentMode.CREDIT },
                        label = { Text("آجل / دين (CREDIT)", fontSize = 11.sp) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("owner_topup_mode_credit")
                    )
                    FilterChip(
                        selected = paymentMode == VoucherTransferPaymentMode.CASH,
                        onClick = { paymentMode = VoucherTransferPaymentMode.CASH },
                        label = { Text("نقداً (CASH)", fontSize = 11.sp) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("owner_topup_mode_cash")
                    )
                }

                if (paymentMode == VoucherTransferPaymentMode.CASH && treasuries.isNotEmpty()) {
                    Text(
                        text = "الصندوق المستلم للنقد:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        treasuries.take(3).forEach { treasury ->
                            FilterChip(
                                selected = selectedTreasuryId == treasury.id,
                                onClick = { selectedTreasuryId = treasury.id },
                                label = { Text(treasury.name, fontSize = 11.sp) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = SemanticExpenseRed.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorMessage,
                            modifier = Modifier.padding(8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = SemanticExpenseRed
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmTopUp(paymentMode, selectedTreasuryId) },
                enabled = !isSubmitting,
                colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                modifier = Modifier.testTag("owner_topup_confirm_btn")
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.Black
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text("تأكيد التغذية وإتمام الطلب", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting
            ) {
                Text("إلغاء")
            }
        }
    )
}
