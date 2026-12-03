package com.example.domain.network

import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterNeighborDevice
import com.example.data.wifi.remote.RemoteScanTarget

/**
 * Shared sort modes for Network Devices and Remote Spectrum targets.
 * Default is true numeric IPv4 ascending order (Octet by Octet).
 */
enum class DeviceSortOption(
    val labelAr: String,
    val shortLabelAr: String
) {
    IP_ASC("ترتيب بالـ IP (تصاعدي)", "IP ↑"),
    IP_DESC("ترتيب بالـ IP (تنازلي)", "IP ↓"),
    NAME_ASC("ترتيب بالاسم (أ - ي)", "الاسم"),
    PROTOCOL("ترتيب بنوع النظام", "النظام")
}

/**
 * Shared pure-Kotlin IPv4 numeric sorting & multi-field search engine
 * used across NetworkDevicesScreen and WifiSpectrumScreen (Remote Scan).
 */
object DeviceSortingAndSearch {

    private const val INVALID_IP_SORT_KEY = Long.MAX_VALUE

    /**
     * Parses an IPv4 string (optionally carrying `:port` or `/cidr`) into an unsigned 32-bit
     * sortable [Long] (`0L..4294967295L`) by comparing all 4 octets numerically.
     *
     * Returns [Long.MAX_VALUE] for blank or invalid IPv4 addresses so devices without a valid IP
     * are deterministically placed at the end of sorted lists.
     */
    fun parseIpv4ToSortableLong(rawIp: String?): Long {
        if (rawIp.isNullOrBlank()) return INVALID_IP_SORT_KEY
        val cleaned = rawIp.trim()
            .substringBefore('/')
            .substringBefore(':')
            .trim()
        if (cleaned.isEmpty()) return INVALID_IP_SORT_KEY

        val parts = cleaned.split('.')
        if (parts.size != 4) return INVALID_IP_SORT_KEY

        var result = 0L
        for (part in parts) {
            if (part.isEmpty() || part.length > 3) return INVALID_IP_SORT_KEY
            for (ch in part) {
                if (ch !in '0'..'9') return INVALID_IP_SORT_KEY
            }
            val octet = part.toIntOrNull() ?: return INVALID_IP_SORT_KEY
            if (octet !in 0..255) return INVALID_IP_SORT_KEY
            result = (result shl 8) or octet.toLong()
        }
        return result
    }

    /**
     * True numeric IPv4 comparator:
     * - Valid IPv4 addresses are compared octet by octet (`10.0.0.2` < `10.0.0.10` < `10.0.0.88` < `10.0.1.1`).
     * - Invalid / empty IPs ALWAYS sort to the end (even when [descending] is true).
     */
    fun compareIpv4Numeric(ipA: String?, ipB: String?, descending: Boolean = false): Int {
        val keyA = parseIpv4ToSortableLong(ipA)
        val keyB = parseIpv4ToSortableLong(ipB)

        val validA = keyA != INVALID_IP_SORT_KEY
        val validB = keyB != INVALID_IP_SORT_KEY

        if (validA && validB) {
            return if (descending) keyB.compareTo(keyA) else keyA.compareTo(keyB)
        }
        if (validA && !validB) return -1
        if (!validA && validB) return 1

        // Both invalid/blank: non-blank comes before blank, then case-insensitive tie-breaker
        val strA = ipA?.trim().orEmpty()
        val strB = ipB?.trim().orEmpty()
        if (strA.isNotEmpty() && strB.isEmpty()) return -1
        if (strA.isEmpty() && strB.isNotEmpty()) return 1
        return strA.compareTo(strB, ignoreCase = true)
    }

    private fun protocolSortRank(vendor: DeviceVendorProtocol): Int = when (vendor) {
        DeviceVendorProtocol.MIKROTIK_ROUTEROS -> 0
        DeviceVendorProtocol.OPENWRT_KASDA -> 1
        DeviceVendorProtocol.UBIQUITI_AIROS -> 2
        DeviceVendorProtocol.GENERIC_WEB -> 3
    }

    private fun normalizeMac(value: String): String =
        value.replace(":", "").replace("-", "").replace(" ", "").lowercase()

    private fun matchesVendorKeyword(vendor: DeviceVendorProtocol, queryLower: String): Boolean {
        if (vendor.labelArabic.lowercase().contains(queryLower)) return true
        return when (vendor) {
            DeviceVendorProtocol.MIKROTIK_ROUTEROS ->
                "mikrotik".contains(queryLower) || "routeros".contains(queryLower) || "ميكروتك".contains(queryLower)
            DeviceVendorProtocol.OPENWRT_KASDA ->
                "openwrt".contains(queryLower) || "kasda".contains(queryLower) || "360".contains(queryLower) || "xiaomi".contains(queryLower)
            DeviceVendorProtocol.UBIQUITI_AIROS ->
                "ubiquiti".contains(queryLower) || "ubnt".contains(queryLower) || "airos".contains(queryLower) || "يوبيكويتي".contains(queryLower)
            DeviceVendorProtocol.GENERIC_WEB ->
                "web".contains(queryLower) || "عام".contains(queryLower)
        }
    }

    fun matchesNetworkDeviceQuery(device: NetworkDevice, rawQuery: String): Boolean {
        val q = rawQuery.trim()
        if (q.isEmpty()) return true
        val qLower = q.lowercase()
        val qMac = normalizeMac(q)

        return device.name.contains(q, ignoreCase = true) ||
            device.ipAddress.contains(q, ignoreCase = true) ||
            device.model.contains(q, ignoreCase = true) ||
            device.macAddress.contains(q, ignoreCase = true) ||
            (qMac.length >= 2 && device.macAddress.isNotBlank() && normalizeMac(device.macAddress).contains(qMac)) ||
            device.towerLocation.contains(q, ignoreCase = true) ||
            device.interfaceName.contains(q, ignoreCase = true) ||
            device.notes.contains(q, ignoreCase = true) ||
            matchesVendorKeyword(device.vendor, qLower)
    }

    fun sortNetworkDevices(
        devices: List<NetworkDevice>,
        sortOption: DeviceSortOption = DeviceSortOption.IP_ASC
    ): List<NetworkDevice> {
        val comparator = when (sortOption) {
            DeviceSortOption.IP_ASC -> Comparator<NetworkDevice> { a, b ->
                val ipCmp = compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = false)
                if (ipCmp != 0) ipCmp else a.name.compareTo(b.name, ignoreCase = true)
            }
            DeviceSortOption.IP_DESC -> Comparator<NetworkDevice> { a, b ->
                val ipCmp = compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = true)
                if (ipCmp != 0) ipCmp else a.name.compareTo(b.name, ignoreCase = true)
            }
            DeviceSortOption.NAME_ASC -> Comparator<NetworkDevice> { a, b ->
                val nameCmp = a.name.trim().compareTo(b.name.trim(), ignoreCase = true)
                if (nameCmp != 0) nameCmp else compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = false)
            }
            DeviceSortOption.PROTOCOL -> Comparator<NetworkDevice> { a, b ->
                val protoCmp = protocolSortRank(a.vendor).compareTo(protocolSortRank(b.vendor))
                if (protoCmp != 0) {
                    protoCmp
                } else {
                    val ipCmp = compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = false)
                    if (ipCmp != 0) ipCmp else a.name.compareTo(b.name, ignoreCase = true)
                }
            }
        }
        return devices.sortedWith(comparator)
    }

    fun filterAndSortNetworkDevices(
        devices: List<NetworkDevice>,
        query: String = "",
        statusFilter: DeviceStatus? = null,
        vendorFilter: DeviceVendorProtocol? = null,
        sortOption: DeviceSortOption = DeviceSortOption.IP_ASC
    ): List<NetworkDevice> {
        val filtered = devices.filter { dev ->
            (statusFilter == null || dev.status == statusFilter) &&
                (vendorFilter == null || dev.vendor == vendorFilter) &&
                matchesNetworkDeviceQuery(dev, query)
        }
        return sortNetworkDevices(filtered, sortOption)
    }

    fun sortNeighbors(
        neighbors: List<RouterNeighborDevice>,
        sortOption: DeviceSortOption = DeviceSortOption.IP_ASC
    ): List<RouterNeighborDevice> {
        val comparator = when (sortOption) {
            DeviceSortOption.IP_ASC -> Comparator<RouterNeighborDevice> { a, b ->
                val ipCmp = compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = false)
                if (ipCmp != 0) ipCmp else a.identity.compareTo(b.identity, ignoreCase = true)
            }
            DeviceSortOption.IP_DESC -> Comparator<RouterNeighborDevice> { a, b ->
                val ipCmp = compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = true)
                if (ipCmp != 0) ipCmp else a.identity.compareTo(b.identity, ignoreCase = true)
            }
            DeviceSortOption.NAME_ASC -> Comparator<RouterNeighborDevice> { a, b ->
                val nameCmp = a.identity.trim().compareTo(b.identity.trim(), ignoreCase = true)
                if (nameCmp != 0) nameCmp else compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = false)
            }
            DeviceSortOption.PROTOCOL -> Comparator<RouterNeighborDevice> { a, b ->
                val platCmp = a.platform.compareTo(b.platform, ignoreCase = true)
                if (platCmp != 0) platCmp else compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = false)
            }
        }
        return neighbors.sortedWith(comparator)
    }

    fun matchesRemoteTargetQuery(target: RemoteScanTarget, rawQuery: String): Boolean {
        val q = rawQuery.trim()
        if (q.isEmpty()) return true
        val qLower = q.lowercase()
        val qMac = normalizeMac(q)

        return target.displayName.contains(q, ignoreCase = true) ||
            target.ipAddress.contains(q, ignoreCase = true) ||
            target.model.contains(q, ignoreCase = true) ||
            target.towerLocation.contains(q, ignoreCase = true) ||
            target.preferredInterface.contains(q, ignoreCase = true) ||
            target.macAddress.contains(q, ignoreCase = true) ||
            (qMac.length >= 2 && target.macAddress.isNotBlank() && normalizeMac(target.macAddress).contains(qMac)) ||
            matchesVendorKeyword(target.vendor, qLower)
    }

    fun sortRemoteTargets(
        targets: List<RemoteScanTarget>,
        sortOption: DeviceSortOption = DeviceSortOption.IP_ASC
    ): List<RemoteScanTarget> {
        val comparator = when (sortOption) {
            DeviceSortOption.IP_ASC -> Comparator<RemoteScanTarget> { a, b ->
                val ipCmp = compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = false)
                if (ipCmp != 0) ipCmp else a.displayName.compareTo(b.displayName, ignoreCase = true)
            }
            DeviceSortOption.IP_DESC -> Comparator<RemoteScanTarget> { a, b ->
                val ipCmp = compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = true)
                if (ipCmp != 0) ipCmp else a.displayName.compareTo(b.displayName, ignoreCase = true)
            }
            DeviceSortOption.NAME_ASC -> Comparator<RemoteScanTarget> { a, b ->
                val nameCmp = a.displayName.trim().compareTo(b.displayName.trim(), ignoreCase = true)
                if (nameCmp != 0) nameCmp else compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = false)
            }
            DeviceSortOption.PROTOCOL -> Comparator<RemoteScanTarget> { a, b ->
                val protoCmp = protocolSortRank(a.vendor).compareTo(protocolSortRank(b.vendor))
                if (protoCmp != 0) {
                    protoCmp
                } else {
                    val ipCmp = compareIpv4Numeric(a.ipAddress, b.ipAddress, descending = false)
                    if (ipCmp != 0) ipCmp else a.displayName.compareTo(b.displayName, ignoreCase = true)
                }
            }
        }
        return targets.sortedWith(comparator)
    }

    fun filterAndSortRemoteTargets(
        targets: List<RemoteScanTarget>,
        query: String = "",
        vendorFilter: DeviceVendorProtocol? = null,
        sortOption: DeviceSortOption = DeviceSortOption.IP_ASC
    ): List<RemoteScanTarget> {
        val filtered = targets.filter { target ->
            (vendorFilter == null || target.vendor == vendorFilter) &&
                matchesRemoteTargetQuery(target, query)
        }
        return sortRemoteTargets(filtered, sortOption)
    }
}
