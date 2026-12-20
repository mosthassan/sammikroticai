package com.example.domain.network

import androidx.annotation.Keep
import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.OuiVendorLookup
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Keep
data class BackupParseResult(
    val networkName: String? = null,
    val formatVersion: Int = 1,
    val devices: List<NetworkDevice> = emptyList(),
    val duplicateInFileCount: Int = 0,
    val invalidCount: Int = 0
)

@Keep
data class DeviceMergeResult(
    val mergedDevices: List<NetworkDevice> = emptyList(),
    val addedCount: Int = 0,
    val enrichedCount: Int = 0,
    val skippedDuplicateCount: Int = 0,
    val invalidCount: Int = 0,
    val duplicateInFileCount: Int = 0,
    val deletedCount: Int = 0,
    val networkName: String? = null
) {
    val totalChangedCount: Int get() = addedCount + enrichedCount + deletedCount

    fun toArabicSummary(): String {
        val parts = mutableListOf<String>()
        if (addedCount > 0) parts.add("إضافة $addedCount جديد")
        if (enrichedCount > 0) parts.add("إكمال حقول $enrichedCount جهاز")
        if (deletedCount > 0) parts.add("حذف $deletedCount جهاز")
        if (skippedDuplicateCount > 0) parts.add("تخطي $skippedDuplicateCount مكرر")
        if (invalidCount > 0) parts.add("تجاهل $invalidCount غير صالح")
        return if (parts.isEmpty()) "لا توجد تغييرات جديدة" else parts.joinToString(" • ")
    }
}

/**
 * Universal lossless exporter, flexible multi-version parser, and non-destructive
 * smart merger for `MIKROTIK_DEVICE_BACKUP` JSON files and cloud restore payloads.
 *
 * Security guardrail: Never exports or imports plaintext device passwords.
 */
object DeviceBackupMerger {

    private val DEFAULT_LOCATIONS = setOf("", "البرج الرئيسي", "غير محدد", "غير معروف", "-")
    private val DEFAULT_MODELS = setOf("", "MikroTik RouterBOARD", "غير محدد", "-")
    private val DEFAULT_FREQUENCIES = setOf("", "5500 MHz", "غير محدد", "-")
    private val DEFAULT_INTERFACES = setOf("", "bridge-LAN", "غير محدد", "-")
    private val DEFAULT_SUBNETS = setOf("", "10.10.1.0/24", "-")
    private val DEFAULT_CHANNEL_WIDTHS = setOf("", "20/40 MHz", "-")

    fun exportBackupJson(
        devices: List<NetworkDevice>,
        networkName: String = ""
    ): String {
        val root = JSONObject()
        val exportedAt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        root.put("format", "MIKROTIK_DEVICE_BACKUP")
        root.put("version", 2)
        root.put("networkName", networkName)
        root.put("exportedAt", exportedAt)
        root.put("deviceCount", devices.size)

        val array = JSONArray()
        for (d in devices) {
            val obj = JSONObject().apply {
                put("id", d.id)
                put("name", d.name)
                put("ipAddress", d.ipAddress)
                put("deviceType", d.deviceType.name)
                put("vendor", d.vendor.name)
                put("model", d.model)
                put("macAddress", d.macAddress)
                put("locationArea", d.towerLocation)
                put("towerLocation", d.towerLocation)
                put("interfaceName", d.uplinkPort.ifBlank { d.interfaceName })
                put("portOrInterface", d.uplinkPort.ifBlank { d.interfaceName })
                put("uplinkPort", d.uplinkPort)
                put("wirelessInterface", d.wirelessInterface)
                put("managementPort", d.managementPort)
                put("webManagementPort", d.webManagementPort)
                put("subnet", d.subnet)
                put("frequencyOrSsid", d.frequency)
                put("frequency", d.frequency)
                put("channelWidth", d.channelWidth)
                put("status", d.status.name)
                put("source", d.source)
                put("notes", d.notes)
                if (d.updatedAtEpochMs > 0L) {
                    put("updatedAtEpochMs", d.updatedAtEpochMs)
                }
                // Intentionally exclude credentials/password from portable JSON backups
            }
            array.put(obj)
        }
        root.put("devices", array)
        return root.toString(2)
    }

    fun parseBackupJson(jsonString: String): BackupParseResult {
        val trimmed = jsonString.trim().removePrefix("\uFEFF")
        if (trimmed.isBlank()) return BackupParseResult()

        var extractedNetworkName: String? = null
        var formatVersion = 1
        val array: JSONArray = if (trimmed.startsWith("{")) {
            val root = JSONObject(trimmed)
            extractedNetworkName = firstNonBlank(root, "networkName", "network_name", "siteName", "اسم_الشبكة")
            formatVersion = root.optInt("version", 1)
            when {
                root.optJSONArray("devices") != null -> root.getJSONArray("devices")
                root.optJSONArray("deviceList") != null -> root.getJSONArray("deviceList")
                root.optJSONArray("items") != null -> root.getJSONArray("items")
                root.optJSONArray("networkDevices") != null -> root.getJSONArray("networkDevices")
                root.optJSONArray("data") != null -> root.getJSONArray("data")
                else -> JSONArray()
            }
        } else {
            JSONArray(trimmed)
        }

        val byIp = LinkedHashMap<String, NetworkDevice>()
        var duplicateInFile = 0
        var invalidCount = 0

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i)
            if (obj == null) {
                invalidCount++
                continue
            }

            val rawIp = firstNonBlank(
                obj,
                "ipAddress", "ip", "ip_address", "address", "host", "ipAddr", "الآي بي", "العنوان"
            )
            if (rawIp.isNullOrBlank() || !IpConflictGuard.isValidIpv4(rawIp)) {
                invalidCount++
                continue
            }
            val cleanIp = rawIp.trim()

            val parsedDevice = parseSingleDeviceObject(obj, cleanIp, i)
            val existingInFile = byIp[cleanIp]
            if (existingInFile != null) {
                duplicateInFile++
                val (enriched, _) = enrichExistingDevice(existingInFile, parsedDevice)
                byIp[cleanIp] = enriched
            } else {
                byIp[cleanIp] = parsedDevice
            }
        }

        return BackupParseResult(
            networkName = extractedNetworkName,
            formatVersion = formatVersion,
            devices = byIp.values.toList(),
            duplicateInFileCount = duplicateInFile,
            invalidCount = invalidCount
        )
    }

    /**
     * Non-destructive smart merge supporting:
     * 1. Deletion tombstones ([deletedTombstones]) so deleted devices are never resurrected.
     * 2. Primary matching by immutable device `id`, with fallback to `ipAddress` for legacy imports.
     * 3. Timestamp precedence (`updatedAtEpochMs`) so newer edits (even IP/name/port/protocol changes)
     *    are applied safely while strictly preserving local credentials/passwords when incoming is blank,
     *    and older incoming snapshots never overwrite newer local edits.
     * 4. Equal-timestamp fallback to [enrichExistingDevice] for lossless legacy JSON merges.
     */
    fun smartMerge(
        existing: List<NetworkDevice>,
        incoming: List<NetworkDevice>,
        replaceExisting: Boolean = false,
        invalidCount: Int = 0,
        duplicateInFileCount: Int = 0,
        networkName: String? = null,
        deletedTombstones: Map<String, Long> = emptyMap()
    ): DeviceMergeResult {
        fun isSuppressedByTombstone(device: NetworkDevice): Boolean {
            val cleanId = device.id.trim()
            val stableKey = DeviceIdentityResolver.stableCloudKey(device)
            val delTs = maxOf(
                deletedTombstones[cleanId] ?: 0L,
                deletedTombstones[stableKey] ?: 0L,
                device.deletedAtEpochMs
            )
            if (delTs <= 0L) return false
            return device.updatedAtEpochMs <= delTs
        }

        if (replaceExisting) {
            val resultList = mutableListOf<NetworkDevice>()
            val seenIds = HashSet<String>()
            val seenMacs = HashSet<String>()
            val seenIps = HashSet<String>()
            var dupes = duplicateInFileCount
            val invalid = invalidCount
            var deleted = 0
            for (d in incoming) {
                if (isSuppressedByTombstone(d)) {
                    deleted++
                    continue
                }
                val cleanId = d.id.trim()
                val macKey = DeviceIdentityResolver.normalizeMacCompact(d.macAddress)
                val ip = d.ipAddress.trim()
                if ((macKey.isNotBlank() && !seenMacs.add(macKey)) ||
                    (cleanId.isNotBlank() && !seenIds.add(cleanId)) ||
                    (ip.isNotBlank() && macKey.isBlank() && !seenIps.add(ip))
                ) {
                    dupes++
                } else {
                    if (ip.isNotBlank()) seenIps.add(ip)
                    resultList.add(
                        d.copy(
                            id = cleanId.ifBlank { UUID.randomUUID().toString() },
                            ipAddress = ip
                        )
                    )
                }
            }
            return DeviceMergeResult(
                mergedDevices = resultList,
                addedCount = resultList.size,
                enrichedCount = 0,
                skippedDuplicateCount = dupes,
                invalidCount = invalid,
                duplicateInFileCount = duplicateInFileCount,
                deletedCount = deleted,
                networkName = networkName
            )
        }

        val existingList = mutableListOf<NetworkDevice>()
        var deletedCount = 0
        for (d in existing) {
            if (isSuppressedByTombstone(d)) {
                deletedCount++
            } else {
                existingList.add(d)
            }
        }

        val macToIndex = LinkedHashMap<String, Int>()
        val idToIndex = LinkedHashMap<String, Int>()
        val ipToIndex = LinkedHashMap<String, Int>()
        fun rebuildIndexes() {
            macToIndex.clear()
            idToIndex.clear()
            ipToIndex.clear()
            existingList.forEachIndexed { idx, d ->
                val macKey = DeviceIdentityResolver.normalizeMacCompact(d.macAddress)
                if (macKey.isNotBlank() && !macToIndex.containsKey(macKey)) {
                    macToIndex[macKey] = idx
                }
                val cleanId = d.id.trim()
                if (cleanId.isNotBlank() && !idToIndex.containsKey(cleanId)) {
                    idToIndex[cleanId] = idx
                }
                val ip = d.ipAddress.trim()
                if (ip.isNotBlank() && !ipToIndex.containsKey(ip)) {
                    ipToIndex[ip] = idx
                }
            }
        }
        rebuildIndexes()

        val newlyAdded = mutableListOf<NetworkDevice>()
        var addedCount = 0
        var enrichedCount = 0
        var skippedDuplicates = 0
        val invalid = invalidCount

        val seenIncomingMacs = HashSet<String>()
        val seenIncomingIds = HashSet<String>()
        val seenIncomingIps = HashSet<String>()
        for (rawInc in incoming) {
            if (isSuppressedByTombstone(rawInc)) {
                skippedDuplicates++
                continue
            }
            val cleanIncId = rawInc.id.trim()
            val incMacKey = DeviceIdentityResolver.normalizeMacCompact(rawInc.macAddress)
            val ip = rawInc.ipAddress.trim()

            // Strict Phase 1.3 precedence: (1) normalized MAC, (2) IP when MAC absent on either side, (3) ID
            val macMatchIdx = if (incMacKey.isNotBlank()) macToIndex[incMacKey] else null
            val ipMatchIdx = if (macMatchIdx == null && ip.isNotBlank()) {
                ipToIndex[ip]?.takeIf { idx ->
                    val existingMac = DeviceIdentityResolver.normalizeMacCompact(existingList[idx].macAddress)
                    incMacKey.isBlank() || existingMac.isBlank()
                }
            } else null
            val idMatchIdx = if (macMatchIdx == null && ipMatchIdx == null && cleanIncId.isNotBlank()) {
                idToIndex[cleanIncId]
            } else null
            val matchedIdx = macMatchIdx ?: ipMatchIdx ?: idMatchIdx

            if (matchedIdx != null) {
                if (incMacKey.isNotBlank()) seenIncomingMacs.add(incMacKey)
                if (cleanIncId.isNotBlank()) seenIncomingIds.add(cleanIncId)
                if (ip.isNotBlank()) seenIncomingIps.add(ip)

                val current = existingList[matchedIdx]
                val curTs = current.updatedAtEpochMs
                val incTs = rawInc.updatedAtEpochMs
                val inc = rawInc.copy(ipAddress = ip)

                when {
                    incTs > 0L && incTs > curTs -> {
                        val updated = applyNewerSnapshotPreservingSecrets(
                            older = current,
                            newer = inc
                        )
                        // Guard against another older entry occupying the newly assigned non-blank IP
                        val collidingOtherIdx = if (ip.isNotBlank()) {
                            ipToIndex[ip]?.takeIf { it != matchedIdx }
                        } else {
                            null
                        }
                        if (collidingOtherIdx != null) {
                            val other = existingList[collidingOtherIdx]
                            if (other.updatedAtEpochMs < incTs) {
                                existingList[matchedIdx] = updated.copy(
                                    password = updated.password.ifBlank { other.password },
                                    credentials = updated.credentials.ifBlank { other.credentials },
                                    userEditedFields = updated.userEditedFields + other.userEditedFields
                                )
                                existingList.removeAt(collidingOtherIdx)
                                rebuildIndexes()
                            } else {
                                // Other device owns this IP more recently; skip colliding overwrite
                                skippedDuplicates++
                                continue
                            }
                        } else {
                            existingList[matchedIdx] = updated
                            rebuildIndexes()
                        }
                        enrichedCount++
                    }
                    curTs > 0L && curTs > incTs -> {
                        // Local edit is strictly newer -> preserve local edit untouched,
                        // enriching only blank MAC if incoming provides it
                        val existingMac = DeviceIdentityResolver.normalizeMacCompact(current.macAddress)
                        if (existingMac.isBlank() && incMacKey.isNotBlank()) {
                            existingList[matchedIdx] = current.copy(
                                macAddress = DeviceIdentityResolver.normalizeFullMac(rawInc.macAddress),
                                userEditedFields = current.userEditedFields + rawInc.userEditedFields
                            )
                            rebuildIndexes()
                            enrichedCount++
                        } else {
                            skippedDuplicates++
                        }
                    }
                    else -> {
                        val (enriched, changed) = enrichExistingDevice(current, inc)
                        if (changed) {
                            existingList[matchedIdx] = enriched
                            rebuildIndexes()
                            enrichedCount++
                        } else {
                            skippedDuplicates++
                        }
                    }
                }
            } else {
                if ((incMacKey.isNotBlank() && !seenIncomingMacs.add(incMacKey)) ||
                    (cleanIncId.isNotBlank() && !seenIncomingIds.add(cleanIncId)) ||
                    (ip.isNotBlank() && incMacKey.isBlank() && !seenIncomingIps.add(ip))
                ) {
                    skippedDuplicates++
                    continue
                }
                if (ip.isNotBlank()) seenIncomingIps.add(ip)
                val finalNew = if (cleanIncId.isBlank()) {
                    rawInc.copy(id = UUID.randomUUID().toString(), ipAddress = ip)
                } else {
                    rawInc.copy(ipAddress = ip)
                }
                newlyAdded.add(finalNew)
                addedCount++
            }
        }

        val finalList = newlyAdded + existingList
        return DeviceMergeResult(
            mergedDevices = finalList,
            addedCount = addedCount,
            enrichedCount = enrichedCount,
            skippedDuplicateCount = skippedDuplicates,
            invalidCount = invalid,
            duplicateInFileCount = duplicateInFileCount,
            deletedCount = deletedCount,
            networkName = networkName
        )
    }

    fun previewImport(
        existing: List<NetworkDevice>,
        jsonString: String
    ): DeviceMergeResult {
        val parsed = parseBackupJson(jsonString)
        return smartMerge(
            existing = existing,
            incoming = parsed.devices,
            replaceExisting = false,
            invalidCount = parsed.invalidCount,
            duplicateInFileCount = parsed.duplicateInFileCount,
            networkName = parsed.networkName
        )
    }

    internal fun enrichExistingDevice(
        existing: NetworkDevice,
        incoming: NetworkDevice
    ): Pair<NetworkDevice, Boolean> {
        var changed = false

        val edited = existing.userEditedFields
        val existingNameIsGeneric = DeviceIdentityResolver.FIELD_NAME !in edited && (
            existing.name.isBlank() ||
                (existing.ipAddress.isNotBlank() && existing.name.trim().equals(existing.ipAddress.trim(), ignoreCase = true)) ||
                existing.name.startsWith("جهاز ")
            )
        val incomingNameIsMeaningful = incoming.name.isNotBlank() &&
            !(incoming.ipAddress.isNotBlank() && incoming.name.trim().equals(incoming.ipAddress.trim(), ignoreCase = true)) &&
            !incoming.name.startsWith("جهاز ")
        val newName = if (existingNameIsGeneric && incomingNameIsMeaningful) {
            changed = true
            incoming.name.trim()
        } else {
            existing.name
        }

        val newMac = if (existing.macAddress.isBlank() && incoming.macAddress.isNotBlank()) {
            changed = true
            incoming.macAddress.trim()
        } else {
            existing.macAddress
        }

        val newLocation = if (DeviceIdentityResolver.FIELD_TOWER_LOCATION !in edited &&
            isDefault(existing.towerLocation, DEFAULT_LOCATIONS) &&
            !isDefault(incoming.towerLocation, DEFAULT_LOCATIONS)
        ) {
            changed = true
            incoming.towerLocation.trim()
        } else {
            existing.towerLocation
        }

        val newUplinkPort = if (isDefault(existing.uplinkPort, DEFAULT_INTERFACES) &&
            !isDefault(incoming.uplinkPort, DEFAULT_INTERFACES)
        ) {
            changed = true
            incoming.uplinkPort.trim()
        } else {
            existing.uplinkPort
        }

        val newWirelessInterface = if (existing.wirelessInterface.isBlank() &&
            incoming.wirelessInterface.isNotBlank()
        ) {
            changed = true
            incoming.wirelessInterface.trim()
        } else {
            existing.wirelessInterface
        }

        val newInterface = if (isDefault(existing.interfaceName, DEFAULT_INTERFACES) &&
            !isDefault(incoming.interfaceName, DEFAULT_INTERFACES)
        ) {
            changed = true
            incoming.interfaceName.trim()
        } else {
            existing.interfaceName
        }

        val newModel = if (isDefault(existing.model, DEFAULT_MODELS) &&
            !isDefault(incoming.model, DEFAULT_MODELS)
        ) {
            changed = true
            incoming.model.trim()
        } else {
            existing.model
        }

        val newFrequency = if (isDefault(existing.frequency, DEFAULT_FREQUENCIES) &&
            !isDefault(incoming.frequency, DEFAULT_FREQUENCIES)
        ) {
            changed = true
            incoming.frequency.trim()
        } else {
            existing.frequency
        }

        val newChannelWidth = if (isDefault(existing.channelWidth, DEFAULT_CHANNEL_WIDTHS) &&
            !isDefault(incoming.channelWidth, DEFAULT_CHANNEL_WIDTHS)
        ) {
            changed = true
            incoming.channelWidth.trim()
        } else {
            existing.channelWidth
        }

        val newSubnet = if (isDefault(existing.subnet, DEFAULT_SUBNETS) &&
            !isDefault(incoming.subnet, DEFAULT_SUBNETS)
        ) {
            changed = true
            incoming.subnet.trim()
        } else {
            existing.subnet
        }

        val newNotes = if (existing.notes.isBlank() && incoming.notes.isNotBlank()) {
            changed = true
            incoming.notes.trim()
        } else {
            existing.notes
        }

        val newVendor = if (existing.vendor == DeviceVendorProtocol.MIKROTIK_ROUTEROS &&
            incoming.vendor != DeviceVendorProtocol.MIKROTIK_ROUTEROS
        ) {
            changed = true
            incoming.vendor
        } else {
            existing.vendor
        }

        val newCredentials = if (existing.credentials.isBlank() && incoming.credentials.isNotBlank()) {
            changed = true
            incoming.credentials.trim()
        } else {
            existing.credentials
        }

        val newPassword = if (existing.password.isBlank() && incoming.password.isNotBlank()) {
            changed = true
            incoming.password
        } else {
            existing.password
        }

        val merged = if (changed) {
            existing.copy(
                name = newName,
                macAddress = newMac,
                towerLocation = newLocation,
                interfaceName = newUplinkPort.ifBlank { newInterface },
                uplinkPort = newUplinkPort,
                wirelessInterface = newWirelessInterface,
                model = newModel,
                frequency = newFrequency,
                channelWidth = newChannelWidth,
                subnet = newSubnet,
                notes = newNotes,
                vendor = newVendor,
                password = newPassword,
                credentials = newCredentials,
                userEditedFields = existing.userEditedFields + incoming.userEditedFields
            )
        } else {
            existing
        }
        return merged to changed
    }

    /**
     * Applies a strictly newer device snapshot over an older local record while
     * preserving locally stored sensitive credentials (`password`, `credentials`)
     * whenever the newer snapshot omitted them, and adopting newer encrypted
     * passwords when present.
     */
    private fun applyNewerSnapshotPreservingSecrets(
        older: NetworkDevice,
        newer: NetworkDevice
    ): NetworkDevice {
        val sameIp = older.ipAddress.trim().equals(newer.ipAddress.trim(), ignoreCase = true)
        return older.copy(
            id = older.id,
            name = newer.name.ifBlank { older.name },
            ipAddress = newer.ipAddress.trim().ifBlank { older.ipAddress },
            deviceType = newer.deviceType,
            vendor = newer.vendor,
            macAddress = newer.macAddress.ifBlank { older.macAddress },
            towerLocation = newer.towerLocation,
            interfaceName = newer.uplinkPort.ifBlank { newer.interfaceName },
            uplinkPort = newer.uplinkPort,
            wirelessInterface = newer.wirelessInterface,
            frequency = newer.frequency,
            channelWidth = newer.channelWidth,
            status = when {
                !sameIp -> DeviceStatus.UNCHECKED
                older.status != DeviceStatus.UNCHECKED -> older.status
                else -> newer.status
            },
            pingLatencyMs = if (sameIp) older.pingLatencyMs else null,
            lastCheckedTime = if (sameIp) older.lastCheckedTime else "لم يُفحص بعد",
            notes = newer.notes,
            model = newer.model,
            managementPort = newer.managementPort,
            webManagementPort = newer.webManagementPort,
            subnet = newer.subnet,
            source = newer.source.ifBlank { older.source },
            credentials = newer.credentials.ifBlank { older.credentials },
            password = newer.password.ifBlank { older.password },
            updatedAtEpochMs = maxOf(older.updatedAtEpochMs, newer.updatedAtEpochMs),
            userEditedFields = older.userEditedFields + newer.userEditedFields
        )
    }

    private fun parseSingleDeviceObject(
        obj: JSONObject,
        cleanIp: String,
        index: Int
    ): NetworkDevice {
        val id = firstNonBlank(obj, "id", "deviceId") ?: UUID.randomUUID().toString()
        val name = firstNonBlank(
            obj,
            "name", "deviceName", "title", "identity", "label", "الاسم"
        ) ?: "جهاز ${index + 1}"

        val macRaw = firstNonBlank(obj, "macAddress", "mac", "mac_address", "mac-address", "الماك").orEmpty()
        val mac = OuiVendorLookup.normalizeMac(macRaw).ifBlank { macRaw }

        val rawType = firstNonBlank(obj, "deviceType", "type", "role", "category", "النوع")
            .orEmpty()
            .lowercase(Locale.ROOT)
        val mappedType = parseDeviceType(rawType, name)

        val rawStatus = firstNonBlank(obj, "status", "state", "الحالة")
            .orEmpty()
            .uppercase(Locale.ROOT)
        val mappedStatus = when {
            rawStatus.contains("UNCHECKED") || rawStatus.contains("لم يُفحص") -> DeviceStatus.UNCHECKED
            rawStatus.contains("OFFLINE") || rawStatus.contains("مفصول") || rawStatus.contains("معطل") -> DeviceStatus.OFFLINE
            rawStatus.contains("WARN") || rawStatus.contains("ضعيف") || rawStatus.contains("بلا رد") -> DeviceStatus.WARNING
            rawStatus.contains("ONLINE") || rawStatus.contains("متصل") -> DeviceStatus.ONLINE
            else -> DeviceStatus.UNCHECKED
        }

        val location = firstNonBlank(
            obj,
            "towerLocation", "locationArea", "location", "site", "place", "tower", "area", "الموقع", "المكان"
        ) ?: "البرج الرئيسي"

        val model = firstNonBlank(obj, "model", "board", "hardware", "الموديل") ?: "MikroTik RouterBOARD"

        val rawIface = firstNonBlank(
            obj,
            "interfaceName", "portOrInterface", "interface", "port", "ethPort", "etherPort", "vlan", "المنفذ"
        ).orEmpty()
        val rawUplinkPort = firstNonBlank(obj, "uplinkPort", "uplink_port", "منفذ_الراوتر").orEmpty()
        val rawWirelessInterface = firstNonBlank(obj, "wirelessInterface", "wireless_interface", "الواجهة_اللاسلكية").orEmpty()
        val (migratedUplink, migratedWireless) = com.example.domain.wifi.WirelessInterfaceSanitizer
            .migrateLegacyInterfaceName(
                interfaceName = rawIface,
                uplinkPort = rawUplinkPort,
                wirelessInterface = rawWirelessInterface
            )

        val freq = firstNonBlank(obj, "frequencyOrSsid", "frequency", "ssid", "channel", "التردد") ?: "5500 MHz"
        val channelWidth = firstNonBlank(obj, "channelWidth", "width") ?: "20/40 MHz"
        val subnet = firstNonBlank(obj, "subnet", "cidr", "network", "range") ?: inferSubnetFromIp(cleanIp)
        val rawNotes = firstNonBlank(obj, "notes", "comment", "description", "ملاحظات").orEmpty()
        val source = firstNonBlank(obj, "source") ?: "نسخة احتياطية"

        val rawVendor = firstNonBlank(obj, "vendor", "protocol", "brand", "manufacturer").orEmpty()
        val vendor = inferVendor(rawVendor, model, name, mac)

        val managementPort = safeOptInt(obj, "managementPort", "mgmtPort") ?: vendor.defaultPort
        val webPort = safeOptInt(obj, "webManagementPort", "webPort", "httpPort") ?: 80
        val updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L).coerceAtLeast(0L)

        return NetworkDevice(
            id = id,
            name = name,
            ipAddress = cleanIp,
            deviceType = mappedType,
            vendor = vendor,
            model = model,
            managementPort = managementPort,
            webManagementPort = webPort,
            subnet = subnet,
            macAddress = mac,
            towerLocation = location,
            frequency = freq,
            channelWidth = channelWidth,
            interfaceName = migratedUplink.ifBlank { migratedWireless },
            uplinkPort = migratedUplink,
            wirelessInterface = migratedWireless,
            status = mappedStatus,
            source = source,
            notes = rawNotes,
            updatedAtEpochMs = updatedAtEpochMs
        )
    }

    private fun parseDeviceType(rawType: String, name: String): DeviceType {
        val text = "$rawType ${name.lowercase(Locale.ROOT)}"
        return when {
            rawType.contains("switch") || rawType.contains("سويتش") -> DeviceType.SWITCH
            rawType.contains("router") || rawType.contains("راوتر") || rawType.contains("mikrotik") || rawType.contains("ccr") -> DeviceType.ROUTER
            rawType.contains("station") || rawType.contains("لاقط") || rawType.contains("مستقبل") -> DeviceType.STATION
            rawType.contains("antenna") || rawType.contains("هوائي") || rawType.contains("باوربيم") || rawType.contains("dish") -> DeviceType.ANTENNA
            rawType.contains("access") || rawType.contains("ap") || rawType.contains("sector") || rawType.contains("مرسل") -> DeviceType.ACCESS_POINT
            text.contains("switch") || text.contains("سويتش") -> DeviceType.SWITCH
            text.contains("ccr") || text.contains("راوتر") -> DeviceType.ROUTER
            text.contains("لاقط") || text.contains("مستقبل") -> DeviceType.STATION
            else -> DeviceType.ACCESS_POINT
        }
    }

    private fun inferVendor(
        rawVendor: String,
        model: String,
        name: String,
        mac: String
    ): DeviceVendorProtocol {
        if (rawVendor.isNotBlank()) {
            runCatching { DeviceVendorProtocol.valueOf(rawVendor.trim().uppercase(Locale.ROOT)) }
                .getOrNull()
                ?.let { return it }
        }
        val combined = "$rawVendor $model $name".lowercase(Locale.ROOT)
        val ouiVendor = OuiVendorLookup.lookupVendor(mac).lowercase(Locale.ROOT)
        return when {
            combined.contains("ubiquiti") || combined.contains("ubnt") ||
                combined.contains("nano") || combined.contains("powerbeam") ||
                combined.contains("litebeam") || combined.contains("rocket") ||
                combined.contains("airmax") || combined.contains("airos") ||
                combined.contains("unifi") ||
                ouiVendor.contains("ubiquiti") -> DeviceVendorProtocol.UBIQUITI_AIROS
            combined.contains("openwrt") || combined.contains("kasda") ||
                combined.contains("kt708") -> DeviceVendorProtocol.OPENWRT_KASDA
            combined.contains("tp-link") || combined.contains("tplink") || combined.contains("tenda") ||
                combined.contains("totolink") || combined.contains("ruijie") ||
                combined.contains("cambium") || combined.contains("mimosa") ||
                combined.contains("huawei") ||
                ouiVendor.contains("tp-link") || ouiVendor.contains("tenda") ||
                ouiVendor.contains("totolink") || ouiVendor.contains("ruijie") ||
                ouiVendor.contains("cambium") -> DeviceVendorProtocol.GENERIC_WEB
            else -> DeviceVendorProtocol.MIKROTIK_ROUTEROS
        }
    }

    private fun inferSubnetFromIp(ip: String): String {
        val parts = ip.split(".")
        return if (parts.size == 4) "${parts[0]}.${parts[1]}.${parts[2]}.0/24" else "10.10.1.0/24"
    }

    private fun isDefault(value: String, defaults: Set<String>): Boolean {
        val clean = value.trim()
        return defaults.any { it.equals(clean, ignoreCase = true) }
    }

    private fun firstNonBlank(obj: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val value = obj.optString(key, "").trim()
            if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) {
                return value
            }
        }
        return null
    }

    private fun safeOptInt(obj: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val raw = obj.opt(key)
            val parsed = when (raw) {
                is Number -> raw.toInt()
                is String -> raw.trim().toIntOrNull()
                else -> null
            }
            if (parsed != null && parsed in 1..65535) return parsed
        }
        return null
    }
}
