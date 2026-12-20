package com.example.data.network

import android.content.Context
import android.util.Log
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID

@Keep
data class NetworkConfig(
    val networkName: String = "",
    val ownerName: String = "",
    val location: String = "",
    val welcomeMessage: String = "",
    val supportPhone: String = "",
    val supportWhatsapp: String = "",
    val mainRouterModel: String = "",
    val routerOsVersion: String = "",
    val hotspotDomain: String = "",
    val hotspotServerName: String = "",
    val adminPort: Int = 8728,
    val primaryDns: String = "8.8.8.8",
    val secondaryDns: String = "1.1.1.1",
    val approvedSubnet: String = "",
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

    /**
     * Finite RAM usage ratio strictly in [0f, 1f], safe for Compose ProgressBarRangeInfo.
     * Prevents IllegalArgumentException ("current must not be NaN") when disconnected or missing RAM data.
     */
    val memoryUsageRatio: Float
        get() {
            if (!memoryUsedMb.isFinite() || !memoryTotalMb.isFinite() || memoryTotalMb <= 0f) {
                return 0f
            }
            val ratio = memoryUsedMb / memoryTotalMb
            return when {
                !ratio.isFinite() -> 0f
                ratio < 0f -> 0f
                ratio > 1f -> 1f
                else -> ratio
            }
        }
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
    val towerLocation: String = "",
    val frequency: String = "",
    val channelWidth: String = "",
    val status: DeviceStatus = DeviceStatus.UNCHECKED,
    val notes: String = "",
    val model: String = "",
    val managementPort: Int = 8728,
    val subnet: String = "",
    val credentials: String = "",
    val password: String = "",
    val pingLatencyMs: Double? = null,
    val lastCheckedTime: String = "لم يُفحص بعد",
    val webManagementPort: Int = 80,
    val isArpDiscovered: Boolean = false,
    val interfaceName: String = "",
    val uplinkPort: String = "",
    val wirelessInterface: String = "",
    val source: String = "يدوي",
    val arpStatusText: String = "",
    val updatedAtEpochMs: Long = 0L,
    val userEditedFields: Set<String> = emptySet(),
    val deletedAtEpochMs: Long = 0L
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
            lastCheckedTime = "لم يُفحص بعد",
            updatedAtEpochMs = System.currentTimeMillis(),
            deletedAtEpochMs = 0L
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

class NetworkRepository(context: Context) : com.example.data.local.dao.DeviceDao {

    private val appContext: Context = context.applicationContext ?: context
    private val configFile = File(appContext.filesDir, "network_config.json")
    private val devicesFile = File(appContext.filesDir, "network_devices.json")
    private val subnetsFile = File(appContext.filesDir, "network_subnets.json")
    private val networkPrefs = appContext.getSharedPreferences("sammikrotik_network_prefs", Context.MODE_PRIVATE)
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val deviceWriteLock = Any()
    private val cloudSyncMutex = Mutex()
    private var autoSyncJob: Job? = null
    private var pingSweepJob: Job? = null
    private var realtimeSyncListener: com.google.firebase.firestore.ListenerRegistration? = null
    private var realtimeSyncUid: String? = null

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

    private val _cloudSyncState = MutableStateFlow(buildInitialCloudSyncState())
    val cloudSyncState: StateFlow<DeviceCloudSyncState> = _cloudSyncState.asStateFlow()

    private val _activeRouterHost = MutableStateFlow(resolveActiveRouterProfile()?.host.orEmpty())
    val activeRouterHost: StateFlow<String> = _activeRouterHost.asStateFlow()

    init {
        if (hasPendingCloudSync()) {
            repoScope.launch {
                delay(1_200L)
                if (hasPendingCloudSync() && resolveOwnerUidForAutoSync() != null) {
                    syncDevicesToCloudNow()
                }
            }
        }
    }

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
                    networkName = json.optString("networkName", ""),
                    ownerName = json.optString("ownerName", ""),
                    location = json.optString("location", ""),
                    welcomeMessage = json.optString("welcomeMessage", ""),
                    supportPhone = json.optString("supportPhone", ""),
                    supportWhatsapp = json.optString("supportWhatsapp", ""),
                    mainRouterModel = json.optString("mainRouterModel", ""),
                    routerOsVersion = json.optString("routerOsVersion", ""),
                    hotspotDomain = json.optString("hotspotDomain", ""),
                    hotspotServerName = json.optString("hotspotServerName", ""),
                    adminPort = json.optInt("adminPort", 8728),
                    primaryDns = json.optString("primaryDns", "8.8.8.8"),
                    secondaryDns = json.optString("secondaryDns", "1.1.1.1"),
                    approvedSubnet = json.optString("approvedSubnet", ""),
                    baseCurrency = baseCurrency,
                    rateZone = zone,
                    defaultUsdRateMicros = usdMicros,
                    defaultSarRateMicros = sarMicros,
                    updatedAt = updatedAt
                )
            } else if (networkPrefs.contains("network_name") || networkPrefs.contains("networkName")) {
                val name = networkPrefs.getString("network_name", null) ?: networkPrefs.getString("networkName", "") ?: ""
                val zoneStr = networkPrefs.getString("rate_zone", null) ?: networkPrefs.getString("rateZone", RateZone.SANAA.name) ?: RateZone.SANAA.name
                val zone = runCatching { RateZone.valueOf(zoneStr) }.getOrDefault(RateZone.SANAA)
                val currStr = networkPrefs.getString("base_currency", null) ?: networkPrefs.getString("baseCurrency", com.example.core.model.CurrencyCode.YER.name) ?: com.example.core.model.CurrencyCode.YER.name
                val curr = runCatching { com.example.core.model.CurrencyCode.valueOf(currStr) }.getOrDefault(com.example.core.model.CurrencyCode.YER)
                NetworkConfig(
                    networkName = name,
                    ownerName = networkPrefs.getString("owner_name", null) ?: networkPrefs.getString("ownerName", "") ?: "",
                    location = networkPrefs.getString("location", "") ?: "",
                    welcomeMessage = networkPrefs.getString("welcome_message", null) ?: networkPrefs.getString("welcomeMessage", "") ?: "",
                    supportPhone = networkPrefs.getString("support_phone", null) ?: networkPrefs.getString("supportPhone", "") ?: "",
                    supportWhatsapp = networkPrefs.getString("support_whatsapp", null) ?: networkPrefs.getString("supportWhatsapp", "") ?: "",
                    mainRouterModel = networkPrefs.getString("main_router_model", null) ?: networkPrefs.getString("mainRouterModel", "") ?: "",
                    routerOsVersion = networkPrefs.getString("router_os_version", null) ?: networkPrefs.getString("routerOsVersion", "") ?: "",
                    hotspotDomain = networkPrefs.getString("hotspot_domain", null) ?: networkPrefs.getString("hotspotDomain", "") ?: "",
                    hotspotServerName = networkPrefs.getString("hotspot_server_name", null) ?: networkPrefs.getString("hotspotServerName", "") ?: "",
                    adminPort = networkPrefs.getInt("admin_port", networkPrefs.getInt("adminPort", 8728)),
                    primaryDns = networkPrefs.getString("primary_dns", null) ?: networkPrefs.getString("primaryDns", "8.8.8.8") ?: "8.8.8.8",
                    secondaryDns = networkPrefs.getString("secondary_dns", null) ?: networkPrefs.getString("secondaryDns", "1.1.1.1") ?: "1.1.1.1",
                    approvedSubnet = networkPrefs.getString("approved_subnet", null) ?: networkPrefs.getString("approvedSubnet", "") ?: "",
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
        com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "network_config")
    }

    suspend fun restoreNetworkProfile(profile: com.example.util.NetworkProfileBackupDto) = withContext(Dispatchers.IO) {
        val newConfig = profile.toNetworkConfig()
        saveConfig(newConfig)
    }

    private fun JSONObject.safeOptString(key: String, default: String = ""): String {
        return if (isNull(key)) default else optString(key, default)
    }

    private fun backupCorruptDevicesFile(reason: String): File? {
        return runCatching {
            val backupSource = when {
                devicesFile.exists() -> devicesFile
                else -> File(devicesFile.parentFile, "${devicesFile.name}.bak").takeIf { it.exists() }
            } ?: return@runCatching null
            val corruptCopy = File(
                devicesFile.parentFile,
                "${devicesFile.name}.corrupt-${System.currentTimeMillis()}"
            )
            backupSource.copyTo(corruptCopy, overwrite = true)
            Log.w(TAG, "Backed up corrupt devices file ($reason) to ${corruptCopy.name}")
            corruptCopy
        }.getOrNull()
    }

    internal fun reloadDevicesFromDiskForTest(): List<NetworkDevice> {
        val loaded = loadDevices()
        synchronized(deviceWriteLock) {
            _devices.value = loaded
        }
        return loaded
    }

    private fun loadDevices(): List<NetworkDevice> {
        val atomic = AtomicFile(devicesFile)
        val backupFile = File(devicesFile.parentFile, "${devicesFile.name}.bak")
        if (!devicesFile.exists() && !backupFile.exists()) {
            return emptyList()
        }
        val array = try {
            val rawText = String(atomic.readFully(), StandardCharsets.UTF_8)
            JSONArray(rawText)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse devices JSON root array: ${e.message}")
            backupCorruptDevicesFile("root_parse_error")
            return emptyList()
        }

        val list = mutableListOf<NetworkDevice>()
        var needsMigration = false
        var corruptEntryCount = 0
        for (i in 0 until array.length()) {
            runCatching {
                val obj = array.getJSONObject(i)
                val rawName = obj.safeOptString("name", "").trim()
                val rawIp = obj.safeOptString("ipAddress", "").trim()
                val rawMac = obj.safeOptString("macAddress", "").trim()
                if (rawName.isBlank() && rawIp.isBlank() && rawMac.isBlank()) {
                    throw IllegalArgumentException("Missing required device identifiers at index=$i")
                }
                val rawCreds = obj.safeOptString("credentials", "")
                if (rawCreds.isNotBlank() && !com.example.util.RouterCredentialsCryptoHelper.isEncrypted(rawCreds)) {
                    needsMigration = true
                }
                val decryptedCreds = if (rawCreds.isNotBlank()) {
                    com.example.util.RouterCredentialsCryptoHelper.decrypt(rawCreds)
                } else ""
                val rawPassword = obj.safeOptString("password", "")
                if (rawPassword.isNotBlank() && !com.example.util.RouterCredentialsCryptoHelper.isEncrypted(rawPassword)) {
                    needsMigration = true
                }
                val decryptedPassword = if (rawPassword.isNotBlank()) {
                    com.example.util.RouterCredentialsCryptoHelper.decrypt(rawPassword)
                } else ""
                val parsedVendor = runCatching {
                    DeviceVendorProtocol.valueOf(
                        obj.safeOptString("vendor", DeviceVendorProtocol.MIKROTIK_ROUTEROS.name)
                    )
                }.getOrDefault(DeviceVendorProtocol.MIKROTIK_ROUTEROS)
                val parsedId = obj.safeOptString("id", "").trim().ifBlank { UUID.randomUUID().toString() }
                val resolvedName = rawName.ifBlank { rawIp.ifBlank { rawMac.ifBlank { parsedId } } }
                val parsedLatency = if (obj.has("pingLatencyMs") && !obj.isNull("pingLatencyMs")) {
                    obj.optDouble("pingLatencyMs").takeIf { !it.isNaN() && !it.isInfinite() }
                } else {
                    null
                }
                val rawInterfaceName = obj.safeOptString("interfaceName", "")
                val rawUplinkPort = obj.safeOptString("uplinkPort", "")
                val rawWirelessInterface = obj.safeOptString("wirelessInterface", "")
                val (migratedUplink, migratedWireless) = com.example.domain.wifi.WirelessInterfaceSanitizer
                    .migrateLegacyInterfaceName(
                        interfaceName = rawInterfaceName,
                        uplinkPort = rawUplinkPort,
                        wirelessInterface = rawWirelessInterface
                    )
                if (rawInterfaceName.isNotBlank() && rawUplinkPort.isBlank() && rawWirelessInterface.isBlank()) {
                    needsMigration = true
                }
                NetworkDevice(
                    id = parsedId,
                    name = resolvedName,
                    ipAddress = rawIp,
                    deviceType = runCatching {
                        DeviceType.valueOf(obj.safeOptString("deviceType", DeviceType.ACCESS_POINT.name))
                    }.getOrDefault(DeviceType.ACCESS_POINT),
                    vendor = parsedVendor,
                    macAddress = rawMac,
                    towerLocation = obj.safeOptString("towerLocation", ""),
                    frequency = obj.safeOptString("frequency", ""),
                    channelWidth = obj.safeOptString("channelWidth", ""),
                    status = runCatching {
                        DeviceStatus.valueOf(obj.safeOptString("status", DeviceStatus.UNCHECKED.name))
                    }.getOrDefault(DeviceStatus.UNCHECKED),
                    notes = obj.safeOptString("notes", ""),
                    model = obj.safeOptString("model", ""),
                    managementPort = obj.optInt("managementPort", parsedVendor.defaultPort),
                    subnet = obj.safeOptString("subnet", ""),
                    credentials = decryptedCreds,
                    password = decryptedPassword,
                    pingLatencyMs = parsedLatency,
                    lastCheckedTime = obj.safeOptString("lastCheckedTime", "لم يُفحص بعد"),
                    webManagementPort = obj.optInt("webManagementPort", 80),
                    isArpDiscovered = obj.optBoolean("isArpDiscovered", false),
                    interfaceName = migratedUplink.ifBlank { migratedWireless },
                    uplinkPort = migratedUplink,
                    wirelessInterface = migratedWireless,
                    source = obj.safeOptString("source", "يدوي"),
                    arpStatusText = obj.safeOptString("arpStatusText", ""),
                    updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L).coerceAtLeast(0L),
                    userEditedFields = parseUserEditedFieldsJson(obj.optJSONArray("userEditedFields")),
                    deletedAtEpochMs = obj.optLong("deletedAtEpochMs", 0L).coerceAtLeast(0L)
                )
            }.onSuccess { device ->
                list.add(device)
            }.onFailure { err ->
                corruptEntryCount++
                Log.w(TAG, "Skipping corrupt device entry at index=$i: ${err.message}")
            }
        }
        if (corruptEntryCount > 0) {
            backupCorruptDevicesFile("skipped_${corruptEntryCount}_entries")
        }
        if (list.isNotEmpty() && needsMigration) {
            runCatching { saveDevicesInternal(list) }
        }
        return list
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
        val result = synchronized(deviceWriteLock) {
            val current = _devices.value.toMutableList()
            val incomingMac = com.example.domain.network.DeviceIdentityResolver.normalizeMacCompact(device.macAddress)
            var index = current.indexOfFirst { it.id == device.id }
            if (index < 0 && incomingMac.isNotBlank()) {
                index = current.indexOfFirst {
                    com.example.domain.network.DeviceIdentityResolver.normalizeMacCompact(it.macAddress) == incomingMac
                }
            }

            // Freemium limit enforcement: Maximum 3 devices for Free tier
            if (index < 0) {
                val lm = runCatching { com.example.util.LicenseManager.getInstance(appContext) }.getOrNull()
                if (lm != null && !lm.canCreateDevice(current.size)) {
                    return@synchronized DeviceSaveResult.LimitReached
                }
            }

            val targetId = if (index >= 0) current[index].id else device.id
            val conflict = current.firstOrNull {
                it.id != targetId && it.ipAddress.trim().equals(device.ipAddress.trim(), ignoreCase = true)
            }
            if (conflict != null && device.ipAddress.trim().isNotBlank()) {
                return@synchronized DeviceSaveResult.IpConflict(conflict)
            }

            val previous = if (index >= 0) current[index] else null
            val previousStableKey = previous?.let { com.example.domain.network.DeviceIdentityResolver.stableCloudKey(it) }
            val computedEditedFields = com.example.domain.network.DeviceIdentityResolver.computeUserEditedFields(
                previous = previous,
                edited = device
            )
            val stamped = device.copy(
                id = targetId,
                ipAddress = device.ipAddress.trim(),
                updatedAtEpochMs = maxOf(device.updatedAtEpochMs, System.currentTimeMillis()),
                userEditedFields = computedEditedFields,
                deletedAtEpochMs = 0L
            )
            val stableKey = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(stamped)
            if (index >= 0) {
                current[index] = stamped
            } else {
                current.add(0, stamped)
            }
            clearDeletedTombstoneLocked(stamped.id)
            clearDeletedTombstoneLocked(stableKey)
            markDeviceKeyDirtyLocked(stableKey)
            if (!previousStableKey.isNullOrBlank() && previousStableKey != stableKey) {
                // Device acquired a MAC (stableKey changed from id -> mac): tombstone old doc key so it won't duplicate
                recordDeletedTombstoneLocked(previousStableKey, stamped.updatedAtEpochMs)
                markDeviceKeyDirtyLocked(previousStableKey)
            }
            saveDevicesInternal(current)
            _devices.value = current
            refreshDiscoveryRegistrationFlags(current)
            setPendingCloudSyncLocked(true)
            _cloudSyncState.value = DeviceCloudSyncState(
                statusLabel = "بانتظار المزامنة...",
                isSyncing = false,
                isCloudSynced = false
            )
            DeviceSaveResult.Success(stamped)
        }
        if (result is DeviceSaveResult.Success) {
            scheduleAutoCloudSync()
            com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "network_devices")
        }
        result
    }

    override suspend fun deleteDevice(deviceId: String) = withContext(Dispatchers.IO) {
        synchronized(deviceWriteLock) {
            val now = System.currentTimeMillis()
            val deletedDevice = _devices.value.firstOrNull { it.id == deviceId }
            val current = _devices.value.filter { it.id != deviceId }
            recordDeletedTombstoneLocked(deviceId, now)
            markDeviceKeyDirtyLocked(com.example.domain.network.DeviceIdentityResolver.sanitizeDocumentKey(deviceId))
            if (deletedDevice != null) {
                val stableKey = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(deletedDevice)
                recordDeletedTombstoneLocked(stableKey, now)
                markDeviceKeyDirtyLocked(stableKey)
            }
            saveDevicesInternal(current)
            _devices.value = current
            refreshDiscoveryRegistrationFlags(current)
            setPendingCloudSyncLocked(true)
            _cloudSyncState.value = DeviceCloudSyncState(
                statusLabel = "بانتظار المزامنة...",
                isSyncing = false,
                isCloudSynced = false
            )
        }
        scheduleAutoCloudSync()
        com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "network_devices")
    }

    override suspend fun insertAll(devices: List<NetworkDevice>) = withContext(Dispatchers.IO) {
        synchronized(deviceWriteLock) {
            val previous = _devices.value
            val tombstones = loadDeletedTombstonesLocked()
            val updatedList = if (previous.isEmpty()) {
                devices.filterNot { d ->
                    val stableKey = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(d)
                    val ts = maxOf(tombstones[d.id.trim()] ?: 0L, tombstones[stableKey] ?: 0L, d.deletedAtEpochMs)
                    ts > 0L && d.updatedAtEpochMs <= ts
                }
            } else {
                DeviceBackupMerger.smartMerge(
                    existing = previous,
                    incoming = devices,
                    replaceExisting = false,
                    deletedTombstones = tombstones
                ).mergedDevices
            }
            saveDevicesInternal(updatedList)
            _devices.value = updatedList
            refreshDiscoveryRegistrationFlags(updatedList)
            if (updatedList != previous) {
                val prevByKey = previous.associateBy { com.example.domain.network.DeviceIdentityResolver.stableCloudKey(it) }
                updatedList.forEach { d ->
                    val k = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(d)
                    if (prevByKey[k] != d) markDeviceKeyDirtyLocked(k)
                }
                setPendingCloudSyncLocked(true)
                _cloudSyncState.value = DeviceCloudSyncState(
                    statusLabel = "بانتظار المزامنة...",
                    isSyncing = false,
                    isCloudSynced = false
                )
            }
        }
    }

    override suspend fun deleteAllDevices() = withContext(Dispatchers.IO) {
        synchronized(deviceWriteLock) {
            val now = System.currentTimeMillis()
            _devices.value.forEach { d ->
                val stableKey = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(d)
                recordDeletedTombstoneLocked(d.id, now)
                recordDeletedTombstoneLocked(stableKey, now)
                markDeviceKeyDirtyLocked(stableKey)
            }
            saveDevicesInternal(emptyList())
            _devices.value = emptyList()
            refreshDiscoveryRegistrationFlags(emptyList())
            setPendingCloudSyncLocked(true)
        }
        scheduleAutoCloudSync()
    }

    suspend fun overwriteAllDevices(
        devices: List<NetworkDevice>,
        stampMissingTimestamp: Boolean = false
    ) = withContext(Dispatchers.IO) {
        synchronized(deviceWriteLock) {
            val previous = _devices.value
            saveDeletedTombstonesLocked(emptyMap())
            val now = System.currentTimeMillis()
            val prepared = if (stampMissingTimestamp) {
                devices.map { d -> if (d.updatedAtEpochMs > 0L) d else d.copy(updatedAtEpochMs = now) }
            } else {
                devices
            }
            saveDevicesInternal(prepared)
            _devices.value = prepared
            refreshDiscoveryRegistrationFlags(prepared)
            if (prepared != previous) {
                prepared.forEach { d ->
                    markDeviceKeyDirtyLocked(com.example.domain.network.DeviceIdentityResolver.stableCloudKey(d))
                }
                setPendingCloudSyncLocked(true)
                _cloudSyncState.value = DeviceCloudSyncState(
                    statusLabel = "بانتظار المزامنة...",
                    isSyncing = false,
                    isCloudSynced = false
                )
            }
        }
    }

    suspend fun mergeDevicesFromCloud(
        remoteDevices: List<NetworkDevice>,
        remoteDeletedTombstones: Map<String, Long> = emptyMap()
    ): DeviceMergeResult = withContext(Dispatchers.IO) {
        synchronized(deviceWriteLock) {
            val combinedTombstones = mergeDeletedTombstonesLocked(remoteDeletedTombstones)
            val mergeResult = DeviceBackupMerger.smartMerge(
                existing = _devices.value,
                incoming = remoteDevices,
                replaceExisting = false,
                deletedTombstones = combinedTombstones
            )
            // Restore paths NEVER truncate existing cloud/backup devices by subscription tier;
            // Free-tier limits apply strictly when creating new devices in addOrUpdateDevice().
            val finalDevices = mergeResult.mergedDevices
            saveDevicesInternal(finalDevices)
            _devices.value = finalDevices
            refreshDiscoveryRegistrationFlags(finalDevices)
            mergeResult.copy(mergedDevices = finalDevices)
        }
    }

    suspend fun importDevicesFromJsonWithReport(
        jsonString: String,
        replaceExisting: Boolean = false
    ): DeviceMergeResult = withContext(Dispatchers.IO) {
        val parsed = DeviceBackupMerger.parseBackupJson(jsonString)

        if (!parsed.networkName.isNullOrBlank() && _config.value.networkName.isBlank()) {
            saveConfig(_config.value.copy(networkName = parsed.networkName))
        }

        val mergeResult = synchronized(deviceWriteLock) {
            val result = DeviceBackupMerger.smartMerge(
                existing = _devices.value,
                incoming = parsed.devices,
                replaceExisting = replaceExisting,
                invalidCount = parsed.invalidCount,
                duplicateInFileCount = parsed.duplicateInFileCount,
                networkName = parsed.networkName,
                deletedTombstones = if (replaceExisting) emptyMap() else loadDeletedTombstonesLocked()
            )
            val now = System.currentTimeMillis()
            // Restore/import paths NEVER truncate devices by Free-tier limit.
            val finalDevices = result.mergedDevices.map { d ->
                if (d.updatedAtEpochMs > 0L) d else d.copy(updatedAtEpochMs = now)
            }
            finalDevices.forEach { d ->
                val stableKey = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(d)
                clearDeletedTombstoneLocked(d.id)
                clearDeletedTombstoneLocked(stableKey)
            }
            saveDevicesInternal(finalDevices)
            _devices.value = finalDevices
            refreshDiscoveryRegistrationFlags(finalDevices)
            if (result.totalChangedCount > 0 || replaceExisting) {
                finalDevices.forEach { d ->
                    markDeviceKeyDirtyLocked(com.example.domain.network.DeviceIdentityResolver.stableCloudKey(d))
                }
                setPendingCloudSyncLocked(true)
            }
            result.copy(mergedDevices = finalDevices)
        }

        if (mergeResult.totalChangedCount > 0 || replaceExisting) {
            scheduleAutoCloudSync()
            com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "network_devices")
        }
        mergeResult
    }

    suspend fun importDevicesFromJson(jsonString: String, replaceExisting: Boolean = false): Int {
        return importDevicesFromJsonWithReport(jsonString, replaceExisting).mergedDevices.size
    }

    fun exportDevicesToJson(): String {
        return com.example.util.DataJsonHelper.exportDevicesToJson(_devices.value, _config.value.networkName)
    }

    private fun refreshDiscoveryRegistrationFlags(currentDevices: List<NetworkDevice>) {
        val snap = _deepDiscoverySnapshot.value ?: return
        val regByMac = currentDevices
            .mapNotNull { d ->
                val k = com.example.domain.network.DeviceIdentityResolver.normalizeMacCompact(d.macAddress)
                if (k.isNotBlank()) k to d else null
            }
            .toMap()
        val regByIp = currentDevices.filter { it.ipAddress.isNotBlank() }.associateBy { it.ipAddress.trim() }
        val updatedCandidates = snap.candidates.map { c ->
            val macKey = com.example.domain.network.DeviceIdentityResolver.normalizeMacCompact(c.macAddress)
            val reg = (if (macKey.isNotBlank()) regByMac[macKey] else null) ?: regByIp[c.ipAddress.trim()]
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
                put("interfaceName", d.uplinkPort.ifBlank { d.interfaceName })
                put("uplinkPort", d.uplinkPort)
                put("wirelessInterface", d.wirelessInterface)
                put("source", d.source)
                if (d.arpStatusText.isNotBlank()) put("arpStatusText", d.arpStatusText)
                if (d.updatedAtEpochMs > 0L) put("updatedAtEpochMs", d.updatedAtEpochMs)
                if (d.userEditedFields.isNotEmpty()) {
                    put("userEditedFields", JSONArray(d.userEditedFields.toList()))
                }
                if (d.deletedAtEpochMs > 0L) put("deletedAtEpochMs", d.deletedAtEpochMs)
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

    private fun buildInitialCloudSyncState(): DeviceCloudSyncState {
        return when {
            hasPendingCloudSync() -> DeviceCloudSyncState(
                statusLabel = "بانتظار المزامنة...",
                isSyncing = false,
                isCloudSynced = false
            )
            networkPrefs.getBoolean(KEY_LAST_CLOUD_SYNC_OK, false) -> DeviceCloudSyncState(
                statusLabel = "متزامن سحابياً",
                isSyncing = false,
                isCloudSynced = true
            )
            else -> DeviceCloudSyncState()
        }
    }

    fun hasPendingCloudSync(): Boolean =
        networkPrefs.getBoolean(KEY_PENDING_CLOUD_SYNC, false) || getDirtyDeviceKeys().isNotEmpty()

    private fun setPendingCloudSyncLocked(pending: Boolean) {
        networkPrefs.edit().putBoolean(KEY_PENDING_CLOUD_SYNC, pending).commit()
    }

    fun isInitialPullCompletedFor(uid: String): Boolean {
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) return false
        return networkPrefs.getString(KEY_INITIAL_PULL_UID, null) == cleanUid
    }

    internal fun markInitialPullCompletedLocked(uid: String) {
        val cleanUid = uid.trim()
        if (cleanUid.isNotBlank()) {
            networkPrefs.edit().putString(KEY_INITIAL_PULL_UID, cleanUid).commit()
        }
    }

    fun getDirtyDeviceKeys(): Set<String> = synchronized(deviceWriteLock) {
        loadDirtyDeviceKeysLocked()
    }

    private fun loadDirtyDeviceKeysLocked(): MutableSet<String> {
        val raw = networkPrefs.getString(KEY_DIRTY_DEVICE_KEYS, null).orEmpty()
        if (raw.isBlank()) return LinkedHashSet()
        val set = LinkedHashSet<String>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val k = arr.optString(i, "").trim()
                if (k.isNotBlank()) set.add(k)
            }
        }
        return set
    }

    private fun saveDirtyDeviceKeysLocked(keys: Set<String>) {
        val arr = JSONArray()
        keys.forEach { k -> if (k.isNotBlank()) arr.put(k) }
        networkPrefs.edit().putString(KEY_DIRTY_DEVICE_KEYS, arr.toString()).commit()
    }

    private fun markDeviceKeyDirtyLocked(key: String) {
        val clean = key.trim()
        if (clean.isBlank()) return
        val current = loadDirtyDeviceKeysLocked()
        if (current.add(clean)) {
            saveDirtyDeviceKeysLocked(current)
        }
    }

    private fun clearDirtyDeviceKeysLocked() {
        networkPrefs.edit().remove(KEY_DIRTY_DEVICE_KEYS).commit()
    }

    fun getDeletedTombstones(): Map<String, Long> = synchronized(deviceWriteLock) {
        loadDeletedTombstonesLocked()
    }

    private fun loadDeletedTombstonesLocked(): MutableMap<String, Long> {
        val raw = networkPrefs.getString(KEY_DELETED_TOMBSTONES, null).orEmpty()
        if (raw.isBlank()) return LinkedHashMap()
        val now = System.currentTimeMillis()
        val cutoff = now - TOMBSTONE_RETENTION_MS
        val map = LinkedHashMap<String, Long>()
        runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val id = keys.next().trim()
                val ts = obj.optLong(id, 0L)
                if (id.isNotBlank() && ts > cutoff) {
                    map[id] = ts
                }
            }
        }
        return map
    }

    private fun saveDeletedTombstonesLocked(tombstones: Map<String, Long>) {
        val obj = JSONObject()
        val cutoff = System.currentTimeMillis() - TOMBSTONE_RETENTION_MS
        tombstones.forEach { (id, ts) ->
            if (id.isNotBlank() && ts > cutoff) {
                obj.put(id, ts)
            }
        }
        networkPrefs.edit().putString(KEY_DELETED_TOMBSTONES, obj.toString()).commit()
    }

    private fun recordDeletedTombstoneLocked(deviceId: String, deletedAtMs: Long) {
        val cleanId = deviceId.trim()
        if (cleanId.isBlank()) return
        val current = loadDeletedTombstonesLocked()
        current[cleanId] = maxOf(current[cleanId] ?: 0L, deletedAtMs)
        saveDeletedTombstonesLocked(current)
    }

    private fun clearDeletedTombstoneLocked(deviceId: String) {
        val cleanId = deviceId.trim()
        if (cleanId.isBlank()) return
        val current = loadDeletedTombstonesLocked()
        if (current.remove(cleanId) != null) {
            saveDeletedTombstonesLocked(current)
        }
    }

    private fun mergeDeletedTombstonesLocked(remote: Map<String, Long>): Map<String, Long> {
        val combined = loadDeletedTombstonesLocked()
        var changed = false
        remote.forEach { (rawId, ts) ->
            val cleanId = rawId.trim()
            if (cleanId.isNotBlank() && ts > 0L) {
                val existing = combined[cleanId] ?: 0L
                if (ts > existing) {
                    combined[cleanId] = ts
                    changed = true
                }
            }
        }
        if (changed) {
            saveDeletedTombstonesLocked(combined)
        }
        return combined
    }

    private fun resolveOwnerUidForAutoSync(): String? {
        return runCatching {
            if (com.google.firebase.FirebaseApp.getApps(appContext).isEmpty()) return null
            val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser ?: return null
            val authPrefs = appContext.getSharedPreferences("sammikrotik_auth_prefs", Context.MODE_PRIVATE)
            val role = com.example.data.auth.AppUserRole.fromNameOrDefault(
                authPrefs.getString("user_role", com.example.data.auth.AppUserRole.NETWORK_OWNER.name)
            )
            if (role != com.example.data.auth.AppUserRole.NETWORK_OWNER) return null
            user.uid.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun serializeDevicesForFirestore(
        devicesList: List<NetworkDevice>,
        tombstones: Map<String, Long> = getDeletedTombstones(),
        ownerUid: String = resolveOwnerUidForAutoSync().orEmpty()
    ): Map<String, Any> {
        val cleanOwnerUid = ownerUid.trim()
        val listMap = devicesList.map { d ->
            serializeSingleDeviceForFirestore(d, cleanOwnerUid)
        }
        return hashMapOf(
            "devices" to listMap,
            "deletedDeviceTombstones" to tombstones,
            "count" to devicesList.size,
            "schemaVersion" to 5,
            "updatedAt" to System.currentTimeMillis()
        )
    }

    internal fun markCloudSyncedFromExternalPush() {
        synchronized(deviceWriteLock) {
            setPendingCloudSyncLocked(false)
            clearDirtyDeviceKeysLocked()
            networkPrefs.edit().putBoolean(KEY_LAST_CLOUD_SYNC_OK, true).commit()
        }
        _cloudSyncState.value = DeviceCloudSyncState(
            statusLabel = "متزامن سحابياً",
            isSyncing = false,
            isCloudSynced = true
        )
    }

    private fun scheduleAutoCloudSync() {
        autoSyncJob?.cancel()
        autoSyncJob = repoScope.launch {
            delay(1_800L)
            if (resolveOwnerUidForAutoSync() == null) return@launch
            syncDevicesToCloudNow()
        }
    }

    /**
     * Starts a real-time Firestore snapshot listener on `users/{uid}/network_devices` so edits
     * made on another phone reflect immediately without manual refresh.
     */
    fun startPerDeviceRealtimeSync(ownerUid: String) {
        val cleanUid = ownerUid.trim()
        if (cleanUid.isBlank()) return
        synchronized(deviceWriteLock) {
            if (realtimeSyncUid == cleanUid && realtimeSyncListener != null) return
            realtimeSyncListener?.remove()
            realtimeSyncListener = null
            realtimeSyncUid = cleanUid
        }
        runCatching {
            if (com.google.firebase.FirebaseApp.getApps(appContext).isEmpty()) return
            val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
            val registration = db.collection("users")
                .document(cleanUid)
                .collection("network_devices")
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) return@addSnapshotListener
                    val docs = snapshot.documents
                        .filter { it.id != LEGACY_DEVICES_DOC_ID && it.id != VAULT_META_DOC_ID }
                        .map { it.id to (it.data ?: emptyMap()) }
                    if (docs.isEmpty()) return@addSnapshotListener
                    repoScope.launch {
                        applyPerDeviceRealtimeSnapshot(docs, cleanUid)
                    }
                }
            synchronized(deviceWriteLock) {
                if (realtimeSyncUid == cleanUid) {
                    realtimeSyncListener = registration
                } else {
                    registration.remove()
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Unable to attach per-device realtime listener: ${err.message}")
        }
    }

    fun stopPerDeviceRealtimeSync() {
        synchronized(deviceWriteLock) {
            runCatching { realtimeSyncListener?.remove() }
            realtimeSyncListener = null
            realtimeSyncUid = null
        }
    }

    internal suspend fun applyPerDeviceRealtimeSnapshot(
        docs: List<Pair<String, Map<String, Any?>>>,
        ownerUid: String
    ) = withContext(Dispatchers.IO) {
        val cleanUid = ownerUid.trim()
        if (cleanUid.isBlank() || docs.isEmpty()) return@withContext
        val (remoteDevices, remoteTombstones) = parsePerDeviceCollectionDocs(docs, cleanUid)
        if (remoteDevices.isEmpty() && remoteTombstones.isEmpty()) return@withContext
        mergeDevicesFromCloud(remoteDevices, remoteTombstones)
        synchronized(deviceWriteLock) {
            markInitialPullCompletedLocked(cleanUid)
        }
        if (!hasPendingCloudSync()) {
            _cloudSyncState.value = DeviceCloudSyncState(
                statusLabel = "متزامن سحابياً",
                isSyncing = false,
                isCloudSynced = true
            )
        }
    }

    /**
     * Flushes any pending/dirty local device edits or deletions to Firestore BEFORE sign-out
     * or account switch wipes local storage.
     */
    suspend fun flushPendingCloudSyncBeforeSignOut(
        ownerUidOverride: String? = null
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        autoSyncJob?.cancel()
        if (!hasPendingCloudSync()) {
            return@withContext Result.success(false)
        }
        val uid = ownerUidOverride?.trim()?.takeIf { it.isNotBlank() } ?: resolveOwnerUidForAutoSync()
        if (uid.isNullOrBlank()) {
            return@withContext Result.failure(
                IllegalStateException("لا توجد جلسة مالك شبكة موثّقة لرفع التعديلات المعلقة قبل تسجيل الخروج.")
            )
        }
        val syncResult = syncDevicesToCloudNow(ownerUidOverride = uid)
        if (syncResult.isSuccess) {
            Result.success(true)
        } else {
            Result.failure(
                syncResult.exceptionOrNull()
                    ?: IllegalStateException("تعذر رفع تعديلات الأجهزة إلى السحابة قبل تسجيل الخروج.")
            )
        }
    }

    private fun buildDefaultFirestoreAdapter(): com.example.data.sync.FirestoreAdapter {
        return com.example.data.sync.DefaultFirestoreAdapter {
            runCatching {
                if (com.google.firebase.FirebaseApp.getApps(appContext).isEmpty()) null
                else com.google.firebase.firestore.FirebaseFirestore.getInstance()
            }.getOrNull()
        }
    }

    /**
     * Pulls devices from per-device documents (`users/{uid}/network_devices/{stableKey}`) AND
     * read-only legacy `devices_data` (90-day migration window), migrating any legacy-only devices
     * to per-device documents without deleting `devices_data`, and marks `initialPullCompleted`.
     */
    suspend fun pullDevicesFromCloudWithAdapter(
        adapter: com.example.data.sync.FirestoreAdapter,
        ownerUidOverride: String? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        val uid = ownerUidOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: resolveOwnerUidForAutoSync()
            ?: return@withContext Result.failure(
                IllegalStateException("يرجى تسجيل الدخول بحساب مالك الشبكة لاستعادة الأجهزة.")
            )
        cloudSyncMutex.withLock {
            _cloudSyncState.value = DeviceCloudSyncState(
                statusLabel = "جاري سحب الأجهزة من السحابة...",
                isSyncing = true,
                isCloudSynced = false
            )
            runCatching {
                val collectionPath = "users/$uid/network_devices"
                val legacyDocPath = "$collectionPath/$LEGACY_DEVICES_DOC_ID"

                val collectionDocs = adapter.listCollection(collectionPath)
                val (perDeviceRemote, perDeviceTombstones) = parsePerDeviceCollectionDocs(collectionDocs, uid)
                val existingPerDeviceKeys = collectionDocs
                    .map { it.first }
                    .filter { it != LEGACY_DEVICES_DOC_ID && it != VAULT_META_DOC_ID }
                    .toSet()

                // Read legacy devices_data (kept read-only for 90-day migration window; never deleted).
                val legacyDoc = adapter.get(legacyDocPath)
                @Suppress("UNCHECKED_CAST")
                val legacyRawList = legacyDoc?.get("devices") as? List<Map<String, Any?>> ?: emptyList()
                val legacyTombstones = parseTombstonesMap(legacyDoc?.get("deletedDeviceTombstones"))
                val legacyDevices = legacyRawList.mapNotNull { parseCloudDeviceMap(it, uid) }

                val combinedRemoteTombstones = LinkedHashMap<String, Long>().apply {
                    putAll(legacyTombstones)
                    perDeviceTombstones.forEach { (k, ts) -> this[k] = maxOf(this[k] ?: 0L, ts) }
                }

                // Merge per-device docs with legacy devices (per-device wins on newer timestamp)
                val mergedRemote = DeviceBackupMerger.smartMerge(
                    existing = perDeviceRemote,
                    incoming = legacyDevices,
                    replaceExisting = false,
                    deletedTombstones = combinedRemoteTombstones
                ).mergedDevices

                // Migrate legacy-only devices to per-device docs without deleting legacy devices_data
                for (legacyDev in legacyDevices) {
                    val stableKey = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(legacyDev)
                    val delTs = maxOf(
                        combinedRemoteTombstones[legacyDev.id.trim()] ?: 0L,
                        combinedRemoteTombstones[stableKey] ?: 0L,
                        legacyDev.deletedAtEpochMs
                    )
                    if (delTs > 0L && legacyDev.updatedAtEpochMs <= delTs) continue
                    if (stableKey !in existingPerDeviceKeys) {
                        runCatching {
                            adapter.setIfNewerOrEqual(
                                path = "$collectionPath/$stableKey",
                                incomingMutationTs = legacyDev.updatedAtEpochMs,
                                data = serializeSingleDeviceForFirestore(legacyDev, uid),
                                merge = true
                            )
                        }
                    }
                }

                if (mergedRemote.isNotEmpty() || combinedRemoteTombstones.isNotEmpty()) {
                    mergeDevicesFromCloud(mergedRemote, combinedRemoteTombstones)
                }

                synchronized(deviceWriteLock) {
                    markInitialPullCompletedLocked(uid)
                    if (!hasPendingCloudSync()) {
                        networkPrefs.edit().putBoolean(KEY_LAST_CLOUD_SYNC_OK, true).commit()
                    }
                }
                _cloudSyncState.value = if (hasPendingCloudSync()) {
                    DeviceCloudSyncState(
                        statusLabel = "بانتظار المزامنة...",
                        isSyncing = false,
                        isCloudSynced = false
                    )
                } else {
                    DeviceCloudSyncState(
                        statusLabel = "متزامن سحابياً",
                        isSyncing = false,
                        isCloudSynced = true
                    )
                }
                mergedRemote.size
            }.onFailure { err ->
                _cloudSyncState.value = DeviceCloudSyncState(
                    statusLabel = "تعذر سحب الأجهزة",
                    isSyncing = false,
                    isCloudSynced = false,
                    lastError = err.localizedMessage
                )
            }
        }
    }

    /**
     * Explicit bidirectional non-destructive per-device cloud sync:
     * 1) Pulls per-device docs + legacy `devices_data` (SERVER preferred, DEFAULT fallback).
     * 2) Enforces `initialPullCompleted` guard so an empty local workspace NEVER overwrites cloud
     *    before the first cloud pull completes.
     * 3) Smart-merges by MAC -> IP -> ID with timestamp & `deletedAtEpochMs` precedence (no Free-tier truncation).
     * 4) Writes ONLY dirty/changed devices (and tombstone docs) via transactional `setIfNewerOrEqual`
     *    to `users/{uid}/network_devices/{deviceStableKey}`.
     */
    suspend fun syncDevicesToCloudNow(
        ownerUidOverride: String? = null
    ): Result<String> {
        return syncDevicesToCloudWithAdapter(
            adapter = buildDefaultFirestoreAdapter(),
            ownerUidOverride = ownerUidOverride
        )
    }

    internal suspend fun syncDevicesToCloudWithAdapter(
        adapter: com.example.data.sync.FirestoreAdapter,
        ownerUidOverride: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val uid = ownerUidOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: resolveOwnerUidForAutoSync()
            ?: return@withContext Result.failure(
                IllegalStateException("يرجى تسجيل الدخول بحساب مالك الشبكة لتفعيل المزامنة السحابية.")
            )
        cloudSyncMutex.withLock {
            _cloudSyncState.value = DeviceCloudSyncState(
                statusLabel = "جاري المزامنة السحابية...",
                isSyncing = true,
                isCloudSynced = false
            )
            runCatching {
                val collectionPath = "users/$uid/network_devices"
                val legacyDocPath = "$collectionPath/$LEGACY_DEVICES_DOC_ID"

                // 1. Read per-device collection + legacy devices_data
                val collectionDocs = runCatching { adapter.listCollection(collectionPath) }.getOrDefault(emptyList())
                val (perDeviceRemote, perDeviceTombstones) = parsePerDeviceCollectionDocs(collectionDocs, uid)
                val remotePerDeviceByKey = LinkedHashMap<String, NetworkDevice>().apply {
                    perDeviceRemote.forEach { d ->
                        this[com.example.domain.network.DeviceIdentityResolver.stableCloudKey(d)] = d
                    }
                }

                val legacySnap = adapter.get(legacyDocPath)
                @Suppress("UNCHECKED_CAST")
                val legacyList = legacySnap?.get("devices") as? List<Map<String, Any?>> ?: emptyList()
                val legacyTombstones = parseTombstonesMap(legacySnap?.get("deletedDeviceTombstones"))
                val legacyDevices = legacyList.mapNotNull { parseCloudDeviceMap(it, uid) }

                val remoteTombstones = LinkedHashMap<String, Long>().apply {
                    putAll(legacyTombstones)
                    perDeviceTombstones.forEach { (k, ts) -> this[k] = maxOf(this[k] ?: 0L, ts) }
                }
                val remoteDevices = DeviceBackupMerger.smartMerge(
                    existing = perDeviceRemote,
                    incoming = legacyDevices,
                    replaceExisting = false,
                    deletedTombstones = remoteTombstones
                ).mergedDevices

                // Guard (Phase 1.5): never push an empty local list before first cloud pull completes
                val initialLocalEmpty = synchronized(deviceWriteLock) {
                    _devices.value.isEmpty() && loadDeletedTombstonesLocked().isEmpty()
                }
                val wasInitialPullDone = isInitialPullCompletedFor(uid)

                val mergeReport = if (remoteDevices.isNotEmpty() || remoteTombstones.isNotEmpty()) {
                    mergeDevicesFromCloud(remoteDevices, remoteTombstones)
                } else {
                    DeviceMergeResult(mergedDevices = _devices.value)
                }

                synchronized(deviceWriteLock) {
                    markInitialPullCompletedLocked(uid)
                }

                // If local was empty prior to initial pull and remote was also empty, do not push empty writes
                if (initialLocalEmpty && !wasInitialPullDone && remoteDevices.isEmpty() && remoteTombstones.isEmpty()) {
                    synchronized(deviceWriteLock) {
                        setPendingCloudSyncLocked(false)
                        clearDirtyDeviceKeysLocked()
                        networkPrefs.edit().putBoolean(KEY_LAST_CLOUD_SYNC_OK, true).commit()
                    }
                    _cloudSyncState.value = DeviceCloudSyncState(
                        statusLabel = "متزامن سحابياً",
                        isSyncing = false,
                        isCloudSynced = true
                    )
                    return@runCatching "تمت المزامنة السحابية (0 جهاز)"
                }

                val (unionDevices, combinedTombstones, dirtyKeysSnapshot) = synchronized(deviceWriteLock) {
                    val tombstones = loadDeletedTombstonesLocked()
                    val union = buildNonShrinkingCloudUploadList(
                        remoteDevices = remoteDevices,
                        localDevices = _devices.value,
                        combinedTombstones = tombstones
                    )
                    if (union != _devices.value) {
                        saveDevicesInternal(union)
                        _devices.value = union
                        refreshDiscoveryRegistrationFlags(union)
                    }
                    Triple(union, tombstones, loadDirtyDeviceKeysLocked())
                }

                // 2. Write ONLY dirty or missing/newer per-device documents using transactional timestamp guard
                for (device in unionDevices) {
                    val stableKey = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(device)
                    val remotePeer = remotePerDeviceByKey[stableKey]
                    val needsPerDeviceWrite = remotePeer == null ||
                        stableKey in dirtyKeysSnapshot ||
                        device.updatedAtEpochMs > remotePeer.updatedAtEpochMs
                    if (needsPerDeviceWrite) {
                        val singlePayload = serializeSingleDeviceForFirestore(device, uid)
                        adapter.setIfNewerOrEqual(
                            path = "$collectionPath/$stableKey",
                            incomingMutationTs = device.updatedAtEpochMs,
                            data = singlePayload,
                            merge = true
                        )
                    }
                }

                // 3. Write per-device deletion tombstones (`deletedAtEpochMs`) for explicitly deleted keys
                val activeStableKeys = unionDevices
                    .map { com.example.domain.network.DeviceIdentityResolver.stableCloudKey(it) }
                    .toSet()
                val activeIds = unionDevices.map { it.id.trim() }.toSet()
                for ((tombKey, delTs) in combinedTombstones) {
                    if (delTs <= 0L) continue
                    if (tombKey in activeStableKeys || tombKey in activeIds) continue
                    val needsDeleteDoc = tombKey in dirtyKeysSnapshot ||
                        (perDeviceTombstones[tombKey] ?: 0L) < delTs
                    if (needsDeleteDoc) {
                        val docKey = com.example.domain.network.DeviceIdentityResolver.sanitizeDocumentKey(tombKey)
                        val tombstoneDoc = linkedMapOf<String, Any>(
                            "id" to tombKey,
                            "deletedAtEpochMs" to delTs,
                            "updatedAtEpochMs" to delTs,
                            "schemaVersion" to 5
                        )
                        adapter.setIfNewerOrEqual(
                            path = "$collectionPath/$docKey",
                            incomingMutationTs = delTs,
                            data = tombstoneDoc,
                            merge = true
                        )
                    }
                }

                // 4. Maintain safe non-shrinking read-compatible mirror on legacy devices_data
                //    only when count stays well below Firestore's 1 MiB document ceiling.
                if (unionDevices.size <= MAX_LEGACY_MIRROR_DEVICES) {
                    val legacyPayload = serializeDevicesForFirestore(
                        devicesList = unionDevices,
                        tombstones = combinedTombstones,
                        ownerUid = uid
                    )
                    adapter.set(legacyDocPath, legacyPayload, true)
                }

                synchronized(deviceWriteLock) {
                    setPendingCloudSyncLocked(false)
                    clearDirtyDeviceKeysLocked()
                    networkPrefs.edit().putBoolean(KEY_LAST_CLOUD_SYNC_OK, true).commit()
                }

                val summary = buildString {
                    append("تمت المزامنة السحابية (${_devices.value.size} جهاز)")
                    if (mergeReport.addedCount > 0 || mergeReport.enrichedCount > 0 || mergeReport.deletedCount > 0) {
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
                    statusLabel = if (hasPendingCloudSync()) "بانتظار المزامنة..." else "تعذرت المزامنة",
                    isSyncing = false,
                    isCloudSynced = false,
                    lastError = err.localizedMessage
                )
            }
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
        return RouterProfilesRepository.getInstance(appContext).resolveActiveProfile()
    }

    private fun createApiClient(profile: RouterConnectionProfile): MikrotikApiClient {
        return com.example.data.network.remote.MikrotikClientFactory.createForProfile(
            profile = profile,
            context = appContext
        )
    }

    private fun currentArabicTimestamp(): String {
        val formatter = java.text.SimpleDateFormat("h:mm:ss a", java.util.Locale("ar"))
        return "اليوم · ${formatter.format(java.util.Date())}"
    }

    suspend fun refreshNeighborsFromRouter(): Result<List<RouterNeighborDevice>> = withContext(Dispatchers.IO) {
        val profile = resolveActiveRouterProfile()
        if (profile == null || !profile.isConnectable) {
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
        if (profile == null || !profile.isConnectable) {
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
        if (profile == null || !profile.isConnectable) {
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
        if (profile == null || !profile.isConnectable) {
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

        synchronized(deviceWriteLock) {
            val current = _devices.value.toMutableList()
            val index = current.indexOfFirst { it.id == device.id }
            if (index >= 0) {
                val latest = current[index]
                current[index] = latest.copy(
                    status = updated.status,
                    pingLatencyMs = updated.pingLatencyMs,
                    lastCheckedTime = updated.lastCheckedTime
                )
                saveDevicesInternal(current)
                _devices.value = current
            }
        }
        _lastSyncTimeText.value = currentArabicTimestamp()
        updated
    }

    private suspend fun pingDeviceWithProfile(
        device: NetworkDevice,
        profile: RouterConnectionProfile?
    ): NetworkDevice {
        val checkedTime = currentArabicTimestamp()
        if (profile == null || !profile.isConnectable || device.ipAddress.isBlank()) {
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
        val currentList = synchronized(deviceWriteLock) { _devices.value }
        if (currentList.isEmpty()) {
            return@withContext PingAllSummary(0, 0, 0, 0)
        }

        if (profile == null || !profile.isConnectable) {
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
                        synchronized(deviceWriteLock) {
                            _devices.value = _devices.value.map { existing ->
                                val res = resultsMap[existing.id]
                                if (res != null && existing.ipAddress.trim() == res.ipAddress.trim()) {
                                    existing.copy(
                                        status = res.status,
                                        pingLatencyMs = res.pingLatencyMs,
                                        lastCheckedTime = res.lastCheckedTime
                                    )
                                } else {
                                    existing
                                }
                            }
                        }
                    } finally {
                        semaphore.release()
                    }
                }
            }
            jobs.forEach { it.await() }
        }

        val finalList = synchronized(deviceWriteLock) {
            val merged = _devices.value.map { existing ->
                val res = resultsMap[existing.id]
                if (res != null && existing.ipAddress.trim() == res.ipAddress.trim()) {
                    existing.copy(
                        status = res.status,
                        pingLatencyMs = res.pingLatencyMs,
                        lastCheckedTime = res.lastCheckedTime
                    )
                } else {
                    existing
                }
            }
            saveDevicesInternal(merged)
            _devices.value = merged
            merged
        }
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
        synchronized(deviceWriteLock) {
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
        }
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
        val displayUplink = com.example.domain.wifi.WirelessInterfaceSanitizer
            .extractDisplayUplinkPort(neighbor.interfaceName)
        val combinedModel = listOf(neighbor.platform, neighbor.board)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "MikroTik Neighbor" }

        // Phase 1.3: Match by normalized MAC first, then IP.
        // If already registered, update ONLY live telemetry (status, IP change, uplink, blank MAC/model)
        // and NEVER overwrite user-edited name, location, password, credentials, vendor, or ports.
        val existingMatch = synchronized(deviceWriteLock) {
            com.example.domain.network.DeviceIdentityResolver.findMatchForNeighbor(
                neighbor = neighbor,
                existing = _devices.value
            )
        }
        if (existingMatch != null) {
            val checkedTime = currentArabicTimestamp()
            val updated = com.example.domain.network.DeviceIdentityResolver.mergeLiveTelemetryPreservingUserEdits(
                existing = existingMatch,
                liveStatus = DeviceStatus.ONLINE,
                liveLastCheckedTime = checkedTime,
                liveIpAddress = cleanIp.takeIf { it.isNotBlank() },
                liveMacAddress = neighbor.macAddress.trim(),
                liveUplinkPort = displayUplink,
                liveModel = combinedModel,
                allowIpUpdate = true
            )
            val saveRes = synchronized(deviceWriteLock) {
                val current = _devices.value.toMutableList()
                val idx = current.indexOfFirst { it.id == existingMatch.id }
                if (idx >= 0) {
                    current[idx] = updated
                    saveDevicesInternal(current)
                    _devices.value = current
                    refreshDiscoveryRegistrationFlags(current)
                    if (updated.ipAddress != existingMatch.ipAddress ||
                        updated.macAddress != existingMatch.macAddress ||
                        updated.uplinkPort != existingMatch.uplinkPort
                    ) {
                        markDeviceKeyDirtyLocked(
                            com.example.domain.network.DeviceIdentityResolver.stableCloudKey(updated)
                        )
                        setPendingCloudSyncLocked(true)
                    }
                    DeviceSaveResult.Success(updated)
                } else {
                    null
                }
            }
            if (saveRes != null) {
                if (updated.ipAddress != existingMatch.ipAddress || updated.macAddress != existingMatch.macAddress) {
                    scheduleAutoCloudSync()
                }
                return@withContext saveRes
            }
        }

        if (cleanIp.isNotBlank()) {
            val conflict = findDeviceByIp(cleanIp)
            if (conflict != null) {
                return@withContext DeviceSaveResult.IpConflict(conflict)
            }
        }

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
            macAddress = com.example.domain.network.DeviceIdentityResolver.normalizeFullMac(neighbor.macAddress)
                .ifBlank { neighbor.macAddress.trim() },
            deviceType = inferredType,
            vendor = detectedVendor,
            managementPort = detectedVendor.defaultPort,
            model = combinedModel,
            interfaceName = displayUplink,
            uplinkPort = displayUplink,
            wirelessInterface = "",
            status = DeviceStatus.ONLINE,
            pingLatencyMs = null,
            lastCheckedTime = currentArabicTimestamp(),
            source = "مستورد من الجيران",
            notes = "النظام: ${neighbor.version} | التشغيل: ${neighbor.uptime}"
        )
        addOrUpdateDevice(toAdd)
    }

    suspend fun updateDeviceFrequency(deviceId: String, newFrequency: String) = withContext(Dispatchers.IO) {
        val updated = synchronized(deviceWriteLock) {
            val current = _devices.value.toMutableList()
            val idx = current.indexOfFirst { it.id == deviceId }
            if (idx >= 0) {
                val updatedDev = current[idx].copy(
                    frequency = newFrequency,
                    updatedAtEpochMs = System.currentTimeMillis()
                )
                current[idx] = updatedDev
                saveDevicesInternal(current)
                _devices.value = current
                markDeviceKeyDirtyLocked(
                    com.example.domain.network.DeviceIdentityResolver.stableCloudKey(updatedDev)
                )
                setPendingCloudSyncLocked(true)
                true
            } else {
                false
            }
        }
        if (updated) {
            scheduleAutoCloudSync()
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
                emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }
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
        com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "network_subnets")
    }

    suspend fun deleteSubnet(subnetId: String) = withContext(Dispatchers.IO) {
        val current = _subnets.value.filter { it.id != subnetId }
        saveSubnetsInternal(current)
        _subnets.value = current
        com.example.data.sync.AutoCloudBackupCoordinator.markDirty(appContext, "network_subnets")
    }

    /**
     * Wipes all local tenant network identity, devices, subnets, and telemetry caches
     * when signing out or switching to a different tenant account.
     */
    fun resetForNewTenant() {
        autoSyncJob?.cancel()
        pingSweepJob?.cancel()
        stopPerDeviceRealtimeSync()
        synchronized(deviceWriteLock) {
            runCatching { if (configFile.exists()) configFile.delete() }
            runCatching { if (devicesFile.exists()) devicesFile.delete() }
            runCatching { File(devicesFile.parentFile, "${devicesFile.name}.bak").delete() }
            runCatching { if (subnetsFile.exists()) subnetsFile.delete() }
            runCatching { networkPrefs.edit().clear().commit() }
            _config.value = NetworkConfig()
            _devices.value = emptyList()
            _arpDiscoveredDevices.value = emptyList()
            _neighbors.value = emptyList()
            _deepDiscoverySnapshot.value = null
            _pingSweepProgress.value = null
            _cloudSyncState.value = DeviceCloudSyncState()
            _telemetry.value = RouterTelemetry()
            _activeRouterHost.value = ""
            _isRouterReachable.value = null
            _lastSyncTimeText.value = "لم يتم الفحص بعد"
            _pingProgress.value = null
            _subnets.value = emptyList()
        }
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

    companion object {
        private const val TAG = "NetworkRepository"
        private const val KEY_DELETED_TOMBSTONES = "deleted_device_tombstones_json"
        private const val KEY_PENDING_CLOUD_SYNC = "pending_devices_cloud_sync"
        private const val KEY_LAST_CLOUD_SYNC_OK = "devices_last_cloud_sync_ok"
        private const val KEY_DIRTY_DEVICE_KEYS = "dirty_device_keys_json"
        private const val KEY_INITIAL_PULL_UID = "initial_devices_pull_completed_uid"
        private const val TOMBSTONE_RETENTION_MS = 90L * 24L * 60L * 60L * 1000L

        internal const val LEGACY_DEVICES_DOC_ID = "devices_data"
        internal const val VAULT_META_DOC_ID = "_vault_meta"
        internal const val MAX_LEGACY_MIRROR_DEVICES = 400

        @Volatile
        private var INSTANCE: NetworkRepository? = null

        fun getInstance(context: Context): NetworkRepository {
            val appCtx = context.applicationContext ?: context
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: NetworkRepository(appCtx).also { INSTANCE = it }
            }
        }

        internal fun peekInstanceOrNull(): NetworkRepository? = INSTANCE

        internal fun serializeSingleDeviceForFirestore(
            d: NetworkDevice,
            ownerUid: String
        ): Map<String, Any> {
            val cleanOwnerUid = ownerUid.trim()
            val map = linkedMapOf<String, Any>(
                "id" to d.id,
                "stableKey" to com.example.domain.network.DeviceIdentityResolver.stableCloudKey(d),
                "name" to d.name,
                "ipAddress" to d.ipAddress,
                "deviceType" to d.deviceType.name,
                "vendor" to d.vendor.name,
                "macAddress" to d.macAddress,
                "towerLocation" to d.towerLocation,
                "interfaceName" to d.uplinkPort.ifBlank { d.interfaceName },
                "uplinkPort" to d.uplinkPort,
                "wirelessInterface" to d.wirelessInterface,
                "frequency" to d.frequency,
                "channelWidth" to d.channelWidth,
                "status" to d.status.name,
                "notes" to d.notes,
                "model" to d.model,
                "managementPort" to d.managementPort,
                "webManagementPort" to d.webManagementPort,
                "subnet" to d.subnet,
                "source" to d.source,
                "credentials" to d.credentials,
                "updatedAtEpochMs" to d.updatedAtEpochMs,
                "deletedAtEpochMs" to d.deletedAtEpochMs,
                "userEditedFields" to d.userEditedFields.toList(),
                "schemaVersion" to 5
            )
            if (d.password.isNotBlank() && cleanOwnerUid.isNotBlank()) {
                val encPass = com.example.util.DeviceCloudPasswordCrypto.encryptForAccount(
                    plainPassword = d.password,
                    ownerUid = cleanOwnerUid,
                    deviceId = d.id
                )
                if (encPass.isNotBlank()) {
                    map["passwordEnc"] = encPass
                }
            }
            return map
        }

        internal fun parsePerDeviceCollectionDocs(
            docs: List<Pair<String, Map<String, Any?>>>,
            ownerUid: String
        ): Pair<List<NetworkDevice>, Map<String, Long>> {
            val devices = mutableListOf<NetworkDevice>()
            val tombstones = LinkedHashMap<String, Long>()
            for ((docId, data) in docs) {
                if (docId == LEGACY_DEVICES_DOC_ID || docId == VAULT_META_DOC_ID) continue
                val delTs = ((data["deletedAtEpochMs"] as? Number)?.toLong()
                    ?: data["deletedAtEpochMs"]?.toString()?.toLongOrNull()
                    ?: 0L).coerceAtLeast(0L)
                val parsed = parseCloudDeviceMap(data, ownerUid)
                if (delTs > 0L) {
                    val keyId = parsed?.id?.trim()?.takeIf { it.isNotBlank() } ?: docId
                    tombstones[keyId] = maxOf(tombstones[keyId] ?: 0L, delTs)
                    tombstones[docId] = maxOf(tombstones[docId] ?: 0L, delTs)
                }
                if (parsed != null && (delTs <= 0L || parsed.updatedAtEpochMs > delTs)) {
                    devices.add(parsed)
                }
            }
            return devices to tombstones
        }

        private fun parseUserEditedFieldsJson(arr: JSONArray?): Set<String> {
            if (arr == null || arr.length() == 0) return emptySet()
            val set = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "").trim()
                if (v.isNotBlank()) set.add(v)
            }
            return set
        }

        private fun parseUserEditedFieldsAny(raw: Any?): Set<String> {
            return when (raw) {
                is Iterable<*> -> raw.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotBlank() } }.toSet()
                else -> emptySet()
            }
        }

        /**
         * Computes the non-shrinking union (`remote ∪ local` by MAC / IP / ID, respecting explicit
         * deletion tombstones) so cloud uploads can never silently drop remote devices.
         */
        internal fun buildNonShrinkingCloudUploadList(
            remoteDevices: List<NetworkDevice>,
            localDevices: List<NetworkDevice>,
            combinedTombstones: Map<String, Long> = emptyMap()
        ): List<NetworkDevice> {
            fun isSuppressed(device: NetworkDevice): Boolean {
                val stableKey = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(device)
                val delTs = maxOf(
                    combinedTombstones[device.id.trim()] ?: 0L,
                    combinedTombstones[stableKey] ?: 0L,
                    device.deletedAtEpochMs
                )
                return delTs > 0L && device.updatedAtEpochMs <= delTs
            }
            val merged = DeviceBackupMerger.smartMerge(
                existing = localDevices,
                incoming = remoteDevices,
                replaceExisting = false,
                deletedTombstones = combinedTombstones
            ).mergedDevices
            val byKey = LinkedHashMap<String, NetworkDevice>()
            val seenIds = HashSet<String>()
            merged.forEach { device ->
                val cleanId = device.id.trim().ifBlank { UUID.randomUUID().toString() }
                val normalized = device.copy(id = cleanId)
                val key = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(normalized)
                if (!byKey.containsKey(key) && seenIds.add(cleanId)) {
                    byKey[key] = normalized
                }
            }
            remoteDevices.forEach { remote ->
                if (isSuppressed(remote)) return@forEach
                val cleanId = remote.id.trim()
                val key = com.example.domain.network.DeviceIdentityResolver.stableCloudKey(remote)
                if (cleanId.isNotBlank() && !byKey.containsKey(key) && !seenIds.contains(cleanId)) {
                    byKey[key] = remote
                    seenIds.add(cleanId)
                }
            }
            return byKey.values.toList()
        }

        internal fun parseTombstonesMap(rawValue: Any?): Map<String, Long> {
            val rawMap = rawValue as? Map<*, *> ?: return emptyMap()
            val result = LinkedHashMap<String, Long>()
            rawMap.forEach { (k, v) ->
                val id = k?.toString()?.trim().orEmpty()
                val ts = (v as? Number)?.toLong() ?: v?.toString()?.toLongOrNull() ?: 0L
                if (id.isNotBlank() && ts > 0L) {
                    result[id] = ts
                }
            }
            return result
        }

        internal fun parseCloudDeviceMap(
            m: Map<String, Any?>,
            ownerUid: String = ""
        ): NetworkDevice? {
            val ip = m["ipAddress"]?.toString()?.trim().orEmpty()
            val rawId = m["id"]?.toString()?.trim().orEmpty()
            val rawName = m["name"]?.toString()?.trim().orEmpty()
            val rawMac = m["macAddress"]?.toString()?.trim().orEmpty()
            // Preserve devices even when IP is blank or non-IPv4 so they are never silently dropped
            // from cloud sync; skip only completely empty/unidentifiable maps or tombstone-only shells.
            if (rawId.isBlank() && rawName.isBlank() && ip.isBlank() && rawMac.isBlank()) {
                return null
            }
            val delTs = ((m["deletedAtEpochMs"] as? Number)?.toLong()
                ?: m["deletedAtEpochMs"]?.toString()?.toLongOrNull()
                ?: 0L).coerceAtLeast(0L)
            if (delTs > 0L && rawName.isBlank() && ip.isBlank() && rawMac.isBlank()) {
                return null
            }
            val resolvedId = rawId.ifBlank { UUID.randomUUID().toString() }
            val typeStr = m["deviceType"]?.toString() ?: DeviceType.ACCESS_POINT.name
            val statusStr = m["status"]?.toString() ?: DeviceStatus.UNCHECKED.name
            val vendorStr = m["vendor"]?.toString() ?: DeviceVendorProtocol.MIKROTIK_ROUTEROS.name
            val parsedVendor = runCatching { DeviceVendorProtocol.valueOf(vendorStr) }
                .getOrDefault(DeviceVendorProtocol.MIKROTIK_ROUTEROS)
            val encryptedPassword = m["passwordEnc"]?.toString()?.trim().orEmpty()
            val decryptedPassword = if (encryptedPassword.isNotBlank() && ownerUid.isNotBlank()) {
                com.example.util.DeviceCloudPasswordCrypto.decryptForAccount(
                    cipherPayload = encryptedPassword,
                    ownerUid = ownerUid,
                    deviceId = rawId.ifBlank { resolvedId }
                )
            } else ""
            val rawInterfaceName = m["interfaceName"]?.toString()?.trim().orEmpty()
            val rawUplinkPort = m["uplinkPort"]?.toString()?.trim().orEmpty()
            val rawWirelessInterface = m["wirelessInterface"]?.toString()?.trim().orEmpty()
            val (migratedUplink, migratedWireless) = com.example.domain.wifi.WirelessInterfaceSanitizer
                .migrateLegacyInterfaceName(
                    interfaceName = rawInterfaceName,
                    uplinkPort = rawUplinkPort,
                    wirelessInterface = rawWirelessInterface
                )
            val resolvedName = rawName.ifBlank { ip.ifBlank { rawMac.ifBlank { resolvedId } } }
            return NetworkDevice(
                id = resolvedId,
                name = resolvedName,
                ipAddress = ip,
                deviceType = runCatching { DeviceType.valueOf(typeStr) }.getOrDefault(DeviceType.ACCESS_POINT),
                vendor = parsedVendor,
                macAddress = rawMac,
                towerLocation = m["towerLocation"]?.toString()?.trim().orEmpty(),
                interfaceName = migratedUplink.ifBlank { migratedWireless },
                uplinkPort = migratedUplink,
                wirelessInterface = migratedWireless,
                frequency = m["frequency"]?.toString()?.trim().orEmpty(),
                channelWidth = m["channelWidth"]?.toString()?.trim().orEmpty(),
                status = runCatching { DeviceStatus.valueOf(statusStr) }.getOrDefault(DeviceStatus.UNCHECKED),
                notes = m["notes"]?.toString()?.trim().orEmpty(),
                model = m["model"]?.toString()?.trim().orEmpty(),
                managementPort = (m["managementPort"] as? Number)?.toInt() ?: parsedVendor.defaultPort,
                webManagementPort = (m["webManagementPort"] as? Number)?.toInt() ?: 80,
                subnet = m["subnet"]?.toString()?.trim().orEmpty(),
                source = m["source"]?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "مزامنة سحابية",
                credentials = m["credentials"]?.toString()?.trim().orEmpty(),
                password = decryptedPassword,
                updatedAtEpochMs = ((m["updatedAtEpochMs"] as? Number)?.toLong()
                    ?: m["updatedAtEpochMs"]?.toString()?.toLongOrNull()
                    ?: 0L).coerceAtLeast(0L),
                userEditedFields = parseUserEditedFieldsAny(m["userEditedFields"]),
                deletedAtEpochMs = delTs
            )
        }

        /**
         * Reads the currently configured tenant's network name and support phone cleanly
         * without falling back to any hardcoded developer identity.
         */
        fun readSavedNetworkIdentity(context: Context): Pair<String, String> {
            return runCatching {
                val appCtx = context.applicationContext ?: context
                val cfgFile = File(appCtx.filesDir, "network_config.json")
                if (cfgFile.exists()) {
                    val json = JSONObject(cfgFile.readText())
                    val name = json.optString("networkName", "").trim()
                    val phone = json.optString("supportPhone", "").trim()
                    return name to phone
                }
                val prefs = appCtx.getSharedPreferences("sammikrotik_network_prefs", Context.MODE_PRIVATE)
                val name = (prefs.getString("network_name", null) ?: prefs.getString("networkName", "") ?: "").trim()
                val phone = (prefs.getString("support_phone", null) ?: prefs.getString("supportPhone", "") ?: "").trim()
                name to phone
            }.getOrDefault("" to "")
        }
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
