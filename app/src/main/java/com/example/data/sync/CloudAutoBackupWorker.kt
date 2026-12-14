package com.example.data.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.auth.AppUserRole
import com.example.data.auth.TenantIsolationManager
import com.example.data.local.AppDatabase
import com.example.data.network.NetworkRepository
import com.example.domain.usecase.BackupRestoreUseCase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException

/**
 * Play-compliant WorkManager CoroutineWorker triggered when local modifications await cloud sync
 * and internet connectivity (`NetworkType.CONNECTED` via Wi-Fi or mobile data) becomes available.
 * Enforces NETWORK_OWNER role isolation and flushes both full encrypted backups and pending POS portal snapshots.
 */
class CloudAutoBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!AutoCloudBackupCoordinator.isAutoSyncEnabled(ctx)) {
            return Result.success()
        }
        if (!AutoCloudBackupCoordinator.isEligibleOwnerSession(ctx)) {
            return Result.success()
        }

        val fbUser = runCatching {
            if (FirebaseApp.getApps(ctx).isNotEmpty()) FirebaseAuth.getInstance().currentUser else null
        }.getOrNull()
        val uid = fbUser?.uid?.trim().orEmpty()
        if (uid.isBlank()) {
            // No authenticated Firebase session; do not retry blindly if signed out
            return Result.success()
        }
        val activeTenantUid = TenantIsolationManager.getActiveTenantUid(ctx)
        if (!activeTenantUid.isNullOrBlank() && activeTenantUid != uid) {
            Log.w(TAG, "Skipping auto-backup worker: active tenant UID does not match FirebaseAuth UID")
            return Result.success()
        }

        val authPrefs = ctx.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE)
        val role = AppUserRole.fromNameOrDefault(authPrefs.getString("user_role", AppUserRole.NETWORK_OWNER.name))
        if (role != AppUserRole.NETWORK_OWNER) {
            return Result.success()
        }

        val email = fbUser?.email?.trim().orEmpty()
            .ifBlank { authPrefs.getString("user_email", "").orEmpty().trim() }

        return try {
            val db = AppDatabase.getInstance(ctx)
            val networkRepo = NetworkRepository.getInstance(ctx)
            val backupUseCase = BackupRestoreUseCase(
                db = db,
                deviceDao = networkRepo,
                networkRepository = networkRepo,
                context = ctx
            )
            val syncManager = FirestoreSyncManager(
                context = ctx,
                db = db,
                backupRestoreUseCase = backupUseCase,
                networkRepository = networkRepo,
                activeRoleProvider = { role },
                authUidProvider = { uid }
            )

            // 1. Flush any offline-queued POS transparency snapshots first/alongside
            if (syncManager.getPendingPortalSnapshotParties().isNotEmpty()) {
                runCatching {
                    PosPortalSnapshotPublisher.flushPendingPortalSnapshots(
                        context = ctx,
                        db = db,
                        syncManager = syncManager,
                        ownerUid = uid
                    )
                }
            }

            // 2. Push pending device-level updates if needed
            if (networkRepo.hasPendingCloudSync() && !AutoCloudBackupCoordinator.isDirty(ctx)) {
                runCatching { networkRepo.syncDevicesToCloudNow(ownerUidOverride = uid) }
            }

            // 3. Push full chunked encrypted backup if local changes are still pending
            if (!AutoCloudBackupCoordinator.isDirty(ctx)) {
                AutoCloudBackupCoordinator.refreshStatusFromPrefs(ctx)
                return Result.success()
            }

            val capturedSeq = AutoCloudBackupCoordinator.currentChangeSequence(ctx)
            AutoCloudBackupCoordinator.notifyUploadStarted(ctx)

            val pushRes = syncManager.syncPush(
                uid = uid,
                userEmail = email,
                passphrase = "",
                allowAccountKeyFallbackOnMissingPassphrase = true
            )

            if (pushRes.isSuccess) {
                AutoCloudBackupCoordinator.markSyncedSuccess(ctx, System.currentTimeMillis(), capturedSeq)
                Result.success()
            } else {
                val err = pushRes.exceptionOrNull()
                val isPermissionDenied = (err as? FirebaseFirestoreException)?.code ==
                    FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    err?.message?.contains("PERMISSION_DENIED", ignoreCase = true) == true
                val isTransient = !isPermissionDenied && AutoCloudBackupCoordinator.isTransientNetworkError(err)

                AutoCloudBackupCoordinator.markUploadFailed(ctx, err?.localizedMessage, isTransient)
                if (isTransient) {
                    Result.retry()
                } else {
                    Result.failure()
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "CloudAutoBackupWorker failed: ${t.message}")
            val isTransient = AutoCloudBackupCoordinator.isTransientNetworkError(t)
            AutoCloudBackupCoordinator.markUploadFailed(ctx, t.localizedMessage, isTransient)
            if (isTransient) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "sam_cloud_auto_backup"
        private const val TAG = "CloudAutoBackupWorker"
    }
}
