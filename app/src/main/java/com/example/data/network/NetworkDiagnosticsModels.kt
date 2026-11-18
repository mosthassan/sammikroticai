package com.example.data.network

import java.util.UUID

enum class DiagnosticSeverity(val priority: Int, val labelAr: String) {
    CRITICAL(0, "حرجة"),
    WARNING(1, "تحذير"),
    INFO(2, "معلومة")
}

enum class DiagnosticCategory(val labelAr: String) {
    MAC_FLAPPING_LOOP("لوب وتذبذب MAC"),
    ROGUE_DHCP("سيرفر DHCP دخيل"),
    BROADCAST_STORM("عاصفة برودكاست"),
    UNKNOWN_DEVICE("جهاز جديد / غير معروف"),
    ROUTER_CPU_GUARD("حماية معالج الراوتر"),
    DHCP_ALERT_INACTIVE("تنبيه DHCP Alert غير مفعّل")
}

/**
 * Field-technician diagnostic card answering the 4 direct operational questions:
 * 1. What is the problem?
 * 2. Where exactly is it located? (Port + MNDP neighbor if available)
 * 3. What device is causing it? (MAC + OUI vendor)
 * 4. What is the recommended field action? (+ Copyable RouterOS command, NEVER auto-executed)
 */
data class DiagnosticFinding(
    val id: String = UUID.randomUUID().toString(),
    val category: DiagnosticCategory,
    val severity: DiagnosticSeverity,
    val titleAr: String,
    val whatProblemAr: String,
    val whereLocationAr: String,
    val suspectDeviceAr: String,
    val recommendedActionAr: String,
    val copyableCommand: String? = null,
    val affectedPort: String = "",
    val suspectMac: String = ""
)

data class InterfaceBroadcastStat(
    val name: String,
    val running: Boolean,
    val rxBroadcastPackets: Long,
    val txBroadcastPackets: Long,
    val rxBroadcastPps: Long = 0L,
    val txBroadcastPps: Long = 0L
) {
    val totalBroadcastPackets: Long get() = rxBroadcastPackets + txBroadcastPackets
    val totalBroadcastPps: Long get() = rxBroadcastPps + txBroadcastPps
}

data class BridgeHostEntry(
    val macAddress: String,
    val onInterface: String,
    val bridge: String = "",
    val isDynamic: Boolean = true
)

data class NetworkNeighborDevice(
    val macAddress: String,
    val ipAddress: String,
    val interfaceName: String,
    val identity: String,
    val platform: String,
    val version: String,
    val vendor: String,
    val source: String, // "MNDP", "ARP", or "MNDP + ARP"
    val isTrusted: Boolean = false
)

data class MacPortObservation(
    val macAddress: String,
    val interfaceName: String,
    val timestampMillis: Long
)

data class MacFlapDetection(
    val macAddress: String,
    val vendor: String,
    val ports: List<String>,
    val transitionCount: Int,
    val windowSeconds: Long,
    val sequenceSummary: String
)

/**
 * Lightweight rolling snapshot saved in local JSON (max 24 snapshots, isolated from AppDatabase).
 */
data class NetworkDiagnosticSnapshot(
    val id: String = UUID.randomUUID().toString(),
    val routerHost: String,
    val capturedAtMillis: Long,
    val cpuLoadPercent: Int,
    val healthScore: Int,
    val neighborCount: Int,
    val dhcpLeaseCount: Int,
    val macToPortMap: Map<String, String>,
    val broadcastPpsByInterface: Map<String, Long>,
    val broadcastPacketsByInterface: Map<String, Long> = emptyMap(),
    val neighborMacs: Set<String> = emptySet(),
    val neighborSummaryByMac: Map<String, String> = emptyMap(),
    val isHealthyBaseline: Boolean = false
)

data class BroadcastSpikeDiff(
    val interfaceName: String,
    val baselinePps: Long,
    val currentPps: Long,
    val increaseFactor: Int
)

data class DeviceChangeDiff(
    val macAddress: String,
    val vendor: String,
    val label: String,
    val previousPort: String? = null,
    val currentPort: String? = null
)

data class SnapshotDiffReport(
    val baselineCapturedAtMillis: Long,
    val currentCapturedAtMillis: Long,
    val broadcastSpikes: List<BroadcastSpikeDiff>,
    val newDevices: List<DeviceChangeDiff>,
    val missingDevices: List<DeviceChangeDiff>,
    val movedDevices: List<DeviceChangeDiff>,
    val neighborDelta: Int,
    val leaseDelta: Int
) {
    val hasChanges: Boolean
        get() = broadcastSpikes.isNotEmpty() ||
            newDevices.isNotEmpty() ||
            missingDevices.isNotEmpty() ||
            movedDevices.isNotEmpty()
}

data class NetworkDiagnosticsReport(
    val routerHost: String,
    val capturedAtMillis: Long,
    val cpuLoadPercent: Int,
    val cpuGuardTriggered: Boolean,
    val dhcpAlertConfigured: Boolean,
    val healthScore: Int,
    val findings: List<DiagnosticFinding>,
    val neighbors: List<NetworkNeighborDevice>,
    val interfaceStats: List<InterfaceBroadcastStat>,
    val dhcpLeaseCount: Int,
    val snapshot: NetworkDiagnosticSnapshot,
    val diffWithLastHealthy: SnapshotDiffReport? = null
) {
    val healthStatusAr: String
        get() = when {
            cpuGuardTriggered -> "ضغط معالج مرتفع"
            healthScore >= 85 && findings.none { it.severity == DiagnosticSeverity.CRITICAL } -> "سليمة"
            healthScore >= 55 && findings.none { it.severity == DiagnosticSeverity.CRITICAL } -> "تحذير"
            else -> "حرجة"
        }

    val healthSeverity: AuditSeverity
        get() = when {
            cpuGuardTriggered || healthScore < 55 || findings.any { it.severity == DiagnosticSeverity.CRITICAL } -> AuditSeverity.CRITICAL
            healthScore < 85 || findings.any { it.severity == DiagnosticSeverity.WARNING } -> AuditSeverity.WARNING
            else -> AuditSeverity.HEALTHY
        }
}

data class NetworkDiagnosticsUiState(
    val isScanning: Boolean = false,
    val autoRefreshEnabled: Boolean = false,
    val autoRefreshIntervalSeconds: Int = 15,
    val cpuGuardPausedMessage: String? = null,
    val lastReport: NetworkDiagnosticsReport? = null,
    val trustedMacs: Set<String> = emptySet(),
    val savedSnapshotsCount: Int = 0,
    val showDiffWithHealthy: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null
)
