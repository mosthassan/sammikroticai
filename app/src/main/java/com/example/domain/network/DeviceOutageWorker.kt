package com.example.domain.network

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Battery-friendly background periodic Worker for infrastructure outage checks (every 15m).
 * Complies with Google Play policies using WorkManager instead of a sticky foreground service.
 */
class DeviceOutageWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val cfg = DeviceOutageWatchdog.ensureLoaded(applicationContext)
            if (!cfg.enabled || !cfg.backgroundWorkerEnabled) {
                return Result.success()
            }
            DeviceOutageWatchdog.runWatchdogCycle(applicationContext, forceManual = false)
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "Background outage check finished with warning: ${e.message}")
            Result.success()
        }
    }

    companion object {
        private const val TAG = "DeviceOutageWorker"
    }
}

/**
 * Coordinates both foreground lifecycle polling (while app is open) and WorkManager periodic scheduling.
 */
object DeviceOutageScheduler {

    const val UNIQUE_WORK_NAME = "sam_device_outage_watchdog"
    private const val TAG = "DeviceOutageScheduler"

    private val foregroundScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var foregroundLoopJob: Job? = null
    @Volatile
    private var isInitialized = false

    fun initialize(application: Application) {
        if (isInitialized) return
        synchronized(this) {
            if (isInitialized) return
            isInitialized = true
            val cfg = DeviceOutageWatchdog.ensureLoaded(application)
            syncWorkManagerSchedule(application, cfg)

            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    startForegroundLoopIfEnabled(application)
                }

                override fun onStop(owner: LifecycleOwner) {
                    stopForegroundLoop()
                }
            })
        }
    }

    private fun isCloudRouteActive(context: Context): Boolean {
        return runCatching {
            val app = context.applicationContext ?: context
            val repo = com.example.data.network.RouterProfilesRepository.getInstance(app)
            val activeProfile = repo.resolveActiveProfile() ?: repo.profiles.value.firstOrNull()
            val resolver = com.example.data.network.remote.SmartAutoRouteResolver.default(app)
            com.example.data.network.remote.CloudMonitoringThrottlePolicy.isProfileLikelyUsingCloudRoute(
                profile = activeProfile,
                resolver = resolver
            )
        }.getOrDefault(false)
    }

    fun syncWorkManagerSchedule(context: Context, config: OutageWatchdogConfig) {
        val app = context.applicationContext ?: context
        val workIntervalMinutes = com.example.data.network.remote.CloudMonitoringThrottlePolicy
            .watchdogWorkManagerIntervalMinutes(isCloudRouteActive(app))
        runCatching {
            val wm = WorkManager.getInstance(app)
            if (config.enabled && config.backgroundWorkerEnabled) {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val request = PeriodicWorkRequestBuilder<DeviceOutageWorker>(
                    workIntervalMinutes,
                    TimeUnit.MINUTES
                )
                    .setConstraints(constraints)
                    .build()
                wm.enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request
                )
            } else {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
            }
        }.onFailure { err ->
            Log.w(TAG, "WorkManager schedule sync skipped: ${err.message}")
        }

        if (config.enabled) {
            startForegroundLoopIfEnabled(app)
        } else {
            stopForegroundLoop()
        }
    }

    private fun startForegroundLoopIfEnabled(context: Context) {
        val cfg = DeviceOutageWatchdog.ensureLoaded(context)
        if (!cfg.enabled) return
        if (foregroundLoopJob?.isActive == true) return

        foregroundLoopJob = foregroundScope.launch {
            while (isActive) {
                val latestCfg = DeviceOutageWatchdog.ensureLoaded(context)
                if (!latestCfg.enabled) break
                val intervalMs = com.example.data.network.remote.CloudMonitoringThrottlePolicy
                    .watchdogForegroundIntervalMs(
                        configuredMinutes = latestCfg.foregroundIntervalMinutes,
                        isCloudRoute = isCloudRouteActive(context)
                    )
                val lastRun = DeviceOutageWatchdog.summary.value.lastRunAtEpochMs
                val elapsed = (System.currentTimeMillis() - lastRun).coerceAtLeast(0L)
                if (lastRun == 0L || elapsed >= intervalMs) {
                    DeviceOutageWatchdog.runWatchdogCycle(context, forceManual = false)
                }
                delay(intervalMs)
            }
        }
    }

    private fun stopForegroundLoop() {
        foregroundLoopJob?.cancel()
        foregroundLoopJob = null
    }
}
