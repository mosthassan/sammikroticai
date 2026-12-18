package com.example.data.wifi.remote

import androidx.annotation.Keep
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterConnectionProfile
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
                preferredInterface = device.interfaceName.trim(),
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
    val txCcqPercent: Int? = null,
    val channelUtilizationPercent: Int? = null,
    val neighborCount: Int = 0,
    val transportPath: RemoteScanTransportPath,
    val scannedAtEpochMs: Long = System.currentTimeMillis(),
    val statusNoteArabic: String = ""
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
    val detectedInterfaces: List<String> = emptyList()
)

/**
 * Strictly in-memory session cache for remote spectrum snapshots.
 * Never persists credentials or tokens to disk, and is explicitly wiped by
 * [com.example.data.auth.TenantIsolationManager] on sign-out or tenant account switch.
 */
object RemoteSpectrumSessionCache {

    private val snapshots = ConcurrentHashMap<String, RemoteSpectrumResult>()

    private fun cacheKey(targetId: String, band: WifiBand): String = "${targetId.trim()}::${band.name}"

    fun put(result: RemoteSpectrumResult) {
        snapshots[cacheKey(result.targetId, result.band)] = result
    }

    fun get(targetId: String, band: WifiBand): RemoteSpectrumResult? {
        return snapshots[cacheKey(targetId, band)]
    }

    fun size(): Int = snapshots.size

    fun clearAll() {
        snapshots.clear()
    }
}
