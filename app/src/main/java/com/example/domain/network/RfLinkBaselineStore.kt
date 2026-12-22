package com.example.domain.network

import android.content.Context
import androidx.core.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Atomic JSON store for per-device RF EWMA rolling baselines (`filesDir/rf_link_baselines.json`).
 * Strictly stores numeric RF baselines and debounce counters — zero credentials or secrets.
 */
class RfLinkBaselineStore private constructor(
    private val storageFile: File
) {
    private val lock = Any()
    private val cache = LinkedHashMap<String, PerDeviceRollingBaseline>()

    init {
        loadFromDiskLocked()
    }

    fun get(deviceId: String): PerDeviceRollingBaseline? = synchronized(lock) {
        cache[deviceId]
    }

    fun getAll(): Map<String, PerDeviceRollingBaseline> = synchronized(lock) {
        LinkedHashMap(cache)
    }

    fun upsert(baseline: PerDeviceRollingBaseline) = synchronized(lock) {
        cache[baseline.deviceId] = baseline
        persistToDiskLocked()
    }

    fun setMutedUntil(deviceId: String, mutedUntilEpochMs: Long): PerDeviceRollingBaseline? = synchronized(lock) {
        val existing = cache[deviceId] ?: return null
        val updated = existing.copy(mutedUntilEpochMs = mutedUntilEpochMs)
        cache[deviceId] = updated
        persistToDiskLocked()
        updated
    }

    fun remove(deviceId: String) = synchronized(lock) {
        if (cache.remove(deviceId) != null) {
            persistToDiskLocked()
        }
    }

    fun clearAllForTenant() = synchronized(lock) {
        cache.clear()
        runCatching { AtomicFile(storageFile).delete() }
        runCatching { if (storageFile.exists()) storageFile.delete() }
    }

    private fun loadFromDiskLocked() {
        val atomicFile = AtomicFile(storageFile)
        val raw = runCatching {
            if (!storageFile.exists()) return
            atomicFile.readFully().toString(Charsets.UTF_8)
        }.getOrNull() ?: return
        if (raw.isBlank()) return

        runCatching {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("baselines") ?: return
            cache.clear()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val parsed = fromJson(obj) ?: continue
                cache[parsed.deviceId] = parsed
            }
        }
    }

    private fun persistToDiskLocked() {
        val arr = JSONArray()
        cache.values.forEach { arr.put(toJson(it)) }
        val root = JSONObject()
            .put("version", 1)
            .put("updatedAt", System.currentTimeMillis())
            .put("baselines", arr)

        storageFile.parentFile?.mkdirs()
        val atomicFile = AtomicFile(storageFile)
        var stream: java.io.FileOutputStream? = null
        try {
            stream = atomicFile.startWrite()
            stream.write(root.toString().toByteArray(Charsets.UTF_8))
            stream.flush()
            atomicFile.finishWrite(stream)
        } catch (_: Exception) {
            if (stream != null) {
                runCatching { atomicFile.failWrite(stream) }
            }
        }
    }

    private fun toJson(b: PerDeviceRollingBaseline): JSONObject {
        val hours = JSONArray()
        b.normalizedHourlyCounts().forEach { hours.put(it) }
        return JSONObject().apply {
            put("deviceId", b.deviceId)
            put("deviceName", b.deviceName)
            put("deviceIp", b.deviceIp)
            put("sampleCount", b.sampleCount)
            b.ewmaNoiseFloorDbm?.let { put("ewmaNoiseFloorDbm", it) }
            b.ewmaTxCcqPercent?.let { put("ewmaTxCcqPercent", it) }
            b.ewmaRttAvgMs?.let { put("ewmaRttAvgMs", it) }
            b.ewmaSignalDbm?.let { put("ewmaSignalDbm", it) }
            put("hourlyDegradationCounts", hours)
            put("lastUpdatedEpochMs", b.lastUpdatedEpochMs)
            put("consecutiveDegradedCount", b.consecutiveDegradedCount)
            put("consecutiveCriticalCount", b.consecutiveCriticalCount)
            put("consecutiveRecoveredCount", b.consecutiveRecoveredCount)
            put("isCurrentlyDegraded", b.isCurrentlyDegraded)
            put("degradedSinceEpochMs", b.degradedSinceEpochMs)
            put("lastAlertedAtEpochMs", b.lastAlertedAtEpochMs)
            b.lastRootCause?.let { put("lastRootCause", it.name) }
            put("lastHealthScore", b.lastHealthScore)
            b.lastChannel?.let { put("lastChannel", it) }
            b.lastNoiseFloorDbm?.let { put("lastNoiseFloorDbm", it) }
            b.lastTxCcqPercent?.let { put("lastTxCcqPercent", it) }
            b.lastRttAvgMs?.let { put("lastRttAvgMs", it) }
            b.lastConnectedClientsCount?.let { put("lastConnectedClientsCount", it) }
            put("mutedUntilEpochMs", b.mutedUntilEpochMs)
        }
    }

    private fun fromJson(obj: JSONObject): PerDeviceRollingBaseline? {
        val id = obj.optString("deviceId", "").trim()
        if (id.isEmpty()) return null
        val hoursArr = obj.optJSONArray("hourlyDegradationCounts")
        val hours = List(24) { idx ->
            hoursArr?.optInt(idx, 0)?.coerceAtLeast(0) ?: 0
        }
        val causeName = obj.optString("lastRootCause", "").trim()
        val cause = causeName.takeIf { it.isNotEmpty() }?.let {
            runCatching { DegradationRootCause.valueOf(it) }.getOrNull()
        }
        return PerDeviceRollingBaseline(
            deviceId = id,
            deviceName = obj.optString("deviceName", ""),
            deviceIp = obj.optString("deviceIp", ""),
            sampleCount = obj.optInt("sampleCount", 0),
            ewmaNoiseFloorDbm = if (obj.has("ewmaNoiseFloorDbm") && !obj.isNull("ewmaNoiseFloorDbm")) obj.optDouble("ewmaNoiseFloorDbm") else null,
            ewmaTxCcqPercent = if (obj.has("ewmaTxCcqPercent") && !obj.isNull("ewmaTxCcqPercent")) obj.optDouble("ewmaTxCcqPercent") else null,
            ewmaRttAvgMs = if (obj.has("ewmaRttAvgMs") && !obj.isNull("ewmaRttAvgMs")) obj.optDouble("ewmaRttAvgMs") else null,
            ewmaSignalDbm = if (obj.has("ewmaSignalDbm") && !obj.isNull("ewmaSignalDbm")) obj.optDouble("ewmaSignalDbm") else null,
            hourlyDegradationCounts = hours,
            lastUpdatedEpochMs = obj.optLong("lastUpdatedEpochMs", 0L),
            consecutiveDegradedCount = obj.optInt("consecutiveDegradedCount", 0),
            consecutiveCriticalCount = obj.optInt("consecutiveCriticalCount", 0),
            consecutiveRecoveredCount = obj.optInt("consecutiveRecoveredCount", 0),
            isCurrentlyDegraded = obj.optBoolean("isCurrentlyDegraded", false),
            degradedSinceEpochMs = obj.optLong("degradedSinceEpochMs", 0L),
            lastAlertedAtEpochMs = obj.optLong("lastAlertedAtEpochMs", 0L),
            lastRootCause = cause,
            lastHealthScore = obj.optInt("lastHealthScore", 100),
            lastChannel = if (obj.has("lastChannel") && !obj.isNull("lastChannel")) obj.optInt("lastChannel") else null,
            lastNoiseFloorDbm = if (obj.has("lastNoiseFloorDbm") && !obj.isNull("lastNoiseFloorDbm")) obj.optInt("lastNoiseFloorDbm") else null,
            lastTxCcqPercent = if (obj.has("lastTxCcqPercent") && !obj.isNull("lastTxCcqPercent")) obj.optInt("lastTxCcqPercent") else null,
            lastRttAvgMs = if (obj.has("lastRttAvgMs") && !obj.isNull("lastRttAvgMs")) obj.optDouble("lastRttAvgMs") else null,
            lastConnectedClientsCount = if (obj.has("lastConnectedClientsCount") && !obj.isNull("lastConnectedClientsCount")) obj.optInt("lastConnectedClientsCount") else null,
            mutedUntilEpochMs = obj.optLong("mutedUntilEpochMs", 0L)
        )
    }

    companion object {
        const val FILE_NAME = "rf_link_baselines.json"

        @Volatile
        private var instance: RfLinkBaselineStore? = null

        fun getInstance(context: Context): RfLinkBaselineStore {
            val appCtx = context.applicationContext ?: context
            val targetFile = File(appCtx.filesDir, FILE_NAME)
            val current = instance
            if (current != null && current.storageFile.absolutePath == targetFile.absolutePath) {
                return current
            }
            return synchronized(this) {
                val locked = instance
                if (locked != null && locked.storageFile.absolutePath == targetFile.absolutePath) {
                    locked
                } else {
                    RfLinkBaselineStore(targetFile).also { instance = it }
                }
            }
        }

        internal fun createForTest(file: File): RfLinkBaselineStore = RfLinkBaselineStore(file)

        internal fun resetSingletonForTest() {
            synchronized(this) {
                instance = null
            }
        }
    }
}
