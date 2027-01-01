package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreditScore
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.CurrencyCode
import com.example.core.model.Money
import com.example.data.auth.AppUserRole
import com.example.data.wallet.VoucherTransferPaymentMode
import com.example.data.wallet.VoucherTransferRecord
import com.example.data.wallet.WalletCategorySummary
import com.example.data.wallet.WalletHolderRole
import com.example.data.wallet.WalletVoucherStatus
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.viewmodel.AppViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class RecipientOption(
    val holderId: String,
    val holderName: String,
    val holderRole: WalletHolderRole,
    val partyId: String? = null,
    val badge: String = ""
)

/**
 * Hierarchical Voucher Distribution Screen (`تغذية محافظ الوكلاء ونقاط البيع`):
 * - Admin (`ADMIN`) -> Agent (`AGENT`) or POS (`POS`)
 * - Agent (`AGENT`) -> POS (`POS`)
 * Transfers ownership of `AVAILABLE` vouchers via `Firestore WriteBatch`, records `voucher_transfers`,
 * and links the transaction to the IFRS accounting ledger (CASH or CREDIT).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DistributeVouchersScreen(
    viewModel: AppViewModel,
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val activeRole by viewModel.activeRole.collectAsState()
    val walletVouchers by viewModel.walletVouchers.collectAsState()
    val voucherTransfers by viewModel.voucherTransfers.collectAsState()
    val accessCodes by viewModel.accessCodes.collectAsState()
    val allParties by viewModel.allParties.collectAsState()

    val currentUser by viewModel.currentUser.collectAsState()
    val senderHolderId = remember(activeRole, currentUser) {
        viewModel.resolveCurrentWalletHolderId()
    }
    val senderHolderName = remember(activeRole, currentUser) {
        viewModel.resolveCurrentWalletHolderName()
    }

    // Double-protection UI filter: ensure Distributor Agents NEVER see other agents' or owner->other-POS transfers
    val scopedVoucherTransfers = remember(voucherTransfers, activeRole, currentUser, senderHolderId) {
        val agentIds = setOfNotNull(
            senderHolderId.takeIf { it.isNotBlank() && it != "ADMIN" },
            currentUser?.agentId?.takeIf { it.isNotBlank() },
            currentUser?.accessCode?.takeIf { it.isNotBlank() }
        )
        voucherTransfers.filter { record ->
            record.isVisibleToRole(
                role = activeRole,
                currentAgentIds = agentIds,
                currentUid = currentUser?.uid,
                boundPartyId = currentUser?.boundPartyId
            )
        }
    }

    LaunchedEffect(currentUser?.networkId, senderHolderId) {
        viewModel.startSmartWalletRealtimeSync()
    }

    if (onNavigateBack != null) {
        BackHandler { onNavigateBack() }
    }

    // Categories available in the current sender's wallet
    val senderCategories: List<WalletCategorySummary> = remember(walletVouchers, senderHolderId) {
        walletVouchers
            .filter { it.holderId == senderHolderId }
            .groupBy { it.profileName }
            .map { (profileName, list) ->
                val sample = list.first()
                WalletCategorySummary(
                    profileName = profileName,
                    packageId = sample.packageId,
                    price = sample.price,
                    priceMinor = sample.priceMinor,
                    availableCount = list.count { it.status == WalletVoucherStatus.AVAILABLE },
                    soldCount = list.count { it.status == WalletVoucherStatus.SOLD }
                )
            }
            .sortedBy { it.price }
    }

    // Recipient options (Agents & POS — strictly keyed by financial partyId for POS)
    val recipientOptions: List<RecipientOption> = remember(activeRole, accessCodes, allParties) {
        buildList {
            if (activeRole == AppUserRole.NETWORK_OWNER) {
                // Agents from accessCodes
                accessCodes
                    .filter { it.role == AppUserRole.DISTRIBUTOR_AGENT && it.isActive }
                    .forEach { agentCode ->
                        val hId = agentCode.agentId?.takeIf { it.isNotBlank() } ?: agentCode.code
                        add(
                            RecipientOption(
                                holderId = hId,
                                holderName = agentCode.agentName.ifBlank { "وكيل ${agentCode.code}" },
                                holderRole = WalletHolderRole.AGENT,
                                partyId = agentCode.partyId,
                                badge = "وكيل (${agentCode.code})"
                            )
                        )
                    }
            }

            val seenPosPartyIds = mutableSetOf<String>()

            // POS from accessCodes: always resolve to canonical financial partyId (never fallback to POS-XXXXXX)
            accessCodes
                .filter { it.role == AppUserRole.POS_MERCHANT && it.isActive }
                .forEach { posCode ->
                    val matchedParty = allParties.firstOrNull { p ->
                        (!posCode.partyId.isNullOrBlank() && p.id == posCode.partyId) ||
                            (posCode.partyName.isNotBlank() && p.name.trim().equals(posCode.partyName.trim(), ignoreCase = true))
                    }
                    val resolvedPartyId = posCode.partyId?.takeIf { it.isNotBlank() } ?: matchedParty?.id
                    if (!resolvedPartyId.isNullOrBlank() && seenPosPartyIds.add(resolvedPartyId)) {
                        add(
                            RecipientOption(
                                holderId = resolvedPartyId,
                                holderName = posCode.partyName.ifBlank { matchedParty?.name.orEmpty().ifBlank { "نقطة بيع ${posCode.code}" } },
                                holderRole = WalletHolderRole.POS,
                                partyId = resolvedPartyId,
                                badge = "نقطة بيع (${posCode.code})"
                            )
                        )
                    }
                }

            // Customer parties not already added via accessCodes
            allParties
                .filter { it.isCustomer && it.isActive && it.id !in seenPosPartyIds }
                .forEach { party ->
                    seenPosPartyIds.add(party.id)
                    add(
                        RecipientOption(
                            holderId = party.id,
                            holderName = party.name,
                            holderRole = WalletHolderRole.POS,
                            partyId = party.id,
                            badge = "طرف مالي / نقطة بيع"
                        )
                    )
                }
        }
    }

    var selectedTargetRoleFilter by rememberSaveable {
        mutableStateOf(
            if (activeRole == AppUserRole.NETWORK_OWNER) WalletHolderRole.AGENT else WalletHolderRole.POS
        )
    }

    val filteredRecipients = remember(recipientOptions, selectedTargetRoleFilter, activeRole) {
        if (activeRole != AppUserRole.NETWORK_OWNER) {
            recipientOptions.filter { it.holderRole == WalletHolderRole.POS }
        } else {
            val byRole = recipientOptions.filter { it.holderRole == selectedTargetRoleFilter }
            byRole.ifEmpty { recipientOptions }
        }
    }

    var selectedRecipientId by rememberSaveable { mutableStateOf("") }
    var selectedProfileName by rememberSaveable { mutableStateOf("") }
    var quantityText by rememberSaveable { mutableStateOf("10") }
    var paymentMode by rememberSaveable { mutableStateOf(VoucherTransferPaymentMode.CREDIT) }
    var isSubmitting by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var errorBanner by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(filteredRecipients) {
        if (selectedRecipientId.isBlank() || filteredRecipients.none { it.holderId == selectedRecipientId }) {
            selectedRecipientId = filteredRecipients.firstOrNull()?.holderId.orEmpty()
        }
    }

    LaunchedEffect(senderCategories) {
        if (selectedProfileName.isBlank() || senderCategories.none { it.profileName == selectedProfileName }) {
            selectedProfileName = senderCategories.firstOrNull { it.availableCount > 0 }?.profileName
                ?: senderCategories.firstOrNull()?.profileName.orEmpty()
        }
    }

    val selectedCategory = remember(senderCategories, selectedProfileName) {
        senderCategories.firstOrNull { it.profileName == selectedProfileName }
    }
    val selectedRecipient = remember(recipientOptions, selectedRecipientId) {
        recipientOptions.firstOrNull { it.holderId == selectedRecipientId }
    }

    val requestedQty = quantityText.toIntOrNull() ?: 0
    val totalAmountMinor = (selectedCategory?.priceMinor ?: 0L) * requestedQty

    Scaffold(
        containerColor = CyberDarkCanvas,
        topBar = {
            if (onNavigateBack != null) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "تغذية محافظ الوكلاء ونقاط البيع",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = TextPrimaryDark
                            )
                            Text(
                                text = "المرسل: $senderHolderName",
                                style = MaterialTheme.typography.labelSmall,
                                color = BrandCyanPrimary
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("distribute_vouchers_back_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", tint = TextPrimaryDark)
                        }
                    },
                    actions = {
                        IconButton(onClick = { viewModel.startSmartWalletRealtimeSync() }) {
                            Icon(Icons.Default.Sync, contentDescription = "تحديث", tint = BrandCyanPrimary)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = CyberDarkSurface)
                )
            }
        },
        modifier = modifier
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp),
            contentPadding = PaddingValues(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Sender Available Categories Summary Card
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = BrandCyanPrimary)
                            Text(
                                text = "رصيدك المتاح حالياً للتوزيع حسب الفئة",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = TextPrimaryDark
                            )
                        }

                        if (senderCategories.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SemanticWarningAmber.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "لا توجد كروت متاحة حالياً في محفظتك. قم بتغذية الخزينة أولاً.",
                                    color = SemanticWarningAmber,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                senderCategories.forEach { cat ->
                                    val isSelected = selectedProfileName == cat.profileName
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isSelected) BrandCyanPrimary.copy(alpha = 0.18f) else CyberDarkSurface,
                                        border = BorderStroke(
                                            1.2.dp,
                                            if (isSelected) BrandCyanPrimary else CyberBorder
                                        ),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                selectedProfileName = cat.profileName
                                                errorBanner = null
                                            }
                                            .testTag("dist_cat_chip_${cat.profileName}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = cat.profileName,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = TextPrimaryDark,
                                                fontSize = 13.sp
                                            )
                                            Text(
                                                text = "${cat.price} ر.ي",
                                                color = BrandCyanPrimary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "متاح: ${cat.availableCount} كرت",
                                                color = if (cat.availableCount > 0) SemanticIncomeGreen else SemanticExpenseRed,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 11.5.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Distribution Form (Recipient + Quantity + Payment Mode CASH/CREDIT)
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "بيانات التحويل وتغذية المحفظة",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimaryDark
                        )

                        // If Owner, allow switching between Agents and POS
                        if (activeRole == AppUserRole.NETWORK_OWNER) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = selectedTargetRoleFilter == WalletHolderRole.AGENT,
                                    onClick = {
                                        selectedTargetRoleFilter = WalletHolderRole.AGENT
                                        errorBanner = null
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.LocalShipping, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = { Text("محافظ الوكلاء الميدانيين") },
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = selectedTargetRoleFilter == WalletHolderRole.POS,
                                    onClick = {
                                        selectedTargetRoleFilter = WalletHolderRole.POS
                                        errorBanner = null
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Storefront, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = { Text("محافظ نقاط البيع") },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        // Recipient Selection Chips
                        Text(
                            text = "اختر المستلم:",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondaryDark,
                            fontWeight = FontWeight.Bold
                        )

                        if (filteredRecipients.isEmpty()) {
                            Text(
                                text = "لا يوجد وكلاء أو نقاط بيع مضافة حالياً. أضف وكيلاً أو نقطة بيع من شاشة الفريق أو العملاء.",
                                color = SemanticWarningAmber,
                                fontSize = 12.sp
                            )
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                filteredRecipients.forEach { rec ->
                                    val isSelected = selectedRecipientId == rec.holderId
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = {
                                            selectedRecipientId = rec.holderId
                                            errorBanner = null
                                        },
                                        label = {
                                            Text(
                                                text = "${rec.holderName} • ${rec.badge}",
                                                fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium
                                            )
                                        },
                                        modifier = Modifier.testTag("dist_recipient_chip_${rec.holderId}")
                                    )
                                }
                            }
                        }

                        // Quantity Input + Quick Quantity Buttons
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = quantityText,
                                onValueChange = {
                                    quantityText = it.filter { ch -> ch.isDigit() }
                                    errorBanner = null
                                },
                                label = { Text("الكمية المطلوبة (عدد الكروت)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = BrandCyanPrimary,
                                    unfocusedBorderColor = CyberBorder,
                                    focusedTextColor = TextPrimaryDark,
                                    unfocusedTextColor = TextPrimaryDark
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("distribute_quantity_input")
                            )

                            listOf(10, 25, 50, 100).forEach { presetQty ->
                                FilterChip(
                                    selected = quantityText == presetQty.toString(),
                                    onClick = { quantityText = presetQty.toString() },
                                    label = { Text("$presetQty") }
                                )
                            }
                        }

                        // Operation Type: CASH vs CREDIT
                        Text(
                            text = "نوع العملية المحاسبية:",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondaryDark,
                            fontWeight = FontWeight.Bold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val isCredit = paymentMode == VoucherTransferPaymentMode.CREDIT
                            val isCash = paymentMode == VoucherTransferPaymentMode.CASH

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isCredit) SemanticWarningAmber.copy(alpha = 0.18f) else CyberDarkSurface,
                                border = BorderStroke(
                                    1.2.dp,
                                    if (isCredit) SemanticWarningAmber else CyberBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { paymentMode = VoucherTransferPaymentMode.CREDIT }
                                    .testTag("dist_payment_mode_credit")
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        Icons.Default.CreditScore,
                                        contentDescription = null,
                                        tint = if (isCredit) SemanticWarningAmber else TextSecondaryDark,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "آجل / دين (CREDIT)",
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (isCredit) SemanticWarningAmber else TextSecondaryDark,
                                        fontSize = 12.5.sp
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isCash) SemanticIncomeGreen.copy(alpha = 0.18f) else CyberDarkSurface,
                                border = BorderStroke(
                                    1.2.dp,
                                    if (isCash) SemanticIncomeGreen else CyberBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { paymentMode = VoucherTransferPaymentMode.CASH }
                                    .testTag("dist_payment_mode_cash")
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        Icons.Default.Payments,
                                        contentDescription = null,
                                        tint = if (isCash) SemanticIncomeGreen else TextSecondaryDark,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "نقداً (CASH)",
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (isCash) SemanticIncomeGreen else TextSecondaryDark,
                                        fontSize = 12.5.sp
                                    )
                                }
                            }
                        }

                        // Total Amount Summary Row
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = CyberDarkSurface,
                            border = BorderStroke(1.dp, CyberBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "إجمالي قيمة الدفعة المحولة:",
                                    color = TextSecondaryDark,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = Money(totalAmountMinor, CurrencyCode.FUNCTIONAL).format(),
                                    color = BrandCyanPrimary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp
                                )
                            }
                        }

                        if (!errorBanner.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SemanticExpenseRed.copy(alpha = 0.15f),
                                border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = SemanticExpenseRed)
                                    Text(errorBanner.orEmpty(), color = SemanticExpenseRed, fontSize = 12.sp)
                                }
                            }
                        }

                        if (!statusBanner.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SemanticIncomeGreen.copy(alpha = 0.15f),
                                border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = SemanticIncomeGreen)
                                    Text(statusBanner.orEmpty(), color = SemanticIncomeGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Button(
                            onClick = {
                                val cat = selectedCategory
                                val rec = selectedRecipient
                                if (cat == null) {
                                    errorBanner = "يرجى اختيار فئة الكروت المراد تحويلها"
                                    return@Button
                                }
                                if (rec == null) {
                                    errorBanner = "يرجى اختيار المستلم (الوكيل أو نقطة البيع)"
                                    return@Button
                                }
                                if (requestedQty <= 0) {
                                    errorBanner = "يرجى إدخال كمية صحيحة أكبر من صفر"
                                    return@Button
                                }
                                errorBanner = null
                                statusBanner = null
                                isSubmitting = true
                                viewModel.distributeVouchersToHolder(
                                    toHolderId = rec.holderId,
                                    toHolderName = rec.holderName,
                                    toHolderRole = rec.holderRole,
                                    partyId = rec.partyId,
                                    packageId = cat.packageId,
                                    profileName = cat.profileName,
                                    unitPrice = cat.price,
                                    quantity = requestedQty,
                                    paymentMode = paymentMode,
                                    onSuccess = { record ->
                                        isSubmitting = false
                                        statusBanner = "✅ تم نقل ملكية ${record.quantity} كرت (${record.profileName}) إلى محفظة (${record.toHolderName}) بنجاح"
                                    },
                                    onError = { err ->
                                        isSubmitting = false
                                        errorBanner = err
                                    }
                                )
                            },
                            enabled = !isSubmitting && selectedCategory != null && selectedRecipient != null,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BrandCyanPrimary,
                                contentColor = Color(0xFF03252E)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("distribute_confirm_submit_btn")
                        ) {
                            if (isSubmitting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = Color(0xFF03252E),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("جاري نقل ملكية الكروت سحابياً...", fontWeight = FontWeight.ExtraBold)
                            } else {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "تأكيد تحويل الكروت وتغذية المحفظة",
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 14.5.sp
                                )
                            }
                        }
                    }
                }
            }

            // 3. Recent Transfers History (`voucher_transfers`)
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Icon(Icons.Default.History, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(18.dp))
                    Text(
                        text = "سجل التحويلات السحابية (${scopedVoucherTransfers.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark
                    )
                }
            }

            if (scopedVoucherTransfers.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CyberDarkCardElevated,
                        border = BorderStroke(1.dp, CyberBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "لا توجد عمليات تحويل مسجلة لك بعد.",
                            color = TextSecondaryDark,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                itemsIndexed(
                    items = scopedVoucherTransfers.take(25),
                    key = { index, item -> safeLazyKey(item.transferId, index) }
                ) { _, transfer ->
                    VoucherTransferHistoryCard(transfer = transfer)
                }
            }
        }
    }
}

@Composable
private fun VoucherTransferHistoryCard(transfer: VoucherTransferRecord) {
    val dateFormat = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()) }
    val isCash = transfer.paymentMode == VoucherTransferPaymentMode.CASH
    val badgeColor = if (isCash) SemanticIncomeGreen else SemanticWarningAmber

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, CyberBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "${transfer.quantity} كرت (${transfer.profileName}) ⬅ ${transfer.toHolderName}",
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimaryDark,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "من: ${transfer.fromHolderName} • ${dateFormat.format(Date(transfer.createdAt))}",
                    color = TextSecondaryDark,
                    fontSize = 11.sp
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = Money(transfer.totalAmountMinor, CurrencyCode.FUNCTIONAL).format(),
                    color = BrandCyanPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.sp
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = transfer.paymentMode.labelAr,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}
