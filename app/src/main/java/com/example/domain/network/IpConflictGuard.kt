package com.example.domain.network

import androidx.annotation.Keep
import com.example.data.network.NetworkDevice

@Keep
enum class DiscoverySourceType(val labelArabic: String) {
    NEIGHBOR("جيران"),
    ARP("ARP"),
    DHCP_LEASE("DHCP"),
    HOTSPOT_BYPASS("Bypassed"),
    PING_SWEEP("Ping"),
    ROUTER_SELF("الراوتر")
}

@Keep
data class LiveRouterIpOccupancy(
    val ipAddress: String,
    val macAddress: String = "",
    val vendorName: String = "",
    val interfaceName: String = "",
    val hostName: String = "",
    val sources: Set<DiscoverySourceType> = emptySet(),
    val isRouterSelfIp: Boolean = false
) {
    fun buildArabicDescription(): String {
        if (isRouterSelfIp) {
            val ifacePart = interfaceName.takeIf { it.isNotBlank() }?.let { " على الواجهة $it" }.orEmpty()
            return "عنوان IP تابع للراوتر الرئيسي نفسه$ifacePart"
        }
        val parts = mutableListOf<String>()
        if (hostName.isNotBlank() && !hostName.equals(ipAddress, ignoreCase = true)) {
            parts.add(hostName)
        }
        if (vendorName.isNotBlank() && vendorName != "جهاز غير معروف") {
            parts.add(vendorName)
        }
        if (macAddress.isNotBlank()) {
            parts.add("MAC: $macAddress")
        }
        if (interfaceName.isNotBlank()) {
            parts.add("المنفذ: $interfaceName")
        }
        val sourceText = sources.joinToString("+") { it.labelArabic }
        val details = if (parts.isEmpty()) "جهاز نشط على الراوتر" else parts.joinToString(" • ")
        return if (sourceText.isNotBlank()) "$details ($sourceText)" else details
    }
}

sealed class IpCheckOutcome {
    data object Empty : IpCheckOutcome()
    data object InvalidFormat : IpCheckOutcome()
    data class RegisteredConflict(val device: NetworkDevice) : IpCheckOutcome()
    data class LiveRouterOccupied(val occupancy: LiveRouterIpOccupancy) : IpCheckOutcome()
    data object Available : IpCheckOutcome()
}

/**
 * Real-time dual-layer IP conflict guard and CIDR next-free-IP suggester.
 * Layer 1: Hard block against all locally registered devices.
 * Layer 2: Live router table check (ARP, DHCP Leases, Neighbors, Hotspot Bypassed, Router IPs).
 */
object IpConflictGuard {

    private val IPV4_REGEX = Regex("""^(?:25[0-5]|2[0-4]\d|1?\d?\d)(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3}$""")

    fun isValidIpv4(ip: String): Boolean = IPV4_REGEX.matches(ip.trim())

    fun checkIp(
        ip: String,
        excludeDeviceId: String?,
        registeredDevices: List<NetworkDevice>,
        liveOccupancy: Map<String, LiveRouterIpOccupancy> = emptyMap()
    ): IpCheckOutcome {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return IpCheckOutcome.Empty
        if (!isValidIpv4(cleanIp)) return IpCheckOutcome.InvalidFormat

        val registeredConflict = registeredDevices.firstOrNull { device ->
            (excludeDeviceId == null || device.id != excludeDeviceId) &&
                device.ipAddress.trim().equals(cleanIp, ignoreCase = true)
        }
        if (registeredConflict != null) {
            return IpCheckOutcome.RegisteredConflict(registeredConflict)
        }

        val live = liveOccupancy[cleanIp]
        if (live != null) {
            return IpCheckOutcome.LiveRouterOccupied(live)
        }

        return IpCheckOutcome.Available
    }

    /**
     * Finds the lowest free host IPv4 address within [subnetCidr] (e.g., "10.10.1.0/24"),
     * skipping network/broadcast addresses, gateway (.1 and [gatewayIp]), all registered devices,
     * and all live router occupied IPs.
     */
    fun suggestNextFreeIp(
        subnetCidr: String,
        registeredDevices: List<NetworkDevice>,
        liveOccupancy: Map<String, LiveRouterIpOccupancy> = emptyMap(),
        gatewayIp: String? = null,
        preferredStartHostOffset: Int = 2
    ): String? {
        val parsed = parseCidrRange(subnetCidr) ?: return null
        val occupied = HashSet<Long>(registeredDevices.size + liveOccupancy.size + 4)

        registeredDevices.forEach { d ->
            ipv4ToLong(d.ipAddress.trim())?.let { occupied.add(it) }
        }
        liveOccupancy.keys.forEach { ip ->
            ipv4ToLong(ip.trim())?.let { occupied.add(it) }
        }
        gatewayIp?.trim()?.let { gw ->
            ipv4ToLong(gw)?.let { occupied.add(it) }
        }
        // Reserve .1 gateway by default inside the subnet
        occupied.add(parsed.networkAddress + 1L)

        val firstUsable = parsed.networkAddress + preferredStartHostOffset.coerceAtLeast(1).toLong()
        val lastUsable = (parsed.broadcastAddress - 1L).coerceAtMost(parsed.networkAddress + 2048L)
        if (firstUsable > lastUsable) return null

        var candidate = firstUsable
        while (candidate <= lastUsable) {
            if (candidate !in occupied) {
                return longToIpv4(candidate)
            }
            candidate++
        }
        return null
    }

    /**
     * Enumerates usable host IPv4 addresses inside [subnetCidr] for safe management-range Ping sweeps.
     * Strictly capped at [maxHosts] (default 254, i.e., one /24) to protect router CPU.
     */
    fun enumerateCidrHosts(
        subnetCidr: String,
        maxHosts: Int = 254,
        excludeIps: Set<String> = emptySet()
    ): List<String> {
        val parsed = parseCidrRange(subnetCidr) ?: return emptyList()
        val firstUsable = parsed.networkAddress + 1L
        val lastUsable = parsed.broadcastAddress - 1L
        if (firstUsable > lastUsable) return emptyList()

        val safeCap = maxHosts.coerceIn(1, 254)
        val excludedLongs = excludeIps.mapNotNull { ipv4ToLong(it.trim()) }.toSet()
        val result = ArrayList<String>(minOf(safeCap, (lastUsable - firstUsable + 1L).toInt()))

        var current = firstUsable
        while (current <= lastUsable && result.size < safeCap) {
            if (current !in excludedLongs) {
                result.add(longToIpv4(current))
            }
            current++
        }
        return result
    }

    /**
     * Converts a RouterOS /ip/address string (e.g., "10.0.0.1/24") into its canonical /24 network CIDR ("10.0.0.0/24").
     */
    fun toCanonicalSubnetCidr(addressOrCidr: String): String? {
        val clean = addressOrCidr.trim()
        val parts = clean.split("/")
        val ipLong = ipv4ToLong(parts.firstOrNull().orEmpty()) ?: return null
        val prefix = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(16, 30) ?: 24
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val network = ipLong and mask
        return "${longToIpv4(network)}/$prefix"
    }

    internal data class ParsedCidr(
        val networkAddress: Long,
        val broadcastAddress: Long,
        val prefixLength: Int
    )

    internal fun parseCidrRange(cidrInput: String): ParsedCidr? {
        val clean = cidrInput.trim()
        if (clean.isBlank()) return null
        val parts = clean.split("/")
        val ipPart = parts[0].trim()
        val prefix = if (parts.size >= 2) {
            parts[1].trim().toIntOrNull() ?: return null
        } else {
            24
        }
        if (prefix !in 16..30) return null
        val ipLong = ipv4ToLong(ipPart) ?: return null
        val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val network = ipLong and mask
        val broadcast = network or (mask.inv() and 0xFFFFFFFFL)
        return ParsedCidr(network, broadcast, prefix)
    }

    internal fun ipv4ToLong(ip: String): Long? {
        if (!isValidIpv4(ip)) return null
        val octets = ip.split(".")
        return ((octets[0].toLong() shl 24) or
            (octets[1].toLong() shl 16) or
            (octets[2].toLong() shl 8) or
            octets[3].toLong()) and 0xFFFFFFFFL
    }

    internal fun longToIpv4(value: Long): String {
        val a = (value shr 24) and 0xFF
        val b = (value shr 16) and 0xFF
        val c = (value shr 8) and 0xFF
        val d = value and 0xFF
        return "$a.$b.$c.$d"
    }
}
