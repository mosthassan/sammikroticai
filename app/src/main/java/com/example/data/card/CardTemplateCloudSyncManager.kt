package com.example.data.card

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@Keep
enum class TemplateSyncPhase {
    IDLE,
    SYNCING,
    SYNCED,
    OFFLINE_LOCAL_ONLY,
    ERROR
}

@Keep
data class TemplateCloudSyncStatus(
    val phase: TemplateSyncPhase = TemplateSyncPhase.IDLE,
    val lastSyncedAtMillis: Long = 0L,
    val syncedTemplateCount: Int = 0,
    val messageAr: String = ""
)

@Keep
data class CardTemplateCloudRecord(
    val templateId: String,
    val ownerUid: String,
    val schemaVersion: Int = SCHEMA_VERSION,
    val updatedAtMillis: Long,
    val isDeleted: Boolean = false,
    val templateJson: String,
    val backgroundWebpBase64: String? = null,
    val logoWebpBase64: String? = null
) {
    companion object {
        const val SCHEMA_VERSION = 2
    }
}

/**
 * Abstraction over Firestore operations for `users/{uid}/card_templates/{templateId}`
 * enabling deterministic unit testing of multi-tenant isolation & conflict resolution.
 */
interface CardTemplateCloudTransport {
    suspend fun upsertTemplate(uid: String, record: CardTemplateCloudRecord)
    suspend fun fetchAllTemplates(uid: String): List<CardTemplateCloudRecord>
}

/**
 * Production Firestore transport writing strictly under `users/{uid}/card_templates/{templateId}`,
 * which is already multi-tenant owner-isolated by `/firestore.rules`.
 */
class FirestoreCardTemplateTransport(
    private val context: Context
) : CardTemplateCloudTransport {

    private fun resolveFirestore(): FirebaseFirestore? = try {
        com.example.core.firebase.FirebaseInitializer.ensureInitialized(context)
        if (FirebaseApp.getApps(context).isNotEmpty()) {
            val dbIdRes = context.resources.getIdentifier("firestore_database_id", "string", context.packageName)
            val dbId = if (dbIdRes != 0) runCatching { context.getString(dbIdRes) }.getOrNull() else null
            if (!dbId.isNullOrBlank() && dbId != "(default)") {
                FirebaseFirestore.getInstance(FirebaseApp.getInstance(), dbId)
            } else {
                FirebaseFirestore.getInstance()
            }
        } else {
            null
        }
    } catch (e: Exception) {
        Log.w(TAG, "Firestore unavailable: ${e.message}")
        null
    }

    override suspend fun upsertTemplate(uid: String, record: CardTemplateCloudRecord) {
        val db = resolveFirestore() ?: throw IllegalStateException("Firestore unavailable")
        val payload = hashMapOf<String, Any?>(
            "templateId" to record.templateId,
            "ownerUid" to uid,
            "schemaVersion" to record.schemaVersion,
            "updatedAtMillis" to record.updatedAtMillis,
            "isDeleted" to record.isDeleted,
            "templateJson" to record.templateJson,
            "backgroundWebpBase64" to record.backgroundWebpBase64,
            "logoWebpBase64" to record.logoWebpBase64
        )
        db.collection(COLLECTION_USERS)
            .document(uid)
            .collection(SUBCOLLECTION_CARD_TEMPLATES)
            .document(record.templateId)
            .set(payload)
            .await()
    }

    override suspend fun fetchAllTemplates(uid: String): List<CardTemplateCloudRecord> {
        val db = resolveFirestore() ?: return emptyList()
        val snapshot = db.collection(COLLECTION_USERS)
            .document(uid)
            .collection(SUBCOLLECTION_CARD_TEMPLATES)
            .get()
            .await()

        return snapshot.documents.mapNotNull { doc ->
            val templateId = doc.getString("templateId")?.takeIf { it.isNotBlank() } ?: doc.id
            val templateJson = doc.getString("templateJson") ?: ""
            val updatedAt = doc.getLong("updatedAtMillis") ?: 0L
            val isDeleted = doc.getBoolean("isDeleted") ?: false
            if (!isDeleted && templateJson.isBlank()) return@mapNotNull null
            CardTemplateCloudRecord(
                templateId = templateId,
                ownerUid = doc.getString("ownerUid") ?: uid,
                schemaVersion = (doc.getLong("schemaVersion") ?: 2L).toInt(),
                updatedAtMillis = updatedAt,
                isDeleted = isDeleted,
                templateJson = templateJson,
                backgroundWebpBase64 = doc.getString("backgroundWebpBase64"),
                logoWebpBase64 = doc.getString("logoWebpBase64")
            )
        }
    }

    companion object {
        private const val TAG = "FirestoreCardTplSync"
        const val COLLECTION_USERS = "users"
        const val SUBCOLLECTION_CARD_TEMPLATES = "card_templates"
    }
}

/**
 * Offline-First, Multi-Tenant Isolated Cloud Template Sync Manager.
 *
 * - Syncs custom card templates (settings, layouts, colors, compressed WebP logo & background)
 *   under `users/{uid}/card_templates/{templateId}`.
 * - Strictly rejects blank or `LOCAL_*` placeholder UIDs.
 * - Debounces rapid saves (2 seconds) so editor adjustments never flood Firestore.
 * - Performs non-destructive timestamp-based merge on login or new-device restore.
 */
class CardTemplateCloudSyncManager(
    private val context: Context,
    private val transport: CardTemplateCloudTransport = FirestoreCardTemplateTransport(context),
    private val uidProvider: () -> String? = {
        runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull()
    }
) {
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val templateAdapter = moshi.adapter(CardTemplate::class.java)
    private val prefs = context.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val debounceJobs = ConcurrentHashMap<String, Job>()

    private val _syncStatus = MutableStateFlow(loadInitialStatus())
    val syncStatus: StateFlow<TemplateCloudSyncStatus> = _syncStatus.asStateFlow()

    private fun loadInitialStatus(): TemplateCloudSyncStatus {
        val lastAt = prefs.getLong(KEY_LAST_SYNC_AT, 0L)
        val count = prefs.getInt(KEY_LAST_SYNC_COUNT, 0)
        return if (lastAt > 0L) {
            TemplateCloudSyncStatus(
                phase = TemplateSyncPhase.SYNCED,
                lastSyncedAtMillis = lastAt,
                syncedTemplateCount = count,
                messageAr = "تمت المزامنة السحابية ($count قالب)"
            )
        } else {
            TemplateCloudSyncStatus(phase = TemplateSyncPhase.IDLE)
        }
    }

    fun resetStateForTenantSwitch() {
        debounceJobs.values.forEach { it.cancel() }
        debounceJobs.clear()
        prefs.edit().clear().commit()
        _syncStatus.value = TemplateCloudSyncStatus(phase = TemplateSyncPhase.IDLE)
    }

    fun resolveValidatedUid(): String? {
        val raw = uidProvider()?.trim().orEmpty()
        if (raw.isBlank() || raw.startsWith("LOCAL_", ignoreCase = true)) return null
        return raw
    }

    /**
     * Schedules a debounced (2s) cloud upload for a saved/edited template.
     */
    fun scheduleDebouncedUpload(template: CardTemplate) {
        val uid = resolveValidatedUid()
        if (uid == null) {
            _syncStatus.value = TemplateCloudSyncStatus(
                phase = TemplateSyncPhase.OFFLINE_LOCAL_ONLY,
                lastSyncedAtMillis = _syncStatus.value.lastSyncedAtMillis,
                syncedTemplateCount = _syncStatus.value.syncedTemplateCount,
                messageAr = "حفظ محلي فقط (سجّل الدخول لمزامنة القوالب)"
            )
            return
        }
        debounceJobs[template.id]?.cancel()
        debounceJobs[template.id] = scope.launch {
            delay(DEBOUNCE_MILLIS)
            uploadSingleTemplate(template)
        }
    }

    /**
     * Uploads a single template (or soft-delete tombstone) with smart WebP image compression.
     */
    suspend fun uploadSingleTemplate(template: CardTemplate): Boolean = withContext(Dispatchers.IO) {
        val uid = resolveValidatedUid() ?: return@withContext false
        _syncStatus.value = _syncStatus.value.copy(
            phase = TemplateSyncPhase.SYNCING,
            messageAr = "جاري مزامنة القالب سحابياً..."
        )
        return@withContext try {
            val record = buildCloudRecord(uid, template)
            transport.upsertTemplate(uid, record)
            val now = System.currentTimeMillis()
            val prevCount = _syncStatus.value.syncedTemplateCount.coerceAtLeast(1)
            persistSyncStats(now, prevCount)
            _syncStatus.value = TemplateCloudSyncStatus(
                phase = TemplateSyncPhase.SYNCED,
                lastSyncedAtMillis = now,
                syncedTemplateCount = prevCount,
                messageAr = "تمت مزامنة القالب سحابياً"
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "Cloud template upload deferred (offline-first): ${e.message}")
            _syncStatus.value = _syncStatus.value.copy(
                phase = TemplateSyncPhase.ERROR,
                messageAr = "محفوظ محلياً • ستُعاد المزامنة عند توفر الإنترنت"
            )
            false
        }
    }

    /**
     * Marks a deleted template as a soft-delete tombstone in Firestore so it won't resurrect on reinstall.
     */
    suspend fun uploadSoftDelete(templateId: String, deletedAtMillis: Long = System.currentTimeMillis()): Boolean =
        withContext(Dispatchers.IO) {
            val uid = resolveValidatedUid() ?: return@withContext false
            return@withContext try {
                val tombstone = CardTemplateCloudRecord(
                    templateId = templateId,
                    ownerUid = uid,
                    updatedAtMillis = deletedAtMillis,
                    isDeleted = true,
                    templateJson = "",
                    backgroundWebpBase64 = null,
                    logoWebpBase64 = null
                )
                transport.upsertTemplate(uid, tombstone)
                true
            } catch (_: Exception) {
                false
            }
        }

    /**
     * Full bidirectional non-destructive sync:
     * 1. Pulls all cloud templates under `users/{uid}/card_templates`
     * 2. Merges with local templates by `updatedAtMillis` (never wiping offline-only local templates)
     * 3. Materializes cloud WebP backgrounds & logos into `filesDir/card_templates/`
     * 4. Uploads any local-only or newer local templates back to Firestore
     */
    suspend fun syncBidirectional(localTemplates: List<CardTemplate>): List<CardTemplate> = withContext(Dispatchers.IO) {
        val uid = resolveValidatedUid()
        if (uid == null) {
            _syncStatus.value = TemplateCloudSyncStatus(
                phase = TemplateSyncPhase.OFFLINE_LOCAL_ONLY,
                messageAr = "وضع العمل الأوفلاين (القوالب محفوظة على الجهاز)"
            )
            return@withContext localTemplates
        }

        _syncStatus.value = _syncStatus.value.copy(
            phase = TemplateSyncPhase.SYNCING,
            messageAr = "جاري مزامنة قوالب الكروت..."
        )

        return@withContext try {
            val remoteRecords = transport.fetchAllTemplates(uid)
            val mergeResult = mergeLocalAndRemote(
                localTemplates = localTemplates,
                remoteRecords = remoteRecords
            )

            // Push any local-only or locally-newer custom templates up to Firestore
            for (toUpload in mergeResult.templatesToUpload) {
                runCatching {
                    val record = buildCloudRecord(uid, toUpload)
                    transport.upsertTemplate(uid, record)
                }
            }

            val now = System.currentTimeMillis()
            persistSyncStats(now, mergeResult.mergedTemplates.size)
            _syncStatus.value = TemplateCloudSyncStatus(
                phase = TemplateSyncPhase.SYNCED,
                lastSyncedAtMillis = now,
                syncedTemplateCount = mergeResult.mergedTemplates.size,
                messageAr = "تمت مزامنة ${mergeResult.mergedTemplates.size} قالب بنجاح"
            )
            mergeResult.mergedTemplates
        } catch (e: Exception) {
            Log.w(TAG, "Bidirectional template sync failed: ${e.message}")
            _syncStatus.value = _syncStatus.value.copy(
                phase = TemplateSyncPhase.ERROR,
                messageAr = "تعذر الاتصال بالسحابة • تعمل القوالب المحلية أوفلاين"
            )
            localTemplates
        }
    }

    internal data class MergeOutcome(
        val mergedTemplates: List<CardTemplate>,
        val templatesToUpload: List<CardTemplate>
    )

    internal fun buildCloudRecord(uid: String, template: CardTemplate): CardTemplateCloudRecord {
        var bgBase64: String? = null
        var logoBase64: String? = null

        if (!template.isDeleted) {
            val bgFile = template.customBackgroundImagePath?.let { File(it) }
            if (bgFile != null && bgFile.exists() && bgFile.length() > 0L) {
                bgBase64 = CardTemplateImageCodec.compressBackgroundToWebpBase64(bgFile)?.base64
            } else if (!template.customBackgroundImageBase64.isNullOrBlank() &&
                template.customBackgroundImageBase64.length <= (CardTemplateImageCodec.MAX_BACKGROUND_BYTES * 4 / 3 + 32)
            ) {
                bgBase64 = template.customBackgroundImageBase64
            }

            val logoFile = template.logoImagePath?.let { File(it) }
            if (logoFile != null && logoFile.exists() && logoFile.length() > 0L) {
                logoBase64 = CardTemplateImageCodec.compressLogoToWebpBase64(logoFile)?.base64
            } else if (!template.logoImageBase64.isNullOrBlank() &&
                template.logoImageBase64.length <= (CardTemplateImageCodec.MAX_LOGO_BYTES * 4 / 3 + 32)
            ) {
                logoBase64 = template.logoImageBase64
            }

            // Final safety check against Firestore 1 MiB document cap
            val totalB64Chars = (bgBase64?.length ?: 0) + (logoBase64?.length ?: 0)
            if (totalB64Chars > CardTemplateImageCodec.MAX_TOTAL_DOCUMENT_BASE64_CHARS) {
                bgBase64 = null
            }
        }

        // Strip device-specific absolute file paths and inline Base64 from JSON body
        val sanitizedTemplate = template.copy(
            customBackgroundImagePath = null,
            customBackgroundImageUri = null,
            customBackgroundImageBase64 = null,
            logoImagePath = null,
            logoImageBase64 = null
        )

        return CardTemplateCloudRecord(
            templateId = template.id,
            ownerUid = uid,
            schemaVersion = CardTemplateCloudRecord.SCHEMA_VERSION,
            updatedAtMillis = template.updatedAtMillis.coerceAtLeast(template.createdAt),
            isDeleted = template.isDeleted,
            templateJson = if (template.isDeleted) "" else templateAdapter.toJson(sanitizedTemplate),
            backgroundWebpBase64 = bgBase64,
            logoWebpBase64 = logoBase64
        )
    }

    internal fun mergeLocalAndRemote(
        localTemplates: List<CardTemplate>,
        remoteRecords: List<CardTemplateCloudRecord>
    ): MergeOutcome {
        val localById = localTemplates.associateBy { it.id }
        val remoteById = remoteRecords.associateBy { it.templateId }
        val allIds = (localById.keys + remoteById.keys).toList()

        val merged = mutableListOf<CardTemplate>()
        val toUpload = mutableListOf<CardTemplate>()
        val assetsDir = File(context.filesDir, "card_templates").apply { mkdirs() }

        for (id in allIds) {
            val local = localById[id]
            val remote = remoteById[id]

            when {
                local != null && remote == null -> {
                    if (!local.isDeleted) {
                        merged.add(local)
                        // Upload user-created or modified templates automatically
                        if (!isUnmodifiedBuiltInTemplate(local)) {
                            toUpload.add(local)
                        }
                    }
                }

                local == null && remote != null -> {
                    if (!remote.isDeleted) {
                        val hydrated = hydrateRemoteRecord(remote, assetsDir, existingLocal = null)
                        if (hydrated != null) merged.add(hydrated)
                    }
                }

                local != null && remote != null -> {
                    val localTs = local.updatedAtMillis.takeIf { it > 0L } ?: local.createdAt
                    val remoteTs = remote.updatedAtMillis
                    if (remoteTs > localTs) {
                        if (remote.isDeleted) {
                            cleanupLocalTemplateAssets(assetsDir, id)
                        } else {
                            val hydrated = hydrateRemoteRecord(remote, assetsDir, existingLocal = local)
                            if (hydrated != null) merged.add(hydrated)
                        }
                    } else {
                        if (!local.isDeleted) {
                            merged.add(local)
                            if (localTs > remoteTs) {
                                toUpload.add(local)
                            }
                        }
                    }
                }
            }
        }

        // Preserve newest/custom templates first while keeping deterministic ordering
        val ordered = merged.sortedByDescending { it.updatedAtMillis }
        return MergeOutcome(
            mergedTemplates = ordered,
            templatesToUpload = toUpload
        )
    }

    private fun hydrateRemoteRecord(
        record: CardTemplateCloudRecord,
        assetsDir: File,
        existingLocal: CardTemplate?
    ): CardTemplate? {
        val parsed = runCatching { templateAdapter.fromJson(record.templateJson) }.getOrNull()
            ?: return null
        val safeId = CardTemplateImageCodec.sanitizeId(record.templateId)

        val bgFileDest = File(assetsDir, "template_${safeId}_bg.webp")
        val localBgPath = existingLocal?.customBackgroundImagePath?.takeIf { it.isNotBlank() && File(it).exists() }
        val resolvedBgPath = when {
            !record.backgroundWebpBase64.isNullOrBlank() ->
                CardTemplateImageCodec.materializeBase64ToFile(record.backgroundWebpBase64, bgFileDest)?.absolutePath
            localBgPath != null -> localBgPath
            else -> null
        }

        val logoFileDest = File(assetsDir, "template_${safeId}_logo.webp")
        val localLogoPath = existingLocal?.logoImagePath?.takeIf { it.isNotBlank() && File(it).exists() }
        val resolvedLogoPath = when {
            !record.logoWebpBase64.isNullOrBlank() ->
                CardTemplateImageCodec.materializeBase64ToFile(record.logoWebpBase64, logoFileDest)?.absolutePath
            localLogoPath != null -> localLogoPath
            else -> null
        }

        return parsed.copy(
            id = record.templateId,
            customBackgroundImagePath = resolvedBgPath,
            customBackgroundImageBase64 = null,
            logoImagePath = resolvedLogoPath,
            logoImageBase64 = null,
            updatedAtMillis = record.updatedAtMillis,
            isDeleted = false
        )
    }

    private fun cleanupLocalTemplateAssets(assetsDir: File, templateId: String) {
        val safeId = CardTemplateImageCodec.sanitizeId(templateId)
        listOf(
            "template_${safeId}_bg.webp",
            "template_${safeId}_bg.png",
            "template_${templateId}_bg.png",
            "template_${safeId}_logo.webp",
            "template_${safeId}_logo.png"
        ).forEach { name ->
            runCatching { File(assetsDir, name).delete() }
        }
    }

    private fun isUnmodifiedBuiltInTemplate(template: CardTemplate): Boolean {
        val builtInIds = setOf(
            "tpl_cyber_neon_2026",
            "tpl_royal_gold_vip",
            "tpl_corporate_blue",
            "tpl_clean_print_economy",
            "tpl_scratch_card"
        )
        return template.id in builtInIds &&
            template.customBackgroundImagePath.isNullOrBlank() &&
            template.logoImagePath.isNullOrBlank() &&
            template.updatedAtMillis == template.createdAt
    }

    private fun persistSyncStats(timestampMillis: Long, count: Int) {
        prefs.edit()
            .putLong(KEY_LAST_SYNC_AT, timestampMillis)
            .putInt(KEY_LAST_SYNC_COUNT, count)
            .apply()
    }

    companion object {
        private const val TAG = "CardTemplateCloudSync"
        const val SYNC_PREFS_NAME = "sammikrotik_card_template_sync_prefs"
        private const val KEY_LAST_SYNC_AT = "last_template_sync_at"
        private const val KEY_LAST_SYNC_COUNT = "last_template_sync_count"
        private const val DEBOUNCE_MILLIS = 2_000L
    }
}
