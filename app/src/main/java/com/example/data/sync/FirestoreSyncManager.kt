package com.example.data.sync

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.example.core.model.RateZone
import com.example.data.local.AppDatabase
import com.example.data.local.dao.DeviceDao
import com.example.data.local.entity.CurrencyRateEntity
import com.example.data.local.entity.OrganizationEntity
import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.NetworkConfig
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.toBackupDto
import com.example.domain.usecase.BackupRestoreUseCase
import com.example.util.NetworkProfileBackupDto
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

const val CLOUD_AUTH_BUILD_VERSION = "v2.6-multi-pos"

sealed class CloudResult<out T> {
    data class Found<T>(val value: T) : CloudResult<T>()
    object NotFound : CloudResult<Nothing>()
    object PermissionDenied : CloudResult<Nothing>()
    object Offline : CloudResult<Nothing>()
    data class Failure(val message: String) : CloudResult<Nothing>()
}

sealed class SyncStatus {
    object Idle : SyncStatus()
    data class InProgress(val message: String, val progressPercent: Int = 0) : SyncStatus()
    data class Success(val lastSyncFormatted: String, val recordsSynced: Int) : SyncStatus()
    data class Error(val errorMessage: String) : SyncStatus()
}

data class CloudBackupMeta(
    val uid: String,
    val userEmail: String,
    val timestamp: Long,
    val documentsCount: Int,
    val journalLinesCount: Int,
    val partiesCount: Int,
    val totalRecords: Int,
    val checksum: String,
    val networkDevicesCount: Int = 0,
    val currencyRatesCount: Int = 0,
    val cardTemplatesCount: Int = 0,
    val cardBatchesCount: Int = 0,
    val networkName: String = "",
    val organizationName: String = "",
    val hasNetworkProfile: Boolean = false,
    val backupId: String = "",
    val isChunked: Boolean = false,
    val chunkCount: Int = 1,
    val totalCipherBytes: Long = 0L,
    val appVersionCode: Int = 10,
    val manifest: BackupManifest? = null,
    val isEncrypted: Boolean = true
)

interface FirestoreAdapter {
    fun isAvailable(): Boolean = true
    fun isAuthRequired(): Boolean = false
    fun currentAuthUid(): String? = null
    suspend fun get(path: String): Map<String, Any?>?
    suspend fun getResult(path: String): CloudResult<Map<String, Any?>> {
        if (!isAvailable()) return CloudResult.Offline
        val data = get(path)
        return if (data != null) CloudResult.Found(data) else CloudResult.NotFound
    }
    suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean = true)
    suspend fun setIfNewerOrEqual(
        path: String,
        incomingMutationTs: Long,
        data: Map<String, Any?>,
        merge: Boolean = true
    ): Boolean {
        val existing = get(path)
        val remoteUpdated = (existing?.get("updatedAtEpochMs") as? Number)?.toLong() ?: 0L
        val remoteDeleted = (existing?.get("deletedAtEpochMs") as? Number)?.toLong() ?: 0L
        val remoteMax = maxOf(remoteUpdated, remoteDeleted)
        if (incomingMutationTs > 0L && remoteMax > incomingMutationTs) {
            return false
        }
        set(path, data, merge)
        return true
    }
    suspend fun delete(path: String) {}
    suspend fun listCollection(collectionPath: String): List<Pair<String, Map<String, Any?>>> = emptyList()
    suspend fun listCollectionResult(collectionPath: String): Result<List<Pair<String, Map<String, Any?>>>> =
        runCatching { listCollection(collectionPath) }
    suspend fun listCollectionLimitedResult(
        collectionPath: String,
        limit: Long
    ): Result<List<Pair<String, Map<String, Any?>>>> =
        listCollectionResult(collectionPath).map { it.take(limit.toInt().coerceAtLeast(1)) }
    suspend fun listSubscriptionRequestsResult(
        statusFilter: String? = null,
        limit: Long = 50L
    ): Result<List<Pair<String, Map<String, Any?>>>> =
        listCollectionResult("subscription_requests").map { rows ->
            val filtered = if (statusFilter.isNullOrBlank() || statusFilter.equals("ALL", ignoreCase = true)) {
                rows
            } else {
                rows.filter { (_, data) ->
                    data["status"]?.toString()?.equals(statusFilter, ignoreCase = true) == true
                }
            }
            filtered
                .sortedByDescending { (_, data) -> (data["createdAtEpochMs"] as? Number)?.toLong() ?: 0L }
                .take(limit.toInt().coerceAtLeast(1))
        }
    suspend fun queryCollectionGroup(collectionId: String, field: String, value: Any): List<Map<String, Any?>> = emptyList()
    suspend fun queryCollection(collectionPath: String, field: String, value: Any): List<Map<String, Any?>> = emptyList()
    suspend fun queryCollectionWithIds(
        collectionPath: String,
        field: String,
        value: Any
    ): Result<List<Pair<String, Map<String, Any?>>>> =
        runCatching {
            queryCollection(collectionPath, field, value).map { data ->
                (data["id"]?.toString() ?: data["voucherCode"]?.toString() ?: data["uid"]?.toString().orEmpty()) to data
            }
        }
}

class DefaultFirestoreAdapter(private val firestoreProvider: () -> FirebaseFirestore?) : FirestoreAdapter {
    override fun isAvailable(): Boolean = firestoreProvider() != null
    override fun isAuthRequired(): Boolean = true
    override fun currentAuthUid(): String? = runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull()

    override suspend fun get(path: String): Map<String, Any?>? {
        val fs = firestoreProvider() ?: return null
        return try {
            val docRef = getDocRef(fs, path)
            val snap = try {
                docRef.get(com.google.firebase.firestore.Source.SERVER).await()
            } catch (serverEx: FirebaseFirestoreException) {
                if (serverEx.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
                    docRef.get(com.google.firebase.firestore.Source.DEFAULT).await()
                } else {
                    throw serverEx
                }
            }
            if (snap.exists()) snap.data else null
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "Firestore get error at $path: ${e.message}")
            null
        }
    }

    override suspend fun getResult(path: String): CloudResult<Map<String, Any?>> {
        val fs = firestoreProvider() ?: return CloudResult.Offline
        return try {
            val docRef = getDocRef(fs, path)
            val snap = docRef.get(com.google.firebase.firestore.Source.SERVER).await()
            if (snap.exists()) {
                val data = snap.data
                if (data != null) CloudResult.Found(data) else CloudResult.NotFound
            } else {
                CloudResult.NotFound
            }
        } catch (e: FirebaseFirestoreException) {
            Log.w("FirestoreSyncManager", "Firestore getResult(SERVER) error [code=${e.code}] at $path")
            when (e.code) {
                FirebaseFirestoreException.Code.PERMISSION_DENIED -> CloudResult.PermissionDenied
                FirebaseFirestoreException.Code.UNAVAILABLE -> CloudResult.Offline
                FirebaseFirestoreException.Code.NOT_FOUND -> CloudResult.NotFound
                else -> CloudResult.Failure(e.message ?: "Firestore error: ${e.code}")
            }
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "Firestore getResult unexpected error at $path: ${e::class.java.simpleName}")
            CloudResult.Failure(e.message ?: "خطأ غير متوقع في قراءة السحابة")
        }
    }

    override suspend fun set(path: String, data: Map<String, Any?>, merge: Boolean) {
        val fs = firestoreProvider() ?: throw IllegalStateException("خدمة Firebase غير مهيأة على هذا الجهاز")
        if (merge) {
            getDocRef(fs, path).set(data, SetOptions.merge()).await()
        } else {
            getDocRef(fs, path).set(data).await()
        }
    }

    override suspend fun setIfNewerOrEqual(
        path: String,
        incomingMutationTs: Long,
        data: Map<String, Any?>,
        merge: Boolean
    ): Boolean {
        val fs = firestoreProvider() ?: throw IllegalStateException("خدمة Firebase غير مهيأة على هذا الجهاز")
        val docRef = getDocRef(fs, path)
        return fs.runTransaction { txn ->
            val snap = txn.get(docRef)
            if (snap.exists() && incomingMutationTs > 0L) {
                val remoteUpdated = (snap.get("updatedAtEpochMs") as? Number)?.toLong() ?: 0L
                val remoteDeleted = (snap.get("deletedAtEpochMs") as? Number)?.toLong() ?: 0L
                val remoteMax = maxOf(remoteUpdated, remoteDeleted)
                if (remoteMax > incomingMutationTs) {
                    return@runTransaction false
                }
            }
            if (merge) {
                txn.set(docRef, data, SetOptions.merge())
            } else {
                txn.set(docRef, data)
            }
            true
        }.await()
    }

    override suspend fun delete(path: String) {
        val fs = firestoreProvider() ?: return
        try {
            getDocRef(fs, path).delete().await()
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "Firestore delete error at $path: ${e.message}")
        }
    }

    override suspend fun listCollection(collectionPath: String): List<Pair<String, Map<String, Any?>>> {
        return listCollectionResult(collectionPath).getOrDefault(emptyList())
    }

    override suspend fun listCollectionResult(collectionPath: String): Result<List<Pair<String, Map<String, Any?>>>> {
        val fs = firestoreProvider()
            ?: return Result.failure(IllegalStateException("خدمة Firebase غير مهيأة أو غير متاحة على هذا الجهاز."))
        return try {
            val colRef = getCollectionRef(fs, collectionPath)
            val snapshot = try {
                colRef.get(com.google.firebase.firestore.Source.SERVER).await()
            } catch (serverEx: FirebaseFirestoreException) {
                if (serverEx.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
                    colRef.get(com.google.firebase.firestore.Source.DEFAULT).await()
                } else {
                    throw serverEx
                }
            }
            Result.success(snapshot.documents.map { doc -> doc.id to (doc.data ?: emptyMap()) })
        } catch (e: FirebaseFirestoreException) {
            Log.w("FirestoreSyncManager", "Firestore listCollectionResult error [code=${e.code}] at $collectionPath: ${e.message}")
            Result.failure(classifyFirestoreException(e, "تعذر جلب البيانات من السحابة"))
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "Firestore listCollectionResult error at $collectionPath: ${e.message}")
            Result.failure(e)
        }
    }

    override suspend fun listCollectionLimitedResult(
        collectionPath: String,
        limit: Long
    ): Result<List<Pair<String, Map<String, Any?>>>> {
        val fs = firestoreProvider()
            ?: return Result.failure(IllegalStateException("خدمة Firebase غير مهيأة أو غير متاحة على هذا الجهاز."))
        return try {
            val query = getCollectionRef(fs, collectionPath).limit(limit.coerceAtLeast(1L))
            val snapshot = try {
                query.get(com.google.firebase.firestore.Source.SERVER).await()
            } catch (serverEx: FirebaseFirestoreException) {
                if (serverEx.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
                    query.get(com.google.firebase.firestore.Source.DEFAULT).await()
                } else {
                    throw serverEx
                }
            }
            Result.success(snapshot.documents.map { doc -> doc.id to (doc.data ?: emptyMap()) })
        } catch (e: FirebaseFirestoreException) {
            Log.w("FirestoreSyncManager", "Firestore listCollectionLimitedResult error [code=${e.code}] at $collectionPath: ${e.message}")
            Result.failure(classifyFirestoreException(e, "تعذر جلب البيانات من السحابة"))
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "Firestore listCollectionLimitedResult error at $collectionPath: ${e.message}")
            Result.failure(e)
        }
    }

    override suspend fun listSubscriptionRequestsResult(
        statusFilter: String?,
        limit: Long
    ): Result<List<Pair<String, Map<String, Any?>>>> {
        val fs = firestoreProvider()
            ?: return Result.failure(IllegalStateException("خدمة Firebase غير مهيأة أو لا يوجد اتصال بالإنترنت."))
        return try {
            val baseCol = fs.collection("subscription_requests")
            val query = if (!statusFilter.isNullOrBlank() && !statusFilter.equals("ALL", ignoreCase = true)) {
                baseCol
                    .whereEqualTo("status", statusFilter.trim().uppercase())
                    .orderBy("createdAtEpochMs", Query.Direction.DESCENDING)
                    .limit(limit.coerceAtLeast(1L))
            } else {
                baseCol
                    .orderBy("createdAtEpochMs", Query.Direction.DESCENDING)
                    .limit(limit.coerceAtLeast(1L))
            }
            val snapshot = try {
                query.get(com.google.firebase.firestore.Source.SERVER).await()
            } catch (serverEx: FirebaseFirestoreException) {
                if (serverEx.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
                    query.get(com.google.firebase.firestore.Source.DEFAULT).await()
                } else {
                    throw serverEx
                }
            }
            val rows = snapshot.documents
                .map { doc -> doc.id to (doc.data ?: emptyMap()) }
                .sortedByDescending { (_, data) -> (data["createdAtEpochMs"] as? Number)?.toLong() ?: 0L }
            Result.success(rows)
        } catch (e: FirebaseFirestoreException) {
            Log.w("FirestoreSyncManager", "listSubscriptionRequestsResult error [code=${e.code}]: ${e.message}")
            Result.failure(classifyFirestoreException(e, "تعذر تحميل طلبات التفعيل"))
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "listSubscriptionRequestsResult error: ${e.message}")
            Result.failure(e)
        }
    }

    override suspend fun queryCollectionGroup(collectionId: String, field: String, value: Any): List<Map<String, Any?>> {
        val fs = firestoreProvider() ?: return emptyList()
        return try {
            val snapshot = fs.collectionGroup(collectionId).whereEqualTo(field, value).get().await()
            snapshot.documents.mapNotNull { it.data }
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "queryCollectionGroup error for $collectionId where $field=$value: ${e.message}")
            emptyList()
        }
    }

    override suspend fun queryCollection(collectionPath: String, field: String, value: Any): List<Map<String, Any?>> {
        return queryCollectionWithIds(collectionPath, field, value)
            .getOrDefault(emptyList())
            .map { it.second }
    }

    override suspend fun queryCollectionWithIds(
        collectionPath: String,
        field: String,
        value: Any
    ): Result<List<Pair<String, Map<String, Any?>>>> {
        val fs = firestoreProvider()
            ?: return Result.failure(IllegalStateException("خدمة Firebase غير متاحة على هذا الجهاز."))
        return try {
            val colRef = getCollectionRef(fs, collectionPath)
            val snapshot = colRef.whereEqualTo(field, value).get().await()
            Result.success(snapshot.documents.map { doc -> doc.id to (doc.data ?: emptyMap()) })
        } catch (e: FirebaseFirestoreException) {
            Log.w("FirestoreSyncManager", "queryCollectionWithIds error [code=${e.code}] for $collectionPath: ${e.message}")
            Result.failure(classifyFirestoreException(e, "تعذر الاستعلام من السحابة"))
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "queryCollectionWithIds error for $collectionPath: ${e.message}")
            Result.failure(e)
        }
    }

    private fun classifyFirestoreException(e: FirebaseFirestoreException, fallbackPrefix: String): Exception {
        val msg = when (e.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "تم رفض الصلاحية (PERMISSION_DENIED). تأكد من تسجيل الدخول بحساب المسؤول الصحيح أو تحديث صلاحيات Firestore."
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "تعذر الاتصال بخادم السحابة (UNAVAILABLE). تحقق من اتصال الإنترنت وأعد المحاولة."
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                "انتهت جلسة تسجيل الدخول بحساب Google. يرجى إعادة تسجيل الدخول والمحاولة مجدداً."
            FirebaseFirestoreException.Code.INVALID_ARGUMENT ->
                "البيانات المرسلة غير صالحة أو تتجاوز الحد المسموح به (INVALID_ARGUMENT)."
            FirebaseFirestoreException.Code.FAILED_PRECONDITION ->
                "الاستعلام يتطلب تهيئة مسبقة أو فهرسة في Firestore (FAILED_PRECONDITION)."
            else -> "$fallbackPrefix (${e.code}): ${e.message ?: "خطأ غير متوقع"}"
        }
        return IllegalStateException(msg, e)
    }

    private fun getDocRef(fs: FirebaseFirestore, path: String): com.google.firebase.firestore.DocumentReference {
        val segments = path.split("/").filter { it.isNotBlank() }
        require(segments.size >= 2 && segments.size % 2 == 0) { "Document path must have even number of segments: $path" }
        var col = fs.collection(segments[0])
        var doc = col.document(segments[1])
        for (i in 2 until segments.size step 2) {
            col = doc.collection(segments[i])
            doc = col.document(segments[i + 1])
        }
        return doc
    }

    private fun getCollectionRef(fs: FirebaseFirestore, path: String): com.google.firebase.firestore.CollectionReference {
        val segments = path.split("/").filter { it.isNotBlank() }
        require(segments.size % 2 == 1) { "Collection path must have odd number of segments: $path" }
        var col = fs.collection(segments[0])
        for (i in 1 until segments.size step 2) {
            val doc = col.document(segments[i])
            col = doc.collection(segments[i + 1])
        }
        return col
    }
}

class LocalDataOverwriteBlockedException(
    message: String,
    val report: com.example.domain.usecase.LocalChangesSinceSyncReport
) : IllegalStateException(message)

/**
 * Production-Grade Cloud Backup & Restore Architecture.
 * Scoped strictly under the authenticated user.
 * Guarantees 100% atomic restore within a single Room transaction,
 * including accounting ledgers, vouchers, exchange rates history, network devices, and identity config.
 */
class FirestoreSyncManager(
    private val context: Context,
    private val db: AppDatabase,
    private val backupRestoreUseCase: BackupRestoreUseCase,
    private val networkRepository: NetworkRepository? = null,
    private val deviceDao: DeviceDao? = null,
    private val firestoreAdapter: FirestoreAdapter? = null,
    var activeRoleProvider: (() -> com.example.data.auth.AppUserRole)? = null,
    var authUidProvider: (() -> String?)? = null,
    var activeAgentIdProvider: (() -> String?)? = null
) {
    var lastCloudBindWarning: String? = null
        private set

    private val effectiveAdapter: FirestoreAdapter
        get() = firestoreAdapter ?: DefaultFirestoreAdapter { firestore }
    private val _syncState = MutableStateFlow<SyncState>(SyncState.Idle)
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    private val _syncMetadata = MutableStateFlow<SyncMetadata?>(null)
    val syncMetadata: StateFlow<SyncMetadata?> = _syncMetadata.asStateFlow()

    private val _syncHistory = MutableStateFlow<List<SyncLogItem>>(emptyList())
    val syncHistory: StateFlow<List<SyncLogItem>> = _syncHistory.asStateFlow()

    private val prefs = context.getSharedPreferences("sammikrotik_sync_prefs", Context.MODE_PRIVATE)
    private val legacySyncPrefs = context.getSharedPreferences("firebase_sync_prefs", Context.MODE_PRIVATE)

    private val _syncStatus = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private val _lastSyncTimestamp = MutableStateFlow<String?>(legacySyncPrefs.getString("last_sync_timestamp", null))
    val lastSyncTimestamp: StateFlow<String?> = _lastSyncTimestamp.asStateFlow()

    private val _autoSyncEnabled = MutableStateFlow(legacySyncPrefs.getBoolean("auto_sync_enabled", true))
    val autoSyncEnabled: StateFlow<Boolean> = _autoSyncEnabled.asStateFlow()

    val autoBackupStatus: StateFlow<AutoCloudBackupStatus> = AutoCloudBackupCoordinator.status

    fun setAutoSync(enabled: Boolean) {
        _autoSyncEnabled.value = enabled
        legacySyncPrefs.edit().putBoolean("auto_sync_enabled", enabled).commit()
        AutoCloudBackupCoordinator.onAutoSyncToggled(context, enabled)
    }

    fun sanitizeTenantEmail(email: String): String {
        return email.trim().lowercase()
            .replace(".", "_")
            .replace("@", "_at_")
    }

    private val effectiveDeviceDao: DeviceDao?
        get() = deviceDao ?: networkRepository ?: NetworkRepository.getInstance(context)

    private val effectiveNetworkRepository: NetworkRepository?
        get() = networkRepository ?: (deviceDao as? NetworkRepository) ?: NetworkRepository.getInstance(context)

    private val firestore: FirebaseFirestore?
        get() = try {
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
            Log.w("FirestoreSyncManager", "Firestore access: ${e.message}")
            null
        }

    init {
        loadLastSyncMetadata()
    }

    private fun loadLastSyncMetadata() {
        val lastSync = prefs.getLong("last_sync_timestamp", 0L)
        val email = prefs.getString("last_sync_email", "") ?: ""
        if (lastSync > 0L && email.isNotBlank()) {
            _syncMetadata.value = SyncMetadata(
                userEmail = email,
                lastSyncedAt = lastSync,
                totalDocuments = prefs.getInt("last_sync_docs", 0),
                totalJournalLines = prefs.getInt("last_sync_lines", 0),
                totalParties = prefs.getInt("last_sync_parties", 0),
                totalPackages = prefs.getInt("last_sync_packages", 0),
                totalTreasuries = prefs.getInt("last_sync_treasuries", 0),
                totalAllocations = prefs.getInt("last_sync_allocations", 0),
                totalDevices = prefs.getInt("last_sync_devices", 0),
                totalNetworkDevices = prefs.getInt("last_sync_devices", 0),
                totalCurrencyRates = prefs.getInt("last_sync_rates", 0),
                totalCardTemplates = prefs.getInt("last_sync_card_templates", 0),
                totalCardBatches = prefs.getInt("last_sync_card_batches", 0),
                networkName = prefs.getString("last_sync_net_name", "") ?: "",
                organizationName = prefs.getString("last_sync_org_name", "") ?: "",
                hasNetworkProfile = prefs.getBoolean("last_sync_has_profile", false)
            )
        }
    }

    private fun resolveEffectiveUid(uid: String, userEmail: String): String {
        val authUid = runCatching {
            if (FirebaseApp.getApps(context).isNotEmpty()) FirebaseAuth.getInstance().currentUser?.uid else null
        }.getOrNull()
        return authUid?.takeIf { it.isNotBlank() } ?: uid.takeIf { it.isNotBlank() } ?: ""
    }

    private val isBackupInProgress = java.util.concurrent.atomic.AtomicBoolean(false)
    var lastPreRestoreSnapshotPath: String? = null
        private set

    /**
     * Checks if a remote backup exists for the specified user in Firestore.
     * Queries chunked encrypted backups at users/{uid}/backups.
     */
    suspend fun checkRemoteBackup(uid: String, userEmail: String): CloudBackupMeta? = withContext(Dispatchers.IO) {
        val currentRole = activeRoleProvider?.invoke()
        if (currentRole != null && currentRole != com.example.data.auth.AppUserRole.NETWORK_OWNER) {
            return@withContext null
        }
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext null
        val safeUid = resolveEffectiveUid(uid, userEmail)
        if (safeUid.isBlank()) return@withContext null

        try {
            // 1. Check for chunked encrypted backup manifests under users/{uid}/backups
            val backupDocs = adapter.listCollection("users/$safeUid/backups")
            if (backupDocs.isNotEmpty()) {
                val manifests = backupDocs.mapNotNull { (_, data) ->
                    try {
                        BackupManifest.fromMap(data)
                    } catch (e: Exception) {
                        null
                    }
                }.sortedByDescending { it.createdAtEpochMs }

                val latest = manifests.firstOrNull()
                if (latest != null) {
                    val docs = latest.tableRowCounts["documents"] ?: 0
                    val lines = latest.tableRowCounts["journal_lines"] ?: 0
                    val parties = latest.tableRowCounts["parties"] ?: 0
                    val devices = latest.tableRowCounts["network_devices"] ?: 0
                    val rates = latest.tableRowCounts["currency_rates"] ?: 0
                    val templates = latest.tableRowCounts["card_templates"] ?: 0
                    val batches = latest.tableRowCounts["card_batches"] ?: 0

                    return@withContext CloudBackupMeta(
                        uid = safeUid,
                        userEmail = latest.userEmail.ifBlank { userEmail },
                        timestamp = latest.createdAtEpochMs,
                        documentsCount = docs,
                        journalLinesCount = lines,
                        partiesCount = parties,
                        totalRecords = latest.totalRecords,
                        checksum = latest.preEncryptionPayloadSha256,
                        networkDevicesCount = devices,
                        currencyRatesCount = rates,
                        cardTemplatesCount = templates,
                        cardBatchesCount = batches,
                        networkName = latest.networkName,
                        organizationName = latest.organizationName,
                        hasNetworkProfile = latest.networkName.isNotBlank(),
                        backupId = latest.backupId,
                        isChunked = true,
                        chunkCount = latest.chunkCount,
                        totalCipherBytes = latest.totalCipherBytes,
                        appVersionCode = latest.appVersionCode,
                        manifest = latest,
                        isEncrypted = latest.isEncrypted
                    )
                }
            }
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "checkRemoteBackup error: ${e.message}")
        }
        null
    }

    /**
     * Retrieves active subscription status document from users/{uid}/subscription/status in Firestore.
     * Protected by a strict 7-second timeout so weak/local MikroTik Wi-Fi never hangs UI spinners.
     */
    suspend fun getCloudSubscriptionStatus(uid: String, userEmail: String): Map<String, Any?>? = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext null
        val safeUid = resolveEffectiveUid(uid, userEmail)
        if (safeUid.isBlank()) return@withContext null
        try {
            kotlinx.coroutines.withTimeoutOrNull(7_000L) {
                adapter.get("users/$safeUid/subscription/status")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "getCloudSubscriptionStatus error: ${e.message}")
            null
        }
    }

    private fun tierPriorityRank(tier: com.example.domain.subscription.SubscriptionTier): Int = when (tier) {
        com.example.domain.subscription.SubscriptionTier.ENTERPRISE -> 2
        com.example.domain.subscription.SubscriptionTier.PRO -> 1
        com.example.domain.subscription.SubscriptionTier.FREE -> 0
    }

    private fun isHardwareIdInput(raw: String): Boolean {
        val upper = raw.trim().uppercase(java.util.Locale.US)
        return upper.startsWith("SAM-") || upper.startsWith("SAM_")
    }

    /**
     * Resolves an admin-entered Google email or Firebase Auth UID into a verified `(uid, email)` pair.
     * Executes all indexed cloud sources in parallel within a 6-second budget (preserving priority order)
     * and strictly rejects `SAM-*` hardware fingerprints and `LOCAL_*` placeholder IDs.
     */
    suspend fun resolveUserUidByEmailOrUid(
        emailOrUid: String
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        val normalized = com.example.data.reseller.ResellerEmailUidResolver.normalizeInput(emailOrUid)
        if (normalized.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("يرجى إدخال البريد الإلكتروني لحساب Google أو معرّف Firebase UID الخاص بالعميل.")
            )
        }
        if (isHardwareIdInput(normalized) || com.example.data.reseller.ResellerEmailUidResolver.isLocalPlaceholderUid(normalized)) {
            return@withContext Result.failure(
                IllegalArgumentException("أدخل البريد الإلكتروني لحساب Google أو معرّف Firebase UID — لا تدخل بصمة الجهاز SAM- أو معرّفاً محلياً.")
            )
        }

        val adapter = effectiveAdapter
        if (!com.example.data.reseller.ResellerEmailUidResolver.isEmail(normalized)) {
            if (!com.example.data.reseller.ResellerEmailUidResolver.isValidFirebaseAuthUid(normalized)) {
                return@withContext Result.failure(
                    IllegalArgumentException("صيغة المعرّف غير صالحة. أدخل البريد الإلكتروني لحساب Google أو معرّف Firebase UID الصحيح.")
                )
            }
            val knownEmail = kotlinx.coroutines.withTimeoutOrNull(3_500L) {
                runCatching {
                    adapter.get("users/$normalized")?.get("email")?.toString()?.trim()?.lowercase(java.util.Locale.US).orEmpty()
                }.getOrDefault("")
            }.orEmpty()
            return@withContext Result.success(normalized to knownEmail)
        }

        if (!adapter.isAvailable()) {
            return@withContext Result.failure(IllegalStateException("خدمة Firebase غير مهيأة أو لا يوجد اتصال بالإنترنت."))
        }

        val emailLower = com.example.data.reseller.ResellerEmailUidResolver.normalizeEmail(normalized)
        val sanitizedKey = com.example.data.reseller.ResellerEmailUidResolver.sanitizeEmailDocId(emailLower)
        var sawLocalPlaceholder = false

        fun handleCandidate(candidate: com.example.data.reseller.ResellerEmailUidResolver.UidCandidate): String? {
            return when (candidate) {
                is com.example.data.reseller.ResellerEmailUidResolver.UidCandidate.Valid ->
                    candidate.uid.takeUnless(::isHardwareIdInput)
                is com.example.data.reseller.ResellerEmailUidResolver.UidCandidate.LocalPlaceholderOnly -> {
                    sawLocalPlaceholder = true
                    null
                }
                com.example.data.reseller.ResellerEmailUidResolver.UidCandidate.None -> null
            }
        }

        // Parallel indexed lookups capped strictly to 6 seconds total while preserving exact source priority.
        val parallelResult = kotlinx.coroutines.withTimeoutOrNull(6_000L) {
            kotlinx.coroutines.coroutineScope {
                val usersDef = async {
                    runCatching {
                        adapter.queryCollectionWithIds("users", "email", emailLower).getOrDefault(emptyList())
                    }.getOrDefault(emptyList())
                }
                val reqDef = async {
                    runCatching {
                        adapter.queryCollectionWithIds("subscription_requests", "userEmail", emailLower).getOrDefault(emptyList())
                    }.getOrDefault(emptyList())
                }
                val resellerDef = async {
                    runCatching {
                        adapter.queryCollectionWithIds("app_resellers", "email", emailLower).getOrDefault(emptyList())
                    }.getOrDefault(emptyList())
                }
                val emailIndexDef = async {
                    runCatching { adapter.get("users_by_email/$sanitizedKey") }.getOrNull()
                }
                val globalRoleDef = async {
                    runCatching { adapter.get("global_role_directory/$emailLower") }.getOrNull()
                }
                val legacyEmailIndexDef = async {
                    if (emailLower != sanitizedKey) {
                        runCatching { adapter.get("users_by_email/$emailLower") }.getOrNull()
                    } else null
                }

                // Evaluate in deterministic priority order:
                // 1. users (email)
                for ((docId, data) in usersDef.await()) {
                    handleCandidate(com.example.data.reseller.ResellerEmailUidResolver.extractUidFromUsersDoc(docId, data, emailLower))
                        ?.let { return@coroutineScope it }
                }
                // 2. subscription_requests (userEmail)
                for ((_, data) in reqDef.await()) {
                    handleCandidate(com.example.data.reseller.ResellerEmailUidResolver.extractUidFromSubscriptionRequestDoc(data, emailLower))
                        ?.let { return@coroutineScope it }
                }
                // 3. app_resellers (email)
                for ((docId, data) in resellerDef.await()) {
                    handleCandidate(com.example.data.reseller.ResellerEmailUidResolver.extractUidFromResellerDoc(docId, data, emailLower))
                        ?.let { return@coroutineScope it }
                }
                // 4. Canonical users_by_email/{sanitizedKey}
                emailIndexDef.await()?.let { doc ->
                    handleCandidate(com.example.data.reseller.ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(doc))
                        ?.let { return@coroutineScope it }
                }
                // 5. global_role_directory/{emailLower}
                globalRoleDef.await()?.let { doc ->
                    handleCandidate(com.example.data.reseller.ResellerEmailUidResolver.extractUidFromGlobalRoleDirectoryDoc(doc))
                        ?.let { return@coroutineScope it }
                }
                // 6. Legacy users_by_email/{emailLower}
                legacyEmailIndexDef.await()?.let { doc ->
                    handleCandidate(com.example.data.reseller.ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(doc))
                        ?.let { return@coroutineScope it }
                }
                ""
            }
        }

        if (parallelResult == null) {
            return@withContext Result.failure(
                IllegalStateException("انتهت مهلة البحث عن حساب العميل في السحابة. تحقق من اتصال الإنترنت ثم أعد المحاولة.")
            )
        }
        if (parallelResult.isNotBlank()) {
            return@withContext Result.success(parallelResult to emailLower)
        }

        // 7. Bounded fallback scan on `users` (max 100 docs, 3.5s cap) for legacy mixed-case emails
        val limitedUsers = kotlinx.coroutines.withTimeoutOrNull(3_500L) {
            adapter.listCollectionLimitedResult("users", 100L).getOrDefault(emptyList())
        }.orEmpty()
        for ((docId, data) in limitedUsers) {
            handleCandidate(com.example.data.reseller.ResellerEmailUidResolver.extractUidFromUsersDoc(docId, data, emailLower))
                ?.let { return@withContext Result.success(it to emailLower) }
        }

        val errMsg = if (sawLocalPlaceholder) {
            "الحساب ($emailLower) مسجل محلياً فقط بدون معرّف سحابي. اطلب من العميل تسجيل الدخول بحساب Google داخل التطبيق أولاً ثم أعد المحاولة."
        } else {
            "تعذر العثور على حساب Google مسجل بالبريد ($emailLower). تأكد من أن العميل قام بتسجيل الدخول بحساب Google في التطبيق مرة واحدة على الأقل."
        }
        Result.failure(IllegalArgumentException(errMsg))
    }

    /**
     * Full-featured cloud subscription activation/update/suspension with:
     * - Email -> Firebase Auth UID resolution & strict SAM-/LOCAL_ rejection
     * - 7-day Pro Max (`ENTERPRISE`) Admin Trial support with accidental downgrade protection,
     *   repeat-trial confirmation gate, and zero extra grace period (`isTrial = true`, `source = ADMIN_TRIAL_7D`)
     * - Cumulative duration extension when renewing an active non-trial same-or-higher tier
     * - Parallel best-effort mirror & notification writes (capped to 4s) so UI never stalls
     */
    suspend fun setCloudSubscriptionDetailed(
        targetEmailOrUid: String,
        tier: String,
        durationMonths: Int = 12,
        explicitExpirationEpochMs: Long? = null,
        customerName: String = "",
        userEmailHint: String = "",
        adminEmail: String = "",
        source: String = "DIRECT_ADMIN",
        referenceId: String = "",
        sendClientNotification: Boolean = true,
        isTrial: Boolean = false,
        allowRepeatTrial: Boolean = false
    ): Result<com.example.domain.subscription.CloudSubscriptionActivationResult> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.failure(IllegalStateException("خدمة Firebase غير مهيأة أو لا يوجد اتصال بالإنترنت."))
        }
        return@withContext try {
            kotlinx.coroutines.withTimeout(15_000L) {
                val (resolvedUid, resolvedEmailFromLookup) = resolveUserUidByEmailOrUid(targetEmailOrUid)
                    .getOrElse { return@withTimeout Result.failure(it) }

                val effectiveTrial = isTrial || source.trim().equals("ADMIN_TRIAL_7D", ignoreCase = true)
                val parsedTier = if (effectiveTrial) {
                    com.example.domain.subscription.SubscriptionTier.ENTERPRISE
                } else {
                    runCatching {
                        com.example.domain.subscription.SubscriptionTier.valueOf(tier.trim().uppercase(java.util.Locale.US))
                    }.getOrDefault(com.example.domain.subscription.SubscriptionTier.FREE)
                }

                val now = System.currentTimeMillis()
                val dayMs = 24L * 60L * 60L * 1000L
                val isActive = parsedTier.isPaidTier
                var extendedFromExisting = false

                val existingDoc = kotlinx.coroutines.withTimeoutOrNull(4_500L) {
                    runCatching { adapter.get("users/$resolvedUid/subscription/status") }.getOrNull()
                }
                val existingTier = runCatching {
                    com.example.domain.subscription.SubscriptionTier.valueOf(
                        existingDoc?.get("tier")?.toString()?.trim()?.uppercase(java.util.Locale.US).orEmpty()
                    )
                }.getOrDefault(com.example.domain.subscription.SubscriptionTier.FREE)
                val existingIsActive = (existingDoc?.get("isActive") as? Boolean) ?: existingTier.isPaidTier
                val existingExpiry = (existingDoc?.get("expirationEpochMs") as? Number)?.toLong() ?: -1L
                val existingSource = existingDoc?.get("source")?.toString()?.trim().orEmpty()
                val existingIsTrial = (existingDoc?.get("isTrial") as? Boolean) == true ||
                    existingSource.equals("ADMIN_TRIAL_7D", ignoreCase = true)
                val existingTrialCount = (existingDoc?.get("trialCount") as? Number)?.toInt()?.coerceAtLeast(0) ?: 0
                val existingLastTrialMs = (existingDoc?.get("lastTrialGrantedAtMs") as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                val existingEmail = existingDoc?.get("userEmail")?.toString()?.trim()?.lowercase(java.util.Locale.US).orEmpty()
                val existingCustomerName = existingDoc?.get("customerName")?.toString()?.trim().orEmpty()

                if (effectiveTrial) {
                    // Guard 1: Prevent accidentally downgrading an active non-trial paid customer with > 7 days left
                    val hasLongerActivePaidPlan = existingIsActive &&
                        existingTier.isPaidTier &&
                        !existingIsTrial &&
                        (existingExpiry <= 0L || (existingExpiry - now) > (7L * dayMs))
                    if (hasLongerActivePaidPlan) {
                        return@withTimeout Result.failure(
                            IllegalStateException(
                                "لا يمكن استبدال اشتراك مدفوع نشط للعميل (${existingTier.titleAr}) بتجربة 7 أيام. استخدم التفعيل المدفوع لتمديد أو ترقية الباقة."
                            )
                        )
                    }
                    // Guard 2: Warn Admin before granting a repeat trial to the same account
                    if (existingTrialCount > 0 && !allowRepeatTrial) {
                        val lastDateLabel = if (existingLastTrialMs > 0L) {
                            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                                .format(java.util.Date(existingLastTrialMs))
                        } else "غير محدد"
                        return@withTimeout Result.failure(
                            com.example.domain.subscription.RepeatTrialConfirmationRequiredException(
                                trialCount = existingTrialCount,
                                lastTrialGrantedAtMs = existingLastTrialMs,
                                message = "سبق لهذا العميل الحصول على تجربة مجانية ($existingTrialCount مرة، آخرها بتاريخ $lastDateLabel). هل تؤكد منحه تجربة 7 أيام إضافية؟"
                            )
                        )
                    }
                }

                val finalSource = if (effectiveTrial) "ADMIN_TRIAL_7D" else source
                val finalTrialCount = if (effectiveTrial) existingTrialCount + 1 else existingTrialCount
                val finalLastTrialMs = if (effectiveTrial) now else existingLastTrialMs

                val finalExpiryMs: Long = when {
                    !isActive -> -1L
                    effectiveTrial -> explicitExpirationEpochMs ?: (now + (7L * dayMs))
                    explicitExpirationEpochMs != null -> explicitExpirationEpochMs
                    durationMonths <= 0 -> -1L
                    else -> {
                        val baseMs = if (
                            existingIsActive &&
                            existingTier.isPaidTier &&
                            !existingIsTrial &&
                            existingExpiry > now &&
                            tierPriorityRank(existingTier) >= tierPriorityRank(parsedTier)
                        ) {
                            extendedFromExisting = true
                            maxOf(now, existingExpiry)
                        } else {
                            now
                        }
                        baseMs + (durationMonths.toLong() * 30L * dayMs)
                    }
                }

                val finalEmail = listOf(
                    resolvedEmailFromLookup,
                    userEmailHint.trim().lowercase(java.util.Locale.US),
                    existingEmail
                ).firstOrNull { it.contains("@") }.orEmpty()

                val finalCustomerName = customerName.trim()
                    .ifBlank { existingCustomerName }
                    .ifBlank { finalEmail }

                val resolvedAdminEmail = adminEmail.trim().ifBlank {
                    runCatching {
                        if (FirebaseApp.getApps(context).isNotEmpty()) {
                            FirebaseAuth.getInstance().currentUser?.email.orEmpty()
                        } else ""
                    }.getOrDefault("")
                }

                val payload = mapOf<String, Any?>(
                    "tier" to parsedTier.name,
                    "isActive" to isActive,
                    "expirationEpochMs" to finalExpiryMs,
                    "customerName" to finalCustomerName,
                    "userEmail" to finalEmail,
                    "activatedBy" to resolvedAdminEmail,
                    "source" to finalSource,
                    "isTrial" to effectiveTrial,
                    "trialCount" to finalTrialCount,
                    "lastTrialGrantedAtMs" to finalLastTrialMs,
                    "updatedAt" to now
                )

                adapter.set("users/$resolvedUid/subscription/status", payload, false)

                // Mirror + client notification run concurrently with a strict 4s cap so primary activation returns fast
                kotlinx.coroutines.coroutineScope {
                    launch {
                        kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                            runCatching {
                                val mirrorPayload = payload.toMutableMap().apply {
                                    put("uid", resolvedUid)
                                }
                                adapter.set("admin_active_subscriptions/$resolvedUid", mirrorPayload, true)
                            }
                        }
                    }
                    if (sendClientNotification) {
                        launch {
                            kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                                runCatching {
                                    val senderUid = adapter.currentAuthUid().orEmpty()
                                    val (notifTitle, notifBody) = when {
                                        effectiveTrial -> {
                                            "تم تفعيل تجربة Pro Max (7 أيام)" to
                                                "مبارك! تم منح حسابك تجربة مجانية للباقة الشاملة Pro Max لمدة 7 أيام كاملة (تنتهي تلقائياً بعد 7 أيام دون فترة سماح إضافية)."
                                        }
                                        isActive -> {
                                            val durationLabel = if (finalExpiryMs <= 0L) {
                                                "دائم مدى الحياة"
                                            } else if (durationMonths > 0) {
                                                "$durationMonths شهر"
                                            } else {
                                                "ساري المفعول"
                                            }
                                            val extSuffix = if (extendedFromExisting) " (تم تمديد المدة تلقائياً فوق اشتراكك السابق)" else ""
                                            "تم تفعيل ${parsedTier.titleAr} بنجاح" to
                                                "مبارك! تم تفعيل ${parsedTier.titleAr} لحسابك ($durationLabel)$extSuffix."
                                        }
                                        else -> {
                                            "تحديث حالة الاشتراك" to
                                                "تم تحديث حالة اشتراك حسابك إلى الباقة المجانية (Starter)."
                                        }
                                    }
                                    val notif = com.example.data.notifications.AppNotification(
                                        recipientUid = resolvedUid,
                                        senderUid = senderUid,
                                        networkId = resolvedUid,
                                        title = notifTitle,
                                        body = notifBody,
                                        type = com.example.data.notifications.NotificationType.SUBSCRIPTION_ALERT.name,
                                        deepLinkTarget = com.example.data.notifications.NotificationChannels.DEEP_LINK_SUBSCRIPTION,
                                        referenceId = referenceId.ifBlank { "sub_$now" }
                                    )
                                    adapter.set("users/$resolvedUid/notifications/${notif.id}", notif.toFirestoreMap(), false)
                                }
                            }
                        }
                    }
                }

                Result.success(
                    com.example.domain.subscription.CloudSubscriptionActivationResult(
                        resolvedUid = resolvedUid,
                        resolvedEmail = finalEmail,
                        tier = parsedTier,
                        isActive = isActive,
                        expirationEpochMs = finalExpiryMs,
                        customerName = finalCustomerName,
                        extendedFromExisting = extendedFromExisting,
                        isTrial = effectiveTrial,
                        trialCount = finalTrialCount,
                        lastTrialGrantedAtMs = finalLastTrialMs
                    )
                )
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.w("FirestoreSyncManager", "setCloudSubscriptionDetailed timed out")
            Result.failure(
                IllegalStateException("انتهت مهلة الاتصال بالسحابة أثناء التفعيل. تحقق من اتصال الإنترنت ثم أعد المحاولة.")
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            Log.w("FirestoreSyncManager", "setCloudSubscriptionDetailed Firestore error [code=${e.code}]: ${e.message}")
            Result.failure(classifyFirestoreExceptionMessage(e, "فشل حفظ حالة الاشتراك في السحابة"))
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "setCloudSubscriptionDetailed error: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Backward-compatible wrapper around [setCloudSubscriptionDetailed].
     */
    suspend fun setCloudSubscription(
        targetUid: String,
        tier: String,
        expirationEpochMs: Long?,
        customerName: String
    ): Boolean = setCloudSubscriptionDetailed(
        targetEmailOrUid = targetUid,
        tier = tier,
        durationMonths = if (expirationEpochMs != null && expirationEpochMs > 0L) 1 else 0,
        explicitExpirationEpochMs = expirationEpochMs ?: -1L,
        customerName = customerName,
        source = "DIRECT_ADMIN",
        sendClientNotification = true
    ).isSuccess

    private fun classifyFirestoreExceptionMessage(e: FirebaseFirestoreException, fallbackPrefix: String): Exception {
        val msg = when (e.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "تم رفض الصلاحية من السحابة (PERMISSION_DENIED). تأكد من تسجيل الدخول بحسابك الصحيح."
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "تعذر الاتصال بخادم Firebase (UNAVAILABLE). تحقق من اتصال الإنترنت وأعد المحاولة."
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                "انتهت جلسة تسجيل الدخول بحساب Google. أعد تسجيل الدخول ثم حاول مجدداً."
            FirebaseFirestoreException.Code.INVALID_ARGUMENT ->
                "حجم البيانات أو صيغة الحقول غير صالحة (INVALID_ARGUMENT). جرّب صورة إيصال أصغر."
            else -> "$fallbackPrefix (${e.code}): ${e.message ?: "خطأ غير متوقع"}"
        }
        return IllegalStateException(msg, e)
    }

    /**
     * Fetches dynamic payment methods, plan prices, and FX rates from app_config/subscription_settings.
     * Falls back to cached settings if offline or unavailable.
     */
    suspend fun fetchSubscriptionSettings(): com.example.domain.subscription.DynamicSubscriptionConfig =
        withContext(Dispatchers.IO) {
            val licenseMgr = com.example.util.LicenseManager.getInstance(context)
            val adapter = effectiveAdapter
            if (!adapter.isAvailable()) {
                return@withContext licenseMgr.loadCachedSubscriptionSettings()
            }
            return@withContext try {
                val map = adapter.get("app_config/subscription_settings")
                if (map != null) {
                    val parsed = com.example.domain.subscription.DynamicSubscriptionConfig.fromMap(map)
                    licenseMgr.saveCachedSubscriptionSettings(parsed)
                    parsed
                } else {
                    licenseMgr.loadCachedSubscriptionSettings()
                }
            } catch (e: Exception) {
                Log.w("FirestoreSyncManager", "fetchSubscriptionSettings fallback to cache: ${e.message}")
                licenseMgr.loadCachedSubscriptionSettings()
            }
        }

    /**
     * Saves updated payment methods, prices, and FX rates to app_config/subscription_settings (Admin only).
     */
    suspend fun saveSubscriptionSettings(
        config: com.example.domain.subscription.DynamicSubscriptionConfig
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.failure(IllegalStateException("خدمة Firebase غير مهيأة على هذا الجهاز"))
        }
        return@withContext try {
            adapter.set("app_config/subscription_settings", config.toMap(), false)
            com.example.util.LicenseManager.getInstance(context).saveCachedSubscriptionSettings(config)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "saveSubscriptionSettings error: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Returns true if the authenticated user already has an open PENDING subscription request.
     */
    suspend fun hasPendingSubscriptionRequest(uid: String): Boolean = withContext(Dispatchers.IO) {
        val existing = fetchUserSubscriptionRequests(uid)
        existing.any { it.status.equals(com.example.domain.subscription.SubscriptionRequest.STATUS_PENDING, ignoreCase = true) }
    }

    /**
     * Submits a manual transfer activation request (with compressed Base64 receipt image) to `subscription_requests`.
     */
    suspend fun submitSubscriptionRequest(
        request: com.example.domain.subscription.SubscriptionRequest
    ): Result<String> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.failure(IllegalStateException("خدمة Firebase غير مهيأة أو لا يوجد اتصال بالإنترنت."))
        }
        val fbAuthUid = adapter.currentAuthUid()
        if (fbAuthUid.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("يرجى تسجيل الدخول بحساب Google أولاً قبل إرسال طلب التفعيل."))
        }
        return@withContext try {
            val normalized = request.copy(
                userId = fbAuthUid,
                status = com.example.domain.subscription.SubscriptionRequest.STATUS_PENDING,
                createdAtEpochMs = System.currentTimeMillis()
            )
            adapter.set("subscription_requests/${normalized.id}", normalized.toMap(), false)
            runCatching {
                val notif = com.example.data.notifications.AppNotification(
                    recipientUid = fbAuthUid,
                    senderUid = fbAuthUid,
                    networkId = fbAuthUid,
                    title = "تم استلام طلب الاشتراك #${normalized.id.take(8)}",
                    body = "تم إرسال طلب تفعيل ${normalized.requestedTier.titleAr} بنجاح وسيتم مراجعته واعتماده قريباً.",
                    type = com.example.data.notifications.NotificationType.SUBSCRIPTION_ALERT.name,
                    deepLinkTarget = com.example.data.notifications.NotificationChannels.DEEP_LINK_SUBSCRIPTION,
                    referenceId = normalized.id
                )
                adapter.set("users/$fbAuthUid/notifications/${notif.id}", notif.toFirestoreMap(), false)
            }
            Result.success(normalized.id)
        } catch (e: FirebaseFirestoreException) {
            Log.w("FirestoreSyncManager", "submitSubscriptionRequest Firestore error [code=${e.code}]: ${e.message}")
            Result.failure(classifyFirestoreExceptionMessage(e, "تعذر رفع طلب الاشتراك"))
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "submitSubscriptionRequest error: ${e.message}")
            Result.failure(IllegalStateException("تعذر رفع طلب الاشتراك: ${e.message ?: "تحقق من اتصال الإنترنت ثم أعد المحاولة."}", e))
        }
    }

    /**
     * Fetches subscription activation requests submitted by the current authenticated user.
     */
    suspend fun fetchUserSubscriptionRequests(
        uid: String
    ): List<com.example.domain.subscription.SubscriptionRequest> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        val effectiveUid = adapter.currentAuthUid()?.takeIf { it.isNotBlank() } ?: uid.trim()
        if (!adapter.isAvailable() || effectiveUid.isBlank()) return@withContext emptyList()
        return@withContext try {
            val rows = adapter.queryCollection("subscription_requests", "userId", effectiveUid)
            rows.map { map ->
                val id = map["id"]?.toString().orEmpty()
                com.example.domain.subscription.SubscriptionRequest.fromMap(id, map)
            }.sortedByDescending { it.createdAtEpochMs }
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "fetchUserSubscriptionRequests error: ${e.message}")
            emptyList()
        }
    }

    /**
     * Fetches incoming subscription activation requests for Admin review with explicit error reporting
     * (never silently swallows PERMISSION_DENIED / UNAVAILABLE as an empty list).
     */
    suspend fun fetchAllSubscriptionRequests(
        statusFilter: String? = null,
        limit: Long = 50L
    ): Result<List<com.example.domain.subscription.SubscriptionRequest>> =
        withContext(Dispatchers.IO) {
            val adapter = effectiveAdapter
            if (!adapter.isAvailable()) {
                return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة أو لا يوجد اتصال بالإنترنت."))
            }
            return@withContext adapter.listSubscriptionRequestsResult(statusFilter, limit).map { docs ->
                docs.map { (docId, map) ->
                    com.example.domain.subscription.SubscriptionRequest.fromMap(docId, map)
                }.sortedByDescending { it.createdAtEpochMs }
            }
        }

    /**
     * Fetches redeemed activation vouchers belonging to [uid] so reseller-activated subscriptions
     * can be automatically recovered on reinstall or new device sign-in.
     */
    suspend fun fetchRedeemedVouchersForUser(
        uid: String
    ): List<com.example.domain.subscription.ActivationVoucher> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        val effectiveUid = uid.trim().ifBlank { adapter.currentAuthUid()?.trim().orEmpty() }
        if (!adapter.isAvailable() || effectiveUid.isBlank()) return@withContext emptyList()
        return@withContext adapter.queryCollectionWithIds("activation_vouchers", "usedByUid", effectiveUid)
            .getOrDefault(emptyList())
            .map { (docId, map) ->
                com.example.domain.subscription.ActivationVoucher.fromMap(docId, map)
            }
            .filter { it.status == com.example.domain.subscription.ActivationVoucherStatus.USED && it.tier.isPaidTier }
            .sortedByDescending { it.usedAtEpochMs ?: 0L }
    }

    /**
     * Approves a manual transfer request: activates user's cloud subscription (with cumulative renewal,
     * mirror index update, and automatic client notification) and marks request APPROVED.
     */
    suspend fun approveSubscriptionRequest(
        request: com.example.domain.subscription.SubscriptionRequest,
        approvedTier: com.example.domain.subscription.SubscriptionTier,
        durationMonths: Int,
        adminEmail: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        }
        return@withContext try {
            kotlinx.coroutines.withTimeout(15_000L) {
                val now = System.currentTimeMillis()
                val targetIdentifier = request.userId.ifBlank { request.userEmail }
                val activationResult = setCloudSubscriptionDetailed(
                    targetEmailOrUid = targetIdentifier,
                    tier = approvedTier.name,
                    durationMonths = durationMonths,
                    explicitExpirationEpochMs = null,
                    customerName = request.customerName.ifBlank { request.userEmail },
                    userEmailHint = request.userEmail,
                    adminEmail = adminEmail,
                    source = "REQUEST_APPROVED",
                    referenceId = request.id,
                    sendClientNotification = true
                )
                if (activationResult.isFailure) {
                    return@withTimeout Result.failure(
                        activationResult.exceptionOrNull()
                            ?: IllegalStateException("فشل تفعيل اشتراك المستخدم في Firestore")
                    )
                }
                val updates = mapOf(
                    "status" to com.example.domain.subscription.SubscriptionRequest.STATUS_APPROVED,
                    "requestedTier" to approvedTier.name,
                    "durationMonths" to durationMonths,
                    "reviewedAtEpochMs" to now,
                    "reviewedBy" to adminEmail,
                    "rejectionReason" to ""
                )
                adapter.set("subscription_requests/${request.id}", updates, true)
                Result.success(Unit)
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة اعتماد طلب التفعيل. تحقق من اتصال الإنترنت وأعد المحاولة."))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "approveSubscriptionRequest error: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Rejects a manual transfer request with an admin reason and notifies the customer immediately.
     */
    suspend fun rejectSubscriptionRequest(
        requestId: String,
        reason: String,
        adminEmail: String,
        targetUserId: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        }
        return@withContext try {
            kotlinx.coroutines.withTimeout(10_000L) {
                val updates = mapOf(
                    "status" to com.example.domain.subscription.SubscriptionRequest.STATUS_REJECTED,
                    "rejectionReason" to reason.trim(),
                    "reviewedAtEpochMs" to System.currentTimeMillis(),
                    "reviewedBy" to adminEmail
                )
                adapter.set("subscription_requests/$requestId", updates, true)
                val resolvedTargetUid = targetUserId.trim().ifBlank {
                    kotlinx.coroutines.withTimeoutOrNull(3_000L) {
                        runCatching {
                            adapter.get("subscription_requests/$requestId")?.get("userId")?.toString()?.trim().orEmpty()
                        }.getOrDefault("")
                    }.orEmpty()
                }
                if (resolvedTargetUid.isNotBlank()) {
                    kotlinx.coroutines.withTimeoutOrNull(3_500L) {
                        runCatching {
                            val senderUid = adapter.currentAuthUid().orEmpty()
                            val notif = com.example.data.notifications.AppNotification(
                                recipientUid = resolvedTargetUid,
                                senderUid = senderUid,
                                networkId = resolvedTargetUid,
                                title = "تحديث حول طلب الاشتراك",
                                body = "تعذر اعتماد طلب الاشتراك. السبب: ${reason.trim().ifBlank { "يرجى مراجعة بيانات الحوالة وإعادة الإرسال" }}",
                                type = com.example.data.notifications.NotificationType.SUBSCRIPTION_ALERT.name,
                                deepLinkTarget = com.example.data.notifications.NotificationChannels.DEEP_LINK_SUBSCRIPTION,
                                referenceId = requestId
                            )
                            adapter.set("users/$resolvedTargetUid/notifications/${notif.id}", notif.toFirestoreMap(), false)
                        }
                    }
                }
                Result.success(Unit)
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة رفض الطلب. تحقق من اتصال الإنترنت وأعد المحاولة."))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "rejectSubscriptionRequest error: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Fetches the Super Admin list of active/managed cloud subscribers from `admin_active_subscriptions`
     * enriched with live phone heartbeat metadata from `users/{uid}` and device-binding docs in parallel.
     */
    suspend fun fetchActiveCloudSubscriptions(): Result<List<com.example.domain.subscription.AdminSubscriberRecord>> =
        withContext(Dispatchers.IO) {
            val adapter = effectiveAdapter
            if (!adapter.isAvailable()) {
                return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة أو لا يوجد اتصال بالإنترنت."))
            }
            val mirrorRes = kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                adapter.listCollectionResult("admin_active_subscriptions")
            } ?: return@withContext Result.failure(IllegalStateException("انتهت مهلة جلب قائمة المشتركين. تحقق من اتصال الإنترنت."))
            if (mirrorRes.isFailure) {
                return@withContext Result.failure(mirrorRes.exceptionOrNull() ?: IllegalStateException("تعذر جلب قائمة المشتركين."))
            }
            val userHeartbeatsByUid = kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                adapter.listCollectionResult("users").getOrDefault(emptyList()).toMap()
            }.orEmpty()

            val byUid = linkedMapOf<String, com.example.domain.subscription.AdminSubscriberRecord>()

            mirrorRes.getOrDefault(emptyList()).forEach { (docId, data) ->
                val uid = data["uid"]?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: docId
                val tier = runCatching {
                    com.example.domain.subscription.SubscriptionTier.valueOf(
                        data["tier"]?.toString()?.trim()?.uppercase(java.util.Locale.US).orEmpty()
                    )
                }.getOrDefault(com.example.domain.subscription.SubscriptionTier.FREE)
                val isActive = (data["isActive"] as? Boolean) ?: tier.isPaidTier
                val expiry = (data["expirationEpochMs"] as? Number)?.toLong() ?: -1L
                val updatedAt = (data["updatedAt"] as? Number)?.toLong() ?: 0L
                val hb = userHeartbeatsByUid[uid]
                val email = data["userEmail"]?.toString()?.trim().orEmpty()
                    .ifBlank { hb?.get("email")?.toString()?.trim().orEmpty() }
                val customerName = data["customerName"]?.toString()?.trim().orEmpty()
                val networkName = data["networkName"]?.toString()?.trim().orEmpty()
                    .ifBlank { hb?.get("networkName")?.toString()?.trim().orEmpty() }
                val ownerDisplayName = data["ownerDisplayName"]?.toString()?.trim().orEmpty()
                    .ifBlank { hb?.get("ownerDisplayName")?.toString()?.trim().orEmpty() }
                    .ifBlank { hb?.get("displayName")?.toString()?.trim().orEmpty() }
                    .ifBlank { customerName }
                byUid[uid] = com.example.domain.subscription.AdminSubscriberRecord(
                    uid = uid,
                    email = email,
                    customerName = customerName,
                    networkName = networkName,
                    ownerDisplayName = ownerDisplayName,
                    tier = tier,
                    isActive = isActive,
                    expirationEpochMs = expiry,
                    updatedAtEpochMs = updatedAt,
                    activatedBy = data["activatedBy"]?.toString()?.trim().orEmpty(),
                    source = data["source"]?.toString()?.trim().orEmpty(),
                    phoneLastPlan = hb?.get("currentPlan")?.toString()?.trim().orEmpty(),
                    phoneLastActiveAtMs = (hb?.get("lastActiveAt") as? Number)?.toLong() ?: 0L,
                    phoneAppVersion = hb?.get("appVersion")?.toString()?.trim().orEmpty(),
                    phoneDeviceModel = hb?.get("deviceModel")?.toString()?.trim().orEmpty(),
                    isTrial = (data["isTrial"] as? Boolean) == true,
                    trialCount = (data["trialCount"] as? Number)?.toInt()?.coerceAtLeast(0) ?: 0,
                    lastTrialGrantedAtMs = (data["lastTrialGrantedAtMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                )
            }

            // Include legacy paid users visible in `users` heartbeats who were activated before mirror indexing
            val legacyCandidates = userHeartbeatsByUid.entries.filter { (uid, hb) ->
                if (uid in byUid) return@filter false
                val normalizedPlan = com.example.data.analytics.AnalyticsTracker.normalizePlanName(
                    hb["currentPlan"]?.toString()
                )
                normalizedPlan == "PRO" || normalizedPlan == "ENTERPRISE"
            }

            kotlinx.coroutines.coroutineScope {
                val legacyResults = legacyCandidates.map { (uid, hb) ->
                    async {
                        val normalizedPlan = com.example.data.analytics.AnalyticsTracker.normalizePlanName(
                            hb["currentPlan"]?.toString()
                        )
                        val subDoc = kotlinx.coroutines.withTimeoutOrNull(6_000L) {
                            runCatching { adapter.get("users/$uid/subscription/status") }.getOrNull()
                        }
                        val tier = runCatching {
                            com.example.domain.subscription.SubscriptionTier.valueOf(
                                subDoc?.get("tier")?.toString()?.trim()?.uppercase(java.util.Locale.US)
                                    ?: normalizedPlan
                            )
                        }.getOrDefault(com.example.domain.subscription.SubscriptionTier.PRO)
                        val isActive = (subDoc?.get("isActive") as? Boolean) ?: tier.isPaidTier
                        val legacyCustomerName = subDoc?.get("customerName")?.toString()?.trim().orEmpty()
                        val legacyNetworkName = subDoc?.get("networkName")?.toString()?.trim().orEmpty()
                            .ifBlank { hb["networkName"]?.toString()?.trim().orEmpty() }
                        val legacyOwnerName = subDoc?.get("ownerDisplayName")?.toString()?.trim().orEmpty()
                            .ifBlank { hb["ownerDisplayName"]?.toString()?.trim().orEmpty() }
                            .ifBlank { hb["displayName"]?.toString()?.trim().orEmpty() }
                            .ifBlank { legacyCustomerName }
                        uid to com.example.domain.subscription.AdminSubscriberRecord(
                            uid = uid,
                            email = subDoc?.get("userEmail")?.toString()?.trim().orEmpty()
                                .ifBlank { hb["email"]?.toString()?.trim().orEmpty() },
                            customerName = legacyCustomerName,
                            networkName = legacyNetworkName,
                            ownerDisplayName = legacyOwnerName,
                            tier = tier,
                            isActive = isActive,
                            expirationEpochMs = (subDoc?.get("expirationEpochMs") as? Number)?.toLong() ?: -1L,
                            updatedAtEpochMs = (subDoc?.get("updatedAt") as? Number)?.toLong()
                                ?: (hb["lastActiveAt"] as? Number)?.toLong() ?: 0L,
                            activatedBy = subDoc?.get("activatedBy")?.toString()?.trim().orEmpty(),
                            source = subDoc?.get("source")?.toString()?.trim().orEmpty().ifBlank { "LEGACY_SYNC" },
                            phoneLastPlan = normalizedPlan,
                            phoneLastActiveAtMs = (hb["lastActiveAt"] as? Number)?.toLong() ?: 0L,
                            phoneAppVersion = hb["appVersion"]?.toString()?.trim().orEmpty(),
                            phoneDeviceModel = hb["deviceModel"]?.toString()?.trim().orEmpty(),
                            isTrial = (subDoc?.get("isTrial") as? Boolean) == true,
                            trialCount = (subDoc?.get("trialCount") as? Number)?.toInt()?.coerceAtLeast(0) ?: 0,
                            lastTrialGrantedAtMs = (subDoc?.get("lastTrialGrantedAtMs") as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                        )
                    }
                }
                legacyResults.forEach { deferred ->
                    val (uid, record) = deferred.await()
                    byUid[uid] = record
                }

                // Fetch device_binding docs in parallel with 6s per-doc timeout
                val bindingsMap = byUid.keys.map { uid ->
                    async {
                        val bDoc = kotlinx.coroutines.withTimeoutOrNull(6_000L) {
                            runCatching { adapter.get("users/$uid/subscription/device_binding") }.getOrNull()
                        }
                        uid to parseSubscriptionDeviceBinding(bDoc)
                    }
                }.associate { it.await() }

                bindingsMap.forEach { (uid, binding) ->
                    val current = byUid[uid] ?: return@forEach
                    if (binding != null) {
                        byUid[uid] = current.copy(
                            boundDeviceIds = binding.boundDeviceIds,
                            boundDeviceModels = binding.boundDeviceModels,
                            maxDevices = binding.maxDevices,
                            lastTransferAtEpochMs = binding.lastTransferAtEpochMs
                        )
                    }
                }
            }

            val sorted = byUid.values.sortedWith(
                compareByDescending<com.example.domain.subscription.AdminSubscriberRecord> { it.isCurrentlyValid }
                    .thenByDescending { it.updatedAtEpochMs }
            )
            Result.success(sorted)
        }

    /**
     * Inspects a single customer's Cloud Subscription (`users/{uid}/subscription/status`),
     * Phone Heartbeat (`users/{uid}`), Device Binding, and Redeemed Vouchers in parallel.
     */
    suspend fun inspectCustomerSubscription(
        emailOrUid: String
    ): Result<com.example.domain.subscription.AdminCustomerInspectionResult> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة أو لا يوجد اتصال بالإنترنت."))
        }
        return@withContext try {
            kotlinx.coroutines.withTimeout(12_000L) {
                val (resolvedUid, resolvedEmail) = resolveUserUidByEmailOrUid(emailOrUid)
                    .getOrElse { return@withTimeout Result.failure(it) }

                val (subDoc, hbDoc, bindingDoc, vouchers) = kotlinx.coroutines.coroutineScope {
                    val subDef = async {
                        kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                            runCatching { adapter.get("users/$resolvedUid/subscription/status") }.getOrNull()
                        }
                    }
                    val hbDef = async {
                        kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                            runCatching { adapter.get("users/$resolvedUid") }.getOrNull()
                        }
                    }
                    val bindDef = async {
                        kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                            runCatching { adapter.get("users/$resolvedUid/subscription/device_binding") }.getOrNull()
                        }
                    }
                    val vouchDef = async {
                        kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                            fetchRedeemedVouchersForUser(resolvedUid)
                        }.orEmpty()
                    }
                    Quadruple(subDef.await(), hbDef.await(), bindDef.await(), vouchDef.await())
                }
                val binding = parseSubscriptionDeviceBinding(bindingDoc)

                val cloudTier = runCatching {
                    com.example.domain.subscription.SubscriptionTier.valueOf(
                        subDoc?.get("tier")?.toString()?.trim()?.uppercase(java.util.Locale.US).orEmpty()
                    )
                }.getOrDefault(com.example.domain.subscription.SubscriptionTier.FREE)
                val cloudIsActive = (subDoc?.get("isActive") as? Boolean) ?: (subDoc != null && cloudTier.isPaidTier)
                val finalEmail = resolvedEmail
                    .ifBlank { subDoc?.get("userEmail")?.toString()?.trim().orEmpty() }
                    .ifBlank { hbDoc?.get("email")?.toString()?.trim().orEmpty() }

                val inspectedCustomerName = subDoc?.get("customerName")?.toString()?.trim().orEmpty()
                val inspectedNetworkName = subDoc?.get("networkName")?.toString()?.trim().orEmpty()
                    .ifBlank { hbDoc?.get("networkName")?.toString()?.trim().orEmpty() }
                val inspectedOwnerName = subDoc?.get("ownerDisplayName")?.toString()?.trim().orEmpty()
                    .ifBlank { hbDoc?.get("ownerDisplayName")?.toString()?.trim().orEmpty() }
                    .ifBlank { hbDoc?.get("displayName")?.toString()?.trim().orEmpty() }
                    .ifBlank { inspectedCustomerName }

                Result.success(
                    com.example.domain.subscription.AdminCustomerInspectionResult(
                        resolvedUid = resolvedUid,
                        resolvedEmail = finalEmail,
                        cloudTier = cloudTier,
                        cloudIsActive = cloudIsActive,
                        cloudExpirationEpochMs = (subDoc?.get("expirationEpochMs") as? Number)?.toLong() ?: -1L,
                        cloudCustomerName = inspectedCustomerName,
                        networkName = inspectedNetworkName,
                        ownerDisplayName = inspectedOwnerName,
                        cloudUpdatedAtEpochMs = (subDoc?.get("updatedAt") as? Number)?.toLong() ?: 0L,
                        cloudActivatedBy = subDoc?.get("activatedBy")?.toString()?.trim().orEmpty(),
                        cloudSource = subDoc?.get("source")?.toString()?.trim().orEmpty(),
                        hasCloudSubscriptionDoc = subDoc != null,
                        phoneCurrentPlan = hbDoc?.get("currentPlan")?.toString()?.trim().orEmpty(),
                        phoneLastActiveAtMs = (hbDoc?.get("lastActiveAt") as? Number)?.toLong() ?: 0L,
                        phoneAppVersion = hbDoc?.get("appVersion")?.toString()?.trim().orEmpty(),
                        phoneDeviceModel = hbDoc?.get("deviceModel")?.toString()?.trim().orEmpty(),
                        hasHeartbeatDoc = hbDoc != null,
                        redeemedVouchers = vouchers,
                        boundDeviceIds = binding?.boundDeviceIds.orEmpty(),
                        boundDeviceModels = binding?.boundDeviceModels.orEmpty(),
                        maxDevices = binding?.maxDevices ?: 1,
                        lastTransferAtEpochMs = binding?.lastTransferAtEpochMs ?: 0L,
                        cloudIsTrial = (subDoc?.get("isTrial") as? Boolean) == true,
                        cloudTrialCount = (subDoc?.get("trialCount") as? Number)?.toInt()?.coerceAtLeast(0) ?: 0,
                        cloudLastTrialGrantedAtMs = (subDoc?.get("lastTrialGrantedAtMs") as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                    )
                )
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة فحص حساب العميل. تحقق من اتصال الإنترنت ثم أعد المحاولة."))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private fun saveVerifiedDeviceBindingCache(uid: String, deviceId: String) {
        val cleanUid = uid.trim()
        val cleanDeviceId = deviceId.trim().uppercase(java.util.Locale.US)
        if (cleanUid.isBlank() || cleanDeviceId.isBlank()) return
        prefs.edit()
            .putString("verified_device_binding_uid", cleanUid)
            .putString("verified_device_binding_id", cleanDeviceId)
            .putLong("verified_device_binding_at_ms", System.currentTimeMillis())
            .apply()
    }

    fun clearVerifiedDeviceBindingCache() {
        prefs.edit()
            .remove("verified_device_binding_uid")
            .remove("verified_device_binding_id")
            .remove("verified_device_binding_at_ms")
            .apply()
    }

    internal fun hasVerifiedDeviceBindingOfflineGrace(
        uid: String,
        deviceId: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        val cleanUid = uid.trim()
        val cleanDeviceId = deviceId.trim().uppercase(java.util.Locale.US)
        val cachedUid = prefs.getString("verified_device_binding_uid", null)?.trim().orEmpty()
        val cachedDevice = prefs.getString("verified_device_binding_id", null)?.trim()?.uppercase(java.util.Locale.US).orEmpty()
        val cachedAt = prefs.getLong("verified_device_binding_at_ms", 0L)
        if (cleanUid.isBlank() || cleanDeviceId.isBlank() || cachedUid != cleanUid || cachedDevice != cleanDeviceId) {
            return false
        }
        val offlineGraceMs = 7L * 24L * 60L * 60L * 1000L
        return cachedAt > 0L && (nowEpochMs - cachedAt) in 0L..offlineGraceMs
    }

    private fun isTransientNetworkBindingError(e: Exception): Boolean {
        val fsEx = e as? FirebaseFirestoreException ?: (e.cause as? FirebaseFirestoreException)
        if (fsEx != null) {
            return fsEx.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                fsEx.code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED
        }
        return e is java.io.IOException || e is kotlinx.coroutines.TimeoutCancellationException
    }

    internal fun parseSubscriptionDeviceBinding(
        data: Map<String, Any?>?
    ): com.example.domain.subscription.SubscriptionDeviceBinding? {
        if (data == null) return null
        val ids = (data["boundDeviceIds"] as? List<*>)
            ?.mapNotNull { it?.toString()?.trim()?.uppercase(java.util.Locale.US) }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            .orEmpty()
        val models = buildMap {
            val raw = data["boundDeviceModels"] as? Map<*, *>
            raw?.forEach { (k, v) ->
                val key = k?.toString()?.trim()?.uppercase(java.util.Locale.US).orEmpty()
                val value = v?.toString()?.trim().orEmpty()
                if (key.isNotBlank() && value.isNotBlank()) put(key, value)
            }
        }
        val maxDevices = ((data["maxDevices"] as? Number)?.toInt() ?: 1).coerceAtLeast(1)
        val boundAtObj = data["boundAt"]
        val boundAtMs = when (boundAtObj) {
            is com.google.firebase.Timestamp -> boundAtObj.toDate().time
            is Number -> boundAtObj.toLong()
            else -> 0L
        }
        val tsObj = data["lastTransferAt"]
        val lastTransferMs = when (tsObj) {
            is com.google.firebase.Timestamp -> tsObj.toDate().time
            is Number -> tsObj.toLong()
            else -> (data["lastTransferAtEpochMs"] as? Number)?.toLong() ?: 0L
        }
        val transferCount = ((data["transferCount"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
        val updatedAtMs = (data["updatedAtEpochMs"] as? Number)?.toLong() ?: 0L
        return com.example.domain.subscription.SubscriptionDeviceBinding(
            boundDeviceIds = ids,
            boundDeviceModels = models,
            maxDevices = maxDevices,
            boundAtEpochMs = boundAtMs,
            lastTransferAtEpochMs = lastTransferMs,
            transferCount = transferCount,
            updatedAtEpochMs = updatedAtMs
        )
    }

    suspend fun getSubscriptionDeviceBinding(
        uid: String
    ): com.example.domain.subscription.SubscriptionDeviceBinding? = withContext(Dispatchers.IO) {
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) return@withContext null
        val doc = kotlinx.coroutines.withTimeoutOrNull(6_000L) {
            runCatching { effectiveAdapter.get("users/$cleanUid/subscription/device_binding") }.getOrNull()
        }
        parseSubscriptionDeviceBinding(doc)
    }

    /**
     * Atomically verifies or binds the current device inside `users/{uid}/subscription/device_binding`.
     * Never exceeds `maxDevices` (default 1 for both Pro and Pro Max), relies exclusively on
     * Firestore server time (`FieldValue.serverTimestamp()`), and fails closed on errors unless
     * this exact `(uid, deviceId)` was previously verified within the local offline grace window.
     */
    suspend fun registerOrVerifyDeviceBinding(
        uid: String,
        deviceId: String,
        deviceModel: String,
        userEmail: String?
    ): com.example.domain.subscription.DeviceBindingDecision = withContext(Dispatchers.IO) {
        if (com.example.domain.subscription.AdminAuthPolicy.isAdmin(userEmail)) {
            return@withContext com.example.domain.subscription.DeviceBindingDecision.Allowed
        }
        val cleanUid = uid.trim()
        val cleanDeviceId = deviceId.trim().uppercase(java.util.Locale.US)
        val cleanModel = deviceModel.trim().ifBlank { cleanDeviceId.take(8) }
        if (cleanUid.isBlank() || cleanDeviceId.isBlank()) {
            return@withContext com.example.domain.subscription.DeviceBindingDecision.VerificationError(
                "تعذر تحديد هوية الحساب أو الجهاز للتحقق من ربط الاشتراك."
            )
        }

        val fs = firestore
        if (fs == null) {
            return@withContext if (hasVerifiedDeviceBindingOfflineGrace(cleanUid, cleanDeviceId)) {
                com.example.domain.subscription.DeviceBindingDecision.Allowed
            } else {
                com.example.domain.subscription.DeviceBindingDecision.VerificationError(
                    "تعذر الاتصال بالسحابة للتحقق من ربط الجهاز. يرجى الاتصال بالإنترنت والمحاولة مجدداً."
                )
            }
        }

        val ref = fs.collection("users").document(cleanUid)
            .collection("subscription").document("device_binding")
        return@withContext try {
            val result = kotlinx.coroutines.withTimeout(10_000L) {
                fs.runTransaction { tx ->
                    val snap = tx.get(ref)
                    if (!snap.exists()) {
                        val payload = mapOf(
                            "boundDeviceIds" to listOf(cleanDeviceId),
                            "boundDeviceModels" to mapOf(cleanDeviceId to cleanModel),
                            "maxDevices" to 1,
                            "boundAt" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                            "transferCount" to 0,
                            "updatedAtEpochMs" to System.currentTimeMillis()
                        )
                        tx.set(ref, payload)
                        return@runTransaction com.example.domain.subscription.DeviceBindingDecision.Allowed
                    }

                    val current = parseSubscriptionDeviceBinding(snap.data)
                    val decision = com.example.domain.subscription.DeviceBindingPolicy.evaluate(
                        binding = current,
                        currentDeviceId = cleanDeviceId,
                        userEmail = userEmail
                    )
                    when (decision) {
                        com.example.domain.subscription.DeviceBindingDecision.Allowed -> decision
                        com.example.domain.subscription.DeviceBindingDecision.NeedsInitialOrSlotBind -> {
                            val updatedIds = ((current?.boundDeviceIds.orEmpty()) + cleanDeviceId).distinct()
                            val updatedModels = (current?.boundDeviceModels.orEmpty()) + (cleanDeviceId to cleanModel)
                            val updateMap = hashMapOf<String, Any>(
                                "boundDeviceIds" to updatedIds,
                                "boundDeviceModels" to updatedModels,
                                "updatedAtEpochMs" to System.currentTimeMillis()
                            )
                            if (snap.get("boundAt") == null) {
                                updateMap["boundAt"] = com.google.firebase.firestore.FieldValue.serverTimestamp()
                            }
                            tx.update(ref, updateMap)
                            com.example.domain.subscription.DeviceBindingDecision.Allowed
                        }
                        is com.example.domain.subscription.DeviceBindingDecision.Blocked -> decision
                        is com.example.domain.subscription.DeviceBindingDecision.VerificationError -> decision
                    }
                }.await()
            }
            when (result) {
                com.example.domain.subscription.DeviceBindingDecision.Allowed -> {
                    saveVerifiedDeviceBindingCache(cleanUid, cleanDeviceId)
                }
                is com.example.domain.subscription.DeviceBindingDecision.Blocked -> {
                    clearVerifiedDeviceBindingCache()
                }
                else -> Unit
            }
            result
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.w("FirestoreSyncManager", "registerOrVerifyDeviceBinding timed out")
            if (hasVerifiedDeviceBindingOfflineGrace(cleanUid, cleanDeviceId)) {
                com.example.domain.subscription.DeviceBindingDecision.Allowed
            } else {
                com.example.domain.subscription.DeviceBindingDecision.VerificationError(
                    "انتهت مهلة التحقق من ربط الجهاز عبر السحابة. تأكد من اتصال الإنترنت ثم أعد المحاولة."
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "registerOrVerifyDeviceBinding failed: ${e.message}")
            if (isTransientNetworkBindingError(e) && hasVerifiedDeviceBindingOfflineGrace(cleanUid, cleanDeviceId)) {
                com.example.domain.subscription.DeviceBindingDecision.Allowed
            } else {
                val msg = if (e.message?.contains("PERMISSION_DENIED", ignoreCase = true) == true) {
                    "تعذر التحقق من ربط الجهاز في السحابة (رفض الصلاحية). يرجى إعادة تسجيل الدخول أو التواصل مع الدعم."
                } else {
                    "تعذر التحقق من ربط الجهاز عبر السحابة حالياً. تأكد من الاتصال بالإنترنت ثم أعد المحاولة."
                }
                com.example.domain.subscription.DeviceBindingDecision.VerificationError(msg)
            }
        }
    }

    /**
     * Self-transfers the user's subscription binding to the current device.
     * Enforced strictly once per 30 days by Firestore server time (`FieldValue.serverTimestamp()`)
     * from both initial `boundAt` and previous `lastTransferAt`.
     */
    suspend fun transferSubscriptionToThisDevice(
        uid: String,
        deviceId: String,
        deviceModel: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanUid = uid.trim()
        val cleanDeviceId = deviceId.trim().uppercase(java.util.Locale.US)
        val cleanModel = deviceModel.trim().ifBlank { cleanDeviceId.take(8) }
        if (cleanUid.isBlank() || cleanDeviceId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("تعذر تحديد هوية الحساب أو الجهاز."))
        }
        val fs = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة حالياً."))
        val ref = fs.collection("users").document(cleanUid)
            .collection("subscription").document("device_binding")
        return@withContext try {
            kotlinx.coroutines.withTimeout(10_000L) {
                fs.runTransaction { tx ->
                    val snap = tx.get(ref)
                    if (!snap.exists()) {
                        tx.set(
                            ref,
                            mapOf(
                                "boundDeviceIds" to listOf(cleanDeviceId),
                                "boundDeviceModels" to mapOf(cleanDeviceId to cleanModel),
                                "maxDevices" to 1,
                                "boundAt" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                                "transferCount" to 0,
                                "updatedAtEpochMs" to System.currentTimeMillis()
                            )
                        )
                    } else {
                        val currentTransferCount = ((snap.getLong("transferCount") ?: 0L).toInt()).coerceAtLeast(0)
                        tx.update(
                            ref,
                            mapOf(
                                "boundDeviceIds" to listOf(cleanDeviceId),
                                "boundDeviceModels" to mapOf(cleanDeviceId to cleanModel),
                                "lastTransferAt" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                                "transferCount" to (currentTransferCount + 1),
                                "updatedAtEpochMs" to System.currentTimeMillis()
                            )
                        )
                    }
                    null
                }.await()
            }
            saveVerifiedDeviceBindingCache(cleanUid, cleanDeviceId)
            Result.success(Unit)
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة نقل الاشتراك عبر السحابة. تحقق من اتصال الإنترنت ثم أعد المحاولة."))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = if (e.message?.contains("PERMISSION_DENIED", ignoreCase = true) == true) {
                "لا يمكن نقل الاشتراك الآن: يُسمح بالنقل مرة واحدة فقط كل 30 يوماً بعد أول ربط أو آخر نقل، أو تواصل مع الدعم الفني لفك الارتباط."
            } else {
                e.message ?: "تعذر نقل الاشتراك إلى هذا الجهاز."
            }
            Result.failure(IllegalStateException(msg, e))
        }
    }

    /**
     * Super Admin: clears bound device IDs and resets `boundAt`/`lastTransferAt` for a user
     * while preserving `maxDevices`, and notifies the user.
     */
    suspend fun adminResetDeviceBinding(
        targetUid: String,
        adminEmail: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanUid = targetUid.trim()
        if (cleanUid.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرّف العميل فارغ."))
        val fs = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة حالياً."))
        return@withContext try {
            val ref = fs.collection("users").document(cleanUid)
                .collection("subscription").document("device_binding")
            fs.runTransaction { tx ->
                val snap = tx.get(ref)
                val currentMax = if (snap.exists()) ((snap.getLong("maxDevices") ?: 1L).toInt()).coerceAtLeast(1) else 1
                tx.set(
                    ref,
                    mapOf(
                        "boundDeviceIds" to emptyList<String>(),
                        "boundDeviceModels" to emptyMap<String, String>(),
                        "maxDevices" to currentMax,
                        "boundAt" to null,
                        "lastTransferAt" to null,
                        "transferCount" to 0,
                        "updatedAtEpochMs" to System.currentTimeMillis(),
                        "resetByAdmin" to adminEmail
                    )
                )
                null
            }.await()
            runCatching {
                effectiveAdapter.set(
                    "users/$cleanUid/notifications/dev_reset_${System.currentTimeMillis()}",
                    mapOf(
                        "recipientUid" to cleanUid,
                        "title" to "تم فك ارتباط الجهاز بنجاح",
                        "body" to "قام المسؤول بفك ارتباط اشتراكك من الجهاز السابق. يمكنك الآن تفعيله على جهازك الحالي.",
                        "isRead" to false,
                        "createdAt" to System.currentTimeMillis()
                    )
                )
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.message ?: "تعذر فك ارتباط الجهاز.", e))
        }
    }

    /**
     * Super Admin: sets `maxDevices` (1 or 2) for a subscriber while preserving server timestamps.
     */
    suspend fun adminSetMaxDevicesForUser(
        targetUid: String,
        maxDevices: Int,
        adminEmail: String
    ): Result<Int> = withContext(Dispatchers.IO) {
        val cleanUid = targetUid.trim()
        val safeMax = maxDevices.coerceIn(1, 2)
        if (cleanUid.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرّف العميل فارغ."))
        val fs = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة حالياً."))
        return@withContext try {
            val ref = fs.collection("users").document(cleanUid)
                .collection("subscription").document("device_binding")
            fs.runTransaction { tx ->
                val snap = tx.get(ref)
                val existingIds = if (snap.exists()) {
                    (snap.get("boundDeviceIds") as? List<*>)
                        ?.mapNotNull { it?.toString()?.trim()?.uppercase(java.util.Locale.US) }
                        ?.filter { it.isNotBlank() }
                        ?.distinct()
                        .orEmpty()
                } else emptyList()
                val existingModels = if (snap.exists()) {
                    (snap.get("boundDeviceModels") as? Map<*, *>)
                        ?.entries
                        ?.mapNotNull { (k, v) ->
                            val ks = k?.toString()?.trim()?.uppercase(java.util.Locale.US).orEmpty()
                            val vs = v?.toString()?.trim().orEmpty()
                            if (ks.isNotBlank() && vs.isNotBlank()) ks to vs else null
                        }
                        ?.toMap()
                        .orEmpty()
                } else emptyMap()
                val keptIds = existingIds.take(safeMax)
                val keptModels = existingModels.filterKeys { it in keptIds }
                val existingTransferCount = if (snap.exists()) {
                    ((snap.getLong("transferCount") ?: 0L).toInt()).coerceAtLeast(0)
                } else 0
                val payload = hashMapOf<String, Any>(
                    "boundDeviceIds" to keptIds,
                    "boundDeviceModels" to keptModels,
                    "maxDevices" to safeMax,
                    "transferCount" to existingTransferCount,
                    "updatedAtEpochMs" to System.currentTimeMillis(),
                    "updatedByAdmin" to adminEmail
                )
                val existingBoundAt = if (snap.exists()) snap.get("boundAt") else null
                if (existingBoundAt != null) {
                    payload["boundAt"] = existingBoundAt
                }
                val existingTs = if (snap.exists()) snap.get("lastTransferAt") else null
                if (existingTs != null) {
                    payload["lastTransferAt"] = existingTs
                }
                tx.set(ref, payload)
                null
            }.await()
            Result.success(safeMax)
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.message ?: "تعذر تحديث حد الأجهزة.", e))
        }
    }

    /**
     * Records a privacy-safe Active User Heartbeat in `users/{uid}` containing:
     * `lastActiveAt`, `appVersion`, `deviceModel`, `currentPlan`, and optional
     * `email`, `networkName`, and `ownerDisplayName` for Super Admin clarity.
     */
    suspend fun recordUserHeartbeat(
        uid: String,
        currentPlan: String,
        appVersion: String,
        deviceModel: String,
        email: String? = null,
        networkName: String? = null,
        ownerDisplayName: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.success(Unit)
        }
        val effectiveUid = adapter.currentAuthUid()?.takeIf { it.isNotBlank() } ?: uid.trim()
        if (effectiveUid.isBlank()) {
            return@withContext Result.success(Unit)
        }
        val effectiveEmail = email?.trim()?.lowercase(java.util.Locale.US)?.takeIf { it.contains("@") }
            ?: runCatching {
                if (FirebaseApp.getApps(context).isNotEmpty()) {
                    FirebaseAuth.getInstance().currentUser?.email?.trim()?.lowercase(java.util.Locale.US)
                } else {
                    null
                }
            }.getOrNull()?.takeIf { it.contains("@") }
        val cleanNetworkName = networkName?.trim()?.takeIf { it.isNotBlank() }
        val cleanOwnerDisplayName = ownerDisplayName?.trim()?.takeIf { it.isNotBlank() }
        return@withContext try {
            val payload = mutableMapOf<String, Any?>(
                "lastActiveAt" to System.currentTimeMillis(),
                "appVersion" to appVersion.trim().ifBlank { "unknown" },
                "deviceModel" to deviceModel.trim().ifBlank { "Android Device" },
                "currentPlan" to com.example.data.analytics.AnalyticsTracker.normalizePlanName(currentPlan)
            )
            if (!effectiveEmail.isNullOrBlank()) {
                payload["email"] = effectiveEmail
            }
            if (!cleanNetworkName.isNullOrBlank()) {
                payload["networkName"] = cleanNetworkName
            }
            if (!cleanOwnerDisplayName.isNullOrBlank()) {
                payload["ownerDisplayName"] = cleanOwnerDisplayName
            }
            adapter.set("users/$effectiveUid", payload, true)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "recordUserHeartbeat warning: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Fetches aggregated Platform User Statistics from `users` union `admin_active_subscriptions`
     * so `paidSubscribers` reflects real active cloud activations immediately.
     */
    suspend fun fetchPlatformUserStats(): Result<com.example.data.analytics.PlatformUserStats> =
        withContext(Dispatchers.IO) {
            val adapter = effectiveAdapter
            if (!adapter.isAvailable()) {
                return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
            }
            return@withContext try {
                val now = System.currentTimeMillis()
                val usersDocs = adapter.listCollectionResult("users").getOrElse { return@withContext Result.failure(it) }
                val activeCloudPlansByUid = adapter.listCollectionResult("admin_active_subscriptions")
                    .getOrDefault(emptyList())
                    .mapNotNull { (docId, map) ->
                        val uid = map["uid"]?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: docId
                        val tier = map["tier"]?.toString()?.trim()?.uppercase(java.util.Locale.US).orEmpty()
                        val isActive = (map["isActive"] as? Boolean) ?: (tier == "PRO" || tier == "ENTERPRISE")
                        val expiry = (map["expirationEpochMs"] as? Number)?.toLong() ?: -1L
                        val valid = isActive && (tier == "PRO" || tier == "ENTERPRISE") && (expiry <= 0L || expiry > now)
                        if (valid) uid to tier else null
                    }.toMap()

                val recordsByUid = linkedMapOf<String, com.example.data.analytics.UserHeartbeatRecord>()
                usersDocs.forEach { (docId, map) ->
                    val lastActive = (map["lastActiveAt"] as? Number)?.toLong() ?: 0L
                    val appVer = map["appVersion"]?.toString().orEmpty()
                    val devModel = map["deviceModel"]?.toString().orEmpty()
                    val heartbeatPlan = map["currentPlan"]?.toString()
                        ?: map["tier"]?.toString()
                        ?: "FREE"
                    val effectivePlan = activeCloudPlansByUid[docId] ?: heartbeatPlan
                    recordsByUid[docId] = com.example.data.analytics.UserHeartbeatRecord(
                        uid = docId,
                        lastActiveAt = lastActive,
                        appVersion = appVer,
                        deviceModel = devModel,
                        currentPlan = effectivePlan
                    )
                }

                // Include active cloud subscribers who have not yet sent a phone heartbeat
                activeCloudPlansByUid.forEach { (uid, plan) ->
                    if (uid !in recordsByUid) {
                        recordsByUid[uid] = com.example.data.analytics.UserHeartbeatRecord(
                            uid = uid,
                            lastActiveAt = 0L,
                            appVersion = "",
                            deviceModel = "",
                            currentPlan = plan
                        )
                    }
                }

                Result.success(com.example.data.analytics.AnalyticsTracker.computePlatformUserStats(recordsByUid.values.toList()))
            } catch (e: Exception) {
                Log.w("FirestoreSyncManager", "fetchPlatformUserStats error: ${e.message}")
                Result.failure(e)
            }
        }

    /**
     * Chunked, GZIP compressed, AES-256-GCM Encrypted Cloud Push.
     * Enforces concurrency lock, per-chunk uploads with retry, and atomic manifest commit.
     */
    suspend fun syncPush(
        uid: String,
        userEmail: String,
        passphrase: String = "",
        allowAccountKeyFallbackOnMissingPassphrase: Boolean = true,
        onProgress: ((String, Float) -> Unit)? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val currentRole = activeRoleProvider?.invoke()
        if (currentRole != null && currentRole != com.example.data.auth.AppUserRole.NETWORK_OWNER) {
            val err = "عذراً، النسخ الاحتياطي الكامل وإدارة البيانات السحابية متاحة فقط لمالك الشبكة"
            _syncState.value = SyncState.Error(err)
            return@withContext Result.failure(IllegalStateException(err))
        }

        val safeUid = resolveEffectiveUid(uid, userEmail)
        if (safeUid.isBlank()) {
            val err = "معرف المستخدم غير محدد، يرجى تسجيل الدخول أولاً"
            _syncState.value = SyncState.Error(err)
            return@withContext Result.failure(IllegalArgumentException(err))
        }

        // Concurrency Lock (Task 2, Rule 5)
        if (!isBackupInProgress.compareAndSet(false, true)) {
            val err = "عملية نسخ احتياطي سحابي قيد التنفيذ حالياً، يرجى الانتظار حتى اكتمالها"
            _syncState.value = SyncState.Error(err)
            return@withContext Result.failure(IllegalStateException(err))
        }

        val capturedChangeSeq = AutoCloudBackupCoordinator.currentChangeSequence(context)

        try {
            val adapter = effectiveAdapter
            if (!adapter.isAvailable()) {
                val err = "خدمة Firebase غير مهيأة على هذا الجهاز"
                _syncState.value = SyncState.Error(err)
                AutoCloudBackupCoordinator.markUploadFailed(context, err, isOfflineOrTransient = true)
                return@withContext Result.failure(IllegalStateException(err))
            }

            val fbAuthUser = runCatching {
                if (FirebaseApp.getApps(context).isNotEmpty()) FirebaseAuth.getInstance().currentUser else null
            }.getOrNull()
            val hasFirebaseApp = runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)
            if (hasFirebaseApp && fbAuthUser == null && firestoreAdapter == null) {
                val err = "يرجى تسجيل الدخول بحساب Google أولاً عبر زر 'دخول Google بنقرة' لتوثيق صلاحيات السحابة في Firebase وتجنب رفض الصلاحيات (PERMISSION_DENIED)"
                _syncState.value = SyncState.Error(err)
                AutoCloudBackupCoordinator.markUploadFailed(context, err, isOfflineOrTransient = false)
                return@withContext Result.failure(IllegalStateException(err))
            }

            val storage = BackupPassphraseStorage(context)
            val customEncryptionPrefEnabled = storage.isEncryptionEnabled(userEmail)
            var useCustomPassphrase = passphrase.isNotBlank()

            val effectivePassphrase = if (passphrase.isNotBlank()) {
                if (passphrase.length < 8) {
                    val err = "يجب تحديد عبارة مرور آمنة للنسخ الاحتياطي لا تقل عن 8 أحرف"
                    _syncState.value = SyncState.Error(err)
                    return@withContext Result.failure(IllegalArgumentException(err))
                }
                passphrase
            } else if (customEncryptionPrefEnabled) {
                val saved = storage.getPassphrase(userEmail)
                if (!saved.isNullOrBlank() && saved.length >= 8) {
                    useCustomPassphrase = true
                    saved
                } else if (allowAccountKeyFallbackOnMissingPassphrase) {
                    // Seamless security fallback: encrypt with account-bound AES-256-GCM key when no
                    // custom passphrase is saved locally, so automatic cloud backups never stall.
                    useCustomPassphrase = false
                    val accountRaw = "SamMikrotik_Default_Cloud_Key_${safeUid}_${userEmail.trim().lowercase()}"
                    BackupCryptoEngine.sha256Hex(accountRaw).take(32)
                } else {
                    val err = "عبارة مرور النسخ الاحتياطي مطلوبة لأن خيار التشفير المخصص مفعّل. عيّنها من نافذة المزامنة."
                    _syncState.value = SyncState.Error(err)
                    return@withContext Result.failure(IllegalStateException(err))
                }
            } else {
                // Seamless default: derive strong account key from user ID & email (no prompt needed)
                useCustomPassphrase = false
                val accountRaw = "SamMikrotik_Default_Cloud_Key_${safeUid}_${userEmail.trim().lowercase()}"
                BackupCryptoEngine.sha256Hex(accountRaw).take(32)
            }

            AutoCloudBackupCoordinator.notifyUploadStarted(context)
            _syncState.value = SyncState.InProgress("تحضير البيانات وتجميع السجلات...", 0.1f)
            onProgress?.invoke("تحضير", 0.1f)

            // 1. Export lightweight verifiable snapshot (omitting heavy studio photos) + precomputed metadata
            val exportResult = backupRestoreUseCase.exportDatabaseWithMetadata { msg, p ->
                val scaled = 0.1f + (p * 0.2f)
                _syncState.value = SyncState.InProgress(msg, scaled)
            }

            // 2. Encrypt, compress, and chunk (JSON -> GZIP -> AES-256-GCM -> Base64 -> Chunks <= 400KB)
            val encLabel = if (useCustomPassphrase) "AES-256-GCM بكلمة مرور مخصصة" else "AES-256-GCM تلقائي مرتبط بالحساب"
            _syncState.value = SyncState.InProgress("ضغط وتشفير البيانات ($encLabel)...", 0.3f)
            val backupPackage = BackupCryptoEngine.createBackupPackage(
                jsonString = exportResult.json,
                passphrase = effectivePassphrase,
                uid = safeUid,
                userEmail = userEmail,
                appVersionCode = 10,
                isEncrypted = useCustomPassphrase,
                onProgress = { step, p ->
                    _syncState.value = SyncState.InProgress(step, p)
                    onProgress?.invoke(step, p)
                },
                precomputedMetadata = exportResult.metadata
            )

            val manifest = backupPackage.manifest
            val chunks = backupPackage.chunks
            val totalChunks = chunks.size

            // 3. Upload chunks with retry (up to 3 times) and error isolation
            val uploadedChunkIds = mutableListOf<String>()
            val baseProgress = 0.4f
            val progressRange = 0.5f

            for ((idx, chunk) in chunks.withIndex()) {
                val paddedIndex = String.format(java.util.Locale.US, "%04d", chunk.index)
                val chunkPath = "users/$safeUid/backups/${manifest.backupId}/chunks/$paddedIndex"
                val currentProgress = baseProgress + (progressRange * ((idx + 1).toFloat() / totalChunks.toFloat()))
                val progressMsg = "رفع الجزء ${idx + 1} من $totalChunks..."

                _syncState.value = SyncState.InProgress(progressMsg, currentProgress)
                onProgress?.invoke("رفع الجزء ${idx + 1} من $totalChunks", currentProgress)

                var uploadSuccess = false
                var lastUploadException: Exception? = null

                for (attempt in 1..3) {
                    try {
                        adapter.set(chunkPath, chunk.toMap(), false)
                        uploadSuccess = true
                        uploadedChunkIds.add(chunkPath)
                        break
                    } catch (e: Exception) {
                        lastUploadException = e
                        if (attempt < 3) {
                            kotlinx.coroutines.delay(300L * (1 shl (attempt - 1)))
                        }
                    }
                }

                if (!uploadSuccess) {
                    // Task 2, Rule 4: If retries exhaust, delete all uploaded chunks for that backupId and abort without writing a manifest
                    Log.w("FirestoreSyncManager", "Chunk upload failed after 3 attempts. Rolling back uploaded chunks...")
                    for (pathToDelete in uploadedChunkIds) {
                        try {
                            adapter.delete(pathToDelete)
                        } catch (e: Exception) {
                            Log.w("FirestoreSyncManager", "Failed to clean up chunk at $pathToDelete: ${e.message}")
                        }
                    }
                    val err = "فشل رفع جزء النسخة الاحتياطية (${idx + 1}) بعد 3 محاولات. تم إلغاء العملية وحذف الأجزاء غير المكتملة: ${lastUploadException?.localizedMessage ?: "خطأ في الشبكة"}"
                    _syncState.value = SyncState.Error(err)
                    logSync("رفع سحابي مشفر", userEmail, 0, false, err)
                    AutoCloudBackupCoordinator.markUploadFailed(
                        context = context,
                        errorMessage = err,
                        isOfflineOrTransient = AutoCloudBackupCoordinator.isTransientNetworkError(lastUploadException)
                    )
                    return@withContext Result.failure(IllegalStateException(err))
                }
            }

            // 4. Verification and Atomic Manifest Commit (Task 2, Rule 1)
            _syncState.value = SyncState.InProgress("تحقق من سلامة الأجزاء وحفظ بيان النسخة...", 0.92f)
            onProgress?.invoke("تحقق", 0.92f)

            val manifestPath = "users/$safeUid/backups/${manifest.backupId}"
            adapter.set(manifestPath, manifest.toMap(), false)


            // Update user summary
            runCatching {
                adapter.set(
                    "users/$safeUid",
                    mapOf(
                        "lastBackupEpochMs" to manifest.createdAtEpochMs,
                        "latestBackupId" to manifest.backupId,
                        "userEmail" to userEmail,
                        "hasBackup" to true,
                        "documentsCount" to (manifest.tableRowCounts["documents"] ?: 0),
                        "journalLinesCount" to (manifest.tableRowCounts["journal_lines"] ?: 0),
                        "totalRecords" to manifest.totalRecords,
                        "checksum" to manifest.preEncryptionPayloadSha256
                    ),
                    true
                )
            }

            // 5. Retention Policy: Retain only the latest 3 backups (Task 2, Rule 2)
            runCatching {
                val existingManifests = adapter.listCollection("users/$safeUid/backups").mapNotNull { (_, data) ->
                    try { BackupManifest.fromMap(data) } catch (e: Exception) { null }
                }.sortedByDescending { it.createdAtEpochMs }

                if (existingManifests.size > 3) {
                    val toPurge = existingManifests.drop(3)
                    for (old in toPurge) {
                        val oldChunks = adapter.listCollection("users/$safeUid/backups/${old.backupId}/chunks")
                        for ((chunkId, _) in oldChunks) {
                            adapter.delete("users/$safeUid/backups/${old.backupId}/chunks/$chunkId")
                        }
                        adapter.delete("users/$safeUid/backups/${old.backupId}")
                    }
                }
            }

            // 5b. Keep live devices_data document synchronized with latest devices & encrypted passwords
            runCatching {
                pushNetworkDevices(safeUid, userEmail)
            }

            onProgress?.invoke("تم", 1.0f)

            val now = manifest.createdAtEpochMs
            val totalRecords = manifest.totalRecords
            val docsCount = manifest.tableRowCounts["documents"] ?: 0
            val linesCount = manifest.tableRowCounts["journal_lines"] ?: 0
            val partiesCount = manifest.tableRowCounts["parties"] ?: 0
            val pkgsCount = manifest.tableRowCounts["packages"] ?: 0
            val treasuriesCount = manifest.tableRowCounts["treasuries"] ?: 0
            val devicesCount = manifest.tableRowCounts["network_devices"] ?: 0
            val ratesCount = manifest.tableRowCounts["currency_rates"] ?: 0
            val cardTemplatesCount = manifest.tableRowCounts["card_templates"] ?: 0
            val cardBatchesCount = manifest.tableRowCounts["card_batches"] ?: 0

            prefs.edit()
                .putLong("last_sync_timestamp", now)
                .putString("last_sync_email", userEmail)
                .putInt("last_sync_docs", docsCount)
                .putInt("last_sync_lines", linesCount)
                .putInt("last_sync_parties", partiesCount)
                .putInt("last_sync_packages", pkgsCount)
                .putInt("last_sync_treasuries", treasuriesCount)
                .putInt("last_sync_devices", devicesCount)
                .putInt("last_sync_rates", ratesCount)
                .putInt("last_sync_card_templates", cardTemplatesCount)
                .putInt("last_sync_card_batches", cardBatchesCount)
                .putBoolean("last_sync_has_profile", manifest.networkName.isNotBlank())
                .putString("last_sync_net_name", manifest.networkName)
                .putString("last_sync_org_name", manifest.organizationName)
                .putInt("last_sync_total_records", totalRecords)
                .apply()

            val metadata = SyncMetadata(
                userEmail = userEmail,
                lastSyncedAt = now,
                totalDocuments = docsCount,
                totalJournalLines = linesCount,
                totalParties = partiesCount,
                totalPackages = pkgsCount,
                totalTreasuries = treasuriesCount,
                totalAllocations = manifest.tableRowCounts["allocations"] ?: 0,
                totalDevices = devicesCount,
                totalNetworkDevices = devicesCount,
                totalCurrencyRates = ratesCount,
                totalCardTemplates = cardTemplatesCount,
                totalCardBatches = cardBatchesCount,
                networkName = manifest.networkName,
                organizationName = manifest.organizationName,
                hasNetworkProfile = manifest.networkName.isNotBlank(),
                isBalanced = true,
                checksum = manifest.preEncryptionPayloadSha256
            )
            _syncMetadata.value = metadata

            val successMsg = "تم رفع النسخة المشفرة المقسمة بنجاح ($totalChunks جزء، $totalRecords سجلاً، AES-256-GCM)"
            _syncState.value = SyncState.Success(
                message = successMsg,
                lastSyncEpochMs = now,
                totalRecords = totalRecords
            )
            logSync("رفع سحابي مشفر", userEmail, totalRecords, true, successMsg)
            AutoCloudBackupCoordinator.markSyncedSuccess(
                context = context,
                syncedAtMs = now,
                capturedChangeSeq = capturedChangeSeq
            )
            Result.success(successMsg)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e("FirestoreSyncManager", "SyncPush error: ${t.message}", t)
            val detail = if (t is OutOfMemoryError) {
                "حجم البيانات يتجاوز الذاكرة المتاحة على الجهاز"
            } else {
                t.localizedMessage ?: "تعذر إكمال الرفع"
            }
            val err = "فشل الرفع السحابي: $detail"
            _syncState.value = SyncState.Error(err)
            logSync("رفع سحابي مشفر", userEmail, 0, false, err)
            AutoCloudBackupCoordinator.markUploadFailed(
                context = context,
                errorMessage = err,
                isOfflineOrTransient = AutoCloudBackupCoordinator.isTransientNetworkError(t)
            )
            Result.failure(if (t is Exception) t else IllegalStateException(err, t))
        } finally {
            isBackupInProgress.set(false)
        }
    }

    suspend fun checkLocalChangesSinceLastSync(): com.example.domain.usecase.LocalChangesSinceSyncReport {
        val lastSyncMs = prefs.getLong("last_sync_timestamp", 0L)
        return backupRestoreUseCase.inspectLocalChangesSince(lastSyncMs)
    }

    /**
     * Atomic & Fail-Safe Cloud Restore.
     * Supports both chunked AES-256-GCM encrypted backups and legacy backward compatibility.
     */
    suspend fun syncPull(
        uid: String,
        userEmail: String,
        passphrase: String = "",
        onProgress: ((String, Float) -> Unit)? = null,
        allowOverwriteWithNewerLocalData: Boolean = true
    ): Result<String> = withContext(Dispatchers.IO) {
        val currentRole = activeRoleProvider?.invoke()
        if (currentRole != null && currentRole != com.example.data.auth.AppUserRole.NETWORK_OWNER) {
            val err = "عذراً، استعادة النسخ السحابية الكاملة متاحة فقط لمالك الشبكة"
            _syncState.value = SyncState.Error(err)
            return@withContext Result.failure(IllegalStateException(err))
        }

        val safeUid = resolveEffectiveUid(uid, userEmail)
        if (safeUid.isBlank()) {
            val err = "معرف المستخدم غير محدد، يرجى تسجيل الدخول أولاً"
            _syncState.value = SyncState.Error(err)
            return@withContext Result.failure(IllegalArgumentException(err))
        }

        if (!isBackupInProgress.compareAndSet(false, true)) {
            val err = "عملية مزامنة سحابية قيد التنفيذ حالياً، يرجى الانتظار"
            _syncState.value = SyncState.Error(err)
            return@withContext Result.failure(IllegalStateException(err))
        }

        try {
            val adapter = effectiveAdapter
            if (!adapter.isAvailable()) {
                val err = "خدمة Firebase غير مهيأة على هذا الجهاز"
                _syncState.value = SyncState.Error(err)
                return@withContext Result.failure(IllegalStateException(err))
            }

            val fbAuthUser = runCatching {
                if (FirebaseApp.getApps(context).isNotEmpty()) FirebaseAuth.getInstance().currentUser else null
            }.getOrNull()
            val hasFirebaseApp = runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)
            if (hasFirebaseApp && fbAuthUser == null && firestoreAdapter == null) {
                val err = "يرجى تسجيل الدخول بحساب Google أولاً عبر زر 'دخول Google بنقرة' لتوثيق صلاحيات السحابة في Firebase وتجنب رفض الصلاحيات (PERMISSION_DENIED)"
                _syncState.value = SyncState.Error(err)
                return@withContext Result.failure(IllegalStateException(err))
            }

            if (!allowOverwriteWithNewerLocalData) {
                val localChanges = checkLocalChangesSinceLastSync()
                if (localChanges.hasNewerLocalData) {
                    val blockMsg = "تم إيقاف السحب السحابي التلقائي لحماية البيانات المحلية: توجد ${localChanges.newerDocumentsCount} فواتير/مستندات و ${localChanges.newerJournalEntriesCount} قيود يومية أُنشئت محلياً بعد آخر مزامنة."
                    _syncState.value = SyncState.Error(blockMsg)
                    return@withContext Result.failure(LocalDataOverwriteBlockedException(blockMsg, localChanges))
                }
            }

            _syncState.value = SyncState.InProgress("فحص النسخ السحابية المتوفرة...", 0.1f)
            onProgress?.invoke("تحضير", 0.1f)

            // Step 1: Check for chunked backups first: users/{uid}/backups
            val manifestDocs = adapter.listCollection("users/$safeUid/backups")
            val latestManifest = if (manifestDocs.isNotEmpty()) {
                manifestDocs.mapNotNull { (_, data) ->
                    try { BackupManifest.fromMap(data) } catch (e: Exception) { null }
                }.maxByOrNull { it.createdAtEpochMs }
            } else null

            val jsonContent: String

            if (latestManifest != null) {
                // Task 4, Step 1: Verify schemaVersion compatibility
                require(latestManifest.schemaVersion in 1..2) {
                    "إصدار هيكل النسخة الاحتياطية (${latestManifest.schemaVersion}) غير متوافق مع إصدار التطبيق الحالي"
                }

                val effectivePassphrase = if (!latestManifest.isEncrypted) {
                    // Backup was created without custom passphrase -> use account-derived key seamlessly
                    val accountRaw = "SamMikrotik_Default_Cloud_Key_${safeUid}_${userEmail.trim().lowercase()}"
                    BackupCryptoEngine.sha256Hex(accountRaw).take(32)
                } else if (passphrase.isNotBlank()) {
                    if (passphrase.length < 8) {
                        throw IllegalArgumentException("يرجى إدخال عبارة مرور لا تقل عن 8 أحرف لفك تشفير النسخة الاحتياطية")
                    }
                    passphrase
                } else {
                    val saved = BackupPassphraseStorage(context).getPassphrase(userEmail)
                    if (saved.isNullOrBlank() || saved.length < 8) {
                        throw IllegalStateException("عبارة مرور النسخ الاحتياطي مطلوبة لفك تشفير هذه النسخة.")
                    }
                    saved
                }

                // Task 4, Step 2: Download all chunks sequentially by index
                val chunks = mutableListOf<BackupChunk>()
                val total = latestManifest.chunkCount
                for (i in 0 until total) {
                    val padded = String.format(java.util.Locale.US, "%04d", i)
                    val chunkPath = "users/$safeUid/backups/${latestManifest.backupId}/chunks/$padded"
                    val p = 0.15f + (0.45f * ((i + 1).toFloat() / total.toFloat()))
                    _syncState.value = SyncState.InProgress("تنزيل الجزء ${i + 1} من $total...", p)
                    onProgress?.invoke("تنزيل الجزء ${i + 1} من $total", p)

                    val chunkDoc = adapter.get(chunkPath)
                        ?: throw IllegalStateException("الجزء رقم $i مفقود من السحابة للنسخة ${latestManifest.backupId}")
                    chunks.add(BackupChunk.fromMap(chunkDoc))
                }

                _syncState.value = SyncState.InProgress("فك التشفير وفحص البصمة الرقمية (AES-256-GCM)...", 0.65f)
                onProgress?.invoke("فك التشفير", 0.65f)

                // Decrypt, decompress, verify SHA-256 and table row counts
                // If passphrase wrong -> throws "عبارة مرور خاطئة أو ملف تالف"
                jsonContent = BackupCryptoEngine.decryptAndAssembleBackupPackage(
                    manifest = latestManifest,
                    chunks = chunks,
                    passphrase = effectivePassphrase
                )
            } else {
                throw IllegalStateException("لا توجد نسخة سحابية مشفرة لهذا الحساب. النسخ النصية القديمة غير مدعومة.")
            }

            // Task 4, Step 3: Safety Snapshot Creation prior to wiping local tables
            _syncState.value = SyncState.InProgress("إنشاء نقطة أمان محلية قبل الاستعادة...", 0.75f)
            onProgress?.invoke("نقطة أمان", 0.75f)
            val backupsDir = java.io.File(context.filesDir, "backups")
            backupsDir.mkdirs()
            val snapshotFile = java.io.File(backupsDir, "pre_restore_${System.currentTimeMillis()}.json")
            try {
                val currentLocalJson = backupRestoreUseCase.exportDatabaseToJson()
                snapshotFile.writeText(currentLocalJson)
                lastPreRestoreSnapshotPath = snapshotFile.absolutePath
            } catch (e: Exception) {
                Log.w("FirestoreSyncManager", "Failed to create safety snapshot file: ${e.message}")
            }

            // Task 4, Step 4 & 5: Database Import Transaction inside db.withTransaction
            _syncState.value = SyncState.InProgress("تطبيق الاستعادة الذرية والتحقق من قيود المحاسبة...", 0.85f)
            onProgress?.invoke("استعادة ذرية", 0.85f)

            val restoreResult = backupRestoreUseCase.restoreDatabaseFromJson(jsonContent)
            if (restoreResult.isFailure) {
                val failureReason = restoreResult.exceptionOrNull()?.localizedMessage ?: "فشل التحقق من قيود المحاسبة"
                val err = "خطأ في استعادة القيود: $failureReason"
                _syncState.value = SyncState.Error(err)
                logSync("استعادة من السحابة", userEmail, 0, false, err)
                return@withContext Result.failure(Exception(err))
            }

            // Reconcile with the live `users/{uid}/network_devices/devices_data` document immediately
            // so newer individual device edits (vendor, credentials, encrypted passwords, tombstones)
            // always overlay older full-backup device snapshots.
            runCatching {
                pullNetworkDevices(safeUid, userEmail)
            }

            // Additional restoration metadata & devices
            val restoredRoot = JSONObject(jsonContent)
            val docsCount = restoredRoot.optJSONArray("documents")?.length() ?: 0
            val linesCount = restoredRoot.optJSONArray("journal_lines")?.length() ?: 0
            val partiesCount = restoredRoot.optJSONArray("parties")?.length() ?: 0
            val pkgsCount = restoredRoot.optJSONArray("packages")?.length() ?: 0
            val treasuriesCount = restoredRoot.optJSONArray("treasuries")?.length() ?: 0
            val devJsonArr = restoredRoot.optJSONArray("network_devices") ?: restoredRoot.optJSONArray("networkDevices")
            val resDevCount = devJsonArr?.length() ?: 0
            val resRatesCount = restoredRoot.optJSONArray("currency_rates")?.length() ?: 0
            val resTemplatesCount = (restoredRoot.optJSONArray("card_templates") ?: restoredRoot.optJSONArray("cardTemplates"))?.length() ?: 0
            val resBatchesCount = (restoredRoot.optJSONArray("card_batches") ?: restoredRoot.optJSONArray("cardBatches"))?.length() ?: 0
            val resProfObj = restoredRoot.optJSONObject("network_profile") ?: restoredRoot.optJSONObject("networkProfile")
            val resOrgObj = restoredRoot.optJSONObject("organization")
            val resNetName = resProfObj?.optString("networkName", "").orEmpty()
            val resOrgName = resOrgObj?.optString("name", "").orEmpty()

            val totalRecords = docsCount + linesCount + partiesCount + pkgsCount + treasuriesCount + resDevCount + resRatesCount + resTemplatesCount + resBatchesCount + (if (resProfObj != null || resNetName.isNotBlank()) 1 else 0) + (if (resOrgObj != null) 1 else 0)
            val now = System.currentTimeMillis()

            prefs.edit()
                .putLong("last_sync_timestamp", now)
                .putString("last_sync_email", userEmail)
                .putInt("last_sync_docs", docsCount)
                .putInt("last_sync_lines", linesCount)
                .putInt("last_sync_parties", partiesCount)
                .putInt("last_sync_packages", pkgsCount)
                .putInt("last_sync_treasuries", treasuriesCount)
                .putInt("last_sync_devices", resDevCount)
                .putInt("last_sync_rates", resRatesCount)
                .putInt("last_sync_card_templates", resTemplatesCount)
                .putInt("last_sync_card_batches", resBatchesCount)
                .putString("last_sync_net_name", resNetName)
                .putString("last_sync_org_name", resOrgName)
                .putBoolean("last_sync_has_profile", resProfObj != null)
                .putInt("last_sync_total_records", totalRecords)
                .apply()

            _syncMetadata.value = SyncMetadata(
                userEmail = userEmail,
                lastSyncedAt = now,
                totalDocuments = docsCount,
                totalJournalLines = linesCount,
                totalParties = partiesCount,
                totalPackages = pkgsCount,
                totalTreasuries = treasuriesCount,
                totalDevices = resDevCount,
                totalNetworkDevices = resDevCount,
                totalCurrencyRates = resRatesCount,
                totalCardTemplates = resTemplatesCount,
                totalCardBatches = resBatchesCount,
                networkName = resNetName,
                organizationName = resOrgName,
                hasNetworkProfile = resProfObj != null,
                isBalanced = true
            )

            val successMsg = "تمت استعادة $totalRecords سجلاً (القيود المحاسبية + قوالب الكروت والاستديو) من السحابة بنجاح 100%"
            _syncState.value = SyncState.Success(
                message = successMsg,
                lastSyncEpochMs = now,
                totalRecords = totalRecords
            )
            onProgress?.invoke("تم", 1.0f)
            logSync("استعادة من السحابة", userEmail, totalRecords, true, successMsg)
            AutoCloudBackupCoordinator.markSyncedFromPull(context, now)
            Result.success(successMsg)
        } catch (e: Exception) {
            Log.e("FirestoreSyncManager", "SyncPull error: ${e.message}", e)
            val err = if (e is IllegalArgumentException && e.message?.contains("عبارة مرور") == true) {
                e.message ?: "عبارة مرور خاطئة أو ملف تالف"
            } else {
                "فشل سحب البيانات من السحابة: ${e.localizedMessage ?: "تعذر الوصول إلى Firebase"}"
            }
            _syncState.value = SyncState.Error(err)
            logSync("استعادة من السحابة", userEmail, 0, false, err)
            Result.failure(Exception(err))
        } finally {
            isBackupInProgress.set(false)
        }
    }

    /**
     * Rollback to safety snapshot created before the last restore attempt.
     */
    suspend fun restorePreAttemptState(): Result<String> = withContext(Dispatchers.IO) {
        val path = lastPreRestoreSnapshotPath
        if (path.isNullOrBlank()) {
            val err = "لا توجد نقطة أمان سابقة متاحة للاستعادة"
            return@withContext Result.failure(IllegalStateException(err))
        }
        val file = java.io.File(path)
        if (!file.exists()) {
            val err = "ملف نقطة الأمان غير موجود: $path"
            return@withContext Result.failure(IllegalStateException(err))
        }
        try {
            val json = file.readText()
            val res = backupRestoreUseCase.restoreDatabaseFromJson(json)
            if (res.isSuccess) {
                _syncState.value = SyncState.Success("تمت استعادة حالة ما قبل المحاولة بنجاح", System.currentTimeMillis(), 0)
            }
            res
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Granular Push & Pull Methods for Network Devices ---

    suspend fun pushNetworkDevices(uid: String, userEmail: String): Result<Int> = withContext(Dispatchers.IO) {
        val safeUid = resolveEffectiveUid(uid, userEmail)
        if (safeUid.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرف المستخدم غير محدد، يرجى تسجيل الدخول أولاً"))
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext Result.failure(IllegalStateException("Firebase غير مهيأ"))
        try {
            val repo = effectiveNetworkRepository
            if (repo != null) {
                val syncRes = repo.syncDevicesToCloudWithAdapter(
                    adapter = adapter,
                    ownerUidOverride = safeUid
                )
                return@withContext if (syncRes.isSuccess) {
                    Result.success(repo.getAllDevices().size)
                } else {
                    Result.failure(syncRes.exceptionOrNull() ?: IllegalStateException("تعذر رفع أجهزة الشبكة"))
                }
            }

            val collectionPath = "users/$safeUid/network_devices"
            val docPath = "$collectionPath/devices_data"
            val collectionDocs = runCatching { adapter.listCollection(collectionPath) }.getOrDefault(emptyList())
            val perDeviceRemote = mutableListOf<NetworkDevice>()
            val perDeviceTombstones = LinkedHashMap<String, Long>()
            for ((docId, data) in collectionDocs) {
                if (docId == NetworkRepository.LEGACY_DEVICES_DOC_ID || docId == NetworkRepository.VAULT_META_DOC_ID) continue
                val delTs = ((data["deletedAtEpochMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
                val parsed = NetworkRepository.parseCloudDeviceMap(data, safeUid)
                if (delTs > 0L) {
                    val keyId = parsed?.id?.trim()?.takeIf { it.isNotBlank() } ?: docId
                    perDeviceTombstones[keyId] = maxOf(perDeviceTombstones[keyId] ?: 0L, delTs)
                    perDeviceTombstones[docId] = maxOf(perDeviceTombstones[docId] ?: 0L, delTs)
                }
                if (parsed != null && (delTs <= 0L || parsed.updatedAtEpochMs > delTs)) {
                    perDeviceRemote.add(parsed)
                }
            }

            val remoteDoc = runCatching { adapter.get(docPath) }.getOrNull()
            @Suppress("UNCHECKED_CAST")
            val remoteRawList = remoteDoc?.get("devices") as? List<Map<String, Any?>> ?: emptyList()
            val remoteTombstones = LinkedHashMap(NetworkRepository.parseTombstonesMap(remoteDoc?.get("deletedDeviceTombstones"))).apply {
                perDeviceTombstones.forEach { (k, ts) -> this[k] = maxOf(this[k] ?: 0L, ts) }
            }
            val legacyDevices = remoteRawList.mapNotNull { NetworkRepository.parseCloudDeviceMap(it, safeUid) }
            val remoteDevices = com.example.domain.network.DeviceBackupMerger.smartMerge(
                existing = perDeviceRemote,
                incoming = legacyDevices,
                replaceExisting = false,
                deletedTombstones = remoteTombstones
            ).mergedDevices

            val localDevices = effectiveDeviceDao?.getAllDevices() ?: emptyList()
            val devicesToUpload = NetworkRepository.buildNonShrinkingCloudUploadList(
                remoteDevices = remoteDevices,
                localDevices = localDevices,
                combinedTombstones = remoteTombstones
            )

            devicesToUpload.forEach { d ->
                val stableKey = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(d)
                val singleMap = NetworkRepository.serializeSingleDeviceForFirestore(d, safeUid)
                adapter.setIfNewerOrEqual(
                    path = "$collectionPath/$stableKey",
                    incomingMutationTs = d.updatedAtEpochMs,
                    data = singleMap,
                    merge = true
                )
            }

            if (devicesToUpload.size <= NetworkRepository.MAX_LEGACY_MIRROR_DEVICES) {
                val listMap = devicesToUpload.map { NetworkRepository.serializeSingleDeviceForFirestore(it, safeUid) }
                val payload = hashMapOf<String, Any>(
                    "devices" to listMap,
                    "deletedDeviceTombstones" to remoteTombstones,
                    "count" to devicesToUpload.size,
                    "schemaVersion" to 5,
                    "updatedAt" to System.currentTimeMillis()
                )
                adapter.set(docPath, payload, true)
            }
            Result.success(devicesToUpload.size)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pullNetworkDevices(uid: String, userEmail: String): Result<Int> = withContext(Dispatchers.IO) {
        val safeUid = resolveEffectiveUid(uid, userEmail)
        if (safeUid.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرف المستخدم غير محدد، يرجى تسجيل الدخول أولاً"))
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext Result.failure(IllegalStateException("Firebase غير مهيأ"))
        try {
            val repo = effectiveNetworkRepository
            if (repo != null) {
                return@withContext repo.pullDevicesFromCloudWithAdapter(
                    adapter = adapter,
                    ownerUidOverride = safeUid
                )
            }
            val collectionPath = "users/$safeUid/network_devices"
            val collectionDocs = runCatching { adapter.listCollection(collectionPath) }.getOrDefault(emptyList())
            val perDeviceRemote = mutableListOf<NetworkDevice>()
            val combinedTombstones = LinkedHashMap<String, Long>()
            for ((docId, data) in collectionDocs) {
                if (docId == NetworkRepository.LEGACY_DEVICES_DOC_ID || docId == NetworkRepository.VAULT_META_DOC_ID) continue
                val delTs = ((data["deletedAtEpochMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
                val parsed = NetworkRepository.parseCloudDeviceMap(data, safeUid)
                if (delTs > 0L) {
                    val keyId = parsed?.id?.trim()?.takeIf { it.isNotBlank() } ?: docId
                    combinedTombstones[keyId] = maxOf(combinedTombstones[keyId] ?: 0L, delTs)
                    combinedTombstones[docId] = maxOf(combinedTombstones[docId] ?: 0L, delTs)
                }
                if (parsed != null && (delTs <= 0L || parsed.updatedAtEpochMs > delTs)) {
                    perDeviceRemote.add(parsed)
                }
            }

            val doc = adapter.get("$collectionPath/${NetworkRepository.LEGACY_DEVICES_DOC_ID}")
            @Suppress("UNCHECKED_CAST")
            val list = doc?.get("devices") as? List<Map<String, Any?>> ?: emptyList()
            NetworkRepository.parseTombstonesMap(doc?.get("deletedDeviceTombstones")).forEach { (k, ts) ->
                combinedTombstones[k] = maxOf(combinedTombstones[k] ?: 0L, ts)
            }
            val legacyRestored = list.mapNotNull { NetworkRepository.parseCloudDeviceMap(it, safeUid) }
            val restored = com.example.domain.network.DeviceBackupMerger.smartMerge(
                existing = perDeviceRemote,
                incoming = legacyRestored,
                replaceExisting = false,
                deletedTombstones = combinedTombstones
            ).mergedDevices
            if (restored.isNotEmpty() || combinedTombstones.isNotEmpty()) {
                val existing = effectiveDeviceDao?.getAllDevices() ?: emptyList()
                val merged = com.example.domain.network.DeviceBackupMerger.smartMerge(
                    existing = existing,
                    incoming = restored,
                    replaceExisting = false,
                    deletedTombstones = combinedTombstones
                )
                effectiveDeviceDao?.insertAll(merged.mergedDevices)
            }
            Result.success(restored.size)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Granular Push & Pull Methods for Exchange Rates ---

    suspend fun pushExchangeRates(uid: String, userEmail: String): Result<Int> = withContext(Dispatchers.IO) {
        val safeUid = resolveEffectiveUid(uid, userEmail)
        if (safeUid.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرف المستخدم غير محدد، يرجى تسجيل الدخول أولاً"))
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext Result.failure(IllegalStateException("Firebase غير مهيأ"))
        try {
            val rates = db.currencyRateDao().getAllRatesSync()
            val listMap = rates.map { r ->
                mapOf(
                    "id" to r.id,
                    "currency" to r.currency,
                    "zone" to r.zone,
                    "rateMicros" to r.rateMicros,
                    "effectiveDateEpochDay" to r.effectiveDateEpochDay,
                    "createdAt" to r.createdAt,
                    "createdBy" to r.createdBy,
                    "reason" to r.reason
                )
            }
            val payload = hashMapOf(
                "rates" to listMap,
                "count" to rates.size,
                "updatedAt" to System.currentTimeMillis()
            )
            adapter.set("users/$safeUid/exchange_rates/rates_data", payload, true)
            Result.success(rates.size)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pullExchangeRates(uid: String, userEmail: String): Result<Int> = withContext(Dispatchers.IO) {
        val safeUid = resolveEffectiveUid(uid, userEmail)
        if (safeUid.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرف المستخدم غير محدد، يرجى تسجيل الدخول أولاً"))
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext Result.failure(IllegalStateException("Firebase غير مهيأ"))
        try {
            val doc = adapter.get("users/$safeUid/exchange_rates/rates_data")
            val list = doc?.get("rates") as? List<Map<String, Any?>> ?: emptyList()
            var insertedCount = 0
            if (list.isNotEmpty()) {
                db.withTransaction {
                    val sdb = db.openHelper.writableDatabase
                    val stmt = sdb.compileStatement("""
                        INSERT OR IGNORE INTO currency_rates 
                        (id, currency, zone, rateMicros, effectiveDateEpochDay, createdAt, createdBy, reason)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent())
                    try {
                        list.forEach { m ->
                            val rateMicros = (m["rateMicros"] as? Number)?.toLong() ?: 0L
                            val currency = m["currency"]?.toString()?.trim().orEmpty()
                            if (rateMicros <= 0L || currency.isBlank()) {
                                return@forEach
                            }
                            stmt.clearBindings()
                            stmt.bindString(1, m["id"]?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString())
                            stmt.bindString(2, currency)
                            stmt.bindString(3, m["zone"]?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "SANAA")
                            stmt.bindLong(4, rateMicros)
                            stmt.bindLong(5, (m["effectiveDateEpochDay"] as? Number)?.toLong() ?: com.example.core.time.AppClock.todayEpochDay())
                            stmt.bindLong(6, (m["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis())
                            stmt.bindString(7, m["createdBy"]?.toString() ?: "SYSTEM")
                            stmt.bindString(8, m["reason"]?.toString() ?: "")
                            if (stmt.executeInsert() != -1L) {
                                insertedCount++
                            }
                        }
                    } finally {
                        stmt.close()
                    }
                }
            }
            Result.success(insertedCount)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Granular Push & Pull Methods for Network Identity & Initial Configuration ---

    suspend fun pushNetworkIdentityAndConfig(uid: String, userEmail: String): Result<String> = withContext(Dispatchers.IO) {
        val safeUid = resolveEffectiveUid(uid, userEmail)
        if (safeUid.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرف المستخدم غير محدد، يرجى تسجيل الدخول أولاً"))
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext Result.failure(IllegalStateException("Firebase غير مهيأ"))
        try {
            val org = db.organizationDao().getOrganizationSync()
            val conf = effectiveNetworkRepository?.config?.value ?: NetworkRepository.getInstance(context).config.value
            val payload = hashMapOf<String, Any?>(
                "updatedAt" to System.currentTimeMillis(),
                "networkConfig" to mapOf(
                    "networkName" to conf.networkName,
                    "ownerName" to conf.ownerName,
                    "location" to conf.location,
                    "welcomeMessage" to conf.welcomeMessage,
                    "supportPhone" to conf.supportPhone,
                    "supportWhatsapp" to conf.supportWhatsapp,
                    "mainRouterModel" to conf.mainRouterModel,
                    "routerOsVersion" to conf.routerOsVersion,
                    "hotspotDomain" to conf.hotspotDomain,
                    "hotspotServerName" to conf.hotspotServerName,
                    "adminPort" to conf.adminPort,
                    "primaryDns" to conf.primaryDns,
                    "secondaryDns" to conf.secondaryDns,
                    "approvedSubnet" to conf.approvedSubnet,
                    "rateZone" to conf.rateZone.name,
                    "defaultUsdRateMicros" to conf.defaultUsdRateMicros,
                    "defaultSarRateMicros" to conf.defaultSarRateMicros,
                    "updatedAt" to conf.updatedAt
                )
            )
            if (org != null) {
                payload["organization"] = mapOf(
                    "id" to org.id,
                    "name" to org.name,
                    "taxNumber" to org.taxNumber,
                    "functionalCurrency" to org.functionalCurrency,
                    "fiscalYearStartMonth" to org.fiscalYearStartMonth,
                    "isInitialized" to org.isInitialized,
                    "primaryRateZone" to org.primaryRateZone,
                    "equityShareMode" to org.equityShareMode,
                    "createdAt" to org.createdAt
                )
            }
            adapter.set("users/$safeUid/config/network_identity", payload, true)
            Result.success("تم رفع هوية الشبكة وإعدادات المنشأة بنجاح")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pullNetworkIdentityAndConfig(uid: String, userEmail: String): Result<String> = withContext(Dispatchers.IO) {
        val safeUid = resolveEffectiveUid(uid, userEmail)
        if (safeUid.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرف المستخدم غير محدد، يرجى تسجيل الدخول أولاً"))
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext Result.failure(IllegalStateException("Firebase غير مهيأ"))
        try {
            val doc = adapter.get("users/$safeUid/config/network_identity")

            val netMap = doc?.get("networkConfig") as? Map<String, Any?>
            if (netMap != null) {
                val zoneStr = netMap["rateZone"]?.toString() ?: "SANAA"
                val restoredConfig = NetworkConfig(
                    networkName = netMap["networkName"]?.toString() ?: "",
                    ownerName = netMap["ownerName"]?.toString() ?: "",
                    location = netMap["location"]?.toString() ?: "",
                    welcomeMessage = netMap["welcomeMessage"]?.toString() ?: "",
                    supportPhone = netMap["supportPhone"]?.toString() ?: "",
                    supportWhatsapp = netMap["supportWhatsapp"]?.toString() ?: "",
                    mainRouterModel = netMap["mainRouterModel"]?.toString() ?: "",
                    routerOsVersion = netMap["routerOsVersion"]?.toString() ?: "",
                    hotspotDomain = netMap["hotspotDomain"]?.toString() ?: "",
                    hotspotServerName = netMap["hotspotServerName"]?.toString() ?: "",
                    adminPort = (netMap["adminPort"] as? Number)?.toInt() ?: 8728,
                    primaryDns = netMap["primaryDns"]?.toString() ?: "8.8.8.8",
                    secondaryDns = netMap["secondaryDns"]?.toString() ?: "1.1.1.1",
                    approvedSubnet = netMap["approvedSubnet"]?.toString() ?: "",
                    rateZone = runCatching { RateZone.valueOf(zoneStr) }.getOrDefault(RateZone.SANAA),
                    defaultUsdRateMicros = (netMap["defaultUsdRateMicros"] as? Number)?.toLong() ?: 535_000_000L,
                    defaultSarRateMicros = (netMap["defaultSarRateMicros"] as? Number)?.toLong() ?: 140_500_000L,
                    updatedAt = (netMap["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
                )
                effectiveNetworkRepository?.saveConfig(restoredConfig)
            }

            val orgMap = doc?.get("organization") as? Map<String, Any?>
            if (orgMap != null) {
                val orgEntity = OrganizationEntity(
                    id = orgMap["id"]?.toString() ?: "DEFAULT_ORG",
                    name = orgMap["name"]?.toString() ?: "",
                    taxNumber = orgMap["taxNumber"]?.toString() ?: "",
                    functionalCurrency = orgMap["functionalCurrency"]?.toString() ?: "YER",
                    fiscalYearStartMonth = (orgMap["fiscalYearStartMonth"] as? Number)?.toInt() ?: 1,
                    isInitialized = (orgMap["isInitialized"] as? Boolean) ?: true,
                    primaryRateZone = orgMap["primaryRateZone"]?.toString() ?: "SANAA",
                    equityShareMode = orgMap["equityShareMode"]?.toString() ?: "DERIVED_FROM_CAPITAL",
                    createdAt = (orgMap["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
                )
                db.organizationDao().insertOrganization(orgEntity)
            }
            Result.success("تمت استعادة هوية الشبكة وإعدادات المنشأة بنجاح")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }



    suspend fun pushNetworkDevices(userEmail: String): Result<Int> {
        val uid = resolveEffectiveUid("", userEmail)
        if (uid.isBlank()) return Result.failure(IllegalStateException("User is not signed in"))
        return pushNetworkDevices(uid, userEmail)
    }

    suspend fun pullNetworkDevices(userEmail: String): Result<Int> {
        val uid = resolveEffectiveUid("", userEmail)
        if (uid.isBlank()) return Result.failure(IllegalStateException("User is not signed in"))
        return pullNetworkDevices(uid, userEmail)
    }

    suspend fun pushExchangeRates(userEmail: String): Result<Int> {
        val uid = resolveEffectiveUid("", userEmail)
        if (uid.isBlank()) return Result.failure(IllegalStateException("User is not signed in"))
        return pushExchangeRates(uid, userEmail)
    }

    suspend fun pullExchangeRates(userEmail: String): Result<Int> {
        val uid = resolveEffectiveUid("", userEmail)
        if (uid.isBlank()) return Result.failure(IllegalStateException("User is not signed in"))
        return pullExchangeRates(uid, userEmail)
    }

    suspend fun pushNetworkIdentityAndConfig(userEmail: String): Result<String> {
        val uid = resolveEffectiveUid("", userEmail)
        if (uid.isBlank()) return Result.failure(IllegalStateException("User is not signed in"))
        return pushNetworkIdentityAndConfig(uid, userEmail)
    }

    suspend fun pullNetworkIdentityAndConfig(userEmail: String): Result<String> {
        val uid = resolveEffectiveUid("", userEmail)
        if (uid.isBlank()) return Result.failure(IllegalStateException("User is not signed in"))
        return pullNetworkIdentityAndConfig(uid, userEmail)
    }

    // --- SaaS Multi-Role Access Codes Cloud Sync (networks/{networkId}/access_codes/{code}) ---

    private fun sanitizeNetworkId(networkId: String): String {
        return networkId.trim().replace("/", "_").ifBlank { "DEFAULT_ORG" }
    }

    private fun sanitizeAccessCode(code: String): String {
        return code.trim().uppercase().replace("/", "_")
    }

    private fun resolveOwnerAuthUid(adapter: FirestoreAdapter, fallbackOwnerUid: String, safeNetId: String): String {
        return when {
            authUidProvider != null -> authUidProvider?.invoke()?.trim().orEmpty()
            adapter.isAuthRequired() -> adapter.currentAuthUid()?.trim().orEmpty()
            else -> fallbackOwnerUid.trim().ifBlank {
                runCatching {
                    if (FirebaseApp.getApps(context).isNotEmpty()) FirebaseAuth.getInstance().currentUser?.uid else null
                }.getOrNull()?.trim().orEmpty().ifBlank { safeNetId }
            }
        }
    }

    suspend fun syncAccessCodeToCloud(
        networkId: String,
        entry: com.example.data.auth.AccessCodeEntry
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.failure(IllegalStateException("خدمة Firebase غير مهيأة على هذا الجهاز"))
        }
        val rawNetId = sanitizeNetworkId(networkId.ifBlank { entry.networkId })
        val cleanCode = sanitizeAccessCode(entry.code)
        if (cleanCode.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("كود الدخول غير صالح"))
        }
        val callerAuthUid = resolveOwnerAuthUid(adapter, entry.ownerUid, rawNetId)
        if (callerAuthUid.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("سجّل دخولك بحساب Google أولاً لتفعيل الوكلاء سحابياً")
            )
        }
        val isAgentActingForOwner = entry.role == com.example.data.auth.AppUserRole.POS_MERCHANT &&
            entry.ownerUid.isNotBlank() &&
            entry.ownerUid != callerAuthUid &&
            !entry.ownerUid.contains("_at_", ignoreCase = true)
        val ownerUid = if (isAgentActingForOwner) entry.ownerUid.trim() else callerAuthUid
        val safeNetId = if (
            !isAgentActingForOwner &&
            callerAuthUid.isNotBlank() &&
            !callerAuthUid.startsWith("LOCAL_", ignoreCase = true) &&
            (rawNetId.isBlank() || rawNetId == "DEFAULT_ORG" || rawNetId.contains("_at_", ignoreCase = true))
        ) {
            callerAuthUid
        } else {
            rawNetId
        }

        val resolvedEntry = entry.copy(
            networkId = safeNetId,
            code = cleanCode,
            ownerUid = ownerUid,
            agentPinHash = entry.effectivePinHash
        )

        val failedPaths = mutableListOf<String>()
        var firstError: Exception? = null

        // 1. Direct index document: access_codes_index/{CODE} (with ownerUid & agentPinHash, WITHOUT plain agentPin)
        try {
            adapter.set("access_codes_index/$cleanCode", resolvedEntry.toPublicCloudMap(), true)
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "syncAccessCodeToCloud error at access_codes_index/$cleanCode: ${e.message}")
            failedPaths.add("access_codes_index/$cleanCode")
            if (firstError == null) firstError = e
        }

        // 2. Network-scoped document: networks/{safeNetId}/access_codes/{CODE} (full doc with ownerUid)
        try {
            adapter.set("networks/$safeNetId/access_codes/$cleanCode", resolvedEntry.toMap(), true)
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "syncAccessCodeToCloud error at networks/$safeNetId/access_codes/$cleanCode: ${e.message}")
            failedPaths.add("networks/$safeNetId/access_codes/$cleanCode")
            if (firstError == null) firstError = e
        }

        // 3. Global role directory: global_role_directory/{emailLowercase} (only when email is not blank, WITHOUT plain agentPin)
        val email = resolvedEntry.email.trim().lowercase()
        if (email.isNotBlank()) {
            val globalPayload = mapOf(
                "email" to email,
                "role" to resolvedEntry.role.name,
                "networkId" to safeNetId,
                "networkName" to resolvedEntry.networkName,
                "displayName" to (if (resolvedEntry.role == com.example.data.auth.AppUserRole.POS_MERCHANT) resolvedEntry.partyName else resolvedEntry.agentName),
                "agentName" to resolvedEntry.agentName,
                "partyName" to resolvedEntry.partyName,
                "agentId" to resolvedEntry.agentId,
                "partyId" to resolvedEntry.partyId,
                "code" to cleanCode,
                "inviteCode" to cleanCode,
                "agentPinHash" to resolvedEntry.effectivePinHash,
                "permissions" to resolvedEntry.permissions.toMap(),
                "isActive" to resolvedEntry.isActive,
                "ownerUid" to ownerUid,
                "updatedAtEpochMs" to System.currentTimeMillis()
            )
            try {
                adapter.set("global_role_directory/$email", globalPayload, true)
            } catch (e: Exception) {
                Log.w("FirestoreSyncManager", "syncAccessCodeToCloud error at global_role_directory/$email: ${e.message}")
                failedPaths.add("global_role_directory/$email")
                if (firstError == null) firstError = e
            }
        }

        if (failedPaths.isNotEmpty()) {
            val detail = firstError?.message?.let { " ($it)" }.orEmpty()
            return@withContext Result.failure(
                IllegalStateException("فشل تحديث المسارات السحابية [${failedPaths.joinToString(", ")}]$detail", firstError)
            )
        }

        Result.success(Unit)
    }

    suspend fun revokeAccessCodeInCloud(
        networkId: String,
        code: String,
        email: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.failure(IllegalStateException("خدمة Firebase غير مهيأة على هذا الجهاز"))
        }
        val safeNetId = sanitizeNetworkId(networkId)
        val cleanCode = sanitizeAccessCode(code)
        if (cleanCode.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("كود الدخول غير صالح"))
        }
        val ownerUid = resolveOwnerAuthUid(adapter, "", safeNetId)
        val now = System.currentTimeMillis()
        val failedPaths = mutableListOf<String>()
        var firstError: Exception? = null

        val indexRevokeMap = mutableMapOf<String, Any?>(
            "code" to cleanCode,
            "isActive" to false,
            "revokedAtEpochMs" to now
        )
        if (ownerUid.isNotBlank()) {
            indexRevokeMap["ownerUid"] = ownerUid
        }
        try {
            adapter.set("access_codes_index/$cleanCode", indexRevokeMap, true)
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "revokeAccessCodeInCloud error at access_codes_index/$cleanCode: ${e.message}")
            failedPaths.add("access_codes_index/$cleanCode")
            if (firstError == null) firstError = e
        }

        val netRevokeMap = mutableMapOf<String, Any?>(
            "code" to cleanCode,
            "isActive" to false,
            "revokedAtEpochMs" to now
        )
        if (ownerUid.isNotBlank()) {
            netRevokeMap["ownerUid"] = ownerUid
        }
        try {
            adapter.set("networks/$safeNetId/access_codes/$cleanCode", netRevokeMap, true)
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "revokeAccessCodeInCloud error at networks/$safeNetId/access_codes/$cleanCode: ${e.message}")
            failedPaths.add("networks/$safeNetId/access_codes/$cleanCode")
            if (firstError == null) firstError = e
        }

        val cleanEmail = email?.trim()?.lowercase()
        if (!cleanEmail.isNullOrBlank()) {
            val globalRevokeMap = mutableMapOf<String, Any?>(
                "email" to cleanEmail,
                "isActive" to false,
                "updatedAtEpochMs" to now
            )
            if (ownerUid.isNotBlank()) {
                globalRevokeMap["ownerUid"] = ownerUid
            }
            try {
                adapter.set("global_role_directory/$cleanEmail", globalRevokeMap, true)
            } catch (e: Exception) {
                Log.w("FirestoreSyncManager", "revokeAccessCodeInCloud error at global_role_directory/$cleanEmail: ${e.message}")
                failedPaths.add("global_role_directory/$cleanEmail")
                if (firstError == null) firstError = e
            }
        }

        if (failedPaths.isNotEmpty()) {
            val detail = firstError?.message?.let { " ($it)" }.orEmpty()
            return@withContext Result.failure(
                IllegalStateException("فشل إيقاف الكود في المسارات السحابية [${failedPaths.joinToString(", ")}]$detail", firstError)
            )
        }

        Result.success(Unit)
    }

    private fun <T> mapCloudErrorOrNotFound(result: CloudResult<*>): CloudResult<T> {
        return when (result) {
            is CloudResult.PermissionDenied -> CloudResult.PermissionDenied
            is CloudResult.Offline -> CloudResult.Offline
            is CloudResult.Failure -> CloudResult.Failure(result.message)
            else -> CloudResult.NotFound
        }
    }

    suspend fun fetchAccessCodeResultFromCloud(
        networkId: String,
        code: String
    ): CloudResult<com.example.data.auth.AccessCodeEntry> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext CloudResult.Offline
        val safeNetId = sanitizeNetworkId(networkId)
        val normalizedPos = com.example.data.auth.AccessCodeEntry.normalizePosCodeInput(code)
        val cleanCode = sanitizeAccessCode(normalizedPos.ifBlank { code })
        if (cleanCode.isBlank()) return@withContext CloudResult.NotFound

        // 1. Direct get on access_codes_index/{CODE}
        val indexResult = adapter.getResult("access_codes_index/$cleanCode")
        if (indexResult is CloudResult.Found) {
            val entry = com.example.data.auth.AccessCodeEntry.fromMap(indexResult.value)
            if (entry != null) return@withContext CloudResult.Found(entry)
        }

        // 2. If networkId is known and != "DEFAULT_ORG", direct get on networks/{net}/access_codes/{CODE}
        if (safeNetId.isNotBlank() && safeNetId != "DEFAULT_ORG") {
            val netResult = adapter.getResult("networks/$safeNetId/access_codes/$cleanCode")
            if (netResult is CloudResult.Found) {
                val entry = com.example.data.auth.AccessCodeEntry.fromMap(netResult.value)
                if (entry != null) return@withContext CloudResult.Found(entry)
            }
            val chosen = if (indexResult !is CloudResult.NotFound) indexResult else netResult
            return@withContext mapCloudErrorOrNotFound(chosen)
        }

        mapCloudErrorOrNotFound(indexResult)
    }

    suspend fun fetchAccessCodeFromCloud(
        networkId: String,
        code: String
    ): com.example.data.auth.AccessCodeEntry? = withContext(Dispatchers.IO) {
        (fetchAccessCodeResultFromCloud(networkId, code) as? CloudResult.Found)?.value
    }

    suspend fun pullAllAccessCodes(
        networkId: String
    ): List<com.example.data.auth.AccessCodeEntry> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext emptyList()
        val safeNetId = sanitizeNetworkId(networkId)
        try {
            val docs = adapter.listCollection("networks/$safeNetId/access_codes")
            docs.mapNotNull { (_, map) ->
                com.example.data.auth.AccessCodeEntry.fromMap(map)
            }.sortedByDescending { it.createdAtEpochMs }
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "pullAllAccessCodes error: ${e.message}")
            emptyList()
        }
    }

    // --- Phase 2: Mutual Invoice & Receipt Verification Sync (networks/{networkId}/parties/{partyId}/verifications/{documentId}) ---

    private fun sanitizePathSegment(segment: String, defaultVal: String = "UNKNOWN"): String {
        return segment.trim().replace("/", "_").ifBlank { defaultVal }
    }

    private fun saveLocalVerificationFallback(record: com.example.data.auth.DocumentVerificationRecord) {
        try {
            val raw = prefs.getString("local_verifications_fallback_json", null)
            val obj = if (!raw.isNullOrBlank()) runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject() else JSONObject()
            obj.put(record.documentId, record.toJson())
            prefs.edit().putString("local_verifications_fallback_json", obj.toString()).apply()
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "saveLocalVerificationFallback error: ${e.message}")
        }
    }

    fun getLocalVerificationFallback(documentId: String): com.example.data.auth.DocumentVerificationRecord? {
        return try {
            val raw = prefs.getString("local_verifications_fallback_json", null) ?: return null
            val obj = JSONObject(raw)
            com.example.data.auth.DocumentVerificationRecord.fromJson(obj.optJSONObject(documentId.trim()))
        } catch (e: Exception) {
            null
        }
    }

    fun getAllLocalVerificationsFallback(partyId: String? = null): List<com.example.data.auth.DocumentVerificationRecord> {
        return try {
            val raw = prefs.getString("local_verifications_fallback_json", null) ?: return emptyList()
            val obj = JSONObject(raw)
            val result = mutableListOf<com.example.data.auth.DocumentVerificationRecord>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val rec = com.example.data.auth.DocumentVerificationRecord.fromJson(obj.optJSONObject(key))
                if (rec != null && (partyId.isNullOrBlank() || rec.partyId == partyId)) {
                    result.add(rec)
                }
            }
            result.sortedByDescending { it.verifiedAtEpochMs }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Syncs a POS document verification status under `networks/{networkId}/parties/{partyId}/verifications/{documentId}`
     * with automatic local storage fallback so it works seamlessly both offline and online.
     */
    suspend fun syncDocumentVerificationToCloud(
        networkId: String,
        partyId: String,
        record: com.example.data.auth.DocumentVerificationRecord
    ): Result<com.example.data.auth.DocumentVerificationRecord> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId.ifBlank { record.networkId })
        val safePartyId = sanitizePathSegment(partyId.ifBlank { record.partyId }, "UNKNOWN_PARTY")
        val safeDocId = sanitizePathSegment(record.documentId, "")
        if (safeDocId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("معرف المستند غير صالح"))
        }

        val normalized = record.copy(
            documentId = safeDocId,
            partyId = safePartyId,
            networkId = safeNetId
        )
        // Always persist to local fallback immediately for 100% offline reliability
        saveLocalVerificationFallback(normalized)

        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.success(normalized)
        }
        try {
            val path = "networks/$safeNetId/parties/$safePartyId/verifications/$safeDocId"
            adapter.set(path, normalized.toMap(), true)
            Result.success(normalized)
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "syncDocumentVerificationToCloud offline fallback used: ${e.message}")
            Result.success(normalized)
        }
    }

    /**
     * Fetches a single document verification status from `networks/{networkId}/parties/{partyId}/verifications/{documentId}`
     * with local fallback when offline.
     */
    suspend fun fetchDocumentVerificationFromCloud(
        networkId: String,
        partyId: String,
        documentId: String
    ): com.example.data.auth.DocumentVerificationRecord? = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        val safePartyId = sanitizePathSegment(partyId, "UNKNOWN_PARTY")
        val safeDocId = sanitizePathSegment(documentId, "")
        if (safeDocId.isBlank()) return@withContext null

        val adapter = effectiveAdapter
        if (adapter.isAvailable()) {
            try {
                val path = "networks/$safeNetId/parties/$safePartyId/verifications/$safeDocId"
                val map = adapter.get(path)
                val remote = com.example.data.auth.DocumentVerificationRecord.fromMap(map)
                if (remote != null) {
                    saveLocalVerificationFallback(remote)
                    return@withContext remote
                }
            } catch (e: Exception) {
                Log.w("FirestoreSyncManager", "fetchDocumentVerificationFromCloud error: ${e.message}")
            }
        }
        getLocalVerificationFallback(safeDocId)
    }

    /**
     * Pulls all document verifications for a party from `networks/{networkId}/parties/{partyId}/verifications`,
     * merging with local offline fallback records.
     */
    suspend fun pullPartyDocumentVerifications(
        networkId: String,
        partyId: String
    ): List<com.example.data.auth.DocumentVerificationRecord> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        val safePartyId = sanitizePathSegment(partyId, "UNKNOWN_PARTY")
        val mergedByDocId = getAllLocalVerificationsFallback(safePartyId)
            .associateBy { it.documentId }
            .toMutableMap()

        val adapter = effectiveAdapter
        if (adapter.isAvailable()) {
            try {
                val docs = adapter.listCollection("networks/$safeNetId/parties/$safePartyId/verifications")
                docs.forEach { (_, map) ->
                    val remote = com.example.data.auth.DocumentVerificationRecord.fromMap(map)
                    if (remote != null) {
                        val existing = mergedByDocId[remote.documentId]
                        if (existing == null || remote.verifiedAtEpochMs >= existing.verifiedAtEpochMs) {
                            mergedByDocId[remote.documentId] = remote
                            saveLocalVerificationFallback(remote)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("FirestoreSyncManager", "pullPartyDocumentVerifications error: ${e.message}")
            }
        }
        mergedByDocId.values.sortedByDescending { it.verifiedAtEpochMs }
    }

    // --- Phase 3: POS Restock Orders & Support Tickets Sync (networks/{networkId}/pos_orders/{orderId} & networks/{networkId}/pos_tickets/{ticketId}) ---

    private fun saveLocalOrderFallback(order: com.example.data.auth.PosRestockOrder) {
        try {
            val raw = prefs.getString("local_pos_orders_fallback_json", null)
            val obj = if (!raw.isNullOrBlank()) runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject() else JSONObject()
            obj.put(order.orderId, order.toJson())
            prefs.edit().putString("local_pos_orders_fallback_json", obj.toString()).apply()
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "saveLocalOrderFallback error: ${e.message}")
        }
    }

    fun getAllLocalOrdersFallback(partyId: String? = null): List<com.example.data.auth.PosRestockOrder> {
        return try {
            val raw = prefs.getString("local_pos_orders_fallback_json", null) ?: return emptyList()
            val obj = JSONObject(raw)
            val result = mutableListOf<com.example.data.auth.PosRestockOrder>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val order = com.example.data.auth.PosRestockOrder.fromJson(obj.optJSONObject(key))
                if (order != null && (partyId.isNullOrBlank() || order.partyId == partyId)) {
                    result.add(order)
                }
            }
            result.sortedByDescending { it.createdAtEpochMs }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Syncs a [com.example.data.auth.PosRestockOrder] under `networks/{networkId}/pos_orders/{orderId}`
     * with full local storage fallback.
     */
    suspend fun syncPosRestockOrderToCloud(
        networkId: String,
        order: com.example.data.auth.PosRestockOrder
    ): Result<com.example.data.auth.PosRestockOrder> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId.ifBlank { order.networkId })
        val safeOrderId = sanitizePathSegment(order.orderId, "")
        if (safeOrderId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("معرف الطلب غير صالح"))
        }

        val normalized = order.copy(orderId = safeOrderId, networkId = safeNetId)
        saveLocalOrderFallback(normalized)

        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.success(normalized)
        }
        try {
            val path = "networks/$safeNetId/pos_orders/$safeOrderId"
            adapter.set(path, normalized.toMap(), true)
            Result.success(normalized)
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "syncPosRestockOrderToCloud offline fallback used: ${e.message}")
            Result.success(normalized)
        }
    }

    /**
     * Pulls all [com.example.data.auth.PosRestockOrder] items from `networks/{networkId}/pos_orders`,
     * merging with local fallback storage. Optionally filters by [partyId].
     */
    suspend fun pullPosRestockOrders(
        networkId: String,
        partyId: String? = null,
        role: com.example.data.auth.AppUserRole? = activeRoleProvider?.invoke(),
        agentIds: Set<String> = activeAgentIdProvider?.invoke()?.let { setOf(it) } ?: emptySet(),
        currentUid: String? = authUidProvider?.invoke()
    ): List<com.example.data.auth.PosRestockOrder> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        val effectiveRole = role ?: com.example.data.auth.AppUserRole.NETWORK_OWNER
        val cleanAgentIds = agentIds.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val primaryAgentId = cleanAgentIds.firstOrNull().orEmpty()
        val cleanUid = currentUid?.trim().orEmpty()

        val mergedById = getAllLocalOrdersFallback(partyId)
            .filter { order ->
                order.isVisibleToRole(
                    role = effectiveRole,
                    currentAgentIds = cleanAgentIds,
                    currentUid = cleanUid,
                    boundPartyId = partyId
                )
            }
            .associateBy { it.orderId }
            .toMutableMap()

        val adapter = effectiveAdapter
        if (adapter.isAvailable()) {
            try {
                val remoteMaps: List<Map<String, Any?>> = when {
                    effectiveRole == com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT -> {
                        val byAgent = if (primaryAgentId.isNotBlank()) {
                            adapter.queryCollection("networks/$safeNetId/pos_orders", "assignedAgentId", primaryAgentId)
                        } else emptyList()
                        val byTargetUid = if (cleanUid.isNotBlank()) {
                            adapter.queryCollection("networks/$safeNetId/pos_orders", "targetRecipientUid", cleanUid)
                        } else emptyList()
                        val bySenderUid = if (cleanUid.isNotBlank()) {
                            adapter.queryCollection("networks/$safeNetId/pos_orders", "senderUid", cleanUid)
                        } else emptyList()
                        val bySenderAgent = if (primaryAgentId.isNotBlank()) {
                            adapter.queryCollection("networks/$safeNetId/pos_orders", "senderAgentId", primaryAgentId)
                        } else emptyList()
                        byAgent + byTargetUid + bySenderUid + bySenderAgent
                    }
                    !partyId.isNullOrBlank() -> {
                        adapter.queryCollection("networks/$safeNetId/pos_orders", "partyId", partyId.trim())
                    }
                    else -> {
                        adapter.listCollection("networks/$safeNetId/pos_orders").map { it.second }
                    }
                }
                remoteMaps.forEach { map ->
                    val remote = com.example.data.auth.PosRestockOrder.fromMap(map)
                    if (remote != null &&
                        (partyId.isNullOrBlank() || remote.partyId == partyId) &&
                        remote.isVisibleToRole(
                            role = effectiveRole,
                            currentAgentIds = cleanAgentIds,
                            currentUid = cleanUid,
                            boundPartyId = partyId
                        )
                    ) {
                        val existing = mergedById[remote.orderId]
                        if (existing == null) {
                            mergedById[remote.orderId] = remote
                            saveLocalOrderFallback(remote)
                        } else {
                            val merged = existing.mergeWith(remote)
                            if (remote.updatedAtEpochMs >= existing.updatedAtEpochMs ||
                                merged.effectiveMessages().size != existing.effectiveMessages().size
                            ) {
                                mergedById[remote.orderId] = merged
                                saveLocalOrderFallback(merged)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("FirestoreSyncManager", "pullPosRestockOrders error: ${e.message}")
            }
        }
        mergedById.values.sortedByDescending { it.createdAtEpochMs }
    }

    private fun saveLocalTicketFallback(ticket: com.example.data.auth.PosSupportTicket) {
        try {
            val raw = prefs.getString("local_pos_tickets_fallback_json", null)
            val obj = if (!raw.isNullOrBlank()) runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject() else JSONObject()
            obj.put(ticket.ticketId, ticket.toJson())
            prefs.edit().putString("local_pos_tickets_fallback_json", obj.toString()).apply()
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "saveLocalTicketFallback error: ${e.message}")
        }
    }

    fun getAllLocalTicketsFallback(partyId: String? = null): List<com.example.data.auth.PosSupportTicket> {
        return try {
            val raw = prefs.getString("local_pos_tickets_fallback_json", null) ?: return emptyList()
            val obj = JSONObject(raw)
            val result = mutableListOf<com.example.data.auth.PosSupportTicket>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val ticket = com.example.data.auth.PosSupportTicket.fromJson(obj.optJSONObject(key))
                if (ticket != null && (partyId.isNullOrBlank() || ticket.partyId == partyId)) {
                    result.add(ticket)
                }
            }
            result.sortedByDescending { it.createdAtEpochMs }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Syncs a [com.example.data.auth.PosSupportTicket] under `networks/{networkId}/pos_tickets/{ticketId}`
     * with full local storage fallback.
     */
    suspend fun syncPosSupportTicketToCloud(
        networkId: String,
        ticket: com.example.data.auth.PosSupportTicket
    ): Result<com.example.data.auth.PosSupportTicket> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId.ifBlank { ticket.networkId })
        val safeTicketId = sanitizePathSegment(ticket.ticketId, "")
        if (safeTicketId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("معرف البلاغ غير صالح"))
        }

        val normalized = ticket.copy(ticketId = safeTicketId, networkId = safeNetId)
        saveLocalTicketFallback(normalized)

        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.success(normalized)
        }
        try {
            val path = "networks/$safeNetId/pos_tickets/$safeTicketId"
            adapter.set(path, normalized.toMap(), true)
            Result.success(normalized)
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "syncPosSupportTicketToCloud offline fallback used: ${e.message}")
            Result.success(normalized)
        }
    }

    /**
     * Pulls all [com.example.data.auth.PosSupportTicket] items from `networks/{networkId}/pos_tickets`,
     * merging with local fallback storage. Optionally filters by [partyId].
     */
    suspend fun pullPosSupportTickets(
        networkId: String,
        partyId: String? = null,
        role: com.example.data.auth.AppUserRole? = activeRoleProvider?.invoke(),
        agentIds: Set<String> = activeAgentIdProvider?.invoke()?.let { setOf(it) } ?: emptySet(),
        currentUid: String? = authUidProvider?.invoke()
    ): List<com.example.data.auth.PosSupportTicket> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        val effectiveRole = role ?: com.example.data.auth.AppUserRole.NETWORK_OWNER
        val cleanAgentIds = agentIds.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val primaryAgentId = cleanAgentIds.firstOrNull().orEmpty()
        val cleanUid = currentUid?.trim().orEmpty()

        val mergedById = getAllLocalTicketsFallback(partyId)
            .filter { ticket ->
                ticket.isVisibleToRole(
                    role = effectiveRole,
                    currentAgentIds = cleanAgentIds,
                    currentUid = cleanUid,
                    boundPartyId = partyId
                )
            }
            .associateBy { it.ticketId }
            .toMutableMap()

        val adapter = effectiveAdapter
        if (adapter.isAvailable()) {
            try {
                val remoteMaps: List<Map<String, Any?>> = when {
                    effectiveRole == com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT -> {
                        val byAgent = if (primaryAgentId.isNotBlank()) {
                            adapter.queryCollection("networks/$safeNetId/pos_tickets", "assignedAgentId", primaryAgentId)
                        } else emptyList()
                        val byTargetUid = if (cleanUid.isNotBlank()) {
                            adapter.queryCollection("networks/$safeNetId/pos_tickets", "targetRecipientUid", cleanUid)
                        } else emptyList()
                        val bySenderUid = if (cleanUid.isNotBlank()) {
                            adapter.queryCollection("networks/$safeNetId/pos_tickets", "senderUid", cleanUid)
                        } else emptyList()
                        val bySenderAgent = if (primaryAgentId.isNotBlank()) {
                            adapter.queryCollection("networks/$safeNetId/pos_tickets", "senderAgentId", primaryAgentId)
                        } else emptyList()
                        byAgent + byTargetUid + bySenderUid + bySenderAgent
                    }
                    !partyId.isNullOrBlank() -> {
                        adapter.queryCollection("networks/$safeNetId/pos_tickets", "partyId", partyId.trim())
                    }
                    else -> {
                        adapter.listCollection("networks/$safeNetId/pos_tickets").map { it.second }
                    }
                }
                remoteMaps.forEach { map ->
                    val remote = com.example.data.auth.PosSupportTicket.fromMap(map)
                    if (remote != null &&
                        (partyId.isNullOrBlank() || remote.partyId == partyId) &&
                        remote.isVisibleToRole(
                            role = effectiveRole,
                            currentAgentIds = cleanAgentIds,
                            currentUid = cleanUid,
                            boundPartyId = partyId
                        )
                    ) {
                        val existing = mergedById[remote.ticketId]
                        val remoteTs = remote.resolvedAtEpochMs ?: remote.createdAtEpochMs
                        val existingTs = existing?.let { it.resolvedAtEpochMs ?: it.createdAtEpochMs } ?: 0L
                        if (existing == null || remoteTs >= existingTs || remote.adminReply != null) {
                            mergedById[remote.ticketId] = remote
                            saveLocalTicketFallback(remote)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("FirestoreSyncManager", "pullPosSupportTickets error: ${e.message}")
            }
        }
        mergedById.values.sortedByDescending { it.createdAtEpochMs }
    }

    // --- Cloud Email Identity Binding & New-Device Recovery (users_by_email/{sanitizedEmail}) ---

    private fun saveLocalEmailIdentityFallback(binding: com.example.data.auth.CloudUserIdentityBinding) {
        try {
            val raw = prefs.getString("local_users_by_email_fallback_json", null)
            val obj = if (!raw.isNullOrBlank()) runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject() else JSONObject()
            obj.put(binding.sanitizedEmail, binding.toJson())
            prefs.edit().putString("local_users_by_email_fallback_json", obj.toString()).apply()
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "saveLocalEmailIdentityFallback error: ${e.message}")
        }
    }

    fun getLocalEmailIdentityFallback(email: String): com.example.data.auth.CloudUserIdentityBinding? {
        return try {
            val key = com.example.data.auth.CloudUserIdentityBinding.sanitizeEmailKey(email)
            if (key.isBlank()) return null
            val raw = prefs.getString("local_users_by_email_fallback_json", null) ?: return null
            val obj = JSONObject(raw)
            com.example.data.auth.CloudUserIdentityBinding.fromJson(obj.optJSONObject(key))
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Stores or updates the user's cloud identity mapping in Firestore under `users_by_email/{sanitizedEmail}`
     * containing `email`, `role`, `networkId`, `agentCode` / `posCode`, `partyId`, `displayName`, and `updatedAt`,
     * with full local fallback.
     */
    suspend fun bindUserEmailIdentityToCloud(
        binding: com.example.data.auth.CloudUserIdentityBinding
    ): Result<com.example.data.auth.CloudUserIdentityBinding> = withContext(Dispatchers.IO) {
        val cleanEmail = binding.email.trim().lowercase()
        val safeKey = com.example.data.auth.CloudUserIdentityBinding.sanitizeEmailKey(cleanEmail)
        if (cleanEmail.isBlank() || safeKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("البريد الإلكتروني غير صالح للربط السحابي"))
        }

        val adapter = effectiveAdapter
        val resolvedAuthUid = if (binding.role == com.example.data.auth.AppUserRole.NETWORK_OWNER) {
            resolveOwnerAuthUid(adapter, binding.uid, "")
                .takeIf { it.isNotBlank() && !it.startsWith("LOCAL_", ignoreCase = true) && !it.equals("OWNER_LOCAL", ignoreCase = true) }
                .orEmpty()
        } else ""
        val sanitizedNetId = sanitizeNetworkId(binding.networkId)
        val effectiveNetId = if (
            binding.role == com.example.data.auth.AppUserRole.NETWORK_OWNER &&
            resolvedAuthUid.isNotBlank() &&
            (sanitizedNetId == "DEFAULT_ORG" || sanitizedNetId.equals(safeKey, ignoreCase = true))
        ) {
            resolvedAuthUid
        } else {
            sanitizedNetId
        }
        val effectiveUid = if (
            binding.role == com.example.data.auth.AppUserRole.NETWORK_OWNER &&
            resolvedAuthUid.isNotBlank() &&
            (binding.uid.isBlank() || binding.uid.equals(safeKey, ignoreCase = true))
        ) {
            resolvedAuthUid
        } else {
            binding.uid
        }

        val normalized = binding.copy(
            email = cleanEmail,
            uid = effectiveUid,
            networkId = effectiveNetId,
            updatedAt = binding.updatedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
        )
        saveLocalEmailIdentityFallback(normalized)
        lastCloudBindWarning = null

        if (!adapter.isAvailable()) {
            lastCloudBindWarning = "خدمة السحابة غير متاحة حالياً، تم الحفظ محلياً فقط"
            Log.w("FirestoreSyncManager", "bindUserEmailIdentityToCloud: adapter unavailable, kept local fallback only")
            return@withContext Result.failure(IllegalStateException(lastCloudBindWarning))
        }
        try {
            val existingGlobal = adapter.get("global_role_directory/$cleanEmail")
            if (existingGlobal != null && normalized.role != com.example.data.auth.AppUserRole.NETWORK_OWNER) {
                val safeUpdate = mapOf(
                    "uid" to normalized.uid,
                    "displayName" to normalized.displayName,
                    "updatedAtEpochMs" to normalized.updatedAt
                )
                adapter.set("global_role_directory/$cleanEmail", safeUpdate, true)
            } else if (normalized.role != com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT) {
                val ownerUid = if (normalized.role == com.example.data.auth.AppUserRole.NETWORK_OWNER) {
                    resolvedAuthUid.ifBlank { resolveOwnerAuthUid(adapter, normalized.uid, normalized.networkId) }
                } else {
                    resolveOwnerAuthUid(adapter, normalized.uid, normalized.networkId)
                }
                val globalPayload = mapOf(
                    "email" to cleanEmail,
                    "role" to normalized.role.name,
                    "networkId" to normalized.networkId,
                    "networkName" to normalized.networkName,
                    "displayName" to normalized.displayName,
                    "agentId" to normalized.agentId,
                    "partyId" to normalized.partyId,
                    "inviteCode" to (normalized.agentCode ?: normalized.posCode ?: ""),
                    "permissions" to normalized.permissions.toMap(),
                    "isActive" to true,
                    "updatedAtEpochMs" to normalized.updatedAt,
                    "uid" to normalized.uid,
                    "ownerUid" to ownerUid
                )
                adapter.set("global_role_directory/$cleanEmail", globalPayload, true)
            }

            val path = "users_by_email/$safeKey"
            val existingUserByEmail = adapter.get(path)
            val userPayload: Map<String, Any?> = if (existingUserByEmail != null && normalized.role != com.example.data.auth.AppUserRole.NETWORK_OWNER) {
                mapOf(
                    "uid" to normalized.uid,
                    "displayName" to normalized.displayName,
                    "updatedAt" to normalized.updatedAt,
                    "sanitizedEmail" to safeKey
                )
            } else {
                normalized.toMap()
            }
            adapter.set(path, userPayload, true)

            Result.success(normalized)
        } catch (e: Exception) {
            lastCloudBindWarning = e.message ?: "تعذر حفظ ربط البريد سحابياً"
            Log.w("FirestoreSyncManager", "bindUserEmailIdentityToCloud cloud write failed (local fallback kept): ${e.message}")
            Result.failure(e)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseCloudIdentityMap(
        cleanEmail: String,
        map: Map<String, Any?>?
    ): com.example.data.auth.CloudUserIdentityBinding? {
        if (map == null || !map.containsKey("networkId")) return null
        val rawRole = map["role"] as? String
        val inviteCodeStr = (map["inviteCode"] as? String ?: map["code"] as? String ?: map["agentCode"] as? String ?: map["posCode"] as? String).orEmpty()
        val role = when {
            !rawRole.isNullOrBlank() -> com.example.data.auth.AppUserRole.fromNameOrDefault(rawRole)
            inviteCodeStr.startsWith("POS", ignoreCase = true) -> com.example.data.auth.AppUserRole.POS_MERCHANT
            else -> com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT
        }
        val isActive = map["isActive"] as? Boolean ?: true
        if (!isActive) {
            Log.w("FirestoreSyncManager", "fetchUserEmailIdentityFromCloud: Account is inactive.")
        }
        return com.example.data.auth.CloudUserIdentityBinding(
            email = map["email"] as? String ?: cleanEmail,
            role = role,
            networkId = map["networkId"] as? String ?: "DEFAULT_ORG",
            networkName = map["networkName"] as? String ?: "",
            agentCode = if (role == com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT) inviteCodeStr else null,
            posCode = if (role == com.example.data.auth.AppUserRole.POS_MERCHANT) inviteCodeStr else null,
            partyId = map["partyId"] as? String,
            partyName = map["partyName"] as? String ?: map["displayName"] as? String,
            agentId = map["agentId"] as? String,
            agentName = map["agentName"] as? String ?: map["displayName"] as? String,
            permissions = com.example.data.auth.AgentPermissions.fromMap(map["permissions"] as? Map<String, Any?>),
            displayName = map["displayName"] as? String ?: "",
            uid = map["uid"] as? String ?: "",
            updatedAt = (map["updatedAtEpochMs"] as? Number)?.toLong() ?: (map["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            isActive = isActive
        )
    }

    suspend fun fetchUserEmailIdentityResultFromCloud(
        email: String
    ): CloudResult<com.example.data.auth.CloudUserIdentityBinding> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val safeKey = com.example.data.auth.CloudUserIdentityBinding.sanitizeEmailKey(cleanEmail)
        if (cleanEmail.isBlank() || safeKey.isBlank()) return@withContext CloudResult.NotFound

        val local = getLocalEmailIdentityFallback(cleanEmail)
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext if (local != null) CloudResult.Found(local) else CloudResult.Offline
        }

        val activeAuthUid = resolveOwnerAuthUid(adapter, "", "")
        if (adapter.isAuthRequired() && activeAuthUid.isBlank()) {
            return@withContext CloudResult.Failure(
                "لا توجد جلسة FirebaseAuth نشطة. يرجى تسجيل الدخول بحساب Google الرسمي أولاً [$CLOUD_AUTH_BUILD_VERSION]"
            )
        }

        // 1. Direct get on global_role_directory/{email} from SERVER (authoritative over local cache)
        val globalResult = adapter.getResult("global_role_directory/$cleanEmail")
        if (globalResult is CloudResult.Found) {
            val remote = parseCloudIdentityMap(cleanEmail, globalResult.value)?.let { parsed ->
                if (parsed.uid.isBlank() && activeAuthUid.isNotBlank()) parsed.copy(uid = activeAuthUid) else parsed
            }
            if (remote != null) {
                saveLocalEmailIdentityFallback(remote)
                return@withContext CloudResult.Found(remote)
            }
        }

        // 2. Direct get on users_by_email/{key} from SERVER (authoritative over local cache)
        val userByEmailResult = adapter.getResult("users_by_email/$safeKey")
        if (userByEmailResult is CloudResult.Found) {
            val remote = parseCloudIdentityMap(cleanEmail, userByEmailResult.value)?.let { parsed ->
                if (parsed.uid.isBlank() && activeAuthUid.isNotBlank()) parsed.copy(uid = activeAuthUid) else parsed
            }
            if (remote != null) {
                saveLocalEmailIdentityFallback(remote)
                return@withContext CloudResult.Found(remote)
            }
        }

        if (local != null && (globalResult is CloudResult.Offline || userByEmailResult is CloudResult.Offline)) {
            return@withContext CloudResult.Found(local)
        }

        val chosen = if (globalResult !is CloudResult.NotFound) globalResult else userByEmailResult
        mapCloudErrorOrNotFound(chosen)
    }

    /**
     * Queries `global_role_directory/{cleanEmail}` in Firestore (with local fallback) to automatically
     * recover a returning Owner, Distributor Agent, or POS Merchant's role, networkId, and bound code on a new device.
     */
    suspend fun fetchUserEmailIdentityFromCloud(
        email: String
    ): com.example.data.auth.CloudUserIdentityBinding? = withContext(Dispatchers.IO) {
        (fetchUserEmailIdentityResultFromCloud(email) as? CloudResult.Found)?.value
    }

    private fun logSync(
        action: String,
        email: String,
        records: Int,
        isSuccess: Boolean,
        summary: String
    ) {
        val item = SyncLogItem(
            id = UUID.randomUUID().toString(),
            timestamp = System.currentTimeMillis(),
            action = action,
            userEmail = email,
            recordsCount = records,
            isSuccess = isSuccess,
            summary = summary
        )
        val updated = listOf(item) + _syncHistory.value.take(19)
        _syncHistory.value = updated
    }

    // =========================================================================
    // SMART HIERARCHICAL VOUCHER WALLET (ONLINE-FIRST FIRESTORE ENGINE)
    // Collections: `wallet_vouchers` & `voucher_transfers`
    // =========================================================================

    private val _walletVouchersFlow = MutableStateFlow<List<com.example.data.wallet.WalletVoucher>>(emptyList())
    val walletVouchersFlow: StateFlow<List<com.example.data.wallet.WalletVoucher>> = _walletVouchersFlow.asStateFlow()

    private val _voucherTransfersFlow = MutableStateFlow<List<com.example.data.wallet.VoucherTransferRecord>>(emptyList())
    val voucherTransfersFlow: StateFlow<List<com.example.data.wallet.VoucherTransferRecord>> = _voucherTransfersFlow.asStateFlow()

    private val _networkPackagesFlow = MutableStateFlow<List<com.example.data.local.entity.CardPackageEntity>>(emptyList())
    val networkPackagesFlow: StateFlow<List<com.example.data.local.entity.CardPackageEntity>> = _networkPackagesFlow.asStateFlow()

    /**
     * Syncs a single [CardPackageEntity] definition to `networks/{networkId}/packages/{packageId}`
     * so Field Agents & POS Merchants automatically see the network's approved packages.
     */
    suspend fun syncCardPackageToCloud(
        networkId: String,
        pkg: com.example.data.local.entity.CardPackageEntity
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        val safePkgId = sanitizePathSegment(pkg.id, "")
        if (safePkgId.isBlank()) return@withContext Result.failure(IllegalArgumentException("معرف الباقة غير صالح"))
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext Result.success(Unit)
        return@withContext try {
            val payload = mapOf(
                "id" to safePkgId,
                "networkId" to safeNetId,
                "name" to pkg.name,
                "durationOrQuota" to pkg.durationOrQuota,
                "wholesalePriceMinor" to pkg.wholesalePriceMinor,
                "retailPriceMinor" to pkg.retailPriceMinor,
                "isActive" to pkg.isActive,
                "updatedAtEpochMs" to System.currentTimeMillis()
            )
            adapter.set("networks/$safeNetId/packages/$safePkgId", payload, true)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "syncCardPackageToCloud warning: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Syncs all local [CardPackageEntity] definitions for the Network Owner to `networks/{networkId}/packages`.
     */
    suspend fun syncAllCardPackagesToCloud(
        networkId: String,
        packages: List<com.example.data.local.entity.CardPackageEntity>
    ) = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        packages.forEach { pkg ->
            syncCardPackageToCloud(safeNetId, pkg)
        }
    }

    /**
     * Pulls the approved card package definitions from `networks/{networkId}/packages`
     * for Field Agents and POS Merchants, caches them in [networkPackagesFlow],
     * and upserts them into local Room `card_packages` (definitions only, never Owner vault stock).
     */
    suspend fun pullNetworkCardPackages(
        networkId: String
    ): List<com.example.data.local.entity.CardPackageEntity> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext _networkPackagesFlow.value
        return@withContext try {
            val docs = adapter.listCollection("networks/$safeNetId/packages")
            val parsed = docs.mapNotNull { (docId, map) ->
                val name = map["name"]?.toString()?.trim().orEmpty()
                if (name.isBlank()) return@mapNotNull null
                val id = map["id"]?.toString()?.trim().orEmpty().ifBlank { docId }
                val wholesaleMinor = (map["wholesalePriceMinor"] as? Number)?.toLong() ?: 0L
                val retailMinor = (map["retailPriceMinor"] as? Number)?.toLong() ?: wholesaleMinor
                com.example.data.local.entity.CardPackageEntity(
                    id = id,
                    name = name,
                    durationOrQuota = map["durationOrQuota"]?.toString()?.trim().orEmpty(),
                    wholesalePriceMinor = wholesaleMinor,
                    retailPriceMinor = retailMinor,
                    isActive = (map["isActive"] as? Boolean) ?: true
                )
            }
            if (parsed.isNotEmpty()) {
                _networkPackagesFlow.value = parsed
                parsed.forEach { pkg ->
                    runCatching { db.cardPackageDao().insertPackage(pkg) }
                }
            }
            parsed
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "pullNetworkCardPackages error: ${e.message}")
            _networkPackagesFlow.value
        }
    }

    private var vouchersListenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
    private var transfersListenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
    private var transfersFromListenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
    private var transfersIssuedListenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
    private var listeningWalletScopeKey: String? = null
    private val agentTransfersToCache = java.util.concurrent.ConcurrentHashMap<String, com.example.data.wallet.VoucherTransferRecord>()
    private val agentTransfersFromCache = java.util.concurrent.ConcurrentHashMap<String, com.example.data.wallet.VoucherTransferRecord>()
    private val agentTransfersIssuedCache = java.util.concurrent.ConcurrentHashMap<String, com.example.data.wallet.VoucherTransferRecord>()

    /**
     * Attaches real-time Firestore `SnapshotListener`s on `wallet_vouchers` and `voucher_transfers`
     * strictly scoped to [networkId] and the active user role (`NETWORK_OWNER`, `DISTRIBUTOR_AGENT`, or `POS_MERCHANT`).
     */
    fun attachWalletRealtimeListeners(
        networkId: String,
        role: com.example.data.auth.AppUserRole = activeRoleProvider?.invoke() ?: com.example.data.auth.AppUserRole.NETWORK_OWNER,
        agentIds: Set<String> = activeAgentIdProvider?.invoke()?.let { setOf(it) } ?: emptySet(),
        currentUid: String? = authUidProvider?.invoke(),
        boundPartyId: String? = null
    ) {
        val safeNetId = sanitizeNetworkId(networkId)
        val cleanAgentIds = agentIds.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val primaryAgentId = cleanAgentIds.firstOrNull().orEmpty()
        val cleanUid = currentUid?.trim().orEmpty()
        val cleanBoundPartyId = boundPartyId?.trim().orEmpty()
        val scopeKey = "$safeNetId|${role.name}|$primaryAgentId|$cleanUid|$cleanBoundPartyId"

        if (firestoreAdapter != null) {
            // In test/adapter mode, no real Firebase ListenerRegistration is needed
            return
        }
        val fs = firestore ?: return
        if (listeningWalletScopeKey == scopeKey && vouchersListenerRegistration != null) {
            return
        }
        detachWalletRealtimeListeners()
        if (role == com.example.data.auth.AppUserRole.POS_MERCHANT && cleanBoundPartyId.isBlank()) {
            // Avoid attaching unscoped POS queries that would fail Firestore security rules
            return
        }
        listeningWalletScopeKey = scopeKey

        fun publishMergedAgentTransfers() {
            val combined = (agentTransfersToCache.values + agentTransfersFromCache.values + agentTransfersIssuedCache.values)
                .filter { it.networkId == safeNetId }
                .filter { it.isVisibleToRole(role, cleanAgentIds, cleanUid) }
                .distinctBy { it.transferId }
                .sortedByDescending { it.createdAt }
            _voucherTransfersFlow.value = combined
        }

        try {
            val vouchersQuery = if (role == com.example.data.auth.AppUserRole.POS_MERCHANT && cleanBoundPartyId.isNotBlank()) {
                // Firestore "rules are not filters": POS queries MUST explicitly constrain partyId to pass security rules
                fs.collection("wallet_vouchers")
                    .whereEqualTo("networkId", safeNetId)
                    .whereEqualTo("partyId", cleanBoundPartyId)
            } else {
                fs.collection("wallet_vouchers")
                    .whereEqualTo("networkId", safeNetId)
            }
            vouchersListenerRegistration = vouchersQuery
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w("FirestoreSyncManager", "wallet_vouchers SnapshotListener error: ${error.message}")
                        return@addSnapshotListener
                    }
                    if (snapshot != null) {
                        val list = snapshot.documents.mapNotNull { doc ->
                            com.example.data.wallet.WalletVoucher.fromMap(doc.data)
                        }.sortedByDescending { it.createdAt }
                        _walletVouchersFlow.value = list
                    }
                }

            if (role == com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT && primaryAgentId.isNotBlank()) {
                // Scoped Firestore queries for Agent: MUST include networkId to satisfy firestore.rules static planner
                transfersListenerRegistration = fs.collection("voucher_transfers")
                    .whereEqualTo("networkId", safeNetId)
                    .whereEqualTo("toHolderId", primaryAgentId)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.w("FirestoreSyncManager", "voucher_transfers (toHolderId) listener error: ${error.message}")
                            return@addSnapshotListener
                        }
                        if (snapshot != null) {
                            agentTransfersToCache.clear()
                            snapshot.documents.mapNotNull { com.example.data.wallet.VoucherTransferRecord.fromMap(it.data) }
                                .forEach { agentTransfersToCache[it.transferId] = it }
                            publishMergedAgentTransfers()
                        }
                    }

                transfersFromListenerRegistration = fs.collection("voucher_transfers")
                    .whereEqualTo("networkId", safeNetId)
                    .whereEqualTo("fromHolderId", primaryAgentId)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.w("FirestoreSyncManager", "voucher_transfers (fromHolderId) listener error: ${error.message}")
                            return@addSnapshotListener
                        }
                        if (snapshot != null) {
                            agentTransfersFromCache.clear()
                            snapshot.documents.mapNotNull { com.example.data.wallet.VoucherTransferRecord.fromMap(it.data) }
                                .forEach { agentTransfersFromCache[it.transferId] = it }
                            publishMergedAgentTransfers()
                        }
                    }

                if (cleanUid.isNotBlank()) {
                    transfersIssuedListenerRegistration = fs.collection("voucher_transfers")
                        .whereEqualTo("networkId", safeNetId)
                        .whereEqualTo("issuedByUid", cleanUid)
                        .addSnapshotListener { snapshot, error ->
                            if (error != null) {
                                Log.w("FirestoreSyncManager", "voucher_transfers (issuedByUid) listener error: ${error.message}")
                                return@addSnapshotListener
                            }
                            if (snapshot != null) {
                                agentTransfersIssuedCache.clear()
                                snapshot.documents.mapNotNull { com.example.data.wallet.VoucherTransferRecord.fromMap(it.data) }
                                    .forEach { agentTransfersIssuedCache[it.transferId] = it }
                                publishMergedAgentTransfers()
                            }
                        }
                }
            } else if (role == com.example.data.auth.AppUserRole.POS_MERCHANT && cleanBoundPartyId.isNotBlank()) {
                transfersListenerRegistration = fs.collection("voucher_transfers")
                    .whereEqualTo("networkId", safeNetId)
                    .whereEqualTo("partyId", cleanBoundPartyId)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.w("FirestoreSyncManager", "voucher_transfers (POS partyId) listener error: ${error.message}")
                            return@addSnapshotListener
                        }
                        if (snapshot != null) {
                            val list = snapshot.documents.mapNotNull { doc ->
                                com.example.data.wallet.VoucherTransferRecord.fromMap(doc.data)
                            }.sortedByDescending { it.createdAt }
                            _voucherTransfersFlow.value = list
                        }
                    }
            } else {
                transfersListenerRegistration = fs.collection("voucher_transfers")
                    .whereEqualTo("networkId", safeNetId)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.w("FirestoreSyncManager", "voucher_transfers SnapshotListener error: ${error.message}")
                            return@addSnapshotListener
                        }
                        if (snapshot != null) {
                            val list = snapshot.documents.mapNotNull { doc ->
                                com.example.data.wallet.VoucherTransferRecord.fromMap(doc.data)
                            }
                                .filter { it.isVisibleToRole(role, cleanAgentIds, cleanUid) }
                                .sortedByDescending { it.createdAt }
                            _voucherTransfersFlow.value = list
                        }
                    }
            }
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "attachWalletRealtimeListeners failed: ${e.message}")
        }
    }

    fun detachWalletRealtimeListeners() {
        runCatching { vouchersListenerRegistration?.remove() }
        runCatching { transfersListenerRegistration?.remove() }
        runCatching { transfersFromListenerRegistration?.remove() }
        runCatching { transfersIssuedListenerRegistration?.remove() }
        vouchersListenerRegistration = null
        transfersListenerRegistration = null
        transfersFromListenerRegistration = null
        transfersIssuedListenerRegistration = null
        listeningWalletScopeKey = null
        agentTransfersToCache.clear()
        agentTransfersFromCache.clear()
        agentTransfersIssuedCache.clear()
    }

    var lastWalletSaveQueuedOffline: Boolean = false
        private set

    private val pendingVouchersQueueFile: java.io.File
        get() = java.io.File(context.filesDir, "pending_wallet_vouchers_queue.json")

    private val pendingTransfersQueueFile: java.io.File
        get() = java.io.File(context.filesDir, "pending_voucher_transfers_queue.json")

    private fun readPendingQueuedVouchers(): List<com.example.data.wallet.WalletVoucher> {
        return runCatching {
            val file = pendingVouchersQueueFile
            if (!file.exists()) return emptyList()
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val map = mutableMapOf<String, Any?>()
                    obj.keys().forEach { key ->
                        map[key] = if (obj.isNull(key)) null else obj.get(key)
                    }
                    com.example.data.wallet.WalletVoucher.fromMap(map)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writePendingQueuedVouchers(list: List<com.example.data.wallet.WalletVoucher>) {
        runCatching {
            val file = pendingVouchersQueueFile
            if (list.isEmpty()) {
                if (file.exists()) file.delete()
                return
            }
            val arr = JSONArray()
            list.forEach { v ->
                val obj = JSONObject()
                v.toMap().forEach { (k, value) -> obj.put(k, value ?: JSONObject.NULL) }
                arr.put(obj)
            }
            file.writeText(arr.toString())
        }
    }

    private fun readPendingQueuedTransfers(): List<com.example.data.wallet.VoucherTransferRecord> {
        return runCatching {
            val file = pendingTransfersQueueFile
            if (!file.exists()) return emptyList()
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val map = mutableMapOf<String, Any?>()
                    obj.keys().forEach { key ->
                        map[key] = if (obj.isNull(key)) null else obj.get(key)
                    }
                    com.example.data.wallet.VoucherTransferRecord.fromMap(map)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writePendingQueuedTransfers(list: List<com.example.data.wallet.VoucherTransferRecord>) {
        runCatching {
            val file = pendingTransfersQueueFile
            if (list.isEmpty()) {
                if (file.exists()) file.delete()
                return
            }
            val arr = JSONArray()
            list.forEach { t ->
                val obj = JSONObject()
                t.toMap().forEach { (k, value) -> obj.put(k, value ?: JSONObject.NULL) }
                arr.put(obj)
            }
            file.writeText(arr.toString())
        }
    }

    fun getPendingQueuedWalletVouchersCount(): Int = readPendingQueuedVouchers().size

    private fun enqueuePendingWalletVouchers(
        vouchers: List<com.example.data.wallet.WalletVoucher>,
        transferRecord: com.example.data.wallet.VoucherTransferRecord?
    ) {
        val mergedVouchers = (vouchers + readPendingQueuedVouchers()).distinctBy { it.id }
        writePendingQueuedVouchers(mergedVouchers)
        if (transferRecord != null) {
            val mergedTransfers = (listOf(transferRecord) + readPendingQueuedTransfers()).distinctBy { it.transferId }
            writePendingQueuedTransfers(mergedTransfers)
        }
    }

    /**
     * Flushes any locally queued digital wallet vouchers & transfers that failed to upload due to
     * temporary offline state after MikroTik router injection.
     */
    suspend fun flushPendingWalletVouchersQueue(): Int = withContext(Dispatchers.IO) {
        val queuedVouchers = readPendingQueuedVouchers()
        val queuedTransfers = readPendingQueuedTransfers()
        if (queuedVouchers.isEmpty() && queuedTransfers.isEmpty()) return@withContext 0

        try {
            if (firestoreAdapter != null) {
                if (!firestoreAdapter.isAvailable()) return@withContext 0
                queuedVouchers.forEach { v ->
                    firestoreAdapter.set("wallet_vouchers/${v.id}", v.toMap(), false)
                }
                queuedTransfers.forEach { t ->
                    firestoreAdapter.set("voucher_transfers/${t.transferId}", t.toMap(), false)
                }
                writePendingQueuedVouchers(emptyList())
                writePendingQueuedTransfers(emptyList())
                return@withContext queuedVouchers.size
            }

            val fs = firestore ?: return@withContext 0
            queuedVouchers.chunked(400).forEach { chunk ->
                val batch = fs.batch()
                chunk.forEach { voucher ->
                    val docRef = fs.collection("wallet_vouchers").document(voucher.id)
                    batch.set(docRef, voucher.toMap())
                }
                batch.commit().await()
            }
            queuedTransfers.chunked(400).forEach { chunk ->
                val batch = fs.batch()
                chunk.forEach { transfer ->
                    val docRef = fs.collection("voucher_transfers").document(transfer.transferId)
                    batch.set(docRef, transfer.toMap())
                }
                batch.commit().await()
            }
            writePendingQueuedVouchers(emptyList())
            writePendingQueuedTransfers(emptyList())
            queuedVouchers.size
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "flushPendingWalletVouchersQueue deferred (still offline): ${e.message}")
            0
        }
    }

    /**
     * Force-fetches all `wallet_vouchers` and role-scoped `voucher_transfers` for [networkId] directly from the server.
     */
    suspend fun refreshWalletVouchersFromCloud(
        networkId: String,
        role: com.example.data.auth.AppUserRole = activeRoleProvider?.invoke() ?: com.example.data.auth.AppUserRole.NETWORK_OWNER,
        agentIds: Set<String> = activeAgentIdProvider?.invoke()?.let { setOf(it) } ?: emptySet(),
        currentUid: String? = authUidProvider?.invoke(),
        boundPartyId: String? = null
    ): Result<List<com.example.data.wallet.WalletVoucher>> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        val cleanAgentIds = agentIds.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val primaryAgentId = cleanAgentIds.firstOrNull().orEmpty()
        val cleanUid = currentUid?.trim().orEmpty()
        val cleanBoundPartyId = boundPartyId?.trim().orEmpty()
        try {
            if (role == com.example.data.auth.AppUserRole.POS_MERCHANT && cleanBoundPartyId.isBlank()) {
                _walletVouchersFlow.value = emptyList()
                _voucherTransfersFlow.value = emptyList()
                return@withContext Result.success(emptyList())
            }
            // Attempt to flush any locally queued offline vouchers first
            flushPendingWalletVouchersQueue()
            val pendingLocalVouchers = readPendingQueuedVouchers().filter {
                it.networkId == safeNetId && (
                    role != com.example.data.auth.AppUserRole.POS_MERCHANT ||
                        it.partyId == cleanBoundPartyId || it.holderId == cleanBoundPartyId
                    )
            }
            val pendingLocalTransfers = readPendingQueuedTransfers()
                .filter {
                    it.networkId == safeNetId && (
                        if (role == com.example.data.auth.AppUserRole.POS_MERCHANT) {
                            it.partyId == cleanBoundPartyId || it.toHolderId == cleanBoundPartyId
                        } else {
                            it.isVisibleToRole(role, cleanAgentIds, cleanUid)
                        }
                        )
                }

            if (firestoreAdapter != null) {
                if (!firestoreAdapter.isAvailable() && pendingLocalVouchers.isNotEmpty()) {
                    val mergedOffline = (pendingLocalVouchers + _walletVouchersFlow.value)
                        .distinctBy { it.id }
                        .sortedByDescending { it.createdAt }
                    _walletVouchersFlow.value = mergedOffline
                    if (pendingLocalTransfers.isNotEmpty()) {
                        _voucherTransfersFlow.value = (pendingLocalTransfers + _voucherTransfersFlow.value)
                            .filter { it.isVisibleToRole(role, cleanAgentIds, cleanUid) }
                            .distinctBy { it.transferId }
                            .sortedByDescending { it.createdAt }
                    }
                    return@withContext Result.success(mergedOffline)
                }
                val rawVoucherMaps: List<Map<String, Any?>> =
                    if (role == com.example.data.auth.AppUserRole.POS_MERCHANT && cleanBoundPartyId.isNotBlank()) {
                        val byParty = firestoreAdapter.queryCollection("wallet_vouchers", "partyId", cleanBoundPartyId)
                        val byHolder = runCatching {
                            firestoreAdapter.queryCollection("wallet_vouchers", "holderId", cleanBoundPartyId)
                        }.getOrDefault(emptyList())
                        byParty + byHolder
                    } else {
                        firestoreAdapter.listCollection("wallet_vouchers").map { it.second }
                    }
                val vouchers = (pendingLocalVouchers + rawVoucherMaps.mapNotNull { map ->
                    com.example.data.wallet.WalletVoucher.fromMap(map)
                }.filter { v ->
                    v.networkId == safeNetId && (
                        role != com.example.data.auth.AppUserRole.POS_MERCHANT ||
                            v.partyId == cleanBoundPartyId || v.holderId == cleanBoundPartyId
                        )
                }).distinctBy { it.id }.sortedByDescending { it.createdAt }
                _walletVouchersFlow.value = vouchers

                val rawTransferMaps: List<Map<String, Any?>> =
                    if (role == com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT && primaryAgentId.isNotBlank()) {
                        val toMaps = firestoreAdapter.queryCollection("voucher_transfers", "toHolderId", primaryAgentId)
                        val fromMaps = firestoreAdapter.queryCollection("voucher_transfers", "fromHolderId", primaryAgentId)
                        val issuedMaps = if (cleanUid.isNotBlank()) {
                            firestoreAdapter.queryCollection("voucher_transfers", "issuedByUid", cleanUid)
                        } else emptyList()
                        toMaps + fromMaps + issuedMaps
                    } else if (role == com.example.data.auth.AppUserRole.POS_MERCHANT && cleanBoundPartyId.isNotBlank()) {
                        firestoreAdapter.queryCollection("voucher_transfers", "partyId", cleanBoundPartyId)
                    } else {
                        firestoreAdapter.listCollection("voucher_transfers").map { it.second }
                    }
                val transfers = (pendingLocalTransfers + rawTransferMaps.mapNotNull { map ->
                    com.example.data.wallet.VoucherTransferRecord.fromMap(map)
                }.filter {
                    it.networkId == safeNetId && (
                        if (role == com.example.data.auth.AppUserRole.POS_MERCHANT) {
                            it.partyId == cleanBoundPartyId || it.toHolderId == cleanBoundPartyId
                        } else {
                            it.isVisibleToRole(role, cleanAgentIds, cleanUid)
                        }
                        )
                })
                    .distinctBy { it.transferId }
                    .sortedByDescending { it.createdAt }
                _voucherTransfersFlow.value = transfers
                return@withContext Result.success(vouchers)
            }

            val fs = firestore ?: return@withContext Result.failure(
                IllegalStateException("لا يتوفر اتصال بخدمة Firebase السحابية حالياً")
            )
            val baseVoucherQuery = if (role == com.example.data.auth.AppUserRole.POS_MERCHANT && cleanBoundPartyId.isNotBlank()) {
                // Scoped equality query for POS merchant — required by Firestore security rules
                fs.collection("wallet_vouchers")
                    .whereEqualTo("networkId", safeNetId)
                    .whereEqualTo("partyId", cleanBoundPartyId)
            } else {
                fs.collection("wallet_vouchers")
                    .whereEqualTo("networkId", safeNetId)
            }
            val snap = try {
                baseVoucherQuery
                    .get(com.google.firebase.firestore.Source.SERVER)
                    .await()
            } catch (e: FirebaseFirestoreException) {
                if (e.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
                    baseVoucherQuery
                        .get(com.google.firebase.firestore.Source.DEFAULT)
                        .await()
                } else {
                    throw e
                }
            }
            val primaryVouchers = snap.documents.mapNotNull { doc ->
                com.example.data.wallet.WalletVoucher.fromMap(doc.data)
            }
            // Fallback for legacy POS vouchers written with holderId == partyId without partyId field
            val fallbackPosVouchers = if (role == com.example.data.auth.AppUserRole.POS_MERCHANT &&
                cleanBoundPartyId.isNotBlank() &&
                primaryVouchers.isEmpty()
            ) {
                runCatching {
                    fs.collection("wallet_vouchers")
                        .whereEqualTo("networkId", safeNetId)
                        .whereEqualTo("holderId", cleanBoundPartyId)
                        .get(com.google.firebase.firestore.Source.SERVER)
                        .await()
                        .documents.mapNotNull { doc -> com.example.data.wallet.WalletVoucher.fromMap(doc.data) }
                }.getOrDefault(emptyList())
            } else emptyList()

            val vouchers = (pendingLocalVouchers + primaryVouchers + fallbackPosVouchers)
                .distinctBy { it.id }
                .sortedByDescending { it.createdAt }
            _walletVouchersFlow.value = vouchers

            val cloudTransfers: List<com.example.data.wallet.VoucherTransferRecord> =
                if (role == com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT && primaryAgentId.isNotBlank()) {
                    val toSnap = runCatching {
                        fs.collection("voucher_transfers")
                            .whereEqualTo("toHolderId", primaryAgentId)
                            .get(com.google.firebase.firestore.Source.SERVER)
                            .await()
                    }.getOrNull()
                    val fromSnap = runCatching {
                        fs.collection("voucher_transfers")
                            .whereEqualTo("fromHolderId", primaryAgentId)
                            .get(com.google.firebase.firestore.Source.SERVER)
                            .await()
                    }.getOrNull()
                    val issuedSnap = if (cleanUid.isNotBlank()) {
                        runCatching {
                            fs.collection("voucher_transfers")
                                .whereEqualTo("issuedByUid", cleanUid)
                                .get(com.google.firebase.firestore.Source.SERVER)
                                .await()
                        }.getOrNull()
                    } else null
                    val combinedDocs = (toSnap?.documents.orEmpty() + fromSnap?.documents.orEmpty() + issuedSnap?.documents.orEmpty())
                    combinedDocs.mapNotNull { doc ->
                        com.example.data.wallet.VoucherTransferRecord.fromMap(doc.data)
                    }.filter { it.networkId == safeNetId && it.isVisibleToRole(role, cleanAgentIds, cleanUid) }
                } else if (role == com.example.data.auth.AppUserRole.POS_MERCHANT && cleanBoundPartyId.isNotBlank()) {
                    val posTransfersSnap = runCatching {
                        fs.collection("voucher_transfers")
                            .whereEqualTo("networkId", safeNetId)
                            .whereEqualTo("partyId", cleanBoundPartyId)
                            .get(com.google.firebase.firestore.Source.SERVER)
                            .await()
                    }.getOrNull()
                    posTransfersSnap?.documents?.mapNotNull { doc ->
                        com.example.data.wallet.VoucherTransferRecord.fromMap(doc.data)
                    }.orEmpty()
                } else {
                    val transfersSnap = runCatching {
                        fs.collection("voucher_transfers")
                            .whereEqualTo("networkId", safeNetId)
                            .get(com.google.firebase.firestore.Source.SERVER)
                            .await()
                    }.getOrNull()
                    transfersSnap?.documents?.mapNotNull { doc ->
                        com.example.data.wallet.VoucherTransferRecord.fromMap(doc.data)
                    }.orEmpty().filter { it.isVisibleToRole(role, cleanAgentIds, cleanUid) }
                }

            _voucherTransfersFlow.value = (pendingLocalTransfers + cloudTransfers)
                .distinctBy { it.transferId }
                .sortedByDescending { it.createdAt }

            Result.success(vouchers)
        } catch (e: Exception) {
            Log.e("FirestoreSyncManager", "refreshWalletVouchersFromCloud error: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Wizard Step 2: Inspects raw pasted or file-uploaded voucher lines against the cloud database (`wallet_vouchers`)
     * and categorizes them into Ready, Existing in Cloud, Duplicate in Input, and Invalid.
     */
    suspend fun inspectVoucherCandidatesInCloud(
        networkId: String,
        rawText: String,
        profileName: String,
        packageId: String,
        unitPrice: Long
    ): Result<com.example.data.wallet.VoucherInspectionReport> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        try {
            val refreshRes = refreshWalletVouchersFromCloud(safeNetId)
            val existingCodes: Set<String> = if (refreshRes.isSuccess) {
                refreshRes.getOrThrow().map { it.code.trim() }.toSet()
            } else {
                _walletVouchersFlow.value.filter { it.networkId == safeNetId }.map { it.code.trim() }.toSet()
            }

            val report = com.example.data.wallet.SmartVoucherParser.inspectRawInput(
                rawText = rawText,
                profileName = profileName,
                packageId = packageId,
                unitPrice = unitPrice,
                existingCloudCodes = existingCodes
            )
            Result.success(report)
        } catch (e: Exception) {
            Log.e("FirestoreSyncManager", "inspectVoucherCandidatesInCloud error: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Saves all ready vouchers in batch (`Firestore WriteBatch`) to `wallet_vouchers`
     * under the specified recipient (`ADMIN` vault, `AGENT` wallet, or `POS` wallet).
     * When [enqueueOnOfflineFailure] is true (e.g. after MikroTik router injection succeeded),
     * any cloud connectivity failure automatically persists the vouchers in the local retry queue
     * so injected cards are never lost.
     */
    suspend fun saveWalletVouchersBatchToCloud(
        networkId: String,
        candidates: List<com.example.data.wallet.ParsedVoucherCandidate>,
        profileName: String,
        packageId: String,
        unitPrice: Long,
        holderId: String = "ADMIN",
        holderName: String = "خزينة المالك",
        holderRole: com.example.data.wallet.WalletHolderRole = com.example.data.wallet.WalletHolderRole.ADMIN,
        partyId: String? = null,
        transferRecord: com.example.data.wallet.VoucherTransferRecord? = null,
        enqueueOnOfflineFailure: Boolean = false
    ): Result<Int> = withContext(Dispatchers.IO) {
        lastWalletSaveQueuedOffline = false
        if (candidates.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("لا توجد كروت جاهزة للحفظ"))
        }
        val safeNetId = sanitizeNetworkId(networkId)
        val cleanPartyId = partyId?.trim()?.takeIf { it.isNotBlank() }
        val cleanHolderId = if (holderRole == com.example.data.wallet.WalletHolderRole.POS && cleanPartyId != null) {
            cleanPartyId
        } else {
            holderId.trim().ifBlank { cleanPartyId ?: "ADMIN" }
        }
        val cleanHolderName = holderName.trim().ifBlank { "خزينة المالك" }
        val now = System.currentTimeMillis()
        val vouchersToSave = candidates.map { item ->
            val docId = com.example.data.wallet.WalletVoucher.buildDocumentId(safeNetId, item.code)
            com.example.data.wallet.WalletVoucher(
                id = docId,
                code = item.code.trim(),
                password = item.password.trim(),
                packageId = packageId,
                profileName = profileName.trim().ifBlank { "فئة $unitPrice" },
                price = unitPrice,
                priceMinor = unitPrice * 100L,
                networkId = safeNetId,
                holderId = cleanHolderId,
                holderName = cleanHolderName,
                holderRole = holderRole,
                partyId = cleanPartyId ?: transferRecord?.partyId?.trim()?.takeIf { it.isNotBlank() },
                status = com.example.data.wallet.WalletVoucherStatus.AVAILABLE,
                createdAt = now
            )
        }

        try {
            flushPendingWalletVouchersQueue()

            if (firestoreAdapter != null) {
                if (!firestoreAdapter.isAvailable()) {
                    throw IllegalStateException("لا يتوفر اتصال بالإنترنت حالياً لرفع الكروت إلى السحابة")
                }
                vouchersToSave.forEach { voucher ->
                    firestoreAdapter.set("wallet_vouchers/${voucher.id}", voucher.toMap(), false)
                }
                if (transferRecord != null) {
                    firestoreAdapter.set("voucher_transfers/${transferRecord.transferId}", transferRecord.toMap(), false)
                }
                refreshWalletVouchersFromCloud(safeNetId)
                return@withContext Result.success(vouchersToSave.size)
            }

            val fs = firestore ?: throw IllegalStateException(
                "خدمة Firebase السحابية غير متصلة. تأكد من الاتصال بالإنترنت."
            )

            // Firestore WriteBatch supports up to 500 operations per batch
            vouchersToSave.chunked(400).forEachIndexed { idx, chunk ->
                val batch = fs.batch()
                chunk.forEach { voucher ->
                    val docRef = fs.collection("wallet_vouchers").document(voucher.id)
                    batch.set(docRef, voucher.toMap())
                }
                if (idx == 0 && transferRecord != null) {
                    val transferRef = fs.collection("voucher_transfers").document(transferRecord.transferId)
                    batch.set(transferRef, transferRecord.toMap())
                }
                batch.commit().await()
            }

            // Update local flow immediately
            val merged = (vouchersToSave + _walletVouchersFlow.value)
                .distinctBy { it.id }
                .sortedByDescending { it.createdAt }
            _walletVouchersFlow.value = merged
            if (transferRecord != null) {
                _voucherTransfersFlow.value = (listOf(transferRecord) + _voucherTransfersFlow.value)
                    .distinctBy { it.transferId }
            }
            logSync(
                action = "تغذية محفظة الكروت",
                email = cleanHolderId,
                records = vouchersToSave.size,
                isSuccess = true,
                summary = "حفظ ${vouchersToSave.size} كرت (${profileName}) في محفظة ($cleanHolderName)"
            )
            Result.success(vouchersToSave.size)
        } catch (e: Exception) {
            if (enqueueOnOfflineFailure) {
                Log.w("FirestoreSyncManager", "Cloud save offline after router injection; queueing ${vouchersToSave.size} vouchers locally: ${e.message}")
                enqueuePendingWalletVouchers(vouchersToSave, transferRecord)
                lastWalletSaveQueuedOffline = true
                _walletVouchersFlow.value = (vouchersToSave + _walletVouchersFlow.value)
                    .distinctBy { it.id }
                    .sortedByDescending { it.createdAt }
                if (transferRecord != null) {
                    _voucherTransfersFlow.value = (listOf(transferRecord) + _voucherTransfersFlow.value)
                        .distinctBy { it.transferId }
                }
                return@withContext Result.success(vouchersToSave.size)
            }
            Log.e("FirestoreSyncManager", "saveWalletVouchersBatchToCloud failed: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Transfers ownership (`holderId`, `holderName`, `holderRole`) of [quantity] available vouchers
     * from [fromHolderId] (`ADMIN` or `AGENT`) to [toHolderId] (`AGENT` or `POS`) via `Firestore WriteBatch`
     * and records the operation in `voucher_transfers`.
     */
    suspend fun distributeWalletVouchersInCloud(
        networkId: String,
        fromHolderId: String,
        fromHolderName: String,
        fromHolderRole: com.example.data.wallet.WalletHolderRole,
        toHolderId: String,
        toHolderName: String,
        toHolderRole: com.example.data.wallet.WalletHolderRole,
        partyId: String?,
        packageId: String,
        profileName: String,
        unitPrice: Long,
        quantity: Int,
        paymentMode: com.example.data.wallet.VoucherTransferPaymentMode
    ): Result<com.example.data.wallet.VoucherTransferRecord> = withContext(Dispatchers.IO) {
        if (quantity <= 0) {
            return@withContext Result.failure(IllegalArgumentException("يرجى تحديد كمية صحيحة أكبر من صفر"))
        }
        val safeNetId = sanitizeNetworkId(networkId)
        val cleanSenderId = fromHolderId.trim().ifBlank { "ADMIN" }
        val cleanPartyId = partyId?.trim()?.takeIf { it.isNotBlank() }
        val cleanReceiverId = toHolderId.trim().ifBlank { cleanPartyId.orEmpty() }
        if (cleanReceiverId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("يرجى اختيار المستلم (الوكيل أو نقطة البيع)"))
        }
        if (toHolderRole == com.example.data.wallet.WalletHolderRole.POS &&
            cleanPartyId == null &&
            (cleanReceiverId.equals("POS", ignoreCase = true) || cleanReceiverId.startsWith("POS-", ignoreCase = true))
        ) {
            return@withContext Result.failure(
                IllegalStateException("يرجى ربط نقطة البيع بطرف مالي (عميل) قبل تحويل الكروت لضمان مطابقة المحفظة")
            )
        }
        val effectivePartyId = cleanPartyId ?: if (toHolderRole == com.example.data.wallet.WalletHolderRole.POS) cleanReceiverId else null

        try {
            // Ensure fresh state from cloud before selecting available vouchers
            refreshWalletVouchersFromCloud(safeNetId)
            val availablePool = _walletVouchersFlow.value.filter { v ->
                v.networkId == safeNetId &&
                    v.holderId == cleanSenderId &&
                    v.status == com.example.data.wallet.WalletVoucherStatus.AVAILABLE &&
                    (v.profileName.equals(profileName.trim(), ignoreCase = true) ||
                        (packageId.isNotBlank() && v.packageId == packageId))
            }.sortedBy { it.createdAt }

            if (availablePool.size < quantity) {
                return@withContext Result.failure(
                    IllegalStateException("الرصيد المتاح في محفظتك للفئة ($profileName) هو ${availablePool.size} كرت فقط، والكمية المطلوبة $quantity")
                )
            }

            val selectedVouchers = availablePool.take(quantity)
            val transferRecord = com.example.data.wallet.VoucherTransferRecord(
                networkId = safeNetId,
                fromHolderId = cleanSenderId,
                fromHolderName = fromHolderName,
                fromHolderRole = fromHolderRole,
                toHolderId = cleanReceiverId,
                toHolderName = toHolderName,
                toHolderRole = toHolderRole,
                partyId = effectivePartyId,
                packageId = packageId,
                profileName = profileName,
                unitPrice = unitPrice,
                unitPriceMinor = unitPrice * 100L,
                quantity = quantity,
                totalAmountMinor = unitPrice * 100L * quantity,
                paymentMode = paymentMode,
                createdAt = System.currentTimeMillis(),
                issuedByUid = authUidProvider?.invoke()?.trim().orEmpty()
                    .ifBlank { effectiveAdapter.currentAuthUid()?.trim().orEmpty() }
            )

            if (firestoreAdapter != null) {
                selectedVouchers.forEach { v ->
                    val updated = v.copy(
                        holderId = cleanReceiverId,
                        holderName = toHolderName,
                        holderRole = toHolderRole,
                        partyId = effectivePartyId
                    )
                    firestoreAdapter.set("wallet_vouchers/${v.id}", updated.toMap(), true)
                }
                firestoreAdapter.set("voucher_transfers/${transferRecord.transferId}", transferRecord.toMap(), false)
                refreshWalletVouchersFromCloud(safeNetId)
                return@withContext Result.success(transferRecord)
            }

            val fs = firestore ?: return@withContext Result.failure(
                IllegalStateException("خدمة Firebase السحابية غير متصلة. تأكد من الاتصال بالإنترنت.")
            )

            if (selectedVouchers.size > 240) {
                return@withContext Result.failure(
                    IllegalArgumentException(
                        "الحد الأقصى للتحويل الذري الواحد هو 240 كرت لضمان عدم حدوث تحويل جزئي؛ يرجى تقسيم الكمية (${selectedVouchers.size}) على دفعات."
                    )
                )
            }

            fs.runTransaction { tx ->
                val refs = selectedVouchers.map { v -> fs.collection("wallet_vouchers").document(v.id) }
                // Phase 1: All reads MUST precede writes in Firestore transactions
                refs.forEach { docRef ->
                    val snap = tx.get(docRef)
                    if (!snap.exists()) {
                        throw IllegalStateException("أحد الكروت المختارة غير موجود في السحابة. يرجى تحديث المحفظة والمحاولة مجدداً.")
                    }
                    val currentStatus = snap.getString("status").orEmpty()
                    val currentHolder = snap.getString("holderId").orEmpty()
                    val currentNet = snap.getString("networkId").orEmpty()
                    if (currentStatus != com.example.data.wallet.WalletVoucherStatus.AVAILABLE.code ||
                        currentHolder != cleanSenderId ||
                        currentNet != safeNetId
                    ) {
                        throw IllegalStateException("تم تعديل أو تحويل أحد الكروت المختارة في عملية متزامنة أخرى. يرجى تحديث الرصيد والمحاولة مجدداً.")
                    }
                }

                // Phase 2: Single atomic transaction writes (all vouchers + transfer record together)
                refs.forEach { docRef ->
                    val updateFields = mutableMapOf<String, Any>(
                        "holderId" to cleanReceiverId,
                        "holderName" to toHolderName,
                        "holderRole" to toHolderRole.code,
                        "partyId" to (effectivePartyId ?: com.google.firebase.firestore.FieldValue.delete())
                    )
                    tx.update(docRef, updateFields)
                }

                val transferRef = fs.collection("voucher_transfers").document(transferRecord.transferId)
                tx.set(transferRef, transferRecord.toMap())
                null
            }.await()

            // Update in-memory flows immediately
            val selectedIds = selectedVouchers.map { it.id }.toSet()
            _walletVouchersFlow.value = _walletVouchersFlow.value.map { v ->
                if (v.id in selectedIds) {
                    v.copy(
                        holderId = cleanReceiverId,
                        holderName = toHolderName,
                        holderRole = toHolderRole,
                        partyId = effectivePartyId
                    )
                } else v
            }
            _voucherTransfersFlow.value = listOf(transferRecord) + _voucherTransfersFlow.value
            Result.success(transferRecord)
        } catch (e: Exception) {
            Log.e("FirestoreSyncManager", "distributeWalletVouchersInCloud error: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Atomic Pop & Burn (`Firestore Transaction` - Online-First):
     * Atomically claims 1 `AVAILABLE` voucher from [sellerHolderId]'s wallet for [profileName],
     * marks it `SOLD` with `soldAt` and `soldBy`, and returns it so it can NEVER be sold twice.
     */
    suspend fun popAndSellVoucherAtomically(
        networkId: String,
        sellerHolderId: String,
        sellerName: String,
        profileName: String,
        packageId: String = "",
        customerPhone: String = ""
    ): Result<com.example.data.wallet.WalletVoucher> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        val cleanSellerId = sellerHolderId.trim().ifBlank { "ADMIN" }
        val now = System.currentTimeMillis()

        try {
            if (firestoreAdapter != null) {
                refreshWalletVouchersFromCloud(safeNetId, boundPartyId = cleanSellerId)
                val candidate = _walletVouchersFlow.value.firstOrNull { v ->
                    v.networkId == safeNetId &&
                        (v.holderId == cleanSellerId || v.partyId == cleanSellerId) &&
                        v.status == com.example.data.wallet.WalletVoucherStatus.AVAILABLE &&
                        (v.profileName.equals(profileName.trim(), ignoreCase = true) ||
                            (packageId.isNotBlank() && v.packageId == packageId))
                } ?: return@withContext Result.failure(
                    IllegalStateException("نفد رصيد الكروت المتاحة لهذه الباقة ($profileName) في محفظتك")
                )

                val soldVoucher = candidate.copy(
                    status = com.example.data.wallet.WalletVoucherStatus.SOLD,
                    soldAt = now,
                    soldBy = cleanSellerId,
                    soldByName = sellerName,
                    customerPhone = customerPhone.trim().takeIf { it.isNotBlank() }
                )
                firestoreAdapter.set("wallet_vouchers/${soldVoucher.id}", soldVoucher.toMap(), true)
                refreshWalletVouchersFromCloud(safeNetId, boundPartyId = cleanSellerId)
                return@withContext Result.success(soldVoucher)
            }

            val fs = firestore ?: return@withContext Result.failure(
                IllegalStateException("يتطلب البيع الفوري اتصالاً مباشراً بالسحابة (Online-First). تحقق من الإنترنت.")
            )

            // Fetch candidate available documents directly from SERVER to avoid stale cache.
            // For POS_MERCHANT, query by partyId first (matches security rules cleanly), then fallback to holderId.
            val isPosSeller = activeRoleProvider?.invoke() == com.example.data.auth.AppUserRole.POS_MERCHANT
            val combinedDocs = if (isPosSeller && cleanSellerId != "ADMIN") {
                val byPartySnap = fs.collection("wallet_vouchers")
                    .whereEqualTo("networkId", safeNetId)
                    .whereEqualTo("partyId", cleanSellerId)
                    .whereEqualTo("status", com.example.data.wallet.WalletVoucherStatus.AVAILABLE.code)
                    .get(com.google.firebase.firestore.Source.SERVER)
                    .await()
                if (byPartySnap.isEmpty) {
                    runCatching {
                        fs.collection("wallet_vouchers")
                            .whereEqualTo("networkId", safeNetId)
                            .whereEqualTo("holderId", cleanSellerId)
                            .whereEqualTo("status", com.example.data.wallet.WalletVoucherStatus.AVAILABLE.code)
                            .get(com.google.firebase.firestore.Source.SERVER)
                            .await()
                            .documents
                    }.getOrDefault(emptyList())
                } else {
                    byPartySnap.documents
                }
            } else {
                val byHolderSnap = fs.collection("wallet_vouchers")
                    .whereEqualTo("networkId", safeNetId)
                    .whereEqualTo("holderId", cleanSellerId)
                    .whereEqualTo("status", com.example.data.wallet.WalletVoucherStatus.AVAILABLE.code)
                    .get(com.google.firebase.firestore.Source.SERVER)
                    .await()
                if (byHolderSnap.isEmpty && cleanSellerId != "ADMIN") {
                    val byPartySnap = fs.collection("wallet_vouchers")
                        .whereEqualTo("networkId", safeNetId)
                        .whereEqualTo("partyId", cleanSellerId)
                        .whereEqualTo("status", com.example.data.wallet.WalletVoucherStatus.AVAILABLE.code)
                        .get(com.google.firebase.firestore.Source.SERVER)
                        .await()
                    byPartySnap.documents
                } else {
                    byHolderSnap.documents
                }
            }

            val matchingDocs = combinedDocs.mapNotNull { doc ->
                com.example.data.wallet.WalletVoucher.fromMap(doc.data)
            }.filter { v ->
                v.profileName.equals(profileName.trim(), ignoreCase = true) ||
                    (packageId.isNotBlank() && v.packageId == packageId)
            }.sortedBy { it.createdAt }

            if (matchingDocs.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("نفد رصيد الكروت المتاحة لهذه الباقة ($profileName) في محفظتك")
                )
            }

            // Try candidates in order using an atomic Firestore Transaction
            var soldResult: com.example.data.wallet.WalletVoucher? = null
            for (candidate in matchingDocs.take(5)) {
                val docRef = fs.collection("wallet_vouchers").document(candidate.id)
                try {
                    val txVoucher = fs.runTransaction { transaction ->
                        val freshSnap = transaction.get(docRef)
                        if (!freshSnap.exists()) {
                            throw IllegalStateException("VOUCHER_MISSING")
                        }
                        val currentStatus = freshSnap.getString("status").orEmpty()
                        val currentHolder = freshSnap.getString("holderId").orEmpty()
                        val currentParty = freshSnap.getString("partyId").orEmpty()
                        val matchesOwner = currentHolder == cleanSellerId ||
                            (currentParty.isNotBlank() && currentParty == cleanSellerId)
                        if (currentStatus != com.example.data.wallet.WalletVoucherStatus.AVAILABLE.code || !matchesOwner) {
                            throw IllegalStateException("VOUCHER_ALREADY_CLAIMED")
                        }
                        val soldMap = mutableMapOf<String, Any?>(
                            "status" to com.example.data.wallet.WalletVoucherStatus.SOLD.code,
                            "soldAt" to now,
                            "soldBy" to cleanSellerId,
                            "soldByName" to sellerName
                        )
                        if (customerPhone.isNotBlank()) {
                            soldMap["customerPhone"] = customerPhone.trim()
                        }
                        transaction.update(docRef, soldMap)
                        candidate.copy(
                            status = com.example.data.wallet.WalletVoucherStatus.SOLD,
                            soldAt = now,
                            soldBy = cleanSellerId,
                            soldByName = sellerName,
                            customerPhone = customerPhone.trim().takeIf { it.isNotBlank() }
                        )
                    }.await()
                    soldResult = txVoucher
                    break
                } catch (txEx: Exception) {
                    if (txEx.message?.contains("VOUCHER_ALREADY_CLAIMED") == true ||
                        txEx.message?.contains("VOUCHER_MISSING") == true
                    ) {
                        // Another concurrent request claimed this voucher; try next candidate
                        continue
                    } else {
                        throw txEx
                    }
                }
            }

            val finalSold = soldResult ?: return@withContext Result.failure(
                IllegalStateException("تعذر سحب الكرت بسبب التزاحم السحابي، حاول مرة أخرى")
            )

            // Update local flow immediately
            _walletVouchersFlow.value = _walletVouchersFlow.value.map { v ->
                if (v.id == finalSold.id) finalSold else v
            }
            Result.success(finalSold)
        } catch (e: Exception) {
            Log.e("FirestoreSyncManager", "popAndSellVoucherAtomically error: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Atomic Pop & Burn for a specific chosen voucher ([voucherId]) displayed in the expandable wallet list.
     * Verifies inside a Firestore Transaction that the voucher is still `AVAILABLE` and owned by [sellerHolderId]
     * (matching either `holderId` or financial `partyId`), marks it `SOLD`, and prevents duplicate sale.
     */
    suspend fun popAndSellSpecificVoucherAtomically(
        networkId: String,
        voucherId: String,
        sellerHolderId: String,
        sellerName: String,
        customerPhone: String = ""
    ): Result<com.example.data.wallet.WalletVoucher> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        val cleanVoucherId = voucherId.trim()
        val cleanSellerId = sellerHolderId.trim()
        if (cleanVoucherId.isBlank() || cleanSellerId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("بيانات الكرت أو المحفظة غير مكتملة"))
        }
        val now = System.currentTimeMillis()

        try {
            if (firestoreAdapter != null) {
                refreshWalletVouchersFromCloud(safeNetId, boundPartyId = cleanSellerId)
                val candidate = _walletVouchersFlow.value.firstOrNull { v ->
                    v.id == cleanVoucherId &&
                        v.networkId == safeNetId &&
                        (v.holderId == cleanSellerId || v.partyId == cleanSellerId) &&
                        v.status == com.example.data.wallet.WalletVoucherStatus.AVAILABLE
                } ?: return@withContext Result.failure(
                    IllegalStateException("هذا الكرت لم يعد متاحاً للبيع في محفظتك (قد يكون بيع مسبقاً)")
                )

                val soldVoucher = candidate.copy(
                    status = com.example.data.wallet.WalletVoucherStatus.SOLD,
                    soldAt = now,
                    soldBy = cleanSellerId,
                    soldByName = sellerName,
                    customerPhone = customerPhone.trim().takeIf { it.isNotBlank() }
                )
                firestoreAdapter.set("wallet_vouchers/${soldVoucher.id}", soldVoucher.toMap(), true)
                refreshWalletVouchersFromCloud(safeNetId, boundPartyId = cleanSellerId)
                return@withContext Result.success(soldVoucher)
            }

            val fs = firestore ?: return@withContext Result.failure(
                IllegalStateException("يتطلب البيع الفوري اتصالاً مباشراً بالسحابة (Online-First). تحقق من الإنترنت.")
            )

            val docRef = fs.collection("wallet_vouchers").document(cleanVoucherId)
            val txVoucher = fs.runTransaction { transaction ->
                val freshSnap = transaction.get(docRef)
                if (!freshSnap.exists()) {
                    throw IllegalStateException("الكرت غير موجود في السحابة")
                }
                val parsed = com.example.data.wallet.WalletVoucher.fromMap(freshSnap.data)
                    ?: throw IllegalStateException("بيانات الكرت غير صالحة")
                val matchesOwner = parsed.holderId == cleanSellerId ||
                    (!parsed.partyId.isNullOrBlank() && parsed.partyId == cleanSellerId)
                if (parsed.status != com.example.data.wallet.WalletVoucherStatus.AVAILABLE || !matchesOwner) {
                    throw IllegalStateException("هذا الكرت لم يعد متاحاً للبيع (تم بيعه أو نقله مسبقاً)")
                }
                val soldMap = mutableMapOf<String, Any?>(
                    "status" to com.example.data.wallet.WalletVoucherStatus.SOLD.code,
                    "soldAt" to now,
                    "soldBy" to cleanSellerId,
                    "soldByName" to sellerName
                )
                if (customerPhone.isNotBlank()) {
                    soldMap["customerPhone"] = customerPhone.trim()
                }
                transaction.update(docRef, soldMap)
                parsed.copy(
                    status = com.example.data.wallet.WalletVoucherStatus.SOLD,
                    soldAt = now,
                    soldBy = cleanSellerId,
                    soldByName = sellerName,
                    customerPhone = customerPhone.trim().takeIf { it.isNotBlank() }
                )
            }.await()

            _walletVouchersFlow.value = _walletVouchersFlow.value.map { v ->
                if (v.id == txVoucher.id) txVoucher else v
            }
            Result.success(txVoucher)
        } catch (e: Exception) {
            Log.e("FirestoreSyncManager", "popAndSellSpecificVoucherAtomically error: ${e.message}", e)
            Result.failure(e)
        }
    }

    // =========================================================================
    // Multi-Network POS Portal Linking & Read-Only Snapshot Sync
    // =========================================================================

    /**
     * Verifies a `POS-XXXXXX` transparency code directly from Firestore server (`access_codes_index/{CODE}`)
     * and binds the corresponding network into `users/{uid}/linked_pos_networks/{networkId}`.
     */
    suspend fun linkPosNetworkByCode(
        uid: String,
        codeInput: String
    ): CloudResult<com.example.data.auth.LinkedPosNetwork> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext CloudResult.Offline

        val cleanUid = sanitizePathSegment(uid, "")
        if (cleanUid.isBlank()) {
            return@withContext CloudResult.Failure("يرجى تسجيل الدخول بحساب Google أولاً لربط الشبكة")
        }

        val normalizedCode = com.example.data.auth.AccessCodeEntry.normalizePosCodeInput(codeInput)
        if (normalizedCode.isBlank()) {
            return@withContext CloudResult.Failure("يرجى إدخال كود الشفافية الرقمية (مثال: POS-XXXXXX)")
        }

        when (val lookup = fetchAccessCodeResultFromCloud("DEFAULT_ORG", normalizedCode)) {
            is CloudResult.Found -> {
                val entry = lookup.value
                if (entry.role != com.example.data.auth.AppUserRole.POS_MERCHANT) {
                    return@withContext CloudResult.Failure("هذا الكود لا يعود لنقطة بيع (POS).")
                }
                if (!entry.isActive) {
                    return@withContext CloudResult.Failure("كود نقطة البيع ($normalizedCode) غير نشط حالياً. راجع إدارة الشبكة.")
                }
                val partyId = entry.partyId?.trim().orEmpty()
                if (partyId.isBlank()) {
                    return@withContext CloudResult.Failure("هذا الكود غير مرتبط بحساب نقطة بيع محدد.")
                }

                val safeNetId = sanitizeNetworkId(entry.networkId)
                val link = com.example.data.auth.LinkedPosNetwork(
                    networkId = safeNetId,
                    networkName = entry.networkName.ifBlank { "شبكة $safeNetId" },
                    partyId = partyId,
                    partyName = entry.partyName.ifBlank { "نقطة بيع" },
                    accessCode = normalizedCode,
                    boundAtEpochMs = System.currentTimeMillis(),
                    isActive = true,
                    ownerUid = entry.ownerUid
                )
                return@withContext try {
                    adapter.set("users/$cleanUid/linked_pos_networks/$safeNetId", link.toMap(), true)
                    CloudResult.Found(link)
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        CloudResult.PermissionDenied
                    } else if (e.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
                        CloudResult.Offline
                    } else {
                        CloudResult.Failure(e.message ?: "تعذر حفظ ربط الشبكة سحابياً")
                    }
                } catch (e: Exception) {
                    CloudResult.Failure(e.message ?: "تعذر حفظ ربط الشبكة سحابياً")
                }
            }
            is CloudResult.NotFound -> CloudResult.NotFound
            is CloudResult.PermissionDenied -> CloudResult.PermissionDenied
            is CloudResult.Offline -> CloudResult.Offline
            is CloudResult.Failure -> CloudResult.Failure(lookup.message)
        }
    }

    /**
     * Ensures `users/{uid}/linked_pos_networks/{networkId}` exists with `isActive = true` and the
     * canonical `partyId` so Firestore security rules (`isLinkedPosForParty`) immediately authorize
     * POS reads/burns on `wallet_vouchers` and `voucher_transfers`. Logs any write failure explicitly.
     */
    suspend fun ensurePosNetworkLinkInCloud(
        uid: String,
        networkId: String,
        networkName: String,
        partyId: String,
        partyName: String,
        accessCode: String,
        ownerUid: String = ""
    ): Result<com.example.data.auth.LinkedPosNetwork> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        val cleanUid = sanitizePathSegment(uid, "")
        val safeNetId = sanitizeNetworkId(networkId)
        val cleanPartyId = partyId.trim()
        if (cleanUid.isBlank() || safeNetId.isBlank() || safeNetId == "DEFAULT_ORG" || cleanPartyId.isBlank()) {
            val msg = "ensurePosNetworkLinkInCloud skipped: missing uid/networkId/partyId (uid=$cleanUid, net=$safeNetId, party=$cleanPartyId)"
            Log.w("FirestoreSyncManager", msg)
            return@withContext Result.failure(IllegalArgumentException(msg))
        }
        val link = com.example.data.auth.LinkedPosNetwork(
            networkId = safeNetId,
            networkName = networkName.ifBlank { "شبكة $safeNetId" },
            partyId = cleanPartyId,
            partyName = partyName.ifBlank { "نقطة بيع" },
            accessCode = com.example.data.auth.AccessCodeEntry.normalizePosCodeInput(accessCode).ifBlank { accessCode.trim() },
            boundAtEpochMs = System.currentTimeMillis(),
            isActive = true,
            ownerUid = ownerUid.ifBlank { safeNetId }
        )
        if (!adapter.isAvailable()) {
            Log.w("FirestoreSyncManager", "ensurePosNetworkLinkInCloud deferred: adapter unavailable for uid=$cleanUid net=$safeNetId")
            return@withContext Result.failure(IllegalStateException("السحابة غير متاحة حالياً"))
        }
        return@withContext try {
            adapter.set("users/$cleanUid/linked_pos_networks/$safeNetId", link.toMap(), true)
            Result.success(link)
        } catch (e: Exception) {
            Log.e(
                "FirestoreSyncManager",
                "ensurePosNetworkLinkInCloud FAILED for users/$cleanUid/linked_pos_networks/$safeNetId (partyId=$cleanPartyId): ${e.message}",
                e
            )
            Result.failure(e)
        }
    }

    /**
     * Fetches all POS networks linked to the authenticated merchant account (`users/{uid}/linked_pos_networks`).
     */
    suspend fun fetchLinkedPosNetworks(
        uid: String
    ): List<com.example.data.auth.LinkedPosNetwork> = withContext(Dispatchers.IO) {
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext emptyList()
        val cleanUid = sanitizePathSegment(uid, "")
        if (cleanUid.isBlank()) return@withContext emptyList()
        try {
            adapter.listCollection("users/$cleanUid/linked_pos_networks")
                .mapNotNull { (_, map) -> com.example.data.auth.LinkedPosNetwork.fromMap(map) }
                .sortedByDescending { it.boundAtEpochMs }
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "fetchLinkedPosNetworks error: ${e.message}")
            emptyList()
        }
    }

    private fun portalSnapshotCacheKey(networkId: String, partyId: String): String =
        "pos_portal_snapshot_cache_${sanitizeNetworkId(networkId)}_${sanitizePathSegment(partyId, "unknown")}"

    fun saveLocalPortalSnapshotCache(
        networkId: String,
        partyId: String,
        snapshot: com.example.data.auth.PosPortalSnapshot
    ) {
        try {
            val key = portalSnapshotCacheKey(networkId, partyId)
            prefs.edit().putString(key, snapshot.toJson().toString()).apply()
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "saveLocalPortalSnapshotCache error: ${e.message}")
        }
    }

    fun loadLocalPortalSnapshotCache(
        networkId: String,
        partyId: String
    ): com.example.data.auth.PosPortalSnapshot? {
        return try {
            val key = portalSnapshotCacheKey(networkId, partyId)
            val raw = prefs.getString(key, null) ?: return null
            com.example.data.auth.PosPortalSnapshot.fromJson(JSONObject(raw))
        } catch (e: Exception) {
            null
        }
    }

    fun enqueuePendingPortalSnapshotParty(partyId: String) {
        val clean = partyId.trim()
        if (clean.isBlank()) return
        val current = getPendingPortalSnapshotParties().toMutableSet()
        current.add(clean)
        prefs.edit().putStringSet("pending_pos_portal_snapshot_parties", current).apply()
    }

    fun dequeuePendingPortalSnapshotParty(partyId: String) {
        val clean = partyId.trim()
        if (clean.isBlank()) return
        val current = getPendingPortalSnapshotParties().toMutableSet()
        if (current.remove(clean)) {
            prefs.edit().putStringSet("pending_pos_portal_snapshot_parties", current).apply()
        }
    }

    fun getPendingPortalSnapshotParties(): Set<String> {
        return prefs.getStringSet("pending_pos_portal_snapshot_parties", emptySet())
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.toSet()
            ?: emptySet()
    }

    /**
     * Publishes a single [com.example.data.auth.PosPortalSnapshot] at `portal_snapshot/latest`.
     */
    suspend fun publishPartyPortalSnapshot(
        networkId: String,
        snapshot: com.example.data.auth.PosPortalSnapshot
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId.ifBlank { snapshot.networkId })
        val safePartyId = sanitizePathSegment(snapshot.partyId, "")
        if (safePartyId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("معرف نقطة البيع غير صالح"))
        }
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            enqueuePendingPortalSnapshotParty(safePartyId)
            return@withContext Result.failure(IllegalStateException("السحابة غير متاحة"))
        }
        val ownerUid = resolveOwnerAuthUid(adapter, snapshot.ownerUid, safeNetId)
        val payload = snapshot.copy(
            networkId = safeNetId,
            partyId = safePartyId,
            ownerUid = ownerUid,
            updatedAtEpochMs = System.currentTimeMillis()
        ).toMap()
        return@withContext try {
            adapter.set("networks/$safeNetId/parties/$safePartyId/portal_snapshot/latest", payload, true)
            dequeuePendingPortalSnapshotParty(safePartyId)
            Result.success(Unit)
        } catch (e: Exception) {
            enqueuePendingPortalSnapshotParty(safePartyId)
            Log.w("FirestoreSyncManager", "publishPartyPortalSnapshot error: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Publishes a complete packaged POS history (`latest` + `archive_p1..N`) with:
     * - **Owner History Guard**: prevents a [com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT]
     *   with a partial local DB from overwriting an Owner-published or richer historical snapshot.
     * - **Offline Retry Queue**: enqueues `partyId` automatically if cloud write fails.
     */
    suspend fun publishPackagedPartyPortalSnapshot(
        networkId: String,
        packaged: com.example.data.auth.PosPortalSnapshotPackager.PackagedPortalSnapshot,
        publisherRole: com.example.data.auth.AppUserRole
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId.ifBlank { packaged.latest.networkId })
        val safePartyId = sanitizePathSegment(packaged.latest.partyId, "")
        if (safePartyId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("معرف نقطة البيع غير صالح"))
        }
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            enqueuePendingPortalSnapshotParty(safePartyId)
            return@withContext Result.failure(IllegalStateException("السحابة غير متاحة"))
        }

        // Owner History Guard: if publisher is an Agent, verify we don't overwrite Owner's fuller history
        if (publisherRole == com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT) {
            val existingRemote = when (val res = adapter.getResult("networks/$safeNetId/parties/$safePartyId/portal_snapshot/latest")) {
                is CloudResult.Found -> com.example.data.auth.PosPortalSnapshot.fromMap(res.value)
                else -> null
            }
            if (!com.example.data.auth.PosPortalSnapshotPackager.shouldAllowOverwrite(
                    existingCloud = existingRemote,
                    incoming = packaged.latest,
                    publisherRole = publisherRole
                )
            ) {
                Log.i("FirestoreSyncManager", "Owner History Guard: skipped Agent overwrite of Owner snapshot for $safePartyId")
                return@withContext Result.success(Unit)
            }
        }

        val ownerUid = resolveOwnerAuthUid(adapter, packaged.latest.ownerUid, safeNetId)
        val nowMs = System.currentTimeMillis()
        return@withContext try {
            // 1. Write archive pages first so `latest.archivePageCount` never points to missing pages
            packaged.archivePages.forEach { page ->
                val pagePayload = page.copy(
                    networkId = safeNetId,
                    partyId = safePartyId,
                    ownerUid = ownerUid,
                    publishedByRole = publisherRole.name,
                    updatedAtEpochMs = nowMs
                ).toMap()
                adapter.set(
                    "networks/$safeNetId/parties/$safePartyId/portal_snapshot/archive_p${page.pageNumber}",
                    pagePayload,
                    false
                )
            }
            // 2. Write active `latest` snapshot
            val latestNormalized = packaged.latest.copy(
                networkId = safeNetId,
                partyId = safePartyId,
                ownerUid = ownerUid,
                publishedByRole = publisherRole.name,
                updatedAtEpochMs = nowMs
            )
            adapter.set(
                "networks/$safeNetId/parties/$safePartyId/portal_snapshot/latest",
                latestNormalized.toMap(),
                false
            )
            dequeuePendingPortalSnapshotParty(safePartyId)
            Result.success(Unit)
        } catch (e: Exception) {
            enqueuePendingPortalSnapshotParty(safePartyId)
            Log.w("FirestoreSyncManager", "publishPackagedPartyPortalSnapshot error: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Fetches the read-only [com.example.data.auth.PosPortalSnapshot] for a linked POS party,
     * persisting it to local Offline Cache on success and falling back to Offline Cache when offline.
     */
    suspend fun fetchPartyPortalSnapshot(
        networkId: String,
        partyId: String
    ): com.example.data.auth.PosPortalSnapshot? = withContext(Dispatchers.IO) {
        val safeNetId = sanitizeNetworkId(networkId)
        val safePartyId = sanitizePathSegment(partyId, "")
        if (safePartyId.isBlank()) return@withContext null
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext loadLocalPortalSnapshotCache(safeNetId, safePartyId)
        }
        when (val res = adapter.getResult("networks/$safeNetId/parties/$safePartyId/portal_snapshot/latest")) {
            is CloudResult.Found -> {
                val parsed = com.example.data.auth.PosPortalSnapshot.fromMap(res.value)
                if (parsed != null) {
                    saveLocalPortalSnapshotCache(safeNetId, safePartyId, parsed)
                    parsed
                } else {
                    null
                }
            }
            is CloudResult.Offline,
            is CloudResult.Failure -> loadLocalPortalSnapshotCache(safeNetId, safePartyId)
            is CloudResult.PermissionDenied,
            is CloudResult.NotFound -> null
        }
    }

    /**
     * Fetches a specific historical archive page (`portal_snapshot/archive_p{pageNumber}`) for a POS party.
     */
    suspend fun fetchPartyPortalArchivePage(
        networkId: String,
        partyId: String,
        pageNumber: Int
    ): com.example.data.auth.PosPortalArchivePage? = withContext(Dispatchers.IO) {
        if (pageNumber <= 0) return@withContext null
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext null
        val safeNetId = sanitizeNetworkId(networkId)
        val safePartyId = sanitizePathSegment(partyId, "")
        if (safePartyId.isBlank()) return@withContext null
        when (val res = adapter.getResult("networks/$safeNetId/parties/$safePartyId/portal_snapshot/archive_p$pageNumber")) {
            is CloudResult.Found -> com.example.data.auth.PosPortalArchivePage.fromMap(res.value)
            else -> null
        }
    }

    /**
     * Attaches a Realtime Firestore Snapshot Listener to `networks/{networkId}/parties/{partyId}/portal_snapshot/latest`
     * so standalone POS devices receive new invoices, receipts, and balance changes instantaneously
     * and persist them to local Offline Cache.
     */
    fun observePartyPortalSnapshot(
        networkId: String,
        partyId: String,
        onUpdate: (com.example.data.auth.PosPortalSnapshot) -> Unit
    ): com.google.firebase.firestore.ListenerRegistration? {
        if (firestoreAdapter != null) return null
        val fs = firestore ?: return null
        val safeNetId = sanitizeNetworkId(networkId)
        val safePartyId = sanitizePathSegment(partyId, "")
        if (safeNetId.isBlank() || safePartyId.isBlank()) return null

        return try {
            fs.collection("networks")
                .document(safeNetId)
                .collection("parties")
                .document(safePartyId)
                .collection("portal_snapshot")
                .document("latest")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w("FirestoreSyncManager", "observePartyPortalSnapshot error: ${error.message}")
                        return@addSnapshotListener
                    }
                    val data = snapshot?.data ?: return@addSnapshotListener
                    val parsed = com.example.data.auth.PosPortalSnapshot.fromMap(data) ?: return@addSnapshotListener
                    saveLocalPortalSnapshotCache(safeNetId, safePartyId, parsed)
                    onUpdate(parsed)
                }
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "observePartyPortalSnapshot attach error: ${e.message}")
            null
        }
    }

    // =========================================================================
    // Encrypted MikroTik RouterOS Cloud Backup (Overwrite Latest Policy)
    // Path: users/{uid}/router_backups/{routerId}
    // =========================================================================

    fun buildRouterBackupCryptoKey(uid: String, email: String? = null, customPassphrase: String? = null): String {
        val custom = customPassphrase?.trim().orEmpty()
        if (custom.length >= 8) return custom
        val normalizedUid = sanitizePathSegment(uid, "default_uid")
        val normalizedEmail = email?.trim()?.lowercase().orEmpty()
        return BackupCryptoEngine.sha256Hex("sammikrotik_router_backup:$normalizedUid:$normalizedEmail").take(32)
    }

    fun normalizeRouterBackupId(routerIdOrHost: String): String {
        val cleaned = routerIdOrHost.trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
        return cleaned.ifBlank { "default_router" }.take(80)
    }

    /**
     * Encrypts [backup] with `BackupCryptoEngine` (GZIP + AES-256-GCM + SHA-256 integrity)
     * and overwrites `users/{uid}/router_backups/{routerId}` (`merge = false`) ONLY AFTER
     * full local export & encryption succeed, guaranteeing zero stale-file accumulation
     * and zero partial-overwrite risk.
     */
    suspend fun uploadRouterConfigurationBackupOverwriteLatest(
        uid: String,
        routerId: String,
        backup: com.example.data.network.RouterConfigurationBackup,
        userEmail: String? = null,
        customPassphrase: String? = null
    ): Result<RouterCloudBackupMeta> = withContext(Dispatchers.IO) {
        val cleanUid = sanitizePathSegment(uid, "")
        if (cleanUid.isBlank()) {
            return@withContext Result.failure(IllegalStateException("يرجى تسجيل الدخول بحساب Google أولاً لحفظ نسخة الراوتر سحابياً."))
        }
        val safeRouterId = normalizeRouterBackupId(routerId.ifBlank { backup.host.ifBlank { backup.identity } })
        if (backup.rscScript.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("محتوى نسخة الراوتر فارغ؛ لم يتم استبدال النسخة السحابية."))
        }

        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.failure(IllegalStateException("لا يتوفر اتصال بخدمة Firebase السحابية حالياً."))
        }

        return@withContext try {
            // 1. Complete GZIP compression + AES-256-GCM encryption BEFORE touching Firestore
            val plainBytes = backup.rscScript.toByteArray(Charsets.UTF_8)
            val sha256 = BackupCryptoEngine.sha256Hex(plainBytes)
            val compressed = BackupCryptoEngine.compressGzip(plainBytes)
            val salt = BackupCryptoEngine.generateSalt()
            val iv = BackupCryptoEngine.generateIv()
            val secretKey = BackupCryptoEngine.deriveKey(
                passphrase = buildRouterBackupCryptoKey(cleanUid, userEmail, customPassphrase),
                salt = salt
            )
            val cipherBytes = BackupCryptoEngine.encryptChunk(compressed, secretKey, iv)
            val payloadBase64 = java.util.Base64.getEncoder().encodeToString(cipherBytes)
            val saltBase64 = java.util.Base64.getEncoder().encodeToString(salt)
            val ivBase64 = java.util.Base64.getEncoder().encodeToString(iv)

            // Guard against Firestore 1 MiB document limit (~900 KB safety ceiling for Base64 payload)
            require(payloadBase64.length <= 900_000) {
                "حجم النسخة المشفرة (${payloadBase64.length / 1024} KB) يتجاوز الحد الأقصى لمستند السحابة (900 KB)."
            }

            val savedAt = System.currentTimeMillis()
            val docPayload: Map<String, Any?> = mapOf(
                "routerId" to safeRouterId,
                "routerHost" to backup.host,
                "identity" to backup.identity,
                "boardName" to backup.boardName,
                "routerOsVersion" to backup.routerOsVersion,
                "exportedAtEpochMs" to backup.timestampEpochMs,
                "savedAtEpochMs" to savedAt,
                "sizeBytes" to plainBytes.size,
                "encryptedSizeBytes" to cipherBytes.size,
                "hotspotUsersCount" to backup.hotspotUsersCount,
                "hotspotProfilesCount" to backup.hotspotProfilesCount,
                "sha256" to sha256,
                "isEncrypted" to true,
                "kdfIterations" to BackupCryptoEngine.KDF_ITERATIONS,
                "saltBase64" to saltBase64,
                "ivBase64" to ivBase64,
                "payloadBase64" to payloadBase64,
                "policy" to "OVERWRITE_LATEST"
            )

            // 2. Atomic Overwrite-Latest at fixed path users/{uid}/router_backups/{routerId} (merge = false)
            adapter.set("users/$cleanUid/router_backups/$safeRouterId", docPayload, false)

            Result.success(
                RouterCloudBackupMeta(
                    routerId = safeRouterId,
                    routerHost = backup.host,
                    identity = backup.identity,
                    boardName = backup.boardName,
                    routerOsVersion = backup.routerOsVersion,
                    savedAtEpochMs = savedAt,
                    sizeBytes = plainBytes.size,
                    encryptedSizeBytes = cipherBytes.size,
                    hotspotUsersCount = backup.hotspotUsersCount,
                    hotspotProfilesCount = backup.hotspotProfilesCount,
                    sha256 = sha256,
                    isEncrypted = true
                )
            )
        } catch (e: Exception) {
            Log.e("FirestoreSyncManager", "uploadRouterConfigurationBackupOverwriteLatest error: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Fetches metadata for a specific router backup (`users/{uid}/router_backups/{routerId}`).
     */
    suspend fun fetchRouterBackupMetadata(
        uid: String,
        routerId: String
    ): RouterCloudBackupMeta? = withContext(Dispatchers.IO) {
        val cleanUid = sanitizePathSegment(uid, "")
        val safeRouterId = normalizeRouterBackupId(routerId)
        if (cleanUid.isBlank()) return@withContext null
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext null
        when (val res = adapter.getResult("users/$cleanUid/router_backups/$safeRouterId")) {
            is CloudResult.Found -> RouterCloudBackupMeta.fromMap(res.value, safeRouterId)
            else -> null
        }
    }

    /**
     * Fetches the most recently saved router backup metadata under `users/{uid}/router_backups`.
     */
    suspend fun fetchLatestRouterBackupMetadata(
        uid: String,
        preferredRouterId: String? = null
    ): RouterCloudBackupMeta? = withContext(Dispatchers.IO) {
        val cleanUid = sanitizePathSegment(uid, "")
        if (cleanUid.isBlank()) return@withContext null
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) return@withContext null
        if (!preferredRouterId.isNullOrBlank()) {
            val direct = fetchRouterBackupMetadata(cleanUid, preferredRouterId)
            if (direct != null) return@withContext direct
        }
        return@withContext try {
            adapter.listCollection("users/$cleanUid/router_backups")
                .mapNotNull { (docId, map) -> RouterCloudBackupMeta.fromMap(map, docId) }
                .maxByOrNull { it.savedAtEpochMs }
        } catch (e: Exception) {
            Log.w("FirestoreSyncManager", "fetchLatestRouterBackupMetadata error: ${e.message}")
            null
        }
    }

    /**
     * Downloads and decrypts the router backup stored at `users/{uid}/router_backups/{routerId}`
     * and verifies SHA-256 integrity before returning the `.rsc` script.
     */
    suspend fun downloadAndDecryptRouterBackup(
        uid: String,
        routerId: String,
        userEmail: String? = null,
        customPassphrase: String? = null
    ): Result<RouterCloudBackupRestored> = withContext(Dispatchers.IO) {
        val cleanUid = sanitizePathSegment(uid, "")
        if (cleanUid.isBlank()) {
            return@withContext Result.failure(IllegalStateException("يرجى تسجيل الدخول بحساب Google أولاً لاستعادة نسخة الراوتر."))
        }
        val safeRouterId = normalizeRouterBackupId(routerId)
        val adapter = effectiveAdapter
        if (!adapter.isAvailable()) {
            return@withContext Result.failure(IllegalStateException("لا يتوفر اتصال بخدمة Firebase السحابية حالياً."))
        }

        return@withContext try {
            val doc = when (val res = adapter.getResult("users/$cleanUid/router_backups/$safeRouterId")) {
                is CloudResult.Found -> res.value
                is CloudResult.NotFound -> return@withContext Result.failure(
                    IllegalStateException("لا توجد نسخة احتياطية سحابية محفوظة لهذا الراوتر بعد.")
                )
                is CloudResult.PermissionDenied -> return@withContext Result.failure(
                    SecurityException("تعذر الوصول لنسخة الراوتر السحابية (PERMISSION_DENIED).")
                )
                is CloudResult.Offline -> return@withContext Result.failure(
                    IllegalStateException("الجهاز غير متصل بالإنترنت.")
                )
                is CloudResult.Failure -> return@withContext Result.failure(IllegalStateException(res.message))
            }

            val meta = RouterCloudBackupMeta.fromMap(doc, safeRouterId)
                ?: return@withContext Result.failure(IllegalStateException("بيانات نسخة الراوتر السحابية غير صالحة."))

            val payloadBase64 = doc["payloadBase64"]?.toString().orEmpty()
            val saltBase64 = doc["saltBase64"]?.toString().orEmpty()
            val ivBase64 = doc["ivBase64"]?.toString().orEmpty()
            val kdfIterations = (doc["kdfIterations"] as? Number)?.toInt() ?: BackupCryptoEngine.KDF_ITERATIONS

            if (payloadBase64.isBlank() || saltBase64.isBlank() || ivBase64.isBlank()) {
                return@withContext Result.failure(IllegalStateException("النسخة السحابية المشفرة تالفة أو غير مكتملة."))
            }

            val cipherBytes = java.util.Base64.getDecoder().decode(payloadBase64)
            val salt = java.util.Base64.getDecoder().decode(saltBase64)
            val iv = java.util.Base64.getDecoder().decode(ivBase64)
            val secretKey = BackupCryptoEngine.deriveKey(
                passphrase = buildRouterBackupCryptoKey(cleanUid, userEmail, customPassphrase),
                salt = salt,
                iterations = kdfIterations
            )
            val compressedBytes = BackupCryptoEngine.decryptChunk(cipherBytes, secretKey, iv)
            val plainBytes = BackupCryptoEngine.decompressGzip(compressedBytes)
            val computedSha = BackupCryptoEngine.sha256Hex(plainBytes)
            if (meta.sha256.isNotBlank() && !meta.sha256.equals(computedSha, ignoreCase = true)) {
                return@withContext Result.failure(IllegalStateException("فشل التحقق من سلامة النسخة (SHA-256 mismatch)."))
            }

            Result.success(
                RouterCloudBackupRestored(
                    meta = meta,
                    rscScript = String(plainBytes, Charsets.UTF_8)
                )
            )
        } catch (e: Exception) {
            Log.e("FirestoreSyncManager", "downloadAndDecryptRouterBackup error: ${e.message}", e)
            Result.failure(e)
        }
    }
}

data class RouterCloudBackupMeta(
    val routerId: String,
    val routerHost: String,
    val identity: String,
    val boardName: String,
    val routerOsVersion: String,
    val savedAtEpochMs: Long,
    val sizeBytes: Int,
    val encryptedSizeBytes: Int,
    val hotspotUsersCount: Int,
    val hotspotProfilesCount: Int,
    val sha256: String,
    val isEncrypted: Boolean = true
) {
    val sizeKbFormatted: String
        get() = String.format(java.util.Locale.US, "%.1f KB", (sizeBytes / 1024.0).coerceAtLeast(0.1))

    companion object {
        fun fromMap(map: Map<String, Any?>, fallbackRouterId: String = ""): RouterCloudBackupMeta? {
            val id = map["routerId"]?.toString()?.takeIf { it.isNotBlank() } ?: fallbackRouterId
            if (id.isBlank()) return null
            return RouterCloudBackupMeta(
                routerId = id,
                routerHost = map["routerHost"]?.toString().orEmpty(),
                identity = map["identity"]?.toString().orEmpty().ifBlank { id },
                boardName = map["boardName"]?.toString().orEmpty().ifBlank { "MikroTik RouterOS" },
                routerOsVersion = map["routerOsVersion"]?.toString().orEmpty(),
                savedAtEpochMs = (map["savedAtEpochMs"] as? Number)?.toLong() ?: 0L,
                sizeBytes = (map["sizeBytes"] as? Number)?.toInt() ?: 0,
                encryptedSizeBytes = (map["encryptedSizeBytes"] as? Number)?.toInt() ?: 0,
                hotspotUsersCount = (map["hotspotUsersCount"] as? Number)?.toInt() ?: 0,
                hotspotProfilesCount = (map["hotspotProfilesCount"] as? Number)?.toInt() ?: 0,
                sha256 = map["sha256"]?.toString().orEmpty(),
                isEncrypted = (map["isEncrypted"] as? Boolean) ?: true
            )
        }
    }
}

data class RouterCloudBackupRestored(
    val meta: RouterCloudBackupMeta,
    val rscScript: String
)





