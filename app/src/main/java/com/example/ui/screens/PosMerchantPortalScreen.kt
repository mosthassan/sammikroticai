package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ledger.AccountConstants
import com.example.core.model.CurrencyCode
import com.example.core.model.Money
import com.example.core.time.AppClock
import com.example.data.auth.AccessCodeEntry
import com.example.data.auth.AppUserRole
import com.example.data.auth.DocumentVerificationRecord
import com.example.data.auth.DocumentVerificationStatus
import com.example.data.auth.LinkedPosNetwork
import com.example.data.auth.PosOrderMessage
import com.example.data.auth.PosPortalDocumentDto
import com.example.data.auth.PosPortalDocumentItemDto
import com.example.data.auth.PosRestockOrder
import com.example.data.auth.PosRestockOrderItem
import com.example.data.auth.PosSupportTicket
import com.example.data.auth.RestockOrderStatus
import com.example.data.auth.TicketCategory
import com.example.data.auth.TicketStatus
import com.example.data.local.entity.CardPackageEntity
import com.example.data.local.entity.DocumentEntity
import com.example.data.local.entity.DocumentItemEntity
import com.example.data.local.entity.PartyEntity
import com.example.data.notifications.AppNotification
import com.example.domain.usecase.StatementItem
import com.example.domain.usecase.StatementOfAccountReport
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TopBarThemePickerButton
import com.example.ui.viewmodel.AppViewModel
import com.example.util.PdfDocumentGenerator
import com.example.util.WhatsAppDispatcher
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

enum class PosStatementQuickFilter(val labelAr: String, val tag: String) {
    ALL("الكل", "pos_filter_all"),
    SALES_INVOICES("فواتير الكروت", "pos_filter_invoices"),
    RECEIPT_VOUCHERS("سندات القبض والتسديد", "pos_filter_receipts"),
    THIS_MONTH("هذا الشهر", "pos_filter_this_month")
}

/**
 * Complete Read-Only POS Merchant Digital Transparency Portal (`بوابة الشفافية الرقمية لنقطة البيع`).
 * Bound exclusively to the authenticated POS merchant's `boundPartyId` and `networkId`.
 * Features:
 * 1. Top 3 Executive Summary Cards (`إجمالي الفواتير والمسحوبات`, `إجمالي المبالغ المسددة`, `الرصيد المتبقي (المديونية الحالية)`).
 * 2. Quick Filter Chips (`[الكل]`, `[فواتير الكروت]`, `[سندات القبض والتسديد]`, `[هذا الشهر]`).
 * 3. One-Click Official PDF Statement Export (`كشف حساب نقطة بيع معتمد`).
 * 4. Digital Handshake: Mutual Invoice & Receipt Verification (`التأكيد الرقمي المتبادل`) — metadata-only layer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PosMerchantPortalScreen(
    viewModel: AppViewModel,
    onSwitchOrLogoutRole: () -> Unit
) {
    val context = LocalContext.current
    val session by viewModel.currentUser.collectAsStateWithLifecycle()
    val allParties by viewModel.allParties.collectAsStateWithLifecycle()
    val allDocuments by viewModel.allDocuments.collectAsStateWithLifecycle()
    val allPackages by viewModel.allPackages.collectAsStateWithLifecycle()
    val report by viewModel.currentPartyStatement.collectAsStateWithLifecycle()
    val verificationsMap by viewModel.documentVerifications.collectAsStateWithLifecycle()
    val allRestockOrders by viewModel.posRestockOrders.collectAsStateWithLifecycle()
    val allSupportTickets by viewModel.posSupportTickets.collectAsStateWithLifecycle()
    val linkedPosNetworks by viewModel.linkedPosNetworks.collectAsStateWithLifecycle()
    val cloudPortalSnapshot by viewModel.cloudPortalSnapshot.collectAsStateWithLifecycle()
    val isLoadingPortalArchive by viewModel.isLoadingPortalArchive.collectAsStateWithLifecycle()
    val isLinkingPosNetwork by viewModel.isLinkingPosNetwork.collectAsStateWithLifecycle()
    val networkConfig by viewModel.networkRepository.config.collectAsStateWithLifecycle()
    val currentThemeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val notifications by viewModel.notifications.collectAsStateWithLifecycle()
    val unreadNotificationsCount by viewModel.unreadNotificationsCount.collectAsStateWithLifecycle()

    val currentNetworkId = session?.networkId?.takeIf { it.isNotBlank() } ?: "DEFAULT_ORG"
    val boundPartyId = session?.boundPartyId.orEmpty()
    val boundPartyName = session?.boundPartyName ?: session?.displayName ?: "نقطة بيع"
    val networkName = remember(session, networkConfig, cloudPortalSnapshot) {
        session?.networkName?.takeIf { it.isNotBlank() }
            ?: cloudPortalSnapshot?.networkName?.takeIf { it.isNotBlank() }
            ?: viewModel.resolveCurrentNetworkName()
    }

    val partyEntity = remember(allParties, boundPartyId, boundPartyName) {
        allParties.firstOrNull { it.id == boundPartyId } ?: PartyEntity(
            id = boundPartyId.ifBlank { "POS_BOUND" },
            name = boundPartyName,
            phone = "",
            isCustomer = true
        )
    }

    val myOrders = remember(allRestockOrders, boundPartyId, currentNetworkId) {
        allRestockOrders.filter { order ->
            (boundPartyId.isBlank() || order.partyId == boundPartyId) &&
                (currentNetworkId == "DEFAULT_ORG" || order.networkId == currentNetworkId)
        }
    }

    val myTickets = remember(allSupportTickets, boundPartyId, currentNetworkId) {
        allSupportTickets.filter { ticket ->
            (boundPartyId.isBlank() || ticket.partyId == boundPartyId) &&
                (currentNetworkId == "DEFAULT_ORG" || ticket.networkId == currentNetworkId)
        }
    }

    LaunchedEffect(currentNetworkId, boundPartyId) {
        if (boundPartyId.isNotBlank()) {
            viewModel.loadStatementOfAccount(
                partyId = boundPartyId,
                controlAccountCode = AccountConstants.ACCOUNTS_RECEIVABLE,
                startEpoch = null,
                endEpoch = null
            )
            viewModel.syncPartyVerificationsWithCloud(boundPartyId)
            viewModel.syncPosOrdersAndTicketsWithCloud(boundPartyId)
            viewModel.startSmartWalletRealtimeSync()
        }
    }

    DisposableEffect(currentNetworkId, boundPartyId) {
        if (boundPartyId.isNotBlank()) {
            viewModel.startPosPortalSnapshotRealtimeSync()
        }
        onDispose {
            viewModel.stopPosPortalSnapshotRealtimeSync()
        }
    }

    val partyDocuments = remember(allDocuments, boundPartyId, cloudPortalSnapshot, currentNetworkId) {
        val localDocs = if (boundPartyId.isBlank()) {
            emptyList()
        } else {
            allDocuments.filter { it.partyId == boundPartyId && it.status == "POSTED" }
        }
        if (localDocs.isNotEmpty()) {
            localDocs.sortedByDescending { it.dateEpochDay }
        } else {
            cloudPortalSnapshot
                ?.takeIf { it.partyId == boundPartyId && (currentNetworkId == "DEFAULT_ORG" || it.networkId == currentNetworkId) }
                ?.documents
                ?.map { dto ->
                    DocumentEntity(
                        id = dto.docId,
                        type = dto.docType,
                        fiscalYear = 2025,
                        docNumber = dto.docNumber,
                        partyId = boundPartyId,
                        dateEpochDay = dto.docDateEpochDay,
                        currency = dto.currency,
                        exchangeRateMicros = dto.exchangeRateMicros,
                        totalMinor = dto.totalOrigMinor,
                        totalBaseMinor = dto.totalBaseMinor,
                        status = dto.status,
                        notes = dto.memo
                    )
                }
                ?.sortedByDescending { it.dateEpochDay }
                ?: emptyList()
        }
    }

    val portalDocById = remember(cloudPortalSnapshot) {
        cloudPortalSnapshot?.documents.orEmpty().associateBy { it.docId }
    }

    val portalPackages = remember(allPackages, cloudPortalSnapshot, currentNetworkId) {
        val localActive = allPackages.filter { it.isActive }
        if (localActive.isNotEmpty()) {
            localActive
        } else {
            cloudPortalSnapshot
                ?.takeIf { currentNetworkId == "DEFAULT_ORG" || it.networkId == currentNetworkId }
                ?.packages
                ?.map { dto ->
                    CardPackageEntity(
                        id = dto.id,
                        name = dto.name,
                        durationOrQuota = "",
                        wholesalePriceMinor = dto.priceMinor,
                        retailPriceMinor = dto.priceMinor,
                        isActive = true
                    )
                }
                ?: emptyList()
        }
    }

    val totalInvoicesMinor = remember(report, partyDocuments) {
        report?.totalDebitMinor?.takeIf { it > 0L || partyDocuments.isEmpty() }
            ?: partyDocuments.filter { it.type == "SALES_INVOICE" }.sumOf { it.totalBaseMinor }
    }
    val totalReceiptsMinor = remember(report, partyDocuments) {
        report?.totalCreditMinor?.takeIf { it > 0L || partyDocuments.isEmpty() }
            ?: partyDocuments.filter { it.type == "RECEIPT_VOUCHER" }.sumOf { it.totalBaseMinor }
    }
    val closingBalanceMinor = remember(report, totalInvoicesMinor, totalReceiptsMinor) {
        report?.closingBalanceMinor ?: (totalInvoicesMinor - totalReceiptsMinor)
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var activeFilter by remember { mutableStateOf(PosStatementQuickFilter.ALL) }
    var previewPdfFile by remember { mutableStateOf<File?>(null) }

    // Multi-Network Link Dialog State
    var showLinkNetworkDialog by remember { mutableStateOf(false) }
    var linkCodeInput by remember { mutableStateOf("") }
    var linkDialogError by remember { mutableStateOf<String?>(null) }

    // Dispute Dialog State
    var disputingDocId by remember { mutableStateOf<String?>(null) }
    var disputingDocLabel by remember { mutableStateOf("") }
    var disputeNoteInput by remember { mutableStateOf("") }

    // Phase 3: In-App Restock Order Dialog & Support Ticket Dialog States
    var showNewRestockOrderDialog by remember { mutableStateOf(false) }
    var showNewSupportTicketDialog by remember { mutableStateOf(false) }

    // Document Details & Order Reply & Notifications Dialog States
    var detailDocId by remember { mutableStateOf<String?>(null) }
    var localDetailItems by remember { mutableStateOf<List<DocumentItemEntity>>(emptyList()) }
    LaunchedEffect(detailDocId) {
        val targetId = detailDocId
        if (!targetId.isNullOrBlank()) {
            viewModel.getDocumentItems(targetId) { fetched ->
                localDetailItems = fetched
            }
        } else {
            localDetailItems = emptyList()
        }
    }
    var replyingOrder by remember { mutableStateOf<PosRestockOrder?>(null) }
    var orderReplyInput by remember { mutableStateOf("") }
    var showPosNotificationsDialog by remember { mutableStateOf(false) }

    val curr = CurrencyCode.FUNCTIONAL
    val currentMonthStartEpochDay = remember {
        val today = runCatching { AppClock.todayLocalDate() }.getOrElse { LocalDate.now() }
        today.withDayOfMonth(1).toEpochDay()
    }

    // Filtered Statement Items
    val filteredStatementItems = remember(report, activeFilter, currentMonthStartEpochDay) {
        val itemsList = report?.items.orEmpty()
        itemsList.filter { item ->
            val isInvoice = item.docType.equals("SALES_INVOICE", ignoreCase = true) ||
                item.docType.contains("INVOICE", ignoreCase = true) ||
                (item.baseDebitMinor > 0L && item.baseCreditMinor == 0L)
            val isReceipt = item.docType.equals("RECEIPT_VOUCHER", ignoreCase = true) ||
                item.docType.contains("RECEIPT", ignoreCase = true) ||
                (item.baseCreditMinor > 0L && item.baseDebitMinor == 0L)

            when (activeFilter) {
                PosStatementQuickFilter.ALL -> true
                PosStatementQuickFilter.SALES_INVOICES -> isInvoice
                PosStatementQuickFilter.RECEIPT_VOUCHERS -> isReceipt
                PosStatementQuickFilter.THIS_MONTH -> item.entryDateEpochDay >= currentMonthStartEpochDay
            }
        }
    }

    // Filtered Documents for Tab 1
    val filteredPartyDocuments = remember(partyDocuments, activeFilter, currentMonthStartEpochDay) {
        partyDocuments.filter { doc ->
            when (activeFilter) {
                PosStatementQuickFilter.ALL -> true
                PosStatementQuickFilter.SALES_INVOICES -> doc.type == "SALES_INVOICE"
                PosStatementQuickFilter.RECEIPT_VOUCHERS -> doc.type == "RECEIPT_VOUCHER"
                PosStatementQuickFilter.THIS_MONTH -> doc.dateEpochDay >= currentMonthStartEpochDay
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Storefront,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f, fill = false)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = partyEntity.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MikroTikCyan.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = "قراءة فقط",
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MikroTikCyan,
                                        fontWeight = FontWeight.Bold,
                                        softWrap = false,
                                        maxLines = 1
                                    )
                                }
                            }
                            val activeCloudEmail = session?.email?.takeIf {
                                it.isNotBlank() && !it.endsWith("@sammikrotik.local")
                            }
                            Text(
                                text = if (activeCloudEmail != null) {
                                    "الحساب السحابي النشط: $activeCloudEmail • $networkName"
                                } else {
                                    "بوابة الشفافية الرقمية — $networkName (${session?.accessCode ?: "POS"})"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                actions = {
                    TopBarThemePickerButton(
                        currentMode = currentThemeMode,
                        onSelectMode = { viewModel.setThemeMode(it) }
                    )
                    IconButton(
                        onClick = { showPosNotificationsDialog = true },
                        modifier = Modifier.testTag("pos_portal_notifications_btn")
                    ) {
                        BadgedBox(
                            badge = {
                                if (unreadNotificationsCount > 0) {
                                    Badge {
                                        Text(
                                            text = unreadNotificationsCount.coerceAtMost(99).toString(),
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                            }
                        ) {
                            Icon(
                                Icons.Default.Notifications,
                                contentDescription = "الإشعارات والردود",
                                tint = if (unreadNotificationsCount > 0) SemanticWarningAmber else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            if (boundPartyId.isNotBlank()) {
                                viewModel.syncPartyVerificationsWithCloud(boundPartyId)
                                viewModel.syncPosOrdersAndTicketsWithCloud(boundPartyId)
                                viewModel.loadStatementOfAccount(
                                    partyId = boundPartyId,
                                    controlAccountCode = AccountConstants.ACCOUNTS_RECEIVABLE,
                                    startEpoch = null,
                                    endEpoch = null
                                )
                            }
                        },
                        modifier = Modifier.testTag("pos_portal_refresh_btn")
                    ) {
                        Icon(
                            Icons.Default.Sync,
                            contentDescription = "تحديث كشف الحساب والتأكيدات",
                            tint = MikroTikCyan
                        )
                    }
                    OutlinedButton(
                        onClick = onSwitchOrLogoutRole,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .testTag("pos_portal_switch_role_btn"),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ExitToApp,
                            contentDescription = "تبديل الحساب أو تسجيل الخروج",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "خروج",
                            style = MaterialTheme.typography.labelMedium,
                            softWrap = false,
                            maxLines = 1
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // =========================================================================
            // 0. MULTI-NETWORK POS SWITCHER & QUICK LINK BAR
            // =========================================================================
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .testTag("pos_network_switcher_bar"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                linkedPosNetworks.forEach { link ->
                    val isSelected = link.networkId == currentNetworkId && boundPartyId == link.partyId
                    FilterChip(
                        selected = isSelected,
                        onClick = { viewModel.switchPosNetwork(link) },
                        label = {
                            Text(
                                text = link.networkName.ifBlank { link.partyName },
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 12.sp
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.Wifi,
                                contentDescription = null,
                                tint = if (isSelected) SemanticIncomeGreen else MikroTikCyan,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("pos_network_chip_${link.networkId}")
                    )
                }

                FilledTonalButton(
                    onClick = {
                        linkCodeInput = ""
                        linkDialogError = null
                        showLinkNetworkDialog = true
                    },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("pos_add_network_chip")
                ) {
                    Icon(
                        Icons.Default.AddLink,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("ربط شبكة جديدة", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (linkedPosNetworks.isEmpty() || boundPartyId.isBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.2.dp, MikroTikCyan.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 520.dp)
                            .testTag("pos_empty_networks_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MikroTikCyan.copy(alpha = 0.14f),
                                modifier = Modifier.size(60.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.QrCodeScanner,
                                        contentDescription = null,
                                        tint = MikroTikCyan,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                            Text(
                                text = "مرحباً بك في بوابة الشفافية الرقمية لنقطة البيع",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "أنت مسجّل الدخول بنجاح بحساب Google (${session?.email.orEmpty()}). لم تقم بربط أي شبكة توزيع بعد. اطلب كود الشفافية (POS-XXXXXX) من مالك الشبكة أو الوكيل ثم اضغط الزر أدناه لربط الشبكة ومتابعة كشف حسابك وفواتيرك فوراً.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    linkCodeInput = ""
                                    linkDialogError = null
                                    showLinkNetworkDialog = true
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("pos_link_network_btn")
                            ) {
                                Icon(Icons.Default.AddLink, contentDescription = null, tint = Color(0xFF03252E))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "+ تفعيل / ربط شبكة جديدة بكود الشفافية (POS-XXXXXX)",
                                    color = Color(0xFF03252E),
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            } else {
            // =========================================================================
            // 1. TOP 3 EXECUTIVE SUMMARY CARDS + ONE-CLICK OFFICIAL PDF STATEMENT EXPORT
            // =========================================================================
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Card 1: إجمالي الفواتير والمسحوبات
                    ExecutiveKpiCard(
                        title = "إجمالي الفواتير والمسحوبات",
                        amountText = Money(totalInvoicesMinor, curr).format(),
                        accentColor = MikroTikCyan,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pos_kpi_total_invoices")
                    )

                    // Card 2: إجمالي المبالغ المسددة
                    ExecutiveKpiCard(
                        title = "إجمالي المبالغ المسددة",
                        amountText = Money(totalReceiptsMinor, curr).format(),
                        accentColor = SemanticIncomeGreen,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pos_kpi_total_receipts")
                    )

                    // Card 3: الرصيد المتبقي (المديونية الحالية)
                    val balanceColor = when {
                        closingBalanceMinor > 0L -> SemanticWarningAmber
                        closingBalanceMinor < 0L -> MikroTikCyan
                        else -> SemanticIncomeGreen
                    }
                    ExecutiveKpiCard(
                        title = "الرصيد المتبقي (المديونية الحالية)",
                        amountText = Money(closingBalanceMinor, curr).format(),
                        accentColor = balanceColor,
                        isHighlighted = true,
                        modifier = Modifier
                            .weight(1.1f)
                            .testTag("pos_kpi_closing_balance")
                    )
                }

                // One-Click Official PDF Statement Export Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            val effectiveReport = report ?: StatementOfAccountReport(
                                partyId = partyEntity.id,
                                partyName = partyEntity.name,
                                controlAccountCode = AccountConstants.ACCOUNTS_RECEIVABLE,
                                startDateEpochDay = null,
                                endDateEpochDay = null,
                                openingBalanceMinor = 0L,
                                totalDebitMinor = totalInvoicesMinor,
                                totalCreditMinor = totalReceiptsMinor,
                                closingBalanceMinor = closingBalanceMinor,
                                items = emptyList()
                            )
                            val file = PdfDocumentGenerator.generateAgentStatementPdf(
                                context = context,
                                report = effectiveReport,
                                party = partyEntity
                            )
                            previewPdfFile = file
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pos_portal_pdf_btn"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    ) {
                        Icon(
                            Icons.Default.PictureAsPdf,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "كشف حساب نقطة بيع معتمد (PDF)",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    FilledTonalButton(
                        onClick = {
                            val effectiveReport = report ?: StatementOfAccountReport(
                                partyId = partyEntity.id,
                                partyName = partyEntity.name,
                                controlAccountCode = AccountConstants.ACCOUNTS_RECEIVABLE,
                                startDateEpochDay = null,
                                endDateEpochDay = null,
                                openingBalanceMinor = 0L,
                                totalDebitMinor = totalInvoicesMinor,
                                totalCreditMinor = totalReceiptsMinor,
                                closingBalanceMinor = closingBalanceMinor,
                                items = emptyList()
                            )
                            val file = PdfDocumentGenerator.generateAgentStatementPdf(
                                context = context,
                                report = effectiveReport,
                                party = partyEntity
                            )
                            val supportPhone = networkConfig.supportWhatsapp.ifBlank { partyEntity.phone }
                            WhatsAppDispatcher.sendDocument(
                                context = context,
                                phoneNumber = supportPhone,
                                file = file,
                                caption = "كشف حساب نقطة بيع معتمد — ${partyEntity.name}"
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("pos_portal_share_pdf_whatsapp_btn")
                    ) {
                        Icon(
                            Icons.Default.Share,
                            contentDescription = "مشاركة PDF",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("مشاركة", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // =========================================================================
            // 2. READ-ONLY PORTAL SUB-TABS
            // =========================================================================
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.testTag("pos_tab_statement"),
                    text = { Text("كشف الحساب والمطابقة", fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal) }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.testTag("pos_tab_history"),
                    text = { Text("الفواتير والسندات (${filteredPartyDocuments.size})", fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal) }
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    modifier = Modifier.testTag("pos_tab_restock"),
                    text = {
                        val badgeCount = myOrders.count { it.status == RestockOrderStatus.PENDING || it.status == RestockOrderStatus.PREPARING } +
                            myTickets.count { it.status != TicketStatus.RESOLVED }
                        Text(
                            text = if (badgeCount > 0) "الطلبات والدعم ($badgeCount)" else "طلب كروت / دعم",
                            fontWeight = if (selectedTab == 2) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                )
                Tab(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    modifier = Modifier.testTag("pos_tab_wallet"),
                    text = {
                        Text(
                            text = "محفظة البيع واتساب ⚡",
                            fontWeight = if (selectedTab == 3) FontWeight.Bold else FontWeight.Normal,
                            color = if (selectedTab == 3) SemanticIncomeGreen else MaterialTheme.colorScheme.onSurface
                        )
                    }
                )
            }

            // =========================================================================
            // 3. DATE RANGE & TYPE QUICK FILTER CHIPS (For Tabs 0 & 1)
            // =========================================================================
            if (selectedTab == 0 || selectedTab == 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PosStatementQuickFilter.entries.forEach { filterOption ->
                        val isSelected = activeFilter == filterOption
                        FilterChip(
                            selected = isSelected,
                            onClick = { activeFilter = filterOption },
                            label = {
                                Text(
                                    text = filterOption.labelAr,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 12.sp
                                )
                            },
                            leadingIcon = if (isSelected) {
                                {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            modifier = Modifier.testTag(filterOption.tag)
                        )
                    }
                }
            }

            when (selectedTab) {
                0 -> {
                    if (filteredStatementItems.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "لا توجد حركات محاسبية مطابقة للفلتر المحدد حتى الآن.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val openingMinor = report?.openingBalanceMinor ?: 0L
                            if (openingMinor != 0L) {
                                item(key = "pos_opening_balance_banner") {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MikroTikCyan.copy(alpha = 0.12f),
                                        border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.4f)),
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
                                                text = "الرصيد الافتتاحي المرحّل لما قبل هذه الصفحة:",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MikroTikCyan
                                            )
                                            Text(
                                                text = Money(openingMinor, curr).format(),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = MikroTikCyan
                                            )
                                        }
                                    }
                                }
                            }
                            itemsIndexed(filteredStatementItems, key = { index, item -> safeLazyKey("${item.entryId}_${item.docId}", index) }) { _, item ->
                                val verification = verificationsMap[item.docId]
                                    ?: DocumentVerificationRecord(
                                        documentId = item.docId,
                                        partyId = boundPartyId,
                                        status = DocumentVerificationStatus.PENDING_POS_CONFIRMATION
                                    )

                                PosStatementVerificationCard(
                                    item = item,
                                    currency = curr,
                                    portalDoc = portalDocById[item.docId],
                                    verification = verification,
                                    onViewDetails = {
                                        detailDocId = item.docId
                                    },
                                    onConfirmClick = {
                                        viewModel.confirmDocumentReceiptByPos(
                                            documentId = item.docId,
                                            partyId = boundPartyId
                                        )
                                    },
                                    onDisputeClick = {
                                        disputingDocId = item.docId
                                        disputingDocLabel = "${formatDocTypeAr(item.docType)} #${item.docNumber}"
                                        disputeNoteInput = verification.disputeNote
                                    }
                                )
                            }
                            if (cloudPortalSnapshot?.hasMoreArchivePages == true) {
                                item(key = "pos_load_more_statement_archive") {
                                    val remaining = cloudPortalSnapshot?.remainingArchivePages ?: 0
                                    OutlinedButton(
                                        onClick = { viewModel.loadNextPosPortalArchivePage() },
                                        enabled = !isLoadingPortalArchive,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, MikroTikCyan),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                            .testTag("pos_load_older_archive_btn")
                                    ) {
                                        if (isLoadingPortalArchive) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = MikroTikCyan
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text("جاري تحميل السجل التاريخي الأقدم...")
                                        } else {
                                            Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                "تحميل الفواتير والحركات الأقدم (متبقي $remaining صفحة)",
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    if (filteredPartyDocuments.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "لا توجد فواتير أو سندات قبض مطابقة للفلتر المحدد.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            itemsIndexed(filteredPartyDocuments, key = { index, item -> safeLazyKey(item.id, index) }) { _, doc ->
                                val isReceipt = doc.type == "RECEIPT_VOUCHER"
                                val portalDoc = portalDocById[doc.id]
                                val verification = verificationsMap[doc.id]
                                    ?: DocumentVerificationRecord(
                                        documentId = doc.id,
                                        partyId = boundPartyId,
                                        status = DocumentVerificationStatus.PENDING_POS_CONFIRMATION
                                    )

                                Card(
                                    onClick = { detailDocId = doc.id },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    border = BorderStroke(
                                        1.dp,
                                        when (verification.status) {
                                            DocumentVerificationStatus.CONFIRMED_BY_POS -> SemanticIncomeGreen.copy(alpha = 0.45f)
                                            DocumentVerificationStatus.DISPUTED_BY_POS -> SemanticWarningAmber.copy(alpha = 0.55f)
                                            DocumentVerificationStatus.PENDING_POS_CONFIRMATION -> MaterialTheme.colorScheme.outlineVariant
                                        }
                                    ),
                                    modifier = Modifier.testTag("pos_doc_card_${doc.id}")
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(
                                                    if (isReceipt) Icons.Default.Payments else Icons.AutoMirrored.Filled.ReceiptLong,
                                                    contentDescription = null,
                                                    tint = if (isReceipt) SemanticIncomeGreen else MaterialTheme.colorScheme.primary
                                                )
                                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        text = if (isReceipt) "سند قبض #${doc.docNumber}" else "فاتورة مبيعات #${doc.docNumber}",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                    val itemsPreview = remember(portalDoc) {
                                                        val itemsList = portalDoc?.items.orEmpty()
                                                        if (itemsList.isNotEmpty()) {
                                                            val totalCards = itemsList.sumOf { it.quantity }
                                                            val names = itemsList.take(2).joinToString("، ") { "${it.quantity}× ${it.description}" }
                                                            val extra = if (itemsList.size > 2) " (+${itemsList.size - 2})" else ""
                                                            "الأصناف ($totalCards كرت): $names$extra"
                                                        } else {
                                                            ""
                                                        }
                                                    }
                                                    if (itemsPreview.isNotBlank()) {
                                                        Text(
                                                            text = itemsPreview,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MikroTikCyan,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    if (isReceipt && !portalDoc?.treasuryName.isNullOrBlank()) {
                                                        Text(
                                                            text = "الخزينة المستلمة: ${portalDoc?.treasuryName}",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = SemanticIncomeGreen
                                                        )
                                                    }
                                                    if (!portalDoc?.allocationNote.isNullOrBlank()) {
                                                        Text(
                                                            text = portalDoc?.allocationNote.orEmpty(),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                    if (doc.notes.isNotBlank()) {
                                                        Text(
                                                            text = doc.notes,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    Text(
                                                        text = runCatching { LocalDate.ofEpochDay(doc.dateEpochDay).toString() }.getOrDefault(""),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(
                                                    text = Money(doc.totalBaseMinor, curr).format(),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isReceipt) SemanticIncomeGreen else MaterialTheme.colorScheme.onSurface
                                                )
                                                if (!isReceipt && portalDoc != null && portalDoc.settledBaseMinor > 0L) {
                                                    val remaining = (doc.totalBaseMinor - portalDoc.settledBaseMinor).coerceAtLeast(0L)
                                                    Text(
                                                        text = if (remaining == 0L) "مسددة بالكامل" else "المتبقي: ${Money(remaining, curr).format()}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontSize = 10.sp,
                                                        color = if (remaining == 0L) SemanticIncomeGreen else SemanticWarningAmber
                                                    )
                                                }
                                                Surface(
                                                    onClick = { detailDocId = doc.id },
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = MikroTikCyan.copy(alpha = 0.14f),
                                                    modifier = Modifier.testTag("pos_doc_details_btn_${doc.id}")
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                    ) {
                                                        Icon(
                                                            Icons.Default.Visibility,
                                                            contentDescription = "عرض التفاصيل",
                                                            tint = MikroTikCyan,
                                                            modifier = Modifier.size(13.dp)
                                                        )
                                                        Text(
                                                            text = "التفاصيل",
                                                            fontSize = 10.sp,
                                                            color = MikroTikCyan,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        // Verification Status Badge & Mutual Handshake Actions
                                        PosVerificationHandshakeRow(
                                            documentId = doc.id,
                                            verification = verification,
                                            onConfirmClick = {
                                                viewModel.confirmDocumentReceiptByPos(
                                                    documentId = doc.id,
                                                    partyId = boundPartyId
                                                )
                                            },
                                            onDisputeClick = {
                                                disputingDocId = doc.id
                                                disputingDocLabel = if (isReceipt) "سند قبض #${doc.docNumber}" else "فاتورة مبيعات #${doc.docNumber}"
                                                disputeNoteInput = verification.disputeNote
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Top Action Card: In-App Restock Order + Support Ticket
                        item {
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.35f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "الخدمات الذاتية لنقطة البيع",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "اطلب دفعة كروت جديدة مباشرة داخل النظام أو أرسل بلاغاً فنياً/مالياً لإدارة الشبكة والموزع الميداني.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = { showNewRestockOrderDialog = true },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("pos_open_restock_order_dialog_btn"),
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan)
                                        ) {
                                            Text(
                                                text = "📦 طلب دفعة كروت جديدة",
                                                color = Color.Black,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp
                                            )
                                        }

                                        OutlinedButton(
                                            onClick = { showNewSupportTicketDialog = true },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("pos_open_support_ticket_dialog_btn"),
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, SemanticWarningAmber)
                                        ) {
                                            Text(
                                                text = "💬 مراسلة الإدارة / إبلاغ عن مشكلة",
                                                color = SemanticWarningAmber,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Section 1: طلباتي السابقة (حالة الطلبات)
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("pos_previous_orders_section"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "طلباتي السابقة (حالة الطلبات) (${myOrders.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MikroTikCyan.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = "تحديث لحظي",
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MikroTikCyan,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        if (myOrders.isEmpty()) {
                            item {
                                Card(
                                    shape = RoundedCornerShape(12.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                ) {
                                    Text(
                                        text = "لا توجد طلبات تغذية كروت سابقة. اضغط على «📦 طلب دفعة كروت جديدة» لإرسال أول طلب.",
                                        modifier = Modifier.padding(16.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(myOrders, key = { index, item -> safeLazyKey(item.orderId, index) }) { _, order ->
                                PosRestockOrderHistoryCard(
                                    order = order,
                                    onOpenReplyDialog = {
                                        replyingOrder = order
                                        orderReplyInput = ""
                                    },
                                    onSendWhatsAppReminder = {
                                        val supportPhone = networkConfig.supportWhatsapp.ifBlank { networkConfig.supportPhone }
                                        val msg = order.buildWhatsAppReminderMessage(networkName)
                                        shareViaWhatsApp(context, supportPhone, msg)
                                    }
                                )
                            }
                        }

                        // Section 2: البلاغات والشكاوى ومراسلة الإدارة
                        item {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "سجل البلاغات ومراسلات الإدارة (${myTickets.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.testTag("pos_support_tickets_section")
                            )
                        }

                        if (myTickets.isEmpty()) {
                            item {
                                Card(
                                    shape = RoundedCornerShape(12.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                ) {
                                    Text(
                                        text = "لا توجد بلاغات أو شكاوى مسجلة. يمكنك التواصل المباشر مع الإدارة عبر زر «💬 مراسلة الإدارة / إبلاغ عن مشكلة».",
                                        modifier = Modifier.padding(16.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(myTickets, key = { index, item -> safeLazyKey(item.ticketId, index) }) { _, ticket ->
                                PosSupportTicketHistoryCard(ticket = ticket)
                            }
                        }
                    }
                }
                3 -> {
                    PosWalletScreen(viewModel = viewModel)
                }
            }
            }
        }
    }

    // Multi-Network Link Modal Dialog
    if (showLinkNetworkDialog) {
        val clipboardManager = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = {
                if (!isLinkingPosNetwork) showLinkNetworkDialog = false
            },
            title = {
                Text(
                    text = "ربط شبكة جديدة بكود الشفافية",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pos_link_network_dialog"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "أدخل أو الصق كود الشفافية الرقمية الصادر من مالك الشبكة أو الوكيل المعتمد (مثال: POS-XXXXXX) للتحقق منه سحابياً وربطه بحسابك.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = linkCodeInput,
                        onValueChange = {
                            linkCodeInput = it
                            linkDialogError = null
                        },
                        label = { Text("كود الشفافية الرقمية") },
                        placeholder = { Text("POS-XXXXXX") },
                        singleLine = true,
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    val pasted = clipboardManager.getText()?.text.orEmpty()
                                    if (pasted.isNotBlank()) {
                                        linkCodeInput = AccessCodeEntry.normalizePosCodeInput(pasted)
                                        linkDialogError = null
                                    }
                                },
                                modifier = Modifier.testTag("pos_paste_code_btn")
                            ) {
                                Icon(Icons.Default.ContentPaste, contentDescription = "لصق الكود")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pos_code_link_input")
                    )
                    if (isLinkingPosNetwork) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = "جاري التحقق من الكود على الخادم السحابي...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MikroTikCyan
                            )
                        }
                    }
                    if (!linkDialogError.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = SemanticExpenseRed.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pos_link_network_error")
                        ) {
                            Text(
                                text = linkDialogError.orEmpty(),
                                color = SemanticExpenseRed,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isLinkingPosNetwork && linkCodeInput.isNotBlank(),
                    onClick = {
                        viewModel.linkNewPosNetworkByCode(
                            codeInput = linkCodeInput,
                            onSuccess = {
                                showLinkNetworkDialog = false
                                linkCodeInput = ""
                                linkDialogError = null
                            },
                            onError = { err ->
                                linkDialogError = err
                            }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                    modifier = Modifier.testTag("pos_confirm_link_btn")
                ) {
                    Text("تحقق وربط الشبكة", color = Color(0xFF03252E), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isLinkingPosNetwork,
                    onClick = { showLinkNetworkDialog = false }
                ) {
                    Text("إلغاء")
                }
            }
        )
    }

    val portalAccessCodes by viewModel.accessCodes.collectAsStateWithLifecycle()
    val assignedAgentIdForPos = session?.assignedAgentId?.takeIf { it.isNotBlank() }
        ?: partyEntity.assignedAgentId?.takeIf { it.isNotBlank() }
    val posRecipientLabel = remember(assignedAgentIdForPos, portalAccessCodes, networkName) {
        if (!assignedAgentIdForPos.isNullOrBlank()) {
            val matchedAgentName = portalAccessCodes.firstOrNull { entry ->
                entry.role == com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT &&
                    (entry.agentId.equals(assignedAgentIdForPos, ignoreCase = true) ||
                        entry.code.equals(assignedAgentIdForPos, ignoreCase = true))
            }?.agentName?.takeIf { it.isNotBlank() }
            "سيُرسل إلى الوكيل: ${matchedAgentName ?: assignedAgentIdForPos}"
        } else {
            "سيُرسل إلى: إدارة الشبكة ($networkName)"
        }
    }

    // Phase 3: New POS Restock Order Dialog ("📦 طلب دفعة كروت جديدة")
    if (showNewRestockOrderDialog) {
        PosNewRestockOrderDialog(
            packages = portalPackages,
            partyName = partyEntity.name,
            recipientLabel = posRecipientLabel,
            onDismiss = { showNewRestockOrderDialog = false },
            onSubmitInApp = { items, note ->
                viewModel.submitPosRestockOrder(
                    partyId = partyEntity.id,
                    partyName = partyEntity.name,
                    items = items,
                    note = note
                )
                showNewRestockOrderDialog = false
            },
            onSubmitAndShareWhatsApp = { items, note ->
                viewModel.submitPosRestockOrder(
                    partyId = partyEntity.id,
                    partyName = partyEntity.name,
                    items = items,
                    note = note,
                    onSubmitted = { createdOrder ->
                        val supportPhone = networkConfig.supportWhatsapp.ifBlank { networkConfig.supportPhone }
                        val msg = createdOrder.buildWhatsAppReminderMessage(networkName)
                        shareViaWhatsApp(context, supportPhone, msg)
                    }
                )
                showNewRestockOrderDialog = false
            }
        )
    }

    // Phase 3: New Support / Complaint Ticket Dialog ("💬 مراسلة الإدارة / إبلاغ عن مشكلة")
    if (showNewSupportTicketDialog) {
        PosNewSupportTicketDialog(
            recipientLabel = posRecipientLabel,
            onDismiss = { showNewSupportTicketDialog = false },
            onSubmitTicket = { category, voucherCode, message ->
                viewModel.submitPosSupportTicket(
                    partyId = partyEntity.id,
                    partyName = partyEntity.name,
                    category = category,
                    message = message,
                    voucherCode = voucherCode
                )
                showNewSupportTicketDialog = false
            }
        )
    }

    // Dispute / Error Note Dialog ("⚠️ إبلاغ عن خطأ")
    disputingDocId?.let { targetDocId ->
        AlertDialog(
            onDismissRequest = { disputingDocId = null },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = SemanticWarningAmber
                    )
                    Text(
                        text = "إبلاغ عن خطأ أو ملاحظة ($disputingDocLabel)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "سيتم إرسال هذه الملاحظة فوراً إلى مالك الشبكة والموزع لمراجعتها دون المساس بالقيود المحاسبية الأصلية:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = disputeNoteInput,
                        onValueChange = { disputeNoteInput = it },
                        label = { Text("تفاصيل الملاحظة أو الخطأ") },
                        placeholder = { Text("مثال: المبلغ المسلم للموزع 50,000 وليس 40,000") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pos_dispute_note_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val note = disputeNoteInput.trim().ifBlank { "يوجد ملاحظة من نقطة البيع تحتاج للمراجعة" }
                        viewModel.disputeDocumentByPos(
                            documentId = targetDocId,
                            partyId = boundPartyId,
                            disputeNote = note
                        )
                        disputingDocId = null
                        disputeNoteInput = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticWarningAmber),
                    modifier = Modifier.testTag("pos_confirm_dispute_btn")
                ) {
                    Text("إرسال الملاحظة / الاعتراض", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { disputingDocId = null }) {
                    Text("إلغاء")
                }
            }
        )
    }

    previewPdfFile?.let { file ->
        PdfPreviewDialog(
            pdfFile = file,
            title = "كشف حساب نقطة بيع معتمد — ${partyEntity.name}",
            onDismiss = { previewPdfFile = null }
        )
    }

    // Document Details Dialog (Tab 0 & Tab 1 click-through)
    detailDocId?.let { targetDocId ->
        val matchedDoc = partyDocuments.firstOrNull { it.id == targetDocId }
        val portalDto = portalDocById[targetDocId]
        val matchedStmt = report?.items?.firstOrNull { it.docId == targetDocId }
        val verification = verificationsMap[targetDocId]
            ?: DocumentVerificationRecord(
                documentId = targetDocId,
                partyId = boundPartyId,
                status = DocumentVerificationStatus.PENDING_POS_CONFIRMATION
            )
        PosPortalDocumentDetailDialog(
            docId = targetDocId,
            docEntity = matchedDoc,
            portalDto = portalDto,
            statementItem = matchedStmt,
            localItems = localDetailItems,
            baseCurrency = curr,
            verification = verification,
            onConfirmVerification = {
                viewModel.confirmDocumentReceiptByPos(
                    documentId = targetDocId,
                    partyId = boundPartyId
                )
            },
            onDisputeVerification = {
                detailDocId = null
                val docNum = matchedDoc?.docNumber ?: portalDto?.docNumber ?: matchedStmt?.docNumber ?: 0L
                val docType = matchedDoc?.type ?: portalDto?.docType ?: matchedStmt?.docType ?: ""
                disputingDocId = targetDocId
                disputingDocLabel = "${formatDocTypeAr(docType)} #$docNum"
                disputeNoteInput = verification.disputeNote
            },
            onDismiss = { detailDocId = null }
        )
    }

    // POS Order Messaging Dialog
    replyingOrder?.let { targetOrder ->
        PosOrderFollowUpDialog(
            order = targetOrder,
            messageInput = orderReplyInput,
            onMessageInputChange = { orderReplyInput = it },
            onDismiss = {
                replyingOrder = null
                orderReplyInput = ""
            },
            onSend = {
                val clean = orderReplyInput.trim()
                if (clean.isNotBlank()) {
                    viewModel.replyToPosRestockOrder(
                        orderId = targetOrder.orderId,
                        messageText = clean
                    )
                    replyingOrder = null
                    orderReplyInput = ""
                }
            }
        )
    }

    // In-Portal Notifications Dialog
    if (showPosNotificationsDialog) {
        PosPortalNotificationsDialog(
            notifications = notifications,
            onMarkRead = { notif ->
                if (!notif.isRead) viewModel.markNotificationRead(notif.id)
            },
            onMarkAllRead = { viewModel.markAllNotificationsRead() },
            onOpenOrdersTab = { notif ->
                if (!notif.isRead) viewModel.markNotificationRead(notif.id)
                showPosNotificationsDialog = false
                selectedTab = 2
            },
            onDismiss = { showPosNotificationsDialog = false }
        )
    }
}

@Composable
private fun ExecutiveKpiCard(
    title: String,
    amountText: String,
    accentColor: Color,
    isHighlighted: Boolean = false,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isHighlighted) {
                accentColor.copy(alpha = 0.10f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(
            width = if (isHighlighted) 1.5.dp else 1.dp,
            color = accentColor.copy(alpha = if (isHighlighted) 0.55f else 0.30f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 10.sp
            )
            Text(
                text = amountText,
                style = MaterialTheme.typography.titleSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.ExtraBold,
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun PosStatementVerificationCard(
    item: StatementItem,
    currency: CurrencyCode,
    portalDoc: PosPortalDocumentDto? = null,
    verification: DocumentVerificationRecord,
    onViewDetails: () -> Unit = {},
    onConfirmClick: () -> Unit,
    onDisputeClick: () -> Unit
) {
    Card(
        onClick = onViewDetails,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = when (verification.status) {
                DocumentVerificationStatus.CONFIRMED_BY_POS -> SemanticIncomeGreen.copy(alpha = 0.45f)
                DocumentVerificationStatus.DISPUTED_BY_POS -> SemanticWarningAmber.copy(alpha = 0.55f)
                DocumentVerificationStatus.PENDING_POS_CONFIRMATION -> MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier.testTag("pos_statement_row_${item.docId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${formatDocTypeAr(item.docType)} #${item.docNumber}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                    val extraDetailPreview = remember(portalDoc) {
                        val items = portalDoc?.items.orEmpty()
                        when {
                            items.isNotEmpty() -> {
                                val summary = items.take(2).joinToString("، ") { "${it.quantity}× ${it.description}" }
                                val more = if (items.size > 2) " (+${items.size - 2})" else ""
                                "الأصناف: $summary$more"
                            }
                            !portalDoc?.treasuryName.isNullOrBlank() -> "الخزينة: ${portalDoc?.treasuryName}"
                            !portalDoc?.allocationNote.isNullOrBlank() -> portalDoc?.allocationNote.orEmpty()
                            else -> ""
                        }
                    }
                    if (extraDetailPreview.isNotBlank()) {
                        Text(
                            text = extraDetailPreview,
                            style = MaterialTheme.typography.labelSmall,
                            color = MikroTikCyan,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = item.memo.ifBlank { portalDoc?.memo.orEmpty().ifBlank { "قيد محاسبي موثق" } },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = runCatching { LocalDate.ofEpochDay(item.entryDateEpochDay).toString() }.getOrDefault(""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (item.baseDebitMinor > 0L) {
                        Text(
                            text = "فاتورة/مدين: +${Money(item.baseDebitMinor, currency).format()}",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = SemanticWarningAmber,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (item.baseCreditMinor > 0L) {
                        Text(
                            text = "دفعة/دائن: -${Money(item.baseCreditMinor, currency).format()}",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = SemanticIncomeGreen,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "الرصيد التراكمي: ${Money(item.runningBalanceMinor, currency).format()}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    )
                    Surface(
                        onClick = onViewDetails,
                        shape = RoundedCornerShape(6.dp),
                        color = MikroTikCyan.copy(alpha = 0.14f),
                        modifier = Modifier.testTag("pos_statement_details_btn_${item.docId}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                Icons.Default.Visibility,
                                contentDescription = "تفاصيل المستند",
                                tint = MikroTikCyan,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "عرض التفاصيل",
                                fontSize = 10.sp,
                                color = MikroTikCyan,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            PosVerificationHandshakeRow(
                documentId = item.docId,
                verification = verification,
                onConfirmClick = onConfirmClick,
                onDisputeClick = onDisputeClick
            )
        }
    }
}

@Composable
private fun PosVerificationHandshakeRow(
    documentId: String,
    verification: DocumentVerificationRecord,
    onConfirmClick: () -> Unit,
    onDisputeClick: () -> Unit
) {
    val badgeColor = when (verification.status) {
        DocumentVerificationStatus.CONFIRMED_BY_POS -> SemanticIncomeGreen
        DocumentVerificationStatus.DISPUTED_BY_POS -> SemanticWarningAmber
        DocumentVerificationStatus.PENDING_POS_CONFIRMATION -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = badgeColor.copy(alpha = 0.14f),
                border = BorderStroke(0.8.dp, badgeColor.copy(alpha = 0.4f))
            ) {
                Text(
                    text = verification.status.posBadgeAr,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    fontWeight = FontWeight.Bold
                )
            }

            if (verification.status != DocumentVerificationStatus.PENDING_POS_CONFIRMATION) {
                val formattedTime = remember(verification.verifiedAtEpochMs) {
                    runCatching {
                        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                            .format(Date(verification.verifiedAtEpochMs))
                    }.getOrDefault("")
                }
                Text(
                    text = formattedTime,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (verification.status == DocumentVerificationStatus.DISPUTED_BY_POS &&
            verification.disputeNote.isNotBlank()
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = SemanticWarningAmber.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "ملاحظة نقطة البيع: ${verification.disputeNote}",
                        style = MaterialTheme.typography.labelSmall,
                        color = SemanticWarningAmber,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onConfirmClick,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.testTag("pos_resolve_confirm_btn_$documentId")
                    ) {
                        Text("تأكيد المطابقة الآن", fontSize = 11.sp, color = SemanticIncomeGreen)
                    }
                }
            }
        }

        if (verification.status == DocumentVerificationStatus.PENDING_POS_CONFIRMATION) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onConfirmClick,
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .testTag("pos_confirm_receipt_btn_$documentId")
                ) {
                    Text(
                        text = "✅ تأكيد الاستلام والمطابقة",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Black
                    )
                }

                OutlinedButton(
                    onClick = onDisputeClick,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, SemanticWarningAmber),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("pos_dispute_btn_$documentId")
                ) {
                    Text(
                        text = "⚠️ إبلاغ عن خطأ",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SemanticWarningAmber
                    )
                }
            }
        }
    }
}

private fun formatDocTypeAr(docType: String): String {
    return when (docType.uppercase()) {
        "SALES_INVOICE" -> "فاتورة مبيعات كروت"
        "RECEIPT_VOUCHER", "RECEIPT" -> "سند قبض وتسديد"
        "CREDIT_NOTE" -> "إشعار دائن"
        else -> docType
    }
}

@Composable
private fun PosNewRestockOrderDialog(
    packages: List<CardPackageEntity>,
    partyName: String,
    recipientLabel: String = "",
    onDismiss: () -> Unit,
    onSubmitInApp: (items: List<PosRestockOrderItem>, note: String?) -> Unit,
    onSubmitAndShareWhatsApp: (items: List<PosRestockOrderItem>, note: String?) -> Unit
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

    val selectedOrderItems = remember(effectivePackages, quantitiesMap.toMap()) {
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

    val estimatedTotalYer = remember(selectedOrderItems) {
        selectedOrderItems.sumOf { it.lineTotal }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "📦 طلب دفعة كروت جديدة",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "نقطة البيع: $partyName — حدد الكميات المطلوبة لكل فئة",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (recipientLabel.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MikroTikCyan.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = recipientLabel,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MikroTikCyan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                effectivePackages.forEach { pkg ->
                    val qty = quantitiesMap[pkg.id] ?: 0
                    val unitPriceYer = (pkg.wholesalePriceMinor / 100L).takeIf { it > 0L }
                        ?: (pkg.retailPriceMinor / 100L).takeIf { it > 0L }
                        ?: 200L

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (qty > 0) MikroTikCyan.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(
                            1.dp,
                            if (qty > 0) MikroTikCyan.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant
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
                                    text = "سعر الكرت: $unitPriceYer ر.ي",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedIconButton(
                                    onClick = {
                                        val next = (qty - 10).coerceAtLeast(0)
                                        quantitiesMap[pkg.id] = next
                                    },
                                    modifier = Modifier
                                        .size(32.dp)
                                        .testTag("pos_restock_dec_${pkg.id}")
                                ) {
                                    Icon(Icons.Default.Remove, contentDescription = "إنقاص", modifier = Modifier.size(16.dp))
                                }

                                Text(
                                    text = "$qty",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                )

                                OutlinedIconButton(
                                    onClick = {
                                        val next = qty + 10
                                        quantitiesMap[pkg.id] = next
                                    },
                                    modifier = Modifier
                                        .size(32.dp)
                                        .testTag("pos_restock_inc_${pkg.id}")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "زيادة", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                // Live Estimated Summary Banner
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
                            text = "الإجمالي التقديري (${selectedOrderItems.sumOf { it.requestedQuantity }} كرت):",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "$estimatedTotalYer ر.ي",
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.ExtraBold,
                            color = SemanticIncomeGreen,
                            modifier = Modifier.testTag("pos_restock_estimated_total")
                        )
                    }
                }

                OutlinedTextField(
                    value = orderNote,
                    onValueChange = { orderNote = it },
                    label = { Text("ملاحظة للطلب (اختياري)") },
                    placeholder = { Text("مثال: يرجى التوصيل صباحاً مع الموزع") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pos_restock_note_input")
                )

                // Secondary optional WhatsApp button
                OutlinedButton(
                    onClick = {
                        if (selectedOrderItems.isNotEmpty()) {
                            onSubmitAndShareWhatsApp(selectedOrderItems, orderNote.takeIf { it.isNotBlank() })
                        }
                    },
                    enabled = selectedOrderItems.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pos_send_restock_whatsapp_btn"),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Color(0xFF128C7E))
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        tint = Color(0xFF128C7E),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "إرسال الطلب + إشعار عبر واتساب",
                        color = Color(0xFF128C7E),
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (selectedOrderItems.isNotEmpty()) {
                        onSubmitInApp(selectedOrderItems, orderNote.takeIf { it.isNotBlank() })
                    }
                },
                enabled = selectedOrderItems.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                modifier = Modifier.testTag("pos_submit_restock_order_btn")
            ) {
                Text("إرسال الطلب لإدارة الشبكة", color = Color.Black, fontWeight = FontWeight.Bold)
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
private fun PosRestockOrderHistoryCard(
    order: PosRestockOrder,
    onOpenReplyDialog: () -> Unit,
    onSendWhatsAppReminder: () -> Unit
) {
    val statusColor = when (order.status) {
        RestockOrderStatus.PENDING -> SemanticWarningAmber
        RestockOrderStatus.PREPARING -> MikroTikCyan
        RestockOrderStatus.FULFILLED -> SemanticIncomeGreen
        RestockOrderStatus.CANCELLED -> SemanticExpenseRed
    }

    val formattedTime = remember(order.createdAtEpochMs) {
        runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(order.createdAtEpochMs))
        }.getOrDefault("")
    }
    val orderMessages = remember(order.messages, order.adminReply, order.updatedAtEpochMs) {
        order.effectiveMessages()
    }

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
        modifier = Modifier.testTag("pos_order_card_${order.orderId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "طلب كروت #${order.orderId}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(0.8.dp, statusColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = order.status.badgeAr,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Items Summary
            val itemsDesc = remember(order.items) {
                order.items.joinToString(" ، ") { "${it.requestedQuantity} × ${it.packageName}" }
            }
            Text(
                text = "الأصناف: $itemsDesc",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "الإجمالي التقديري: ${order.estimatedTotal} ر.ي",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MikroTikCyan,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = formattedTime,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!order.note.isNullOrBlank()) {
                Text(
                    text = "ملاحظة: ${order.note}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!order.handledBy.isNullOrBlank()) {
                Text(
                    text = "بمتابعة: ${order.handledBy}",
                    style = MaterialTheme.typography.labelSmall,
                    color = SemanticIncomeGreen
                )
            }

            if (orderMessages.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SemanticIncomeGreen.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "💬 ردود ومراسلات الإدارة / الوكيل (${orderMessages.size}):",
                            style = MaterialTheme.typography.labelSmall,
                            color = SemanticIncomeGreen,
                            fontWeight = FontWeight.Bold
                        )
                        orderMessages.forEach { msg ->
                            val isAdminSide = msg.senderRole == AppUserRole.NETWORK_OWNER ||
                                msg.senderRole == AppUserRole.DISTRIBUTOR_AGENT
                            val accent = if (isAdminSide) SemanticIncomeGreen else MikroTikCyan
                            val msgTime = remember(msg.createdAtEpochMs) {
                                runCatching {
                                    SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(msg.createdAtEpochMs))
                                }.getOrDefault("")
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = accent.copy(alpha = 0.12f),
                                border = BorderStroke(0.8.dp, accent.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${msg.senderName} (${msg.senderRole.titleAr})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = accent,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = msgTime,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 10.sp
                                        )
                                    }
                                    Text(
                                        text = msg.text,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Action Row: Reply In-App + WhatsApp Reminder
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenReplyDialog,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("pos_order_reply_btn_${order.orderId}"),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, MikroTikCyan),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "💬 رد / مراسلة",
                        fontSize = 11.sp,
                        color = MikroTikCyan,
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = onSendWhatsAppReminder,
                    modifier = Modifier
                        .weight(1.2f)
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("pos_order_whatsapp_reminder_btn_${order.orderId}"),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "📲 تذكير واتساب",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun PosNewSupportTicketDialog(
    recipientLabel: String = "",
    onDismiss: () -> Unit,
    onSubmitTicket: (category: TicketCategory, voucherCode: String?, message: String) -> Unit
) {
    var selectedCategory by remember { mutableStateOf(TicketCategory.VOUCHER_ISSUE) }
    var voucherCodeInput by remember { mutableStateOf("") }
    var messageInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "💬 إرسال رسالة / إبلاغ عن مشكلة",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (recipientLabel.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = SemanticWarningAmber.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = recipientLabel,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = SemanticWarningAmber,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "اختر نوع البلاغ:",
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
                                .testTag("pos_ticket_cat_${cat.name}")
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
                    label = { Text("رقم الكرت المتضرر (اختياري)") },
                    placeholder = { Text("مثال: 77482910") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pos_ticket_voucher_code_input")
                )

                OutlinedTextField(
                    value = messageInput,
                    onValueChange = { messageInput = it },
                    label = { Text("تفاصيل البلاغ أو الرسالة") },
                    placeholder = { Text("اكتب تفاصيل المشكلة أو الاستفسار هنا...") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pos_ticket_message_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanMsg = messageInput.trim()
                    if (cleanMsg.isNotBlank()) {
                        onSubmitTicket(
                            selectedCategory,
                            voucherCodeInput.trim().takeIf { it.isNotBlank() },
                            cleanMsg
                        )
                    }
                },
                enabled = messageInput.trim().isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                modifier = Modifier.testTag("pos_submit_ticket_btn")
            ) {
                Text("إرسال البلاغ للإدارة", color = Color.Black, fontWeight = FontWeight.Bold)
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
private fun PosSupportTicketHistoryCard(
    ticket: PosSupportTicket
) {
    val statusColor = when (ticket.status) {
        TicketStatus.OPEN -> SemanticExpenseRed
        TicketStatus.IN_PROGRESS -> SemanticWarningAmber
        TicketStatus.RESOLVED -> SemanticIncomeGreen
    }

    val formattedTime = remember(ticket.createdAtEpochMs) {
        runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ticket.createdAtEpochMs))
        }.getOrDefault("")
    }

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
        modifier = Modifier.testTag("pos_ticket_card_${ticket.ticketId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${ticket.category.labelAr} (#${ticket.ticketId})",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = formattedTime,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(0.8.dp, statusColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = ticket.status.badgeAr,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (!ticket.voucherCode.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MikroTikCyan.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = "رقم الكرت: ${ticket.voucherCode}",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MikroTikCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Text(
                text = ticket.message,
                style = MaterialTheme.typography.bodySmall
            )

            if (!ticket.adminReply.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SemanticIncomeGreen.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "رد الإدارة / الدعم الفني:",
                            style = MaterialTheme.typography.labelSmall,
                            color = SemanticIncomeGreen,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = ticket.adminReply,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PosPortalDocumentDetailDialog(
    docId: String,
    docEntity: DocumentEntity?,
    portalDto: PosPortalDocumentDto?,
    statementItem: StatementItem?,
    localItems: List<DocumentItemEntity>,
    baseCurrency: CurrencyCode,
    verification: DocumentVerificationRecord,
    onConfirmVerification: () -> Unit,
    onDisputeVerification: () -> Unit,
    onDismiss: () -> Unit
) {
    val docType = docEntity?.type ?: portalDto?.docType ?: statementItem?.docType ?: ""
    val docNumber = docEntity?.docNumber ?: portalDto?.docNumber ?: statementItem?.docNumber ?: 0L
    val dateEpochDay = docEntity?.dateEpochDay ?: portalDto?.docDateEpochDay ?: statementItem?.entryDateEpochDay ?: 0L
    val docCurrencyCode = docEntity?.currency ?: portalDto?.currency ?: statementItem?.currency ?: baseCurrency.name
    val docCurrency = CurrencyCode.fromString(docCurrencyCode)
    val totalOrigMinor = docEntity?.totalMinor ?: portalDto?.totalOrigMinor ?: statementItem?.origMinor ?: 0L
    val totalBaseMinor = docEntity?.totalBaseMinor ?: portalDto?.totalBaseMinor
        ?: statementItem?.let { maxOf(it.baseDebitMinor, it.baseCreditMinor) } ?: 0L
    val exchangeRateMicros = docEntity?.exchangeRateMicros?.takeIf { it > 0L }
        ?: portalDto?.exchangeRateMicros?.takeIf { it > 0L }
        ?: 1_000_000L
    val memo = docEntity?.notes?.takeIf { it.isNotBlank() }
        ?: portalDto?.memo?.takeIf { it.isNotBlank() }
        ?: statementItem?.memo.orEmpty()
    val treasuryName = portalDto?.treasuryName.orEmpty()
    val allocationNote = portalDto?.allocationNote.orEmpty()
    val settledBaseMinor = portalDto?.settledBaseMinor ?: 0L
    val isReceipt = docType.equals("RECEIPT_VOUCHER", ignoreCase = true) || docType.contains("RECEIPT", ignoreCase = true)
    val isInvoice = docType.equals("SALES_INVOICE", ignoreCase = true) || docType.contains("INVOICE", ignoreCase = true)

    val effectiveItems: List<PosPortalDocumentItemDto> = remember(localItems, portalDto) {
        if (localItems.isNotEmpty()) {
            localItems.map {
                PosPortalDocumentItemDto(
                    description = it.description.ifBlank { "كروت إنترنت" },
                    quantity = it.quantity,
                    unitPriceMinor = it.unitPriceMinor,
                    totalMinor = it.totalMinor
                )
            }
        } else {
            portalDto?.items.orEmpty()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isReceipt) "تفاصيل سند قبض #$docNumber"
                    else if (isInvoice) "تفاصيل فاتورة مبيعات #$docNumber"
                    else "${formatDocTypeAr(docType)} #$docNumber",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                val badgeColor = when (verification.status) {
                    DocumentVerificationStatus.CONFIRMED_BY_POS -> SemanticIncomeGreen
                    DocumentVerificationStatus.DISPUTED_BY_POS -> SemanticWarningAmber
                    DocumentVerificationStatus.PENDING_POS_CONFIRMATION -> MikroTikCyan
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.14f),
                    border = BorderStroke(0.8.dp, badgeColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = verification.status.posBadgeAr,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .testTag("pos_doc_detail_dialog_$docId"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Summary Card
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PosDetailInfoRow(
                            label = "التاريخ:",
                            value = runCatching { LocalDate.ofEpochDay(dateEpochDay).toString() }.getOrDefault("—")
                        )
                        PosDetailInfoRow(
                            label = if (isReceipt) "إجمالي المبلغ المستلم:" else "إجمالي الفاتورة:",
                            value = Money(totalBaseMinor, baseCurrency).format(),
                            valueColor = if (isReceipt) SemanticIncomeGreen else MikroTikCyan
                        )
                        if (docCurrency != baseCurrency && totalOrigMinor > 0L) {
                            PosDetailInfoRow(
                                label = "المبلغ بالعملة الأصلية:",
                                value = Money(totalOrigMinor, docCurrency).format()
                            )
                            val rateFormatted = String.format(Locale.US, "%.2f", exchangeRateMicros / 1_000_000.0)
                            PosDetailInfoRow(
                                label = "سعر الصرف:",
                                value = "$rateFormatted ${baseCurrency.symbol}/${docCurrency.name}"
                            )
                        }
                        if (isInvoice && portalDto != null) {
                            val remainingMinor = (totalBaseMinor - settledBaseMinor).coerceAtLeast(0L)
                            PosDetailInfoRow(
                                label = "المبلغ المحصل / المسدد:",
                                value = Money(settledBaseMinor, baseCurrency).format(),
                                valueColor = SemanticIncomeGreen
                            )
                            PosDetailInfoRow(
                                label = "المبلغ المتبقي (آجل):",
                                value = Money(remainingMinor, baseCurrency).format(),
                                valueColor = if (remainingMinor > 0L) SemanticWarningAmber else SemanticIncomeGreen
                            )
                        }
                        if (treasuryName.isNotBlank()) {
                            PosDetailInfoRow(
                                label = "الخزينة / الصندوق:",
                                value = treasuryName,
                                valueColor = SemanticIncomeGreen
                            )
                        }
                        if (allocationNote.isNotBlank()) {
                            PosDetailInfoRow(
                                label = "ربط الفواتير:",
                                value = allocationNote
                            )
                        }
                        if (memo.isNotBlank()) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                            Text(
                                text = "البيان والملاحظات:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = memo,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // Itemized Lines Section
                if (effectiveItems.isNotEmpty()) {
                    val totalCards = effectiveItems.sumOf { it.quantity }
                    Text(
                        text = "بنود وأصناف الفاتورة (${effectiveItems.size} صنف • $totalCards كرت):",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        effectiveItems.forEach { itm ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = itm.description.ifBlank { "كروت إنترنت" },
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "الكمية: ${itm.quantity} × ${Money(itm.unitPriceMinor, docCurrency).format()}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = Money(itm.totalMinor, docCurrency).format(),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MikroTikCyan
                                    )
                                }
                            }
                        }
                    }
                } else if (isInvoice) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = SemanticWarningAmber.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "تفاصيل الفئات غير مرفقة في هذه النسخة القديمة من الكشف. يمكنك طلب إعادة نشر الكشف من مالك الشبكة لعرض بنود الفاتورة السابقة.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SemanticWarningAmber,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (verification.status == DocumentVerificationStatus.PENDING_POS_CONFIRMATION) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onConfirmVerification,
                            colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1.2f)
                        ) {
                            Text("✅ تأكيد المطابقة", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onDisputeVerification,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, SemanticWarningAmber),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("⚠️ اعتراض", color = SemanticWarningAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.testTag("pos_doc_detail_close_btn")
            ) {
                Text("إغلاق")
            }
        }
    )
}

@Composable
private fun PosDetailInfoRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
            color = valueColor
        )
    }
}

@Composable
private fun PosOrderFollowUpDialog(
    order: PosRestockOrder,
    messageInput: String,
    onMessageInputChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSend: () -> Unit
) {
    val quickReplies = remember {
        listOf(
            "نحن بانتظار استلام الدفعة، شكراً لكم",
            "متى يتوقع وصول الكروت المطلوبة؟",
            "يرجى تجهيز الدفعة في أقرب وقت ممكن"
        )
    }
    val existingMessages = remember(order.messages, order.adminReply, order.updatedAtEpochMs) {
        order.effectiveMessages()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "💬 مراسلة بخصوص الطلب #${order.orderId}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (existingMessages.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        existingMessages.forEach { msg ->
                            val isAdminSide = msg.senderRole == AppUserRole.NETWORK_OWNER ||
                                msg.senderRole == AppUserRole.DISTRIBUTOR_AGENT
                            val accent = if (isAdminSide) SemanticIncomeGreen else MikroTikCyan
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = accent.copy(alpha = 0.12f),
                                border = BorderStroke(0.8.dp, accent.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "${msg.senderName} (${msg.senderRole.titleAr})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = accent,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(text = msg.text, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickReplies.forEach { tpl ->
                        AssistChip(
                            onClick = { onMessageInputChange(tpl) },
                            label = { Text(tpl, fontSize = 11.sp) }
                        )
                    }
                }

                OutlinedTextField(
                    value = messageInput,
                    onValueChange = onMessageInputChange,
                    label = { Text("رسالتك للوكيل أو إدارة الشبكة") },
                    placeholder = { Text("اكتب رسالتك هنا...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pos_order_followup_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onSend,
                enabled = messageInput.trim().isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                modifier = Modifier.testTag("pos_order_followup_send_btn")
            ) {
                Text("إرسال الرسالة", color = Color.Black, fontWeight = FontWeight.Bold)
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
private fun PosPortalNotificationsDialog(
    notifications: List<AppNotification>,
    onMarkRead: (AppNotification) -> Unit,
    onMarkAllRead: () -> Unit,
    onOpenOrdersTab: (AppNotification) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "🔔 الإشعارات والردود (${notifications.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (notifications.any { !it.isRead }) {
                    TextButton(onClick = onMarkAllRead) {
                        Text("تحديد الكل كمقروء", fontSize = 11.sp)
                    }
                }
            }
        },
        text = {
            if (notifications.isEmpty()) {
                Text(
                    text = "لا توجد إشعارات واردة حالياً.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    notifications.take(25).forEach { notif ->
                        Surface(
                            onClick = { onOpenOrdersTab(notif) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (!notif.isRead) {
                                MikroTikCyan.copy(alpha = 0.12f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (!notif.isRead) MikroTikCyan.copy(alpha = 0.5f)
                                else MaterialTheme.colorScheme.outlineVariant
                            ),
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
                                        text = notif.title,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (!notif.isRead) MikroTikCyan else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (!notif.isRead) {
                                        TextButton(
                                            onClick = { onMarkRead(notif) },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                        ) {
                                            Text("مقروء", fontSize = 10.sp)
                                        }
                                    }
                                }
                                Text(
                                    text = notif.body,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("إغلاق")
            }
        }
    )
}
