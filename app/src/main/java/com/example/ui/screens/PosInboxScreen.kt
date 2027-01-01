package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.auth.AppUserRole
import com.example.data.auth.PosOrderMessage
import com.example.data.auth.PosRestockOrder
import com.example.data.auth.PosSupportTicket
import com.example.data.auth.RestockOrderStatus
import com.example.data.auth.RoleAccessPolicy
import com.example.data.auth.TicketStatus
import com.example.data.wallet.WalletHolderRole
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.viewmodel.AppViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val OWNER_FILTER_AGENTS_ONLY = "__AGENTS_ONLY__"

/**
 * Hierarchical Orders & Support Inbox (`صندوق الطلبات والشكاوى`):
 *
 * - **Network Owner (`NETWORK_OWNER`)**:
 *   - Sees all Agent-to-Owner requests (for direct fulfillment via Wallet Top-Up + Sales Invoice)
 *     and all POS-to-Agent requests (for monitoring with Agent filter chips).
 * - **Distributor Agent (`DISTRIBUTOR_AGENT`)**:
 *   - Dual-mode inbox:
 *     1. `وارد نقاط البيع`: Incoming orders & tickets from the Agent's assigned POS merchants.
 *     2. `صادر لمالك الشبكة`: Independent outgoing restock orders & complaints sent by the Agent
 *        to the Network Owner, with real-time status tracking and Owner replies.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PosInboxScreen(
    viewModel: AppViewModel,
    initialTab: Int = 0,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    val rawOrders by viewModel.posRestockOrders.collectAsStateWithLifecycle()
    val rawTickets by viewModel.posSupportTickets.collectAsStateWithLifecycle()
    val parties by viewModel.allParties.collectAsStateWithLifecycle()
    val packages by viewModel.allPackages.collectAsStateWithLifecycle()
    val treasuries by viewModel.allTreasuries.collectAsStateWithLifecycle()
    val stockMovements by viewModel.allStockMovements.collectAsStateWithLifecycle()
    val activeRole by viewModel.activeRole.collectAsStateWithLifecycle()
    val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()
    val accessCodes by viewModel.accessCodes.collectAsStateWithLifecycle()
    val agentPermissions by viewModel.activeAgentPermissions.collectAsStateWithLifecycle()

    val isAgentRole = activeRole == AppUserRole.DISTRIBUTOR_AGENT
    val isOwnerRole = activeRole == AppUserRole.NETWORK_OWNER
    val canCreateInvoices = RoleAccessPolicy.canCreateSalesInvoices(activeRole, agentPermissions)

    val agentIds = remember(currentUser) {
        setOfNotNull(
            currentUser?.agentId?.takeIf { it.isNotBlank() },
            currentUser?.accessCode?.takeIf { it.isNotBlank() }
        )
    }

    // Double-protection UI role scoping
    val roleScopedOrders = remember(rawOrders, activeRole, currentUser, agentIds) {
        rawOrders.filter { it.isVisibleToRole(activeRole, agentIds, currentUser?.uid, currentUser?.boundPartyId) }
    }
    val roleScopedTickets = remember(rawTickets, activeRole, currentUser, agentIds) {
        rawTickets.filter { it.isVisibleToRole(activeRole, agentIds, currentUser?.uid, currentUser?.boundPartyId) }
    }

    // Agent dual-mode segment: 0 = وارد نقاط البيع, 1 = صادر لمالك الشبكة
    var agentInboxDirection by remember { mutableIntStateOf(0) }

    val agentIncomingOrders = remember(roleScopedOrders, isAgentRole, agentIds, currentUser) {
        if (!isAgentRole) roleScopedOrders
        else roleScopedOrders.filter { it.isIncomingToAgent(agentIds, currentUser?.uid) }
    }
    val agentOutgoingOrders = remember(roleScopedOrders, isAgentRole, agentIds, currentUser) {
        if (!isAgentRole) emptyList()
        else roleScopedOrders.filter { it.isSentByAgent(agentIds, currentUser?.uid) }
    }
    val agentIncomingTickets = remember(roleScopedTickets, isAgentRole, agentIds, currentUser) {
        if (!isAgentRole) roleScopedTickets
        else roleScopedTickets.filter { it.isIncomingToAgent(agentIds, currentUser?.uid) }
    }
    val agentOutgoingTickets = remember(roleScopedTickets, isAgentRole, agentIds, currentUser) {
        if (!isAgentRole) emptyList()
        else roleScopedTickets.filter { it.isSentByAgent(agentIds, currentUser?.uid) }
    }

    // Network Owner filter state: null = All, OWNER_FILTER_AGENTS_ONLY = Agent requests only, or specific agentId
    var selectedOwnerFilter by remember { mutableStateOf<String?>(null) }

    val availableAgentFilterIds = remember(roleScopedOrders, roleScopedTickets, isOwnerRole) {
        if (!isOwnerRole) emptyList()
        else (roleScopedOrders.mapNotNull { it.assignedAgentId?.takeIf { id -> id.isNotBlank() } } +
            roleScopedOrders.mapNotNull { it.senderAgentId?.takeIf { id -> id.isNotBlank() } } +
            roleScopedTickets.mapNotNull { it.assignedAgentId?.takeIf { id -> id.isNotBlank() } } +
            roleScopedTickets.mapNotNull { it.senderAgentId?.takeIf { id -> id.isNotBlank() } })
            .distinct()
    }

    val agentDisplayNameById = remember(accessCodes, roleScopedOrders, roleScopedTickets) {
        val map = mutableMapOf<String, String>()
        accessCodes
            .filter { it.role == AppUserRole.DISTRIBUTOR_AGENT }
            .forEach { code ->
                val id = code.agentId?.takeIf { it.isNotBlank() } ?: code.code
                val name = code.agentName.ifBlank { code.code }
                map[id] = name
                map[code.code] = name
            }
        roleScopedOrders.filter { it.isFromAgent }.forEach { ord ->
            val id = ord.senderAgentId?.takeIf { it.isNotBlank() } ?: ord.partyId
            if (id.isNotBlank() && id !in map) map[id] = ord.partyName
        }
        roleScopedTickets.filter { it.isFromAgent }.forEach { tkt ->
            val id = tkt.senderAgentId?.takeIf { it.isNotBlank() } ?: tkt.partyId
            if (id.isNotBlank() && id !in map) map[id] = tkt.partyName
        }
        map.toMap()
    }

    val ownerAgentRequestsCount = remember(roleScopedOrders, roleScopedTickets, isOwnerRole) {
        if (!isOwnerRole) 0
        else roleScopedOrders.count { it.isFromAgent } + roleScopedTickets.count { it.isFromAgent }
    }

    val orders = remember(
        roleScopedOrders,
        agentIncomingOrders,
        agentOutgoingOrders,
        selectedOwnerFilter,
        activeRole,
        agentInboxDirection
    ) {
        when {
            isAgentRole -> if (agentInboxDirection == 0) agentIncomingOrders else agentOutgoingOrders
            isOwnerRole -> when (val filter = selectedOwnerFilter) {
                null -> roleScopedOrders
                OWNER_FILTER_AGENTS_ONLY -> roleScopedOrders.filter { it.isFromAgent }
                else -> roleScopedOrders.filter {
                    it.assignedAgentId.equals(filter, ignoreCase = true) ||
                        it.senderAgentId.equals(filter, ignoreCase = true)
                }
            }
            else -> roleScopedOrders
        }
    }

    val tickets = remember(
        roleScopedTickets,
        agentIncomingTickets,
        agentOutgoingTickets,
        selectedOwnerFilter,
        activeRole,
        agentInboxDirection
    ) {
        when {
            isAgentRole -> if (agentInboxDirection == 0) agentIncomingTickets else agentOutgoingTickets
            isOwnerRole -> when (val filter = selectedOwnerFilter) {
                null -> roleScopedTickets
                OWNER_FILTER_AGENTS_ONLY -> roleScopedTickets.filter { it.isFromAgent }
                else -> roleScopedTickets.filter {
                    it.assignedAgentId.equals(filter, ignoreCase = true) ||
                        it.senderAgentId.equals(filter, ignoreCase = true)
                }
            }
            else -> roleScopedTickets
        }
    }

    var selectedTab by remember { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    var orderForInvoiceSheet by remember { mutableStateOf<PosRestockOrder?>(null) }
    var orderForWalletTopUp by remember { mutableStateOf<PosRestockOrder?>(null) }
    var isWalletTopUpSubmitting by remember { mutableStateOf(false) }
    var walletTopUpError by remember { mutableStateOf<String?>(null) }

    var replyingTicket by remember { mutableStateOf<PosSupportTicket?>(null) }
    var replyTextInput by remember { mutableStateOf("") }
    var replyTargetStatus by remember { mutableStateOf(TicketStatus.RESOLVED) }

    var replyingOrder by remember { mutableStateOf<PosRestockOrder?>(null) }
    var orderReplyInput by remember { mutableStateOf("") }
    var orderReplyTargetStatus by remember { mutableStateOf<RestockOrderStatus?>(null) }

    var showAgentNewOrderDialog by remember { mutableStateOf(false) }
    var showAgentNewTicketDialog by remember { mutableStateOf(false) }

    var partyBalances by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }

    LaunchedEffect(Unit) {
        viewModel.syncPosOrdersAndTicketsWithCloud()
        viewModel.getCustomerReceivableBalances { balances ->
            partyBalances = balances
        }
    }

    val stockBalanceByPackageId = remember(stockMovements) {
        stockMovements.groupBy { it.packageId }.mapValues { (_, movements) ->
            movements.sumOf { m ->
                when (m.type) {
                    "RECEIVE", "RETURN" -> m.quantity
                    "SELL" -> -m.quantity
                    "ADJUST" -> m.quantity
                    else -> 0
                }
            }.coerceAtLeast(0)
        }
    }

    val pendingOrdersCount = remember(orders) {
        orders.count { it.status == RestockOrderStatus.PENDING || it.status == RestockOrderStatus.PREPARING }
    }
    val activeTicketsCount = remember(tickets) {
        tickets.count { it.status == TicketStatus.OPEN || it.status == TicketStatus.IN_PROGRESS }
    }
    val agentIncomingPendingTotal = remember(agentIncomingOrders, agentIncomingTickets) {
        agentIncomingOrders.count { it.status == RestockOrderStatus.PENDING || it.status == RestockOrderStatus.PREPARING } +
            agentIncomingTickets.count { it.status == TicketStatus.OPEN || it.status == TicketStatus.IN_PROGRESS }
    }
    val agentOutgoingTotal = remember(agentOutgoingOrders, agentOutgoingTickets) {
        agentOutgoingOrders.size + agentOutgoingTickets.size
    }

    val currentAgentDisplayName = currentUser?.agentName?.takeIf { it.isNotBlank() }
        ?: currentUser?.displayName?.takeIf { it.isNotBlank() }
        ?: "وكيل التوزيع"
    val currentNetworkName = currentUser?.networkName?.takeIf { it.isNotBlank() } ?: "الشبكة الرئيسية"

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("pos_inbox_back_btn")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع"
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = if (isAgentRole) "صندوق الطلبات والشكاوى" else "صندوق طلبات الكروت وبلاغات النقاط",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isAgentRole) {
                                "إدارة وارد نقاطك وإرسال طلباتك وشكاواك لمالك الشبكة"
                            } else {
                                "إدارة طلبات الوكلاء ومراقبة بلاغات نقاط البيع"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MikroTikCyan
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.syncPosOrdersAndTicketsWithCloud() },
                        modifier = Modifier.testTag("pos_inbox_sync_btn")
                    ) {
                        Icon(
                            Icons.Default.Sync,
                            contentDescription = "مزامنة الطلبات والبلاغات",
                            tint = MikroTikCyan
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
            // Distributor Agent Dual-Mode Segment: وارد نقاط البيع | صادر لمالك الشبكة
            if (isAgentRole) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val incomingSelected = agentInboxDirection == 0
                    val outgoingSelected = agentInboxDirection == 1
                    Surface(
                        onClick = { agentInboxDirection = 0 },
                        shape = RoundedCornerShape(10.dp),
                        color = if (incomingSelected) MikroTikCyan.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(
                            1.dp,
                            if (incomingSelected) MikroTikCyan else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("agent_inbox_dir_incoming")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.MoveToInbox,
                                contentDescription = null,
                                tint = if (incomingSelected) MikroTikCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (agentIncomingPendingTotal > 0) "وارد النقاط ($agentIncomingPendingTotal)" else "وارد النقاط",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (incomingSelected) MikroTikCyan else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Surface(
                        onClick = { agentInboxDirection = 1 },
                        shape = RoundedCornerShape(10.dp),
                        color = if (outgoingSelected) SemanticIncomeGreen.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(
                            1.dp,
                            if (outgoingSelected) SemanticIncomeGreen else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("agent_inbox_dir_outgoing")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = null,
                                tint = if (outgoingSelected) SemanticIncomeGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (agentOutgoingTotal > 0) "صادر للمالك ($agentOutgoingTotal)" else "صادر للمالك",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (outgoingSelected) SemanticIncomeGreen else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // Quick creation actions when Agent is in "صادر للمالك" mode
                if (agentInboxDirection == 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { showAgentNewOrderDialog = true },
                            colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("agent_send_order_to_owner_btn")
                        ) {
                            Icon(
                                Icons.Default.AddShoppingCart,
                                contentDescription = null,
                                tint = Color.Black,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "طلب كروت للمالك",
                                color = Color.Black,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 12.sp
                            )
                        }

                        OutlinedButton(
                            onClick = { showAgentNewTicketDialog = true },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, SemanticWarningAmber),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("agent_send_ticket_to_owner_btn")
                        ) {
                            Icon(
                                Icons.Default.Campaign,
                                contentDescription = null,
                                tint = SemanticWarningAmber,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "رسالة / شكوى للمالك",
                                color = SemanticWarningAmber,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                val ordersTabLabel = if (isAgentRole && agentInboxDirection == 1) {
                    if (orders.isNotEmpty()) "طلباتي للكروت (${orders.size})" else "طلباتي للكروت"
                } else {
                    if (pendingOrdersCount > 0) "طلبات الكروت ($pendingOrdersCount)" else "طلبات الكروت"
                }
                val ticketsTabLabel = if (isAgentRole && agentInboxDirection == 1) {
                    if (tickets.isNotEmpty()) "رسائلي وشكاواي (${tickets.size})" else "رسائلي وشكاواي"
                } else {
                    if (activeTicketsCount > 0) "بلاغات وشكاوى ($activeTicketsCount)" else "بلاغات وشكاوى"
                }
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.testTag("pos_inbox_tab_orders"),
                    text = {
                        Text(
                            text = ordersTabLabel,
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.testTag("pos_inbox_tab_tickets"),
                    text = {
                        Text(
                            text = ticketsTabLabel,
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                )
            }

            // Owner filter bar: الكل | طلبات الوكلاء | الوكيل: [Name]
            if (isOwnerRole && (ownerAgentRequestsCount > 0 || availableAgentFilterIds.isNotEmpty())) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = selectedOwnerFilter == null,
                        onClick = { selectedOwnerFilter = null },
                        label = { Text("الكل (${roleScopedOrders.size + roleScopedTickets.size})") },
                        modifier = Modifier.testTag("pos_inbox_filter_all")
                    )
                    if (ownerAgentRequestsCount > 0) {
                        FilterChip(
                            selected = selectedOwnerFilter == OWNER_FILTER_AGENTS_ONLY,
                            onClick = {
                                selectedOwnerFilter = if (selectedOwnerFilter == OWNER_FILTER_AGENTS_ONLY) null else OWNER_FILTER_AGENTS_ONLY
                            },
                            label = { Text("طلبات الوكلاء ($ownerAgentRequestsCount)") },
                            modifier = Modifier.testTag("pos_inbox_filter_agents_only")
                        )
                    }
                    availableAgentFilterIds.forEach { agentId ->
                        val label = agentDisplayNameById[agentId] ?: agentId
                        FilterChip(
                            selected = selectedOwnerFilter == agentId,
                            onClick = {
                                selectedOwnerFilter = if (selectedOwnerFilter == agentId) null else agentId
                            },
                            label = { Text("الوكيل: $label") },
                            modifier = Modifier.testTag("pos_inbox_filter_agent_$agentId")
                        )
                    }
                }
            }

            when (selectedTab) {
                0 -> {
                    if (orders.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.Inventory2,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(42.dp)
                                )
                                Text(
                                    text = if (isAgentRole && agentInboxDirection == 1) {
                                        "لم ترسل أي طلبات كروت لمالك الشبكة بعد."
                                    } else {
                                        "لا توجد طلبات تغذية كروت واردة حالياً."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            itemsIndexed(orders, key = { index, item -> safeLazyKey(item.orderId, index) }) { _, order ->
                                if (isAgentRole && agentInboxDirection == 1) {
                                    OutgoingAgentRestockOrderCard(
                                        order = order,
                                        onOpenReplyDialog = {
                                            replyingOrder = order
                                            orderReplyInput = ""
                                            orderReplyTargetStatus = null
                                        }
                                    )
                                } else {
                                    val assignedAgentLabel = order.assignedAgentId?.let { id ->
                                        agentDisplayNameById[id] ?: id
                                    }
                                    InboxRestockOrderCard(
                                        order = order,
                                        isOwnerViewing = isOwnerRole,
                                        assignedAgentLabel = assignedAgentLabel,
                                        canCreateInvoices = canCreateInvoices,
                                        onUpdateStatus = { nextStatus ->
                                            viewModel.updatePosRestockOrderStatus(
                                                orderId = order.orderId,
                                                newStatus = nextStatus
                                            )
                                        },
                                        onOpenReplyDialog = {
                                            replyingOrder = order
                                            orderReplyInput = ""
                                            orderReplyTargetStatus = null
                                        },
                                        onTopUpAgentWallet = {
                                            walletTopUpError = null
                                            orderForWalletTopUp = order
                                        },
                                        onIssueSalesInvoice = {
                                            orderForInvoiceSheet = order
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                1 -> {
                    if (tickets.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.SupportAgent,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(42.dp)
                                )
                                Text(
                                    text = if (isAgentRole && agentInboxDirection == 1) {
                                        "لم ترسل أي رسائل أو شكاوى لمالك الشبكة بعد."
                                    } else {
                                        "لا توجد بلاغات أو شكاوى مفتوحة حالياً."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            itemsIndexed(tickets, key = { index, item -> safeLazyKey(item.ticketId, index) }) { _, ticket ->
                                if (isAgentRole && agentInboxDirection == 1) {
                                    OutgoingAgentSupportTicketCard(ticket = ticket)
                                } else {
                                    val assignedAgentLabel = ticket.assignedAgentId?.let { id ->
                                        agentDisplayNameById[id] ?: id
                                    }
                                    InboxSupportTicketCard(
                                        ticket = ticket,
                                        isOwnerViewing = isOwnerRole,
                                        assignedAgentLabel = assignedAgentLabel,
                                        onMarkInProgress = {
                                            viewModel.updatePosSupportTicketStatus(
                                                ticketId = ticket.ticketId,
                                                newStatus = TicketStatus.IN_PROGRESS,
                                                adminReply = ticket.adminReply
                                            )
                                        },
                                        onOpenReplyDialog = { targetStatus ->
                                            replyingTicket = ticket
                                            replyTextInput = ticket.adminReply.orEmpty()
                                            replyTargetStatus = targetStatus
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Agent Outgoing Dialogs (Agent -> Network Owner)
    if (showAgentNewOrderDialog) {
        AgentNewRestockOrderDialog(
            packages = packages,
            agentName = currentAgentDisplayName,
            networkName = currentNetworkName,
            onDismiss = { showAgentNewOrderDialog = false },
            onSubmit = { items, note ->
                viewModel.submitAgentRestockOrderToOwner(
                    items = items,
                    note = note
                )
                showAgentNewOrderDialog = false
                selectedTab = 0
            }
        )
    }

    if (showAgentNewTicketDialog) {
        AgentNewSupportTicketDialog(
            agentName = currentAgentDisplayName,
            networkName = currentNetworkName,
            onDismiss = { showAgentNewTicketDialog = false },
            onSubmit = { category, voucherCode, message ->
                viewModel.submitAgentSupportTicketToOwner(
                    category = category,
                    message = message,
                    voucherCode = voucherCode
                )
                showAgentNewTicketDialog = false
                selectedTab = 1
            }
        )
    }

    // Owner Quick Action: Direct Agent Wallet Top-Up for Agent Restock Order
    orderForWalletTopUp?.let { targetOrder ->
        OwnerDirectAgentWalletTopUpDialog(
            order = targetOrder,
            treasuries = treasuries,
            isSubmitting = isWalletTopUpSubmitting,
            errorMessage = walletTopUpError,
            onDismiss = {
                orderForWalletTopUp = null
                walletTopUpError = null
            },
            onConfirmTopUp = { paymentMode, treasuryId ->
                val targetAgentId = targetOrder.senderAgentId?.takeIf { it.isNotBlank() }
                    ?: targetOrder.partyId.takeIf { it.isNotBlank() }
                    ?: return@OwnerDirectAgentWalletTopUpDialog
                val itemsList = targetOrder.items.filter { it.requestedQuantity > 0 }
                if (itemsList.isEmpty()) {
                    walletTopUpError = "لا توجد أصناف صالحة للتغذية"
                    return@OwnerDirectAgentWalletTopUpDialog
                }

                isWalletTopUpSubmitting = true
                walletTopUpError = null

                fun processNextItem(index: Int) {
                    if (index >= itemsList.size) {
                        isWalletTopUpSubmitting = false
                        viewModel.updatePosRestockOrderStatus(
                            orderId = targetOrder.orderId,
                            newStatus = RestockOrderStatus.FULFILLED
                        )
                        orderForWalletTopUp = null
                        return
                    }
                    val item = itemsList[index]
                    val matchedPkg = packages.firstOrNull {
                        it.id == item.packageId || it.name.equals(item.packageName, ignoreCase = true)
                    }
                    val unitPriceMinor = matchedPkg?.wholesalePriceMinor?.takeIf { it > 0L }
                        ?: (if (item.unitPrice >= 10_000L) item.unitPrice else item.unitPrice * 100L)
                    viewModel.distributeVouchersToHolder(
                        toHolderId = targetAgentId,
                        toHolderName = targetOrder.partyName,
                        toHolderRole = WalletHolderRole.AGENT,
                        partyId = parties.firstOrNull {
                            it.id == targetAgentId || it.name.equals(targetOrder.partyName, ignoreCase = true)
                        }?.id,
                        packageId = matchedPkg?.id ?: item.packageId,
                        profileName = matchedPkg?.name ?: item.packageName,
                        unitPrice = unitPriceMinor,
                        quantity = item.requestedQuantity,
                        paymentMode = paymentMode,
                        treasuryId = treasuryId,
                        onSuccess = {
                            processNextItem(index + 1)
                        },
                        onError = { err ->
                            isWalletTopUpSubmitting = false
                            walletTopUpError = "تعذر تغذية صنف (${item.packageName}): $err"
                        }
                    )
                }

                processNextItem(0)
            }
        )
    }

    // Smart Action: Pre-filled Sales Invoice Sheet for POS or Agent Restock Order
    orderForInvoiceSheet?.let { targetOrder ->
        val initialDraftItems = remember(targetOrder, packages) {
            targetOrder.items.map { item ->
                val matchedPkg = packages.firstOrNull {
                    it.id == item.packageId || it.name.equals(item.packageName, ignoreCase = true)
                }
                val unitPriceText = if (matchedPkg != null &&
                    matchedPkg.wholesalePriceMinor >= 10_000L &&
                    item.unitPrice == matchedPkg.wholesalePriceMinor
                ) {
                    (item.unitPrice / 100L).toString()
                } else if (item.unitPrice > 0L) {
                    item.unitPrice.toString()
                } else {
                    matchedPkg?.let { (it.wholesalePriceMinor / 100L).toString() } ?: "200"
                }

                SalesItemDraftState(
                    selectedPackageId = matchedPkg?.id ?: item.packageId,
                    description = matchedPkg?.name ?: item.packageName,
                    quantityText = item.requestedQuantity.toString(),
                    unitPriceText = unitPriceText
                )
            }
        }

        val senderPrefix = if (targetOrder.isFromAgent) "لوكيل التوزيع" else "لنقطة البيع"
        val prefilledNotes = buildString {
            append("تلبية طلب دفعة كروت #${targetOrder.orderId} $senderPrefix ${targetOrder.partyName}")
            if (!targetOrder.note.isNullOrBlank()) {
                append(" — ${targetOrder.note}")
            }
        }
        val matchedCustomerPartyId = remember(targetOrder, parties) {
            parties.firstOrNull {
                it.isCustomer && (it.id == targetOrder.partyId || it.name.equals(targetOrder.partyName, ignoreCase = true))
            }?.id ?: targetOrder.partyId
        }

        NewSalesInvoiceBottomSheet(
            parties = parties.filter { it.isCustomer },
            packages = packages,
            treasuries = treasuries,
            stockBalances = stockBalanceByPackageId,
            partyBalances = partyBalances,
            initialPartyId = matchedCustomerPartyId,
            initialItems = initialDraftItems,
            initialNotes = prefilledNotes,
            onDismiss = { orderForInvoiceSheet = null },
            onSubmit = { partyId, salesItems, cashPaidMinor, treasuryId, notes ->
                viewModel.postSalesInvoiceWithSettlement(
                    partyId = partyId,
                    cardItems = salesItems,
                    cashPaidMinor = cashPaidMinor,
                    treasuryId = treasuryId,
                    notes = notes,
                    onSuccess = {
                        viewModel.updatePosRestockOrderStatus(
                            orderId = targetOrder.orderId,
                            newStatus = RestockOrderStatus.FULFILLED
                        )
                        orderForInvoiceSheet = null
                    }
                )
            }
        )
    }

    // Admin Reply & Ticket Status Dialog
    replyingTicket?.let { targetTicket ->
        AlertDialog(
            onDismissRequest = { replyingTicket = null },
            title = {
                Text(
                    text = "الرد على بلاغ ${targetTicket.partyName} (#${targetTicket.ticketId})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "التصنيف: ${targetTicket.category.labelAr}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MikroTikCyan,
                        fontWeight = FontWeight.Bold
                    )
                    if (!targetTicket.voucherCode.isNullOrBlank()) {
                        Text(
                            text = "رقم الكرت المبلّغ عنه: ${targetTicket.voucherCode}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Text(
                        text = "نص البلاغ: ${targetTicket.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = replyTextInput,
                        onValueChange = { replyTextInput = it },
                        label = {
                            Text(
                                if (targetTicket.isFromAgent) "رد مالك الشبكة للوكيل"
                                else "رد الإدارة / الوكيل لنقطة البيع"
                            )
                        },
                        placeholder = { Text("مثال: تم فحص المشكلة ومعالجتها / تمت الموافقة") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pos_inbox_ticket_reply_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = replyTargetStatus == TicketStatus.IN_PROGRESS,
                            onClick = { replyTargetStatus = TicketStatus.IN_PROGRESS },
                            label = { Text(TicketStatus.IN_PROGRESS.badgeAr) }
                        )
                        FilterChip(
                            selected = replyTargetStatus == TicketStatus.RESOLVED,
                            onClick = { replyTargetStatus = TicketStatus.RESOLVED },
                            label = { Text(TicketStatus.RESOLVED.badgeAr) }
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updatePosSupportTicketStatus(
                            ticketId = targetTicket.ticketId,
                            newStatus = replyTargetStatus,
                            adminReply = replyTextInput.trim().ifBlank { "تمت المراجعة والمعالجة من قبل إدارة الشبكة" }
                        )
                        replyingTicket = null
                        replyTextInput = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                    modifier = Modifier.testTag("pos_inbox_confirm_reply_btn")
                ) {
                    Text("حفظ الرد وتحديث الحالة", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { replyingTicket = null }) {
                    Text("إلغاء")
                }
            }
        )
    }
    // Restock Order Messaging / Reply Dialog
    replyingOrder?.let { targetOrder ->
        val isResponder = isOwnerRole || (isAgentRole && !targetOrder.isFromAgent)
        PosOrderReplyDialog(
            order = targetOrder,
            isResponder = isResponder,
            messageInput = orderReplyInput,
            onMessageInputChange = { orderReplyInput = it },
            targetStatus = orderReplyTargetStatus,
            onTargetStatusChange = { orderReplyTargetStatus = it },
            onDismiss = {
                replyingOrder = null
                orderReplyInput = ""
                orderReplyTargetStatus = null
            },
            onSend = {
                val clean = orderReplyInput.trim()
                if (clean.isNotBlank()) {
                    viewModel.replyToPosRestockOrder(
                        orderId = targetOrder.orderId,
                        messageText = clean,
                        newStatus = if (isResponder) orderReplyTargetStatus else null
                    )
                    replyingOrder = null
                    orderReplyInput = ""
                    orderReplyTargetStatus = null
                }
            }
        )
    }
}

@Composable
private fun InboxRestockOrderCard(
    order: PosRestockOrder,
    isOwnerViewing: Boolean,
    assignedAgentLabel: String?,
    canCreateInvoices: Boolean,
    onUpdateStatus: (RestockOrderStatus) -> Unit,
    onOpenReplyDialog: () -> Unit,
    onTopUpAgentWallet: () -> Unit,
    onIssueSalesInvoice: () -> Unit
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

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = if (order.isFromAgent && isOwnerViewing) 1.5.dp else 1.dp,
            color = if (order.isFromAgent && isOwnerViewing) MikroTikCyan.copy(alpha = 0.7f) else statusColor.copy(alpha = 0.5f)
        ),
        modifier = Modifier.testTag("inbox_order_card_${order.orderId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Hierarchical sender/monitoring badge for Network Owner
            if (isOwnerViewing) {
                val badgeText = when {
                    order.isFromAgent -> "وكيل توزيع • طلب موجه لمالك الشبكة"
                    !assignedAgentLabel.isNullOrBlank() -> "نقطة بيع • تابع للوكيل: $assignedAgentLabel (للمراقبة)"
                    else -> "نقطة بيع • طلب مباشر للمالك"
                }
                val badgeColor = if (order.isFromAgent) MikroTikCyan else SemanticWarningAmber
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = badgeText,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = statusColor.copy(alpha = 0.16f),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (order.isFromAgent) Icons.Default.Badge else Icons.Default.Storefront,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = order.partyName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "طلب #${order.orderId} • $formattedTime",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = order.status.badgeAr,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Requested Items Breakdown
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    order.items.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${item.requestedQuantity} × ${item.packageName}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${item.lineTotal} ر.ي",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MikroTikCyan,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "الإجمالي التقديري (${order.totalRequestedCards} كرت):",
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

            if (!order.note.isNullOrBlank()) {
                Text(
                    text = if (order.isFromAgent) "ملاحظة الوكيل: ${order.note}" else "ملاحظة نقطة البيع: ${order.note}",
                    style = MaterialTheme.typography.bodySmall,
                    color = SemanticWarningAmber,
                    fontWeight = FontWeight.Medium
                )
            }

            val orderMessages = remember(order.messages, order.adminReply, order.updatedAtEpochMs) {
                order.effectiveMessages()
            }
            if (orderMessages.isNotEmpty()) {
                PosOrderMessageThreadBox(messages = orderMessages)
            }

            // Direct In-App Reply Button (Owner/Agent <-> POS/Agent)
            OutlinedButton(
                onClick = onOpenReplyDialog,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, MikroTikCyan),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .testTag("inbox_order_reply_btn_${order.orderId}")
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = "رد برسالة على الطلب",
                    tint = MikroTikCyan,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (order.isFromAgent) "💬 رد / رسالة للوكيل" else "💬 رد / رسالة لنقطة البيع",
                    color = MikroTikCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // Status Controls: قبول وتجهيز | تم التسليم | اعتذار/إلغاء
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = { onUpdateStatus(RestockOrderStatus.PREPARING) },
                    enabled = order.status != RestockOrderStatus.PREPARING && order.status != RestockOrderStatus.FULFILLED,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("inbox_order_prepare_btn_${order.orderId}")
                ) {
                    Text("قبول وتجهيز", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = { onUpdateStatus(RestockOrderStatus.FULFILLED) },
                    enabled = order.status != RestockOrderStatus.FULFILLED,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("inbox_order_fulfill_btn_${order.orderId}")
                ) {
                    Text("تم التسليم", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = SemanticIncomeGreen)
                }

                OutlinedButton(
                    onClick = { onUpdateStatus(RestockOrderStatus.CANCELLED) },
                    enabled = order.status != RestockOrderStatus.CANCELLED && order.status != RestockOrderStatus.FULFILLED,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("inbox_order_cancel_btn_${order.orderId}")
                ) {
                    Text("اعتذار/إلغاء", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = SemanticExpenseRed)
                }
            }

            // Dual Quick Actions for Network Owner on Agent Restock Orders:
            // 1) Direct Wallet Top-Up  2) Sales Invoice
            if (isOwnerViewing && order.isFromAgent && order.status != RestockOrderStatus.CANCELLED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onTopUpAgentWallet,
                        colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("owner_topup_agent_wallet_btn_${order.orderId}")
                    ) {
                        Text(
                            text = "تغذية محفظة الوكيل",
                            color = Color.Black,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 11.sp
                        )
                    }
                    if (canCreateInvoices) {
                        Button(
                            onClick = onIssueSalesInvoice,
                            colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pos_inbox_issue_invoice_btn_${order.orderId}")
                        ) {
                            Text(
                                text = "إصدار فاتورة مبيعات",
                                color = Color.Black,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            } else if (canCreateInvoices && order.status != RestockOrderStatus.CANCELLED) {
                Button(
                    onClick = onIssueSalesInvoice,
                    colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pos_inbox_issue_invoice_btn_${order.orderId}")
                ) {
                    Text(
                        text = "⚡ إصدار فاتورة مبيعات للطلب",
                        color = Color.Black,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun OutgoingAgentRestockOrderCard(
    order: PosRestockOrder,
    onOpenReplyDialog: () -> Unit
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

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.55f)),
        modifier = Modifier.testTag("agent_outgoing_order_card_${order.orderId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "طلب كروت إلى مالك الشبكة",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "#${order.orderId} • $formattedTime",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = order.status.badgeAr,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    order.items.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${item.requestedQuantity} × ${item.packageName}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold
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

            if (!order.note.isNullOrBlank()) {
                Text(
                    text = "ملاحظتك: ${order.note}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!order.handledBy.isNullOrBlank()) {
                Text(
                    text = "تمت المتابعة بواسطة: ${order.handledBy}",
                    style = MaterialTheme.typography.labelSmall,
                    color = SemanticIncomeGreen,
                    fontWeight = FontWeight.SemiBold
                )
            }

            val orderMessages = remember(order.messages, order.adminReply, order.updatedAtEpochMs) {
                order.effectiveMessages()
            }
            if (orderMessages.isNotEmpty()) {
                PosOrderMessageThreadBox(messages = orderMessages)
            }

            OutlinedButton(
                onClick = onOpenReplyDialog,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, MikroTikCyan),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .testTag("agent_order_reply_btn_${order.orderId}")
            ) {
                Text(
                    text = "💬 إرسال رسالة / متابعة للمالك",
                    color = MikroTikCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun OutgoingAgentSupportTicketCard(ticket: PosSupportTicket) {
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
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.55f)),
        modifier = Modifier.testTag("agent_outgoing_ticket_card_${ticket.ticketId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = ticket.category.labelAr,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "بلاغ إلى المالك #${ticket.ticketId} • $formattedTime",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = ticket.status.badgeAr,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (!ticket.voucherCode.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MikroTikCyan.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "رقم الكرت المرجعي: ${ticket.voucherCode}",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MikroTikCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Text(
                text = ticket.message,
                style = MaterialTheme.typography.bodyMedium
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
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "رد مالك الشبكة:",
                            style = MaterialTheme.typography.labelSmall,
                            color = SemanticIncomeGreen,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = ticket.adminReply,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxSupportTicketCard(
    ticket: PosSupportTicket,
    isOwnerViewing: Boolean,
    assignedAgentLabel: String?,
    onMarkInProgress: () -> Unit,
    onOpenReplyDialog: (TicketStatus) -> Unit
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
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = if (ticket.isFromAgent && isOwnerViewing) 1.5.dp else 1.dp,
            color = if (ticket.isFromAgent && isOwnerViewing) MikroTikCyan.copy(alpha = 0.7f) else statusColor.copy(alpha = 0.5f)
        ),
        modifier = Modifier.testTag("inbox_ticket_card_${ticket.ticketId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isOwnerViewing) {
                val badgeText = when {
                    ticket.isFromAgent -> "وكيل توزيع • رسالة / شكوى للمالك"
                    !assignedAgentLabel.isNullOrBlank() -> "نقطة بيع • تابع للوكيل: $assignedAgentLabel (للمراقبة)"
                    else -> "نقطة بيع • بلاغ مباشر للمالك"
                }
                val badgeColor = if (ticket.isFromAgent) MikroTikCyan else SemanticWarningAmber
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = badgeText,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${ticket.partyName} — ${ticket.category.labelAr}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "بلاغ #${ticket.ticketId} • $formattedTime",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = ticket.status.badgeAr,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (!ticket.voucherCode.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MikroTikCyan.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "رقم الكرت المبلّغ عنه: ${ticket.voucherCode}",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MikroTikCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Text(
                text = ticket.message,
                style = MaterialTheme.typography.bodyMedium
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
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "الرد المسجل:",
                            style = MaterialTheme.typography.labelSmall,
                            color = SemanticIncomeGreen,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = ticket.adminReply,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onMarkInProgress,
                    enabled = ticket.status == TicketStatus.OPEN,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("inbox_ticket_in_progress_btn_${ticket.ticketId}")
                ) {
                    Text("قيد المعالجة", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }

                Button(
                    onClick = { onOpenReplyDialog(TicketStatus.RESOLVED) },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1.3f)
                        .testTag("inbox_ticket_reply_resolve_btn_${ticket.ticketId}")
                ) {
                    Text(
                        text = if (ticket.adminReply.isNullOrBlank()) "الرد وحل البلاغ ✅" else "تعديل الرد / الحالة",
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun PosOrderMessageThreadBox(
    messages: List<PosOrderMessage>,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = SemanticIncomeGreen.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "💬 المراسلات والتحديثات (${messages.size}):",
                style = MaterialTheme.typography.labelSmall,
                color = SemanticIncomeGreen,
                fontWeight = FontWeight.Bold
            )
            messages.forEach { msg ->
                val isAdminSide = msg.senderRole == AppUserRole.NETWORK_OWNER ||
                    msg.senderRole == AppUserRole.DISTRIBUTOR_AGENT
                val accent = if (isAdminSide) SemanticIncomeGreen else MikroTikCyan
                val timeStr = remember(msg.createdAtEpochMs) {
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
                                text = timeStr,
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

@Composable
private fun PosOrderReplyDialog(
    order: PosRestockOrder,
    isResponder: Boolean,
    messageInput: String,
    onMessageInputChange: (String) -> Unit,
    targetStatus: RestockOrderStatus?,
    onTargetStatusChange: (RestockOrderStatus?) -> Unit,
    onDismiss: () -> Unit,
    onSend: () -> Unit
) {
    val quickTemplates = remember(isResponder) {
        if (isResponder) {
            listOf(
                "سأجهز الكروت الآن وسيتم تسليمها قريباً",
                "تم تجهيز الطلب وسيصل اليوم مع المندوب",
                "الكروت المطلوبة ستصل يوم ...",
                "يرجى تأكيد الفئات والكميات المطلوبة"
            )
        } else {
            listOf(
                "شكراً لكم، نحن بانتظار استلام الدفعة",
                "يرجى تقديم موعد التسليم إن أمكن",
                "تم تأكيد الكميات المطلوبة"
            )
        }
    }
    val existingMessages = remember(order.messages, order.adminReply, order.updatedAtEpochMs) {
        order.effectiveMessages()
    }
    val itemsSummary = remember(order.items) {
        order.items.joinToString(" ، ") { "${it.requestedQuantity} × ${it.packageName}" }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = if (isResponder) {
                        "💬 مراسلة ${order.partyName} (#${order.orderId})"
                    } else {
                        "💬 رسالة متابعة للطلب #${order.orderId}"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = itemsSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MikroTikCyan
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
                if (existingMessages.isNotEmpty()) {
                    PosOrderMessageThreadBox(messages = existingMessages)
                }

                Text(
                    text = "ردود سريعة جاهزة (اضغط للتعبئة والتعديل):",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickTemplates.forEachIndexed { idx, tpl ->
                        AssistChip(
                            onClick = { onMessageInputChange(tpl) },
                            label = { Text(tpl, fontSize = 11.sp) },
                            modifier = Modifier.testTag("pos_order_quick_reply_$idx")
                        )
                    }
                }

                OutlinedTextField(
                    value = messageInput,
                    onValueChange = onMessageInputChange,
                    label = {
                        Text(
                            if (isResponder) "نص الرسالة لنقطة البيع / الوكيل"
                            else "نص الرسالة للإدارة"
                        )
                    },
                    placeholder = { Text("مثال: سأجهز الكروت الآن أو ستصل يوم السبت...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pos_inbox_order_reply_input")
                )

                if (isResponder) {
                    Text(
                        text = "تحديث حالة الطلب مع الرسالة (اختياري):",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = targetStatus == null,
                            onClick = { onTargetStatusChange(null) },
                            label = { Text("الإبقاء على الحالة", fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = targetStatus == RestockOrderStatus.PREPARING,
                            onClick = { onTargetStatusChange(RestockOrderStatus.PREPARING) },
                            label = { Text(RestockOrderStatus.PREPARING.badgeAr, fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = targetStatus == RestockOrderStatus.FULFILLED,
                            onClick = { onTargetStatusChange(RestockOrderStatus.FULFILLED) },
                            label = { Text(RestockOrderStatus.FULFILLED.badgeAr, fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = targetStatus == RestockOrderStatus.CANCELLED,
                            onClick = { onTargetStatusChange(RestockOrderStatus.CANCELLED) },
                            label = { Text(RestockOrderStatus.CANCELLED.badgeAr, fontSize = 11.sp) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSend,
                enabled = messageInput.trim().isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                modifier = Modifier.testTag("pos_inbox_confirm_order_reply_btn")
            ) {
                Text(
                    text = if (isResponder) "إرسال الرد" else "إرسال الرسالة",
                    color = Color.Black,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        }
    )
}
