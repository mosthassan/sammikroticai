package com.example.domain.wifi

import com.example.data.wifi.remote.PrivateIpGuard
import java.util.Locale

/**
 * Single authoritative sanitizer separating wired router uplink ports (e.g. `ether9,bridge-LAN`)
 * from real on-device wireless radio interfaces (e.g. `ath0`, `wlan1`, `wifi1`, `radio0`).
 *
 * Returns `null` whenever a raw value cannot safely represent a wireless radio interface so
 * callers fall back cleanly to adapter auto-detection instead of crashing on [PrivateIpGuard].
 * [PrivateIpGuard.requireSafeInterfaceName] remains untouched as the last line of defense.
 */
object WirelessInterfaceSanitizer {

    private val WIRED_UPLINK_PREFIXES = listOf(
        "bridge",
        "ether",
        "sfp",
        "vlan",
        "combo",
        "bonding",
        "pppoe",
        "lte",
        "wan",
        "lan"
    )

    private val SHELL_INJECTION_CHARS = setOf(';', '|', '&', '`', '$', '\n', '\r', '\\', '/', '(', ')', '<', '>', '\'', '"')

    /**
     * Picks a valid wireless interface name or returns `null` when [raw] is blank, contains
     * commas/whitespace, fails [PrivateIpGuard.isValidWirelessInterfaceName], or refers to a
     * known wired router uplink/bridge port.
     */
    fun pick(raw: String?): String? {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return null
        if (clean.contains(',')) return null
        if (clean.any { it.isWhitespace() }) return null
        if (!PrivateIpGuard.isValidWirelessInterfaceName(clean)) return null
        if (isKnownWiredUplinkInterface(clean)) return null
        return clean
    }

    /**
     * Returns `true` iff [raw] is a valid on-device wireless interface name.
     */
    fun isValidWirelessInterfaceName(raw: String?): Boolean = pick(raw) != null

    /**
     * Detects explicit shell/command injection characters (distinct from benign wired port names
     * such as `ether9,bridge-LAN`) so explicit override injection attempts are still rejected.
     */
    fun containsShellInjection(raw: String?): Boolean {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return false
        return clean.any { it in SHELL_INJECTION_CHARS }
    }

    /**
     * Extracts a clean single router uplink port label for UI display from raw MikroTik neighbor
     * or discovery strings such as `ether9,bridge-LAN` -> `ether9`. Never returns `"bridge-LAN"`
     * as a synthetic fallback when blank.
     */
    fun extractDisplayUplinkPort(raw: String?): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return ""
        val firstSegment = clean.substringBefore(',').trim()
        return firstSegment
    }

    /**
     * Migrates legacy single-field [interfaceName] into `(uplinkPort, wirelessInterface)` on load.
     * - If either new field is already populated, sanitizes both without overwriting user intent.
     * - If both new fields are blank and legacy [interfaceName] is a valid wireless radio name
     *   (e.g. `ath0`, `wlan1`, `radio0`), places it in `wirelessInterface`.
     * - Otherwise (e.g. `ether9,bridge-LAN`, `bridge-LAN`, `ether3`), moves the clean uplink
     *   segment into `uplinkPort` and clears `wirelessInterface`.
     */
    fun migrateLegacyInterfaceName(
        interfaceName: String,
        uplinkPort: String,
        wirelessInterface: String
    ): Pair<String, String> {
        val cleanUplink = uplinkPort.trim()
        val cleanWireless = wirelessInterface.trim()
        if (cleanUplink.isNotEmpty() || cleanWireless.isNotEmpty()) {
            val normalizedUplink = if (cleanUplink.contains(',')) {
                extractDisplayUplinkPort(cleanUplink)
            } else {
                cleanUplink
            }
            return normalizedUplink to pick(cleanWireless).orEmpty()
        }

        val cleanLegacy = interfaceName.trim()
        if (cleanLegacy.isEmpty()) return "" to ""

        val validWireless = pick(cleanLegacy)
        return if (validWireless != null) {
            "" to validWireless
        } else {
            extractDisplayUplinkPort(cleanLegacy) to ""
        }
    }

    private fun isKnownWiredUplinkInterface(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        if (lower == "lo" || lower == "br-lan") return true
        return WIRED_UPLINK_PREFIXES.any { prefix ->
            lower == prefix ||
                lower.startsWith("$prefix-") ||
                lower.startsWith("${prefix}_") ||
                (lower.startsWith(prefix) && lower.length > prefix.length && lower[prefix.length].isDigit())
        }
    }
}
