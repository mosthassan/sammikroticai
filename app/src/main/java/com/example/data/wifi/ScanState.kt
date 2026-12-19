package com.example.data.wifi

sealed interface ScanState {
    data class Ready(
        val accessPoints: List<WifiAccessPoint>,
        val resultsUpdated: Boolean = true,
        val capturedAtEpochMs: Long = System.currentTimeMillis()
    ) : ScanState
    object NoPermission : ScanState
    object WifiDisabled : ScanState
    object LocationServicesDisabled : ScanState
    data class Throttled(
        val cachedAccessPoints: List<WifiAccessPoint> = emptyList(),
        val retryAfterSeconds: Int = 30
    ) : ScanState
    object Empty : ScanState
    data class Error(val message: String) : ScanState
}
