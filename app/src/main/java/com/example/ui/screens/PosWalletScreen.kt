package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.auth.AppUserRole
import com.example.data.wallet.PosWalletReservationPolicy
import com.example.data.wallet.SmartVoucherParser
import com.example.data.wallet.WalletCategorySummary
import com.example.data.wallet.WalletVoucher
import com.example.data.wallet.WalletVoucherStatus
import com.example.ui.components.WhatsAppPreferenceSelectorDialog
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
import com.example.util.WhatsAppDispatchTarget
import com.example.util.WhatsAppDispatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val WALLET_CARD_PALETTES = listOf(
    Color(0xFF0EA5E9) to Color(0xFF0284C7), // Cyan-Blue
    Color(0xFF10B981) to Color(0xFF059669), // Emerald Green
    Color(0xFF8B5CF6) to Color(0xFF6D28D9), // Violet
    Color(0xFFF59E0B) to Color(0xFFD97706), // Amber Gold
    Color(0xFFEC4899) to Color(0xFFBE185D)  // Rose Pink
)

/**
 * Seller Digital Voucher Wallet & 1-Tap WhatsApp Dispatch Screen (`PosWalletScreen`):
 * - Displays vibrant cards for each voucher category in the seller's wallet:
 *   * Package Name & Price
 *   * Live Remaining Counter (updated instantaneously via Firestore `SnapshotListener`)
 *   * Prominent Button: "بيع وإرسال واتساب"
 * - Uses online-first `Firestore Transaction` (Atomic Pop & Burn) to claim 1 `AVAILABLE` voucher,
 *   mark it `SOLD` (`soldAt`, `soldBy`), copy code to Clipboard, and launch WhatsApp with formatted message.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PosWalletScreen(
    viewModel: AppViewModel,
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val walletVouchers by viewModel.walletVouchers.collectAsState()
    val currentUser by viewModel.currentUser.collectAsState()
    val activeRole by viewModel.activeRole.collectAsState()
    val networkConfig by viewModel.networkRepository.config.collectAsState()
    val isWalletSyncing by viewModel.isWalletSyncing.collectAsState()
    val walletSyncError by viewModel.walletSyncError.collectAsState()
    val pendingVoucherDispatch by viewModel.pendingVoucherDispatch.collectAsState()
    val isConfirmingPending by viewModel.isConfirmingPendingVoucher.collectAsState()
    val preferredWhatsAppTarget by WhatsAppDispatcher.preferredTargetFlow.collectAsState()

    LaunchedEffect(context) {
        WhatsAppDispatcher.getPreferredTarget(context)
    }

    val holderId = remember(activeRole, currentUser) {
        viewModel.resolveCurrentWalletHolderId()
    }
    val holderName = remember(activeRole, currentUser) {
        viewModel.resolveCurrentWalletHolderName()
    }
    val networkName = remember(currentUser, networkConfig) {
        viewModel.resolveCurrentNetworkName()
    }

    LaunchedEffect(currentUser?.networkId, holderId) {
        viewModel.startSmartWalletRealtimeSync()
    }

    if (onNavigateBack != null) {
        BackHandler { onNavigateBack() }
    }

    var customerPhoneInput by rememberSaveable { mutableStateOf("") }
    var expandedProfiles by remember { mutableStateOf(setOf<String>()) }
    var lastSoldVoucher by remember { mutableStateOf<WalletVoucher?>(null) }
    var lastWhatsAppMessage by remember { mutableStateOf("") }
    var walletError by remember { mutableStateOf<String?>(null) }
    var showPendingConfirmationDialog by remember { mutableStateOf(false) }
    var showWhatsAppPreferenceDialog by remember { mutableStateOf(false) }

    // Automatically prompt the merchant to confirm or rollback upon returning from WhatsApp/Share
    DisposableEffect(lifecycleOwner, pendingVoucherDispatch, isConfirmingPending) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (PosWalletReservationPolicy.shouldShowReturnConfirmationDialog(pendingVoucherDispatch, isConfirmingPending)) {
                    showPendingConfirmationDialog = true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Close dialog cleanly if pending reservation was cleared externally (e.g. cloud reconciliation)
    LaunchedEffect(pendingVoucherDispatch) {
        if (pendingVoucherDispatch == null) {
            showPendingConfirmationDialog = false
        } else if (pendingVoucherDispatch?.dispatchTargetCode == WhatsAppDispatchTarget.COPY_ONLY.code &&
            pendingVoucherDispatch?.hasBeenDispatchedExternally == true
        ) {
            // Copy-only stays inside the app so ON_RESUME won't fire; open confirmation dialog immediately
            showPendingConfirmationDialog = true
        }
    }

    val isPosUnlinked = activeRole == AppUserRole.POS_MERCHANT && holderId.isBlank()

    // Vouchers strictly owned by this seller's holderId (financial partyId for POS, agentId for Agent)
    val myVouchers = remember(walletVouchers, holderId, activeRole) {
        if (holderId.isBlank()) {
            emptyList()
        } else {
            walletVouchers.filter { v ->
                v.holderId == holderId ||
                    (activeRole == AppUserRole.POS_MERCHANT && !v.partyId.isNullOrBlank() && v.partyId == holderId) ||
                    v.soldBy == holderId
            }
        }
    }

    val availableVouchersByProfile: Map<String, List<WalletVoucher>> = remember(myVouchers, holderId, activeRole) {
        myVouchers
            .filter { v ->
                v.status == WalletVoucherStatus.AVAILABLE &&
                    (v.holderId == holderId ||
                        (activeRole == AppUserRole.POS_MERCHANT && !v.partyId.isNullOrBlank() && v.partyId == holderId))
            }
            .sortedWith(compareBy<WalletVoucher> { it.createdAt }.thenBy { it.code })
            .groupBy { it.profileName }
    }

    val walletCategories: List<WalletCategorySummary> = remember(myVouchers, holderId, activeRole) {
        myVouchers
            .groupBy { it.profileName }
            .map { (profileName, list) ->
                val sample = list.first()
                WalletCategorySummary(
                    profileName = profileName,
                    packageId = sample.packageId,
                    price = sample.price,
                    priceMinor = sample.priceMinor,
                    availableCount = list.count { v ->
                        v.status == WalletVoucherStatus.AVAILABLE &&
                            (v.holderId == holderId ||
                                (activeRole == AppUserRole.POS_MERCHANT && !v.partyId.isNullOrBlank() && v.partyId == holderId))
                    },
                    soldCount = list.count {
                        it.status == WalletVoucherStatus.SOLD
                    }
                )
            }
            .sortedBy { it.price }
    }

    val recentSoldVouchers = remember(myVouchers) {
        myVouchers
            .filter { it.status == WalletVoucherStatus.SOLD }
            .sortedByDescending { it.soldAt ?: it.createdAt }
            .take(20)
    }

    val totalAvailableCount = remember(walletCategories) {
        walletCategories.sumOf { it.availableCount }
    }

    Scaffold(
        containerColor = CyberDarkCanvas,
        topBar = {
            if (onNavigateBack != null) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "محفظة الكروت والبيع الفوري",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = TextPrimaryDark
                            )
                            Text(
                                text = "$holderName • متاح: $totalAvailableCount كرت",
                                style = MaterialTheme.typography.labelSmall,
                                color = SemanticIncomeGreen
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("pos_wallet_back_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", tint = TextPrimaryDark)
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.startSmartWalletRealtimeSync() },
                            modifier = Modifier.testTag("pos_wallet_refresh_btn")
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = "تحديث المحفظة السحابية", tint = BrandCyanPrimary)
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
            // 1. Wallet Header + Optional Customer WhatsApp Phone Input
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
                                    color = BrandCyanPrimary.copy(alpha = 0.16f),
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.AccountBalanceWallet,
                                            contentDescription = null,
                                            tint = BrandCyanPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Column {
                                    Text(
                                        text = "البيع الآمن وإرسال واتساب المرن",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = TextPrimaryDark
                                    )
                                    Text(
                                        text = "يُحجز الكرت مؤقتاً أثناء الإرسال ولا يُخصم إلا بعد تأكيدك عند العودة",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondaryDark
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = SemanticIncomeGreen.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        text = "إجمالي المتاح: $totalAvailableCount",
                                        color = SemanticIncomeGreen,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 11.5.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.startSmartWalletRealtimeSync() },
                                    modifier = Modifier.testTag("pos_wallet_inline_refresh_btn")
                                ) {
                                    Icon(
                                        Icons.Default.Sync,
                                        contentDescription = "تحديث أرقام المحفظة من السحابة",
                                        tint = BrandCyanPrimary
                                    )
                                }
                            }
                        }

                        if (isWalletSyncing) {
                            LinearProgressIndicator(
                                color = BrandCyanPrimary,
                                trackColor = CyberBorder,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        // WhatsApp / Business / Share target preference selector chip
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = CyberDarkSurface,
                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { showWhatsAppPreferenceDialog = true }
                                .testTag("pos_wallet_whatsapp_pref_chip")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Tune,
                                        contentDescription = null,
                                        tint = BrandCyanPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "تطبيق الإرسال: ${preferredWhatsAppTarget.shortLabelAr}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = TextPrimaryDark
                                    )
                                }
                                Text(
                                    text = "تغيير ▾",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = BrandCyanPrimary
                                )
                            }
                        }

                        OutlinedTextField(
                            value = customerPhoneInput,
                            onValueChange = {
                                customerPhoneInput = it
                                walletError = null
                            },
                            label = { Text("رقم واتساب الزبون (اختياري للإرسال المباشر)") },
                            placeholder = { Text("مثال: 777123456 أو اتركه فارغاً لاختيار جهة اتصال") },
                            leadingIcon = {
                                Icon(Icons.Default.PhoneIphone, contentDescription = null, tint = SemanticIncomeGreen)
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = SemanticIncomeGreen,
                                unfocusedBorderColor = CyberBorder,
                                focusedTextColor = TextPrimaryDark,
                                unfocusedTextColor = TextPrimaryDark
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pos_wallet_customer_phone_input")
                        )
                    }
                }
            }

            // 1.5 Sticky Pending Voucher Confirmation Banner (if a voucher is reserved awaiting decision)
            val activePending = pendingVoucherDispatch
            if (activePending != null) {
                item(key = "pos_wallet_pending_banner_item") {
                    PendingVoucherReservationBanner(
                        pending = activePending,
                        isConfirming = isConfirmingPending,
                        onConfirmSale = {
                            walletError = null
                            viewModel.confirmPendingVoucherSale(
                                context = context,
                                onSold = { soldVoucher, msg ->
                                    showPendingConfirmationDialog = false
                                    lastSoldVoucher = soldVoucher
                                    lastWhatsAppMessage = msg
                                },
                                onError = { err ->
                                    walletError = err
                                }
                            )
                        },
                        onCancelRollback = {
                            showPendingConfirmationDialog = false
                            viewModel.cancelPendingVoucherDispatch()
                        },
                        onResendChangeApp = {
                            viewModel.resendPendingVoucherViaWhatsApp(
                                context = context,
                                forcePicker = true
                            )
                        }
                    )
                }
            }

            // Sync Error or Sale Error Banner if any
            val combinedError = walletError?.takeIf { it.isNotBlank() } ?: walletSyncError?.takeIf { it.isNotBlank() }
            if (!combinedError.isNullOrBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SemanticExpenseRed.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pos_wallet_error_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = SemanticExpenseRed)
                                Text(
                                    text = combinedError,
                                    color = SemanticExpenseRed,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (!walletSyncError.isNullOrBlank()) {
                                TextButton(onClick = { viewModel.startSmartWalletRealtimeSync() }) {
                                    Text("إعادة المحاولة", color = BrandCyanPrimary, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // Last Sold Voucher Instant Card (Copy + Resend WhatsApp)
            val sold = lastSoldVoucher
            if (sold != null) {
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF052E16)),
                        border = BorderStroke(1.5.dp, SemanticIncomeGreen),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pos_wallet_last_sold_card")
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = SemanticIncomeGreen)
                                    Text(
                                        text = "تم سحب الكرت ونسخه للحافظة بنجاح!",
                                        color = SemanticIncomeGreen,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 13.sp
                                    )
                                }
                                Text(
                                    text = "${sold.profileName} (${sold.price} ر.ي)",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color.Black.copy(alpha = 0.35f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = sold.code,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 22.sp,
                                        color = Color.White,
                                        letterSpacing = 2.sp
                                    )
                                    if (sold.password.isNotBlank() && sold.password != sold.code) {
                                        Text(
                                            text = "كلمة المرور: ${sold.password}",
                                            color = Color(0xFFA7F3D0),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        clipboard?.setPrimaryClip(ClipData.newPlainText("Voucher Code", sold.code))
                                        Toast.makeText(context, "تم نسخ الكرت: ${sold.code}", Toast.LENGTH_SHORT).show()
                                    },
                                    border = BorderStroke(1.dp, SemanticIncomeGreen),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, tint = SemanticIncomeGreen, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("نسخ الرقم", color = Color.White, fontWeight = FontWeight.Bold)
                                }

                                Button(
                                    onClick = {
                                        val msg = lastWhatsAppMessage.ifBlank {
                                            SmartVoucherParser.buildWhatsAppVoucherMessage(
                                                voucher = sold,
                                                networkName = networkName,
                                                hotspotDomain = networkConfig.hotspotDomain,
                                                supportPhone = networkConfig.supportPhone
                                            )
                                        }
                                        WhatsAppDispatcher.sendTextMessage(
                                            context = context,
                                            phoneNumber = customerPhoneInput,
                                            message = msg,
                                            pickerTitleAr = "إعادة إرسال الكرت المباع",
                                            pickerSubtitleAr = "${sold.profileName} • الكرت ${sold.code}"
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SemanticIncomeGreen,
                                        contentColor = Color(0xFF03252E)
                                    ),
                                    modifier = Modifier.weight(1.3f)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("إعادة إرسال واتساب", fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }
                    }
                }
            }

            // 2. Colorful Category Cards with Expandable Available Voucher Codes List
            if (isPosUnlinked) {
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                        border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pos_wallet_unlinked_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.LinkOff,
                                contentDescription = null,
                                tint = SemanticWarningAmber,
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = "حساب نقطة البيع غير مربوط بطرف مالي بعد",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = TextPrimaryDark,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "قم بربط شبكة بكود الشفافية (POS-XXXXXX) أولاً ليتم مطابقة المحفظة الرقمية برقم طرفك المالي وعرض أرقام الكروت.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondaryDark,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else if (walletCategories.isEmpty()) {
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                        border = BorderStroke(1.dp, CyberBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Wifi,
                                contentDescription = null,
                                tint = BrandCyanPrimary,
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = "محفظتك الرقمية فارغة حالياً",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = TextPrimaryDark
                            )
                            Text(
                                text = "اطلب من مالك الشبكة أو الوكيل تغذية محفظتك بالكروت لتظهر أرقام الكروت وتتمكن من البيع والإرسال الفوري عبر واتساب.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondaryDark,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = walletCategories,
                    key = { index, item -> safeLazyKey(item.profileName, index) }
                ) { index, category ->
                    val palette = WALLET_CARD_PALETTES[index % WALLET_CARD_PALETTES.size.coerceAtLeast(1)]
                    val availableForCategory = availableVouchersByProfile[category.profileName].orEmpty()
                    val isExpanded = category.profileName in expandedProfiles
                    val pendingId = pendingVoucherDispatch?.voucherId
                    val hasPendingInThisCategory = pendingVoucherDispatch != null &&
                        pendingVoucherDispatch?.profileName.equals(category.profileName, ignoreCase = true)
                    WalletCategorySaleCard(
                        category = category,
                        availableVouchers = availableForCategory,
                        primaryColor = palette.first,
                        secondaryColor = palette.second,
                        pendingVoucherId = pendingId,
                        hasPendingInCategory = hasPendingInThisCategory,
                        isBusy = isConfirmingPending,
                        isExpanded = isExpanded,
                        onToggleExpand = {
                            expandedProfiles = if (isExpanded) {
                                expandedProfiles - category.profileName
                            } else {
                                expandedProfiles + category.profileName
                            }
                        },
                        onCopyVoucherCode = { voucher ->
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Voucher Code", voucher.code))
                            Toast.makeText(context, "تم نسخ الكرت: ${voucher.code}", Toast.LENGTH_SHORT).show()
                        },
                        onSellSpecificVoucher = { voucher ->
                            walletError = null
                            viewModel.reserveAndDispatchSpecificVoucher(
                                context = context,
                                voucherId = voucher.id,
                                customerPhone = customerPhoneInput,
                                onExistingPendingConflict = {
                                    showPendingConfirmationDialog = true
                                },
                                onError = { err ->
                                    walletError = err
                                }
                            )
                        },
                        onSellAndDispatchWhatsApp = {
                            if (category.availableCount <= 0) {
                                walletError = "نفد رصيد الكروت المتاحة للفئة (${category.profileName}) في محفظتك"
                                return@WalletCategorySaleCard
                            }
                            walletError = null
                            viewModel.reserveAndDispatchCategoryVoucher(
                                context = context,
                                profileName = category.profileName,
                                packageId = category.packageId,
                                customerPhone = customerPhoneInput,
                                onExistingPendingConflict = {
                                    showPendingConfirmationDialog = true
                                },
                                onError = { err ->
                                    walletError = err
                                }
                            )
                        }
                    )
                }
            }

            // 3. Recently Sold Vouchers Section
            if (recentSoldVouchers.isNotEmpty()) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 6.dp)
                    ) {
                        Icon(Icons.Default.History, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(18.dp))
                        Text(
                            text = "سجل الكروت المباعة مؤخراً (${recentSoldVouchers.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimaryDark
                        )
                    }
                }

                itemsIndexed(
                    items = recentSoldVouchers,
                    key = { index, item -> safeLazyKey(item.id, index) }
                ) { _, soldVoucher ->
                    SoldVoucherHistoryRow(
                        voucher = soldVoucher,
                        onCopy = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Voucher Code", soldVoucher.code))
                            Toast.makeText(context, "تم نسخ الكرت: ${soldVoucher.code}", Toast.LENGTH_SHORT).show()
                        },
                        onResendWhatsApp = {
                            val msg = SmartVoucherParser.buildWhatsAppVoucherMessage(
                                voucher = soldVoucher,
                                networkName = networkName,
                                hotspotDomain = networkConfig.hotspotDomain,
                                supportPhone = networkConfig.supportPhone
                            )
                            WhatsAppDispatcher.sendTextMessage(
                                context = context,
                                phoneNumber = soldVoucher.customerPhone ?: customerPhoneInput,
                                message = msg,
                                pickerTitleAr = "إعادة إرسال كرت مباع",
                                pickerSubtitleAr = "${soldVoucher.profileName} • الكرت ${soldVoucher.code}"
                            )
                        }
                    )
                }
            }
        }
    }

    // Automatic Return-from-WhatsApp Confirmation Dialog
    val dialogPending = pendingVoucherDispatch
    if (showPendingConfirmationDialog && dialogPending != null) {
        PendingVoucherConfirmationDialog(
            pending = dialogPending,
            isConfirming = isConfirmingPending,
            onConfirmSale = {
                walletError = null
                viewModel.confirmPendingVoucherSale(
                    context = context,
                    onSold = { soldVoucher, msg ->
                        showPendingConfirmationDialog = false
                        lastSoldVoucher = soldVoucher
                        lastWhatsAppMessage = msg
                    },
                    onError = { err ->
                        walletError = err
                    }
                )
            },
            onCancelRollback = {
                showPendingConfirmationDialog = false
                viewModel.cancelPendingVoucherDispatch()
            },
            onResendChangeApp = {
                showPendingConfirmationDialog = false
                viewModel.resendPendingVoucherViaWhatsApp(
                    context = context,
                    forcePicker = true
                )
            },
            onDismissKeepPending = {
                showPendingConfirmationDialog = false
            }
        )
    }

    // WhatsApp / Business / Share Preferred App Dialog
    if (showWhatsAppPreferenceDialog) {
        val installedApps = remember(context, showWhatsAppPreferenceDialog) {
            WhatsAppDispatcher.detectInstalledWhatsAppApps(context)
        }
        WhatsAppPreferenceSelectorDialog(
            currentPreference = preferredWhatsAppTarget,
            installedApps = installedApps,
            onSelectPreference = { target ->
                WhatsAppDispatcher.setPreferredTarget(context, target)
            },
            onDismiss = { showWhatsAppPreferenceDialog = false }
        )
    }
}

@Composable
private fun WalletCategorySaleCard(
    category: WalletCategorySummary,
    availableVouchers: List<WalletVoucher>,
    primaryColor: Color,
    secondaryColor: Color,
    pendingVoucherId: String?,
    hasPendingInCategory: Boolean,
    isBusy: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onCopyVoucherCode: (WalletVoucher) -> Unit,
    onSellSpecificVoucher: (WalletVoucher) -> Unit,
    onSellAndDispatchWhatsApp: () -> Unit
) {
    val effectiveFreeCount = if (hasPendingInCategory) {
        (category.availableCount - 1).coerceAtLeast(0)
    } else {
        category.availableCount
    }
    val isAvailable = category.availableCount > 0
    var codeSearchQuery by remember(category.profileName) { mutableStateOf("") }
    var visibleLimit by remember(category.profileName) { mutableIntStateOf(60) }

    val filteredAvailable = remember(availableVouchers, codeSearchQuery) {
        val q = codeSearchQuery.trim()
        if (q.isBlank()) availableVouchers
        else availableVouchers.filter {
            it.code.contains(q, ignoreCase = true) ||
                it.password.contains(q, ignoreCase = true)
        }
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(1.4.dp, if (isAvailable) primaryColor.copy(alpha = 0.75f) else CyberBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pos_wallet_card_${category.profileName}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            primaryColor.copy(alpha = 0.22f),
                            secondaryColor.copy(alpha = 0.12f),
                            CyberDarkCardElevated
                        )
                    )
                )
                .padding(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = category.profileName,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimaryDark
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = primaryColor.copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = "السعر: ${category.price} ريال",
                                    color = primaryColor,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            if (hasPendingInCategory) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = SemanticWarningAmber.copy(alpha = 0.2f),
                                    border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.65f))
                                ) {
                                    Text(
                                        text = "1 قيد التأكيد",
                                        color = SemanticWarningAmber,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Live Remaining Counter Badge
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isAvailable) primaryColor.copy(alpha = 0.18f) else SemanticExpenseRed.copy(alpha = 0.15f),
                        border = BorderStroke(
                            1.2.dp,
                            if (isAvailable) primaryColor else SemanticExpenseRed
                        ),
                        modifier = Modifier.testTag("pos_wallet_remaining_${category.profileName}")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "$effectiveFreeCount",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (isAvailable) Color.White else SemanticExpenseRed
                            )
                            Text(
                                text = if (isAvailable) "متبقي بالمحفظة" else "نفد الرصيد",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isAvailable) primaryColor else SemanticExpenseRed,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Prominent 1-Tap Reserve & Send via WhatsApp / Business / Share Button
                Button(
                    onClick = onSellAndDispatchWhatsApp,
                    enabled = isAvailable && !isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isAvailable) SemanticIncomeGreen else CyberBorder,
                        contentColor = Color(0xFF03252E)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("pos_wallet_sell_whatsapp_btn_${category.profileName}")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Color(0xFF03252E),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "جاري تأكيد الخصم...",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp
                        )
                    } else {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (pendingVoucherId != null) {
                                "حسم الكرت المحجوز أو إرسال جديد"
                            } else {
                                "إرسال كرت عبر واتساب ⚡"
                            },
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp
                        )
                    }
                }

                // Collapsible Toggle for Available Card Numbers List
                if (availableVouchers.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CyberDarkSurface.copy(alpha = 0.85f),
                        border = BorderStroke(
                            1.dp,
                            if (isExpanded) primaryColor.copy(alpha = 0.65f) else CyberBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = onToggleExpand)
                            .testTag("pos_wallet_toggle_codes_${category.profileName}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isExpanded) {
                                    "إخفاء أرقام الكروت المتاحة (${availableVouchers.size})"
                                } else {
                                    "عرض أرقام الكروت المتاحة (${availableVouchers.size})"
                                },
                                color = if (isExpanded) primaryColor else TextPrimaryDark,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp
                            )
                            Icon(
                                imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = if (isExpanded) "إخفاء القائمة" else "فتح القائمة",
                                tint = if (isExpanded) primaryColor else TextSecondaryDark
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = isExpanded,
                        enter = expandVertically(),
                        exit = shrinkVertically()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pos_wallet_codes_panel_${category.profileName}")
                        ) {
                            if (availableVouchers.size > 12) {
                                OutlinedTextField(
                                    value = codeSearchQuery,
                                    onValueChange = { codeSearchQuery = it },
                                    placeholder = { Text("ابحث برقم الكرت...") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Search,
                                            contentDescription = null,
                                            tint = primaryColor,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = primaryColor,
                                        unfocusedBorderColor = CyberBorder,
                                        focusedTextColor = TextPrimaryDark,
                                        unfocusedTextColor = TextPrimaryDark
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("pos_wallet_search_codes_${category.profileName}")
                                )
                            }

                            if (filteredAvailable.isEmpty()) {
                                Text(
                                    text = "لا يوجد كرت مطابق لبحثك",
                                    color = TextSecondaryDark,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            } else {
                                val displayed = filteredAvailable.take(visibleLimit)
                                displayed.forEachIndexed { idx, voucher ->
                                    AvailableVoucherCodeRow(
                                        index = idx + 1,
                                        voucher = voucher,
                                        accentColor = primaryColor,
                                        isReservedPending = pendingVoucherId == voucher.id,
                                        isBusy = isBusy,
                                        onCopy = { onCopyVoucherCode(voucher) },
                                        onSellWhatsApp = { onSellSpecificVoucher(voucher) }
                                    )
                                }

                                if (filteredAvailable.size > visibleLimit) {
                                    OutlinedButton(
                                        onClick = { visibleLimit += 60 },
                                        border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.6f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "عرض المزيد (${filteredAvailable.size - visibleLimit} متبقي)",
                                            color = primaryColor,
                                            fontWeight = FontWeight.Bold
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
}

@Composable
private fun AvailableVoucherCodeRow(
    index: Int,
    voucher: WalletVoucher,
    accentColor: Color,
    isReservedPending: Boolean,
    isBusy: Boolean,
    onCopy: () -> Unit,
    onSellWhatsApp: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isReservedPending) Color(0xFF2B1E05) else CyberDarkSurface,
        border = BorderStroke(
            width = if (isReservedPending) 1.3.dp else 1.dp,
            color = if (isReservedPending) SemanticWarningAmber else CyberBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pos_wallet_available_code_${voucher.code}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isReservedPending) SemanticWarningAmber.copy(alpha = 0.22f) else accentColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = "#$index",
                        color = if (isReservedPending) SemanticWarningAmber else accentColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = voucher.code,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.5.sp,
                        letterSpacing = 1.sp,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (voucher.password.isNotBlank() && voucher.password != voucher.code) {
                        Text(
                            text = "كلمة المرور: ${voucher.password}",
                            color = TextSecondaryDark,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("pos_wallet_copy_btn_${voucher.code}")
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "نسخ رقم الكرت ${voucher.code}",
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (isReservedPending) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = SemanticWarningAmber.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.7f)),
                        modifier = Modifier.testTag("pos_wallet_reserved_badge_${voucher.code}")
                    ) {
                        Text(
                            text = "محجوز قيد التأكيد",
                            color = SemanticWarningAmber,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                } else {
                    Button(
                        onClick = onSellWhatsApp,
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SemanticIncomeGreen,
                            contentColor = Color(0xFF03252E)
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("pos_wallet_sell_specific_btn_${voucher.code}")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "إرسال الكرت ${voucher.code}",
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "واتساب",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SoldVoucherHistoryRow(
    voucher: WalletVoucher,
    onCopy: () -> Unit,
    onResendWhatsApp: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()) }
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, CyberBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = voucher.code,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                        color = TextPrimaryDark
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = BrandCyanPrimary.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = voucher.profileName,
                            color = BrandCyanPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = "بُيع في: ${dateFormat.format(Date(voucher.soldAt ?: voucher.createdAt))}",
                    color = TextSecondaryDark,
                    fontSize = 11.sp
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = onCopy) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = "نسخ الكرت",
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onResendWhatsApp) {
                    Icon(
                        Icons.Default.Share,
                        contentDescription = "إعادة إرسال واتساب",
                        tint = SemanticIncomeGreen,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
