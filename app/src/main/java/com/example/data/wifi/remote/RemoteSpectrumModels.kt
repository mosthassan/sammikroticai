package com.example.data.wifi.remote

import androidx.annotation.Keep
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterConnectionProfile
import com.example.data.wifi.EvaluationReadiness
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import java.util.concurrent.ConcurrentHashMap

@Keep
enum class SpectrumScanSource(val labelAr: String) {
    LOCAL_PHONE("فحص محلي (الهاتف)"),
    REMOTE_DEVICE("فحص عن بُعد (جهاز شبكة)")
}

@Keep
enum class RemoteScanTransportPath(val labelAr: String) {
    DIRECT_MIKROTIK_API("اتصال MikroTik API مباشر"),
    DIRECT_LAN_HTTP("اتصال مباشر عبر الشبكة المحلية"),
    ROUTER_SSH_FALLBACK("عبر الراوتر الرئيسي (سبنت معزول)"),
    CLOUD_RELAY_TUNNEL("عبر نفق كلاود SamMikrotik")
}

/**
 * Explicit governance mode for remote wireless telemetry (fixes C2, M9).
 * - [SAFE_PASSIVE]: Default automatic mode. Reads only non-disruptive stats (`print`, `monitor =once=`,
 *   `registration-table/print`, `iwinfo.info`, `status.cgi`, `mca-status`). Zero client disconnects.
 * - [DEEP_DISRUPTIVE]: Gated behind explicit confirmation dialog requiring typing "أوافق".
 *   Runs radio-sweeping commands (`frequency-usage`, `frequency-scan`, optional `scan`/`spectral-scan`,
 *   or active-AP `iwinfo.scan`/`survey.json.cgi`/`iwlist scan`).
 */
@Keep
enum class RemoteScanIntensity(val labelAr: String) {
    SAFE_PASSIVE("قراءة سلبية آمنة (بلا انقطاع)"),
    DEEP_DISRUPTIVE("مسح عميق للترددات (قد يفصل ~5–8 ث)")
}

/**
 * RouterOS wireless stack detected per interface (fixes H9 / C3).
 */
@Keep
enum class RouterOsWirelessStack(val labelAr: String, val apiBasePath: String) {
    LEGACY_WIRELESS("RouterOS Wireless", "/interface/wireless"),
    WIFI_WAVE2("RouterOS v7 wifiwave2", "/interface/wifiwave2"),
    WIFI_V7("RouterOS v7.13+ wifi", "/interface/wifi")
}

/**
 * Real per-frequency airtime utilization (%) and noise-floor (dBm) sample from `frequency-usage`
 * or `frequency-scan` — strictly separated from synthetic AP RSSI markers (fixes H7, M2).
 */
@Keep
data class FrequencyOccupancySample(
    val freqMhz: Int,
    val usagePercent: Double,
    val noiseFloorDbm: Int? = null,
    val channel: Int? = null
)

/**
 * Real RF Power Spectral Density point from RouterOS `spectral-scan` / `spectral-history` (Atheros).
 * Mode C graph is displayed ONLY when real samples are present.
 */
@Keep
data class SpectralPsdPoint(
    val freqMhz: Int,
    val powerDbm: Double,
    val maxPowerDbm: Double? = null,
    val timestampEpochMs: Long = System.currentTimeMillis()
)

@Keep
enum class NoiseFloorQuality(val labelAr: String) {
    EXCELLENT("طيف نظيف جداً"),
    GOOD("تشويش منخفض وجيد"),
    MODERATE("تشويش متوسط"),
    NOISY("تشويش مرتفع"),
    UNKNOWN("غير متاح")
}

/**
 * Unified target device selectable inside WifiSpectrumScreen for Remote Spectrum Analysis.
 * Represents either a saved [NetworkDevice] or the active connected main [RouterConnectionProfile].
 * NOTE: Password is NEVER exposed in display strings, logs, or AI prompts.
 */
data class RemoteScanTarget(
    val id: String,
    val displayName: String,
    val ipAddress: String,
    val vendor: DeviceVendorProtocol,
    val deviceType: DeviceType,
    val managementPort: Int,
    val webManagementPort: Int,
    val preferredInterface: String,
    val username: String,
    val isMainRouterProfile: Boolean = false,
    val hasStoredPassword: Boolean = false,
    val sourceDevice: NetworkDevice? = null,
    val sourceRouterProfile: RouterConnectionProfile? = null,
    val model: String = "",
    val towerLocation: String = "",
    val macAddress: String = ""
) {
    val isActiveApOrRouter: Boolean
        get() = deviceType == DeviceType.ACCESS_POINT || deviceType == DeviceType.ROUTER

    fun resolveCredentialPassword(): String {
        return sourceDevice?.password ?: sourceRouterProfile?.password.orEmpty()
    }

    companion object {
        val WIRELESS_ELIGIBLE_TYPES = setOf(
            DeviceType.ACCESS_POINT,
            DeviceType.ROUTER,
            DeviceType.STATION,
            DeviceType.ANTENNA
        )

        fun fromNetworkDevice(device: NetworkDevice): RemoteScanTarget {
            return RemoteScanTarget(
                id = "dev_${device.id}",
                displayName = device.name.ifBlank { device.ipAddress },
                ipAddress = device.ipAddress.trim(),
                vendor = device.vendor,
                deviceType = device.deviceType,
                managementPort = device.managementPort,
                webManagementPort = device.webManagementPort.takeIf { it in 1..65535 } ?: 80,
                preferredInterface = com.example.domain.wifi.WirelessInterfaceSanitizer
                    .pick(device.wirelessInterface)
                    .orEmpty(),
                username = device.credentials.trim(),
                isMainRouterProfile = false,
                hasStoredPassword = device.password.isNotBlank(),
                sourceDevice = device,
                model = device.model.trim(),
                towerLocation = device.towerLocation.trim(),
                macAddress = device.macAddress.trim()
            )
        }

        fun fromMainRouterProfile(profile: RouterConnectionProfile): RemoteScanTarget {
            return RemoteScanTarget(
                id = "router_${profile.id}",
                displayName = "${profile.name.ifBlank { "الراوتر الرئيسي" }} (المتصل حالياً)",
                ipAddress = profile.host.trim(),
                vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
                deviceType = DeviceType.ROUTER,
                managementPort = profile.apiPort.takeIf { it in 1..65535 } ?: 8728,
                webManagementPort = profile.webPort.takeIf { it in 1..65535 } ?: 80,
                preferredInterface = "",
                username = profile.username.trim().ifBlank { "admin" },
                isMainRouterProfile = true,
                hasStoredPassword = profile.password.isNotBlank(),
                sourceRouterProfile = profile,
                model = "MikroTik RouterOS",
                towerLocation = "الراوتر الرئيسي"
            )
        }
    }
}

/**
 * Real radio Noise Floor & channel telemetry fetched directly from a remote MikroTik,
 * OpenWrt, or Ubiquiti device.
 */
@Keep
data class RemoteNoiseFloorSnapshot(
    val deviceName: String,
    val vendor: DeviceVendorProtocol,
    val interfaceName: String,
    val band: WifiBand,
    val noiseFloorDbm: Int?,
    val currentFrequencyMhz: Int? = null,
    val currentChannel: Int? = null,
    val channelWidthMhz: Int? = null,
    val centerFreq0Mhz: Int? = null,
    val extensionLayout: String? = null,
    val txCcqPercent: Int? = null,
    val channelUtilizationPercent: Int? = null,
    val neighborCount: Int = 0,
    val connectedStationCount: Int? = null,
    val avgStationSignalDbm: Int? = null,
    val transportPath: RemoteScanTransportPath,
    val scannedAtEpochMs: Long = System.currentTimeMillis(),
    val statusNoteArabic: String = "",
    val routerOsVersion: String? = null,
    val routerOsStack: RouterOsWirelessStack? = null,
    val countryCode: String? = null,
    val scanIntensity: RemoteScanIntensity = RemoteScanIntensity.SAFE_PASSIVE,
    val readiness: EvaluationReadiness = EvaluationReadiness.READY_FULL_SCAN,
    val streamTrapError: String? = null,
    val cpuLoadPercent: Int? = null,
    val ownInterfaceMacs: Set<String> = emptySet()
) {
    val quality: NoiseFloorQuality
        get() {
            val nf = noiseFloorDbm ?: return NoiseFloorQuality.UNKNOWN
            return when {
                nf <= -92 -> NoiseFloorQuality.EXCELLENT
                nf <= -86 -> NoiseFloorQuality.GOOD
                nf <= -78 -> NoiseFloorQuality.MODERATE
                else -> NoiseFloorQuality.NOISY
            }
        }
}

@Keep
data class RemoteSpectrumResult(
    val targetId: String,
    val band: WifiBand,
    val accessPoints: List<WifiAccessPoint>,
    val noiseFloor: RemoteNoiseFloorSnapshot,
    val detectedInterfaces: List<String> = emptyList(),
    val occupancySamples: List<FrequencyOccupancySample> = emptyList(),
    val spectralSamples: List<SpectralPsdPoint> = emptyList(),
    val readiness: EvaluationReadiness = noiseFloor.readiness,
    val streamTrapError: String? = noiseFloor.streamTrapError,
    val scanIntensity: RemoteScanIntensity = noiseFloor.scanIntensity
) {
    fun ageMs(nowEpochMs: Long = System.currentTimeMillis()): Long =
        (nowEpochMs - noiseFloor.scannedAtEpochMs).coerceAtLeast(0L)

    fun isExpired(ttlMs: Long = RemoteSpectrumSessionCache.DEFAULT_TTL_MS, nowEpochMs: Long = System.currentTimeMillis()): Boolean =
        ageMs(nowEpochMs) > ttlMs
}

/**
 * Strictly in-memory session cache for remote spectrum snapshots with TTL metadata (fixes L4).
 * Never persists credentials or tokens to disk, and is explicitly wiped by
 * [com.example.data.auth.TenantIsolationManager] on sign-out or tenant account switch.
 */
object RemoteSpectrumSessionCache {

    const val DEFAULT_TTL_MS = 5 * 60 * 1000L

    private val snapshots = ConcurrentHashMap<String, RemoteSpectrumResult>()

    private fun cacheKey(targetId: String, band: WifiBand): String = "${targetId.trim()}::${band.name}"

    fun put(result: RemoteSpectrumResult) {
        snapshots[cacheKey(result.targetId, result.band)] = result
    }

    fun get(targetId: String, band: WifiBand): RemoteSpectrumResult? {
        return snapshots[cacheKey(targetId, band)]
    }

    fun getIfFresh(
        targetId: String,
        band: WifiBand,
        ttlMs: Long = DEFAULT_TTL_MS,
        nowEpochMs: Long = System.currentTimeMillis()
    ): RemoteSpectrumResult? {
        val snap = snapshots[cacheKey(targetId, band)] ?: return null
        return if (!snap.isExpired(ttlMs, nowEpochMs)) snap else null
    }

    fun size(): Int = snapshots.size

    fun clearAll() {
        snapshots.clear()
    }
}
