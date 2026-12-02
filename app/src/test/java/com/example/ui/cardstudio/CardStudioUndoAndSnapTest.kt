package com.example.ui.cardstudio

import com.example.data.card.CardTemplate
import com.example.data.card.ElementLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardStudioUndoAndSnapTest {

    @Test
    fun undoStack_enforcesMax30StepsAndSupportsUndoRedo() {
        val stack = CardStudioUndoStack(maxSteps = 30)
        var current = CardTemplate(id = "tpl-1", name = "Step 0")

        // Push 35 distinct changes — only the most recent 30 previous states must remain
        for (i in 1..35) {
            stack.recordBeforeChange(current)
            current = current.copy(name = "Step $i")
        }

        assertEquals(30, stack.undoSize)
        assertTrue(stack.canUndo)
        assertFalse(stack.canRedo)

        val undone1 = stack.undo(current)
        assertNotNull(undone1)
        assertEquals("Step 34", undone1!!.name)
        assertTrue(stack.canRedo)
        assertEquals(1, stack.redoSize)

        val redone1 = stack.redo(undone1)
        assertNotNull(redone1)
        assertEquals("Step 35", redone1!!.name)
        assertFalse(stack.canRedo)

        // New edit after undo must clear the redo branch
        val undone2 = stack.undo(redone1)!!
        stack.recordBeforeChange(undone2)
        assertFalse(stack.canRedo)
        assertEquals(0, stack.redoSize)
    }

    @Test
    fun hitTestElement_selectsVisibleElementAndReturnsNullOnEmptyCanvas() {
        val template = CardTemplate(
            id = "tpl-hit",
            showCredentials = true,
            showQrCode = true,
            showPrice = false,
            showNetworkName = false,
            showValidity = false,
            showSupportPhone = false,
            showCreationDate = false,
            showSerialNumber = false,
            showLogo = false,
            codeBoxLayout = ElementLayout(xRatio = 0.65f, yRatio = 0.55f, widthRatio = 0.40f, heightRatio = 0.22f),
            qrCodeLayout = ElementLayout(xRatio = 0.16f, yRatio = 0.55f, widthRatio = 0.18f, heightRatio = 0.34f)
        )

        val hitCode = CardCanvasSnapEngine.hitTestElement(template, 0.65f, 0.55f)
        assertEquals(CardCanvasElement.CODE_BOX, hitCode)

        val hitQr = CardCanvasSnapEngine.hitTestElement(template, 0.16f, 0.55f)
        assertEquals(CardCanvasElement.QR, hitQr)

        // Empty top-right corner must return null (no tap-to-teleport)
        val hitEmpty = CardCanvasSnapEngine.hitTestElement(template, 0.95f, 0.05f)
        assertNull(hitEmpty)
    }

    @Test
    fun computeSnap_magneticallyAlignsToCenterAndVisibleSibling() {
        val template = CardTemplate(
            id = "tpl-snap",
            showPrice = true,
            showNetworkName = true,
            showCredentials = true,
            priceLayout = ElementLayout(xRatio = 0.22f, yRatio = 0.14f, widthRatio = 0.20f, heightRatio = 0.14f),
            networkLayout = ElementLayout(xRatio = 0.72f, yRatio = 0.14f, widthRatio = 0.36f, heightRatio = 0.14f)
        )

        // Near card center (0.50, 0.50) within threshold 0.018 -> snaps cleanly to 0.50
        val centerSnap = CardCanvasSnapEngine.computeSnap(
            template = template,
            draggingElement = CardCanvasElement.CODE_BOX,
            rawXRatio = 0.509f,
            rawYRatio = 0.491f
        )
        assertTrue(centerSnap.didSnap)
        assertEquals(0.50f, centerSnap.snappedXRatio, 0.0001f)
        assertEquals(0.50f, centerSnap.snappedYRatio, 0.0001f)
        assertEquals(0.50f, centerSnap.verticalGuideRatio)
        assertEquals(0.50f, centerSnap.horizontalGuideRatio)

        // Near sibling `price` X=0.22 and Y=0.14 -> snaps to sibling alignment guides
        val siblingSnap = CardCanvasSnapEngine.computeSnap(
            template = template,
            draggingElement = CardCanvasElement.CODE_BOX,
            rawXRatio = 0.229f,
            rawYRatio = 0.147f
        )
        assertTrue(siblingSnap.didSnap)
        assertEquals(0.22f, siblingSnap.snappedXRatio, 0.0001f)
        assertEquals(0.14f, siblingSnap.snappedYRatio, 0.0001f)
    }

    @Test
    fun hideAndRestoreElements_restoresCodeBoxDateAndAllElementsCleanly() {
        val base = CardTemplate(id = "tpl-vis")
        assertTrue(CardCanvasElement.hiddenElementsOn(base).isEmpty())

        val hiddenCodeAndDate = CardCanvasElement.DATE.hideOn(
            CardCanvasElement.CODE_BOX.hideOn(base)
        )
        val hiddenList = CardCanvasElement.hiddenElementsOn(hiddenCodeAndDate)
        assertTrue(hiddenList.contains(CardCanvasElement.CODE_BOX))
        assertTrue(hiddenList.contains(CardCanvasElement.DATE))
        assertFalse(CardCanvasElement.CODE_BOX.isEnabledOn(hiddenCodeAndDate))

        val restoredCode = CardCanvasElement.CODE_BOX.showOn(hiddenCodeAndDate)
        assertTrue(CardCanvasElement.CODE_BOX.isEnabledOn(restoredCode))
        assertFalse(CardCanvasElement.DATE.isEnabledOn(restoredCode))

        val restoredAll = CardCanvasElement.showAllOn(hiddenCodeAndDate)
        assertTrue(CardCanvasElement.hiddenElementsOn(restoredAll).isEmpty())
        assertTrue(CardCanvasElement.CODE_BOX.isEnabledOn(restoredAll))
        assertTrue(CardCanvasElement.DATE.isEnabledOn(restoredAll))
    }

    @Test
    fun codeBoxStyles_exposesAll10ReadyDesignsAndCustomSpacingColors() {
        assertEquals(10, com.example.data.card.CodeBoxStyle.entries.size)
        val custom = CardTemplate(
            codeBoxStyle = com.example.data.card.CodeBoxStyle.DOUBLE_FRAME,
            codeDigitSpacingEm = 0.28f,
            codeBoxBgColorHex = 0xFFFFFFFF,
            codeBoxBorderColorHex = 0xFFEAB308,
            backgroundFitFullImage = true
        )
        assertEquals(0.28f, custom.codeDigitSpacingEm, 0.0001f)
        assertEquals(0xFFFFFFFFL, custom.codeBoxBgColorHex)
        assertEquals(0xFFEAB308L, custom.codeBoxBorderColorHex)
        assertTrue(custom.backgroundFitFullImage)
    }
}
