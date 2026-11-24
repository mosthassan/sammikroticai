package com.example.data.network

import androidx.annotation.Keep

@Keep
enum class ClientConnectionSource(val labelArabic: String) {
    HOTSPOT("Hotspot"),
    DHCP("DHCP"),
    ARP("ARP"),
    BRIDGE_HOST("نشط بالواجهة"),
    HOTSPOT_DHCP("Hotspot + DHCP")
}

@Keep
data class VlanConnectedClient(
    val dedupeKey: String,
    val macAddress: String,
    val ipAddress: String,
    val displayName: String,
    val voucherOrUser: String? = null,
    val hostName: String? = null,
    val source: ClientConnectionSource,
    val interfaceName: String,
    val uptime: String = "-",
    val downloadBytes: Long = 0L,
    val uploadBytes: Long = 0L
) {
    val totalBytes: Long get() = downloadBytes + uploadBytes
}

@Keep
data class VlanTelemetryCard(
    val id: String,
    val name: String,
    val vlanId: Int,
    val parentInterface: String,
    val comment: String = "",
    val isRunning: Boolean = false,
    val isDisabled: Boolean = false,
    val hasHotspotServer: Boolean = false,
    val lastLinkUpTime: String = "-",
    val linkDowns: Int = 0,
    val downloadBytes: Long = 0L, // Router TX out toward VLAN subscribers
    val uploadBytes: Long = 0L,   // Router RX in from VLAN subscribers
    val linkedAccessPointName: String? = null,
    val linkedAccessPointIp: String? = null,
    val connectedClients: List<VlanConnectedClient> = emptyList(),
    val waitingDhcpClients: List<VlanConnectedClient> = emptyList(),
    val hotspotClientCount: Int = 0,
    val dhcpArpClientCount: Int = 0,
    val totalConnectedCount: Int = 0,
    val liveDownloadMbps: Double = 0.0,
    val liveUploadMbps: Double = 0.0
) {
    val totalTrafficBytes: Long get() = downloadBytes + uploadBytes
    val isActiveHealthy: Boolean get() = isRunning && !isDisabled
    val waitingDhcpCount: Int get() = waitingDhcpClients.size
}

@Keep
data class VlanTelemetrySnapshot(
    val profileId: String,
    val routerHost: String,
    val routerLabel: String,
    val cpuLoadPercent: Int = 0,
    val routerUptime: String = "-",
    val vlans: List<VlanTelemetryCard> = emptyList(),
    val capturedAtEpochMs: Long = System.currentTimeMillis(),
    val fromCache: Boolean = false
) {
    /**
     * Global active real clients across active/running VLANs, deduplicated by MAC/dedupeKey.
     * Waiting/unauthenticated DHCP leases are strictly excluded.
     */
    val totalUniqueClients: Int
        get() = vlans
            .asSequence()
            .filter { it.isActiveHealthy }
            .flatMap { it.connectedClients.asSequence() }
            .map { it.dedupeKey }
            .toSet()
            .size

    val totalWaitingDhcpCount: Int get() = vlans.sumOf { it.waitingDhcpClients.size }
    val runningVlansCount: Int get() = vlans.count { it.isActiveHealthy }
    val totalDownloadBytes: Long get() = vlans.sumOf { it.downloadBytes }
    val totalUploadBytes: Long get() = vlans.sumOf { it.uploadBytes }
}

internal data class VlanRawRouterPayload(
    val cpuLoadPercent: Int,
    val routerUptime: String,
    val interfaces: List<Map<String, String>>,
    val vlans: List<Map<String, String>>,
    val ipAddresses: List<Map<String, String>>,
    val hotspotServers: List<Map<String, String>>,
    val dhcpServers: List<Map<String, String>>,
    val hotspotActive: List<Map<String, String>>,
    val dhcpLeases: List<Map<String, String>>,
    val arpEntries: List<Map<String, String>>,
    val bridgeHosts: List<Map<String, String>> = emptyList()
)
