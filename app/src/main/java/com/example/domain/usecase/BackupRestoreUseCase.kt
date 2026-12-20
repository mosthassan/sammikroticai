package com.example.domain.usecase

import android.content.Context
import androidx.room.withTransaction
import com.example.data.ledger.LedgerInvariants
import com.example.data.local.AppDatabase
import com.example.data.local.dao.DeviceDao
import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.toBackupDto
import com.example.data.network.toNetworkConfig
import com.example.data.sync.BackupPayloadMetadata
import com.example.util.AppBackupData
import com.example.util.DataJsonHelper
import com.example.util.NetworkProfileBackupDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.annotation.Keep
import com.squareup.moshi.Json
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

@Keep
data class BackupExportResult(
    @param:Json(name = "json") val json: String,
    @param:Json(name = "metadata") val metadata: BackupPayloadMetadata
)

@Keep
data class LocalChangesSinceSyncReport(
    @param:Json(name = "lastSyncTimestampEpochMs") val lastSyncTimestampEpochMs: Long = 0L,
    @param:Json(name = "newerDocumentsCount") val newerDocumentsCount: Int = 0,
    @param:Json(name = "newerJournalEntriesCount") val newerJournalEntriesCount: Int = 0,
    @param:Json(name = "latestLocalChangeEpochMs") val latestLocalChangeEpochMs: Long = 0L
) {
    val hasNewerLocalData: Boolean
        get() = newerDocumentsCount > 0 || newerJournalEntriesCount > 0
}

class BackupRestoreUseCase(
    private val db: AppDatabase,
    private val deviceDao: DeviceDao? = null,
    private val networkRepository: NetworkRepository? = null,
    private val context: Context? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    private val invariants = LedgerInvariants(db)

    private val effectiveDeviceDao: DeviceDao?
        get() = deviceDao ?: networkRepository ?: context?.let { NetworkRepository.getInstance(it) }

    private val effectiveNetworkRepository: NetworkRepository?
        get() = networkRepository ?: (deviceDao as? NetworkRepository) ?: context?.let { NetworkRepository.getInstance(it) }

    suspend fun inspectLocalChangesSince(lastSyncTimestampEpochMs: Long): LocalChangesSinceSyncReport =
        withContext(ioDispatcher) {
            val allDocs = db.documentDao().getAllDocumentsSync()
            val allEntries = db.journalDao().getAllEntriesSync()
            val newerDocs = allDocs.filter { it.createdAt > lastSyncTimestampEpochMs }
            val newerEntries = allEntries.filter { it.createdAt > lastSyncTimestampEpochMs }
            val latestDocAt = allDocs.maxOfOrNull { it.createdAt } ?: 0L
            val latestEntryAt = allEntries.maxOfOrNull { it.createdAt } ?: 0L
            LocalChangesSinceSyncReport(
                lastSyncTimestampEpochMs = lastSyncTimestampEpochMs,
                newerDocumentsCount = newerDocs.size,
                newerJournalEntriesCount = newerEntries.size,
                latestLocalChangeEpochMs = maxOf(latestDocAt, latestEntryAt)
            )
        }

    suspend fun exportDatabaseToJson(): String = exportDatabaseWithMetadata().json

    suspend fun exportDatabaseWithMetadata(
        onProgress: ((String, Float) -> Unit)? = null
    ): BackupExportResult = withContext(ioDispatcher) {
        onProgress?.invoke("قراءة البيانات المحاسبية والأطراف...", 0.1f)
        val root = JSONObject()
        root.put("schemaVersion", 1)
        root.put("timestamp", System.currentTimeMillis())

        // 0. Organization (هوية المنشأة والشبكة)
        val org = db.organizationDao().getOrganizationSync()
        if (org != null) {
            val orgObj = JSONObject()
            orgObj.put("id", org.id)
            orgObj.put("name", org.name)
            orgObj.put("taxNumber", org.taxNumber)
            orgObj.put("functionalCurrency", org.functionalCurrency)
            orgObj.put("fiscalYearStartMonth", org.fiscalYearStartMonth)
            orgObj.put("isInitialized", org.isInitialized)
            orgObj.put("primaryRateZone", org.primaryRateZone)
            orgObj.put("equityShareMode", org.equityShareMode)
            orgObj.put("allowNegativeStock", org.allowNegativeStock)
            orgObj.put("timeZone", org.timeZone)
            orgObj.put("createdAt", org.createdAt)
            root.put("organization", orgObj)
        }

        // 1. Parties
        val partiesArr = JSONArray()
        db.partyDao().getAllPartiesSync().forEach { p ->
            val obj = JSONObject()
            obj.put("id", p.id)
            obj.put("name", p.name)
            obj.put("phone", p.phone)
            obj.put("isCustomer", p.isCustomer)
            obj.put("isVendor", p.isVendor)
            obj.put("isPartner", p.isPartner)
            obj.put("equityPercentageBasisPoints", p.equityPercentageBasisPoints)
            obj.put("creditLimitMinor", p.creditLimitMinor)
            obj.put("isActive", p.isActive)
            obj.put("createdAt", p.createdAt)
            obj.put("assignedAgentId", p.assignedAgentId ?: "")
            partiesArr.put(obj)
        }
        root.put("parties", partiesArr)

        // 2. Card Packages
        val pkgsArr = JSONArray()
        db.cardPackageDao().getAllPackagesSync().forEach { pkg ->
            val obj = JSONObject()
            obj.put("id", pkg.id)
            obj.put("name", pkg.name)
            obj.put("durationOrQuota", pkg.durationOrQuota)
            obj.put("wholesalePriceMinor", pkg.wholesalePriceMinor)
            obj.put("retailPriceMinor", pkg.retailPriceMinor)
            obj.put("isActive", pkg.isActive)
            pkgsArr.put(obj)
        }
        root.put("packages", pkgsArr)

        // 3. Treasuries (including inactive treasuries referenced by historical journal lines)
        val treasuriesArr = JSONArray()
        db.treasuryDao().getAllTreasuriesIncludingInactiveSync().forEach { tr ->
            val obj = JSONObject()
            obj.put("id", tr.id)
            obj.put("name", tr.name)
            obj.put("glAccountCode", tr.glAccountCode)
            obj.put("currency", tr.currency)
            obj.put("isActive", tr.isActive)
            obj.put("allowNegative", tr.allowNegative)
            treasuriesArr.put(obj)
        }
        root.put("treasuries", treasuriesArr)

        // 4. Documents
        val docsArr = JSONArray()
        db.documentDao().getAllDocumentsSync().forEach { d ->
            val obj = JSONObject()
            obj.put("id", d.id)
            obj.put("type", d.type)
            obj.put("fiscalYear", d.fiscalYear)
            obj.put("docNumber", d.docNumber)
            obj.put("partyId", d.partyId)
            obj.put("dateEpochDay", d.dateEpochDay)
            obj.put("currency", d.currency)
            obj.put("exchangeRateMicros", d.exchangeRateMicros)
            obj.put("rateZone", d.rateZone)
            obj.put("rateSource", d.rateSource)
            obj.put("totalMinor", d.totalMinor)
            obj.put("totalBaseMinor", d.totalBaseMinor)
            obj.put("status", d.status)
            obj.put("notes", d.notes)
            obj.put("reversalOfDocId", d.reversalOfDocId)
            obj.put("revision", d.revision)
            obj.put("createdAt", d.createdAt)
            docsArr.put(obj)
        }
        root.put("documents", docsArr)

        // 5. Document Items
        val itemsArr = JSONArray()
        db.documentDao().getAllDocumentItemsSync().forEach { itm ->
            val obj = JSONObject()
            obj.put("id", itm.id)
            obj.put("docId", itm.docId)
            obj.put("itemIndex", itm.itemIndex)
            obj.put("packageId", itm.packageId)
            obj.put("description", itm.description)
            obj.put("accountCode", itm.accountCode)
            obj.put("quantity", itm.quantity)
            obj.put("unitPriceMinor", itm.unitPriceMinor)
            obj.put("totalMinor", itm.totalMinor)
            obj.put("isAsset", itm.isAsset)
            itemsArr.put(obj)
        }
        root.put("document_items", itemsArr)

        // 6. Journal Entries
        val entriesArr = JSONArray()
        db.journalDao().getAllEntriesSync().forEach { je ->
            val obj = JSONObject()
            obj.put("id", je.id)
            obj.put("docId", je.docId)
            obj.put("entryNumber", je.entryNumber)
            obj.put("entryDateEpochDay", je.entryDateEpochDay)
            obj.put("type", je.type)
            obj.put("memo", je.memo)
            obj.put("reversalOfEntryId", je.reversalOfEntryId)
            obj.put("createdAt", je.createdAt)
            entriesArr.put(obj)
        }
        root.put("journal_entries", entriesArr)

        // 7. Journal Lines
        val linesArr = JSONArray()
        db.journalDao().getAllLinesSync().forEach { jl ->
            val obj = JSONObject()
            obj.put("id", jl.id)
            obj.put("entryId", jl.entryId)
            obj.put("lineNo", jl.lineNo)
            obj.put("accountCode", jl.accountCode)
            obj.put("partyId", jl.partyId)
            obj.put("treasuryId", jl.treasuryId)
            obj.put("origMinor", jl.origMinor)
            obj.put("currency", jl.currency)
            obj.put("exchangeRateMicros", jl.exchangeRateMicros)
            obj.put("baseDebitMinor", jl.baseDebitMinor)
            obj.put("baseCreditMinor", jl.baseCreditMinor)
            obj.put("memo", jl.memo)
            linesArr.put(obj)
        }
        root.put("journal_lines", linesArr)

        // 8. Allocations
        val allocArr = JSONArray()
        db.allocationDao().getAllActiveAllocationsSync().forEach { al ->
            val obj = JSONObject()
            obj.put("id", al.id)
            obj.put("paymentDocId", al.paymentDocId)
            obj.put("invoiceDocId", al.invoiceDocId)
            obj.put("allocatedOrigMinor", al.allocatedOrigMinor)
            obj.put("allocatedBaseMinor", al.allocatedBaseMinor)
            obj.put("exchangeGainLossMinor", al.exchangeGainLossMinor)
            obj.put("isVoided", al.isVoided)
            obj.put("createdAt", al.createdAt)
            allocArr.put(obj)
        }
        root.put("allocations", allocArr)

        // 9. Assets
        val assetsArr = JSONArray()
        db.assetDao().getAllAssetsSync().forEach { ast ->
            val obj = JSONObject()
            obj.put("id", ast.id)
            obj.put("docId", ast.docId)
            obj.put("name", ast.name)
            obj.put("purchaseDateEpochDay", ast.purchaseDateEpochDay)
            obj.put("purchaseCostMinor", ast.purchaseCostMinor)
            obj.put("salvageValueMinor", ast.salvageValueMinor)
            obj.put("usefulLifeMonths", ast.usefulLifeMonths)
            obj.put("accumulatedDepreciationMinor", ast.accumulatedDepreciationMinor)
            obj.put("isDisposed", ast.isDisposed)
            assetsArr.put(obj)
        }
        root.put("assets", assetsArr)

        // 10. Depreciation Runs
        val depRunsArr = JSONArray()
        db.assetDao().getAllDepreciationRunsSync().forEach { dr ->
            val obj = JSONObject()
            obj.put("id", dr.id)
            obj.put("periodYear", dr.periodYear)
            obj.put("periodMonth", dr.periodMonth)
            obj.put("assetId", dr.assetId)
            obj.put("journalEntryId", dr.journalEntryId)
            obj.put("depreciationAmountMinor", dr.depreciationAmountMinor)
            depRunsArr.put(obj)
        }
        root.put("depreciation_runs", depRunsArr)

        // 11. Number Sequences
        val seqArr = JSONArray()
        db.numberSequenceDao().getAllSequencesSync().forEach { sq ->
            val obj = JSONObject()
            obj.put("docType", sq.docType)
            obj.put("fiscalYear", sq.fiscalYear)
            obj.put("nextValue", sq.nextValue)
            seqArr.put(obj)
        }
        root.put("number_sequences", seqArr)

        // 12. Fiscal Periods
        val periodsArr = JSONArray()
        db.fiscalPeriodDao().getAllPeriodsSync().forEach { fp ->
            val obj = JSONObject()
            obj.put("id", fp.id)
            obj.put("year", fp.year)
            obj.put("month", fp.month)
            obj.put("isClosed", fp.isClosed)
            obj.put("closedAt", fp.closedAt)
            periodsArr.put(obj)
        }
        root.put("fiscal_periods", periodsArr)

        // 13. Currency Rates
        val ratesArr = JSONArray()
        db.currencyRateDao().getAllRatesSync().forEach { cr ->
            val obj = JSONObject()
            obj.put("id", cr.id)
            obj.put("currency", cr.currency)
            obj.put("zone", cr.zone)
            obj.put("rateMicros", cr.rateMicros)
            obj.put("effectiveDateEpochDay", cr.effectiveDateEpochDay)
            obj.put("createdAt", cr.createdAt)
            obj.put("createdBy", cr.createdBy)
            obj.put("reason", cr.reason)
            ratesArr.put(obj)
        }
        root.put("currency_rates", ratesArr)

        // 14. Stock Movements
        val stockArr = JSONArray()
        db.cardPackageDao().getAllStockMovementsSync().forEach { sm ->
            val obj = JSONObject()
            obj.put("id", sm.id)
            obj.put("packageId", sm.packageId)
            obj.put("docId", sm.docId)
            obj.put("type", sm.type)
            obj.put("quantity", sm.quantity)
            obj.put("movementDateEpochDay", sm.movementDateEpochDay)
            obj.put("createdAt", sm.createdAt)
            stockArr.put(obj)
        }
        root.put("stock_movements", stockArr)

        // 15. Network Devices
        val devArr = JSONArray()
        val devices = effectiveDeviceDao?.getAllDevices() ?: emptyList()
        val backupOwnerUid = runCatching {
            val ctx = context
            if (ctx != null && com.google.firebase.FirebaseApp.getApps(ctx).isNotEmpty()) {
                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
            } else ""
        }.getOrDefault("")
        devices.forEach { d ->
            val obj = JSONObject()
            obj.put("id", d.id)
            obj.put("name", d.name)
            obj.put("ipAddress", d.ipAddress)
            obj.put("deviceType", d.deviceType.name)
            obj.put("macAddress", d.macAddress)
            obj.put("towerLocation", d.towerLocation)
            obj.put("frequency", d.frequency)
            obj.put("channelWidth", d.channelWidth)
            obj.put("status", d.status.name)
            obj.put("notes", d.notes)
            obj.put("model", d.model)
            obj.put("managementPort", d.managementPort)
            obj.put("subnet", d.subnet)
            obj.put("credentials", d.credentials)
            if (d.password.isNotBlank() && backupOwnerUid.isNotBlank()) {
                val encryptedPass = com.example.util.DeviceCloudPasswordCrypto.encryptForAccount(
                    plainPassword = d.password,
                    ownerUid = backupOwnerUid,
                    deviceId = d.id
                )
                if (encryptedPass.isNotBlank()) {
                    obj.put("passwordEnc", encryptedPass)
                }
            }
            obj.put("vendor", d.vendor.name)
            obj.put("webManagementPort", d.webManagementPort)
            obj.put("interfaceName", d.interfaceName)
            obj.put("source", d.source)
            if (d.arpStatusText.isNotBlank()) obj.put("arpStatusText", d.arpStatusText)
            if (d.updatedAtEpochMs > 0L) obj.put("updatedAtEpochMs", d.updatedAtEpochMs)
            devArr.put(obj)
        }
        root.put("network_devices", devArr)

        // 16. Network Profile & FX Configuration
        val config = effectiveNetworkRepository?.config?.value
        val profile = config?.toBackupDto() ?: extractProfileFromPrefs()
        if (profile != null) {
            val profObj = JSONObject()
            profObj.put("networkName", profile.networkName)
            profObj.put("ownerName", profile.ownerName)
            profObj.put("location", profile.location)
            profObj.put("welcomeMessage", profile.welcomeMessage)
            profObj.put("supportPhone", profile.supportPhone)
            profObj.put("supportWhatsapp", profile.supportWhatsapp)
            profObj.put("mainRouterModel", profile.mainRouterModel)
            profObj.put("routerOsVersion", profile.routerOsVersion)
            profObj.put("hotspotDomain", profile.hotspotDomain)
            profObj.put("hotspotServerName", profile.hotspotServerName)
            profObj.put("adminPort", profile.adminPort)
            profObj.put("primaryDns", profile.primaryDns)
            profObj.put("secondaryDns", profile.secondaryDns)
            profObj.put("approvedSubnet", profile.approvedSubnet)
            profObj.put("rateZone", profile.rateZone)
            profObj.put("defaultUsdRateMicros", profile.defaultUsdRateMicros)
            profObj.put("defaultSarRateMicros", profile.defaultSarRateMicros)
            profObj.put("updatedAt", profile.updatedAt)
            root.put("network_profile", profObj)
        }

        // 17. Card Studio Templates (lightweight, omitting heavy custom background images > 64KB)
        // 18. Card Studio Batches (generated card numbers & profiles without image duplication)
        // 19. Saved Router Connection Profiles
        onProgress?.invoke("تجهيز أجهزة الشبكة وقوالب وكروت الاستديو...", 0.55f)
        var cardTemplatesCount = 0
        var cardBatchesCount = 0
        context?.let { ctx ->
            runCatching {
                val studioRepo = com.example.data.card.CardStudioRepository.getInstance(ctx)
                val templatesArr = studioRepo.exportTemplatesJsonArray(includeHeavyBackgrounds = false)
                cardTemplatesCount = templatesArr.length()
                root.put("card_templates", templatesArr)

                val batchesArr = studioRepo.exportBatchesJsonArray()
                cardBatchesCount = batchesArr.length()
                root.put("card_batches", batchesArr)
            }
            runCatching {
                val routerRepo = com.example.data.network.RouterProfilesRepository.getInstance(ctx)
                val routerBackupJson = routerRepo.exportEncryptedBackup()
                root.put("router_profiles", JSONObject(routerBackupJson))
            }
        }

        val tableRowCounts = mapOf(
            "documents" to docsArr.length(),
            "journal_entries" to entriesArr.length(),
            "journal_lines" to linesArr.length(),
            "parties" to partiesArr.length(),
            "packages" to pkgsArr.length(),
            "treasuries" to treasuriesArr.length(),
            "document_items" to itemsArr.length(),
            "allocations" to allocArr.length(),
            "assets" to assetsArr.length(),
            "currency_rates" to ratesArr.length(),
            "network_devices" to devArr.length(),
            "card_templates" to cardTemplatesCount,
            "card_batches" to cardBatchesCount
        )
        val totalRecords = tableRowCounts.values.sum() + (if (org != null) 1 else 0) + (if (profile != null) 1 else 0)
        val metadata = BackupPayloadMetadata(
            organizationName = org?.name ?: "",
            networkName = profile?.networkName ?: "",
            tableRowCounts = tableRowCounts,
            totalRecords = totalRecords
        )

        onProgress?.invoke("حساب البصمة الرقمية SHA-256...", 0.85f)
        val rawJson = root.toString()
        val hash = sha256(rawJson)
        val finalJson = if (rawJson.endsWith("}")) {
            rawJson.dropLast(1) + ",\"sha256\":\"$hash\"}"
        } else {
            root.put("sha256", hash)
            root.toString()
        }
        BackupExportResult(json = finalJson, metadata = metadata)
    }

    suspend fun restoreDatabaseFromJson(
        jsonString: String,
        onProgress: ((String, Float) -> Unit)? = null
    ): Result<String> = withContext(ioDispatcher) {
        com.example.data.sync.AutoCloudBackupCoordinator.enterSuppression()
        try {
            onProgress?.invoke("التحقق من البصمة الرقمية وهيكل النسخة...", 0.15f)
            val root = JSONObject(jsonString)
            val schemaVer = root.optInt("schemaVersion", -1)
            require(schemaVer == 1) { "Unsupported backup schema version: $schemaVer" }

            // Verify SHA-256 integrity if present (supports both compact v2 and legacy pretty-printed v1)
            if (root.has("sha256")) {
                val declaredHash = root.getString("sha256")
                root.remove("sha256")
                val compactMatches = sha256(root.toString()).equals(declaredHash, ignoreCase = true)
                val indentedMatches = if (!compactMatches) {
                    sha256(root.toString(2)).equals(declaredHash, ignoreCase = true)
                } else false
                require(compactMatches || indentedMatches) {
                    "فشل التحقق من البصمة الرقمية للنسخة الاحتياطية (SHA-256 Mismatch)"
                }
            }

            onProgress?.invoke("استعادة السجلات المحاسبية والتحقق من توازن IFRS...", 0.55f)
            db.withTransaction {
            val sdb = db.openHelper.writableDatabase

            // Temporarily disable SQLite update/delete triggers during clean bulk restore
            sdb.execSQL("DROP TRIGGER IF EXISTS prevent_journal_entries_update")
            sdb.execSQL("DROP TRIGGER IF EXISTS prevent_journal_entries_delete")
            sdb.execSQL("DROP TRIGGER IF EXISTS prevent_journal_lines_update")
            sdb.execSQL("DROP TRIGGER IF EXISTS prevent_journal_lines_delete")
            sdb.execSQL("DROP TRIGGER IF EXISTS prevent_currency_rates_update")
            sdb.execSQL("DROP TRIGGER IF EXISTS prevent_currency_rates_delete")

            sdb.execSQL("DELETE FROM journal_lines")
            sdb.execSQL("DELETE FROM journal_entries")
            sdb.execSQL("DELETE FROM document_items")
            sdb.execSQL("DELETE FROM allocations")
            sdb.execSQL("DELETE FROM documents")
            sdb.execSQL("DELETE FROM depreciation_runs")
            sdb.execSQL("DELETE FROM assets")
            sdb.execSQL("DELETE FROM stock_movements")
            sdb.execSQL("DELETE FROM card_packages")
            sdb.execSQL("DELETE FROM parties")
            sdb.execSQL("DELETE FROM treasury_accounts")
            sdb.execSQL("DELETE FROM fiscal_periods")
            sdb.execSQL("DELETE FROM number_sequences")
            sdb.execSQL("DELETE FROM idempotency_keys")
            sdb.execSQL("DELETE FROM audit_log")
            sdb.execSQL("DELETE FROM ai_training_examples")
            sdb.execSQL("DELETE FROM currency_rates")

            // 0. Restore Organization if present
            var restoredFunctionalCurrency: String? = null
            var restoredRateZone: String? = null
            if (root.has("organization")) {
                val orgObj = root.getJSONObject("organization")
                restoredFunctionalCurrency = orgObj.optString("functionalCurrency", "YER")
                restoredRateZone = orgObj.optString("primaryRateZone", "SANAA")
                sdb.execSQL("DELETE FROM organizations")
                val orgStmt = sdb.compileStatement("""
                    INSERT INTO organizations 
                    (id, name, taxNumber, functionalCurrency, fiscalYearStartMonth, isInitialized, primaryRateZone, equityShareMode, allowNegativeStock, timeZone, createdAt)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent())
                orgStmt.bindString(1, orgObj.getString("id"))
                orgStmt.bindString(2, orgObj.getString("name"))
                orgStmt.bindString(3, orgObj.optString("taxNumber", ""))
                orgStmt.bindString(4, restoredFunctionalCurrency)
                orgStmt.bindLong(5, orgObj.optLong("fiscalYearStartMonth", 1L))
                orgStmt.bindLong(6, if (orgObj.optBoolean("isInitialized", true)) 1L else 0L)
                orgStmt.bindString(7, restoredRateZone)
                orgStmt.bindString(8, orgObj.optString("equityShareMode", "DERIVED_FROM_CAPITAL"))
                orgStmt.bindLong(9, if (orgObj.optBoolean("allowNegativeStock", false)) 1L else 0L)
                orgStmt.bindString(10, orgObj.optString("timeZone", "Asia/Aden"))
                orgStmt.bindLong(11, orgObj.optLong("createdAt", System.currentTimeMillis()))
                orgStmt.executeInsert()
                orgStmt.close()
            }

            // 1. Restore Parties (using parameterized statement)
            val partiesArr = root.optJSONArray("parties") ?: JSONArray()
            var restoredWalkInCash = false
            val partyStmt = sdb.compileStatement("""
                INSERT INTO parties 
                (id, name, phone, isCustomer, isVendor, isPartner, equityPercentageBasisPoints, creditLimitMinor, isActive, createdAt, assignedAgentId)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until partiesArr.length()) {
                val p = partiesArr.getJSONObject(i)
                val partyId = p.getString("id")
                if (partyId == "WALK_IN_CASH") restoredWalkInCash = true
                partyStmt.clearBindings()
                partyStmt.bindString(1, partyId)
                partyStmt.bindString(2, p.optString("name", ""))
                partyStmt.bindString(3, p.optString("phone", ""))
                partyStmt.bindLong(4, if (p.optBoolean("isCustomer", false)) 1L else 0L)
                partyStmt.bindLong(5, if (p.optBoolean("isVendor", false)) 1L else 0L)
                partyStmt.bindLong(6, if (p.optBoolean("isPartner", false)) 1L else 0L)
                partyStmt.bindLong(7, p.optLong("equityPercentageBasisPoints", 0L))
                partyStmt.bindLong(8, p.optLong("creditLimitMinor", 0L))
                partyStmt.bindLong(9, if (p.optBoolean("isActive", true)) 1L else 0L)
                partyStmt.bindLong(10, p.optLong("createdAt", System.currentTimeMillis()))
                val assignedAgentId = p.optString("assignedAgentId", "").trim().takeIf { it.isNotBlank() }
                if (assignedAgentId != null) {
                    partyStmt.bindString(11, assignedAgentId)
                } else {
                    partyStmt.bindNull(11)
                }
                partyStmt.executeInsert()
            }
            partyStmt.close()
            if (!restoredWalkInCash) {
                sdb.execSQL(
                    """
                    INSERT OR IGNORE INTO parties
                    (id, name, phone, isCustomer, isVendor, isPartner, equityPercentageBasisPoints, creditLimitMinor, isActive, createdAt, assignedAgentId)
                    VALUES ('WALK_IN_CASH', 'عميل نقدي', '', 1, 0, 0, 0, 0, 1, ?, NULL)
                    """.trimIndent(),
                    arrayOf<Any>(System.currentTimeMillis())
                )
            }

            // 2. Restore Packages
            val pkgsArr = root.optJSONArray("packages") ?: JSONArray()
            val pkgStmt = sdb.compileStatement("""
                INSERT INTO card_packages 
                (id, name, durationOrQuota, wholesalePriceMinor, retailPriceMinor, isActive)
                VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until pkgsArr.length()) {
                val pkg = pkgsArr.getJSONObject(i)
                pkgStmt.clearBindings()
                pkgStmt.bindString(1, pkg.getString("id"))
                pkgStmt.bindString(2, pkg.optString("name", ""))
                pkgStmt.bindString(3, pkg.optString("durationOrQuota", ""))
                pkgStmt.bindLong(4, pkg.optLong("wholesalePriceMinor", 0L))
                pkgStmt.bindLong(5, pkg.optLong("retailPriceMinor", 0L))
                pkgStmt.bindLong(6, if (pkg.optBoolean("isActive", true)) 1L else 0L)
                pkgStmt.executeInsert()
            }
            pkgStmt.close()

            // 3. Restore Treasuries if present
            val treasuriesArr = root.optJSONArray("treasuries") ?: JSONArray()
            val trStmt = sdb.compileStatement("""
                INSERT INTO treasury_accounts 
                (id, name, glAccountCode, currency, isActive, allowNegative)
                VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until treasuriesArr.length()) {
                val tr = treasuriesArr.getJSONObject(i)
                trStmt.clearBindings()
                trStmt.bindString(1, tr.getString("id"))
                trStmt.bindString(2, tr.getString("name"))
                trStmt.bindString(3, tr.getString("glAccountCode"))
                trStmt.bindString(4, tr.getString("currency"))
                trStmt.bindLong(5, if (tr.optBoolean("isActive", true)) 1L else 0L)
                trStmt.bindLong(6, if (tr.optBoolean("allowNegative", false)) 1L else 0L)
                trStmt.executeInsert()
            }
            trStmt.close()
            if (treasuriesArr.length() == 0) {
                sdb.execSQL("INSERT OR IGNORE INTO treasury_accounts (id, name, glAccountCode, currency, isActive, allowNegative) VALUES ('TR_CASH_YER', 'الصندوق الرئيسي (ريال يمني)', '1101', 'YER', 1, 0)")
                sdb.execSQL("INSERT OR IGNORE INTO treasury_accounts (id, name, glAccountCode, currency, isActive, allowNegative) VALUES ('TR_CASH_SAR', 'صندوق الريال السعودي', '1102', 'SAR', 1, 0)")
                sdb.execSQL("INSERT OR IGNORE INTO treasury_accounts (id, name, glAccountCode, currency, isActive, allowNegative) VALUES ('TR_CASH_USD', 'صندوق الدولار الأمريكي', '1103', 'USD', 1, 0)")
            }

            // 4. Restore Documents
            val docsArr = root.optJSONArray("documents") ?: JSONArray()
            val docStmt = sdb.compileStatement("""
                INSERT INTO documents 
                (id, type, fiscalYear, docNumber, partyId, dateEpochDay, currency, exchangeRateMicros, rateZone, rateSource, totalMinor, totalBaseMinor, status, notes, reversalOfDocId, revision, createdAt)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until docsArr.length()) {
                val d = docsArr.getJSONObject(i)
                docStmt.clearBindings()
                docStmt.bindString(1, d.getString("id"))
                docStmt.bindString(2, d.getString("type"))
                docStmt.bindLong(3, d.getLong("fiscalYear"))
                docStmt.bindLong(4, d.getLong("docNumber"))
                docStmt.bindString(5, d.getString("partyId"))
                docStmt.bindLong(6, d.getLong("dateEpochDay"))
                docStmt.bindString(7, d.getString("currency"))
                docStmt.bindLong(8, d.getLong("exchangeRateMicros"))
                docStmt.bindString(9, d.optString("rateZone", "SANAA"))
                docStmt.bindString(10, d.optString("rateSource", "SYSTEM_DAILY"))
                docStmt.bindLong(11, d.getLong("totalMinor"))
                docStmt.bindLong(12, d.getLong("totalBaseMinor"))
                docStmt.bindString(13, d.getString("status"))
                docStmt.bindString(14, d.optString("notes", ""))
                if (d.isNull("reversalOfDocId")) docStmt.bindNull(15) else docStmt.bindString(15, d.getString("reversalOfDocId"))
                docStmt.bindLong(16, d.optLong("revision", 0L))
                docStmt.bindLong(17, d.optLong("createdAt", System.currentTimeMillis()))
                docStmt.executeInsert()
            }
            docStmt.close()

            // 5. Restore Document Items
            val itemsArr = root.optJSONArray("document_items") ?: JSONArray()
            val itemStmt = sdb.compileStatement("""
                INSERT INTO document_items 
                (id, docId, itemIndex, packageId, description, accountCode, quantity, unitPriceMinor, totalMinor, isAsset)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until itemsArr.length()) {
                val itm = itemsArr.getJSONObject(i)
                itemStmt.clearBindings()
                itemStmt.bindString(1, itm.getString("id"))
                itemStmt.bindString(2, itm.getString("docId"))
                itemStmt.bindLong(3, itm.getLong("itemIndex"))
                if (itm.isNull("packageId")) itemStmt.bindNull(4) else itemStmt.bindString(4, itm.getString("packageId"))
                itemStmt.bindString(5, itm.getString("description"))
                itemStmt.bindString(6, itm.getString("accountCode"))
                itemStmt.bindLong(7, itm.getLong("quantity"))
                itemStmt.bindLong(8, itm.getLong("unitPriceMinor"))
                itemStmt.bindLong(9, itm.getLong("totalMinor"))
                itemStmt.bindLong(10, if (itm.optBoolean("isAsset", false)) 1L else 0L)
                itemStmt.executeInsert()
            }
            itemStmt.close()

            // 6. Restore Journal Entries
            val entriesArr = root.optJSONArray("journal_entries") ?: JSONArray()
            val entryStmt = sdb.compileStatement("""
                INSERT INTO journal_entries 
                (id, docId, entryNumber, entryDateEpochDay, type, memo, reversalOfEntryId, createdAt)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until entriesArr.length()) {
                val je = entriesArr.getJSONObject(i)
                entryStmt.clearBindings()
                entryStmt.bindString(1, je.getString("id"))
                entryStmt.bindString(2, je.getString("docId"))
                entryStmt.bindLong(3, je.optLong("entryNumber", (i + 1).toLong()))
                entryStmt.bindLong(4, je.getLong("entryDateEpochDay"))
                entryStmt.bindString(5, je.optString("type", "NORMAL"))
                entryStmt.bindString(6, je.optString("memo", ""))
                if (je.isNull("reversalOfEntryId")) entryStmt.bindNull(7) else entryStmt.bindString(7, je.optString("reversalOfEntryId", ""))
                entryStmt.bindLong(8, je.optLong("createdAt", System.currentTimeMillis()))
                entryStmt.executeInsert()
            }
            entryStmt.close()

            // 7. Restore Journal Lines
            val linesArr = root.optJSONArray("journal_lines") ?: JSONArray()
            val lineStmt = sdb.compileStatement("""
                INSERT INTO journal_lines 
                (id, entryId, lineNo, accountCode, partyId, treasuryId, origMinor, currency, exchangeRateMicros, baseDebitMinor, baseCreditMinor, memo)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until linesArr.length()) {
                val jl = linesArr.getJSONObject(i)
                lineStmt.clearBindings()
                lineStmt.bindString(1, jl.getString("id"))
                lineStmt.bindString(2, jl.getString("entryId"))
                lineStmt.bindLong(3, jl.optLong("lineNo", (i + 1).toLong()))
                lineStmt.bindString(4, jl.getString("accountCode"))
                if (jl.isNull("partyId")) lineStmt.bindNull(5) else lineStmt.bindString(5, jl.optString("partyId", ""))
                if (jl.isNull("treasuryId")) lineStmt.bindNull(6) else lineStmt.bindString(6, jl.optString("treasuryId", ""))
                lineStmt.bindLong(7, jl.optLong("origMinor", 0L))
                lineStmt.bindString(8, jl.optString("currency", "YER"))
                lineStmt.bindLong(9, jl.optLong("exchangeRateMicros", 1_000_000L))
                lineStmt.bindLong(10, jl.optLong("baseDebitMinor", 0L))
                lineStmt.bindLong(11, jl.optLong("baseCreditMinor", 0L))
                lineStmt.bindString(12, jl.optString("memo", ""))
                lineStmt.executeInsert()
            }
            lineStmt.close()

            // 8. Restore Allocations
            val allocArr = root.optJSONArray("allocations") ?: JSONArray()
            val allocStmt = sdb.compileStatement("""
                INSERT INTO allocations 
                (id, paymentDocId, invoiceDocId, allocatedOrigMinor, allocatedBaseMinor, exchangeGainLossMinor, isVoided, createdAt)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until allocArr.length()) {
                val al = allocArr.getJSONObject(i)
                allocStmt.clearBindings()
                allocStmt.bindString(1, al.getString("id"))
                allocStmt.bindString(2, al.getString("paymentDocId"))
                allocStmt.bindString(3, al.getString("invoiceDocId"))
                allocStmt.bindLong(4, al.getLong("allocatedOrigMinor"))
                allocStmt.bindLong(5, al.getLong("allocatedBaseMinor"))
                allocStmt.bindLong(6, al.optLong("exchangeGainLossMinor", 0L))
                allocStmt.bindLong(7, if (al.optBoolean("isVoided", false)) 1L else 0L)
                allocStmt.bindLong(8, al.optLong("createdAt", System.currentTimeMillis()))
                allocStmt.executeInsert()
            }
            allocStmt.close()

            // 9. Restore Assets
            val assetsArr = root.optJSONArray("assets") ?: JSONArray()
            val assetStmt = sdb.compileStatement("""
                INSERT INTO assets 
                (id, docId, name, purchaseDateEpochDay, purchaseCostMinor, salvageValueMinor, usefulLifeMonths, accumulatedDepreciationMinor, isDisposed)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until assetsArr.length()) {
                val ast = assetsArr.getJSONObject(i)
                assetStmt.clearBindings()
                assetStmt.bindString(1, ast.getString("id"))
                assetStmt.bindString(2, ast.getString("docId"))
                assetStmt.bindString(3, ast.getString("name"))
                assetStmt.bindLong(4, ast.getLong("purchaseDateEpochDay"))
                assetStmt.bindLong(5, ast.getLong("purchaseCostMinor"))
                assetStmt.bindLong(6, ast.optLong("salvageValueMinor", 0L))
                assetStmt.bindLong(7, ast.getLong("usefulLifeMonths"))
                assetStmt.bindLong(8, ast.optLong("accumulatedDepreciationMinor", 0L))
                assetStmt.bindLong(9, if (ast.optBoolean("isDisposed", false)) 1L else 0L)
                assetStmt.executeInsert()
            }
            assetStmt.close()

            // 10. Restore Depreciation Runs
            val depRunsArr = root.optJSONArray("depreciation_runs") ?: JSONArray()
            val depStmt = sdb.compileStatement("""
                INSERT INTO depreciation_runs 
                (id, periodYear, periodMonth, assetId, journalEntryId, depreciationAmountMinor)
                VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until depRunsArr.length()) {
                val dr = depRunsArr.getJSONObject(i)
                depStmt.clearBindings()
                depStmt.bindString(1, dr.getString("id"))
                depStmt.bindLong(2, dr.getLong("periodYear"))
                depStmt.bindLong(3, dr.getLong("periodMonth"))
                depStmt.bindString(4, dr.getString("assetId"))
                depStmt.bindString(5, dr.getString("journalEntryId"))
                depStmt.bindLong(6, dr.getLong("depreciationAmountMinor"))
                depStmt.executeInsert()
            }
            depStmt.close()

            // 11. Restore Number Sequences (CRITICAL: prevents sequence collision on new documents)
            val seqArr = root.optJSONArray("number_sequences") ?: JSONArray()
            val seqStmt = sdb.compileStatement("""
                INSERT INTO number_sequences (docType, fiscalYear, nextValue)
                VALUES (?, ?, ?)
            """.trimIndent())
            for (i in 0 until seqArr.length()) {
                val sq = seqArr.getJSONObject(i)
                seqStmt.clearBindings()
                seqStmt.bindString(1, sq.getString("docType"))
                seqStmt.bindLong(2, sq.getLong("fiscalYear"))
                seqStmt.bindLong(3, sq.getLong("nextValue"))
                seqStmt.executeInsert()
            }
            seqStmt.close()

            // 12. Restore Fiscal Periods
            val periodsArr = root.optJSONArray("fiscal_periods") ?: JSONArray()
            val periodStmt = sdb.compileStatement("""
                INSERT INTO fiscal_periods (id, year, month, isClosed, closedAt)
                VALUES (?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until periodsArr.length()) {
                val fp = periodsArr.getJSONObject(i)
                periodStmt.clearBindings()
                periodStmt.bindString(1, fp.getString("id"))
                periodStmt.bindLong(2, fp.getLong("year"))
                periodStmt.bindLong(3, fp.getLong("month"))
                periodStmt.bindLong(4, if (fp.optBoolean("isClosed", false)) 1L else 0L)
                if (fp.isNull("closedAt")) periodStmt.bindNull(5) else periodStmt.bindLong(5, fp.getLong("closedAt"))
                periodStmt.executeInsert()
            }
            periodStmt.close()

            // 13. Restore Currency Rates
            val ratesArr = root.optJSONArray("currency_rates") ?: JSONArray()
            val rateStmt = sdb.compileStatement("""
                INSERT INTO currency_rates 
                (id, currency, zone, rateMicros, effectiveDateEpochDay, createdAt, createdBy, reason)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until ratesArr.length()) {
                val cr = ratesArr.getJSONObject(i)
                rateStmt.clearBindings()
                rateStmt.bindString(1, cr.getString("id"))
                rateStmt.bindString(2, cr.optString("currency", cr.optString("fromCurrency", "USD")))
                rateStmt.bindString(3, cr.optString("zone", "SANAA"))
                rateStmt.bindLong(4, cr.getLong("rateMicros"))
                rateStmt.bindLong(5, cr.getLong("effectiveDateEpochDay"))
                rateStmt.bindLong(6, cr.optLong("createdAt", cr.optLong("updatedAt", System.currentTimeMillis())))
                rateStmt.bindString(7, cr.optString("createdBy", "SYSTEM"))
                rateStmt.bindString(8, cr.optString("reason", ""))
                rateStmt.executeInsert()
            }
            rateStmt.close()

            // 14. Restore Stock Movements
            val stockArr = root.optJSONArray("stock_movements") ?: JSONArray()
            val stockStmt = sdb.compileStatement("""
                INSERT INTO stock_movements 
                (id, packageId, docId, type, quantity, movementDateEpochDay, createdAt)
                VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent())
            for (i in 0 until stockArr.length()) {
                val sm = stockArr.getJSONObject(i)
                stockStmt.clearBindings()
                stockStmt.bindString(1, sm.getString("id"))
                stockStmt.bindString(2, sm.getString("packageId"))
                if (sm.isNull("docId")) stockStmt.bindNull(3) else stockStmt.bindString(3, sm.getString("docId"))
                stockStmt.bindString(4, sm.getString("type"))
                stockStmt.bindLong(5, sm.getLong("quantity"))
                stockStmt.bindLong(6, sm.getLong("movementDateEpochDay"))
                stockStmt.bindLong(7, sm.optLong("createdAt", System.currentTimeMillis()))
                stockStmt.executeInsert()
            }
            stockStmt.close()

            // Re-install SQLite triggers
            AppDatabase.installTriggers(sdb)

            // Verify all mathematical and ledger invariants BEFORE committing SQLite or touching disk files
            invariants.verifyAll(failFast = true)
        }

        // Sync process-wide functional currency & primary rate zone with the restored organization
        if (root.has("organization")) {
            val orgObj = root.optJSONObject("organization")
            orgObj?.optString("functionalCurrency", "")?.trim()?.takeIf { it.isNotBlank() }?.let { curr ->
                runCatching {
                    com.example.core.model.CurrencyCode.FUNCTIONAL = com.example.core.model.CurrencyCode.valueOf(curr)
                }
            }
            orgObj?.optString("primaryRateZone", "")?.trim()?.takeIf { it.isNotBlank() }?.let { zone ->
                runCatching {
                    com.example.core.model.RateZone.DEFAULT = com.example.core.model.RateZone.valueOf(zone)
                }
            }
        }

        // Only restore non-SQLite files & preferences AFTER the SQLite transaction and IFRS invariants commit cleanly
        // 15. Restore Network Devices (preserve real timestamps & avoid hardcoded defaults)
        val devJsonArr = root.optJSONArray("network_devices") ?: root.optJSONArray("networkDevices")
        if (devJsonArr != null && devJsonArr.length() > 0) {
            val restoreOwnerUid = runCatching {
                val ctx = context
                if (ctx != null && com.google.firebase.FirebaseApp.getApps(ctx).isNotEmpty()) {
                    com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
                } else ""
            }.getOrDefault("")
            val restoredDevices = mutableListOf<NetworkDevice>()
            for (i in 0 until devJsonArr.length()) {
                val dObj = devJsonArr.getJSONObject(i)
                val rawId = dObj.optString("id", "").trim()
                val resolvedId = rawId.ifBlank { UUID.randomUUID().toString() }
                val typeStr = dObj.optString("deviceType", DeviceType.ACCESS_POINT.name)
                val vendorStr = dObj.optString("vendor", DeviceVendorProtocol.MIKROTIK_ROUTEROS.name)
                val parsedVendor = runCatching { DeviceVendorProtocol.valueOf(vendorStr) }
                    .getOrDefault(DeviceVendorProtocol.MIKROTIK_ROUTEROS)
                val statusStr = dObj.optString("status", DeviceStatus.UNCHECKED.name)
                val encPass = dObj.optString("passwordEnc", "").trim()
                val decryptedPass = if (encPass.isNotBlank() && restoreOwnerUid.isNotBlank()) {
                    com.example.util.DeviceCloudPasswordCrypto.decryptForAccount(
                        cipherPayload = encPass,
                        ownerUid = restoreOwnerUid,
                        deviceId = rawId.ifBlank { resolvedId }
                    )
                } else ""
                restoredDevices.add(
                    NetworkDevice(
                        id = resolvedId,
                        name = dObj.optString("name", "").trim().ifBlank {
                            dObj.optString("ipAddress", "جهاز ${i + 1}").trim()
                        },
                        ipAddress = dObj.optString("ipAddress", "0.0.0.0").trim(),
                        deviceType = runCatching { DeviceType.valueOf(typeStr) }.getOrDefault(DeviceType.ACCESS_POINT),
                        vendor = parsedVendor,
                        macAddress = dObj.optString("macAddress", "").trim(),
                        towerLocation = dObj.optString("towerLocation", "").trim(),
                        frequency = dObj.optString("frequency", "").trim(),
                        channelWidth = dObj.optString("channelWidth", "").trim(),
                        status = runCatching { DeviceStatus.valueOf(statusStr) }.getOrDefault(DeviceStatus.UNCHECKED),
                        notes = dObj.optString("notes", "").trim(),
                        model = dObj.optString("model", "").trim(),
                        managementPort = dObj.optInt("managementPort", parsedVendor.defaultPort),
                        subnet = dObj.optString("subnet", "").trim(),
                        credentials = dObj.optString("credentials", "").trim(),
                        password = decryptedPass,
                        webManagementPort = dObj.optInt("webManagementPort", 80),
                        interfaceName = dObj.optString("interfaceName", "").trim(),
                        source = dObj.optString("source", "استعادة نسخة احتياطية").trim(),
                        arpStatusText = dObj.optString("arpStatusText", "").trim(),
                        updatedAtEpochMs = dObj.optLong("updatedAtEpochMs", 0L).coerceAtLeast(0L)
                    )
                )
            }
            val repoDao = effectiveDeviceDao as? NetworkRepository
            if (repoDao != null) {
                repoDao.overwriteAllDevices(restoredDevices, stampMissingTimestamp = false)
            } else {
                effectiveDeviceDao?.deleteAllDevices()
                effectiveDeviceDao?.insertAll(restoredDevices)
            }
        }

        // 16. Restore Network Profile & FX Configuration
        val profObj = root.optJSONObject("network_profile") ?: root.optJSONObject("networkProfile")
        if (profObj != null) {
            val profileDto = NetworkProfileBackupDto(
                networkName = profObj.optString("networkName", ""),
                ownerName = profObj.optString("ownerName", ""),
                location = profObj.optString("location", ""),
                welcomeMessage = profObj.optString("welcomeMessage", ""),
                supportPhone = profObj.optString("supportPhone", ""),
                supportWhatsapp = profObj.optString("supportWhatsapp", ""),
                mainRouterModel = profObj.optString("mainRouterModel", ""),
                routerOsVersion = profObj.optString("routerOsVersion", ""),
                hotspotDomain = profObj.optString("hotspotDomain", ""),
                hotspotServerName = profObj.optString("hotspotServerName", ""),
                adminPort = profObj.optInt("adminPort", 8728),
                primaryDns = profObj.optString("primaryDns", "8.8.8.8"),
                secondaryDns = profObj.optString("secondaryDns", "1.1.1.1"),
                approvedSubnet = profObj.optString("approvedSubnet", ""),
                rateZone = profObj.optString("rateZone", "SANAA"),
                defaultUsdRateMicros = profObj.optLong("defaultUsdRateMicros", 535_000_000L),
                defaultSarRateMicros = profObj.optLong("defaultSarRateMicros", 140_500_000L),
                updatedAt = profObj.optLong("updatedAt", System.currentTimeMillis())
            )
            saveProfileToPrefs(profileDto)
            effectiveNetworkRepository?.restoreNetworkProfile(profileDto)
        }

        // 17 & 18. Restore Card Studio Templates, Custom Studio Background Images & Batches
        context?.let { ctx ->
            val templatesArr = root.optJSONArray("card_templates") ?: root.optJSONArray("cardTemplates")
            val batchesArr = root.optJSONArray("card_batches") ?: root.optJSONArray("cardBatches")
            if (templatesArr != null || batchesArr != null) {
                val studioRepo = com.example.data.card.CardStudioRepository.getInstance(ctx)
                if (templatesArr != null && templatesArr.length() > 0) {
                    studioRepo.restoreTemplatesFromJsonArray(templatesArr)
                }
                if (batchesArr != null) {
                    studioRepo.restoreBatchesFromJsonArray(batchesArr)
                }
            }
            val routerProfilesObj = root.optJSONObject("router_profiles")
            if (routerProfilesObj != null) {
                val routerRepo = com.example.data.network.RouterProfilesRepository.getInstance(ctx)
                routerRepo.restoreEncryptedBackup(routerProfilesObj.toString())
            }
        }

            onProgress?.invoke("اكتمال الاستعادة والتحقق المحاسبي ✓", 1.0f)
            Result.success("تمت استعادة كافة البيانات المحاسبية وقوالب تصميم الكروت ودفعاتها بنجاح 100%")
        } catch (e: CancellationException) {
            throw e
        } catch (oom: OutOfMemoryError) {
            Result.failure(IllegalStateException("حجم ملف النسخة الاحتياطية يتجاوز الذاكرة المتاحة على الجهاز", oom))
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            com.example.data.sync.AutoCloudBackupCoordinator.exitSuppression()
        }
    }

    suspend fun createBackupPayload(): AppBackupData {
        val rawJson = exportDatabaseToJson()
        return DataJsonHelper.parseBackupDataFromJson(rawJson)
    }

    suspend fun exportData(): String = exportDatabaseToJson()

    @Deprecated(
        message = "AppBackupData omits IFRS accounting tables; use restoreDatabaseFromJson(jsonString) instead."
    )
    suspend fun restoreBackup(payload: AppBackupData): Result<String> {
        throw UnsupportedOperationException(
            "استعادة النسخة الاحتياطية عبر AppBackupData غير مدعومة لحماية الجداول المحاسبية؛ استخدم restoreDatabaseFromJson(jsonString)."
        )
    }

    @Deprecated(
        message = "AppBackupData omits IFRS accounting tables; use restoreDatabaseFromJson(jsonString) instead."
    )
    suspend fun importData(payload: AppBackupData): Result<String> = restoreBackup(payload)

    suspend fun restoreBackup(jsonString: String): Result<String> = restoreDatabaseFromJson(jsonString)

    suspend fun importData(jsonString: String): Result<String> = restoreDatabaseFromJson(jsonString)

    private fun extractProfileFromPrefs(): NetworkProfileBackupDto? {
        val prefs = context?.getSharedPreferences("sammikrotik_network_prefs", Context.MODE_PRIVATE) ?: return null
        if (!prefs.contains("network_name") && !prefs.contains("networkName")) return null
        return NetworkProfileBackupDto(
            networkName = prefs.getString("network_name", null) ?: prefs.getString("networkName", "") ?: "",
            ownerName = prefs.getString("owner_name", null) ?: prefs.getString("ownerName", "") ?: "",
            location = prefs.getString("location", "") ?: "",
            welcomeMessage = prefs.getString("welcome_message", null) ?: prefs.getString("welcomeMessage", "") ?: "",
            supportPhone = prefs.getString("support_phone", null) ?: prefs.getString("supportPhone", "") ?: "",
            supportWhatsapp = prefs.getString("support_whatsapp", null) ?: prefs.getString("supportWhatsapp", "") ?: "",
            mainRouterModel = prefs.getString("main_router_model", null) ?: prefs.getString("mainRouterModel", "") ?: "",
            routerOsVersion = prefs.getString("router_os_version", null) ?: prefs.getString("routerOsVersion", "") ?: "",
            hotspotDomain = prefs.getString("hotspot_domain", null) ?: prefs.getString("hotspotDomain", "") ?: "",
            hotspotServerName = prefs.getString("hotspot_server_name", null) ?: prefs.getString("hotspotServerName", "") ?: "",
            adminPort = prefs.getInt("admin_port", prefs.getInt("adminPort", 8728)),
            primaryDns = prefs.getString("primary_dns", null) ?: prefs.getString("primaryDns", "8.8.8.8") ?: "8.8.8.8",
            secondaryDns = prefs.getString("secondary_dns", null) ?: prefs.getString("secondaryDns", "1.1.1.1") ?: "1.1.1.1",
            approvedSubnet = prefs.getString("approved_subnet", null) ?: prefs.getString("approvedSubnet", "") ?: "",
            rateZone = prefs.getString("rate_zone", null) ?: prefs.getString("rateZone", "SANAA") ?: "SANAA",
            defaultUsdRateMicros = prefs.getLong("default_usd_rate_micros", prefs.getLong("defaultUsdRateMicros", 535_000_000L)),
            defaultSarRateMicros = prefs.getLong("default_sar_rate_micros", prefs.getLong("defaultSarRateMicros", 140_500_000L)),
            updatedAt = prefs.getLong("updated_at", prefs.getLong("updatedAt", System.currentTimeMillis()))
        )
    }

    private fun saveProfileToPrefs(dto: NetworkProfileBackupDto) {
        context?.getSharedPreferences("sammikrotik_network_prefs", Context.MODE_PRIVATE)?.edit()
            ?.putString("network_name", dto.networkName)
            ?.putString("networkName", dto.networkName)
            ?.putString("owner_name", dto.ownerName)
            ?.putString("ownerName", dto.ownerName)
            ?.putString("location", dto.location)
            ?.putString("welcome_message", dto.welcomeMessage)
            ?.putString("welcomeMessage", dto.welcomeMessage)
            ?.putString("support_phone", dto.supportPhone)
            ?.putString("supportPhone", dto.supportPhone)
            ?.putString("support_whatsapp", dto.supportWhatsapp)
            ?.putString("supportWhatsapp", dto.supportWhatsapp)
            ?.putString("main_router_model", dto.mainRouterModel)
            ?.putString("mainRouterModel", dto.mainRouterModel)
            ?.putString("router_os_version", dto.routerOsVersion)
            ?.putString("routerOsVersion", dto.routerOsVersion)
            ?.putString("hotspot_domain", dto.hotspotDomain)
            ?.putString("hotspotDomain", dto.hotspotDomain)
            ?.putString("hotspot_server_name", dto.hotspotServerName)
            ?.putString("hotspotServerName", dto.hotspotServerName)
            ?.putInt("admin_port", dto.adminPort)
            ?.putInt("adminPort", dto.adminPort)
            ?.putString("primary_dns", dto.primaryDns)
            ?.putString("primaryDns", dto.primaryDns)
            ?.putString("secondary_dns", dto.secondaryDns)
            ?.putString("secondaryDns", dto.secondaryDns)
            ?.putString("approved_subnet", dto.approvedSubnet)
            ?.putString("approvedSubnet", dto.approvedSubnet)
            ?.putString("rate_zone", dto.rateZone)
            ?.putString("rateZone", dto.rateZone)
            ?.putLong("default_usd_rate_micros", dto.defaultUsdRateMicros)
            ?.putLong("defaultUsdRateMicros", dto.defaultUsdRateMicros)
            ?.putLong("default_sar_rate_micros", dto.defaultSarRateMicros)
            ?.putLong("defaultSarRateMicros", dto.defaultSarRateMicros)
            ?.putLong("updated_at", dto.updatedAt)
            ?.putLong("updatedAt", dto.updatedAt)
            ?.apply()
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        return hashBytes.joinToString("") { "%02x".format(it) }
    }
}
