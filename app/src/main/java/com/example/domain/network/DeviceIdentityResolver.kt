package com.example.domain.network

import com.example.data.network.DeviceStatus
import com.example.data.network.NetworkDevice
import com.example.data.network.OuiVendorLookup
import com.example.data.network.RouterNeighborDevice
import com.example.domain.wifi.WirelessInterfaceSanitizer

/**
 * Deterministic identity resolution and smart non-destructive merge rules for [NetworkDevice].
 *
 * Matching precedence (strict):
 * 1. Normalized full 12-hex MAC address (via [OuiVendorLookup.normalizeMac]), ignoring zero/broadcast MACs.
 * 2. Trimmed IP address when MAC is absent on either side (or fallback when no MAC match exists and MACs do not conflict).
 * 3. Stable device [NetworkDevice.id] for backward compatibility.
 */
object DeviceIdentityResolver {

    const val FIELD_NAME = "name"
    const val FIELD_IP_ADDRESS = "ipAddress"
    const val FIELD_MAC_ADDRESS = "macAddress"
    const val FIELD_TOWER_LOCATION = "towerLocation"
    const val FIELD_NOTES = "notes"
    const val FIELD_MODEL = "model"
    const val FIELD_CREDENTIALS = "credentials"
    const val FIELD_PASSWORD = "password"
    const val FIELD_VENDOR = "vendor"
    const val FIELD_DEVICE_TYPE = "deviceType"
    const val FIELD_MANAGEMENT_PORT = "managementPort"
    const val FIELD_WEB_MANAGEMENT_PORT = "webManagementPort"
    const val FIELD_UPLINK_PORT = "uplinkPort"
    const val FIELD_WIRELESS_INTERFACE = "wirelessInterface"
    const val FIELD_FREQUENCY = "frequency"
    const val FIELD_CHANNEL_WIDTH = "channelWidth"
    const val FIELD_SUBNET = "subnet"

    private const val ZERO_MAC_COMPACT = "000000000000"
    private const val BROADCAST_MAC_COMPACT = "ffffffffffff"

    /**
     * Normalizes a MAC address to uppercase colon-separated form (`AA:BB:CC:DD:EE:FF`)
     * using [OuiVendorLookup.normalizeMac]. Returns empty string for invalid, partial (<12 hex),
     * zero (`00:00:00:00:00:00`), or broadcast (`FF:FF:FF:FF:FF:FF`) MACs.
     */
    fun normalizeFullMac(rawMac: String?): String {
        val normalized = OuiVendorLookup.normalizeMac(rawMac)
        val compact = normalized.replace(":", "").lowercase()
        if (compact.length != 12) return ""
        if (compact == ZERO_MAC_COMPACT || compact == BROADCAST_MAC_COMPACT) return ""
        return normalized
    }

    /**
     * Returns compact 12-character lowercase hex MAC (e.g., `dc9fdb112233`) for stable keys & matching,
     * or empty string if the MAC is missing or invalid.
     */
    fun normalizeMacCompact(rawMac: String?): String {
        val full = normalizeFullMac(rawMac)
        return if (full.isBlank()) "" else full.replace(":", "").lowercase()
    }

    /**
     * Computes the deterministic Firestore document key for a [NetworkDevice] under
     * `users/{uid}/network_devices/{deviceStableKey}`.
     *
     * Uses compact lowercase normalized MAC when available, otherwise falls back to sanitized [NetworkDevice.id].
     */
    fun stableCloudKey(device: NetworkDevice): String {
        val macKey = normalizeMacCompact(device.macAddress)
        if (macKey.isNotBlank()) return macKey
        return sanitizeDocumentKey(device.id)
    }

    fun sanitizeDocumentKey(rawId: String): String {
        val cleaned = rawId.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
        return cleaned.ifBlank { "dev_unknown" }
    }

    /**
     * Finds the best existing [NetworkDevice] matching [candidate] in strict precedence order:
     * 1. Normalized full MAC address.
     * 2. IP address (when MAC is absent on either candidate or existing).
     * 3. Device [NetworkDevice.id] (backward compatibility).
     */
    fun findMatch(
        candidate: NetworkDevice,
        existing: List<NetworkDevice>
    ): NetworkDevice? {
        val candidateMac = normalizeMacCompact(candidate.macAddress)
        val candidateIp = candidate.ipAddress.trim()
        val candidateId = candidate.id.trim()

        // 1. Strict MAC match
        if (candidateMac.isNotBlank()) {
            existing.firstOrNull { normalizeMacCompact(it.macAddress) == candidateMac }?.let { return it }
        }

        // 2. IP match when MAC is absent on at least one side
        if (candidateIp.isNotBlank()) {
            existing.firstOrNull { dev ->
                dev.ipAddress.trim().equals(candidateIp, ignoreCase = true) &&
                    (candidateMac.isBlank() || normalizeMacCompact(dev.macAddress).isBlank())
            }?.let { return it }
        }

        // 3. ID fallback
        if (candidateId.isNotBlank()) {
            existing.firstOrNull { it.id.trim() == candidateId }?.let { return it }
        }

        return null
    }

    /**
     * Finds the registered [NetworkDevice] corresponding to a discovered [RouterNeighborDevice]
     * using strict MAC-first then IP matching.
     */
    fun findMatchForNeighbor(
        neighbor: RouterNeighborDevice,
        existing: List<NetworkDevice>
    ): NetworkDevice? {
        val neighborMac = normalizeMacCompact(neighbor.macAddress)
        val neighborIp = neighbor.ipAddress.trim()

        // 1. Strict MAC match first (handles DHCP / changed IP cleanly)
        if (neighborMac.isNotBlank()) {
            existing.firstOrNull { normalizeMacCompact(it.macAddress) == neighborMac }?.let { return it }
        }

        // 2. IP match fallback (when MAC is absent on either side, or for legacy devices without MAC)
        if (neighborIp.isNotBlank()) {
            existing.firstOrNull { dev ->
                dev.ipAddress.trim().equals(neighborIp, ignoreCase = true) &&
                    (neighborMac.isBlank() || normalizeMacCompact(dev.macAddress).isBlank())
            }?.let { return it }
        }

        return null
    }

    /**
     * Computes which user-editable fields should be tracked in [NetworkDevice.userEditedFields]
     * when a device is created or edited via the UI.
     */
    fun computeUserEditedFields(
        previous: NetworkDevice?,
        edited: NetworkDevice
    ): Set<String> {
        val tracked = LinkedHashSet<String>()
        if (previous != null) {
            tracked.addAll(previous.userEditedFields)
        }
        tracked.addAll(edited.userEditedFields)

        if (previous == null) {
            if (edited.name.isNotBlank()) tracked.add(FIELD_NAME)
            if (edited.towerLocation.isNotBlank()) tracked.add(FIELD_TOWER_LOCATION)
            if (edited.notes.isNotBlank()) tracked.add(FIELD_NOTES)
            if (edited.model.isNotBlank()) tracked.add(FIELD_MODEL)
            if (edited.credentials.isNotBlank()) tracked.add(FIELD_CREDENTIALS)
            if (edited.password.isNotBlank()) tracked.add(FIELD_PASSWORD)
            if (edited.uplinkPort.isNotBlank()) tracked.add(FIELD_UPLINK_PORT)
            if (edited.wirelessInterface.isNotBlank()) tracked.add(FIELD_WIRELESS_INTERFACE)
            if (edited.frequency.isNotBlank()) tracked.add(FIELD_FREQUENCY)
            if (edited.channelWidth.isNotBlank()) tracked.add(FIELD_CHANNEL_WIDTH)
            if (edited.subnet.isNotBlank()) tracked.add(FIELD_SUBNET)
            tracked.add(FIELD_VENDOR)
            tracked.add(FIELD_DEVICE_TYPE)
            tracked.add(FIELD_MANAGEMENT_PORT)
            tracked.add(FIELD_WEB_MANAGEMENT_PORT)
        } else {
            if (edited.name.trim() != previous.name.trim()) tracked.add(FIELD_NAME)
            if (edited.towerLocation.trim() != previous.towerLocation.trim()) tracked.add(FIELD_TOWER_LOCATION)
            if (edited.notes.trim() != previous.notes.trim()) tracked.add(FIELD_NOTES)
            if (edited.model.trim() != previous.model.trim()) tracked.add(FIELD_MODEL)
            if (edited.credentials.trim() != previous.credentials.trim()) tracked.add(FIELD_CREDENTIALS)
            if (edited.password != previous.password) tracked.add(FIELD_PASSWORD)
            if (edited.vendor != previous.vendor) tracked.add(FIELD_VENDOR)
            if (edited.deviceType != previous.deviceType) tracked.add(FIELD_DEVICE_TYPE)
            if (edited.managementPort != previous.managementPort) tracked.add(FIELD_MANAGEMENT_PORT)
            if (edited.webManagementPort != previous.webManagementPort) tracked.add(FIELD_WEB_MANAGEMENT_PORT)
            if (edited.uplinkPort.trim() != previous.uplinkPort.trim()) tracked.add(FIELD_UPLINK_PORT)
            if (edited.wirelessInterface.trim() != previous.wirelessInterface.trim()) tracked.add(FIELD_WIRELESS_INTERFACE)
            if (edited.frequency.trim() != previous.frequency.trim()) tracked.add(FIELD_FREQUENCY)
            if (edited.channelWidth.trim() != previous.channelWidth.trim()) tracked.add(FIELD_CHANNEL_WIDTH)
            if (edited.subnet.trim() != previous.subnet.trim()) tracked.add(FIELD_SUBNET)
        }
        return tracked
    }

    /**
     * Merges live router/neighbor telemetry into an [existing] registered device while
     * strictly preserving every user-authored field (`name`, `towerLocation`, `notes`,
     * non-blank `model`, `credentials`, `password`, `vendor`, `deviceType`,
     * `managementPort`, `webManagementPort`, `wirelessInterface`, `frequency`).
     *
     * Only live fields (`status`, `pingLatencyMs`, `lastCheckedTime`, updated `ipAddress`
     * when matched by MAC, `isArpDiscovered`, `arpStatusText`, plus blank MAC/uplink enrichment)
     * are updated.
     */
    fun mergeLiveTelemetryPreservingUserEdits(
        existing: NetworkDevice,
        liveStatus: DeviceStatus? = null,
        livePingLatencyMs: Double? = null,
        liveLastCheckedTime: String? = null,
        liveIpAddress: String? = null,
        liveMacAddress: String? = null,
        liveUplinkPort: String? = null,
        liveModel: String? = null,
        liveIsArpDiscovered: Boolean? = null,
        liveArpStatusText: String? = null,
        allowIpUpdate: Boolean = true,
        nowEpochMs: Long = System.currentTimeMillis()
    ): NetworkDevice {
        val cleanLiveIp = liveIpAddress?.trim().orEmpty()
        val updatedIp = if (allowIpUpdate && cleanLiveIp.isNotBlank()) {
            cleanLiveIp
        } else {
            existing.ipAddress
        }

        val cleanLiveMac = normalizeFullMac(liveMacAddress).ifBlank { liveMacAddress?.trim().orEmpty() }
        val updatedMac = if (existing.macAddress.isBlank() && cleanLiveMac.isNotBlank()) {
            cleanLiveMac
        } else {
            existing.macAddress
        }

        val cleanLiveUplink = WirelessInterfaceSanitizer.extractDisplayUplinkPort(liveUplinkPort)
        val updatedUplink = if (cleanLiveUplink.isNotBlank() &&
            FIELD_UPLINK_PORT !in existing.userEditedFields &&
            existing.uplinkPort.isBlank()
        ) {
            cleanLiveUplink
        } else {
            existing.uplinkPort
        }

        val updatedModel = if (existing.model.isBlank() &&
            !liveModel.isNullOrBlank() &&
            FIELD_MODEL !in existing.userEditedFields
        ) {
            liveModel.trim()
        } else {
            existing.model
        }

        val updatedStatus = if (liveStatus != null && liveStatus != DeviceStatus.UNCHECKED) {
            liveStatus
        } else {
            existing.status
        }

        val updatedCheckedTime = if (!liveLastCheckedTime.isNullOrBlank() &&
            liveLastCheckedTime != "لم يُفحص بعد"
        ) {
            liveLastCheckedTime
        } else {
            existing.lastCheckedTime
        }

        val ipOrMetadataChanged = updatedIp != existing.ipAddress ||
            updatedMac != existing.macAddress ||
            updatedUplink != existing.uplinkPort ||
            updatedModel != existing.model

        return existing.copy(
            ipAddress = updatedIp,
            macAddress = updatedMac,
            uplinkPort = updatedUplink,
            interfaceName = updatedUplink.ifBlank { existing.interfaceName },
            model = updatedModel,
            status = updatedStatus,
            pingLatencyMs = livePingLatencyMs ?: existing.pingLatencyMs,
            lastCheckedTime = updatedCheckedTime,
            isArpDiscovered = liveIsArpDiscovered ?: existing.isArpDiscovered,
            arpStatusText = if (!liveArpStatusText.isNullOrBlank()) liveArpStatusText else existing.arpStatusText,
            updatedAtEpochMs = if (ipOrMetadataChanged) {
                maxOf(existing.updatedAtEpochMs, nowEpochMs)
            } else {
                existing.updatedAtEpochMs
            }
        )
    }

    /**
     * Resolves a per-device sync conflict between [local] and [remote] snapshots using
     * `updatedAtEpochMs` and `deletedAtEpochMs`.
     *
     * Returns `null` if the winning state is a deletion (`deletedAtEpochMs >= latest updatedAt`).
     * Otherwise returns the winning [NetworkDevice] while preserving non-blank local credentials/password
     * and the union of [NetworkDevice.userEditedFields].
     */
    fun resolvePerDeviceConflict(
        local: NetworkDevice?,
        remote: NetworkDevice?,
        localDeletedAtMs: Long = local?.deletedAtEpochMs ?: 0L,
        remoteDeletedAtMs: Long = remote?.deletedAtEpochMs ?: 0L
    ): NetworkDevice? {
        val effectiveDeletedMs = maxOf(localDeletedAtMs, remoteDeletedAtMs)
        val localUpdated = local?.updatedAtEpochMs ?: 0L
        val remoteUpdated = remote?.updatedAtEpochMs ?: 0L
        val maxUpdated = maxOf(localUpdated, remoteUpdated)

        if (effectiveDeletedMs > 0L && effectiveDeletedMs >= maxUpdated) {
            return null
        }

        if (local == null) return remote
        if (remote == null) return local

        val combinedEditedFields = local.userEditedFields + remote.userEditedFields
        return when {
            remoteUpdated > localUpdated -> {
                remote.copy(
                    id = local.id.ifBlank { remote.id },
                    macAddress = remote.macAddress.ifBlank { local.macAddress },
                    credentials = remote.credentials.ifBlank { local.credentials },
                    password = remote.password.ifBlank { local.password },
                    towerLocation = remote.towerLocation.ifBlank { local.towerLocation },
                    notes = remote.notes.ifBlank { local.notes },
                    uplinkPort = remote.uplinkPort.ifBlank { local.uplinkPort },
                    wirelessInterface = remote.wirelessInterface.ifBlank { local.wirelessInterface },
                    interfaceName = remote.uplinkPort.ifBlank {
                        remote.interfaceName.ifBlank { local.uplinkPort.ifBlank { local.interfaceName } }
                    },
                    // Keep fresher live status from local if remote only stored UNCHECKED
                    status = if (remote.status == DeviceStatus.UNCHECKED) local.status else remote.status,
                    pingLatencyMs = remote.pingLatencyMs ?: local.pingLatencyMs,
                    lastCheckedTime = if (remote.lastCheckedTime == "لم يُفحص بعد") local.lastCheckedTime else remote.lastCheckedTime,
                    userEditedFields = combinedEditedFields,
                    deletedAtEpochMs = 0L
                )
            }
            localUpdated > remoteUpdated -> {
                local.copy(
                    macAddress = local.macAddress.ifBlank { remote.macAddress },
                    credentials = local.credentials.ifBlank { remote.credentials },
                    password = local.password.ifBlank { remote.password },
                    towerLocation = local.towerLocation.ifBlank { remote.towerLocation },
                    notes = local.notes.ifBlank { remote.notes },
                    uplinkPort = local.uplinkPort.ifBlank { remote.uplinkPort },
                    wirelessInterface = local.wirelessInterface.ifBlank { remote.wirelessInterface },
                    userEditedFields = combinedEditedFields,
                    deletedAtEpochMs = 0L
                )
            }
            else -> {
                val (enriched, _) = DeviceBackupMerger.enrichExistingDevice(local, remote)
                enriched.copy(
                    userEditedFields = combinedEditedFields,
                    deletedAtEpochMs = 0L
                )
            }
        }
    }
}
