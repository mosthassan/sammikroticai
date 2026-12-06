package com.example.data.wifi

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

class WifiScannerManager(private val context: Context) {

    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    @Volatile
    private var lastSuccessfulScan: List<WifiAccessPoint> = emptyList()

    @Volatile
    private var lastSuccessfulScanTimeMs: Long = 0L

    fun getLastCachedScan(): List<WifiAccessPoint> = lastSuccessfulScan

    fun getLastCachedScanTimestamp(): Long = lastSuccessfulScanTimeMs

    /**
     * Resolves fresh scan results against the in-memory Sticky Cache so Android Wi-Fi scan
     * throttling never blanks out the star ratings once a valid scan has been obtained.
     */
    fun resolveWithStickyCache(freshResults: List<WifiAccessPoint>): List<WifiAccessPoint> {
        return if (freshResults.isNotEmpty()) {
            lastSuccessfulScan = freshResults
            lastSuccessfulScanTimeMs = System.currentTimeMillis()
            freshResults
        } else {
            lastSuccessfulScan
        }
    }

    /**
     * Checks whether mandatory runtime location/nearby permissions are granted
     */
    fun hasRequiredPermissions(): Boolean {
        val fineLocationGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val nearbyGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.NEARBY_WIFI_DEVICES
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        return fineLocationGranted || nearbyGranted
    }

    /**
     * Checks if WiFi radio is currently active on device
     */
    fun isWifiEnabled(): Boolean {
        return wifiManager?.isWifiEnabled == true
    }

    /**
     * Queries OS Wi-Fi scan throttling status on Android 11+ (API 30+), falling back safely.
     */
    fun isScanThrottleEnabledCompat(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                wifiManager?.isScanThrottleEnabled == true
            } catch (_: Throwable) {
                true
            }
        } else {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        }
    }

    /**
     * Scans for WiFi Access Points and returns an explicit ScanState.
     * Strictly uses real hardware scan results with zero mock or fake telemetry.
     */
    fun scan(): ScanState {
        if (!hasRequiredPermissions()) {
            return ScanState.NoPermission
        }

        val wm = wifiManager ?: return ScanState.Error("خدمة فحص الواي فاي غير متوفرة على هذا الجهاز")

        if (!wm.isWifiEnabled) {
            return ScanState.WifiDisabled
        }

        return try {
            val rawResults: List<ScanResult> = wm.scanResults ?: emptyList()
            val mapped = if (rawResults.isEmpty()) emptyList() else mapScanResults(rawResults)
            val resolved = resolveWithStickyCache(mapped)
            if (resolved.isEmpty()) ScanState.Empty else ScanState.Ready(resolved)
        } catch (e: SecurityException) {
            ScanState.NoPermission
        } catch (e: Exception) {
            if (lastSuccessfulScan.isNotEmpty()) {
                ScanState.Ready(lastSuccessfulScan)
            } else {
                ScanState.Error(e.message ?: "فشل فحص الترددات اللاسلكية")
            }
        }
    }

    /**
     * Performs a scan trigger and returns raw Access Points.
     */
    fun getScannedAccessPoints(): List<WifiAccessPoint> {
        return when (val state = scan()) {
            is ScanState.Ready -> state.accessPoints
            else -> emptyList()
        }
    }

    /**
     * Retrieves current active WiFi connection information (SSID, BSSID, RSSI, Frequency, Channel, Link Speed, IP)
     */
    fun getCurrentConnectionInfo(): CurrentWifiConnection {
        val wm = wifiManager ?: return CurrentWifiConnection()
        return try {
            val info = wm.connectionInfo ?: return CurrentWifiConnection()
            val ssidRaw = info.ssid ?: ""
            val cleanSsid = ssidRaw.trim('\"')
            val isConnected = cleanSsid.isNotBlank() && cleanSsid != "<unknown ssid>" && info.networkId != -1
            if (!isConnected) return CurrentWifiConnection()

            val freq = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) info.frequency else 2412
            val channel = WifiFrequencyHelper.frequencyToChannel(freq)
            val ipInt = info.ipAddress
            val ipStr = if (ipInt != 0) {
                String.format(
                    java.util.Locale.US,
                    "%d.%d.%d.%d",
                    ipInt and 0xff,
                    ipInt shr 8 and 0xff,
                    ipInt shr 16 and 0xff,
                    ipInt shr 24 and 0xff
                )
            } else ""

            // Calculate approximate distance using free space path loss
            val exp = (27.55 - (20 * kotlin.math.log10(freq.toDouble().coerceAtLeast(1.0))) + kotlin.math.abs(info.rssi)) / 20.0
            val distance = Math.pow(10.0, exp)

            CurrentWifiConnection(
                isConnected = true,
                ssid = cleanSsid,
                bssid = info.bssid ?: "",
                frequencyMhz = freq,
                channel = channel,
                rssiDbm = info.rssi,
                linkSpeedMbps = info.linkSpeed,
                ipAddress = ipStr,
                distanceMetersApprox = distance
            )
        } catch (_: Exception) {
            CurrentWifiConnection()
        }
    }

    /**
     * Triggers active hardware scan if supported
     */
    fun triggerHardwareScan(): Boolean {
        return try {
            wifiManager?.startScan() ?: false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Listens to hardware WiFi scan updates via BroadcastReceiver emitting ScanState.
     * Uses RECEIVER_NOT_EXPORTED for Android 14+ (API 34) security compliance.
     */
    fun observeScanState(): Flow<ScanState> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                trySend(scan())
            }
        }

        val intentFilter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        // Android 14+ requires explicit exported flag; use NOT_EXPORTED as this is an internal scan receiver
        ContextCompat.registerReceiver(
            context,
            receiver,
            intentFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        // Send initial state immediately
        trySend(scan())

        awaitClose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {}
        }
    }

    /**
     * Listens to hardware WiFi scan updates via BroadcastReceiver.
     * Uses RECEIVER_NOT_EXPORTED for Android 14+ (API 34) security compliance.
     */
    fun observeScanResults(): Flow<List<WifiAccessPoint>> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val aps = getScannedAccessPoints()
                trySend(aps)
            }
        }

        val intentFilter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        // Android 14+ requires explicit exported flag; use NOT_EXPORTED as this is an internal scan receiver
        ContextCompat.registerReceiver(
            context,
            receiver,
            intentFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        // Send initial state immediately
        trySend(getScannedAccessPoints())

        awaitClose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {}
        }
    }

    private fun mapScanResults(results: List<ScanResult>): List<WifiAccessPoint> {
        return results.map { result ->
            val freq = result.frequency
            val band = WifiFrequencyHelper.frequencyToBand(freq)
            val channel = WifiFrequencyHelper.frequencyToChannel(freq)
            val channelWidth = WifiFrequencyHelper.getChannelWidthMhz(result)
            val security = WifiFrequencyHelper.parseSecurityType(result.capabilities ?: "")

            WifiAccessPoint(
                bssid = result.BSSID ?: "00:00:00:00:00:00",
                ssid = result.SSID ?: "",
                frequencyMhz = freq,
                channel = channel,
                channelWidthMhz = channelWidth,
                rssiDbm = result.level,
                securityType = security,
                band = band,
                capabilities = result.capabilities ?: "",
                timestamp = System.currentTimeMillis()
            )
        }.sortedByDescending { it.rssiDbm }
    }
}
