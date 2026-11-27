package com.example.data.network

import android.content.Context
import androidx.annotation.Keep
import androidx.core.util.AtomicFile
import com.example.core.model.RateZone
import com.example.domain.network.DeepDeviceDiscoveryEngine
import com.example.domain.network.DeepDiscoverySnapshot
import com.example.domain.network.DeviceBackupMerger
import com.example.domain.network.DeviceMergeResult
import com.example.domain.network.IpConflictGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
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

@Keep
data class DeviceCloudSyncState(
    val statusLabel: String = "محلي",
    val isSyncing: Boolean = false,
    val isCloudSynced: Boolean = false,
    val lastError: String? = null
)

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
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var autoSyncJob: Job? = null
    private var pingSweepJob: Job? = null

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

    private val _deepDiscoverySnapshot = MutableStateFlow<DeepDiscoverySnapshot?>(null)
    val deepDiscoverySnapshot: StateFlow<DeepDiscoverySnapshot?> = _deepDiscoverySnapshot.asStateFlow()

    private val _pingSweepProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val pingSweepProgress: StateFlow<Pair<Int, Int>?> = _pingSweepProgress.asStateFlow()

    private val _cloudSyncState = MutableStateFlow(DeviceCloudSyncState())
    val cloudSyncState: StateFlow<DeviceCloudSyncState> = _cloudSyncState.asStateFlow()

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
            val atomic = AtomicFile(devicesFile)
            val backupFile = File(devicesFile.parentFile, "${devicesFile.name}.bak")
            if (devicesFile.exists() || backupFile.exists()) {
                val rawText = String(atomic.readFully(), StandardCharsets.UTF_8)
                val array = JSONArray(rawText)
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
                if (list.isNotEmpty() && needsMigration) {
                    runCatching { saveDevicesInternal(list) }
                }
                list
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
        refreshDiscoveryRegistrationFlags(current)
        scheduleAutoCloudSync()
        DeviceSaveResult.Success(device)
    }

    override suspend fun deleteDevice(deviceId: String) = withContext(Dispatchers.IO) {
        val current = _devices.value.filter { it.id != deviceId }
        saveDevicesInternal(current)
        _devices.value = current
        refreshDiscoveryRegistrationFlags(current)
        scheduleAutoCloudSync()
    }

    override suspend fun insertAll(devices: List<NetworkDevice>) = withContext(Dispatchers.IO) {
        if (_devices.value.isEmpty()) {
            saveDevicesInternal(devices)
            _devices.value = devices
        } else {
            val merged = DeviceBackupMerger.smartMerge(
                existing = _devices.value,
                incoming = devices,
                replaceExisting = false
            )
            saveDevicesInternal(merged.mergedDevices)
            _devices.value = merged.mergedDevices
        }
        refreshDiscoveryRegistrationFlags(_devices.value)
    }

    override suspend fun deleteAllDevices() = withContext(Dispatchers.IO) {
        saveDevicesInternal(emptyList())
        _devices.value = emptyList()
        refreshDiscoveryRegistrationFlags(emptyList())
    }

    suspend fun overwriteAllDevices(devices: List<NetworkDevice>) = withContext(Dispatchers.IO) {
        saveDevicesInternal(devices)
        _devices.value = devices
        refreshDiscoveryRegistrationFlags(devices)
    }

    suspend fun mergeDevicesFromCloud(remoteDevices: List<NetworkDevice>): DeviceMergeResult = withContext(Dispatchers.IO) {
        val mergeResult = DeviceBackupMerger.smartMerge(
            existing = _devices.value,
            incoming = remoteDevices,
            replaceExisting = false
        )
        val lm = runCatching { com.example.util.LicenseManager.getInstance(context) }.getOrNull()
        val finalDevices = if (lm != null && !lm.isPro() && mergeResult.mergedDevices.size > com.example.domain.subscription.SubscriptionLimits.FREE_MAX_DEVICES) {
            mergeResult.mergedDevices.take(com.example.domain.subscription.SubscriptionLimits.FREE_MAX_DEVICES)
        } else {
            mergeResult.mergedDevices
        }
        saveDevicesInternal(finalDevices)
        _devices.value = finalDevices
        refreshDiscoveryRegistrationFlags(finalDevices)
        mergeResult.copy(mergedDevices = finalDevices)
    }

    suspend fun importDevicesFromJsonWithReport(
        jsonString: String,
        replaceExisting: Boolean = false
    ): DeviceMergeResult = withContext(Dispatchers.IO) {
        val parsed = DeviceBackupMerger.parseBackupJson(jsonString)

        if (!parsed.networkName.isNullOrBlank() && _config.value.networkName == "شبكة سام ميكروتك الذكية") {
            saveConfig(_config.value.copy(networkName = parsed.networkName))
        }

        val mergeResult = DeviceBackupMerger.smartMerge(
            existing = _devices.value,
            incoming = parsed.devices,
            replaceExisting = replaceExisting,
            invalidCount = parsed.invalidCount,
            duplicateInFileCount = parsed.duplicateInFileCount,
            networkName = parsed.networkName
        )

        val lm = runCatching { com.example.util.LicenseManager.getInstance(context) }.getOrNull()
        val finalDevices = if (lm != null && !lm.isPro() && mergeResult.mergedDevices.size > com.example.domain.subscription.SubscriptionLimits.FREE_MAX_DEVICES) {
            mergeResult.mergedDevices.take(com.example.domain.subscription.SubscriptionLimits.FREE_MAX_DEVICES)
        } else {
            mergeResult.mergedDevices
        }

        saveDevicesInternal(finalDevices)
        _devices.value = finalDevices
        refreshDiscoveryRegistrationFlags(finalDevices)
        if (mergeResult.totalChangedCount > 0 || replaceExisting) {
            scheduleAutoCloudSync()
        }
        mergeResult.copy(mergedDevices = finalDevices)
    }

    suspend fun importDevicesFromJson(jsonString: String, replaceExisting: Boolean = false): Int {
        return importDevicesFromJsonWithReport(jsonString, replaceExisting).mergedDevices.size
    }

    fun exportDevicesToJson(): String {
        return com.example.util.DataJsonHelper.exportDevicesToJson(_devices.value, _config.value.networkName)
    }

    private fun refreshDiscoveryRegistrationFlags(currentDevices: List<NetworkDevice>) {
        val snap = _deepDiscoverySnapshot.value ?: return
        val regByIp = currentDevices.filter { it.ipAddress.isNotBlank() }.associateBy { it.ipAddress.trim() }
        val updatedCandidates = snap.candidates.map { c ->
            val reg = regByIp[c.ipAddress.trim()]
            c.copy(
                isAlreadyRegistered = reg != null,
                registeredDeviceName = reg?.name
            )
        }
        _deepDiscoverySnapshot.value = snap.copy(candidates = updatedCandidates)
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
        val atomic = AtomicFile(devicesFile)
        var fos: java.io.FileOutputStream? = null
        try {
            fos = atomic.startWrite()
            fos.write(array.toString(2).toByteArray(StandardCharsets.UTF_8))
            fos.flush()
            atomic.finishWrite(fos)
        } catch (e: Exception) {
            if (fos != null) atomic.failWrite(fos)
            throw e
        }
    }

    private fun resolveOwnerUidForAutoSync(): String? {
        return runCatching {
            if (com.google.firebase.FirebaseApp.getApps(context).isEmpty()) return null
            val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser ?: return null
            val authPrefs = context.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE)
            val role = com.example.data.auth.AppUserRole.fromNameOrDefault(
                authPrefs.getString("user_role", com.example.data.auth.AppUserRole.NETWORK_OWNER.name)
            )
            if (role != com.example.data.auth.AppUserRole.NETWORK_OWNER) return null
            user.uid.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun serializeDevicesForFirestore(devicesList: List<NetworkDevice>): Map<String, Any> {
        val listMap = devicesList.map { d ->
            mapOf(
                "id" to d.id,
                "name" to d.name,
                "ipAddress" to d.ipAddress,
                "deviceType" to d.deviceType.name,
                "vendor" to d.vendor.name,
                "macAddress" to d.macAddress,
                "towerLocation" to d.towerLocation,
                "interfaceName" to d.interfaceName,
                "frequency" to d.frequency,
                "channelWidth" to d.channelWidth,
                "status" to d.status.name,
                "notes" to d.notes,
                "model" to d.model,
                "managementPort" to d.managementPort,
                "webManagementPort" to d.webManagementPort,
                "subnet" to d.subnet,
                "source" to d.source,
                "credentials" to d.credentials
            )
        }
        return hashMapOf(
            "devices" to listMap,
            "count" to devicesList.size,
            "schemaVersion" to 2,
            "updatedAt" to System.currentTimeMillis()
        )
    }

    private fun scheduleAutoCloudSync() {
        autoSyncJob?.cancel()
        autoSyncJob = repoScope.launch {
            delay(2_000L)
            val uid = resolveOwnerUidForAutoSync() ?: return@launch
            _cloudSyncState.value = DeviceCloudSyncState(
                statusLabel = "جاري الحفظ سحابياً...",
                isSyncing = true,
                isCloudSynced = false
            )
            runCatching {
                val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                val payload = serializeDevicesForFirestore(_devices.value)
                db.document("users/$uid/network_devices/devices_data")
                    .set(payload, com.google.firebase.firestore.SetOptions.merge())
                    .await()
            }.onSuccess {
                _cloudSyncState.value = DeviceCloudSyncState(
                    statusLabel = "متزامن سحابياً",
                    isSyncing = false,
                    isCloudSynced = true
                )
            }.onFailure { err ->
                _cloudSyncState.value = DeviceCloudSyncState(
                    statusLabel = "محفوظ محلياً",
                    isSyncing = false,
                    isCloudSynced = false,
                    lastError = err.localizedMessage
                )
            }
        }
    }

    /**
     * Explicit bidirectional non-destructive cloud sync for Network Devices:
     * 1) Pulls remote snapshot from `users/{uid}/network_devices/devices_data` and smart-merges locally.
     * 2) Pushes unified lossless device registry back to Firestore.
     */
    suspend fun syncDevicesToCloudNow(): Result<String> = withContext(Dispatchers.IO) {
        val uid = resolveOwnerUidForAutoSync()
            ?: return@withContext Result.failure(
                IllegalStateException("يرجى تسجيل الدخول بحساب مالك الشبكة لتفعيل المزامنة السحابية.")
            )
        _cloudSyncState.value = DeviceCloudSyncState(
            statusLabel = "جاري المزامنة السحابية...",
            isSyncing = true,
            isCloudSynced = false
        )
        runCatching {
            val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
            val docRef = db.document("users/$uid/network_devices/devices_data")
            val remoteSnap = docRef.get().await()
            @Suppress("UNCHECKED_CAST")
            val remoteList = remoteSnap.get("devices") as? List<Map<String, Any?>> ?: emptyList()
            val remoteDevices = remoteList.mapNotNull { m ->
                val ip = m["ipAddress"]?.toString()?.trim().orEmpty()
                if (!IpConflictGuard.isValidIpv4(ip)) return@mapNotNull null
                val typeStr = m["deviceType"]?.toString() ?: DeviceType.ACCESS_POINT.name
                val statusStr = m["status"]?.toString() ?: DeviceStatus.UNCHECKED.name
                val vendorStr = m["vendor"]?.toString() ?: DeviceVendorProtocol.MIKROTIK_ROUTEROS.name
                val parsedVendor = runCatching { DeviceVendorProtocol.valueOf(vendorStr) }
                    .getOrDefault(DeviceVendorProtocol.MIKROTIK_ROUTEROS)
                NetworkDevice(
                    id = m["id"]?.toString()?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                    name = m["name"]?.toString()?.takeIf { it.isNotBlank() } ?: ip,
                    ipAddress = ip,
                    deviceType = runCatching { DeviceType.valueOf(typeStr) }.getOrDefault(DeviceType.ACCESS_POINT),
                    vendor = parsedVendor,
                    macAddress = m["macAddress"]?.toString().orEmpty(),
                    towerLocation = m["towerLocation"]?.toString()?.takeIf { it.isNotBlank() } ?: "البرج الرئيسي",
                    interfaceName = m["interfaceName"]?.toString()?.takeIf { it.isNotBlank() } ?: "bridge-LAN",
                    frequency = m["frequency"]?.toString()?.takeIf { it.isNotBlank() } ?: "5500 MHz",
                    channelWidth = m["channelWidth"]?.toString()?.takeIf { it.isNotBlank() } ?: "20/40 MHz",
                    status = runCatching { DeviceStatus.valueOf(statusStr) }.getOrDefault(DeviceStatus.UNCHECKED),
                    notes = m["notes"]?.toString().orEmpty(),
                    model = m["model"]?.toString()?.takeIf { it.isNotBlank() } ?: "MikroTik RouterBOARD",
                    managementPort = (m["managementPort"] as? Number)?.toInt() ?: parsedVendor.defaultPort,
                    webManagementPort = (m["webManagementPort"] as? Number)?.toInt() ?: 80,
                    subnet = m["subnet"]?.toString()?.takeIf { it.isNotBlank() } ?: "10.10.1.0/24",
                    source = m["source"]?.toString()?.takeIf { it.isNotBlank() } ?: "مزامنة سحابية",
                    credentials = m["credentials"]?.toString()?.takeIf { it.isNotBlank() } ?: "admin"
                )
            }
            val mergeReport = if (remoteDevices.isNotEmpty()) {
                mergeDevicesFromCloud(remoteDevices)
            } else {
                DeviceMergeResult(mergedDevices = _devices.value)
            }
            val payload = serializeDevicesForFirestore(_devices.value)
            docRef.set(payload, com.google.firebase.firestore.SetOptions.merge()).await()
            val summary = buildString {
                append("تمت المزامنة السحابية (${_devices.value.size} جهاز)")
                if (mergeReport.addedCount > 0 || mergeReport.enrichedCount > 0) {
                    append(" • ")
                    append(mergeReport.toArabicSummary())
                }
            }
            _cloudSyncState.value = DeviceCloudSyncState(
                statusLabel = "متزامن سحابياً",
                isSyncing = false,
                isCloudSynced = true
            )
            summary
        }.onFailure { err ->
            _cloudSyncState.value = DeviceCloudSyncState(
                statusLabel = "تعذرت المزامنة",
                isSyncing = false,
                isCloudSynced = false,
                lastError = err.localizedMessage
            )
        }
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

    /**
     * Executes multi-source Deep Discovery (Neighbors + ARP + DHCP Leases + Hotspot IP-Bindings +
     * Router IPs + Hotspot Active exclusion) in a single authenticated router session,
     * also updating Neighbors and ARP StateFlows cleanly.
     */
    suspend fun refreshDeepDiscovery(
        extraPingResponsiveIps: Set<String> = emptySet()
    ): Result<DeepDiscoverySnapshot> = withContext(Dispatchers.IO) {
        val profile = resolveActiveRouterProfile()
        if (profile == null || profile.host.isBlank()) {
            _isRouterReachable.value = false
            return@withContext Result.failure(
                IllegalStateException("لا يوجد ملف راوتر متصل. يرجى إعداد الراوتر في بوابة الراوترات.")
            )
        }
        _activeRouterHost.value = profile.host
        val client = createApiClient(profile)
        val bundleRes = client.fetchDeepDiscoveryBundle()
        bundleRes.map { rawBundle ->
            val bundle = if (extraPingResponsiveIps.isNotEmpty()) {
                rawBundle.copy(pingResponsiveIps = extraPingResponsiveIps)
            } else {
                rawBundle
            }
            _neighbors.value = client.parseNeighborRows(bundle.neighborRows)
            _arpDiscoveredDevices.value = client.parseArpRows(bundle.arpRows)
            val snapshot = DeepDeviceDiscoveryEngine.correlate(
                bundle = bundle,
                registeredDevices = _devices.value,
                configuredSubnets = _subnets.value,
                approvedSubnet = _config.value.approvedSubnet
            )
            _deepDiscoverySnapshot.value = snapshot
            _isRouterReachable.value = true
            _lastSyncTimeText.value = currentArabicTimestamp()
            snapshot
        }.onFailure {
            _isRouterReachable.value = false
        }
    }

    /**
     * Runs an optional, user-triggered, router-CPU-guarded Ping sweep over a management subnet (<= 254 IPs)
     * to wake up silent static-IP Access Points behind non-WDS NanoStation links, then immediately
     * refreshes Deep Discovery so newly populated ARP entries appear with full metadata.
     */
    suspend fun runManagementSubnetPingSweep(cidr: String): Result<DeepDiscoverySnapshot> = withContext(Dispatchers.IO) {
        val profile = resolveActiveRouterProfile()
        if (profile == null || profile.host.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("لا يوجد ملف راوتر متصل. يرجى إعداد الراوتر أولاً.")
            )
        }
        val selfIps = _deepDiscoverySnapshot.value?.routerSelfIps.orEmpty()
        val hostTargets = IpConflictGuard.enumerateCidrHosts(
            subnetCidr = cidr,
            maxHosts = 254,
            excludeIps = selfIps
        )
        if (hostTargets.isEmpty()) {
            return@withContext Result.failure(
                IllegalArgumentException("صيغة رنج الإدارة غير صالحة (مثال: 10.0.0.0/24).")
            )
        }
        pingSweepJob?.cancel()
        val deferred = kotlinx.coroutines.CompletableDeferred<Result<DeepDiscoverySnapshot>>()
        pingSweepJob = repoScope.launch {
            try {
                _pingSweepProgress.value = 0 to hostTargets.size
                val sweepRes = createApiClient(profile).pingSubnetSweepFromRouter(
                    targetIps = hostTargets,
                    onProgress = { done, total ->
                        _pingSweepProgress.value = done to total
                    }
                )
                sweepRes.fold(
                    onSuccess = { responsiveIps ->
                        val refreshed = refreshDeepDiscovery(extraPingResponsiveIps = responsiveIps)
                        deferred.complete(refreshed)
                    },
                    onFailure = { err ->
                        deferred.complete(Result.failure(err))
                    }
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                deferred.complete(Result.failure(IllegalStateException("تم إيقاف مسح الرنج بناءً على طلبك.")))
                throw e
            } finally {
                _pingSweepProgress.value = null
            }
        }
        deferred.await()
    }

    fun cancelPingSweep() {
        pingSweepJob?.cancel()
        pingSweepJob = null
        _pingSweepProgress.value = null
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
