package com.example.ui.cardstudio

import android.graphics.RectF
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.card.CardTemplate
import com.example.data.card.CardThemePreset
import com.example.data.card.CodeBoxStyle
import com.example.data.card.GeneratedCard
import com.example.data.local.entity.CardPackageEntity
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.PaymentRed
import com.example.ui.theme.StatusOnline
import com.example.util.CardTypographyCache
import com.example.util.CardVisualRenderer
import com.example.util.PreloadedCardAssets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class GalleryCategory(val labelAr: String) {
    ALL("الكل"),
    MY_CLOUD("قوالبي السحابية"),
    LUXURY("فاخرة"),
    ECONOMY("اقتصادية 300 DPI"),
    CLASSIC("كلاسيكية"),
    QR_SMART("QR ذكية"),
    PHOTOSHOP("استيراد فوتوشوب")
}

private data class GalleryItem(
    val template: CardTemplate,
    val isUserSaved: Boolean,
    val category: GalleryCategory
)

/**
 * Categorized Canva-like Template Gallery with LIVE [CardVisualRenderer] miniature previews,
 * plus dedicated Add New Template and Edit Template flows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardTemplateGallerySheet(
    savedTemplates: List<CardTemplate>,
    activeTemplateId: String,
    availablePackages: List<CardPackageEntity> = emptyList(),
    onSelectSavedTemplate: (CardTemplate) -> Unit,
    onCreateFromStarter: (CardTemplate) -> Unit,
    onCreateNewTemplate: (
        name: String,
        priceText: String,
        quotaText: String,
        validityText: String,
        networkName: String,
        supportPhone: String,
        profile: String,
        targetPackageName: String,
        themePreset: CardThemePreset
    ) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
    onUpdateTemplateMetadata: (
        templateId: String,
        name: String,
        priceText: String,
        quotaText: String,
        validityText: String,
        networkName: String,
        supportPhone: String,
        profile: String,
        targetPackageName: String
    ) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
    onDuplicateTemplate: (CardTemplate) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    onImportPhotoshopImage: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val typography = remember(context) { CardTypographyCache.load(context) }

    var selectedCategory by remember { mutableStateOf(GalleryCategory.ALL) }
    var pendingDeleteTemplate by remember { mutableStateOf<CardTemplate?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var pendingEditTemplate by remember { mutableStateOf<CardTemplate?>(null) }

    val starterItems = remember { buildStarterGalleryItems() }
    val allItems = remember(savedTemplates, starterItems) {
        val userItems = savedTemplates.map { tpl ->
            GalleryItem(
                template = tpl,
                isUserSaved = true,
                category = inferCategory(tpl)
            )
        }
        userItems + starterItems
    }

    val filteredItems = remember(allItems, selectedCategory) {
        when (selectedCategory) {
            GalleryCategory.ALL -> allItems
            GalleryCategory.MY_CLOUD -> allItems.filter { it.isUserSaved }
            else -> allItems.filter { it.category == selectedCategory }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("card_template_gallery_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "معرض قوالب الكروت",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "أنشئ قالباً جديداً أو عدّل قوالبك واستنسخها بشكل مستقل مع مزامنة سحابية تلقائية",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Primary Gallery Actions: Add New Template + Import Photoshop Design
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { showCreateDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_gallery_add_template")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "إضافة قالب جديد",
                        color = Color.Black,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onImportPhotoshopImage()
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_gallery_import_photoshop")
                ) {
                    Icon(
                        imageVector = Icons.Default.Image,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("استيراد تصميم", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Category Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GalleryCategory.entries.forEach { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                        label = { Text(category.labelAr, fontSize = 12.sp) },
                        modifier = Modifier.testTag("gallery_filter_${category.name.lowercase()}")
                    )
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 152.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 460.dp)
            ) {
                items(
                    items = filteredItems,
                    key = { "${if (it.isUserSaved) "u" else "s"}_${it.template.id}" }
                ) { item ->
                    val isActive = item.isUserSaved && item.template.id == activeTemplateId
                    TemplateMiniatureCard(
                        item = item,
                        isActive = isActive,
                        typography = typography,
                        onClick = {
                            if (item.isUserSaved) {
                                onSelectSavedTemplate(item.template)
                            } else {
                                onCreateFromStarter(item.template)
                            }
                            onDismiss()
                        },
                        onEdit = if (item.isUserSaved) {
                            { pendingEditTemplate = item.template }
                        } else null,
                        onDuplicate = { onDuplicateTemplate(item.template) },
                        onDelete = if (item.isUserSaved && savedTemplates.size > 1) {
                            { pendingDeleteTemplate = item.template }
                        } else null
                    )
                }
            }
        }
    }

    if (showCreateDialog) {
        CardTemplateFormDialog(
            existingTemplate = null,
            availablePackages = availablePackages,
            onConfirmCreate = { name, priceText, quotaText, validityText, networkName, supportPhone, profile, targetPackageName, themePreset ->
                onCreateNewTemplate(
                    name,
                    priceText,
                    quotaText,
                    validityText,
                    networkName,
                    supportPhone,
                    profile,
                    targetPackageName,
                    themePreset
                )
                showCreateDialog = false
                onDismiss()
            },
            onConfirmEdit = { _, _, _, _, _, _, _, _, _ -> },
            onDismiss = { showCreateDialog = false }
        )
    }

    pendingEditTemplate?.let { toEdit ->
        CardTemplateFormDialog(
            existingTemplate = toEdit,
            availablePackages = availablePackages,
            onConfirmCreate = { _, _, _, _, _, _, _, _, _ -> },
            onConfirmEdit = { templateId, name, priceText, quotaText, validityText, networkName, supportPhone, profile, targetPackageName ->
                onUpdateTemplateMetadata(
                    templateId,
                    name,
                    priceText,
                    quotaText,
                    validityText,
                    networkName,
                    supportPhone,
                    profile,
                    targetPackageName
                )
                pendingEditTemplate = null
            },
            onDismiss = { pendingEditTemplate = null }
        )
    }

    pendingDeleteTemplate?.let { toDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteTemplate = null },
            title = { Text("حذف القالب؟", fontWeight = FontWeight.Bold) },
            text = {
                Text("سيتم حذف القالب '${toDelete.name}' من جهازك ومن النسخة السحابية. لا تتأثر أي دفعات كروت مولّدة سابقاً.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteTemplate(toDelete.id)
                        pendingDeleteTemplate = null
                    }
                ) {
                    Text("حذف", color = PaymentRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteTemplate = null }) {
                    Text("إلغاء")
                }
            }
        )
    }
}

@Composable
private fun TemplateMiniatureCard(
    item: GalleryItem,
    isActive: Boolean,
    typography: CardTypographyCache,
    onClick: () -> Unit,
    onEdit: (() -> Unit)?,
    onDuplicate: () -> Unit,
    onDelete: (() -> Unit)?
) {
    val tpl = item.template
    var assets by remember(tpl.id, tpl.customBackgroundImagePath, tpl.logoImagePath) {
        mutableStateOf(PreloadedCardAssets())
    }
    LaunchedEffect(tpl.id, tpl.customBackgroundImagePath, tpl.logoImagePath, tpl.showLogo) {
        val old = assets
        val loaded = withContext(Dispatchers.IO) {
            PreloadedCardAssets.load(
                template = tpl,
                maxBgWidthPx = 360,
                maxBgHeightPx = 220,
                maxLogoSizePx = 96
            )
        }
        assets = loaded
        if (old !== loaded) old.recycle()
    }
    DisposableEffect(Unit) {
        onDispose { assets.recycle() }
    }

    val previewCard = remember(tpl.id, tpl.networkName, tpl.priceText, tpl.quotaText, tpl.validityText) {
        GeneratedCard(
            serialNumber = "0001",
            username = "84291635",
            password = "84291635",
            priceText = tpl.priceText.ifBlank { "500 ر.ي" },
            quotaText = tpl.quotaText.ifBlank { "2 جيجا" },
            validityText = tpl.validityText.ifBlank { "7 أيام" },
            networkName = tpl.networkName.ifBlank { "اسم شبكتك" },
            supportPhone = tpl.supportPhone,
            loginUrlWithCredentials = "http://hotspot.local/login?username=84291635",
            batchId = "gallery_preview"
        )
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (isActive) 2.dp else 1.dp,
            color = if (isActive) BrandCyanPrimary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("gallery_template_item_${tpl.id.take(10)}")
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.75f)
                    .clip(RoundedCornerShape(8.dp))
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    drawIntoCanvas { canvas ->
                        CardVisualRenderer.drawCard(
                            canvas = canvas.nativeCanvas,
                            rect = RectF(0f, 0f, size.width, size.height),
                            card = previewCard,
                            template = tpl,
                            typography = typography,
                            assets = assets
                        )
                    }
                }
                if (isActive) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "القالب النشط",
                        tint = BrandCyanPrimary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = tpl.name,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (item.isUserSaved) {
                    Icon(
                        imageVector = Icons.Default.CloudDone,
                        contentDescription = null,
                        tint = StatusOnline,
                        modifier = Modifier.size(12.dp)
                    )
                }
                val subLabel = if (item.isUserSaved) {
                    val pkgBadge = tpl.targetPackageName.ifBlank { tpl.priceText }
                    if (pkgBadge.isNotBlank()) pkgBadge else "محفوظ • سحابي"
                } else {
                    item.category.labelAr
                }
                Text(
                    text = subLabel,
                    fontSize = 10.sp,
                    color = if (item.isUserSaved && tpl.targetPackageName.isNotBlank()) {
                        BrandCyanPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (item.isUserSaved) {
                Spacer(modifier = Modifier.height(6.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onEdit != null) {
                        IconButton(
                            onClick = onEdit,
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("btn_edit_template_${tpl.id.take(10)}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "تعديل القالب",
                                tint = BrandCyanPrimary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = onDuplicate,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("btn_duplicate_template_${tpl.id.take(10)}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "استنساخ القالب",
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    if (onDelete != null) {
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("btn_delete_template_${tpl.id.take(10)}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "حذف القالب",
                                tint = PaymentRed,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun inferCategory(template: CardTemplate): GalleryCategory = when {
    template.templateCategory.equals("PHOTOSHOP", ignoreCase = true) ||
        !template.customBackgroundImagePath.isNullOrBlank() -> GalleryCategory.PHOTOSHOP
    template.themePreset == CardThemePreset.CLEAN_WHITE -> GalleryCategory.ECONOMY
    template.themePreset == CardThemePreset.ROYAL_GOLD ||
        template.themePreset == CardThemePreset.CYBER_NEON -> GalleryCategory.LUXURY
    template.showQrCode && template.codeBoxStyle == CodeBoxStyle.SPLIT_DIGITS -> GalleryCategory.QR_SMART
    else -> GalleryCategory.CLASSIC
}

private fun buildStarterGalleryItems(): List<GalleryItem> = listOf(
    GalleryItem(
        template = CardTemplate(
            id = "starter_royal_vip",
            name = "ذهبي ملكي VIP",
            themePreset = CardThemePreset.ROYAL_GOLD,
            primaryColorHex = 0xFFEAB308,
            backgroundColorHex = 0xFF0C0A09,
            gradientEndColorHex = 0xFF1C1917,
            textColorHex = 0xFFFEF08A,
            accentColorHex = 0xFFCA8A04,
            badgeBgColorHex = 0xFFEAB308,
            badgeTextColorHex = 0xFF000000,
            codeBoxStyle = CodeBoxStyle.MODERN_BOX,
            templateCategory = "LUXURY"
        ),
        isUserSaved = false,
        category = GalleryCategory.LUXURY
    ),
    GalleryItem(
        template = CardTemplate(
            id = "starter_eco_300dpi",
            name = "أبيض اقتصادي 300 DPI",
            themePreset = CardThemePreset.CLEAN_WHITE,
            primaryColorHex = 0xFF0284C7,
            backgroundColorHex = 0xFFFFFFFF,
            gradientEndColorHex = 0xFFF8FAFC,
            textColorHex = 0xFF0F172A,
            accentColorHex = 0xFF0284C7,
            badgeBgColorHex = 0xFF0F172A,
            badgeTextColorHex = 0xFFFFFFFF,
            codeBoxStyle = CodeBoxStyle.MODERN_BOX,
            templateCategory = "ECONOMY"
        ),
        isUserSaved = false,
        category = GalleryCategory.ECONOMY
    ),
    GalleryItem(
        template = CardTemplate(
            id = "starter_cyber_neon",
            name = "سايبر نيون كبسولة",
            themePreset = CardThemePreset.CYBER_NEON,
            primaryColorHex = 0xFF00F0FF,
            backgroundColorHex = 0xFF080318,
            gradientEndColorHex = 0xFF160B35,
            textColorHex = 0xFFFFFFFF,
            accentColorHex = 0xFFFF007F,
            badgeBgColorHex = 0xFF00F0FF,
            badgeTextColorHex = 0xFF000000,
            codeBoxStyle = CodeBoxStyle.PILL_BADGE,
            templateCategory = "LUXURY"
        ),
        isUserSaved = false,
        category = GalleryCategory.LUXURY
    ),
    GalleryItem(
        template = CardTemplate(
            id = "starter_qr_split",
            name = "QR ذكي (أرقام مقسمة)",
            themePreset = CardThemePreset.CORPORATE_BLUE,
            primaryColorHex = 0xFF38BDF8,
            backgroundColorHex = 0xFF071322,
            gradientEndColorHex = 0xFF0F2744,
            textColorHex = 0xFFFFFFFF,
            accentColorHex = 0xFF0284C7,
            badgeBgColorHex = 0xFF0284C7,
            badgeTextColorHex = 0xFFFFFFFF,
            codeBoxStyle = CodeBoxStyle.SPLIT_DIGITS,
            showQrCode = true,
            templateCategory = "QR_SMART"
        ),
        isUserSaved = false,
        category = GalleryCategory.QR_SMART
    ),
    GalleryItem(
        template = CardTemplate(
            id = "starter_scratch_classic",
            name = "كشط أمني كلاسيكي",
            themePreset = CardThemePreset.SCRATCH_CARD,
            primaryColorHex = 0xFFF59E0B,
            backgroundColorHex = 0xFF1E293B,
            gradientEndColorHex = 0xFF0F172A,
            textColorHex = 0xFFFFFFFF,
            accentColorHex = 0xFFD97706,
            badgeBgColorHex = 0xFFF59E0B,
            badgeTextColorHex = 0xFF000000,
            codeBoxStyle = CodeBoxStyle.SCRATCH_FOIL,
            templateCategory = "CLASSIC"
        ),
        isUserSaved = false,
        category = GalleryCategory.CLASSIC
    ),
    GalleryItem(
        template = CardTemplate(
            id = "starter_ticket_dashed",
            name = "تذكرة سبيد مقطعة",
            themePreset = CardThemePreset.SPORT_SPEED,
            primaryColorHex = 0xFFEA580C,
            backgroundColorHex = 0xFF141418,
            gradientEndColorHex = 0xFF23181A,
            textColorHex = 0xFFFFFFFF,
            accentColorHex = 0xFFF59E0B,
            badgeBgColorHex = 0xFFEA580C,
            badgeTextColorHex = 0xFFFFFFFF,
            codeBoxStyle = CodeBoxStyle.TICKET_DASHED,
            templateCategory = "CLASSIC"
        ),
        isUserSaved = false,
        category = GalleryCategory.CLASSIC
    )
)
