package com.example.ui.cardstudio

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import androidx.annotation.Keep
import com.example.data.card.CardBatch
import com.example.data.card.CardBatchExportDestination
import com.example.data.card.CardInjectionStatus
import com.example.data.card.CardInjectionTarget
import com.example.data.card.CardPreviewMode
import com.example.data.card.CardStudioRepository
import com.example.data.card.CardTemplate
import com.example.data.card.CardThemePreset
import com.example.data.card.CodeBoxStyle
import com.example.data.card.ElementLayout
import com.example.data.card.defaultElementLayout
import com.example.data.card.GeneratedCard
import com.example.data.card.CardCharacterSet
import com.example.data.card.CardPrintGridSettings
import com.example.data.card.CardTemplateImageCodec
import com.example.data.card.PasswordPattern
import com.example.data.card.PrintPageFormat
import com.example.data.card.TemplateCloudSyncStatus
import com.example.data.card.TemplateImageKind
import com.example.data.card.quotaMb
import com.example.data.card.uptimeHours
import com.example.data.card.profileName
import com.example.data.local.entity.CardPackageEntity
import com.example.data.wallet.CardGenerationDestinationMode
import com.example.data.wallet.DigitalWalletGenerationSummary
import com.example.domain.card.CardSubmissionGuard
import com.example.domain.card.CryptographicCardCodeEngine
import com.example.util.CardPdfDocumentGenerator
import com.example.util.ExternalWalletExportFormat
import com.example.util.ExternalWalletFileExporter
import com.example.util.MikroTikCardProvisioner
import com.example.util.PrintGridCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.data.network.RouterProfilesRepository
import com.example.data.network.MikrotikApiClient
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

enum class CardStudioTab(
    val titleAr: String,
    val shortTitle: String,
    val subtitle: String
) {
    GENERATOR(
        titleAr = "معايير وتوليد الدفعة ⚡",
        shortTitle = "توليد",
        subtitle = "إعداد الأكواد وربط الباقات وحقن RouterOS"
    ),
    TEMPLATES(
        titleAr = "القوالب و AI 🎨",
        shortTitle = "القوالب",
        subtitle = "تصفح القوالب والسمات السحابية الجاهزة"
    ),
    DESIGNER(
        titleAr = "عناصر ومقاس الكرت 🎛️",
        shortTitle = "التصميم",
        subtitle = "تعديل النصوص والشعار ورمز QR والألوان"
    ),
    BATCHES(
        titleAr = "ورقة A4 والطباعة 📄",
        shortTitle = "الطباعة",
        subtitle = "تخطيط 24 أو 42 كرت وخطوط القص وتصدير PDF"
    )
}

enum class CardSystemTarget(val displayNameAr: String) {
    HOTSPOT("نظام الهوتسبوت (Hotspot)"),
    USER_MANAGER("نظام اليوزرمانجر (UserManager)")
}

@Keep
enum class ExternalWalletExecutionMode(
    val titleAr: String,
    val subtitleAr: String
) {
    INJECT_AND_EXPORT(
        titleAr = "حقن في الراوتر + تصدير الملف الخارجي معاً (موصى به)",
        subtitleAr = "تُحقن الكروت في الميكروتك أولاً ثم تصبح جاهزة للحفظ والمشاركة بصيغة CSV و TXT"
    ),
    EXPORT_WITH_RSC(
        titleAr = "تصدير الملف الخارجي + ملف سكربت RSC",
        subtitleAr = "توليد الدفعة وتصدير ملفات CSV / TXT مع سكربت .rsc لحقنها في الراوتر لاحقاً"
    )
}

data class CompletedBatchSummary(
    val batch: CardBatch,
    val destinationMode: CardGenerationDestinationMode,
    val injectedToRouter: Boolean,
    val injectedCount: Int = 0,
    val walletSummary: DigitalWalletGenerationSummary? = null,
    val externalWalletMode: ExternalWalletExecutionMode? = null,
    val csvExported: Boolean = false,
    val txtExported: Boolean = false,
    val completedAt: Long = System.currentTimeMillis()
)

data class CardStudioUiState(
    val activeTab: CardStudioTab = CardStudioTab.DESIGNER,
    val selectedSystemTarget: CardSystemTarget = CardSystemTarget.HOTSPOT,
    val generationDestinationMode: CardGenerationDestinationMode = CardGenerationDestinationMode.PRINT_PDF,
    val externalWalletExecutionMode: ExternalWalletExecutionMode = ExternalWalletExecutionMode.INJECT_AND_EXPORT,
    val editingTemplate: CardTemplate = CardTemplate(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val previewMode: CardPreviewMode = CardPreviewMode.A4_FULL_SHEET,
    val isGenerating: Boolean = false,
    val isSubmissionLocked: Boolean = false,
    val completedBatchSummary: CompletedBatchSummary? = null,
    val selectedBatchForPreview: CardBatch? = null,
    val batchTitleInput: String = "",
    val mikrotikCommentPreview: String = "",
    val internalNoteInput: String = "",
    val batchCountInput: Int = 24,
    val batchProfileInput: String = "",
    val batchPrefixInput: String = "",
    val batchUserLengthInput: Int = CryptographicCardCodeEngine.DEFAULT_NUMERIC_LENGTH,
    val batchCharacterSet: CardCharacterSet = CardCharacterSet.NUMBERS_ONLY,
    val batchPasswordPattern: PasswordPattern = PasswordPattern.SAME_AS_USERNAME,
    val selectedPrintFormat: PrintPageFormat = PrintPageFormat.A4_GRID_24,
    val generatedPdfFile: File? = null,
    val generatedPdfParts: List<File> = emptyList(),
    val isGeneratingPdf: Boolean = false,
    val pdfProgress: Pair<Int, Int>? = null,
    val isInjectingToRouter: Boolean = false,
    val activeInjectionBatchId: String? = null,
    val injectProgress: Pair<Int, Int>? = null,
    val injectSuccessDialogCount: Int? = null,
    val digitalWalletSummaryDialog: DigitalWalletGenerationSummary? = null,
    val missingProfileWarning: Pair<CardBatch, String>? = null
) {
    val isActionBusy: Boolean
        get() = isGenerating || isInjectingToRouter || isSubmissionLocked
}

class CardStudioViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = CardStudioRepository.getInstance(application)
    private val routerProfilesRepository = RouterProfilesRepository.getInstance(application)

    val templates: StateFlow<List<CardTemplate>> = repository.templates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val templateSyncStatus: StateFlow<TemplateCloudSyncStatus> = repository.templateSyncStatus

    val batches: StateFlow<List<CardBatch>> = repository.batches
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val availablePackages: StateFlow<List<com.example.data.local.entity.CardPackageEntity>> = com.example.data.local.AppDatabase.getInstance(application).cardPackageDao().getAllPackagesFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiState = MutableStateFlow(CardStudioUiState())
    val uiState: StateFlow<CardStudioUiState> = _uiState.asStateFlow()

    private val _userMessage = MutableSharedFlow<String>()
    val userMessage: SharedFlow<String> = _userMessage.asSharedFlow()
    private val submissionGuard = CardSubmissionGuard(debounceMs = CardSubmissionGuard.DEFAULT_DEBOUNCE_MS)
    private val isCreatingPdf = AtomicBoolean(false)
    private val isAnyBatchInjecting = AtomicBoolean(false)
    private val activeInjectionIds = ConcurrentHashMap.newKeySet<String>()
    private val pendingPostInjectionCallbacks = ConcurrentHashMap<String, (CardBatch, com.example.data.card.BatchStockInResult) -> Unit>()
    private val pendingSummaryConfigs = ConcurrentHashMap<String, Pair<CardGenerationDestinationMode, ExternalWalletExecutionMode?>>()
    private val undoStack = CardStudioUndoStack(maxSteps = CardStudioUndoStack.DEFAULT_MAX_STEPS)
    private var initialTemplateLoaded = false

    fun selectGenerationDestinationMode(mode: CardGenerationDestinationMode) {
        _uiState.update { current ->
            val adjustedCount = when {
                (mode == CardGenerationDestinationMode.DIGITAL_WALLET ||
                    mode == CardGenerationDestinationMode.EXTERNAL_WALLET) &&
                    (current.batchCountInput == 24 || current.batchCountInput == 42) -> 50
                mode == CardGenerationDestinationMode.PRINT_PDF &&
                    current.batchCountInput == 50 -> 24
                else -> current.batchCountInput
            }
            current.copy(
                generationDestinationMode = mode,
                batchCountInput = adjustedCount
            )
        }
    }

    fun selectExternalWalletExecutionMode(mode: ExternalWalletExecutionMode) {
        _uiState.update { it.copy(externalWalletExecutionMode = mode) }
    }

    fun showDigitalWalletSummary(
        summary: DigitalWalletGenerationSummary,
        batch: CardBatch? = null
    ) {
        submissionGuard.release()
        val resolvedBatch = batch
            ?: batches.value.firstOrNull { it.id == summary.batchId }
            ?: _uiState.value.selectedBatchForPreview
        _uiState.update { current ->
            if (resolvedBatch != null) {
                current.copy(
                    isSubmissionLocked = false,
                    digitalWalletSummaryDialog = null,
                    completedBatchSummary = CompletedBatchSummary(
                        batch = resolvedBatch,
                        destinationMode = CardGenerationDestinationMode.DIGITAL_WALLET,
                        injectedToRouter = true,
                        injectedCount = summary.quantity,
                        walletSummary = summary
                    )
                )
            } else {
                current.copy(
                    isSubmissionLocked = false,
                    digitalWalletSummaryDialog = summary
                )
            }
        }
    }

    fun dismissDigitalWalletSummaryDialog() {
        _uiState.update { it.copy(digitalWalletSummaryDialog = null) }
    }

    fun startNewBatch() {
        submissionGuard.resetForNewBatch()
        _uiState.update { current ->
            current.copy(
                completedBatchSummary = null,
                injectSuccessDialogCount = null,
                digitalWalletSummaryDialog = null,
                isSubmissionLocked = false
            ).withBatchIdentity(current.editingTemplate, current.batchProfileInput, nextBatchNumber())
        }
    }

    fun saveExternalWalletFileToUri(
        context: Context,
        uri: Uri,
        batch: CardBatch,
        format: ExternalWalletExportFormat
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val bytes = ExternalWalletFileExporter.buildExportBytes(batch, format)
                ExternalWalletFileExporter.writeToUri(context, uri, bytes)
            }
            if (result.isSuccess) {
                runCatching { repository.markBatchExternalWalletExported(batch.id) }
                updateSummaryExportFlags(batch.id, format)
                val extLabel = if (format == ExternalWalletExportFormat.CSV) "CSV" else "TXT"
                _userMessage.emit("تم حفظ ملف المحفظة الخارجية ($extLabel) في الجهاز بنجاح (${batch.cardCount} كرت)")
            } else {
                _userMessage.emit("تعذر حفظ الملف: ${result.exceptionOrNull()?.message ?: "خطأ غير معروف"}")
            }
        }
    }

    fun shareExternalWalletFile(
        context: Context,
        batch: CardBatch,
        format: ExternalWalletExportFormat
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                ExternalWalletFileExporter.shareExportFile(context, batch, format)
            }
            if (result.isSuccess) {
                runCatching { repository.markBatchExternalWalletExported(batch.id) }
                updateSummaryExportFlags(batch.id, format)
            } else {
                _userMessage.emit("تعذر مشاركة ملف المحفظة: ${result.exceptionOrNull()?.message ?: "خطأ غير معروف"}")
            }
        }
    }

    private fun updateSummaryExportFlags(batchId: String, format: ExternalWalletExportFormat) {
        val refreshedBatch = batches.value.firstOrNull { it.id == batchId }
        _uiState.update { current ->
            val summary = current.completedBatchSummary
            if (summary != null && summary.batch.id == batchId) {
                current.copy(
                    completedBatchSummary = summary.copy(
                        batch = refreshedBatch ?: summary.batch.copy(
                            exportDestination = CardBatchExportDestination.EXTERNAL_WALLET,
                            externalWalletExportedAt = System.currentTimeMillis()
                        ),
                        csvExported = summary.csvExported || format == ExternalWalletExportFormat.CSV,
                        txtExported = summary.txtExported || format == ExternalWalletExportFormat.TXT
                    )
                )
            } else {
                current
            }
        }
    }

    fun selectPackageForGeneration(pkg: CardPackageEntity) {
        val q = pkg.quotaMb
        val u = pkg.uptimeHours
        val p = pkg.profileName
        val priceText = "${pkg.retailPriceMinor / 100L} ر.ي"

        _uiState.update { current ->
            val updatedTemplate = current.editingTemplate.copy(
                targetPackageName = pkg.name,
                targetPackageProfile = p,
                priceText = priceText,
                quotaText = if (q > 0) "$q ميجا" else "سعة مفتوحة",
                validityText = if (u > 0) "$u ساعة" else "وقت مفتوح"
            )
            current.copy(
                activeTab = CardStudioTab.GENERATOR,
                batchProfileInput = p,
                editingTemplate = updatedTemplate
            ).withBatchIdentity(updatedTemplate, p, nextBatchNumber())
        }
    }

    init {
        viewModelScope.launch {
            repository.templates.collect { list ->
                if (list.isNotEmpty()) {
                    if (!initialTemplateLoaded) {
                        initialTemplateLoaded = true
                        val template = list.first()
                        _uiState.update {
                            it.copy(editingTemplate = template, batchProfileInput = template.targetPackageProfile)
                                .withBatchIdentity(template, template.targetPackageProfile, nextBatchNumber())
                        }
                    } else {
                        val currentEditing = _uiState.value.editingTemplate
                        val matchingInRepo = list.firstOrNull { it.id == currentEditing.id }
                        if (matchingInRepo == null) {
                            val first = list.first()
                            _uiState.update {
                                it.copy(editingTemplate = first, batchProfileInput = first.targetPackageProfile)
                                    .withBatchIdentity(first, first.targetPackageProfile, nextBatchNumber())
                            }
                        } else if (matchingInRepo != currentEditing) {
                            _uiState.update {
                                it.copy(editingTemplate = matchingInRepo)
                            }
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            runCatching { repository.syncTemplatesWithCloud() }
        }
    }

    fun selectTab(tab: CardStudioTab) {
        _uiState.value = _uiState.value.copy(activeTab = tab)
    }

    fun selectSystemTarget(target: CardSystemTarget) {
        _uiState.update { it.copy(selectedSystemTarget = target) }
    }

    fun selectTemplate(template: CardTemplate) {
        undoStack.clear()
        _uiState.update {
            it.copy(
                editingTemplate = template,
                batchProfileInput = template.targetPackageProfile,
                canUndo = false,
                canRedo = false
            ).withBatchIdentity(template, template.targetPackageProfile, nextBatchNumber())
        }
    }

    fun setEditingTemplate(template: CardTemplate) {
        undoStack.clear()
        _uiState.update {
            it.copy(
                editingTemplate = template,
                activeTab = CardStudioTab.DESIGNER,
                batchProfileInput = template.targetPackageProfile,
                canUndo = false,
                canRedo = false
            ).withBatchIdentity(template, template.targetPackageProfile, nextBatchNumber())
        }
    }

    fun beginCanvasElementDrag() {
        undoStack.recordBeforeChange(_uiState.value.editingTemplate)
        _uiState.update { it.copy(canUndo = undoStack.canUndo, canRedo = undoStack.canRedo) }
    }

    fun undoTemplateEdit() {
        val current = _uiState.value.editingTemplate
        val previous = undoStack.undo(current) ?: return
        _uiState.update {
            it.copy(
                editingTemplate = previous,
                canUndo = undoStack.canUndo,
                canRedo = undoStack.canRedo
            )
        }
    }

    fun redoTemplateEdit() {
        val current = _uiState.value.editingTemplate
        val next = undoStack.redo(current) ?: return
        _uiState.update {
            it.copy(
                editingTemplate = next,
                canUndo = undoStack.canUndo,
                canRedo = undoStack.canRedo
            )
        }
    }

    private fun applyTemplateMutation(
        updated: CardTemplate,
        recordUndo: Boolean = true
    ) {
        _uiState.update { current ->
            if (updated == current.editingTemplate) return@update current
            if (recordUndo) {
                undoStack.recordBeforeChange(current.editingTemplate)
            }
            val next = current.copy(
                editingTemplate = updated,
                canUndo = undoStack.canUndo,
                canRedo = undoStack.canRedo
            )
            if (updated.targetPackageProfile != current.editingTemplate.targetPackageProfile ||
                updated.targetPackageName != current.editingTemplate.targetPackageName
            ) {
                next.copy(batchProfileInput = updated.targetPackageProfile)
                    .withBatchIdentity(updated, updated.targetPackageProfile, nextBatchNumber())
            } else {
                next
            }
        }
    }

    fun updateEditingTemplate(updated: CardTemplate, recordUndo: Boolean = true) {
        applyTemplateMutation(updated, recordUndo = recordUndo)
    }

    fun createStarterTemplate(starter: CardTemplate) {
        viewModelScope.launch {
            val current = _uiState.value.editingTemplate
            val fresh = starter.copy(
                id = java.util.UUID.randomUUID().toString(),
                networkName = current.networkName.ifBlank { starter.networkName },
                supportPhone = current.supportPhone.ifBlank { starter.supportPhone },
                priceText = current.priceText.ifBlank { starter.priceText },
                quotaText = current.quotaText.ifBlank { starter.quotaText },
                validityText = current.validityText.ifBlank { starter.validityText },
                targetPackageProfile = current.targetPackageProfile.ifBlank { starter.targetPackageProfile },
                targetPackageName = current.targetPackageName.ifBlank { starter.targetPackageName },
                createdAt = System.currentTimeMillis(),
                updatedAtMillis = System.currentTimeMillis()
            )
            repository.saveTemplate(fresh)
            selectTemplate(fresh)
            _userMessage.emit("تم تطبيق القالب '${fresh.name}' وحفظه في مكتبتك")
        }
    }

    fun applyPhotoshopOverlayMode() {
        val current = _uiState.value.editingTemplate
        val updated = current.copy(
            templateCategory = "PHOTOSHOP",
            showNetworkName = false,
            showPrice = false,
            showValidity = false,
            showCreationDate = false,
            showSupportPhone = false,
            showSerialNumber = false,
            showCredentials = true,
            overlayAlpha = 0f
        )
        applyTemplateMutation(updated, recordUndo = true)
        viewModelScope.launch {
            _userMessage.emit("تم تفعيل وضع فوتوشوب: طباعة الكود ورمز QR مباشرة فوق تصميمك")
        }
    }

    private fun nextBatchNumber(): Long = (batches.value.maxOfOrNull { it.batchNumber } ?: 0L) + 1L

    private fun CardStudioUiState.withBatchIdentity(
        template: CardTemplate,
        profile: String,
        sequence: Long,
        createdAt: Long = System.currentTimeMillis()
    ): CardStudioUiState {
        val date = SimpleDateFormat("dd/MM", Locale.US).format(Date(createdAt))
        val packageName = template.targetPackageName.ifBlank { template.name.ifBlank { profile } }
        val title = "$packageName (${template.quotaText}) - $date #$sequence"
        return copy(
            batchTitleInput = title,
            mikrotikCommentPreview = com.example.data.card.createMikrotikBatchComment(profile, createdAt, sequence)
        )
    }

    fun applyThemePreset(preset: CardThemePreset) {
        val current = _uiState.value.editingTemplate
        val updated = when (preset) {
            CardThemePreset.CYBER_NEON -> current.copy(
                themePreset = preset,
                primaryColorHex = 0xFF00F0FF,
                backgroundColorHex = 0xFF080318,
                gradientEndColorHex = 0xFF12062B,
                textColorHex = 0xFFFFFFFF,
                accentColorHex = 0xFFFF007F,
                badgeBgColorHex = 0xFF00F0FF,
                badgeTextColorHex = 0xFF000000,
                codeBoxStyle = CodeBoxStyle.PILL_BADGE
            )
            CardThemePreset.ROYAL_GOLD -> current.copy(
                themePreset = preset,
                primaryColorHex = 0xFFEAB308,
                backgroundColorHex = 0xFF0C0A09,
                gradientEndColorHex = 0xFF1C1917,
                textColorHex = 0xFFFEF08A,
                accentColorHex = 0xFFCA8A04,
                badgeBgColorHex = 0xFFEAB308,
                badgeTextColorHex = 0xFF000000,
                codeBoxStyle = CodeBoxStyle.MODERN_BOX
            )
            CardThemePreset.CORPORATE_BLUE -> current.copy(
                themePreset = preset,
                primaryColorHex = 0xFF38BDF8,
                backgroundColorHex = 0xFF071322,
                gradientEndColorHex = 0xFF0F2744,
                textColorHex = 0xFFFFFFFF,
                accentColorHex = 0xFF0284C7,
                badgeBgColorHex = 0xFF0284C7,
                badgeTextColorHex = 0xFFFFFFFF,
                codeBoxStyle = CodeBoxStyle.TICKET_DASHED
            )
            CardThemePreset.CLEAN_WHITE -> current.copy(
                themePreset = preset,
                primaryColorHex = 0xFF0284C7,
                backgroundColorHex = 0xFFFFFFFF,
                gradientEndColorHex = 0xFFF8FAFC,
                textColorHex = 0xFF0F172A,
                accentColorHex = 0xFF64748B,
                badgeBgColorHex = 0xFF0F172A,
                badgeTextColorHex = 0xFFFFFFFF,
                codeBoxStyle = CodeBoxStyle.MODERN_BOX
            )
            CardThemePreset.SPORT_SPEED -> current.copy(
                themePreset = preset,
                primaryColorHex = 0xFFEA580C,
                backgroundColorHex = 0xFF141418,
                gradientEndColorHex = 0xFF202028,
                textColorHex = 0xFFFFFFFF,
                accentColorHex = 0xFFF59E0B,
                badgeBgColorHex = 0xFFEA580C,
                badgeTextColorHex = 0xFFFFFFFF,
                codeBoxStyle = CodeBoxStyle.MODERN_BOX
            )
            CardThemePreset.SCRATCH_CARD -> current.copy(
                themePreset = preset,
                primaryColorHex = 0xFFF59E0B,
                backgroundColorHex = 0xFF1E293B,
                gradientEndColorHex = 0xFF0F172A,
                textColorHex = 0xFFFFFFFF,
                accentColorHex = 0xFFD97706,
                badgeBgColorHex = 0xFFF59E0B,
                badgeTextColorHex = 0xFF000000,
                codeBoxStyle = CodeBoxStyle.SCRATCH_FOIL
            )
        }
        applyTemplateMutation(updated, recordUndo = true)
    }

    fun applyCodeBoxStyle(style: CodeBoxStyle) {
        val updated = _uiState.value.editingTemplate.copy(codeBoxStyle = style)
        applyTemplateMutation(updated, recordUndo = true)
    }

    fun saveEditingTemplate() {
        viewModelScope.launch {
            repository.saveTemplate(_uiState.value.editingTemplate)
            _userMessage.emit("تم حفظ قالب الكروت بنجاح")
        }
    }

    fun resetTemplatesToDefault() {
        viewModelScope.launch {
            repository.resetToDefaultTemplates()
            _userMessage.emit("تمت استعادة القوالب الافتراضية بنجاح")
        }
    }

    fun deleteTemplate(id: String) {
        viewModelScope.launch {
            repository.deleteTemplate(id)
            _userMessage.emit("تم حذف القالب")
        }
    }

    fun setCustomBackgroundImage(uri: Uri, context: Context) {
        viewModelScope.launch {
            try {
                val templateId = _uiState.value.editingTemplate.id
                val targetFile = withContext(Dispatchers.IO) {
                    CardTemplateImageCodec.savePickedImageLocally(
                        context = context,
                        uri = uri,
                        templateId = templateId,
                        kind = TemplateImageKind.BACKGROUND
                    )
                }
                if (targetFile == null || !targetFile.exists()) {
                    _userMessage.emit("تعذر قراءة أو ضغط الصورة المختارة")
                    return@launch
                }
                val encodedB64 = if (targetFile.length() <= CardStudioRepository.MAX_INLINE_BACKUP_BG_BYTES.toLong()) {
                    runCatching {
                        android.util.Base64.encodeToString(targetFile.readBytes(), android.util.Base64.NO_WRAP)
                    }.getOrNull()
                } else null
                val updated = _uiState.value.editingTemplate.copy(
                    customBackgroundImagePath = targetFile.absolutePath,
                    customBackgroundImageUri = uri.toString(),
                    customBackgroundImageBase64 = encodedB64
                )
                _uiState.value = _uiState.value.copy(editingTemplate = updated)
                repository.saveTemplate(updated)
                _userMessage.emit("تم استيراد وضغط خلفية القالب (WebP) وحفظها للمزامنة السحابية")
            } catch (e: Exception) {
                _userMessage.emit("تعذر استيراد الصورة: ${e.message}")
            }
        }
    }

    fun removeCustomBackgroundImage() {
        viewModelScope.launch {
            val current = _uiState.value.editingTemplate
            if (!current.customBackgroundImagePath.isNullOrBlank()) {
                try { File(current.customBackgroundImagePath).delete() } catch (_: Exception) {}
            }
            val updated = current.copy(
                customBackgroundImagePath = null,
                customBackgroundImageUri = null,
                customBackgroundImageBase64 = null
            )
            _uiState.value = _uiState.value.copy(editingTemplate = updated)
            repository.saveTemplate(updated)
            _userMessage.emit("تمت إزالة صورة القالب والرجوع للثيم الرقمي")
        }
    }

    fun setLogoImage(uri: Uri, context: Context) {
        viewModelScope.launch {
            try {
                val templateId = _uiState.value.editingTemplate.id
                val logoFile = withContext(Dispatchers.IO) {
                    CardTemplateImageCodec.savePickedImageLocally(
                        context = context,
                        uri = uri,
                        templateId = templateId,
                        kind = TemplateImageKind.LOGO
                    )
                }
                if (logoFile == null || !logoFile.exists()) {
                    _userMessage.emit("تعذر استيراد الشعار المختار")
                    return@launch
                }
                val updated = _uiState.value.editingTemplate.copy(
                    logoImagePath = logoFile.absolutePath,
                    logoImageBase64 = null,
                    showLogo = true
                )
                _uiState.value = _uiState.value.copy(editingTemplate = updated)
                repository.saveTemplate(updated)
                _userMessage.emit("تم إضافة شعار الشبكة وضغطه بنجاح")
            } catch (e: Exception) {
                _userMessage.emit("تعذر استيراد الشعار: ${e.message}")
            }
        }
    }

    fun removeLogoImage() {
        viewModelScope.launch {
            val current = _uiState.value.editingTemplate
            if (!current.logoImagePath.isNullOrBlank()) {
                try { File(current.logoImagePath).delete() } catch (_: Exception) {}
            }
            val updated = current.copy(
                logoImagePath = null,
                logoImageBase64 = null,
                showLogo = false
            )
            _uiState.value = _uiState.value.copy(editingTemplate = updated)
            repository.saveTemplate(updated)
            _userMessage.emit("تمت إزالة الشعار من القالب")
        }
    }

    fun syncTemplatesWithCloud(showFeedback: Boolean = true) {
        viewModelScope.launch {
            val merged = repository.syncTemplatesWithCloud()
            val activeId = _uiState.value.editingTemplate.id
            merged.firstOrNull { it.id == activeId }?.let { latest ->
                _uiState.update { it.copy(editingTemplate = latest) }
            }
            if (showFeedback) {
                val msg = repository.templateSyncStatus.value.messageAr.ifBlank {
                    "تمت مزامنة القوالب (${merged.size})"
                }
                _userMessage.emit(msg)
            }
        }
    }

    fun togglePreviewMode(mode: CardPreviewMode) {
        _uiState.value = _uiState.value.copy(previewMode = mode)
    }

    fun toggleCutLines(enabled: Boolean) {
        val updated = _uiState.value.editingTemplate.copy(showCutLines = enabled)
        applyTemplateMutation(updated, recordUndo = true)
    }

    fun updateBatchConfig(
        title: String? = null,
        count: Int? = null,
        profile: String? = null,
        prefix: String? = null,
        userLength: Int? = null,
        pattern: PasswordPattern? = null,
        characterSet: CardCharacterSet? = null,
        format: PrintPageFormat? = null,
        internalNote: String? = null
    ) {
        _uiState.update { current ->
            val updated = current.copy(
                batchCountInput = count ?: current.batchCountInput,
                batchProfileInput = profile ?: current.batchProfileInput,
                batchPrefixInput = prefix ?: current.batchPrefixInput,
                batchUserLengthInput = userLength ?: current.batchUserLengthInput,
                batchPasswordPattern = pattern ?: current.batchPasswordPattern,
                batchCharacterSet = characterSet ?: current.batchCharacterSet,
                selectedPrintFormat = format ?: current.selectedPrintFormat,
                internalNoteInput = internalNote ?: current.internalNoteInput
            )
            if (profile != null && profile != current.batchProfileInput) {
                updated.withBatchIdentity(current.editingTemplate, profile, nextBatchNumber())
            } else updated
        }
    }

    fun generateBatch() {
        generateBatchWithAction(andInjectToRouter = false)
    }

    fun generateBatchWithAction(
        andInjectToRouter: Boolean = false,
        switchToBatchesTab: Boolean = true,
        showSuccessSummary: Boolean = false,
        exportDestination: CardBatchExportDestination? = null,
        externalWalletMode: ExternalWalletExecutionMode? = null,
        onInjectedToRouter: ((CardBatch, com.example.data.card.BatchStockInResult) -> Unit)? = null,
        onSuccess: ((CardBatch) -> Unit)? = null
    ) {
        if (!submissionGuard.tryAcquire()) return
        val state = _uiState.value
        if (state.batchCountInput <= 0) {
            submissionGuard.release()
            viewModelScope.launch { _userMessage.emit("يرجى تحديد عدد كروت صالح") }
            return
        }

        val resolvedExportDestination = exportDestination ?: when (state.generationDestinationMode) {
            CardGenerationDestinationMode.PRINT_PDF -> CardBatchExportDestination.PRINT_PDF
            CardGenerationDestinationMode.DIGITAL_WALLET -> CardBatchExportDestination.INTERNAL_WALLET
            CardGenerationDestinationMode.EXTERNAL_WALLET -> CardBatchExportDestination.EXTERNAL_WALLET
        }

        _uiState.update { it.copy(isGenerating = true, isSubmissionLocked = true) }
        viewModelScope.launch {
            var handedOffToRouterInjection = false
            try {
                val batch = repository.generateBatch(
                    template = state.editingTemplate,
                    profileName = state.batchProfileInput,
                    count = state.batchCountInput,
                    prefix = state.batchPrefixInput,
                    usernameLength = state.batchUserLengthInput,
                    passwordPattern = state.batchPasswordPattern,
                    characterSet = state.batchCharacterSet,
                    internalNote = state.internalNoteInput,
                    injectionTarget = if (state.selectedSystemTarget == CardSystemTarget.USER_MANAGER) {
                        CardInjectionTarget.USER_MANAGER
                    } else {
                        CardInjectionTarget.HOTSPOT
                    },
                    exportDestination = resolvedExportDestination
                )
                _uiState.update { current ->
                    current.copy(
                        isGenerating = false,
                        isSubmissionLocked = andInjectToRouter,
                        selectedBatchForPreview = batch,
                        activeTab = if (switchToBatchesTab) CardStudioTab.BATCHES else current.activeTab,
                        batchTitleInput = batch.displayTitle,
                        mikrotikCommentPreview = batch.technicalMikrotikComment,
                        completedBatchSummary = if (showSuccessSummary && !andInjectToRouter) {
                            CompletedBatchSummary(
                                batch = batch,
                                destinationMode = state.generationDestinationMode,
                                injectedToRouter = false,
                                injectedCount = 0,
                                externalWalletMode = externalWalletMode
                            )
                        } else {
                            current.completedBatchSummary
                        }
                    )
                }
                _userMessage.emit("تم توليد ${batch.cardCount} كرت مشفّر بنجاح!")
                onSuccess?.invoke(batch)
                if (andInjectToRouter) {
                    if (showSuccessSummary) {
                        pendingSummaryConfigs[batch.id] = state.generationDestinationMode to externalWalletMode
                    }
                    handedOffToRouterInjection = true
                    injectBatchToRouter(batch, onInjectedToRouter = onInjectedToRouter)
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isGenerating = false, isSubmissionLocked = false) }
                _userMessage.emit("تعذر توليد الدفعة: ${e.message}")
            } finally {
                if (!handedOffToRouterInjection) {
                    submissionGuard.release()
                }
            }
        }
    }

    fun duplicateTemplate(template: CardTemplate) {
        viewModelScope.launch {
            val copy = template.copy(
                id = java.util.UUID.randomUUID().toString(),
                name = "${template.name} (نسخة)",
                createdAt = System.currentTimeMillis()
            )
            repository.saveTemplate(copy)
            _uiState.value = _uiState.value.copy(editingTemplate = copy)
            _userMessage.emit("تم تكرار القالب '${template.name}' بنجاح 📋")
        }
    }

    fun updateTemplateMetadata(
        templateId: String,
        name: String,
        priceText: String,
        quotaText: String,
        validityText: String,
        networkName: String,
        supportPhone: String,
        profile: String
    ) {
        viewModelScope.launch {
            val target = templates.value.firstOrNull { it.id == templateId } ?: _uiState.value.editingTemplate
            val updated = target.copy(
                name = name.ifBlank { target.name },
                priceText = priceText.ifBlank { target.priceText },
                quotaText = quotaText.ifBlank { target.quotaText },
                validityText = validityText.ifBlank { target.validityText },
                networkName = networkName.ifBlank { target.networkName },
                supportPhone = supportPhone.ifBlank { target.supportPhone },
                targetPackageProfile = profile.ifBlank { target.targetPackageProfile }
            )
            repository.saveTemplate(updated)
            if (_uiState.value.editingTemplate.id == templateId) {
                _uiState.value = _uiState.value.copy(editingTemplate = updated)
            }
            _userMessage.emit("تم تحديث بيانات القالب '${updated.name}' بنجاح ✏️✨")
        }
    }

    fun selectBatchForPreview(batch: CardBatch?) {
        _uiState.value = _uiState.value.copy(selectedBatchForPreview = batch)
    }

    fun exportAndSharePdf(context: Context, batch: CardBatch, format: PrintPageFormat = _uiState.value.selectedPrintFormat) {
        if (!isCreatingPdf.compareAndSet(false, true)) return
        _uiState.update { it.copy(isGeneratingPdf = true, pdfProgress = null) }
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    CardPdfDocumentGenerator.generateBatchPdfParts(context, batch, format) { page, total ->
                        _uiState.update { it.copy(pdfProgress = page to total) }
                    }
                }
                _uiState.value = _uiState.value.copy(
                    generatedPdfFile = result.primaryFile,
                    generatedPdfParts = result.files,
                    isGeneratingPdf = false,
                    pdfProgress = null
                )
                CardPdfDocumentGenerator.sharePdfFiles(
                    context = context,
                    files = result.files,
                    title = "كروت الميكروتك - دفعة #${batch.batchNumber}"
                )
                repository.markBatchPrinted(batch.id)
                if (result.isMultiPart) {
                    _userMessage.emit("تم تقسيم الدفعة تلقائياً إلى ${result.files.size} ملفات PDF (حتى 20 صفحة لكل ملف) لضمان طباعة سريعة وآمنة.")
                }
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(isGeneratingPdf = false, pdfProgress = null)
                _userMessage.emit("خطأ أثناء إنشاء ملف PDF: ${e.message}")
            } finally {
                isCreatingPdf.set(false)
            }
        }
    }

    fun shareMikrotikScript(context: Context, batch: CardBatch) {
        viewModelScope.launch {
            try {
                MikroTikCardProvisioner.shareScriptFile(context, batch)
                repository.markBatchPrinted(batch.id)
            } catch (e: Exception) {
                _userMessage.emit("خطأ في تصدير السكربت: ${e.message}")
            }
        }
    }

    fun updateElementLayout(
        elementKey: String,
        layout: ElementLayout,
        recordUndo: Boolean = true
    ) {
        val current = _uiState.value.editingTemplate
        val updated = when (elementKey) {
            "price" -> current.copy(priceLayout = layout)
            "network" -> current.copy(networkLayout = layout)
            "code_box" -> current.copy(codeBoxLayout = layout)
            "qr" -> current.copy(qrCodeLayout = layout)
            "meta" -> current.copy(metaLayout = layout)
            "phone" -> current.copy(supportPhoneLayout = layout)
            "date" -> current.copy(creationDateLayout = layout)
            "serial" -> current.copy(serialLayout = layout)
            "logo" -> current.copy(logoLayout = layout)
            else -> current
        }
        applyTemplateMutation(updated, recordUndo = recordUndo)
    }

    fun resetAllElementPositions() {
        val current = _uiState.value.editingTemplate
        val updated = current.copy(
            priceLayout = defaultElementLayout("price"),
            networkLayout = defaultElementLayout("network"),
            codeBoxLayout = defaultElementLayout("code_box"),
            qrCodeLayout = defaultElementLayout("qr"),
            metaLayout = defaultElementLayout("meta"),
            supportPhoneLayout = defaultElementLayout("phone"),
            creationDateLayout = defaultElementLayout("date"),
            serialLayout = defaultElementLayout("serial"),
            logoLayout = defaultElementLayout("logo")
        )
        applyTemplateMutation(updated, recordUndo = true)
        viewModelScope.launch {
            _userMessage.emit("تمت إعادة ضبط مواقع جميع العناصر للمواضع القياسية")
        }
    }

    fun toggleStudioCodeOnlyMode() {
        val current = _uiState.value.editingTemplate
        val isCurrentlyCodeOnly = !current.showNetworkName && !current.showPrice && !current.showValidity && !current.showCreationDate && !current.showSupportPhone && !current.showSerialNumber
        val updated = if (isCurrentlyCodeOnly) {
            current.copy(
                showNetworkName = true,
                showPrice = true,
                showValidity = true,
                showCreationDate = true,
                showSupportPhone = true,
                showSerialNumber = true
            )
        } else {
            current.copy(
                showNetworkName = false,
                showPrice = false,
                showValidity = false,
                showCreationDate = false,
                showSupportPhone = false,
                showSerialNumber = false
            )
        }
        applyTemplateMutation(updated, recordUndo = true)
        viewModelScope.launch {
            if (isCurrentlyCodeOnly) {
                _userMessage.emit("تم إظهار كافة نصوص وبيانات الكرت")
            } else {
                _userMessage.emit("تم تفعيل نمط طباعة الكود فقط وإخفاء النصوص المكررة")
            }
        }
    }

    fun saveTemplateForPackage(
        name: String,
        targetPackageProfile: String,
        targetPackageName: String,
        priceText: String,
        quotaText: String
    ) {
        viewModelScope.launch {
            val current = _uiState.value.editingTemplate
            val updated = current.copy(
                name = name.ifBlank { current.name },
                targetPackageProfile = targetPackageProfile,
                targetPackageName = targetPackageName,
                priceText = priceText.ifBlank { current.priceText },
                quotaText = quotaText.ifBlank { current.quotaText }
            )
            applyTemplateMutation(updated, recordUndo = true)
            repository.saveTemplate(updated)
            _userMessage.emit("تم حفظ القالب '${updated.name}' وربطه بـ '${targetPackageName}'")
        }
    }

    fun selectPrintFormat(format: PrintPageFormat) {
        _uiState.update { state ->
            val resetGrid = PrintGridCalculator.applyPreset(state.editingTemplate.printGridSettings, format)
            val updatedTemplate = state.editingTemplate.copy(
                printGridSettings = resetGrid,
                cardsPerRow = format.cols,
                cardsPerCol = format.rows,
                cardWidthMm = format.nominalCardWidthMm.toInt(),
                cardHeightMm = format.nominalCardHeightMm.toInt()
            )
            if (updatedTemplate != state.editingTemplate) {
                undoStack.recordBeforeChange(state.editingTemplate)
            }
            state.copy(
                selectedPrintFormat = format,
                batchCountInput = format.cardsPerPage,
                editingTemplate = updatedTemplate,
                canUndo = undoStack.canUndo,
                canRedo = undoStack.canRedo
            )
        }
    }

    fun updatePrintGridSettings(settings: CardPrintGridSettings, recordUndo: Boolean = true) {
        _uiState.update { state ->
            val normalized = settings.normalized()
            val resolved = PrintGridCalculator.resolve(
                format = state.selectedPrintFormat,
                settings = normalized,
                showCutLines = state.editingTemplate.showCutLines
            )
            val updatedTemplate = state.editingTemplate.copy(
                printGridSettings = normalized,
                cardsPerRow = resolved.columns,
                cardsPerCol = resolved.rows,
                cardWidthMm = resolved.cardWidthMm.toInt(),
                cardHeightMm = resolved.cardHeightMm.toInt()
            )
            if (recordUndo && updatedTemplate != state.editingTemplate) {
                undoStack.recordBeforeChange(state.editingTemplate)
            }
            state.copy(
                editingTemplate = updatedTemplate,
                batchCountInput = if (resolved.isThermal) state.batchCountInput else resolved.cardsPerPage,
                canUndo = undoStack.canUndo,
                canRedo = undoStack.canRedo
            )
        }
    }

    fun selectPackageProfile(profile: String, packageName: String, price: String, quota: String) {
        val matchingTemplate = templates.value.firstOrNull {
            it.targetPackageProfile == profile || it.name.contains(price.filter { c -> c.isDigit() })
        }
        if (matchingTemplate != null) {
            _uiState.update {
                it.copy(editingTemplate = matchingTemplate, batchProfileInput = profile)
                    .withBatchIdentity(matchingTemplate, profile, nextBatchNumber())
            }
            viewModelScope.launch {
                _userMessage.emit("تم تفعيل قالب '${matchingTemplate.name}' المربوط بباقة $packageName 🎨")
            }
        } else {
            val current = _uiState.value.editingTemplate
            val updated = current.copy(
                targetPackageProfile = profile,
                targetPackageName = packageName,
                priceText = "$price ر.ي",
                quotaText = quota
            )
            _uiState.value = _uiState.value.copy(
                editingTemplate = updated,
                batchProfileInput = profile
            )
            _uiState.update { it.withBatchIdentity(updated, profile, nextBatchNumber()) }
        }
    }

    fun previewAndSaveSamplePdf(context: Context) {
        if (!isCreatingPdf.compareAndSet(false, true)) return
        _uiState.update { it.copy(isGeneratingPdf = true, pdfProgress = null) }
        viewModelScope.launch {
            try {
                val template = _uiState.value.editingTemplate
                val format = _uiState.value.selectedPrintFormat
                val file = withContext(Dispatchers.IO) {
                    val resolved = PrintGridCalculator.resolve(
                        format = format,
                        settings = template.printGridSettings,
                        showCutLines = template.showCutLines
                    )
                    val sampleCount = if (resolved.isThermal) 2 else resolved.cardsPerPage
                    val sampleCards = (1..sampleCount).map { i ->
                        val code = String.format(java.util.Locale.US, "%06d", 820000 + i)
                        GeneratedCard(
                            serialNumber = String.format(java.util.Locale.US, "%06d", i),
                            username = code,
                            password = code,
                            priceText = template.priceText,
                            quotaText = template.quotaText,
                            validityText = template.validityText,
                            networkName = template.networkName,
                            supportPhone = template.supportPhone,
                            loginUrlWithCredentials = "${template.hotspotLoginUrl}?username=$code&password=$code",
                            batchId = "preview_sheet"
                        )
                    }
                    val sampleBatch = CardBatch(
                        batchNumber = 101,
                        batchTitle = "معاينة ${template.name}",
                        templateId = template.id,
                        templateSnapshot = template,
                        profileName = template.targetPackageProfile.ifBlank { "default" },
                        cardCount = sampleCards.size,
                        prefix = "82",
                        usernameLength = 6,
                        passwordPattern = PasswordPattern.SAME_AS_USERNAME,
                        cards = sampleCards
                    )
                    CardPdfDocumentGenerator.generateBatchPdf(context, sampleBatch, format) { page, total ->
                        _uiState.update { it.copy(pdfProgress = page to total) }
                    }
                }
                _uiState.value = _uiState.value.copy(generatedPdfFile = file, isGeneratingPdf = false, pdfProgress = null)
                CardPdfDocumentGenerator.openOrSharePdfFile(context, file, "معاينة كروت ${template.name} - ورقة ${format.cardsPerPage} كرت")
                _userMessage.emit("تم تجهيز ورقة الطباعة للمعاينة الفورية 📄✨")
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(isGeneratingPdf = false, pdfProgress = null)
                _userMessage.emit("خطأ أثناء تجهيز ورقة المعاينة: ${e.message}")
            } finally {
                isCreatingPdf.set(false)
            }
        }
    }

    fun deleteBatch(id: String) {
        viewModelScope.launch {
            repository.deleteBatch(id)
            if (_uiState.value.selectedBatchForPreview?.id == id) {
                _uiState.value = _uiState.value.copy(selectedBatchForPreview = null)
            }
            _userMessage.emit("تم حذف الدفعة")
        }
    }

    fun copyBatchScript(context: Context, batch: CardBatch) {
        val success = MikroTikCardProvisioner.copyScriptToClipboard(context, batch)
        viewModelScope.launch {
            if (success) {
                repository.markBatchPrinted(batch.id)
                _userMessage.emit("تم نسخ سكربت RouterOS (.rsc) للحافظة بنجاح 📋 جاهز للصق في Terminal")
            } else {
                _userMessage.emit("تعذر نسخ السكربت للحافظة")
            }
        }
    }

    fun shareBatchScript(context: Context, batch: CardBatch) {
        runCatching {
            MikroTikCardProvisioner.shareScriptFile(context, batch)
            viewModelScope.launch { repository.markBatchPrinted(batch.id) }
        }.onFailure {
            viewModelScope.launch {
                _userMessage.emit("تعذر مشاركة ملف السكربت: ${it.message}")
            }
        }
    }

    fun injectBatchToRouter(
        batch: CardBatch,
        skipProfileCheck: Boolean = false,
        recheckOnly: Boolean = false,
        onInjectedToRouter: ((CardBatch, com.example.data.card.BatchStockInResult) -> Unit)? = null
    ) {
        if (onInjectedToRouter != null) {
            pendingPostInjectionCallbacks[batch.id] = onInjectedToRouter
        }
        val active = routerProfilesRepository.resolveActiveProfile()
        if (active == null) {
            pendingPostInjectionCallbacks.remove(batch.id)
            pendingSummaryConfigs.remove(batch.id)
            submissionGuard.release()
            _uiState.update { it.copy(isSubmissionLocked = false) }
            viewModelScope.launch {
                _userMessage.emit("لا يوجد راوتر متصل حالياً! يرجى الاتصال بالراوتر أولاً من شاشة تسجيل الدخول ⚠️")
            }
            return
        }
        if (active.password.isBlank()) {
            pendingPostInjectionCallbacks.remove(batch.id)
            pendingSummaryConfigs.remove(batch.id)
            submissionGuard.release()
            _uiState.update { it.copy(isSubmissionLocked = false) }
            viewModelScope.launch {
                _userMessage.emit("يرجى إعادة إدخال كلمة مرور الراوتر في الإعدادات لتحديث مفتاح التشفير")
            }
            return
        }
        if (!isAnyBatchInjecting.compareAndSet(false, true)) {
            submissionGuard.release()
            _uiState.update { it.copy(isSubmissionLocked = false) }
            return
        }
        if (!activeInjectionIds.add(batch.id)) {
            isAnyBatchInjecting.set(false)
            submissionGuard.release()
            _uiState.update { it.copy(isSubmissionLocked = false) }
            return
        }

        val plan = batch.getEffectivePlan()

        viewModelScope.launch {
            var injectionStarted = false
            var routerInjectionSucceeded = false
            _uiState.update {
                it.copy(
                    isInjectingToRouter = true,
                    activeInjectionBatchId = batch.id,
                    injectProgress = null,
                    missingProfileWarning = null
                )
            }
            try {
                val client = MikrotikApiClient(
                    host = active.host,
                    apiPort = active.apiPort,
                    httpPort = active.webPort,
                    username = active.username,
                    password = active.password
                )
                val isUserManager = batch.injectionTarget == CardInjectionTarget.USER_MANAGER

                if (!skipProfileCheck && !isUserManager) {
                    val existsResult = client.checkHotspotProfileExists(plan.profileName)
                    if (existsResult.isSuccess && !existsResult.getOrDefault(true)) {
                        _uiState.update { it.copy(missingProfileWarning = Pair(batch, plan.profileName)) }
                        return@launch
                    }
                }

                val latestBatch = batches.value.firstOrNull { it.id == batch.id } ?: batch
                repository.markBatchInjectionStarted(batch.id, active.host)
                injectionStarted = true
                val pendingCards = if (recheckOnly) {
                    latestBatch.cards
                } else {
                    latestBatch.cards.filterNot { it.id in latestBatch.injectedCardIds }
                }
                val alreadyConfirmed = latestBatch.injectedCardIds.size.coerceAtMost(batch.cardCount)
                _uiState.update { it.copy(injectProgress = alreadyConfirmed to batch.cardCount) }

                val result = if (isUserManager) {
                    client.injectUserManagerBatch(
                        cards = pendingCards,
                        plan = plan,
                        batchComment = batch.technicalMikrotikComment
                    ) { injected, _ ->
                        pendingCards.getOrNull(injected - 1)?.let { card ->
                            repository.markBatchCardsInjected(batch.id, listOf(card.id))
                        }
                        _uiState.update {
                            it.copy(injectProgress = (alreadyConfirmed + injected).coerceAtMost(batch.cardCount) to batch.cardCount)
                        }
                    }
                } else {
                    client.injectHotspotBatch(
                        cards = pendingCards,
                        plan = plan,
                        batchComment = batch.technicalMikrotikComment
                    ) { injected, _ ->
                        pendingCards.getOrNull(injected - 1)?.let { card ->
                            repository.markBatchCardsInjected(batch.id, listOf(card.id))
                        }
                        _uiState.update {
                            it.copy(injectProgress = (alreadyConfirmed + injected).coerceAtMost(batch.cardCount) to batch.cardCount)
                        }
                    }
                }

                if (result.isFailure) {
                    pendingPostInjectionCallbacks.remove(batch.id)
                    pendingSummaryConfigs.remove(batch.id)
                    val error = result.exceptionOrNull()?.message ?: "فشل غير معروف"
                    repository.finishBatchInjection(batch.id, active.host, failed = true)
                    val current = batches.value.firstOrNull { it.id == batch.id } ?: batch
                    val remaining = (current.cardCount - current.injectedCardIds.size).coerceAtLeast(0)
                    _userMessage.emit(
                        if (current.injectedCardIds.isNotEmpty()) {
                            "توقف الحقن بعد تأكيد ${current.injectedCardIds.size} كرت؛ يمكنك استئناف حقن المتبقي ($remaining). $error"
                        } else {
                            "فشل حقن الدفعة في الراوتر: $error"
                        }
                    )
                    return@launch
                }
                repository.finishBatchInjection(batch.id, active.host, failed = false)
                routerInjectionSucceeded = true
                val stock = repository.addBatchStockToInventory(batch.id)
                val updatedBatch = batches.value.firstOrNull { it.id == batch.id } ?: batch
                val postInjectionCallback = pendingPostInjectionCallbacks.remove(batch.id) ?: onInjectedToRouter
                val summaryConfig = pendingSummaryConfigs.remove(batch.id)
                if (postInjectionCallback != null) {
                    postInjectionCallback.invoke(updatedBatch, stock)
                } else if (summaryConfig != null) {
                    _uiState.update { current ->
                        current.copy(
                            completedBatchSummary = CompletedBatchSummary(
                                batch = updatedBatch,
                                destinationMode = summaryConfig.first,
                                injectedToRouter = true,
                                injectedCount = stock.quantity,
                                externalWalletMode = summaryConfig.second
                            )
                        )
                    }
                    _userMessage.emit(
                        if (stock.alreadyAdded) {
                            "✅ تم التحقق من الدفعة؛ مخزون (${stock.quantity}) كرت لباقة (${stock.packageName}) مسجل مسبقاً دون تكرار"
                        } else {
                            "✅ تم حقن الدفعة في الميكروتك وإضافة (${stock.quantity}) كرت إلى مخزن باقة (${stock.packageName}) بنجاح"
                        }
                    )
                } else {
                    _uiState.update { it.copy(injectSuccessDialogCount = stock.quantity) }
                    _userMessage.emit(
                        if (stock.alreadyAdded) {
                            "✅ تم التحقق من الدفعة؛ مخزون (${stock.quantity}) كرت لباقة (${stock.packageName}) مسجل مسبقاً دون تكرار"
                        } else {
                            "✅ تم حقن الدفعة في الميكروتك وإضافة (${stock.quantity}) كرت إلى مخزن باقة (${stock.packageName}) بنجاح"
                        }
                    )
                }
            } catch (error: Exception) {
                pendingPostInjectionCallbacks.remove(batch.id)
                pendingSummaryConfigs.remove(batch.id)
                if (injectionStarted && !routerInjectionSucceeded) {
                    runCatching { repository.finishBatchInjection(batch.id, active.host, failed = true) }
                }
                _userMessage.emit("تعذر إكمال حقن الدفعة أو تحديث حالتها: ${error.message}")
            } finally {
                activeInjectionIds.remove(batch.id)
                isAnyBatchInjecting.set(false)
                submissionGuard.release()
                _uiState.update {
                    it.copy(
                        isInjectingToRouter = false,
                        isSubmissionLocked = false,
                        activeInjectionBatchId = null,
                        injectProgress = null
                    )
                }
            }
        }
    }

    fun dismissMissingProfileWarning() {
        val pendingBatchId = _uiState.value.missingProfileWarning?.first?.id
        if (pendingBatchId != null) {
            pendingPostInjectionCallbacks.remove(pendingBatchId)
            pendingSummaryConfigs.remove(pendingBatchId)
        }
        submissionGuard.release()
        _uiState.update { it.copy(missingProfileWarning = null, isSubmissionLocked = false) }
    }

    fun dismissInjectSuccessDialog() {
        _uiState.update { it.copy(injectSuccessDialogCount = null) }
    }
}
