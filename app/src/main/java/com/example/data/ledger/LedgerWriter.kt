package com.example.data.ledger

import androidx.room.withTransaction
import com.example.core.ledger.AccountConstants
import com.example.core.ledger.DocumentStatus
import com.example.core.ledger.DocumentType
import com.example.core.ledger.JournalDraft
import com.example.core.ledger.JournalDraftLine
import com.example.core.ledger.JournalEntryType
import com.example.core.ledger.PostingRules
import com.example.core.ledger.PurchaseItemDraft
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.core.model.InsufficientTreasuryFundsException
import com.example.core.model.MissingExchangeRateException
import com.example.core.model.RateSource
import com.example.core.model.RateZone
import com.example.core.model.UuidUtils
import com.example.data.local.AppDatabase
import com.example.data.local.entity.AllocationEntity
import com.example.data.local.entity.AssetEntity
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.DepreciationRunEntity
import com.example.data.local.entity.DocumentEntity
import com.example.data.local.entity.DocumentItemEntity
import com.example.data.local.entity.FiscalPeriodEntity
import com.example.data.local.entity.IdempotencyKeyEntity
import com.example.data.local.entity.JournalEntryEntity
import com.example.data.local.entity.JournalLineEntity
import com.example.data.local.entity.NumberSequenceEntity
import com.example.data.local.entity.StockMovementEntity

data class InKindAssetItem(
    val name: String,
    val quantity: Int = 1,
    val unitValueMinor: Long,
    val usefulLifeMonths: Int = 36
) {
    val totalMinor: Long get() = Math.multiplyExact(unitValueMinor, quantity.toLong())
}

class LedgerWriter(
    private val db: AppDatabase,
    val enableInvariantValidation: Boolean = com.example.BuildConfig.DEBUG
) {
    val invariants = LedgerInvariants(db)

    fun requirePositiveQuantity(qty: Int, label: String = "الكمية") {
        require(qty > 0) { "$label يجب أن تكون أكبر من الصفر" }
    }

    fun requirePositiveQuantity(qty: Long, label: String = "الكمية") {
        require(qty > 0L) { "$label يجب أن تكون أكبر من الصفر" }
    }

    fun requirePositiveUnitPrice(price: Long, label: String = "سعر الوحدة") {
        require(price > 0L) { "$label يجب أن يكون أكبر من الصفر" }
    }

    fun requirePositiveTotal(total: Long, label: String = "المبلغ الإجمالي") {
        require(total > 0L) { "$label يجب أن يكون أكبر من الصفر" }
    }

    fun requireValidUsefulLife(months: Int?, label: String = "العمر الإنتاجي") {
        require(months != null && months in 1..600) {
            "$label غير صالح (${months ?: 0} شهراً). يجب أن يكون بين شهر واحد و 600 شهر (50 سنة)."
        }
    }

    fun requireNonNegative(amount: Long, label: String) {
        require(amount >= 0L) { "$label لا يمكن أن يكون سالباً" }
    }

    /**
     * Enforces the Zero-Overdraft Invariant (B.1):
     * Calculates the treasury's net balance in its original currency prior to any disbursement.
     * If the resulting balance would be < 0 and allowNegative == false, throws InsufficientTreasuryFundsException.
     */
    private suspend fun validateTreasuryDisbursement(treasuryId: String, requiredMinor: Long) {
        val treasury = db.treasuryDao().getTreasuryById(treasuryId)
            ?: error("Treasury account $treasuryId not found")
        if (!treasury.allowNegative) {
            val availableMinor = db.journalDao().getNetOrigBalanceForTreasury(treasuryId)
            if (availableMinor < requiredMinor) {
                throw InsufficientTreasuryFundsException(treasuryId, availableMinor, requiredMinor)
            }
        }
    }

    /**
     * Posts a Sales Invoice (Credit or Cash):
     * DR 1201 (Receivables), CR 4101 (Card sales), CR 4201 (Service sales).
     */
    suspend fun postSalesInvoice(
        partyId: String,
        fiscalYear: Int,
        dateEpochDay: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        cardItems: List<SalesItemSpec>,
        serviceItems: List<SalesItemSpec>,
        notes: String = "",
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }

        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(currency, exchangeRate)

        cardItems.forEach { item ->
            requirePositiveQuantity(item.quantity)
            requirePositiveUnitPrice(item.unitPriceMinor)
        }
        serviceItems.forEach { item ->
            requirePositiveQuantity(item.quantity)
            requirePositiveUnitPrice(item.unitPriceMinor)
        }

        // Stock inventory protection check: reject selling quantities exceeding available inventory (unless explicitly allowed)
        val org = db.organizationDao().getOrganizationSync()
        val allowNegative = org?.allowNegativeStock ?: false
        if (!allowNegative) {
            cardItems.forEach { item ->
                item.packageId?.let { pkgId ->
                    val available = db.cardPackageDao().getStockBalance(pkgId)
                    if (available < item.quantity) {
                        error("Cannot sell ${item.quantity} cards of package $pkgId: available stock is only $available")
                    }
                }
            }
        }

        val cardTotalOrig = cardItems.fold(0L) { acc, it ->
            Math.addExact(acc, Math.multiplyExact(it.quantity.toLong(), it.unitPriceMinor))
        }
        val serviceTotalOrig = serviceItems.fold(0L) { acc, it ->
            Math.addExact(acc, Math.multiplyExact(it.quantity.toLong(), it.unitPriceMinor))
        }
        val totalOrig = Math.addExact(cardTotalOrig, serviceTotalOrig)
        requirePositiveTotal(totalOrig, "إجمالي فاتورة المبيعات")
        val totalBase = exchangeRate.convert(totalOrig)

        val docNumber = allocateNextDocNumber(DocumentType.SALES_INVOICE.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.SALES_INVOICE.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = partyId,
            dateEpochDay = dateEpochDay,
            currency = currency.name,
            exchangeRateMicros = exchangeRate.rateMicros,
            rateZone = rateZone.name,
            rateSource = rateSource.name,
            totalMinor = totalOrig,
            totalBaseMinor = totalBase,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)

        // Insert items
        val allItems = mutableListOf<DocumentItemEntity>()
        var itemIdx = 0
        cardItems.forEach { item ->
            allItems.add(
                DocumentItemEntity(
                    id = UuidUtils.newTimeOrderedId(),
                    docId = docId,
                    itemIndex = itemIdx++,
                    packageId = item.packageId,
                    description = item.description,
                    accountCode = AccountConstants.CARD_SALES_REVENUE,
                    quantity = item.quantity,
                    unitPriceMinor = item.unitPriceMinor,
                    totalMinor = Math.multiplyExact(item.quantity.toLong(), item.unitPriceMinor),
                    isAsset = false
                )
            )
            // Stock movement (SELL)
            item.packageId?.let { pkgId ->
                db.cardPackageDao().insertStockMovement(
                    StockMovementEntity(
                        id = UuidUtils.newTimeOrderedId(),
                        packageId = pkgId,
                        docId = docId,
                        type = "SELL",
                        quantity = item.quantity,
                        movementDateEpochDay = dateEpochDay,
                        createdAt = System.currentTimeMillis()
                    )
                )
            }
        }

        serviceItems.forEach { item ->
            allItems.add(
                DocumentItemEntity(
                    id = UuidUtils.newTimeOrderedId(),
                    docId = docId,
                    itemIndex = itemIdx++,
                    packageId = null,
                    description = item.description,
                    accountCode = AccountConstants.DIRECT_SERVICE_REVENUE,
                    quantity = item.quantity,
                    unitPriceMinor = item.unitPriceMinor,
                    totalMinor = Math.multiplyExact(item.quantity.toLong(), item.unitPriceMinor),
                    isAsset = false
                )
            )
        }
        db.documentDao().insertItems(allItems)

        // Generate and post journal entry
        val draft = PostingRules.createSalesInvoiceDraft(
            partyId = partyId,
            cardTotalOrigMinor = cardTotalOrig,
            serviceTotalOrigMinor = serviceTotalOrig,
            currency = currency,
            exchangeRate = exchangeRate,
            dateEpochDay = dateEpochDay,
            memo = "فاتورة مبيعات #$docNumber"
        )
        persistJournalDraft(docId, docNumber, draft)

        recordAuditLog("DOCUMENT", docId, "POST_SALES_INVOICE", null, "Posted Sales Invoice #$docNumber")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }

        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Posts a Customer Receipt Voucher (سند قبض):
     * DR Treasury, CR 1201 (Receivables).
     * Optional allocation against open sales invoices with automatic IAS 21 realized FX gain/loss.
     */
    suspend fun postCustomerReceipt(
        partyId: String,
        treasuryId: String,
        fiscalYear: Int,
        dateEpochDay: Long,
        amountOrigMinor: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        allocations: List<InvoiceAllocationSpec> = emptyList(),
        notes: String = "",
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }

        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(currency, exchangeRate)
        requirePositiveTotal(amountOrigMinor, "مبلغ سند القبض")
        val treasury = db.treasuryDao().getTreasuryById(treasuryId)
            ?: error("Treasury account $treasuryId not found")

        // Validate allocations
        if (allocations.isNotEmpty()) {
            val totalAllocated = allocations.fold(0L) { acc, it -> Math.addExact(acc, it.allocatedOrigMinor) }
            require(totalAllocated <= amountOrigMinor) {
                "Total allocated amount ($totalAllocated) exceeds receipt amount ($amountOrigMinor)"
            }
            allocations.forEach { alloc ->
                requirePositiveTotal(alloc.allocatedOrigMinor, "مبلغ التخصيص للفاتورة")
                val invDoc = db.documentDao().getDocumentById(alloc.invoiceDocId)
                    ?: error("Allocated invoice ${alloc.invoiceDocId} not found")
                require(invDoc.status == DocumentStatus.POSTED.name) {
                    "Cannot allocate to unposted invoice ${invDoc.docNumber}"
                }
                require(invDoc.partyId == partyId) {
                    "Allocated invoice party (${invDoc.partyId}) does not match receipt party ($partyId)"
                }
                val activeAllocs = db.allocationDao().getActiveAllocationsForInvoice(alloc.invoiceDocId)
                val previouslyAllocated = activeAllocs.fold(0L) { acc, it -> Math.addExact(acc, it.allocatedOrigMinor) }
                val remainingInvoiceBalance = invDoc.totalMinor - previouslyAllocated
                require(alloc.allocatedOrigMinor <= remainingInvoiceBalance) {
                    "Allocated amount (${alloc.allocatedOrigMinor}) exceeds remaining invoice balance ($remainingInvoiceBalance)"
                }
            }
        }

        val docNumber = allocateNextDocNumber(DocumentType.RECEIPT_VOUCHER.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()
        val totalBase = exchangeRate.convert(amountOrigMinor)

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.RECEIPT_VOUCHER.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = partyId,
            dateEpochDay = dateEpochDay,
            currency = currency.name,
            exchangeRateMicros = exchangeRate.rateMicros,
            rateZone = rateZone.name,
            rateSource = rateSource.name,
            totalMinor = amountOrigMinor,
            totalBaseMinor = totalBase,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)

        // Check if there are allocations with FX differences
        if (allocations.isNotEmpty()) {
            val allocationReliefs = allocations.map { alloc ->
                val invDoc = db.documentDao().getDocumentById(alloc.invoiceDocId)
                    ?: error("Allocated invoice ${alloc.invoiceDocId} not found")
                val invCurrency = CurrencyCode.fromString(invDoc.currency)
                val invRate = ExchangeRate(invCurrency, CurrencyCode.FUNCTIONAL, invDoc.exchangeRateMicros)
                val receivableRelievedBase = invRate.convert(alloc.allocatedOrigMinor)
                com.example.core.ledger.AllocationReliefItem(
                    invoiceDocId = alloc.invoiceDocId,
                    invoiceDocNumber = invDoc.docNumber,
                    allocatedOrigMinor = alloc.allocatedOrigMinor,
                    invoiceCurrency = invCurrency,
                    invoiceRate = invRate,
                    receivableRelievedBaseMinor = receivableRelievedBase
                )
            }

            val totalRelievedOrig = allocations.fold(0L) { acc, it -> Math.addExact(acc, it.allocatedOrigMinor) }
            val unallocatedOrig = amountOrigMinor - totalRelievedOrig
            val totalReceivableRelievedBase = allocationReliefs.fold(0L) { acc, it -> Math.addExact(acc, it.receivableRelievedBaseMinor) }
            val cashReceivedBase = exchangeRate.convert(amountOrigMinor)
            val unallocatedBase = if (unallocatedOrig > 0L) exchangeRate.convert(unallocatedOrig) else 0L

            val hasFxDifference = allocationReliefs.any { it.invoiceRate.rateMicros != exchangeRate.rateMicros || it.invoiceCurrency != currency } ||
                    (cashReceivedBase != Math.addExact(totalReceivableRelievedBase, unallocatedBase))

            if (hasFxDifference) {
                val draft = PostingRules.createCustomerReceiptWithMultiAllocFxDraft(
                    treasuryGlCode = treasury.glAccountCode,
                    treasuryId = treasuryId,
                    partyId = partyId,
                    amountOrigMinor = amountOrigMinor,
                    currency = currency,
                    settlementRate = exchangeRate,
                    allocationReliefs = allocationReliefs,
                    unallocatedOrigMinor = unallocatedOrig,
                    dateEpochDay = dateEpochDay,
                    memo = "سند قبض عميل #$docNumber (مع تسوية فروق صرف)"
                )
                persistJournalDraft(docId, docNumber, draft)
            } else {
                val draft = PostingRules.createCustomerReceiptDraft(
                    treasuryGlCode = treasury.glAccountCode,
                    treasuryId = treasuryId,
                    partyId = partyId,
                    amountOrigMinor = amountOrigMinor,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    dateEpochDay = dateEpochDay,
                    memo = "سند قبض عميل #$docNumber"
                )
                persistJournalDraft(docId, docNumber, draft)
            }
        } else {
            val draft = PostingRules.createCustomerReceiptDraft(
                treasuryGlCode = treasury.glAccountCode,
                treasuryId = treasuryId,
                partyId = partyId,
                amountOrigMinor = amountOrigMinor,
                currency = currency,
                exchangeRate = exchangeRate,
                dateEpochDay = dateEpochDay,
                memo = "سند قبض عميل #$docNumber"
            )
            persistJournalDraft(docId, docNumber, draft)
        }

        // Record allocations
        allocations.forEach { alloc ->
            val invDoc = db.documentDao().getDocumentById(alloc.invoiceDocId)
            val invRate = if (invDoc != null) {
                ExchangeRate(CurrencyCode.fromString(invDoc.currency), CurrencyCode.FUNCTIONAL, invDoc.exchangeRateMicros)
            } else exchangeRate
            val allocBase = invRate.convert(alloc.allocatedOrigMinor)
            db.allocationDao().insertAllocation(
                AllocationEntity(
                    id = UuidUtils.newTimeOrderedId(),
                    paymentDocId = docId,
                    invoiceDocId = alloc.invoiceDocId,
                    allocatedOrigMinor = alloc.allocatedOrigMinor,
                    allocatedBaseMinor = allocBase,
                    createdAt = System.currentTimeMillis()
                )
            )
        }

        recordAuditLog("DOCUMENT", docId, "POST_RECEIPT_VOUCHER", null, "Posted Customer Receipt #$docNumber")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }

        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Posts a Capital or Partner Contribution Receipt Voucher:
     * DR Treasury, CR 3101 (Capital) or 3201 (Partner Current).
     */
    suspend fun postCapitalReceipt(
        targetAccountCode: String,
        partnerPartyId: String?,
        treasuryId: String,
        fiscalYear: Int,
        dateEpochDay: Long,
        amountOrigMinor: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        notes: String = "",
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }
        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(currency, exchangeRate)
        requirePositiveTotal(amountOrigMinor, "مبلغ المساهمة الرأسمالية النقدية")
        val treasury = db.treasuryDao().getTreasuryById(treasuryId)
            ?: error("Treasury account $treasuryId not found")
        require(treasury.currency == currency.name) {
            "Treasury currency (${treasury.currency}) must match contribution currency (${currency.name})"
        }

        val docNumber = allocateNextDocNumber(DocumentType.RECEIPT_VOUCHER.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()
        val totalBase = exchangeRate.convert(amountOrigMinor)

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.RECEIPT_VOUCHER.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = partnerPartyId ?: AppDatabase.WALK_IN_CASH_PARTY_ID,
            dateEpochDay = dateEpochDay,
            currency = currency.name,
            exchangeRateMicros = exchangeRate.rateMicros,
            rateZone = rateZone.name,
            rateSource = rateSource.name,
            totalMinor = amountOrigMinor,
            totalBaseMinor = totalBase,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)

        val draft = PostingRules.createCapitalContributionDraft(
            treasuryGlCode = treasury.glAccountCode,
            treasuryId = treasuryId,
            targetAccountCode = targetAccountCode,
            partyId = partnerPartyId,
            amountOrigMinor = amountOrigMinor,
            currency = currency,
            exchangeRate = exchangeRate,
            dateEpochDay = dateEpochDay,
            memo = "سند قبض مساهمة رأسمالية #$docNumber"
        )
        persistJournalDraft(docId, docNumber, draft)

        recordAuditLog("DOCUMENT", docId, "POST_CAPITAL_RECEIPT", null, "Posted Capital Receipt #$docNumber")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }

        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Posts an In-Kind (Fixed Asset) Capital Contribution from a Partner:
     * DR 1501 (Fixed Assets)
     * CR 3101 (Capital - Partner Equity)
     * Also registers the asset in the Asset Register.
     */
    suspend fun postInKindCapitalContribution(
        partnerPartyId: String,
        assetName: String,
        fiscalYear: Int,
        dateEpochDay: Long,
        amountOrigMinor: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        usefulLifeMonths: Int = 36,
        notes: String = "",
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }
        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(currency, exchangeRate)
        requirePositiveTotal(amountOrigMinor, "قيمة الأصل العيني")
        requireValidUsefulLife(usefulLifeMonths)
        val docNumber = allocateNextDocNumber(DocumentType.RECEIPT_VOUCHER.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()
        val totalBase = exchangeRate.convert(amountOrigMinor)

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.RECEIPT_VOUCHER.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = partnerPartyId,
            dateEpochDay = dateEpochDay,
            currency = currency.name,
            exchangeRateMicros = exchangeRate.rateMicros,
            rateZone = rateZone.name,
            rateSource = rateSource.name,
            totalMinor = amountOrigMinor,
            totalBaseMinor = totalBase,
            status = DocumentStatus.POSTED.name,
            notes = if (notes.isBlank()) "مساهمة عينية رأسمالية (أصل ثابت: $assetName)" else notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)

        val draft = PostingRules.createInKindCapitalContributionDraft(
            assetGlCode = AccountConstants.FIXED_ASSETS_NETWORK,
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = partnerPartyId,
            amountOrigMinor = amountOrigMinor,
            currency = currency,
            exchangeRate = exchangeRate,
            dateEpochDay = dateEpochDay,
            memo = "مساهمة عينية رأسمالية (أصل ثابت: $assetName) #$docNumber"
        )
        persistJournalDraft(docId, docNumber, draft)

        // Register asset in Asset Register
        val assetId = UuidUtils.newTimeOrderedId()
        val assetEntity = AssetEntity(
            id = assetId,
            docId = docId,
            name = assetName,
            purchaseDateEpochDay = dateEpochDay,
            purchaseCostMinor = totalBase,
            salvageValueMinor = 0L,
            usefulLifeMonths = usefulLifeMonths,
            accumulatedDepreciationMinor = 0L,
            isDisposed = false
        )
        db.assetDao().insertAsset(assetEntity)

        recordAuditLog("DOCUMENT", docId, "POST_IN_KIND_CAPITAL", null, "Posted In-Kind Capital Contribution #$docNumber: $assetName")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }

        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Posts a Multi-Asset In-Kind (Fixed Assets) Capital Contribution from a Partner in a single voucher:
     * DR 1501 (Fixed Assets Network)
     * CR 3101 (Capital - Partner Equity)
     * Registers all asset items in the Asset Register and document_items table.
     */
    suspend fun postMultiAssetInKindCapitalContribution(
        partnerPartyId: String,
        assets: List<InKindAssetItem>,
        fiscalYear: Int,
        dateEpochDay: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        notes: String = "",
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }
        require(assets.isNotEmpty()) { "يجب إضافة أصل واحد على الأقل" }
        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(currency, exchangeRate)
        assets.forEach { item ->
            requirePositiveQuantity(item.quantity, "كمية الأصل (${item.name})")
            requirePositiveUnitPrice(item.unitValueMinor, "قيمة وحدة الأصل (${item.name})")
            requireValidUsefulLife(item.usefulLifeMonths, "العمر الإنتاجي للأصل (${item.name})")
        }
        val totalAmountOrigMinor = assets.fold(0L) { acc, it -> Math.addExact(acc, it.totalMinor) }
        requirePositiveTotal(totalAmountOrigMinor, "إجمالي مساهمة الأصول العينية")
        val docNumber = allocateNextDocNumber(DocumentType.RECEIPT_VOUCHER.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()

        val totalBase = exchangeRate.convert(totalAmountOrigMinor)
        val assetSummary = assets.joinToString("، ") { "${it.name} (عدد ${it.quantity})" }

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.RECEIPT_VOUCHER.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = partnerPartyId,
            dateEpochDay = dateEpochDay,
            currency = currency.name,
            exchangeRateMicros = exchangeRate.rateMicros,
            rateZone = rateZone.name,
            rateSource = rateSource.name,
            totalMinor = totalAmountOrigMinor,
            totalBaseMinor = totalBase,
            status = DocumentStatus.POSTED.name,
            notes = if (notes.isBlank()) "مساهمة عينية رأسمالية متعددة الأصول ($assetSummary)" else notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)

        // Insert document items and asset register entries
        val docItemEntities = mutableListOf<DocumentItemEntity>()
        assets.forEachIndexed { index, item ->
            val itemBaseCost = exchangeRate.convert(item.totalMinor)
            docItemEntities.add(
                DocumentItemEntity(
                    id = UuidUtils.newTimeOrderedId(),
                    docId = docId,
                    itemIndex = index,
                    packageId = null,
                    description = item.name,
                    accountCode = AccountConstants.FIXED_ASSETS_NETWORK,
                    quantity = item.quantity,
                    unitPriceMinor = item.unitValueMinor,
                    totalMinor = item.totalMinor,
                    isAsset = true
                )
            )

            // Register asset in Asset Register
            val assetEntity = AssetEntity(
                id = UuidUtils.newTimeOrderedId(),
                docId = docId,
                name = if (item.quantity > 1) "${item.name} (${item.quantity} وحدات)" else item.name,
                purchaseDateEpochDay = dateEpochDay,
                purchaseCostMinor = itemBaseCost,
                salvageValueMinor = 0L,
                usefulLifeMonths = item.usefulLifeMonths,
                accumulatedDepreciationMinor = 0L,
                isDisposed = false
            )
            db.assetDao().insertAsset(assetEntity)
        }
        db.documentDao().insertItems(docItemEntities)

        val draft = PostingRules.createInKindCapitalContributionDraft(
            assetGlCode = AccountConstants.FIXED_ASSETS_NETWORK,
            targetAccountCode = AccountConstants.CAPITAL,
            partnerPartyId = partnerPartyId,
            amountOrigMinor = totalAmountOrigMinor,
            currency = currency,
            exchangeRate = exchangeRate,
            dateEpochDay = dateEpochDay,
            memo = "مساهمة عينية رأسمالية ($assetSummary) #$docNumber"
        )
        persistJournalDraft(docId, docNumber, draft)

        recordAuditLog("DOCUMENT", docId, "POST_IN_KIND_CAPITAL", null, "Posted In-Kind Multi-Asset Capital Contribution #$docNumber ($assetSummary)")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }

        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Posts a Purchase Invoice:
     * DR 1501 (Network Equipment) or 5xxx (Direct ISP or Operating Expenses), CR 2101 (Payables).
     * If asset items are included, creates records in the asset register.
     */
    suspend fun postPurchaseInvoice(
        vendorPartyId: String,
        fiscalYear: Int,
        dateEpochDay: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        items: List<PurchaseItemSpec>,
        notes: String = "",
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }
        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(currency, exchangeRate)
        require(items.isNotEmpty()) { "يجب أن تحتوي فاتورة المشتريات على بنود" }
        items.forEach { itm ->
            requirePositiveQuantity(itm.quantity, "كمية بند الشراء (${itm.description})")
            requirePositiveUnitPrice(itm.unitPriceMinor, "سعر وحدة بند الشراء (${itm.description})")
            if (itm.isAsset) {
                requireValidUsefulLife(itm.usefulLifeMonths, "العمر الإنتاجي للأصل (${itm.description})")
            }
        }

        val totalOrig = items.fold(0L) { acc, it -> Math.addExact(acc, it.totalMinor) }
        requirePositiveTotal(totalOrig, "إجمالي فاتورة المشتريات")
        val totalBase = exchangeRate.convert(totalOrig)
        val docNumber = allocateNextDocNumber(DocumentType.PURCHASE_INVOICE.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.PURCHASE_INVOICE.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = vendorPartyId,
            dateEpochDay = dateEpochDay,
            currency = currency.name,
            exchangeRateMicros = exchangeRate.rateMicros,
            rateZone = rateZone.name,
            rateSource = rateSource.name,
            totalMinor = totalOrig,
            totalBaseMinor = totalBase,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)

        // Items and asset registration
        val itemEntities = items.mapIndexed { idx, itm ->
            DocumentItemEntity(
                id = UuidUtils.newTimeOrderedId(),
                docId = docId,
                itemIndex = idx,
                description = itm.description,
                accountCode = itm.accountCode,
                quantity = itm.quantity,
                unitPriceMinor = itm.unitPriceMinor,
                totalMinor = itm.totalMinor,
                isAsset = itm.isAsset
            )
        }
        db.documentDao().insertItems(itemEntities)

        items.filter { it.isAsset }.forEach { assetItem ->
            val assetBaseCost = exchangeRate.convert(assetItem.totalMinor)
            db.assetDao().insertAsset(
                AssetEntity(
                    id = UuidUtils.newTimeOrderedId(),
                    docId = docId,
                    name = assetItem.description,
                    purchaseDateEpochDay = dateEpochDay,
                    purchaseCostMinor = assetBaseCost,
                    salvageValueMinor = 0L,
                    usefulLifeMonths = assetItem.usefulLifeMonths ?: 36
                )
            )
        }

        val draftItems = items.map {
            PurchaseItemDraft(
                accountCode = it.accountCode,
                description = it.description,
                origMinor = it.totalMinor,
                isAsset = it.isAsset
            )
        }
        val draft = PostingRules.createPurchaseInvoiceDraft(
            vendorPartyId = vendorPartyId,
            items = draftItems,
            currency = currency,
            exchangeRate = exchangeRate,
            dateEpochDay = dateEpochDay,
            memo = "فاتورة مشتريات #$docNumber"
        )
        persistJournalDraft(docId, docNumber, draft)

        recordAuditLog("DOCUMENT", docId, "POST_PURCHASE_INVOICE", null, "Posted Purchase Invoice #$docNumber")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }

        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Posts a Payment Voucher:
     * DR 2101 (Vendor Settlement) OR DR 5101 (Direct ISP Subscription) OR DR 3201 (Partner Drawing),
     * CR Treasury (or CR Partner Current 3201 if paymentSource == PARTNER_PERSONAL).
     */
    suspend fun postPaymentVoucher(
        recipientPartyId: String,
        treasuryId: String? = null,
        fiscalYear: Int,
        dateEpochDay: Long,
        amountOrigMinor: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        paymentType: PaymentVoucherType,
        customExpenseCode: String? = null,
        invoiceAllocations: List<InvoiceAllocationSpec> = emptyList(),
        notes: String = "",
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        paymentSource: PaymentSource = PaymentSource.TREASURY,
        payingPartnerPartyId: String? = null,
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }

        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(currency, exchangeRate)
        requirePositiveTotal(amountOrigMinor, "مبلغ سند الصرف")

        val treasury = if (paymentSource == PaymentSource.TREASURY) {
            require(!treasuryId.isNullOrBlank()) { "Treasury account ID is required for treasury disbursement" }
            val t = db.treasuryDao().getTreasuryById(treasuryId)
                ?: error("Treasury account $treasuryId not found")
            // Zero-overdraft invariant check prior to allocating sequence number
            validateTreasuryDisbursement(treasuryId, amountOrigMinor)
            t
        } else {
            require(!payingPartnerPartyId.isNullOrBlank()) { "Paying partner party ID is required for partner out-of-pocket payment" }
            val partner = db.partyDao().getPartyById(payingPartnerPartyId)
                ?: error("Paying partner $payingPartnerPartyId not found")
            require(partner.isPartner) { "Party $payingPartnerPartyId is not registered as a partner" }
            null
        }

        // Validate vendor allocations (cross-currency supported, legacy currency match removed)
        if (invoiceAllocations.isNotEmpty()) {
            val firstAllocDoc = db.documentDao().getDocumentById(invoiceAllocations.first().invoiceDocId)
            if (firstAllocDoc != null && firstAllocDoc.currency == currency.name) {
                val totalAllocated = invoiceAllocations.fold(0L) { acc, it -> Math.addExact(acc, it.allocatedOrigMinor) }
                require(totalAllocated <= amountOrigMinor) {
                    "Total allocated amount ($totalAllocated) exceeds payment amount ($amountOrigMinor)"
                }
            }
            invoiceAllocations.forEach { alloc ->
                requirePositiveTotal(alloc.allocatedOrigMinor, "مبلغ التخصيص لسداد الفاتورة")
                val invDoc = db.documentDao().getDocumentById(alloc.invoiceDocId)
                    ?: error("Allocated purchase invoice ${alloc.invoiceDocId} not found")
                require(invDoc.status == DocumentStatus.POSTED.name) {
                    "Cannot allocate to unposted purchase invoice ${invDoc.docNumber}"
                }
                require(invDoc.partyId == recipientPartyId) {
                    "Allocated purchase invoice party (${invDoc.partyId}) does not match vendor ($recipientPartyId)"
                }
                val activeAllocs = db.allocationDao().getActiveAllocationsForInvoice(alloc.invoiceDocId)
                val previouslyAllocated = activeAllocs.fold(0L) { acc, it -> Math.addExact(acc, it.allocatedOrigMinor) }
                val remainingInvoiceBalance = invDoc.totalMinor - previouslyAllocated
                require(alloc.allocatedOrigMinor <= remainingInvoiceBalance) {
                    "Allocated amount (${alloc.allocatedOrigMinor}) exceeds remaining purchase invoice balance ($remainingInvoiceBalance)"
                }
            }
        }

        val docNumber = allocateNextDocNumber(DocumentType.PAYMENT_VOUCHER.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()
        val totalBase = exchangeRate.convert(amountOrigMinor)

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.PAYMENT_VOUCHER.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = recipientPartyId,
            dateEpochDay = dateEpochDay,
            currency = currency.name,
            exchangeRateMicros = exchangeRate.rateMicros,
            rateZone = rateZone.name,
            rateSource = rateSource.name,
            totalMinor = amountOrigMinor,
            totalBaseMinor = totalBase,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)

        val draft = if (paymentSource == PaymentSource.PARTNER_PERSONAL) {
            val totalRelievedOrig = if (invoiceAllocations.isNotEmpty()) {
                invoiceAllocations.fold(0L) { acc, it -> Math.addExact(acc, it.allocatedOrigMinor) }
            } else amountOrigMinor
            val invDoc = if (invoiceAllocations.isNotEmpty()) db.documentDao().getDocumentById(invoiceAllocations.first().invoiceDocId) else null
            val invCurrency = if (invDoc != null) CurrencyCode.fromString(invDoc.currency) else currency
            val invRate = if (invDoc != null) ExchangeRate(invCurrency, CurrencyCode.FUNCTIONAL, invDoc.exchangeRateMicros) else exchangeRate
            val payingPartnerId = payingPartnerPartyId ?: throw IllegalArgumentException("payingPartnerPartyId is required for PARTNER_PERSONAL")
            PostingRules.createPartnerPersonalPaymentDraft(
                payingPartnerPartyId = payingPartnerId,
                vendorPartyId = recipientPartyId,
                paidAmountOrigMinor = amountOrigMinor,
                paymentCurrency = currency,
                paymentRate = exchangeRate,
                invoiceRelievedOrigMinor = totalRelievedOrig,
                invoiceCurrency = invCurrency,
                invoiceRate = invRate,
                dateEpochDay = dateEpochDay,
                memo = if (notes.isNotBlank()) notes else "سداد مورد من حساب الشريك الشخصي #$docNumber"
            )
        } else {
            val t = treasury ?: throw IllegalArgumentException("treasury is required")
            val activeTreasuryId = treasuryId ?: t.id
            when (paymentType) {
                PaymentVoucherType.VENDOR_SETTLEMENT -> {
                    if (invoiceAllocations.isNotEmpty()) {
                        val firstAlloc = invoiceAllocations.first()
                        val invDoc = db.documentDao().getDocumentById(firstAlloc.invoiceDocId)
                            ?: throw IllegalStateException("Invoice document not found: ${firstAlloc.invoiceDocId}")
                        val invCurrency = CurrencyCode.fromString(invDoc.currency)
                        val invRate = ExchangeRate(invCurrency, CurrencyCode.FUNCTIONAL, invDoc.exchangeRateMicros)
                        val totalRelievedOrig = invoiceAllocations.fold(0L) { acc, it -> Math.addExact(acc, it.allocatedOrigMinor) }
                        val cashPaidBase = exchangeRate.convert(amountOrigMinor)
                        val payableRelievedBase = invRate.convert(totalRelievedOrig)
                        if (cashPaidBase != payableRelievedBase || invCurrency != currency) {
                            PostingRules.createVendorPaymentWithFxDraft(
                                treasuryGlCode = t.glAccountCode,
                                treasuryId = activeTreasuryId,
                                vendorPartyId = recipientPartyId,
                                paidAmountOrigMinor = amountOrigMinor,
                                paymentCurrency = currency,
                                paymentRate = exchangeRate,
                                invoiceRelievedOrigMinor = totalRelievedOrig,
                                invoiceCurrency = invCurrency,
                                invoiceRate = invRate,
                                dateEpochDay = dateEpochDay,
                                memo = "سند صرف سداد مورد #$docNumber (مع تسوية فروق صرف)"
                            )
                        } else {
                            PostingRules.createVendorPaymentDraft(
                                treasuryGlCode = t.glAccountCode,
                                treasuryId = activeTreasuryId,
                                vendorPartyId = recipientPartyId,
                                amountOrigMinor = amountOrigMinor,
                                currency = currency,
                                exchangeRate = exchangeRate,
                                dateEpochDay = dateEpochDay,
                                memo = "سند صرف سداد مورد #$docNumber"
                            )
                        }
                    } else {
                        PostingRules.createVendorPaymentDraft(
                            treasuryGlCode = t.glAccountCode,
                            treasuryId = activeTreasuryId,
                            vendorPartyId = recipientPartyId,
                            amountOrigMinor = amountOrigMinor,
                            currency = currency,
                            exchangeRate = exchangeRate,
                            dateEpochDay = dateEpochDay,
                            memo = "سند صرف سداد مورد #$docNumber"
                        )
                    }
                }
                PaymentVoucherType.DIRECT_ISP_SERVICE -> PostingRules.createDirectExpensePaymentDraft(
                    treasuryGlCode = t.glAccountCode,
                    treasuryId = activeTreasuryId,
                    expenseAccountCode = AccountConstants.DIRECT_ISP_SERVICE_COST,
                    amountOrigMinor = amountOrigMinor,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    dateEpochDay = dateEpochDay,
                    memo = "سند صرف اشتراك إنترنت رئيسي (Starlink/Fiber) #$docNumber"
                )
                PaymentVoucherType.OPERATING_EXPENSE -> PostingRules.createDirectExpensePaymentDraft(
                    treasuryGlCode = t.glAccountCode,
                    treasuryId = activeTreasuryId,
                    expenseAccountCode = customExpenseCode ?: AccountConstants.OPERATING_EXPENSES,
                    amountOrigMinor = amountOrigMinor,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    dateEpochDay = dateEpochDay,
                    memo = "سند صرف مصاريف تشغيل #$docNumber"
                )
                PaymentVoucherType.PARTNER_DRAWINGS -> PostingRules.createPartnerDrawingsDraft(
                    treasuryGlCode = t.glAccountCode,
                    treasuryId = activeTreasuryId,
                    partnerPartyId = recipientPartyId,
                    amountOrigMinor = amountOrigMinor,
                    currency = currency,
                    exchangeRate = exchangeRate,
                    dateEpochDay = dateEpochDay,
                    memo = "سند صرف مسحوبات شريك #$docNumber"
                )
            }
        }
        persistJournalDraft(docId, docNumber, draft)

        invoiceAllocations.forEach { alloc ->
            val invDoc = db.documentDao().getDocumentById(alloc.invoiceDocId)
            val invRate = if (invDoc != null) {
                ExchangeRate(CurrencyCode.fromString(invDoc.currency), CurrencyCode.FUNCTIONAL, invDoc.exchangeRateMicros)
            } else exchangeRate
            val allocBase = invRate.convert(alloc.allocatedOrigMinor)
            db.allocationDao().insertAllocation(
                AllocationEntity(
                    id = UuidUtils.newTimeOrderedId(),
                    paymentDocId = docId,
                    invoiceDocId = alloc.invoiceDocId,
                    allocatedOrigMinor = alloc.allocatedOrigMinor,
                    allocatedBaseMinor = allocBase,
                    createdAt = System.currentTimeMillis()
                )
            )
        }

        recordAuditLog("DOCUMENT", docId, "POST_PAYMENT_VOUCHER", null, "Posted Payment Voucher #$docNumber")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }

        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Posts a Treasury Transfer:
     * Enforces single-currency movements only between accounts of the same currency.
     * DR Destination Treasury, CR Source Treasury.
     */
    suspend fun postTreasuryTransfer(
        sourceTreasuryId: String,
        sourceAmountOrigMinor: Long,
        sourceCurrency: CurrencyCode,
        sourceRate: ExchangeRate,
        destTreasuryId: String,
        destAmountOrigMinor: Long,
        destCurrency: CurrencyCode,
        destRate: ExchangeRate,
        fiscalYear: Int,
        dateEpochDay: Long,
        notes: String = "",
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }

        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(sourceCurrency, sourceRate)
        validateExchangeRateGuardrail(destCurrency, destRate)
        requirePositiveTotal(sourceAmountOrigMinor, "مبلغ التحويل من الصندوق المصدر")
        requirePositiveTotal(destAmountOrigMinor, "مبلغ التحويل إلى الصندوق المستلم")

        require(sourceCurrency == destCurrency) {
            "Treasury transfer only supports single-currency transfers between accounts of the same currency. Use CURRENCY_EXCHANGE for cross-currency transfers."
        }
        require(sourceAmountOrigMinor == destAmountOrigMinor) {
            "Single-currency transfer amounts must be equal"
        }

        val sourceTreasury = db.treasuryDao().getTreasuryById(sourceTreasuryId) ?: error("Source treasury not found")
        val destTreasury = db.treasuryDao().getTreasuryById(destTreasuryId) ?: error("Dest treasury not found")

        // Zero-overdraft invariant check prior to allocating sequence number
        validateTreasuryDisbursement(sourceTreasuryId, sourceAmountOrigMinor)

        val docNumber = allocateNextDocNumber(DocumentType.TREASURY_TRANSFER.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()
        val baseMinor = sourceRate.convert(sourceAmountOrigMinor)

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.TREASURY_TRANSFER.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = AppDatabase.WALK_IN_CASH_PARTY_ID,
            dateEpochDay = dateEpochDay,
            currency = sourceCurrency.name,
            exchangeRateMicros = sourceRate.rateMicros,
            rateZone = rateZone.name,
            rateSource = rateSource.name,
            totalMinor = sourceAmountOrigMinor,
            totalBaseMinor = baseMinor,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)

        val draft = PostingRules.createTreasuryTransferDraft(
            sourceTreasuryGlCode = sourceTreasury.glAccountCode,
            sourceTreasuryId = sourceTreasuryId,
            sourceAmountOrigMinor = sourceAmountOrigMinor,
            sourceCurrency = sourceCurrency,
            sourceRate = sourceRate,
            destTreasuryGlCode = destTreasury.glAccountCode,
            destTreasuryId = destTreasuryId,
            destAmountOrigMinor = destAmountOrigMinor,
            destCurrency = destCurrency,
            destRate = destRate,
            dateEpochDay = dateEpochDay,
            memo = "تحويل بين خزائن #$docNumber"
        )
        persistJournalDraft(docId, docNumber, draft)

        recordAuditLog("DOCUMENT", docId, "POST_TREASURY_TRANSFER", null, "Posted Treasury Transfer #$docNumber")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }
        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Posts a Currency Exchange document (CURRENCY_EXCHANGE) (B.3):
     * Source Treasury paid exact amount -> Destination Treasury received exact amount.
     * Exchange rate is derived: (sourceMinor / destMinor), never manually entered.
     * DR Dest Treasury (Original = Received, Base YER = Source Base YER)
     * CR Source Treasury (Original = Paid, Base YER = Source Base YER)
     * Zero FX gain/loss at exchange time.
     */
    suspend fun postCurrencyExchange(
        sourceTreasuryId: String,
        sourceAmountOrigMinor: Long,
        destTreasuryId: String,
        destAmountOrigMinor: Long,
        fiscalYear: Int,
        dateEpochDay: Long,
        notes: String = "",
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }

        validatePeriodIsOpen(dateEpochDay)
        requirePositiveTotal(sourceAmountOrigMinor, "مبلغ العملة المصروفة")
        requirePositiveTotal(destAmountOrigMinor, "مبلغ العملة المستلمة")
        require(sourceTreasuryId != destTreasuryId) { "Source and destination treasuries must be different" }

        val sourceTreasury = db.treasuryDao().getTreasuryById(sourceTreasuryId)
            ?: error("Source treasury $sourceTreasuryId not found")
        val destTreasury = db.treasuryDao().getTreasuryById(destTreasuryId)
            ?: error("Dest treasury $destTreasuryId not found")

        val sourceCurrency = CurrencyCode.fromString(sourceTreasury.currency)
        val destCurrency = CurrencyCode.fromString(destTreasury.currency)
        require(sourceCurrency != destCurrency) {
            "Currency exchange must be between different currencies. Use TREASURY_TRANSFER for same-currency transfers."
        }

        // Zero-overdraft invariant check on source treasury prior to allocating sequence number
        validateTreasuryDisbursement(sourceTreasuryId, sourceAmountOrigMinor)

        // Calculate Source Base YER
        val sourceBaseMinor: Long = when {
            sourceCurrency == CurrencyCode.FUNCTIONAL -> sourceAmountOrigMinor
            destCurrency == CurrencyCode.FUNCTIONAL -> destAmountOrigMinor
            else -> {
                // Both are foreign currencies: resolve source rate to base YER
                val rateEntity = db.currencyRateDao().getLatestRate(sourceCurrency.name, rateZone.name, dateEpochDay)
                    ?: throw MissingExchangeRateException(sourceCurrency, rateZone, dateEpochDay)
                val rate = ExchangeRate(sourceCurrency, CurrencyCode.FUNCTIONAL, rateEntity.rateMicros)
                validateExchangeRateGuardrail(sourceCurrency, rate)
                rate.convert(sourceAmountOrigMinor)
            }
        }

        // Derived exchange rate (sourceMinor / destMinor) scaled to micros
        val derivedRateMicros: Long = if (destAmountOrigMinor > 0L) {
            Math.multiplyExact(sourceAmountOrigMinor, ExchangeRate.SCALE_MICROS) / destAmountOrigMinor
        } else {
            ExchangeRate.SCALE_MICROS
        }

        val docNumber = allocateNextDocNumber(DocumentType.CURRENCY_EXCHANGE.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.CURRENCY_EXCHANGE.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = AppDatabase.WALK_IN_CASH_PARTY_ID,
            dateEpochDay = dateEpochDay,
            currency = sourceCurrency.name,
            exchangeRateMicros = derivedRateMicros,
            rateZone = rateZone.name,
            rateSource = rateSource.name,
            totalMinor = sourceAmountOrigMinor,
            totalBaseMinor = sourceBaseMinor,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)

        val draft = PostingRules.createCurrencyExchangeDraft(
            sourceTreasuryGlCode = sourceTreasury.glAccountCode,
            sourceTreasuryId = sourceTreasuryId,
            sourceAmountOrigMinor = sourceAmountOrigMinor,
            sourceCurrency = sourceCurrency,
            destTreasuryGlCode = destTreasury.glAccountCode,
            destTreasuryId = destTreasuryId,
            destAmountOrigMinor = destAmountOrigMinor,
            destCurrency = destCurrency,
            sourceBaseMinor = sourceBaseMinor,
            dateEpochDay = dateEpochDay,
            memo = if (notes.isNotBlank()) notes else "مصارفة عملات #$docNumber"
        )
        persistJournalDraft(docId, docNumber, draft)

        recordAuditLog("DOCUMENT", docId, "POST_CURRENCY_EXCHANGE", null, "Posted Currency Exchange #$docNumber")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }

        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Executes monthly straight-line depreciation for an active asset:
     * DR 5203 (Depreciation Expense), CR 1599 (Accumulated Depreciation).
     * Strictly idempotent per (periodYear, periodMonth, assetId).
     */
    suspend fun runMonthlyDepreciation(
        assetId: String,
        periodYear: Int,
        periodMonth: Int,
        dateEpochDay: Long
    ): Boolean = db.withTransaction {
        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(CurrencyCode.FUNCTIONAL, ExchangeRate.parity(CurrencyCode.FUNCTIONAL))

        // Idempotency check: unique run per asset and period
        val count = db.assetDao().countDepreciationRun(periodYear, periodMonth, assetId)
        if (count > 0) return@withTransaction false

        val asset = db.assetDao().getAssetById(assetId) ?: error("Asset $assetId not found")
        if (asset.isDisposed) return@withTransaction false

        val depreciableBase = asset.purchaseCostMinor - asset.salvageValueMinor
        if (depreciableBase <= 0L || asset.accumulatedDepreciationMinor >= depreciableBase) {
            return@withTransaction false
        }

        val monthlyAmount = depreciableBase / asset.usefulLifeMonths.coerceAtLeast(1)
        val remaining = depreciableBase - asset.accumulatedDepreciationMinor
        val amountToDepreciate = minOf(monthlyAmount, remaining)
        if (amountToDepreciate <= 0L) return@withTransaction false

        val remainingNetBookValue = asset.purchaseCostMinor - asset.accumulatedDepreciationMinor
        require(amountToDepreciate <= remainingNetBookValue) {
            "مبلغ الإهلاك ($amountToDepreciate) يتجاوز صافي القيمة الدفترية المتبقية للأصل ($remainingNetBookValue)"
        }
        requirePositiveTotal(amountToDepreciate, "مبلغ الإهلاك الشهري")

        val docNumber = allocateNextDocNumber(DocumentType.DEPRECIATION_RUN.name, periodYear)
        val docId = UuidUtils.newTimeOrderedId()

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.DEPRECIATION_RUN.name,
            fiscalYear = periodYear,
            docNumber = docNumber,
            partyId = AppDatabase.WALK_IN_CASH_PARTY_ID,
            dateEpochDay = dateEpochDay,
            currency = CurrencyCode.FUNCTIONAL.name,
            exchangeRateMicros = ExchangeRate.SCALE_MICROS,
            totalMinor = amountToDepreciate,
            totalBaseMinor = amountToDepreciate,
            status = DocumentStatus.POSTED.name,
            notes = "إهلاك الأصل ${asset.name} لشهر $periodMonth/$periodYear",
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)

        val draft = PostingRules.createDepreciationDraft(
            depreciationAmountMinor = amountToDepreciate,
            dateEpochDay = dateEpochDay,
            memo = "إهلاك شهري لأصل ${asset.name}"
        )
        val entryId = persistJournalDraft(docId, docNumber, draft)

        db.assetDao().insertDepreciationRun(
            DepreciationRunEntity(
                id = UuidUtils.newTimeOrderedId(),
                periodYear = periodYear,
                periodMonth = periodMonth,
                assetId = assetId,
                journalEntryId = entryId,
                depreciationAmountMinor = amountToDepreciate
            )
        )
        db.assetDao().incrementAccumulatedDepreciation(assetId, amountToDepreciate)

        recordAuditLog("ASSET", assetId, "DEPRECIATION_RUN", null, "Depreciated $amountToDepreciate YER for $periodYear/$periodMonth")
        if (enableInvariantValidation) invariants.verifyAll()
        true
    }

    /**
     * IAS 21 Periodic Revaluation (D.1):
     * Revalues foreign monetary items (1101/1102 Treasury, 1201 Receivables, 2101 Payables).
     *
     * Invariant: Non-monetary items (Fixed Assets 1501, Inventory 1401, Partner Capital 3101) MUST NEVER be revalued.
     *
     * Delta calculation:
     * - For Assets (1101/1102 Treasury, 1201 Receivables):
     *   delta = (Current Market Rate in YER * foreign balance) - Book YER Balance
     *   If delta > 0: Gain -> DR Monetary Account, CR 4902 Unrealized FX Gain
     *   If delta < 0: Loss -> DR 5902 Unrealized FX Loss, CR Monetary Account
     * - For Liabilities (2101 Payables):
     *   delta = Book YER Balance - (Current Market Rate in YER * foreign balance)
     *   If delta > 0: Gain -> DR 2101 Payables, CR 4902 Unrealized FX Gain
     *   If delta < 0: Loss -> DR 5902 Unrealized FX Loss, CR 2101 Payables
     *
     * Revaluation document type: PERIODIC_REVALUATION (REV).
     */
    suspend fun postPeriodicRevaluation(
        accountCode: String,
        partyId: String? = null,
        treasuryId: String? = null,
        fiscalYear: Int,
        dateEpochDay: Long,
        foreignCurrency: CurrencyCode,
        exchangeRate: ExchangeRate,
        rateZone: RateZone = RateZone.SANAA,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        notes: String? = null,
        idempotencyKey: String? = null
    ): DocumentEntity? = db.withTransaction {
        validatePeriodIsOpen(dateEpochDay)
        if (idempotencyKey != null) {
            val existingDocId = db.idempotencyDao().getDocIdForKey(idempotencyKey)
            if (existingDocId != null) return@withTransaction db.documentDao().getDocumentById(existingDocId)
        }

        // Strict Invariant: Non-monetary items MUST NEVER be revalued
        val monetaryAccounts = setOf(
            AccountConstants.CASH_VAULT,
            AccountConstants.BANKS_WALLETS,
            AccountConstants.ACCOUNTS_RECEIVABLE,
            AccountConstants.ACCOUNTS_PAYABLE
        )
        require(accountCode in monetaryAccounts) {
            "IAS 21 Violation: Account $accountCode is non-monetary and cannot be revalued. Non-monetary items (Fixed Assets 1501, Inventory 1401, Partner Capital 3101) must never be revalued under IAS 21."
        }
        require(foreignCurrency != CurrencyCode.FUNCTIONAL) {
            "Cannot revalue functional currency (${CurrencyCode.FUNCTIONAL.name})"
        }
        validateExchangeRateGuardrail(foreignCurrency, exchangeRate)

        val foreignBalance: Long
        val bookYerBalance: Long
        val deltaMinor: Long

        when (accountCode) {
            AccountConstants.CASH_VAULT, AccountConstants.BANKS_WALLETS -> {
                require(!treasuryId.isNullOrBlank()) { "Treasury account requires an explicit treasuryId" }
                val treasury = db.treasuryDao().getTreasuryById(treasuryId)
                    ?: error("Treasury $treasuryId not found")
                require(treasury.currency == foreignCurrency.name) {
                    "Treasury currency (${treasury.currency}) does not match revaluation currency (${foreignCurrency.name})"
                }
                foreignBalance = db.journalDao().getNetOrigBalanceForTreasury(treasuryId, dateEpochDay)
                bookYerBalance = db.journalDao().getNetDebitBalanceForTreasury(treasuryId, dateEpochDay)
                val currentMarketYer = exchangeRate.convert(foreignBalance)
                deltaMinor = currentMarketYer - bookYerBalance
            }
            AccountConstants.ACCOUNTS_RECEIVABLE -> {
                require(!partyId.isNullOrBlank()) { "Accounts Receivable requires an explicit partyId" }
                foreignBalance = db.journalDao().getPartyReceivableOrigBalance(partyId, foreignCurrency.name, dateEpochDay)
                bookYerBalance = db.journalDao().getPartyReceivableBaseBalanceByCurrency(partyId, foreignCurrency.name, dateEpochDay)
                val currentMarketYer = exchangeRate.convert(foreignBalance)
                deltaMinor = currentMarketYer - bookYerBalance
            }
            AccountConstants.ACCOUNTS_PAYABLE -> {
                require(!partyId.isNullOrBlank()) { "Accounts Payable requires an explicit partyId" }
                foreignBalance = db.journalDao().getPartyPayableOrigBalance(partyId, foreignCurrency.name, dateEpochDay)
                bookYerBalance = db.journalDao().getPartyPayableBaseBalanceByCurrency(partyId, foreignCurrency.name, dateEpochDay)
                val currentMarketYer = exchangeRate.convert(foreignBalance)
                // For liabilities: gain if book > market, loss if market > book
                deltaMinor = bookYerBalance - currentMarketYer
            }
            else -> error("Unsupported monetary account $accountCode")
        }

        val isTreasuryAccount = accountCode == AccountConstants.CASH_VAULT ||
            accountCode == AccountConstants.BANKS_WALLETS
        // Zero delta exemption; for non-treasury accounts also skip zero foreign balance.
        // Foreign treasuries with 0.00 foreign balance but residual local YER balance
        // (deltaMinor = 0 - bookYerBalance != 0) are revalued so their local balance clears to 0.00 accurately.
        if (deltaMinor == 0L || (!isTreasuryAccount && foreignBalance == 0L)) {
            return@withTransaction null
        }

        val memo = notes ?: when {
            treasuryId != null -> "إعادة تقييم دوري لخزينة $treasuryId بسعر ${exchangeRate.rateMicros / ExchangeRate.SCALE_MICROS} ر.ي/$foreignCurrency"
            accountCode == AccountConstants.ACCOUNTS_RECEIVABLE -> "إعادة تقييم دوري لذمم مدينة للعميل $partyId بسعر ${exchangeRate.rateMicros / ExchangeRate.SCALE_MICROS} ر.ي/$foreignCurrency"
            else -> "إعادة تقييم دوري لذمم دائنة للمورد $partyId بسعر ${exchangeRate.rateMicros / ExchangeRate.SCALE_MICROS} ر.ي/$foreignCurrency"
        }

        val draft = PostingRules.createPeriodicRevaluationDraft(
            accountCode = accountCode,
            partyId = partyId,
            treasuryId = treasuryId,
            deltaMinor = deltaMinor,
            currency = foreignCurrency,
            exchangeRate = exchangeRate,
            dateEpochDay = dateEpochDay,
            memo = memo
        )

        val docNumber = allocateNextDocNumber(DocumentType.PERIODIC_REVALUATION.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()
        val absDelta = Math.abs(deltaMinor)

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.PERIODIC_REVALUATION.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = partyId ?: AppDatabase.WALK_IN_CASH_PARTY_ID,
            dateEpochDay = dateEpochDay,
            currency = foreignCurrency.name,
            exchangeRateMicros = exchangeRate.rateMicros,
            rateZone = rateZone.name,
            rateSource = rateSource.name,
            totalMinor = absDelta,
            totalBaseMinor = absDelta,
            status = DocumentStatus.POSTED.name,
            notes = memo,
            createdAt = System.currentTimeMillis()
        )

        db.documentDao().insertDocument(docEntity)
        persistJournalDraft(docId, docNumber, draft)

        recordAuditLog("DOCUMENT", docId, "POST_REVALUATION", null, "Posted periodic revaluation #$docNumber for $accountCode, delta: $deltaMinor YER")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }

        if (enableInvariantValidation) {
            invariants.verifyAll()
        }

        docEntity
    }

    /**
     * Voids a posted document by generating an exact compensatory REVERSAL entry.
     * Original entry remains forever in the ledger.
     */
    suspend fun voidDocument(
        docId: String,
        reversalDateEpochDay: Long,
        reason: String
    ): Boolean = db.withTransaction {
        validatePeriodIsOpen(reversalDateEpochDay)

        val doc = db.documentDao().getDocumentById(docId) ?: error("Document $docId not found")
        if (doc.status == DocumentStatus.VOIDED.name) return@withTransaction false

        val entries = db.journalDao().getEntriesForDocument(docId)
        val normalEntry = entries.firstOrNull { it.type == JournalEntryType.NORMAL.name }
            ?: error("Normal journal entry for document $docId not found")

        val originalLines = db.journalDao().getLinesForEntry(normalEntry.id)
        val draftLines = originalLines.map { line ->
            JournalDraftLine(
                lineNo = line.lineNo,
                accountCode = line.accountCode,
                partyId = line.partyId,
                treasuryId = line.treasuryId,
                origMinor = line.origMinor,
                currency = CurrencyCode.fromString(line.currency),
                exchangeRateMicros = line.exchangeRateMicros,
                baseDebitMinor = line.baseDebitMinor,
                baseCreditMinor = line.baseCreditMinor,
                memo = line.memo
            )
        }

        val reversalDraft = PostingRules.createReversalDraft(
            originalLines = draftLines,
            reversalDateEpochDay = reversalDateEpochDay,
            reversalMemo = "قيد عكسي للمستند ${doc.type} #${doc.docNumber}: $reason"
        )

        // Persist reversal entry with the next sequence entry number
        persistJournalDraft(docId, doc.docNumber, reversalDraft, reversalOfEntryId = normalEntry.id)

        // Update document status to VOIDED
        val updatedDoc = doc.copy(status = DocumentStatus.VOIDED.name)
        db.documentDao().updateDocument(updatedDoc)

        // If purchase invoice had linked payment vouchers (e.g. cash settlement from treasury), void them too
        if (doc.type == DocumentType.PURCHASE_INVOICE.name) {
            val activeAllocs = db.allocationDao().getActiveAllocationsForInvoice(docId)
            activeAllocs.forEach { alloc ->
                val paymentDoc = db.documentDao().getDocumentById(alloc.paymentDocId)
                if (paymentDoc != null && paymentDoc.status == DocumentStatus.POSTED.name) {
                    val payEntries = db.journalDao().getEntriesForDocument(paymentDoc.id)
                    val payNormalEntry = payEntries.firstOrNull { it.type == JournalEntryType.NORMAL.name }
                    if (payNormalEntry != null) {
                        val payOriginalLines = db.journalDao().getLinesForEntry(payNormalEntry.id)
                        val payDraftLines = payOriginalLines.map { line ->
                            JournalDraftLine(
                                lineNo = line.lineNo,
                                accountCode = line.accountCode,
                                partyId = line.partyId,
                                treasuryId = line.treasuryId,
                                origMinor = line.origMinor,
                                currency = CurrencyCode.fromString(line.currency),
                                exchangeRateMicros = line.exchangeRateMicros,
                                baseDebitMinor = line.baseDebitMinor,
                                baseCreditMinor = line.baseCreditMinor,
                                memo = line.memo
                            )
                        }
                        val payReversalDraft = PostingRules.createReversalDraft(
                            originalLines = payDraftLines,
                            reversalDateEpochDay = reversalDateEpochDay,
                            reversalMemo = "قيد عكسي لسند الصرف #${paymentDoc.docNumber} لإلغاء فاتورة المشتريات #${doc.docNumber}: $reason"
                        )
                        persistJournalDraft(paymentDoc.id, paymentDoc.docNumber, payReversalDraft, reversalOfEntryId = payNormalEntry.id)
                        db.documentDao().updateDocument(paymentDoc.copy(status = DocumentStatus.VOIDED.name))
                        recordAuditLog("DOCUMENT", paymentDoc.id, "VOID", paymentDoc.status, "Voided payment voucher #${paymentDoc.docNumber} linked to voided purchase invoice #${doc.docNumber}")
                    }
                }
            }
        }

        // Void allocations linked to this document
        db.allocationDao().voidAllocationsForDoc(docId)

        // If card sales invoice was voided, return stock
        if (doc.type == DocumentType.SALES_INVOICE.name) {
            val items = db.documentDao().getItemsForDocument(docId)
            items.forEach { itm ->
                itm.packageId?.let { pkgId ->
                    db.cardPackageDao().insertStockMovement(
                        StockMovementEntity(
                            id = UuidUtils.newTimeOrderedId(),
                            packageId = pkgId,
                            docId = docId,
                            type = "RETURN",
                            quantity = itm.quantity,
                            movementDateEpochDay = reversalDateEpochDay,
                            createdAt = System.currentTimeMillis()
                        )
                    )
                }
            }
        }

        // If purchase invoice containing assets was voided, remove un-depreciated assets or dispose them
        if (doc.type == DocumentType.PURCHASE_INVOICE.name) {
            val assets = db.assetDao().getAllAssetsSync().filter { it.docId == docId }
            assets.forEach { ast ->
                db.assetDao().setAssetDisposed(ast.id, true)
                recordAuditLog("ASSET", ast.id, "VOID_PURCHASE", "isDisposed=false", "Disposed asset ${ast.name} due to voided purchase invoice $docId")
            }
        }

        // If credit note was voided, reverse the stock return
        if (doc.type == DocumentType.CREDIT_NOTE.name) {
            val movements = db.cardPackageDao().getAllStockMovementsSync().filter { it.docId == docId && it.type == "RETURN" }
            movements.forEach { mvt ->
                db.cardPackageDao().insertStockMovement(
                    StockMovementEntity(
                        id = UuidUtils.newTimeOrderedId(),
                        packageId = mvt.packageId,
                        docId = docId,
                        type = "ADJUST",
                        quantity = -mvt.quantity,
                        movementDateEpochDay = reversalDateEpochDay,
                        createdAt = System.currentTimeMillis()
                    )
                )
            }
        }

        recordAuditLog("DOCUMENT", docId, "VOID", doc.status, "Voided: $reason")
        if (enableInvariantValidation) invariants.verifyAll()
        true
    }

    /**
     * Amends an already POSTED sales invoice:
     * 1. Reverses original document via a full REVERSAL entry and marks original doc as VOIDED.
     * 2. Reverses any stock movements.
     * 3. Creates the amended document with incremented revision (originalDoc.revision + 1)
     *    and linked reversalOfDocId pointing to originalDocId.
     * 4. Enforces negative stock guardrail for the new items.
     * 5. Posts the new normal journal entry.
     * 6. Everything executed atomically within a single database transaction.
     */
    suspend fun amendSalesInvoice(
        originalDocId: String,
        newDateEpochDay: Long,
        newExchangeRate: ExchangeRate,
        newCardItems: List<SalesItemSpec>,
        newServiceItems: List<SalesItemSpec>,
        newNotes: String,
        reason: String,
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }

        val originalDoc = db.documentDao().getDocumentById(originalDocId)
            ?: error("Original document $originalDocId not found")
        require(originalDoc.status == DocumentStatus.POSTED.name) {
            "Can only amend POSTED documents (current status: ${originalDoc.status})"
        }

        // 1. Void the original document (generates REVERSAL entry and reverses stock movements)
        val voidSuccess = voidDocument(
            docId = originalDocId,
            reversalDateEpochDay = newDateEpochDay,
            reason = "تعديل المستند: $reason"
        )
        check(voidSuccess) { "Failed to void original document $originalDocId during amendment" }

        // 2. Validate period and exchange rates for new document
        validatePeriodIsOpen(newDateEpochDay)
        val currency = CurrencyCode.fromString(originalDoc.currency)
        validateExchangeRateGuardrail(currency, newExchangeRate)

        // 3. Stock inventory protection check for new items
        val org = db.organizationDao().getOrganizationSync()
        val allowNegative = org?.allowNegativeStock ?: false
        if (!allowNegative) {
            newCardItems.forEach { item ->
                item.packageId?.let { pkgId ->
                    val available = db.cardPackageDao().getStockBalance(pkgId)
                    if (available < item.quantity) {
                        error("Cannot sell ${item.quantity} cards of package $pkgId: available stock is only $available")
                    }
                }
            }
        }

        newCardItems.forEach { item ->
            requirePositiveQuantity(item.quantity, "كمية الكروت المباعة في الفاتورة المعدلة")
            requirePositiveUnitPrice(item.unitPriceMinor, "سعر بيع الكرت في الفاتورة المعدلة")
        }
        newServiceItems.forEach { item ->
            requirePositiveQuantity(item.quantity, "كمية الخدمة المباعة في الفاتورة المعدلة")
            requirePositiveUnitPrice(item.unitPriceMinor, "سعر بيع الخدمة في الفاتورة المعدلة")
        }

        val cardTotalOrig = newCardItems.fold(0L) { acc, it ->
            Math.addExact(acc, Math.multiplyExact(it.quantity.toLong(), it.unitPriceMinor))
        }
        val serviceTotalOrig = newServiceItems.fold(0L) { acc, it ->
            Math.addExact(acc, Math.multiplyExact(it.quantity.toLong(), it.unitPriceMinor))
        }
        val totalOrig = Math.addExact(cardTotalOrig, serviceTotalOrig)
        requirePositiveTotal(totalOrig, "إجمالي الفاتورة المعدلة")
        val totalBase = newExchangeRate.convert(totalOrig)

        val fiscalYear = com.example.core.time.FiscalCalendar.DEFAULT.fiscalYearOf(newDateEpochDay)
        val docNumber = allocateNextDocNumber(DocumentType.SALES_INVOICE.name, fiscalYear)
        val newDocId = UuidUtils.newTimeOrderedId()

        val amendedDocEntity = DocumentEntity(
            id = newDocId,
            type = DocumentType.SALES_INVOICE.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = originalDoc.partyId,
            dateEpochDay = newDateEpochDay,
            currency = originalDoc.currency,
            exchangeRateMicros = newExchangeRate.rateMicros,
            rateZone = originalDoc.rateZone,
            rateSource = originalDoc.rateSource,
            totalMinor = totalOrig,
            totalBaseMinor = totalBase,
            status = DocumentStatus.POSTED.name,
            notes = newNotes,
            reversalOfDocId = originalDocId,
            revision = originalDoc.revision + 1,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(amendedDocEntity)

        // 4. Insert items
        val allItems = mutableListOf<DocumentItemEntity>()
        var itemIdx = 0
        newCardItems.forEach { item ->
            allItems.add(
                DocumentItemEntity(
                    id = UuidUtils.newTimeOrderedId(),
                    docId = newDocId,
                    itemIndex = itemIdx++,
                    packageId = item.packageId,
                    description = item.description,
                    accountCode = AccountConstants.CARD_SALES_REVENUE,
                    quantity = item.quantity,
                    unitPriceMinor = item.unitPriceMinor,
                    totalMinor = Math.multiplyExact(item.quantity.toLong(), item.unitPriceMinor),
                    isAsset = false
                )
            )
            item.packageId?.let { pkgId ->
                db.cardPackageDao().insertStockMovement(
                    StockMovementEntity(
                        id = UuidUtils.newTimeOrderedId(),
                        packageId = pkgId,
                        docId = newDocId,
                        type = "SELL",
                        quantity = item.quantity,
                        movementDateEpochDay = newDateEpochDay,
                        createdAt = System.currentTimeMillis()
                    )
                )
            }
        }

        newServiceItems.forEach { item ->
            allItems.add(
                DocumentItemEntity(
                    id = UuidUtils.newTimeOrderedId(),
                    docId = newDocId,
                    itemIndex = itemIdx++,
                    packageId = null,
                    description = item.description,
                    accountCode = AccountConstants.DIRECT_SERVICE_REVENUE,
                    quantity = item.quantity,
                    unitPriceMinor = item.unitPriceMinor,
                    totalMinor = Math.multiplyExact(item.quantity.toLong(), item.unitPriceMinor),
                    isAsset = false
                )
            )
        }
        db.documentDao().insertItems(allItems)

        // 5. Post normal journal entry
        val draft = PostingRules.createSalesInvoiceDraft(
            partyId = originalDoc.partyId,
            cardTotalOrigMinor = cardTotalOrig,
            serviceTotalOrigMinor = serviceTotalOrig,
            currency = currency,
            exchangeRate = newExchangeRate,
            dateEpochDay = newDateEpochDay,
            memo = "فاتورة مبيعات معدلة #${docNumber} (مراجعة ${amendedDocEntity.revision}) بديلة عن #${originalDoc.docNumber}: $newNotes"
        )
        persistJournalDraft(newDocId, docNumber, draft)

        recordAuditLog(
            entityType = "DOCUMENT",
            entityId = newDocId,
            action = "AMEND_DOCUMENT",
            before = "Doc ${originalDoc.type} #${originalDoc.docNumber} (rev ${originalDoc.revision})",
            after = "Amended as #${docNumber} (rev ${amendedDocEntity.revision})"
        )
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, newDocId, createdAt = System.currentTimeMillis())) }

        if (enableInvariantValidation) invariants.verifyAll()
        amendedDocEntity
    }

    /**
     * Quick Sale (بيع سريع):
     * Field agent workflow creating a Sales Invoice + Receipt Voucher + Allocation in a single atomic transaction.
     */
    suspend fun postQuickSale(
        partyId: String,
        packageId: String?,
        description: String,
        quantity: Int,
        unitPriceMinor: Long,
        cashPaidMinor: Long,
        treasuryId: String,
        fiscalYear: Int,
        dateEpochDay: Long,
        currency: CurrencyCode = CurrencyCode.YER,
        exchangeRate: ExchangeRate = ExchangeRate.parity(CurrencyCode.YER),
        notes: String = "",
        idempotencyKey: String? = null
    ): QuickSaleResult = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingInvId = db.idempotencyDao().getDocIdForKey("${key}_inv")
            if (existingInvId != null) {
                val existingInv = db.documentDao().getDocumentById(existingInvId)
                if (existingInv != null) {
                    val existingRcv = db.idempotencyDao().getDocIdForKey("${key}_rcv")?.let { rcvId ->
                        db.documentDao().getDocumentById(rcvId)
                    }
                    return@withTransaction QuickSaleResult(invoice = existingInv, receipt = existingRcv)
                }
            }
        }
        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(currency, exchangeRate)
        requirePositiveQuantity(quantity, "كمية البيع السريع")
        requirePositiveUnitPrice(unitPriceMinor, "سعر الوحدة في البيع السريع")
        requireNonNegative(cashPaidMinor, "المبلغ المدفوع نقداً في البيع السريع")

        // 1. Post Sales Invoice
        val invoice = postSalesInvoice(
            partyId = partyId,
            fiscalYear = fiscalYear,
            dateEpochDay = dateEpochDay,
            currency = currency,
            exchangeRate = exchangeRate,
            cardItems = listOf(SalesItemSpec(description, quantity, unitPriceMinor, packageId)),
            serviceItems = emptyList(),
            notes = if (notes.isBlank()) "بيع سريع: $description" else notes,
            idempotencyKey = idempotencyKey?.let { "${it}_inv" }
        )

        // 2. If cash paid, post customer receipt allocated to this invoice
        val receipt = if (cashPaidMinor > 0L) {
            val allocatedMinor = minOf(cashPaidMinor, invoice.totalMinor)
            postCustomerReceipt(
                partyId = partyId,
                treasuryId = treasuryId,
                fiscalYear = fiscalYear,
                dateEpochDay = dateEpochDay,
                amountOrigMinor = cashPaidMinor,
                currency = currency,
                exchangeRate = exchangeRate,
                allocations = listOf(InvoiceAllocationSpec(invoice.id, allocatedMinor)),
                notes = "سند قبض بيع فوري لفاتورة #${invoice.docNumber}",
                idempotencyKey = idempotencyKey?.let { "${it}_rcv" }
            )
        } else {
            null
        }

        QuickSaleResult(invoice = invoice, receipt = receipt)
    }

    /**
     * Credit Note (مرتجع مبيعات):
     * DR 4102 (Sales Returns), CR 1201 (Receivables).
     * Optional card stock return movement.
     */
    suspend fun postCreditNote(
        partyId: String,
        fiscalYear: Int,
        dateEpochDay: Long,
        currency: CurrencyCode,
        exchangeRate: ExchangeRate,
        amountOrigMinor: Long,
        returnPackageId: String? = null,
        returnQty: Int = 0,
        notes: String = "",
        rateZone: RateZone = RateZone.DEFAULT,
        rateSource: RateSource = RateSource.SYSTEM_DAILY,
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }
        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(currency, exchangeRate)
        requirePositiveTotal(amountOrigMinor, "مبلغ الإشعار الدائن")
        if (returnPackageId != null) {
            requirePositiveQuantity(returnQty, "كمية الكروت المرتجعة")
        }
        val docNumber = allocateNextDocNumber(DocumentType.CREDIT_NOTE.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()
        val baseMinor = exchangeRate.convert(amountOrigMinor)

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.CREDIT_NOTE.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = partyId,
            dateEpochDay = dateEpochDay,
            currency = currency.name,
            exchangeRateMicros = exchangeRate.rateMicros,
            rateZone = rateZone.name,
            rateSource = rateSource.name,
            totalMinor = amountOrigMinor,
            totalBaseMinor = baseMinor,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)

        val draft = PostingRules.createCreditNoteDraft(
            partyId = partyId,
            amountOrigMinor = amountOrigMinor,
            currency = currency,
            exchangeRate = exchangeRate,
            dateEpochDay = dateEpochDay,
            memo = "إشعار دائن مرتجع مبيعات #$docNumber"
        )
        persistJournalDraft(docId, docNumber, draft)

        if (returnPackageId != null && returnQty > 0) {
            db.cardPackageDao().insertStockMovement(
                StockMovementEntity(
                    id = UuidUtils.newTimeOrderedId(),
                    packageId = returnPackageId,
                    docId = docId,
                    type = "RETURN",
                    quantity = returnQty,
                    movementDateEpochDay = dateEpochDay,
                    createdAt = System.currentTimeMillis()
                )
            )
        }

        recordAuditLog("DOCUMENT", docId, "POST_CREDIT_NOTE", null, "Posted Credit Note #$docNumber")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }
        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Opening Balance Wizard Entry:
     * Balanced single compound entry for initial setup.
     */
    suspend fun postOpeningBalance(
        fiscalYear: Int,
        dateEpochDay: Long,
        lines: List<com.example.core.ledger.OpeningBalanceLineSpec>,
        notes: String = "",
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }
        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(CurrencyCode.FUNCTIONAL, ExchangeRate.parity(CurrencyCode.FUNCTIONAL))
        lines.forEach { line ->
            require(line.debitMinor >= 0L && line.creditMinor >= 0L) {
                "لا يمكن أن تكون قيمة المدين أو الدائن سالبة في القيد الافتتاحي (${line.accountCode})"
            }
            require(line.debitMinor > 0L || line.creditMinor > 0L) {
                "يجب أن يحتوي بند القيد الافتتاحي على قيمة موجبة للمدين أو الدائن (${line.accountCode})"
            }
        }
        val docNumber = allocateNextDocNumber(DocumentType.OPENING_BALANCE.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()

        val draft = PostingRules.createOpeningBalanceDraft(
            initialLines = lines,
            dateEpochDay = dateEpochDay,
            memo = if (notes.isBlank()) "قيد افتتاحي عام متوازن #$docNumber" else notes
        )
        val totalBase = draft.totalDebitMinor

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.OPENING_BALANCE.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = AppDatabase.WALK_IN_CASH_PARTY_ID,
            dateEpochDay = dateEpochDay,
            currency = CurrencyCode.FUNCTIONAL.name,
            exchangeRateMicros = ExchangeRate.SCALE_MICROS,
            totalMinor = totalBase,
            totalBaseMinor = totalBase,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)
        persistJournalDraft(docId, docNumber, draft)

        recordAuditLog("DOCUMENT", docId, "POST_OPENING_BALANCE", null, "Posted Opening Balance #$docNumber")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }
        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Asset Disposal:
     * Retires or sells a fixed asset, updating 1501, 1599, Treasury, and gain/loss.
     */
    suspend fun disposeAsset(
        assetId: String,
        disposalDateEpochDay: Long,
        salvageProceedsMinor: Long = 0L,
        treasuryId: String? = null,
        notes: String = "",
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }
        validatePeriodIsOpen(disposalDateEpochDay)
        validateExchangeRateGuardrail(CurrencyCode.FUNCTIONAL, ExchangeRate.parity(CurrencyCode.FUNCTIONAL))
        requireNonNegative(salvageProceedsMinor, "عائدات بيع/استبعاد الأصل")
        val asset = db.assetDao().getAssetById(assetId) ?: error("Asset $assetId not found")
        require(!asset.isDisposed) { "Asset $assetId is already disposed" }
        requireNonNegative(asset.salvageValueMinor, "القيمة التخريدية للأصل")

        val treasury = treasuryId?.let { db.treasuryDao().getTreasuryById(it) }
        val fiscalYear = java.time.LocalDate.ofEpochDay(disposalDateEpochDay).year
        val docNumber = allocateNextDocNumber("ASSET_DISPOSAL", fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()

        val draft = PostingRules.createAssetDisposalDraft(
            costMinor = asset.purchaseCostMinor,
            accumulatedDepreciationMinor = asset.accumulatedDepreciationMinor,
            salvageProceedsMinor = salvageProceedsMinor,
            treasuryGlCode = treasury?.glAccountCode,
            treasuryId = treasury?.id,
            dateEpochDay = disposalDateEpochDay,
            memo = "استبعاد أصل شبكة: ${asset.name}"
        )

        val docEntity = DocumentEntity(
            id = docId,
            type = "ASSET_DISPOSAL",
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = AppDatabase.WALK_IN_CASH_PARTY_ID,
            dateEpochDay = disposalDateEpochDay,
            currency = CurrencyCode.FUNCTIONAL.name,
            exchangeRateMicros = ExchangeRate.SCALE_MICROS,
            totalMinor = asset.purchaseCostMinor,
            totalBaseMinor = asset.purchaseCostMinor,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)
        persistJournalDraft(docId, docNumber, draft)

        db.assetDao().setAssetDisposed(assetId, true)
        recordAuditLog("ASSET", assetId, "DISPOSE", "isDisposed=false", "isDisposed=true, proceeds=$salvageProceedsMinor")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }
        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Cash Reconciliation (جرد الخزينة):
     * Reconciles physical count against book ledger balance.
     */
    suspend fun reconcileTreasuryCash(
        treasuryId: String,
        actualCountMinor: Long,
        fiscalYear: Int,
        dateEpochDay: Long,
        notes: String = "",
        rateZone: RateZone = RateZone.DEFAULT,
        idempotencyKey: String? = null
    ): DocumentEntity? = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                return@withTransaction db.documentDao().getDocumentById(existingDocId)
            }
        }
        validatePeriodIsOpen(dateEpochDay)
        requireNonNegative(actualCountMinor, "العد الفعلي للنقدية")
        val treasury = db.treasuryDao().getTreasuryById(treasuryId) ?: error("Treasury $treasuryId not found")
        val bookDebitBalance = db.journalDao().getNetOrigBalanceForTreasury(treasuryId)
        val discrepancyMinor = actualCountMinor - bookDebitBalance

        if (discrepancyMinor == 0L) return@withTransaction null // Perfectly matched, no entry needed

        val currency = CurrencyCode.fromString(treasury.currency)
        val rate = if (currency == CurrencyCode.FUNCTIONAL) {
            ExchangeRate.parity(CurrencyCode.FUNCTIONAL)
        } else {
            val rateEntity = db.currencyRateDao().getLatestRate(currency.name, rateZone.name, dateEpochDay)
            rateEntity?.let { ExchangeRate(currency, CurrencyCode.FUNCTIONAL, it.rateMicros) }
                ?: throw MissingExchangeRateException(currency, rateZone, dateEpochDay)
        }
        validateExchangeRateGuardrail(currency, rate)

        val docNumber = allocateNextDocNumber("CASH_RECONCILIATION", fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()
        val absOrig = kotlin.math.abs(discrepancyMinor)
        val absBase = rate.convert(absOrig)

        val draft = PostingRules.createCashReconciliationDraft(
            treasuryGlCode = treasury.glAccountCode,
            treasuryId = treasuryId,
            discrepancyMinor = discrepancyMinor,
            currency = currency,
            exchangeRate = rate,
            dateEpochDay = dateEpochDay,
            memo = "تسوية جرد صندوق ${treasury.name}"
        )

        val docEntity = DocumentEntity(
            id = docId,
            type = "CASH_RECONCILIATION",
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = AppDatabase.WALK_IN_CASH_PARTY_ID,
            dateEpochDay = dateEpochDay,
            currency = currency.name,
            exchangeRateMicros = rate.rateMicros,
            totalMinor = absOrig,
            totalBaseMinor = absBase,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)
        persistJournalDraft(docId, docNumber, draft)

        recordAuditLog("TREASURY", treasuryId, "RECONCILE", "book=$bookDebitBalance", "actual=$actualCountMinor, diff=$discrepancyMinor")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }
        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Distribute Dividends to Partners:
     * DR 3301 (Retained Earnings), CR 3201 (Partner Current).
     */
    suspend fun distributeDividends(
        totalDividendMinor: Long,
        partnerShares: List<com.example.core.ledger.PartnerDividendSpec>,
        fiscalYear: Int,
        dateEpochDay: Long,
        notes: String = "",
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }
        validatePeriodIsOpen(dateEpochDay)
        validateExchangeRateGuardrail(CurrencyCode.FUNCTIONAL, ExchangeRate.parity(CurrencyCode.FUNCTIONAL))
        requirePositiveTotal(totalDividendMinor, "إجمالي الأرباح الموزعة")
        require(partnerShares.isNotEmpty()) { "يجب تحديد حصص الشركاء لتوزيع الأرباح" }
        partnerShares.forEach { share ->
            requirePositiveTotal(share.amountMinor, "حصة الشريك من الأرباح (${share.partnerPartyId})")
        }
        val docNumber = allocateNextDocNumber(DocumentType.DIVIDEND_DISTRIBUTION.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()

        val draft = PostingRules.createDividendDistributionDraft(
            totalDividendMinor = totalDividendMinor,
            partnerShares = partnerShares,
            dateEpochDay = dateEpochDay,
            memo = "توزيع أرباح الشركاء لسنة $fiscalYear"
        )

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.DIVIDEND_DISTRIBUTION.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = AppDatabase.WALK_IN_CASH_PARTY_ID,
            dateEpochDay = dateEpochDay,
            currency = CurrencyCode.FUNCTIONAL.name,
            exchangeRateMicros = ExchangeRate.SCALE_MICROS,
            totalMinor = totalDividendMinor,
            totalBaseMinor = totalDividendMinor,
            status = DocumentStatus.POSTED.name,
            notes = notes,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)
        persistJournalDraft(docId, docNumber, draft)

        recordAuditLog("DIVIDEND", docId, "DISTRIBUTE_DIVIDENDS", null, "Distributed $totalDividendMinor YER")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = System.currentTimeMillis())) }
        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Year-End Closing Entry:
     * Clears all Revenue (4xxx) balances with Debits and Expense (5xxx) balances with Credits
     * Net transferred to 3301 (Retained Earnings).
     * Entry is of type CLOSING so income statements can filter it out.
     */
    suspend fun executeYearEndClosing(
        fiscalYear: Int,
        closingDateEpochDay: Long,
        memo: String = "",
        idempotencyKey: String? = null
    ): DocumentEntity = db.withTransaction {
        idempotencyKey?.let { key ->
            val existingDocId = db.idempotencyDao().getDocIdForKey(key)
            if (existingDocId != null) {
                val existing = db.documentDao().getDocumentById(existingDocId)
                if (existing != null) return@withTransaction existing
            }
        }
        validatePeriodIsOpen(closingDateEpochDay)
        validateExchangeRateGuardrail(CurrencyCode.FUNCTIONAL, ExchangeRate.parity(CurrencyCode.FUNCTIONAL))

        val existingClosingDocs = db.documentDao()
            .getDocumentsByTypeAndYear(DocumentType.CLOSING_ENTRY.name, fiscalYear)
            .filter { it.status == DocumentStatus.POSTED.name }
        require(existingClosingDocs.isEmpty()) {
            "تم تنفيذ الإقفال السنوي للسنة المالية $fiscalYear مسبقاً (سند #${existingClosingDocs.first().docNumber}) ولا يمكن تكراره."
        }

        // Read all 4xxx and 5xxx net balances strictly up to closingDateEpochDay
        // so entries already posted in a subsequent year (e.g., Jan 2027) are never swept into 2026's closing.
        val accounts = db.accountDao().getAllAccountsSync()
        val netBalances = mutableMapOf<String, Long>()

        accounts.filter { it.code.startsWith("4") || it.code.startsWith("5") }.forEach { acc ->
            val netDebit = db.journalDao().getNetDebitBalanceForAccountAsOf(acc.code, closingDateEpochDay)
            if (netDebit != 0L) {
                netBalances[acc.code] = netDebit
            }
        }

        require(netBalances.isNotEmpty()) {
            "لا توجد أرصدة إيرادات أو مصاريف غير مقفلة للسنة المالية $fiscalYear حتى تاريخ الإقفال."
        }

        val draft = PostingRules.createClosingDraftFromNetBalances(
            netBalances = netBalances,
            dateEpochDay = closingDateEpochDay,
            memo = if (memo.isBlank()) "قيد إقفال سنوي للسنة المالية $fiscalYear" else memo
        )

        val docNumber = allocateNextDocNumber(DocumentType.CLOSING_ENTRY.name, fiscalYear)
        val docId = UuidUtils.newTimeOrderedId()
        val totalBase = draft.totalDebitMinor

        val docEntity = DocumentEntity(
            id = docId,
            type = DocumentType.CLOSING_ENTRY.name,
            fiscalYear = fiscalYear,
            docNumber = docNumber,
            partyId = AppDatabase.WALK_IN_CASH_PARTY_ID,
            dateEpochDay = closingDateEpochDay,
            currency = CurrencyCode.FUNCTIONAL.name,
            exchangeRateMicros = ExchangeRate.SCALE_MICROS,
            totalMinor = totalBase,
            totalBaseMinor = totalBase,
            status = DocumentStatus.POSTED.name,
            notes = memo,
            createdAt = System.currentTimeMillis()
        )
        db.documentDao().insertDocument(docEntity)
        persistJournalDraft(docId, docNumber, draft)

        // Close all 12 periods of the fiscal year
        val nowMs = System.currentTimeMillis()
        for (m in 1..12) {
            val p = db.fiscalPeriodDao().getPeriod(fiscalYear, m)
            if (p == null) {
                db.fiscalPeriodDao().insertPeriod(
                    FiscalPeriodEntity(
                        id = "FP_${fiscalYear}_${m.toString().padStart(2, '0')}",
                        year = fiscalYear,
                        month = m,
                        isClosed = true,
                        closedAt = nowMs
                    )
                )
            } else {
                db.fiscalPeriodDao().setPeriodClosed(fiscalYear, m, isClosed = true, closedAt = nowMs)
            }
        }

        recordAuditLog("DOCUMENT", docId, "EXECUTE_CLOSING", null, "Executed Year End Closing for $fiscalYear")
        idempotencyKey?.let { db.idempotencyDao().insertKey(IdempotencyKeyEntity(it, docId, createdAt = nowMs)) }
        if (enableInvariantValidation) invariants.verifyAll()
        docEntity
    }

    /**
     * Locks all 12 monthly periods of a fiscal year when all nominal (4xxx/5xxx) accounts
     * up to year-end are already zero (zero-activity or already zeroed year),
     * avoiding invalid empty journal entries while preserving full auditability.
     */
    suspend fun closeFiscalYearPeriodsOnly(
        fiscalYear: Int,
        closingDateEpochDay: Long,
        memo: String = ""
    ) = db.withTransaction {
        val accounts = db.accountDao().getAllAccountsSync()
        val hasOpenNominal = accounts
            .filter { it.code.startsWith("4") || it.code.startsWith("5") }
            .any { db.journalDao().getNetDebitBalanceForAccountAsOf(it.code, closingDateEpochDay) != 0L }
        require(!hasOpenNominal) {
            "توجد أرصدة إيرادات أو مصاريف غير مقفلة في السنة $fiscalYear؛ يجب تنفيذ قيد الإقفال السنوي الكامل."
        }

        val nowMs = System.currentTimeMillis()
        for (m in 1..12) {
            val p = db.fiscalPeriodDao().getPeriod(fiscalYear, m)
            if (p == null) {
                db.fiscalPeriodDao().insertPeriod(
                    FiscalPeriodEntity(
                        id = "FP_${fiscalYear}_${m.toString().padStart(2, '0')}",
                        year = fiscalYear,
                        month = m,
                        isClosed = true,
                        closedAt = nowMs
                    )
                )
            } else {
                db.fiscalPeriodDao().setPeriodClosed(fiscalYear, m, isClosed = true, closedAt = nowMs)
            }
        }

        recordAuditLog(
            entityType = "FISCAL_YEAR",
            entityId = "FY_$fiscalYear",
            action = "LOCK_ZERO_ACTIVITY_YEAR",
            before = null,
            after = memo.ifBlank { "Locked all 12 periods of zero-activity fiscal year $fiscalYear" }
        )
        if (enableInvariantValidation) invariants.verifyAll()
    }

    /**
     * Safely locks or re-opens a single monthly fiscal period (inserts row if absent) and records an audit log entry.
     */
    suspend fun setFiscalPeriodClosed(
        year: Int,
        month: Int,
        isClosed: Boolean,
        reason: String = ""
    ) = db.withTransaction {
        require(month in 1..12) { "رقم الشهر يجب أن يكون بين 1 و 12" }
        val nowMs = System.currentTimeMillis()
        val existing = db.fiscalPeriodDao().getPeriod(year, month)
        val beforeState = if (existing?.isClosed == true) "CLOSED" else "OPEN"
        if (existing == null) {
            db.fiscalPeriodDao().insertPeriod(
                FiscalPeriodEntity(
                    id = "FP_${year}_${month.toString().padStart(2, '0')}",
                    year = year,
                    month = month,
                    isClosed = isClosed,
                    closedAt = if (isClosed) nowMs else null
                )
            )
        } else {
            db.fiscalPeriodDao().setPeriodClosed(year, month, isClosed, if (isClosed) nowMs else null)
        }
        recordAuditLog(
            entityType = "FISCAL_PERIOD",
            entityId = "FP_${year}_${month.toString().padStart(2, '0')}",
            action = if (isClosed) "LOCK_PERIOD" else "REOPEN_PERIOD",
            before = beforeState,
            after = "${if (isClosed) "CLOSED" else "OPEN"}${if (reason.isNotBlank()) " | $reason" else ""}"
        )
    }

    /**
     * Stock Receive (استلام دفعة كروت جديدة):
     * Increases card quantity count. No financial journal entry (quantities only).
     */
    suspend fun receiveCardStock(
        packageId: String,
        quantity: Int,
        dateEpochDay: Long,
        notes: String = ""
    ) = db.withTransaction {
        validatePeriodIsOpen(dateEpochDay)
        requirePositiveQuantity(quantity, "كمية الكروت المستلمة")
        db.cardPackageDao().insertStockMovement(
            StockMovementEntity(
                id = UuidUtils.newTimeOrderedId(),
                packageId = packageId,
                docId = null,
                type = "RECEIVE",
                quantity = quantity,
                movementDateEpochDay = dateEpochDay,
                createdAt = System.currentTimeMillis()
            )
        )
        recordAuditLog("CARD_PACKAGE", packageId, "RECEIVE_STOCK", null, "Received $quantity cards. Notes: $notes")
    }

    /**
     * Stock Inventory Adjustment (تسوية جرد كميات كروت):
     */
    suspend fun adjustCardStock(
        packageId: String,
        adjustmentQty: Int,
        dateEpochDay: Long,
        reason: String
    ) = db.withTransaction {
        validatePeriodIsOpen(dateEpochDay)
        require(adjustmentQty != 0) { "كمية تسوية المخزون لا يمكن أن تكون صفراً" }
        require(reason.isNotBlank()) { "سبب تسوية المخزون إلزامي" }
        db.cardPackageDao().insertStockMovement(
            StockMovementEntity(
                id = UuidUtils.newTimeOrderedId(),
                packageId = packageId,
                docId = null,
                type = "ADJUST",
                quantity = adjustmentQty,
                movementDateEpochDay = dateEpochDay,
                createdAt = System.currentTimeMillis()
            )
        )
        recordAuditLog("CARD_PACKAGE", packageId, "ADJUST_STOCK", null, "Adjusted by $adjustmentQty cards. Reason: $reason")
    }

    private suspend fun validatePeriodIsOpen(dateEpochDay: Long) {
        val date = java.time.LocalDate.ofEpochDay(dateEpochDay)
        val year = date.year
        val month = date.monthValue

        val period = db.fiscalPeriodDao().getPeriod(year, month)
        if (period != null && period.isClosed) {
            throw IllegalStateException("Fiscal period $year/$month is closed. Cannot post or modify entries.")
        }
    }

    private fun validateExchangeRateGuardrail(currency: CurrencyCode, exchangeRate: ExchangeRate) {
        require(
            currency == CurrencyCode.FUNCTIONAL || (
                exchangeRate.rateMicros > 0L &&
                exchangeRate.toCurrency == CurrencyCode.FUNCTIONAL &&
                exchangeRate.fromCurrency == currency &&
                exchangeRate.rateMicros != ExchangeRate.SCALE_MICROS
            )
        ) {
            "Invalid foreign exchange rate supplied for functional ledger posting."
        }
    }

    private suspend fun allocateNextDocNumber(docType: String, fiscalYear: Int): Long {
        val currentSeq = db.numberSequenceDao().getSequence(docType, fiscalYear)
        val nextVal = if (currentSeq == null) {
            db.numberSequenceDao().insertSequence(NumberSequenceEntity(docType, fiscalYear, 2L))
            1L
        } else {
            val allocated = currentSeq.nextValue
            db.numberSequenceDao().updateNextValue(docType, fiscalYear, allocated + 1L)
            allocated
        }
        return nextVal
    }

    private suspend fun persistJournalDraft(
        docId: String,
        entryNumber: Long? = null,
        draft: JournalDraft,
        reversalOfEntryId: String? = null
    ): String {
        draft.assertBalanced()
        val entryId = UuidUtils.newTimeOrderedId()
        val actualEntryNumber = allocateNextDocNumber("JOURNAL_ENTRY", 0)

        val entryEntity = JournalEntryEntity(
            id = entryId,
            docId = docId,
            entryNumber = actualEntryNumber,
            entryDateEpochDay = draft.entryDateEpochDay,
            type = draft.type.name,
            memo = draft.memo,
            reversalOfEntryId = reversalOfEntryId,
            createdAt = System.currentTimeMillis()
        )
        db.journalDao().insertEntry(entryEntity)

        val lineEntities = draft.lines.map { line ->
            JournalLineEntity(
                id = UuidUtils.newTimeOrderedId(),
                entryId = entryId,
                lineNo = line.lineNo,
                accountCode = line.accountCode,
                partyId = line.partyId,
                treasuryId = line.treasuryId,
                origMinor = line.origMinor,
                currency = line.currency.name,
                exchangeRateMicros = line.exchangeRateMicros,
                baseDebitMinor = line.baseDebitMinor,
                baseCreditMinor = line.baseCreditMinor,
                memo = line.memo
            )
        }
        db.journalDao().insertLines(lineEntities)
        invariants.verifyEntry(entryId)
        return entryId
    }

    private suspend fun recordAuditLog(entityType: String, entityId: String, action: String, before: String?, after: String?) {
        db.auditLogDao().insertLog(
            AuditLogEntity(
                id = UuidUtils.newTimeOrderedId(),
                entityType = entityType,
                entityId = entityId,
                action = action,
                beforeJson = before,
                afterJson = after,
                timestamp = System.currentTimeMillis()
            )
        )
    }
}

data class SalesItemSpec(
    val description: String,
    val quantity: Int,
    val unitPriceMinor: Long,
    val packageId: String? = null
)

data class PurchaseItemSpec(
    val description: String,
    val accountCode: String,
    val quantity: Int,
    val unitPriceMinor: Long,
    val isAsset: Boolean = false,
    val usefulLifeMonths: Int? = null
) {
    val totalMinor: Long get() = Math.multiplyExact(quantity.toLong(), unitPriceMinor)
}

data class InvoiceAllocationSpec(
    val invoiceDocId: String,
    val allocatedOrigMinor: Long
)

enum class PaymentVoucherType {
    VENDOR_SETTLEMENT,
    DIRECT_ISP_SERVICE,
    OPERATING_EXPENSE,
    PARTNER_DRAWINGS
}

enum class PaymentSource {
    TREASURY,
    PARTNER_PERSONAL
}

data class QuickSaleResult(
    val invoice: DocumentEntity,
    val receipt: DocumentEntity?
)
