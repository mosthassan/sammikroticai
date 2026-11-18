package com.example.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Abstraction for executing strictly Read-Only RouterOS API commands.
 * Allows deterministic unit testing without live TCP sockets and enforces
 * the Non-Negotiable Read-Only Safety Guardrail at the command boundary.
 */
fun interface ReadOnlyRouterCommandExecutor {
    fun executeReadOnly(words: List<String>): List<Map<String, String>>
}

/**
 * "الطبيب الذكي للشبكة" (Safe Network Diagnostics Engine)
 *
 * Non-Negotiable Safety Guardrails:
 * 1. 100% Read-Only: Strictly allowlisted `print` commands only. NEVER executes
 *    `/interface/disable`, `dhcp-snooping`, `/tool/sniffer`, `/tool/flood-ping`,
 *    or any `set`/`add`/`remove` command.
 * 2. Router CPU Guard: Always reads `/system/resource/print` FIRST. If CPU > 85%,
 *    immediately aborts heavy table queries and flags CPU protection warning.
 * 3. Isolated Local Storage: Saves lightweight rolling JSON snapshots (max 24)
 *    via [NetworkDiagnosticsSnapshotStore], never touching financial `AppDatabase`.
 */
class SafeNetworkDiagnosticsEngine(
    private val snapshotStore: NetworkDiagnosticsSnapshotStore? = null
) {

    companion object {
        const val CPU_GUARD_THRESHOLD_PERCENT = 85
        const val MAC_FLAPPING_WINDOW_MS = 30_000L
        const val BROADCAST_STORM_ABSOLUTE_PPS = 150L
        const val BROADCAST_STORM_SPIKE_MIN_PPS = 40L
        const val BROADCAST_STORM_SPIKE_FACTOR = 4L

        /**
         * Explicit Read-Only RouterOS API command allowlist.
         * Every command dispatched by Safe Network Diagnostics MUST be in this set.
         */
        val ALLOWED_READ_ONLY_COMMANDS: Set<String> = setOf(
            "/system/resource/print",
            "/ip/dhcp-server/alert/print",
            "/interface/bridge/host/print",
            "/interface/print",
            "/ip/neighbor/print",
            "/ip/arp/print",
            "/ip/dhcp-server/lease/print"
        )

        private val FORBIDDEN_COMMAND_TOKENS = listOf(
            "/disable", "/enable", "/set", "/add", "/remove",
            "/tool/sniffer", "/tool/flood-ping", "dhcp-snooping",
            "reset-configuration", "/system/reboot", "/system/shutdown"
        )

        /**
         * Enforces 100% Read-Only safety before any command reaches the socket.
         * Throws [SecurityException] if any mutating or hazardous command is attempted.
         */
        fun validateReadOnlyCommand(words: List<String>) {
            val commandPath = words.firstOrNull()?.trim()?.lowercase().orEmpty()
            if (commandPath.isEmpty() || commandPath !in ALLOWED_READ_ONLY_COMMANDS) {
                throw SecurityException("Blocked non-read-only RouterOS command: '$commandPath'")
            }
            val joined = words.joinToString(" ").lowercase()
            if (FORBIDDEN_COMMAND_TOKENS.any { token -> joined.contains(token) }) {
                throw SecurityException("Blocked forbidden RouterOS token in command: '$joined'")
            }
        }
    }

    /**
     * Runs a complete, 100% read-only diagnostic scan against a live [MikrotikApiClient].
     */
    suspend fun runDiagnostics(
        client: MikrotikApiClient,
        routerHost: String = client.routerHostLabel(),
        recentMacObservations: List<MacPortObservation> = emptyList(),
        nowMillis: Long = System.currentTimeMillis()
    ): Result<Pair<NetworkDiagnosticsReport, List<MacPortObservation>>> = withContext(Dispatchers.IO) {
        runCatching {
            client.withAuthenticatedApiSocket { input, output ->
                val executor = ReadOnlyRouterCommandExecutor { words ->
                    validateReadOnlyCommand(words)
                    client.runApiCommand(input, output, words)
                }
                runDiagnosticsWithExecutor(
                    executor = executor,
                    routerHost = routerHost,
                    recentMacObservations = recentMacObservations,
                    nowMillis = nowMillis
                )
            }
        }
    }

    /**
     * Purely testable diagnostic pipeline backed by [ReadOnlyRouterCommandExecutor].
     */
    fun runDiagnosticsWithExecutor(
        executor: ReadOnlyRouterCommandExecutor,
        routerHost: String,
        recentMacObservations: List<MacPortObservation> = emptyList(),
        nowMillis: Long = System.currentTimeMillis()
    ): Pair<NetworkDiagnosticsReport, List<MacPortObservation>> {
        val guardedExecutor = ReadOnlyRouterCommandExecutor { words ->
            validateReadOnlyCommand(words)
            executor.executeReadOnly(words)
        }

        val trustedMacs = snapshotStore?.getTrustedMacs().orEmpty()
        val previousSnapshot = snapshotStore?.getLatestSnapshot(routerHost)
        val lastHealthySnapshot = snapshotStore?.getLastHealthySnapshot(routerHost)

        // STEP 1: Mandatory Router CPU Guard BEFORE pulling heavy tables
        val resourceRow = runCatching {
            guardedExecutor.executeReadOnly(listOf("/system/resource/print")).firstOrNull().orEmpty()
        }.getOrDefault(emptyMap())
        val cpuLoad = resourceRow["cpu-load"]?.toIntOrNull()?.coerceIn(0, 100) ?: 0

        if (cpuLoad > CPU_GUARD_THRESHOLD_PERCENT) {
            val cpuFinding = DiagnosticFinding(
                category = DiagnosticCategory.ROUTER_CPU_GUARD,
                severity = DiagnosticSeverity.CRITICAL,
                titleAr = "معالج الراوتر مضغوط ($cpuLoad%)",
                whatProblemAr = "استهلاك معالج الراوتر تجاوز الحد الآمن ($CPU_GUARD_THRESHOLD_PERCENT%) ووصل إلى $cpuLoad%.",
                whereLocationAr = "الراوتر الرئيسي ($routerHost)",
                suspectDeviceAr = "تم إيقاف الفحص الدوري والجداول الثقيلة تلقائياً لحماية استقرار الشبكة.",
                recommendedActionAr = "تحقق من سبب ضغط المعالج عبر أداة Profile في Winbox قبل إعادة الفحص.",
                copyableCommand = "/tool profile duration=10"
            )
            val emptySnap = NetworkDiagnosticSnapshot(
                routerHost = routerHost,
                capturedAtMillis = nowMillis,
                cpuLoadPercent = cpuLoad,
                healthScore = (100 - (cpuLoad - 50)).coerceIn(10, 45),
                neighborCount = previousSnapshot?.neighborCount ?: 0,
                dhcpLeaseCount = previousSnapshot?.dhcpLeaseCount ?: 0,
                macToPortMap = previousSnapshot?.macToPortMap.orEmpty(),
                broadcastPpsByInterface = previousSnapshot?.broadcastPpsByInterface.orEmpty(),
                broadcastPacketsByInterface = previousSnapshot?.broadcastPacketsByInterface.orEmpty(),
                isHealthyBaseline = false
            )
            val report = NetworkDiagnosticsReport(
                routerHost = routerHost,
                capturedAtMillis = nowMillis,
                cpuLoadPercent = cpuLoad,
                cpuGuardTriggered = true,
                dhcpAlertConfigured = true,
                healthScore = emptySnap.healthScore,
                findings = listOf(cpuFinding),
                neighbors = emptyList(),
                interfaceStats = emptyList(),
                dhcpLeaseCount = emptySnap.dhcpLeaseCount,
                snapshot = emptySnap,
                diffWithLastHealthy = null
            )
            return report to recentMacObservations
        }

        // STEP 2: Read-Only Table Collection
        val dhcpAlerts = runCatching {
            guardedExecutor.executeReadOnly(listOf("/ip/dhcp-server/alert/print"))
        }.getOrDefault(emptyList())

        val rawBridgeHosts = runCatching {
            guardedExecutor.executeReadOnly(listOf("/interface/bridge/host/print", "?local=false"))
        }.getOrElse {
            runCatching {
                guardedExecutor.executeReadOnly(listOf("/interface/bridge/host/print"))
            }.getOrDefault(emptyList())
        }

        val rawInterfaces = runCatching {
            guardedExecutor.executeReadOnly(listOf("/interface/print", "=stats="))
        }.getOrDefault(emptyList())

        val rawNeighbors = runCatching {
            guardedExecutor.executeReadOnly(listOf("/ip/neighbor/print"))
        }.getOrDefault(emptyList())

        val rawArp = runCatching {
            guardedExecutor.executeReadOnly(listOf("/ip/arp/print"))
        }.getOrDefault(emptyList())

        val rawLeases = runCatching {
            guardedExecutor.executeReadOnly(
                listOf("/ip/dhcp-server/lease/print", "=.proplist=address,mac-address,status")
            )
        }.getOrDefault(emptyList())

        // STEP 3: Parse normalized tables
        val bridgeHosts = parseBridgeHosts(rawBridgeHosts)
        val neighbors = buildNeighborInventory(rawNeighbors, rawArp, trustedMacs)
        val neighborsByPort = neighbors.groupBy { it.interfaceName.lowercase() }

        val elapsedSeconds = previousSnapshot?.let { prev ->
            ((nowMillis - prev.capturedAtMillis) / 1000L).coerceAtLeast(1L)
        } ?: 15L

        val interfaceStats = parseInterfaceBroadcastStats(
            rawInterfaces = rawInterfaces,
            previousPacketsByInterface = previousSnapshot?.broadcastPacketsByInterface.orEmpty(),
            elapsedSeconds = elapsedSeconds
        )

        // STEP 4: Update sliding 30-second MAC observation history for strict MAC Flapping
        val currentObservations = bridgeHosts.map { host ->
            MacPortObservation(
                macAddress = host.macAddress,
                interfaceName = host.onInterface,
                timestampMillis = nowMillis
            )
        }
        val combinedObservations = (recentMacObservations + currentObservations)
            .filter { nowMillis - it.timestampMillis <= MAC_FLAPPING_WINDOW_MS }

        val findings = mutableListOf<DiagnosticFinding>()

        // Analyzer 1: Native Rogue DHCP Detector
        val (dhcpConfigured, dhcpFindings) = analyzeRogueDhcp(
            alertRows = dhcpAlerts,
            bridgeHosts = bridgeHosts,
            neighborsByPort = neighborsByPort
        )
        findings.addAll(dhcpFindings)

        // Analyzer 2A: Strict MAC Flapping (A -> B -> A within 30s; ignores single A -> B roaming)
        val macFlaps = detectStrictMacFlapping(
            observations = combinedObservations,
            windowMillis = MAC_FLAPPING_WINDOW_MS
        )
        macFlaps.forEach { flap ->
            val affectedPortsLabel = flap.ports.joinToString(" ⇄ ")
            val mndpHint = flap.ports
                .mapNotNull { port -> neighborsByPort[port.lowercase()]?.firstOrNull()?.let { "$port (${it.identity})" } }
                .takeIf { it.isNotEmpty() }
                ?.joinToString(" ، ")
            findings.add(
                DiagnosticFinding(
                    category = DiagnosticCategory.MAC_FLAPPING_LOOP,
                    severity = DiagnosticSeverity.CRITICAL,
                    titleAr = "لوب مؤكد (MAC Flapping) بين $affectedPortsLabel",
                    whatProblemAr = "تذبذب متكرر لنفس العنوان الفيزيائي (${flap.transitionCount} انتقالات خلال ${flap.windowSeconds} ثانية: ${flap.sequenceSummary}) مما يدل على وجود حلقة ربط (Loop) في الشبكة.",
                    whereLocationAr = mndpHint ?: "البورتات المتأثرة: $affectedPortsLabel",
                    suspectDeviceAr = "${flap.macAddress} • ${flap.vendor}",
                    recommendedActionAr = "افصل الكيبل أو السويتش المرتبط بأحد البورتين ($affectedPortsLabel) للتحقق من وجود وصلة مزدوجة أو راوتر مقلوب، ثم راقب جدول Bridge Hosts.",
                    copyableCommand = "/interface bridge host print where mac-address=${flap.macAddress}",
                    affectedPort = flap.ports.firstOrNull().orEmpty(),
                    suspectMac = flap.macAddress
                )
            )
        }

        // Analyzer 2B: Broadcast Storm Detector
        val stormFindings = detectBroadcastStorms(
            currentStats = interfaceStats,
            baselinePpsByInterface = lastHealthySnapshot?.broadcastPpsByInterface.orEmpty(),
            neighborsByPort = neighborsByPort
        )
        findings.addAll(stormFindings)

        // Analyzer 3: Untrusted / New Infrastructure Devices (MNDP / ARP)
        if (trustedMacs.isNotEmpty()) {
            val unknownNeighbors = neighbors.filter { !it.isTrusted && it.source.contains("MNDP") }
            unknownNeighbors.take(5).forEach { dev ->
                findings.add(
                    DiagnosticFinding(
                        category = DiagnosticCategory.UNKNOWN_DEVICE,
                        severity = DiagnosticSeverity.WARNING,
                        titleAr = "جهاز شبكة جديد / غير موثّق: ${dev.identity.ifBlank { dev.vendor }}",
                        whatProblemAr = "ظهر جهاز شبكة غير مضاف لقائمة الأجهزة الموثوقة (Whitelist) على المنفذ ${dev.interfaceName}.",
                        whereLocationAr = "البورت: ${dev.interfaceName}" + if (dev.ipAddress.isNotBlank()) " • IP: ${dev.ipAddress}" else "",
                        suspectDeviceAr = "${dev.macAddress} • ${dev.vendor}" + if (dev.platform.isNotBlank()) " (${dev.platform})" else "",
                        recommendedActionAr = "تأكد أن هذا الجهاز يتبع شبكتك؛ إذا كان موثوقاً أضفه لقائمة الموثوقة، وإلا فافحص المنفذ ${dev.interfaceName} ميدانياً.",
                        copyableCommand = "/ip neighbor print detail where interface=\"${dev.interfaceName}\"",
                        affectedPort = dev.interfaceName,
                        suspectMac = dev.macAddress
                    )
                )
            }
        }

        // Sort findings by severity priority (CRITICAL -> WARNING -> INFO)
        val sortedFindings = findings.sortedWith(
            compareBy<DiagnosticFinding> { it.severity.priority }
                .thenBy { it.category.ordinal }
        )

        val healthScore = calculateHealthScore(sortedFindings, cpuLoad)
        val isHealthy = healthScore >= 85 && sortedFindings.none { it.severity == DiagnosticSeverity.CRITICAL }

        val macToPortMap = bridgeHosts.associate { it.macAddress to it.onInterface }
        val neighborSummaryByMac = neighbors.associate { n ->
            val label = listOf(n.identity, n.vendor, n.ipAddress)
                .filter { it.isNotBlank() && it != OuiVendorLookup.UNKNOWN_VENDOR_AR }
                .distinct()
                .joinToString(" • ")
                .ifBlank { n.vendor }
            n.macAddress to label
        }

        val currentSnapshot = NetworkDiagnosticSnapshot(
            routerHost = routerHost,
            capturedAtMillis = nowMillis,
            cpuLoadPercent = cpuLoad,
            healthScore = healthScore,
            neighborCount = neighbors.size,
            dhcpLeaseCount = rawLeases.size,
            macToPortMap = macToPortMap,
            broadcastPpsByInterface = interfaceStats.associate { it.name to it.totalBroadcastPps },
            broadcastPacketsByInterface = interfaceStats.associate { it.name to it.totalBroadcastPackets },
            neighborMacs = neighbors.map { it.macAddress }.toSet(),
            neighborSummaryByMac = neighborSummaryByMac,
            isHealthyBaseline = isHealthy
        )

        val diffWithHealthy = lastHealthySnapshot?.let { baseline ->
            computeSnapshotDiff(baseline = baseline, current = currentSnapshot)
        }

        snapshotStore?.saveSnapshot(currentSnapshot)

        val report = NetworkDiagnosticsReport(
            routerHost = routerHost,
            capturedAtMillis = nowMillis,
            cpuLoadPercent = cpuLoad,
            cpuGuardTriggered = false,
            dhcpAlertConfigured = dhcpConfigured,
            healthScore = healthScore,
            findings = sortedFindings,
            neighbors = neighbors,
            interfaceStats = interfaceStats,
            dhcpLeaseCount = rawLeases.size,
            snapshot = currentSnapshot,
            diffWithLastHealthy = diffWithHealthy
        )
        return report to combinedObservations
    }

    /**
     * Parses `/interface/bridge/host/print` filtering out local bridge MACs (`local=true`).
     */
    fun parseBridgeHosts(rows: List<Map<String, String>>): List<BridgeHostEntry> {
        return rows.mapNotNull { row ->
            if (row["local"] == "true") return@mapNotNull null
            val mac = OuiVendorLookup.normalizeMac(row["mac-address"])
            val iface = row["on-interface"]?.trim().orEmpty().ifBlank { row["interface"]?.trim().orEmpty() }
            if (mac.isEmpty() || iface.isEmpty()) return@mapNotNull null
            BridgeHostEntry(
                macAddress = mac,
                onInterface = iface,
                bridge = row["bridge"]?.trim().orEmpty(),
                isDynamic = row["dynamic"] != "false"
            )
        }
    }

    /**
     * Analyzer 1: Native Rogue DHCP Detector using `/ip/dhcp-server/alert/print`
     * cross-referenced with `/interface/bridge/host/print` to pinpoint the exact offending port.
     */
    fun analyzeRogueDhcp(
        alertRows: List<Map<String, String>>,
        bridgeHosts: List<BridgeHostEntry>,
        neighborsByPort: Map<String, List<NetworkNeighborDevice>> = emptyMap()
    ): Pair<Boolean, List<DiagnosticFinding>> {
        val activeAlerts = alertRows.filter { it["disabled"] != "true" }
        if (activeAlerts.isEmpty()) {
            val infoFinding = DiagnosticFinding(
                category = DiagnosticCategory.DHCP_ALERT_INACTIVE,
                severity = DiagnosticSeverity.INFO,
                titleAr = "كاشف DHCP Alert غير مفعّل في الراوتر",
                whatProblemAr = "ميزة التنبيه الأصلية لسيرفرات DHCP الدخيلة غير مفعّلة حالياً على واجهة الجسر (Bridge) في الراوتر.",
                whereLocationAr = "إعدادات DHCP Server Alert في الراوتر",
                suspectDeviceAr = "لا توجد تنبيهات مرصودة — يُنصح بتفعيل التنبيه الأصلي الخفيف للمراقبة المستمرة.",
                recommendedActionAr = "انسخ الأمر التالي ونفّذه يدوياً في Winbox Terminal بعد استبدال اسم البريدج (bridge1) باسم بريدج الشبكة لديك:",
                copyableCommand = "/ip dhcp-server alert add interface=bridge1 alert-timeout=1h disabled=no"
            )
            return false to listOf(infoFinding)
        }

        val hostByMac = bridgeHosts.associateBy { it.macAddress }
        val findings = mutableListOf<DiagnosticFinding>()
        val seenMacs = mutableSetOf<String>()

        for (row in activeAlerts) {
            val alertIface = row["interface"]?.trim().orEmpty().ifBlank { "LAN" }
            val unknownRaw = row["unknown-server"]?.trim().orEmpty()
            if (unknownRaw.isBlank()) continue

            val rogueMacs = unknownRaw.split(',', ';', ' ')
                .map { OuiVendorLookup.normalizeMac(it) }
                .filter { it.isNotEmpty() }

            for (rogueMac in rogueMacs) {
                if (!seenMacs.add(rogueMac)) continue
                val vendor = OuiVendorLookup.lookupVendor(rogueMac)
                val exactPort = hostByMac[rogueMac]?.onInterface?.takeIf { it.isNotBlank() } ?: alertIface
                val mndpOnPort = neighborsByPort[exactPort.lowercase()]?.firstOrNull()
                val locationStr = buildString {
                    append("البورت المسبب: $exactPort")
                    if (exactPort != alertIface) append(" (داخل $alertIface)")
                    if (mndpOnPort != null && mndpOnPort.identity.isNotBlank()) {
                        append(" • الجار: ${mndpOnPort.identity}")
                    }
                }
                findings.add(
                    DiagnosticFinding(
                        category = DiagnosticCategory.ROGUE_DHCP,
                        severity = DiagnosticSeverity.CRITICAL,
                        titleAr = "سيرفر DHCP دخيل (راوتر مقلوب) على $exactPort",
                        whatProblemAr = "تم رصد جهاز يوزع عناوين IP (DHCP) بشكل غير مصرح به داخل الشبكة، ما يسبب انقطاع الإنترنت وظهور صفحة خطأ للمشتركين.",
                        whereLocationAr = locationStr,
                        suspectDeviceAr = "$rogueMac • $vendor",
                        recommendedActionAr = "افصل أو راجع الكيبل المتصل بالبورت $exactPort وابحث عن راوتر منزلي ($vendor) موصول من منفذ LAN بدلاً من WAN.",
                        copyableCommand = "/ip dhcp-server alert print detail",
                        affectedPort = exactPort,
                        suspectMac = rogueMac
                    )
                )
            }
        }
        return true to findings
    }

    /**
     * Analyzer 2A: Strict MAC Flapping Detection.
     *
     * Rules:
     * - Single transition `A -> B` (normal roaming between APs/sectors) => IGNORED (NO false alarm).
     * - Repeated oscillation `A -> B -> A` (or `A -> B -> A -> B`, etc.) within [windowMillis] (30s)
     *   => CONFIRMED MAC Flapping Loop!
     */
    fun detectStrictMacFlapping(
        observations: List<MacPortObservation>,
        windowMillis: Long = MAC_FLAPPING_WINDOW_MS
    ): List<MacFlapDetection> {
        if (observations.isEmpty()) return emptyList()
        val latestTimestamp = observations.maxOf { it.timestampMillis }
        val cutoff = latestTimestamp - windowMillis

        val results = mutableListOf<MacFlapDetection>()
        val byMac = observations
            .filter { it.timestampMillis >= cutoff }
            .groupBy { OuiVendorLookup.normalizeMac(it.macAddress) }

        for ((mac, list) in byMac) {
            if (mac.isEmpty() || list.size < 3) continue
            val sorted = list.sortedBy { it.timestampMillis }

            // Collapse consecutive identical ports into a transition sequence (e.g. A, A, B, A -> A, B, A)
            val sequence = mutableListOf<String>()
            for (obs in sorted) {
                val port = obs.interfaceName.trim()
                if (port.isEmpty()) continue
                if (sequence.isEmpty() || !sequence.last().equals(port, ignoreCase = true)) {
                    sequence.add(port)
                }
            }

            // A -> B has size 2 (1 transition) => Normal roaming, NOT a loop!
            if (sequence.size < 3) continue

            // Confirm actual return to an already-visited port (A -> B -> A pattern)
            val visited = mutableSetOf<String>()
            var hasBackAndForthReturn = false
            for (port in sequence) {
                val key = port.lowercase()
                if (!visited.add(key)) {
                    hasBackAndForthReturn = true
                    break
                }
            }
            if (!hasBackAndForthReturn) continue

            val distinctPorts = sequence.distinctBy { it.lowercase() }
            if (distinctPorts.size < 2) continue

            val spanSeconds = ((sorted.last().timestampMillis - sorted.first().timestampMillis) / 1000L)
                .coerceAtLeast(1L)

            results.add(
                MacFlapDetection(
                    macAddress = mac,
                    vendor = OuiVendorLookup.lookupVendor(mac),
                    ports = distinctPorts,
                    transitionCount = sequence.size - 1,
                    windowSeconds = spanSeconds,
                    sequenceSummary = sequence.take(5).joinToString(" → ")
                )
            )
        }
        return results.sortedByDescending { it.transitionCount }
    }

    /**
     * Parses `/interface/print =stats=` and calculates per-second broadcast rates from the previous snapshot.
     */
    fun parseInterfaceBroadcastStats(
        rawInterfaces: List<Map<String, String>>,
        previousPacketsByInterface: Map<String, Long>,
        elapsedSeconds: Long
    ): List<InterfaceBroadcastStat> {
        val safeElapsed = elapsedSeconds.coerceAtLeast(1L)
        return rawInterfaces.mapNotNull { row ->
            val name = row["name"]?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val running = row["running"] == "true"
            val disabled = row["disabled"] == "true"
            if (disabled) return@mapNotNull null

            val rxBcast = row["rx-broadcast"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val txBcast = row["tx-broadcast"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val totalBcast = rxBcast + txBcast

            val prevTotal = previousPacketsByInterface[name]
            val deltaTotal = if (prevTotal != null && totalBcast >= prevTotal) {
                totalBcast - prevTotal
            } else {
                0L
            }
            val totalPps = deltaTotal / safeElapsed
            val rxRatio = if (totalBcast > 0L) (rxBcast.toDouble() / totalBcast.toDouble()) else 0.5
            val rxPps = (totalPps * rxRatio).toLong()
            val txPps = (totalPps - rxPps).coerceAtLeast(0L)

            InterfaceBroadcastStat(
                name = name,
                running = running,
                rxBroadcastPackets = rxBcast,
                txBroadcastPackets = txBcast,
                rxBroadcastPps = rxPps,
                txBroadcastPps = txPps
            )
        }.sortedByDescending { it.totalBroadcastPps }
    }

    /**
     * Analyzer 2B: Broadcast Storm Detection comparing live PPS against normal baseline & hard ceiling.
     */
    fun detectBroadcastStorms(
        currentStats: List<InterfaceBroadcastStat>,
        baselinePpsByInterface: Map<String, Long> = emptyMap(),
        neighborsByPort: Map<String, List<NetworkNeighborDevice>> = emptyMap()
    ): List<DiagnosticFinding> {
        val findings = mutableListOf<DiagnosticFinding>()
        for (stat in currentStats) {
            if (!stat.running) continue
            val pps = stat.totalBroadcastPps
            val baseline = baselinePpsByInterface[stat.name] ?: 0L

            val isSevereStorm = pps >= BROADCAST_STORM_ABSOLUTE_PPS
            val isAbnormalSpike = pps >= BROADCAST_STORM_SPIKE_MIN_PPS &&
                baseline > 0L &&
                pps >= baseline * BROADCAST_STORM_SPIKE_FACTOR

            if (!isSevereStorm && !isAbnormalSpike) continue

            val severity = if (isSevereStorm) DiagnosticSeverity.CRITICAL else DiagnosticSeverity.WARNING
            val mndpNeighbor = neighborsByPort[stat.name.lowercase()]?.firstOrNull()
            val location = buildString {
                append("البورت: ${stat.name}")
                if (mndpNeighbor != null && mndpNeighbor.identity.isNotBlank()) {
                    append(" • الجار: ${mndpNeighbor.identity}")
                }
            }
            val factorNote = if (baseline > 0L) " (المتوسط الطبيعي: $baseline حزمة/ث)" else ""
            findings.add(
                DiagnosticFinding(
                    category = DiagnosticCategory.BROADCAST_STORM,
                    severity = severity,
                    titleAr = "عاصفة برودكاست على ${stat.name} ($pps حزمة/ث)",
                    whatProblemAr = "ارتفاع حاد في حزم البث العام (RX: ${stat.rxBroadcastPps}/ث، TX: ${stat.txBroadcastPps}/ث)$factorNote ما يستهلك عرض النطاق ويرفع البنق.",
                    whereLocationAr = location,
                    suspectDeviceAr = mndpNeighbor?.let { "${it.macAddress} • ${it.vendor}" }
                        ?: "مصدر البث عبر المنفذ ${stat.name}",
                    recommendedActionAr = "افحص السويتش أو القطاع الموصول بالمنفذ ${stat.name} وتأكد من عدم وجود لوب أو عزل العملاء (Client Isolation).",
                    copyableCommand = "/interface print stats where name=\"${stat.name}\"",
                    affectedPort = stat.name,
                    suspectMac = mndpNeighbor?.macAddress.orEmpty()
                )
            )
        }
        return findings
    }

    /**
     * Analyzer 3: Combines MNDP (`/ip/neighbor/print`) + ARP (`/ip/arp/print`)
     * enriched with offline OUI vendor resolution and local Whitelist status.
     */
    fun buildNeighborInventory(
        neighborRows: List<Map<String, String>>,
        arpRows: List<Map<String, String>>,
        trustedMacs: Set<String>
    ): List<NetworkNeighborDevice> {
        val normalizedTrusted = trustedMacs.mapNotNull { OuiVendorLookup.normalizeMac(it).takeIf(String::isNotEmpty) }.toSet()
        val byMac = linkedMapOf<String, NetworkNeighborDevice>()

        for (row in neighborRows) {
            val mac = OuiVendorLookup.normalizeMac(row["mac-address"])
            if (mac.isEmpty()) continue
            val iface = row["interface"]?.trim().orEmpty().ifBlank { "غير محدد" }
            val ip = row["address"]?.trim().orEmpty().ifBlank { row["address4"]?.trim().orEmpty() }
            val identity = row["identity"]?.trim().orEmpty()
            val platform = row["platform"]?.trim().orEmpty().ifBlank { row["board"]?.trim().orEmpty() }
            val version = row["version"]?.trim().orEmpty()
            val vendor = OuiVendorLookup.lookupVendor(mac)

            byMac[mac] = NetworkNeighborDevice(
                macAddress = mac,
                ipAddress = ip,
                interfaceName = iface,
                identity = identity,
                platform = platform,
                version = version,
                vendor = vendor,
                source = "MNDP",
                isTrusted = mac in normalizedTrusted
            )
        }

        for (row in arpRows) {
            if (row["invalid"] == "true") continue
            val mac = OuiVendorLookup.normalizeMac(row["mac-address"])
            if (mac.isEmpty()) continue
            val ip = row["address"]?.trim().orEmpty()
            val iface = row["interface"]?.trim().orEmpty().ifBlank { "غير محدد" }
            val existing = byMac[mac]
            if (existing != null) {
                byMac[mac] = existing.copy(
                    ipAddress = existing.ipAddress.ifBlank { ip },
                    source = "MNDP + ARP"
                )
            } else {
                val vendor = OuiVendorLookup.lookupVendor(mac)
                byMac[mac] = NetworkNeighborDevice(
                    macAddress = mac,
                    ipAddress = ip,
                    interfaceName = iface,
                    identity = row["comment"]?.trim().orEmpty(),
                    platform = "",
                    version = "",
                    vendor = vendor,
                    source = "ARP",
                    isTrusted = mac in normalizedTrusted
                )
            }
        }

        return byMac.values.sortedWith(
            compareBy<NetworkNeighborDevice> { it.isTrusted }
                .thenByDescending { it.source.contains("MNDP") }
                .thenBy { it.interfaceName }
        )
    }

    /**
     * Analyzer 4: Temporal Snapshot Diff Engine ("ما الذي تغيّر؟")
     * Compares current snapshot against the last healthy baseline snapshot.
     */
    fun computeSnapshotDiff(
        baseline: NetworkDiagnosticSnapshot,
        current: NetworkDiagnosticSnapshot
    ): SnapshotDiffReport {
        val broadcastSpikes = mutableListOf<BroadcastSpikeDiff>()
        for ((iface, currentPps) in current.broadcastPpsByInterface) {
            val basePps = baseline.broadcastPpsByInterface[iface] ?: 0L
            val isSpike = when {
                basePps > 0L && currentPps >= basePps * 3L && currentPps >= 25L -> true
                basePps == 0L && currentPps >= BROADCAST_STORM_SPIKE_MIN_PPS -> true
                else -> false
            }
            if (isSpike) {
                val factor = if (basePps > 0L) (currentPps / basePps).toInt().coerceAtLeast(2) else currentPps.toInt()
                broadcastSpikes.add(
                    BroadcastSpikeDiff(
                        interfaceName = iface,
                        baselinePps = basePps,
                        currentPps = currentPps,
                        increaseFactor = factor
                    )
                )
            }
        }

        val allBaselineMacs = baseline.macToPortMap.keys + baseline.neighborMacs
        val allCurrentMacs = current.macToPortMap.keys + current.neighborMacs

        val newDevices = (allCurrentMacs - allBaselineMacs).map { mac ->
            DeviceChangeDiff(
                macAddress = mac,
                vendor = OuiVendorLookup.lookupVendor(mac),
                label = current.neighborSummaryByMac[mac] ?: OuiVendorLookup.lookupVendor(mac),
                currentPort = current.macToPortMap[mac]
            )
        }.sortedBy { it.currentPort.orEmpty() }

        val missingDevices = (allBaselineMacs - allCurrentMacs).map { mac ->
            DeviceChangeDiff(
                macAddress = mac,
                vendor = OuiVendorLookup.lookupVendor(mac),
                label = baseline.neighborSummaryByMac[mac] ?: OuiVendorLookup.lookupVendor(mac),
                previousPort = baseline.macToPortMap[mac]
            )
        }.sortedBy { it.previousPort.orEmpty() }

        val movedDevices = (baseline.macToPortMap.keys intersect current.macToPortMap.keys).mapNotNull { mac ->
            val oldPort = baseline.macToPortMap[mac].orEmpty()
            val newPort = current.macToPortMap[mac].orEmpty()
            if (oldPort.isNotBlank() && newPort.isNotBlank() && !oldPort.equals(newPort, ignoreCase = true)) {
                DeviceChangeDiff(
                    macAddress = mac,
                    vendor = OuiVendorLookup.lookupVendor(mac),
                    label = current.neighborSummaryByMac[mac]
                        ?: baseline.neighborSummaryByMac[mac]
                        ?: OuiVendorLookup.lookupVendor(mac),
                    previousPort = oldPort,
                    currentPort = newPort
                )
            } else null
        }

        return SnapshotDiffReport(
            baselineCapturedAtMillis = baseline.capturedAtMillis,
            currentCapturedAtMillis = current.capturedAtMillis,
            broadcastSpikes = broadcastSpikes.sortedByDescending { it.currentPps },
            newDevices = newDevices,
            missingDevices = missingDevices,
            movedDevices = movedDevices,
            neighborDelta = current.neighborCount - baseline.neighborCount,
            leaseDelta = current.dhcpLeaseCount - baseline.dhcpLeaseCount
        )
    }

    /**
     * Computes the Network Health Score (0..100%).
     */
    fun calculateHealthScore(findings: List<DiagnosticFinding>, cpuLoadPercent: Int): Int {
        var score = 100
        var unknownPenalty = 0
        for (finding in findings) {
            when (finding.category) {
                DiagnosticCategory.MAC_FLAPPING_LOOP -> score -= 35
                DiagnosticCategory.ROGUE_DHCP -> score -= 35
                DiagnosticCategory.BROADCAST_STORM -> score -= if (finding.severity == DiagnosticSeverity.CRITICAL) 25 else 15
                DiagnosticCategory.ROUTER_CPU_GUARD -> score -= 25
                DiagnosticCategory.UNKNOWN_DEVICE -> {
                    if (unknownPenalty < 15) {
                        score -= 5
                        unknownPenalty += 5
                    }
                }
                DiagnosticCategory.DHCP_ALERT_INACTIVE -> score -= 5
            }
        }
        if (cpuLoadPercent >= 75) score -= 10
        return score.coerceIn(0, 100)
    }
}
