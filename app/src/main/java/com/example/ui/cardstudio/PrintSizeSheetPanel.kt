package com.example.ui.cardstudio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.card.CardCutLineStyle
import com.example.data.card.CardPrintGridSettings
import com.example.data.card.GridSizingMode
import com.example.data.card.PrintPageFormat
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.SemanticWarningAmber
import com.example.util.PrintGridCalculator
import com.example.util.ResolvedPrintLayout
import kotlin.math.roundToInt

/**
 * Modular Print Size, Custom Grid (Cols × Rows), Custom Millimeters (mm),
 * Margins/Gaps, and Cut-Lines configuration bottom sheet.
 *
 * Strictly delegates every layout change to [PrintGridCalculator] so presets ALWAYS reset
 * [CardPrintGridSettings.isCustom] cleanly and margin/cut-line tweaks never hijack preset mode.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PrintSizeSheetPanel(
    selectedFormat: PrintPageFormat,
    gridSettings: CardPrintGridSettings,
    showCutLines: Boolean,
    resolvedLayout: ResolvedPrintLayout,
    onSelectPreset: (PrintPageFormat) -> Unit,
    onUpdateGridSettings: (CardPrintGridSettings) -> Unit,
    onToggleCutLines: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val activeMode = gridSettings.effectiveSizingMode()

    var widthMmInput by remember(gridSettings.customCardWidthMm) {
        mutableStateOf(gridSettings.customCardWidthMm.roundToInt().toString())
    }
    var heightMmInput by remember(gridSettings.customCardHeightMm) {
        mutableStateOf(gridSettings.customCardHeightMm.roundToInt().toString())
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("print_size_sheet_panel")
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
            // Header + Live Resolved Summary
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "مقاس الطباعة وتخطيط الورقة",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    color = BrandCyanPrimary.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = resolvedLayout.summaryLabelAr(),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandCyanPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // Overflow Warning Banner if CUSTOM_MM / CUSTOM_GRID is too tight
            resolvedLayout.overflowWarningAr?.let { warning ->
                Surface(
                    color = SemanticWarningAmber.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.5f)),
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

            // Sizing Mode Switch (PRESET / CUSTOM_GRID / CUSTOM_MM)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GridSizingMode.entries.forEach { mode ->
                    val label = when (mode) {
                        GridSizingMode.PRESET -> "مقاس جاهز"
                        GridSizingMode.CUSTOM_GRID -> "أعمدة × صفوف"
                        GridSizingMode.CUSTOM_MM -> "بالمليمتر (مم)"
                    }
                    FilterChip(
                        selected = activeMode == mode,
                        onClick = {
                            when (mode) {
                                GridSizingMode.PRESET -> onSelectPreset(selectedFormat)
                                GridSizingMode.CUSTOM_GRID -> onUpdateGridSettings(
                                    PrintGridCalculator.applyCustomGrid(
                                        current = gridSettings,
                                        columns = resolvedLayout.columns,
                                        rows = resolvedLayout.rows
                                    )
                                )
                                GridSizingMode.CUSTOM_MM -> onUpdateGridSettings(
                                    PrintGridCalculator.applyCustomMm(
                                        current = gridSettings,
                                        cardWidthMm = resolvedLayout.cardWidthMm,
                                        cardHeightMm = resolvedLayout.cardHeightMm
                                    )
                                )
                            }
                        },
                        label = { Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier.testTag("mode_chip_${mode.name.lowercase()}")
                    )
                }
            }

            // Section A: All 9 Standard Presets
            if (activeMode == GridSizingMode.PRESET) {
                Text(
                    text = "المقاسات القياسية (A4 + رولات حرارية)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PrintPageFormat.entries.forEach { format ->
                        val isSelected = selectedFormat == format && activeMode == GridSizingMode.PRESET
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) {
                                BrandCyanPrimary.copy(alpha = 0.18f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            },
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) BrandCyanPrimary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .clickable { onSelectPreset(format) }
                                .testTag("preset_format_${format.name.lowercase()}")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                            ) {
                                Text(
                                    text = if (format.isThermal) {
                                        "رول ${format.rollWidthMm.toInt()} مم"
                                    } else {
                                        "${format.cardsPerPage} كرت (${format.cols}×${format.rows})"
                                    },
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) BrandCyanPrimary else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${format.nominalCardWidthMm.toInt()}×${format.nominalCardHeightMm.toInt()} مم",
                                    fontSize = 10.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Section B: Flexible Custom Grid (1..8 Cols × 1..20 Rows)
            if (activeMode == GridSizingMode.CUSTOM_GRID) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    NumericStepperCard(
                        title = "الأعمدة (1-8)",
                        value = gridSettings.columns,
                        onDecrement = {
                            onUpdateGridSettings(
                                PrintGridCalculator.applyCustomGrid(
                                    gridSettings,
                                    (gridSettings.columns - 1).coerceAtLeast(1),
                                    gridSettings.rows
                                )
                            )
                        },
                        onIncrement = {
                            onUpdateGridSettings(
                                PrintGridCalculator.applyCustomGrid(
                                    gridSettings,
                                    (gridSettings.columns + 1).coerceAtMost(8),
                                    gridSettings.rows
                                )
                            )
                        },
                        testTagPrefix = "custom_cols",
                        modifier = Modifier.weight(1f)
                    )
                    NumericStepperCard(
                        title = "الصفوف (1-20)",
                        value = gridSettings.rows,
                        onDecrement = {
                            onUpdateGridSettings(
                                PrintGridCalculator.applyCustomGrid(
                                    gridSettings,
                                    gridSettings.columns,
                                    (gridSettings.rows - 1).coerceAtLeast(1)
                                )
                            )
                        },
                        onIncrement = {
                            onUpdateGridSettings(
                                PrintGridCalculator.applyCustomGrid(
                                    gridSettings,
                                    gridSettings.columns,
                                    (gridSettings.rows + 1).coerceAtMost(20)
                                )
                            )
                        },
                        testTagPrefix = "custom_rows",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Section C: Flexible Custom Millimeters (mm) with Auto-Fit
            if (activeMode == GridSizingMode.CUSTOM_MM) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = widthMmInput,
                        onValueChange = { raw ->
                            val clean = raw.filter { it.isDigit() || it == '.' }.take(5)
                            widthMmInput = clean
                            clean.toFloatOrNull()?.let { mm ->
                                if (mm >= 18f) {
                                    onUpdateGridSettings(
                                        PrintGridCalculator.applyCustomMm(
                                            current = gridSettings,
                                            cardWidthMm = mm,
                                            cardHeightMm = gridSettings.customCardHeightMm
                                        )
                                    )
                                }
                            }
                        },
                        label = { Text("عرض الكرت (مم)", fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("input_custom_width_mm")
                    )
                    OutlinedTextField(
                        value = heightMmInput,
                        onValueChange = { raw ->
                            val clean = raw.filter { it.isDigit() || it == '.' }.take(5)
                            heightMmInput = clean
                            clean.toFloatOrNull()?.let { mm ->
                                if (mm >= 12f) {
                                    onUpdateGridSettings(
                                        PrintGridCalculator.applyCustomMm(
                                            current = gridSettings,
                                            cardWidthMm = gridSettings.customCardWidthMm,
                                            cardHeightMm = mm
                                        )
                                    )
                                }
                            }
                        },
                        label = { Text("ارتفاع الكرت (مم)", fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("input_custom_height_mm")
                    )
                }
                Text(
                    text = "يتم حساب عدد الكروت بالصفحة تلقائياً (${resolvedLayout.columns}×${resolvedLayout.rows} = ${resolvedLayout.cardsPerPage} كرت/ورقة)",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!selectedFormat.isThermal) {
                HorizontalDivider()

                // Margins & Gaps (never hijacks PRESET mode)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("المسافة بين الكروت", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("${"%.1f".format(gridSettings.horizontalGapMm)} مم", fontSize = 12.sp, color = BrandCyanPrimary)
                    }
                    Slider(
                        value = gridSettings.horizontalGapMm,
                        onValueChange = { gap ->
                            onUpdateGridSettings(
                                PrintGridCalculator.updateSpacingOrCutLines(
                                    current = gridSettings,
                                    horizontalGapMm = gap,
                                    verticalGapMm = gap
                                )
                            )
                        },
                        valueRange = 0f..8f,
                        modifier = Modifier.testTag("slider_card_gap_mm")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("هوامش ورقة A4", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("${"%.1f".format(gridSettings.horizontalMarginMm)} مم", fontSize = 12.sp, color = BrandCyanPrimary)
                    }
                    Slider(
                        value = gridSettings.horizontalMarginMm,
                        onValueChange = { margin ->
                            onUpdateGridSettings(
                                PrintGridCalculator.updateSpacingOrCutLines(
                                    current = gridSettings,
                                    horizontalMarginMm = margin,
                                    verticalMarginMm = margin
                                )
                            )
                        },
                        valueRange = 2f..18f,
                        modifier = Modifier.testTag("slider_page_margin_mm")
                    )
                }

                // Cut Lines Switch & Style
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("إظهار خطوط القص (Cut Lines)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Switch(
                        checked = showCutLines,
                        onCheckedChange = onToggleCutLines,
                        modifier = Modifier.testTag("switch_show_cut_lines")
                    )
                }

                if (showCutLines) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CardCutLineStyle.entries.forEach { style ->
                            FilterChip(
                                selected = gridSettings.cutLineStyle == style,
                                onClick = {
                                    onUpdateGridSettings(
                                        PrintGridCalculator.updateSpacingOrCutLines(
                                            current = gridSettings,
                                            cutLineStyle = style
                                        )
                                    )
                                },
                                label = { Text(style.labelAr, fontSize = 12.sp) },
                                modifier = Modifier.testTag("cut_style_${style.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NumericStepperCard(
    title: String,
    value: Int,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(text = title, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onDecrement,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("${testTagPrefix}_minus")
                ) {
                    Icon(Icons.Default.Remove, contentDescription = "إنقاص $title")
                }
                Text(
                    text = value.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = BrandCyanPrimary
                )
                IconButton(
                    onClick = onIncrement,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("${testTagPrefix}_plus")
                ) {
                    Icon(Icons.Default.Add, contentDescription = "زيادة $title")
                }
            }
        }
    }
}
