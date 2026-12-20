package com.example.data.network

import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.PrivateIpGuard
import com.example.data.wifi.remote.RemoteSecretSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface ChannelApplyResult {
    data class Success(
        val messageArabic: String,
        val updatedFrequencyLabel: String
    ) : ChannelApplyResult

    data class RequiresWebFallback(
        val reasonArabic: String,
        val webUrl: String,
        val frequencyCopyText: String
    ) : ChannelApplyResult

    data class Error(
        val messageArabic: String,
        val webUrl: String,
        val frequencyCopyText: String
    ) : ChannelApplyResult
}

/**
 * Remote channel/frequency applier engine for ISP sectors and Access Points.
 *
 * Security invariants enforced unconditionally:
 * - Strict RFC1918 IPv4 enforcement via [PrivateIpGuard.requirePrivateIpv4] on target and router.
 * - Strict wireless interface name allowlist via [PrivateIpGuard.requireSafeInterfaceName].
 * - Zero secrets exposed in UI/error messages via [RemoteSecretSanitizer].
 *
 * Supported protocols:
 * 1. MikroTik RouterOS -> RouterOS API (`/interface/wireless/set` or `/interface/wifi/set`).
 * 2. Ubiquiti airOS -> SSH via main MikroTik `/system/ssh-exec` updating `/tmp/system.cfg` + `cfgmtd` + `rc.softrestart`.
 * 3. OpenWrt / Kasda -> SSH via main MikroTik `/system/ssh-exec` running `uci set wireless.<radio>.channel` + `wifi reload`.
 * 4. Generic Web / Missing SSH credentials -> Safe browser fallback (`http://<LAN_IP>`) + auto-copy frequency to clipboard.
 */
object ChannelApplierService {

    private val SAFE_RADIO_SECTION_REGEX = Regex("^radio[0-3]$")

    fun resolveOpenWrtRadioSection(
        band: WifiBand? = null,
        preferredInterface: String? = null
    ): String {
        val iface = preferredInterface?.trim().orEmpty().lowercase()
        return when {
            iface.contains("radio1") || iface.contains("phy1") || iface.contains("wlan1") || iface.contains("rai") -> "radio1"
            iface.contains("radio2") || iface.contains("phy2") || iface.contains("wlan2") -> "radio2"
            iface.contains("radio0") || iface.contains("phy0") || iface.contains("wlan0") -> "radio0"
            band == WifiBand.BAND_5_GHZ -> "radio1"
            else -> "radio0"
        }
    }

    fun buildOpenWrtChannelCommand(channel: Int): String {
        return buildOpenWrtChannelCommand(channel = channel, radioSection = "radio0")
    }

    fun buildOpenWrtChannelCommand(channel: Int, radioSection: String): String {
        val safeChannel = channel.coerceIn(1, 196)
        val cleanSection = radioSection.trim().lowercase().takeIf { SAFE_RADIO_SECTION_REGEX.matches(it) } ?: "radio0"
        return "uci set wireless.$cleanSection.channel='$safeChannel' && uci commit wireless && wifi reload"
    }

    fun buildUbiquitiAirOsFrequencyCommand(frequencyMhz: Int): String {
        val safeFreq = frequencyMhz.coerceIn(2300, 6150)
        return "sed -i 's/^radio\\.1\\.freq=.*/radio.1.freq=$safeFreq/' /tmp/system.cfg && " +
            "(grep -q '^radio\\.1\\.freq=' /tmp/system.cfg || echo 'radio.1.freq=$safeFreq' >> /tmp/system.cfg) && " +
            "cfgmtd -w -p /etc/ && /usr/etc/rc.d/rc.softrestart save"
    }

    fun buildDeviceWebUrl(device: NetworkDevice): String {
        val cleanIp = device.ipAddress.trim()
        val portSuffix = if (device.webManagementPort != 80 && device.webManagementPort > 0) {
            ":${device.webManagementPort}"
        } else {
            ""
        }
        return "http://$cleanIp$portSuffix"
    }

    fun formatFrequencyLabel(channel: Int, frequencyMhz: Int): String {
        return "$frequencyMhz MHz (CH $channel)"
    }

    suspend fun applyChannel(
        device: NetworkDevice,
        channel: Int,
        frequencyMhz: Int,
        mainRouterProfile: RouterConnectionProfile?,
        preferredInterfaceOverride: String? = null,
        band: WifiBand? = null,
        widthMhz: Int? = null,
        extensionLayout: String? = null,
        detectedDeviceBand: WifiBand? = null,
        requireKnownBand: Boolean = false
    ): ChannelApplyResult = withContext(Dispatchers.IO) {
        val webUrl = buildDeviceWebUrl(device)
        val freqLabel = formatFrequencyLabel(channel, frequencyMhz)
        val copyText = "$frequencyMhz"

        if (device.ipAddress.isBlank()) {
            return@withContext ChannelApplyResult.Error(
                messageArabic = "عنوان IP غير محدد لهذا الجهاز.",
                webUrl = "",
                frequencyCopyText = copyText
            )
        }

        val safeDeviceIp = try {
            PrivateIpGuard.requirePrivateIpv4(device.ipAddress)
        } catch (sec: SecurityException) {
            return@withContext ChannelApplyResult.Error(
                messageArabic = sec.message
                    ?: "تم رفض التطبيق أمنياً: يُسمح بتعديل القنوات فقط على عناوين الشبكة المحلية الخاصة (RFC1918).",
                webUrl = "",
                frequencyCopyText = copyText
            )
        }

        val explicitOverride = preferredInterfaceOverride?.trim().orEmpty()
        if (explicitOverride.isNotBlank() &&
            com.example.domain.wifi.WirelessInterfaceSanitizer.containsShellInjection(explicitOverride)
        ) {
            try {
                PrivateIpGuard.requireSafeInterfaceName(explicitOverride)
            } catch (sec: SecurityException) {
                return@withContext ChannelApplyResult.Error(
                    messageArabic = sec.message ?: "اسم الواجهة اللاسلكية غير صالح أمنياً.",
                    webUrl = webUrl,
                    frequencyCopyText = copyText
                )
            }
        }

        val sanitizedCandidate = com.example.domain.wifi.WirelessInterfaceSanitizer.pick(explicitOverride)
            ?: com.example.domain.wifi.WirelessInterfaceSanitizer.pick(device.wirelessInterface)
        val safeInterfaceName = if (sanitizedCandidate != null) {
            try {
                PrivateIpGuard.requireSafeInterfaceName(sanitizedCandidate)
            } catch (sec: SecurityException) {
                return@withContext ChannelApplyResult.Error(
                    messageArabic = sec.message ?: "اسم الواجهة اللاسلكية غير صالح أمنياً.",
                    webUrl = webUrl,
                    frequencyCopyText = copyText
                )
            }
        } else {
            null
        }

        // Phase 3 Logic Layer Guard: Reject band mismatch early for ALL vendors before any network call
        val bandError = com.example.domain.wifi.SectorBandCompat.validateApplyBand(
            device = device,
            targetFrequencyMhz = frequencyMhz,
            detectedBand = detectedDeviceBand,
            detectedInterfaceName = safeInterfaceName,
            requireKnownBand = requireKnownBand
        )
        if (bandError != null) {
            return@withContext ChannelApplyResult.Error(
                messageArabic = bandError,
                webUrl = webUrl,
                frequencyCopyText = copyText
            )
        }

        when (device.vendor) {
            DeviceVendorProtocol.GENERIC_WEB -> {
                ChannelApplyResult.RequiresWebFallback(
                    reasonArabic = "هذا الجهاز مضبوط بنمط (جهاز عام Web). افتح لوحة التحكم بالمتصفح والصق التردد الجديد ($freqLabel).",
                    webUrl = webUrl,
                    frequencyCopyText = copyText
                )
            }

            DeviceVendorProtocol.MIKROTIK_ROUTEROS -> {
                val effectiveUser = device.credentials.trim().ifBlank {
                    mainRouterProfile?.username?.trim().orEmpty().ifBlank { "admin" }
                }
                val effectivePassword = device.password.ifBlank {
                    mainRouterProfile?.password.orEmpty()
                }
                if (effectivePassword.isBlank() && device.password.isBlank() && mainRouterProfile == null) {
                    return@withContext ChannelApplyResult.RequiresWebFallback(
                        reasonArabic = "لم يتم إدخال كلمة مرور API لجهاز MikroTik. يمكنك ضبطها من بطاقة الجهاز أو فتح المتصفح.",
                        webUrl = webUrl,
                        frequencyCopyText = copyText
                    )
                }

                val apiPort = PrivateIpGuard.requireValidPort(device.managementPort, 8728)
                val client = com.example.data.network.remote.MikrotikClientFactory.createForLanDevice(
                    deviceIp = safeDeviceIp,
                    apiPort = apiPort,
                    httpPort = PrivateIpGuard.requireValidPort(device.webManagementPort, 80),
                    username = effectiveUser,
                    password = effectivePassword,
                    mainRouterProfile = mainRouterProfile
                )
                client.applyWirelessChannelPlan(
                    frequencyMhz = frequencyMhz,
                    band = band ?: com.example.data.wifi.RfMath.frequencyToBand(frequencyMhz),
                    widthMhz = widthMhz,
                    extensionLayout = extensionLayout,
                    preferredInterface = safeInterfaceName
                ).fold(
                    onSuccess = { msg ->
                        ChannelApplyResult.Success(
                            messageArabic = "تم تطبيق القناة $channel ($frequencyMhz MHz) على (${device.name}) بنجاح.\n$msg",
                            updatedFrequencyLabel = freqLabel
                        )
                    },
                    onFailure = { err ->
                        val sanitized = RemoteSecretSanitizer.sanitizeErrorMessage(
                            err,
                            listOfNotNull(effectivePassword.takeIf { it.isNotBlank() })
                        )
                        ChannelApplyResult.Error(
                            messageArabic = "تعذر تطبيق التردد عبر MikroTik API: $sanitized",
                            webUrl = webUrl,
                            frequencyCopyText = copyText
                        )
                    }
                )
            }

            DeviceVendorProtocol.UBIQUITI_AIROS,
            DeviceVendorProtocol.OPENWRT_KASDA -> {
                val sshUser = device.credentials.trim()
                val sshPass = device.password
                if (sshUser.isBlank() || sshPass.isBlank()) {
                    return@withContext ChannelApplyResult.RequiresWebFallback(
                        reasonArabic = "بيانات الدخول (المستخدم أو كلمة المرور المشفرة) غير متوفرة لجلسة SSH على (${device.name}). افتح صفحة الجهاز بالمتصفح واستخدم التردد المنسوخ ($freqLabel).",
                        webUrl = webUrl,
                        frequencyCopyText = copyText
                    )
                }

                if (mainRouterProfile == null || (mainRouterProfile.host.isBlank() && !mainRouterProfile.hasCloudRelayConfig)) {
                    return@withContext ChannelApplyResult.RequiresWebFallback(
                        reasonArabic = "لا يوجد راوتر MikroTik رئيسي متصل لتمرير أمر SSH عبر `/system ssh-exec` إلى السابنت المعزول. يمكنك فتح الجهاز في المتصفح وتطبيق التردد المنسوخ.",
                        webUrl = webUrl,
                        frequencyCopyText = copyText
                    )
                }

                val routerClient = if (mainRouterProfile.hasCloudRelayConfig) {
                    com.example.data.network.remote.MikrotikClientFactory.createForProfile(mainRouterProfile)
                } else {
                    val safeRouterHost = try {
                        PrivateIpGuard.requirePrivateIpv4(mainRouterProfile.host)
                    } catch (sec: SecurityException) {
                        return@withContext ChannelApplyResult.Error(
                            messageArabic = sec.message
                                ?: "تم رفض الاتصال أمنياً: عنوان الراوتر الرئيسي يجب أن يكون ضمن الشبكة المحلية الخاصة (RFC1918).",
                            webUrl = webUrl,
                            frequencyCopyText = copyText
                        )
                    }
                    MikrotikApiClient(
                        host = safeRouterHost,
                        apiPort = PrivateIpGuard.requireValidPort(mainRouterProfile.apiPort, 8728),
                        httpPort = PrivateIpGuard.requireValidPort(mainRouterProfile.webPort, 80),
                        username = mainRouterProfile.username.ifBlank { "admin" },
                        password = mainRouterProfile.password
                    )
                }

                val sshCommand = if (device.vendor == DeviceVendorProtocol.OPENWRT_KASDA) {
                    val radioSection = resolveOpenWrtRadioSection(
                        band = band ?: if (frequencyMhz >= 4900 || channel > 14) WifiBand.BAND_5_GHZ else WifiBand.BAND_2_4_GHZ,
                        preferredInterface = safeInterfaceName
                    )
                    buildOpenWrtChannelCommand(channel = channel, radioSection = radioSection)
                } else {
                    buildUbiquitiAirOsFrequencyCommand(frequencyMhz)
                }

                val sshPort = PrivateIpGuard.requireValidPort(device.managementPort, 22)
                routerClient.executeSshExecOnRouter(
                    targetHost = safeDeviceIp,
                    targetPort = sshPort,
                    targetUser = sshUser,
                    targetPassword = sshPass,
                    command = sshCommand
                ).fold(
                    onSuccess = {
                        ChannelApplyResult.Success(
                            messageArabic = "تم إرسال أمر تحديث القناة $channel ($frequencyMhz MHz) إلى (${device.name}) عبر SSH بنجاح. سيعود البث خلال 5 ثوانٍ.",
                            updatedFrequencyLabel = freqLabel
                        )
                    },
                    onFailure = { err ->
                        val sanitized = RemoteSecretSanitizer.sanitizeErrorMessage(
                            err,
                            listOfNotNull(
                                sshPass.takeIf { it.isNotBlank() },
                                mainRouterProfile.password.takeIf { it.isNotBlank() }
                            )
                        )
                        ChannelApplyResult.Error(
                            messageArabic = "فشل تنفيذ أمر SSH على (${device.name}): $sanitized",
                            webUrl = webUrl,
                            frequencyCopyText = copyText
                        )
                    }
                )
            }
        }
    }
}
