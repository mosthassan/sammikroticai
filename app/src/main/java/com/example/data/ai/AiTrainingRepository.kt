package com.example.data.ai

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import com.example.core.firebase.FirebaseInitializer
import com.example.core.model.UuidUtils
import com.example.data.local.AppDatabase
import com.example.data.local.entity.AiTrainingExampleEntity
import com.example.domain.ai.AiPiiSanitizer
import com.example.domain.ai.AiToolDefinitions
import com.example.domain.subscription.AdminAuthPolicy
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

@Keep
data class AiTrainingSubmission(
    val id: String = "",
    val ownerUid: String = "",
    val mode: String = "NETWORK",
    val userQuerySanitized: String = "",
    val assistantResponseSanitized: String = "",
    val plannedActionType: String? = null,
    val plannedPreviewSanitized: String? = null,
    val rating: Int = 1,
    val correctionText: String = "",
    val expectedActionType: String? = null,
    val category: String = "GENERAL",
    val approvalStatus: String = AiTrainingExampleEntity.STATUS_SYNCED_PENDING_REVIEW,
    val sourceRole: String = "NETWORK_OWNER",
    val createdAtEpochMs: Long = 0L,
    val updatedAtEpochMs: Long = 0L
)

@Keep
data class AiKnowledgeRule(
    val id: String = "",
    val ruleType: String = TYPE_EXAMPLE, // "EXAMPLE" or "RULE"
    val category: String = "GENERAL",
    val title: String = "",
    val questionSanitized: String = "",
    val answerOrRuleSanitized: String = "",
    val actionType: String? = null,
    val priority: Int = 50,
    val isActive: Boolean = true,
    val createdByEmail: String = "",
    val updatedAtEpochMs: Long = 0L
) {
    companion object {
        const val TYPE_EXAMPLE = "EXAMPLE"
        const val TYPE_RULE = "RULE"
    }
}

class AiTrainingRepository(
    private val context: Context,
    private val db: AppDatabase = AppDatabase.getInstance(context)
) {
    private val dao = db.aiTrainingDao()
    private val appContext = context.applicationContext ?: context
    private val cachePrefs = appContext.getSharedPreferences(PREFS_CACHE_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var inMemoryKnowledgeCache: List<AiKnowledgeRule>? = null

    @Volatile
    private var lastKnowledgeSyncEpochMs: Long = 0L

    fun getCachedKnowledgeRulesInstant(): List<AiKnowledgeRule> {
        inMemoryKnowledgeCache?.let { return it }
        return loadKnowledgeCache().also { inMemoryKnowledgeCache = it }
    }

    fun observeLocalExamples(): Flow<List<AiTrainingExampleEntity>> = dao.observeAll()

    fun observePendingSyncCount(): Flow<Int> = dao.observePendingSyncCount()

    private fun resolveFirestore(): FirebaseFirestore? {
        return try {
            FirebaseInitializer.ensureInitialized(appContext)
            if (FirebaseApp.getApps(appContext).isEmpty()) return null
            val dbIdRes = appContext.resources.getIdentifier("firestore_database_id", "string", appContext.packageName)
            val dbId = if (dbIdRes != 0) runCatching { appContext.getString(dbIdRes) }.getOrNull() else null
            if (!dbId.isNullOrBlank() && dbId != "(default)") {
                FirebaseFirestore.getInstance(FirebaseApp.getInstance(), dbId)
            } else {
                FirebaseFirestore.getInstance()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Firestore unavailable: ${e.message}")
            null
        }
    }

    suspend fun submitFeedback(
        mode: String,
        rawQuery: String,
        rawResponse: String,
        plannedActionType: String?,
        plannedPreview: String?,
        isPositive: Boolean,
        correctionText: String = "",
        expectedActionType: String? = null,
        category: String = "GENERAL",
        sourceRole: String = "NETWORK_OWNER"
    ): Result<AiTrainingExampleEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val now = System.currentTimeMillis()
            val sanitizedQuery = AiPiiSanitizer.sanitize(rawQuery)
            val sanitizedResponse = AiPiiSanitizer.sanitize(rawResponse)
            val sanitizedPreview = plannedPreview?.let { AiPiiSanitizer.sanitize(it) }?.takeIf { it.isNotBlank() }
            val sanitizedCorrection = AiPiiSanitizer.sanitize(correctionText)

            val entity = AiTrainingExampleEntity(
                id = "ait_${UuidUtils.newTimeOrderedId()}",
                mode = mode,
                userQuerySanitized = sanitizedQuery,
                assistantResponseSanitized = sanitizedResponse,
                plannedActionType = plannedActionType,
                plannedPreviewSanitized = sanitizedPreview,
                rating = if (isPositive) 1 else -1,
                adminCorrectionText = sanitizedCorrection,
                expectedActionType = expectedActionType?.takeIf { it.isNotBlank() && it != "NONE" },
                category = category.ifBlank { "GENERAL" },
                approvalStatus = AiTrainingExampleEntity.STATUS_LOCAL_DRAFT,
                syncStatus = AiTrainingExampleEntity.SYNC_PENDING,
                sourceRole = sourceRole,
                createdAtEpochMs = now,
                updatedAtEpochMs = now
            )
            dao.insert(entity)
            entity
        }
    }

    suspend fun syncPendingBatchToCloud(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val user = FirebaseAuth.getInstance().currentUser
                ?: throw IllegalStateException("يرجى تسجيل الدخول بحساب Google لمزامنة أمثلة التدريب.")
            val fs = resolveFirestore()
                ?: throw IllegalStateException("خدمة السحابة غير مهيأة حالياً.")

            val pending = dao.getPendingSyncBatch()
            if (pending.isEmpty()) return@runCatching 0

            val chunks = pending.chunked(25)
            var syncedCount = 0
            val now = System.currentTimeMillis()

            for (chunk in chunks) {
                val batch = fs.batch()
                val ids = mutableListOf<String>()
                for (item in chunk) {
                    val docRef = fs.collection(COLLECTION_SUBMISSIONS).document(item.id)
                    val payload = hashMapOf<String, Any?>(
                        "id" to item.id,
                        "ownerUid" to user.uid,
                        "mode" to item.mode,
                        "userQuerySanitized" to AiPiiSanitizer.sanitize(item.userQuerySanitized),
                        "assistantResponseSanitized" to AiPiiSanitizer.sanitize(item.assistantResponseSanitized),
                        "plannedActionType" to item.plannedActionType,
                        "plannedPreviewSanitized" to item.plannedPreviewSanitized?.let { AiPiiSanitizer.sanitize(it) },
                        "rating" to item.rating,
                        "correctionText" to AiPiiSanitizer.sanitize(item.adminCorrectionText),
                        "expectedActionType" to item.expectedActionType,
                        "category" to item.category,
                        "approvalStatus" to AiTrainingExampleEntity.STATUS_SYNCED_PENDING_REVIEW,
                        "sourceRole" to item.sourceRole,
                        "createdAtEpochMs" to item.createdAtEpochMs,
                        "updatedAtEpochMs" to now
                    )
                    batch.set(docRef, payload)
                    ids.add(item.id)
                }
                batch.commit().await()
                dao.updateSyncState(
                    ids = ids,
                    syncStatus = AiTrainingExampleEntity.SYNC_SYNCED,
                    approvalStatus = AiTrainingExampleEntity.STATUS_SYNCED_PENDING_REVIEW,
                    updatedAt = now
                )
                syncedCount += ids.size
            }
            syncedCount
        }
    }

    suspend fun fetchActiveKnowledgeRules(
        forceRemote: Boolean = false,
        timeoutMs: Long = KNOWLEDGE_FETCH_TIMEOUT_MS
    ): List<AiKnowledgeRule> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = getCachedKnowledgeRulesInstant()
        if (!forceRemote && lastKnowledgeSyncEpochMs > 0L && (now - lastKnowledgeSyncEpochMs) < KNOWLEDGE_SYNC_TTL_MS) {
            return@withContext cached
        }
        val fs = resolveFirestore()
        val signedIn = runCatching { FirebaseAuth.getInstance().currentUser != null }.getOrDefault(false)
        if (fs != null && signedIn) {
            val remote = withTimeoutOrNull(timeoutMs) {
                runCatching {
                    val snap = fs.collection(COLLECTION_KNOWLEDGE_RULES)
                        .limit(60)
                        .get()
                        .await()
                    snap.documents.mapNotNull { docToKnowledgeRule(it.id, it.data) }
                        .filter { it.isActive && it.answerOrRuleSanitized.isNotBlank() }
                        .sortedWith(compareByDescending<AiKnowledgeRule> { it.priority }.thenByDescending { it.updatedAtEpochMs })
                }.onFailure { err ->
                    Log.w(TAG, "Failed fetching ai_knowledge_rules from Firestore: ${err.message}", err)
                }.getOrNull()
            }
            if (remote != null) {
                Log.d(TAG, "Fetched ${remote.size} active ai_knowledge_rules from Firestore.")
                inMemoryKnowledgeCache = remote
                lastKnowledgeSyncEpochMs = System.currentTimeMillis()
                saveKnowledgeCache(remote)
                return@withContext remote
            } else {
                Log.d(TAG, "ai_knowledge_rules remote fetch timed out after ${timeoutMs}ms; using cached rules (${cached.size}).")
            }
        } else {
            Log.d(TAG, "Skipping remote ai_knowledge_rules fetch (fs=${fs != null}, signedIn=$signedIn); using local cache.")
        }
        cached
    }

    suspend fun fetchAdminSubmissions(): Result<List<AiTrainingSubmission>> = withContext(Dispatchers.IO) {
        runCatching {
            requireSystemAdmin()
            val fs = resolveFirestore() ?: throw IllegalStateException("Firestore غير متاح")
            val snap = fs.collection(COLLECTION_SUBMISSIONS)
                .orderBy("updatedAtEpochMs", Query.Direction.DESCENDING)
                .limit(100)
                .get()
                .await()
            snap.documents.mapNotNull { doc ->
                val data = doc.data ?: return@mapNotNull null
                AiTrainingSubmission(
                    id = doc.id,
                    ownerUid = data["ownerUid"] as? String ?: "",
                    mode = data["mode"] as? String ?: "NETWORK",
                    userQuerySanitized = data["userQuerySanitized"] as? String ?: "",
                    assistantResponseSanitized = data["assistantResponseSanitized"] as? String ?: "",
                    plannedActionType = data["plannedActionType"] as? String,
                    plannedPreviewSanitized = data["plannedPreviewSanitized"] as? String,
                    rating = (data["rating"] as? Number)?.toInt() ?: 1,
                    correctionText = data["correctionText"] as? String ?: "",
                    expectedActionType = data["expectedActionType"] as? String,
                    category = data["category"] as? String ?: "GENERAL",
                    approvalStatus = data["approvalStatus"] as? String
                        ?: AiTrainingExampleEntity.STATUS_SYNCED_PENDING_REVIEW,
                    sourceRole = data["sourceRole"] as? String ?: "NETWORK_OWNER",
                    createdAtEpochMs = (data["createdAtEpochMs"] as? Number)?.toLong() ?: 0L,
                    updatedAtEpochMs = (data["updatedAtEpochMs"] as? Number)?.toLong() ?: 0L
                )
            }
        }
    }

    suspend fun fetchAdminKnowledgeRules(): Result<List<AiKnowledgeRule>> = withContext(Dispatchers.IO) {
        runCatching {
            requireSystemAdmin()
            val fs = resolveFirestore() ?: throw IllegalStateException("Firestore غير متاح")
            val snap = fs.collection(COLLECTION_KNOWLEDGE_RULES)
                .orderBy("updatedAtEpochMs", Query.Direction.DESCENDING)
                .limit(100)
                .get()
                .await()
            val list = snap.documents.mapNotNull { docToKnowledgeRule(it.id, it.data) }
            saveKnowledgeCache(list.filter { it.isActive })
            list
        }
    }

    suspend fun approveAndPromoteSubmission(
        submission: AiTrainingSubmission,
        editedQuestion: String,
        editedAnswer: String,
        editedActionType: String?,
        editedCategory: String
    ): Result<AiKnowledgeRule> = withContext(Dispatchers.IO) {
        runCatching {
            val adminEmail = requireSystemAdmin()
            val fs = resolveFirestore() ?: throw IllegalStateException("Firestore غير متاح")
            val now = System.currentTimeMillis()
            val cleanQuestion = AiPiiSanitizer.sanitize(editedQuestion)
            val cleanAnswer = AiPiiSanitizer.sanitize(editedAnswer)
            require(cleanQuestion.isNotBlank() && cleanAnswer.isNotBlank()) {
                "يرجى إدخال صيغة السؤال والإجابة المعتمدة قبل الحفظ."
            }

            val ruleId = "akr_${UuidUtils.newTimeOrderedId()}"
            val cleanAction = editedActionType?.takeIf { it.isNotBlank() && it != "NONE" }
            val rule = AiKnowledgeRule(
                id = ruleId,
                ruleType = AiKnowledgeRule.TYPE_EXAMPLE,
                category = editedCategory.ifBlank { submission.category },
                title = cleanQuestion.take(64),
                questionSanitized = cleanQuestion,
                answerOrRuleSanitized = cleanAnswer,
                actionType = cleanAction,
                priority = 75,
                isActive = true,
                createdByEmail = adminEmail,
                updatedAtEpochMs = now
            )

            val batch = fs.batch()
            val ruleRef = fs.collection(COLLECTION_KNOWLEDGE_RULES).document(ruleId)
            batch.set(ruleRef, knowledgeRuleToMap(rule))

            val subRef = fs.collection(COLLECTION_SUBMISSIONS).document(submission.id)
            batch.update(
                subRef,
                mapOf(
                    "approvalStatus" to AiTrainingExampleEntity.STATUS_APPROVED_GOLDEN,
                    "correctionText" to cleanAnswer,
                    "expectedActionType" to cleanAction,
                    "updatedAtEpochMs" to now
                )
            )
            batch.commit().await()

            runCatching {
                dao.updateApproval(
                    id = submission.id,
                    approvalStatus = AiTrainingExampleEntity.STATUS_APPROVED_GOLDEN,
                    correctionText = cleanAnswer,
                    expectedActionType = cleanAction,
                    updatedAt = now
                )
            }
            rule
        }
    }

    suspend fun rejectSubmission(submissionId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requireSystemAdmin()
            val fs = resolveFirestore() ?: throw IllegalStateException("Firestore غير متاح")
            val now = System.currentTimeMillis()
            fs.collection(COLLECTION_SUBMISSIONS).document(submissionId)
                .update(
                    mapOf(
                        "approvalStatus" to AiTrainingExampleEntity.STATUS_REJECTED,
                        "updatedAtEpochMs" to now
                    )
                )
                .await()
            runCatching {
                dao.updateApproval(
                    id = submissionId,
                    approvalStatus = AiTrainingExampleEntity.STATUS_REJECTED,
                    correctionText = "",
                    expectedActionType = null,
                    updatedAt = now
                )
            }
            Unit
        }
    }

    suspend fun upsertKnowledgeRule(rule: AiKnowledgeRule): Result<AiKnowledgeRule> = withContext(Dispatchers.IO) {
        runCatching {
            val adminEmail = requireSystemAdmin()
            val fs = resolveFirestore() ?: throw IllegalStateException("Firestore غير متاح")
            val now = System.currentTimeMillis()
            val cleanQuestion = AiPiiSanitizer.sanitize(rule.questionSanitized)
            val cleanAnswer = AiPiiSanitizer.sanitize(rule.answerOrRuleSanitized)
            val cleanTitle = AiPiiSanitizer.sanitize(rule.title).ifBlank {
                cleanQuestion.ifBlank { cleanAnswer }.take(64)
            }
            require(cleanAnswer.isNotBlank()) { "نص القاعدة أو المثال مطلوب." }

            val finalRule = rule.copy(
                id = rule.id.ifBlank { "akr_${UuidUtils.newTimeOrderedId()}" },
                title = cleanTitle,
                questionSanitized = cleanQuestion,
                answerOrRuleSanitized = cleanAnswer,
                actionType = rule.actionType?.takeIf { it.isNotBlank() && it != "NONE" },
                createdByEmail = adminEmail,
                updatedAtEpochMs = now
            )

            fs.collection(COLLECTION_KNOWLEDGE_RULES).document(finalRule.id)
                .set(knowledgeRuleToMap(finalRule))
                .await()
            finalRule
        }
    }

    suspend fun toggleKnowledgeRuleActive(ruleId: String, isActive: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requireSystemAdmin()
            val fs = resolveFirestore() ?: throw IllegalStateException("Firestore غير متاح")
            fs.collection(COLLECTION_KNOWLEDGE_RULES).document(ruleId)
                .update(
                    mapOf(
                        "isActive" to isActive,
                        "updatedAtEpochMs" to System.currentTimeMillis()
                    )
                )
                .await()
            Unit
        }
    }

    suspend fun deleteKnowledgeRule(ruleId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requireSystemAdmin()
            val fs = resolveFirestore() ?: throw IllegalStateException("Firestore غير متاح")
            fs.collection(COLLECTION_KNOWLEDGE_RULES).document(ruleId).delete().await()
            Unit
        }
    }

    suspend fun buildAndWriteSanitizedJsonlFile(
        cloudRules: List<AiKnowledgeRule>
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val localRows = dao.getAllSnapshot()
            val lines = mutableListOf<String>()

            val systemBase = "أنت المهندس سام الذكي لشبكات MikroTik وأنظمة توزيع الإنترنت."

            cloudRules.filter { it.isActive }.forEach { rule ->
                val userContent = if (rule.questionSanitized.isNotBlank()) {
                    rule.questionSanitized
                } else {
                    "طبّق القاعدة: ${rule.title}"
                }
                val assistantContent = buildString {
                    append(AiPiiSanitizer.sanitize(rule.answerOrRuleSanitized))
                    if (!rule.actionType.isNullOrBlank()) {
                        append("\n[ACTION:${rule.actionType}]")
                    }
                }
                lines.add(buildJsonlRecord(systemBase, AiPiiSanitizer.sanitize(userContent), assistantContent))
            }

            localRows
                .filter { it.rating > 0 || it.adminCorrectionText.isNotBlank() }
                .forEach { row ->
                    val userText = AiPiiSanitizer.sanitize(row.userQuerySanitized)
                    val assistantText = AiPiiSanitizer.sanitize(
                        row.adminCorrectionText.ifBlank { row.assistantResponseSanitized }
                    )
                    if (userText.isNotBlank() && assistantText.isNotBlank()) {
                        val actionSuffix = (row.expectedActionType ?: row.plannedActionType)
                            ?.takeIf { it.isNotBlank() }
                            ?.let { "\n[ACTION:$it]" }
                            .orEmpty()
                        val sys = if (row.mode == "ERP") AiToolDefinitions.SYSTEM_INSTRUCTION else systemBase
                        lines.add(buildJsonlRecord(sys, userText, assistantText + actionSuffix))
                    }
                }

            require(lines.isNotEmpty()) { "لا توجد أمثلة معتمدة أو مقيمة للتصدير بعد." }

            val exportsDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
            val outFile = File(exportsDir, "sam_ai_training_sanitized_${System.currentTimeMillis()}.jsonl")
            outFile.writeText(lines.joinToString("\n"), Charsets.UTF_8)
            outFile
        }
    }

    private fun buildJsonlRecord(systemText: String, userText: String, assistantText: String): String {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemText))
            .put(JSONObject().put("role", "user").put("content", userText))
            .put(JSONObject().put("role", "assistant").put("content", assistantText))
        return JSONObject().put("messages", messages).toString()
    }

    private fun requireSystemAdmin(): String {
        val email = FirebaseAuth.getInstance().currentUser?.email?.trim()?.lowercase()
        if (email.isNullOrBlank() || !AdminAuthPolicy.isAdmin(email)) {
            throw SecurityException("هذه الصلاحية محصورة بالمسؤول الأعلى للنظام فقط.")
        }
        return email
    }

    private fun knowledgeRuleToMap(rule: AiKnowledgeRule): Map<String, Any?> = mapOf(
        "id" to rule.id,
        "ruleType" to rule.ruleType,
        "category" to rule.category,
        "title" to rule.title,
        "questionSanitized" to rule.questionSanitized,
        "answerOrRuleSanitized" to rule.answerOrRuleSanitized,
        "actionType" to rule.actionType,
        "priority" to rule.priority,
        "isActive" to rule.isActive,
        "createdByEmail" to rule.createdByEmail,
        "updatedAtEpochMs" to rule.updatedAtEpochMs
    )

    private fun docToKnowledgeRule(id: String, data: Map<String, Any>?): AiKnowledgeRule? {
        if (data == null) return null
        val rawActive = data["isActive"] ?: data["active"]
        val resolvedActive = when (rawActive) {
            is Boolean -> rawActive
            is String -> rawActive.trim().equals("true", ignoreCase = true)
            else -> true
        }
        val rawType = (data["ruleType"] as? String ?: data["type"] as? String)
            ?.trim()
            ?.uppercase()
            ?.takeIf { it.isNotBlank() }
            ?: AiKnowledgeRule.TYPE_EXAMPLE
        val rawQuestion = (data["questionSanitized"] as? String)
            ?: (data["question"] as? String)
            ?: ""
        val rawAnswerOrRule = (data["answerOrRuleSanitized"] as? String)
            ?: (data["answer"] as? String)
            ?: (data["rule"] as? String)
            ?: (data["content"] as? String)
            ?: (data["description"] as? String)
            ?: ""
        val rawTitle = (data["title"] as? String)
            ?: (data["name"] as? String)
            ?: rawQuestion.take(64)

        return AiKnowledgeRule(
            id = id,
            ruleType = rawType,
            category = (data["category"] as? String)?.ifBlank { "GENERAL" } ?: "GENERAL",
            title = rawTitle,
            questionSanitized = rawQuestion,
            answerOrRuleSanitized = rawAnswerOrRule,
            actionType = (data["actionType"] as? String)?.takeIf { it.isNotBlank() && it != "NONE" },
            priority = (data["priority"] as? Number)?.toInt() ?: 50,
            isActive = resolvedActive,
            createdByEmail = data["createdByEmail"] as? String ?: "",
            updatedAtEpochMs = (data["updatedAtEpochMs"] as? Number)?.toLong() ?: 0L
        )
    }

    private fun saveKnowledgeCache(rules: List<AiKnowledgeRule>) {
        runCatching {
            val arr = JSONArray()
            rules.take(40).forEach { r ->
                arr.put(
                    JSONObject().apply {
                        put("id", r.id)
                        put("ruleType", r.ruleType)
                        put("category", r.category)
                        put("title", r.title)
                        put("questionSanitized", r.questionSanitized)
                        put("answerOrRuleSanitized", r.answerOrRuleSanitized)
                        put("actionType", r.actionType ?: "")
                        put("priority", r.priority)
                        put("isActive", r.isActive)
                        put("updatedAtEpochMs", r.updatedAtEpochMs)
                    }
                )
            }
            cachePrefs.edit().putString(KEY_CACHED_RULES_JSON, arr.toString()).apply()
            inMemoryKnowledgeCache = rules
        }
    }

    private fun loadKnowledgeCache(): List<AiKnowledgeRule> {
        val raw = cachePrefs.getString(KEY_CACHED_RULES_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                AiKnowledgeRule(
                    id = obj.optString("id"),
                    ruleType = obj.optString("ruleType", AiKnowledgeRule.TYPE_EXAMPLE),
                    category = obj.optString("category", "GENERAL"),
                    title = obj.optString("title"),
                    questionSanitized = obj.optString("questionSanitized"),
                    answerOrRuleSanitized = obj.optString("answerOrRuleSanitized"),
                    actionType = obj.optString("actionType").takeIf { it.isNotBlank() },
                    priority = obj.optInt("priority", 50),
                    isActive = obj.optBoolean("isActive", true),
                    updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val TAG = "AiTrainingRepository"
        private const val PREFS_CACHE_NAME = "sam_ai_knowledge_cache"
        private const val KEY_CACHED_RULES_JSON = "cached_rules_v1"
        const val KNOWLEDGE_FETCH_TIMEOUT_MS = 2_500L
        const val KNOWLEDGE_SYNC_TTL_MS = 5 * 60_000L
        const val COLLECTION_SUBMISSIONS = "ai_training_submissions"
        const val COLLECTION_KNOWLEDGE_RULES = "ai_knowledge_rules"
    }
}
