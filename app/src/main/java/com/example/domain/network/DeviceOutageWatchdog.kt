package com.example.domain.network

import android.content.Context
import com.example.data.network.DeviceStatus
import com.example.data.network.MikrotikApiClient
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterNeighborDevice
import com.example.data.network.RouterProfilesRepository
import com.example.data.notifications.NotificationRepository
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
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Smart Infrastructure Outage Watchdog.
 *
 * Isolates real network infrastructure (Routers, APs, Sectors, Switches, Antennas,
 * and verified MikroTik Neighbors) from end-user subscriber IPs, applies a persisted
 * consecutive-failure debounce state machine, and dispatches outage/recovery alerts.
 */
object DeviceOutageWatchdog {

    private const val PREFS_NAME = "sammikrotik_outage_watchdog_prefs"
    private const val KEY_CONFIG = "watchdog_config_json"
    private const val KEY_STATES = "watchdog_states_json"
    private const val KEY_SUMMARY = "watchdog_summary_json"

    private val cycleMutex = Mutex()

    private val _config = MutableStateFlow(OutageWatchdogConfig())
    val config: StateFlow<OutageWatchdogConfig> = _config.asStateFlow()

    private val _summary = MutableStateFlow(WatchdogRuntimeSummary())
    val summary: StateFlow<WatchdogRuntimeSummary> = _summary.asStateFlow()

    private val _targetStates = MutableStateFlow<Map<String, MonitoredTargetState>>(emptyMap())
    val targetStates: StateFlow<Map<String, MonitoredTargetState>> = _targetStates.asStateFlow()

    @Volatile
    private var loadedFromPrefs = false

    fun ensureLoaded(context: Context): OutageWatchdogConfig {
        if (!loadedFromPrefs) {
            synchronized(this) {
                if (!loadedFromPrefs) {
                    val app = context.applicationContext ?: context
                    val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    _config.value = readConfig(prefs)
                    _targetStates.value = readStates(prefs)
                    _summary.value = readSummary(prefs)
                    loadedFromPrefs = true
                }
            }
        }
        return _config.value
    }

    fun updateConfig(
        context: Context,
        transform: (OutageWatchdogConfig) -> OutageWatchdogConfig
    ): OutageWatchdogConfig {
        val app = context.applicationContext ?: context
        val current = ensureLoaded(app)
        val updated = transform(current).let { cfg ->
            cfg.copy(
                failureThreshold = cfg.failureThreshold.coerceIn(2, 5),
                foregroundIntervalMinutes = cfg.foregroundIntervalMinutes.coerceIn(1, 15)
            )
        }
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        writeConfig(prefs, updated)
        _config.value = updated
        DeviceOutageScheduler.syncWorkManagerSchedule(app, updated)
        return updated
    }

    fun toggleMuteTarget(context: Context, targetKey: String) {
        updateConfig(context) { cfg ->
            val nextMuted = if (targetKey in cfg.mutedTargetKeys) {
                cfg.mutedTargetKeys - targetKey
            } else {
                cfg.mutedTargetKeys + targetKey
            }
            cfg.copy(mutedTargetKeys = nextMuted)
        }
    }

    fun resetForTenantSwitch(context: Context) {
        val app = context.applicationContext ?: context
        synchronized(this) {
            val defaultCfg = OutageWatchdogConfig()
            _config.value = defaultCfg
            _targetStates.value = emptyMap()
            _summary.value = WatchdogRuntimeSummary()
            loadedFromPrefs = false
            runCatching {
                app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .commit()
            }
            runCatching {
                DeviceOutageScheduler.syncWorkManagerSchedule(app, defaultCfg.copy(enabled = false))
            }
        }
    }

    /**
     * Pure consecutive-failure debounce + recovery transition evaluator.
     */
    internal fun evaluateCheckOutcome(
        previous: MonitoredTargetState?,
        target: WatchableInfraTarget,
        isReachable: Boolean,
        latencyMs: Double?,
        nowMs: Long,
        failureThreshold: Int,
        notifyOnRecovery: Boolean
    ): Pair<MonitoredTargetState, OutageTransitionEvent?> {
        val safeThreshold = failureThreshold.coerceIn(2, 5)
        if (isReachable) {
            val wasOutage = previous?.isOutageActive == true
            val startedAt = previous?.outageStartedAtEpochMs ?: 0L
            val nextState = MonitoredTargetState(
                targetKey = target.targetKey,
                name = target.name,
                ipAddress = target.ipAddress,
                consecutiveFailures = 0,
                isOutageActive = false,
                outageStartedAtEpochMs = 0L,
                lastCheckedAtEpochMs = nowMs,
                lastLatencyMs = latencyMs
            )
            val event = if (wasOutage && notifyOnRecovery && startedAt > 0L) {
                OutageTransitionEvent.Recovered(
                    target = target,
                    downtimeMs = (nowMs - startedAt).coerceAtLeast(0L),
                    latencyMs = latencyMs
                )
            } else null
            return nextState to event
        }

        val nextFailures = (previous?.consecutiveFailures ?: 0) + 1
        return if (previous?.isOutageActive == true) {
            // Already alerted for this outage episode — retain original outage timestamp cleanly
            previous.copy(
                name = target.name,
                ipAddress = target.ipAddress,
                consecutiveFailures = nextFailures,
                lastCheckedAtEpochMs = nowMs
            ) to null
        } else if (nextFailures >= safeThreshold) {
            val startedAt = previous?.outageStartedAtEpochMs?.takeIf { it > 0L } ?: nowMs
            val nextState = MonitoredTargetState(
                targetKey = target.targetKey,
                name = target.name,
                ipAddress = target.ipAddress,
                consecutiveFailures = nextFailures,
                isOutageActive = true,
                outageStartedAtEpochMs = startedAt,
                lastCheckedAtEpochMs = nowMs,
                lastLatencyMs = previous?.lastLatencyMs
            )
            val event = OutageTransitionEvent.OutageConfirmed(
                target = target,
                consecutiveFailures = nextFailures,
                lastKnownLatencyMs = previous?.lastLatencyMs
            )
            nextState to event
        } else {
            // Silent debouncing (Suspected state) — wait for next check before alerting
            val nextState = MonitoredTargetState(
                targetKey = target.targetKey,
                name = target.name,
                ipAddress = target.ipAddress,
                consecutiveFailures = nextFailures,
                isOutageActive = false,
                outageStartedAtEpochMs = 0L,
                lastCheckedAtEpochMs = nowMs,
                lastLatencyMs = previous?.lastLatencyMs
            )
            nextState to null
        }
    }

    suspend fun runWatchdogCycle(
        context: Context,
        forceManual: Boolean = false
    ): WatchdogRuntimeSummary = withContext(Dispatchers.IO) {
        val app = context.applicationContext ?: context
        val cfg = ensureLoaded(app)
        if (!cfg.enabled && !forceManual) {
            return@withContext _summary.value
        }

        if (cycleMutex.isLocked && !forceManual) {
            return@withContext _summary.value
        }

        cycleMutex.withLock {
            val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val latestCfg = readConfig(prefs).also { _config.value = it }
            if (!latestCfg.enabled && !forceManual) {
                return@withLock _summary.value
            }

            _summary.value = _summary.value.copy(isCheckingNow = true, lastError = null)

            try {
                val profilesRepo = RouterProfilesRepository.getInstance(app)
                val profile = profilesRepo.activeProfile.value
                    ?: profilesRepo.profiles.value.firstOrNull { it.isActive }
                    ?: profilesRepo.profiles.value.firstOrNull { it.isDefault }
                    ?: profilesRepo.profiles.value.firstOrNull()

                if (profile == null || !profile.isConnectable) {
                    return@withLock finishWithError(
                        prefs = prefs,
                        message = "لا يوجد ملف راوتر متصل حالياً لإجراء فحص الأجهزة."
                    )
                }

                val networkRepo = NetworkRepository.getInstance(app)
                val client = com.example.data.network.remote.MikrotikClientFactory.createForProfile(
                    profile = profile,
                    context = app
                )

                // Single-socket telemetry gather for subscriber exclusion + router CPU guard
                val routerQuery = runCatching {
                    client.withAuthenticatedApiSocket(readTimeoutMs = 8_000) { input, output ->
                        val res = runCatching {
                            client.runApiCommand(
                                input,
                                output,
                                listOf("/system/resource/print", "=.proplist=cpu-load")
                            ).firstOrNull().orEmpty()
                        }.getOrDefault(emptyMap())
                        val cpu = res["cpu-load"]?.toIntOrNull() ?: 0

                        val hotspotRows = runCatching {
                            client.runApiCommand(
                                input,
                                output,
                                listOf("/ip/hotspot/active/print", "=.proplist=address,mac-address")
                            )
                        }.getOrDefault(emptyList())

                        val dhcpRows = runCatching {
                            client.runApiCommand(
                                input,
                                output,
                                listOf(
                                    "/ip/dhcp-server/lease/print",
                                    "=.proplist=address,active-address,mac-address,active-mac-address,status,disabled"
                                )
                            )
                        }.getOrDefault(emptyList())

                        val neighborRows = if (latestCfg.includeNeighbors) {
                            runCatching {
                                client.runApiCommand(
                                    input,
                                    output,
                                    listOf(
                                        "/ip/neighbor/print",
                                        "=.proplist=.id,identity,address,mac-address,platform,board,interface,uptime,version"
                                    )
                                )
                            }.getOrDefault(emptyList())
                        } else emptyList()

                        QuadRouterSnapshot(cpu, hotspotRows, dhcpRows, neighborRows)
                    }
                }

                if (routerQuery.isFailure) {
                    // Main router itself is unreachable -> DO NOT fire false alerts for downstream devices
                    return@withLock finishWithError(
                        prefs = prefs,
                        message = "تعذر الاتصال بالراوتر الرئيسي (${profile.host})؛ تم تعليق عداد الانقطاع لمنع التنبيهات الكاذبة."
                    )
                }

                val snap = routerQuery.getOrThrow()
                if (snap.cpuLoad > 85) {
                    return@withLock finishWithError(
                        prefs = prefs,
                        message = "ضغط معالج الراوتر مرتفع (${snap.cpuLoad}%)؛ تم تأجيل الفحص لحماية الأداء."
                    )
                }

                val hotspotIps = snap.hotspotRows.mapNotNull { it["address"]?.trim()?.takeIf(String::isNotBlank) }.toSet()
                val hotspotMacs = snap.hotspotRows.mapNotNull { it["mac-address"]?.trim()?.takeIf(String::isNotBlank) }.toSet()
                val dhcpIps = mutableSetOf<String>()
                val dhcpMacs = mutableSetOf<String>()
                for (lease in snap.dhcpRows) {
                    if (lease["disabled"] == "true") continue
                    val addr = lease["active-address"]?.trim().orEmpty().ifBlank { lease["address"]?.trim().orEmpty() }
                    val mac = lease["active-mac-address"]?.trim().orEmpty().ifBlank { lease["mac-address"]?.trim().orEmpty() }
                    if (addr.isNotBlank()) dhcpIps.add(addr)
                    if (mac.isNotBlank()) dhcpMacs.add(mac)
                }

                val liveNeighbors = if (snap.neighborRows.isNotEmpty()) {
                    snap.neighborRows.mapIndexed { idx, row ->
                        RouterNeighborDevice(
                            id = row[".id"].orEmpty().ifBlank { "nb_$idx" },
                            identity = row["identity"].orEmpty(),
                            ipAddress = row["address"].orEmpty(),
                            macAddress = row["mac-address"].orEmpty(),
                            platform = row["platform"].orEmpty(),
                            board = row["board"].orEmpty(),
                            interfaceName = row["interface"].orEmpty(),
                            uptime = row["uptime"].orEmpty(),
                            version = row["version"].orEmpty()
                        )
                    }
                } else {
                    networkRepo.neighbors.value
                }

                val arpIps = networkRepo.arpDiscoveredDevices.value
                    .mapNotNull { it.ipAddress.trim().takeIf(String::isNotBlank) }
                    .toSet()

                val classification = InfrastructureOutageClassifier.classify(
                    savedDevices = networkRepo.devices.value,
                    neighbors = liveNeighbors,
                    subnets = networkRepo.subnets.value,
                    exclusionContext = SubscriberExclusionContext(
                        hotspotActiveIps = hotspotIps,
                        hotspotActiveMacs = hotspotMacs,
                        dhcpLeaseIps = dhcpIps,
                        dhcpLeaseMacs = dhcpMacs,
                        arpClientIps = arpIps
                    ),
                    includeNeighbors = latestCfg.includeNeighbors,
                    mutedTargetKeys = latestCfg.mutedTargetKeys
                )

                val probeResults = probeTargetsConcurrently(client, classification.targets)
                val nowMs = System.currentTimeMillis()

                val prevStates = readStates(prefs).toMutableMap()
                val nextStates = LinkedHashMap<String, MonitoredTargetState>()
                val deviceUpdates = LinkedHashMap<String, Pair<DeviceStatus, Double?>>()
                val eventsToNotify = mutableListOf<OutageTransitionEvent>()

                for ((target, probeResult) in probeResults) {
                    val prev = prevStates[target.targetKey]
                    val res = probeResult.getOrNull()
                    if (res == null) {
                        // Router-level socket failure mid-cycle: preserve state without blaming target
                        if (prev != null) nextStates[target.targetKey] = prev
                        continue
                    }

                    val reachable = res.receivedCount > 0
                    val (updatedState, event) = evaluateCheckOutcome(
                        previous = prev,
                        target = target,
                        isReachable = reachable,
                        latencyMs = res.avgRttMs,
                        nowMs = nowMs,
                        failureThreshold = latestCfg.failureThreshold,
                        notifyOnRecovery = latestCfg.notifyOnRecovery
                    )
                    nextStates[target.targetKey] = updatedState
                    if (event != null) eventsToNotify.add(event)

                    target.savedDeviceId?.let { devId ->
                        val status = when {
                            reachable -> DeviceStatus.ONLINE
                            updatedState.isOutageActive -> DeviceStatus.OFFLINE
                            else -> DeviceStatus.WARNING
                        }
                        deviceUpdates[devId] = status to res.avgRttMs
                    }
                }

                // Preserve states for muted or temporarily unlisted items cleanly without wiping outage clocks prematurely
                writeStates(prefs, nextStates)
                _targetStates.value = nextStates

                if (deviceUpdates.isNotEmpty()) {
                    networkRepo.applyWatchdogProbeUpdates(deviceUpdates)
                }

                // Phase 4: Run strictly passive RF Link Quality Watchdog on ONLINE wireless devices
                val onlineIds = deviceUpdates.entries
                    .filter { it.value.first == DeviceStatus.ONLINE }
                    .map { it.key }
                    .toSet()
                if (onlineIds.isNotEmpty()) {
                    val onlineSavedDevices = networkRepo.devices.value.filter { it.id in onlineIds }
                    runCatching {
                        RfDegradationWatchdog.evaluateOnlineDevices(
                            context = app,
                            onlineDevices = onlineSavedDevices,
                            mainRouterClient = client,
                            mainRouterProfile = profile,
                            routerCpuPercent = snap.cpuLoad
                        )
                    }
                }

                if (eventsToNotify.isNotEmpty()) {
                    val notifRepo = NotificationRepository(app)
                    for (evt in eventsToNotify) {
                        when (evt) {
                            is OutageTransitionEvent.OutageConfirmed -> {
                                val typeLabel = evt.target.deviceType.labelArabic
                                notifRepo.dispatchLocalDeviceAlert(
                                    title = "انقطاع جهاز شبكة: ${evt.target.name}",
                                    body = "$typeLabel (${evt.target.ipAddress}) لم يستجب لـ ${evt.consecutiveFailures} فحوصات متتالية. اضغط للانتقال إلى مراقبة الأجهزة.",
                                    isRecovery = false,
                                    deviceKey = evt.target.targetKey
                                )
                            }
                            is OutageTransitionEvent.Recovered -> {
                                val downText = formatDowntimeArabic(evt.downtimeMs)
                                val rttText = evt.latencyMs?.let {
                                    " • زمن الاستجابة ${String.format(Locale.US, "%.1f", it)} ms"
                                }.orEmpty()
                                notifRepo.dispatchLocalDeviceAlert(
                                    title = "عودة جهاز للعمل: ${evt.target.name}",
                                    body = "${evt.target.deviceType.labelArabic} (${evt.target.ipAddress}) عاد للاتصال بعد انقطاع دام $downText$rttText.",
                                    isRecovery = true,
                                    deviceKey = evt.target.targetKey
                                )
                            }
                        }
                    }
                }

                val finalSummary = WatchdogRuntimeSummary(
                    isCheckingNow = false,
                    lastRunAtEpochMs = nowMs,
                    watchedInfraCount = classification.targets.size,
                    excludedSubscriberCount = classification.excludedSubscriberCount,
                    activeOutageCount = nextStates.values.count { it.isOutageActive },
                    suspectedCount = nextStates.values.count { !it.isOutageActive && it.consecutiveFailures > 0 },
                    lastError = null
                )
                writeSummary(prefs, finalSummary)
                _summary.value = finalSummary
                finalSummary
            } catch (e: CancellationException) {
                _summary.value = _summary.value.copy(isCheckingNow = false)
                throw e
            } catch (e: Exception) {
                finishWithError(prefs, e.localizedMessage ?: "خطأ غير متوقع أثناء فحص الأجهزة")
            }
        }
    }

    private suspend fun probeTargetsConcurrently(
        client: MikrotikApiClient,
        targets: List<WatchableInfraTarget>
    ): List<Pair<WatchableInfraTarget, Result<com.example.data.network.RouterPingResult>>> = coroutineScope {
        val permits = if (client.isCurrentlyUsingCloudTunnel) 2 else 4
        val semaphore = Semaphore(permits = permits)
        targets.map { target ->
            async {
                semaphore.acquire()
                try {
                    val res = client.pingAddressFromRouter(target.ipAddress, count = 2)
                    res.exceptionOrNull()?.let { err ->
                        if (err is CancellationException) throw err
                    }
                    target to res
                } finally {
                    semaphore.release()
                }
            }
        }.map { it.await() }
    }

    private fun finishWithError(
        prefs: android.content.SharedPreferences,
        message: String
    ): WatchdogRuntimeSummary {
        val updated = _summary.value.copy(
            isCheckingNow = false,
            lastRunAtEpochMs = System.currentTimeMillis(),
            lastError = message
        )
        writeSummary(prefs, updated)
        _summary.value = updated
        return updated
    }

    internal fun formatDowntimeArabic(downtimeMs: Long): String {
        val totalMinutes = (downtimeMs / 60_000L).coerceAtLeast(1L)
        return when {
            totalMinutes < 60L -> "$totalMinutes دقيقة"
            else -> {
                val hours = totalMinutes / 60L
                val remMins = totalMinutes % 60L
                if (remMins == 0L) "$hours ساعة" else "$hours ساعة و $remMins دقيقة"
            }
        }
    }

    private fun readConfig(prefs: android.content.SharedPreferences): OutageWatchdogConfig {
        val raw = prefs.getString(KEY_CONFIG, null) ?: return OutageWatchdogConfig()
        return runCatching {
            val obj = JSONObject(raw)
            val mutedArr = obj.optJSONArray("mutedTargetKeys")
            val muted = buildSet {
                if (mutedArr != null) {
                    for (i in 0 until mutedArr.length()) {
                        mutedArr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            OutageWatchdogConfig(
                enabled = obj.optBoolean("enabled", false),
                backgroundWorkerEnabled = obj.optBoolean("backgroundWorkerEnabled", true),
                failureThreshold = obj.optInt("failureThreshold", 3).coerceIn(2, 5),
                foregroundIntervalMinutes = obj.optInt("foregroundIntervalMinutes", 2).coerceIn(1, 15),
                includeNeighbors = obj.optBoolean("includeNeighbors", true),
                notifyOnRecovery = obj.optBoolean("notifyOnRecovery", true),
                mutedTargetKeys = muted
            )
        }.getOrDefault(OutageWatchdogConfig())
    }

    private fun writeConfig(prefs: android.content.SharedPreferences, cfg: OutageWatchdogConfig) {
        val json = JSONObject().apply {
            put("enabled", cfg.enabled)
            put("backgroundWorkerEnabled", cfg.backgroundWorkerEnabled)
            put("failureThreshold", cfg.failureThreshold)
            put("foregroundIntervalMinutes", cfg.foregroundIntervalMinutes)
            put("includeNeighbors", cfg.includeNeighbors)
            put("notifyOnRecovery", cfg.notifyOnRecovery)
            put("mutedTargetKeys", JSONArray(cfg.mutedTargetKeys.toList()))
        }
        prefs.edit().putString(KEY_CONFIG, json.toString()).apply()
    }

    private fun readStates(prefs: android.content.SharedPreferences): Map<String, MonitoredTargetState> {
        val raw = prefs.getString(KEY_STATES, null) ?: return emptyMap()
        return runCatching {
            val arr = JSONArray(raw)
            val map = LinkedHashMap<String, MonitoredTargetState>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val key = o.optString("targetKey", "").trim()
                if (key.isBlank()) continue
                map[key] = MonitoredTargetState(
                    targetKey = key,
                    name = o.optString("name", ""),
                    ipAddress = o.optString("ipAddress", ""),
                    consecutiveFailures = o.optInt("consecutiveFailures", 0),
                    isOutageActive = o.optBoolean("isOutageActive", false),
                    outageStartedAtEpochMs = o.optLong("outageStartedAtEpochMs", 0L),
                    lastCheckedAtEpochMs = o.optLong("lastCheckedAtEpochMs", 0L),
                    lastLatencyMs = if (o.has("lastLatencyMs") && !o.isNull("lastLatencyMs")) {
                        o.optDouble("lastLatencyMs")
                    } else null
                )
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun writeStates(
        prefs: android.content.SharedPreferences,
        states: Map<String, MonitoredTargetState>
    ) {
        val arr = JSONArray()
        for (st in states.values) {
            arr.put(
                JSONObject().apply {
                    put("targetKey", st.targetKey)
                    put("name", st.name)
                    put("ipAddress", st.ipAddress)
                    put("consecutiveFailures", st.consecutiveFailures)
                    put("isOutageActive", st.isOutageActive)
                    put("outageStartedAtEpochMs", st.outageStartedAtEpochMs)
                    put("lastCheckedAtEpochMs", st.lastCheckedAtEpochMs)
                    if (st.lastLatencyMs != null) put("lastLatencyMs", st.lastLatencyMs)
                }
            )
        }
        prefs.edit().putString(KEY_STATES, arr.toString()).apply()
    }

    private fun readSummary(prefs: android.content.SharedPreferences): WatchdogRuntimeSummary {
        val raw = prefs.getString(KEY_SUMMARY, null) ?: return WatchdogRuntimeSummary()
        return runCatching {
            val o = JSONObject(raw)
            WatchdogRuntimeSummary(
                isCheckingNow = false,
                lastRunAtEpochMs = o.optLong("lastRunAtEpochMs", 0L),
                watchedInfraCount = o.optInt("watchedInfraCount", 0),
                excludedSubscriberCount = o.optInt("excludedSubscriberCount", 0),
                activeOutageCount = o.optInt("activeOutageCount", 0),
                suspectedCount = o.optInt("suspectedCount", 0),
                lastError = o.optString("lastError", "").takeIf { it.isNotBlank() }
            )
        }.getOrDefault(WatchdogRuntimeSummary())
    }

    private fun writeSummary(
        prefs: android.content.SharedPreferences,
        summary: WatchdogRuntimeSummary
    ) {
        val json = JSONObject().apply {
            put("lastRunAtEpochMs", summary.lastRunAtEpochMs)
            put("watchedInfraCount", summary.watchedInfraCount)
            put("excludedSubscriberCount", summary.excludedSubscriberCount)
            put("activeOutageCount", summary.activeOutageCount)
            put("suspectedCount", summary.suspectedCount)
            put("lastError", summary.lastError.orEmpty())
        }
        prefs.edit().putString(KEY_SUMMARY, json.toString()).apply()
    }

    private data class QuadRouterSnapshot(
        val cpuLoad: Int,
        val hotspotRows: List<Map<String, String>>,
        val dhcpRows: List<Map<String, String>>,
        val neighborRows: List<Map<String, String>>
    )
}
