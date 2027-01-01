package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.WarningAmber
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.entity.CardPackageEntity
import com.example.data.wallet.ParsedVoucherCandidate
import com.example.data.wallet.VoucherInspectionReport
import com.example.data.wallet.WalletHolderRole
import com.example.data.wallet.WalletVoucherStatus
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.viewmodel.AppViewModel

/**
 * 3-Step Smart Voucher Vault Wizard for Network Owner (Admin):
 * Step 1: Select Package/Category (with current Admin Vault balance) + Paste Text or Upload CSV/TXT file.
 * Step 2: Smart Cloud Inspection with 4 Colored Counters (Ready, Existing in Cloud, Duplicate in Input, Invalid)
 *         + Interactive Preview Table with manual row deletion.
 * Step 3: Batch Save (`Firestore WriteBatch`) to `wallet_vouchers` with `holderId = ADMIN` and `status = AVAILABLE`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddVouchersWizardScreen(
    viewModel: AppViewModel,
    onNavigateBack: (() -> Unit)? = null,
    onNavigateToDistribute: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val allPackages by viewModel.allPackages.collectAsState()
    val walletVouchers by viewModel.walletVouchers.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.startSmartWalletRealtimeSync()
    }

    var currentStep by rememberSaveable { mutableIntStateOf(1) }
    var selectedPackageId by rememberSaveable { mutableStateOf("") }
    var customProfileName by rememberSaveable { mutableStateOf("") }
    var customPriceText by rememberSaveable { mutableStateOf("200") }
    var rawCodesText by rememberSaveable { mutableStateOf("") }
    var uploadedFileName by rememberSaveable { mutableStateOf<String?>(null) }

    var isInspecting by remember { mutableStateOf(false) }
    var isSavingBatch by remember { mutableStateOf(false) }
    var wizardError by remember { mutableStateOf<String?>(null) }

    var inspectionReport by remember { mutableStateOf<VoucherInspectionReport?>(null) }
    val editableReadyList = remember { mutableStateListOf<ParsedVoucherCandidate>() }
    var lastSavedCount by rememberSaveable { mutableIntStateOf(0) }
    var lastSavedProfileName by rememberSaveable { mutableStateOf("") }

    // Default select first package when available
    LaunchedEffect(allPackages) {
        if (selectedPackageId.isBlank() && allPackages.isNotEmpty()) {
            val firstPkg = allPackages.first()
            selectedPackageId = firstPkg.id
            customProfileName = firstPkg.name
            customPriceText = (firstPkg.retailPriceMinor / 100L).toString()
        }
    }

    val selectedPackage: CardPackageEntity? = remember(allPackages, selectedPackageId) {
        allPackages.firstOrNull { it.id == selectedPackageId }
    }

    val effectiveProfileName = remember(selectedPackage, customProfileName, customPriceText) {
        selectedPackage?.name?.takeIf { it.isNotBlank() }
            ?: customProfileName.trim().ifBlank { "فئة ${customPriceText.ifBlank { "200" }}" }
    }

    val effectiveUnitPrice: Long = remember(selectedPackage, customPriceText) {
        if (selectedPackage != null) {
            (selectedPackage.retailPriceMinor / 100L).coerceAtLeast(1L)
        } else {
            customPriceText.trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        }
    }

    // Current Admin Vault balance for each category
    val adminAvailableByProfile = remember(walletVouchers) {
        walletVouchers
            .filter {
                it.holderRole == WalletHolderRole.ADMIN &&
                    it.holderId == "ADMIN" &&
                    it.status == WalletVoucherStatus.AVAILABLE
            }
            .groupBy { it.profileName }
            .mapValues { it.value.size }
    }

    val currentCategoryVaultBalance = remember(walletVouchers, effectiveProfileName, selectedPackageId) {
        walletVouchers.count { v ->
            v.holderId == "ADMIN" &&
                v.status == WalletVoucherStatus.AVAILABLE &&
                (v.profileName.equals(effectiveProfileName, ignoreCase = true) ||
                    (selectedPackageId.isNotBlank() && v.packageId == selectedPackageId))
        }
    }

    // CSV / TXT File Picker Launcher
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (content.isNotBlank()) {
                    rawCodesText = if (rawCodesText.isBlank()) content else "$rawCodesText\n$content"
                    uploadedFileName = uri.lastPathSegment ?: "vouchers.csv"
                    wizardError = null
                } else {
                    wizardError = "الملف المختار فارغ ولا يحتوي على أكواد"
                }
            }.onFailure { err ->
                wizardError = "تعذر قراءة الملف: ${err.localizedMessage}"
            }
        }
    }

    if (onNavigateBack != null) {
        BackHandler {
            if (currentStep > 1 && currentStep < 3) {
                currentStep -= 1
            } else {
                onNavigateBack()
            }
        }
    }

    Scaffold(
        containerColor = CyberDarkCanvas,
        topBar = {
            if (onNavigateBack != null) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "إضافة كروت للخزينة السحابية",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = TextPrimaryDark
                            )
                            Text(
                                text = "الإدخال ⬅ الفحص الذكي ⬅ الحفظ الدفعي (WriteBatch)",
                                style = MaterialTheme.typography.labelSmall,
                                color = BrandCyanPrimary
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                if (currentStep == 2) currentStep = 1 else onNavigateBack()
                            },
                            modifier = Modifier.testTag("add_vouchers_back_btn")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "رجوع",
                                tint = TextPrimaryDark
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = CyberDarkSurface)
                )
            }
        },
        modifier = modifier
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 3-Step Progress Indicator Bar
            WizardStepperHeader(
                currentStep = currentStep,
                onStepClick = { step ->
                    if (step < currentStep && currentStep != 3) {
                        currentStep = step
                    }
                }
            )

            if (!wizardError.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SemanticExpenseRed.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_vouchers_error_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = SemanticExpenseRed)
                        Text(
                            text = wizardError.orEmpty(),
                            color = SemanticExpenseRed,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            AnimatedContent(
                targetState = currentStep,
                label = "add_vouchers_wizard_step",
                modifier = Modifier.weight(1f)
            ) { step ->
                when (step) {
                    // =====================================================================
                    // STEP 1: SELECT PACKAGE/CATEGORY + PASTE TEXT OR UPLOAD CSV/TXT
                    // =====================================================================
                    1 -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // 1. Package / Category Selector Card + Current Vault Balance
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
                                            Icon(
                                                Icons.Default.Inventory2,
                                                contentDescription = null,
                                                tint = BrandCyanPrimary
                                            )
                                            Text(
                                                text = "1. اختر الباقة / الفئة",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = TextPrimaryDark
                                            )
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = SemanticIncomeGreen.copy(alpha = 0.16f),
                                            border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.5f)),
                                            modifier = Modifier.testTag("admin_vault_current_balance_badge")
                                        ) {
                                            Text(
                                                text = "رصيد الخزينة الحالي: $currentCategoryVaultBalance كرت",
                                                color = SemanticIncomeGreen,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 11.5.sp,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                            )
                                        }
                                    }

                                    if (allPackages.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            allPackages.forEach { pkg ->
                                                val isSelected = selectedPackageId == pkg.id
                                                val priceMajor = pkg.retailPriceMinor / 100L
                                                val vaultCount = walletVouchers.count {
                                                    it.holderId == "ADMIN" &&
                                                        it.status == WalletVoucherStatus.AVAILABLE &&
                                                        (it.packageId == pkg.id || it.profileName.equals(pkg.name, ignoreCase = true))
                                                }
                                                FilterChip(
                                                    selected = isSelected,
                                                    onClick = {
                                                        selectedPackageId = pkg.id
                                                        customProfileName = pkg.name
                                                        customPriceText = priceMajor.toString()
                                                        wizardError = null
                                                    },
                                                    label = {
                                                        Text(
                                                            text = "${pkg.name} ($priceMajor ر.ي • متاح: $vaultCount)",
                                                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium
                                                        )
                                                    },
                                                    modifier = Modifier.testTag("wizard_pkg_chip_${pkg.id}")
                                                )
                                            }
                                            FilterChip(
                                                selected = selectedPackageId.isBlank(),
                                                onClick = {
                                                    selectedPackageId = ""
                                                    wizardError = null
                                                },
                                                label = { Text("+ فئة مخصصة") },
                                                modifier = Modifier.testTag("wizard_pkg_chip_custom")
                                            )
                                        }
                                    }

                                    // Quick preset chips if no packages exist or custom is chosen
                                    if (allPackages.isEmpty() || selectedPackageId.isBlank()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            listOf(100L, 200L, 250L, 500L, 1000L, 2000L).forEach { presetPrice ->
                                                val presetLabel = "فئة $presetPrice"
                                                val isPresetSelected = customProfileName == presetLabel && customPriceText == presetPrice.toString()
                                                val vaultCount = adminAvailableByProfile[presetLabel] ?: 0
                                                FilterChip(
                                                    selected = isPresetSelected,
                                                    onClick = {
                                                        selectedPackageId = ""
                                                        customProfileName = presetLabel
                                                        customPriceText = presetPrice.toString()
                                                        wizardError = null
                                                    },
                                                    label = {
                                                        Text("$presetLabel (متاح: $vaultCount)")
                                                    }
                                                )
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedTextField(
                                                value = customProfileName,
                                                onValueChange = {
                                                    customProfileName = it
                                                    wizardError = null
                                                },
                                                label = { Text("اسم الفئة / الباقة") },
                                                placeholder = { Text("مثال: فئة 200") },
                                                singleLine = true,
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedBorderColor = BrandCyanPrimary,
                                                    unfocusedBorderColor = CyberBorder,
                                                    focusedTextColor = TextPrimaryDark,
                                                    unfocusedTextColor = TextPrimaryDark
                                                ),
                                                modifier = Modifier
                                                    .weight(1.3f)
                                                    .testTag("wizard_custom_profile_input")
                                            )
                                            OutlinedTextField(
                                                value = customPriceText,
                                                onValueChange = {
                                                    customPriceText = it.filter { ch -> ch.isDigit() }
                                                    wizardError = null
                                                },
                                                label = { Text("السعر (ريال)") },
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
                                                    .testTag("wizard_custom_price_input")
                                            )
                                        }
                                    }
                                }
                            }

                            // 2. Input Methods Card (Text Area Paste + CSV/TXT File Upload)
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
                                            Icon(
                                                Icons.Default.ContentPaste,
                                                contentDescription = null,
                                                tint = BrandCyanPrimary
                                            )
                                            Text(
                                                text = "2. إدخال أكواد الكروت (لصق نصي أو ملف CSV/TXT)",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = TextPrimaryDark
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { filePickerLauncher.launch("*/*") },
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.65f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("wizard_upload_csv_txt_btn")
                                        ) {
                                            Icon(
                                                Icons.Default.FileOpen,
                                                contentDescription = null,
                                                tint = BrandCyanPrimary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "رفع ملف (CSV / TXT)",
                                                color = BrandCyanPrimary,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp
                                            )
                                        }

                                        if (rawCodesText.isNotBlank()) {
                                            OutlinedButton(
                                                onClick = {
                                                    rawCodesText = ""
                                                    uploadedFileName = null
                                                    wizardError = null
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f))
                                            ) {
                                                Icon(
                                                    Icons.Default.DeleteOutline,
                                                    contentDescription = "مسح النص",
                                                    tint = SemanticExpenseRed,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(Modifier.width(4.dp))
                                                Text("مسح", color = SemanticExpenseRed, fontSize = 12.sp)
                                            }
                                        }
                                    }

                                    if (!uploadedFileName.isNullOrBlank()) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = BrandCyanPrimary.copy(alpha = 0.12f),
                                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.4f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "📄 تم استخراج الأكواد من الملف: $uploadedFileName",
                                                color = BrandCyanPrimary,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(8.dp)
                                            )
                                        }
                                    }

                                    OutlinedTextField(
                                        value = rawCodesText,
                                        onValueChange = {
                                            rawCodesText = it
                                            wizardError = null
                                        },
                                        label = { Text("الصق قائمة أكواد الكروت هنا (سطر لكل كرت أو username,password)") },
                                        placeholder = {
                                            Text(
                                                "مثال:\n77889911\n77889922,1234\n77889933,5678",
                                                color = TextSecondaryDark.copy(alpha = 0.6f)
                                            )
                                        },
                                        minLines = 7,
                                        maxLines = 12,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = BrandCyanPrimary,
                                            unfocusedBorderColor = CyberBorder,
                                            focusedTextColor = TextPrimaryDark,
                                            unfocusedTextColor = TextPrimaryDark
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 170.dp)
                                            .testTag("wizard_raw_codes_input")
                                    )
                                }
                            }

                            // Next Button: "التالي: فحص الكروت"
                            Button(
                                onClick = {
                                    if (rawCodesText.isBlank()) {
                                        wizardError = "يرجى لصق أكواد الكروت أو رفع ملف CSV/TXT أولاً"
                                        return@Button
                                    }
                                    if (effectiveProfileName.isBlank()) {
                                        wizardError = "يرجى تحديد الباقة أو كتابة اسم الفئة"
                                        return@Button
                                    }
                                    wizardError = null
                                    isInspecting = true
                                    viewModel.inspectVoucherCandidates(
                                        rawText = rawCodesText,
                                        profileName = effectiveProfileName,
                                        packageId = selectedPackageId,
                                        unitPrice = effectiveUnitPrice,
                                        onResult = { report ->
                                            isInspecting = false
                                            inspectionReport = report
                                            editableReadyList.clear()
                                            editableReadyList.addAll(report.readyItems)
                                            currentStep = 2
                                        },
                                        onError = { err ->
                                            isInspecting = false
                                            wizardError = err
                                        }
                                    )
                                },
                                enabled = !isInspecting,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = BrandCyanPrimary,
                                    contentColor = Color(0xFF03252E)
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .testTag("add_vouchers_step1_next_btn")
                            ) {
                                if (isInspecting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        color = Color(0xFF03252E),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("جاري فحص ومطابقة الكروت مع السحابة...", fontWeight = FontWeight.ExtraBold)
                                } else {
                                    Icon(Icons.Default.FactCheck, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "التالي: فحص الكروت",
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 15.sp
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    // =====================================================================
                    // STEP 2: SMART INSPECTION & PREVIEW TABLE (4 COLORED COUNTERS)
                    // =====================================================================
                    2 -> {
                        val report = inspectionReport
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // 4 Colored Counter Cards
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                InspectionCounterBadge(
                                    title = "جاهز للحفظ",
                                    count = editableReadyList.size,
                                    color = SemanticIncomeGreen,
                                    subtitle = "صالح وفريد",
                                    tag = "counter_ready_green",
                                    modifier = Modifier.weight(1f)
                                )
                                InspectionCounterBadge(
                                    title = "موجود مسبقاً",
                                    count = report?.existingInCloudCount ?: 0,
                                    color = Color(0xFFF97316), // Orange
                                    subtitle = "مستبعد تلقائياً",
                                    tag = "counter_existing_orange",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                InspectionCounterBadge(
                                    title = "مكرر في النص",
                                    count = report?.duplicateInInputCount ?: 0,
                                    color = SemanticWarningAmber, // Yellow
                                    subtitle = "مستبعد تلقائياً",
                                    tag = "counter_duplicate_yellow",
                                    modifier = Modifier.weight(1f)
                                )
                                InspectionCounterBadge(
                                    title = "غير صالح",
                                    count = report?.invalidCount ?: 0,
                                    color = SemanticExpenseRed, // Red
                                    subtitle = "صيغة خاطئة/فارغ",
                                    tag = "counter_invalid_red",
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            // Preview Table Header
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                                border = BorderStroke(1.dp, CyberBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(CyberDarkSurface)
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "معاينة الكروت الجاهزة للحفظ (${editableReadyList.size})",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = TextPrimaryDark
                                        )
                                        Text(
                                            text = "${report?.profileName.orEmpty()} • ${report?.unitPrice ?: 0} ر.ي",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = BrandCyanPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    HorizontalDivider(color = CyberBorder)

                                    if (editableReadyList.isEmpty()) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(24.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "لا توجد كروت جاهزة للحفظ بعد استبعاد المكرر وغير الصالح. ارجع للخطوة الأولى لإضافة أكواد جديدة.",
                                                color = TextSecondaryDark,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    } else {
                                        LazyColumn(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("wizard_ready_preview_table"),
                                            contentPadding = PaddingValues(vertical = 6.dp)
                                        ) {
                                            itemsIndexed(
                                                items = editableReadyList,
                                                key = { index, item -> safeLazyKey(item.code, index) }
                                            ) { index, candidate ->
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Surface(
                                                            shape = CircleShape,
                                                            color = SemanticIncomeGreen.copy(alpha = 0.15f),
                                                            modifier = Modifier.size(28.dp)
                                                        ) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                Text(
                                                                    text = "${index + 1}",
                                                                    color = SemanticIncomeGreen,
                                                                    fontSize = 11.sp,
                                                                    fontWeight = FontWeight.Bold
                                                                )
                                                            }
                                                        }
                                                        Column {
                                                            Text(
                                                                text = candidate.code,
                                                                fontFamily = FontFamily.Monospace,
                                                                fontWeight = FontWeight.ExtraBold,
                                                                fontSize = 14.sp,
                                                                color = TextPrimaryDark
                                                            )
                                                            if (candidate.password.isNotBlank()) {
                                                                Text(
                                                                    text = "كلمة المرور: ${candidate.password}",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = TextSecondaryDark
                                                                )
                                                            }
                                                        }
                                                    }

                                                    IconButton(
                                                        onClick = { editableReadyList.remove(candidate) },
                                                        modifier = Modifier.testTag("delete_ready_row_${candidate.code}")
                                                    ) {
                                                        Icon(
                                                            Icons.Default.DeleteOutline,
                                                            contentDescription = "حذف الكرت من القائمة",
                                                            tint = SemanticExpenseRed
                                                        )
                                                    }
                                                }
                                                HorizontalDivider(color = CyberBorder.copy(alpha = 0.4f))
                                            }
                                        }
                                    }
                                }
                            }

                            // Action Buttons Row (Back to Step 1 | Save [X] Vouchers)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { currentStep = 1 },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, CyberBorder),
                                    modifier = Modifier.height(52.dp)
                                ) {
                                    Text("تعديل القائمة", color = TextPrimaryDark)
                                }

                                Button(
                                    onClick = {
                                        if (editableReadyList.isEmpty()) {
                                            wizardError = "لا توجد كروت جاهزة للحفظ"
                                            return@Button
                                        }
                                        wizardError = null
                                        isSavingBatch = true
                                        val targetProfile = report?.profileName ?: effectiveProfileName
                                        val targetPkgId = report?.packageId ?: selectedPackageId
                                        val targetPrice = report?.unitPrice ?: effectiveUnitPrice
                                        viewModel.saveVouchersBatchToVault(
                                            candidates = editableReadyList.toList(),
                                            profileName = targetProfile,
                                            packageId = targetPkgId,
                                            unitPrice = targetPrice,
                                            onSuccess = { savedCount ->
                                                isSavingBatch = false
                                                lastSavedCount = savedCount
                                                lastSavedProfileName = targetProfile
                                                rawCodesText = ""
                                                uploadedFileName = null
                                                currentStep = 3
                                            },
                                            onError = { err ->
                                                isSavingBatch = false
                                                wizardError = err
                                            }
                                        )
                                    },
                                    enabled = editableReadyList.isNotEmpty() && !isSavingBatch,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SemanticIncomeGreen,
                                        contentColor = Color(0xFF03252E)
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(52.dp)
                                        .testTag("add_vouchers_step2_save_btn")
                                ) {
                                    if (isSavingBatch) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            color = Color(0xFF03252E),
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text("جاري الحفظ الدفعي في السحابة...", fontWeight = FontWeight.ExtraBold)
                                    } else {
                                        Icon(Icons.Default.Save, contentDescription = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "حفظ [${editableReadyList.size}] كرتاً",
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 15.sp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // =====================================================================
                    // STEP 3: VAULT SAVE CONFIRMATION
                    // =====================================================================
                    else -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Card(
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                                border = BorderStroke(1.5.dp, SemanticIncomeGreen.copy(alpha = 0.65f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("add_vouchers_step3_success_card")
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = SemanticIncomeGreen.copy(alpha = 0.18f),
                                        modifier = Modifier.size(72.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Default.CloudDone,
                                                contentDescription = null,
                                                tint = SemanticIncomeGreen,
                                                modifier = Modifier.size(40.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = "تمت تغذية الخزينة السحابية بنجاح!",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = TextPrimaryDark,
                                        textAlign = TextAlign.Center
                                    )

                                    Text(
                                        text = "تم حفظ $lastSavedCount كرت من باقة ($lastSavedProfileName) دفعة واحدة (Firestore WriteBatch) في مجموعة wallet_vouchers تحت خزينة المالك (ADMIN) بحالة AVAILABLE.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextSecondaryDark,
                                        textAlign = TextAlign.Center
                                    )

                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = BrandCyanPrimary.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "إجمالي الرصيد المتاح الآن في خزينة المالك لهذه الفئة: $currentCategoryVaultBalance كرت",
                                            color = BrandCyanPrimary,
                                            fontWeight = FontWeight.ExtraBold,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(12.dp)
                                        )
                                    }

                                    Spacer(Modifier.height(8.dp))

                                    if (onNavigateToDistribute != null) {
                                        Button(
                                            onClick = onNavigateToDistribute,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = BrandCyanPrimary,
                                                contentColor = Color(0xFF03252E)
                                            ),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(50.dp)
                                                .testTag("wizard_go_to_distribute_btn")
                                        ) {
                                            Icon(Icons.Default.Send, contentDescription = null)
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = "تغذية محافظ الوكلاء ونقاط البيع الآن",
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                        }
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            editableReadyList.clear()
                                            inspectionReport = null
                                            wizardError = null
                                            currentStep = 1
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.6f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("wizard_add_another_batch_btn")
                                    ) {
                                        Icon(Icons.Default.AddCircleOutline, contentDescription = null, tint = SemanticIncomeGreen)
                                        Spacer(Modifier.width(8.dp))
                                        Text("إضافة دفعة كروت أخرى للخزينة", color = SemanticIncomeGreen, fontWeight = FontWeight.Bold)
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
private fun WizardStepperHeader(
    currentStep: Int,
    onStepClick: (Int) -> Unit
) {
    val steps = listOf(
        1 to "1. الباقة والإدخال",
        2 to "2. الفحص الذكي",
        3 to "3. الحفظ في الخزينة"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CyberDarkCardElevated, RoundedCornerShape(14.dp))
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        steps.forEach { (stepNum, label) ->
            val isActive = currentStep == stepNum
            val isDone = currentStep > stepNum
            val accent = when {
                isDone -> SemanticIncomeGreen
                isActive -> BrandCyanPrimary
                else -> TextSecondaryDark
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isActive || isDone) accent.copy(alpha = 0.16f) else Color.Transparent,
                border = if (isActive || isDone) BorderStroke(1.dp, accent.copy(alpha = 0.55f)) else null,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onStepClick(stepNum) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (isDone) {
                        Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = SemanticIncomeGreen,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = label,
                        fontSize = 11.sp,
                        fontWeight = if (isActive || isDone) FontWeight.ExtraBold else FontWeight.Medium,
                        color = if (isActive || isDone) accent else TextSecondaryDark,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun InspectionCounterBadge(
    title: String,
    count: Int,
    color: Color,
    subtitle: String,
    tag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = color.copy(alpha = 0.13f),
        border = BorderStroke(1.2.dp, color.copy(alpha = 0.55f)),
        modifier = modifier.testTag(tag)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimaryDark
                )
                Text(
                    text = "$count",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = color
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = color.copy(alpha = 0.9f),
                fontSize = 10.sp
            )
        }
    }
}
