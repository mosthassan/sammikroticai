package com.example.data.network

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lightweight local JSON persistence for Safe Network Diagnostics.
 * Strictly isolated from the financial `AppDatabase` (Room) to prevent any schema/migration risk.
 *
 * - Keeps a rolling buffer of at most [MAX_SNAPSHOTS] (24) snapshots per device.
 * - Persists the technician's local trusted MAC Whitelist.
 */
class NetworkDiagnosticsSnapshotStore(
    private val storageDir: File
) {
    constructor(context: Context) : this(File(context.filesDir, "network_diagnostics"))

    companion object {
        const val MAX_SNAPSHOTS = 24
        private const val SNAPSHOTS_FILE = "snapshots_v1.json"
        private const val WHITELIST_FILE = "trusted_macs_v1.json"
    }

    private val lock = Any()

    private fun snapshotsFile(): File {
        if (!storageDir.exists()) storageDir.mkdirs()
        return File(storageDir, SNAPSHOTS_FILE)
    }

    private fun whitelistFile(): File {
        if (!storageDir.exists()) storageDir.mkdirs()
        return File(storageDir, WHITELIST_FILE)
    }

    fun saveSnapshot(snapshot: NetworkDiagnosticSnapshot): List<NetworkDiagnosticSnapshot> = synchronized(lock) {
        val current = loadAllSnapshotsInternal().toMutableList()
        current.add(snapshot)
        val trimmed = if (current.size > MAX_SNAPSHOTS) {
            current.sortedBy { it.capturedAtMillis }.takeLast(MAX_SNAPSHOTS)
        } else {
            current.sortedBy { it.capturedAtMillis }
        }
        persistSnapshotsInternal(trimmed)
        trimmed
    }

    fun getSnapshotsForRouter(routerHost: String): List<NetworkDiagnosticSnapshot> = synchronized(lock) {
        val cleanHost = routerHost.trim()
        loadAllSnapshotsInternal()
            .filter { cleanHost.isEmpty() || it.routerHost.equals(cleanHost, ignoreCase = true) }
            .sortedBy { it.capturedAtMillis }
    }

    fun getLatestSnapshot(routerHost: String): NetworkDiagnosticSnapshot? =
        getSnapshotsForRouter(routerHost).lastOrNull()

    fun getLastHealthySnapshot(routerHost: String, excludeSnapshotId: String? = null): NetworkDiagnosticSnapshot? {
        return getSnapshotsForRouter(routerHost)
            .filter { it.isHealthyBaseline && (excludeSnapshotId == null || it.id != excludeSnapshotId) }
            .lastOrNull()
            ?: getSnapshotsForRouter(routerHost)
                .filter { excludeSnapshotId == null || it.id != excludeSnapshotId }
                .firstOrNull()
    }

    fun clearSnapshots() = synchronized(lock) {
        runCatching { snapshotsFile().delete() }
    }

    fun getTrustedMacs(): Set<String> = synchronized(lock) {
        val file = whitelistFile()
        if (!file.exists()) return emptySet()
        runCatching {
            val arr = JSONArray(file.readText())
            buildSet {
                for (i in 0 until arr.length()) {
                    val mac = OuiVendorLookup.normalizeMac(arr.optString(i))
                    if (mac.isNotEmpty()) add(mac)
                }
            }
        }.getOrDefault(emptySet())
    }

    fun toggleTrustedMac(rawMac: String): Set<String> = synchronized(lock) {
        val normalized = OuiVendorLookup.normalizeMac(rawMac)
        if (normalized.isEmpty()) return getTrustedMacs()
        val updated = getTrustedMacs().toMutableSet()
        if (!updated.add(normalized)) {
            updated.remove(normalized)
        }
        val arr = JSONArray()
        updated.sorted().forEach { arr.put(it) }
        runCatching { whitelistFile().writeText(arr.toString()) }
        updated
    }

    fun setTrustedMacs(macs: Set<String>) = synchronized(lock) {
        val normalized = macs.mapNotNull { OuiVendorLookup.normalizeMac(it).takeIf(String::isNotEmpty) }.toSortedSet()
        val arr = JSONArray()
        normalized.forEach { arr.put(it) }
        runCatching { whitelistFile().writeText(arr.toString()) }
    }

    private fun loadAllSnapshotsInternal(): List<NetworkDiagnosticSnapshot> {
        val file = snapshotsFile()
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(parseSnapshot(obj))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistSnapshotsInternal(snapshots: List<NetworkDiagnosticSnapshot>) {
        val arr = JSONArray()
        snapshots.forEach { arr.put(serializeSnapshot(it)) }
        runCatching { snapshotsFile().writeText(arr.toString()) }
    }

    private fun serializeSnapshot(s: NetworkDiagnosticSnapshot): JSONObject {
        val macMapObj = JSONObject()
        s.macToPortMap.forEach { (k, v) -> macMapObj.put(k, v) }

        val ppsMapObj = JSONObject()
        s.broadcastPpsByInterface.forEach { (k, v) -> ppsMapObj.put(k, v) }

        val pktMapObj = JSONObject()
        s.broadcastPacketsByInterface.forEach { (k, v) -> pktMapObj.put(k, v) }

        val neighborMacsArr = JSONArray()
        s.neighborMacs.forEach { neighborMacsArr.put(it) }

        val neighborSummaryObj = JSONObject()
        s.neighborSummaryByMac.forEach { (k, v) -> neighborSummaryObj.put(k, v) }

        return JSONObject().apply {
            put("id", s.id)
            put("routerHost", s.routerHost)
            put("capturedAtMillis", s.capturedAtMillis)
            put("cpuLoadPercent", s.cpuLoadPercent)
            put("healthScore", s.healthScore)
            put("neighborCount", s.neighborCount)
            put("dhcpLeaseCount", s.dhcpLeaseCount)
            put("macToPortMap", macMapObj)
            put("broadcastPpsByInterface", ppsMapObj)
            put("broadcastPacketsByInterface", pktMapObj)
            put("neighborMacs", neighborMacsArr)
            put("neighborSummaryByMac", neighborSummaryObj)
            put("isHealthyBaseline", s.isHealthyBaseline)
        }
    }

    private fun parseSnapshot(obj: JSONObject): NetworkDiagnosticSnapshot {
        val macMap = mutableMapOf<String, String>()
        obj.optJSONObject("macToPortMap")?.let { m ->
            val keys = m.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                macMap[k] = m.optString(k, "")
            }
        }

        val ppsMap = mutableMapOf<String, Long>()
        obj.optJSONObject("broadcastPpsByInterface")?.let { m ->
            val keys = m.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                ppsMap[k] = m.optLong(k, 0L)
            }
        }

        val pktMap = mutableMapOf<String, Long>()
        obj.optJSONObject("broadcastPacketsByInterface")?.let { m ->
            val keys = m.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                pktMap[k] = m.optLong(k, 0L)
            }
        }

        val neighborMacs = mutableSetOf<String>()
        obj.optJSONArray("neighborMacs")?.let { arr ->
            for (i in 0 until arr.length()) {
                val mac = arr.optString(i, "")
                if (mac.isNotBlank()) neighborMacs.add(mac)
            }
        }

        val neighborSummary = mutableMapOf<String, String>()
        obj.optJSONObject("neighborSummaryByMac")?.let { m ->
            val keys = m.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                neighborSummary[k] = m.optString(k, "")
            }
        }

        return NetworkDiagnosticSnapshot(
            id = obj.optString("id", ""),
            routerHost = obj.optString("routerHost", ""),
            capturedAtMillis = obj.optLong("capturedAtMillis", 0L),
            cpuLoadPercent = obj.optInt("cpuLoadPercent", 0),
            healthScore = obj.optInt("healthScore", 100),
            neighborCount = obj.optInt("neighborCount", 0),
            dhcpLeaseCount = obj.optInt("dhcpLeaseCount", 0),
            macToPortMap = macMap,
            broadcastPpsByInterface = ppsMap,
            broadcastPacketsByInterface = pktMap,
            neighborMacs = neighborMacs,
            neighborSummaryByMac = neighborSummary,
            isHealthyBaseline = obj.optBoolean("isHealthyBaseline", false)
        )
    }
}
