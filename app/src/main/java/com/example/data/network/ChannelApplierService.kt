package com.example.data.network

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
 * Supported protocols:
 * 1. MikroTik RouterOS -> RouterOS API (`/interface/wireless/set` or `/interface/wifi/set`).
 * 2. Ubiquiti airOS -> SSH via main MikroTik `/system/ssh-exec` updating `/tmp/system.cfg` + `cfgmtd` + `rc.softrestart`.
 * 3. OpenWrt / Kasda -> SSH via main MikroTik `/system/ssh-exec` running `uci set wireless.radio0.channel` + `wifi reload`.
 * 4. Generic Web / Missing SSH credentials -> Safe browser fallback (`http://<IP>`) + auto-copy frequency to clipboard.
 */
object ChannelApplierService {

    fun buildOpenWrtChannelCommand(channel: Int): String {
        val safeChannel = channel.coerceIn(1, 196)
        return "uci set wireless.radio0.channel='$safeChannel' && uci commit wireless && wifi reload"
    }

    fun buildUbiquitiAirOsFrequencyCommand(frequencyMhz: Int): String {
        val safeFreq = frequencyMhz.coerceIn(2400, 6100)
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
        mainRouterProfile: RouterConnectionProfile?
    ): ChannelApplyResult = withContext(Dispatchers.IO) {
        val webUrl = buildDeviceWebUrl(device)
        val freqLabel = formatFrequencyLabel(channel, frequencyMhz)
        val copyText = "$frequencyMhz"

        if (device.ipAddress.isBlank()) {
            return@withContext ChannelApplyResult.Error(
                messageArabic = "عنوان IP غير محدد لهذا الجهاز.",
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

                val apiPort = device.managementPort.takeIf { it in 1..65535 } ?: 8728
                val client = MikrotikApiClient(
                    host = device.ipAddress.trim(),
                    apiPort = apiPort,
                    httpPort = device.webManagementPort.takeIf { it in 1..65535 } ?: 80,
                    username = effectiveUser,
                    password = effectivePassword
                )
                client.setWirelessFrequency(
                    frequencyMhz = frequencyMhz,
                    preferredInterface = device.interfaceName.takeIf {
                        it.isNotBlank() && !it.startsWith("bridge", ignoreCase = true)
                    }
                ).fold(
                    onSuccess = { msg ->
                        ChannelApplyResult.Success(
                            messageArabic = "تم تطبيق القناة $channel ($frequencyMhz MHz) على (${device.name}) بنجاح.\n$msg",
                            updatedFrequencyLabel = freqLabel
                        )
                    },
                    onFailure = { err ->
                        ChannelApplyResult.Error(
                            messageArabic = "تعذر تطبيق التردد عبر MikroTik API: ${err.localizedMessage ?: "فشل الاتصال"}",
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

                if (mainRouterProfile == null || mainRouterProfile.host.isBlank()) {
                    return@withContext ChannelApplyResult.RequiresWebFallback(
                        reasonArabic = "لا يوجد راوتر MikroTik رئيسي متصل لتمرير أمر SSH عبر `/system ssh-exec` إلى السابنت المعزول. يمكنك فتح الجهاز في المتصفح وتطبيق التردد المنسوخ.",
                        webUrl = webUrl,
                        frequencyCopyText = copyText
                    )
                }

                val sshCommand = if (device.vendor == DeviceVendorProtocol.OPENWRT_KASDA) {
                    buildOpenWrtChannelCommand(channel)
                } else {
                    buildUbiquitiAirOsFrequencyCommand(frequencyMhz)
                }

                val routerClient = MikrotikApiClient(
                    host = mainRouterProfile.host.trim(),
                    apiPort = mainRouterProfile.apiPort.takeIf { it in 1..65535 } ?: 8728,
                    httpPort = mainRouterProfile.webPort.takeIf { it in 1..65535 } ?: 80,
                    username = mainRouterProfile.username.ifBlank { "admin" },
                    password = mainRouterProfile.password
                )

                val sshPort = device.managementPort.takeIf { it in 1..65535 } ?: 22
                routerClient.executeSshExecOnRouter(
                    targetHost = device.ipAddress.trim(),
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
                        ChannelApplyResult.Error(
                            messageArabic = "فشل تنفيذ أمر SSH على (${device.name}): ${err.localizedMessage ?: "تعذر الاتصال"}",
                            webUrl = webUrl,
                            frequencyCopyText = copyText
                        )
                    }
                )
            }
        }
    }
}
