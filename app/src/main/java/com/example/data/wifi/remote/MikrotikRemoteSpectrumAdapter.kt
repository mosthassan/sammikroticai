package com.example.data.wifi.remote

import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.MikrotikApiClient
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import com.example.data.wifi.WifiSecurityType
import kotlinx.coroutines.CancellationException
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Raw RouterOS wireless telemetry returned by [MikrotikApiClient.fetchWirelessSpectrumTelemetry].
 */
data class RawMikrotikSpectrumPayload(
    val interfaceName: String,
    val isWifiWave2: Boolean,
    val allInterfaceNames: List<String>,
    val interfaceConfigRow: Map<String, String>,
    val monitorRow: Map<String, String>,
    val frequencyUsageRows: List<Map<String, String>>
)

/**
 * Pure parser transforming MikroTik RouterOS legacy (`/interface/wireless`) and Wave2
 * (`/interface/wifi`) telemetry into unified [RemoteSpectrumResult].
 *
 * Merges passive `frequency-usage` occupancy (%) and `noise-floor` (dBm) into equivalent
 * [WifiAccessPoint] interference markers so `WifiSpectrumGraph` and `ChannelRecommendationEngine`
 * automatically highlight congested frequencies and recommend the cleanest channel—without
 * disconnecting any subscriber.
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
            val inferred = inferBandFromRow(row)
            inferred == targetBand
        }
        return bandMatches.firstOrNull() ?: enabled.first()
    }

    private fun inferBandFromRow(row: Map<String, String>): WifiBand? {
        val freq = parseFrequencyMhz(
            row["frequency"] ?: row["channel.frequency"] ?: row["channel"]
        )
        if (freq != null && freq in 2400..5900) {
            return WifiFrequencyHelper.frequencyToBand(freq)
        }
        val bandStr = (row["band"] ?: row["channel.band"] ?: row["configuration.mode"] ?: "")
            .lowercase(Locale.ROOT)
        return when {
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

        val currentFreqMhz = parseFrequencyMhz(
            monitor["channel"]
                ?: monitor["frequency"]
                ?: config["frequency"]
                ?: config["channel.frequency"]
        )
        val effectiveBand = currentFreqMhz?.let { WifiFrequencyHelper.frequencyToBand(it) } ?: requestedBand
        val currentChannel = currentFreqMhz?.let { WifiFrequencyHelper.frequencyToChannel(it) }
            ?.takeIf { it > 0 }
        val channelWidthMhz = parseChannelWidthMhz(
            monitor["channel"]
                ?: config["channel-width"]
                ?: config["channel.width"]
        )
        val monitorNoiseFloor = parseSignedDbm(monitor["noise-floor"])
        val txCcqPercent = parsePercent(
            monitor["overall-tx-ccq"] ?: monitor["tx-ccq"]
        )

        // Aggregate frequency-usage rows by frequency (take peak utilization & worst noise floor per freq)
        data class FreqBucket(
            val freqMhz: Int,
            val maxUsagePercent: Double,
            val worstNoiseFloorDbm: Int?
        )

        val buckets = LinkedHashMap<Int, FreqBucket>()
        for (row in payload.frequencyUsageRows) {
            val freq = parseFrequencyMhz(row["freq"] ?: row["frequency"]) ?: continue
            if (freq !in 2400..5900) continue
            val usage = parsePercentDouble(row["usage"] ?: row["use"] ?: row["busy"]) ?: 0.0
            val rowNoise = parseSignedDbm(row["noise-floor"] ?: row["nf"])

            val existing = buckets[freq]
            if (existing == null) {
                buckets[freq] = FreqBucket(freq, usage, rowNoise)
            } else {
                buckets[freq] = FreqBucket(
                    freqMhz = freq,
                    maxUsagePercent = maxOf(existing.maxUsagePercent, usage),
                    worstNoiseFloorDbm = when {
                        existing.worstNoiseFloorDbm == null -> rowNoise
                        rowNoise == null -> existing.worstNoiseFloorDbm
                        else -> maxOf(existing.worstNoiseFloorDbm, rowNoise)
                    }
                )
            }
        }

        // Derive effective Noise Floor: monitor noise-floor preferred, else median/average of usage noise floors
        val usageNoiseValues = buckets.values.mapNotNull { it.worstNoiseFloorDbm }
        val resolvedNoiseFloor = monitorNoiseFloor ?: usageNoiseValues.takeIf { it.isNotEmpty() }?.average()?.roundToInt()

        // Current channel utilization from matching frequency bucket
        val currentUtilization = currentFreqMhz?.let { curF ->
            buckets[curF]?.maxUsagePercent?.roundToInt()
        } ?: buckets.values.maxOfOrNull { it.maxUsagePercent.roundToInt() }

        // Merge frequency-usage occupancy + noise floor into WifiAccessPoint entries for graph & rating
        val accessPoints = mutableListOf<WifiAccessPoint>()
        val sortedBuckets = buckets.values.sortedBy { it.freqMhz }
        for (bucket in sortedBuckets) {
            val band = WifiFrequencyHelper.frequencyToBand(bucket.freqMhz)
            val channel = WifiFrequencyHelper.frequencyToChannel(bucket.freqMhz)
            if (channel <= 0) continue

            // Only emit interference markers when measurable channel activity exists (>= 3% usage)
            // or elevated noise floor (> -86 dBm) so clean channels still receive 10/10 stars.
            val hasMeasurableActivity = bucket.maxUsagePercent >= 3.0 ||
                (bucket.worstNoiseFloorDbm != null && bucket.worstNoiseFloorDbm > -86)
            if (!hasMeasurableActivity) continue

            val mappedRssi = mapUsageAndNoiseToEquivalentRssi(
                usagePercent = bucket.maxUsagePercent,
                noiseFloorDbm = bucket.worstNoiseFloorDbm ?: resolvedNoiseFloor
            )
            val usageInt = bucket.maxUsagePercent.roundToInt().coerceIn(0, 100)
            val syntheticBssid = String.format(
                Locale.US,
                "02:4D:54:%02X:%02X:%02X",
                (bucket.freqMhz shr 8) and 0xFF,
                bucket.freqMhz and 0xFF,
                channel and 0xFF
            )
            accessPoints.add(
                WifiAccessPoint(
                    ssid = "إشغال ميكروتك ${usageInt}% (${bucket.freqMhz}MHz)",
                    bssid = syntheticBssid,
                    frequencyMhz = bucket.freqMhz,
                    channel = channel,
                    channelWidthMhz = channelWidthMhz ?: 20,
                    rssiDbm = mappedRssi,
                    band = band,
                    securityType = WifiSecurityType.UNKNOWN,
                    capabilities = "MIKROTIK_FREQ_USAGE",
                    timestamp = scannedAtEpochMs
                )
            )
        }

        val statusNote = buildString {
            append(if (payload.isWifiWave2) "RouterOS v7 (WiFi Wave2)" else "RouterOS Wireless")
            append(" • مسح سلبي آمن بدون فصل المشتركين")
            if (buckets.isEmpty()) {
                append(" • تم جلب قراءة التشويش الحقيقي مباشرة")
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
            txCcqPercent = txCcqPercent,
            channelUtilizationPercent = currentUtilization,
            neighborCount = accessPoints.size,
            transportPath = RemoteScanTransportPath.DIRECT_MIKROTIK_API,
            scannedAtEpochMs = scannedAtEpochMs,
            statusNoteArabic = statusNote
        )

        return RemoteSpectrumResult(
            targetId = targetId,
            band = effectiveBand,
            accessPoints = accessPoints.sortedByDescending { it.rssiDbm },
            noiseFloor = snapshot,
            detectedInterfaces = payload.allInterfaceNames
        )
    }

    /**
     * Converts MikroTik frequency utilization (%) + noise floor (dBm) into an equivalent RSSI
     * level (-92 dBm .. -45 dBm) so `WifiSpectrumGraph` and `ChannelRecommendationEngine`
     * penalize busy/noisy frequencies proportionally.
     */
    internal fun mapUsageAndNoiseToEquivalentRssi(
        usagePercent: Double,
        noiseFloorDbm: Int?
    ): Int {
        val clampedUsage = usagePercent.coerceIn(0.0, 100.0)
        val usageRssi = (-92.0 + (clampedUsage * 0.45)).roundToInt() // 10% -> -88, 50% -> -70, 90% -> -52
        val noiseBoost = when {
            noiseFloorDbm == null -> 0
            noiseFloorDbm > -75 -> 8
            noiseFloorDbm > -82 -> 5
            noiseFloorDbm > -88 -> 2
            else -> 0
        }
        return (usageRssi + noiseBoost).coerceIn(-94, -42)
    }

    internal fun parseFrequencyMhz(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val match = Regex("""\b(24\d{2}|5\d{3})\b""").find(text)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    internal fun parseChannelWidthMhz(raw: String?): Int? {
        val text = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (text.isEmpty()) return null
        return when {
            text.contains("160") -> 160
            text.contains("80") -> 80
            text.contains("40") -> 40
            text.contains("20") -> 20
            text.contains("10") -> 10
            text.contains("5mhz") -> 5
            else -> null
        }
    }

    internal fun parseSignedDbm(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val match = Regex("""(-\d{2,3})""").find(text)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in -125..-30 }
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
 * Adapter executing passive MikroTik wireless spectrum & Noise Floor capture over native RouterOS API.
 */
object MikrotikRemoteSpectrumAdapter {

    suspend fun scan(
        target: RemoteScanTarget,
        band: WifiBand,
        durationMs: Long = 3_500L,
        mainRouterProfile: com.example.data.network.RouterConnectionProfile? = null
    ): RemoteSpectrumResult {
        val safeIp = PrivateIpGuard.requirePrivateIpv4(target.ipAddress)
        val safePort = PrivateIpGuard.requireValidPort(target.managementPort, 8728)
        val safeWebPort = PrivateIpGuard.requireValidPort(target.webManagementPort, 80)
        val passwordChars = target.resolveCredentialPassword().toCharArray()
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
                durationMs = durationMs.coerceIn(3_000L, 4_000L)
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
