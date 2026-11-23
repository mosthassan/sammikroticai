package com.example.data.network

import android.content.Context
import androidx.annotation.Keep
import com.example.core.model.RateZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

@Keep
data class NetworkConfig(
    val networkName: String = "شبكة توزيع الإنترنت",
    val ownerName: String = "مدير الشبكة",
    val location: String = "المركز الرئيسي",
    val welcomeMessage: String = "أهلاً بكم في شبكتنا - إنترنت فائق السرعة",
    val supportPhone: String = "770000000",
    val supportWhatsapp: String = "967770000000",
    val mainRouterModel: String = "MikroTik CCR2004-16G-2S+",
    val routerOsVersion: String = "v7.16",
    val hotspotDomain: String = "login.net",
    val hotspotServerName: String = "hotspot1",
    val adminPort: Int = 8728,
    val primaryDns: String = "8.8.8.8",
    val secondaryDns: String = "1.1.1.1",
    val approvedSubnet: String = "10.10.0.0/16",
    val baseCurrency: com.example.core.model.CurrencyCode = com.example.core.model.CurrencyCode.YER,
    val rateZone: RateZone = RateZone.SANAA,
    val defaultUsdRateMicros: Long = 535_000_000L,
    val defaultSarRateMicros: Long = 140_500_000L,
    val updatedAt: Long = System.currentTimeMillis()
) {
    val defaultUsdRate: Double get() = defaultUsdRateMicros.toDouble() / 1_000_000.0
    val defaultSarRate: Double get() = defaultSarRateMicros.toDouble() / 1_000_000.0
}

typealias NetworkProfile = NetworkConfig

@Keep
enum class DeviceType(val labelArabic: String) {
    ACCESS_POINT("سيكتور بث AP"),
    STATION("محطة استقبال Station"),
    SWITCH("سويتش شبكة Switch"),
    ROUTER("راوتر ميكروتك Router"),
    ANTENNA("هوائي توجيه Antenna")
}

@Keep
enum class DeviceStatus(val labelArabic: String) {
    ONLINE("متصل"),
    WARNING("بلا رد"),
    OFFLINE("خطأ"),
    UNCHECKED("لم يُفحص")
}

data class RouterTelemetry(
    val routerIp: String = "",
    val routerModel: String = "غير متصل",
    val routerOsVersion: String = "--",
    val uptime: String = "--",
    val cpuLoadPercent: Int = 0,
    val temperatureCelsius: Int = 0,
    val memoryUsedMb: Float = 0f,
    val memoryTotalMb: Float = 0f,
    val activeUsersCount: Int = 0,
    val totalDiscoveredDevices: Int = 0,
    val isCloudConnected: Boolean = false,
    val lastUpdated: Long = 0L
) {
    val needsCoolingFanAlert: Boolean get() = temperatureCelsius >= 45
}

data class RouterNeighborDevice(
    val id: String,
    val identity: String,
    val ipAddress: String,
    val macAddress: String,
    val platform: String,
    val board: String,
    val interfaceName: String,
    val uptime: String,
    val version: String
)

data class RouterPingResult(
    val targetIp: String,
    val sentCount: Int,
    val receivedCount: Int,
    val avgRttMs: Double?,
    val minRttMs: Double?,
    val maxRttMs: Double?
)

data class PingAllSummary(
    val totalCount: Int,
    val onlineCount: Int,
    val noResponseCount: Int,
    val errorCount: Int,
    val routerError: String? = null
)

@Keep
enum class DeviceVendorProtocol(val labelArabic: String, val defaultPort: Int) {
    MIKROTIK_ROUTEROS("MikroTik RouterOS", 8728),
    UBIQUITI_AIROS("Ubiquiti airOS", 22),
    OPENWRT_KASDA("OpenWrt / Kasda", 22),
    GENERIC_WEB("جهاز عام Web", 80)
}

fun detectVendorFromNeighbor(
    platform: String,
    version: String,
    board: String = ""
): DeviceVendorProtocol {
    val combined = listOf(platform, version, board).joinToString(" ")
    return when {
        combined.contains("WA.", ignoreCase = true) ||
            combined.contains("XW.", ignoreCase = true) ||
            combined.contains("XM.", ignoreCase = true) ||
            combined.contains("LiteBeam", ignoreCase = true) ||
            combined.contains("Ubiquiti", ignoreCase = true) ||
            combined.contains("airOS", ignoreCase = true) ||
            combined.contains("NanoStation", ignoreCase = true) ||
            combined.contains("PowerBeam", ignoreCase = true) ||
            combined.contains("Rocket", ignoreCase = true) -> DeviceVendorProtocol.UBIQUITI_AIROS
        combined.contains("RouterOS", ignoreCase = true) ||
            combined.contains("MikroTik", ignoreCase = true) -> DeviceVendorProtocol.MIKROTIK_ROUTEROS
        combined.contains("OpenWrt", ignoreCase = true) ||
            combined.contains("Kasda", ignoreCase = true) -> DeviceVendorProtocol.OPENWRT_KASDA
        else -> DeviceVendorProtocol.GENERIC_WEB
    }
}

@Keep
data class NetworkDevice(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val ipAddress: String,
    val deviceType: DeviceType = DeviceType.ACCESS_POINT,
    val vendor: DeviceVendorProtocol = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
    val macAddress: String = "",
    val towerLocation: String = "البرج الرئيسي",
    val frequency: String = "5500 MHz",
    val channelWidth: String = "20/40 MHz",
    val status: DeviceStatus = DeviceStatus.UNCHECKED,
    val notes: String = "",
    val model: String = "MikroTik RouterBOARD",
    val managementPort: Int = 8728,
    val subnet: String = "10.10.1.0/24",
    val credentials: String = "admin",
    val password: String = "",
    val pingLatencyMs: Double? = null,
    val lastCheckedTime: String = "لم يُفحص بعد",
    val webManagementPort: Int = 80,
    val isArpDiscovered: Boolean = false,
    val interfaceName: String = "bridge-LAN",
    val source: String = "يدوي",
    val arpStatusText: String = ""
) {
    val location: String get() = towerLocation

    fun clone(customSuffix: String = " - نسخة"): NetworkDevice {
        return this.copy(
            id = UUID.randomUUID().toString(),
            name = "$name$customSuffix",
            ipAddress = "",
            macAddress = "",
            status = DeviceStatus.UNCHECKED,
            pingLatencyMs = null,
            lastCheckedTime = "لم يُفحص بعد"
        )
    }
}

@Keep
data class SubnetRange(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val cidr: String,
    val gateway: String,
    val dhcpRangeStart: String,
    val dhcpRangeEnd: String,
    val purpose: String
)

typealias DeviceEntity = NetworkDevice

sealed interface DeviceSaveResult {
    data class Success(val device: NetworkDevice) : DeviceSaveResult
    data class IpConflict(val conflictingDevice: NetworkDevice) : DeviceSaveResult
    data object LimitReached : DeviceSaveResult
}

class NetworkRepository(private val context: Context) : com.example.data.local.dao.DeviceDao {

    private val configFile = File(context.filesDir, "network_config.json")
    private val devicesFile = File(context.filesDir, "network_devices.json")
    private val subnetsFile = File(context.filesDir, "network_subnets.json")
    private val networkPrefs = context.getSharedPreferences("sammikrotik_network_prefs", Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<NetworkConfig> = _config.asStateFlow()

    private val _devices = MutableStateFlow(loadDevices())
    val devices: StateFlow<List<NetworkDevice>> = _devices.asStateFlow()

    private val _telemetry = MutableStateFlow(RouterTelemetry())
    val telemetry: StateFlow<RouterTelemetry> = _telemetry.asStateFlow()

    private val _arpDiscoveredDevices = MutableStateFlow(loadArpDevices())
    val arpDiscoveredDevices: StateFlow<List<NetworkDevice>> = _arpDiscoveredDevices.asStateFlow()

    private val _neighbors = MutableStateFlow<List<RouterNeighborDevice>>(emptyList())
    val neighbors: StateFlow<List<RouterNeighborDevice>> = _neighbors.asStateFlow()

    private val _activeRouterHost = MutableStateFlow(resolveActiveRouterProfile()?.host.orEmpty())
    val activeRouterHost: StateFlow<String> = _activeRouterHost.asStateFlow()

    private val _isRouterReachable = MutableStateFlow<Boolean?>(null)
    val isRouterReachable: StateFlow<Boolean?> = _isRouterReachable.asStateFlow()

    private val _lastSyncTimeText = MutableStateFlow("لم يتم الفحص بعد")
    val lastSyncTimeText: StateFlow<String> = _lastSyncTimeText.asStateFlow()

    private val _pingProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val pingProgress: StateFlow<Pair<Int, Int>?> = _pingProgress.asStateFlow()

    private val _subnets = MutableStateFlow(loadSubnets())
    val subnets: StateFlow<List<SubnetRange>> = _subnets.asStateFlow()

    private fun loadConfig(): NetworkConfig {
        return try {
            if (configFile.exists()) {
                val json = JSONObject(configFile.readText())
                val zoneStr = json.optString("rateZone", RateZone.SANAA.name)
                val zone = runCatching { RateZone.valueOf(zoneStr) }.getOrDefault(RateZone.SANAA)
                val currencyStr = json.optString("baseCurrency", com.example.core.model.CurrencyCode.YER.name)
                val baseCurrency = runCatching { com.example.core.model.CurrencyCode.valueOf(currencyStr) }.getOrDefault(com.example.core.model.CurrencyCode.YER)
                val usdMicros = json.optLong("defaultUsdRateMicros", 535_000_000L)
                val sarMicros = json.optLong("defaultSarRateMicros", 140_500_000L)
                val updatedAt = json.optLong("updatedAt", System.currentTimeMillis())
                NetworkConfig(
                    networkName = json.optString("networkName", "شبكة توزيع الإنترنت"),
                    ownerName = json.optString("ownerName", "مدير الشبكة"),
                    location = json.optString("location", "المركز الرئيسي"),
                    welcomeMessage = json.optString("welcomeMessage", "أهلاً بكم في شبكتنا - إنترنت فائق السرعة"),
                    supportPhone = json.optString("supportPhone", "770000000"),
                    supportWhatsapp = json.optString("supportWhatsapp", "967770000000"),
                    mainRouterModel = json.optString("mainRouterModel", "MikroTik CCR2004-16G-2S+"),
                    routerOsVersion = json.optString("routerOsVersion", "v7.16"),
                    hotspotDomain = json.optString("hotspotDomain", "login.net"),
                    hotspotServerName = json.optString("hotspotServerName", "hotspot1"),
                    adminPort = json.optInt("adminPort", 8728),
                    primaryDns = json.optString("primaryDns", "8.8.8.8"),
                    secondaryDns = json.optString("secondaryDns", "1.1.1.1"),
                    approvedSubnet = json.optString("approvedSubnet", "10.10.0.0/16"),
                    rateZone = zone,
                    defaultUsdRateMicros = usdMicros,
                    defaultSarRateMicros = sarMicros,
                    updatedAt = updatedAt
                )
            } else if (networkPrefs.contains("network_name") || networkPrefs.contains("networkName")) {
                val name = networkPrefs.getString("network_name", null) ?: networkPrefs.getString("networkName", "شبكة توزيع الإنترنت") ?: "شبكة توزيع الإنترنت"
                val zoneStr = networkPrefs.getString("rate_zone", null) ?: networkPrefs.getString("rateZone", RateZone.SANAA.name) ?: RateZone.SANAA.name
                val zone = runCatching { RateZone.valueOf(zoneStr) }.getOrDefault(RateZone.SANAA)
                val currStr = networkPrefs.getString("base_currency", null) ?: networkPrefs.getString("baseCurrency", com.example.core.model.CurrencyCode.YER.name) ?: com.example.core.model.CurrencyCode.YER.name
                val curr = runCatching { com.example.core.model.CurrencyCode.valueOf(currStr) }.getOrDefault(com.example.core.model.CurrencyCode.YER)
                NetworkConfig(
                    networkName = name,
                    ownerName = networkPrefs.getString("owner_name", null) ?: networkPrefs.getString("ownerName", "مدير الشبكة") ?: "مدير الشبكة",
                    location = networkPrefs.getString("location", "المركز الرئيسي") ?: "المركز الرئيسي",
                    welcomeMessage = networkPrefs.getString("welcome_message", null) ?: networkPrefs.getString("welcomeMessage", "أهلاً بكم في شبكتنا - إنترنت فائق السرعة") ?: "أهلاً بكم في شبكتنا - إنترنت فائق السرعة",
                    supportPhone = networkPrefs.getString("support_phone", null) ?: networkPrefs.getString("supportPhone", "770000000") ?: "770000000",
                    supportWhatsapp = networkPrefs.getString("support_whatsapp", null) ?: networkPrefs.getString("supportWhatsapp", "967770000000") ?: "967770000000",
                    mainRouterModel = networkPrefs.getString("main_router_model", null) ?: networkPrefs.getString("mainRouterModel", "MikroTik CCR2004-16G-2S+") ?: "MikroTik CCR2004-16G-2S+",
                    routerOsVersion = networkPrefs.getString("router_os_version", null) ?: networkPrefs.getString("routerOsVersion", "v7.16") ?: "v7.16",
                    hotspotDomain = networkPrefs.getString("hotspot_domain", null) ?: networkPrefs.getString("hotspotDomain", "login.net") ?: "login.net",
                    hotspotServerName = networkPrefs.getString("hotspot_server_name", null) ?: networkPrefs.getString("hotspotServerName", "hotspot1") ?: "hotspot1",
                    adminPort = networkPrefs.getInt("admin_port", networkPrefs.getInt("adminPort", 8728)),
                    primaryDns = networkPrefs.getString("primary_dns", null) ?: networkPrefs.getString("primaryDns", "8.8.8.8") ?: "8.8.8.8",
                    secondaryDns = networkPrefs.getString("secondary_dns", null) ?: networkPrefs.getString("secondaryDns", "1.1.1.1") ?: "1.1.1.1",
                    approvedSubnet = networkPrefs.getString("approved_subnet", null) ?: networkPrefs.getString("approvedSubnet", "10.10.0.0/16") ?: "10.10.0.0/16",
                    baseCurrency = curr,
                    rateZone = zone,
                    defaultUsdRateMicros = networkPrefs.getLong("default_usd_rate_micros", networkPrefs.getLong("defaultUsdRateMicros", 535_000_000L)),
                    defaultSarRateMicros = networkPrefs.getLong("default_sar_rate_micros", networkPrefs.getLong("defaultSarRateMicros", 140_500_000L)),
                    updatedAt = networkPrefs.getLong("updated_at", networkPrefs.getLong("updatedAt", System.currentTimeMillis()))
                )
            } else {
                NetworkConfig()
            }
        } catch (_: Exception) {
            NetworkConfig()
        }
    }

    suspend fun saveConfig(newConfig: NetworkConfig) = withContext(Dispatchers.IO) {
        val json = JSONObject().apply {
            put("networkName", newConfig.networkName)
            put("ownerName", newConfig.ownerName)
            put("location", newConfig.location)
            put("welcomeMessage", newConfig.welcomeMessage)
            put("supportPhone", newConfig.supportPhone)
            put("supportWhatsapp", newConfig.supportWhatsapp)
            put("mainRouterModel", newConfig.mainRouterModel)
            put("routerOsVersion", newConfig.routerOsVersion)
            put("hotspotDomain", newConfig.hotspotDomain)
            put("hotspotServerName", newConfig.hotspotServerName)
            put("adminPort", newConfig.adminPort)
            put("primaryDns", newConfig.primaryDns)
            put("secondaryDns", newConfig.secondaryDns)
            put("approvedSubnet", newConfig.approvedSubnet)
            put("baseCurrency", newConfig.baseCurrency.name)
            put("rateZone", newConfig.rateZone.name)
            put("defaultUsdRateMicros", newConfig.defaultUsdRateMicros)
            put("defaultSarRateMicros", newConfig.defaultSarRateMicros)
            put("updatedAt", newConfig.updatedAt)
        }
        configFile.writeText(json.toString(2))

        networkPrefs.edit()
            .putString("network_name", newConfig.networkName)
            .putString("networkName", newConfig.networkName)
            .putString("owner_name", newConfig.ownerName)
            .putString("ownerName", newConfig.ownerName)
            .putString("location", newConfig.location)
            .putString("welcome_message", newConfig.welcomeMessage)
            .putString("welcomeMessage", newConfig.welcomeMessage)
            .putString("support_phone", newConfig.supportPhone)
            .putString("supportPhone", newConfig.supportPhone)
            .putString("support_whatsapp", newConfig.supportWhatsapp)
            .putString("supportWhatsapp", newConfig.supportWhatsapp)
            .putString("main_router_model", newConfig.mainRouterModel)
            .putString("mainRouterModel", newConfig.mainRouterModel)
            .putString("router_os_version", newConfig.routerOsVersion)
            .putString("routerOsVersion", newConfig.routerOsVersion)
            .putString("hotspot_domain", newConfig.hotspotDomain)
            .putString("hotspotDomain", newConfig.hotspotDomain)
            .putString("hotspot_server_name", newConfig.hotspotServerName)
            .putString("hotspotServerName", newConfig.hotspotServerName)
            .putInt("admin_port", newConfig.adminPort)
            .putInt("adminPort", newConfig.adminPort)
            .putString("primary_dns", newConfig.primaryDns)
            .putString("primaryDns", newConfig.primaryDns)
            .putString("secondary_dns", newConfig.secondaryDns)
            .putString("secondaryDns", newConfig.secondaryDns)
            .putString("approved_subnet", newConfig.approvedSubnet)
            .putString("approvedSubnet", newConfig.approvedSubnet)
            .putString("base_currency", newConfig.baseCurrency.name)
            .putString("baseCurrency", newConfig.baseCurrency.name)
            .putString("rate_zone", newConfig.rateZone.name)
            .putString("rateZone", newConfig.rateZone.name)
            .putLong("default_usd_rate_micros", newConfig.defaultUsdRateMicros)
            .putLong("defaultUsdRateMicros", newConfig.defaultUsdRateMicros)
            .putLong("default_sar_rate_micros", newConfig.defaultSarRateMicros)
            .putLong("defaultSarRateMicros", newConfig.defaultSarRateMicros)
            .putLong("updated_at", newConfig.updatedAt)
            .putLong("updatedAt", newConfig.updatedAt)
            .apply()

        _config.value = newConfig
    }

    suspend fun restoreNetworkProfile(profile: com.example.util.NetworkProfileBackupDto) = withContext(Dispatchers.IO) {
        val newConfig = profile.toNetworkConfig()
        saveConfig(newConfig)
    }

    private fun loadDevices(): List<NetworkDevice> {
        return try {
            if (devicesFile.exists()) {
                val array = JSONArray(devicesFile.readText())
                val list = mutableListOf<NetworkDevice>()
                var needsMigration = false
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val rawCreds = obj.optString("credentials", "admin")
                    if (rawCreds.isNotBlank() && !com.example.util.RouterCredentialsCryptoHelper.isEncrypted(rawCreds)) {
                        needsMigration = true
                    }
                    val decryptedCreds = com.example.util.RouterCredentialsCryptoHelper.decrypt(rawCreds)
                    val rawPassword = obj.optString("password", "")
                    if (rawPassword.isNotBlank() && !com.example.util.RouterCredentialsCryptoHelper.isEncrypted(rawPassword)) {
                        needsMigration = true
                    }
                    val decryptedPassword = if (rawPassword.isNotBlank()) {
                        com.example.util.RouterCredentialsCryptoHelper.decrypt(rawPassword)
                    } else ""
                    val parsedVendor = runCatching {
                        DeviceVendorProtocol.valueOf(
                            obj.optString("vendor", DeviceVendorProtocol.MIKROTIK_ROUTEROS.name)
                        )
                    }.getOrDefault(DeviceVendorProtocol.MIKROTIK_ROUTEROS)
                    list.add(
                        NetworkDevice(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            name = obj.getString("name"),
                            ipAddress = obj.getString("ipAddress"),
                            deviceType = runCatching { DeviceType.valueOf(obj.getString("deviceType")) }.getOrDefault(DeviceType.ACCESS_POINT),
                            vendor = parsedVendor,
                            macAddress = obj.optString("macAddress", ""),
                            towerLocation = obj.optString("towerLocation", "البرج الرئيسي"),
                            frequency = obj.optString("frequency", "5500 MHz"),
                            channelWidth = obj.optString("channelWidth", "20/40 MHz"),
                            status = runCatching { DeviceStatus.valueOf(obj.getString("status")) }.getOrDefault(DeviceStatus.UNCHECKED),
                            notes = obj.optString("notes", ""),
                            model = obj.optString("model", "MikroTik RouterBOARD"),
                            managementPort = obj.optInt("managementPort", parsedVendor.defaultPort),
                            subnet = obj.optString("subnet", "10.10.1.0/24"),
                            credentials = decryptedCreds,
                            password = decryptedPassword,
                            pingLatencyMs = if (obj.has("pingLatencyMs") && !obj.isNull("pingLatencyMs")) obj.getDouble("pingLatencyMs") else null,
                            lastCheckedTime = obj.optString("lastCheckedTime", "لم يُفحص بعد"),
                            webManagementPort = obj.optInt("webManagementPort", 80),
                            isArpDiscovered = obj.optBoolean("isArpDiscovered", false),
                            interfaceName = obj.optString("interfaceName", "bridge-LAN"),
                            source = obj.optString("source", "يدوي"),
                            arpStatusText = obj.optString("arpStatusText", "")
                        )
                    )
                }
                if (list.isNotEmpty()) {
                    if (needsMigration) {
                        runCatching { saveDevicesInternal(list) }
                    }
                    list
                } else seedInitialDevices()
            } else {
                seedInitialDevices()
            }
        } catch (_: Exception) {
            seedInitialDevices()
        }
    }

    private fun seedInitialDevices(): List<NetworkDevice> {
        val initial = listOf(
            NetworkDevice(
                name = "سيكتور شمالي BaseBox 5 (برج السبعين)",
                ipAddress = "10.10.1.11",
                deviceType = DeviceType.ACCESS_POINT,
                macAddress = "6C:3B:6B:44:55:66",
                towerLocation = "برج السبعين - الدور 12",
                frequency = "5500 MHz (Ch 100)",
                status = DeviceStatus.UNCHECKED,
                pingLatencyMs = null,
                lastCheckedTime = "لم يُفحص بعد",
                source = "يدوي",
                notes = "يغطي مربع بقالات الحي الشمالي"
            )
        )
        saveDevicesInternal(initial)
        return initial
    }

    override suspend fun findDeviceByIp(ip: String, currentDeviceId: Long): NetworkDevice? {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return null
        return _devices.value.firstOrNull {
            it.id.hashCode().toLong() != currentDeviceId && it.ipAddress.trim().equals(cleanIp, ignoreCase = true)
        }
    }

    override suspend fun findDeviceByIp(ip: String, currentDeviceId: String): NetworkDevice? {
        return findDeviceByIp(ip, excludeDeviceId = currentDeviceId)
    }

    override suspend fun getAllDevices(): List<NetworkDevice> {
        return _devices.value
    }

    override suspend fun insertDevice(device: NetworkDevice) {
        addOrUpdateDevice(device)
    }

    override suspend fun updateDevice(device: NetworkDevice) {
        addOrUpdateDevice(device)
    }

    fun findDeviceByIp(ip: String, excludeDeviceId: String? = null): NetworkDevice? {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return null
        return _devices.value.firstOrNull {
            it.id != excludeDeviceId && it.ipAddress.trim().equals(cleanIp, ignoreCase = true)
        }
    }

    suspend fun addOrUpdateDevice(device: NetworkDevice): DeviceSaveResult = withContext(Dispatchers.IO) {
        val current = _devices.value.toMutableList()
        val index = current.indexOfFirst { it.id == device.id }

        // Freemium limit enforcement: Maximum 3 devices for Free tier
        if (index < 0) {
            val lm = runCatching { com.example.util.LicenseManager.getInstance(context) }.getOrNull()
            if (lm != null && !lm.canCreateDevice(current.size)) {
                return@withContext DeviceSaveResult.LimitReached
            }
        }

        val conflict = findDeviceByIp(device.ipAddress, device.id)
        if (conflict != null) {
            return@withContext DeviceSaveResult.IpConflict(conflict)
        }

        if (index >= 0) {
            current[index] = device
        } else {
            current.add(0, device)
        }
        saveDevicesInternal(current)
        _devices.value = current
        DeviceSaveResult.Success(device)
    }

    override suspend fun deleteDevice(deviceId: String) = withContext(Dispatchers.IO) {
        val current = _devices.value.filter { it.id != deviceId }
        saveDevicesInternal(current)
        _devices.value = current
    }

    override suspend fun insertAll(devices: List<NetworkDevice>) = withContext(Dispatchers.IO) {
        if (_devices.value.isEmpty()) {
            saveDevicesInternal(devices)
            _devices.value = devices
        } else {
            val currentMap = _devices.value.associateBy { it.id }.toMutableMap()
            devices.forEach { currentMap[it.id] = it }
            val list = currentMap.values.toList()
            saveDevicesInternal(list)
            _devices.value = list
        }
    }

    override suspend fun deleteAllDevices() = withContext(Dispatchers.IO) {
        saveDevicesInternal(emptyList())
        _devices.value = emptyList()
    }

    suspend fun overwriteAllDevices(devices: List<NetworkDevice>) = withContext(Dispatchers.IO) {
        saveDevicesInternal(devices)
        _devices.value = devices
    }

    suspend fun importDevicesFromJson(jsonString: String, replaceExisting: Boolean = false): Int = withContext(Dispatchers.IO) {
        val result = com.example.util.DataJsonHelper.parseDevicesFromJson(jsonString)
        val imported = result.devices

        if (!result.networkName.isNullOrBlank() && _config.value.networkName == "شبكة سام ميكروتك الذكية") {
            saveConfig(_config.value.copy(networkName = result.networkName))
        }

        val updated = if (replaceExisting) {
            imported
        } else {
            val existingIps = _devices.value.map { it.ipAddress.trim() }.toSet()
            val filtered = imported.filter { it.ipAddress.trim() !in existingIps }
            filtered + _devices.value
        }

        val lm = runCatching { com.example.util.LicenseManager.getInstance(context) }.getOrNull()
        val finalDevices = if (lm != null && !lm.isPro() && updated.size > com.example.domain.subscription.SubscriptionLimits.FREE_MAX_DEVICES) {
            updated.take(com.example.domain.subscription.SubscriptionLimits.FREE_MAX_DEVICES)
        } else {
            updated
        }

        saveDevicesInternal(finalDevices)
        _devices.value = finalDevices
        finalDevices.size
    }

    fun exportDevicesToJson(): String {
        return com.example.util.DataJsonHelper.exportDevicesToJson(_devices.value, _config.value.networkName)
    }

    private fun saveDevicesInternal(devicesList: List<NetworkDevice>) {
        val array = JSONArray()
        for (d in devicesList) {
            val obj = JSONObject().apply {
                put("id", d.id)
                put("name", d.name)
                put("ipAddress", d.ipAddress)
                put("deviceType", d.deviceType.name)
                put("vendor", d.vendor.name)
                put("macAddress", d.macAddress)
                put("towerLocation", d.towerLocation)
                put("frequency", d.frequency)
                put("channelWidth", d.channelWidth)
                put("status", d.status.name)
                put("notes", d.notes)
                put("model", d.model)
                put("managementPort", d.managementPort)
                put("subnet", d.subnet)
                put("credentials", com.example.util.RouterCredentialsCryptoHelper.encrypt(d.credentials))
                if (d.password.isNotBlank()) {
                    put("password", com.example.util.RouterCredentialsCryptoHelper.encrypt(d.password))
                }
                if (d.pingLatencyMs != null) put("pingLatencyMs", d.pingLatencyMs)
                put("lastCheckedTime", d.lastCheckedTime)
                put("webManagementPort", d.webManagementPort)
                put("isArpDiscovered", d.isArpDiscovered)
                put("interfaceName", d.interfaceName)
                put("source", d.source)
                if (d.arpStatusText.isNotBlank()) put("arpStatusText", d.arpStatusText)
            }
            array.put(obj)
        }
        devicesFile.writeText(array.toString(2))
    }

    fun updateRealTelemetry(realTelemetry: RouterTelemetry) {
        _telemetry.value = realTelemetry
    }

    fun updateArpDevices(realDevices: List<NetworkDevice>) {
        _arpDiscoveredDevices.value = realDevices
    }

    fun refreshTelemetry(): RouterTelemetry {
        return _telemetry.value
    }

    private fun loadArpDevices(): List<NetworkDevice> = emptyList()

    private fun resolveActiveRouterProfile(): RouterConnectionProfile? {
        return RouterProfilesRepository.getInstance(context).resolveActiveProfile()
    }

    private fun createApiClient(profile: RouterConnectionProfile): MikrotikApiClient {
        return MikrotikApiClient(
            host = profile.host.trim(),
            apiPort = profile.apiPort.takeIf { it > 0 } ?: 8728,
            httpPort = profile.webPort.takeIf { it > 0 } ?: 80,
            username = profile.username.ifBlank { "admin" },
            password = profile.password
        )
    }

    private fun currentArabicTimestamp(): String {
        val formatter = java.text.SimpleDateFormat("h:mm:ss a", java.util.Locale("ar"))
        return "اليوم · ${formatter.format(java.util.Date())}"
    }

    suspend fun refreshNeighborsFromRouter(): Result<List<RouterNeighborDevice>> = withContext(Dispatchers.IO) {
        val profile = resolveActiveRouterProfile()
        if (profile == null || profile.host.isBlank()) {
            _isRouterReachable.value = false
            return@withContext Result.failure(
                IllegalStateException("لا يوجد ملف راوتر متصل. يرجى إعداد الراوتر في بوابة الراوترات.")
            )
        }
        _activeRouterHost.value = profile.host
        val result = createApiClient(profile).fetchNeighbors()
        result.onSuccess { list ->
            _neighbors.value = list
            _isRouterReachable.value = true
            _lastSyncTimeText.value = currentArabicTimestamp()
        }.onFailure {
            _isRouterReachable.value = false
        }
        result
    }

    suspend fun refreshArpFromRouter(): Result<List<NetworkDevice>> = withContext(Dispatchers.IO) {
        val profile = resolveActiveRouterProfile()
        if (profile == null || profile.host.isBlank()) {
            _isRouterReachable.value = false
            return@withContext Result.failure(
                IllegalStateException("لا يوجد ملف راوتر متصل. يرجى إعداد الراوتر في بوابة الراوترات.")
            )
        }
        _activeRouterHost.value = profile.host
        val result = createApiClient(profile).fetchArpTable()
        result.onSuccess { list ->
            _arpDiscoveredDevices.value = list
            _isRouterReachable.value = true
            _lastSyncTimeText.value = currentArabicTimestamp()
        }.onFailure {
            _isRouterReachable.value = false
        }
        result
    }

    fun getCachedVlanTelemetryIfFresh(): VlanTelemetrySnapshot? {
        val profile = resolveActiveRouterProfile() ?: return null
        return com.example.domain.network.VlanTelemetryService.getCachedSnapshotIfFresh(profile.id)
    }

    suspend fun fetchVlanTelemetry(forceRefresh: Boolean = false): Result<VlanTelemetrySnapshot> {
        val profile = resolveActiveRouterProfile()
        if (profile != null && profile.host.isNotBlank()) {
            _activeRouterHost.value = profile.host
        }
        val result = com.example.domain.network.VlanTelemetryService.getOrFetchSnapshot(
            profile = profile,
            savedDevices = _devices.value,
            neighbors = _neighbors.value,
            forceRefresh = forceRefresh
        )
        result.onSuccess {
            _isRouterReachable.value = true
            _lastSyncTimeText.value = currentArabicTimestamp()
        }.onFailure {
            _isRouterReachable.value = false
        }
        return result
    }

    suspend fun sampleVlanLiveSpeed(interfaceName: String): Pair<Double, Double> {
        val profile = resolveActiveRouterProfile() ?: return (0.0 to 0.0)
        return com.example.domain.network.VlanTelemetryService.sampleSingleVlanSpeed(
            profile = profile,
            vlanInterfaceName = interfaceName
        )
    }

    suspend fun pingDevice(device: NetworkDevice): NetworkDevice = withContext(Dispatchers.IO) {
        val profile = resolveActiveRouterProfile()
        _activeRouterHost.value = profile?.host.orEmpty()
        val updated = pingDeviceWithProfile(device, profile)

        val current = _devices.value.toMutableList()
        val index = current.indexOfFirst { it.id == device.id }
        if (index >= 0) {
            current[index] = updated
            saveDevicesInternal(current)
            _devices.value = current
        }
        _lastSyncTimeText.value = currentArabicTimestamp()
        updated
    }

    private suspend fun pingDeviceWithProfile(
        device: NetworkDevice,
        profile: RouterConnectionProfile?
    ): NetworkDevice {
        val checkedTime = currentArabicTimestamp()
        if (profile == null || profile.host.isBlank() || device.ipAddress.isBlank()) {
            _isRouterReachable.value = false
            return device.copy(
                status = DeviceStatus.OFFLINE,
                pingLatencyMs = null,
                lastCheckedTime = checkedTime
            )
        }

        val pingResult = createApiClient(profile).pingAddressFromRouter(device.ipAddress, count = 2)
        return pingResult.fold(
            onSuccess = { res ->
                _isRouterReachable.value = true
                if (res.receivedCount > 0) {
                    device.copy(
                        status = DeviceStatus.ONLINE,
                        pingLatencyMs = res.avgRttMs,
                        lastCheckedTime = checkedTime
                    )
                } else {
                    device.copy(
                        status = DeviceStatus.WARNING,
                        pingLatencyMs = null,
                        lastCheckedTime = checkedTime
                    )
                }
            },
            onFailure = {
                _isRouterReachable.value = false
                device.copy(
                    status = DeviceStatus.OFFLINE,
                    pingLatencyMs = null,
                    lastCheckedTime = checkedTime
                )
            }
        )
    }

    suspend fun pingAllDevices(): PingAllSummary = withContext(Dispatchers.IO) {
        val profile = resolveActiveRouterProfile()
        _activeRouterHost.value = profile?.host.orEmpty()
        val currentList = _devices.value
        if (currentList.isEmpty()) {
            return@withContext PingAllSummary(0, 0, 0, 0)
        }

        if (profile == null || profile.host.isBlank()) {
            _isRouterReachable.value = false
            return@withContext PingAllSummary(
                totalCount = currentList.size,
                onlineCount = 0,
                noResponseCount = 0,
                errorCount = currentList.size,
                routerError = "لا يوجد ملف راوتر متصل. يرجى إعداد الراوتر من بوابة الراوترات أولاً."
            )
        }

        _pingProgress.value = 0 to currentList.size
        val resultsMap = java.util.concurrent.ConcurrentHashMap<String, NetworkDevice>()
        val completedCount = java.util.concurrent.atomic.AtomicInteger(0)
        val semaphore = kotlinx.coroutines.sync.Semaphore(permits = 5)

        coroutineScope {
            val jobs = currentList.map { dev ->
                async {
                    semaphore.acquire()
                    try {
                        val pinged = pingDeviceWithProfile(dev, profile)
                        resultsMap[dev.id] = pinged
                        val done = completedCount.incrementAndGet()
                        _pingProgress.value = done to currentList.size
                        // Update UI list progressively for live feedback
                        _devices.value = _devices.value.map { existing ->
                            resultsMap[existing.id] ?: existing
                        }
                    } finally {
                        semaphore.release()
                    }
                }
            }
            jobs.forEach { it.await() }
        }

        val finalList = currentList.map { resultsMap[it.id] ?: it }
        saveDevicesInternal(finalList)
        _devices.value = finalList
        _pingProgress.value = null
        _lastSyncTimeText.value = currentArabicTimestamp()

        PingAllSummary(
            totalCount = finalList.size,
            onlineCount = finalList.count { it.status == DeviceStatus.ONLINE },
            noResponseCount = finalList.count { it.status == DeviceStatus.WARNING },
            errorCount = finalList.count { it.status == DeviceStatus.OFFLINE }
        )
    }

    suspend fun applyWatchdogProbeUpdates(
        updates: Map<String, Pair<DeviceStatus, Double?>>
    ) = withContext(Dispatchers.IO) {
        if (updates.isEmpty()) return@withContext
        val checkedTime = currentArabicTimestamp()
        val updatedList = _devices.value.map { dev ->
            val u = updates[dev.id] ?: return@map dev
            dev.copy(
                status = u.first,
                pingLatencyMs = u.second,
                lastCheckedTime = checkedTime
            )
        }
        saveDevicesInternal(updatedList)
        _devices.value = updatedList
        _isRouterReachable.value = true
        _lastSyncTimeText.value = checkedTime
    }

    suspend fun importFromArp(device: NetworkDevice): DeviceSaveResult = withContext(Dispatchers.IO) {
        val current = _devices.value
        val conflict = current.firstOrNull { it.ipAddress.trim().equals(device.ipAddress.trim(), ignoreCase = true) }
        if (conflict != null) {
            return@withContext DeviceSaveResult.IpConflict(conflict)
        }
        val toAdd = device.copy(
            id = UUID.randomUUID().toString(),
            status = DeviceStatus.UNCHECKED,
            pingLatencyMs = null,
            lastCheckedTime = "لم يُفحص بعد",
            source = "مستورد من ARP",
            isArpDiscovered = false
        )
        addOrUpdateDevice(toAdd)
    }

    suspend fun importFromNeighbor(neighbor: RouterNeighborDevice): DeviceSaveResult = withContext(Dispatchers.IO) {
        val cleanIp = neighbor.ipAddress.trim()
        if (cleanIp.isNotBlank()) {
            val conflict = findDeviceByIp(cleanIp)
            if (conflict != null) {
                return@withContext DeviceSaveResult.IpConflict(conflict)
            }
        }

        val combinedModel = listOf(neighbor.platform, neighbor.board)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "MikroTik Neighbor" }

        val inferredType = when {
            combinedModel.contains("switch", ignoreCase = true) ||
                combinedModel.contains("CRS", ignoreCase = true) ||
                combinedModel.contains("CSS", ignoreCase = true) -> DeviceType.SWITCH
            combinedModel.contains("CCR", ignoreCase = true) ||
                combinedModel.contains("RB4011", ignoreCase = true) ||
                combinedModel.contains("RB5009", ignoreCase = true) ||
                combinedModel.contains("hEX", ignoreCase = true) -> DeviceType.ROUTER
            else -> DeviceType.ACCESS_POINT
        }

        val detectedVendor = detectVendorFromNeighbor(
            platform = neighbor.platform,
            version = neighbor.version,
            board = neighbor.board
        )

        val toAdd = NetworkDevice(
            id = UUID.randomUUID().toString(),
            name = neighbor.identity.ifBlank { neighbor.board.ifBlank { cleanIp } },
            ipAddress = cleanIp,
            macAddress = neighbor.macAddress.trim(),
            deviceType = inferredType,
            vendor = detectedVendor,
            managementPort = detectedVendor.defaultPort,
            model = combinedModel,
            interfaceName = neighbor.interfaceName.ifBlank { "bridge-LAN" },
            status = DeviceStatus.UNCHECKED,
            pingLatencyMs = null,
            lastCheckedTime = "لم يُفحص بعد",
            source = "مستورد من الجيران",
            notes = "النظام: ${neighbor.version} | التشغيل: ${neighbor.uptime}"
        )
        addOrUpdateDevice(toAdd)
    }

    suspend fun updateDeviceFrequency(deviceId: String, newFrequency: String) = withContext(Dispatchers.IO) {
        val current = _devices.value.toMutableList()
        val idx = current.indexOfFirst { it.id == deviceId }
        if (idx >= 0) {
            current[idx] = current[idx].copy(frequency = newFrequency)
            saveDevicesInternal(current)
            _devices.value = current
        }
    }

    private fun loadSubnets(): List<SubnetRange> {
        return try {
            if (subnetsFile.exists()) {
                val array = JSONArray(subnetsFile.readText())
                val list = mutableListOf<SubnetRange>()
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    list.add(
                        SubnetRange(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            name = obj.getString("name"),
                            cidr = obj.getString("cidr"),
                            gateway = obj.getString("gateway"),
                            dhcpRangeStart = obj.getString("dhcpRangeStart"),
                            dhcpRangeEnd = obj.getString("dhcpRangeEnd"),
                            purpose = obj.getString("purpose")
                        )
                    )
                }
                list
            } else {
                seedInitialSubnets()
            }
        } catch (_: Exception) {
            seedInitialSubnets()
        }
    }

    private fun seedInitialSubnets(): List<SubnetRange> {
        val initial = listOf(
            SubnetRange(
                name = "رينج إدارة أجهزة البث والأبراج",
                cidr = "10.10.0.0/16",
                gateway = "10.10.0.1",
                dhcpRangeStart = "10.10.1.1",
                dhcpRangeEnd = "10.10.254.254",
                purpose = "Management / APs / Stations"
            ),
            SubnetRange(
                name = "رينج خادم الهوتسبوت والمشتركين",
                cidr = "10.20.0.0/16",
                gateway = "10.20.0.1",
                dhcpRangeStart = "10.20.2.1",
                dhcpRangeEnd = "10.20.254.254",
                purpose = "Hotspot Users / Captive Portal"
            ),
            SubnetRange(
                name = "رينج خطوط الروابط اللاسلكية PTP",
                cidr = "172.16.10.0/24",
                gateway = "172.16.10.1",
                dhcpRangeStart = "172.16.10.2",
                dhcpRangeEnd = "172.16.10.30",
                purpose = "PTP Backhauls / Fiber Gateways"
            )
        )
        saveSubnetsInternal(initial)
        return initial
    }

    suspend fun addOrUpdateSubnet(subnet: SubnetRange) = withContext(Dispatchers.IO) {
        val current = _subnets.value.toMutableList()
        val index = current.indexOfFirst { it.id == subnet.id }
        if (index >= 0) {
            current[index] = subnet
        } else {
            current.add(subnet)
        }
        saveSubnetsInternal(current)
        _subnets.value = current
    }

    suspend fun deleteSubnet(subnetId: String) = withContext(Dispatchers.IO) {
        val current = _subnets.value.filter { it.id != subnetId }
        saveSubnetsInternal(current)
        _subnets.value = current
    }

    private fun saveSubnetsInternal(subnetsList: List<SubnetRange>) {
        val array = JSONArray()
        for (s in subnetsList) {
            val obj = JSONObject().apply {
                put("id", s.id)
                put("name", s.name)
                put("cidr", s.cidr)
                put("gateway", s.gateway)
                put("dhcpRangeStart", s.dhcpRangeStart)
                put("dhcpRangeEnd", s.dhcpRangeEnd)
                put("purpose", s.purpose)
            }
            array.put(obj)
        }
        subnetsFile.writeText(array.toString(2))
    }
}

fun com.example.util.NetworkProfileBackupDto.toNetworkConfig(): NetworkConfig {
    val zone = runCatching { RateZone.valueOf(rateZone) }.getOrDefault(RateZone.SANAA)
    return NetworkConfig(
        networkName = networkName,
        ownerName = ownerName,
        location = location,
        welcomeMessage = welcomeMessage,
        supportPhone = supportPhone,
        supportWhatsapp = supportWhatsapp,
        mainRouterModel = mainRouterModel,
        routerOsVersion = routerOsVersion,
        hotspotDomain = hotspotDomain,
        hotspotServerName = hotspotServerName,
        adminPort = adminPort,
        primaryDns = primaryDns,
        secondaryDns = secondaryDns,
        approvedSubnet = approvedSubnet,
        rateZone = zone,
        defaultUsdRateMicros = defaultUsdRateMicros,
        defaultSarRateMicros = defaultSarRateMicros,
        updatedAt = updatedAt
    )
}

fun NetworkConfig.toBackupDto(): com.example.util.NetworkProfileBackupDto {
    return com.example.util.NetworkProfileBackupDto(
        networkName = networkName,
        ownerName = ownerName,
        location = location,
        welcomeMessage = welcomeMessage,
        supportPhone = supportPhone,
        supportWhatsapp = supportWhatsapp,
        mainRouterModel = mainRouterModel,
        routerOsVersion = routerOsVersion,
        hotspotDomain = hotspotDomain,
        hotspotServerName = hotspotServerName,
        adminPort = adminPort,
        primaryDns = primaryDns,
        secondaryDns = secondaryDns,
        approvedSubnet = approvedSubnet,
        rateZone = rateZone.name,
        defaultUsdRateMicros = defaultUsdRateMicros,
        defaultSarRateMicros = defaultSarRateMicros,
        updatedAt = updatedAt
    )
}
