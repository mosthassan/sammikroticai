package com.example.data.wifi

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.Locale
import kotlin.math.pow

class WifiScannerManager(private val context: Context) {

    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val locationManager: LocationManager? =
        context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private val lastScanCacheLock = Any()
    @Volatile
    private var lastNonEmptyScanCache: List<WifiAccessPoint> = emptyList()

    /**
     * Tracks successful hardware `startScan()` calls for Android 9+ throttle transparency (4 / 120s).
     */
    private val scanAttemptTimestampsMs = ArrayDeque<Long>()

    /**
     * Returns sticky cache annotated with real age & staleness (>60s) (fixes H6).
     */
    fun resolveWithStickyCache(freshResults: List<WifiAccessPoint>): List<WifiAccessPoint> {
        synchronized(lastScanCacheLock) {
            return if (freshResults.isNotEmpty()) {
                lastNonEmptyScanCache = freshResults
                freshResults
            } else {
                val now = System.currentTimeMillis()
                lastNonEmptyScanCache.map { ap ->
                    val age = (now - ap.timestamp).coerceAtLeast(0L)
                    ap.copy(ageMs = age, isStale = age > STALE_WARNING_AGE_MS)
                }.filter { it.ageMs <= STALE_CACHE_HARD_DROP_MS }
            }
        }
    }

    fun clearScanCache() {
        synchronized(lastScanCacheLock) {
            lastNonEmptyScanCache = emptyList()
        }
    }

    /**
     * Fixed permission check (fixes M5):
     * On API 23..32 AND API 33+ reading `WifiManager.scanResults` requires `ACCESS_FINE_LOCATION`
     * (never auto-returning `true` on API <= 32!).
     */
    fun hasRequiredPermissions(): Boolean {
        val fineLocationGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineLocationGranted) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Either NEARBY_WIFI_DEVICES + FINE_LOCATION or FINE_LOCATION alone on some builds
            val nearbyGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.NEARBY_WIFI_DEVICES
            ) == PackageManager.PERMISSION_GRANTED
            nearbyGranted || fineLocationGranted
        } else {
            true
        }
    }

    /**
     * Checks system Location toggle required by Android 6+ to return `scanResults` (fixes M5).
     */
    fun isLocationEnabled(): Boolean {
        val lm = locationManager ?: return true
        return runCatching { LocationManagerCompat.isLocationEnabled(lm) }.getOrDefault(true)
    }

    fun isWifiEnabled(): Boolean = runCatching { wifiManager?.isWifiEnabled ?: false }.getOrDefault(false)

    fun isScanThrottleEnabledCompat(): Boolean {
        val wm = wifiManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { wm.isScanThrottleEnabled }.getOrDefault(true)
        } else {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        }
    }

    /**
     * Estimates seconds until Android 9+ allows the next foreground `startScan()` (4 scans / 120s).
     */
    fun estimateThrottleWaitSeconds(nowMs: Long = System.currentTimeMillis()): Int {
        if (!isScanThrottleEnabledCompat()) return 0
        synchronized(scanAttemptTimestampsMs) {
            while (scanAttemptTimestampsMs.isNotEmpty() && nowMs - scanAttemptTimestampsMs.first() >= 120_000L) {
                scanAttemptTimestampsMs.removeFirst()
            }
            if (scanAttemptTimestampsMs.size < 4) return 0
            val oldest = scanAttemptTimestampsMs.first()
            return (((oldest + 120_000L) - nowMs) / 1000L).toInt().coerceIn(1, 120)
        }
    }

    @SuppressLint("MissingPermission")
    fun scan(): ScanState {
        val wm = wifiManager ?: return ScanState.Error("محول Wi-Fi غير متاح في هذا الجهاز.")
        if (!hasRequiredPermissions()) return ScanState.NoPermission
        if (!isLocationEnabled()) return ScanState.LocationServicesDisabled
        if (!isWifiEnabled()) return ScanState.WifiDisabled

        return try {
            val rawResults = wm.scanResults.orEmpty()
            val mapped = mapScanResults(rawResults)
            val resolved = resolveWithStickyCache(mapped)
            if (resolved.isEmpty()) {
                ScanState.Empty
            } else {
                ScanState.Ready(
                    accessPoints = resolved,
                    resultsUpdated = false,
                    capturedAtEpochMs = System.currentTimeMillis()
                )
            }
        } catch (se: SecurityException) {
            ScanState.NoPermission
        } catch (e: Throwable) {
            ScanState.Error("تعذر قراءة نتائج Wi-Fi: ${e.message ?: "خطأ غير معروف"}")
        }
    }

    @SuppressLint("MissingPermission", "Deprecation")
    fun getCurrentConnectionInfo(): CurrentWifiConnection {
        val wm = wifiManager ?: return CurrentWifiConnection()
        if (!hasRequiredPermissions() || !isWifiEnabled()) {
            return CurrentWifiConnection()
        }
        return try {
            val info = wm.connectionInfo ?: return CurrentWifiConnection()
            val bssid = info.bssid.orEmpty()
            val rawSsid = info.ssid.orEmpty().replace("\"", "")
            val isConnected = info.networkId != -1 &&
                bssid.isNotBlank() &&
                bssid != "02:00:00:00:00:00" &&
                bssid != "00:00:00:00:00:00"

            if (!isConnected) return CurrentWifiConnection()

            val freq = info.frequency
            val ch = WifiFrequencyHelper.frequencyToChannel(freq)
            val rssi = info.rssi
            val linkSpeed = info.linkSpeed
            val ipInt = info.ipAddress
            val ipString = if (ipInt != 0) {
                String.format(
                    Locale.US,
                    "%d.%d.%d.%d",
                    ipInt and 0xff,
                    ipInt shr 8 and 0xff,
                    ipInt shr 16 and 0xff,
                    ipInt shr 24 and 0xff
                )
            } else ""

            // M10: Uncalibrated relative FSPL estimate (assumes 0 dBm EIRP — NOT an absolute distance measurement).
            val distance = if (rssi < 0 && freq > 0) {
                val exp = (27.55 - (20 * kotlin.math.log10(freq.toDouble())) + kotlin.math.abs(rssi)) / 20.0
                10.0.pow(exp)
            } else 0.0

            CurrentWifiConnection(
                isConnected = true,
                ssid = if (rawSsid == "<unknown ssid>" || rawSsid.isBlank()) "شبكة متصلة" else rawSsid,
                bssid = bssid.uppercase(Locale.US),
                frequencyMhz = freq,
                channel = ch,
                rssiDbm = rssi,
                linkSpeedMbps = linkSpeed,
                ipAddress = ipString,
                distanceMetersApprox = distance,
                isDistanceUncalibratedRelative = true
            )
        } catch (_: Throwable) {
            CurrentWifiConnection()
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun triggerHardwareScan(): Boolean {
        val wm = wifiManager ?: return false
        if (!hasRequiredPermissions() || !isLocationEnabled() || !isWifiEnabled()) return false
        val started = runCatching { wm.startScan() }.getOrDefault(false)
        if (started) {
            synchronized(scanAttemptTimestampsMs) {
                val now = System.currentTimeMillis()
                scanAttemptTimestampsMs.addLast(now)
                while (scanAttemptTimestampsMs.isNotEmpty() && now - scanAttemptTimestampsMs.first() >= 120_000L) {
                    scanAttemptTimestampsMs.removeFirst()
                }
            }
        }
        return started
    }

    /**
     * Event-driven scan observer listening for [WifiManager.SCAN_RESULTS_AVAILABLE_ACTION]
     * and exposing [WifiManager.EXTRA_RESULTS_UPDATED] honestly (fixes H5 & L3).
     */
    @SuppressLint("MissingPermission")
    fun observeScanState(): Flow<ScanState> = callbackFlow {
        val wm = wifiManager
        if (wm == null) {
            trySend(ScanState.Error("محول Wi-Fi غير متاح في هذا الجهاز."))
            close()
            return@callbackFlow
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val updated = intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) ?: false
                if (!hasRequiredPermissions()) {
                    trySend(ScanState.NoPermission)
                    return
                }
                if (!isLocationEnabled()) {
                    trySend(ScanState.LocationServicesDisabled)
                    return
                }
                if (!isWifiEnabled()) {
                    trySend(ScanState.WifiDisabled)
                    return
                }
                val rawResults = runCatching { wm.scanResults.orEmpty() }.getOrDefault(emptyList())
                val mapped = mapScanResults(rawResults)
                val resolved = resolveWithStickyCache(mapped)
                if (!updated && isScanThrottleEnabledCompat()) {
                    val waitSec = estimateThrottleWaitSeconds().coerceAtLeast(15)
                    trySend(ScanState.Throttled(cachedAccessPoints = resolved, retryAfterSeconds = waitSec))
                } else if (resolved.isEmpty()) {
                    trySend(ScanState.Empty)
                } else {
                    trySend(
                        ScanState.Ready(
                            accessPoints = resolved,
                            resultsUpdated = updated,
                            capturedAtEpochMs = System.currentTimeMillis()
                        )
                    )
                }
            }
        }

        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }

        // Emit immediate snapshot without falsely marking it as freshly updated
        trySend(scan())

        awaitClose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun mapScanResults(rawResults: List<ScanResult>): List<WifiAccessPoint> {
        val nowEpochMs = System.currentTimeMillis()
        val nowElapsedUs = SystemClock.elapsedRealtimeNanos() / 1_000L

        return rawResults
            .filter { it.frequency > 0 && RfMath.isSupportedRfFrequency(it.frequency) }
            .map { result ->
                val rawSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    result.wifiSsid?.toString()?.trim()?.removeSurrounding("\"") ?: ""
                } else {
                    @Suppress("DEPRECATION")
                    result.SSID.orEmpty()
                }
                val freq = result.frequency
                val band = RfMath.frequencyToBand(freq)
                val channel = RfMath.frequencyToStandardChannel(freq) ?: 0
                val width = WifiFrequencyHelper.getChannelWidthMhz(result)
                val (center0, center1) = WifiFrequencyHelper.getCenterFrequencies(result)
                val security = WifiFrequencyHelper.parseSecurityType(result.capabilities.orEmpty())

                // H6: Compute real measurement age from ScanResult.timestamp (microseconds since boot)
                val ageMs = computeScanAgeMs(result.timestamp, nowElapsedUs)
                val seenAtEpochMs = (nowEpochMs - ageMs).coerceAtLeast(0L)
                val (bssUtil, stationCnt) = parseBssLoadInformationElement(result)

                WifiAccessPoint(
                    bssid = result.BSSID?.uppercase(Locale.US) ?: "00:00:00:00:00:00",
                    ssid = rawSsid,
                    frequencyMhz = freq,
                    channel = channel,
                    channelWidthMhz = width,
                    rssiDbm = result.level,
                    securityType = security,
                    band = band,
                    capabilities = result.capabilities.orEmpty(),
                    timestamp = seenAtEpochMs,
                    centerFreq0Mhz = center0,
                    centerFreq1Mhz = center1,
                    hasMeasuredRssi = true,
                    bssLoadUtilizationPercent = bssUtil,
                    stationCount = stationCnt,
                    isStale = ageMs > STALE_WARNING_AGE_MS,
                    ageMs = ageMs
                )
            }
            .distinctBy { it.bssid }
            .sortedByDescending { it.rssiDbm }
    }

    /**
     * Parses IEEE 802.11 BSS Load IE (Element ID = 11, length >= 5 bytes) on Android 11+ (API 30+).
     * Layout: [station_count LSB, MSB, channel_utilization (0..255), admission_cap LSB, MSB].
     */
    private fun parseBssLoadInformationElement(result: ScanResult): Pair<Int?, Int?> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null to null
        val ies = runCatching { result.informationElements }.getOrNull() ?: return null to null
        val bssLoad = ies.firstOrNull { it.id == 11 } ?: return null to null
        return runCatching {
            val buf = bssLoad.bytes.duplicate()
            if (buf.remaining() < 5) return null to null
            val staLsb = buf.get().toInt() and 0xFF
            val staMsb = buf.get().toInt() and 0xFF
            val utilRaw = buf.get().toInt() and 0xFF
            val stations = (staMsb shl 8) or staLsb
            val utilPercent = ((utilRaw * 100.0) / 255.0).toInt().coerceIn(0, 100)
            utilPercent to stations
        }.getOrDefault(null to null)
    }

    companion object {
        const val STALE_WARNING_AGE_MS = 60_000L
        const val STALE_CACHE_HARD_DROP_MS = 120_000L

        /**
         * Converts Android [ScanResult.timestamp] (microseconds since boot) to age in milliseconds.
         */
        fun computeScanAgeMs(resultTimestampUs: Long, nowElapsedUs: Long): Long {
            if (resultTimestampUs <= 0L || nowElapsedUs <= 0L) return 0L
            return ((nowElapsedUs - resultTimestampUs) / 1_000L).coerceAtLeast(0L)
        }
    }
}
