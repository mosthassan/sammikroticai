package com.example.ui.cardstudio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.card.CardTemplate
import com.example.data.card.CardThemePreset
import com.example.data.card.CodeBoxStyle
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.PaymentRed
import kotlin.math.roundToInt

enum class CardEditorTool(
    val labelAr: String,
    val icon: ImageVector,
    val testTagName: String
) {
    TEMPLATES("القوالب", Icons.Default.Style, "tool_templates"),
    SIZE("المقاس", Icons.Default.AspectRatio, "tool_size"),
    TEXTS("النصوص", Icons.Default.TextFields, "tool_texts"),
    COLORS_LOGO("الألوان والشعار", Icons.Default.Palette, "tool_colors_logo"),
    BACKGROUND("الخلفية", Icons.Default.Image, "tool_background"),
    CODE_QR("الكود وQR", Icons.Default.QrCode2, "tool_code_qr")
}

private val STUDIO_SWATCHES: List<Long> = listOf(
    0xFF000000, 0xFF0F172A, 0xFF1E293B, 0xFFFFFFFF,
    0xFFF8FAFC, 0xFF00F0FF, 0xFF0284C7, 0xFF2563EB,
    0xFF10B981, 0xFFEAB308, 0xFFEA580C, 0xFFDC2626,
    0xFFA855F7, 0xFF080318
)

/**
 * Canva-like Contextual Bottom Toolbar with 6 focused tool buttons (48dp+ touch targets).
 */
@Composable
fun CardEditorBottomToolbar(
    activeTool: CardEditorTool?,
    onSelectTool: (CardEditorTool) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 4.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .testTag("card_editor_bottom_toolbar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CardEditorTool.entries.forEach { tool ->
                val isSelected = activeTool == tool
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) BrandCyanPrimary.copy(alpha = 0.16f) else Color.Transparent,
                    border = if (isSelected) BorderStroke(1.dp, BrandCyanPrimary) else null,
                    modifier = Modifier
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectTool(tool) }
                        .testTag(tool.testTagName)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = tool.icon,
                            contentDescription = tool.labelAr,
                            tint = if (isSelected) BrandCyanPrimary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = tool.labelAr,
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) BrandCyanPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Tool Sheet: Texts & Complete Layer Visibility Controls (all 9 elements + Show All).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardTextsEditorSheet(
    template: CardTemplate,
    onUpdateTemplate: (CardTemplate) -> Unit,
    onToggleCodeOnly: () -> Unit,
    onShowAllElements: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("card_texts_editor_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("نصوص وعناصر الكرت", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onShowAllElements,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_sheet_show_all_elements")
                ) {
                    Text("إظهار كافة العناصر", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onToggleCodeOnly,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_toggle_code_only_mode")
                ) {
                    Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("وضع الكود فقط", fontSize = 11.5.sp)
                }
            }

            OutlinedTextField(
                value = template.name,
                onValueChange = { onUpdateTemplate(template.copy(name = it)) },
                label = { Text("اسم القالب") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = template.networkName,
                onValueChange = { onUpdateTemplate(template.copy(networkName = it)) },
                label = { Text("اسم الشبكة") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = template.priceText,
                    onValueChange = { onUpdateTemplate(template.copy(priceText = it)) },
                    label = { Text("السعر") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = template.quotaText,
                    onValueChange = { onUpdateTemplate(template.copy(quotaText = it)) },
                    label = { Text("الرصيد / السعة") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = template.validityText,
                    onValueChange = { onUpdateTemplate(template.copy(validityText = it)) },
                    label = { Text("الصلاحية") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = template.supportPhone,
                    onValueChange = { onUpdateTemplate(template.copy(supportPhone = it)) },
                    label = { Text("هاتف الدعم") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider()
            Text("إظهار / إخفاء جميع عناصر الكرت", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)

            ToggleSettingRow("إظهار صندوق الكود", template.showCredentials && template.codeBoxLayout.isVisible) { enabled ->
                onUpdateTemplate(
                    template.copy(
                        showCredentials = enabled,
                        codeBoxLayout = template.codeBoxLayout.copy(isVisible = true)
                    )
                )
            }
            ToggleSettingRow("إظهار رمز QR", template.showQrCode && template.qrCodeLayout.isVisible) { enabled ->
                onUpdateTemplate(
                    template.copy(
                        showQrCode = enabled,
                        qrCodeLayout = template.qrCodeLayout.copy(isVisible = true)
                    )
                )
            }
            ToggleSettingRow("إظهار اسم الشبكة", template.showNetworkName && template.networkLayout.isVisible) { enabled ->
                onUpdateTemplate(
                    template.copy(
                        showNetworkName = enabled,
                        networkLayout = template.networkLayout.copy(isVisible = true)
                    )
                )
            }
            ToggleSettingRow("إظهار شارة السعر", template.showPrice && template.priceLayout.isVisible) { enabled ->
                onUpdateTemplate(
                    template.copy(
                        showPrice = enabled,
                        priceLayout = template.priceLayout.copy(isVisible = true)
                    )
                )
            }
            ToggleSettingRow("إظهار السعة والصلاحية", template.showValidity && template.metaLayout.isVisible) { enabled ->
                onUpdateTemplate(
                    template.copy(
                        showValidity = enabled,
                        metaLayout = template.metaLayout.copy(isVisible = true)
                    )
                )
            }
            ToggleSettingRow("إظهار هاتف الدعم", template.showSupportPhone && template.supportPhoneLayout.isVisible) { enabled ->
                onUpdateTemplate(
                    template.copy(
                        showSupportPhone = enabled,
                        supportPhoneLayout = template.supportPhoneLayout.copy(isVisible = true)
                    )
                )
            }
            ToggleSettingRow("إظهار تاريخ الإصدار", template.showCreationDate && template.creationDateLayout.isVisible) { enabled ->
                onUpdateTemplate(
                    template.copy(
                        showCreationDate = enabled,
                        creationDateLayout = template.creationDateLayout.copy(isVisible = true)
                    )
                )
            }
            ToggleSettingRow("إظهار الرقم التسلسلي (#)", template.showSerialNumber && template.serialLayout.isVisible) { enabled ->
                onUpdateTemplate(
                    template.copy(
                        showSerialNumber = enabled,
                        serialLayout = template.serialLayout.copy(isVisible = true)
                    )
                )
            }
            if (!template.logoImagePath.isNullOrBlank()) {
                ToggleSettingRow("إظهار شعار الشبكة", template.showLogo && template.logoLayout.isVisible) { enabled ->
                    onUpdateTemplate(
                        template.copy(
                            showLogo = enabled,
                            logoLayout = template.logoLayout.copy(isVisible = true)
                        )
                    )
                }
            }
        }
    }
}

/**
 * Tool Sheet: Colors Palette + Tenant Logo Picker (zero-permission PickVisualMedia).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardColorsAndLogoSheet(
    template: CardTemplate,
    onUpdateTemplate: (CardTemplate) -> Unit,
    onPickLogoImage: () -> Unit,
    onRemoveLogoImage: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("card_colors_logo_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("الألوان وشعار الشبكة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            // Tenant Logo Section
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ToggleSettingRow(
                        label = "إظهار شعار الشبكة على الكرت",
                        checked = template.showLogo
                    ) { enabled ->
                        onUpdateTemplate(template.copy(showLogo = enabled))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onPickLogoImage,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_pick_logo_image")
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (template.logoImagePath.isNullOrBlank()) "رفع شعار الشبكة" else "تغيير الشعار",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (!template.logoImagePath.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = onRemoveLogoImage,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_remove_logo_image")
                            ) {
                                Icon(
                                    Icons.Default.DeleteOutline,
                                    contentDescription = "إزالة الشعار",
                                    tint = PaymentRed,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            ColorSwatchRow(
                title = "اللون الأساسي وإطار الكود",
                selectedHex = template.primaryColorHex,
                onSelect = { onUpdateTemplate(template.copy(primaryColorHex = it)) }
            )
            ColorSwatchRow(
                title = "لون خلفية الكرت",
                selectedHex = template.backgroundColorHex,
                onSelect = { onUpdateTemplate(template.copy(backgroundColorHex = it)) }
            )
            ColorSwatchRow(
                title = "نهاية التدرج اللوني",
                selectedHex = template.gradientEndColorHex,
                onSelect = { onUpdateTemplate(template.copy(gradientEndColorHex = it)) }
            )
            ColorSwatchRow(
                title = "لون شارة السعر",
                selectedHex = template.badgeBgColorHex,
                onSelect = { onUpdateTemplate(template.copy(badgeBgColorHex = it)) }
            )
            ColorSwatchRow(
                title = "لون نص الكود",
                selectedHex = template.codeBoxLayout.textColorHex,
                onSelect = {
                    onUpdateTemplate(
                        template.copy(codeBoxLayout = template.codeBoxLayout.copy(textColorHex = it))
                    )
                }
            )
        }
    }
}

/**
 * Tool Sheet: Theme Presets, Custom Background / Photoshop Import, and Dim Overlay.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CardBackgroundEditorSheet(
    template: CardTemplate,
    onApplyThemePreset: (CardThemePreset) -> Unit,
    onPickBackgroundImage: () -> Unit,
    onRemoveBackgroundImage: () -> Unit,
    onApplyPhotoshopOverlayMode: () -> Unit,
    onUpdateOverlayAlpha: (Float) -> Unit,
    onToggleBackgroundFitFull: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("card_background_editor_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("خلفية الكرت وتصاميم فوتوشوب", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            // Photoshop / Custom Image Import Card
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "استيراد خلفية جاهزة (PNG / JPG / تصميم Photoshop)",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "تُضغط الصورة ذكياً بصيغة WebP وتُزامن تلقائياً مع حسابك السحابي دون استهلاك الذاكرة.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onPickBackgroundImage,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_pick_background_image")
                        ) {
                            Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (template.customBackgroundImagePath.isNullOrBlank()) "اختر صورة خلفية" else "تغيير الخلفية",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (!template.customBackgroundImagePath.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = onRemoveBackgroundImage,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_remove_background_image")
                            ) {
                                Icon(
                                    Icons.Default.DeleteOutline,
                                    contentDescription = "إزالة الخلفية",
                                    tint = PaymentRed,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    if (!template.customBackgroundImagePath.isNullOrBlank()) {
                        ToggleSettingRow(
                            label = "احتواء كامل صورة الخلفية بدون قص الحواف",
                            checked = template.backgroundFitFullImage,
                            onCheckedChange = onToggleBackgroundFitFull
                        )

                        OutlinedButton(
                            onClick = onApplyPhotoshopOverlayMode,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_apply_photoshop_overlay")
                        ) {
                            Text("تفعيل وضع فوتوشوب (طباعة الكود وQR فوق الصورة فقط)", fontSize = 12.sp)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("تعتيم الخلفية لوضوح النص", fontSize = 12.sp)
                            Text("${(template.overlayAlpha * 100).roundToInt()}%", fontSize = 12.sp, color = BrandCyanPrimary)
                        }
                        Slider(
                            value = template.overlayAlpha,
                            onValueChange = onUpdateOverlayAlpha,
                            valueRange = 0f..0.7f,
                            modifier = Modifier.testTag("slider_bg_overlay_alpha")
                        )
                    }
                }
            }

            HorizontalDivider()
            Text("السمات الرقمية الجاهزة", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CardThemePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = template.themePreset == preset,
                        onClick = { onApplyThemePreset(preset) },
                        label = { Text(preset.displayNameAr, fontSize = 11.5.sp) },
                        modifier = Modifier.testTag("theme_preset_${preset.name.lowercase()}")
                    )
                }
            }
        }
    }
}

/**
 * Tool Sheet: 10 Code Box Styles, Digit Size, Digit Spacing, Box Dimensions,
 * Full Box Fill/Border/Text Color Controls, QR Code settings, and Separate Password preview.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CardCodeAndQrSheet(
    template: CardTemplate,
    previewSeparatePassword: Boolean,
    onSelectCodeBoxStyle: (CodeBoxStyle) -> Unit,
    onUpdateTemplate: (CardTemplate) -> Unit,
    onUpdateTemplateLive: (CardTemplate) -> Unit,
    onTogglePreviewSeparatePassword: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("card_code_qr_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("تصميم صندوق الكود والأرقام وQR", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            ToggleSettingRow(
                label = "إظهار صندوق الكود على الكرت",
                checked = template.showCredentials && template.codeBoxLayout.isVisible
            ) { enabled ->
                onUpdateTemplate(
                    template.copy(
                        showCredentials = enabled,
                        codeBoxLayout = template.codeBoxLayout.copy(isVisible = true)
                    )
                )
            }

            // 10 Ready-Made Code Box Styles
            Text("شكل صندوق الكود (10 تصاميم جاهزة مطابقة لـ PDF)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CodeBoxStyle.entries.forEach { style ->
                    FilterChip(
                        selected = template.codeBoxStyle == style,
                        onClick = { onSelectCodeBoxStyle(style) },
                        label = { Text(style.displayNameAr, fontSize = 11.5.sp) },
                        modifier = Modifier.testTag("code_style_${style.name.lowercase()}")
                    )
                }
            }

            HorizontalDivider()

            // Flexible Code Digit Size, Digit Spacing, and Box Width/Height Sliders
            Text("حجم الأرقام وتباعدها وأبعاد الصندوق", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)

            LabeledSliderRow(
                label = "حجم أرقام الكود",
                valueLabel = "${(template.codeBoxLayout.fontSizeScale * 100).roundToInt()}%",
                value = template.codeBoxLayout.fontSizeScale.coerceIn(0.55f, 2.2f),
                valueRange = 0.55f..2.2f,
                testTag = "slider_code_font_size",
                onValueChange = { nextScale ->
                    // Gently expand box height alongside larger digit scale so digits visibly grow larger
                    val minRecommendedHeight = (0.18f + (nextScale - 0.6f) * 0.16f).coerceIn(0.18f, 0.52f)
                    val nextHeight = maxOf(template.codeBoxLayout.heightRatio, minRecommendedHeight)
                    onUpdateTemplateLive(
                        template.copy(
                            codeBoxLayout = template.codeBoxLayout.copy(
                                fontSizeScale = nextScale,
                                heightRatio = if (nextScale < template.codeBoxLayout.fontSizeScale) {
                                    minRecommendedHeight.coerceAtMost(template.codeBoxLayout.heightRatio)
                                } else {
                                    nextHeight
                                }
                            )
                        )
                    )
                }
            )

            LabeledSliderRow(
                label = "تباعد الأرقام داخل الصندوق",
                valueLabel = "${(template.codeDigitSpacingEm * 100).roundToInt()}%",
                value = template.codeDigitSpacingEm.coerceIn(0f, 0.50f),
                valueRange = 0f..0.50f,
                testTag = "slider_code_digit_spacing",
                onValueChange = { spacing ->
                    onUpdateTemplateLive(template.copy(codeDigitSpacingEm = spacing))
                }
            )

            LabeledSliderRow(
                label = "عرض صندوق الكود",
                valueLabel = "${(template.codeBoxLayout.widthRatio * 100).roundToInt()}%",
                value = template.codeBoxLayout.widthRatio.coerceIn(0.28f, 0.96f),
                valueRange = 0.28f..0.96f,
                testTag = "slider_code_box_width",
                onValueChange = { wRatio ->
                    onUpdateTemplateLive(
                        template.copy(codeBoxLayout = template.codeBoxLayout.copy(widthRatio = wRatio))
                    )
                }
            )

            LabeledSliderRow(
                label = "ارتفاع صندوق الكود",
                valueLabel = "${(template.codeBoxLayout.heightRatio * 100).roundToInt()}%",
                value = template.codeBoxLayout.heightRatio.coerceIn(0.14f, 0.58f),
                valueRange = 0.14f..0.58f,
                testTag = "slider_code_box_height",
                onValueChange = { hRatio ->
                    onUpdateTemplateLive(
                        template.copy(codeBoxLayout = template.codeBoxLayout.copy(heightRatio = hRatio))
                    )
                }
            )

            ToggleSettingRow(
                label = "أرقام عريضة (Bold) لوضوح فائق بالطباعة",
                checked = template.codeBoxLayout.isBold
            ) { bold ->
                onUpdateTemplate(template.copy(codeBoxLayout = template.codeBoxLayout.copy(isBold = bold)))
            }

            HorizontalDivider()

            // Full User Color Control for Code Box Fill, Border, and Digit Text
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("ألوان صندوق الكود", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                OutlinedButton(
                    onClick = {
                        onUpdateTemplate(
                            template.copy(
                                codeBoxBgColorHex = null,
                                codeBoxBorderColorHex = null,
                                codeBoxLayout = template.codeBoxLayout.copy(textColorHex = template.textColorHex)
                            )
                        )
                    },
                    modifier = Modifier.testTag("btn_reset_code_box_colors")
                ) {
                    Text("افتراضي", fontSize = 11.sp)
                }
            }

            OptionalColorSwatchRow(
                title = "لون خلفية الصندوق",
                selectedHex = template.codeBoxBgColorHex,
                onSelect = { hex -> onUpdateTemplate(template.copy(codeBoxBgColorHex = hex)) }
            )

            OptionalColorSwatchRow(
                title = "لون إطار الصندوق",
                selectedHex = template.codeBoxBorderColorHex,
                onSelect = { hex -> onUpdateTemplate(template.copy(codeBoxBorderColorHex = hex)) }
            )

            ColorSwatchRow(
                title = "لون نص الأرقام داخل الصندوق",
                selectedHex = template.codeBoxLayout.textColorHex,
                onSelect = { hex ->
                    onUpdateTemplate(
                        template.copy(codeBoxLayout = template.codeBoxLayout.copy(textColorHex = hex))
                    )
                }
            )

            HorizontalDivider()

            ToggleSettingRow(
                label = "إظهار رمز QR (معيار ISO/IEC 18004)",
                checked = template.showQrCode && template.qrCodeLayout.isVisible
            ) { enabled ->
                onUpdateTemplate(
                    template.copy(
                        showQrCode = enabled,
                        qrCodeLayout = template.qrCodeLayout.copy(isVisible = true)
                    )
                )
            }

            if (template.showQrCode) {
                OutlinedTextField(
                    value = template.hotspotLoginUrl,
                    onValueChange = { onUpdateTemplate(template.copy(hotspotLoginUrl = it)) },
                    label = { Text("رابط تسجيل الدخول (Hotspot Login URL)") },
                    placeholder = { Text("http://hotspot.local/login") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_hotspot_login_url")
                )
            }

            ToggleSettingRow(
                label = "معاينة كلمة مرور منفصلة أسفل الكود",
                checked = previewSeparatePassword,
                onCheckedChange = onTogglePreviewSeparatePassword
            )
            Text(
                text = "عند الطباعة الفعلية، تظهر كلمة المرور تلقائياً أسفل صندوق الكود فقط إذا كانت مختلفة عن اسم المستخدم.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun LabeledSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    testTag: String,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(text = valueLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = BrandCyanPrimary)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun OptionalColorSwatchRow(
    title: String,
    selectedHex: Long?,
    onSelect: (Long?) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = selectedHex == null,
                onClick = { onSelect(null) },
                label = { Text("تلقائي", fontSize = 11.sp) }
            )
            STUDIO_SWATCHES.forEach { hex ->
                val isSelected = hex == selectedHex
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(hex))
                        .border(
                            width = if (isSelected) 3.dp else 1.dp,
                            color = if (isSelected) BrandCyanPrimary else MaterialTheme.colorScheme.outline,
                            shape = CircleShape
                        )
                        .clickable { onSelect(hex) }
                )
            }
        }
    }
}

@Composable
private fun ToggleSettingRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ColorSwatchRow(
    title: String,
    selectedHex: Long,
    onSelect: (Long) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            STUDIO_SWATCHES.forEach { hex ->
                val isSelected = hex == selectedHex
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color(hex))
                        .border(
                            width = if (isSelected) 3.dp else 1.dp,
                            color = if (isSelected) BrandCyanPrimary else MaterialTheme.colorScheme.outline,
                            shape = CircleShape
                        )
                        .clickable { onSelect(hex) }
                )
            }
        }
    }
}
