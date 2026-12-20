package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.data.card.CardStudioRepository
import com.example.data.card.CardTemplate
import com.example.data.card.PasswordPattern
import com.example.data.ledger.LedgerInvariants
import com.example.data.ledger.LedgerWriter
import com.example.data.ledger.SalesItemSpec
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PartyEntity
import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.sync.FirestoreAdapter
import com.example.data.sync.FirestoreSyncManager
import com.example.domain.usecase.BackupRestoreUseCase
import com.example.util.BackupShareHelper
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupFreezeFixTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var networkRepository: NetworkRepository
    private lateinit var backupRestoreUseCase: BackupRestoreUseCase
    private lateinit var invariants: LedgerInvariants

    private class InMemoryFirestoreAdapter : FirestoreAdapter {
        val store = mutableMapOf<String, Map<String, Any?>>()
        override fun isAvailable(): Boolean = true
        override suspend fun get(path: String): Map<String, Any?>? = store[path]
        override suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean) {
            store[path] = data
        }
        override suspend fun delete(path: String) {
            store.remove(path)
        }
        override suspend fun listCollection(collectionPath: String): List<Pair<String, Map<String, Any?>>> {
            val prefix = collectionPath.trim('/') + "/"
            return store.filterKeys { key ->
                key.startsWith(prefix) && !key.removePrefix(prefix).contains("/")
            }.map { (k, v) -> k.substringAfterLast("/") to v }
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.createInMemory(context)
        AppDatabase.installTriggers(db.openHelper.writableDatabase)
        AppDatabase.seedDefaultData(db.openHelper.writableDatabase)

        networkRepository = NetworkRepository(context)
        runBlocking { networkRepository.deleteAllDevices() }

        backupRestoreUseCase = BackupRestoreUseCase(
            db = db,
            deviceDao = networkRepository,
            networkRepository = networkRepository,
            context = context
        )
        invariants = LedgerInvariants(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun testHeavyStudioBackgroundOmittedFromExportWhilePreservingBatchesAndLocalBgFile() = runBlocking {
        val studioRepo = CardStudioRepository.getInstance(context)
        studioRepo.resetToDefaultTemplates()

        val bgDir = File(context.filesDir, "card_templates").apply { mkdirs() }
        val customTemplateId = "tpl_heavy_studio_01"
        val bgFile = File(bgDir, "template_${customTemplateId}_bg.png")
        // Write > 120 KB image (well above 64 KB cap)
        val heavyBytes = ByteArray(130 * 1024) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        bgFile.writeBytes(heavyBytes)

        val template = CardTemplate(
            id = customTemplateId,
            name = "قالب خلفيته ثقيلة",
            targetPackageProfile = "2G_15D",
            targetPackageName = "باقة 500",
            networkName = "شبكة الاختبار",
            priceText = "500 ر.ي",
            quotaText = "2 جيجا",
            validityText = "15 يوم",
            customBackgroundImagePath = bgFile.absolutePath,
            customBackgroundImageBase64 = "SHOULD_BE_STRIPPED"
        )
        studioRepo.saveTemplate(template)

        val batch = studioRepo.generateBatch(
            template = template,
            profileName = "2G_15D",
            count = 20,
            prefix = "77",
            usernameLength = 6,
            passwordPattern = PasswordPattern.SAME_AS_USERNAME
        )
        assertEquals(20, batch.cards.size)

        val exportResult = backupRestoreUseCase.exportDatabaseWithMetadata()
        val exportedJson = exportResult.json

        // Heavy background must not bloat the backup JSON payload
        assertTrue(
            "Exported JSON should remain compact (< 100 KB) even with 130 KB studio background, actual=${exportedJson.length}",
            exportedJson.length < 100 * 1024
        )
        assertTrue((exportResult.metadata.tableRowCounts["card_templates"] ?: 0) >= 1)
        assertTrue((exportResult.metadata.tableRowCounts["card_batches"] ?: 0) >= 1)

        val root = JSONObject(exportedJson)
        val exportedTemplates = root.getJSONArray("card_templates")
        var foundTemplateObj: JSONObject? = null
        for (i in 0 until exportedTemplates.length()) {
            val obj = exportedTemplates.getJSONObject(i)
            if (obj.optString("id") == customTemplateId) {
                foundTemplateObj = obj
                break
            }
        }
        assertNotNull(foundTemplateObj)
        assertTrue(
            "Heavy template customBackgroundImageBase64 must be omitted in export",
            foundTemplateObj?.optString("customBackgroundImageBase64", "").isNullOrEmpty()
        )

        val exportedBatches = root.getJSONArray("card_batches")
        assertTrue(exportedBatches.length() >= 1)
        for (i in 0 until exportedBatches.length()) {
            val bObj = exportedBatches.getJSONObject(i)
            val snap = bObj.optJSONObject("templateSnapshot")
            assertTrue(
                "Batch templateSnapshot must never duplicate customBackgroundImageBase64",
                snap?.optString("customBackgroundImageBase64", "").isNullOrEmpty()
            )
        }

        // Remove batch from memory/disk and restore from exported JSON while local heavy PNG stays on disk
        studioRepo.deleteBatch(batch.id)
        val restoreResult = backupRestoreUseCase.restoreDatabaseFromJson(exportedJson)
        assertTrue("Restore should succeed: ${restoreResult.exceptionOrNull()?.message}", restoreResult.isSuccess)

        val restoredBatch = studioRepo.getBatchesSync().firstOrNull { it.id == batch.id }
        assertNotNull("Card batch must be restored", restoredBatch)
        assertEquals(20, restoredBatch?.cards?.size)
        assertEquals(batch.cards.map { it.username }, restoredBatch?.cards?.map { it.username })

        val restoredTemplate = studioRepo.getTemplatesSync().firstOrNull { it.id == customTemplateId }
        assertNotNull(restoredTemplate)
        assertEquals(bgFile.absolutePath, restoredTemplate?.customBackgroundImagePath)
        assertTrue("Local heavy PNG file must remain preserved on disk", bgFile.exists())
        assertTrue("Invariants remain valid", invariants.verifyAll(failFast = false).isValid)
    }

    @Test
    fun testCompressedBackupRoundTripAndClipboardSafetyGuard() {
        val smallJson = """{"schemaVersion":1,"parties":[]}"""
        assertTrue("Small payload is safe for clipboard", BackupShareHelper.isSafeForClipboard(smallJson))

        val largeBuilder = StringBuilder(320 * 1024)
        largeBuilder.append("{\"schemaVersion\":1,\"items\":[")
        for (i in 0 until 4500) {
            if (i > 0) largeBuilder.append(',')
            largeBuilder.append("{\"id\":\"ITEM-$i\",\"label\":\"كارت شبكة سريع رقم $i\",\"val\":${i * 10}}")
        }
        largeBuilder.append("]}")
        val largeJson = largeBuilder.toString()
        assertTrue("Large payload exceeds 256 KB clipboard limit", largeJson.toByteArray().size > BackupShareHelper.SAFE_CLIPBOARD_MAX_BYTES)
        assertFalse("Clipboard guard must reject > 256 KB payloads", BackupShareHelper.isSafeForClipboard(largeJson))

        val gzFile = BackupShareHelper.createCompressedBackupFile(context, largeJson)
        assertTrue(gzFile.exists())
        assertTrue(gzFile.name.endsWith(".json.gz"))
        assertTrue(
            "GZIP file (${gzFile.length()}) should be significantly smaller than raw JSON (${largeJson.length})",
            gzFile.length() < largeJson.length / 2
        )

        val readGz = BackupShareHelper.readTextFromUri(context, Uri.fromFile(gzFile))
        assertTrue("Reading GZIP backup via content URI must succeed", readGz.isSuccess)
        assertEquals("Decompressed backup must match raw JSON exactly", largeJson, readGz.getOrNull())

        val plainFile = BackupShareHelper.createBackupFile(context, smallJson)
        val readPlain = BackupShareHelper.readTextFromUri(context, Uri.fromFile(plainFile))
        assertTrue("Reading plain JSON backup must succeed", readPlain.isSuccess)
        assertEquals(smallJson, readPlain.getOrNull())
    }

    @Test
    fun testCompactExportAndLegacyIndentedRestoreSha256Compatibility() = runBlocking {
        val writer = LedgerWriter(db, enableInvariantValidation = true)
        val party = PartyEntity("PARTY_SHA_01", "نقطة بيع الشا", "771111111", isCustomer = true)
        db.partyDao().insertParty(party)
        writer.postSalesInvoice(
            partyId = party.id,
            fiscalYear = 2026,
            dateEpochDay = 20010L,
            currency = CurrencyCode.YER,
            exchangeRate = ExchangeRate.parity(CurrencyCode.YER),
            cardItems = listOf(SalesItemSpec("فئة 500", 5, 250000L)),
            serviceItems = emptyList()
        )

        val compactJson = backupRestoreUseCase.exportDatabaseToJson()
        // Compact JSON does not include indented lines
        assertFalse("Export should produce compact JSON", compactJson.contains("\n  \"schemaVersion\""))

        // Build legacy toString(2) formatted backup and sign it with its own toString(2) hash
        val legacyRoot = JSONObject(compactJson)
        legacyRoot.remove("sha256")
        val legacyHashBytes = MessageDigest.getInstance("SHA-256")
            .digest(legacyRoot.toString(2).toByteArray(Charsets.UTF_8))
        val legacySha = legacyHashBytes.joinToString("") { "%02x".format(it) }
        legacyRoot.put("sha256", legacySha)
        val legacyIndentedJson = legacyRoot.toString(2)

        val legacyRestoreRes = backupRestoreUseCase.restoreDatabaseFromJson(legacyIndentedJson)
        assertTrue(
            "Legacy toString(2) backup SHA-256 verification must pass: ${legacyRestoreRes.exceptionOrNull()?.message}",
            legacyRestoreRes.isSuccess
        )

        // Tampered payload must be rejected
        val tamperedJson = compactJson.replace("نقطة بيع الشا", "نقطة مزورة")
        val tamperedRes = backupRestoreUseCase.restoreDatabaseFromJson(tamperedJson)
        assertTrue("Tampered payload must fail SHA-256 validation", tamperedRes.isFailure)
    }

    @Test
    fun testCloudSyncPushAndPullWithHeavyStudioImagesAndProgressReporting() = runBlocking {
        val passphrase = "StrongSyncPassword#2026"
        val uid = "uid_heavy_studio"
        val email = "owner@sammikrotik.ye"

        val writer = LedgerWriter(db, enableInvariantValidation = true)
        val party = PartyEntity("PARTY_SYNC_01", "وكيل المزامنة", "772222222", isCustomer = true)
        db.partyDao().insertParty(party)
        writer.postSalesInvoice(
            partyId = party.id,
            fiscalYear = 2026,
            dateEpochDay = 20020L,
            currency = CurrencyCode.YER,
            exchangeRate = ExchangeRate.parity(CurrencyCode.YER),
            cardItems = listOf(SalesItemSpec("فئة 200", 10, 200000L)),
            serviceItems = emptyList()
        )
        networkRepository.insertDevice(
            NetworkDevice(
                name = "راوتر المركز",
                ipAddress = "192.168.88.1",
                deviceType = DeviceType.ROUTER,
                status = DeviceStatus.ONLINE
            )
        )

        val studioRepo = CardStudioRepository.getInstance(context)
        studioRepo.resetToDefaultTemplates()
        val bgDir = File(context.filesDir, "card_templates").apply { mkdirs() }
        val heavyBgFile = File(bgDir, "template_tpl_heavy_sync_bg.png")
        heavyBgFile.writeBytes(ByteArray(150 * 1024) { (it % 251).toByte() })

        val template = CardTemplate(
            id = "tpl_heavy_sync",
            name = "قالب مزامنة ثقيل",
            targetPackageProfile = "1G_7D",
            customBackgroundImagePath = heavyBgFile.absolutePath
        )
        studioRepo.saveTemplate(template)
        val batch = studioRepo.generateBatch(
            template = template,
            profileName = "1G_7D",
            count = 15,
            prefix = "55",
            usernameLength = 6,
            passwordPattern = PasswordPattern.SAME_AS_USERNAME
        )

        val adapter = InMemoryFirestoreAdapter()
        val syncManager = FirestoreSyncManager(
            context = context,
            db = db,
            backupRestoreUseCase = backupRestoreUseCase,
            networkRepository = networkRepository,
            deviceDao = networkRepository,
            firestoreAdapter = adapter
        )

        val progressValues = mutableListOf<Float>()
        val pushRes = syncManager.syncPush(uid, email, passphrase) { _, pct ->
            progressValues.add(pct)
        }
        assertTrue("Cloud sync push must succeed: ${pushRes.exceptionOrNull()?.message}", pushRes.isSuccess)
        assertTrue("Progress callbacks should be emitted", progressValues.isNotEmpty())
        assertEquals(1.0f, progressValues.last(), 0.001f)

        // Wipe batch and device then pull back from cloud
        studioRepo.deleteBatch(batch.id)
        networkRepository.deleteAllDevices()

        val pullRes = syncManager.syncPull(uid, email, passphrase)
        assertTrue("Cloud sync pull must succeed: ${pullRes.exceptionOrNull()?.message}", pullRes.isSuccess)

        val restoredBatch = studioRepo.getBatchesSync().firstOrNull { it.id == batch.id }
        assertNotNull(restoredBatch)
        assertEquals(15, restoredBatch?.cards?.size)
        assertTrue(networkRepository.getAllDevices().any { it.name == "راوتر المركز" })
        assertTrue(invariants.verifyAll(failFast = false).isValid)
    }
}
