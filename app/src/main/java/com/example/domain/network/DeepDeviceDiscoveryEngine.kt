package com.example.domain.network

import androidx.annotation.Keep
import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.OuiVendorLookup
import com.example.data.network.RouterNeighborDevice
import com.example.data.network.SubnetRange
import java.util.Locale
import java.util.UUID

@Keep
data class RawRouterDiscoveryBundle(
    val neighborRows: List<Map<String, String>> = emptyList(),
    val arpRows: List<Map<String, String>> = emptyList(),
    val dhcpLeaseRows: List<Map<String, String>> = emptyList(),
    val hotspotBindingRows: List<Map<String, String>> = emptyList(),
    val ipAddressRows: List<Map<String, String>> = emptyList(),
    val hotspotActiveRows: List<Map<String, String>> = emptyList(),
    val pingResponsiveIps: Set<String> = emptySet(),
    val routerCpuLoad: Int? = null,
    val fetchedAtMs: Long = System.currentTimeMillis()
)

@Keep
data class DeepDiscoveredCandidate(
    val ipAddress: String,
    val macAddress: String = "",
    val vendorName: String = OuiVendorLookup.UNKNOWN_VENDOR_AR,
    val inferredProtocol: DeviceVendorProtocol = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
    val inferredDeviceType: DeviceType = DeviceType.ACCESS_POINT,
    val suggestedName: String = ipAddress,
    val interfaceName: String = "bridge-LAN",
    val boardOrModel: String = "",
    val comment: String = "",
    val arpStatusLabel: String = "",
    val sources: Set<DiscoverySourceType> = emptySet(),
    val isBehindNonWdsBridge: Boolean = false,
    val sharedBridgeMacCount: Int = 1,
    val isInfrastructureLikely: Boolean = false,
    val isHotspotSubscriber: Boolean = false,
    val isAlreadyRegistered: Boolean = false,
    val registeredDeviceName: String? = null,
    val confidenceScore: Int = 0
) {
    fun toPreFilledNetworkDevice(): NetworkDevice {
        val sourceSummary = sources.joinToString(" + ") { it.labelArabic }
        val autoNote = buildString {
            if (comment.isNotBlank()) append(comment)
            if (isBehindNonWdsBridge) {
                if (isNotEmpty()) append(" • ")
                append("مكتشف خلف رابط نانو بدون WDS (ARP-NAT · $sharedBridgeMacCount أجهزة تشترك بنفس الماك)")
            }
            if (sourceSummary.isNotBlank()) {
                if (isNotEmpty()) append(" • ")
                append("المصدر: $sourceSummary")
            }
        }
        val parts = ipAddress.split(".")
        val inferredSubnet = if (parts.size == 4) "${parts[0]}.${parts[1]}.${parts[2]}.0/24" else "10.10.1.0/24"
        return NetworkDevice(
            id = UUID.randomUUID().toString(),
            name = suggestedName.ifBlank { ipAddress },
            ipAddress = ipAddress,
            deviceType = inferredDeviceType,
            vendor = inferredProtocol,
            model = boardOrModel.ifBlank {
                if (vendorName != OuiVendorLookup.UNKNOWN_VENDOR_AR) vendorName else "MikroTik RouterBOARD"
            },
            managementPort = inferredProtocol.defaultPort,
            webManagementPort = 80,
            subnet = inferredSubnet,
            macAddress = macAddress,
            towerLocation = "",
            interfaceName = interfaceName.ifBlank { "bridge-LAN" },
            status = DeviceStatus.UNCHECKED,
            source = if (isBehindNonWdsBridge) "اكتشاف عميق (خلف نانو)" else "اكتشاف عميق ($sourceSummary)",
            notes = autoNote
        )
    }
}

@Keep
data class DeepDiscoverySnapshot(
    val candidates: List<DeepDiscoveredCandidate> = emptyList(),
    val routerSubnets: List<String> = emptyList(),
    val routerSelfIps: Set<String> = emptySet(),
    val liveOccupancyByIp: Map<String, LiveRouterIpOccupancy> = emptyMap(),
    val hiddenBehindNanoCount: Int = 0,
    val infraCandidateCount: Int = 0,
    val subscriberFilteredCount: Int = 0,
    val routerCpuLoad: Int? = null,
    val fetchedAtMs: Long = System.currentTimeMillis()
)

/**
 * Multi-source MikroTik Deep Discovery & Correlation Engine.
 *
 * Solves the real-world ISP blind spot where Access Points behind non-WDS
 * Ubiquiti NanoStation M5/M2 bridges vanish from `/ip/neighbor/print` and
 * appear in `/ip/arp/print` sharing the NanoStation's WLAN MAC (ARP-NAT / Proxy-ARP),
 * or appear via `/ip/dhcp-server/lease/print`, `/ip/hotspot/ip-binding/print` (bypassed),
 * and optional management-subnet Ping sweeps.
 */
object DeepDeviceDiscoveryEngine {

    private val ZERO_OR_BROADCAST_MACS = setOf(
        "",
        "00:00:00:00:00:00",
        "FF:FF:FF:FF:FF:FF"
    )

    private val INFRA_HOSTNAME_HINTS = listOf(
        "ap", "nano", "ubnt", "m5", "m2", "sector", "tower", "bridge", "ptp", "ptmp",
        "rocket", "powerbeam", "litebeam", "lhg", "sxt", "basebox", "netmetal",
        "mantbox", "mikrotik", "switch", "crs", "css", "ccr", "rb", "tplink", "tp-link",
        "tenda", "totolink", "ruijie", "reyee", "cambium", "mimosa", "kt708", "unifi",
        "مرسل", "لاقط", "مستقبل", "سيكتور", "برج", "أكسس", "اكسس", "نانو", "باوربيم", "سويتش"
    )

    private data class MutableAccumulator(
        val ip: String,
        var mac: String = "",
        var interfaceName: String = "",
        var hostName: String = "",
        var boardOrModel: String = "",
        var platform: String = "",
        var comment: String = "",
        var arpStatusLabel: String = "",
        var isStaticArp: Boolean = false,
        var isStaticDhcp: Boolean = false,
        var isBypassedHotspot: Boolean = false,
        val sources: MutableSet<DiscoverySourceType> = linkedSetOf()
    )

    fun correlate(
        bundle: RawRouterDiscoveryBundle,
        registeredDevices: List<NetworkDevice>,
        configuredSubnets: List<SubnetRange> = emptyList(),
        approvedSubnet: String = ""
    ): DeepDiscoverySnapshot {
        val registeredByIp = registeredDevices
            .filter { it.ipAddress.isNotBlank() }
            .associateBy { it.ipAddress.trim() }

        val (subscriberCidrs, configuredInfraCidrs) = InfrastructureOutageClassifier.splitSubnets(configuredSubnets)
        val infraCidrs = buildList {
            addAll(configuredInfraCidrs)
            val cleanApproved = approvedSubnet.trim()
            if (cleanApproved.contains("/") && subscriberCidrs.none { it.equals(cleanApproved, ignoreCase = true) }) {
                add(cleanApproved)
            }
        }.distinct()

        // 1. Parse Router Own IPs & Subnets from /ip/address/print
        val routerSelfIps = LinkedHashSet<String>()
        val routerSelfInterfaceByIp = HashMap<String, String>()
        val detectedSubnets = LinkedHashSet<String>()
        for (row in bundle.ipAddressRows) {
            if (row["disabled"].equals("true", ignoreCase = true)) continue
            val rawAddr = row["address"]?.trim().orEmpty()
            val ip = rawAddr.substringBefore("/").trim()
            val iface = row["interface"]?.trim().orEmpty()
            if (IpConflictGuard.isValidIpv4(ip)) {
                routerSelfIps.add(ip)
                if (iface.isNotBlank()) routerSelfInterfaceByIp[ip] = iface
                IpConflictGuard.toCanonicalSubnetCidr(rawAddr)?.let { cidr ->
                    if (!cidr.startsWith("127.")) detectedSubnets.add(cidr)
                }
            }
        }

        // 2. Active Hotspot Subscribers (for strict subscriber isolation)
        val hotspotActiveIps = HashSet<String>()
        val hotspotActiveMacs = HashSet<String>()
        for (row in bundle.hotspotActiveRows) {
            row["address"]?.trim()?.takeIf { IpConflictGuard.isValidIpv4(it) }?.let { hotspotActiveIps.add(it) }
            OuiVendorLookup.normalizeMac(row["mac-address"]).takeIf { it !in ZERO_OR_BROADCAST_MACS }?.let {
                hotspotActiveMacs.add(it)
            }
        }

        val accumulators = LinkedHashMap<String, MutableAccumulator>()
        fun accFor(ip: String): MutableAccumulator = accumulators.getOrPut(ip) { MutableAccumulator(ip) }

        // 3. Ingest Neighbors (/ip/neighbor/print)
        for (row in bundle.neighborRows) {
            val ip = row["address"]?.trim()?.takeIf { IpConflictGuard.isValidIpv4(it) }
                ?: row["address4"]?.trim()?.takeIf { IpConflictGuard.isValidIpv4(it) }
                ?: continue
            if (ip in routerSelfIps) continue
            val acc = accFor(ip)
            acc.sources.add(DiscoverySourceType.NEIGHBOR)
            val mac = OuiVendorLookup.normalizeMac(row["mac-address"])
            if (mac !in ZERO_OR_BROADCAST_MACS) acc.mac = mac
            val iface = com.example.domain.wifi.WirelessInterfaceSanitizer.extractDisplayUplinkPort(row["interface"])
            if (iface.isNotBlank()) acc.interfaceName = iface
            val identity = row["identity"]?.trim().orEmpty()
            if (identity.isNotBlank()) acc.hostName = identity
            val platform = row["platform"]?.trim().orEmpty()
            val board = row["board"]?.trim().orEmpty().ifBlank { row["system-description"]?.trim().orEmpty() }
            if (platform.isNotBlank()) acc.platform = platform
            if (board.isNotBlank()) acc.boardOrModel = listOf(platform, board).filter { it.isNotBlank() }.distinct().joinToString(" ")
        }

        // 4. Ingest ARP (/ip/arp/print) + Track Shared MACs (Non-WDS NanoStation ARP-NAT signature!)
        val arpIpsByMac = HashMap<String, LinkedHashSet<String>>()
        for (row in bundle.arpRows) {
            if (row["disabled"].equals("true", ignoreCase = true) || row["invalid"].equals("true", ignoreCase = true)) continue
            val ip = row["address"]?.trim().orEmpty()
            if (!IpConflictGuard.isValidIpv4(ip) || ip in routerSelfIps) continue
            val statusLower = row["status"]?.trim().orEmpty().lowercase(Locale.ROOT)
            if (statusLower == "failed") continue

            val mac = OuiVendorLookup.normalizeMac(row["mac-address"])
            val iface = row["interface"]?.trim().orEmpty()
            val comment = row["comment"]?.trim().orEmpty()
            val isDynamic = row["dynamic"]?.equals("true", ignoreCase = true) == true
            val isComplete = row["complete"]?.equals("true", ignoreCase = true) == true || statusLower == "reachable"

            val acc = accFor(ip)
            acc.sources.add(DiscoverySourceType.ARP)
            if (mac !in ZERO_OR_BROADCAST_MACS && acc.mac.isBlank()) acc.mac = mac
            val cleanIface = com.example.domain.wifi.WirelessInterfaceSanitizer.extractDisplayUplinkPort(iface)
            if (cleanIface.isNotBlank() && acc.interfaceName.isBlank()) acc.interfaceName = cleanIface
            if (comment.isNotBlank() && acc.comment.isBlank()) acc.comment = comment
            if (row.containsKey("dynamic") && !isDynamic) acc.isStaticArp = true
            acc.arpStatusLabel = buildShortArpLabel(statusLower, isComplete, isDynamic)

            if (mac !in ZERO_OR_BROADCAST_MACS) {
                arpIpsByMac.getOrPut(mac) { LinkedHashSet() }.add(ip)
            }
        }

        // 5. Ingest DHCP Leases (/ip/dhcp-server/lease/print)
        for (row in bundle.dhcpLeaseRows) {
            if (row["disabled"].equals("true", ignoreCase = true)) continue
            val ip = row["address"]?.trim().orEmpty()
            if (!IpConflictGuard.isValidIpv4(ip) || ip in routerSelfIps) continue
            val statusLower = row["status"]?.trim().orEmpty().lowercase(Locale.ROOT)
            val isDynamic = row["dynamic"]?.equals("true", ignoreCase = true) == true
            // Keep bound leases OR static reservations
            if (isDynamic && statusLower.isNotBlank() && statusLower != "bound") continue

            val mac = OuiVendorLookup.normalizeMac(row["mac-address"])
            val hostName = row["host-name"]?.trim().orEmpty()
            val comment = row["comment"]?.trim().orEmpty()
            val server = row["server"]?.trim().orEmpty()

            val acc = accFor(ip)
            acc.sources.add(DiscoverySourceType.DHCP_LEASE)
            if (mac !in ZERO_OR_BROADCAST_MACS && acc.mac.isBlank()) acc.mac = mac
            if (hostName.isNotBlank() && acc.hostName.isBlank()) acc.hostName = hostName
            if (comment.isNotBlank() && acc.comment.isBlank()) acc.comment = comment
            val cleanServer = com.example.domain.wifi.WirelessInterfaceSanitizer.extractDisplayUplinkPort(server)
            if (cleanServer.isNotBlank() && acc.interfaceName.isBlank()) acc.interfaceName = cleanServer
            if (row.containsKey("dynamic") && !isDynamic) acc.isStaticDhcp = true
        }

        // 6. Ingest Hotspot IP-Bindings (/ip/hotspot/ip-binding/print) — bypassed devices are almost always APs/NanoStations!
        for (row in bundle.hotspotBindingRows) {
            if (row["disabled"].equals("true", ignoreCase = true)) continue
            val bindingType = row["type"]?.trim().orEmpty().lowercase(Locale.ROOT)
            if (bindingType == "blocked") continue
            val ip = row["address"]?.trim()?.takeIf { IpConflictGuard.isValidIpv4(it) }
                ?: row["to-address"]?.trim()?.takeIf { IpConflictGuard.isValidIpv4(it) }
                ?: continue
            if (ip in routerSelfIps) continue

            val mac = OuiVendorLookup.normalizeMac(row["mac-address"])
            val comment = row["comment"]?.trim().orEmpty()
            val server = row["server"]?.trim().orEmpty()

            val acc = accFor(ip)
            acc.sources.add(DiscoverySourceType.HOTSPOT_BYPASS)
            if (bindingType.isBlank() || bindingType == "bypassed") {
                acc.isBypassedHotspot = true
            }
            if (mac !in ZERO_OR_BROADCAST_MACS && acc.mac.isBlank()) acc.mac = mac
            if (comment.isNotBlank() && acc.comment.isBlank()) acc.comment = comment
            val cleanServer = com.example.domain.wifi.WirelessInterfaceSanitizer.extractDisplayUplinkPort(server)
            if (cleanServer.isNotBlank() && cleanServer != "all" && acc.interfaceName.isBlank()) acc.interfaceName = cleanServer
        }

        // 7. Ingest Ping-Responsive Management Sweep IPs
        for (ip in bundle.pingResponsiveIps) {
            val clean = ip.trim()
            if (!IpConflictGuard.isValidIpv4(clean) || clean in routerSelfIps) continue
            accFor(clean).sources.add(DiscoverySourceType.PING_SWEEP)
        }

        // 8. Build Candidates + Live Occupancy Map
        val candidates = ArrayList<DeepDiscoveredCandidate>(accumulators.size)
        val liveOccupancy = LinkedHashMap<String, LiveRouterIpOccupancy>(accumulators.size + routerSelfIps.size)

        // Add Router Self IPs to liveOccupancy so user can NEVER assign router's own IP to an AP!
        for (selfIp in routerSelfIps) {
            liveOccupancy[selfIp] = LiveRouterIpOccupancy(
                ipAddress = selfIp,
                vendorName = "MikroTik",
                interfaceName = routerSelfInterfaceByIp[selfIp].orEmpty(),
                hostName = "الراوتر الرئيسي",
                sources = setOf(DiscoverySourceType.ROUTER_SELF),
                isRouterSelfIp = true
            )
        }

        var hiddenBehindNanoCount = 0
        var infraCount = 0
        var subscriberFilteredCount = 0

        for ((ip, acc) in accumulators) {
            val mac = acc.mac
            val vendorName = OuiVendorLookup.lookupVendor(mac)
            val isKnownNetworkVendor = vendorName != OuiVendorLookup.UNKNOWN_VENDOR_AR
            val sharedMacIps = if (mac !in ZERO_OR_BROADCAST_MACS) arpIpsByMac[mac].orEmpty() else emptySet()
            val sharedMacCount = sharedMacIps.size

            val isHotspotSubByIp = ip in hotspotActiveIps
            val isHotspotSubByMac = mac.isNotBlank() && mac in hotspotActiveMacs && sharedMacCount <= 1
            val isHotspotSubscriber = (isHotspotSubByIp || isHotspotSubByMac) && !acc.isBypassedHotspot

            // Non-WDS NanoStation ARP-NAT / Proxy-ARP signature:
            // Multiple distinct IPs appear in ARP with the EXACT same MAC (especially Ubiquiti/networking OUI)
            // and this IP is NOT in /ip/neighbor/print and NOT a Hotspot active subscriber phone.
            val isBehindNonWdsBridge = sharedMacCount >= 2 &&
                !isHotspotSubscriber &&
                (isKnownNetworkVendor || acc.isBypassedHotspot || acc.isStaticArp || acc.isStaticDhcp)

            val inInfraSubnet = infraCidrs.any { VlanTelemetryService.ipMatchesCidr(ip, it) }
            val inSubSubnet = !inInfraSubnet && subscriberCidrs.any { VlanTelemetryService.ipMatchesCidr(ip, it) }
            val textHints = "${acc.hostName} ${acc.comment} ${acc.boardOrModel} ${acc.platform}".lowercase(Locale.ROOT)
            val hasInfraNameHint = INFRA_HOSTNAME_HINTS.any { textHints.contains(it) }

            val registered = registeredByIp[ip]
            val isAlreadyRegistered = registered != null

            val isInfrastructureLikely = when {
                isAlreadyRegistered -> true
                acc.isBypassedHotspot -> true
                DiscoverySourceType.NEIGHBOR in acc.sources && !isHotspotSubscriber -> true
                isBehindNonWdsBridge -> true
                isHotspotSubscriber -> false
                acc.isStaticArp || acc.isStaticDhcp -> !inSubSubnet || isKnownNetworkVendor || hasInfraNameHint
                isKnownNetworkVendor -> true
                hasInfraNameHint -> true
                DiscoverySourceType.PING_SWEEP in acc.sources && !inSubSubnet -> true
                inInfraSubnet -> true
                else -> false
            }

            if (isBehindNonWdsBridge) hiddenBehindNanoCount++
            if (isInfrastructureLikely) infraCount++ else subscriberFilteredCount++

            val inferredProtocol = inferProtocol(vendorName, acc.platform, acc.boardOrModel, textHints)
            val inferredType = inferDeviceType(acc, textHints, isBehindNonWdsBridge)
            val suggestedName = acc.comment.ifBlank { acc.hostName }
                .ifBlank {
                    when {
                        isBehindNonWdsBridge -> "AP خلف نانو ($ip)"
                        isKnownNetworkVendor -> "$vendorName ($ip)"
                        else -> ip
                    }
                }

            val confidence = computeConfidence(
                acc = acc,
                isKnownVendor = isKnownNetworkVendor,
                isBehindNonWdsBridge = isBehindNonWdsBridge,
                hasInfraHint = hasInfraNameHint,
                isHotspotSubscriber = isHotspotSubscriber
            )

            candidates.add(
                DeepDiscoveredCandidate(
                    ipAddress = ip,
                    macAddress = mac,
                    vendorName = vendorName,
                    inferredProtocol = inferredProtocol,
                    inferredDeviceType = inferredType,
                    suggestedName = suggestedName,
                    interfaceName = acc.interfaceName,
                    boardOrModel = acc.boardOrModel.ifBlank { if (isKnownNetworkVendor) vendorName else "" },
                    comment = acc.comment,
                    arpStatusLabel = acc.arpStatusLabel,
                    sources = acc.sources.toSet(),
                    isBehindNonWdsBridge = isBehindNonWdsBridge,
                    sharedBridgeMacCount = sharedMacCount.coerceAtLeast(1),
                    isInfrastructureLikely = isInfrastructureLikely,
                    isHotspotSubscriber = isHotspotSubscriber,
                    isAlreadyRegistered = isAlreadyRegistered,
                    registeredDeviceName = registered?.name,
                    confidenceScore = confidence
                )
            )

            liveOccupancy[ip] = LiveRouterIpOccupancy(
                ipAddress = ip,
                macAddress = mac,
                vendorName = vendorName,
                interfaceName = acc.interfaceName,
                hostName = acc.comment.ifBlank { acc.hostName },
                sources = acc.sources.toSet(),
                isRouterSelfIp = false
            )
        }

        val sortedCandidates = candidates.sortedWith(
            compareByDescending<DeepDiscoveredCandidate> { it.isInfrastructureLikely }
                .thenBy { it.isAlreadyRegistered }
                .thenByDescending { it.isBehindNonWdsBridge }
                .thenByDescending { it.confidenceScore }
                .thenBy { IpConflictGuard.ipv4ToLong(it.ipAddress) ?: Long.MAX_VALUE }
        )

        return DeepDiscoverySnapshot(
            candidates = sortedCandidates,
            routerSubnets = detectedSubnets.toList(),
            routerSelfIps = routerSelfIps,
            liveOccupancyByIp = liveOccupancy,
            hiddenBehindNanoCount = hiddenBehindNanoCount,
            infraCandidateCount = infraCount,
            subscriberFilteredCount = subscriberFilteredCount,
            routerCpuLoad = bundle.routerCpuLoad,
            fetchedAtMs = bundle.fetchedAtMs
        )
    }

    private fun inferProtocol(
        vendorName: String,
        platform: String,
        boardOrModel: String,
        textHints: String
    ): DeviceVendorProtocol {
        val combined = "$vendorName $platform $boardOrModel $textHints".lowercase(Locale.ROOT)
        return when {
            combined.contains("ubiquiti") || combined.contains("ubnt") ||
                combined.contains("nano") || combined.contains("airmax") ||
                combined.contains("airos") || combined.contains("powerbeam") ||
                combined.contains("litebeam") || combined.contains("rocket") ||
                combined.contains("unifi") -> DeviceVendorProtocol.UBIQUITI_AIROS
            combined.contains("openwrt") || combined.contains("kasda") ||
                combined.contains("kt708") -> DeviceVendorProtocol.OPENWRT_KASDA
            combined.contains("mikrotik") || combined.contains("routeros") -> DeviceVendorProtocol.MIKROTIK_ROUTEROS
            vendorName != OuiVendorLookup.UNKNOWN_VENDOR_AR -> DeviceVendorProtocol.GENERIC_WEB
            else -> DeviceVendorProtocol.MIKROTIK_ROUTEROS
        }
    }

    private fun inferDeviceType(
        acc: MutableAccumulator,
        textHints: String,
        isBehindNonWdsBridge: Boolean
    ): DeviceType {
        return when {
            textHints.contains("switch") || textHints.contains("crs") || textHints.contains("css") || textHints.contains("سويتش") ->
                DeviceType.SWITCH
            textHints.contains("ccr") || textHints.contains("rb4011") || textHints.contains("rb5009") || textHints.contains("hex") || textHints.contains("راوتر") ->
                DeviceType.ROUTER
            textHints.contains("station") || textHints.contains("لاقط") || textHints.contains("مستقبل") ->
                DeviceType.STATION
            textHints.contains("lhg") || textHints.contains("dish") || textHints.contains("powerbeam") || textHints.contains("litebeam") || textHints.contains("باوربيم") ->
                DeviceType.ANTENNA
            isBehindNonWdsBridge -> DeviceType.ACCESS_POINT
            else -> DeviceType.ACCESS_POINT
        }
    }

    private fun computeConfidence(
        acc: MutableAccumulator,
        isKnownVendor: Boolean,
        isBehindNonWdsBridge: Boolean,
        hasInfraHint: Boolean,
        isHotspotSubscriber: Boolean
    ): Int {
        if (isHotspotSubscriber) return 5
        var score = 10
        if (DiscoverySourceType.NEIGHBOR in acc.sources) score += 45
        if (acc.isBypassedHotspot) score += 40
        if (isBehindNonWdsBridge) score += 35
        if (isKnownVendor) score += 25
        if (acc.isStaticArp || acc.isStaticDhcp) score += 20
        if (hasInfraHint) score += 15
        if (DiscoverySourceType.PING_SWEEP in acc.sources) score += 10
        return score.coerceAtMost(100)
    }

    private fun buildShortArpLabel(statusLower: String, isComplete: Boolean, isDynamic: Boolean): String {
        val state = when {
            statusLower == "reachable" -> "نشط"
            statusLower == "stale" -> "خامل"
            statusLower == "delay" || statusLower == "probe" -> "فحص"
            isComplete -> "مكتمل"
            else -> ""
        }
        val origin = if (isDynamic) "ديناميكي" else "ثابت"
        return if (state.isNotBlank()) "$state · $origin" else origin
    }
}
