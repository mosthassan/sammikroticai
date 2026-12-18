package com.example.data.wifi.remote

import com.example.data.auth.AppUserRole
import com.example.data.auth.RoleAccessPolicy
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.RouterConnectionProfile
import com.example.data.wifi.WifiBand
import kotlinx.coroutines.CancellationException

/**
 * Unified entry point for Remote Spectrum & Noise Analysis across MikroTik, OpenWrt, and Ubiquiti.
 *
 * Security invariants enforced unconditionally on every call:
 * 1. RBAC: Strictly restricted to [AppUserRole.NETWORK_OWNER] via [RoleAccessPolicy].
 * 2. Private LAN only: Enforces [PrivateIpGuard.requirePrivateIpv4] (RFC1918) before any I/O.
 * 3. Secret hygiene: Strips passwords/session tokens/cookies from any thrown error messages.
 * 4. Tenant-safe memory cache: Stores sanitized snapshots in [RemoteSpectrumSessionCache].
 */
object RemoteSpectrumProvider {

    suspend fun scanRemoteDevice(
        target: RemoteScanTarget,
        band: WifiBand,
        activeRole: AppUserRole,
        mainRouterProfile: RouterConnectionProfile? = null,
        httpTransport: LanHttpTransport = PrivateLanHttpClient,
        preferredInterfaceOverride: String? = null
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

        return try {
            PrivateIpGuard.requirePrivateIpv4(target.ipAddress)
            val safeOverride = preferredInterfaceOverride?.trim()?.takeIf { it.isNotBlank() }?.let {
                PrivateIpGuard.requireSafeInterfaceName(it)
            }
            val effectiveTarget = if (safeOverride != null) {
                target.copy(preferredInterface = safeOverride)
            } else {
                target
            }

            val effectiveTransport = if (httpTransport === PrivateLanHttpClient && mainRouterProfile?.hasCloudRelayConfig == true) {
                com.example.data.network.remote.MikrotikClientFactory.resolveLanHttpTransport(mainRouterProfile)
            } else {
                httpTransport
            }

            val result = when (effectiveTarget.vendor) {
                DeviceVendorProtocol.MIKROTIK_ROUTEROS -> {
                    MikrotikRemoteSpectrumAdapter.scan(
                        target = effectiveTarget,
                        band = band,
                        durationMs = 3_500L,
                        mainRouterProfile = mainRouterProfile
                    )
                }
                DeviceVendorProtocol.OPENWRT_KASDA -> {
                    OpenWrtUbusSpectrumAdapter.scan(
                        target = effectiveTarget,
                        band = band,
                        mainRouterProfile = mainRouterProfile,
                        httpTransport = effectiveTransport
                    )
                }
                DeviceVendorProtocol.UBIQUITI_AIROS -> {
                    UbiquitiAirOsSpectrumAdapter.scan(
                        target = effectiveTarget,
                        band = band,
                        mainRouterProfile = mainRouterProfile,
                        httpTransport = effectiveTransport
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
