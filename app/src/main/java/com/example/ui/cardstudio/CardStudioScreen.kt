package com.example.ui.cardstudio

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.card.CardBatch
import com.example.data.card.TemplateSyncPhase
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOnline
import com.example.util.CardPdfDocumentGenerator
import com.example.util.PrintGridCalculator

/**
 * Canva-like, focused Card Design & Print Studio Screen.
 *
 * Strictly de-duplicated from QuickCardGeneratorScreen:
 * - Zero redundant batch generation forms (hands off cleanly via [onGenerateWithTemplate]).
 * - 100% WYSIWYG [InteractiveCardCanvas] powered by [CardVisualRenderer] (matches 300 DPI PDF).
 * - 30-step Undo/Redo, Live Cloud Sync indicator, Full-Sheet Pinch-to-Zoom preview,
 *   and 6 focused bottom contextual tools.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardStudioScreen(
    onNavigateBack: () -> Unit,
    viewModel: CardStudioViewModel = viewModel(),
    onGenerateWithTemplate: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val savedTemplates by viewModel.templates.collectAsStateWithLifecycle()
    val availablePackages by viewModel.availablePackages.collectAsStateWithLifecycle()
    val batches by viewModel.batches.collectAsStateWithLifecycle()
    val syncStatus by viewModel.templateSyncStatus.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var activeTool by remember { mutableStateOf<CardEditorTool?>(null) }
    var selectedElement by remember { mutableStateOf<CardCanvasElement?>(null) }
    var showFullSheetPreview by remember { mutableStateOf(false) }
    var showBatchHistory by remember { mutableStateOf(false) }
    var previewSeparatePassword by remember { mutableStateOf(false) }

    // Honor navigation handoff from QuickCardBatchSuccessView ("فتح الدفعة في الاستوديو")
    LaunchedEffect(uiState.activeTab) {
        if (uiState.activeTab == CardStudioTab.BATCHES) {
            showBatchHistory = true
            viewModel.selectTab(CardStudioTab.DESIGNER)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.userMessage.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Zero-permission Android Photo Picker for Background & Logo images
    val pickBackgroundLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.setCustomBackgroundImage(uri, context)
        }
    }
    val pickLogoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.setLogoImage(uri, context)
        }
    }
    var pendingSavePdfBatch by remember { mutableStateOf<CardBatch?>(null) }
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val targetBatch = pendingSavePdfBatch
        pendingSavePdfBatch = null
        if (uri != null && targetBatch != null) {
            viewModel.saveBatchPdfToUri(context, uri, targetBatch, uiState.selectedPrintFormat)
        }
    }

    BackHandler(enabled = activeTool != null || showFullSheetPreview || showBatchHistory) {
        when {
            showFullSheetPreview -> showFullSheetPreview = false
            showBatchHistory -> showBatchHistory = false
            activeTool != null -> activeTool = null
        }
    }

    val template = uiState.editingTemplate
    val resolvedLayout = remember(template.printGridSettings, template.showCutLines, uiState.selectedPrintFormat) {
        PrintGridCalculator.resolve(
            format = uiState.selectedPrintFormat,
            settings = template.printGridSettings,
            showCutLines = template.showCutLines
        )
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("card_studio_screen"),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "استوديو الكروت",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = template.name.ifBlank { "قالب بدون اسم" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("btn_card_studio_back")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع"
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.undoTemplateEdit() },
                        enabled = uiState.canUndo,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("btn_studio_undo")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Undo,
                            contentDescription = "تراجع"
                        )
                    }
                    IconButton(
                        onClick = { viewModel.redoTemplateEdit() },
                        enabled = uiState.canRedo,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("btn_studio_redo")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Redo,
                            contentDescription = "إعادة"
                        )
                    }
                    IconButton(
                        onClick = { showBatchHistory = true },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("btn_studio_batch_history")
                    ) {
                        BadgedBox(
                            badge = {
                                if (batches.isNotEmpty()) {
                                    Badge { Text(batches.size.coerceAtMost(99).toString()) }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = "سجل الدفعات والطباعة"
                            )
                        }
                    }
                    IconButton(
                        onClick = { viewModel.saveEditingTemplate() },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("btn_studio_save_template")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Save,
                            contentDescription = "حفظ القالب",
                            tint = BrandCyanPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            )
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Primary Action Handoff CTA to QuickCardGeneratorScreen
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                viewModel.saveEditingTemplate()
                                if (onGenerateWithTemplate != null) {
                                    onGenerateWithTemplate()
                                } else {
                                    showBatchHistory = true
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_studio_generate_with_template")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = null,
                                tint = Color.Black,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "توليد وطباعة دفعة بهذا التصميم",
                                color = Color.Black,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                CardEditorBottomToolbar(
                    activeTool = activeTool,
                    onSelectTool = { tool ->
                        activeTool = if (activeTool == tool) null else tool
                    }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 620.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Compact Status Strip: Cloud Sync Pill + Prominent Full-Sheet Preview Trigger
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CloudSyncStatusPill(
                        phase = syncStatus.phase,
                        onClick = { viewModel.syncTemplatesWithCloud(showFeedback = true) }
                    )

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = BrandCyanPrimary.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clickable { showFullSheetPreview = true }
                            .testTag("btn_open_full_sheet_preview")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Preview,
                                contentDescription = null,
                                tint = BrandCyanPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "معاينة الورقة",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = BrandCyanPrimary
                            )
                        }
                    }
                }

                // Active Print Format & Physical Dimensions Summary Bar (tap opens Size Sheet)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { activeTool = CardEditorTool.SIZE }
                        .testTag("studio_active_size_pill")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = resolvedLayout.summaryLabelAr(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "تغيير المقاس",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = BrandCyanPrimary
                        )
                    }
                }

                // Overflow warning if CUSTOM_MM / CUSTOM_GRID exceeds paper bounds
                resolvedLayout.overflowWarningAr?.let { warning ->
                    Surface(
                        color = SemanticWarningAmber.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = SemanticWarningAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(text = warning, fontSize = 11.5.sp, color = SemanticWarningAmber)
                        }
                    }
                }

                // Center WYSIWYG Interactive Card Canvas (100% Parity with 300 DPI PDF)
                InteractiveCardCanvas(
                    template = template,
                    resolvedLayout = resolvedLayout,
                    selectedElement = selectedElement,
                    onSelectElement = { selectedElement = it },
                    onBeginDrag = { viewModel.beginCanvasElementDrag() },
                    onDragElementLayout = { element, layout ->
                        viewModel.updateElementLayout(element.key, layout, recordUndo = false)
                    },
                    onCommitElementLayout = { element, layout ->
                        viewModel.updateElementLayout(element.key, layout, recordUndo = true)
                    },
                    onHideElement = { element ->
                        viewModel.updateEditingTemplate(element.hideOn(template), recordUndo = true)
                    },
                    onRestoreElement = { element ->
                        viewModel.updateEditingTemplate(element.showOn(template), recordUndo = true)
                    },
                    onShowAllElements = {
                        viewModel.updateEditingTemplate(CardCanvasElement.showAllOn(template), recordUndo = true)
                    },
                    onResetPositions = { viewModel.resetAllElementPositions() },
                    previewSeparatePassword = previewSeparatePassword
                )

                // Quick Preview Toggle Row (Separate Password + Code Style)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = previewSeparatePassword,
                        onClick = { previewSeparatePassword = !previewSeparatePassword },
                        label = { Text("معاينة كلمة مرور منفصلة", fontSize = 11.5.sp) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Password,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("chip_studio_separate_password")
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    // Contextual Bottom Sheets
    when (activeTool) {
        CardEditorTool.TEMPLATES -> {
            CardTemplateGallerySheet(
                savedTemplates = savedTemplates,
                activeTemplateId = template.id,
                availablePackages = availablePackages,
                onSelectSavedTemplate = { viewModel.selectTemplate(it) },
                onCreateFromStarter = { viewModel.createStarterTemplate(it) },
                onCreateNewTemplate = { name, priceText, quotaText, validityText, networkName, supportPhone, profile, targetPackageName, themePreset ->
                    viewModel.createNewTemplate(
                        name = name,
                        priceText = priceText,
                        quotaText = quotaText,
                        validityText = validityText,
                        networkName = networkName,
                        supportPhone = supportPhone,
                        profile = profile,
                        targetPackageName = targetPackageName,
                        themePreset = themePreset
                    )
                },
                onUpdateTemplateMetadata = { templateId, name, priceText, quotaText, validityText, networkName, supportPhone, profile, targetPackageName ->
                    viewModel.updateTemplateMetadata(
                        templateId = templateId,
                        name = name,
                        priceText = priceText,
                        quotaText = quotaText,
                        validityText = validityText,
                        networkName = networkName,
                        supportPhone = supportPhone,
                        profile = profile,
                        targetPackageName = targetPackageName
                    )
                },
                onDuplicateTemplate = { viewModel.duplicateTemplate(it) },
                onDeleteTemplate = { viewModel.deleteTemplate(it) },
                onImportPhotoshopImage = {
                    pickBackgroundLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onDismiss = { activeTool = null }
            )
        }

        CardEditorTool.SIZE -> {
            PrintSizeSheetPanel(
                selectedFormat = uiState.selectedPrintFormat,
                gridSettings = template.printGridSettings,
                showCutLines = template.showCutLines,
                resolvedLayout = resolvedLayout,
                onSelectPreset = { viewModel.selectPrintFormat(it) },
                onUpdateGridSettings = { viewModel.updatePrintGridSettings(it) },
                onToggleCutLines = { viewModel.toggleCutLines(it) },
                onDismiss = { activeTool = null }
            )
        }

        CardEditorTool.TEXTS -> {
            CardTextsEditorSheet(
                template = template,
                onUpdateTemplate = { viewModel.updateEditingTemplate(it) },
                onToggleCodeOnly = { viewModel.toggleStudioCodeOnlyMode() },
                onShowAllElements = {
                    viewModel.updateEditingTemplate(CardCanvasElement.showAllOn(template), recordUndo = true)
                },
                onDismiss = { activeTool = null }
            )
        }

        CardEditorTool.COLORS_LOGO -> {
            CardColorsAndLogoSheet(
                template = template,
                onUpdateTemplate = { viewModel.updateEditingTemplate(it) },
                onPickLogoImage = {
                    pickLogoLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onRemoveLogoImage = { viewModel.removeLogoImage() },
                onDismiss = { activeTool = null }
            )
        }

        CardEditorTool.BACKGROUND -> {
            CardBackgroundEditorSheet(
                template = template,
                onApplyThemePreset = { viewModel.applyThemePreset(it) },
                onPickBackgroundImage = {
                    pickBackgroundLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onRemoveBackgroundImage = { viewModel.removeCustomBackgroundImage() },
                onApplyPhotoshopOverlayMode = { viewModel.applyPhotoshopOverlayMode() },
                onUpdateOverlayAlpha = { alpha ->
                    viewModel.updateEditingTemplate(template.copy(overlayAlpha = alpha), recordUndo = false)
                },
                onToggleBackgroundFitFull = { fitFull ->
                    viewModel.updateEditingTemplate(template.copy(backgroundFitFullImage = fitFull), recordUndo = true)
                },
                onDismiss = { activeTool = null }
            )
        }

        CardEditorTool.CODE_QR -> {
            CardCodeAndQrSheet(
                template = template,
                previewSeparatePassword = previewSeparatePassword,
                onSelectCodeBoxStyle = { viewModel.applyCodeBoxStyle(it) },
                onUpdateTemplate = { viewModel.updateEditingTemplate(it, recordUndo = true) },
                onUpdateTemplateLive = { viewModel.updateEditingTemplate(it, recordUndo = false) },
                onTogglePreviewSeparatePassword = { previewSeparatePassword = it },
                onDismiss = { activeTool = null }
            )
        }

        null -> Unit
    }

    if (showFullSheetPreview) {
        FullSheetPreviewDialog(
            template = template,
            pageFormat = uiState.selectedPrintFormat,
            onDismiss = { showFullSheetPreview = false },
            onExportSamplePdf = { viewModel.previewAndSaveSamplePdf(context) },
            isExportingPdf = uiState.isGeneratingPdf
        )
    }

    if (showBatchHistory) {
        CardBatchHistorySheet(
            batches = batches,
            selectedPrintFormat = uiState.selectedPrintFormat,
            isGeneratingPdf = uiState.isGeneratingPdf,
            pdfProgress = uiState.pdfProgress,
            onExportBatchPdf = { batch ->
                viewModel.exportAndSharePdf(context, batch, uiState.selectedPrintFormat)
            },
            onSaveBatchPdf = { batch ->
                pendingSavePdfBatch = batch
                savePdfLauncher.launch(CardPdfDocumentGenerator.suggestedBatchPdfFileName(batch))
            },
            onShareBatchScript = { batch ->
                viewModel.shareMikrotikScript(context, batch)
            },
            onDeleteBatch = { id -> viewModel.deleteBatch(id) },
            onDismiss = { showBatchHistory = false }
        )
    }
}

@Composable
private fun CloudSyncStatusPill(
    phase: TemplateSyncPhase,
    onClick: () -> Unit
) {
    val (label, icon, tint) = when (phase) {
        TemplateSyncPhase.SYNCING -> Triple("جاري المزامنة...", Icons.Default.CloudSync, BrandCyanPrimary)
        TemplateSyncPhase.SYNCED -> Triple("متزامن سحابياً", Icons.Default.CloudDone, StatusOnline)
        TemplateSyncPhase.ERROR -> Triple("إعادة المزامنة", Icons.Default.CloudOff, SemanticWarningAmber)
        TemplateSyncPhase.OFFLINE_LOCAL_ONLY, TemplateSyncPhase.IDLE ->
            Triple("مزامنة القوالب", Icons.Default.CloudSync, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.4f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .testTag("btn_studio_cloud_sync")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = tint
            )
        }
    }
}
