package com.example.domain.network

import androidx.annotation.Keep
import com.example.data.network.DeviceCloudSyncState
import com.example.data.network.DeviceType
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterNeighborDevice
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.domain.wifi.SectorBandCompat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * A discovered [RouterNeighborDevice] paired with its currently registered [NetworkDevice]
 * (matched strictly by normalized MAC first, then IP via [DeviceIdentityResolver]).
 */
@Keep
data class AnnotatedRouterNeighbor(
    val neighbor: RouterNeighborDevice,
    val registeredDevice: NetworkDevice? = null
) {
    val isRegistered: Boolean get() = registeredDevice != null
}

/**
 * Read-only reactive facade over [NetworkRepository] (zero private storage).
 *
 * Guarantees a single source of truth across:
 * - Network Devices management (`NetworkDevicesScreen`, `MikrotikNetworkSubTabs`, `NetworkHubScreen`)
 * - Neighbor / Live discovery (`NetworkDevicesScreen` neighbors tab)
 * - WiFi Spectrum remote targets & band-filtered sectors (`WifiSpectrumViewModel`, `WifiSpectrumScreen`)
 */
class NetworkDeviceCatalog(
    private val repository: NetworkRepository
) {
    val devices: StateFlow<List<NetworkDevice>> = repository.devices
    val neighbors: StateFlow<List<RouterNeighborDevice>> = repository.neighbors
    val cloudSyncState: StateFlow<DeviceCloudSyncState> = repository.cloudSyncState
    val isRouterReachable: StateFlow<Boolean?> = repository.isRouterReachable
    val activeRouterHost: StateFlow<String> = repository.activeRouterHost
    val lastSyncTimeText: StateFlow<String> = repository.lastSyncTimeText

    /**
     * Reactive list of router neighbors annotated with their matching registered [NetworkDevice]
     * (matched by normalized MAC first, then IP).
     */
    val neighborsAnnotated: Flow<List<AnnotatedRouterNeighbor>> = combine(
        repository.neighbors,
        repository.devices
    ) { neighborsList, registeredDevices ->
        annotateNeighbors(neighborsList, registeredDevices)
    }

    /**
     * Reactive list of wireless-eligible registered devices sorted numerically by IP (APs first).
     */
    val eligibleSectors: Flow<List<NetworkDevice>> = repository.devices.map { list ->
        buildEligibleSectors(list)
    }

    /**
     * Reactive list of wireless-eligible registered devices that support [band].
     */
    fun sectorsFor(band: WifiBand): Flow<List<NetworkDevice>> = repository.devices.map { list ->
        buildEligibleSectors(list).filter { device ->
            SectorBandCompat.supports(device, band)
        }
    }

    /**
     * Reactive projection of [RemoteScanTarget]s combining the active main router profile
     * and all wireless-eligible registered devices from [NetworkRepository].
     * Any edit to name, IP, credentials, password, or wirelessInterface reflects immediately.
     */
    fun remoteScanTargets(
        activeProfileFlow: Flow<RouterConnectionProfile?>,
        profilesFlow: Flow<List<RouterConnectionProfile>>
    ): Flow<List<RemoteScanTarget>> = combine(
        repository.devices,
        activeProfileFlow,
        profilesFlow
    ) { deviceList, activeProfile, allProfiles ->
        buildRemoteScanTargets(
            devices = deviceList,
            activeProfile = activeProfile,
            allProfiles = allProfiles
        )
    }

    /**
     * Reactive lookup of a single registered device by its stable ID.
     */
    fun deviceById(deviceId: String): Flow<NetworkDevice?> = repository.devices.map { list ->
        list.firstOrNull { it.id == deviceId }
    }

    companion object {

        fun annotateNeighbors(
            neighbors: List<RouterNeighborDevice>,
            registeredDevices: List<NetworkDevice>
        ): List<AnnotatedRouterNeighbor> {
            return neighbors.map { neighbor ->
                val matched = DeviceIdentityResolver.findMatchForNeighbor(
                    neighbor = neighbor,
                    existing = registeredDevices
                )
                AnnotatedRouterNeighbor(
                    neighbor = neighbor,
                    registeredDevice = matched
                )
            }
        }

        fun buildEligibleSectors(devices: List<NetworkDevice>): List<NetworkDevice> {
            val eligible = devices.filter {
                it.deviceType in RemoteScanTarget.WIRELESS_ELIGIBLE_TYPES && it.ipAddress.isNotBlank()
            }
            val sorted = DeviceSortingAndSearch.sortNetworkDevices(eligible, DeviceSortOption.IP_ASC)
            return sorted.sortedBy { if (it.deviceType == DeviceType.ACCESS_POINT) 0 else 1 }
        }

        fun buildRemoteScanTargets(
            devices: List<NetworkDevice>,
            activeProfile: RouterConnectionProfile?,
            allProfiles: List<RouterConnectionProfile>
        ): List<RemoteScanTarget> {
            val list = mutableListOf<RemoteScanTarget>()
            val seenIps = HashSet<String>()

            val resolvedRouter = activeProfile
                ?: allProfiles.firstOrNull { it.isActive }
                ?: allProfiles.firstOrNull { it.isDefault }
                ?: allProfiles.firstOrNull()

            if (resolvedRouter != null && resolvedRouter.host.isNotBlank()) {
                val routerTarget = RemoteScanTarget.fromMainRouterProfile(resolvedRouter)
                list.add(routerTarget)
                seenIps.add(routerTarget.ipAddress.trim())
            }

            val wirelessDevices = devices
                .filter { it.deviceType in RemoteScanTarget.WIRELESS_ELIGIBLE_TYPES && it.ipAddress.isNotBlank() }
            for (device in wirelessDevices) {
                val target = RemoteScanTarget.fromNetworkDevice(device)
                if (seenIps.add(target.ipAddress.trim())) {
                    list.add(target)
                }
            }
            return DeviceSortingAndSearch.sortRemoteTargets(list, DeviceSortOption.IP_ASC)
        }
    }
}
