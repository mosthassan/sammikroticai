package com.example.data.sync

import android.content.Context
import com.example.core.ledger.AccountConstants
import com.example.core.model.CurrencyCode
import com.example.data.auth.AppUserRole
import com.example.data.auth.PosPortalDocumentDto
import com.example.data.auth.PosPortalDocumentItemDto
import com.example.data.auth.PosPortalPackageDto
import com.example.data.auth.PosPortalSnapshotPackager
import com.example.data.auth.PosPortalStatementLineDto
import com.example.data.local.AppDatabase
import com.example.data.network.NetworkRepository
import com.example.domain.usecase.StatementOfAccountUseCase

/**
 * Shared publisher for POS transparency portal snapshots (`portal_snapshot/latest` + `archive_p*`),
 * allowing both foreground ViewModels and background [CloudAutoBackupWorker] to drain
 * offline-queued POS snapshot updates without code duplication.
 */
object PosPortalSnapshotPublisher {

    suspend fun buildAndPublishPackagedSnapshotSync(
        db: AppDatabase,
        statementOfAccountUseCase: StatementOfAccountUseCase,
        syncManager: FirestoreSyncManager,
        partyId: String,
        netId: String,
        netName: String,
        publisherRole: AppUserRole
    ): Result<Unit> {
        val party = db.partyDao().getPartyById(partyId)
            ?: return Result.failure(IllegalArgumentException("لم يتم العثور على نقطة البيع"))
        val statement = statementOfAccountUseCase.generateStatement(
            partyId = partyId,
            controlAccountCode = AccountConstants.ACCOUNTS_RECEIVABLE,
            startDateEpochDay = null,
            endDateEpochDay = null
        )
        val docs = db.documentDao().getDocumentsByPartySync(partyId)
        val docIds = docs.map { it.id }
        val itemsByDocId = if (docIds.isNotEmpty()) {
            db.documentDao().getItemsForDocuments(docIds).groupBy { it.docId }
        } else {
            emptyMap()
        }
        val treasuriesById = db.treasuryDao().getAllTreasuriesSync().associateBy { it.id }
        val activeAllocations = db.allocationDao().getAllActiveAllocationsSync()
        val allocsByInvoiceId = activeAllocations.groupBy { it.invoiceDocId }
        val allocsByPaymentId = activeAllocations.groupBy { it.paymentDocId }
        val docNumberById = docs.associate { it.id to it.docNumber }
        val pkgs = db.cardPackageDao().getAllPackagesSync().filter { it.isActive }

        val allLinesChronological = statement.items.map { item ->
            PosPortalStatementLineDto(
                entryId = item.entryId,
                docId = item.docId,
                entryDateEpochDay = item.entryDateEpochDay,
                docType = item.docType,
                docNumber = item.docNumber,
                memo = item.memo,
                baseDebitMinor = item.baseDebitMinor,
                baseCreditMinor = item.baseCreditMinor,
                origMinor = item.origMinor,
                currency = item.currency,
                runningBalanceMinor = item.runningBalanceMinor
            )
        }
        val allDocsNewestFirst = docs.sortedByDescending { it.createdAt }.map { doc ->
            val entries = db.journalDao().getEntriesForDocument(doc.id)
            val normalEntry = entries.firstOrNull { it.type == "NORMAL" } ?: entries.firstOrNull()
            val entryLines = normalEntry?.let { db.journalDao().getLinesForEntry(it.id) }.orEmpty()
            val treasuryLine = entryLines.firstOrNull {
                !it.treasuryId.isNullOrBlank() && it.accountCode in setOf("1101", "1102")
            } ?: entryLines.firstOrNull { !it.treasuryId.isNullOrBlank() }
            val treasuryName = treasuryLine?.treasuryId
                ?.let { treasuriesById[it]?.name }
                ?.takeIf { it.isNotBlank() }
                .orEmpty()
            val settledBaseMinor = when (doc.type) {
                "SALES_INVOICE" -> (allocsByInvoiceId[doc.id]?.sumOf { it.allocatedBaseMinor } ?: 0L)
                    .coerceAtMost(doc.totalBaseMinor)
                "RECEIPT_VOUCHER" -> doc.totalBaseMinor
                else -> 0L
            }
            val allocationNote = when (doc.type) {
                "RECEIPT_VOUCHER" -> {
                    val invNums = allocsByPaymentId[doc.id].orEmpty()
                        .mapNotNull { docNumberById[it.invoiceDocId] }
                        .distinct()
                    if (invNums.isNotEmpty()) {
                        "تخصيص سداد لفاتورة: " + invNums.joinToString("، ") { "#$it" }
                    } else {
                        ""
                    }
                }
                else -> ""
            }
            val docItems = itemsByDocId[doc.id].orEmpty().map { item ->
                PosPortalDocumentItemDto(
                    description = item.description.ifBlank { "كروت إنترنت" },
                    quantity = item.quantity,
                    unitPriceMinor = item.unitPriceMinor,
                    totalMinor = item.totalMinor
                )
            }
            PosPortalDocumentDto(
                docId = doc.id,
                docType = doc.type,
                docNumber = doc.docNumber,
                docDateEpochDay = doc.dateEpochDay,
                currency = doc.currency,
                totalOrigMinor = doc.totalMinor,
                totalBaseMinor = doc.totalBaseMinor,
                status = doc.status,
                memo = doc.notes.ifBlank { normalEntry?.memo.orEmpty() },
                exchangeRateMicros = doc.exchangeRateMicros,
                items = docItems,
                settledBaseMinor = settledBaseMinor,
                treasuryName = treasuryName,
                allocationNote = allocationNote
            )
        }
        val pkgDtos = pkgs.map { pkg ->
            PosPortalPackageDto(
                id = pkg.id,
                name = pkg.name,
                priceMinor = pkg.wholesalePriceMinor.takeIf { it > 0L } ?: pkg.retailPriceMinor,
                currencyCode = CurrencyCode.FUNCTIONAL.name
            )
        }

        val packaged = PosPortalSnapshotPackager.packageFullHistory(
            networkId = netId,
            networkName = netName,
            partyId = party.id,
            partyName = party.name,
            publisherRole = publisherRole,
            baseOpeningBalanceMinor = statement.openingBalanceMinor,
            closingBalanceMinor = statement.closingBalanceMinor,
            totalDebitMinor = statement.totalDebitMinor,
            totalCreditMinor = statement.totalCreditMinor,
            allStatementLinesChronological = allLinesChronological,
            allDocumentsNewestFirst = allDocsNewestFirst,
            packages = pkgDtos
        )
        return syncManager.publishPackagedPartyPortalSnapshot(
            networkId = netId,
            packaged = packaged,
            publisherRole = publisherRole
        )
    }

    /**
     * Flushes any offline-queued POS transparency portal updates (`pending_pos_portal_snapshot_parties`).
     * Returns the count of successfully republished parties.
     */
    suspend fun flushPendingPortalSnapshots(
        context: Context,
        db: AppDatabase,
        syncManager: FirestoreSyncManager,
        ownerUid: String
    ): Int {
        val pendingParties = syncManager.getPendingPortalSnapshotParties()
        if (pendingParties.isEmpty()) return 0

        val appCtx = context.applicationContext ?: context
        val netRepo = NetworkRepository.getInstance(appCtx)
        val authPrefs = appCtx.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE)
        val storedNetId = authPrefs.getString("user_network_id", null)?.trim().orEmpty()
        val cfg = netRepo.config.value
        val netId = storedNetId.ifBlank { ownerUid.trim() }
        if (netId.isBlank()) return 0

        val orgName = runCatching { db.organizationDao().getOrganizationSync()?.name.orEmpty() }.getOrDefault("")
        val netName = cfg.networkName.trim().ifBlank { orgName }.ifBlank { "الشبكة" }
        val statementUseCase = StatementOfAccountUseCase(db)

        var flushed = 0
        for (partyId in pendingParties) {
            val res = runCatching {
                buildAndPublishPackagedSnapshotSync(
                    db = db,
                    statementOfAccountUseCase = statementUseCase,
                    syncManager = syncManager,
                    partyId = partyId,
                    netId = netId,
                    netName = netName,
                    publisherRole = AppUserRole.NETWORK_OWNER
                )
            }.getOrNull()
            if (res?.isSuccess == true) {
                flushed++
            }
        }
        return flushed
    }
}
