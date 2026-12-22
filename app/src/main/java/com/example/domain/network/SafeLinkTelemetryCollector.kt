package com.example.domain.network

import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.MikrotikApiClient
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterPingResult
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.LanHttpRequest
import com.example.data.wifi.remote.LanHttpTransport
import com.example.data.wifi.remote.OpenWrtUbusParser
import com.example.data.wifi.remote.PrivateIpGuard
import com.example.data.wifi.remote.PrivateLanHttpClient
import com.example.data.wifi.remote.UbiquitiAirOsParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Strictly PASSIVE, zero-disconnect link telemetry collector for the RF Degradation Watchdog.
 *
 * Security & Safety Invariants:
 * - Enforces [PrivateIpGuard.isPrivateRfc1918Ipv4] before any LAN HTTP/API probe (SSRF protection).
 * - NEVER executes disruptive scan commands (`scan`, `frequency-usage`, `frequency-scan`,
 *   `spectral-scan`, `survey.json.cgi`, or `iwlist scanning`).
 * - Always closes Ubiquiti (`/logout.cgi`) and OpenWrt (`session.destroy`) sessions in `finally`.
 */
object SafeLinkTelemetryCollector {

    /**
     * Collects a passive [SafeLinkTelemetrySample] for a managed [device].
     *
     * @param mainRouterClient Authenticated client for the owner's main MikroTik router
     *   (used for `/ping count=4` reachability/RTT/jitter and for reading radio metrics when
     *   the target itself is the main router).
     */
    suspend fun collectForDevice(
        device: NetworkDevice,
        mainRouterClient: MikrotikApiClient?,
        devicePassword: String = "",
        isMainRouterTarget: Boolean = false,
        httpTransport: LanHttpTransport = PrivateLanHttpClient
    ): Result<SafeLinkTelemetrySample> = withContext(Dispatchers.IO) {
        val cleanIp = device.ipAddress.trim()
        if (!PrivateIpGuard.isPrivateRfc1918Ipv4(cleanIp)) {
            return@withContext Result.failure(
                SecurityException("حارس التشويش يسمح بفحص العناوين المحلية الخاصة فقط: $cleanIp")
            )
        }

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
                    interfaceName = device.wirelessInterface.ifBlank { device.interfaceName },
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
                        httpTransport = httpTransport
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
            interfaceName = device.wirelessInterface.ifBlank { device.interfaceName }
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
        devicePassword: String,
        isMainRouterTarget: Boolean,
        pingTargetIp: String?
    ): SafeLinkTelemetrySample? {
        val client = when {
            isMainRouterTarget && mainRouterClient != null -> mainRouterClient
            devicePassword.isNotBlank() -> MikrotikApiClient(
                host = device.ipAddress.trim(),
                apiPort = device.managementPort.takeIf { it in 1..65535 } ?: 8728,
                username = device.credentials.trim().ifBlank { "admin" },
                password = devicePassword
            )
            else -> return null
        }
        return client.fetchPassiveLinkQualitySample(
            deviceId = device.id,
            deviceName = device.name,
            deviceIp = device.ipAddress.trim(),
            preferredInterface = device.wirelessInterface.ifBlank { device.interfaceName },
            pingTargetIp = pingTargetIp
        ).getOrNull()
    }

    /**
     * Strictly passive Ubiquiti airOS telemetry: ONLY `/login.cgi`, `/status.cgi`, and `/logout.cgi`.
     * NEVER calls `/survey.json.cgi`!
     */
    internal fun collectUbiquitiPassive(
        device: NetworkDevice,
        password: String,
        httpTransport: LanHttpTransport
    ): SafeLinkTelemetrySample? {
        val host = device.ipAddress.trim()
        if (!PrivateIpGuard.isPrivateRfc1918Ipv4(host)) return null
        val port = device.webManagementPort.takeIf { it in 1..65535 } ?: 80
        val useHttps = port == 443 || port == 8443
        val username = device.credentials.trim().ifBlank { "ubnt" }

        var cookieHeader: String? = null
        return runCatching {
            val formBody = "username=${URLEncoder.encode(username, "UTF-8")}&password=${URLEncoder.encode(password, "UTF-8")}"
            val loginResp = httpTransport.execute(
                LanHttpRequest(
                    host = host,
                    port = port,
                    useHttps = useHttps,
                    method = "POST",
                    path = "/login.cgi",
                    headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"),
                    body = formBody,
                    connectTimeoutMs = 4_000,
                    readTimeoutMs = 5_000
                )
            )
            val setCookies = loginResp.headers.entries
                .firstOrNull { it.key.equals("Set-Cookie", ignoreCase = true) }
                ?.value.orEmpty()
            cookieHeader = setCookies.mapNotNull { it.substringBefore(";").trim().takeIf(String::isNotEmpty) }
                .joinToString("; ")
                .takeIf { it.isNotBlank() }

            val statusResp = httpTransport.execute(
                LanHttpRequest(
                    host = host,
                    port = port,
                    useHttps = useHttps,
                    method = "GET",
                    path = "/status.cgi",
                    headers = cookieHeader?.let { mapOf("Cookie" to it) } ?: emptyMap(),
                    connectTimeoutMs = 4_000,
                    readTimeoutMs = 5_000
                )
            )
            if (statusResp.statusCode !in 200..299 || statusResp.body.isBlank()) return@runCatching null
            parseUbiquitiPassiveStatus(device, statusResp.body)
        }.also {
            if (!cookieHeader.isNullOrBlank()) {
                runCatching {
                    httpTransport.execute(
                        LanHttpRequest(
                            host = host,
                            port = port,
                            useHttps = useHttps,
                            method = "GET",
                            path = "/logout.cgi",
                            headers = mapOf("Cookie" to cookieHeader!!),
                            connectTimeoutMs = 2_000,
                            readTimeoutMs = 2_000
                        )
                    )
                }
            }
        }.getOrNull()
    }

    internal fun parseUbiquitiPassiveStatus(
        device: NetworkDevice,
        statusJsonRaw: String
    ): SafeLinkTelemetrySample {
        val parsed = UbiquitiAirOsParser.parseStatusCgiJson(
            rawJson = statusJsonRaw,
            fallbackInterface = device.interfaceName.ifBlank { "ath0" }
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
            val chosenDev = deviceNames.firstOrNull {
                device.interfaceName.isNotBlank() && it.equals(device.interfaceName.trim(), ignoreCase = true)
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
