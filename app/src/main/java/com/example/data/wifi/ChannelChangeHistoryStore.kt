package com.example.data.wifi

import android.content.Context
import androidx.annotation.Keep
import androidx.core.util.AtomicFile
import com.example.data.network.DeviceVendorProtocol
import com.example.data.wifi.remote.RemoteSecretSanitizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Audit record of a remote channel/frequency change applied from WifiSpectrumScreen.
 * Stores complete previous/new channel plan `(freq, width, extensionLayout)` for accurate rollback (H8).
 *
 * Security invariant: NEVER stores passwords, usernames, API keys, cookies, or tokens.
 * Wiped automatically by [com.example.data.auth.TenantIsolationManager] on sign-out or tenant switch.
 */
@Keep
data class ChannelChangeRecord(
    val id: String = UUID.randomUUID().toString(),
    val deviceId: String,
    val deviceName: String,
    val deviceIp: String,
    val vendor: DeviceVendorProtocol,
    val interfaceName: String = "",
    val band: WifiBand,
    val previousChannel: Int? = null,
    val previousFrequencyMhz: Int? = null,
    val previousChannelWidthMhz: Int? = null,
    val previousExtensionLayout: String? = null,
    val newChannel: Int,
    val newFrequencyMhz: Int,
    val channelWidthMhz: Int = 20,
    val newExtensionLayout: String? = null,
    val timestampEpochMs: Long = System.currentTimeMillis(),
    val isRollback: Boolean = false,
    val rolledBackByRecordId: String? = null,
    val transportSummary: String = "",
    val statusMessage: String = ""
) {
    val canRollback: Boolean
        get() = !isRollback &&
            rolledBackByRecordId.isNullOrBlank() &&
            previousFrequencyMhz != null &&
            RfMath.isSupportedRfFrequency(previousFrequencyMhz) &&
            (previousChannel != newChannel ||
                previousFrequencyMhz != newFrequencyMhz ||
                (previousChannelWidthMhz != null && previousChannelWidthMhz != channelWidthMhz) ||
                (!previousExtensionLayout.isNullOrBlank() && previousExtensionLayout != newExtensionLayout))
}

class ChannelChangeHistoryStore(context: Context) {

    private val appContext = context.applicationContext ?: context
    private val historyFile = File(appContext.filesDir, FILE_NAME)
    private val atomicFile = AtomicFile(historyFile)
    private val lock = Any()

    private val _records = MutableStateFlow<List<ChannelChangeRecord>>(emptyList())
    val records: StateFlow<List<ChannelChangeRecord>> = _records.asStateFlow()

    init {
        _records.value = loadFromDiskLocked()
    }

    fun recordChange(record: ChannelChangeRecord): ChannelChangeRecord {
        val sanitized = record.copy(
            deviceId = record.deviceId.trim(),
            deviceName = record.deviceName.trim(),
            deviceIp = record.deviceIp.trim(),
            interfaceName = record.interfaceName.trim(),
            previousExtensionLayout = record.previousExtensionLayout?.trim()?.takeIf { it.isNotEmpty() },
            newExtensionLayout = record.newExtensionLayout?.trim()?.takeIf { it.isNotEmpty() },
            transportSummary = RemoteSecretSanitizer.redactSecrets(record.transportSummary).take(120),
            statusMessage = RemoteSecretSanitizer.redactSecrets(record.statusMessage).take(220)
        )
        synchronized(lock) {
            val updated = (listOf(sanitized) + _records.value.filterNot { it.id == sanitized.id })
                .sortedByDescending { it.timestampEpochMs }
                .take(MAX_RECORDS)
            _records.value = updated
            saveToDiskLocked(updated)
        }
        return sanitized
    }

    fun markRolledBack(originalRecordId: String, rollbackRecordId: String) {
        synchronized(lock) {
            val updated = _records.value.map { rec ->
                if (rec.id == originalRecordId) {
                    rec.copy(rolledBackByRecordId = rollbackRecordId)
                } else {
                    rec
                }
            }
            _records.value = updated
            saveToDiskLocked(updated)
        }
    }

    fun latestRollbackCandidateForDevice(deviceId: String): ChannelChangeRecord? {
        val cleanId = deviceId.trim()
        if (cleanId.isEmpty()) return null
        return _records.value.firstOrNull { it.deviceId == cleanId && it.canRollback }
    }

    fun latestRollbackCandidate(): ChannelChangeRecord? {
        return _records.value.firstOrNull { it.canRollback }
    }

    fun reloadFromDisk() {
        synchronized(lock) {
            _records.value = loadFromDiskLocked()
        }
    }

    fun clearAllForTenant() {
        synchronized(lock) {
            _records.value = emptyList()
            runCatching { atomicFile.delete() }
            runCatching {
                val bak = File(appContext.filesDir, "$FILE_NAME.bak")
                if (bak.exists()) bak.delete()
            }
        }
    }

    private fun loadFromDiskLocked(): List<ChannelChangeRecord> {
        val raw = runCatching {
            if (!historyFile.exists()) return emptyList()
            String(atomicFile.readFully(), StandardCharsets.UTF_8)
        }.getOrNull().orEmpty()
        if (raw.isBlank()) return emptyList()

        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<ChannelChangeRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val vendor = runCatching {
                    DeviceVendorProtocol.valueOf(obj.optString("vendor", DeviceVendorProtocol.MIKROTIK_ROUTEROS.name))
                }.getOrDefault(DeviceVendorProtocol.MIKROTIK_ROUTEROS)
                val band = runCatching {
                    WifiBand.valueOf(obj.optString("band", WifiBand.BAND_2_4_GHZ.name))
                }.getOrDefault(WifiBand.BAND_2_4_GHZ)
                val prevCh = if (obj.has("previousChannel") && !obj.isNull("previousChannel")) {
                    obj.optInt("previousChannel", 0).takeIf { it > 0 }
                } else null
                val prevFreq = if (obj.has("previousFrequencyMhz") && !obj.isNull("previousFrequencyMhz")) {
                    obj.optInt("previousFrequencyMhz", 0).takeIf { RfMath.isSupportedRfFrequency(it) }
                } else null
                val prevWidth = if (obj.has("previousChannelWidthMhz") && !obj.isNull("previousChannelWidthMhz")) {
                    obj.optInt("previousChannelWidthMhz", 0).takeIf { it in RfMath.SUPPORTED_CHANNEL_WIDTHS_MHZ }
                } else null
                val prevLayout = obj.optString("previousExtensionLayout").ifBlank { null }
                val newLayout = obj.optString("newExtensionLayout").ifBlank { null }

                list.add(
                    ChannelChangeRecord(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        deviceId = obj.optString("deviceId"),
                        deviceName = obj.optString("deviceName"),
                        deviceIp = obj.optString("deviceIp"),
                        vendor = vendor,
                        interfaceName = obj.optString("interfaceName"),
                        band = band,
                        previousChannel = prevCh,
                        previousFrequencyMhz = prevFreq,
                        previousChannelWidthMhz = prevWidth,
                        previousExtensionLayout = prevLayout,
                        newChannel = obj.optInt("newChannel", 1),
                        newFrequencyMhz = obj.optInt("newFrequencyMhz", 2412),
                        channelWidthMhz = obj.optInt("channelWidthMhz", 20),
                        newExtensionLayout = newLayout,
                        timestampEpochMs = obj.optLong("timestampEpochMs", 0L),
                        isRollback = obj.optBoolean("isRollback", false),
                        rolledBackByRecordId = obj.optString("rolledBackByRecordId").ifBlank { null },
                        transportSummary = obj.optString("transportSummary"),
                        statusMessage = obj.optString("statusMessage")
                    )
                )
            }
            list.sortedByDescending { it.timestampEpochMs }.take(MAX_RECORDS)
        }.getOrDefault(emptyList())
    }

    private fun saveToDiskLocked(list: List<ChannelChangeRecord>) {
        val arr = JSONArray()
        list.take(MAX_RECORDS).forEach { rec ->
            val obj = JSONObject()
                .put("id", rec.id)
                .put("deviceId", rec.deviceId)
                .put("deviceName", rec.deviceName)
                .put("deviceIp", rec.deviceIp)
                .put("vendor", rec.vendor.name)
                .put("interfaceName", rec.interfaceName)
                .put("band", rec.band.name)
                .put("previousChannel", rec.previousChannel ?: JSONObject.NULL)
                .put("previousFrequencyMhz", rec.previousFrequencyMhz ?: JSONObject.NULL)
                .put("previousChannelWidthMhz", rec.previousChannelWidthMhz ?: JSONObject.NULL)
                .put("previousExtensionLayout", rec.previousExtensionLayout ?: "")
                .put("newChannel", rec.newChannel)
                .put("newFrequencyMhz", rec.newFrequencyMhz)
                .put("channelWidthMhz", rec.channelWidthMhz)
                .put("newExtensionLayout", rec.newExtensionLayout ?: "")
                .put("timestampEpochMs", rec.timestampEpochMs)
                .put("isRollback", rec.isRollback)
                .put("rolledBackByRecordId", rec.rolledBackByRecordId ?: "")
                .put("transportSummary", rec.transportSummary)
                .put("statusMessage", rec.statusMessage)
            arr.put(obj)
        }
        val bytes = arr.toString().toByteArray(StandardCharsets.UTF_8)
        runCatching { historyFile.parentFile?.mkdirs() }
        var stream: java.io.FileOutputStream? = null
        try {
            stream = atomicFile.startWrite()
            stream.write(bytes)
            atomicFile.finishWrite(stream)
        } catch (e: Exception) {
            stream?.let { atomicFile.failWrite(it) }
        }
    }

    companion object {
        const val FILE_NAME = "channel_change_history.json"
        private const val MAX_RECORDS = 50

        @Volatile
        private var instance: ChannelChangeHistoryStore? = null

        fun getInstance(context: Context): ChannelChangeHistoryStore {
            val appCtx = context.applicationContext ?: context
            val existing = instance
            if (existing != null && existing.appContext === appCtx) {
                return existing
            }
            return synchronized(this) {
                val cur = instance
                if (cur != null && cur.appContext === appCtx) {
                    cur
                } else {
                    ChannelChangeHistoryStore(appCtx).also { instance = it }
                }
            }
        }

        fun peekInstanceOrNull(): ChannelChangeHistoryStore? = instance
    }
}
