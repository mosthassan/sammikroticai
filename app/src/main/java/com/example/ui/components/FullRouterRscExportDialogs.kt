package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.FullRouterRscExportResult
import com.example.data.network.RouterRscExportSource
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.util.BackupShareHelper

/**
 * Quick options dialog launched before pulling a full RouterOS `.rsc` text script.
 */
@Composable
fun FullRouterRscExportOptionsDialog(
    activeRouterLabel: String?,
    onDismiss: () -> Unit,
    onConfirmPull: (showSensitive: Boolean, includeUserManagerAppendix: Boolean) -> Unit
) {
    var showSensitive by remember { mutableStateOf(false) }
    var includeUserManagerAppendix by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Icon(
                imageVector = Icons.Default.Description,
                contentDescription = "خيارات النسخة النصية الكاملة",
                tint = BrandCyanPrimary,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "نسخة نصية كاملة (.rsc)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimaryDark
                )
                if (!activeRouterLabel.isNullOrBlank()) {
                    Text(
                        text = "الراوتر النشط: $activeRouterLabel",
                        style = MaterialTheme.typography.labelMedium,
                        color = BrandCyanPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "يتم سحب كامل إعدادات الراوتر (VLANs، الجدار الناري، الكيوهات، الهوتسبوت، التوجيه، والسكربتات) مباشرة من الراوتر لتتمكن من حفظها في جهازك أو مشاركتها.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondaryDark,
                    lineHeight = 18.sp
                )

                // Toggle 1: show-sensitive
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CyberDarkCardElevated,
                    border = BorderStroke(
                        1.dp,
                        if (showSensitive) SemanticWarningAmber.copy(alpha = 0.6f) else CyberBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "تضمين كلمات المرور والمفاتيح السرية (show-sensitive)",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimaryDark
                                )
                                Text(
                                    text = "الوضع الافتراضي آمن ويُخفي كلمات المرور والأسرار.",
                                    fontSize = 11.sp,
                                    color = TextSecondaryDark
                                )
                            }
                            Switch(
                                checked = showSensitive,
                                onCheckedChange = { showSensitive = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color(0xFF041424),
                                    checkedTrackColor = SemanticWarningAmber
                                ),
                                modifier = Modifier.testTag("switch_full_rsc_show_sensitive")
                            )
                        }

                        AnimatedVisibility(
                            visible = showSensitive,
                            enter = expandVertically(),
                            exit = shrinkVertically()
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = SemanticWarningAmber.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.WarningAmber,
                                        contentDescription = "تنبيه أمني",
                                        tint = SemanticWarningAmber,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "تنبيه أمني: سيحتوي الملف على كلمات المرور ومفاتيح WireGuard وPPPoE بنص واضح؛ احفظه في مكان موثوق ولا تشاركه إلا مع شخص مخوّل.",
                                        fontSize = 11.sp,
                                        color = SemanticWarningAmber,
                                        lineHeight = 16.sp
                                    )
                                }
                            }
                        }
                    }
                }

                // Toggle 2: User Manager appendix
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CyberDarkCardElevated,
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "تضمين كروت User Manager كملحق (إن وُجدت)",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimaryDark
                            )
                            Text(
                                text = "يدعم RouterOS v7 (/user-manager) و v6 (/tool user-manager).",
                                fontSize = 11.sp,
                                color = TextSecondaryDark
                            )
                        }
                        Switch(
                            checked = includeUserManagerAppendix,
                            onCheckedChange = { includeUserManagerAppendix = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF041424),
                                checkedTrackColor = BrandCyanPrimary
                            ),
                            modifier = Modifier.testTag("switch_full_rsc_include_um")
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmPull(showSensitive, includeUserManagerAppendix) },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BrandCyanPrimary,
                    contentColor = Color(0xFF041424)
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_confirm_pull_full_rsc")
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("سحب النسخة الكاملة الآن", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("إلغاء", color = TextSecondaryDark, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

/**
 * Result bottom sheet displaying full `.rsc` export metadata, source badge, first ~25-line Monospace
 * preview, and 3 export actions: Save to Device (SAF), Share Externally (FileProvider), and Safe Copy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullRouterRscResultSheet(
    result: FullRouterRscExportResult,
    onDismiss: () -> Unit,
    onSaveToDevice: () -> Unit,
    onShareExternal: () -> Unit,
    onCopyText: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isNative = result.source == RouterRscExportSource.NATIVE_EXPORT_FULL
    val sourceColor = if (isNative) SemanticIncomeGreen else BrandCyanPrimary
    val sourceLabel = if (isNative) {
        "نسخة /export رسمية كاملة 100%"
    } else {
        "نسخة شاملة مُجمّعة عبر API"
    }
    val sizeFormatted = remember(result.sizeBytes) {
        BackupShareHelper.formatFileSize(result.sizeBytes.toLong())
    }
    val canCopyToClipboard = remember(result.sizeBytes) {
        result.sizeBytes <= BackupShareHelper.SAFE_CLIPBOARD_MAX_BYTES
    }
    val previewLines = remember(result.rscScript) {
        val allLines = result.rscScript.lines()
        val head = allLines.take(25).joinToString("\n")
        val remaining = (allLines.size - 25).coerceAtLeast(0)
        head to remaining
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CyberDarkSurface,
        contentColor = TextPrimaryDark,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + Source Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Code,
                        contentDescription = null,
                        tint = sourceColor,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "النسخة النصية الكاملة (.rsc)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Source Badge Banner
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = sourceColor.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, sourceColor.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("badge_full_rsc_source")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Verified,
                            contentDescription = null,
                            tint = sourceColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = sourceLabel,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = sourceColor
                        )
                    }
                    if (!isNative) {
                        Text(
                            text = "تم تجميع كافة الأقسام الحيوية عبر RouterOS API (${result.sectionsCount} قسم) لعدم توفر قراءة ملفات > 4KB على هذا الإصدار.",
                            fontSize = 11.sp,
                            color = TextSecondaryDark,
                            lineHeight = 16.sp
                        )
                    }
                }
            }

            // Metadata Card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CyberDarkCardElevated,
                border = BorderStroke(1.dp, CyberBorder),
                modifier = Modifier.fillMaxWidth()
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = result.identity,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimaryDark,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${result.boardName} • RouterOS v${result.routerOsVersion}",
                                fontSize = 11.5.sp,
                                color = TextSecondaryDark,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (result.showSensitive) {
                                SemanticWarningAmber.copy(alpha = 0.16f)
                            } else {
                                SemanticIncomeGreen.copy(alpha = 0.16f)
                            }
                        ) {
                            Text(
                                text = if (result.showSensitive) "يشمل الأسرار" else "الأسرار مخفية",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (result.showSensitive) SemanticWarningAmber else SemanticIncomeGreen,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        MetricPill(label = "الحجم", value = sizeFormatted, accent = BrandCyanPrimary)
                        MetricPill(label = "عدد الأسطر", value = "${result.lineCount}", accent = TextPrimaryDark)
                        MetricPill(label = "الأقسام", value = "${result.sectionsCount}", accent = SemanticIncomeGreen)
                    }
                }
            }

            // Monospace Preview Box (~25 lines)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "معاينة السكربت (أول 25 سطراً):",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextSecondaryDark
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CyberDarkCanvas,
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 190.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(10.dp)
                    ) {
                        val previewText = buildString {
                            append(previewLines.first)
                            if (previewLines.second > 0) {
                                append("\n\n# ... (+${previewLines.second} سطر إضافي محفوظ في الملف الكامل)")
                            }
                        }
                        Text(
                            text = previewText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            lineHeight = 15.sp,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                }
            }

            // 3 Clear Action Buttons (minHeight = 48.dp)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // 1. Save to Device (SAF)
                Button(
                    onClick = onSaveToDevice,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandCyanPrimary,
                        contentColor = Color(0xFF041424)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_save_full_rsc_to_device")
                ) {
                    Icon(
                        imageVector = Icons.Default.SaveAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("حفظ في الجهاز (.rsc)", fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
                }

                // 2. Share Externally (FileProvider)
                Button(
                    onClick = onShareExternal,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SemanticIncomeGreen,
                        contentColor = Color(0xFF041424)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_share_full_rsc_external")
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("مشاركة خارجياً", fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
                }

                // 3. Copy Text (clipboard-size guarded)
                OutlinedButton(
                    onClick = onCopyText,
                    enabled = canCopyToClipboard,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        if (canCopyToClipboard) BrandCyanPrimary.copy(alpha = 0.7f) else CyberBorder
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = if (canCopyToClipboard) BrandCyanPrimary else TextSecondaryDark
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_copy_full_rsc_text")
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("نسخ النص", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }

                if (!canCopyToClipboard) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = SemanticWarningAmber,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "حجم النسخة ($sizeFormatted) يتجاوز حد الحافظة الآمن (256 KB)؛ استخدم «حفظ في الجهاز» أو «مشاركة خارجياً».",
                            fontSize = 11.sp,
                            color = SemanticWarningAmber,
                            lineHeight = 15.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricPill(
    label: String,
    value: String,
    accent: Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            color = accent
        )
        Text(
            text = label,
            fontSize = 10.5.sp,
            color = TextSecondaryDark
        )
    }
}
