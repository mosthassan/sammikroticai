package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.example.data.card.CardStudioRepository
import com.example.data.card.CardTemplate
import com.example.data.card.CardTemplateCloudRecord
import com.example.data.card.CardTemplateCloudSyncManager
import com.example.data.card.CardTemplateCloudTransport
import com.example.data.card.CardTemplateImageCodec
import com.example.data.card.TemplateSyncPhase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CardTemplateSyncAndCodecTest {

    private lateinit var context: Context

    private class FakeMultiTenantCloudTransport : CardTemplateCloudTransport {
        val storeByUid = mutableMapOf<String, MutableMap<String, CardTemplateCloudRecord>>()

        override suspend fun upsertTemplate(uid: String, record: CardTemplateCloudRecord) {
            val bucket = storeByUid.getOrPut(uid) { linkedMapOf() }
            bucket[record.templateId] = record
        }

        override suspend fun fetchAllTemplates(uid: String): List<CardTemplateCloudRecord> {
            return storeByUid[uid]?.values?.toList().orEmpty()
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "card_templates").deleteRecursively()
        File(context.filesDir, "card_templates.json").delete()
        File(context.filesDir, "card_templates.json.bak").delete()
        context.getSharedPreferences(CardTemplateCloudSyncManager.SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun createSyntheticBitmapFile(file: File, width: Int, height: Int, seedColor: Int): File {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(seedColor)
        val paint = Paint().apply { color = Color.CYAN; strokeWidth = 4f }
        for (i in 0 until width step 24) {
            canvas.drawLine(i.toFloat(), 0f, width - i.toFloat(), height.toFloat(), paint)
        }
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    @Test
    fun testWebpCompressionStaysStrictlyWithinFirestoreBudget() {
        val tempDir = File(context.cacheDir, "codec_test").apply { mkdirs() }
        val bigBg = createSyntheticBitmapFile(File(tempDir, "bg_big.png"), 1800, 1000, Color.parseColor("#0F172A"))
        val bigLogo = createSyntheticBitmapFile(File(tempDir, "logo_big.png"), 900, 900, Color.TRANSPARENT)

        val encodedBg = CardTemplateImageCodec.compressBackgroundToWebpBase64(bigBg)
        assertNotNull("Background WebP encoding must succeed", encodedBg)
        assertTrue(
            "Background raw WebP bytes (${encodedBg!!.rawByteSize}) must be <= 260 KB",
            encodedBg.rawByteSize <= CardTemplateImageCodec.MAX_BACKGROUND_BYTES
        )

        val encodedLogo = CardTemplateImageCodec.compressLogoToWebpBase64(bigLogo)
        assertNotNull("Logo WebP encoding must succeed", encodedLogo)
        assertTrue(
            "Logo raw WebP bytes (${encodedLogo!!.rawByteSize}) must be <= 60 KB",
            encodedLogo.rawByteSize <= CardTemplateImageCodec.MAX_LOGO_BYTES
        )

        val combinedBase64Chars = encodedBg.base64.length + encodedLogo.base64.length
        assertTrue(
            "Combined Base64 ($combinedBase64Chars chars) must stay safely under Firestore 1 MiB budget",
            combinedBase64Chars <= CardTemplateImageCodec.MAX_TOTAL_DOCUMENT_BASE64_CHARS
        )

        // Materialization round-trip
        val restoredBg = CardTemplateImageCodec.materializeBase64ToFile(
            encodedBg.base64,
            File(tempDir, "restored_bg.webp")
        )
        assertNotNull(restoredBg)
        assertTrue(restoredBg!!.exists() && restoredBg.length() > 0L)
        tempDir.deleteRecursively()
    }

    @Test
    fun testMultiTenantCloudSyncMaterializesBackgroundAndLogoAndIsolatesUsers() = runBlocking {
        val transport = FakeMultiTenantCloudTransport()
        val assetsDir = File(context.filesDir, "card_templates").apply { mkdirs() }
        val bgFile = createSyntheticBitmapFile(File(assetsDir, "tpl_vip_bg.png"), 800, 440, Color.parseColor("#1E1B4B"))
        val logoFile = createSyntheticBitmapFile(File(assetsDir, "tpl_vip_logo.png"), 300, 300, Color.parseColor("#0EA5E9"))

        // Tenant A saves and uploads custom template with background + logo
        val syncManagerA = CardTemplateCloudSyncManager(
            context = context,
            transport = transport,
            uidProvider = { "uid_tenant_A" }
        )
        val customTemplate = CardTemplate(
            id = "tpl_custom_vip_1",
            name = "قالب التميز السحابي",
            networkName = "شبكة النور",
            priceText = "500 ر.ي",
            customBackgroundImagePath = bgFile.absolutePath,
            logoImagePath = logoFile.absolutePath,
            showLogo = true,
            updatedAtMillis = 2_000_000L
        )

        val uploaded = syncManagerA.uploadSingleTemplate(customTemplate)
        assertTrue("Tenant A upload must succeed", uploaded)
        val cloudDoc = transport.storeByUid["uid_tenant_A"]?.get("tpl_custom_vip_1")
        assertNotNull(cloudDoc)
        assertEquals("uid_tenant_A", cloudDoc!!.ownerUid)
        assertNotNull("Background WebP Base64 must be uploaded", cloudDoc.backgroundWebpBase64)
        assertNotNull("Logo WebP Base64 must be uploaded", cloudDoc.logoWebpBase64)
        assertFalse("Device absolute paths must not leak to cloud JSON", cloudDoc.templateJson.contains(bgFile.absolutePath))

        // Simulate fresh device reinstall for Tenant A: wipe local assets, then pull
        assetsDir.deleteRecursively()
        val restoredForA = syncManagerA.syncBidirectional(localTemplates = emptyList())
        assertEquals(1, restoredForA.size)
        val hydrated = restoredForA.first()
        assertEquals("قالب التميز السحابي", hydrated.name)
        assertNotNull("Background must materialize locally on new phone", hydrated.customBackgroundImagePath)
        assertTrue(File(hydrated.customBackgroundImagePath!!).exists())
        assertNotNull("Logo must materialize locally on new phone", hydrated.logoImagePath)
        assertTrue(File(hydrated.logoImagePath!!).exists())
        assertEquals(TemplateSyncPhase.SYNCED, syncManagerA.syncStatus.value.phase)

        // Tenant B must NEVER see Tenant A's templates
        val syncManagerB = CardTemplateCloudSyncManager(
            context = context,
            transport = transport,
            uidProvider = { "uid_tenant_B" }
        )
        val pulledForB = syncManagerB.syncBidirectional(localTemplates = emptyList())
        assertTrue("Tenant B must have zero access to Tenant A templates", pulledForB.isEmpty())

        // Placeholder LOCAL_* UIDs must be rejected cleanly
        val localOnlyManager = CardTemplateCloudSyncManager(
            context = context,
            transport = transport,
            uidProvider = { "LOCAL_OFFLINE_999" }
        )
        assertNull(localOnlyManager.resolveValidatedUid())
        assertFalse(localOnlyManager.uploadSingleTemplate(customTemplate))
    }

    @Test
    fun testNonDestructiveMergeTimestampResolutionAndSoftDeleteTombstone() = runBlocking {
        val transport = FakeMultiTenantCloudTransport()
        val syncManager = CardTemplateCloudSyncManager(
            context = context,
            transport = transport,
            uidProvider = { "uid_merge_owner" }
        )

        val localOfflineOnly = CardTemplate(
            id = "tpl_offline_new",
            name = "قالب محلي جديد",
            updatedAtMillis = 5_000L
        )
        val localOlder = CardTemplate(
            id = "tpl_shared",
            name = "اسم قديم",
            updatedAtMillis = 3_000L
        )
        val localToBeDeleted = CardTemplate(
            id = "tpl_deleted_remotely",
            name = "سيُحذف",
            updatedAtMillis = 4_000L
        )

        // Seed remote with newer version of tpl_shared AND soft-delete tombstone for tpl_deleted_remotely
        val remoteNewerRecord = syncManager.buildCloudRecord(
            uid = "uid_merge_owner",
            template = localOlder.copy(name = "اسم محدّث من هاتف آخر", updatedAtMillis = 8_000L)
        )
        transport.upsertTemplate("uid_merge_owner", remoteNewerRecord)
        syncManager.uploadSoftDelete("tpl_deleted_remotely", deletedAtMillis = 9_000L)

        val merged = syncManager.syncBidirectional(
            localTemplates = listOf(localOfflineOnly, localOlder, localToBeDeleted)
        )

        // 1. Offline-only template preserved locally AND pushed to cloud
        assertTrue(merged.any { it.id == "tpl_offline_new" })
        assertNotNull(transport.storeByUid["uid_merge_owner"]?.get("tpl_offline_new"))

        // 2. Remote newer timestamp wins cleanly
        val resolvedShared = merged.firstOrNull { it.id == "tpl_shared" }
        assertNotNull(resolvedShared)
        assertEquals("اسم محدّث من هاتف آخر", resolvedShared!!.name)

        // 3. Soft-deleted tombstone removes template locally
        assertFalse(merged.any { it.id == "tpl_deleted_remotely" })
    }

    @Test
    fun testRepositoryAtomicPersistenceAndTenantReset() = runBlocking {
        val transport = FakeMultiTenantCloudTransport()
        val syncManager = CardTemplateCloudSyncManager(
            context = context,
            transport = transport,
            uidProvider = { "uid_repo_owner" }
        )
        val repo = CardStudioRepository(context = context, cloudSyncManager = syncManager)
        val custom = CardTemplate(id = "tpl_atomic_1", name = "قالب ذري")
        repo.saveTemplate(custom, syncToCloud = false)

        // Reload from disk via AtomicFile
        val reloadedRepo = CardStudioRepository(context = context, cloudSyncManager = syncManager)
        assertTrue(reloadedRepo.getTemplatesSync().any { it.id == "tpl_atomic_1" && it.name == "قالب ذري" })

        // Reset for new tenant wipes custom template completely
        reloadedRepo.resetForNewTenant()
        assertFalse(reloadedRepo.getTemplatesSync().any { it.id == "tpl_atomic_1" })
        assertEquals(TemplateSyncPhase.IDLE, syncManager.syncStatus.value.phase)
    }
}
