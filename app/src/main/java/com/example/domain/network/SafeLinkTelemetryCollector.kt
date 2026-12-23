package com.example.domain.network

import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.MikrotikApiClient
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterPingResult
import com.example.data.network.remote.MikrotikClientFactory
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.LanHttpRequest
import com.example.data.wifi.remote.LanHttpTransport
import com.example.data.wifi.remote.OpenWrtUbusParser
import com.example.data.wifi.remote.PrivateIpGuard
import com.example.data.wifi.remote.PrivateLanHttpClient
import com.example.data.wifi.remote.UbiquitiAirOsParser
import com.example.domain.wifi.WirelessInterfaceSanitizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs

/**
 * Strictly PASSIVE, zero-disconnect link telemetry collector for the RF Degradation Watchdog.
 *
 * Security & Safety Invariants:
 * - Enforces [PrivateIpGuard.isPrivateRfc1918Ipv4] before any LAN HTTP/API probe (SSRF protection).
 * - NEVER executes disruptive scan commands (`scan`, `frequency-usage`, `frequency-scan`,
 *   `spectral-scan`, `survey.json.cgi`, or `iwlist scanning`).
 * - Always closes Ubiquiti (`/logout.cgi` or `/api/logout`) and OpenWrt (`session.destroy`) sessions in `finally`.
 */
object SafeLinkTelemetryCollector {

    /**
     * Collects a passive [SafeLinkTelemetrySample] for a managed [device].
     *
     * @param mainRouterClient Authenticated client for the owner's main MikroTik router
     *   (used for `/ping count=4` reachability/RTT/jitter, passive SSH `mca-status` fallback for
     *   isolated Ubiquiti subnets, and reading radio metrics when the target itself is the main router).
     * @param mainRouterProfile Optional active main router profile enabling Cloud Relay tunneling
     *   for behind-router MikroTik LAN sectors via [MikrotikClientFactory.createForLanDevice].
     */
    suspend fun collectForDevice(
        device: NetworkDevice,
        mainRouterClient: MikrotikApiClient?,
        devicePassword: String = "",
        isMainRouterTarget: Boolean = false,
        httpTransport: LanHttpTransport = PrivateLanHttpClient,
        mainRouterProfile: RouterConnectionProfile? = null
    ): Result<SafeLinkTelemetrySample> = withContext(Dispatchers.IO) {
        val cleanIp = device.ipAddress.trim()
        if (!PrivateIpGuard.isPrivateRfc1918Ipv4(cleanIp)) {
            return@withContext Result.failure(
                SecurityException("حارس التشويش يسمح بفحص العناوين المحلية الخاصة فقط: $cleanIp")
            )
        }
        val cleanWirelessInterface = WirelessInterfaceSanitizer.pick(device.wirelessInterface).orEmpty()

        // 1. Collect lightweight 4-packet ICMP ping from main router (non-disruptive transport metrics)
        val pingResult: RouterPingResult? = if (!isMainRouterTarget && mainRouterClient != null) {
            mainRouterClient.pingAddressFromRouter(cleanIp, count = 4).getOrNull()
        } else {
            null
        }
        val pingLossPercent = pingResult?.let {
            val sent = it.sentCount.coerceAtLeast(1)
            (((sent - it.receivedCount).coerceAtLeast(0) * 100) / sent).coerceIn(0, 100)
        }
        val pingAvgMs = pingResult?.avgRttMs?.toDouble()
        val pingJitterMs = if (pingResult?.minRttMs != null && pingResult.maxRttMs != null) {
            (pingResult.maxRttMs - pingResult.minRttMs).coerceAtLeast(0.0)
        } else {
            null
        }

        // Fast-path: if 100% packet loss, return immediately so RfDegradationEvaluator hands off to DeviceOutageWatchdog
        if (pingLossPercent != null && pingLossPercent >= 100) {
            return@withContext Result.success(
                SafeLinkTelemetrySample(
                    deviceId = device.id,
                    deviceName = device.name,
                    deviceIp = cleanIp,
                    vendor = device.vendor,
                    interfaceName = cleanWirelessInterface,
                    rttAvgMs = null,
                    rttJitterMs = null,
                    packetLossPercent = 100
                )
            )
        }

        // 2. Collect vendor-specific passive radio telemetry (if credentials are available)
        val radioSample = when (device.vendor) {
            DeviceVendorProtocol.MIKROTIK_ROUTEROS -> {
                collectMikrotikPassive(
                    device = device,
                    mainRouterClient = mainRouterClient,
                    mainRouterProfile = mainRouterProfile,
                    devicePassword = devicePassword,
                    isMainRouterTarget = isMainRouterTarget,
                    pingTargetIp = if (isMainRouterTarget) null else cleanIp
                )
            }
            DeviceVendorProtocol.UBIQUITI_AIROS -> {
                if (devicePassword.isNotBlank()) {
                    collectUbiquitiPassive(
                        device = device,
                        password = devicePassword,
                        httpTransport = httpTransport,
                        mainRouterClient = mainRouterClient
                    )
                } else {
                    null
                }
            }
            DeviceVendorProtocol.OPENWRT_KASDA -> {
                if (devicePassword.isNotBlank()) {
                    collectOpenWrtPassive(
                        device = device,
                        password = devicePassword,
                        httpTransport = httpTransport
                    )
                } else {
                    null
                }
            }
            else -> null
        }

        val merged = (radioSample ?: SafeLinkTelemetrySample(
            deviceId = device.id,
            deviceName = device.name,
            deviceIp = cleanIp,
            vendor = device.vendor,
            interfaceName = cleanWirelessInterface
        )).copy(
            rttAvgMs = radioSample?.rttAvgMs ?: pingAvgMs,
            rttJitterMs = radioSample?.rttJitterMs ?: pingJitterMs,
            packetLossPercent = radioSample?.packetLossPercent ?: pingLossPercent
        )

        Result.success(merged)
    }

    private suspend fun collectMikrotikPassive(
        device: NetworkDevice,
        mainRouterClient: MikrotikApiClient?,
        mainRouterProfile: RouterConnectionProfile?,
        devicePassword: String,
        isMainRouterTarget: Boolean,
        pingTargetIp: String?
    ): SafeLinkTelemetrySample? {
        val cleanIp = device.ipAddress.trim()
        val apiPort = device.managementPort.takeIf { it in 1..65535 } ?: 8728
        val httpPort = device.webManagementPort.takeIf { it in 1..65535 } ?: 80
        val username = device.credentials.trim().ifBlank { "admin" }
        val client = when {
            isMainRouterTarget && mainRouterClient != null -> mainRouterClient
            devicePassword.isNotBlank() && mainRouterProfile != null -> MikrotikClientFactory.createForLanDevice(
                deviceIp = cleanIp,
                apiPort = apiPort,
                httpPort = httpPort,
                username = username,
                password = devicePassword,
                mainRouterProfile = mainRouterProfile
            )
            devicePassword.isNotBlank() -> MikrotikApiClient(
                host = cleanIp,
                apiPort = apiPort,
                httpPort = httpPort,
                username = username,
                password = devicePassword
            )
            else -> return null
        }
        return client.fetchPassiveLinkQualitySample(
            deviceId = device.id,
            deviceName = device.name,
            deviceIp = cleanIp,
            preferredInterface = WirelessInterfaceSanitizer.pick(device.wirelessInterface).orEmpty(),
            pingTargetIp = pingTargetIp
        ).getOrNull()
    }

    /**
     * Strictly passive Ubiquiti airOS telemetry:
     * 1. Direct HTTP/HTTPS supporting both airOS 6 (`/login.cgi` -> `/status.cgi` -> `/logout.cgi`)
     *    and airOS 8 AC (`/api/auth` -> `/status.cgi` -> `/api/logout`), NEVER calling `/survey.json.cgi`.
     * 2. Passive SSH fallback (`mca-status` only, NEVER `iwlist scan`) via [mainRouterClient] when
     *    direct HTTP/HTTPS fails (e.g., isolated management subnet behind MikroTik).
     */
    internal suspend fun collectUbiquitiPassive(
        device: NetworkDevice,
        password: String,
        httpTransport: LanHttpTransport,
        mainRouterClient: MikrotikApiClient? = null
    ): SafeLinkTelemetrySample? {
        val host = device.ipAddress.trim()
        if (!PrivateIpGuard.isPrivateRfc1918Ipv4(host)) return null
        val port = device.webManagementPort.takeIf { it in 1..65535 } ?: 80
        val useHttps = port == 443 || port == 8443
        val username = device.credentials.trim().ifBlank { "ubnt" }

        val directSample = collectUbiquitiPassiveDirectWeb(
            device = device,
            host = host,
            port = port,
            useHttps = useHttps,
            username = username,
            password = password,
            httpTransport = httpTransport
        )
        if (directSample != null) return directSample

        if (mainRouterClient != null) {
            val sshPort = PrivateIpGuard.requireValidPort(device.managementPort, 22)
            val mcaResult = runCatching {
                mainRouterClient.executeSshExecOnRouter(
                    targetHost = host,
                    targetPort = sshPort,
                    targetUser = username,
                    targetPassword = password,
                    command = "mca-status"
                )
            }
            val sshErr = mcaResult.exceptionOrNull()
            if (sshErr is CancellationException) throw sshErr
            val mcaOut = mcaResult.getOrNull()?.getOrNull()
            if (!mcaOut.isNullOrBlank()) {
                return parseUbiquitiMcaStatus(device, mcaOut)
            }
        }
        return null
    }

    private fun collectUbiquitiPassiveDirectWeb(
        device: NetworkDevice,
        host: String,
        port: Int,
        useHttps: Boolean,
        username: String,
        password: String,
        httpTransport: LanHttpTransport
    ): SafeLinkTelemetrySample? {
        val cookies = LinkedHashMap<String, String>()
        var isAirOs8 = false

        fun cookieHeader(): Map<String, String> {
            if (cookies.isEmpty()) return emptyMap()
            return mapOf("Cookie" to cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
        }

        return try {
            // Step 1: Acquire initial session cookie (GET /login.cgi)
            val initResp = runCatching {
                httpTransport.execute(
                    LanHttpRequest(
                        host = host,
                        port = port,
                        useHttps = useHttps,
                        method = "GET",
                        path = "/login.cgi",
                        connectTimeoutMs = 4_000,
                        readTimeoutMs = 5_000
                    )
                )
            }.getOrNull()
            if (initResp != null) {
                cookies.putAll(initResp.extractCookies())
            }

            // Step 2: Authenticate via airOS 6 (/login.cgi)
            val formBody = "username=${URLEncoder.encode(username, "UTF-8")}" +
                "&password=${URLEncoder.encode(password, "UTF-8")}" +
                "&uri=/status.cgi"
            val loginResp = httpTransport.execute(
                LanHttpRequest(
                    host = host,
                    port = port,
                    useHttps = useHttps,
                    method = "POST",
                    path = "/login.cgi",
                    headers = cookieHeader() + mapOf(
                        "Content-Type" to "application/x-www-form-urlencoded",
                        "Accept" to "application/json, text/html"
                    ),
                    body = formBody,
                    connectTimeoutMs = 4_000,
                    readTimeoutMs = 5_000
                )
            )
            cookies.putAll(loginResp.extractCookies())

            // Step 3: Automatic fallback to airOS 8 JSON auth endpoint (/api/auth)
            if (loginResp.statusCode == 404 || cookies.isEmpty()) {
                val authResp = runCatching {
                    httpTransport.execute(
                        LanHttpRequest(
                            host = host,
                            port = port,
                            useHttps = useHttps,
                            method = "POST",
                            path = "/api/auth",
                            headers = cookieHeader() + mapOf(
                                "Content-Type" to "application/x-www-form-urlencoded",
                                "Accept" to "application/json"
                            ),
                            body = "username=${URLEncoder.encode(username, "UTF-8")}&password=${URLEncoder.encode(password, "UTF-8")}",
                            connectTimeoutMs = 4_000,
                            readTimeoutMs = 5_000
                        )
                    )
                }.getOrNull()
                if (authResp != null && authResp.statusCode in 200..299) {
                    cookies.putAll(authResp.extractCookies())
                    isAirOs8 = true
                }
            }

            // Step 4: Strictly passive GET /status.cgi ONLY (NEVER /survey.json.cgi)
            val statusResp = httpTransport.execute(
                LanHttpRequest(
                    host = host,
                    port = port,
                    useHttps = useHttps,
                    method = "GET",
                    path = "/status.cgi",
                    headers = cookieHeader() + mapOf("Accept" to "application/json"),
                    connectTimeoutMs = 4_000,
                    readTimeoutMs = 5_000
                )
            )
            if (statusResp.statusCode !in 200..299 || !statusResp.body.trim().startsWith("{")) {
                null
            } else {
                parseUbiquitiPassiveStatus(device, statusResp.body)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        } finally {
            if (cookies.isNotEmpty() || isAirOs8) {
                runCatching {
                    httpTransport.execute(
                        LanHttpRequest(
                            host = host,
                            port = port,
                            useHttps = useHttps,
                            method = if (isAirOs8) "POST" else "GET",
                            path = if (isAirOs8) "/api/logout" else "/logout.cgi",
                            headers = cookieHeader(),
                            connectTimeoutMs = 2_000,
                            readTimeoutMs = 2_000
                        )
                    )
                }
            }
            cookies.clear()
        }
    }

    internal fun parseUbiquitiMcaStatus(
        device: NetworkDevice,
        mcaStatusRaw: String
    ): SafeLinkTelemetrySample {
        val fallbackIface = WirelessInterfaceSanitizer.pick(device.wirelessInterface) ?: "ath0"
        val parsed = UbiquitiAirOsParser.parseMcaStatusOutput(
            rawText = mcaStatusRaw,
            fallbackInterface = fallbackIface
        )
        val kv = LinkedHashMap<String, String>()
        mcaStatusRaw.lineSequence().forEach { line ->
            val eq = line.indexOf('=')
            if (eq > 0) {
                kv[line.substring(0, eq).trim().lowercase(Locale.ROOT)] = line.substring(eq + 1).trim()
            }
        }
        val signalDbm = kv["signal"]?.toIntOrNull()?.takeIf { it in -110..-15 }
        val airmaxQuality = (kv["wlanpollingquality"] ?: kv["airmaxquality"])?.toIntOrNull()?.takeIf { it in 0..100 }
        val airmaxCapacity = (kv["wlanpollingcapacity"] ?: kv["airmaxcapacity"])?.toIntOrNull()?.takeIf { it in 0..100 }

        return SafeLinkTelemetrySample(
            deviceId = device.id,
            deviceName = device.name,
            deviceIp = device.ipAddress.trim(),
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            interfaceName = parsed.interfaceName,
            band = parsed.band,
            channel = parsed.channel,
            frequencyMhz = parsed.frequencyMhz,
            noiseFloorDbm = parsed.noiseFloorDbm,
            txCcqPercent = parsed.ccqPercent,
            avgStationSignalDbm = signalDbm,
            airmaxQualityPercent = airmaxQuality,
            airmaxCapacityPercent = airmaxCapacity,
            connectedClientsCount = parsed.connectedClientsCount,
            capturedAtEpochMs = System.currentTimeMillis()
        )
    }

    internal fun parseUbiquitiPassiveStatus(
        device: NetworkDevice,
        statusJsonRaw: String
    ): SafeLinkTelemetrySample {
        val parsed = UbiquitiAirOsParser.parseStatusCgiJson(
            rawJson = statusJsonRaw,
            fallbackInterface = WirelessInterfaceSanitizer.pick(device.wirelessInterface) ?: "ath0"
        )
        val root = runCatching { JSONObject(statusJsonRaw) }.getOrNull()
        val wireless = root?.optJSONObject("wireless") ?: root
        val polling = wireless?.optJSONObject("polling")

        val airmaxQuality = polling?.optInt("quality", -1)?.takeIf { it in 0..100 }
            ?: wireless?.optInt("airmax_quality", -1)?.takeIf { it in 0..100 }
        val airmaxCapacity = polling?.optInt("capacity", -1)?.takeIf { it in 0..100 }
            ?: wireless?.optInt("airmax_capacity", -1)?.takeIf { it in 0..100 }
        val signalDbm = wireless?.optInt("signal", 0)?.takeIf { it in -110..-15 }

        return SafeLinkTelemetrySample(
            deviceId = device.id,
            deviceName = device.name,
            deviceIp = device.ipAddress.trim(),
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            interfaceName = parsed.interfaceName,
            band = parsed.band,
            channel = parsed.channel,
            frequencyMhz = parsed.frequencyMhz,
            noiseFloorDbm = parsed.noiseFloorDbm,
            txCcqPercent = parsed.ccqPercent,
            avgStationSignalDbm = signalDbm,
            airmaxQualityPercent = airmaxQuality,
            airmaxCapacityPercent = airmaxCapacity,
            connectedClientsCount = parsed.connectedClientsCount,
            capturedAtEpochMs = System.currentTimeMillis()
        )
    }

    /**
     * Strictly passive OpenWrt ubus telemetry: ONLY `session.login`, `iwinfo.devices`,
     * `iwinfo.info`, `iwinfo.assoclist`, and `session.destroy`.
     * NEVER calls `iwinfo.scan`!
     */
    internal fun collectOpenWrtPassive(
        device: NetworkDevice,
        password: String,
        httpTransport: LanHttpTransport
    ): SafeLinkTelemetrySample? {
        val host = device.ipAddress.trim()
        if (!PrivateIpGuard.isPrivateRfc1918Ipv4(host)) return null
        val port = device.webManagementPort.takeIf { it in 1..65535 } ?: 80
        val useHttps = port == 443 || port == 8443
        val username = device.credentials.trim().ifBlank { "root" }

        fun postUbusRaw(payload: String): String? {
            val resp = httpTransport.execute(
                LanHttpRequest(
                    host = host,
                    port = port,
                    useHttps = useHttps,
                    method = "POST",
                    path = "/ubus",
                    headers = mapOf("Content-Type" to "application/json"),
                    body = payload,
                    connectTimeoutMs = 4_000,
                    readTimeoutMs = 5_000
                )
            )
            if (resp.statusCode !in 200..299 || resp.body.isBlank()) return null
            return resp.body
        }

        var sessionId: String? = null
        return runCatching {
            val loginRaw = postUbusRaw(OpenWrtUbusParser.buildLoginRequest(username, password))
            sessionId = loginRaw?.let { OpenWrtUbusParser.parseLoginSessionId(it) }
                ?: return@runCatching null

            val devicesRaw = postUbusRaw(OpenWrtUbusParser.buildDevicesRequest(sessionId!!))
            val deviceNames = devicesRaw?.let { OpenWrtUbusParser.parseDevicesList(it) }.orEmpty()
            val preferredWireless = WirelessInterfaceSanitizer.pick(device.wirelessInterface)
            val chosenDev = deviceNames.firstOrNull {
                !preferredWireless.isNullOrBlank() && it.equals(preferredWireless, ignoreCase = true)
            } ?: deviceNames.firstOrNull() ?: return@runCatching null

            val infoRaw = postUbusRaw(OpenWrtUbusParser.buildInfoRequest(sessionId!!, chosenDev))
            val infoPayload = infoRaw?.let { OpenWrtUbusParser.extractUbusResultObject(it) }
                ?: return@runCatching null
            val info = OpenWrtUbusParser.parseIwinfoInfo(chosenDev, infoPayload)

            val assocReq = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", 41)
                put("method", "call")
                put(
                    "params",
                    org.json.JSONArray()
                        .put(sessionId!!)
                        .put("iwinfo")
                        .put("assoclist")
                        .put(JSONObject().put("device", chosenDev))
                )
            }.toString()
            val assocPayload = runCatching {
                postUbusRaw(assocReq)?.let { OpenWrtUbusParser.extractUbusResultObject(it) }
            }.getOrNull()

            parseOpenWrtPassiveStatus(device, info, assocPayload)
        }.also {
            val sid = sessionId
            if (!sid.isNullOrBlank()) {
                runCatching { postUbusRaw(OpenWrtUbusParser.buildLogoutRequest(sid)) }
            }
        }.getOrNull()
    }

    internal fun parseOpenWrtPassiveStatus(
        device: NetworkDevice,
        info: OpenWrtUbusParser.ParsedOpenWrtRadioInfo,
        assocPayload: JSONObject?
    ): SafeLinkTelemetrySample {
        val results = assocPayload?.optJSONArray("results")
        val signals = mutableListOf<Int>()
        var totalPackets = 0L
        var totalRetries = 0L
        val clientCount = results?.length()

        if (results != null) {
            for (i in 0 until results.length()) {
                val st = results.optJSONObject(i) ?: continue
                val sig = st.optInt("signal", 0)
                if (sig in -110..-15) signals.add(sig)
                val txObj = st.optJSONObject("tx")
                val txPackets = txObj?.optLong("packets", 0L) ?: st.optLong("tx_packets", 0L)
                val txRetries = txObj?.optLong("retries", 0L) ?: st.optLong("tx_retries", 0L)
                if (txPackets > 0L) {
                    totalPackets += txPackets
                    totalRetries += txRetries.coerceAtLeast(0L)
                }
            }
        }

        val hwRetriesPercent = if (totalPackets > 0L) {
            ((totalRetries.toDouble() / (totalPackets + totalRetries).toDouble()) * 100.0)
                .toInt().coerceIn(0, 100)
        } else null

        val qualityPercent = info.qualityPercent?.coerceIn(0, 100)
        val band = info.band ?: info.frequencyMhz?.let {
            if (it >= 5000) WifiBand.BAND_5_GHZ else WifiBand.BAND_2_4_GHZ
        }

        return SafeLinkTelemetrySample(
            deviceId = device.id,
            deviceName = device.name,
            deviceIp = device.ipAddress.trim(),
            vendor = DeviceVendorProtocol.OPENWRT_KASDA,
            interfaceName = info.interfaceName,
            band = band,
            channel = info.channel,
            frequencyMhz = info.frequencyMhz,
            noiseFloorDbm = info.noiseFloorDbm,
            txCcqPercent = qualityPercent,
            avgStationSignalDbm = signals.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            hwRetriesPercent = hwRetriesPercent,
            connectedClientsCount = clientCount,
            capturedAtEpochMs = System.currentTimeMillis()
        )
    }

    /**
     * Helper to compute average jitter from a sequence of RTT samples (ms).
     */
    internal fun computeMeanJitterMs(samplesMs: List<Double>): Double? {
        if (samplesMs.size < 2) return null
        var sumDiff = 0.0
        for (i in 1 until samplesMs.size) {
            sumDiff += abs(samplesMs[i] - samplesMs[i - 1])
        }
        return sumDiff / (samplesMs.size - 1)
    }
}
