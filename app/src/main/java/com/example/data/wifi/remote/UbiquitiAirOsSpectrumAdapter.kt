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
import java.net.URLEncoder
import java.util.Locale

/**
 * Pure parser for Ubiquiti airOS (airMAX M / AC / LTU) endpoints (`status.cgi`, `survey.json.cgi`,
 * and CLI `mca-status` / `iwlist` fallback).
 */
object UbiquitiAirOsParser {

    data class ParsedAirOsStatus(
        val interfaceName: String,
        val noiseFloorDbm: Int?,
        val frequencyMhz: Int?,
        val channel: Int?,
        val channelWidthMhz: Int?,
        val ccqPercent: Int?,
        val band: WifiBand?,
        val countryCode: String? = null,
        val ownMacs: Set<String> = emptySet(),
        val connectedClientsCount: Int? = null
    )

    fun parseStatusCgiJson(rawJson: String, fallbackInterface: String = "ath0"): ParsedAirOsStatus {
        val root = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return ParsedAirOsStatus(fallbackInterface, null, null, null, null, null, null)
        val wireless = root.optJSONObject("wireless") ?: root

        val freqRaw = wireless.optString("frequency", "")
        val freqMhz = RfMath.FREQ_MHZ_REGEX.find(freqRaw)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { RfMath.isSupportedRfFrequency(it) }
            ?: wireless.optInt("frequency", 0).takeIf { RfMath.isSupportedRfFrequency(it) }
        val band = freqMhz?.let { RfMath.frequencyToBand(it) }
        val channel = wireless.optInt("channel", 0).takeIf { it > 0 }
            ?: freqMhz?.let { RfMath.frequencyToStandardChannel(it) }

        val noise = when {
            wireless.has("noisef") && !wireless.isNull("noisef") ->
                wireless.optInt("noisef", 0).takeIf { it in -125..-30 }
            wireless.has("noise_floor") && !wireless.isNull("noise_floor") ->
                wireless.optInt("noise_floor", 0).takeIf { it in -125..-30 }
            else -> null
        }

        val chanbw = wireless.optInt("chanbw", 0).takeIf { it in listOf(5, 10, 20, 30, 40, 50, 60, 80, 160) }
            ?: wireless.optInt("chwidth", 0).takeIf { it in listOf(5, 10, 20, 30, 40, 50, 60, 80, 160) }

        val rawCcq = wireless.optInt("ccq", -1)
        val ccqPercent = when {
            rawCcq in 101..1000 -> (rawCcq / 10).coerceIn(0, 100) // airOS reports 985 for 98.5%
            rawCcq in 0..100 -> rawCcq
            else -> null
        }
        val country = wireless.optString("country", root.optString("country", ""))
            .trim().takeIf { it.isNotEmpty() && it != "0" }

        val ownMacs = buildSet {
            wireless.optString("apmac", "").trim().uppercase(Locale.ROOT)
                .takeIf { it.length >= 12 && it != "00:00:00:00:00:00" }?.let { add(it) }
            root.optJSONArray("interfaces")?.let { arr ->
                for (idx in 0 until arr.length()) {
                    arr.optJSONObject(idx)?.optString("hwaddr", "")?.trim()?.uppercase(Locale.ROOT)
                        ?.takeIf { it.length >= 12 && it != "00:00:00:00:00:00" }
                        ?.let { add(it) }
                }
            }
        }
        val clientsCount = if (wireless.has("count") && !wireless.isNull("count")) {
            wireless.optInt("count", -1).takeIf { it >= 0 }
        } else null

        val iface = root.optJSONArray("interfaces")?.let { arr ->
            (0 until arr.length())
                .mapNotNull { arr.optJSONObject(it)?.optString("ifname") }
                .firstOrNull { it.startsWith("ath") || it.startsWith("wlan") }
        }?.takeIf { PrivateIpGuard.isValidWirelessInterfaceName(it) } ?: fallbackInterface

        return ParsedAirOsStatus(
            interfaceName = iface,
            noiseFloorDbm = noise,
            frequencyMhz = freqMhz,
            channel = channel,
            channelWidthMhz = chanbw,
            ccqPercent = ccqPercent,
            band = band,
            countryCode = country,
            ownMacs = ownMacs,
            connectedClientsCount = clientsCount
        )
    }

    /**
     * Parses `survey.json.cgi` output (JSON array or object wrapping an array).
     */
    fun parseSurveyJson(
        rawJson: String,
        fallbackBand: WifiBand,
        scannedAtEpochMs: Long = System.currentTimeMillis()
    ): List<WifiAccessPoint> {
        val trimmed = rawJson.trim()
        val array: JSONArray = when {
            trimmed.startsWith("[") -> runCatching { JSONArray(trimmed) }.getOrNull() ?: return emptyList()
            trimmed.startsWith("{") -> {
                val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return emptyList()
                obj.optJSONArray("results")
                    ?: obj.optJSONArray("survey")
                    ?: obj.optJSONArray("aps")
                    ?: return emptyList()
            }
            else -> return emptyList()
        }

        val aps = mutableListOf<WifiAccessPoint>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val bssid = item.optString("mac", item.optString("bssid", "")).trim().uppercase(Locale.ROOT)
            if (bssid.isBlank()) continue
            val ssid = item.optString("essid", item.optString("ssid", "")).trim()

            val freqRaw = item.optString("frequency", "")
            val freqMhzFromStr = RfMath.FREQ_MHZ_REGEX.find(freqRaw)?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { RfMath.isSupportedRfFrequency(it) }
                ?: item.optInt("frequency", 0).takeIf { RfMath.isSupportedRfFrequency(it) }
            val rawChannel = item.optInt("channel", 0)
            val band = when {
                freqMhzFromStr != null -> RfMath.frequencyToBand(freqMhzFromStr)
                rawChannel in 1..14 -> WifiBand.BAND_2_4_GHZ
                rawChannel in 32..177 -> WifiBand.BAND_5_GHZ
                else -> fallbackBand
            }
            val channel = when {
                rawChannel > 0 -> rawChannel
                freqMhzFromStr != null -> RfMath.frequencyToStandardChannel(freqMhzFromStr) ?: 0
                else -> 0
            }
            val freqMhz = freqMhzFromStr ?: if (channel > 0) WifiFrequencyHelper.channelToFrequency(channel, band) else null
            if (freqMhz == null) continue

            // M8 fix: never fabricate -85 dBm when signal_level/signal is missing
            val hasMeasuredSignal = (item.has("signal_level") && !item.isNull("signal_level")) ||
                (item.has("signal") && !item.isNull("signal"))
            val signal = when {
                item.has("signal_level") && !item.isNull("signal_level") -> item.optInt("signal_level", -100)
                item.has("signal") && !item.isNull("signal") -> item.optInt("signal", -100)
                else -> -100
            }.coerceIn(-110, -20)

            val encStr = item.optString("encryption", item.optString("security", ""))
            val width = item.optInt("chanbw", 20).takeIf { it in listOf(5, 10, 20, 40, 80, 160) } ?: 20

            aps.add(
                WifiAccessPoint(
                    ssid = ssid,
                    bssid = bssid,
                    frequencyMhz = freqMhz,
                    channel = channel,
                    channelWidthMhz = width,
                    rssiDbm = signal,
                    hasMeasuredRssi = hasMeasuredSignal,
                    band = band,
                    securityType = WifiFrequencyHelper.parseSecurityType(encStr),
                    capabilities = encStr.ifBlank { "OPEN" },
                    timestamp = scannedAtEpochMs,
                    centerFreq0Mhz = RfMath.resolveCenterFreq0Mhz(freqMhz, width)
                )
            )
        }
        return aps.sortedByDescending { if (it.hasMeasuredRssi) it.rssiDbm else -999 }
    }

    /**
     * Parses read-only `mca-status` key=value output from Ubiquiti SSH fallback.
     */
    fun parseMcaStatusOutput(rawText: String, fallbackInterface: String = "ath0"): ParsedAirOsStatus {
        val map = LinkedHashMap<String, String>()
        rawText.lineSequence().forEach { line ->
            val eq = line.indexOf('=')
            if (eq > 0) {
                map[line.substring(0, eq).trim().lowercase(Locale.ROOT)] = line.substring(eq + 1).trim()
            }
        }
        val freq = map["freq"]?.toIntOrNull()?.takeIf { RfMath.isSupportedRfFrequency(it) }
        val band = freq?.let { RfMath.frequencyToBand(it) }
        val channel = freq?.let { RfMath.frequencyToStandardChannel(it) }
        val noise = map["noise"]?.toIntOrNull()?.takeIf { it in -125..-30 }
        val chanbw = map["chanbw"]?.toIntOrNull()?.takeIf { it in listOf(5, 10, 20, 40, 80, 160) }
        val rawCcq = map["ccq"]?.toIntOrNull()
        val ccqPercent = when {
            rawCcq == null -> null
            rawCcq in 101..1000 -> (rawCcq / 10).coerceIn(0, 100)
            rawCcq in 0..100 -> rawCcq
            else -> null
        }
        val country = map["country"]?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
        val ownMacs = buildSet {
            listOf("apmac", "wlanmac", "lanmac", "mac").forEach { key ->
                map[key]?.trim()?.uppercase(Locale.ROOT)
                    ?.takeIf { it.length >= 12 && it != "00:00:00:00:00:00" }
                    ?.let { add(it) }
            }
        }
        val clientsCount = (map["wlanconnections"] ?: map["count"])?.toIntOrNull()?.takeIf { it >= 0 }
        return ParsedAirOsStatus(
            interfaceName = fallbackInterface,
            noiseFloorDbm = noise,
            frequencyMhz = freq,
            channel = channel,
            channelWidthMhz = chanbw,
            ccqPercent = ccqPercent,
            band = band,
            countryCode = country,
            ownMacs = ownMacs,
            connectedClientsCount = clientsCount
        )
    }

    /**
     * Parses `iwlist <dev> scan` plain text output from Ubiquiti SSH fallback.
     */
    fun parseIwlistScanText(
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
            val ssid = Regex("""ESSID:"([^"]*)"""").find(block)?.groupValues?.get(1).orEmpty()
            val freqGhz = Regex("""Frequency:(\d+(?:\.\d+)?)\s*GHz""").find(block)?.groupValues?.get(1)?.toDoubleOrNull()
            val freqMhz = freqGhz?.let { (it * 1000.0).toInt() }?.takeIf { RfMath.isSupportedRfFrequency(it) }
            val channel = Regex("""Channel\s*:?\s*(\d+)""").find(block)?.groupValues?.get(1)?.toIntOrNull()
                ?: freqMhz?.let { RfMath.frequencyToStandardChannel(it) }
                ?: 0
            val band = freqMhz?.let { RfMath.frequencyToBand(it) }
                ?: if (channel in 1..14) WifiBand.BAND_2_4_GHZ else WifiBand.BAND_5_GHZ
            val resolvedFreq = freqMhz ?: if (channel > 0) WifiFrequencyHelper.channelToFrequency(channel, band) else null
            if (resolvedFreq == null) continue
            // M8 fix: track whether signal was actually measured instead of fabricating -85 dBm
            val measuredSignal = Regex("""Signal level[=:]\s*(-\d+)\s*dBm""").find(block)?.groupValues?.get(1)?.toIntOrNull()
            val isEncrypted = Regex("""Encryption key:on""", RegexOption.IGNORE_CASE).containsMatchIn(block)
            val sec = when {
                block.contains("WPA2", ignoreCase = true) -> WifiSecurityType.WPA2
                block.contains("WPA", ignoreCase = true) -> WifiSecurityType.WPA
                isEncrypted -> WifiSecurityType.WPA2
                else -> WifiSecurityType.OPEN
            }
            aps.add(
                WifiAccessPoint(
                    ssid = ssid,
                    bssid = bssid,
                    frequencyMhz = resolvedFreq,
                    channel = channel,
                    channelWidthMhz = 20,
                    rssiDbm = (measuredSignal ?: -100).coerceIn(-110, -20),
                    hasMeasuredRssi = measuredSignal != null,
                    band = band,
                    securityType = sec,
                    capabilities = sec.displayName,
                    timestamp = scannedAtEpochMs
                )
            )
        }
        return aps.sortedByDescending { if (it.hasMeasuredRssi) it.rssiDbm else -999 }
    }
}

/**
 * Pure-Kotlin Ubiquiti airOS remote spectrum adapter.
 * 1. Primary path: Direct LAN RFC1918 HTTP (`login.cgi` / `/api/auth` -> `status.cgi` + `survey.json.cgi`
 *    -> `finally { logout }`) with ephemeral in-memory session cookies only.
 * 2. Automatic fallback path: Read-only `mca-status` + `iwlist <dev> scan` via main MikroTik
 *    `executeSshExecOnRouter`, validating `<dev>` against strict regex `^[a-zA-Z0-9._-]+$`.
 */
object UbiquitiAirOsSpectrumAdapter {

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
                scanViaDirectAirOsWeb(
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
                        targetUser = target.username.ifBlank { "ubnt" },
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
                    "تعذر فحص Ubiquiti مباشرة ($directMsg) وكذلك عبر الميكروتك ($fallbackMsg)."
                )
            }

            val directMsg = directErr?.let { RemoteSecretSanitizer.sanitizeErrorMessage(it, sensitive) } ?: "خطأ غير معروف"
            throw IllegalStateException(directMsg)
        } finally {
            RemoteSecretSanitizer.wipeChars(passwordChars)
        }
    }

    private fun scanViaDirectAirOsWeb(
        target: RemoteScanTarget,
        safeIp: String,
        password: String,
        requestedBand: WifiBand,
        httpTransport: LanHttpTransport,
        scanIntensity: RemoteScanIntensity
    ): RemoteSpectrumResult {
        val webPort = PrivateIpGuard.requireValidPort(target.webManagementPort, 80)
        val useHttps = webPort == 443
        val username = target.username.ifBlank { "ubnt" }
        val cookies = LinkedHashMap<String, String>()

        fun cookieHeader(): Map<String, String> {
            if (cookies.isEmpty()) return emptyMap()
            return mapOf("Cookie" to cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
        }

        // Step 1: Acquire initial session cookie & authenticate (supports airOS 6 login.cgi and airOS 8 /api/auth)
        val initResp = runCatching {
            httpTransport.execute(
                LanHttpRequest(
                    host = safeIp,
                    port = webPort,
                    useHttps = useHttps,
                    method = "GET",
                    path = "/login.cgi",
                    connectTimeoutMs = 5_000,
                    readTimeoutMs = 6_000
                )
            )
        }.getOrNull()
        if (initResp != null) {
            cookies.putAll(initResp.extractCookies())
        }

        val formBody = "username=${URLEncoder.encode(username, "UTF-8")}" +
            "&password=${URLEncoder.encode(password, "UTF-8")}" +
            "&uri=/status.cgi"
        val loginResp = httpTransport.execute(
            LanHttpRequest(
                host = safeIp,
                port = webPort,
                useHttps = useHttps,
                method = "POST",
                path = "/login.cgi",
                headers = cookieHeader() + mapOf(
                    "Content-Type" to "application/x-www-form-urlencoded",
                    "Accept" to "application/json, text/html"
                ),
                body = formBody,
                connectTimeoutMs = 5_000,
                readTimeoutMs = 8_000
            )
        )
        cookies.putAll(loginResp.extractCookies())

        var isAirOs8 = false
        if (loginResp.statusCode == 404 || cookies.isEmpty()) {
            // Try airOS 8 JSON auth endpoint (`/api/auth`)
            val authResp = runCatching {
                httpTransport.execute(
                    LanHttpRequest(
                        host = safeIp,
                        port = webPort,
                        useHttps = useHttps,
                        method = "POST",
                        path = "/api/auth",
                        headers = cookieHeader() + mapOf(
                            "Content-Type" to "application/x-www-form-urlencoded",
                            "Accept" to "application/json"
                        ),
                        body = "username=${URLEncoder.encode(username, "UTF-8")}&password=${URLEncoder.encode(password, "UTF-8")}",
                        connectTimeoutMs = 5_000,
                        readTimeoutMs = 8_000
                    )
                )
            }.getOrNull()
            if (authResp != null && authResp.statusCode in 200..299) {
                cookies.putAll(authResp.extractCookies())
                isAirOs8 = true
            }
        }

        try {
            val statusResp = httpTransport.execute(
                LanHttpRequest(
                    host = safeIp,
                    port = webPort,
                    useHttps = useHttps,
                    method = "GET",
                    path = "/status.cgi",
                    headers = cookieHeader() + mapOf("Accept" to "application/json"),
                    connectTimeoutMs = 5_000,
                    readTimeoutMs = 8_000
                )
            )
            if (statusResp.statusCode !in 200..299 || !statusResp.body.trim().startsWith("{")) {
                error("فشل قراءة status.cgi من جهاز Ubiquiti (تحقق من بيانات الدخول أو تفعيل HTTP المحلي).")
            }
            val parsedStatus = UbiquitiAirOsParser.parseStatusCgiJson(
                rawJson = statusResp.body,
                fallbackInterface = target.preferredInterface.takeIf { PrivateIpGuard.isValidWirelessInterfaceName(it) } ?: "ath0"
            )

            // M9 fix: only invoke survey.json.cgi on active AP/ROUTER targets when DEEP_DISRUPTIVE is confirmed
            val shouldRunActiveSurvey = scanIntensity == RemoteScanIntensity.DEEP_DISRUPTIVE || !target.isActiveApOrRouter
            val effectiveBand = parsedStatus.band ?: requestedBand
            val accessPoints = if (shouldRunActiveSurvey) {
                val surveyResp = runCatching {
                    httpTransport.execute(
                        LanHttpRequest(
                            host = safeIp,
                            port = webPort,
                            useHttps = useHttps,
                            method = "GET",
                            path = "/survey.json.cgi",
                            headers = cookieHeader() + mapOf("Accept" to "application/json"),
                            connectTimeoutMs = 5_000,
                            readTimeoutMs = 10_000
                        )
                    )
                }.getOrNull()
                if (surveyResp != null && surveyResp.statusCode in 200..299) {
                    UbiquitiAirOsParser.parseSurveyJson(surveyResp.body, effectiveBand)
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }
            val readiness = when {
                !shouldRunActiveSurvey -> EvaluationReadiness.PASSIVE_SINGLE_CHANNEL_ONLY
                accessPoints.isEmpty() -> EvaluationReadiness.INSUFFICIENT_DATA
                else -> EvaluationReadiness.READY_FULL_SCAN
            }

            val usedTunnel = (httpTransport as? com.example.data.network.remote.TunnelAwareLanHttpTransport)
                ?.lastRequestUsedCloudTunnel == true
            val snapshot = RemoteNoiseFloorSnapshot(
                deviceName = target.displayName,
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                interfaceName = parsedStatus.interfaceName,
                band = effectiveBand,
                noiseFloorDbm = parsedStatus.noiseFloorDbm,
                currentFrequencyMhz = parsedStatus.frequencyMhz,
                currentChannel = parsedStatus.channel,
                channelWidthMhz = parsedStatus.channelWidthMhz,
                txCcqPercent = parsedStatus.ccqPercent,
                neighborCount = accessPoints.size,
                connectedStationCount = parsedStatus.connectedClientsCount,
                transportPath = if (usedTunnel) RemoteScanTransportPath.CLOUD_RELAY_TUNNEL else RemoteScanTransportPath.DIRECT_LAN_HTTP,
                statusNoteArabic = buildString {
                    append(if (usedTunnel) "Ubiquiti airOS • عبر نفق كلاود" else "Ubiquiti airOS • status.cgi")
                    if (shouldRunActiveSurvey) append(" & survey.json.cgi") else append(" (قراءة آمنة بلا انقطاع)")
                },
                countryCode = parsedStatus.countryCode,
                scanIntensity = scanIntensity,
                readiness = readiness,
                ownInterfaceMacs = parsedStatus.ownMacs
            )

            return RemoteSpectrumResult(
                targetId = target.id,
                band = effectiveBand,
                accessPoints = accessPoints,
                noiseFloor = snapshot,
                detectedInterfaces = listOf(parsedStatus.interfaceName),
                readiness = readiness,
                scanIntensity = scanIntensity
            )
        } finally {
            // Always close remote airOS session & wipe cookies from memory
            runCatching {
                httpTransport.execute(
                    LanHttpRequest(
                        host = safeIp,
                        port = webPort,
                        useHttps = useHttps,
                        method = if (isAirOs8) "POST" else "GET",
                        path = if (isAirOs8) "/api/logout" else "/logout.cgi",
                        headers = cookieHeader(),
                        connectTimeoutMs = 3_000,
                        readTimeoutMs = 3_000
                    )
                )
            }
            cookies.clear()
        }
    }

    private suspend fun scanViaRouterSshFallback(
        target: RemoteScanTarget,
        requestedBand: WifiBand,
        executeReadOnlySsh: suspend (command: String) -> Result<String>,
        scanIntensity: RemoteScanIntensity
    ): RemoteSpectrumResult {
        val candidateIface = target.preferredInterface
            .takeIf { it.isNotBlank() && !it.equals("bridge-LAN", ignoreCase = true) }
            ?: "ath0"
        val safeDev = PrivateIpGuard.requireSafeInterfaceName(candidateIface)

        val mcaOut = executeReadOnlySsh("mca-status").getOrElse { throw it }
        val parsedStatus = UbiquitiAirOsParser.parseMcaStatusOutput(mcaOut, fallbackInterface = safeDev)
        val effectiveBand = parsedStatus.band ?: requestedBand

        val shouldRunActiveSurvey = scanIntensity == RemoteScanIntensity.DEEP_DISRUPTIVE || !target.isActiveApOrRouter
        val accessPoints = if (shouldRunActiveSurvey) {
            val iwlistOut = executeReadOnlySsh("iwlist $safeDev scan").getOrDefault("")
            UbiquitiAirOsParser.parseIwlistScanText(iwlistOut, effectiveBand)
        } else {
            emptyList()
        }
        val readiness = when {
            !shouldRunActiveSurvey -> EvaluationReadiness.PASSIVE_SINGLE_CHANNEL_ONLY
            accessPoints.isEmpty() -> EvaluationReadiness.INSUFFICIENT_DATA
            else -> EvaluationReadiness.READY_FULL_SCAN
        }

        val snapshot = RemoteNoiseFloorSnapshot(
            deviceName = target.displayName,
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            interfaceName = safeDev,
            band = effectiveBand,
            noiseFloorDbm = parsedStatus.noiseFloorDbm,
            currentFrequencyMhz = parsedStatus.frequencyMhz,
            currentChannel = parsedStatus.channel,
            channelWidthMhz = parsedStatus.channelWidthMhz,
            txCcqPercent = parsedStatus.ccqPercent,
            neighborCount = accessPoints.size,
            connectedStationCount = parsedStatus.connectedClientsCount,
            transportPath = RemoteScanTransportPath.ROUTER_SSH_FALLBACK,
            statusNoteArabic = buildString {
                append("Ubiquiti airOS (عبر الميكروتك الرئيسي) • $safeDev")
                if (!shouldRunActiveSurvey) append(" • قراءة mca-status آمنة")
            },
            countryCode = parsedStatus.countryCode,
            scanIntensity = scanIntensity,
            readiness = readiness,
            ownInterfaceMacs = parsedStatus.ownMacs
        )

        return RemoteSpectrumResult(
            targetId = target.id,
            band = effectiveBand,
            accessPoints = accessPoints,
            noiseFloor = snapshot,
            detectedInterfaces = listOf(safeDev),
            readiness = readiness,
            scanIntensity = scanIntensity
        )
    }
}
