package com.example.ui.cardstudio

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.card.CardTemplate
import com.example.data.card.PrintPageFormat
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.SemanticWarningAmber
import com.example.util.CardVisualRenderer
import com.example.util.PrintGridCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Full-screen WYSIWYG Print Sheet Preview Dialog (A4 or 58mm/80mm Thermal Roll).
 *
 * Uses [CardVisualRenderer.renderFullSheetPreviewBitmap] on a background thread so the
 * preview is 100% identical to the exported 300 DPI PDF, with smooth Pinch-to-Zoom (1x..5x),
 * drag-pan, double-tap zoom, and a live toggle to inspect separate passwords below the code box.
 */
@Composable
fun FullSheetPreviewDialog(
    template: CardTemplate,
    pageFormat: PrintPageFormat,
    onDismiss: () -> Unit,
    onExportSamplePdf: (() -> Unit)? = null,
    isExportingPdf: Boolean = false
) {
    val context = LocalContext.current
    val resolvedLayout = remember(template.printGridSettings, template.showCutLines, pageFormat) {
        PrintGridCalculator.resolve(
            format = pageFormat,
            settings = template.printGridSettings,
            showCutLines = template.showCutLines
        )
    }

    var previewSeparatePassword by remember { mutableStateOf(false) }
    var sheetBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isRendering by remember { mutableStateOf(true) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(template, pageFormat, previewSeparatePassword) {
        isRendering = true
        val previous = sheetBitmap
        val rendered = withContext(Dispatchers.Default) {
            CardVisualRenderer.renderFullSheetPreviewBitmap(
                context = context,
                template = template,
                format = pageFormat,
                includeSeparatePassword = previewSeparatePassword,
                targetWidthPx = 1240
            )
        }
        sheetBitmap = rendered
        isRendering = false
        if (previous != null && previous !== rendered && !previous.isRecycled) {
            previous.recycle()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val bmp = sheetBitmap
            sheetBitmap = null
            if (bmp != null && !bmp.isRecycled) {
                bmp.recycle()
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .testTag("full_sheet_preview_dialog"),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Top Header Bar
                Surface(
                    color = CyberDarkCardElevated,
                    border = BorderStroke(1.dp, Color(0xFF1E293B)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("btn_close_sheet_preview")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "إغلاق المعاينة",
                                    tint = Color.White
                                )
                            }
                            Column {
                                Text(
                                    text = "معاينة الورقة كاملة (مطابقة PDF 100%)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = resolvedLayout.summaryLabelAr(),
                                    fontSize = 11.5.sp,
                                    color = BrandCyanPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Surface(
                            color = Color(0xFF0F172A),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = "${(scale * 100).roundToInt()}%",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = BrandCyanPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // Overflow warning banner if CUSTOM_MM exceeds page bounds
                resolvedLayout.overflowWarningAr?.let { warning ->
                    Surface(
                        color = SemanticWarningAmber.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        shape = RoundedCornerShape(10.dp)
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
                            Text(
                                text = warning,
                                fontSize = 11.5.sp,
                                color = SemanticWarningAmber
                            )
                        }
                    }
                }

                // Interactive Pinch-to-Zoom & Pan Viewport
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color(0xFF0B1120))
                        .clipToBounds()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val newScale = (scale * zoom).coerceIn(1f, 5f)
                                if (newScale <= 1.01f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    val maxOffsetX = size.width * (newScale - 1f) * 0.55f
                                    val maxOffsetY = size.height * (newScale - 1f) * 0.55f
                                    scale = newScale
                                    offset = Offset(
                                        x = (offset.x + pan.x).coerceIn(-maxOffsetX, maxOffsetX),
                                        y = (offset.y + pan.y).coerceIn(-maxOffsetY, maxOffsetY)
                                    )
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.25f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.6f
                                    }
                                }
                            )
                        }
                        .testTag("sheet_preview_zoom_viewport"),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = sheetBitmap
                    if (bmp != null && !bmp.isRecycled) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "معاينة ورقة الكروت كاملة",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp)
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offset.x,
                                    translationY = offset.y
                                )
                        )
                    }

                    if (isRendering) {
                        Surface(
                            color = Color(0xCC0F172A),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = BrandCyanPrimary,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "جاري تجهيز المعاينة بدقة الطباعة...",
                                    color = Color.White,
                                    fontSize = 12.5.sp
                                )
                            }
                        }
                    }

                    // Subtle pinch hint at top of viewport when unzoomed
                    if (scale <= 1.05f && !isRendering) {
                        Surface(
                            color = Color(0xAA0F172A),
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 8.dp)
                        ) {
                            Text(
                                text = "كبّر بالإصبعين أو انقر مرتين لفحص دقة الخطوط والـ QR وخطوط القص",
                                fontSize = 11.sp,
                                color = Color(0xFFCBD5E1),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                // Bottom Controls Bar
                Surface(
                    color = CyberDarkCardElevated,
                    border = BorderStroke(1.dp, Color(0xFF1E293B)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            FilterChip(
                                selected = previewSeparatePassword,
                                onClick = { previewSeparatePassword = !previewSeparatePassword },
                                label = {
                                    Text(
                                        text = "كلمة مرور منفصلة",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Password,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BrandCyanPrimary.copy(alpha = 0.22f),
                                    selectedLabelColor = BrandCyanPrimary,
                                    selectedLeadingIconColor = BrandCyanPrimary
                                ),
                                modifier = Modifier.testTag("chip_preview_separate_password")
                            )

                            // Zoom stepper buttons (48dp touch targets)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        val next = (scale - 0.5f).coerceAtLeast(1f)
                                        scale = next
                                        if (next <= 1.01f) offset = Offset.Zero
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("btn_sheet_zoom_out")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Remove,
                                        contentDescription = "تصغير المعاينة",
                                        tint = Color.White
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        scale = 1f
                                        offset = Offset.Zero
                                    },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("btn_sheet_zoom_reset")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CenterFocusStrong,
                                        contentDescription = "إعادة ضبط التكبير",
                                        tint = BrandCyanPrimary
                                    )
                                }

                                IconButton(
                                    onClick = { scale = (scale + 0.5f).coerceAtMost(5f) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("btn_sheet_zoom_in")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = "تكبير المعاينة",
                                        tint = Color.White
                                    )
                                }
                            }
                        }

                        if (onExportSamplePdf != null) {
                            Button(
                                onClick = onExportSamplePdf,
                                enabled = !isExportingPdf,
                                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("btn_preview_export_sample_pdf")
                            ) {
                                if (isExportingPdf) {
                                    CircularProgressIndicator(
                                        color = Color.Black,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.PictureAsPdf,
                                        contentDescription = null,
                                        tint = Color.Black,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isExportingPdf) "جاري تجهيز ملف PDF..." else "تصدير ورقة المعاينة كملف PDF (300 DPI)",
                                    color = Color.Black,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
