package com.example

import com.example.data.auth.AppUserRole
import com.example.data.auth.PosPortalDocumentDto
import com.example.data.auth.PosPortalPackageDto
import com.example.data.auth.PosPortalSnapshot
import com.example.data.auth.PosPortalSnapshotPackager
import com.example.data.auth.PosPortalStatementLineDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class PosPortalSnapshotSyncTest {

    private fun buildSyntheticHistory(
        lineCount: Int = 250,
        docCount: Int = 170
    ): Pair<List<PosPortalStatementLineDto>, List<PosPortalDocumentDto>> {
        val lines = mutableListOf<PosPortalStatementLineDto>()
        var running = 0L
        for (i in 1..lineCount) {
            val isInvoice = i % 3 != 0
            val debit = if (isInvoice) 10_000L else 0L
            val credit = if (!isInvoice) 5_000L else 0L
            running += debit - credit
            lines.add(
                PosPortalStatementLineDto(
                    entryId = "ENT-$i",
                    docId = "DOC-$i",
                    entryDateEpochDay = 20_000L + i,
                    docType = if (isInvoice) "SALES_INVOICE" else "RECEIPT_VOUCHER",
                    docNumber = i.toLong(),
                    memo = if (isInvoice) "فاتورة مبيعات #$i" else "سند قبض #$i",
                    baseDebitMinor = debit,
                    baseCreditMinor = credit,
                    origMinor = if (isInvoice) debit else credit,
                    currency = "YER",
                    runningBalanceMinor = running
                )
            )
        }

        // Documents are sorted newest-first
        val docs = (docCount downTo 1).map { i ->
            PosPortalDocumentDto(
                docId = "DOC-$i",
                docType = if (i % 3 != 0) "SALES_INVOICE" else "RECEIPT_VOUCHER",
                docNumber = i.toLong(),
                docDateEpochDay = 20_000L + i,
                currency = "YER",
                totalOrigMinor = if (i % 3 != 0) 10_000L else 5_000L,
                totalBaseMinor = if (i % 3 != 0) 10_000L else 5_000L,
                status = "POSTED",
                memo = "مستند #$i"
            )
        }
        return lines to docs
    }

    @Test
    fun packageFullHistory_paginates250LinesAnd170DocsWithExactBroughtForwardBalance() {
        val (allLines, allDocs) = buildSyntheticHistory(lineCount = 250, docCount = 170)
        val totalDebit = allLines.sumOf { it.baseDebitMinor }
        val totalCredit = allLines.sumOf { it.baseCreditMinor }
        val closing = allLines.last().runningBalanceMinor

        val packaged = PosPortalSnapshotPackager.packageFullHistory(
            networkId = "NET_1",
            networkName = "شبكة النور",
            partyId = "PARTY_POS_1",
            partyName = "بقالة السلام",
            ownerUid = "owner_uid_1",
            publisherRole = AppUserRole.NETWORK_OWNER,
            baseOpeningBalanceMinor = 0L,
            closingBalanceMinor = closing,
            totalDebitMinor = totalDebit,
            totalCreditMinor = totalCredit,
            allStatementLinesChronological = allLines,
            allDocumentsNewestFirst = allDocs,
            packages = listOf(PosPortalPackageDto("PKG_1", "كرت 200", 200_00L))
        )

        // Active window: latest 100 lines, latest 80 docs, 2 archive pages
        assertEquals(100, packaged.latest.statementLines.size)
        assertEquals(80, packaged.latest.documents.size)
        assertEquals(250, packaged.latest.totalStatementLinesCount)
        assertEquals(170, packaged.latest.totalDocumentsCount)
        assertEquals(2, packaged.latest.archivePageCount)
        assertEquals(2, packaged.archivePages.size)
        assertTrue(packaged.latest.hasMoreArchivePages)
        assertEquals(2, packaged.latest.remainingArchivePages)

        // Brought-forward opening balance of latest window must equal runningBalance of line #150 (index 149)
        assertEquals(allLines[149].runningBalanceMinor, packaged.latest.openingBalanceMinor)

        // Verify accounting equation on active window
        val activeDebit = packaged.latest.statementLines.sumOf { it.baseDebitMinor }
        val activeCredit = packaged.latest.statementLines.sumOf { it.baseCreditMinor }
        assertEquals(
            closing,
            packaged.latest.openingBalanceMinor + activeDebit - activeCredit
        )

        // Merge archive_p1 then archive_p2 and verify 100% full history reconstruction
        val afterPage1 = packaged.latest.mergeArchivePage(packaged.archivePages[0])
        assertEquals(200, afterPage1.statementLines.size)
        assertEquals(160, afterPage1.documents.size)
        assertEquals(1, afterPage1.loadedArchivePages)
        assertEquals(1, afterPage1.remainingArchivePages)
        assertEquals(allLines[49].runningBalanceMinor, afterPage1.openingBalanceMinor)

        val afterPage2 = afterPage1.mergeArchivePage(packaged.archivePages[1])
        assertEquals(250, afterPage2.statementLines.size)
        assertEquals(170, afterPage2.documents.size)
        assertEquals(2, afterPage2.loadedArchivePages)
        assertFalse(afterPage2.hasMoreArchivePages)
        assertEquals(0L, afterPage2.openingBalanceMinor)
        assertEquals("ENT-1", afterPage2.statementLines.first().entryId)
        assertEquals("ENT-250", afterPage2.statementLines.last().entryId)
        assertEquals("DOC-170", afterPage2.documents.first().docId)
        assertEquals("DOC-1", afterPage2.documents.last().docId)

        // Full ledger accounting continuity
        val fullDebit = afterPage2.statementLines.sumOf { it.baseDebitMinor }
        val fullCredit = afterPage2.statementLines.sumOf { it.baseCreditMinor }
        assertEquals(closing, afterPage2.openingBalanceMinor + fullDebit - fullCredit)
    }

    @Test
    fun ownerHistoryGuard_blocksAgentFromOverwritingOwnerOrFullerSnapshot() {
        val ownerSnapshot = PosPortalSnapshot(
            networkId = "NET_1",
            networkName = "شبكة النور",
            partyId = "PARTY_1",
            partyName = "بقالة السلام",
            totalStatementLinesCount = 250,
            totalDocumentsCount = 170,
            publishedByRole = AppUserRole.NETWORK_OWNER.name
        )
        val agentPartialSnapshot = PosPortalSnapshot(
            networkId = "NET_1",
            networkName = "شبكة النور",
            partyId = "PARTY_1",
            partyName = "بقالة السلام",
            totalStatementLinesCount = 12,
            totalDocumentsCount = 10,
            publishedByRole = AppUserRole.DISTRIBUTOR_AGENT.name
        )

        // Agent must NEVER overwrite Owner-authored snapshot
        assertFalse(
            PosPortalSnapshotPackager.shouldAllowOverwrite(
                existingCloud = ownerSnapshot,
                incoming = agentPartialSnapshot,
                publisherRole = AppUserRole.DISTRIBUTOR_AGENT
            )
        )

        // Agent must NEVER overwrite a fuller Agent snapshot with fewer lines/docs
        val fullerAgentSnapshot = ownerSnapshot.copy(publishedByRole = AppUserRole.DISTRIBUTOR_AGENT.name)
        assertFalse(
            PosPortalSnapshotPackager.shouldAllowOverwrite(
                existingCloud = fullerAgentSnapshot,
                incoming = agentPartialSnapshot,
                publisherRole = AppUserRole.DISTRIBUTOR_AGENT
            )
        )

        // Agent IS allowed when no cloud snapshot exists yet
        assertTrue(
            PosPortalSnapshotPackager.shouldAllowOverwrite(
                existingCloud = null,
                incoming = agentPartialSnapshot,
                publisherRole = AppUserRole.DISTRIBUTOR_AGENT
            )
        )

        // Owner is ALWAYS allowed to publish authoritative full history
        assertTrue(
            PosPortalSnapshotPackager.shouldAllowOverwrite(
                existingCloud = fullerAgentSnapshot,
                incoming = ownerSnapshot,
                publisherRole = AppUserRole.NETWORK_OWNER
            )
        )
    }

    @Test
    fun offlineCacheJsonRoundTrip_preservesSnapshotMetadataAndArchiveState() {
        val (allLines, allDocs) = buildSyntheticHistory(lineCount = 120, docCount = 95)
        val packaged = PosPortalSnapshotPackager.packageFullHistory(
            networkId = "NET_CACHE",
            networkName = "شبكة الكاش",
            partyId = "PARTY_CACHE",
            partyName = "نقطة بيع 1",
            ownerUid = "owner_1",
            closingBalanceMinor = allLines.last().runningBalanceMinor,
            totalDebitMinor = allLines.sumOf { it.baseDebitMinor },
            totalCreditMinor = allLines.sumOf { it.baseCreditMinor },
            allStatementLinesChronological = allLines,
            allDocumentsNewestFirst = allDocs,
            packages = listOf(PosPortalPackageDto("PKG_500", "كرت 500", 500_00L, "YER", 24))
        )

        val merged = packaged.latest.mergeArchivePage(packaged.archivePages[0])
        val json = merged.toJson()
        val restored = PosPortalSnapshot.fromJson(json)

        assertNotNull(restored)
        assertEquals(merged.networkId, restored!!.networkId)
        assertEquals(merged.partyId, restored.partyId)
        assertEquals(merged.openingBalanceMinor, restored.openingBalanceMinor)
        assertEquals(merged.closingBalanceMinor, restored.closingBalanceMinor)
        assertEquals(merged.totalStatementLinesCount, restored.totalStatementLinesCount)
        assertEquals(merged.totalDocumentsCount, restored.totalDocumentsCount)
        assertEquals(merged.archivePageCount, restored.archivePageCount)
        assertEquals(merged.loadedArchivePages, restored.loadedArchivePages)
        assertEquals(merged.publishedByRole, restored.publishedByRole)
        assertEquals(merged.statementLines.size, restored.statementLines.size)
        assertEquals(merged.documents.size, restored.documents.size)
        assertEquals(1, restored.packages.size)
        assertEquals("كرت 500", restored.packages.first().name)
    }

    @Test
    fun dateRangeFiltering_computesExactPeriodOpeningDebitCreditAndClosing() {
        val (allLines, allDocs) = buildSyntheticHistory(lineCount = 30, docCount = 30)
        val packaged = PosPortalSnapshotPackager.packageFullHistory(
            networkId = "NET_FILTER",
            networkName = "شبكة الفلتر",
            partyId = "PARTY_FILTER",
            partyName = "بقالة الفلتر",
            closingBalanceMinor = allLines.last().runningBalanceMinor,
            totalDebitMinor = allLines.sumOf { it.baseDebitMinor },
            totalCreditMinor = allLines.sumOf { it.baseCreditMinor },
            allStatementLinesChronological = allLines,
            allDocumentsNewestFirst = allDocs,
            packages = emptyList()
        )

        // Filter lines 11..20 (epoch days 20011..20020)
        val startDay = 20_011L
        val endDay = 20_020L
        val report = packaged.latest.toStatementOfAccountReport(
            startDateEpochDay = startDay,
            endDateEpochDay = endDay
        )

        assertEquals(10, report.items.size)
        assertEquals(allLines[9].runningBalanceMinor, report.openingBalanceMinor)
        assertEquals(allLines[19].runningBalanceMinor, report.closingBalanceMinor)
        assertEquals(
            report.closingBalanceMinor,
            report.openingBalanceMinor + report.totalDebitMinor - report.totalCreditMinor
        )
    }

    @Test
    fun firestoreRules_containPortalSnapshotOwnerHistoryGuard() {
        val candidates = listOf(File("firestore.rules"), File("../firestore.rules"))
        val rulesFile = candidates.firstOrNull { it.exists() }
        assertNotNull("firestore.rules should exist", rulesFile)
        val content = rulesFile!!.readText()

        assertTrue(
            "portal_snapshot rule must exist",
            content.contains("match /networks/{networkId}/parties/{partyId}/portal_snapshot/{docId}")
        )
        assertTrue(
            "portal_snapshot update rule must prevent Agent from overwriting Owner-authored snapshot",
            content.contains("resource.data.get('publishedByRole', '') != 'NETWORK_OWNER'")
        )
    }
}
