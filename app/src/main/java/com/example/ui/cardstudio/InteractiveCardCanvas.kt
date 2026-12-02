package com.example.ui.cardstudio

import android.graphics.RectF
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.card.CardTemplate
import com.example.data.card.ElementLayout
import com.example.data.card.GeneratedCard
import com.example.ui.theme.BrandCyanPrimary
import com.example.util.CardTypographyCache
import com.example.util.CardVisualRenderer
import com.example.util.PreloadedCardAssets
import com.example.util.ResolvedPrintLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 100% WYSIWYG Interactive Card Canvas rendered directly through [CardVisualRenderer]
 * (exact parity with Full-Sheet Preview and 300 DPI PDF export).
 *
 * Key UX guarantees:
 * - Zero Tap-to-Teleport: tapping selects an element's hitbox or clears selection on empty space.
 * - Direct Drag with Magnetic Smart Snap Guides (center, safe margins, sibling centers) + haptics.
 * - Single off-main-thread asset decode with automatic Bitmap recycling on dispose.
 */
@Composable
fun InteractiveCardCanvas(
    template: CardTemplate,
    resolvedLayout: ResolvedPrintLayout,
    selectedElement: CardCanvasElement?,
    onSelectElement: (CardCanvasElement?) -> Unit,
    onBeginDrag: () -> Unit,
    onDragElementLayout: (CardCanvasElement, ElementLayout) -> Unit,
    onCommitElementLayout: (CardCanvasElement, ElementLayout) -> Unit,
    onHideElement: (CardCanvasElement) -> Unit,
    onRestoreElement: (CardCanvasElement) -> Unit,
    onShowAllElements: () -> Unit,
    onResetPositions: () -> Unit,
    previewSeparatePassword: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val typography = remember(context) { CardTypographyCache.load(context) }

    var preloadedAssets by remember { mutableStateOf(PreloadedCardAssets()) }
    LaunchedEffect(template.customBackgroundImagePath, template.logoImagePath, template.showLogo) {
        val oldAssets = preloadedAssets
        val fresh = withContext(Dispatchers.IO) {
            PreloadedCardAssets.load(
                template = template,
                maxBgWidthPx = 960,
                maxBgHeightPx = 640,
                maxLogoSizePx = 256
            )
        }
        preloadedAssets = fresh
        if (oldAssets !== fresh) oldAssets.recycle()
    }
    DisposableEffect(Unit) {
        onDispose {
            preloadedAssets.recycle()
        }
    }

    val sampleCard = remember(
        template.networkName,
        template.priceText,
        template.quotaText,
        template.validityText,
        template.supportPhone,
        template.hotspotLoginUrl,
        previewSeparatePassword
    ) {
        val baseUrl = template.hotspotLoginUrl.ifBlank { "http://hotspot.local/login" }
        val code = "74208137"
        val pass = if (previewSeparatePassword) "4921" else code
        GeneratedCard(
            serialNumber = "0001",
            username = code,
            password = pass,
            priceText = template.priceText.ifBlank { "500 ر.ي" },
            quotaText = template.quotaText.ifBlank { "2 جيجا" },
            validityText = template.validityText.ifBlank { "7 أيام" },
            networkName = template.networkName.ifBlank { "اسم شبكتك" },
            supportPhone = template.supportPhone,
            loginUrlWithCredentials = "$baseUrl?username=$code&password=$pass",
            batchId = "editor_live"
        )
    }

    var canvasSizePx by remember { mutableStateOf(IntSize.Zero) }
    var activeVerticalGuide by remember { mutableStateOf<Float?>(null) }
    var activeHorizontalGuide by remember { mutableStateOf<Float?>(null) }
    var draggingElement by remember { mutableStateOf<CardCanvasElement?>(null) }
    var dragAccumulatedX by remember { mutableStateOf(0.5f) }
    var dragAccumulatedY by remember { mutableStateOf(0.5f) }
    var lastSnappedState by remember { mutableStateOf(Pair<Float?, Float?>(null, null)) }

    val latestTemplate by rememberUpdatedState(template)
    val latestSelected by rememberUpdatedState(selectedElement)
    val isThermal = resolvedLayout.isThermal

    val exactAspect = remember(resolvedLayout) {
        if (resolvedLayout.isThermal) {
            (resolvedLayout.pageWidthMm / resolvedLayout.pageHeightMm.coerceAtLeast(1f)).coerceIn(0.45f, 2.5f)
        } else {
            (resolvedLayout.cardWidthMm / resolvedLayout.cardHeightMm.coerceAtLeast(1f)).coerceIn(0.45f, 4.5f)
        }
    }

    val hiddenElements = remember(
        template.showCredentials, template.codeBoxLayout.isVisible,
        template.showQrCode, template.qrCodeLayout.isVisible,
        template.showPrice, template.priceLayout.isVisible,
        template.showNetworkName, template.networkLayout.isVisible,
        template.showValidity, template.metaLayout.isVisible,
        template.showCreationDate, template.creationDateLayout.isVisible,
        template.showSupportPhone, template.supportPhoneLayout.isVisible,
        template.showSerialNumber, template.serialLayout.isVisible,
        template.showLogo, template.logoLayout.isVisible, template.logoImagePath
    ) {
        CardCanvasElement.hiddenElementsOn(template)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Card Artwork Stage — exact physical mm aspect ratio matching Full-Sheet Preview & 300 DPI PDF 1:1
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val maxStageW = minOf(maxWidth, if (isThermal) 270.dp else 480.dp)
            val maxStageH = if (isThermal) 340.dp else 290.dp
            val (fittedW, fittedH) = if (maxStageW.value / maxStageH.value > exactAspect) {
                (maxStageH * exactAspect) to maxStageH
            } else {
                maxStageW to (maxStageW / exactAspect)
            }

            Box(
                modifier = Modifier
                    .size(width = fittedW, height = fittedH)
                    .shadow(elevation = 10.dp, shape = RoundedCornerShape(14.dp))
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .onSizeChanged { canvasSizePx = it }
                .pointerInput(isThermal) {
                    if (isThermal) return@pointerInput
                    detectTapGestures(
                        onTap = { tapOffset ->
                            if (canvasSizePx.width <= 0 || canvasSizePx.height <= 0) return@detectTapGestures
                            val tapX = (tapOffset.x / canvasSizePx.width.toFloat()).coerceIn(0f, 1f)
                            val tapY = (tapOffset.y / canvasSizePx.height.toFloat()).coerceIn(0f, 1f)
                            val hit = CardCanvasSnapEngine.hitTestElement(latestTemplate, tapX, tapY)
                            onSelectElement(hit)
                        }
                    )
                }
                .pointerInput(isThermal) {
                    if (isThermal) return@pointerInput
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            if (canvasSizePx.width <= 0 || canvasSizePx.height <= 0) return@detectDragGestures
                            val startX = (startOffset.x / canvasSizePx.width.toFloat()).coerceIn(0f, 1f)
                            val startY = (startOffset.y / canvasSizePx.height.toFloat()).coerceIn(0f, 1f)
                            val target = CardCanvasSnapEngine.hitTestElement(latestTemplate, startX, startY)
                                ?: latestSelected?.takeIf { it.isEnabledOn(latestTemplate) }
                            if (target != null) {
                                onSelectElement(target)
                                draggingElement = target
                                val currentLayout = target.extractLayout(latestTemplate)
                                dragAccumulatedX = currentLayout.xRatio
                                dragAccumulatedY = currentLayout.yRatio
                                lastSnappedState = null to null
                                onBeginDrag()
                            }
                        },
                        onDrag = { change, dragAmount ->
                            val target = draggingElement ?: return@detectDragGestures
                            if (canvasSizePx.width <= 0 || canvasSizePx.height <= 0) return@detectDragGestures
                            change.consume()
                            dragAccumulatedX = (dragAccumulatedX + dragAmount.x / canvasSizePx.width.toFloat())
                                .coerceIn(0.04f, 0.96f)
                            dragAccumulatedY = (dragAccumulatedY + dragAmount.y / canvasSizePx.height.toFloat())
                                .coerceIn(0.04f, 0.96f)

                            val snap = CardCanvasSnapEngine.computeSnap(
                                template = latestTemplate,
                                draggingElement = target,
                                rawXRatio = dragAccumulatedX,
                                rawYRatio = dragAccumulatedY
                            )
                            activeVerticalGuide = snap.verticalGuideRatio
                            activeHorizontalGuide = snap.horizontalGuideRatio

                            val nextSnapPair = snap.verticalGuideRatio to snap.horizontalGuideRatio
                            if (snap.didSnap && nextSnapPair != lastSnappedState) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            lastSnappedState = nextSnapPair

                            val layout = target.extractLayout(latestTemplate)
                            onDragElementLayout(
                                target,
                                layout.copy(
                                    xRatio = snap.snappedXRatio,
                                    yRatio = snap.snappedYRatio
                                )
                            )
                        },
                        onDragEnd = {
                            draggingElement = null
                            activeVerticalGuide = null
                            activeHorizontalGuide = null
                            lastSnappedState = null to null
                        },
                        onDragCancel = {
                            draggingElement = null
                            activeVerticalGuide = null
                            activeHorizontalGuide = null
                            lastSnappedState = null to null
                        }
                    )
                }
                .testTag("interactive_card_canvas")
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val rect = RectF(0f, 0f, size.width, size.height)
                drawIntoCanvas { canvas ->
                    if (isThermal) {
                        CardVisualRenderer.drawThermalTicket(
                            canvas = canvas.nativeCanvas,
                            rect = rect,
                            card = sampleCard,
                            template = template,
                            typography = typography,
                            assets = preloadedAssets
                        )
                    } else {
                        CardVisualRenderer.drawCard(
                            canvas = canvas.nativeCanvas,
                            rect = rect,
                            card = sampleCard,
                            template = template,
                            typography = typography,
                            assets = preloadedAssets
                        )
                    }
                }

                // Draw Magnetic Smart Snap Guides while dragging
                if (!isThermal) {
                    val dashGuide = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                    activeVerticalGuide?.let { gx ->
                        val xPx = gx * size.width
                        drawLine(
                            color = BrandCyanPrimary,
                            start = Offset(xPx, 0f),
                            end = Offset(xPx, size.height),
                            strokeWidth = 2.2f,
                            pathEffect = dashGuide
                        )
                    }
                    activeHorizontalGuide?.let { gy ->
                        val yPx = gy * size.height
                        drawLine(
                            color = BrandCyanPrimary,
                            start = Offset(0f, yPx),
                            end = Offset(size.width, yPx),
                            strokeWidth = 2.2f,
                            pathEffect = dashGuide
                        )
                    }

                    // Draw Selection Bounding Box + Corner Handles
                    selectedElement?.takeIf { it.isEnabledOn(template) }?.let { active ->
                        val layout = active.extractLayout(template)
                        val elemRect = CardVisualRenderer.resolveElementRect(rect, layout)
                        val strokeDash = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
                        drawRect(
                            color = BrandCyanPrimary,
                            topLeft = Offset(elemRect.left, elemRect.top),
                            size = Size(elemRect.width(), elemRect.height()),
                            style = Stroke(width = 2.5f, pathEffect = strokeDash)
                        )
                        val handleR = 5.5f
                        listOf(
                            Offset(elemRect.left, elemRect.top),
                            Offset(elemRect.right, elemRect.top),
                            Offset(elemRect.left, elemRect.bottom),
                            Offset(elemRect.right, elemRect.bottom)
                        ).forEach { corner ->
                            drawCircle(color = Color.White, radius = handleR, center = corner)
                            drawCircle(color = BrandCyanPrimary, radius = handleR - 1.5f, center = corner)
                        }
                    }
                }
            }
        }
        }

        // Contextual Selected-Element Quick Control Bar
        if (!isThermal && selectedElement != null && selectedElement.isEnabledOn(template)) {
            val layout = selectedElement.extractLayout(template)
            SelectedElementQuickBar(
                element = selectedElement,
                layout = layout,
                onDecreaseSize = {
                    val next = when (selectedElement) {
                        CardCanvasElement.QR, CardCanvasElement.LOGO -> layout.copy(
                            widthRatio = (layout.widthRatio - 0.03f).coerceAtLeast(0.10f),
                            heightRatio = (layout.heightRatio - 0.04f).coerceAtLeast(0.14f)
                        )
                        CardCanvasElement.CODE_BOX -> layout.copy(
                            fontSizeScale = (layout.fontSizeScale - 0.12f).coerceAtLeast(0.55f),
                            heightRatio = (layout.heightRatio - 0.03f).coerceAtLeast(0.14f),
                            widthRatio = (layout.widthRatio - 0.03f).coerceAtLeast(0.30f)
                        )
                        else -> layout.copy(
                            fontSizeScale = (layout.fontSizeScale - 0.12f).coerceAtLeast(0.55f),
                            heightRatio = (layout.heightRatio - 0.025f).coerceAtLeast(0.10f)
                        )
                    }
                    onCommitElementLayout(selectedElement, next)
                },
                onIncreaseSize = {
                    val next = when (selectedElement) {
                        CardCanvasElement.QR, CardCanvasElement.LOGO -> layout.copy(
                            widthRatio = (layout.widthRatio + 0.03f).coerceAtMost(0.55f),
                            heightRatio = (layout.heightRatio + 0.04f).coerceAtMost(0.75f)
                        )
                        CardCanvasElement.CODE_BOX -> layout.copy(
                            fontSizeScale = (layout.fontSizeScale + 0.12f).coerceAtMost(2.2f),
                            heightRatio = (layout.heightRatio + 0.035f).coerceAtMost(0.58f),
                            widthRatio = (layout.widthRatio + 0.04f).coerceAtMost(0.95f)
                        )
                        else -> layout.copy(
                            fontSizeScale = (layout.fontSizeScale + 0.12f).coerceAtMost(2.0f),
                            heightRatio = (layout.heightRatio + 0.025f).coerceAtMost(0.45f)
                        )
                    }
                    onCommitElementLayout(selectedElement, next)
                },
                onToggleBold = {
                    onCommitElementLayout(selectedElement, layout.copy(isBold = !layout.isBold))
                },
                onCenterHorizontally = {
                    onCommitElementLayout(selectedElement, layout.copy(xRatio = 0.50f))
                },
                onHide = {
                    onHideElement(selectedElement)
                    onSelectElement(null)
                },
                onResetAll = onResetPositions
            )
        } else if (isThermal) {
            Text(
                text = "تذكرة حرارية تلقائية الترتيب (${resolvedLayout.pageWidthMm.toInt()} مم) — متوافقة مع طابعات البلوتوث والـ POS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                text = "اضغط على أي عنصر في الكرت لتحديده، أو اسحبه مباشرة مع خطوط المحاذاة المغناطيسية",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Instant 1-Tap Restore Strip whenever ANY element is hidden (including Code Box, Date, QR, etc.)
        if (!isThermal && hiddenElements.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hidden_elements_restore_strip")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "عناصر مخفية — اضغط لإعادة إظهارها فوراً:",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AssistChip(
                            onClick = onShowAllElements,
                            label = {
                                Text(
                                    text = "إظهار الكل",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = BrandCyanPrimary
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Visibility,
                                    contentDescription = "إظهار كافة العناصر",
                                    tint = BrandCyanPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier.testTag("btn_restore_all_elements")
                        )
                        hiddenElements.forEach { hidden ->
                            AssistChip(
                                onClick = {
                                    onRestoreElement(hidden)
                                    onSelectElement(hidden)
                                },
                                label = { Text("+ ${hidden.labelAr}", fontSize = 11.5.sp) },
                                modifier = Modifier.testTag("btn_restore_element_${hidden.key}")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedElementQuickBar(
    element: CardCanvasElement,
    layout: ElementLayout,
    onDecreaseSize: () -> Unit,
    onIncreaseSize: () -> Unit,
    onToggleBold: () -> Unit,
    onCenterHorizontally: () -> Unit,
    onHide: () -> Unit,
    onResetAll: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("selected_element_quick_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Surface(
                color = BrandCyanPrimary.copy(alpha = 0.18f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = element.labelAr,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = BrandCyanPrimary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            IconButton(
                onClick = onDecreaseSize,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("btn_element_size_minus")
            ) {
                Icon(
                    imageVector = Icons.Default.Remove,
                    contentDescription = "تصغير العنصر"
                )
            }

            IconButton(
                onClick = onIncreaseSize,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("btn_element_size_plus")
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "تكبير العنصر"
                )
            }

            if (element != CardCanvasElement.QR && element != CardCanvasElement.LOGO) {
                IconButton(
                    onClick = onToggleBold,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("btn_element_toggle_bold")
                ) {
                    Icon(
                        imageVector = Icons.Default.FormatBold,
                        contentDescription = "خط عريض",
                        tint = if (layout.isBold) BrandCyanPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            IconButton(
                onClick = onCenterHorizontally,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("btn_element_center_x")
            ) {
                Icon(
                    imageVector = Icons.Default.CenterFocusStrong,
                    contentDescription = "توسيط أفقي"
                )
            }

            IconButton(
                onClick = onHide,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("btn_element_hide")
            ) {
                Icon(
                    imageVector = Icons.Default.VisibilityOff,
                    contentDescription = "إخفاء العنصر"
                )
            }

            AssistChip(
                onClick = onResetAll,
                label = { Text("ضبط المواقع", fontSize = 11.sp) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier.testTag("btn_reset_element_positions")
            )
        }
    }
}
