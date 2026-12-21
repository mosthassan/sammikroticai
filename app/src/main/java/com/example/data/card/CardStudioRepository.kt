package com.example.data.card

import android.content.Context
import android.util.AtomicFile
import androidx.room.withTransaction
import com.example.data.local.AppDatabase
import com.example.data.local.entity.CardPackageEntity
import com.example.data.local.entity.StockMovementEntity
import com.example.core.model.UuidUtils
import com.example.domain.card.CryptographicCardCodeEngine
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

data class BatchStockInResult(
    val packageId: String,
    val packageName: String,
    val quantity: Int,
    val alreadyAdded: Boolean = false
)

/**
 * Offline-first repository for Hotspot Card Templates and Batches.
 * Stores templates and batches with rich presets matching SamMikrotik Web Engine.
 */
class CardStudioRepository(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    val cloudSyncManager: CardTemplateCloudSyncManager = CardTemplateCloudSyncManager(context)
) {
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val templatesFile = File(context.filesDir, "card_templates.json")
    private val batchesFile = File(context.filesDir, "card_batches.json")
    private val injectionJournalFile = File(context.filesDir, "card_batch_injection_state.log")
    private val templateMutex = Mutex()
    private val batchMutex = Mutex()
    private val injectedIdsByBatch = mutableMapOf<String, MutableSet<String>>()
    private var pendingJournalSyncCount = 0
    private val database = AppDatabase.getInstance(context)

    private val _templates = MutableStateFlow<List<CardTemplate>>(emptyList())
    val templates: Flow<List<CardTemplate>> = _templates.asStateFlow()

    val templateSyncStatus: kotlinx.coroutines.flow.StateFlow<TemplateCloudSyncStatus> =
        cloudSyncManager.syncStatus

    private val _batches = MutableStateFlow<List<CardBatch>>(emptyList())
    val batches: Flow<List<CardBatch>> = _batches.asStateFlow()

    init {
        loadData()
    }

    fun reloadFromDisk() {
        loadData()
    }

    /**
     * Clears all tenant templates, custom backgrounds, and voucher batches when switching accounts or signing out.
     */
    fun resetForNewTenant() {
        runCatching { cloudSyncManager.resetStateForTenantSwitch() }
        runCatching { if (templatesFile.exists()) templatesFile.delete() }
        runCatching { File(templatesFile.parentFile, "${templatesFile.name}.bak").delete() }
        runCatching { if (batchesFile.exists()) batchesFile.delete() }
        runCatching { File(batchesFile.parentFile, "${batchesFile.name}.bak").delete() }
        runCatching { if (injectionJournalFile.exists()) injectionJournalFile.delete() }
        runCatching { File(context.filesDir, "card_templates").deleteRecursively() }
        injectedIdsByBatch.clear()
        pendingJournalSyncCount = 0
        _batches.value = emptyList()
        _templates.value = getInitialTemplates()
    }

    /**
     * Populates blank networkName / supportPhone fields on default templates once the owner sets up their identity.
     */
    fun applyNetworkIdentityToBlankTemplates(networkName: String, supportPhone: String) {
        val cleanName = networkName.trim()
        val cleanPhone = supportPhone.trim()
        if (cleanName.isBlank() && cleanPhone.isBlank()) return
        var changed = false
        val updated = _templates.value.map { tpl ->
            val newName = if (tpl.networkName.isBlank() && cleanName.isNotBlank()) {
                changed = true
                cleanName
            } else tpl.networkName
            val newPhone = if (tpl.supportPhone.isBlank() && cleanPhone.isNotBlank()) {
                changed = true
                cleanPhone
            } else tpl.supportPhone
            if (newName != tpl.networkName || newPhone != tpl.supportPhone) {
                tpl.copy(networkName = newName, supportPhone = newPhone)
            } else tpl
        }
        if (changed) {
            _templates.value = updated
            saveTemplatesSync(updated)
        }
    }

    fun getTemplatesSync(): List<CardTemplate> = _templates.value

    fun getBatchesSync(): List<CardBatch> = _batches.value

    private fun ensureCustomBgBase64Populated(
        template: CardTemplate,
        maxInlineBytes: Int = MAX_INLINE_BACKUP_BG_BYTES
    ): CardTemplate {
        if (maxInlineBytes <= 0) {
            return if (template.customBackgroundImageBase64 != null) {
                template.copy(customBackgroundImageBase64 = null)
            } else {
                template
            }
        }
        val path = template.customBackgroundImagePath
        if (!path.isNullOrBlank()) {
            val file = File(path)
            if (file.exists() && file.length() > 0L) {
                if (file.length() > maxInlineBytes.toLong()) {
                    // Heavy background image (> 64 KB): omit binary Base64 from backup payload to avoid OOM/ANR
                    return template.copy(customBackgroundImageBase64 = null)
                }
                val b64 = runCatching {
                    android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP)
                }.getOrNull()
                if (!b64.isNullOrBlank()) {
                    return template.copy(customBackgroundImageBase64 = b64)
                }
            }
        }
        val existingB64 = template.customBackgroundImageBase64
        if (!existingB64.isNullOrBlank() && existingB64.length > (maxInlineBytes * 4 / 3 + 16)) {
            return template.copy(customBackgroundImageBase64 = null)
        }
        return template
    }

    private fun materializeCustomBgFile(template: CardTemplate): CardTemplate {
        val b64 = template.customBackgroundImageBase64
        val dir = File(context.filesDir, "card_templates").apply { mkdirs() }
        val safeId = CardTemplateImageCodec.sanitizeId(template.id)
        val expectedWebpBg = File(dir, "template_${safeId}_bg.webp")
        val expectedLegacyPngBg = File(dir, "template_${template.id}_bg.png")

        var resolved = template
        if (!b64.isNullOrBlank()) {
            val currentFile = template.customBackgroundImagePath?.let { File(it) }
            val targetFile = if (currentFile != null && currentFile.exists() && currentFile.length() > 0L) {
                currentFile
            } else {
                CardTemplateImageCodec.materializeBase64ToFile(b64, expectedWebpBg) ?: expectedLegacyPngBg
            }
            if (targetFile.exists() && targetFile.length() > 0L) {
                val keepInline = if (targetFile.length() <= MAX_INLINE_BACKUP_BG_BYTES.toLong()) b64 else null
                resolved = resolved.copy(
                    customBackgroundImagePath = targetFile.absolutePath,
                    customBackgroundImageBase64 = keepInline
                )
            }
        } else if (!template.customBackgroundImagePath.isNullOrBlank()) {
            val currentFile = File(template.customBackgroundImagePath)
            if (!currentFile.exists()) {
                val fallback = listOf(expectedWebpBg, expectedLegacyPngBg).firstOrNull { it.exists() && it.length() > 0L }
                resolved = if (fallback != null) {
                    val recB64 = if (fallback.length() <= MAX_INLINE_BACKUP_BG_BYTES.toLong()) {
                        runCatching {
                            android.util.Base64.encodeToString(fallback.readBytes(), android.util.Base64.NO_WRAP)
                        }.getOrNull()
                    } else null
                    resolved.copy(customBackgroundImagePath = fallback.absolutePath, customBackgroundImageBase64 = recB64)
                } else {
                    resolved.copy(customBackgroundImagePath = null)
                }
            }
        } else {
            val existingBg = listOf(expectedWebpBg, expectedLegacyPngBg).firstOrNull { it.exists() && it.length() > 0L }
            if (existingBg != null) {
                resolved = resolved.copy(customBackgroundImagePath = existingBg.absolutePath)
            }
        }

        // Materialize or verify optional tenant logo asset
        val expectedLogoFile = File(dir, "template_${safeId}_logo.webp")
        val logoB64 = resolved.logoImageBase64
        if (!logoB64.isNullOrBlank()) {
            val currentLogo = resolved.logoImagePath?.let { File(it) }
            val targetLogo = if (currentLogo != null && currentLogo.exists() && currentLogo.length() > 0L) {
                currentLogo
            } else {
                CardTemplateImageCodec.materializeBase64ToFile(logoB64, expectedLogoFile)
            }
            if (targetLogo != null && targetLogo.exists() && targetLogo.length() > 0L) {
                resolved = resolved.copy(
                    logoImagePath = targetLogo.absolutePath,
                    logoImageBase64 = null
                )
            }
        } else {
            val existingLogoPath = resolved.logoImagePath?.takeIf { it.isNotBlank() }
            if (existingLogoPath != null) {
                val currentLogo = File(existingLogoPath)
                if (!currentLogo.exists()) {
                    resolved = if (expectedLogoFile.exists() && expectedLogoFile.length() > 0L) {
                        resolved.copy(logoImagePath = expectedLogoFile.absolutePath)
                    } else {
                        resolved.copy(logoImagePath = null)
                    }
                }
            } else if (expectedLogoFile.exists() && expectedLogoFile.length() > 0L) {
                resolved = resolved.copy(logoImagePath = expectedLogoFile.absolutePath)
            }
        }

        return resolved
    }

    fun exportTemplatesJsonArray(includeHeavyBackgrounds: Boolean = false): org.json.JSONArray {
        return try {
            val limit = if (includeHeavyBackgrounds) Int.MAX_VALUE else MAX_INLINE_BACKUP_BG_BYTES
            val lightweight = _templates.value.map { ensureCustomBgBase64Populated(it, limit) }
            val type = Types.newParameterizedType(List::class.java, CardTemplate::class.java)
            val adapter = moshi.adapter<List<CardTemplate>>(type)
            org.json.JSONArray(adapter.toJson(lightweight))
        } catch (_: Exception) {
            org.json.JSONArray()
        }
    }

    fun exportBatchesJsonArray(): org.json.JSONArray {
        return try {
            // Never duplicate heavy template background Base64 inside individual card batches
            val lightweight = _batches.value.map { batch ->
                batch.copy(
                    templateSnapshot = batch.templateSnapshot.copy(customBackgroundImageBase64 = null)
                )
            }
            val type = Types.newParameterizedType(List::class.java, CardBatch::class.java)
            val adapter = moshi.adapter<List<CardBatch>>(type)
            org.json.JSONArray(adapter.toJson(lightweight))
        } catch (_: Exception) {
            org.json.JSONArray()
        }
    }

    fun restoreTemplatesFromJsonArray(arr: org.json.JSONArray?): Int {
        if (arr == null || arr.length() == 0) return 0
        return try {
            val type = Types.newParameterizedType(List::class.java, CardTemplate::class.java)
            val adapter = moshi.adapter<List<CardTemplate>>(type)
            val parsed = adapter.fromJson(arr.toString()) ?: emptyList()
            if (parsed.isNotEmpty()) {
                val materialized = parsed.map { ensureCustomBgBase64Populated(materializeCustomBgFile(it), MAX_INLINE_BACKUP_BG_BYTES) }
                _templates.value = materialized
                saveTemplatesSync(materialized)
                materialized.size
            } else 0
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
            0
        }
    }

    fun restoreBatchesFromJsonArray(arr: org.json.JSONArray?): Int {
        if (arr == null) return 0
        return try {
            val type = Types.newParameterizedType(List::class.java, CardBatch::class.java)
            val adapter = moshi.adapter<List<CardBatch>>(type)
            val parsed = adapter.fromJson(arr.toString()) ?: emptyList()
            val materialized = parsed.map { batch ->
                batch.copy(
                    templateSnapshot = materializeCustomBgFile(
                        batch.templateSnapshot.copy(customBackgroundImageBase64 = null)
                    ).copy(customBackgroundImageBase64 = null)
                )
            }
            _batches.value = materialized
            saveBatchesSync(materialized)
            materialized.size
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
            0
        }
    }

    private fun readAtomicOrBackupText(primaryFile: File): String? {
        val bakFile = File(primaryFile.parentFile, "${primaryFile.name}.bak")
        if (primaryFile.exists() || bakFile.exists()) {
            val primaryText = runCatching {
                AtomicFile(primaryFile).openRead().bufferedReader().use { it.readText() }
            }.getOrNull()
            if (!primaryText.isNullOrBlank()) return primaryText
            if (bakFile.exists()) {
                return runCatching { bakFile.readText(Charsets.UTF_8) }.getOrNull()
            }
        }
        return null
    }

    private fun loadData() {
        // 1. Templates (isolated from batches/journal errors, with .bak recovery)
        try {
            val templatesBak = File(templatesFile.parentFile, "${templatesFile.name}.bak")
            if (templatesFile.exists() || templatesBak.exists()) {
                val type = Types.newParameterizedType(List::class.java, CardTemplate::class.java)
                val adapter = moshi.adapter<List<CardTemplate>>(type)
                val loaded = runCatching {
                    val json = readAtomicOrBackupText(templatesFile)
                    if (!json.isNullOrBlank()) adapter.fromJson(json) else null
                }.getOrNull() ?: runCatching {
                    if (templatesBak.exists()) adapter.fromJson(templatesBak.readText(Charsets.UTF_8)) else null
                }.getOrNull() ?: getInitialTemplates()
                val resolved = (if (loaded.isEmpty()) getInitialTemplates() else loaded)
                    .filterNot { it.isDeleted }
                    .map { materializeCustomBgFile(it) }
                _templates.value = resolved.ifEmpty { getInitialTemplates() }
            } else {
                _templates.value = getInitialTemplates()
                saveTemplatesSync(_templates.value)
            }
        } catch (_: Exception) {
            _templates.value = getInitialTemplates()
        }

        // 2. Card Batches (isolated from template errors, with .bak recovery)
        try {
            val batchesBak = File(batchesFile.parentFile, "${batchesFile.name}.bak")
            if (batchesFile.exists() || batchesBak.exists()) {
                val type = Types.newParameterizedType(List::class.java, CardBatch::class.java)
                val adapter = moshi.adapter<List<CardBatch>>(type)
                val loadedBatches = runCatching {
                    val json = readAtomicOrBackupText(batchesFile)
                    if (!json.isNullOrBlank()) adapter.fromJson(json) else null
                }.getOrNull() ?: runCatching {
                    if (batchesBak.exists()) adapter.fromJson(batchesBak.readText(Charsets.UTF_8)) else null
                }.getOrNull() ?: emptyList()
                _batches.value = loadedBatches.map { batch ->
                    batch.copy(templateSnapshot = materializeCustomBgFile(batch.templateSnapshot))
                }
            }
        } catch (_: Exception) {
            // Preserve existing in-memory batches rather than clobbering templates
        }

        // 3. Injection Journal replay (isolated)
        try {
            if (injectionJournalFile.exists()) {
                val injectedByBatch = injectionJournalFile.useLines { lines ->
                    lines.mapNotNull { line ->
                        val separator = line.indexOf('\t')
                        if (separator <= 0 || separator == line.lastIndex) null
                        else line.substring(0, separator) to line.substring(separator + 1)
                    }.groupBy({ it.first }, { it.second })
                }
                injectedByBatch.forEach { (batchId, ids) ->
                    injectedIdsByBatch.getOrPut(batchId) { linkedSetOf() }.addAll(ids)
                }
                _batches.value = _batches.value.map { batch ->
                    val injectedIds = (batch.injectedCardIds + injectedIdsByBatch[batch.id].orEmpty()).distinct()
                    batch.copy(
                        injectedCardIds = injectedIds,
                        injectionStatus = when {
                            injectedIds.size >= batch.cardCount -> CardInjectionStatus.INJECTED
                            injectedIds.isNotEmpty() -> CardInjectionStatus.PARTIAL
                            else -> batch.injectionStatus
                        }
                    )
                }
            }
        } catch (_: Exception) {
            // Ignore malformed trailing journal line without discarding loaded batches
        }
    }

    fun isAssetPathShared(path: String?, excludingTemplateId: String): Boolean {
        if (path.isNullOrBlank()) return false
        return _templates.value.any { tpl ->
            tpl.id != excludingTemplateId &&
                (tpl.customBackgroundImagePath == path || tpl.logoImagePath == path)
        }
    }

    fun cloneTemplateAssets(source: CardTemplate, newTemplateId: String): CardTemplate {
        val dir = File(context.filesDir, "card_templates").apply { mkdirs() }
        val safeId = CardTemplateImageCodec.sanitizeId(newTemplateId)

        var clonedBgPath: String? = null
        var clonedBgBase64: String? = source.customBackgroundImageBase64
        val sourceBgFile = source.customBackgroundImagePath
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?.takeIf { it.exists() && it.length() > 0L }

        if (sourceBgFile != null) {
            val destBg = File(dir, "template_${safeId}_bg.webp")
            val copied = runCatching {
                sourceBgFile.copyTo(destBg, overwrite = true)
                destBg.exists() && destBg.length() > 0L
            }.getOrDefault(false)
            if (copied) {
                clonedBgPath = destBg.absolutePath
                clonedBgBase64 = if (destBg.length() <= MAX_INLINE_BACKUP_BG_BYTES.toLong()) {
                    runCatching {
                        android.util.Base64.encodeToString(destBg.readBytes(), android.util.Base64.NO_WRAP)
                    }.getOrNull()
                } else null
            }
        } else if (!source.customBackgroundImageBase64.isNullOrBlank()) {
            val destBg = File(dir, "template_${safeId}_bg.webp")
            val materialized = CardTemplateImageCodec.materializeBase64ToFile(
                source.customBackgroundImageBase64,
                destBg
            )
            if (materialized != null && materialized.exists() && materialized.length() > 0L) {
                clonedBgPath = materialized.absolutePath
            }
        }

        var clonedLogoPath: String? = null
        val sourceLogoFile = source.logoImagePath
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?.takeIf { it.exists() && it.length() > 0L }

        if (sourceLogoFile != null) {
            val destLogo = File(dir, "template_${safeId}_logo.webp")
            val copied = runCatching {
                sourceLogoFile.copyTo(destLogo, overwrite = true)
                destLogo.exists() && destLogo.length() > 0L
            }.getOrDefault(false)
            if (copied) {
                clonedLogoPath = destLogo.absolutePath
            }
        } else if (!source.logoImageBase64.isNullOrBlank()) {
            val destLogo = File(dir, "template_${safeId}_logo.webp")
            val materialized = CardTemplateImageCodec.materializeBase64ToFile(
                source.logoImageBase64,
                destLogo
            )
            if (materialized != null && materialized.exists() && materialized.length() > 0L) {
                clonedLogoPath = materialized.absolutePath
            }
        }

        return source.copy(
            id = newTemplateId,
            customBackgroundImagePath = clonedBgPath,
            customBackgroundImageUri = null,
            customBackgroundImageBase64 = clonedBgBase64,
            logoImagePath = clonedLogoPath,
            logoImageBase64 = null
        )
    }

    private fun persistTemplateInternal(template: CardTemplate, syncToCloud: Boolean): CardTemplate {
        val stamped = template.copy(
            updatedAtMillis = System.currentTimeMillis(),
            isDeleted = false
        )
        val lightweight = ensureCustomBgBase64Populated(stamped, MAX_INLINE_BACKUP_BG_BYTES)
        val current = _templates.value.toMutableList()
        val index = current.indexOfFirst { it.id == lightweight.id }
        if (index >= 0) {
            current[index] = lightweight
        } else {
            current.add(0, lightweight)
        }
        _templates.value = current
        saveTemplatesSync(current)
        com.example.data.sync.AutoCloudBackupCoordinator.markDirty(context, "card_templates")
        if (syncToCloud) {
            cloudSyncManager.scheduleDebouncedUpload(lightweight)
        }
        return lightweight
    }

    suspend fun saveTemplate(template: CardTemplate, syncToCloud: Boolean = true) = withContext(ioDispatcher) {
        templateMutex.withLock {
            persistTemplateInternal(template, syncToCloud)
        }
    }

    suspend fun duplicateTemplateIsolated(
        source: CardTemplate,
        customName: String? = null,
        syncToCloud: Boolean = true
    ): CardTemplate = withContext(ioDispatcher) {
        templateMutex.withLock {
            val newId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            val cloned = cloneTemplateAssets(
                source = source.copy(
                    id = newId,
                    name = customName?.trim()?.takeIf { it.isNotBlank() } ?: "${source.name} (نسخة)",
                    createdAt = now,
                    updatedAtMillis = now,
                    isDeleted = false
                ),
                newTemplateId = newId
            )
            persistTemplateInternal(cloned, syncToCloud)
        }
    }

    suspend fun resetToDefaultTemplates() = withContext(ioDispatcher) {
        templateMutex.withLock {
            val defaults = getInitialTemplates()
            _templates.value = defaults
            saveTemplatesSync(defaults)
            com.example.data.sync.AutoCloudBackupCoordinator.markDirty(context, "card_templates")
        }
    }

    suspend fun deleteTemplate(templateId: String, syncToCloud: Boolean = true) = withContext(ioDispatcher) {
        templateMutex.withLock {
            val existing = _templates.value.firstOrNull { it.id == templateId }
            val current = _templates.value.filterNot { it.id == templateId }
            _templates.value = current
            saveTemplatesSync(current)
            com.example.data.sync.AutoCloudBackupCoordinator.markDirty(context, "card_templates")
            // Clean local asset files ONLY when no other remaining template references the exact same file path
            existing?.customBackgroundImagePath?.takeIf { it.isNotBlank() }?.let { path ->
                if (current.none { it.customBackgroundImagePath == path || it.logoImagePath == path }) {
                    runCatching { File(path).delete() }
                }
            }
            existing?.logoImagePath?.takeIf { it.isNotBlank() }?.let { path ->
                if (current.none { it.logoImagePath == path || it.customBackgroundImagePath == path }) {
                    runCatching { File(path).delete() }
                }
            }
            if (syncToCloud) {
                cloudSyncManager.uploadSoftDelete(templateId)
            }
        }
    }

    /**
     * Performs bidirectional non-destructive cloud sync under `users/{uid}/card_templates/{templateId}`
     * and persists the merged template list atomically to local offline storage.
     */
    suspend fun syncTemplatesWithCloud(): List<CardTemplate> = withContext(ioDispatcher) {
        templateMutex.withLock {
            val merged = cloudSyncManager.syncBidirectional(_templates.value)
            val materialized = merged.map { materializeCustomBgFile(it) }
            if (materialized.isNotEmpty()) {
                _templates.value = materialized
                saveTemplatesSync(materialized)
            }
            _templates.value
        }
    }

    suspend fun generateBatch(
        template: CardTemplate,
        profileName: String,
        count: Int,
        prefix: String,
        usernameLength: Int,
        passwordPattern: PasswordPattern,
        characterSet: CardCharacterSet = CardCharacterSet.NUMBERS_ONLY,
        targetMikrotikHost: String = "",
        internalNote: String = "",
        injectionTarget: CardInjectionTarget = CardInjectionTarget.HOTSPOT,
        exportDestination: CardBatchExportDestination = CardBatchExportDestination.PRINT_PDF
    ): CardBatch = withContext(ioDispatcher) {
        batchMutex.withLock {
        val nextBatchNum = (_batches.value.maxOfOrNull { it.batchNumber } ?: 0L) + 1L
        val batchId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val profile = profileName.ifBlank { "default" }
        val packageTitle = template.targetPackageName.ifBlank { template.name.ifBlank { profile } }
        val date = java.text.SimpleDateFormat("dd/MM", Locale.US).format(java.util.Date(now))
        val displayTitle = "$packageTitle (${template.quotaText}) - $date #$nextBatchNum"

        val cards = mutableListOf<GeneratedCard>()
        // Global cross-batch deduplication: seed with all previously generated voucher usernames
        val existingUsernames = _batches.value
            .asSequence()
            .flatMap { it.cards.asSequence() }
            .map { it.username }
            .toMutableSet()

        for (i in 1..count) {
            val username = CryptographicCardCodeEngine.generateUniqueCode(
                prefix = prefix,
                totalLength = usernameLength,
                characterSet = characterSet,
                existingCodes = existingUsernames
            )
            existingUsernames.add(username)

            val password = CryptographicCardCodeEngine.generatePassword(
                pattern = passwordPattern,
                username = username,
                length = CryptographicCardCodeEngine.DEFAULT_PASSWORD_LENGTH
            )

            val serialNumber = String.format(java.util.Locale.US, "%06d", i)

            // Construct captive portal instant login URL
            val baseUrl = template.hotspotLoginUrl.trimEnd('/')
            val loginUrl = "$baseUrl?username=$username&password=$password"

            cards.add(
                GeneratedCard(
                    id = UUID.randomUUID().toString(),
                    serialNumber = serialNumber,
                    username = username,
                    password = password,
                    priceText = template.priceText,
                    quotaText = template.quotaText,
                    validityText = template.validityText,
                    networkName = template.networkName,
                    supportPhone = template.supportPhone,
                    loginUrlWithCredentials = loginUrl,
                    batchId = batchId
                )
            )
        }

        val batch = CardBatch(
            id = batchId,
            batchNumber = nextBatchNum,
            batchTitle = displayTitle,
            displayTitle = displayTitle,
            mikrotikComment = createMikrotikBatchComment(profile, now, nextBatchNum),
            internalNote = internalNote,
            injectionTarget = injectionTarget,
            templateId = template.id,
            templateSnapshot = template.copy(customBackgroundImageBase64 = null),
            profileName = profile,
            cardCount = count,
            prefix = prefix,
            usernameLength = usernameLength,
            passwordPattern = passwordPattern,
            cards = cards,
            createdAt = now,
            isSyncedToMikrotik = false,
            targetMikrotikHost = targetMikrotikHost,
            exportDestination = exportDestination
        )

        val updatedBatches = listOf(batch) + _batches.value
        _batches.value = updatedBatches
        saveBatchesSync(updatedBatches)
        com.example.data.sync.AutoCloudBackupCoordinator.markDirty(context, "card_batches")

        batch
        }
    }

    suspend fun deleteBatch(batchId: String) = withContext(ioDispatcher) {
        batchMutex.withLock {
            val updated = _batches.value.filterNot { it.id == batchId }
            _batches.value = updated
            saveBatchesSync(updated)
            compactInjectionJournal()
            com.example.data.sync.AutoCloudBackupCoordinator.markDirty(context, "card_batches")
        }
    }

    suspend fun markBatchSynced(batchId: String, host: String) = withContext(ioDispatcher) {
        batchMutex.withLock {
            val updated = _batches.value.map {
                if (it.id == batchId) {
                    it.copy(
                        isSyncedToMikrotik = true,
                        targetMikrotikHost = host,
                        injectionStatus = CardInjectionStatus.INJECTED,
                        injectionCompletedAt = System.currentTimeMillis()
                    )
                } else it
            }
            _batches.value = updated
            saveBatchesSync(updated)
            compactInjectionJournal()
            com.example.data.sync.AutoCloudBackupCoordinator.markDirty(context, "card_batches")
        }
    }

    suspend fun markBatchInjectionStarted(batchId: String, host: String) = withContext(ioDispatcher) {
        batchMutex.withLock {
            updateBatch(batchId) {
                it.copy(injectionStatus = CardInjectionStatus.INJECTING, targetMikrotikHost = host)
            }
        }
    }

    suspend fun markBatchCardsInjected(
        batchId: String,
        cardIds: List<String>,
        forceSync: Boolean = false
    ) = withContext(ioDispatcher) {
        if (cardIds.isEmpty()) return@withContext
        batchMutex.withLock {
            val batch = _batches.value.firstOrNull { it.id == batchId } ?: error("دفعة الكروت غير موجودة")
            val knownIds = injectedIdsByBatch.getOrPut(batchId) { batch.injectedCardIds.toMutableSet() }
            val newIds = cardIds.filterNot { it in knownIds }.distinct()
            if (newIds.isEmpty()) return@withLock
            val projectedSyncCount = pendingJournalSyncCount + newIds.size
            val shouldSync = forceSync ||
                projectedSyncCount >= JOURNAL_FSYNC_INTERVAL ||
                (knownIds.size + newIds.size) >= batch.cardCount
            FileOutputStream(injectionJournalFile, true).use { output ->
                newIds.forEach { id ->
                    output.write("$batchId\t$id\n".toByteArray(Charsets.UTF_8))
                }
                if (shouldSync) {
                    output.fd.sync()
                }
            }
            knownIds.addAll(newIds)
            pendingJournalSyncCount = if (shouldSync) 0 else projectedSyncCount
        }
    }

    suspend fun finishBatchInjection(batchId: String, host: String, failed: Boolean) = withContext(ioDispatcher) {
        batchMutex.withLock {
            val updated = _batches.value.map { batch ->
                if (batch.id != batchId) return@map batch
                val injectedIds = (batch.injectedCardIds + injectedIdsByBatch[batchId].orEmpty()).distinct()
                val injected = injectedIds.size.coerceAtMost(batch.cardCount)
                val complete = injected == batch.cardCount
                batch.copy(
                    injectedCardIds = injectedIds,
                    injectionStatus = when {
                        complete -> CardInjectionStatus.INJECTED
                        injected > 0 -> CardInjectionStatus.PARTIAL
                        failed -> CardInjectionStatus.PENDING
                        else -> CardInjectionStatus.PENDING
                    },
                    isSyncedToMikrotik = complete,
                    targetMikrotikHost = host,
                    injectionCompletedAt = if (complete) System.currentTimeMillis() else null
                )
            }
            _batches.value = updated
            saveBatchesSync(updated)
            compactInjectionJournal()
            pendingJournalSyncCount = 0
            com.example.data.sync.AutoCloudBackupCoordinator.markDirty(context, "card_batches")
        }
    }

    suspend fun addBatchStockToInventory(batchId: String): BatchStockInResult = withContext(ioDispatcher) {
        batchMutex.withLock {
            val batch = _batches.value.firstOrNull { it.id == batchId } ?: error("دفعة الكروت غير موجودة")
            if (batch.isStockAdded) {
                return@withLock BatchStockInResult(
                    batch.inventoryPackageId.orEmpty(),
                    batch.templateSnapshot.targetPackageName.ifBlank { batch.profileName },
                    batch.injectedCardIds.size,
                    alreadyAdded = true
                )
            }
            require(batch.injectionStatus == CardInjectionStatus.INJECTED) {
                "لا يمكن إضافة مخزون قبل اكتمال حقن الدفعة"
            }
            val quantity = batch.injectedCardIds.size.coerceAtMost(batch.cardCount)
            require(quantity > 0) { "لا توجد كروت مؤكدة الحقن لإضافتها إلى المخزون" }

            val stockDocId = "CARD_BATCH_INJECTION:$batchId"
            val inventory = database.withTransaction {
                val dao = database.cardPackageDao()
                val existingMovement = dao.getStockMovementByDocId(stockDocId)
                if (existingMovement != null) {
                    require(existingMovement.quantity == quantity) {
                        "كمية حركة المخزون المسجلة لا تطابق عدد كروت الدفعة"
                    }
                    val existingPackage = dao.getPackageById(existingMovement.packageId)
                        ?: error("تعذر العثور على الباقة المرتبطة بحركة مخزون الدفعة")
                    BatchStockInResult(
                        existingPackage.id,
                        existingPackage.name,
                        existingMovement.quantity,
                        alreadyAdded = true
                    )
                } else {
                    val allPackages = dao.getAllPackagesSync()
                    val packageName = batch.templateSnapshot.targetPackageName
                        .ifBlank { batch.templateSnapshot.name.ifBlank { batch.profileName } }
                    val inventoryPackage = allPackages.firstOrNull {
                        it.profileName.equals(batch.profileName, ignoreCase = true)
                    } ?: allPackages.firstOrNull { it.name.equals(packageName, ignoreCase = true) }
                        ?: CardPackageEntity(
                            id = UuidUtils.newTimeOrderedId(),
                            name = packageName,
                            durationOrQuota = formatDurationOrQuota(
                                batch.getEffectivePlan().dataQuotaMb,
                                batch.getEffectivePlan().uptimeHours,
                                batch.getEffectivePlan().validityDays,
                                batch.profileName
                            ),
                            wholesalePriceMinor = batch.getEffectivePlan().wholesalePriceMinor,
                            retailPriceMinor = batch.getEffectivePlan().retailPriceMinor
                                .takeIf { it > 0L } ?: parsePriceMinor(batch.templateSnapshot.priceText)
                        ).also { dao.insertPackage(it) }

                    dao.insertStockMovement(
                        StockMovementEntity(
                            id = UuidUtils.newTimeOrderedId(),
                            packageId = inventoryPackage.id,
                            docId = stockDocId,
                            type = "RECEIVE",
                            quantity = quantity,
                            movementDateEpochDay = TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis()),
                            createdAt = System.currentTimeMillis()
                        )
                    )
                    BatchStockInResult(inventoryPackage.id, inventoryPackage.name, quantity)
                }
            }

            val updated = _batches.value.map {
                if (it.id == batchId) it.copy(isStockAdded = true, inventoryPackageId = inventory.packageId) else it
            }
            _batches.value = updated
            saveBatchesSync(updated)
            com.example.data.sync.AutoCloudBackupCoordinator.markDirty(context, "card_batches")
            inventory
        }
    }

    suspend fun markBatchPrinted(batchId: String) = withContext(ioDispatcher) {
        batchMutex.withLock {
            updateBatch(batchId) {
                if (it.printStatus == CardPrintStatus.PRINTED) it
                else it.copy(printStatus = CardPrintStatus.PRINTED, printedAt = System.currentTimeMillis())
            }
        }
    }

    suspend fun markBatchExternalWalletExported(batchId: String) = withContext(ioDispatcher) {
        batchMutex.withLock {
            updateBatch(batchId) {
                it.copy(
                    exportDestination = CardBatchExportDestination.EXTERNAL_WALLET,
                    externalWalletExportedAt = System.currentTimeMillis()
                )
            }
        }
    }

    private suspend fun updateBatch(batchId: String, transform: (CardBatch) -> CardBatch) {
        val current = _batches.value.map { batch ->
            val journalIds = injectedIdsByBatch[batch.id].orEmpty()
            if (journalIds.isEmpty()) batch
            else {
                val injectedIds = (batch.injectedCardIds + journalIds).distinct()
                batch.copy(
                    injectedCardIds = injectedIds,
                    injectionStatus = when {
                        injectedIds.size >= batch.cardCount -> CardInjectionStatus.INJECTED
                        batch.injectionStatus == CardInjectionStatus.INJECTING -> CardInjectionStatus.PARTIAL
                        else -> batch.injectionStatus
                    }
                )
            }
        }
        require(current.any { it.id == batchId }) { "دفعة الكروت غير موجودة" }
        val updated = current.map { if (it.id == batchId) transform(it) else it }
        _batches.value = updated
        saveBatchesSync(updated)
        compactInjectionJournal()
        com.example.data.sync.AutoCloudBackupCoordinator.markDirty(context, "card_batches")
    }

    private fun compactInjectionJournal() {
        if (injectionJournalFile.exists() && !injectionJournalFile.delete()) {
            error("تعذر تنظيف سجل تقدم حقن الدفعات")
        }
        injectedIdsByBatch.clear()
    }

    private fun parsePriceMinor(priceText: String): Long {
        val wholeCurrency = priceText.filter { it in '0'..'9' }.toLongOrNull() ?: 0L
        return Math.multiplyExact(wholeCurrency, 100L)
    }

    private fun saveTemplatesSync(list: List<CardTemplate>) {
        try {
            val type = Types.newParameterizedType(List::class.java, CardTemplate::class.java)
            val adapter = moshi.adapter<List<CardTemplate>>(type)
            val atomicFile = AtomicFile(templatesFile)
            val output = atomicFile.startWrite()
            try {
                output.write(adapter.toJson(list).toByteArray(Charsets.UTF_8))
                atomicFile.finishWrite(output)
            } catch (e: Exception) {
                atomicFile.failWrite(output)
                throw e
            }
        } catch (_: Exception) {}
    }

    private fun saveBatchesSync(list: List<CardBatch>) {
        val type = Types.newParameterizedType(List::class.java, CardBatch::class.java)
        val adapter = moshi.adapter<List<CardBatch>>(type)
        val atomicFile = AtomicFile(batchesFile)
        val output = atomicFile.startWrite()
        try {
            output.write(adapter.toJson(list).toByteArray(Charsets.UTF_8))
            atomicFile.finishWrite(output)
        } catch (error: Exception) {
            atomicFile.failWrite(output)
            throw error
        }
    }

    fun getInitialTemplates(): List<CardTemplate> {
        val (savedNetworkName, savedSupportPhone) = com.example.data.network.NetworkRepository.readSavedNetworkIdentity(context)
        return listOf(
            CardTemplate(
                id = "tpl_cyber_neon_2026",
                name = "سايبر نيون 2026 (Cyber Neon)",
                networkName = savedNetworkName,
                priceText = "500 ر.ي",
                quotaText = "2 جيجابايت",
                validityText = "صلاحية 7 أيام",
                headline = "إنترنت فائق السرعة",
                footerNote = "امسح الرمز أو ادخل الكود للاتصال الفوري",
                supportPhone = savedSupportPhone,
                hotspotLoginUrl = "",
                primaryColorHex = 0xFF00F0FF,
                backgroundColorHex = 0xFF080318,
                gradientEndColorHex = 0xFF12062B,
                textColorHex = 0xFFFFFFFF,
                accentColorHex = 0xFFFF007F,
                badgeBgColorHex = 0xFF00F0FF,
                badgeTextColorHex = 0xFF000000,
                codeBoxStyle = CodeBoxStyle.PILL_BADGE,
                themePreset = CardThemePreset.CYBER_NEON
            ),
            CardTemplate(
                id = "tpl_royal_gold_vip",
                name = "ذهب ملكي VIP (Royal Gold)",
                networkName = savedNetworkName,
                priceText = "1,000 ر.ي",
                quotaText = "5 جيجابايت",
                validityText = "صلاحية 15 يوم",
                headline = "باقة كبار الشخصيات",
                footerNote = "شكراً لاختياركم شبكتنا المتميزة",
                supportPhone = savedSupportPhone,
                hotspotLoginUrl = "",
                primaryColorHex = 0xFFEAB308,
                backgroundColorHex = 0xFF0C0A09,
                gradientEndColorHex = 0xFF1C1917,
                textColorHex = 0xFFFEF08A,
                accentColorHex = 0xFFCA8A04,
                badgeBgColorHex = 0xFFEAB308,
                badgeTextColorHex = 0xFF000000,
                codeBoxStyle = CodeBoxStyle.MODERN_BOX,
                themePreset = CardThemePreset.ROYAL_GOLD
            ),
            CardTemplate(
                id = "tpl_corporate_blue",
                name = "أزرق فايبر كلاسيك (Fiber Blue)",
                networkName = savedNetworkName,
                priceText = "300 ر.ي",
                quotaText = "1.5 جيجابايت",
                validityText = "صلاحية 3 أيام",
                headline = "اتصال مستقر بلا انقطاع",
                footerNote = "خدمة العملاء متاحة 24/7",
                supportPhone = savedSupportPhone,
                hotspotLoginUrl = "",
                primaryColorHex = 0xFF38BDF8,
                backgroundColorHex = 0xFF071322,
                gradientEndColorHex = 0xFF0F2744,
                textColorHex = 0xFFFFFFFF,
                accentColorHex = 0xFF0284C7,
                badgeBgColorHex = 0xFF0284C7,
                badgeTextColorHex = 0xFFFFFFFF,
                codeBoxStyle = CodeBoxStyle.TICKET_DASHED,
                themePreset = CardThemePreset.CORPORATE_BLUE
            ),
            CardTemplate(
                id = "tpl_clean_print_economy",
                name = "أبيض ناصع 300DPI (موفر للحبر)",
                networkName = savedNetworkName,
                priceText = "200 ر.ي",
                quotaText = "1 جيجابايت",
                validityText = "صلاحية 24 ساعة",
                headline = "كرت إنترنت يومي اقتصادي",
                footerNote = "امسح الرمز بكاميرا الهاتف",
                supportPhone = savedSupportPhone,
                hotspotLoginUrl = "",
                primaryColorHex = 0xFF0284C7,
                backgroundColorHex = 0xFFFFFFFF,
                gradientEndColorHex = 0xFFF8FAFC,
                textColorHex = 0xFF0F172A,
                accentColorHex = 0xFF64748B,
                badgeBgColorHex = 0xFF0F172A,
                badgeTextColorHex = 0xFFFFFFFF,
                codeBoxStyle = CodeBoxStyle.MODERN_BOX,
                themePreset = CardThemePreset.CLEAN_WHITE
            ),
            CardTemplate(
                id = "tpl_scratch_card",
                name = "كرت كشط أمني (Scratch Card)",
                networkName = savedNetworkName,
                priceText = "500 ر.ي",
                quotaText = "2 جيجابايت",
                validityText = "صلاحية 7 أيام",
                headline = "امسح الشريط برفق للكشف عن الكود",
                footerNote = "لا تقبل البطاقة إذا كان الشريط مكشوطاً",
                supportPhone = savedSupportPhone,
                hotspotLoginUrl = "",
                primaryColorHex = 0xFFF59E0B,
                backgroundColorHex = 0xFF1E293B,
                gradientEndColorHex = 0xFF0F172A,
                textColorHex = 0xFFFFFFFF,
                accentColorHex = 0xFFD97706,
                badgeBgColorHex = 0xFFF59E0B,
                badgeTextColorHex = 0xFF000000,
                codeBoxStyle = CodeBoxStyle.SCRATCH_FOIL,
                themePreset = CardThemePreset.SCRATCH_CARD
            )
        )
    }

    companion object {
        const val MAX_INLINE_BACKUP_BG_BYTES = 64 * 1024
        private const val JOURNAL_FSYNC_INTERVAL = 20

        @Volatile
        private var instance: CardStudioRepository? = null

        fun getInstance(context: Context): CardStudioRepository {
            return instance ?: synchronized(this) {
                instance ?: CardStudioRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
