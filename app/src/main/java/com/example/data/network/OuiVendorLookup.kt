package com.example.data.network

/**
 * Offline OUI (Organizationally Unique Identifier) MAC Vendor Lookup.
 * Covers the most common networking & ISP equipment vendors in the field
 * (MikroTik, Ubiquiti, TP-Link, Huawei, Tenda, Totolink, D-Link, Netis,
 * Ruijie, Xiaomi, Cisco, Cambium) without requiring internet access.
 */
object OuiVendorLookup {

    const val UNKNOWN_VENDOR_AR = "جهاز غير معروف"

    private val OUI_MAP: Map<String, String> = mapOf(
        // MikroTik (RouterBOARD)
        "00:0C:42" to "MikroTik",
        "08:55:31" to "MikroTik",
        "18:FD:74" to "MikroTik",
        "2C:C8:1B" to "MikroTik",
        "48:8F:5A" to "MikroTik",
        "4C:5E:0C" to "MikroTik",
        "64:D1:54" to "MikroTik",
        "6C:3B:6B" to "MikroTik",
        "74:4D:28" to "MikroTik",
        "78:9A:18" to "MikroTik",
        "B8:69:F4" to "MikroTik",
        "C4:AD:34" to "MikroTik",
        "CC:2D:E0" to "MikroTik",
        "D4:01:C3" to "MikroTik",
        "D4:CA:6D" to "MikroTik",
        "DC:2C:6E" to "MikroTik",
        "E4:8D:8C" to "MikroTik",
        "F4:1E:57" to "MikroTik",

        // Ubiquiti Networks (airMAX / UniFi / EdgeMAX)
        "00:15:6D" to "Ubiquiti",
        "00:27:22" to "Ubiquiti",
        "04:18:D6" to "Ubiquiti",
        "18:E8:29" to "Ubiquiti",
        "24:5A:4C" to "Ubiquiti",
        "24:A4:3C" to "Ubiquiti",
        "44:D9:E7" to "Ubiquiti",
        "68:72:51" to "Ubiquiti",
        "68:D7:9A" to "Ubiquiti",
        "74:83:C2" to "Ubiquiti",
        "74:AC:B9" to "Ubiquiti",
        "78:8A:20" to "Ubiquiti",
        "80:2A:A8" to "Ubiquiti",
        "B4:FB:E4" to "Ubiquiti",
        "DC:9F:DB" to "Ubiquiti",
        "E0:63:DA" to "Ubiquiti",
        "F0:9F:C2" to "Ubiquiti",
        "FC:EC:DA" to "Ubiquiti",

        // TP-Link
        "00:27:19" to "TP-Link",
        "14:CC:20" to "TP-Link",
        "18:A6:F7" to "TP-Link",
        "30:B5:C2" to "TP-Link",
        "50:C7:BF" to "TP-Link",
        "54:AF:97" to "TP-Link",
        "60:E3:27" to "TP-Link",
        "70:4F:57" to "TP-Link",
        "98:DA:C4" to "TP-Link",
        "AC:84:C6" to "TP-Link",
        "B0:4E:26" to "TP-Link",
        "C0:25:E9" to "TP-Link",
        "D8:0D:17" to "TP-Link",
        "E8:94:F6" to "TP-Link",
        "F4:F2:6D" to "TP-Link",

        // Huawei
        "00:46:4B" to "Huawei",
        "00:E0:FC" to "Huawei",
        "04:F9:38" to "Huawei",
        "20:F3:A3" to "Huawei",
        "28:6E:D4" to "Huawei",
        "48:46:FB" to "Huawei",
        "70:72:3C" to "Huawei",
        "88:CF:98" to "Huawei",
        "AC:E2:15" to "Huawei",
        "C8:D1:5E" to "Huawei",
        "E0:24:7F" to "Huawei",
        "F4:C7:14" to "Huawei",

        // Tenda
        "04:95:E6" to "Tenda",
        "50:2B:73" to "Tenda",
        "58:D9:D5" to "Tenda",
        "B0:DF:C1" to "Tenda",
        "C8:3A:35" to "Tenda",
        "CC:2D:21" to "Tenda",
        "D8:32:14" to "Tenda",
        "E8:65:D4" to "Tenda",

        // Totolink
        "08:10:78" to "Totolink",
        "08:10:79" to "Totolink",
        "64:EE:B7" to "Totolink",
        "78:44:76" to "Totolink",
        "C8:E7:D8" to "Totolink",
        "F4:28:53" to "Totolink",

        // D-Link
        "00:17:9A" to "D-Link",
        "00:22:B0" to "D-Link",
        "1C:7E:E5" to "D-Link",
        "28:10:7B" to "D-Link",
        "78:54:2E" to "D-Link",
        "90:94:E4" to "D-Link",
        "B8:A3:86" to "D-Link",
        "C8:BE:19" to "D-Link",
        "F0:7D:68" to "D-Link",

        // Netis
        "00:26:44" to "Netis",
        "04:8D:38" to "Netis",
        "E4:BE:ED" to "Netis",

        // Ruijie / Reyee
        "00:1A:A9" to "Ruijie",
        "14:14:4B" to "Ruijie",
        "58:69:6C" to "Ruijie",
        "80:05:88" to "Ruijie",
        "C0:B8:E6" to "Ruijie",
        "EC:B9:70" to "Ruijie",

        // Xiaomi / Redmi (frequently flashed with OpenWrt)
        "0C:1D:AF" to "Xiaomi",
        "28:6C:07" to "Xiaomi",
        "34:CE:00" to "Xiaomi",
        "50:64:2B" to "Xiaomi",
        "64:09:80" to "Xiaomi",
        "78:11:DC" to "Xiaomi",
        "88:C3:97" to "Xiaomi",
        "9C:99:A0" to "Xiaomi",
        "C4:0B:CB" to "Xiaomi",
        "F8:A4:5F" to "Xiaomi",

        // Kasda Networks (KT series / OpenWrt)
        "00:1A:2B" to "Kasda",
        "00:25:68" to "Kasda",
        "44:94:FC" to "Kasda",
        "6C:B0:CE" to "Kasda",
        "90:17:AC" to "Kasda",
        "C8:51:95" to "Kasda",

        // 360 / Qihoo (360T7M / OpenWrt)
        "00:E0:4C" to "360 / Qihoo",
        "10:05:B1" to "360 / Qihoo",
        "34:96:72" to "360 / Qihoo",
        "50:FA:84" to "360 / Qihoo",
        "88:25:93" to "360 / Qihoo",
        "B8:F8:83" to "360 / Qihoo",

        // Cisco
        "00:00:0C" to "Cisco",
        "00:1B:D5" to "Cisco",
        "00:24:14" to "Cisco",
        "3C:CE:73" to "Cisco",
        "58:97:BD" to "Cisco",
        "70:CA:9B" to "Cisco",
        "A4:93:4C" to "Cisco",
        "CC:EF:48" to "Cisco",
        "F4:CF:E2" to "Cisco",

        // Cambium Networks
        "00:04:56" to "Cambium",
        "00:1A:11" to "Cambium",
        "58:C1:7A" to "Cambium",
        "BC:E6:7C" to "Cambium"
    )

    /**
     * Normalizes a MAC address string to uppercase `AA:BB:CC:DD:EE:FF` format.
     * Returns empty string if input does not contain at least 6 hex characters.
     */
    fun normalizeMac(rawMac: String?): String {
        val hexOnly = rawMac.orEmpty()
            .trim()
            .filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            .uppercase()
        if (hexOnly.length < 6) return ""
        val trimmed = if (hexOnly.length >= 12) hexOnly.substring(0, 12) else hexOnly
        return trimmed.chunked(2).joinToString(":")
    }

    /**
     * Extracts the 3-byte OUI prefix (`AA:BB:CC`) from any valid MAC string.
     */
    fun extractOuiPrefix(rawMac: String?): String {
        val normalized = normalizeMac(rawMac)
        return if (normalized.length >= 8) normalized.substring(0, 8) else ""
    }

    /**
     * Looks up the hardware vendor name from the offline OUI table.
     */
    fun lookupVendor(rawMac: String?): String {
        val prefix = extractOuiPrefix(rawMac)
        if (prefix.isEmpty()) return UNKNOWN_VENDOR_AR
        return OUI_MAP[prefix] ?: UNKNOWN_VENDOR_AR
    }

    /**
     * Returns true if the MAC belongs to a known ISP/networking equipment manufacturer.
     */
    fun isKnownVendor(rawMac: String?): Boolean = lookupVendor(rawMac) != UNKNOWN_VENDOR_AR

    /**
     * Automatically suggests the matching [DeviceVendorProtocol] from a device's MAC address (OUI)
     * and optional model/name hint (e.g., Kasda KT, 360T7M, Xiaomi, LiteBeam, NanoStation, RouterBOARD).
     */
    fun suggestVendorProtocol(
        rawMac: String?,
        modelHint: String? = null
    ): DeviceVendorProtocol? {
        val ouiVendor = lookupVendor(rawMac)
        if (ouiVendor != UNKNOWN_VENDOR_AR) {
            when {
                ouiVendor.equals("MikroTik", ignoreCase = true) ->
                    return DeviceVendorProtocol.MIKROTIK_ROUTEROS
                ouiVendor.equals("Ubiquiti", ignoreCase = true) ->
                    return DeviceVendorProtocol.UBIQUITI_AIROS
                ouiVendor.equals("Kasda", ignoreCase = true) ||
                    ouiVendor.contains("360", ignoreCase = true) ||
                    ouiVendor.equals("Xiaomi", ignoreCase = true) ||
                    ouiVendor.equals("Totolink", ignoreCase = true) ->
                    return DeviceVendorProtocol.OPENWRT_KASDA
            }
        }

        val hint = modelHint.orEmpty().trim()
        if (hint.isBlank()) return null
        return when {
            hint.contains("MikroTik", ignoreCase = true) ||
                hint.contains("RouterOS", ignoreCase = true) ||
                hint.contains("RouterBOARD", ignoreCase = true) ||
                hint.contains("hAP", ignoreCase = true) ||
                hint.contains("cAP", ignoreCase = true) ||
                hint.contains("LHG", ignoreCase = true) ||
                hint.contains("SXT", ignoreCase = true) ||
                hint.contains("MantBox", ignoreCase = true) -> DeviceVendorProtocol.MIKROTIK_ROUTEROS

            hint.contains("Ubiquiti", ignoreCase = true) ||
                hint.contains("UBNT", ignoreCase = true) ||
                hint.contains("airOS", ignoreCase = true) ||
                hint.contains("airMAX", ignoreCase = true) ||
                hint.contains("LiteBeam", ignoreCase = true) ||
                hint.contains("NanoStation", ignoreCase = true) ||
                hint.contains("PowerBeam", ignoreCase = true) ||
                hint.contains("Rocket", ignoreCase = true) ||
                hint.contains("NanoBeam", ignoreCase = true) -> DeviceVendorProtocol.UBIQUITI_AIROS

            hint.contains("OpenWrt", ignoreCase = true) ||
                hint.contains("Kasda", ignoreCase = true) ||
                hint.contains("KT", ignoreCase = false) ||
                hint.contains("360T7", ignoreCase = true) ||
                hint.contains("T7M", ignoreCase = true) ||
                hint.contains("Qihoo", ignoreCase = true) ||
                hint.contains("Xiaomi", ignoreCase = true) ||
                hint.contains("Redmi", ignoreCase = true) ||
                hint.contains("AX3000", ignoreCase = true) ||
                hint.contains("WR30U", ignoreCase = true) -> DeviceVendorProtocol.OPENWRT_KASDA

            else -> null
        }
    }
}
