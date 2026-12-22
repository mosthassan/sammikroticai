package com.example.data.auth

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.example.data.card.CardStudioRepository
import com.example.data.local.AppDatabase
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterProfilesRepository
import com.example.data.notifications.NotificationRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class PendingUnsyncedChangesOnSwitchException(
    val previousUid: String,
    val targetUid: String,
    message: String = "توجد تعديلات محلية على أجهزة الشبكة لم تُرفع للسحابة بعد قبل تبديل الحساب."
) : IllegalStateException(message)

/**
 * Enforces strict local multi-tenant workspace isolation across:
 * 1. Room SQLite accounting database (wipes all tenant ledger/document/party/package records while
 *    preserving the IFRS immutable trigger framework and clean empty Chart of Accounts).
 * 2. Local JSON repositories (`NetworkRepository`, `RouterProfilesRepository`, `CardStudioRepository`).
 * 3. Tenant-scoped SharedPreferences (sync state, backup passphrase, terminal history, pending POS
 *    wallet dispatches, notifications cache, outage watchdog state).
 * 4. Cached exported PDFs/CSVs and diagnostic files.
 *
 * Whenever a user signs out OR signs in under a different Firebase Auth UID (`storedUid != newUid`),
 * the local workspace is atomically wiped before any screen renders the new tenant's session.
 */
object TenantIsolationManager {

    private const val TAG = "TenantIsolationManager"
    private const val PREFS_NAME = "sammikrotik_tenant_isolation_prefs"
    private const val KEY_ACTIVE_TENANT_UID = "active_tenant_uid"
    private const val NETWORK_PREFS_NAME = "sammikrotik_network_prefs"
    private const val KEY_PENDING_DEVICES_CLOUD_SYNC = "pending_devices_cloud_sync"

    private val isolationMutex = Mutex()

    private val TENANT_PREFS_FILES = listOf(
        "sammikrotik_network_prefs",
        "sammikrotik_router_profiles_prefs",
        "sammikrotik_notifications_prefs",
        "sammikrotik_sync_prefs",
        "firebase_sync_prefs",
        "sammikrotik_secure_passphrase_prefs",
        "local_backup_prefs",
        "google_auth_prefs",
        "sam_router_terminal_prefs",
        "sam_pos_wallet_pending_dispatch",
        "sammikrotik_outage_watchdog_prefs",
        "sammikrotik_rf_watchdog_prefs",
        "sammikrotik_card_template_sync_prefs",
        "sam_ai_encrypted_prefs",
        "sam_ai_prefs_fallback",
        "sam_ai_knowledge_cache"
    )

    private val TENANT_JSON_FILES = listOf(
        "network_config.json",
        "network_devices.json",
        "network_devices.json.bak",
        "network_subnets.json",
        "router_connection_profiles.json",
        "card_templates.json",
        "card_templates.json.bak",
        "card_batches.json",
        "card_batches.json.bak",
        "card_batch_injection_state.log",
        "channel_change_history.json",
        "channel_change_history.json.bak",
        "rf_link_baselines.json",
        "rf_link_baselines.json.bak",
        "pending_wallet_vouchers_queue.json",
        "pending_voucher_transfers_queue.json"
    )

    private val TENANT_DIRS = listOf(
        "card_templates",
        "network_diagnostics",
        "backups"
    )

    fun getActiveTenantUid(context: Context): String? {
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_ACTIVE_TENANT_UID, null)?.trim()?.takeIf { it.isNotBlank() }
    }

    fun isCrossTenantSwitch(context: Context, targetUid: String): Boolean {
        val cleanUid = targetUid.trim()
        if (cleanUid.isBlank() || cleanUid.startsWith("LOCAL_", ignoreCase = true)) return false
        val storedUid = getActiveTenantUid(context)
        return !storedUid.isNullOrBlank() && storedUid != cleanUid
    }

    fun hasPendingDeviceSync(
        context: Context,
        networkRepository: NetworkRepository? = null
    ): Boolean {
        if (networkRepository?.hasPendingCloudSync() == true) return true
        if (NetworkRepository.peekInstanceOrNull()?.hasPendingCloudSync() == true) return true
        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences(NETWORK_PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_PENDING_DEVICES_CLOUD_SYNC, false)
    }

    fun setActiveTenantUid(context: Context, uid: String) {
        val clean = uid.trim()
        if (clean.isBlank()) return
        val appCtx = context.applicationContext ?: context
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_TENANT_UID, clean)
            .commit()
    }

    fun clearActiveTenantUid(context: Context) {
        val appCtx = context.applicationContext ?: context
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ACTIVE_TENANT_UID)
            .commit()
    }

    /**
     * Checks if the local workspace currently belongs to a different tenant UID.
     * - If `storedUid` exists and differs from `newUid`:
     *   - When `blockOnPendingDeviceSync == true` and unsynced local device changes exist, throws
     *     [PendingUnsyncedChangesOnSwitchException] WITHOUT wiping or changing the active tenant UID.
     *   - Otherwise atomically wipes the previous tenant's local workspace before binding `newUid`
     *     and returns `true`.
     * - If no tenant UID was recorded yet (first launch or upgrade from legacy single-user install),
     *   binds `newUid` without wiping local data and returns `false`.
     * - If `storedUid == newUid`, keeps the workspace intact and returns `false`.
     */
    suspend fun ensureWorkspaceBoundToTenant(
        context: Context,
        newUid: String,
        db: AppDatabase,
        networkRepository: NetworkRepository? = null,
        routerProfilesRepository: RouterProfilesRepository? = null,
        cardStudioRepository: CardStudioRepository? = null,
        notificationRepository: NotificationRepository? = null,
        licenseManager: com.example.util.LicenseManager? = null,
        blockOnPendingDeviceSync: Boolean = false
    ): Boolean = isolationMutex.withLock {
        val cleanUid = newUid.trim()
        if (cleanUid.isBlank() || cleanUid.startsWith("LOCAL_", ignoreCase = true)) {
            return@withLock false
        }
        val storedUid = getActiveTenantUid(context)
        if (!storedUid.isNullOrBlank() && storedUid != cleanUid) {
            if (blockOnPendingDeviceSync && hasPendingDeviceSync(context, networkRepository)) {
                Log.w(TAG, "Blocked cross-tenant workspace wipe due to pending unsynced device edits.")
                throw PendingUnsyncedChangesOnSwitchException(
                    previousUid = storedUid,
                    targetUid = cleanUid
                )
            }
            Log.i(TAG, "Cross-tenant login detected; wiping local workspace before switching tenant.")
            wipeLocalTenantWorkspaceLocked(
                context = context,
                db = db,
                networkRepository = networkRepository,
                routerProfilesRepository = routerProfilesRepository,
                cardStudioRepository = cardStudioRepository,
                notificationRepository = notificationRepository,
                licenseManager = licenseManager,
                clearActiveBinding = false
            )
            setActiveTenantUid(context, cleanUid)
            return@withLock true
        }
        if (storedUid.isNullOrBlank()) {
            setActiveTenantUid(context, cleanUid)
        }
        false
    }

    /**
     * Atomically wipes all local tenant financial records, network devices/configs, router profiles,
     * card templates/batches, notifications, exported cache files, and tenant SharedPreferences.
     * Re-installs IFRS SQLite immutability triggers and re-seeds ONLY the clean standard IFRS
     * Chart of Accounts, zero-balance treasuries, and an uninitialized blank organization.
     */
    suspend fun wipeLocalTenantWorkspace(
        context: Context,
        db: AppDatabase,
        networkRepository: NetworkRepository? = null,
        routerProfilesRepository: RouterProfilesRepository? = null,
        cardStudioRepository: CardStudioRepository? = null,
        notificationRepository: NotificationRepository? = null,
        licenseManager: com.example.util.LicenseManager? = null,
        clearActiveBinding: Boolean = true
    ) = isolationMutex.withLock {
        wipeLocalTenantWorkspaceLocked(
            context = context,
            db = db,
            networkRepository = networkRepository,
            routerProfilesRepository = routerProfilesRepository,
            cardStudioRepository = cardStudioRepository,
            notificationRepository = notificationRepository,
            licenseManager = licenseManager,
            clearActiveBinding = clearActiveBinding
        )
    }

    private suspend fun wipeLocalTenantWorkspaceLocked(
        context: Context,
        db: AppDatabase,
        networkRepository: NetworkRepository?,
        routerProfilesRepository: RouterProfilesRepository?,
        cardStudioRepository: CardStudioRepository?,
        notificationRepository: NotificationRepository?,
        licenseManager: com.example.util.LicenseManager?,
        clearActiveBinding: Boolean
    ) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext ?: context
        com.example.data.sync.AutoCloudBackupCoordinator.runSuppressedSuspend {
            // 1. Stop realtime listeners & clear in-memory caches immediately
            runCatching { notificationRepository?.clearLocalCacheAndStop() }
            runCatching { com.example.domain.network.VlanTelemetryService.invalidateCache() }
            runCatching { com.example.domain.network.DeviceOutageWatchdog.resetForTenantSwitch(appCtx) }
            runCatching { com.example.domain.network.RfDegradationWatchdog.resetForTenantSwitch(appCtx) }
            runCatching { com.example.data.wifi.remote.RemoteSpectrumSessionCache.clearAll() }
            runCatching { com.example.util.DeviceCloudPasswordCrypto.clearKeyCache() }
            runCatching { com.example.ui.screens.RemoteDeviceBrowserLauncher.dismiss() }
            runCatching { com.example.data.network.remote.LocalLoopbackProxyRegistry.closeAll() }
            runCatching { com.example.data.network.remote.ActiveTunnelRegistry.closeAllActiveTunnels("tenant_wipe") }
            runCatching { com.example.data.network.remote.MikrotikClientFactory.clearActiveSessionConnectModes() }
            runCatching { com.example.data.network.remote.SmartAutoRouteResolver.clearDefaultCache() }
            runCatching {
                com.example.core.model.CurrencyCode.FUNCTIONAL = com.example.core.model.CurrencyCode.YER
                com.example.core.model.RateZone.DEFAULT = com.example.core.model.RateZone.SANAA
            }

            // 2. Atomically reset Room database to a pristine IFRS empty state
            db.withTransaction {
                val sdb = db.openHelper.writableDatabase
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
                sdb.execSQL("DELETE FROM currency_rates")
                sdb.execSQL("DELETE FROM number_sequences")
                sdb.execSQL("DELETE FROM audit_log")
                sdb.execSQL("DELETE FROM idempotency_keys")
                sdb.execSQL("DELETE FROM ai_training_examples")
                sdb.execSQL("DELETE FROM organizations")
                sdb.execSQL("DELETE FROM accounts")

                AppDatabase.installTriggers(sdb)
                AppDatabase.seedDefaultData(sdb)
            }

            // 3. Reset in-memory repositories & their disk files
            runCatching { networkRepository?.resetForNewTenant() }
            runCatching {
                NetworkRepository.peekInstanceOrNull()
                    ?.takeIf { it !== networkRepository }
                    ?.resetForNewTenant()
            }
            runCatching { routerProfilesRepository?.resetForNewTenant() }
            runCatching { cardStudioRepository?.resetForNewTenant() }
            runCatching { com.example.data.wifi.remote.RemoteSpectrumSessionCache.clearAll() }
            runCatching { com.example.data.wifi.ChannelChangeHistoryStore.peekInstanceOrNull()?.clearAllForTenant() }

            // 4. Delete any leftover tenant JSON files and directories
            TENANT_JSON_FILES.forEach { fileName ->
                runCatching {
                    val f = File(appCtx.filesDir, fileName)
                    if (f.exists()) f.delete()
                }
            }
            TENANT_DIRS.forEach { dirName ->
                runCatching {
                    val d = File(appCtx.filesDir, dirName)
                    if (d.exists()) d.deleteRecursively()
                }
            }
            listOf(
                "docs",
                "exports",
                "cards_pdf",
                "backups",
                "scripts",
                "mikrotik_scripts",
                "receipt_staging"
            ).forEach { cacheSubDir ->
                runCatching {
                    val d = File(appCtx.cacheDir, cacheSubDir)
                    if (d.exists()) d.deleteRecursively()
                }
            }

            // 5. Clear all tenant-scoped SharedPreferences & cached subscription state
            runCatching {
                val activeLm = licenseManager ?: com.example.util.LicenseManager(appCtx)
                activeLm.currentUserEmail = null
                activeLm.deactivateLicense()
            }
            TENANT_PREFS_FILES.forEach { prefsName ->
                runCatching {
                    if (prefsName == "sam_ai_encrypted_prefs") {
                        appCtx.deleteSharedPreferences(prefsName)
                    } else {
                        appCtx.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
                            .edit()
                            .clear()
                            .commit()
                    }
                }
            }

            runCatching { com.example.data.sync.AutoCloudBackupCoordinator.resetForTenantSwitch(appCtx) }

            if (clearActiveBinding) {
                clearActiveTenantUid(appCtx)
            }
        }
    }
}
