package com.example.data.update

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.core.firebase.FirebaseInitializer
import com.example.domain.update.AppVersionControlConfig
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight app-global manager for Firestore `app_config/version_control`.
 *
 * - Loads cached configuration instantaneously (0 ms startup wait).
 * - Fetches latest values from Firestore with a short bounded timeout (4.5s).
 * - Offline/network errors never block healthy app versions.
 * - Uses its own global SharedPreferences so sign-out/account switching never clears version enforcement.
 */
class AppVersionControlManager internal constructor(
    context: Context,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val remoteFetcher: (suspend () -> RemoteFetchResult)? = null
) {
    sealed interface RemoteFetchResult {
        data class Found(val data: Map<String, Any?>) : RemoteFetchResult
        data object Missing : RemoteFetchResult
        data class Error(val cause: Throwable?) : RemoteFetchResult
    }

    private val appContext: Context = context.applicationContext ?: context
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(loadFromCache())
    val config: StateFlow<AppVersionControlConfig> = _config.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    @Volatile
    private var lastAttemptEpochMs: Long = 0L

    private val refreshInFlight = AtomicBoolean(false)

    fun isForceUpdateRequired(
        currentVersionCode: Long = BuildConfig.VERSION_CODE.toLong()
    ): Boolean = _config.value.isForceUpdateRequired(currentVersionCode)

    suspend fun refreshIfStale(
        minIntervalMs: Long = DEFAULT_REFRESH_THROTTLE_MS,
        force: Boolean = false
    ): AppVersionControlConfig = withContext(Dispatchers.IO) {
        val now = clockMs()
        if (!force && lastAttemptEpochMs > 0L && (now - lastAttemptEpochMs) in 0 until minIntervalMs) {
            return@withContext _config.value
        }
        refreshFromCloud()
    }

    suspend fun refreshFromCloud(): AppVersionControlConfig = withContext(Dispatchers.IO) {
        if (!refreshInFlight.compareAndSet(false, true)) {
            return@withContext _config.value
        }
        lastAttemptEpochMs = clockMs()
        _isRefreshing.value = true
        try {
            val result = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                if (remoteFetcher != null) {
                    remoteFetcher.invoke()
                } else {
                    fetchFromFirestore()
                }
            } ?: RemoteFetchResult.Error(null)

            when (result) {
                is RemoteFetchResult.Found -> {
                    val parsed = AppVersionControlConfig.fromMap(
                        map = result.data,
                        syncedAtEpochMs = clockMs()
                    )
                    saveToCache(parsed)
                    _config.value = parsed
                    parsed
                }
                RemoteFetchResult.Missing -> {
                    // Document explicitly absent: ensure no stale force-update flag stays stuck forever.
                    val cleared = AppVersionControlConfig(
                        minRequiredVersionCode = 0L,
                        latestVersionCode = 0L,
                        forceUpdateEnabled = false,
                        lastSyncedAtEpochMs = clockMs()
                    )
                    saveToCache(cleared)
                    _config.value = cleared
                    cleared
                }
                is RemoteFetchResult.Error -> {
                    result.cause?.let {
                        Log.w(TAG, "refreshFromCloud fallback to cache: ${it.message}")
                    }
                    _config.value
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "refreshFromCloud unexpected error: ${e.message}")
            _config.value
        } finally {
            _isRefreshing.value = false
            refreshInFlight.set(false)
        }
    }

    private suspend fun fetchFromFirestore(): RemoteFetchResult {
        return try {
            FirebaseInitializer.ensureInitialized(appContext)
            val snapshot = FirebaseFirestore.getInstance()
                .document(AppVersionControlConfig.DOCUMENT_PATH)
                .get(Source.SERVER)
                .await()
            val data = snapshot.data
            if (snapshot.exists() && data != null) {
                RemoteFetchResult.Found(data)
            } else {
                RemoteFetchResult.Missing
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RemoteFetchResult.Error(e)
        }
    }

    private fun loadFromCache(): AppVersionControlConfig {
        if (!prefs.contains(KEY_FORCE_ENABLED) && !prefs.contains(KEY_MIN_CODE)) {
            return AppVersionControlConfig()
        }
        return AppVersionControlConfig(
            minRequiredVersionCode = prefs.getLong(KEY_MIN_CODE, 0L).coerceAtLeast(0L),
            latestVersionCode = prefs.getLong(KEY_LATEST_CODE, 0L).coerceAtLeast(0L),
            forceUpdateEnabled = prefs.getBoolean(KEY_FORCE_ENABLED, false),
            updateTitle = prefs.getString(KEY_TITLE, null)?.takeIf { it.isNotBlank() }
                ?: AppVersionControlConfig.DEFAULT_TITLE_AR,
            updateMessage = prefs.getString(KEY_MESSAGE, null)?.takeIf { it.isNotBlank() }
                ?: AppVersionControlConfig.DEFAULT_MESSAGE_AR,
            playStoreUrl = prefs.getString(KEY_STORE_URL, null)?.takeIf {
                it.isNotBlank() && AppVersionControlConfig.isAllowedStoreUrl(it)
            } ?: AppVersionControlConfig.DEFAULT_MARKET_URL,
            lastSyncedAtEpochMs = prefs.getLong(KEY_SYNCED_AT, 0L)
        )
    }

    private fun saveToCache(config: AppVersionControlConfig) {
        prefs.edit()
            .putLong(KEY_MIN_CODE, config.minRequiredVersionCode)
            .putLong(KEY_LATEST_CODE, config.latestVersionCode)
            .putBoolean(KEY_FORCE_ENABLED, config.forceUpdateEnabled)
            .putString(KEY_TITLE, config.updateTitle)
            .putString(KEY_MESSAGE, config.updateMessage)
            .putString(KEY_STORE_URL, config.playStoreUrl)
            .putLong(KEY_SYNCED_AT, config.lastSyncedAtEpochMs)
            .apply()
    }

    companion object {
        private const val TAG = "AppVersionControlMgr"
        private const val PREFS_NAME = "sammikrotik_version_control_prefs"
        private const val KEY_MIN_CODE = "min_required_version_code"
        private const val KEY_LATEST_CODE = "latest_version_code"
        private const val KEY_FORCE_ENABLED = "force_update_enabled"
        private const val KEY_TITLE = "update_title"
        private const val KEY_MESSAGE = "update_message"
        private const val KEY_STORE_URL = "play_store_url"
        private const val KEY_SYNCED_AT = "last_synced_at_epoch_ms"

        const val FETCH_TIMEOUT_MS = 4_500L
        const val DEFAULT_REFRESH_THROTTLE_MS = 60_000L

        @Volatile
        private var INSTANCE: AppVersionControlManager? = null

        fun getInstance(context: Context): AppVersionControlManager {
            val appCtx = context.applicationContext ?: context
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AppVersionControlManager(appCtx).also { INSTANCE = it }
            }
        }
    }
}
