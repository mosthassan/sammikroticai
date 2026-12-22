package com.example.data.wifi.remote

import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.MikrotikApiClient
import com.example.data.network.RouterConnectionProfile
import com.example.data.wifi.EvaluationReadiness
import com.example.data.wifi.RfMath
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import com.example.data.wifi.WifiSecurityType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Pure JSON-RPC & CLI parser for OpenWrt wireless devices (Kasda KT, 360T7M, Xiaomi, GL.iNet, etc.)
 * using standard `/ubus` endpoints (`session.login`, `iwinfo.devices`, `iwinfo.info`, `iwinfo.scan`,
 * `session.destroy`).
 */
object OpenWrtUbusParser {

    const val ZERO_SESSION_ID = "00000000000000000000000000000000"

    fun buildLoginRequest(username: String, password: String, requestId: Int = 1): String {
        val params = JSONArray()
            .put(ZERO_SESSION_ID)
            .put("session")
            .put("login")
            .put(
                JSONObject()
                    .put("username", username)
                    .put("password", password)
            )
        return buildRpcEnvelope(requestId, params)
    }

    fun buildDevicesRequest(sessionId: String, requestId: Int = 2): String {
        val params = JSONArray()
            .put(sessionId)
            .put("iwinfo")
            .put("devices")
            .put(JSONObject())
        return buildRpcEnvelope(requestId, params)
    }

    fun buildInfoRequest(sessionId: String, deviceInterface: String, requestId: Int = 3): String {
        val safeDev = PrivateIpGuard.requireSafeInterfaceName(deviceInterface)
        val params = JSONArray()
            .put(sessionId)
            .put("iwinfo")
            .put("info")
            .put(JSONObject().put("device", safeDev))
        return buildRpcEnvelope(requestId, params)
    }

    fun buildScanRequest(sessionId: String, deviceInterface: String, requestId: Int = 4): String {
        val safeDev = PrivateIpGuard.requireSafeInterfaceName(deviceInterface)
        val params = JSONArray()
            .put(sessionId)
            .put("iwinfo")
            .put("scan")
            .put(JSONObject().put("device", safeDev))
        return buildRpcEnvelope(requestId, params)
    }

    fun buildLogoutRequest(sessionId: String, requestId: Int = 99): String {
        val params = JSONArray()
            .put(sessionId)
            .put("session")
            .put("destroy")
            .put(JSONObject())
        return buildRpcEnvelope(requestId, params)
    }

    private fun buildRpcEnvelope(requestId: Int, params: JSONArray): String {
        return JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", requestId)
            .put("method", "call")
            .put("params", params)
            .toString()
    }

    /**
     * Unwraps the standard OpenWrt ubus JSON-RPC response: `{"result":[0, { ... }]}`.
     */
    fun extractUbusResultObject(rawJson: String): JSONObject? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val resultArray = root.optJSONArray("result") ?: return null
        if (resultArray.length() < 2) return null
        val statusCode = resultArray.optInt(0, -1)
        if (statusCode != 0) return null
        return resultArray.optJSONObject(1)
    }

    fun parseLoginSessionId(rawJson: String): String? {
        val data = extractUbusResultObject(rawJson) ?: return null
        return data.optString("ubus_rpc_session", "")
            .trim()
            .takeIf { it.isNotEmpty() && it != ZERO_SESSION_ID }
    }

    fun parseDevicesList(rawJson: String): List<String> {
        val data = extractUbusResultObject(rawJson) ?: runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = data.optJSONArray("devices") ?: return emptyList()
        val result = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val dev = arr.optString(i, "").trim()
            if (PrivateIpGuard.isValidWirelessInterfaceName(dev)) {
                result.add(dev)
            }
        }
        return result
    }

    data class ParsedOpenWrtRadioInfo(
        val interfaceName: String,
        val noiseFloorDbm: Int?,
        val frequencyMhz: Int?,
        val channel: Int?,
        val channelWidthMhz: Int?,
        val qualityPercent: Int?,
        val band: WifiBand?,
        val countryCode: String? = null,
        val bssid: String? = null
    )

    fun parseIwinfoInfo(interfaceName: String, infoObj: JSONObject): ParsedOpenWrtRadioInfo {
        val freq = infoObj.optInt("frequency", 0).takeIf { RfMath.isSupportedRfFrequency(it) }
        val channel = infoObj.optInt("channel", 0).takeIf { it > 0 }
            ?: freq?.let { RfMath.frequencyToStandardChannel(it) }
        val resolvedFreq = freq ?: channel?.let { ch ->
            val inferredBand = if (ch <= 14) WifiBand.BAND_2_4_GHZ else WifiBand.BAND_5_GHZ
            WifiFrequencyHelper.channelToFrequency(ch, inferredBand)
        }
        val noise = if (infoObj.has("noise") && !infoObj.isNull("noise")) {
            infoObj.optInt("noise", 0).takeIf { it in -125..-30 }
        } else null
        val width = parseHtModeWidth(infoObj.optString("htmode", ""))
        val quality = infoObj.optInt("quality", -1)
        val qualityMax = infoObj.optInt("quality_max", -1)
        val qualityPercent = if (quality >= 0 && qualityMax > 0) {
            ((quality * 100.0) / qualityMax).toInt().coerceIn(0, 100)
        } else null
        val band = resolvedFreq?.let { RfMath.frequencyToBand(it) }
        val country = infoObj.optString("country", "").trim().takeIf { it.isNotEmpty() && it != "00" }
        val bssid = infoObj.optString("bssid", infoObj.optString("mac", ""))
            .trim()
            .uppercase(Locale.ROOT)
            .takeIf { it.length >= 12 && it != "00:00:00:00:00:00" }

        return ParsedOpenWrtRadioInfo(
            interfaceName = interfaceName,
            noiseFloorDbm = noise,
            frequencyMhz = resolvedFreq,
            channel = channel,
            channelWidthMhz = width,
            qualityPercent = qualityPercent,
            band = band,
            countryCode = country,
            bssid = bssid
        )
    }

    fun parseIwinfoScan(
        scanObj: JSONObject,
        fallbackBand: WifiBand,
        scannedAtEpochMs: Long = System.currentTimeMillis()
    ): List<WifiAccessPoint> {
        val results = scanObj.optJSONArray("results") ?: return emptyList()
        val aps = mutableListOf<WifiAccessPoint>()
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val ssid = item.optString("ssid", "").trim()
            val bssid = item.optString("bssid", "").trim().uppercase(Locale.ROOT)
            if (bssid.isBlank()) continue

            val rawChannel = item.optInt("channel", 0)
            val rawFreq = item.optInt("frequency", 0).takeIf { RfMath.isSupportedRfFrequency(it) }
            val band = when {
                rawFreq != null -> RfMath.frequencyToBand(rawFreq)
                rawChannel in 1..14 -> WifiBand.BAND_2_4_GHZ
                rawChannel in 32..177 -> WifiBand.BAND_5_GHZ
                else -> fallbackBand
            }
            val channel = when {
                rawChannel > 0 -> rawChannel
                rawFreq != null -> RfMath.frequencyToStandardChannel(rawFreq) ?: 0
                else -> 0
            }
            val freqMhz = rawFreq ?: if (channel > 0) WifiFrequencyHelper.channelToFrequency(channel, band) else null
            if (freqMhz == null) continue

            // M8 fix: never fabricate -85 dBm when signal is absent
            val hasMeasuredSignal = item.has("signal") && !item.isNull("signal")
            val rssi = if (hasMeasuredSignal) item.optInt("signal", -100).coerceIn(-110, -20) else -100
            val htOperation = item.optJSONObject("ht_operation")
            val vhtOperation = item.optJSONObject("vht_operation")
            val width = when {
                vhtOperation != null && vhtOperation.optInt("channel_width", 0) >= 160 -> 160
                vhtOperation != null && vhtOperation.optInt("channel_width", 0) >= 80 -> 80
                htOperation != null && htOperation.optString("secondary_channel_offset", "no_secondary") != "no_secondary" -> 40
                else -> parseHtModeWidth(item.optString("htmode", "")) ?: 20
            }

            val security = parseOpenWrtEncryption(item.optJSONObject("encryption"))
            aps.add(
                WifiAccessPoint(
                    ssid = ssid,
                    bssid = bssid,
                    frequencyMhz = freqMhz,
                    channel = channel,
                    channelWidthMhz = width,
                    rssiDbm = rssi,
                    hasMeasuredRssi = hasMeasuredSignal,
                    band = band,
                    securityType = security,
                    capabilities = security.displayName,
                    timestamp = scannedAtEpochMs,
                    centerFreq0Mhz = RfMath.resolveCenterFreq0Mhz(freqMhz, width)
                )
            )
        }
        return aps.sortedByDescending { if (it.hasMeasuredRssi) it.rssiDbm else -999 }
    }

    /**
     * Parses plain-text `iwinfo <dev> scan` fallback output when `ubus call iwinfo scan` is unavailable.
     */
    fun parseIwinfoCliScanText(
        rawText: String,
        fallbackBand: WifiBand,
        scannedAtEpochMs: Long = System.currentTimeMillis()
    ): List<WifiAccessPoint> {
        if (rawText.isBlank()) return emptyList()
        val blocks = rawText.split(Regex("""(?=Cell\s+\d+\s+-\s+Address:)"""))
        val aps = mutableListOf<WifiAccessPoint>()
        for (block in blocks) {
            val bssid = Regex("""Address:\s*([0-9A-Fa-f:]{17})""").find(block)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
                ?: continue
            val ssid = Regex("""ESSID:\s*"([^"]*)"""").find(block)?.groupValues?.get(1).orEmpty()
            val channel = Regex("""Channel:\s*(\d+)""").find(block)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            // M8 fix: track whether signal was actually measured instead of fabricating -85 dBm
            val measuredSignal = Regex("""Signal:\s*(-\d+)\s*dBm""").find(block)?.groupValues?.get(1)?.toIntOrNull()
            val band = if (channel <= 14) WifiBand.BAND_2_4_GHZ else WifiBand.BAND_5_GHZ
            val freqMhz = WifiFrequencyHelper.channelToFrequency(channel, band) ?: continue
            val encLine = Regex("""Encryption:\s*([^\n]+)""").find(block)?.groupValues?.get(1).orEmpty()
            aps.add(
                WifiAccessPoint(
                    ssid = ssid,
                    bssid = bssid,
                    frequencyMhz = freqMhz,
                    channel = channel,
                    channelWidthMhz = 20,
                    rssiDbm = (measuredSignal ?: -100).coerceIn(-110, -20),
                    hasMeasuredRssi = measuredSignal != null,
                    band = band,
                    securityType = WifiFrequencyHelper.parseSecurityType(encLine),
                    capabilities = encLine.ifBlank { "OPEN" },
                    timestamp = scannedAtEpochMs
                )
            )
        }
        return aps.sortedByDescending { if (it.hasMeasuredRssi) it.rssiDbm else -999 }
    }

    private fun parseOpenWrtEncryption(encObj: JSONObject?): WifiSecurityType {
        if (encObj == null || !encObj.optBoolean("enabled", false)) return WifiSecurityType.OPEN
        val auth = encObj.optJSONArray("authentication")?.toString().orEmpty().uppercase(Locale.ROOT)
        val wpaArr = encObj.optJSONArray("wpa")
        val wpaVersions = mutableSetOf<Int>()
        if (wpaArr != null) {
            for (i in 0 until wpaArr.length()) {
                wpaVersions.add(wpaArr.optInt(i, 0))
            }
        }
        return when {
            auth.contains("SAE") || 3 in wpaVersions -> WifiSecurityType.WPA3
            auth.contains("802.1X") || auth.contains("EAP") -> WifiSecurityType.ENTERPRISE
            2 in wpaVersions -> WifiSecurityType.WPA2
            1 in wpaVersions -> WifiSecurityType.WPA
            encObj.optBoolean("wep", false) -> WifiSecurityType.WEP
            else -> WifiSecurityType.WPA2
        }
    }

    private fun parseHtModeWidth(htmode: String): Int? {
        val upper = htmode.uppercase(Locale.ROOT)
        return when {
            upper.contains("160") -> 160
            upper.contains("80") -> 80
            upper.contains("40") -> 40
            upper.contains("20") -> 20
            else -> null
        }
    }
}

/**
 * Pure-Kotlin OpenWrt remote spectrum adapter (Kasda KT, 360T7M, Xiaomi, etc.).
 * 1. Primary path: Direct LAN RFC1918 HTTP JSON-RPC via `/ubus` (`iwinfo.info` + `iwinfo.scan`),
 *    closing the `ubus_rpc_session` via `session.destroy` in `finally`.
 * 2. Automatic fallback path: When direct LAN access fails (isolated management subnet behind MikroTik)
 *    and [mainRouterProfile] is connected, queries read-only `ubus call iwinfo` / `iwinfo` via
 *    [MikrotikApiClient.executeSshExecOnRouter] with strict allowlist regex validation (`^[a-zA-Z0-9._-]+$`)
 *    on every wireless interface name `<dev>`.
 */
object OpenWrtUbusSpectrumAdapter {

    suspend fun scan(
        target: RemoteScanTarget,
        band: WifiBand,
        mainRouterProfile: RouterConnectionProfile? = null,
        httpTransport: LanHttpTransport = PrivateLanHttpClient,
        sshFallbackExecutor: (suspend (command: String) -> Result<String>)? = null,
        scanIntensity: RemoteScanIntensity = RemoteScanIntensity.SAFE_PASSIVE
    ): RemoteSpectrumResult = withContext(Dispatchers.IO) {
        val safeIp = PrivateIpGuard.requirePrivateIpv4(target.ipAddress)
        val passwordChars = target.resolveCredentialPassword().toCharArray()
        val sensitive = listOfNotNull(
            String(passwordChars).takeIf { it.isNotBlank() }
        )

        try {
            val directAttempt = runCatching {
                scanViaDirectUbus(
                    target = target,
                    safeIp = safeIp,
                    password = String(passwordChars),
                    requestedBand = band,
                    httpTransport = httpTransport,
                    scanIntensity = scanIntensity
                )
            }
            val directErr = directAttempt.exceptionOrNull()
            if (directErr is CancellationException) throw directErr
            if (directAttempt.isSuccess) return@withContext directAttempt.getOrThrow()

            // Automatic fallback via main MikroTik router when AP is in an isolated management subnet
            val routerSnapshot = mainRouterProfile?.takeIf { it.host.isNotBlank() || it.hasCloudRelayConfig }
            val fallbackExecutor: (suspend (String) -> Result<String>)? = sshFallbackExecutor ?: routerSnapshot?.let { router ->
                val block: suspend (String) -> Result<String> = { cmd ->
                    val routerClient = if (router.hasCloudRelayConfig) {
                        com.example.data.network.remote.MikrotikClientFactory.createForProfile(router)
                    } else {
                        val routerHost = PrivateIpGuard.requirePrivateIpv4(router.host)
                        MikrotikApiClient(
                            host = routerHost,
                            apiPort = PrivateIpGuard.requireValidPort(router.apiPort, 8728),
                            httpPort = PrivateIpGuard.requireValidPort(router.webPort, 80),
                            username = router.username.ifBlank { "admin" },
                            password = router.password
                        )
                    }
                    routerClient.executeSshExecOnRouter(
                        targetHost = safeIp,
                        targetPort = PrivateIpGuard.requireValidPort(target.managementPort, 22),
                        targetUser = target.username.ifBlank { "root" },
                        targetPassword = String(passwordChars),
                        command = cmd
                    )
                }
                block
            }
            if (fallbackExecutor != null) {
                val fallbackAttempt = runCatching {
                    scanViaRouterSshFallback(
                        target = target,
                        requestedBand = band,
                        executeReadOnlySsh = fallbackExecutor,
                        scanIntensity = scanIntensity
                    )
                }
                val fallbackErr = fallbackAttempt.exceptionOrNull()
                if (fallbackErr is CancellationException) throw fallbackErr
                if (fallbackAttempt.isSuccess) return@withContext fallbackAttempt.getOrThrow()

                val directMsg = directErr?.let { RemoteSecretSanitizer.sanitizeErrorMessage(it, sensitive) } ?: "خطأ غير معروف"
                val fallbackMsg = fallbackErr?.let { RemoteSecretSanitizer.sanitizeErrorMessage(it, sensitive) } ?: "خطأ غير معروف"
                throw IllegalStateException(
                    "تعذر فحص OpenWrt مباشرة ($directMsg) وكذلك عبر الميكروتك ($fallbackMsg)."
                )
            }

            val directMsg = directErr?.let { RemoteSecretSanitizer.sanitizeErrorMessage(it, sensitive) } ?: "خطأ غير معروف"
            throw IllegalStateException(directMsg)
        } finally {
            RemoteSecretSanitizer.wipeChars(passwordChars)
        }
    }

    private fun scanViaDirectUbus(
        target: RemoteScanTarget,
        safeIp: String,
        password: String,
        requestedBand: WifiBand,
        httpTransport: LanHttpTransport,
        scanIntensity: RemoteScanIntensity
    ): RemoteSpectrumResult {
        val webPort = PrivateIpGuard.requireValidPort(target.webManagementPort, 80)
        val useHttps = webPort == 443
        val username = target.username.ifBlank { "root" }

        fun ubusCall(payloadJson: String, readTimeoutMs: Int = 8_000): LanHttpResponse {
            val response = httpTransport.execute(
                LanHttpRequest(
                    host = safeIp,
                    port = webPort,
                    useHttps = useHttps,
                    method = "POST",
                    path = "/ubus",
                    headers = mapOf(
                        "Content-Type" to "application/json",
                        "Accept" to "application/json"
                    ),
                    body = payloadJson,
                    connectTimeoutMs = 5_000,
                    readTimeoutMs = readTimeoutMs
                )
            )
            if (response.statusCode !in 200..299) {
                error("استجاب جهاز OpenWrt برمز HTTP ${response.statusCode} على المسار /ubus.")
            }
            return response
        }

        val loginResp = ubusCall(OpenWrtUbusParser.buildLoginRequest(username, password, 1))
        val sessionId = OpenWrtUbusParser.parseLoginSessionId(loginResp.body)
            ?: error("فشل تسجيل الدخول عبر OpenWrt /ubus. تحقق من اسم المستخدم وكلمة مرور LuCI.")

        try {
            val devResp = ubusCall(OpenWrtUbusParser.buildDevicesRequest(sessionId, 2))
            val detectedDevices = OpenWrtUbusParser.parseDevicesList(devResp.body)
                .ifEmpty {
                    listOfNotNull(
                        target.preferredInterface.takeIf { PrivateIpGuard.isValidWirelessInterfaceName(it) }
                    ).ifEmpty { listOf("phy0-ap0", "wlan0", "phy1-ap0", "wlan1", "ra0", "rai0") }
                }

            val parsedInfos = mutableListOf<OpenWrtUbusParser.ParsedOpenWrtRadioInfo>()
            for ((index, dev) in detectedDevices.take(6).withIndex()) {
                val safeDev = PrivateIpGuard.requireSafeInterfaceName(dev)
                val infoResp = runCatching {
                    ubusCall(OpenWrtUbusParser.buildInfoRequest(sessionId, safeDev, 10 + index))
                }.getOrNull() ?: continue
                val infoObj = OpenWrtUbusParser.extractUbusResultObject(infoResp.body) ?: continue
                parsedInfos.add(OpenWrtUbusParser.parseIwinfoInfo(safeDev, infoObj))
            }

            if (parsedInfos.isEmpty()) {
                error("لم يتم العثور على واجهات iwinfo فعالة على جهاز OpenWrt.")
            }

            val chosenInfo = selectBestInterfaceInfo(parsedInfos, requestedBand, target.preferredInterface)
            val safeChosenDev = PrivateIpGuard.requireSafeInterfaceName(chosenInfo.interfaceName)

            // M9 fix: only invoke iwinfo.scan on active AP/ROUTER targets when DEEP_DISRUPTIVE is confirmed
            val shouldRunActiveScan = scanIntensity == RemoteScanIntensity.DEEP_DISRUPTIVE || !target.isActiveApOrRouter
            val effectiveBand = chosenInfo.band ?: requestedBand
            val accessPoints = if (shouldRunActiveScan) {
                val scanResp = ubusCall(
                    OpenWrtUbusParser.buildScanRequest(sessionId, safeChosenDev, 50),
                    readTimeoutMs = 10_000
                )
                val scanObj = OpenWrtUbusParser.extractUbusResultObject(scanResp.body) ?: JSONObject()
                OpenWrtUbusParser.parseIwinfoScan(scanObj, effectiveBand)
            } else {
                emptyList()
            }
            val readiness = when {
                !shouldRunActiveScan -> EvaluationReadiness.PASSIVE_SINGLE_CHANNEL_ONLY
                accessPoints.isEmpty() -> EvaluationReadiness.INSUFFICIENT_DATA
                else -> EvaluationReadiness.READY_FULL_SCAN
            }

            val usedTunnel = (httpTransport as? com.example.data.network.remote.TunnelAwareLanHttpTransport)
                ?.lastRequestUsedCloudTunnel == true
            val snapshot = RemoteNoiseFloorSnapshot(
                deviceName = target.displayName,
                vendor = DeviceVendorProtocol.OPENWRT_KASDA,
                interfaceName = safeChosenDev,
                band = effectiveBand,
                noiseFloorDbm = chosenInfo.noiseFloorDbm,
                currentFrequencyMhz = chosenInfo.frequencyMhz,
                currentChannel = chosenInfo.channel,
                channelWidthMhz = chosenInfo.channelWidthMhz,
                txCcqPercent = chosenInfo.qualityPercent,
                neighborCount = accessPoints.size,
                transportPath = if (usedTunnel) RemoteScanTransportPath.CLOUD_RELAY_TUNNEL else RemoteScanTransportPath.DIRECT_LAN_HTTP,
                statusNoteArabic = buildString {
                    append(if (usedTunnel) "OpenWrt /ubus • عبر نفق كلاود" else "OpenWrt /ubus • $safeChosenDev")
                    if (!shouldRunActiveScan) append(" • قراءة iwinfo.info آمنة (بلا انقطاع)")
                },
                countryCode = chosenInfo.countryCode,
                scanIntensity = scanIntensity,
                readiness = readiness,
                ownInterfaceMacs = parsedInfos.mapNotNull { it.bssid }.toSet()
            )

            return RemoteSpectrumResult(
                targetId = target.id,
                band = effectiveBand,
                accessPoints = accessPoints,
                noiseFloor = snapshot,
                detectedInterfaces = detectedDevices,
                readiness = readiness,
                scanIntensity = scanIntensity
            )
        } finally {
            // Always destroy the ephemeral ubus session immediately after scanning
            runCatching {
                ubusCall(OpenWrtUbusParser.buildLogoutRequest(sessionId, 99), readTimeoutMs = 3_000)
            }
        }
    }

    private suspend fun scanViaRouterSshFallback(
        target: RemoteScanTarget,
        requestedBand: WifiBand,
        executeReadOnlySsh: suspend (command: String) -> Result<String>,
        scanIntensity: RemoteScanIntensity
    ): RemoteSpectrumResult {
        val devicesOut = executeReadOnlySsh("ubus call iwinfo devices").getOrNull().orEmpty()
        val detectedDevices = OpenWrtUbusParser.parseDevicesList(devicesOut)
            .ifEmpty {
                listOfNotNull(
                    target.preferredInterface.takeIf { PrivateIpGuard.isValidWirelessInterfaceName(it) }
                ).ifEmpty { listOf("phy0-ap0", "wlan0", "phy1-ap0", "wlan1", "ra0", "rai0") }
            }

        val parsedInfos = mutableListOf<OpenWrtUbusParser.ParsedOpenWrtRadioInfo>()
        for (rawDev in detectedDevices.take(6)) {
            // Strict allowlist check (`^[a-zA-Z0-9._-]+$`) before interpolating `<dev>` into any command
            val safeDev = PrivateIpGuard.requireSafeInterfaceName(rawDev)
            val infoOut = executeReadOnlySsh("ubus call iwinfo info '{\"device\":\"$safeDev\"}'").getOrNull()
                ?: continue
            val infoObj = runCatching { JSONObject(infoOut.trim()) }.getOrNull() ?: continue
            parsedInfos.add(OpenWrtUbusParser.parseIwinfoInfo(safeDev, infoObj))
        }

        if (parsedInfos.isEmpty()) {
            error("تعذر قراءة بيانات iwinfo من جهاز OpenWrt عبر الميكروتك.")
        }

        val chosenInfo = selectBestInterfaceInfo(parsedInfos, requestedBand, target.preferredInterface)
        val safeChosenDev = PrivateIpGuard.requireSafeInterfaceName(chosenInfo.interfaceName)
        val effectiveBand = chosenInfo.band ?: requestedBand

        val shouldRunActiveScan = scanIntensity == RemoteScanIntensity.DEEP_DISRUPTIVE || !target.isActiveApOrRouter
        val accessPoints = if (shouldRunActiveScan) {
            val ubusScanOut = executeReadOnlySsh("ubus call iwinfo scan '{\"device\":\"$safeChosenDev\"}'").getOrNull()
            if (!ubusScanOut.isNullOrBlank() && ubusScanOut.trim().startsWith("{")) {
                val scanObj = runCatching { JSONObject(ubusScanOut.trim()) }.getOrDefault(JSONObject())
                OpenWrtUbusParser.parseIwinfoScan(scanObj, effectiveBand)
            } else {
                val cliOut = executeReadOnlySsh("iwinfo $safeChosenDev scan").getOrDefault("")
                OpenWrtUbusParser.parseIwinfoCliScanText(cliOut, effectiveBand)
            }
        } else {
            emptyList()
        }
        val readiness = when {
            !shouldRunActiveScan -> EvaluationReadiness.PASSIVE_SINGLE_CHANNEL_ONLY
            accessPoints.isEmpty() -> EvaluationReadiness.INSUFFICIENT_DATA
            else -> EvaluationReadiness.READY_FULL_SCAN
        }

        val snapshot = RemoteNoiseFloorSnapshot(
            deviceName = target.displayName,
            vendor = DeviceVendorProtocol.OPENWRT_KASDA,
            interfaceName = safeChosenDev,
            band = effectiveBand,
            noiseFloorDbm = chosenInfo.noiseFloorDbm,
            currentFrequencyMhz = chosenInfo.frequencyMhz,
            currentChannel = chosenInfo.channel,
            channelWidthMhz = chosenInfo.channelWidthMhz,
            txCcqPercent = chosenInfo.qualityPercent,
            neighborCount = accessPoints.size,
            transportPath = RemoteScanTransportPath.ROUTER_SSH_FALLBACK,
            statusNoteArabic = buildString {
                append("OpenWrt (عبر الميكروتك الرئيسي) • $safeChosenDev")
                if (!shouldRunActiveScan) append(" • قراءة سلبية آمنة")
            },
            countryCode = chosenInfo.countryCode,
            scanIntensity = scanIntensity,
            readiness = readiness,
            ownInterfaceMacs = parsedInfos.mapNotNull { it.bssid }.toSet()
        )

        return RemoteSpectrumResult(
            targetId = target.id,
            band = effectiveBand,
            accessPoints = accessPoints,
            noiseFloor = snapshot,
            detectedInterfaces = detectedDevices,
            readiness = readiness,
            scanIntensity = scanIntensity
        )
    }

    private fun selectBestInterfaceInfo(
        infos: List<OpenWrtUbusParser.ParsedOpenWrtRadioInfo>,
        requestedBand: WifiBand,
        preferredInterface: String
    ): OpenWrtUbusParser.ParsedOpenWrtRadioInfo {
        val pref = preferredInterface.trim()
        if (pref.isNotBlank()) {
            infos.firstOrNull { it.interfaceName.equals(pref, ignoreCase = true) && it.band == requestedBand }
                ?.let { return it }
        }
        infos.firstOrNull { it.band == requestedBand }?.let { return it }
        if (pref.isNotBlank()) {
            infos.firstOrNull { it.interfaceName.equals(pref, ignoreCase = true) }?.let { return it }
        }
        return infos.first()
    }
}
