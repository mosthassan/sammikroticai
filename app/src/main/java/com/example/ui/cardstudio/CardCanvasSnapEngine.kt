package com.example.ui.cardstudio

import com.example.data.card.CardTemplate
import com.example.data.card.ElementLayout
import kotlin.math.abs

/**
 * Interactive draggable elements on the Card Studio WYSIWYG canvas.
 */
enum class CardCanvasElement(
    val key: String,
    val labelAr: String
) {
    CODE_BOX("code_box", "صندوق الكود"),
    QR("qr", "رمز QR"),
    PRICE("price", "السعر"),
    NETWORK("network", "اسم الشبكة"),
    LOGO("logo", "الشعار"),
    META("meta", "الباقة والصلاحية"),
    DATE("date", "التاريخ"),
    PHONE("phone", "هاتف الدعم"),
    SERIAL("serial", "الرقم التسلسلي");

    fun extractLayout(template: CardTemplate): ElementLayout = when (this) {
        PRICE -> template.priceLayout
        NETWORK -> template.networkLayout
        CODE_BOX -> template.codeBoxLayout
        QR -> template.qrCodeLayout
        META -> template.metaLayout
        PHONE -> template.supportPhoneLayout
        DATE -> template.creationDateLayout
        SERIAL -> template.serialLayout
        LOGO -> template.logoLayout
    }

    fun isEnabledOn(template: CardTemplate): Boolean = when (this) {
        PRICE -> template.showPrice && template.priceLayout.isVisible
        NETWORK -> template.showNetworkName && template.networkLayout.isVisible
        CODE_BOX -> template.showCredentials && template.codeBoxLayout.isVisible
        QR -> template.showQrCode && template.qrCodeLayout.isVisible
        META -> template.showValidity && template.metaLayout.isVisible
        PHONE -> template.showSupportPhone && template.supportPhoneLayout.isVisible
        DATE -> template.showCreationDate && template.creationDateLayout.isVisible
        SERIAL -> template.showSerialNumber && template.serialLayout.isVisible
        LOGO -> template.showLogo && template.logoLayout.isVisible && !template.logoImagePath.isNullOrBlank()
    }

    fun hideOn(template: CardTemplate): CardTemplate = when (this) {
        PRICE -> template.copy(showPrice = false)
        NETWORK -> template.copy(showNetworkName = false)
        CODE_BOX -> template.copy(showCredentials = false)
        QR -> template.copy(showQrCode = false)
        META -> template.copy(showValidity = false)
        PHONE -> template.copy(showSupportPhone = false)
        DATE -> template.copy(showCreationDate = false)
        SERIAL -> template.copy(showSerialNumber = false)
        LOGO -> template.copy(showLogo = false)
    }

    fun showOn(template: CardTemplate): CardTemplate = when (this) {
        PRICE -> template.copy(showPrice = true, priceLayout = template.priceLayout.copy(isVisible = true))
        NETWORK -> template.copy(showNetworkName = true, networkLayout = template.networkLayout.copy(isVisible = true))
        CODE_BOX -> template.copy(showCredentials = true, codeBoxLayout = template.codeBoxLayout.copy(isVisible = true))
        QR -> template.copy(showQrCode = true, qrCodeLayout = template.qrCodeLayout.copy(isVisible = true))
        META -> template.copy(showValidity = true, metaLayout = template.metaLayout.copy(isVisible = true))
        PHONE -> template.copy(showSupportPhone = true, supportPhoneLayout = template.supportPhoneLayout.copy(isVisible = true))
        DATE -> template.copy(showCreationDate = true, creationDateLayout = template.creationDateLayout.copy(isVisible = true))
        SERIAL -> template.copy(showSerialNumber = true, serialLayout = template.serialLayout.copy(isVisible = true))
        LOGO -> template.copy(showLogo = true, logoLayout = template.logoLayout.copy(isVisible = true))
    }

    companion object {
        fun fromKey(key: String?): CardCanvasElement? = entries.firstOrNull { it.key == key }

        fun hiddenElementsOn(template: CardTemplate): List<CardCanvasElement> = entries.filter { element ->
            if (element == LOGO && template.logoImagePath.isNullOrBlank()) {
                false
            } else {
                !element.isEnabledOn(template)
            }
        }

        fun showAllOn(template: CardTemplate): CardTemplate = template.copy(
            showPrice = true,
            showNetworkName = true,
            showCredentials = true,
            showQrCode = true,
            showValidity = true,
            showSupportPhone = true,
            showCreationDate = true,
            showSerialNumber = true,
            showLogo = !template.logoImagePath.isNullOrBlank(),
            priceLayout = template.priceLayout.copy(isVisible = true),
            networkLayout = template.networkLayout.copy(isVisible = true),
            codeBoxLayout = template.codeBoxLayout.copy(isVisible = true),
            qrCodeLayout = template.qrCodeLayout.copy(isVisible = true),
            metaLayout = template.metaLayout.copy(isVisible = true),
            supportPhoneLayout = template.supportPhoneLayout.copy(isVisible = true),
            creationDateLayout = template.creationDateLayout.copy(isVisible = true),
            serialLayout = template.serialLayout.copy(isVisible = true),
            logoLayout = template.logoLayout.copy(isVisible = true)
        )
    }
}

/**
 * Output of magnetic snap computation during element drag.
 */
data class SnapGuideResult(
    val snappedXRatio: Float,
    val snappedYRatio: Float,
    val verticalGuideRatio: Float? = null,
    val horizontalGuideRatio: Float? = null
) {
    val didSnap: Boolean get() = verticalGuideRatio != null || horizontalGuideRatio != null
}

/**
 * Pure-Kotlin hit-testing and magnetic smart snap guide engine for the interactive Card Canvas.
 * Eliminates Tap-to-Teleport by strictly separating tap hit-testing from direct drag gestures.
 */
object CardCanvasSnapEngine {

    const val DEFAULT_SNAP_THRESHOLD = 0.018f
    private val STATIC_X_ANCHORS = floatArrayOf(0.08f, 0.50f, 0.92f)
    private val STATIC_Y_ANCHORS = floatArrayOf(0.10f, 0.50f, 0.90f)

    /**
     * Hit-tests normalized tap coordinates ([tapXRatio], [tapYRatio]) against visible card elements.
     * Returns the closest matching element (smallest area tie-breaker) or null if empty canvas was tapped.
     */
    fun hitTestElement(
        template: CardTemplate,
        tapXRatio: Float,
        tapYRatio: Float,
        hitSlopRatio: Float = 0.025f
    ): CardCanvasElement? {
        val visibleCandidates = CardCanvasElement.entries.filter { element ->
            if (!element.isEnabledOn(template)) return@filter false
            val layout = element.extractLayout(template)
            val halfW = (layout.widthRatio / 2f).coerceAtLeast(0.06f) + hitSlopRatio
            val halfH = (layout.heightRatio / 2f).coerceAtLeast(0.06f) + hitSlopRatio
            abs(tapXRatio - layout.xRatio) <= halfW && abs(tapYRatio - layout.yRatio) <= halfH
        }
        if (visibleCandidates.isEmpty()) return null
        return visibleCandidates.minByOrNull { element ->
            val layout = element.extractLayout(template)
            val distSq = (tapXRatio - layout.xRatio) * (tapXRatio - layout.xRatio) +
                (tapYRatio - layout.yRatio) * (tapYRatio - layout.yRatio)
            val area = layout.widthRatio * layout.heightRatio
            distSq + area * 0.15f
        }
    }

    /**
     * Computes magnetic snap guides against card center (0.5), safe margins, and visible sibling centers.
     */
    fun computeSnap(
        template: CardTemplate,
        draggingElement: CardCanvasElement,
        rawXRatio: Float,
        rawYRatio: Float,
        threshold: Float = DEFAULT_SNAP_THRESHOLD
    ): SnapGuideResult {
        val clampedX = rawXRatio.coerceIn(0.04f, 0.96f)
        val clampedY = rawYRatio.coerceIn(0.04f, 0.96f)

        val xAnchors = mutableListOf<Float>().apply {
            STATIC_X_ANCHORS.forEach { add(it) }
            CardCanvasElement.entries.forEach { sibling ->
                if (sibling != draggingElement && sibling.isEnabledOn(template)) {
                    add(sibling.extractLayout(template).xRatio)
                }
            }
        }
        val yAnchors = mutableListOf<Float>().apply {
            STATIC_Y_ANCHORS.forEach { add(it) }
            CardCanvasElement.entries.forEach { sibling ->
                if (sibling != draggingElement && sibling.isEnabledOn(template)) {
                    add(sibling.extractLayout(template).yRatio)
                }
            }
        }

        val bestXAnchor = xAnchors
            .map { anchor -> anchor to abs(clampedX - anchor) }
            .filter { (_, diff) -> diff <= threshold }
            .minByOrNull { (_, diff) -> diff }
            ?.first

        val bestYAnchor = yAnchors
            .map { anchor -> anchor to abs(clampedY - anchor) }
            .filter { (_, diff) -> diff <= threshold }
            .minByOrNull { (_, diff) -> diff }
            ?.first

        return SnapGuideResult(
            snappedXRatio = bestXAnchor ?: clampedX,
            snappedYRatio = bestYAnchor ?: clampedY,
            verticalGuideRatio = bestXAnchor,
            horizontalGuideRatio = bestYAnchor
        )
    }
}
