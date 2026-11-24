package com.example.domain.network

import com.example.data.network.ClientConnectionSource
import com.example.data.network.MikrotikApiClient
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterNeighborDevice
import com.example.data.network.VlanConnectedClient
import com.example.data.network.VlanRawRouterPayload
import com.example.data.network.VlanTelemetryCard
import com.example.data.network.VlanTelemetrySnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Smart-Cached MikroTik VLAN & Access Point Telemetry Aggregator.
 *
 * Key guarantees:
 * 1. 25-second in-memory TTL cache + Mutex request coalescing so concurrent callers
 *    (UI tabs & Sam AI Copilot) never bombard the router CPU.
 * 2. Single-socket API batch with `.proplist=` projection + RouterOS v7 REST fallback.
 * 3. Strict active client isolation:
 *    - Hotspot VLANs: count ONLY `/ip/hotspot/active/print` as active connected clients;
 *      unauthenticated DHCP leases are kept separately in `waitingDhcpClients`.
 *    - Non-Hotspot VLANs: count ONLY live active devices (`/interface/bridge/host`,
 *      DHCP leases with `last-seen < 3m`, or `reachable` ARP entries).
 */
object VlanTelemetryService {

    const val CACHE_TTL_MS: Long = 25_000L

    private val snapshotCache = ConcurrentHashMap<String, VlanTelemetrySnapshot>()
    private val fetchMutex = Mutex()

    fun invalidateCache(profileId: String? = null) {
        if (profileId.isNullOrBlank()) {
            snapshotCache.clear()
        } else {
            snapshotCache.remove(profileId)
        }
    }

    fun getCachedSnapshotIfFresh(profileId: String): VlanTelemetrySnapshot? {
        val cached = snapshotCache[profileId] ?: return null
        val ageMs = System.currentTimeMillis() - cached.capturedAtEpochMs
        return if (ageMs in 0 until CACHE_TTL_MS) cached.copy(fromCache = true) else null
    }

    suspend fun getOrFetchSnapshot(
        profile: RouterConnectionProfile?,
        savedDevices: List<NetworkDevice> = emptyList(),
        neighbors: List<RouterNeighborDevice> = emptyList(),
        forceRefresh: Boolean = false
    ): Result<VlanTelemetrySnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val target = profile?.takeIf { it.host.isNotBlank() }
                ?: throw IllegalStateException("لا يوجد ملف راوتر متصل حالياً. يرجى ضبط الراوتر من بوابة الراوترات.")

            if (!forceRefresh) {
                getCachedSnapshotIfFresh(target.id)?.let { return@runCatching it }
            }

            fetchMutex.withLock {
                if (!forceRefresh) {
                    getCachedSnapshotIfFresh(target.id)?.let { return@withLock it }
                }

                val client = MikrotikApiClient(
                    host = target.host.trim(),
                    apiPort = target.apiPort.takeIf { it > 0 } ?: 8728,
                    httpPort = target.webPort.takeIf { it > 0 } ?: 80,
                    username = target.username.ifBlank { "admin" },
                    password = target.password
                )

                val payload = fetchRawPayload(client)
                val routerLabel = if (target.name.isNotBlank() && target.name != target.host) {
                    "${target.name} (${target.host})"
                } else {
                    target.host
                }

                val built = buildVlanTelemetrySnapshot(
                    profileId = target.id,
                    routerHost = target.host.trim(),
                    routerLabel = routerLabel,
                    payload = payload,
                    savedDevices = savedDevices,
                    neighbors = neighbors,
                    capturedAtEpochMs = System.currentTimeMillis()
                )
                snapshotCache[target.id] = built
                built
            }
        }
    }

    /**
     * Live `/interface/monitor-traffic` probe for ONE selected VLAN interface only.
     * Returns Pair(liveDownloadMbps [TX out to clients], liveUploadMbps [RX in from clients]).
     */
    suspend fun sampleSingleVlanSpeed(
        profile: RouterConnectionProfile?,
        vlanInterfaceName: String
    ): Pair<Double, Double> = withContext(Dispatchers.IO) {
        val target = profile?.takeIf { it.host.isNotBlank() } ?: return@withContext (0.0 to 0.0)
        val cleanName = vlanInterfaceName.trim()
        if (cleanName.isBlank()) return@withContext (0.0 to 0.0)

        val client = MikrotikApiClient(
            host = target.host.trim(),
            apiPort = target.apiPort.takeIf { it > 0 } ?: 8728,
            httpPort = target.webPort.takeIf { it > 0 } ?: 80,
            username = target.username.ifBlank { "admin" },
            password = target.password
        )

        val speedPair = runCatching {
            client.withAuthenticatedApiSocket(readTimeoutMs = 2_800) { input, output ->
                val rows = client.runApiCommand(
                    input,
                    output,
                    listOf("/interface/monitor-traffic", "=interface=$cleanName", "=once=")
                )
                val first = rows.firstOrNull().orEmpty()
                val txBps = first["tx-bits-per-second"]?.toDoubleOrNull() ?: 0.0
                val rxBps = first["rx-bits-per-second"]?.toDoubleOrNull() ?: 0.0
                val dlMbps = kotlin.math.round((txBps / 1_000_000.0) * 100.0) / 100.0
                val ulMbps = kotlin.math.round((rxBps / 1_000_000.0) * 100.0) / 100.0
                dlMbps to ulMbps
            }
        }.getOrDefault(0.0 to 0.0)

        // Update cached snapshot's live speeds in memory without altering capturedAtEpochMs
        snapshotCache[target.id]?.let { existing ->
            val updated = existing.copy(
                vlans = existing.vlans.map { card ->
                    if (card.name.equals(cleanName, ignoreCase = true)) {
                        card.copy(
                            liveDownloadMbps = speedPair.first,
                            liveUploadMbps = speedPair.second
                        )
                    } else card
                }
            )
            snapshotCache[target.id] = updated
        }
        speedPair
    }

    private suspend fun fetchRawPayload(client: MikrotikApiClient): VlanRawRouterPayload {
        val socketRes = runCatching {
            client.withAuthenticatedApiSocket(readTimeoutMs = 10_000) { input, output ->
                val resMap = runCatching {
                    client.runApiCommand(
                        input,
                        output,
                        listOf("/system/resource/print", "=.proplist=cpu-load,uptime")
                    ).firstOrNull().orEmpty()
                }.getOrDefault(emptyMap())

                val cpuLoad = resMap["cpu-load"]?.toIntOrNull() ?: 0
                val routerUptime = resMap["uptime"].orEmpty().ifBlank { "-" }

                val interfaces = client.runApiCommand(
                    input,
                    output,
                    listOf(
                        "/interface/print",
                        "=.proplist=.id,name,type,rx-byte,tx-byte,running,disabled,comment,last-link-up-time,link-downs"
                    )
                )
                val vlans = runCatching {
                    client.runApiCommand(
                        input,
                        output,
                        listOf(
                            "/interface/vlan/print",
                            "=.proplist=.id,name,vlan-id,interface,comment,disabled"
                        )
                    )
                }.getOrDefault(emptyList())

                val ipAddresses = runCatching {
                    client.runApiCommand(
                        input,
                        output,
                        listOf("/ip/address/print", "=.proplist=address,network,interface,disabled")
                    )
                }.getOrDefault(emptyList())

                val hotspotServers = runCatching {
                    client.runApiCommand(input, output, listOf("/ip/hotspot/print", "=.proplist=name,interface,disabled"))
                }.getOrDefault(emptyList())

                val dhcpServers = runCatching {
                    client.runApiCommand(input, output, listOf("/ip/dhcp-server/print", "=.proplist=name,interface,disabled"))
                }.getOrDefault(emptyList())

                // CPU Guard: if router CPU > 85%, skip heavy client tables and retain interface/VLAN metrics
                val hotspotActive: List<Map<String, String>>
                val dhcpLeases: List<Map<String, String>>
                val arpEntries: List<Map<String, String>>
                val bridgeHosts: List<Map<String, String>>
                if (cpuLoad > 85) {
                    hotspotActive = emptyList()
                    dhcpLeases = emptyList()
                    arpEntries = emptyList()
                    bridgeHosts = emptyList()
                } else {
                    hotspotActive = runCatching {
                        client.runApiCommand(
                            input,
                            output,
                            listOf(
                                "/ip/hotspot/active/print",
                                "=.proplist=user,address,mac-address,uptime,bytes-in,bytes-out,server,interface"
                            )
                        )
                    }.getOrDefault(emptyList())

                    dhcpLeases = runCatching {
                        client.runApiCommand(
                            input,
                            output,
                            listOf(
                                "/ip/dhcp-server/lease/print",
                                "=.proplist=address,mac-address,host-name,status,active-address,active-mac-address,server,disabled,last-seen"
                            )
                        )
                    }.getOrDefault(emptyList())

                    arpEntries = runCatching {
                        client.runApiCommand(
                            input,
                            output,
                            listOf(
                                "/ip/arp/print",
                                "=.proplist=address,mac-address,interface,status,complete,disabled,invalid"
                            )
                        )
                    }.getOrDefault(emptyList())

                    bridgeHosts = runCatching {
                        client.runApiCommand(
                            input,
                            output,
                            listOf(
                                "/interface/bridge/host/print",
                                "=.proplist=mac-address,interface,on-interface,bridge,age,local,invalid,disabled,dynamic"
                            )
                        )
                    }.getOrDefault(emptyList())
                }

                VlanRawRouterPayload(
                    cpuLoadPercent = cpuLoad,
                    routerUptime = routerUptime,
                    interfaces = interfaces,
                    vlans = vlans,
                    ipAddresses = ipAddresses,
                    hotspotServers = hotspotServers,
                    dhcpServers = dhcpServers,
                    hotspotActive = hotspotActive,
                    dhcpLeases = dhcpLeases,
                    arpEntries = arpEntries,
                    bridgeHosts = bridgeHosts
                )
            }
        }
        if (socketRes.isSuccess) return socketRes.getOrThrow()

        // RouterOS v7 REST API fallback
        val restRes = runCatching {
            val resMap = runCatching { client.restGetSingle("/rest/system/resource") }.getOrDefault(emptyMap())
            val cpuLoad = resMap["cpu-load"]?.toIntOrNull() ?: 0
            val routerUptime = resMap["uptime"].orEmpty().ifBlank { "-" }
            val interfaces = client.restGetList("/rest/interface")
            val vlans = runCatching { client.restGetList("/rest/interface/vlan") }.getOrDefault(emptyList())
            val ipAddresses = runCatching { client.restGetList("/rest/ip/address") }.getOrDefault(emptyList())
            val hotspotServers = runCatching { client.restGetList("/rest/ip/hotspot") }.getOrDefault(emptyList())
            val dhcpServers = runCatching { client.restGetList("/rest/ip/dhcp-server") }.getOrDefault(emptyList())
            val hotspotActive = if (cpuLoad > 85) emptyList() else runCatching { client.restGetList("/rest/ip/hotspot/active") }.getOrDefault(emptyList())
            val dhcpLeases = if (cpuLoad > 85) emptyList() else runCatching { client.restGetList("/rest/ip/dhcp-server/lease") }.getOrDefault(emptyList())
            val arpEntries = if (cpuLoad > 85) emptyList() else runCatching { client.restGetList("/rest/ip/arp") }.getOrDefault(emptyList())
            val bridgeHosts = if (cpuLoad > 85) emptyList() else runCatching { client.restGetList("/rest/interface/bridge/host") }.getOrDefault(emptyList())
            VlanRawRouterPayload(
                cpuLoadPercent = cpuLoad,
                routerUptime = routerUptime,
                interfaces = interfaces,
                vlans = vlans,
                ipAddresses = ipAddresses,
                hotspotServers = hotspotServers,
                dhcpServers = dhcpServers,
                hotspotActive = hotspotActive,
                dhcpLeases = dhcpLeases,
                arpEntries = arpEntries,
                bridgeHosts = bridgeHosts
            )
        }
        if (restRes.isSuccess) return restRes.getOrThrow()

        throw IllegalStateException(
            "تعذر جلب بيانات الفيلانات من الراوتر: " +
                (socketRes.exceptionOrNull()?.message ?: restRes.exceptionOrNull()?.message ?: "فشل الاتصال بالراوتر")
        )
    }

    internal fun buildVlanTelemetrySnapshot(
        profileId: String,
        routerHost: String,
        routerLabel: String,
        payload: VlanRawRouterPayload,
        savedDevices: List<NetworkDevice>,
        neighbors: List<RouterNeighborDevice>,
        capturedAtEpochMs: Long
    ): VlanTelemetrySnapshot {
        val ifaceByName = HashMap<String, Map<String, String>>(payload.interfaces.size)
        for (row in payload.interfaces) {
            val name = row["name"]?.trim()?.takeIf { it.isNotBlank() } ?: continue
            ifaceByName[name.lowercase(Locale.ROOT)] = row
        }

        // Collect all VLAN definitions (merging /interface/vlan + any type=vlan from /interface/print)
        val vlanSeedMap = LinkedHashMap<String, VlanSeed>()
        for (vRow in payload.vlans) {
            val name = vRow["name"]?.trim()?.takeIf { it.isNotBlank() } ?: continue
            val key = name.lowercase(Locale.ROOT)
            val vlanTag = vRow["vlan-id"]?.toIntOrNull() ?: extractDigitsFromName(name)
            val parent = vRow["interface"]?.trim().orEmpty().ifBlank { "bridge" }
            val disabled = vRow["disabled"] == "true"
            val comment = vRow["comment"]?.trim().orEmpty()
            vlanSeedMap[key] = VlanSeed(name, vlanTag, parent, comment, disabled)
        }
        for (iRow in payload.interfaces) {
            val type = iRow["type"]?.trim().orEmpty()
            if (!type.equals("vlan", ignoreCase = true)) continue
            val name = iRow["name"]?.trim()?.takeIf { it.isNotBlank() } ?: continue
            val key = name.lowercase(Locale.ROOT)
            if (!vlanSeedMap.containsKey(key)) {
                val vlanTag = extractDigitsFromName(name)
                val comment = iRow["comment"]?.trim().orEmpty()
                val disabled = iRow["disabled"] == "true"
                vlanSeedMap[key] = VlanSeed(name, vlanTag, "bridge", comment, disabled)
            }
        }

        val vlanKeys = vlanSeedMap.keys

        // IP/Subnet -> Interface mapping
        val subnetPairs = payload.ipAddresses.mapNotNull { row ->
            if (row["disabled"] == "true") return@mapNotNull null
            val cidr = row["address"]?.trim()?.takeIf { it.contains("/") } ?: return@mapNotNull null
            val iface = row["interface"]?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            cidr to iface
        }

        val hotspotServerToIface = payload.hotspotServers.mapNotNull { row ->
            if (row["disabled"] == "true") return@mapNotNull null
            val srv = row["name"]?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val iface = row["interface"]?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            srv.lowercase(Locale.ROOT) to iface
        }.toMap()

        val dhcpServerToIface = payload.dhcpServers.mapNotNull { row ->
            if (row["disabled"] == "true") return@mapNotNull null
            val srv = row["name"]?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val iface = row["interface"]?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            srv.lowercase(Locale.ROOT) to iface
        }.toMap()

        fun resolveVlanKey(
            explicitIface: String?,
            serverName: String?,
            ipAddress: String?,
            serverMap: Map<String, String> = emptyMap()
        ): String? {
            val exp = explicitIface?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (exp.isNotBlank() && exp in vlanKeys) return exp

            val srvIface = serverName?.trim()?.lowercase(Locale.ROOT)
                ?.let { serverMap[it] }
                ?.lowercase(Locale.ROOT)
            if (!srvIface.isNullOrBlank() && srvIface in vlanKeys) return srvIface

            val cleanIp = ipAddress?.trim().orEmpty()
            if (cleanIp.isNotBlank()) {
                for ((cidr, iface) in subnetPairs) {
                    val ifaceKey = iface.lowercase(Locale.ROOT)
                    if (ifaceKey in vlanKeys && ipMatchesCidr(cleanIp, cidr)) {
                        return ifaceKey
                    }
                }
            }
            return null
        }

        // Identify all VLANs served by Hotspot (strict separation: ONLY /ip/hotspot/active counts as active there)
        val hotspotVlanKeys = LinkedHashSet<String>()
        for (iface in hotspotServerToIface.values) {
            val k = iface.lowercase(Locale.ROOT)
            if (k in vlanKeys) hotspotVlanKeys.add(k)
        }

        // Per-VLAN deduplicated active client maps & separate non-active waiting DHCP maps
        val clientsByVlan = LinkedHashMap<String, LinkedHashMap<String, ClientBuilder>>()
        val waitingDhcpByVlan = LinkedHashMap<String, LinkedHashMap<String, ClientBuilder>>()
        vlanKeys.forEach {
            clientsByVlan[it] = LinkedHashMap()
            waitingDhcpByVlan[it] = LinkedHashMap()
        }

        // 1. Hotspot active sessions (EXCLUSIVELY authoritative for Hotspot VLANs)
        for (hs in payload.hotspotActive) {
            val ip = hs["address"]?.trim().orEmpty()
            val mac = normalizeMac(hs["mac-address"])
            val user = hs["user"]?.trim()?.takeIf { it.isNotBlank() }
            val vKey = resolveVlanKey(
                explicitIface = hs["interface"],
                serverName = hs["server"],
                ipAddress = ip,
                serverMap = hotspotServerToIface
            ) ?: continue
            hotspotVlanKeys.add(vKey)

            val dedupeKey = if (mac.isNotBlank()) mac else if (ip.isNotBlank()) "IP:$ip" else continue
            val map = clientsByVlan.getOrPut(vKey) { LinkedHashMap() }
            val existing = map[dedupeKey]
            val bytesIn = hs["bytes-in"]?.toLongOrNull() ?: 0L
            val bytesOut = hs["bytes-out"]?.toLongOrNull() ?: 0L
            val uptime = hs["uptime"]?.trim().orEmpty().ifBlank { "-" }

            if (existing == null) {
                map[dedupeKey] = ClientBuilder(
                    dedupeKey = dedupeKey,
                    macAddress = mac,
                    ipAddress = ip,
                    voucherOrUser = user,
                    hostName = null,
                    hasHotspot = true,
                    hasDhcp = false,
                    hasArp = false,
                    hasBridgeHost = false,
                    interfaceName = vlanSeedMap[vKey]?.name ?: vKey,
                    uptime = uptime,
                    downloadBytes = bytesOut, // bytes-out toward client in hotspot active = client download
                    uploadBytes = bytesIn
                )
            } else {
                existing.hasHotspot = true
                if (!user.isNullOrBlank()) existing.voucherOrUser = user
                if (ip.isNotBlank() && existing.ipAddress.isBlank()) existing.ipAddress = ip
                if (uptime != "-") existing.uptime = uptime
                existing.downloadBytes += bytesOut
                existing.uploadBytes += bytesIn
            }
        }

        // 2. Live Bridge Hosts for NON-Hotspot VLANs only (/interface/bridge/host/print)
        for (host in payload.bridgeHosts) {
            if (host["local"] == "true" || host["invalid"] == "true" || host["disabled"] == "true") continue
            val mac = normalizeMac(host["mac-address"])
            if (mac.isBlank()) continue
            val vKey = resolveVlanKey(
                explicitIface = host["on-interface"]?.takeIf { it.isNotBlank() },
                serverName = null,
                ipAddress = null
            ) ?: resolveVlanKey(
                explicitIface = host["interface"],
                serverName = null,
                ipAddress = null
            ) ?: continue

            // Never inject Bridge Host entries into Hotspot VLAN active counts
            if (vKey in hotspotVlanKeys) continue

            val map = clientsByVlan.getOrPut(vKey) { LinkedHashMap() }
            val existing = map[mac]
            val ageText = host["age"]?.trim().orEmpty().ifBlank { "-" }
            if (existing == null) {
                map[mac] = ClientBuilder(
                    dedupeKey = mac,
                    macAddress = mac,
                    ipAddress = "",
                    voucherOrUser = null,
                    hostName = null,
                    hasHotspot = false,
                    hasDhcp = false,
                    hasArp = false,
                    hasBridgeHost = true,
                    interfaceName = vlanSeedMap[vKey]?.name ?: vKey,
                    uptime = ageText
                )
            } else {
                existing.hasBridgeHost = true
                if (existing.uptime == "-" && ageText != "-") existing.uptime = ageText
            }
        }

        // 3. DHCP leases:
        //    - On Hotspot VLAN: ONLY enrich matching active Hotspot client's hostName;
        //      otherwise record in waitingDhcpByVlan (NEVER in active clients).
        //    - On Non-Hotspot VLAN: count ONLY if already live in bridgeHosts OR bound with last-seen < 3 minutes (180s);
        //      otherwise record in waitingDhcpByVlan.
        for (lease in payload.dhcpLeases) {
            if (lease["disabled"] == "true") continue
            val status = lease["status"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val activeAddr = lease["active-address"]?.trim().orEmpty()
            val ip = activeAddr.ifBlank { lease["address"]?.trim().orEmpty() }
            val mac = normalizeMac(lease["active-mac-address"]).ifBlank { normalizeMac(lease["mac-address"]) }
            val hostName = lease["host-name"]?.trim()?.takeIf { it.isNotBlank() }
            val lastSeenRaw = lease["last-seen"]?.trim().orEmpty().ifBlank { "-" }
            val lastSeenSec = parseRouterOsDurationToSeconds(lastSeenRaw)
            val vKey = resolveVlanKey(
                explicitIface = null,
                serverName = lease["server"],
                ipAddress = ip,
                serverMap = dhcpServerToIface
            ) ?: continue

            val dedupeKey = if (mac.isNotBlank()) mac else if (ip.isNotBlank()) "IP:$ip" else continue
            val activeMap = clientsByVlan.getOrPut(vKey) { LinkedHashMap() }
            val existingActive = activeMap[dedupeKey]
            val isBound = (status.isBlank() && activeAddr.isNotBlank()) || status == "bound"

            if (vKey in hotspotVlanKeys) {
                if (existingActive != null) {
                    existingActive.hasDhcp = true
                    if (!hostName.isNullOrBlank() && existingActive.hostName.isNullOrBlank()) {
                        existingActive.hostName = hostName
                    }
                    if (ip.isNotBlank() && existingActive.ipAddress.isBlank()) {
                        existingActive.ipAddress = ip
                    }
                } else {
                    val waitMap = waitingDhcpByVlan.getOrPut(vKey) { LinkedHashMap() }
                    waitMap.putIfAbsent(
                        dedupeKey,
                        ClientBuilder(
                            dedupeKey = dedupeKey,
                            macAddress = mac,
                            ipAddress = ip,
                            voucherOrUser = null,
                            hostName = hostName,
                            hasHotspot = false,
                            hasDhcp = true,
                            hasArp = false,
                            hasBridgeHost = false,
                            interfaceName = vlanSeedMap[vKey]?.name ?: vKey,
                            uptime = lastSeenRaw
                        )
                    )
                }
            } else {
                val isRecentlyActiveDhcp = isBound && lastSeenSec != null && lastSeenSec < DIRECT_VLAN_DHCP_ACTIVE_WINDOW_SEC
                if (existingActive != null) {
                    existingActive.hasDhcp = true
                    if (!hostName.isNullOrBlank() && existingActive.hostName.isNullOrBlank()) existingActive.hostName = hostName
                    if (ip.isNotBlank() && existingActive.ipAddress.isBlank()) existingActive.ipAddress = ip
                    if (lastSeenRaw != "-") existingActive.uptime = lastSeenRaw
                } else if (isRecentlyActiveDhcp) {
                    activeMap[dedupeKey] = ClientBuilder(
                        dedupeKey = dedupeKey,
                        macAddress = mac,
                        ipAddress = ip,
                        voucherOrUser = null,
                        hostName = hostName,
                        hasHotspot = false,
                        hasDhcp = true,
                        hasArp = false,
                        hasBridgeHost = false,
                        interfaceName = vlanSeedMap[vKey]?.name ?: vKey,
                        uptime = lastSeenRaw
                    )
                } else {
                    val waitMap = waitingDhcpByVlan.getOrPut(vKey) { LinkedHashMap() }
                    waitMap.putIfAbsent(
                        dedupeKey,
                        ClientBuilder(
                            dedupeKey = dedupeKey,
                            macAddress = mac,
                            ipAddress = ip,
                            voucherOrUser = null,
                            hostName = hostName,
                            hasHotspot = false,
                            hasDhcp = true,
                            hasArp = false,
                            hasBridgeHost = false,
                            interfaceName = vlanSeedMap[vKey]?.name ?: vKey,
                            uptime = lastSeenRaw
                        )
                    )
                }
            }
        }

        // 4. ARP entries:
        //    - Hotspot VLAN: NEVER add ARP entries to active clients.
        //    - Non-Hotspot VLAN: enrich existing live clients' IP, or accept ONLY `status == "reachable"`
        //      (never `stale`, `failed`, `delay`, or `incomplete` ARP).
        for (arp in payload.arpEntries) {
            if (arp["disabled"] == "true" || arp["invalid"] == "true") continue
            val arpStatus = arp["status"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val ip = arp["address"]?.trim().orEmpty()
            val mac = normalizeMac(arp["mac-address"])
            val vKey = resolveVlanKey(
                explicitIface = arp["interface"],
                serverName = null,
                ipAddress = ip
            ) ?: continue

            if (vKey in hotspotVlanKeys) continue

            val dedupeKey = if (mac.isNotBlank()) mac else if (ip.isNotBlank()) "IP:$ip" else continue
            val activeMap = clientsByVlan.getOrPut(vKey) { LinkedHashMap() }
            val existing = activeMap[dedupeKey]
            if (existing != null) {
                existing.hasArp = true
                if (ip.isNotBlank() && existing.ipAddress.isBlank()) existing.ipAddress = ip
                waitingDhcpByVlan[vKey]?.remove(dedupeKey)
            } else if (arpStatus == "reachable") {
                activeMap[dedupeKey] = ClientBuilder(
                    dedupeKey = dedupeKey,
                    macAddress = mac,
                    ipAddress = ip,
                    voucherOrUser = null,
                    hostName = null,
                    hasHotspot = false,
                    hasDhcp = false,
                    hasArp = true,
                    hasBridgeHost = false,
                    interfaceName = vlanSeedMap[vKey]?.name ?: vKey
                )
                waitingDhcpByVlan[vKey]?.remove(dedupeKey)
            }
        }

        // Build final VLAN cards
        val cards = vlanSeedMap.entries.map { (vKey, seed) ->
            val ifaceStats = ifaceByName[vKey].orEmpty()
            val isRunning = ifaceStats["running"] == "true"
            val isDisabled = seed.disabled || ifaceStats["disabled"] == "true"
            val txBytes = ifaceStats["tx-byte"]?.toLongOrNull() ?: 0L
            val rxBytes = ifaceStats["rx-byte"]?.toLongOrNull() ?: 0L
            val lastLinkUp = ifaceStats["last-link-up-time"]?.trim()?.takeIf { it.isNotBlank() }
                ?: if (isRunning && !isDisabled) payload.routerUptime else "-"
            val linkDowns = ifaceStats["link-downs"]?.toIntOrNull() ?: 0
            val comment = seed.comment.ifBlank { ifaceStats["comment"]?.trim().orEmpty() }

            val matchedAp = resolveLinkedAccessPoint(
                vlanName = seed.name,
                vlanId = seed.vlanId,
                parentIface = seed.parentInterface,
                savedDevices = savedDevices,
                neighbors = neighbors
            )

            val activeClients = clientsByVlan[vKey].orEmpty().values.map { it.build() }
                .sortedWith(compareByDescending<VlanConnectedClient> { it.totalBytes }.thenBy { it.displayName })

            val activeKeys = activeClients.mapTo(HashSet()) { it.dedupeKey }
            val waitingClients = waitingDhcpByVlan[vKey].orEmpty().values
                .filterNot { it.dedupeKey in activeKeys }
                .map { it.build() }
                .sortedBy { it.displayName }

            val hsCount = activeClients.count {
                it.source == ClientConnectionSource.HOTSPOT || it.source == ClientConnectionSource.HOTSPOT_DHCP
            }
            val nonHsCount = (activeClients.size - hsCount).coerceAtLeast(0)

            VlanTelemetryCard(
                id = ifaceStats[".id"]?.takeIf { it.isNotBlank() } ?: "vlan_${seed.name}",
                name = seed.name,
                vlanId = seed.vlanId,
                parentInterface = seed.parentInterface,
                comment = comment,
                isRunning = isRunning,
                isDisabled = isDisabled,
                hasHotspotServer = vKey in hotspotVlanKeys,
                lastLinkUpTime = lastLinkUp,
                linkDowns = linkDowns,
                downloadBytes = txBytes,
                uploadBytes = rxBytes,
                linkedAccessPointName = matchedAp?.first,
                linkedAccessPointIp = matchedAp?.second,
                connectedClients = activeClients,
                waitingDhcpClients = waitingClients,
                hotspotClientCount = hsCount,
                dhcpArpClientCount = nonHsCount,
                totalConnectedCount = activeClients.size
            )
        }.sortedWith(
            compareByDescending<VlanTelemetryCard> { it.totalConnectedCount }
                .thenByDescending { it.totalTrafficBytes }
                .thenBy { it.vlanId }
        )

        return VlanTelemetrySnapshot(
            profileId = profileId,
            routerHost = routerHost,
            routerLabel = routerLabel,
            cpuLoadPercent = payload.cpuLoadPercent,
            routerUptime = payload.routerUptime,
            vlans = cards,
            capturedAtEpochMs = capturedAtEpochMs,
            fromCache = false
        )
    }

    private fun resolveLinkedAccessPoint(
        vlanName: String,
        vlanId: Int,
        parentIface: String,
        savedDevices: List<NetworkDevice>,
        neighbors: List<RouterNeighborDevice>
    ): Pair<String, String>? {
        val tagToken = if (vlanId > 0) "vlan$vlanId" else ""
        val savedMatch = savedDevices.firstOrNull { dev ->
            dev.interfaceName.equals(vlanName, ignoreCase = true) ||
                dev.interfaceName.equals(parentIface, ignoreCase = true) ||
                (tagToken.isNotBlank() && (
                    dev.name.contains(tagToken, ignoreCase = true) ||
                        dev.notes.contains(tagToken, ignoreCase = true)
                    ))
        }
        if (savedMatch != null) {
            return savedMatch.name.ifBlank { savedMatch.ipAddress } to savedMatch.ipAddress
        }

        val neighborMatch = neighbors.firstOrNull { nb ->
            nb.interfaceName.equals(vlanName, ignoreCase = true) ||
                nb.interfaceName.equals(parentIface, ignoreCase = true)
        }
        if (neighborMatch != null) {
            return neighborMatch.identity.ifBlank { neighborMatch.board.ifBlank { neighborMatch.ipAddress } } to neighborMatch.ipAddress
        }
        return null
    }

    internal fun normalizeMac(raw: String?): String {
        val clean = raw?.trim()?.uppercase(Locale.ROOT)?.replace('-', ':').orEmpty()
        return if (clean.matches(Regex("""([0-9A-F]{2}:){5}[0-9A-F]{2}"""))) clean else ""
    }

    internal fun ipMatchesCidr(ip: String, cidr: String): Boolean {
        val parts = cidr.split("/")
        if (parts.size != 2) return false
        val maskBits = parts[1].toIntOrNull()?.coerceIn(0, 32) ?: return false
        val ipInt = ipv4ToInt(ip) ?: return false
        val netInt = ipv4ToInt(parts[0]) ?: return false
        if (maskBits == 0) return true
        val mask = (-1 shl (32 - maskBits))
        return (ipInt and mask) == (netInt and mask)
    }

    private fun ipv4ToInt(ip: String): Int? {
        val octets = ip.trim().split(".")
        if (octets.size != 4) return null
        var acc = 0
        for (o in octets) {
            val v = o.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            acc = (acc shl 8) or v
        }
        return acc
    }

    private const val DIRECT_VLAN_DHCP_ACTIVE_WINDOW_SEC: Long = 180L

    /**
     * Parses RouterOS duration strings (`last-seen`, `age`, `uptime`) into total seconds.
     * Examples: `"now"` -> 0, `"45s"` -> 45, `"2m10s"` -> 130, `"1h05m"` -> 3900,
     * `"1d02:03:04"` -> 93784, `"00:02:15"` -> 135, `"never"` -> null.
     */
    internal fun parseRouterOsDurationToSeconds(raw: String?): Long? {
        val text = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (text.isBlank() || text == "-" || text == "never") return null
        if (text == "now" || text == "0" || text.endsWith("ms")) return 0L

        var totalSeconds = 0L
        var matchedAny = false

        val tokenRegex = Regex("""(\d+)\s*(w|d|h|m|s)""")
        val matchedText = StringBuilder(text)
        for (match in tokenRegex.findAll(text)) {
            matchedAny = true
            val value = match.groupValues[1].toLongOrNull() ?: continue
            totalSeconds += when (match.groupValues[2]) {
                "w" -> value * 604_800L
                "d" -> value * 86_400L
                "h" -> value * 3_600L
                "m" -> value * 60L
                "s" -> value
                else -> 0L
            }
        }

        // Handle optional trailing HH:MM:SS or MM:SS component (e.g. "1d02:03:04" or "00:02:15")
        val clockMatch = Regex("""(\d{1,2}):(\d{2})(?::(\d{2})(?:\.\d+)?)?$""").find(matchedText.toString())
        if (clockMatch != null) {
            matchedAny = true
            val p1 = clockMatch.groupValues[1].toLongOrNull() ?: 0L
            val p2 = clockMatch.groupValues[2].toLongOrNull() ?: 0L
            val p3Str = clockMatch.groupValues[3]
            if (p3Str.isNotEmpty()) {
                val p3 = p3Str.toLongOrNull() ?: 0L
                totalSeconds += (p1 * 3_600L) + (p2 * 60L) + p3
            } else {
                totalSeconds += (p1 * 60L) + p2
            }
        }

        return if (matchedAny) totalSeconds else text.toLongOrNull()
    }

    private fun extractDigitsFromName(name: String): Int {
        return Regex("""\d{1,4}""").find(name)?.value?.toIntOrNull() ?: 0
    }

    private data class VlanSeed(
        val name: String,
        val vlanId: Int,
        val parentInterface: String,
        val comment: String,
        val disabled: Boolean
    )

    private class ClientBuilder(
        val dedupeKey: String,
        val macAddress: String,
        var ipAddress: String,
        var voucherOrUser: String?,
        var hostName: String?,
        var hasHotspot: Boolean,
        var hasDhcp: Boolean,
        var hasArp: Boolean,
        var hasBridgeHost: Boolean,
        val interfaceName: String,
        var uptime: String = "-",
        var downloadBytes: Long = 0L,
        var uploadBytes: Long = 0L
    ) {
        fun build(): VlanConnectedClient {
            val source = when {
                hasHotspot && hasDhcp -> ClientConnectionSource.HOTSPOT_DHCP
                hasHotspot -> ClientConnectionSource.HOTSPOT
                hasBridgeHost -> ClientConnectionSource.BRIDGE_HOST
                hasDhcp -> ClientConnectionSource.DHCP
                else -> ClientConnectionSource.ARP
            }
            val label = voucherOrUser?.takeIf { it.isNotBlank() }
                ?: hostName?.takeIf { it.isNotBlank() }
                ?: ipAddress.ifBlank { macAddress }

            return VlanConnectedClient(
                dedupeKey = dedupeKey,
                macAddress = macAddress,
                ipAddress = ipAddress,
                displayName = label,
                voucherOrUser = voucherOrUser,
                hostName = hostName,
                source = source,
                interfaceName = interfaceName,
                uptime = uptime,
                downloadBytes = downloadBytes,
                uploadBytes = uploadBytes
            )
        }
    }
}
