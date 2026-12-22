package com.example.data.wifi.remote

import com.example.data.network.DeviceVendorProtocol
import com.example.data.wifi.EvaluationReadiness
import com.example.data.wifi.RfMath
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import com.example.data.wifi.WifiSecurityType
import kotlinx.coroutines.CancellationException
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Raw RouterOS wireless telemetry returned by [com.example.data.network.MikrotikApiClient.fetchWirelessSpectrumTelemetry].
 */
data class RawMikrotikSpectrumPayload(
    val interfaceName: String,
    val isWifiWave2: Boolean,
    val allInterfaceNames: List<String>,
    val interfaceConfigRow: Map<String, String>,
    val monitorRow: Map<String, String>,
    val frequencyUsageRows: List<Map<String, String>>,
    val stack: RouterOsWirelessStack = if (isWifiWave2) RouterOsWirelessStack.WIFI_V7 else RouterOsWirelessStack.LEGACY_WIRELESS,
    val routerOsVersion: String? = null,
    val registrationRows: List<Map<String, String>> = emptyList(),
    val neighborScanRows: List<Map<String, String>> = emptyList(),
    val spectralScanRows: List<Map<String, String>> = emptyList(),
    val streamTrapError: String? = null,
    val scanIntensity: RemoteScanIntensity = RemoteScanIntensity.SAFE_PASSIVE,
    val cpuLoadPercent: Int? = null,
    val usedCloudRelay: Boolean = false,
    val ownInterfaceMacs: Set<String> = emptySet()
)

/**
 * Pure parser transforming MikroTik RouterOS legacy (`/interface/wireless`), v7.1–7.12
 * (`/interface/wifiwave2`), and v7.13+ (`/interface/wifi`) telemetry into unified [RemoteSpectrumResult].
 *
 * Key integrity fixes:
 * - C1: Structured [parseRouterOsChannelDescriptor] eliminates false substring matches (`5180` != `80 MHz`).
 * - C2: Separates `SAFE_PASSIVE` (zero disconnect) from `DEEP_DISRUPTIVE` (`frequency-usage`/`frequency-scan`).
 * - C3: Reads `load` alongside `usage`/`use`/`busy` and surfaces `streamTrapError` explicitly.
 * - C4: Emits accurate [EvaluationReadiness] — never claims clean spectrum when data is absent/failed.
 * - H2: Supports Superchannel & U-NII-4 & 6 GHz frequencies via [RfMath].
 * - H7: Emits separate [FrequencyOccupancySample] list instead of fabricating synthetic AP dBm markers.
 * - M1: Uses [RfMath.medianDbm] instead of arithmetic average on logarithmic dBm noise floors.
 */
object MikrotikSpectrumParser {

    fun selectInterfaceForBand(
        interfaces: List<Map<String, String>>,
        targetBand: WifiBand,
        preferredInterface: String? = null
    ): Map<String, String> {
        if (interfaces.isEmpty()) return emptyMap()
        val enabled = interfaces.filterNot { it["disabled"].equals("true", ignoreCase = true) }
            .ifEmpty { interfaces }

        val pref = preferredInterface?.trim().orEmpty()
        if (pref.isNotBlank()) {
            enabled.firstOrNull { it["name"].equals(pref, ignoreCase = true) }?.let { return it }
        }

        val bandMatches = enabled.filter { row ->
            inferBandFromRow(row) == targetBand
        }
        return bandMatches.firstOrNull() ?: enabled.first()
    }

    internal fun inferBandFromRow(row: Map<String, String>): WifiBand? {
        val rawChan = row["channel"] ?: row["frequency"] ?: row["channel.frequency"]
        val desc = parseRouterOsChannelDescriptor(rawChan)
        if (desc != null) {
            return RfMath.frequencyToBand(desc.primaryFreqMhz)
        }
        val freq = parseFrequencyMhz(row["frequency"] ?: row["channel.frequency"] ?: row["channel"])
        if (freq != null && RfMath.isSupportedRfFrequency(freq)) {
            return RfMath.frequencyToBand(freq)
        }
        val bandStr = (row["band"] ?: row["channel.band"] ?: row["configuration.mode"] ?: "")
            .lowercase(Locale.ROOT)
        return when {
            bandStr.contains("6ghz") || bandStr.contains("6g") || bandStr.contains("6-") -> WifiBand.BAND_6_GHZ
            bandStr.contains("5ghz") || bandStr.contains("5g") || bandStr.contains("5-") -> WifiBand.BAND_5_GHZ
            bandStr.contains("2ghz") || bandStr.contains("2g") || bandStr.contains("2-") -> WifiBand.BAND_2_4_GHZ
            else -> null
        }
    }

    fun parsePayload(
        targetId: String,
        deviceName: String,
        requestedBand: WifiBand,
        payload: RawMikrotikSpectrumPayload,
        scannedAtEpochMs: Long = System.currentTimeMillis()
    ): RemoteSpectrumResult {
        val monitor = payload.monitorRow
        val config = payload.interfaceConfigRow

        // Structured parse of monitor["channel"] first (fixes C1)
        val descriptor = parseRouterOsChannelDescriptor(monitor["channel"])
            ?: parseRouterOsChannelDescriptor(config["channel"])
            ?: parseRouterOsChannelDescriptor(monitor["frequency"])

        val currentFreqMhz = descriptor?.primaryFreqMhz ?: parseFrequencyMhz(
            monitor["channel"]
                ?: monitor["frequency"]
                ?: config["frequency"]
                ?: config["channel.frequency"]
        )
        val effectiveBand = currentFreqMhz?.let { RfMath.frequencyToBand(it) } ?: requestedBand
        val currentChannel = currentFreqMhz?.let { RfMath.frequencyToStandardChannel(it) }
        val channelWidthMhz = descriptor?.widthMhz
            ?: parseChannelWidthMhz(config["channel-width"] ?: config["channel.width"])
        val centerFreq0Mhz = descriptor?.centerFreq0Mhz
            ?: currentFreqMhz?.let { f ->
                RfMath.resolveCenterFreq0Mhz(f, channelWidthMhz ?: 20, descriptor?.extensionLayout)
            }

        val countryCode = (config["country"]
            ?: config["configuration.country"]
            ?: monitor["country"])?.trim()?.takeIf { it.isNotEmpty() }

        val monitorNoiseFloor = parseSignedDbm(monitor["noise-floor"])
        val txCcqPercent = parsePercent(monitor["overall-tx-ccq"] ?: monitor["tx-ccq"])

        // Station stats from registration-table (SAFE_PASSIVE)
        val stationSignals = payload.registrationRows.mapNotNull { row ->
            parseSignedDbm(row["signal-strength"] ?: row["signal"])
        }
        val connectedStationCount = if (payload.registrationRows.isNotEmpty()) {
            payload.registrationRows.size
        } else {
            monitor["registered-clients"]?.toIntOrNull()
        }
        val avgStationSignalDbm = RfMath.medianDbm(stationSignals)

        // Aggregate real frequency-usage / frequency-scan rows (reads v7 `load` + legacy `usage`/`use`/`busy`)
        data class FreqBucket(
            val freqMhz: Int,
            val maxUsagePercent: Double,
            val noiseSamples: MutableList<Int>
        )

        val buckets = LinkedHashMap<Int, FreqBucket>()
        for (row in payload.frequencyUsageRows) {
            val freq = parseFrequencyMhz(row["freq"] ?: row["frequency"]) ?: continue
            if (!RfMath.isSupportedRfFrequency(freq)) continue
            val usage = parsePercentDouble(
                row["load"] ?: row["usage"] ?: row["use"] ?: row["busy"]
            ) ?: continue
            val rowNoise = parseSignedDbm(row["noise-floor"] ?: row["nf"])

            val existing = buckets[freq]
            if (existing == null) {
                buckets[freq] = FreqBucket(
                    freqMhz = freq,
                    maxUsagePercent = usage,
                    noiseSamples = if (rowNoise != null) mutableListOf(rowNoise) else mutableListOf()
                )
            } else {
                existing.noiseSamples.apply { if (rowNoise != null) add(rowNoise) }
                buckets[freq] = existing.copy(
                    maxUsagePercent = maxOf(existing.maxUsagePercent, usage)
                )
            }
        }

        val occupancySamples = buckets.values
            .sortedBy { it.freqMhz }
            .map { bucket ->
                FrequencyOccupancySample(
                    freqMhz = bucket.freqMhz,
                    usagePercent = bucket.maxUsagePercent,
                    noiseFloorDbm = RfMath.medianDbm(bucket.noiseSamples),
                    channel = RfMath.frequencyToStandardChannel(bucket.freqMhz)
                )
            }

        // Median noise floor (fixes M1: no arithmetic average on logarithmic dBm)
        val usageNoiseMedians = occupancySamples.mapNotNull { it.noiseFloorDbm }
        val resolvedNoiseFloor = monitorNoiseFloor ?: RfMath.medianDbm(usageNoiseMedians)

        val currentUtilization = currentFreqMhz?.let { curF ->
            occupancySamples.firstOrNull { it.freqMhz == curF }?.usagePercent?.roundToInt()
        } ?: if (payload.scanIntensity == RemoteScanIntensity.DEEP_DISRUPTIVE) {
            occupancySamples.maxOfOrNull { it.usagePercent.roundToInt() }
        } else null

        // Real neighbor APs ONLY when neighbor scan ran (never fabricate fake APs from occupancy %)
        val neighborAps = parseNeighborScanRows(payload.neighborScanRows, effectiveBand, scannedAtEpochMs)

        // Real spectral PSD points ONLY when spectral-scan/spectral-history returned data
        val spectralPoints = parseSpectralScanRows(payload.spectralScanRows, scannedAtEpochMs)

        // Accurate EvaluationReadiness (fixes C4)
        val trapError = payload.streamTrapError?.trim()?.takeIf { it.isNotEmpty() }
        val readiness = when {
            payload.scanIntensity == RemoteScanIntensity.SAFE_PASSIVE ->
                EvaluationReadiness.PASSIVE_SINGLE_CHANNEL_ONLY
            trapError != null && occupancySamples.isEmpty() && neighborAps.isEmpty() && spectralPoints.isEmpty() ->
                EvaluationReadiness.ERROR
            occupancySamples.isEmpty() && neighborAps.isEmpty() && spectralPoints.isEmpty() ->
                EvaluationReadiness.INSUFFICIENT_DATA
            else -> EvaluationReadiness.READY_FULL_SCAN
        }

        val transportPath = if (payload.usedCloudRelay) {
            RemoteScanTransportPath.CLOUD_RELAY_TUNNEL
        } else {
            RemoteScanTransportPath.DIRECT_MIKROTIK_API
        }

        val stackLabel = buildString {
            append(payload.stack.labelAr)
            if (!payload.routerOsVersion.isNullOrBlank()) {
                append(" v${payload.routerOsVersion}")
            }
        }
        val statusNote = buildString {
            append(stackLabel)
            when (readiness) {
                EvaluationReadiness.PASSIVE_SINGLE_CHANNEL_ONLY ->
                    append(" • قراءة سلبية آمنة للقناة الحالية (بلا انقطاع)")
                EvaluationReadiness.READY_FULL_SCAN -> {
                    append(" • مسح عميق للترددات (${occupancySamples.size} تردد")
                    if (neighborAps.isNotEmpty()) append("، ${neighborAps.size} جار")
                    if (spectralPoints.isNotEmpty()) append("، ${spectralPoints.size} نقطة طيف RF")
                    append(")")
                }
                EvaluationReadiness.INSUFFICIENT_DATA ->
                    append(" • لم تُرجع الواجهة بيانات ترددات كافية")
                EvaluationReadiness.ERROR ->
                    append(" • خطأ من RouterOS: ${trapError ?: "تعذر المسح"}")
            }
            if (payload.usedCloudRelay) {
                append(" • عبر نفق كلاود")
            }
        }

        val snapshot = RemoteNoiseFloorSnapshot(
            deviceName = deviceName,
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            interfaceName = payload.interfaceName,
            band = effectiveBand,
            noiseFloorDbm = resolvedNoiseFloor,
            currentFrequencyMhz = currentFreqMhz,
            currentChannel = currentChannel,
            channelWidthMhz = channelWidthMhz,
            centerFreq0Mhz = centerFreq0Mhz,
            extensionLayout = descriptor?.extensionLayout,
            txCcqPercent = txCcqPercent,
            channelUtilizationPercent = currentUtilization,
            neighborCount = neighborAps.size,
            connectedStationCount = connectedStationCount,
            avgStationSignalDbm = avgStationSignalDbm,
            transportPath = transportPath,
            scannedAtEpochMs = scannedAtEpochMs,
            statusNoteArabic = statusNote,
            routerOsVersion = payload.routerOsVersion,
            routerOsStack = payload.stack,
            countryCode = countryCode,
            scanIntensity = payload.scanIntensity,
            readiness = readiness,
            streamTrapError = trapError,
            cpuLoadPercent = payload.cpuLoadPercent,
            ownInterfaceMacs = buildSet {
                addAll(payload.ownInterfaceMacs)
                config["mac-address"]?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it.uppercase(Locale.ROOT)) }
                config["default-mac-address"]?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it.uppercase(Locale.ROOT)) }
            }
        )

        return RemoteSpectrumResult(
            targetId = targetId,
            band = effectiveBand,
            accessPoints = neighborAps.sortedByDescending { it.rssiDbm },
            noiseFloor = snapshot,
            detectedInterfaces = payload.allInterfaceNames,
            occupancySamples = occupancySamples,
            spectralSamples = spectralPoints,
            readiness = readiness,
            streamTrapError = trapError,
            scanIntensity = payload.scanIntensity
        )
    }

    internal fun parseNeighborScanRows(
        rows: List<Map<String, String>>,
        fallbackBand: WifiBand,
        scannedAtEpochMs: Long
    ): List<WifiAccessPoint> {
        if (rows.isEmpty()) return emptyList()
        val aps = mutableListOf<WifiAccessPoint>()
        for (row in rows) {
            val bssid = (row["address"] ?: row["bssid"] ?: row["mac-address"]).orEmpty().trim().uppercase(Locale.ROOT)
            if (bssid.isBlank()) continue
            val desc = parseRouterOsChannelDescriptor(row["channel"])
            val freqMhz = desc?.primaryFreqMhz
                ?: parseFrequencyMhz(row["channel"] ?: row["frequency"])
                ?: continue
            if (!RfMath.isSupportedRfFrequency(freqMhz)) continue
            val signal = parseSignedDbm(row["sig"] ?: row["signal"] ?: row["signal-strength"])
            val band = RfMath.frequencyToBand(freqMhz)
            val ch = RfMath.frequencyToStandardChannel(freqMhz) ?: 0
            val widthMhz = desc?.widthMhz ?: parseChannelWidthMhz(row["channel-width"]) ?: 20
            val center0 = desc?.centerFreq0Mhz
                ?: RfMath.resolveCenterFreq0Mhz(freqMhz, widthMhz, desc?.extensionLayout)
            val ssid = (row["ssid"] ?: "").trim()
            val secRaw = (row["radio-name"] ?: row["security"] ?: row["authentication"] ?: "")
            aps.add(
                WifiAccessPoint(
                    bssid = bssid,
                    ssid = ssid,
                    frequencyMhz = freqMhz,
                    channel = ch,
                    channelWidthMhz = widthMhz,
                    rssiDbm = signal ?: -100,
                    hasMeasuredRssi = signal != null,
                    securityType = if (secRaw.isBlank()) WifiSecurityType.UNKNOWN else WifiFrequencyHelper.parseSecurityType(secRaw),
                    band = band,
                    capabilities = "MIKROTIK_SCAN",
                    timestamp = scannedAtEpochMs,
                    centerFreq0Mhz = center0,
                    extensionLayout = desc?.extensionLayout
                )
            )
        }
        return aps
    }

    internal fun parseSpectralScanRows(
        rows: List<Map<String, String>>,
        scannedAtEpochMs: Long
    ): List<SpectralPsdPoint> {
        if (rows.isEmpty()) return emptyList()
        val points = mutableListOf<SpectralPsdPoint>()
        for (row in rows) {
            val freq = parseFrequencyMhz(row["freq"] ?: row["frequency"]) ?: continue
            if (!RfMath.isSupportedRfFrequency(freq)) continue
            val pwr = parseSignedDbmDouble(row["power"] ?: row["avg-power"] ?: row["peak"] ?: row["max-power"]) ?: continue
            val maxPwr = parseSignedDbmDouble(row["max-power"] ?: row["peak"])
            points.add(
                SpectralPsdPoint(
                    freqMhz = freq,
                    powerDbm = pwr,
                    maxPowerDbm = maxPwr,
                    timestampEpochMs = scannedAtEpochMs
                )
            )
        }
        return points.sortedBy { it.freqMhz }
    }

    /**
     * Exact structured parser for RouterOS `monitor["channel"]` (fixes C1).
     */
    fun parseRouterOsChannelDescriptor(raw: String?): RfMath.ParsedChannelDescriptor? =
        RfMath.parseRouterOsChannelDescriptor(raw)

    internal fun parseFrequencyMhz(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return RfMath.FREQ_MHZ_REGEX.find(text)
            ?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?.takeIf { RfMath.isSupportedRfFrequency(it) }
    }

    /**
     * Safe channel-width parser that never confuses frequency digits (`5180`, `2440`) with widths (C1).
     */
    internal fun parseChannelWidthMhz(raw: String?): Int? {
        parseRouterOsChannelDescriptor(raw)?.let { return it.widthMhz }
        return RfMath.parseChannelWidthConfigMhz(raw)
    }

    internal fun parseSignedDbm(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val match = Regex("""(-\d{2,3})""").find(text)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in -125..-20 }
    }

    internal fun parseSignedDbmDouble(raw: String?): Double? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val match = Regex("""(-\d{2,3}(?:\.\d+)?)""").find(text)
        return match?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it in -130.0..-10.0 }
    }

    internal fun parsePercent(raw: String?): Int? = parsePercentDouble(raw)?.roundToInt()

    internal fun parsePercentDouble(raw: String?): Double? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val cleaned = text.replace("%", "").trim()
        val match = Regex("""(\d+(?:\.\d+)?)""").find(cleaned)
        return match?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.coerceIn(0.0, 100.0)
    }
}

/**
 * Adapter executing safe passive or user-confirmed deep MikroTik wireless spectrum telemetry
 * over native RouterOS API.
 */
object MikrotikRemoteSpectrumAdapter {

    suspend fun scan(
        target: RemoteScanTarget,
        band: WifiBand,
        durationMs: Long = 5_000L,
        mainRouterProfile: com.example.data.network.RouterConnectionProfile? = null,
        scanIntensity: RemoteScanIntensity = RemoteScanIntensity.SAFE_PASSIVE,
        includeNeighborScan: Boolean = true,
        includeSpectralScan: Boolean = false
    ): RemoteSpectrumResult {
        val safeIp = PrivateIpGuard.requirePrivateIpv4(target.ipAddress)
        val safePort = PrivateIpGuard.requireValidPort(target.managementPort, 8728)
        val safeWebPort = PrivateIpGuard.requireValidPort(target.webManagementPort, 80)
        val passwordChars = target.resolveCredentialPassword().toCharArray()
        val isCloudRelay = mainRouterProfile?.hasCloudRelayConfig == true
        try {
            val client = if (target.isMainRouterProfile && target.sourceRouterProfile != null) {
                com.example.data.network.remote.MikrotikClientFactory.createForProfile(
                    profile = target.sourceRouterProfile
                )
            } else {
                com.example.data.network.remote.MikrotikClientFactory.createForLanDevice(
                    deviceIp = safeIp,
                    apiPort = safePort,
                    httpPort = safeWebPort,
                    username = target.username.ifBlank { "admin" },
                    password = String(passwordChars),
                    mainRouterProfile = mainRouterProfile
                )
            }
            val rawResult = client.fetchWirelessSpectrumTelemetry(
                targetBand = band,
                preferredInterface = target.preferredInterface.ifBlank { null },
                durationMs = durationMs.coerceIn(3_000L, 9_000L),
                scanIntensity = scanIntensity,
                includeNeighborScan = includeNeighborScan,
                includeSpectralScan = includeSpectralScan,
                isCloudRelay = isCloudRelay
            )
            val err = rawResult.exceptionOrNull()
            if (err is CancellationException) throw err

            val payload = rawResult.getOrElse { throw it }
            return MikrotikSpectrumParser.parsePayload(
                targetId = target.id,
                deviceName = target.displayName,
                requestedBand = band,
                payload = payload
            )
        } finally {
            RemoteSecretSanitizer.wipeChars(passwordChars)
        }
    }
}
