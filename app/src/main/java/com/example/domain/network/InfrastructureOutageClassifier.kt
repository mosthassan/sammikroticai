package com.example.domain.network

import androidx.annotation.Keep
import com.example.data.network.DeviceType
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterNeighborDevice
import com.example.data.network.SubnetRange
import java.util.Locale

@Keep
enum class InfraTargetSource(val labelArabic: String) {
    SAVED_DEVICE("جهاز مسجل"),
    MIKROTIK_NEIGHBOR("جار ميكروتك")
}

@Keep
data class WatchableInfraTarget(
    val targetKey: String,
    val savedDeviceId: String? = null,
    val name: String,
    val ipAddress: String,
    val macAddress: String = "",
    val deviceType: DeviceType = DeviceType.ACCESS_POINT,
    val source: InfraTargetSource = InfraTargetSource.SAVED_DEVICE,
    val interfaceName: String = ""
)

@Keep
data class SubscriberExclusionContext(
    val hotspotActiveIps: Set<String> = emptySet(),
    val hotspotActiveMacs: Set<String> = emptySet(),
    val dhcpLeaseIps: Set<String> = emptySet(),
    val dhcpLeaseMacs: Set<String> = emptySet(),
    val arpClientIps: Set<String> = emptySet(),
    val subscriberCidrs: List<String> = emptyList(),
    val infraCidrs: List<String> = emptyList()
)

@Keep
data class ClassificationResult(
    val targets: List<WatchableInfraTarget>,
    val excludedSubscriberCount: Int,
    val skippedMutedCount: Int = 0
)

/**
 * Pure deterministic classifier that isolates true network infrastructure
 * (Routers, APs, Sectors, Switches, Antennas, and verified MNDP/CDP Neighbors)
 * while strictly filtering out subscriber/Hotspot/DHCP client IPs.
 */
object InfrastructureOutageClassifier {

    private val IPV4_REGEX = Regex("""^(?:25[0-5]|2[0-4]\d|1?\d?\d)(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3}$""")

    private val SUBSCRIBER_SUBNET_TOKENS = listOf(
        "hotspot", "client", "subscriber", "user", "dhcp", "pppoe", "ppp",
        "مشترك", "مشتركين", "هوتسبوت", "زبائن", "مستخدم", "كروت", "عملاء"
    )
    private val INFRA_SUBNET_TOKENS = listOf(
        "management", "mgmt", "infra", "tower", "sector", "ap", "bridge", "backbone",
        "إدارة", "اداره", "أبراج", "ابراج", "بث", "اكسس", "سويتش", "راوتر"
    )

    private val INFRA_BOARD_PLATFORM_TOKENS = listOf(
        "mikrotik", "routeros", "rb", "ccr", "crs", "css", "hex", "hap", "lhg", "sxt",
        "groove", "mantbox", "netmetal", "omnitic", "wap", "cap", "disc",
        "ubnt", "ubiquiti", "airmax", "unifi", "nanobeam", "powerbeam", "litebeam",
        "rocket", "mimosa", "cambium", "tp-link", "tenda", "cisco", "switch", "router"
    )

    fun classify(
        savedDevices: List<NetworkDevice>,
        neighbors: List<RouterNeighborDevice>,
        subnets: List<SubnetRange>,
        exclusionContext: SubscriberExclusionContext,
        includeNeighbors: Boolean,
        mutedTargetKeys: Set<String> = emptySet()
    ): ClassificationResult {
        val (classifiedSubCidrs, classifiedInfraCidrs) = splitSubnets(subnets)
        val allSubCidrs = (exclusionContext.subscriberCidrs + classifiedSubCidrs).distinct()
        val allInfraCidrs = (exclusionContext.infraCidrs + classifiedInfraCidrs).distinct()

        val normHotspotIps = exclusionContext.hotspotActiveIps.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val normHotspotMacs = exclusionContext.hotspotActiveMacs.mapNotNull { normalizeMacOrNull(it) }.toSet()
        val normDhcpIps = exclusionContext.dhcpLeaseIps.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val normDhcpMacs = exclusionContext.dhcpLeaseMacs.mapNotNull { normalizeMacOrNull(it) }.toSet()

        val selectedTargets = LinkedHashMap<String, WatchableInfraTarget>()
        val excludedIps = HashSet<String>()
        var mutedCount = 0

        // Track known subscriber universe for transparent UI reporting
        excludedIps.addAll(normHotspotIps)
        excludedIps.addAll(normDhcpIps)
        exclusionContext.arpClientIps.map { it.trim() }.filter { isValidIpv4(it) }.forEach { arpIp ->
            excludedIps.add(arpIp)
        }

        // 1. Saved Infrastructure Devices
        for (device in savedDevices) {
            val ip = device.ipAddress.trim()
            if (!isValidIpv4(ip)) continue
            val mac = normalizeMacOrNull(device.macAddress).orEmpty()

            val isArpImported = device.isArpDiscovered || device.source.contains("ARP", ignoreCase = true)
            val matchesHotspot = ip in normHotspotIps || (mac.isNotBlank() && mac in normHotspotMacs)
            val matchesDhcp = ip in normDhcpIps || (mac.isNotBlank() && mac in normDhcpMacs)
            val inExplicitInfraSubnet = allInfraCidrs.any { VlanTelemetryService.ipMatchesCidr(ip, it) }
            val inSubSubnet = !inExplicitInfraSubnet && allSubCidrs.any { VlanTelemetryService.ipMatchesCidr(ip, it) }

            // Guard against accidentally imported subscriber phones:
            // Any Hotspot-active session or ARP-imported dynamic DHCP/subscriber host is excluded.
            val shouldExcludeAsSubscriber = matchesHotspot || (isArpImported && (matchesDhcp || inSubSubnet))
            if (shouldExcludeAsSubscriber) {
                excludedIps.add(ip)
                continue
            }

            val key = "dev_${device.id}"
            if (key in mutedTargetKeys || ip in mutedTargetKeys) {
                mutedCount++
                continue
            }

            selectedTargets.putIfAbsent(
                ip,
                WatchableInfraTarget(
                    targetKey = key,
                    savedDeviceId = device.id,
                    name = device.name.ifBlank { ip },
                    ipAddress = ip,
                    macAddress = mac,
                    deviceType = device.deviceType,
                    source = InfraTargetSource.SAVED_DEVICE,
                    interfaceName = device.interfaceName
                )
            )
            // Never count saved infrastructure IPs as excluded subscribers
            excludedIps.remove(ip)
        }

        // 2. Verified MikroTik Neighbors (MNDP / CDP)
        if (includeNeighbors) {
            for (nb in neighbors) {
                val ip = nb.ipAddress.trim()
                if (!isValidIpv4(ip)) continue
                if (selectedTargets.containsKey(ip)) continue

                val mac = normalizeMacOrNull(nb.macAddress).orEmpty()
                val matchesHotspot = ip in normHotspotIps || (mac.isNotBlank() && mac in normHotspotMacs)
                val matchesDhcp = ip in normDhcpIps || (mac.isNotBlank() && mac in normDhcpMacs)
                val inExplicitInfraSubnet = allInfraCidrs.any { VlanTelemetryService.ipMatchesCidr(ip, it) }
                val inSubSubnet = !inExplicitInfraSubnet && allSubCidrs.any { VlanTelemetryService.ipMatchesCidr(ip, it) }

                if (matchesHotspot || matchesDhcp || inSubSubnet || !looksLikeInfraNeighbor(nb)) {
                    excludedIps.add(ip)
                    continue
                }

                val key = "nb_$ip"
                if (key in mutedTargetKeys || ip in mutedTargetKeys) {
                    mutedCount++
                    continue
                }

                val inferredType = inferDeviceTypeFromNeighbor(nb)
                val displayName = nb.identity.trim()
                    .ifBlank { nb.board.trim() }
                    .ifBlank { ip }

                selectedTargets[ip] = WatchableInfraTarget(
                    targetKey = key,
                    savedDeviceId = null,
                    name = displayName,
                    ipAddress = ip,
                    macAddress = mac,
                    deviceType = inferredType,
                    source = InfraTargetSource.MIKROTIK_NEIGHBOR,
                    interfaceName = nb.interfaceName
                )
                excludedIps.remove(ip)
            }
        }

        return ClassificationResult(
            targets = selectedTargets.values.toList(),
            excludedSubscriberCount = excludedIps.size,
            skippedMutedCount = mutedCount
        )
    }

    internal fun looksLikeInfraNeighbor(neighbor: RouterNeighborDevice): Boolean {
        val combined = "${neighbor.platform} ${neighbor.board} ${neighbor.version}".lowercase(Locale.ROOT)
        if (combined.isBlank()) return neighbor.identity.isNotBlank()
        return INFRA_BOARD_PLATFORM_TOKENS.any { combined.contains(it) } ||
            neighbor.identity.isNotBlank()
    }

    internal fun inferDeviceTypeFromNeighbor(neighbor: RouterNeighborDevice): DeviceType {
        val combined = "${neighbor.platform} ${neighbor.board} ${neighbor.identity}".lowercase(Locale.ROOT)
        return when {
            combined.contains("switch") || combined.contains("crs") || combined.contains("css") -> DeviceType.SWITCH
            combined.contains("ccr") || combined.contains("rb4011") || combined.contains("rb5009") || combined.contains("hex") -> DeviceType.ROUTER
            combined.contains("lhg") || combined.contains("dish") || combined.contains("powerbeam") || combined.contains("litebeam") -> DeviceType.ANTENNA
            else -> DeviceType.ACCESS_POINT
        }
    }

    internal fun splitSubnets(subnets: List<SubnetRange>): Pair<List<String>, List<String>> {
        val sub = mutableListOf<String>()
        val infra = mutableListOf<String>()
        for (range in subnets) {
            val cidr = range.cidr.trim()
            if (!cidr.contains("/")) continue
            val text = "${range.name} ${range.purpose}".lowercase(Locale.ROOT)
            val isInfra = INFRA_SUBNET_TOKENS.any { text.contains(it) }
            val isSub = SUBSCRIBER_SUBNET_TOKENS.any { text.contains(it) }
            when {
                isInfra && !isSub -> infra.add(cidr)
                isSub -> sub.add(cidr)
            }
        }
        return sub to infra
    }

    internal fun isValidIpv4(ip: String): Boolean = IPV4_REGEX.matches(ip.trim())

    internal fun normalizeMacOrNull(raw: String?): String? {
        val norm = VlanTelemetryService.normalizeMac(raw)
        return norm.takeIf { it.isNotBlank() }
    }
}
