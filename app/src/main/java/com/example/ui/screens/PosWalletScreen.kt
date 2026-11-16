package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.wallet.SmartVoucherParser
import com.example.data.wallet.WalletCategorySummary
import com.example.data.wallet.WalletVoucher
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
    val walletVouchers by viewModel.walletVouchers.collectAsState()
    val currentUser by viewModel.currentUser.collectAsState()
    val activeRole by viewModel.activeRole.collectAsState()
    val networkConfig by viewModel.networkRepository.config.collectAsState()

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
    var sellingProfileName by remember { mutableStateOf<String?>(null) }
    var lastSoldVoucher by remember { mutableStateOf<WalletVoucher?>(null) }
    var lastWhatsAppMessage by remember { mutableStateOf("") }
    var walletError by remember { mutableStateOf<String?>(null) }

    // Vouchers owned by this seller (or sold by this seller)
    val myVouchers = remember(walletVouchers, holderId) {
        walletVouchers.filter { it.holderId == holderId || it.soldBy == holderId }
    }

    val walletCategories: List<WalletCategorySummary> = remember(myVouchers, holderId) {
        myVouchers
            .groupBy { it.profileName }
            .map { (profileName, list) ->
                val sample = list.first()
                WalletCategorySummary(
                    profileName = profileName,
                    packageId = sample.packageId,
                    price = sample.price,
                    priceMinor = sample.priceMinor,
                    availableCount = list.count {
                        it.holderId == holderId && it.status == WalletVoucherStatus.AVAILABLE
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
                                        text = "البيع السحابي الذري وإرسال واتساب بنقرة واحدة",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = TextPrimaryDark
                                    )
                                    Text(
                                        text = "يتم سحب الكرت وحرقه في السحابة لحظياً لضمان عدم بيعه مرتين",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondaryDark
                                    )
                                }
                            }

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

            // Error Banner if any
            if (!walletError.isNullOrBlank()) {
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
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = SemanticExpenseRed)
                            Text(
                                text = walletError.orEmpty(),
                                color = SemanticExpenseRed,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold
                            )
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
                                            message = msg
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

            // 2. Colorful Category Cards for 1-Tap Sale & WhatsApp Dispatch
            if (walletCategories.isEmpty()) {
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
                                text = "اطلب من مالك الشبكة أو الوكيل تغذية محفظتك بالكروت لتتمكن من البيع والإرسال الفوري عبر واتساب.",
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
                    key = { _, item -> item.profileName }
                ) { index, category ->
                    val palette = WALLET_CARD_PALETTES[index % WALLET_CARD_PALETTES.size]
                    val isBusy = sellingProfileName == category.profileName
                    WalletCategorySaleCard(
                        category = category,
                        primaryColor = palette.first,
                        secondaryColor = palette.second,
                        isSelling = isBusy,
                        onSellAndDispatchWhatsApp = {
                            if (category.availableCount <= 0) {
                                walletError = "نفد رصيد الكروت المتاحة للفئة (${category.profileName}) في محفظتك"
                                return@WalletCategorySaleCard
                            }
                            walletError = null
                            sellingProfileName = category.profileName
                            viewModel.sellAndDispatchVoucherViaWhatsApp(
                                context = context,
                                profileName = category.profileName,
                                packageId = category.packageId,
                                customerPhone = customerPhoneInput,
                                onSold = { soldVoucher, msg ->
                                    sellingProfileName = null
                                    lastSoldVoucher = soldVoucher
                                    lastWhatsAppMessage = msg
                                },
                                onError = { err ->
                                    sellingProfileName = null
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

                items(
                    items = recentSoldVouchers,
                    key = { it.id }
                ) { soldVoucher ->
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
                                message = msg
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun WalletCategorySaleCard(
    category: WalletCategorySummary,
    primaryColor: Color,
    secondaryColor: Color,
    isSelling: Boolean,
    onSellAndDispatchWhatsApp: () -> Unit
) {
    val isAvailable = category.availableCount > 0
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
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
                                text = "${category.availableCount}",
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

                // Prominent 1-Tap Sell & WhatsApp Button
                Button(
                    onClick = onSellAndDispatchWhatsApp,
                    enabled = isAvailable && !isSelling,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isAvailable) SemanticIncomeGreen else CyberBorder,
                        contentColor = Color(0xFF03252E)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("pos_wallet_sell_whatsapp_btn_${category.profileName}")
                ) {
                    if (isSelling) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Color(0xFF03252E),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "جاري سحب الكرت سحابياً...",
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
                            text = "بيع وإرسال واتساب ⚡",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.5.sp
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
