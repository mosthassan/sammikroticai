package com.example.domain.network

import android.content.Context
import com.example.data.network.DeviceType
import com.example.data.network.MikrotikApiClient
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterConnectionProfile
import com.example.data.notifications.NotificationRepository
import com.example.data.wifi.remote.LanHttpTransport
import com.example.data.wifi.remote.PrivateLanHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Proactive RF Interference & Link Quality Watchdog.
 *
 * Runs alongside [DeviceOutageWatchdog] exclusively on currently `ONLINE` wireless infrastructure
 * devices (`ACCESS_POINT`, `ROUTER`, `STATION`, `ANTENNA`) using strictly passive read commands
 * (zero subscriber disconnects). Dispatches alerts and recovery confirmations on
 * `NotificationChannels.CHANNEL_NETWORK_OUTAGES` with `DEEP_LINK_SPECTRUM_DEVICE` + `referenceId`.
 */
object RfDegradationWatchdog {

    const val PREFS_NAME = "sammikrotik_rf_watchdog_prefs"
    private const val KEY_RF_MONITORING_ENABLED = "rf_monitoring_enabled"
    private const val KEY_CLOUD_WATCHDOG_ENABLED = "cloud_watchdog_enabled"
    private const val KEY_CLOUD_WATCHDOG_ROUTER_ID = "cloud_watchdog_router_id"

    const val DEFAULT_MUTE_DURATION_MS = 6L * 60L * 60L * 1000L // 6 hours

    private val WATCHABLE_RF_TYPES = setOf(
        DeviceType.ACCESS_POINT,
        DeviceType.ROUTER,
        DeviceType.STATION,
        DeviceType.ANTENNA
    )

    private val cycleMutex = Mutex()

    private val _rfMonitoringEnabled = MutableStateFlow(true)
    val rfMonitoringEnabled: StateFlow<Boolean> = _rfMonitoringEnabled.asStateFlow()

    private val _cloudWatchdogEnabled = MutableStateFlow(false)
    val cloudWatchdogEnabled: StateFlow<Boolean> = _cloudWatchdogEnabled.asStateFlow()

    private val _deviceStatuses = MutableStateFlow<Map<String, DeviceRfStatusSnapshot>>(emptyMap())
    val deviceStatuses: StateFlow<Map<String, DeviceRfStatusSnapshot>> = _deviceStatuses.asStateFlow()

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    val app = context.applicationContext ?: context
                    val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    _rfMonitoringEnabled.value = prefs.getBoolean(KEY_RF_MONITORING_ENABLED, true)
                    _cloudWatchdogEnabled.value = prefs.getBoolean(KEY_CLOUD_WATCHDOG_ENABLED, false)
                    refreshSnapshotsLocked(app)
                    loaded = true
                }
            }
        }
    }

    fun setRfMonitoringEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext ?: context
        ensureLoaded(app)
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_RF_MONITORING_ENABLED, enabled)
            .apply()
        _rfMonitoringEnabled.value = enabled
    }

    fun setCloudWatchdogConfigured(context: Context, enabled: Boolean, routerId: String? = null) {
        val app = context.applicationContext ?: context
        ensureLoaded(app)
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CLOUD_WATCHDOG_ENABLED, enabled)
            .apply {
                if (!routerId.isNullOrBlank()) {
                    putString(KEY_CLOUD_WATCHDOG_ROUTER_ID, routerId.trim())
                }
            }
            .apply()
        _cloudWatchdogEnabled.value = enabled
    }

    fun muteDevice(
        context: Context,
        deviceId: String,
        durationMs: Long = DEFAULT_MUTE_DURATION_MS,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val app = context.applicationContext ?: context
        ensureLoaded(app)
        val store = RfLinkBaselineStore.getInstance(app)
        val existing = store.get(deviceId)
        val until = nowMs + durationMs.coerceAtLeast(60_000L)
        if (existing != null) {
            store.setMutedUntil(deviceId, until)
        } else {
            store.upsert(PerDeviceRollingBaseline(deviceId = deviceId, mutedUntilEpochMs = until))
        }
        refreshSnapshots(app, nowMs)
    }

    fun unmuteDevice(context: Context, deviceId: String, nowMs: Long = System.currentTimeMillis()) {
        val app = context.applicationContext ?: context
        ensureLoaded(app)
        RfLinkBaselineStore.getInstance(app).setMutedUntil(deviceId, 0L)
        refreshSnapshots(app, nowMs)
    }

    fun toggleDeviceMute(context: Context, deviceId: String, nowMs: Long = System.currentTimeMillis()) {
        val app = context.applicationContext ?: context
        ensureLoaded(app)
        val existing = RfLinkBaselineStore.getInstance(app).get(deviceId)
        if (existing != null && existing.isMuted(nowMs)) {
            unmuteDevice(app, deviceId, nowMs)
        } else {
            muteDevice(app, deviceId, DEFAULT_MUTE_DURATION_MS, nowMs)
        }
    }

    fun getBaseline(context: Context, deviceId: String): PerDeviceRollingBaseline? {
        val app = context.applicationContext ?: context
        ensureLoaded(app)
        return RfLinkBaselineStore.getInstance(app).get(deviceId)
    }

    fun resetForTenantSwitch(context: Context) {
        val app = context.applicationContext ?: context
        synchronized(this) {
            runCatching { RfLinkBaselineStore.getInstance(app).clearAllForTenant() }
            runCatching {
                app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .commit()
            }
            _rfMonitoringEnabled.value = true
            _cloudWatchdogEnabled.value = false
            _deviceStatuses.value = emptyMap()
            loaded = false
        }
    }

    /**
     * Evaluates a single externally collected passive sample, updates baseline persistence,
     * refreshes UI state, and dispatches a `CHANNEL_NETWORK_OUTAGES` alert on state transition.
     */
    suspend fun processSample(
        context: Context,
        sample: SafeLinkTelemetrySample,
        routerCpuPercent: Int? = null,
        routerReachable: Boolean = true,
        hourOfDayOverride: Int? = null,
        notificationRepository: NotificationRepository? = null
    ): RfEvaluationOutcome = withContext(Dispatchers.IO) {
        val app = context.applicationContext ?: context
        ensureLoaded(app)
        val store = RfLinkBaselineStore.getInstance(app)
        val existing = store.get(sample.deviceId)
        val outcome = RfDegradationEvaluator.evaluate(
            sample = sample,
            existingBaseline = existing,
            routerCpuPercent = routerCpuPercent,
            routerReachable = routerReachable,
            hourOfDayOverride = hourOfDayOverride
        )
        if (!outcome.evaluation.isSkippedGuard) {
            store.upsert(outcome.updatedBaseline)
            refreshSnapshots(app, sample.capturedAtEpochMs)
        }

        val notifRepo = notificationRepository ?: NotificationRepository(app)
        when (outcome.transition) {
            RfWatchdogTransition.ALERT_DEGRADED -> {
                val title = outcome.notificationTitle
                val body = outcome.notificationBody
                if (!title.isNullOrBlank() && !body.isNullOrBlank()) {
                    notifRepo.dispatchLocalRfAlert(
                        title = title,
                        body = body,
                        isRecovery = false,
                        deviceReferenceId = sample.deviceId.ifBlank { sample.deviceIp }
                    )
                }
            }
            RfWatchdogTransition.RECOVERED -> {
                val title = outcome.notificationTitle
                val body = outcome.notificationBody
                if (!title.isNullOrBlank() && !body.isNullOrBlank()) {
                    notifRepo.dispatchLocalRfAlert(
                        title = title,
                        body = body,
                        isRecovery = true,
                        deviceReferenceId = sample.deviceId.ifBlank { sample.deviceIp }
                    )
                }
            }
            RfWatchdogTransition.NONE -> Unit
        }
        outcome
    }

    /**
     * Invoked by [DeviceOutageWatchdog] at the end of an outage check cycle for wireless devices
     * that are currently confirmed `ONLINE`, while main router is reachable and `routerCpuPercent <= 85`.
     */
    suspend fun evaluateOnlineDevices(
        context: Context,
        onlineDevices: List<NetworkDevice>,
        mainRouterClient: MikrotikApiClient,
        mainRouterProfile: RouterConnectionProfile,
        routerCpuPercent: Int,
        httpTransport: LanHttpTransport = PrivateLanHttpClient
    ) = withContext(Dispatchers.IO) {
        val app = context.applicationContext ?: context
        ensureLoaded(app)
        if (!_rfMonitoringEnabled.value) return@withContext
        if (routerCpuPercent > RfDegradationEvaluator.MAX_SAFE_ROUTER_CPU_PERCENT) return@withContext

        val eligible = onlineDevices.filter { it.deviceType in WATCHABLE_RF_TYPES && it.ipAddress.isNotBlank() }
        if (eligible.isEmpty()) return@withContext

        if (cycleMutex.isLocked) return@withContext
        cycleMutex.withLock {
            val effectiveTransport = if (httpTransport === PrivateLanHttpClient && mainRouterProfile.hasCloudRelayConfig) {
                com.example.data.network.remote.MikrotikClientFactory.resolveLanHttpTransport(mainRouterProfile)
            } else {
                httpTransport
            }
            val notifRepo = NotificationRepository(app)
            val permits = if (mainRouterClient.isCurrentlyUsingCloudTunnel) 1 else 2
            val semaphore = Semaphore(permits)

            coroutineScope {
                eligible.map { device ->
                    async {
                        semaphore.acquire()
                        try {
                            val isMainRouter = device.ipAddress.trim()
                                .equals(mainRouterProfile.host.trim(), ignoreCase = true)
                            val sampleRes = SafeLinkTelemetryCollector.collectForDevice(
                                device = device,
                                mainRouterClient = mainRouterClient,
                                devicePassword = device.password,
                                isMainRouterTarget = isMainRouter,
                                httpTransport = effectiveTransport,
                                mainRouterProfile = mainRouterProfile
                            )
                            val sample = sampleRes.getOrNull() ?: return@async
                            processSample(
                                context = app,
                                sample = sample,
                                routerCpuPercent = routerCpuPercent,
                                routerReachable = true,
                                notificationRepository = notifRepo
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Isolate individual device read failure cleanly
                        } finally {
                            semaphore.release()
                        }
                    }
                }.forEach { it.await() }
            }
        }
    }

    private fun refreshSnapshots(context: Context, nowMs: Long = System.currentTimeMillis()) {
        synchronized(this) {
            refreshSnapshotsLocked(context, nowMs)
        }
    }

    private fun refreshSnapshotsLocked(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val all = RfLinkBaselineStore.getInstance(context).getAll()
        _deviceStatuses.value = all.mapValues { (_, baseline) ->
            RfDegradationEvaluator.toStatusSnapshot(baseline, nowMs)
        }
    }
}
