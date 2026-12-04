package com.example.domain.report

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ShadowPdfDocument
import com.example.core.ledger.AccountConstants
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.data.ledger.LedgerWriter
import com.example.data.local.AppDatabase
import com.example.data.local.entity.DocumentEntity
import com.example.data.local.entity.DocumentItemEntity
import com.example.data.local.entity.PartyEntity
import com.example.util.PdfDocumentGenerator
import com.example.util.WhatsAppDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileInputStream
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowPdfDocument::class])
class PartnerInKindAndPurchaseExportTest {

    private lateinit var db: AppDatabase
    private lateinit var ledgerWriter: LedgerWriter
    private lateinit var context: Context
    private val generatedFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.createInMemory(context)
        AppDatabase.installTriggers(db.openHelper.writableDatabase)
        AppDatabase.seedDefaultData(db.openHelper.writableDatabase)
        ledgerWriter = LedgerWriter(db, enableInvariantValidation = false)
    }

    @After
    fun tearDown() {
        generatedFiles.forEach { if (it.exists()) it.delete() }
        db.close()
    }

    private fun assertValidPdfFile(file: File) {
        assertTrue("PDF file should exist: ${file.absolutePath}", file.exists())
        assertTrue("PDF file should be non-empty", file.length() > 0)
        val header = ByteArray(5)
        FileInputStream(file).use { it.read(header) }
        assertEquals("%PDF-", String(header, Charsets.US_ASCII))
    }

    @Test
    fun partnerStatement_inKindForeignCurrencyContribution_populatesAssetDetailsAndPdfAndShareText() = runBlocking {
        val fiscalYear = 2026
        val partner = PartyEntity(
            id = "PARTNER_IN_KIND_1",
            name = "ماجد الشريك المؤسس",
            phone = "770123456",
            isPartner = true,
            equityPercentageBasisPoints = 5000
        )
        db.partyDao().insertParty(partner)

        val date1 = LocalDate.of(2026, 10, 11).toEpochDay()
        val sarRate = ExchangeRate(CurrencyCode.SAR, CurrencyCode.YER, 410_000_000L) // 410 YER/SAR
        // 3,500 SAR * 410 = 1,435,000 YER (143,500,000 minor)
        ledgerWriter.postInKindCapitalContribution(
            partnerPartyId = partner.id,
            assetName = "استار لينك مع التفعيل",
            fiscalYear = fiscalYear,
            dateEpochDay = date1,
            amountOrigMinor = 350_000L,
            currency = CurrencyCode.SAR,
            exchangeRate = sarRate,
            notes = "سند مساهمة عينية أول"
        )

        // Second contribution with long equipment list
        val longAssetsText = "رواتر 2011، صحون باور بيم مستخدم، صحن باوربيم جديد، انتينات ام فايف وام تو (4 وحدات)، لابتوب جديد، طابعة ابسون، صحن ام تو"
        ledgerWriter.postInKindCapitalContribution(
            partnerPartyId = partner.id,
            assetName = longAssetsText,
            fiscalYear = fiscalYear,
            dateEpochDay = date1,
            amountOrigMinor = 104_000_000L,
            currency = CurrencyCode.YER,
            exchangeRate = ExchangeRate.parity(CurrencyCode.YER),
            notes = "دفعة أجهزة ومعدات شبكة متكاملة"
        )

        val report = generatePartnerStatementReport(
            db = db,
            partnerPartyId = partner.id,
            fromEpochDay = LocalDate.of(2026, 1, 1).toEpochDay(),
            toEpochDay = LocalDate.of(2026, 12, 31).toEpochDay()
        )

        assertTrue("Reconciliation must pass", report.reconciliation.reconciled)
        assertEquals(2, report.lines.size)

        val line1 = report.lines[0]
        assertEquals(PartnerMotionType.IN_KIND_CONTRIBUTION, line1.motionType)
        assertEquals(AccountConstants.CAPITAL, line1.accountCode)
        assertEquals("SAR", line1.currency)
        assertEquals(350_000L, line1.amountOrigMinor)
        assertEquals(143_500_000L, line1.creditMinor)
        assertEquals(143_500_000L, line1.capitalRunningBalanceMinor)
        assertEquals(1, line1.assetDetails.size)
        assertEquals("استار لينك مع التفعيل", line1.assetDetails.first().name)
        assertEquals("سند مساهمة عينية أول", line1.docNotes)

        val line2 = report.lines[1]
        assertEquals(247_500_000L, line2.capitalRunningBalanceMinor)
        assertTrue(line2.description.contains("رواتر 2011"))
        assertEquals(1, line2.assetDetails.size)

        // Generate PDF for both foreign currency and long multi-line YER contributions
        val pdf1 = PdfDocumentGenerator.generatePartnerContributionPdf(
            context = context,
            partnerName = partner.name,
            line = line1,
            organizationName = "شبكة الاختبار"
        ).also { generatedFiles.add(it) }
        assertValidPdfFile(pdf1)

        val pdf2 = PdfDocumentGenerator.generatePartnerContributionPdf(
            context = context,
            partnerName = partner.name,
            line = line2,
            organizationName = "شبكة الاختبار"
        ).also { generatedFiles.add(it) }
        assertValidPdfFile(pdf2)

        // Formatted text share message validation
        val shareText1 = WhatsAppDispatcher.buildPartnerContributionShareMessage(
            partnerName = partner.name,
            line = line1,
            networkName = "شبكة الاختبار",
            supportPhone = "770000111"
        )
        assertNotNull(shareText1)
        assertTrue(shareText1.contains("#${line1.docNumber}"))
        assertTrue(shareText1.contains("2026/10/11"))
        assertTrue(shareText1.contains(partner.name))
        assertTrue(shareText1.contains("3101"))
        assertTrue(shareText1.contains("استار لينك مع التفعيل"))
        assertTrue(shareText1.contains("3,500.00"))
        assertTrue(shareText1.contains("410"))
        assertTrue(shareText1.contains("1,435,000.00"))
        assertTrue(shareText1.contains("شبكة الاختبار"))
        assertTrue(shareText1.contains("770000111"))

        val shareText2 = WhatsAppDispatcher.buildPartnerContributionShareMessage(
            partnerName = partner.name,
            line = line2,
            networkName = "شبكة الاختبار"
        )
        assertTrue(shareText2.contains("2,475,000.00"))
        assertFalse("YER contribution text should not show exchange rate line", shareText2.contains("سعر الصرف:"))
    }

    @Test
    fun purchaseInvoice_pdfAndShareText_includesItemsForeignCurrencyAndVoidedState() {
        val vendor = PartyEntity(
            id = "VEND_1",
            name = "شركة القمة للشبكات",
            phone = "777555444",
            isVendor = true
        )
        val invoice = DocumentEntity(
            id = "doc_pur_1",
            type = "PURCHASE_INVOICE",
            docNumber = 12L,
            fiscalYear = 2026,
            dateEpochDay = LocalDate.of(2026, 11, 20).toEpochDay(),
            partyId = vendor.id,
            currency = "USD",
            exchangeRateMicros = 530_000_000L,
            totalMinor = 150_000L, // $1,500.00
            totalBaseMinor = 79_500_000L, // 795,000 YER
            status = "POSTED",
            notes = "توريد أجهزة برج السبعين"
        )
        val items = listOf(
            DocumentItemEntity(
                id = "pi_1",
                docId = invoice.id,
                itemIndex = 0,
                description = "MikroTik CCR2004",
                accountCode = AccountConstants.FIXED_ASSETS_NETWORK,
                quantity = 2,
                unitPriceMinor = 50_000L,
                totalMinor = 100_000L,
                isAsset = true
            ),
            DocumentItemEntity(
                id = "pi_2",
                docId = invoice.id,
                itemIndex = 1,
                description = "كابل Cat6 خارجي 305 متر",
                accountCode = AccountConstants.MAINTENANCE_SPARES,
                quantity = 5,
                unitPriceMinor = 10_000L,
                totalMinor = 50_000L,
                isAsset = false
            )
        )

        val pdfActive = PdfDocumentGenerator.generatePurchaseInvoicePdf(
            context = context,
            invoice = invoice,
            items = items,
            vendor = vendor,
            organizationName = "شبكة الاختبار",
            organizationContact = "770000111"
        ).also { generatedFiles.add(it) }
        assertValidPdfFile(pdfActive)

        val shareMsgActive = WhatsAppDispatcher.buildPurchaseInvoiceShareMessage(
            invoice = invoice,
            items = items,
            vendorName = vendor.name,
            networkName = "شبكة الاختبار",
            supportPhone = "770000111"
        )
        assertTrue(shareMsgActive.contains("#PUR-2026-0012"))
        assertTrue(shareMsgActive.contains(vendor.name))
        assertTrue(shareMsgActive.contains("2026/11/20"))
        assertTrue(shareMsgActive.contains("MikroTik CCR2004"))
        assertTrue(shareMsgActive.contains("[أصل ثابت 1501]"))
        assertTrue(shareMsgActive.contains("كابل Cat6 خارجي 305 متر"))
        assertTrue(shareMsgActive.contains("1,500.00"))
        assertTrue(shareMsgActive.contains("530"))
        assertTrue(shareMsgActive.contains("795,000.00"))
        assertTrue(shareMsgActive.contains("توريد أجهزة برج السبعين"))
        assertFalse(shareMsgActive.contains("VOIDED"))

        // Multi-page pagination check + Voided invoice check
        val manyItems = (1..25).map { idx ->
            DocumentItemEntity(
                id = "pi_many_$idx",
                docId = "doc_pur_void",
                itemIndex = idx - 1,
                description = "معدة شبكة رقم $idx بمواصفات قياسية طويلة للتأكد من التفاف الأسطر",
                accountCode = if (idx % 2 == 0) AccountConstants.FIXED_ASSETS_NETWORK else AccountConstants.MAINTENANCE_SPARES,
                quantity = 1,
                unitPriceMinor = 6_000L,
                totalMinor = 6_000L,
                isAsset = idx % 2 == 0
            )
        }
        val voidedInvoice = invoice.copy(id = "doc_pur_void", docNumber = 13L, status = "VOIDED")
        val pdfVoidedMultiPage = PdfDocumentGenerator.generatePurchaseInvoicePdf(
            context = context,
            invoice = voidedInvoice,
            items = manyItems,
            vendor = vendor
        ).also { generatedFiles.add(it) }
        assertValidPdfFile(pdfVoidedMultiPage)

        val shareMsgVoided = WhatsAppDispatcher.buildPurchaseInvoiceShareMessage(
            invoice = voidedInvoice,
            items = items,
            vendorName = vendor.name
        )
        assertTrue(shareMsgVoided.contains("VOIDED"))
        assertTrue(shareMsgVoided.contains("#PUR-2026-0013"))
    }
}
