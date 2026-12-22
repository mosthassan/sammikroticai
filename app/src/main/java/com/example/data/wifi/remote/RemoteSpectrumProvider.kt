package com.example.data.wifi.remote

import com.example.data.auth.AppUserRole
import com.example.data.auth.RoleAccessPolicy
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.RouterConnectionProfile
import com.example.data.wifi.WifiBand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Unified entry point for Remote Spectrum & Noise Analysis across MikroTik, OpenWrt, and Ubiquiti.
 *
 * Security invariants enforced unconditionally on every call:
 * 1. RBAC: Strictly restricted to [AppUserRole.NETWORK_OWNER] via [RoleAccessPolicy].
 * 2. Private LAN only: Enforces [PrivateIpGuard.requirePrivateIpv4] (RFC1918) before any I/O.
 * 3. Secret hygiene: Strips passwords/session tokens/cookies from any thrown error messages.
 * 4. Per-target serialization (fixes L2): Uses a per-[targetId] [Mutex] so `/cancel` completes
 *    cleanly before a subsequent scan opens a new session on the same device.
 * 5. Tenant-safe memory cache: Stores sanitized snapshots in [RemoteSpectrumSessionCache].
 */
object RemoteSpectrumProvider {

    private val targetMutexes = ConcurrentHashMap<String, Mutex>()

    private fun mutexFor(targetId: String): Mutex =
        targetMutexes.computeIfAbsent(targetId.trim().ifBlank { "default" }) { Mutex() }

    suspend fun scanRemoteDevice(
        target: RemoteScanTarget,
        band: WifiBand,
        activeRole: AppUserRole,
        mainRouterProfile: RouterConnectionProfile? = null,
        httpTransport: LanHttpTransport = PrivateLanHttpClient,
        preferredInterfaceOverride: String? = null,
        scanIntensity: RemoteScanIntensity = RemoteScanIntensity.SAFE_PASSIVE,
        includeNeighborScan: Boolean = true,
        includeSpectralScan: Boolean = false
    ): Result<RemoteSpectrumResult> {
        if (!RoleAccessPolicy.canAccessRemoteSpectrum(activeRole)) {
            return Result.failure(
                SecurityException("ميزة فحص الطيف عن بُعد حصرية لمالك الشبكة (NETWORK_OWNER) فقط.")
            )
        }

        val sensitiveTokens = listOfNotNull(
            target.resolveCredentialPassword().takeIf { it.isNotBlank() },
            mainRouterProfile?.password?.takeIf { it.isNotBlank() }
        )

        val mutex = mutexFor(target.id)
        return mutex.withLock {
            try {
                PrivateIpGuard.requirePrivateIpv4(target.ipAddress)
                val pickedInterface = com.example.domain.wifi.WirelessInterfaceSanitizer.pick(preferredInterfaceOverride)
                    ?: com.example.domain.wifi.WirelessInterfaceSanitizer.pick(target.preferredInterface)
                val safeInterface = pickedInterface?.let {
                    PrivateIpGuard.requireSafeInterfaceName(it)
                }.orEmpty()
                val effectiveTarget = target.copy(preferredInterface = safeInterface)

                val isCloudRelay = mainRouterProfile?.hasCloudRelayConfig == true
                val effectiveTransport = if (httpTransport === PrivateLanHttpClient && isCloudRelay) {
                    com.example.data.network.remote.MikrotikClientFactory.resolveLanHttpTransport(mainRouterProfile)
                } else {
                    httpTransport
                }

                val baseDurationMs = when (band) {
                    WifiBand.BAND_2_4_GHZ, WifiBand.SUPERCHANNEL_2G -> 5_000L
                    else -> 6_500L
                }
                val durationMs = if (isCloudRelay) baseDurationMs + 1_500L else baseDurationMs

                val result = when (effectiveTarget.vendor) {
                    DeviceVendorProtocol.MIKROTIK_ROUTEROS -> {
                        MikrotikRemoteSpectrumAdapter.scan(
                            target = effectiveTarget,
                            band = band,
                            durationMs = durationMs,
                            mainRouterProfile = mainRouterProfile,
                            scanIntensity = scanIntensity,
                            includeNeighborScan = includeNeighborScan,
                            includeSpectralScan = includeSpectralScan
                        )
                    }
                    DeviceVendorProtocol.OPENWRT_KASDA -> {
                        OpenWrtUbusSpectrumAdapter.scan(
                            target = effectiveTarget,
                            band = band,
                            mainRouterProfile = mainRouterProfile,
                            httpTransport = effectiveTransport,
                            scanIntensity = scanIntensity
                        )
                    }
                    DeviceVendorProtocol.UBIQUITI_AIROS -> {
                        UbiquitiAirOsSpectrumAdapter.scan(
                            target = effectiveTarget,
                            band = band,
                            mainRouterProfile = mainRouterProfile,
                            httpTransport = effectiveTransport,
                            scanIntensity = scanIntensity
                        )
                    }
                    DeviceVendorProtocol.GENERIC_WEB -> {
                        throw IllegalArgumentException(
                            "نوع الجهاز محدد كـ (جهاز عام). يرجى تحديد نوع النظام (MikroTik أو OpenWrt أو Ubiquiti) من شاشة الأجهزة لتفعيل الفحص عن بُعد."
                        )
                    }
                }

                RemoteSpectrumSessionCache.put(result)
                Result.success(result)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                val safeMsg = RemoteSecretSanitizer.sanitizeErrorMessage(e, sensitiveTokens)
                Result.failure(
                    if (e is SecurityException) SecurityException(safeMsg) else IllegalStateException(safeMsg)
                )
            }
        }
    }
}
