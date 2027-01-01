package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreditScore
import androidx.compose.material.icons.filled.Inventory
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.model.CurrencyCode
import com.example.core.model.Money
import com.example.data.auth.AppUserRole
import com.example.data.card.CardBatch
import com.example.data.card.CardBatchExportDestination
import com.example.data.card.CardCharacterSet
import com.example.data.card.CardInjectionTarget
import com.example.data.card.PasswordPattern
import com.example.data.card.profileName
import com.example.data.card.quotaMb
import com.example.data.card.uptimeHours
import com.example.data.wallet.CardGenerationDestinationMode
import com.example.data.wallet.SmartVoucherParser
import com.example.data.wallet.VoucherTransferPaymentMode
import com.example.data.wallet.WalletHolderRole
import com.example.ui.cardstudio.CardStudioViewModel
import com.example.ui.cardstudio.CardSystemTarget
import com.example.ui.cardstudio.ExternalWalletExecutionMode
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.viewmodel.AppViewModel
import com.example.util.ExternalWalletExportFormat
import com.example.util.ExternalWalletFileExporter
import com.example.util.WhatsAppDispatcher

private data class WalletRecipientChoice(
    val holderId: String,
    val holderName: String,
    val holderRole: WalletHolderRole,
    val partyId: String? = null,
    val phone: String = "",
    val code: String = "",
    val badge: String = ""
)

/**
 * Dedicated Clutter-Free Card Generator Screen (توليد الكروت السريع ⚡)
 * Supports:
 * 1. Print Mode (PDF / Paper A4 sheets) - 100% preserved behavior.
 * 2. Digital Wallet Mode (`wallet_vouchers`) - Direct MikroTik injection + cloud wallet deposit +
 *    automatic IFRS accounting entry at Wholesale Price (`wholesalePriceMinor`) + 1-Tap WhatsApp notification.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickCardGeneratorScreen(
    viewModel: CardStudioViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToCardStudio: () -> Unit,
    modifier: Modifier = Modifier,
    appViewModel: AppViewModel? = null
) {
    val resolvedAppViewModel: AppViewModel = appViewModel ?: viewModel()
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()
    val availablePackages by viewModel.availablePackages.collectAsState()
    val templates by viewModel.templates.collectAsState()
    val accessCodes by resolvedAppViewModel.accessCodes.collectAsState()
    val allParties by resolvedAppViewModel.allParties.collectAsState()

    LaunchedEffect(viewModel) {
        viewModel.userMessage.collect { msg ->
            if (msg.isNotBlank()) {
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    var showAdvancedDetails by remember { mutableStateOf(false) }

    val isDigitalWalletMode = uiState.generationDestinationMode == CardGenerationDestinationMode.DIGITAL_WALLET
    val isExternalWalletMode = uiState.generationDestinationMode == CardGenerationDestinationMode.EXTERNAL_WALLET
    val isPrintMode = uiState.generationDestinationMode == CardGenerationDestinationMode.PRINT_PDF
    var selectedWalletRole by rememberSaveable { mutableStateOf(WalletHolderRole.ADMIN) }
    var selectedRecipientId by rememberSaveable { mutableStateOf("") }
    var selectedPaymentMode by rememberSaveable { mutableStateOf(VoucherTransferPaymentMode.CREDIT) }
    var showRecipientPickerSheet by remember { mutableStateOf(false) }

    var pendingSaveBatch by remember { mutableStateOf<CardBatch?>(null) }
    val saveCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExternalWalletExportFormat.CSV.mimeType)
    ) { uri ->
        val batch = pendingSaveBatch
        pendingSaveBatch = null
        if (uri != null && batch != null) {
            viewModel.saveExternalWalletFileToUri(context, uri, batch, ExternalWalletExportFormat.CSV)
        }
    }
    val saveTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExternalWalletExportFormat.TXT.mimeType)
    ) { uri ->
        val batch = pendingSaveBatch
        pendingSaveBatch = null
        if (uri != null && batch != null) {
            viewModel.saveExternalWalletFileToUri(context, uri, batch, ExternalWalletExportFormat.TXT)
        }
    }
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val batch = pendingSaveBatch
        pendingSaveBatch = null
        if (uri != null && batch != null) {
            viewModel.saveBatchPdfToUri(context, uri, batch)
        }
    }

    val recipientChoices: List<WalletRecipientChoice> = remember(accessCodes, allParties) {
        buildList {
            // Agents from accessCodes
            accessCodes
                .filter { it.role == AppUserRole.DISTRIBUTOR_AGENT && it.isActive }
                .forEach { agentCode ->
                    val hId = agentCode.agentId?.takeIf { it.isNotBlank() } ?: agentCode.code
                    val matchedPartyPhone = allParties.firstOrNull {
                        (!agentCode.partyId.isNullOrBlank() && it.id == agentCode.partyId) ||
                            it.name.equals(agentCode.agentName, ignoreCase = true)
                    }?.phone.orEmpty()
                    add(
                        WalletRecipientChoice(
                            holderId = hId,
                            holderName = agentCode.agentName.ifBlank { agentCode.code },
                            holderRole = WalletHolderRole.AGENT,
                            partyId = agentCode.partyId,
                            phone = agentCode.agentPhone.ifBlank { matchedPartyPhone },
                            code = agentCode.code,
                            badge = agentCode.code
                        )
                    )
                }

            val seenPosPartyIds = mutableSetOf<String>()

            // POS from accessCodes (strictly bound by financial partyId)
            accessCodes
                .filter { it.role == AppUserRole.POS_MERCHANT && it.isActive }
                .forEach { posCode ->
                    val matchedParty = allParties.firstOrNull {
                        (!posCode.partyId.isNullOrBlank() && it.id == posCode.partyId) ||
                            (posCode.partyName.isNotBlank() && it.name.trim().equals(posCode.partyName.trim(), ignoreCase = true))
                    }
                    val resolvedPartyId = posCode.partyId?.takeIf { it.isNotBlank() } ?: matchedParty?.id
                    if (!resolvedPartyId.isNullOrBlank() && seenPosPartyIds.add(resolvedPartyId)) {
                        add(
                            WalletRecipientChoice(
                                holderId = resolvedPartyId,
                                holderName = posCode.partyName.ifBlank { matchedParty?.name.orEmpty().ifBlank { posCode.code } },
                                holderRole = WalletHolderRole.POS,
                                partyId = resolvedPartyId,
                                phone = matchedParty?.phone.orEmpty(),
                                code = posCode.code,
                                badge = posCode.code
                            )
                        )
                    }
                }

            // Customer parties not already in list
            allParties
                .filter { it.isCustomer && it.isActive && it.id !in seenPosPartyIds }
                .forEach { party ->
                    seenPosPartyIds.add(party.id)
                    add(
                        WalletRecipientChoice(
                            holderId = party.id,
                            holderName = party.name,
                            holderRole = WalletHolderRole.POS,
                            partyId = party.id,
                            phone = party.phone,
                            code = "",
                            badge = ""
                        )
                    )
                }
        }
    }

    val filteredRecipients = remember(recipientChoices, selectedWalletRole) {
        recipientChoices.filter { it.holderRole == selectedWalletRole }
    }

    LaunchedEffect(filteredRecipients, selectedWalletRole) {
        if (selectedWalletRole == WalletHolderRole.ADMIN) {
            selectedRecipientId = "ADMIN"
        } else if (selectedRecipientId.isBlank() || filteredRecipients.none { it.holderId == selectedRecipientId }) {
            selectedRecipientId = filteredRecipients.firstOrNull()?.holderId.orEmpty()
        }
    }

    val selectedRecipient = remember(filteredRecipients, selectedRecipientId) {
        filteredRecipients.firstOrNull { it.holderId == selectedRecipientId }
    }

    val selectedPackage = remember(availablePackages, uiState.batchProfileInput, uiState.editingTemplate) {
        availablePackages.firstOrNull {
            it.profileName == uiState.batchProfileInput || it.name == uiState.editingTemplate.targetPackageName
        } ?: availablePackages.firstOrNull()
    }

    val effectiveRetailMinor = remember(selectedPackage, uiState.editingTemplate) {
        selectedPackage?.retailPriceMinor?.takeIf { it > 0L }
            ?: (uiState.editingTemplate.priceText.filter { it.isDigit() }.toLongOrNull()?.times(100L) ?: 0L)
    }
    val effectiveWholesaleMinor = remember(selectedPackage, effectiveRetailMinor) {
        selectedPackage?.wholesalePriceMinor?.takeIf { it > 0L } ?: effectiveRetailMinor
    }
    val totalWholesaleMinor = effectiveWholesaleMinor * uiState.batchCountInput.toLong()
    var showFullSheetPreview by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color(0xFF090D16),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "توليد الكروت السريع ⚡",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White
                            )
                        }
                        Text(
                            text = when {
                                uiState.completedBatchSummary != null -> "ملخص الدفعة المنجزة وجاهزية التصدير والطباعة"
                                isExternalWalletMode -> "توليد أكواد مشفّرة وتصديرها لمحفظة خارجية (CSV / TXT)"
                                isDigitalWalletMode -> "توليد وحقن مباشر في الميكروتك والمحفظة الرقمية السحابية"
                                else -> "إنشاء كروت وحقنها فوراً في الراوتر أو تجهيزها للطباعة"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF94A3B8)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack, modifier = Modifier.testTag("btn_back_card_generator")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "الرجوع",
                            tint = Color.White
                        )
                    }
                },
                actions = {
                    if (uiState.completedBatchSummary == null && !isDigitalWalletMode && !isExternalWalletMode) {
                        IconButton(
                            onClick = { showFullSheetPreview = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("btn_quick_gen_sheet_preview")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Preview,
                                contentDescription = "معاينة ورقة الطباعة",
                                tint = BrandCyanPrimary
                            )
                        }
                    }
                    Surface(
                        color = Color(0xFF1E293B),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .clickable { onNavigateToCardStudio() }
                            .testTag("btn_open_card_studio")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Palette, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(15.dp))
                            Text("استوديو التصاميم", fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0F172A))
            )
            if (showFullSheetPreview) {
                com.example.ui.cardstudio.FullSheetPreviewDialog(
                    template = uiState.editingTemplate,
                    pageFormat = uiState.selectedPrintFormat,
                    onDismiss = { showFullSheetPreview = false },
                    onExportSamplePdf = { viewModel.previewAndSaveSamplePdf(context) },
                    isExportingPdf = uiState.isGeneratingPdf
                )
            }
        }
    ) { innerPadding ->
        val completedSummary = uiState.completedBatchSummary
        if (completedSummary != null) {
            QuickCardBatchSuccessView(
                summary = completedSummary,
                isGeneratingPdf = uiState.isGeneratingPdf,
                onSaveCsv = { batch ->
                    pendingSaveBatch = batch
                    saveCsvLauncher.launch(
                        ExternalWalletFileExporter.suggestedFileName(batch, ExternalWalletExportFormat.CSV)
                    )
                },
                onShareCsv = { batch ->
                    viewModel.shareExternalWalletFile(context, batch, ExternalWalletExportFormat.CSV)
                },
                onSaveTxt = { batch ->
                    pendingSaveBatch = batch
                    saveTxtLauncher.launch(
                        ExternalWalletFileExporter.suggestedFileName(batch, ExternalWalletExportFormat.TXT)
                    )
                },
                onShareTxt = { batch ->
                    viewModel.shareExternalWalletFile(context, batch, ExternalWalletExportFormat.TXT)
                },
                onPrintPdf = { batch ->
                    viewModel.exportAndSharePdf(context, batch)
                },
                onSavePdf = { batch ->
                    pendingSaveBatch = batch
                    savePdfLauncher.launch(com.example.util.CardPdfDocumentGenerator.suggestedBatchPdfFileName(batch))
                },
                onShareRsc = { batch ->
                    viewModel.shareMikrotikScript(context, batch)
                },
                onOpenCardStudio = {
                    viewModel.selectTab(com.example.ui.cardstudio.CardStudioTab.BATCHES)
                    onNavigateToCardStudio()
                },
                onSendWalletWhatsApp = { walletSummary ->
                    val netConfig = resolvedAppViewModel.networkRepository.config.value
                    val msg = SmartVoucherParser.buildWalletRechargeWhatsAppMessage(
                        summary = walletSummary,
                        networkName = resolvedAppViewModel.resolveCurrentNetworkName(),
                        supportPhone = netConfig.supportPhone
                    )
                    WhatsAppDispatcher.sendTextMessage(
                        context = context,
                        phoneNumber = walletSummary.recipientPhone,
                        message = msg
                    )
                },
                onStartNewBatch = { viewModel.startNewBatch() },
                modifier = Modifier.padding(innerPadding)
            )
        } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ==========================================
            // 0. وجهة التوليد (طباعة PDF / محفظة داخلية / محفظة خارجية CSV-TXT)
            // ==========================================
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0xFF1E293B))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "وجهة التوليد (نوع الكروت):",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Mode 1: Print PDF / Paper
                        Surface(
                            color = if (isPrintMode) Color(0xFF0F2B48) else Color(0xFF1E293B),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.5.dp, if (isPrintMode) BrandCyanPrimary else Color(0xFF334155)),
                            modifier = Modifier
                                .weight(1f)
                                .clickable(enabled = !uiState.isActionBusy) {
                                    viewModel.selectGenerationDestinationMode(CardGenerationDestinationMode.PRINT_PDF)
                                }
                                .testTag("mode_print_pdf")
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Print,
                                    contentDescription = null,
                                    tint = if (isPrintMode) BrandCyanPrimary else Color.LightGray,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column {
                                    Text(
                                        text = "توليد للطباعة (PDF)",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isPrintMode) Color.White else Color.LightGray
                                    )
                                    Text(
                                        text = "ورق A4 / قوالب طباعة",
                                        fontSize = 9.5.sp,
                                        color = if (isPrintMode) Color(0xFFBAE6FD) else Color.Gray
                                    )
                                }
                            }
                        }

                        // Mode 2: Internal Digital Wallet
                        Surface(
                            color = if (isDigitalWalletMode) Color(0xFF064E3B) else Color(0xFF1E293B),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.5.dp, if (isDigitalWalletMode) SemanticIncomeGreen else Color(0xFF334155)),
                            modifier = Modifier
                                .weight(1f)
                                .clickable(enabled = !uiState.isActionBusy) {
                                    viewModel.selectGenerationDestinationMode(CardGenerationDestinationMode.DIGITAL_WALLET)
                                }
                                .testTag("mode_digital_wallet")
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AccountBalanceWallet,
                                    contentDescription = null,
                                    tint = if (isDigitalWalletMode) SemanticIncomeGreen else Color.LightGray,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column {
                                    Text(
                                        text = "محفظة رقمية داخلية",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isDigitalWalletMode) Color.White else Color.LightGray
                                    )
                                    Text(
                                        text = "خزينة / وكيل / نقطة بيع",
                                        fontSize = 9.5.sp,
                                        color = if (isDigitalWalletMode) Color(0xFFA7F3D0) else Color.Gray
                                    )
                                }
                            }
                        }
                    }

                    // Mode 3: External Digital Wallet (CSV / TXT)
                    Surface(
                        color = if (isExternalWalletMode) Color(0xFF2E1065) else Color(0xFF1E293B),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            width = 1.5.dp,
                            color = if (isExternalWalletMode) Color(0xFFA855F7) else Color(0xFF334155)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !uiState.isActionBusy) {
                                viewModel.selectGenerationDestinationMode(CardGenerationDestinationMode.EXTERNAL_WALLET)
                            }
                            .testTag("mode_external_wallet")
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 12.dp, horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.TableChart,
                                contentDescription = null,
                                tint = if (isExternalWalletMode) Color(0xFFD8B4FE) else Color.LightGray,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "تصدير لمحفظة خارجية (CSV / TXT)",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isExternalWalletMode) Color.White else Color.LightGray
                                )
                                Text(
                                    text = "ملفات قياسية لـ Excel ومنصات الدفع الإلكتروني مع حماية من الطباعة المكررة",
                                    fontSize = 10.sp,
                                    color = if (isExternalWalletMode) Color(0xFFE9D5FF) else Color.Gray
                                )
                            }
                            if (isExternalWalletMode) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFFD8B4FE),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // ==========================================
            // 1. نظام التشغيل المستهدف (هوتسبوت أو يوزرمانجر)
            // ==========================================
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0xFF1E293B))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "1. نوع النظام المستهدف في المايكروتك:",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val isHotspot = uiState.selectedSystemTarget == CardSystemTarget.HOTSPOT
                        Surface(
                            color = if (isHotspot) Color(0xFF064E3B) else Color(0xFF1E293B),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.5.dp, if (isHotspot) SemanticIncomeGreen else Color(0xFF334155)),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { viewModel.selectSystemTarget(CardSystemTarget.HOTSPOT) }
                                .testTag("target_hotspot")
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Wifi,
                                    contentDescription = null,
                                    tint = if (isHotspot) SemanticIncomeGreen else Color.LightGray,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column {
                                    Text(
                                        text = "الهوتسبوت (Hotspot)",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isHotspot) Color.White else Color.LightGray
                                    )
                                    Text(
                                        text = "/ip/hotspot/user",
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (isHotspot) Color(0xFFA7F3D0) else Color.Gray
                                    )
                                }
                            }
                        }

                        val isUserMgr = uiState.selectedSystemTarget == CardSystemTarget.USER_MANAGER
                        Surface(
                            color = if (isUserMgr) Color(0xFF1E3A8A) else Color(0xFF1E293B),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.5.dp, if (isUserMgr) BrandCyanPrimary else Color(0xFF334155)),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { viewModel.selectSystemTarget(CardSystemTarget.USER_MANAGER) }
                                .testTag("target_user_manager")
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Router,
                                    contentDescription = null,
                                    tint = if (isUserMgr) BrandCyanPrimary else Color.LightGray,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column {
                                    Text(
                                        text = "اليوزرمانجر (UserMgr)",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isUserMgr) Color.White else Color.LightGray
                                    )
                                    Text(
                                        text = if (uiState.userManagerRouterVersion >= 7) "/user-manager/user" else "/tool/user-manager",
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (isUserMgr) Color(0xFFBAE6FD) else Color.Gray
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = uiState.selectedSystemTarget == CardSystemTarget.USER_MANAGER) {
                        Surface(
                            color = Color(0xFF0F172A),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "إعدادات اليوزرمانجر (RouterOS v6 / v7):",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = BrandCyanPrimary
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val isV7 = uiState.userManagerRouterVersion >= 7
                                    FilterChip(
                                        selected = isV7,
                                        onClick = { viewModel.selectUserManagerRouterVersion(7) },
                                        label = { Text("RouterOS v7 (الحديث)", fontSize = 11.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = Color(0xFF1E3A8A),
                                            selectedLabelColor = Color.White,
                                            labelColor = Color.LightGray
                                        ),
                                        modifier = Modifier.weight(1f).testTag("um_version_v7")
                                    )
                                    FilterChip(
                                        selected = !isV7,
                                        onClick = { viewModel.selectUserManagerRouterVersion(6) },
                                        label = { Text("RouterOS v6 (التقليدي)", fontSize = 11.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = Color(0xFF1E3A8A),
                                            selectedLabelColor = Color.White,
                                            labelColor = Color.LightGray
                                        ),
                                        modifier = Modifier.weight(1f).testTag("um_version_v6")
                                    )
                                }

                                if (uiState.userManagerRouterVersion < 7) {
                                    OutlinedTextField(
                                        value = uiState.userManagerV6Customer,
                                        onValueChange = { viewModel.updateUserManagerV6Customer(it) },
                                        label = { Text("اسم العميل في v6 (customer)", fontSize = 11.sp) },
                                        placeholder = { Text("admin", fontSize = 11.sp) },
                                        singleLine = true,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = Color.White,
                                            unfocusedTextColor = Color.White,
                                            focusedBorderColor = BrandCyanPrimary,
                                            unfocusedBorderColor = Color(0xFF334155),
                                            focusedLabelColor = BrandCyanPrimary,
                                            unfocusedLabelColor = Color.Gray
                                        ),
                                        modifier = Modifier.fillMaxWidth().testTag("um_v6_customer_input")
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(
                                        onClick = { viewModel.refreshRouterUserManagerProfiles() },
                                        enabled = !uiState.isLoadingUserManagerProfiles,
                                        modifier = Modifier.testTag("fetch_um_profiles_button")
                                    ) {
                                        if (uiState.isLoadingUserManagerProfiles) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = BrandCyanPrimary
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.Refresh,
                                                contentDescription = "جلب بروفايلات اليوزرمانجر من الراوتر",
                                                tint = BrandCyanPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "جلب بروفايلات اليوزرمانجر من الراوتر",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = BrandCyanPrimary
                                        )
                                    }
                                    if (uiState.routerUserManagerProfiles.isNotEmpty()) {
                                        Text(
                                            text = "${uiState.routerUserManagerProfiles.size} بروفايل",
                                            fontSize = 10.5.sp,
                                            color = SemanticIncomeGreen
                                        )
                                    }
                                }

                                if (uiState.routerUserManagerProfiles.isNotEmpty()) {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        itemsIndexed(uiState.routerUserManagerProfiles, key = { index, item -> safeLazyKey("${item.id}_${item.name}", index) }) { _, profile ->
                                            val isPicked = uiState.batchProfileInput == profile.name
                                            FilterChip(
                                                selected = isPicked,
                                                onClick = { viewModel.applyRouterUserManagerProfileName(profile.name) },
                                                label = {
                                                    val details = listOfNotNull(
                                                        profile.validity.takeIf { it.isNotBlank() },
                                                        profile.price.takeIf { it.isNotBlank() }
                                                    ).joinToString(" • ")
                                                    Text(
                                                        text = if (details.isBlank()) profile.name else "${profile.name} ($details)",
                                                        fontSize = 11.sp
                                                    )
                                                },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = Color(0xFF064E3B),
                                                    selectedLabelColor = Color.White,
                                                    labelColor = Color.LightGray
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ==========================================
            // 2. اختيار الباقة (Package Selection)
            // ==========================================
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0xFF1E293B))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "2. اختيار باقة الشبكة:",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "${availablePackages.size} باقة معرّفة",
                            fontSize = 11.sp,
                            color = BrandCyanPrimary
                        )
                    }

                    if (availablePackages.isEmpty()) {
                        Surface(
                            color = Color(0xFF1E293B),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Inventory, contentDescription = null, tint = SemanticWarningAmber)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "لا توجد باقات معرّفة حالياً. سيتم استخدام باقة افتراضية (500 ريال)",
                                    fontSize = 12.sp,
                                    color = Color.LightGray
                                )
                            }
                        }
                    } else {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            itemsIndexed(availablePackages, key = { index, item -> safeLazyKey(item.id, index) }) { _, pkg ->
                                val isSelected = uiState.batchProfileInput == pkg.profileName || uiState.editingTemplate.targetPackageName == pkg.name
                                Surface(
                                    color = if (isSelected) Color(0xFF0F2B48) else Color(0xFF1E293B),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.5.dp, if (isSelected) BrandCyanPrimary else Color(0xFF334155)),
                                    modifier = Modifier
                                        .width(178.dp)
                                        .clickable { viewModel.selectPackageForGeneration(pkg) }
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = pkg.name,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                maxLines = 1
                                            )
                                            if (isSelected) {
                                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(16.dp))
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(4.dp))
                                        val retailVal = pkg.retailPriceMinor / 100L
                                        val wholesaleVal = (pkg.wholesalePriceMinor.takeIf { it > 0L } ?: pkg.retailPriceMinor) / 100L
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "بيع: $retailVal ر.ي",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = SemanticIncomeGreen
                                            )
                                            Text(
                                                text = "جملة: $wholesaleVal",
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = BrandCyanPrimary
                                            )
                                        }

                                        Spacer(modifier = Modifier.height(2.dp))
                                        val quotaVal = pkg.quotaMb
                                        val uptimeVal = pkg.uptimeHours
                                        Text(
                                            text = "${if (quotaVal > 0) "$quotaVal ميجا" else "مفتوح"} • ${if (uptimeVal > 0) "$uptimeVal س" else "صلاحية 30 يوم"}",
                                            fontSize = 10.sp,
                                            color = Color.LightGray
                                        )
                                        Text(
                                            text = "بروفايل: ${pkg.profileName}",
                                            fontSize = 9.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = Color.Gray
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ==========================================
            // 3. في وضع الطباعة: اختيار قالب الطباعة (A4)
            //    في وضع المحفظة الرقمية: تحديد المحفظة المستلمة ونوع العملية المالية
            //    في وضع المحفظة الخارجية: اختيار أسلوب التصدير والحقن
            // ==========================================
            if (isPrintMode) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color(0xFF1E293B))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "3. اختيار مظهر وقالب الكرت (للطباعة A4):",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "القالب النشط: ${uiState.editingTemplate.name}",
                                fontSize = 11.sp,
                                color = BrandCyanPrimary,
                                maxLines = 1
                            )
                        }

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            itemsIndexed(templates, key = { index, item -> safeLazyKey(item.id, index) }) { _, tpl ->
                                val isSelected = uiState.editingTemplate.id == tpl.id
                                Surface(
                                    color = if (isSelected) Color(0xFF0B243B) else Color(0xFF1E293B),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.5.dp, if (isSelected) BrandCyanPrimary else Color(0xFF334155)),
                                    modifier = Modifier
                                        .width(160.dp)
                                        .clickable { viewModel.selectTemplate(tpl) }
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = tpl.name,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                maxLines = 1
                                            )
                                            if (isSelected) {
                                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(15.dp))
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(6.dp))

                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(28.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(
                                                    Brush.horizontalGradient(
                                                        listOf(Color(tpl.backgroundColorHex), Color(tpl.gradientEndColorHex))
                                                    )
                                                )
                                                .border(0.5.dp, Color(tpl.primaryColorHex), RoundedCornerShape(4.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "820001",
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp,
                                                color = Color.White
                                            )
                                        }

                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = if (!tpl.customBackgroundImagePath.isNullOrBlank()) "🖼️ قالب استديو مخصص" else "🎨 سمة ${tpl.themePreset.name}",
                                            fontSize = 9.sp,
                                            color = Color.LightGray
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (isExternalWalletMode) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color(0xFFA855F7).copy(alpha = 0.55f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "3. طريقة تنفيذ وتصدير دفعة المحفظة الخارجية:",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )

                        ExternalWalletExecutionMode.entries.forEach { execMode ->
                            val selected = uiState.externalWalletExecutionMode == execMode
                            val tag = if (execMode == ExternalWalletExecutionMode.INJECT_AND_EXPORT) {
                                "ext_wallet_mode_inject"
                            } else {
                                "ext_wallet_mode_rsc"
                            }
                            Surface(
                                color = if (selected) Color(0xFF2E1065) else Color(0xFF1E293B),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.5.dp,
                                    if (selected) Color(0xFFA855F7) else Color(0xFF334155)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !uiState.isActionBusy) {
                                        viewModel.selectExternalWalletExecutionMode(execMode)
                                    }
                                    .testTag(tag)
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = if (execMode == ExternalWalletExecutionMode.INJECT_AND_EXPORT) {
                                            Icons.Default.Bolt
                                        } else {
                                            Icons.Default.ContentCopy
                                        },
                                        contentDescription = null,
                                        tint = if (selected) Color(0xFFD8B4FE) else Color.LightGray,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = execMode.titleAr,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                        Text(
                                            text = execMode.subtitleAr,
                                            fontSize = 10.sp,
                                            color = if (selected) Color(0xFFE9D5FF) else Color(0xFF94A3B8)
                                        )
                                    }
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = Color(0xFFD8B4FE),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = "ستظهر بعد التنفيذ أزرار منفصلة لحفظ ومشاركة ملف CSV (UTF-8 BOM) وملف TXT مباشرة.",
                            fontSize = 10.5.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }
            } else {
                // Digital Wallet Destination Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "3. تحديد المحفظة المستلمة 👛:",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )

                        // 3 Role Destinations: ADMIN, AGENT, POS
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val roleOptions = listOf(
                                Triple(WalletHolderRole.ADMIN, "خزينة المالك", Icons.Default.AccountBalanceWallet),
                                Triple(WalletHolderRole.AGENT, "محفظة وكيل", Icons.Default.LocalShipping),
                                Triple(WalletHolderRole.POS, "نقطة بيع", Icons.Default.Storefront)
                            )
                            roleOptions.forEach { (role, title, icon) ->
                                val isRoleSelected = selectedWalletRole == role
                                val tag = when (role) {
                                    WalletHolderRole.ADMIN -> "wallet_dest_admin"
                                    WalletHolderRole.AGENT -> "wallet_dest_agent"
                                    WalletHolderRole.POS -> "wallet_dest_pos"
                                }
                                Surface(
                                    color = if (isRoleSelected) Color(0xFF064E3B) else Color(0xFF1E293B),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        1.5.dp,
                                        if (isRoleSelected) SemanticIncomeGreen else Color(0xFF334155)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { selectedWalletRole = role }
                                        .testTag(tag)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = null,
                                            tint = if (isRoleSelected) SemanticIncomeGreen else Color.LightGray,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = title,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isRoleSelected) Color.White else Color.LightGray,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }

                        if (selectedWalletRole == WalletHolderRole.ADMIN) {
                            Surface(
                                color = Color(0xFF0F172A),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, Color(0xFF334155)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = SemanticIncomeGreen, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = "سيتم إيداع الكروت مباشرة في خزينة المالك الرئيسية (ADMIN) وإضافتها لعداد المخزن دون تسجيل مديونية على الوكلاء.",
                                        fontSize = 11.5.sp,
                                        color = Color.LightGray
                                    )
                                }
                            }
                        } else {
                            // Agent or POS selection + Payment Mode (CASH / CREDIT)
                            Text(
                                text = if (selectedWalletRole == WalletHolderRole.AGENT) "اختر الوكيل المستلم:" else "اختر نقطة البيع المستلمة:",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = BrandCyanPrimary
                            )

                            if (filteredRecipients.isEmpty()) {
                                Surface(
                                    color = SemanticWarningAmber.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.5f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = if (selectedWalletRole == WalletHolderRole.AGENT) {
                                            "لا يوجد وكلاء نشطون حالياً. يرجى إضافة وكيل من شاشة الفريق أولاً."
                                        } else {
                                            "لا توجد نقاط بيع أو عملاء مسجلون حالياً. يرجى إضافتهم أولاً."
                                        },
                                        color = SemanticWarningAmber,
                                        fontSize = 11.5.sp,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            } else {
                                WalletRecipientSelectorField(
                                    role = selectedWalletRole,
                                    selectedRecipient = selectedRecipient,
                                    totalCount = filteredRecipients.size,
                                    onClick = { showRecipientPickerSheet = true }
                                )
                            }

                            Text(
                                text = "نوع العملية المالية (بسعر الجملة):",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                val isCredit = selectedPaymentMode == VoucherTransferPaymentMode.CREDIT
                                val isCash = selectedPaymentMode == VoucherTransferPaymentMode.CASH

                                Surface(
                                    color = if (isCredit) SemanticWarningAmber.copy(alpha = 0.18f) else Color(0xFF1E293B),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        1.2.dp,
                                        if (isCredit) SemanticWarningAmber else Color(0xFF334155)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { selectedPaymentMode = VoucherTransferPaymentMode.CREDIT }
                                        .testTag("wallet_payment_credit")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Icon(
                                            Icons.Default.CreditScore,
                                            contentDescription = null,
                                            tint = if (isCredit) SemanticWarningAmber else Color.LightGray,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "آجل / دين (CREDIT)",
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (isCredit) SemanticWarningAmber else Color.LightGray,
                                            fontSize = 12.sp
                                        )
                                    }
                                }

                                Surface(
                                    color = if (isCash) SemanticIncomeGreen.copy(alpha = 0.18f) else Color(0xFF1E293B),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        1.2.dp,
                                        if (isCash) SemanticIncomeGreen else Color(0xFF334155)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { selectedPaymentMode = VoucherTransferPaymentMode.CASH }
                                        .testTag("wallet_payment_cash")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Icon(
                                            Icons.Default.Payments,
                                            contentDescription = null,
                                            tint = if (isCash) SemanticIncomeGreen else Color.LightGray,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "نقداً (CASH)",
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (isCash) SemanticIncomeGreen else Color.LightGray,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }

                            // Wholesale Accounting Preview Box
                            Surface(
                                color = Color(0xFF0F172A),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("سعر الجملة للكرت الواحد:", fontSize = 11.5.sp, color = Color.LightGray)
                                        Text(
                                            text = Money(effectiveWholesaleMinor, CurrencyCode.FUNCTIONAL).format(),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("إجمالي القيد المحاسبي (${uiState.batchCountInput} كرت):", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.LightGray)
                                        Text(
                                            text = Money(totalWholesaleMinor, CurrencyCode.FUNCTIONAL).format(),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = BrandCyanPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ==========================================
            // 4. عدد الكروت المطلوبة (Card Count)
            // ==========================================
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0xFF1E293B))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = when {
                            isExternalWalletMode -> "4. عدد الكروت المطلوبة للتصدير للمحفظة الخارجية:"
                            isDigitalWalletMode -> "4. عدد الكروت الرقمية المطلوبة للتوليد:"
                            else -> "4. عدد الكروت المطلوبة للتوليد:"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    // Quick Chips: Wallet modes focus on commercial presets (50, 100, 200); Print includes A4 presets (24, 42)
                    val presetCounts = if (isDigitalWalletMode || isExternalWalletMode) {
                        listOf(50, 100, 200)
                    } else {
                        listOf(24, 42, 50, 100, 200)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        presetCounts.forEach { cnt ->
                            FilterChip(
                                selected = uiState.batchCountInput == cnt,
                                onClick = { viewModel.updateBatchConfig(count = cnt) },
                                label = {
                                    Text(
                                        text = when {
                                            isPrintMode && cnt == 24 -> "24 كرت (ورقة A4 كاملة 3×8) ⭐"
                                            isPrintMode && cnt == 42 -> "42 كرت (ورقة A4 شريط 3×14)"
                                            else -> "$cnt كرت"
                                        },
                                        fontSize = 11.sp
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BrandCyanPrimary,
                                    selectedLabelColor = Color.Black
                                ),
                                modifier = Modifier.testTag("qty_preset_$cnt")
                            )
                        }
                    }

                    // Stepper + Custom Number Input
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    val next = (uiState.batchCountInput - 10).coerceAtLeast(1)
                                    viewModel.updateBatchConfig(count = next)
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF1E293B))
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = "إنقاص 10", tint = Color.White)
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            OutlinedTextField(
                                value = uiState.batchCountInput.toString(),
                                onValueChange = { str ->
                                    val num = str.toIntOrNull() ?: 1
                                    viewModel.updateBatchConfig(count = num.coerceIn(1, 5000))
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                textStyle = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 16.sp
                                ),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = BrandCyanPrimary,
                                    unfocusedBorderColor = Color(0xFF334155),
                                    focusedContainerColor = Color(0xFF0F172A),
                                    unfocusedContainerColor = Color(0xFF0F172A)
                                ),
                                modifier = Modifier.width(110.dp)
                            )

                            Spacer(modifier = Modifier.width(8.dp))

                            IconButton(
                                onClick = {
                                    val next = (uiState.batchCountInput + 10).coerceAtMost(5000)
                                    viewModel.updateBatchConfig(count = next)
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF1E293B))
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "زيادة 10", tint = Color.White)
                            }
                        }

                        Text(
                            text = "الإجمالي: ${uiState.batchCountInput} كرت",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = SemanticIncomeGreen
                        )
                    }
                }
            }

            // ==========================================
            // 5. تفاصيل الكود والبادئة (Expandable Specs)
            // ==========================================
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color(0xFF1E293B))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAdvancedDetails = !showAdvancedDetails },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "5. معايير الأكواد وكلمة المرور ⚙️",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "توليد مشفّر (${uiState.batchUserLengthInput} خانات) • ${uiState.batchCharacterSet.displayNameAr} • بادئة (${uiState.batchPrefixInput.ifBlank { "بدون" }})",
                                fontSize = 11.sp,
                                color = Color.LightGray
                            )
                        }
                        Text(
                            text = if (showAdvancedDetails) "إخفاء ▴" else "تعديل ▾",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = BrandCyanPrimary
                        )
                    }

                    if (showAdvancedDetails) {
                        HorizontalDividerClean()

                        OutlinedTextField(
                            value = uiState.batchTitleInput,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("عنوان الدفعة (تلقائي - للعرض فقط)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = BrandCyanPrimary,
                                unfocusedBorderColor = Color(0xFF334155),
                                focusedLabelColor = BrandCyanPrimary,
                                unfocusedLabelColor = Color.Gray
                            )
                        )
                        Text(
                            text = "تعليق MikroTik (ASCII): ${uiState.mikrotikCommentPreview}",
                            color = BrandCyanPrimary,
                            fontSize = 11.sp
                        )
                        OutlinedTextField(
                            value = uiState.internalNoteInput,
                            onValueChange = { viewModel.updateBatchConfig(internalNote = it) },
                            label = { Text("ملاحظة داخلية (تظهر في التطبيق فقط)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = BrandCyanPrimary,
                                unfocusedBorderColor = Color(0xFF334155),
                                focusedLabelColor = BrandCyanPrimary,
                                unfocusedLabelColor = Color.Gray
                            )
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = uiState.batchPrefixInput,
                                onValueChange = { viewModel.updateBatchConfig(prefix = it) },
                                label = { Text("بادئة الكود (مثال: 82)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = BrandCyanPrimary,
                                    unfocusedBorderColor = Color(0xFF334155),
                                    focusedLabelColor = BrandCyanPrimary,
                                    unfocusedLabelColor = Color.Gray
                                )
                            )

                            Column(modifier = Modifier.weight(1f)) {
                                Text("طول الكود: ${uiState.batchUserLengthInput} خانات", fontSize = 11.sp, color = Color.LightGray)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(top = 4.dp)
                                ) {
                                    IconButton(
                                        onClick = {
                                            val len = (uiState.batchUserLengthInput - 1).coerceAtLeast(4)
                                            viewModel.updateBatchConfig(userLength = len)
                                        },
                                        modifier = Modifier.size(36.dp).background(Color(0xFF1E293B), RoundedCornerShape(6.dp))
                                    ) {
                                        Icon(Icons.Default.Remove, contentDescription = "تقليص", tint = Color.White, modifier = Modifier.size(16.dp))
                                    }

                                    Surface(
                                        color = Color(0xFF0F172A),
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(1.dp, Color(0xFF334155)),
                                        modifier = Modifier.weight(1f).height(36.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = "${uiState.batchUserLengthInput} أرقام",
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                        }
                                    }

                                    IconButton(
                                        onClick = {
                                            val len = (uiState.batchUserLengthInput + 1).coerceAtMost(12)
                                            viewModel.updateBatchConfig(userLength = len)
                                        },
                                        modifier = Modifier.size(36.dp).background(Color(0xFF1E293B), RoundedCornerShape(6.dp))
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = "زيادة", tint = Color.White, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }

                        // Quick Cryptographic Code Length Presets (8 default, 10, 12)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("أطوال قياسية آمنة:", fontSize = 11.sp, color = Color(0xFF94A3B8))
                            listOf(8, 10, 12).forEach { presetLen ->
                                FilterChip(
                                    selected = uiState.batchUserLengthInput == presetLen,
                                    onClick = { viewModel.updateBatchConfig(userLength = presetLen) },
                                    label = {
                                        Text(
                                            text = if (presetLen == 8) "8 خانات (افتراضي)" else "$presetLen خانات",
                                            fontSize = 11.sp
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = BrandCyanPrimary,
                                        selectedLabelColor = Color.Black
                                    ),
                                    modifier = Modifier.testTag("code_length_preset_$presetLen")
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = uiState.batchPasswordPattern == PasswordPattern.SAME_AS_USERNAME,
                                onClick = { viewModel.updateBatchConfig(pattern = PasswordPattern.SAME_AS_USERNAME) },
                                label = { Text("المستخدم = كلمة المرور", fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandCyanPrimary, selectedLabelColor = Color.Black)
                            )
                            FilterChip(
                                selected = uiState.batchPasswordPattern == PasswordPattern.NUMBERS_ONLY,
                                onClick = { viewModel.updateBatchConfig(pattern = PasswordPattern.NUMBERS_ONLY) },
                                label = { Text("كلمة مرور منفصلة", fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandCyanPrimary, selectedLabelColor = Color.Black)
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = uiState.batchCharacterSet == CardCharacterSet.NUMBERS_ONLY,
                                onClick = { viewModel.updateBatchConfig(characterSet = CardCharacterSet.NUMBERS_ONLY) },
                                label = { Text("أرقام عشوائية مشفّرة (8+ أرقام)", fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandCyanPrimary, selectedLabelColor = Color.Black),
                                modifier = Modifier.testTag("charset_numeric")
                            )
                            FilterChip(
                                selected = uiState.batchCharacterSet == CardCharacterSet.UPPERCASE_ALPHANUMERIC,
                                onClick = { viewModel.updateBatchConfig(characterSet = CardCharacterSet.UPPERCASE_ALPHANUMERIC) },
                                label = { Text("أرقام وحروف آمنة (بدون 0,O,1,I,L)", fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandCyanPrimary, selectedLabelColor = Color.Black),
                                modifier = Modifier.testTag("charset_alphanumeric")
                            )
                        }

                        Surface(
                            color = Color(0xFF0F172A),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, Color(0xFF1E293B)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = SemanticIncomeGreen,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "تشفير SecureRandom: يمنع الصفر البادئ، والتسلسلات (1234/9876)، والتكرار (555/121212)، ويضمن عدم تكرار أي كود عبر جميع الدفعات السابقة.",
                                    fontSize = 10.5.sp,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                        }
                    }
                }
            }

            // ==========================================
            // 6. Action Execution Buttons (أزرار التنفيذ - محمية بقفل منع التكرار)
            // ==========================================
            if (isDigitalWalletMode) {
                Button(
                    onClick = {
                        if (selectedWalletRole != WalletHolderRole.ADMIN && selectedRecipient == null) {
                            Toast.makeText(
                                context,
                                "يرجى اختيار المستلم (الوكيل أو نقطة البيع) أولاً",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@Button
                        }
                        val targetHolderId = if (selectedWalletRole == WalletHolderRole.ADMIN) {
                            "ADMIN"
                        } else {
                            selectedRecipient?.holderId.orEmpty()
                        }
                        val targetHolderName = if (selectedWalletRole == WalletHolderRole.ADMIN) {
                            "خزينة المالك الرئيسية"
                        } else {
                            selectedRecipient?.holderName.orEmpty()
                        }
                        val targetPartyId = selectedRecipient?.partyId
                        val targetPhone = selectedRecipient?.phone.orEmpty()
                        val targetRole = selectedWalletRole
                        val targetPayMode = selectedPaymentMode

                        viewModel.generateBatchWithAction(
                            andInjectToRouter = true,
                            switchToBatchesTab = false,
                            showSuccessSummary = true,
                            exportDestination = CardBatchExportDestination.INTERNAL_WALLET,
                            onInjectedToRouter = { injectedBatch, stockResult ->
                                resolvedAppViewModel.completeInjectedBatchToDigitalWallet(
                                    batch = injectedBatch,
                                    stockPackageId = stockResult.packageId,
                                    recipientHolderId = targetHolderId,
                                    recipientHolderName = targetHolderName,
                                    recipientHolderRole = targetRole,
                                    recipientPartyId = targetPartyId,
                                    recipientPhone = targetPhone,
                                    paymentMode = targetPayMode,
                                    onSuccess = { summary ->
                                        viewModel.showDigitalWalletSummary(summary, injectedBatch)
                                    },
                                    onError = {
                                        viewModel.releaseSubmissionLock()
                                    }
                                )
                            }
                        )
                    },
                    enabled = !uiState.isActionBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("btn_generate_and_inject_wallet")
                ) {
                    if (uiState.isActionBusy) {
                        CircularProgressIndicator(color = Color.Black, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("جاري التوليد والحقن وتغذية المحفظة...", color = Color.Black, fontWeight = FontWeight.Bold)
                    } else {
                        Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = Color.Black, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        val destLabel = when (selectedWalletRole) {
                            WalletHolderRole.ADMIN -> "خزينة المالك"
                            WalletHolderRole.AGENT -> selectedRecipient?.holderName ?: "محفظة الوكيل"
                            WalletHolderRole.POS -> selectedRecipient?.holderName ?: "محفظة نقطة البيع"
                        }
                        Text(
                            text = "توليد وحقن وإيداع في ($destLabel) ⚡",
                            color = Color.Black,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.sp
                        )
                    }
                }
            } else if (isExternalWalletMode) {
                val willInject = uiState.externalWalletExecutionMode == ExternalWalletExecutionMode.INJECT_AND_EXPORT
                Button(
                    onClick = {
                        viewModel.generateBatchWithAction(
                            andInjectToRouter = willInject,
                            switchToBatchesTab = false,
                            showSuccessSummary = true,
                            exportDestination = CardBatchExportDestination.EXTERNAL_WALLET,
                            externalWalletMode = uiState.externalWalletExecutionMode
                        )
                    },
                    enabled = !uiState.isActionBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA855F7)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("btn_generate_external_wallet")
                ) {
                    if (uiState.isActionBusy) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (willInject) "جاري التوليد والحقن وتجهيز الملف..." else "جاري توليد وتجهيز ملف المحفظة...",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Icon(
                            imageVector = if (willInject) Icons.Default.Bolt else Icons.Default.TableChart,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (willInject) {
                                "حقن في الراوتر وتجهيز ملف المحفظة (CSV/TXT)"
                            } else {
                                "توليد وتجهيز ملف المحفظة + سكربت RSC"
                            },
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.5.sp
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            viewModel.generateBatchWithAction(
                                andInjectToRouter = true,
                                switchToBatchesTab = false,
                                showSuccessSummary = true,
                                exportDestination = CardBatchExportDestination.PRINT_PDF
                            )
                        },
                        enabled = !uiState.isActionBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("btn_generate_and_inject")
                    ) {
                        if (uiState.isActionBusy) {
                            CircularProgressIndicator(color = Color.Black, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("جاري توليد الكروت وحقن الراوتر...", color = Color.Black, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.Bolt, contentDescription = null, tint = Color.Black, modifier = Modifier.size(22.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            val sysLabel = if (uiState.selectedSystemTarget == CardSystemTarget.USER_MANAGER) "اليوزرمانجر" else "الهوتسبوت"
                            Text(
                                text = "توليد وحقن مباشر في $sysLabel ⚡",
                                color = Color.Black,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                viewModel.generateBatchWithAction(
                                    andInjectToRouter = false,
                                    switchToBatchesTab = false,
                                    showSuccessSummary = true,
                                    exportDestination = CardBatchExportDestination.PRINT_PDF
                                )
                            },
                            enabled = !uiState.isActionBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("btn_generate_for_print")
                        ) {
                            Icon(Icons.Default.Print, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("توليد للطباعة (PDF) 🖨️", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }

                        Button(
                            onClick = {
                                viewModel.generateBatchWithAction(
                                    andInjectToRouter = false,
                                    switchToBatchesTab = false,
                                    showSuccessSummary = true,
                                    exportDestination = CardBatchExportDestination.PRINT_PDF
                                ) { batch ->
                                    viewModel.shareMikrotikScript(context, batch)
                                }
                            },
                            enabled = !uiState.isActionBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("btn_generate_rsc")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("سكربت RSC 📜", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
        }
    }

    // Router Direct Injection: In-Progress Dialog
    if (uiState.isInjectingToRouter) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            containerColor = CyberDarkCardElevated,
            icon = {
                Icon(Icons.Default.Bolt, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(36.dp))
            },
            title = {
                Text("جاري حقن الكروت في المايكروتك ⚡", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val progress = uiState.injectProgress
                    if (progress != null && progress.second > 0) {
                        val fraction = com.example.ui.components.safeProgressRatio(progress.first, progress.second)
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                            color = BrandCyanPrimary,
                            trackColor = Color(0xFF1E293B)
                        )
                        Text(
                            text = "تم إرسال ${progress.first} من أصل ${progress.second} كرت عبر API إلى سيرفر الراوتر...",
                            color = Color.LightGray,
                            fontSize = 12.sp
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = BrandCyanPrimary, modifier = Modifier.size(28.dp))
                            Text(
                                text = "جاري التحقق من بروفايل الباقة والاتصال بسيرفر الراوتر...",
                                color = Color.LightGray,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        )
    }

    // Router Direct Injection: Missing Profile Warning Dialog
    val missingProfile = uiState.missingProfileWarning
    if (missingProfile != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissMissingProfileWarning() },
            containerColor = CyberDarkCardElevated,
            icon = {
                Icon(Icons.Default.Warning, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(36.dp))
            },
            title = {
                Text("تنبيه بروفايل الباقة ⚠️", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            },
            text = {
                val isUmWarning = missingProfile.first.injectionTarget == CardInjectionTarget.USER_MANAGER
                val targetPath = if (isUmWarning) "اليوزرمانجر (User Manager Profiles)" else "الهوتسبوت (/ip/hotspot/user/profile)"
                val advice = if (isUmWarning) {
                    "ملاحظة مهمة: في اليوزرمانجر، لن يتمكن المشترك من تسجيل الدخول أو تفعيل الباقة إذا لم يكن اسم البروفايل موجوداً مسبقاً على الراوتر. هل ترغب بتجاوز الفحص والمتابعة على أي حال؟"
                } else {
                    "هل ترغب بالمتابعة وحقن الكروت على أي حال وتجاوز فحص البروفايل؟"
                }
                Text(
                    text = "بروفايل الباقة '${missingProfile.second}' غير معرّف حالياً في $targetPath على الراوتر.\n\n$advice",
                    color = Color.LightGray,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.injectBatchToRouter(missingProfile.first, skipProfileCheck = true) },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary)
                ) {
                    Text("متابعة الحقن ⚡", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissMissingProfileWarning() }) {
                    Text("إلغاء", color = Color.Gray)
                }
            }
        )
    }

    // Digital Wallet Generation Success & WhatsApp Dispatch Dialog
    val walletSummary = uiState.digitalWalletSummaryDialog
    if (walletSummary != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissDigitalWalletSummaryDialog() },
            containerColor = CyberDarkCardElevated,
            icon = {
                Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = SemanticIncomeGreen, modifier = Modifier.size(38.dp))
            },
            title = {
                Text(
                    text = "تم الحقن وتغذية المحفظة بنجاح ⚡🎉",
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 16.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "✅ تم توليد وحقن ${walletSummary.quantity} كرت لباقة (${walletSummary.packageName}) وإيداعها في محفظة (${walletSummary.recipientName}).",
                        color = Color.LightGray,
                        fontSize = 13.sp
                    )
                    if (walletSummary.recipientRole != WalletHolderRole.ADMIN && walletSummary.wholesaleUnitPriceMinor > 0L) {
                        Surface(
                            color = Color(0xFF0F172A),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "📊 القيد المحاسبي المسجل (بسعر الجملة):",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = BrandCyanPrimary
                                )
                                Text(
                                    text = "• سعر الجملة للكرت: ${Money(walletSummary.wholesaleUnitPriceMinor, CurrencyCode.FUNCTIONAL).format()}",
                                    fontSize = 11.5.sp,
                                    color = Color.White
                                )
                                Text(
                                    text = "• الإجمالي: ${Money(walletSummary.totalWholesaleAmountMinor, CurrencyCode.FUNCTIONAL).format()} (${walletSummary.paymentMode.labelAr})",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = SemanticIncomeGreen
                                )
                            }
                        }
                    }
                    if (walletSummary.isQueuedOffline) {
                        Surface(
                            color = SemanticWarningAmber.copy(alpha = 0.15f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "⏳ تم حفظ الكروت في طابور المزامنة المحلي وسيتم رفعها تلقائياً للسحابة فور عودة الاتصال بالإنترنت.",
                                color = SemanticWarningAmber,
                                fontSize = 11.5.sp,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val netConfig = resolvedAppViewModel.networkRepository.config.value
                        val msg = SmartVoucherParser.buildWalletRechargeWhatsAppMessage(
                            summary = walletSummary,
                            networkName = resolvedAppViewModel.resolveCurrentNetworkName(),
                            supportPhone = netConfig.supportPhone
                        )
                        WhatsAppDispatcher.sendTextMessage(
                            context = context,
                            phoneNumber = walletSummary.recipientPhone,
                            message = msg
                        )
                        viewModel.dismissDigitalWalletSummaryDialog()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                    modifier = Modifier.testTag("btn_wallet_gen_whatsapp")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("إشعار عبر واتساب 💬", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissDigitalWalletSummaryDialog() }) {
                    Text("تم", color = Color.LightGray, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // Router Direct Injection: Standard Success Confirmation Dialog (Print Mode)
    val injectSuccessCount = uiState.injectSuccessDialogCount
    if (injectSuccessCount != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissInjectSuccessDialog() },
            containerColor = CyberDarkCardElevated,
            icon = {
                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = SemanticIncomeGreen, modifier = Modifier.size(36.dp))
            },
            title = {
                Text("تم الحقن بنجاح ⚡🎉", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            },
            text = {
                val sys = if (uiState.selectedSystemTarget == CardSystemTarget.USER_MANAGER) "اليوزرمانجر" else "الهوتسبوت"
                Text(
                    text = "تم بنجاح حقن $injectSuccessCount كرت في نظام $sys بنجاح وبأعلى سرعة! الكروت مفعلة ومخزنة في الراوتر وجاهزة لاستخدام العملاء فوراً.",
                    color = Color.LightGray,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.dismissInjectSuccessDialog() },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen)
                ) {
                    Text("تم", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showRecipientPickerSheet && selectedWalletRole != WalletHolderRole.ADMIN && filteredRecipients.isNotEmpty()) {
        WalletRecipientPickerSheet(
            role = selectedWalletRole,
            recipients = filteredRecipients,
            selectedRecipientId = selectedRecipientId,
            onSelect = { recipient ->
                selectedRecipientId = recipient.holderId
                showRecipientPickerSheet = false
            },
            onDismiss = { showRecipientPickerSheet = false }
        )
    }
}

@Composable
private fun WalletRecipientSelectorField(
    role: WalletHolderRole,
    selectedRecipient: WalletRecipientChoice?,
    totalCount: Int,
    onClick: () -> Unit
) {
    val isSelected = selectedRecipient != null
    val roleIcon = if (role == WalletHolderRole.AGENT) Icons.Default.LocalShipping else Icons.Default.Storefront
    val placeholderText = if (role == WalletHolderRole.AGENT) {
        "اضغط لاختيار الوكيل"
    } else {
        "اضغط لاختيار نقطة البيع"
    }

    Surface(
        color = Color(0xFF0F172A),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = 1.2.dp,
            color = if (isSelected) BrandCyanPrimary.copy(alpha = 0.65f) else Color(0xFF334155)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("wallet_recipient_selector_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isSelected) BrandCyanPrimary.copy(alpha = 0.14f) else Color(0xFF1E293B)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = roleIcon,
                    contentDescription = null,
                    tint = if (isSelected) BrandCyanPrimary else Color(0xFF94A3B8),
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (selectedRecipient != null) {
                    Text(
                        text = selectedRecipient.holderName,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (selectedRecipient.code.isNotBlank() || selectedRecipient.phone.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (selectedRecipient.code.isNotBlank()) {
                                Surface(
                                    color = Color(0xFF1E293B),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(0.8.dp, Color(0xFF334155))
                                ) {
                                    Text(
                                        text = selectedRecipient.code,
                                        color = Color(0xFF94A3B8),
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            } else if (selectedRecipient.phone.isNotBlank()) {
                                Text(
                                    text = selectedRecipient.phone,
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = placeholderText,
                        color = Color(0xFF94A3B8),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (totalCount > 1) {
                    Text(
                        text = "تغيير",
                        color = BrandCyanPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = if (role == WalletHolderRole.AGENT) "تغيير الوكيل" else "تغيير نقطة البيع",
                    tint = if (isSelected) BrandCyanPrimary else Color(0xFF94A3B8),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WalletRecipientPickerSheet(
    role: WalletHolderRole,
    recipients: List<WalletRecipientChoice>,
    selectedRecipientId: String,
    onSelect: (WalletRecipientChoice) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by remember { mutableStateOf("") }

    val visibleRecipients = remember(recipients, searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            recipients
        } else {
            recipients.filter { recipient ->
                recipient.holderName.contains(trimmed, ignoreCase = true) ||
                    recipient.code.contains(trimmed, ignoreCase = true) ||
                    recipient.phone.contains(trimmed, ignoreCase = true)
            }
        }
    }

    val titleText = if (role == WalletHolderRole.AGENT) {
        "اختر الوكيل المستلم"
    } else {
        "اختر نقطة البيع المستلمة"
    }
    val searchPlaceholder = if (role == WalletHolderRole.AGENT) {
        "ابحث باسم الوكيل أو الكود..."
    } else {
        "ابحث باسم النقطة أو الكود (مثل POS-...)..."
    }
    val roleIcon = if (role == WalletHolderRole.AGENT) Icons.Default.LocalShipping else Icons.Default.Storefront

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF0F172A),
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = Color(0xFF475569)) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = titleText,
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Surface(
                        color = BrandCyanPrimary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "${recipients.size}",
                            color = BrandCyanPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "إغلاق",
                        tint = Color(0xFF94A3B8)
                    )
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                placeholder = {
                    Text(
                        text = searchPlaceholder,
                        fontSize = 12.5.sp,
                        color = Color(0xFF64748B),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                },
                trailingIcon = if (searchQuery.isNotBlank()) {
                    {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "مسح البحث",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                } else {
                    null
                },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BrandCyanPrimary,
                    unfocusedBorderColor = Color(0xFF334155),
                    focusedContainerColor = Color(0xFF1E293B),
                    unfocusedContainerColor = Color(0xFF1E293B),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = BrandCyanPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wallet_recipient_search_input")
            )

            if (visibleRecipients.isEmpty()) {
                Surface(
                    color = Color(0xFF1E293B),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0xFF334155)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = Color(0xFF64748B),
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = "لا توجد نتائج مطابقة للبحث",
                            color = Color(0xFFCBD5E1),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    itemsIndexed(
                        items = visibleRecipients,
                        key = { index, item -> safeLazyKey(item.holderId, index) }
                    ) { _, rec ->
                        val isRecSelected = selectedRecipientId == rec.holderId
                        Surface(
                            color = if (isRecSelected) BrandCyanPrimary.copy(alpha = 0.14f) else CyberDarkCardElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = if (isRecSelected) 1.5.dp else 1.dp,
                                color = if (isRecSelected) BrandCyanPrimary else Color(0xFF334155)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelect(rec) }
                                .testTag("wallet_recipient_${rec.holderId}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (isRecSelected) BrandCyanPrimary.copy(alpha = 0.2f) else Color(0xFF0F172A)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = roleIcon,
                                        contentDescription = null,
                                        tint = if (isRecSelected) BrandCyanPrimary else Color(0xFF94A3B8),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = rec.holderName,
                                        color = if (isRecSelected) Color.White else Color(0xFFE2E8F0),
                                        fontSize = 14.sp,
                                        fontWeight = if (isRecSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (rec.code.isNotBlank() || rec.phone.isNotBlank()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (rec.code.isNotBlank()) {
                                                Surface(
                                                    color = if (isRecSelected) BrandCyanPrimary.copy(alpha = 0.18f) else Color(0xFF0F172A),
                                                    shape = RoundedCornerShape(6.dp),
                                                    border = BorderStroke(
                                                        0.8.dp,
                                                        if (isRecSelected) BrandCyanPrimary.copy(alpha = 0.45f) else Color(0xFF334155)
                                                    )
                                                ) {
                                                    Text(
                                                        text = rec.code,
                                                        color = if (isRecSelected) BrandCyanPrimary else Color(0xFF94A3B8),
                                                        fontSize = 11.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            if (rec.phone.isNotBlank()) {
                                                Text(
                                                    text = rec.phone,
                                                    color = Color(0xFF94A3B8),
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }

                                if (isRecSelected) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "محدد حالياً",
                                        tint = BrandCyanPrimary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .border(1.5.dp, Color(0xFF475569), CircleShape)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HorizontalDividerClean() {
    androidx.compose.material3.HorizontalDivider(
        color = Color(0xFF334155),
        thickness = 0.5.dp,
        modifier = Modifier.padding(vertical = 4.dp)
    )
}
