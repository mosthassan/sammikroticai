package com.example.data.sync

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.room.InvalidationTracker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.auth.AppUserRole
import com.example.data.auth.TenantIsolationManager
import com.example.data.local.AppDatabase
import com.example.data.network.NetworkRepository
import com.example.domain.usecase.BackupRestoreUseCase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@Keep
enum class AutoCloudBackupPhase {
    IDLE,
    PENDING_UPLOAD,
    UPLOADING,
    SYNCED,
    WAITING_FOR_NETWORK,
    DISABLED
}

@Keep
data class AutoCloudBackupStatus(
    val phase: AutoCloudBackupPhase = AutoCloudBackupPhase.IDLE,
    val hasPendingChanges: Boolean = false,
    val lastDirtyReason: String = "",
    val lastDirtyAtMs: Long = 0L,
    val lastSuccessAtMs: Long = 0L,
    val lastError: String? = null
)

/**
 * Coordinates smart, battery-friendly, real-time automatic cloud backups for [AppUserRole.NETWORK_OWNER]:
 * 1) Observes Room business tables via [InvalidationTracker] without touching IFRS accounting rules.
 * 2) Receives change signals from Card Studio, Network Config, and Router Profiles repositories.
 * 3) Persists dirty markers + monotonic change sequence on disk to survive crashes/offline periods.
 * 4) Debounces rapid edits (~6s), flushes immediately on `ON_STOP`, and schedules [CloudAutoBackupWorker]
 *    constrained to `NetworkType.CONNECTED` (Wi-Fi or mobile data) so updates upload automatically.
 */
object AutoCloudBackupCoordinator {

    private const val TAG = "AutoCloudBackupCoord"
    private const val SYNC_PREFS_NAME = "sammikrotik_sync_prefs"
    private const val LEGACY_SYNC_PREFS_NAME = "firebase_sync_prefs"
    private const val AUTH_PREFS_NAME = "sammikrotik_auth_prefs"

    private const val KEY_AUTO_SYNC_ENABLED = "auto_sync_enabled"
    private const val KEY_LAST_SYNC_TIMESTAMP = "last_sync_timestamp"
    private const val KEY_DIRTY = "auto_backup_dirty"
    private const val KEY_DIRTY_UID = "auto_backup_dirty_uid"
    private const val KEY_DIRTY_SINCE_MS = "auto_backup_dirty_since_ms"
    private const val KEY_DIRTY_REASON = "auto_backup_dirty_reason"
    private const val KEY_CHANGE_SEQ = "auto_backup_change_seq"
    private const val KEY_LAST_ERROR = "auto_backup_last_error"

    const val DEFAULT_DEBOUNCE_MS = 6_000L
    const val WORKER_SAFETY_DELAY_SECONDS = 12L

    val OBSERVED_ROOM_TABLES: Array<String> = arrayOf(
        "organizations",
        "accounts",
        "parties",
        "treasury_accounts",
        "fiscal_periods",
        "currency_rates",
        "documents",
        "document_items",
        "journal_entries",
        "journal_lines",
        "allocations",
        "assets",
        "depreciation_runs",
        "card_packages",
        "stock_movements"
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val uploadMutex = Mutex()
    private val suppressionDepth = AtomicInteger(0)
    private val lifecycleObserverRegistered = AtomicBoolean(false)
    private val inMemorySeq = AtomicLong(0L)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var debounceJob: Job? = null

    private val attachedDatabases = Collections.synchronizedMap(
        WeakHashMap<AppDatabase, InvalidationTracker.Observer>()
    )

    private val _status = MutableStateFlow(AutoCloudBackupStatus())
    val status: StateFlow<AutoCloudBackupStatus> = _status.asStateFlow()

    // Testability hooks (no-op defaults in production)
    @Volatile
    internal var debounceDelayMs: Long = DEFAULT_DEBOUNCE_MS

    @Volatile
    internal var syncExecutorOverride: (suspend (Context, String) -> Result<String>)? = null

    @Volatile
    internal var workSchedulerOverride: ((Context, Long) -> Unit)? = null

    @Volatile
    internal var authUserUidOverride: ((Context) -> String?)? = null

    @Volatile
    internal var authUserEmailOverride: ((Context) -> String?)? = null

    fun initialize(application: Application, db: AppDatabase? = null) {
        val appCtx = application.applicationContext ?: application
        appContext = appCtx
        syncInMemorySequenceFromPrefs(appCtx)
        refreshStatusFromPrefs(appCtx)

        if (db != null) {
            attachDatabaseObserver(appCtx, db)
        }

        if (lifecycleObserverRegistered.compareAndSet(false, true)) {
            runCatching {
                ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                    override fun onStop(owner: LifecycleOwner) {
                        val ctx = appContext ?: return
                        if (isDirty(ctx) && isAutoSyncEnabled(ctx) && isEligibleOwnerSession(ctx)) {
                            flushDirtyImmediateAndEnqueueWorker(ctx, "lifecycle_on_stop")
                        }
                    }
                })
            }.onFailure {
                lifecycleObserverRegistered.set(false)
            }
        }

        if (isDirty(appCtx) && isAutoSyncEnabled(appCtx) && isEligibleOwnerSession(appCtx)) {
            enqueueWorker(appCtx, initialDelaySeconds = 2L)
        }
    }

    fun attachDatabaseObserver(context: Context, db: AppDatabase) {
        val appCtx = context.applicationContext ?: context
        if (appContext == null) {
            appContext = appCtx
        }
        synchronized(attachedDatabases) {
            if (attachedDatabases.containsKey(db)) return
            val observer = object : InvalidationTracker.Observer(OBSERVED_ROOM_TABLES) {
                override fun onInvalidated(tables: Set<String>) {
                    if (suppressionDepth.get() > 0) return
                    val tableHint = tables.firstOrNull().orEmpty().ifBlank { "room_db" }
                    markDirty(appCtx, "db:$tableHint")
                }
            }
            attachedDatabases[db] = observer
            runCatching {
                db.invalidationTracker.addObserver(observer)
            }.onFailure { err ->
                attachedDatabases.remove(db)
                Log.w(TAG, "Failed to attach Room InvalidationTracker observer: ${err.message}")
            }
        }
    }

    inline fun <T> runSuppressed(block: () -> T): T {
        enterSuppression()
        return try {
            block()
        } finally {
            exitSuppression()
        }
    }

    suspend inline fun <T> runSuppressedSuspend(crossinline block: suspend () -> T): T {
        enterSuppression()
        return try {
            block()
        } finally {
            exitSuppression()
        }
    }

    @PublishedApi
    internal fun enterSuppression() {
        suppressionDepth.incrementAndGet()
    }

    @PublishedApi
    internal fun exitSuppression() {
        suppressionDepth.updateAndGet { curr -> if (curr > 0) curr - 1 else 0 }
    }

    fun isSuppressed(): Boolean = suppressionDepth.get() > 0

    fun isAutoSyncEnabled(context: Context): Boolean {
        val appCtx = context.applicationContext ?: context
        return appCtx.getSharedPreferences(LEGACY_SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_SYNC_ENABLED, true)
    }

    fun isDirty(context: Context): Boolean {
        val appCtx = context.applicationContext ?: context
        return appCtx.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DIRTY, false)
    }

    fun currentChangeSequence(context: Context? = appContext): Long {
        val appCtx = context?.applicationContext ?: appContext
        val prefsSeq = appCtx?.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
            ?.getLong(KEY_CHANGE_SEQ, 0L) ?: 0L
        return maxOf(inMemorySeq.get(), prefsSeq)
    }

    fun isEligibleOwnerSession(context: Context): Boolean {
        val appCtx = context.applicationContext ?: context
        val authPrefs = appCtx.getSharedPreferences(AUTH_PREFS_NAME, Context.MODE_PRIVATE)
        val roleName = authPrefs.getString("user_role", AppUserRole.NETWORK_OWNER.name)
        val role = AppUserRole.fromNameOrDefault(roleName)
        if (role != AppUserRole.NETWORK_OWNER) return false

        val storedEmail = authPrefs.getString("user_email", null)?.trim().orEmpty()
        val onboardingDone = authPrefs.getBoolean("onboarding_complete", false)
        val activeTenantUid = TenantIsolationManager.getActiveTenantUid(appCtx).orEmpty()
        val fbUid = resolveCurrentAuthUid(appCtx).orEmpty()

        // Do not mark pre-onboarding database seed writes as dirty before any owner session exists
        if (!onboardingDone && storedEmail.isBlank() && activeTenantUid.isBlank() && fbUid.isBlank()) {
            return false
        }
        if (fbUid.isNotBlank() && activeTenantUid.isNotBlank() && fbUid != activeTenantUid) {
            return false
        }
        return true
    }

    fun markDirty(
        context: Context,
        reason: String,
        scheduleDebounce: Boolean = true
    ) {
        if (suppressionDepth.get() > 0) return
        val appCtx = context.applicationContext ?: context
        if (appContext == null) appContext = appCtx
        if (!isEligibleOwnerSession(appCtx)) return

        val prefs = appCtx.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val ownerUid = resolveCurrentAuthUid(appCtx)
            ?: TenantIsolationManager.getActiveTenantUid(appCtx)
            ?: ""

        val nextSeq = synchronized(this) {
            val base = maxOf(inMemorySeq.get(), prefs.getLong(KEY_CHANGE_SEQ, 0L))
            val incremented = base + 1L
            inMemorySeq.set(incremented)
            val existingSince = prefs.getLong(KEY_DIRTY_SINCE_MS, 0L)
            val dirtySince = if (prefs.getBoolean(KEY_DIRTY, false) && existingSince > 0L) existingSince else now
            prefs.edit()
                .putBoolean(KEY_DIRTY, true)
                .putString(KEY_DIRTY_UID, ownerUid)
                .putLong(KEY_DIRTY_SINCE_MS, dirtySince)
                .putString(KEY_DIRTY_REASON, reason)
                .putLong(KEY_CHANGE_SEQ, incremented)
                .remove(KEY_LAST_ERROR)
                .commit()
            incremented
        }

        val lastSyncMs = prefs.getLong(KEY_LAST_SYNC_TIMESTAMP, 0L)
        if (!isAutoSyncEnabled(appCtx)) {
            _status.value = AutoCloudBackupStatus(
                phase = AutoCloudBackupPhase.DISABLED,
                hasPendingChanges = true,
                lastDirtyReason = reason,
                lastDirtyAtMs = now,
                lastSuccessAtMs = lastSyncMs,
                lastError = null
            )
            return
        }

        _status.value = AutoCloudBackupStatus(
            phase = AutoCloudBackupPhase.PENDING_UPLOAD,
            hasPendingChanges = true,
            lastDirtyReason = reason,
            lastDirtyAtMs = now,
            lastSuccessAtMs = lastSyncMs,
            lastError = null
        )

        if (scheduleDebounce) {
            scheduleDebouncedUpload(appCtx, reason, nextSeq)
            enqueueWorker(appCtx, initialDelaySeconds = WORKER_SAFETY_DELAY_SECONDS)
        }
    }

    fun onAutoSyncToggled(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext ?: context
        if (appContext == null) appContext = appCtx
        refreshStatusFromPrefs(appCtx)
        if (!enabled) {
            debounceJob?.cancel()
            debounceJob = null
            cancelScheduledWorker(appCtx)
            return
        }
        if (isDirty(appCtx) && isEligibleOwnerSession(appCtx)) {
            val dirtyReason = appCtx.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_DIRTY_REASON, "auto_sync_reenabled")
                .orEmpty()
                .ifBlank { "auto_sync_reenabled" }
            scheduleDebouncedUpload(appCtx, dirtyReason, currentChangeSequence(appCtx), delayOverrideMs = 800L)
            enqueueWorker(appCtx, initialDelaySeconds = 0L)
        }
    }

    fun notifyUploadStarted(context: Context) {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
        _status.value = _status.value.copy(
            phase = AutoCloudBackupPhase.UPLOADING,
            hasPendingChanges = prefs.getBoolean(KEY_DIRTY, _status.value.hasPendingChanges),
            lastSuccessAtMs = maxOf(_status.value.lastSuccessAtMs, prefs.getLong(KEY_LAST_SYNC_TIMESTAMP, 0L)),
            lastError = null
        )
    }

    fun markSyncedSuccess(
        context: Context,
        syncedAtMs: Long,
        capturedChangeSeq: Long
    ) {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
        var hasNewerConcurrentEdits = false

        synchronized(this) {
            val latestSeq = maxOf(inMemorySeq.get(), prefs.getLong(KEY_CHANGE_SEQ, 0L))
            if (latestSeq > capturedChangeSeq) {
                hasNewerConcurrentEdits = true
                prefs.edit()
                    .putBoolean(KEY_DIRTY, true)
                    .putLong(KEY_LAST_SYNC_TIMESTAMP, maxOf(syncedAtMs, prefs.getLong(KEY_LAST_SYNC_TIMESTAMP, 0L)))
                    .remove(KEY_LAST_ERROR)
                    .commit()
            } else {
                prefs.edit()
                    .putBoolean(KEY_DIRTY, false)
                    .remove(KEY_DIRTY_UID)
                    .remove(KEY_DIRTY_SINCE_MS)
                    .remove(KEY_DIRTY_REASON)
                    .remove(KEY_LAST_ERROR)
                    .putLong(KEY_LAST_SYNC_TIMESTAMP, maxOf(syncedAtMs, prefs.getLong(KEY_LAST_SYNC_TIMESTAMP, 0L)))
                    .commit()
            }
        }

        if (hasNewerConcurrentEdits) {
            val reason = prefs.getString(KEY_DIRTY_REASON, "concurrent_edit").orEmpty()
            _status.value = AutoCloudBackupStatus(
                phase = if (isAutoSyncEnabled(appCtx)) AutoCloudBackupPhase.PENDING_UPLOAD else AutoCloudBackupPhase.DISABLED,
                hasPendingChanges = true,
                lastDirtyReason = reason,
                lastDirtyAtMs = prefs.getLong(KEY_DIRTY_SINCE_MS, System.currentTimeMillis()),
                lastSuccessAtMs = syncedAtMs,
                lastError = null
            )
            if (isAutoSyncEnabled(appCtx) && isEligibleOwnerSession(appCtx)) {
                scheduleDebouncedUpload(appCtx, reason, currentChangeSequence(appCtx))
                enqueueWorker(appCtx, initialDelaySeconds = WORKER_SAFETY_DELAY_SECONDS)
            }
        } else {
            cancelScheduledWorker(appCtx)
            _status.value = AutoCloudBackupStatus(
                phase = AutoCloudBackupPhase.SYNCED,
                hasPendingChanges = false,
                lastDirtyReason = "",
                lastDirtyAtMs = 0L,
                lastSuccessAtMs = syncedAtMs,
                lastError = null
            )
        }
    }

    fun markSyncedFromPull(context: Context, syncedAtMs: Long) {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
        synchronized(this) {
            prefs.edit()
                .putBoolean(KEY_DIRTY, false)
                .remove(KEY_DIRTY_UID)
                .remove(KEY_DIRTY_SINCE_MS)
                .remove(KEY_DIRTY_REASON)
                .remove(KEY_LAST_ERROR)
                .putLong(KEY_LAST_SYNC_TIMESTAMP, maxOf(syncedAtMs, prefs.getLong(KEY_LAST_SYNC_TIMESTAMP, 0L)))
                .commit()
        }
        cancelScheduledWorker(appCtx)
        _status.value = AutoCloudBackupStatus(
            phase = AutoCloudBackupPhase.SYNCED,
            hasPendingChanges = false,
            lastDirtyReason = "",
            lastDirtyAtMs = 0L,
            lastSuccessAtMs = syncedAtMs,
            lastError = null
        )
    }

    fun markUploadFailed(
        context: Context,
        errorMessage: String?,
        isOfflineOrTransient: Boolean
    ) {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
        val dirty = prefs.getBoolean(KEY_DIRTY, false)
        val cleanErr = errorMessage?.trim()?.takeIf { it.isNotBlank() }
        if (cleanErr != null) {
            prefs.edit().putString(KEY_LAST_ERROR, cleanErr).apply()
        }
        val autoEnabled = isAutoSyncEnabled(appCtx)
        _status.value = AutoCloudBackupStatus(
            phase = when {
                !autoEnabled -> AutoCloudBackupPhase.DISABLED
                dirty && isOfflineOrTransient -> AutoCloudBackupPhase.WAITING_FOR_NETWORK
                dirty -> AutoCloudBackupPhase.PENDING_UPLOAD
                else -> AutoCloudBackupPhase.IDLE
            },
            hasPendingChanges = dirty,
            lastDirtyReason = prefs.getString(KEY_DIRTY_REASON, "").orEmpty(),
            lastDirtyAtMs = prefs.getLong(KEY_DIRTY_SINCE_MS, 0L),
            lastSuccessAtMs = prefs.getLong(KEY_LAST_SYNC_TIMESTAMP, 0L),
            lastError = cleanErr
        )
    }

    fun flushDirtyImmediateAndEnqueueWorker(context: Context, reason: String = "manual_flush") {
        val appCtx = context.applicationContext ?: context
        debounceJob?.cancel()
        debounceJob = null
        if (!isDirty(appCtx) || !isAutoSyncEnabled(appCtx) || !isEligibleOwnerSession(appCtx)) {
            return
        }
        enqueueWorker(appCtx, initialDelaySeconds = 0L)
        scope.launch {
            executeAutoUploadNow(appCtx, reason)
        }
    }

    /**
     * Best-effort flush of pending automatic backup before sign-out.
     * Returns true if clean or flushed cleanly; false if pending changes remain un-uploaded.
     */
    suspend fun flushBestEffortBeforeSignOut(
        context: Context,
        ownerUidOverride: String? = null
    ): Boolean {
        val appCtx = context.applicationContext ?: context
        debounceJob?.cancel()
        debounceJob = null
        if (!isDirty(appCtx) || !isAutoSyncEnabled(appCtx) || !isEligibleOwnerSession(appCtx)) {
            return true
        }
        val res = executeAutoUploadNow(appCtx, "pre_signout_flush", ownerUidOverride)
        return res.isSuccess
    }

    fun resetForTenantSwitch(context: Context) {
        val appCtx = context.applicationContext ?: context
        debounceJob?.cancel()
        debounceJob = null
        cancelScheduledWorker(appCtx)
        synchronized(this) {
            inMemorySeq.set(0L)
            appCtx.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_DIRTY)
                .remove(KEY_DIRTY_UID)
                .remove(KEY_DIRTY_SINCE_MS)
                .remove(KEY_DIRTY_REASON)
                .remove(KEY_CHANGE_SEQ)
                .remove(KEY_LAST_ERROR)
                .commit()
        }
        _status.value = AutoCloudBackupStatus(phase = AutoCloudBackupPhase.IDLE)
    }

    internal suspend fun executeAutoUploadNow(
        context: Context,
        triggerReason: String,
        ownerUidOverride: String? = null
    ): Result<String> = uploadMutex.withLock {
        val appCtx = context.applicationContext ?: context
        if (!isAutoSyncEnabled(appCtx)) {
            refreshStatusFromPrefs(appCtx)
            return@withLock Result.failure(IllegalStateException("المزامنة التلقائية متوقفة"))
        }
        if (!isEligibleOwnerSession(appCtx)) {
            return@withLock Result.failure(IllegalStateException("الجلسة الحالية ليست جلسة مالك شبكة مؤهلة للنسخ التلقائي"))
        }
        if (!isDirty(appCtx)) {
            refreshStatusFromPrefs(appCtx)
            return@withLock Result.success("البيانات متزامنة بالفعل")
        }

        val capturedSeq = currentChangeSequence(appCtx)
        notifyUploadStarted(appCtx)

        val customExecutor = syncExecutorOverride
        if (customExecutor != null) {
            val res = runCatching { customExecutor(appCtx, triggerReason) }
                .getOrElse { Result.failure(it) }
            if (res.isSuccess) {
                markSyncedSuccess(appCtx, System.currentTimeMillis(), capturedSeq)
            } else {
                val err = res.exceptionOrNull()
                markUploadFailed(appCtx, err?.localizedMessage, isTransientNetworkError(err))
                enqueueWorker(appCtx, initialDelaySeconds = 0L)
            }
            return@withLock res
        }

        val uid = ownerUidOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: resolveCurrentAuthUid(appCtx).orEmpty()
        val email = resolveCurrentAuthEmail(appCtx).orEmpty()
        if (uid.isBlank()) {
            val err = "بانتظار توثيق جلسة Google للنسخ الاحتياطي التلقائي"
            markUploadFailed(appCtx, err, isOfflineOrTransient = true)
            enqueueWorker(appCtx, initialDelaySeconds = 5L)
            return@withLock Result.failure(IllegalStateException(err))
        }

        return@withLock runCatching {
            val db = AppDatabase.getInstance(appCtx)
            val networkRepo = NetworkRepository.getInstance(appCtx)
            val backupUseCase = BackupRestoreUseCase(
                db = db,
                deviceDao = networkRepo,
                networkRepository = networkRepo,
                context = appCtx
            )
            val syncManager = FirestoreSyncManager(
                context = appCtx,
                db = db,
                backupRestoreUseCase = backupUseCase,
                networkRepository = networkRepo,
                activeRoleProvider = { resolveStoredUserRole(appCtx) },
                authUidProvider = { resolveCurrentAuthUid(appCtx) }
            )

            // Flush any queued POS transparency portal snapshots together with backup
            runCatching {
                if (syncManager.getPendingPortalSnapshotParties().isNotEmpty()) {
                    PosPortalSnapshotPublisher.flushPendingPortalSnapshots(
                        context = appCtx,
                        db = db,
                        syncManager = syncManager,
                        ownerUid = uid
                    )
                }
            }

            syncManager.syncPush(
                uid = uid,
                userEmail = email,
                passphrase = "",
                allowAccountKeyFallbackOnMissingPassphrase = true
            )
        }.fold(
            onSuccess = { pushResult ->
                if (pushResult.isSuccess) {
                    // FirestoreSyncManager.syncPush already updates coordinator, ensure capturedSeq honored
                    markSyncedSuccess(appCtx, System.currentTimeMillis(), capturedSeq)
                } else {
                    val err = pushResult.exceptionOrNull()
                    markUploadFailed(appCtx, err?.localizedMessage, isTransientNetworkError(err))
                    enqueueWorker(appCtx, initialDelaySeconds = 0L)
                }
                pushResult
            },
            onFailure = { err ->
                markUploadFailed(appCtx, err.localizedMessage, isTransientNetworkError(err))
                enqueueWorker(appCtx, initialDelaySeconds = 0L)
                Result.failure(err)
            }
        )
    }

    private fun scheduleDebouncedUpload(
        context: Context,
        reason: String,
        expectedSeq: Long,
        delayOverrideMs: Long? = null
    ) {
        val waitMs = (delayOverrideMs ?: debounceDelayMs).coerceAtLeast(50L)
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(waitMs)
            if (currentChangeSequence(context) < expectedSeq) return@launch
            if (!isDirty(context) || !isAutoSyncEnabled(context) || !isEligibleOwnerSession(context)) return@launch
            executeAutoUploadNow(context, "debounce:$reason")
        }
    }

    internal fun enqueueWorker(context: Context, initialDelaySeconds: Long = 0L) {
        val override = workSchedulerOverride
        if (override != null) {
            override(context, initialDelaySeconds)
            return
        }
        runCatching {
            val appCtx = context.applicationContext ?: context
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val builder = OneTimeWorkRequestBuilder<CloudAutoBackupWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            if (initialDelaySeconds > 0L) {
                builder.setInitialDelay(initialDelaySeconds, TimeUnit.SECONDS)
            }
            WorkManager.getInstance(appCtx).enqueueUniqueWork(
                CloudAutoBackupWorker.UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                builder.build()
            )
        }.onFailure { err ->
            Log.w(TAG, "enqueueWorker skipped: ${err.message}")
        }
    }

    private fun cancelScheduledWorker(context: Context) {
        runCatching {
            val appCtx = context.applicationContext ?: context
            WorkManager.getInstance(appCtx).cancelUniqueWork(CloudAutoBackupWorker.UNIQUE_WORK_NAME)
        }
    }

    private fun syncInMemorySequenceFromPrefs(context: Context) {
        val prefs = context.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
        val seq = prefs.getLong(KEY_CHANGE_SEQ, 0L)
        inMemorySeq.updateAndGet { maxOf(it, seq) }
    }

    fun refreshStatusFromPrefs(context: Context) {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(SYNC_PREFS_NAME, Context.MODE_PRIVATE)
        val dirty = prefs.getBoolean(KEY_DIRTY, false)
        val lastSyncMs = prefs.getLong(KEY_LAST_SYNC_TIMESTAMP, 0L)
        val lastDirtyAtMs = prefs.getLong(KEY_DIRTY_SINCE_MS, 0L)
        val lastReason = prefs.getString(KEY_DIRTY_REASON, "").orEmpty()
        val lastErr = prefs.getString(KEY_LAST_ERROR, null)
        val autoEnabled = isAutoSyncEnabled(appCtx)

        val phase = when {
            !autoEnabled -> AutoCloudBackupPhase.DISABLED
            dirty && isTransientErrorText(lastErr) -> AutoCloudBackupPhase.WAITING_FOR_NETWORK
            dirty -> AutoCloudBackupPhase.PENDING_UPLOAD
            lastSyncMs > 0L -> AutoCloudBackupPhase.SYNCED
            else -> AutoCloudBackupPhase.IDLE
        }

        _status.value = AutoCloudBackupStatus(
            phase = phase,
            hasPendingChanges = dirty,
            lastDirtyReason = lastReason,
            lastDirtyAtMs = lastDirtyAtMs,
            lastSuccessAtMs = lastSyncMs,
            lastError = lastErr
        )
    }

    private fun resolveStoredUserRole(context: Context): AppUserRole {
        val authPrefs = context.getSharedPreferences(AUTH_PREFS_NAME, Context.MODE_PRIVATE)
        return AppUserRole.fromNameOrDefault(authPrefs.getString("user_role", AppUserRole.NETWORK_OWNER.name))
    }

    private fun resolveCurrentAuthUid(context: Context): String? {
        authUserUidOverride?.let { return it(context)?.trim()?.takeIf { id -> id.isNotBlank() } }
        return runCatching {
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                FirebaseAuth.getInstance().currentUser?.uid?.trim()?.takeIf { it.isNotBlank() }
            } else null
        }.getOrNull()
    }

    private fun resolveCurrentAuthEmail(context: Context): String? {
        authUserEmailOverride?.let { return it(context)?.trim()?.takeIf { em -> em.isNotBlank() } }
        val fbEmail = runCatching {
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                FirebaseAuth.getInstance().currentUser?.email?.trim()?.takeIf { it.isNotBlank() }
            } else null
        }.getOrNull()
        if (!fbEmail.isNullOrBlank()) return fbEmail
        return context.getSharedPreferences(AUTH_PREFS_NAME, Context.MODE_PRIVATE)
            .getString("user_email", null)?.trim()?.takeIf { it.isNotBlank() }
    }

    internal fun isTransientNetworkError(t: Throwable?): Boolean {
        if (t == null) return false
        if (t is IOException || t is UnknownHostException || t is SocketTimeoutException || t is ConnectException) {
            return true
        }
        if (t is FirebaseFirestoreException) {
            return t.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                t.code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ||
                t.code == FirebaseFirestoreException.Code.ABORTED ||
                t.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED
        }
        return isTransientErrorText(t.message) || (t.cause != null && isTransientNetworkError(t.cause))
    }

    private fun isTransientErrorText(msg: String?): Boolean {
        if (msg.isNullOrBlank()) return false
        val lower = msg.lowercase()
        return lower.contains("unavailable") ||
            lower.contains("offline") ||
            lower.contains("network") ||
            lower.contains("timeout") ||
            lower.contains("unable to resolve host") ||
            lower.contains("failed to connect") ||
            lower.contains("الشبكة") ||
            lower.contains("الإنترنت") ||
            lower.contains("الاتصال")
    }

    internal fun resetTestHooks() {
        debounceJob?.cancel()
        debounceJob = null
        debounceDelayMs = DEFAULT_DEBOUNCE_MS
        syncExecutorOverride = null
        workSchedulerOverride = null
        authUserUidOverride = null
        authUserEmailOverride = null
        suppressionDepth.set(0)
        inMemorySeq.set(0L)
        _status.value = AutoCloudBackupStatus()
    }
}
