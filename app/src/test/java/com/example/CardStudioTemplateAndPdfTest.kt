package com.example

import android.app.Application
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.example.data.card.CardBatch
import com.example.data.card.CardStudioRepository
import com.example.data.card.CardTemplate
import com.example.data.card.CardThemePreset
import com.example.data.card.GeneratedCard
import com.example.data.card.PasswordPattern
import com.example.data.card.PrintPageFormat
import com.example.ui.cardstudio.CardStudioViewModel
import com.example.util.CardPdfDocumentGenerator
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [ShadowPdfDocument::class])
class CardStudioTemplateAndPdfTest {

    private lateinit var app: Application
    private lateinit var repository: CardStudioRepository

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        repository = CardStudioRepository.getInstance(app)
        repository.resetForNewTenant()
    }

    @Test
    fun duplicateTemplateIsolatedCopiesAssetsAndProtectsOriginalOnDelete() = runBlocking {
        val assetDir = File(app.filesDir, "card_templates").apply { mkdirs() }
        val origId = "tpl_orig_1000"
        val origBg = File(assetDir, "template_${origId}_bg.webp").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val origLogo = File(assetDir, "template_${origId}_logo.webp").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }

        val original = CardTemplate(
            id = origId,
            name = "قالب كرت 1000",
            targetPackageProfile = "pkg_1000",
            targetPackageName = "باقة 1000",
            priceText = "1000 ر.ي",
            quotaText = "5 جيجا",
            validityText = "15 يوم",
            customBackgroundImagePath = origBg.absolutePath,
            logoImagePath = origLogo.absolutePath,
            showLogo = true
        )
        repository.saveTemplate(original, syncToCloud = false)

        val clone = repository.duplicateTemplateIsolated(original, syncToCloud = false)

        assertNotEquals(original.id, clone.id)
        assertNotEquals(original.customBackgroundImagePath, clone.customBackgroundImagePath)
        assertNotEquals(original.logoImagePath, clone.logoImagePath)

        val cloneBg = File(clone.customBackgroundImagePath!!)
        val cloneLogo = File(clone.logoImagePath!!)
        assertTrue(cloneBg.exists())
        assertTrue(cloneLogo.exists())
        assertTrue(cloneBg.readBytes().contentEquals(origBg.readBytes()))

        // Deleting clone must leave original assets untouched
        repository.deleteTemplate(clone.id, syncToCloud = false)
        assertFalse(cloneBg.exists())
        assertFalse(cloneLogo.exists())
        assertTrue(origBg.exists())
        assertTrue(origLogo.exists())
    }

    @Test
    fun viewModelCreateCloneEditAndPackageReassignStayIsolated() = runBlocking {
        val vm = CardStudioViewModel(app)
        delay(100)

        vm.createNewTemplate(
            name = "قالب فئة 1000",
            priceText = "1000 ر.ي",
            quotaText = "5 جيجا",
            validityText = "15 يوم",
            networkName = "شبكة التجربة",
            supportPhone = "770000123",
            profile = "prof_1000",
            targetPackageName = "باقة 1000",
            themePreset = CardThemePreset.ROYAL_GOLD
        )
        delay(150)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        val createdOriginal = repository.getTemplatesSync().first { it.name == "قالب فئة 1000" }
        vm.selectTemplate(createdOriginal)
        vm.applyThemePreset(CardThemePreset.CYBER_NEON)
        assertTrue(vm.uiState.value.canUndo)

        // Clone the original template
        vm.duplicateTemplate(createdOriginal)
        delay(150)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        val clonedState = vm.uiState.value.editingTemplate
        assertNotEquals(createdOriginal.id, clonedState.id)
        assertFalse("Undo stack must be cleared on clone", vm.uiState.value.canUndo)

        // Undoing after cloning must never revert editingTemplate.id back to createdOriginal.id
        vm.undoTemplateEdit()
        assertEquals(clonedState.id, vm.uiState.value.editingTemplate.id)

        // Convert cloned template to a completely different package & metadata
        vm.updateTemplateMetadata(
            templateId = clonedState.id,
            name = "قالب فئة 200",
            priceText = "200 ر.ي",
            quotaText = "1 جيجا",
            validityText = "3 أيام",
            networkName = "شبكة التجربة",
            supportPhone = "770000123",
            profile = "prof_200",
            targetPackageName = "باقة 200"
        )
        delay(150)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        val allTemplates = repository.getTemplatesSync()
        val reloadedOriginal = allTemplates.first { it.id == createdOriginal.id }
        val reloadedClone = allTemplates.first { it.id == clonedState.id }

        assertEquals("قالب فئة 1000", reloadedOriginal.name)
        assertEquals("1000 ر.ي", reloadedOriginal.priceText)
        assertEquals("باقة 1000", reloadedOriginal.targetPackageName)
        assertEquals("prof_1000", reloadedOriginal.targetPackageProfile)

        assertEquals("قالب فئة 200", reloadedClone.name)
        assertEquals("200 ر.ي", reloadedClone.priceText)
        assertEquals("باقة 200", reloadedClone.targetPackageName)
        assertEquals("prof_200", reloadedClone.targetPackageProfile)
    }

    @Test
    fun batchPdfExportsThroughFileProviderAndSavesToUri() {
        val template = CardTemplate(
            id = "tpl_pdf_test",
            name = "قالب طباعة PDF",
            networkName = "شبكة الاختبار",
            priceText = "500 ر.ي",
            quotaText = "2 جيجا",
            validityText = "7 أيام",
            supportPhone = "771112233",
            targetPackageProfile = "prof_500"
        )
        val cards = (1..24).map { idx ->
            val code = String.format("%08d", 81000000 + idx)
            GeneratedCard(
                serialNumber = String.format("%06d", idx),
                username = code,
                password = code,
                priceText = template.priceText,
                quotaText = template.quotaText,
                validityText = template.validityText,
                networkName = template.networkName,
                supportPhone = template.supportPhone,
                loginUrlWithCredentials = "http://hotspot.local/login?username=$code",
                batchId = "batch_pdf_test"
            )
        }
        val batch = CardBatch(
            id = "batch_pdf_test",
            batchNumber = 12L,
            batchTitle = "باقة 500",
            templateId = template.id,
            templateSnapshot = template,
            profileName = "prof_500",
            cardCount = cards.size,
            prefix = "",
            usernameLength = 8,
            passwordPattern = PasswordPattern.SAME_AS_USERNAME,
            cards = cards
        )

        val result = CardPdfDocumentGenerator.generateBatchPdfParts(
            context = app,
            batch = batch,
            pageFormat = PrintPageFormat.A4_GRID_24
        )
        assertTrue(result.primaryFile.exists())
        assertTrue(result.primaryFile.length() > 0L)

        // Verify FileProvider resolves cards_pdf/ path cleanly without IllegalArgumentException
        val shareUri = FileProvider.getUriForFile(
            app,
            "${app.packageName}.fileprovider",
            result.primaryFile
        )
        assertNotNull(shareUri)

        // Verify direct Save PDF to destination URI
        val savedDest = File(app.cacheDir, "saved_cards_export_test.pdf").apply { delete() }
        val saveResult = CardPdfDocumentGenerator.savePdfToUri(
            context = app,
            sourceFile = result.primaryFile,
            destUri = Uri.fromFile(savedDest)
        )
        assertTrue(saveResult.isSuccess)
        assertTrue(savedDest.exists())
        assertTrue(savedDest.length() > 0L)
    }
}
