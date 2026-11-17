package com.example.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.TimeZone
import java.util.UUID

class MikrotikSmartEngineerService(
    private val client: MikrotikApiClient
) {
    private val insecureServices = SmartEngineerLogic.INSECURE_SERVICE_PORTS

    suspend fun runHealthAudit(): Result<Pair<RouterHealthAuditReport, List<RouterInterfaceOption>>> =
        withContext(Dispatchers.IO) {
            runCatching {
                client.withAuthenticatedApiSocket { input, output ->
                    buildAuditAndInterfaces(input, output)
                }
            }
        }

    suspend fun executeSelectedFixes(
        report: RouterHealthAuditReport,
        selectedActions: Set<SafeFixActionType>
    ): Result<Pair<RouterHealthAuditReport, List<SmartEngineerExecutionLogEntry>>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(selectedActions.isNotEmpty()) {
                    "يرجى اختيار إجراء واحد على الأقل للتنفيذ."
                }
                client.withAuthenticatedApiSocket { input, output ->
                    val logs = mutableListOf<SmartEngineerExecutionLogEntry>()
                    val title = "تنفيذ الإجراءات الآمنة المحددة"

                    if (SafeFixActionType.DELETE_EXHAUSTED_HOTSPOT_USERS in selectedActions &&
                        report.exhaustedHotspotUsersCount > 0
                    ) {
                        runDatabaseCleanerInternal(input, output, title, logs)
                    }
                    if (SafeFixActionType.DISABLE_TELNET_AND_FTP_ONLY in selectedActions &&
                        report.insecureEnabledServices.isNotEmpty()
                    ) {
                        disableInsecureServicesInternal(input, output, title, logs)
                    }
                    if (SafeFixActionType.SYNC_NTP_AND_TIMEZONE in selectedActions &&
                        (report.isClockInvalid1970 || !report.ntpEnabled)
                    ) {
                        runNtpAutoSyncInternal(input, output, report.majorVersion, title, logs)
                    }

                    val (updatedAudit, _) = buildAuditAndInterfaces(input, output)
                    updatedAudit to logs
                }
            }
        }

    suspend fun executeTool(
        tool: SmartEngineerToolType,
        wan1: String? = null,
        wan2: String? = null
    ): Result<SmartEngineerExecutionResult> = withContext(Dispatchers.IO) {
        runCatching {
            client.withAuthenticatedApiSocket { input, output ->
                val logs = mutableListOf<SmartEngineerExecutionLogEntry>()
                val resMap = client.runApiCommand(input, output, listOf("/system/resource/print"))
                    .firstOrNull().orEmpty()
                val versionRaw = resMap["version"].orEmpty().ifBlank { "RouterOS" }
                val majorVersion = RouterOsMajorVersion.parse(versionRaw)
                val totalMemoryBytes = resMap["total-memory"]?.toLongOrNull() ?: 0L

                logs.add(
                    logEntry(
                        toolTitle = tool.titleAr,
                        command = "/system/resource/print",
                        success = true,
                        messageAr = "تم فحص إصدار النظام قبل التنفيذ: $versionRaw (${majorVersion.labelAr})"
                    )
                )

                when (tool) {
                    SmartEngineerToolType.ANTI_BUFFERBLOAT ->
                        runAntiBufferbloatInternal(input, output, majorVersion, tool.titleAr, logs)
                    SmartEngineerToolType.DATABASE_CLEANER ->
                        runDatabaseCleanerInternal(input, output, tool.titleAr, logs)
                    SmartEngineerToolType.ROGUE_DHCP_RADAR ->
                        runRogueDhcpRadarInternal(input, output, tool.titleAr, logs)
                    SmartEngineerToolType.FASTTRACK_DNS_TURBO ->
                        runFastTrackDnsTurboInternal(input, output, majorVersion, totalMemoryBytes, tool.titleAr, logs)
                    SmartEngineerToolType.STEALTH_PORT_GUARD ->
                        runStealthPortGuardInternal(input, output, tool.titleAr, logs)
                    SmartEngineerToolType.NTP_AUTO_SYNC ->
                        runNtpAutoSyncInternal(input, output, majorVersion, tool.titleAr, logs)
                    SmartEngineerToolType.MULTI_WAN_PCC -> {
                        val w1 = wan1?.trim().orEmpty()
                        val w2 = wan2?.trim().orEmpty()
                        require(w1.isNotEmpty() && w2.isNotEmpty()) {
                            "يرجى اختيار منفذي WAN1 و WAN2 قبل تشغيل معالج الموازنة."
                        }
                        require(!w1.equals(w2, ignoreCase = true)) {
                            "يجب اختيار منفذين مختلفين للموازنة بين الخطوط."
                        }
                        runMultiWanPccInternal(input, output, majorVersion, w1, w2, tool.titleAr, logs)
                    }
                }

                val (updatedAudit, _) = buildAuditAndInterfaces(input, output)
                val anyFailure = logs.any { !it.success }
                val summary = if (anyFailure) {
                    "تم تنفيذ ${tool.titleAr} مع ملاحظات جزئية — راجع سجل التنفيذ أدناه."
                } else {
                    "تم تنفيذ ${tool.titleAr} بنجاح على الراوتر (${majorVersion.labelAr})."
                }

                SmartEngineerExecutionResult(
                    tool = tool,
                    success = !anyFailure,
                    summaryAr = summary,
                    logs = logs,
                    updatedAudit = updatedAudit
                )
            }
        }
    }

    private fun buildAuditAndInterfaces(
        input: InputStream,
        output: OutputStream
    ): Pair<RouterHealthAuditReport, List<RouterInterfaceOption>> {
        val resMap = client.runApiCommand(input, output, listOf("/system/resource/print"))
            .firstOrNull().orEmpty()
        val versionRaw = resMap["version"].orEmpty().ifBlank { "RouterOS" }
        val majorVersion = RouterOsMajorVersion.parse(versionRaw)
        val boardName = resMap["board-name"].orEmpty()
            .ifBlank { resMap["platform"].orEmpty() }
            .ifBlank { "MikroTik Router" }
        val cpuLoad = resMap["cpu-load"]?.toIntOrNull()?.coerceIn(0, 100) ?: 0
        val freeMemBytes = resMap["free-memory"]?.toLongOrNull() ?: 0L
        val totalMemBytes = resMap["total-memory"]?.toLongOrNull() ?: 0L
        val ramUsedBytes = (totalMemBytes - freeMemBytes).coerceAtLeast(0L)
        val ramUsedPercent = if (totalMemBytes > 0L) {
            ((ramUsedBytes * 100L) / totalMemBytes).toInt().coerceIn(0, 100)
        } else 0
        val uptime = resMap["uptime"].orEmpty().ifBlank { "0m" }

        val activeUsers = runCatching {
            client.runApiCommand(input, output, listOf("/ip/hotspot/active/print", "=.proplist=user,address,mac-address"))
        }.getOrDefault(emptyList())
        val activeUsernames = activeUsers.mapNotNull { it["user"]?.takeIf(String::isNotBlank) }.toSet()

        val hotspotUsers = runCatching {
            client.runApiCommand(
                input,
                output,
                listOf(
                    "/ip/hotspot/user/print",
                    "=.proplist=.id,name,bytes-in,bytes-out,limit-bytes-out,limit-bytes-total,uptime,limit-uptime,disabled,comment"
                )
            )
        }.getOrDefault(emptyList())

        val exhaustedUserIds = hotspotUsers.filter {
            SmartEngineerLogic.isExhaustedHotspotUser(it, activeUsernames)
        }.mapNotNull { it[".id"]?.takeIf(String::isNotBlank) }

        val ntpMap = runCatching {
            client.runApiCommand(input, output, listOf("/system/ntp/client/print"))
        }.getOrDefault(emptyList()).firstOrNull().orEmpty()
        val clockMap = runCatching {
            client.runApiCommand(input, output, listOf("/system/clock/print"))
        }.getOrDefault(emptyList()).firstOrNull().orEmpty()

        val ntpEnabled = ntpMap["enabled"] == "true"
        val ntpStatus = ntpMap["status"].orEmpty()
        val clockDate = clockMap["date"].orEmpty().ifBlank { "غير معروف" }
        val clockTime = clockMap["time"].orEmpty()
        val clockTz = clockMap["time-zone-name"].orEmpty().ifBlank { "manual" }
        val isClock1970 = SmartEngineerLogic.detectInvalid1970Clock(clockDate)

        // Check ONLY telnet and ftp — never flag/disable api, www, or winbox
        val services = runCatching {
            client.runApiCommand(input, output, listOf("/ip/service/print"))
        }.getOrDefault(emptyList())
        val openInsecureServices = services.filter { svc ->
            val name = svc["name"].orEmpty().lowercase()
            val disabled = svc["disabled"] == "true"
            val invalid = svc["invalid"] == "true"
            name in insecureServices && !disabled && !invalid
        }.mapNotNull { it["name"] }.sorted()

        val topology = discoverNetworkTopology(input, output)
        val (rogueDhcpList, foreignIps, localCidrs) = scanRogueDhcpAndForeignIps(input, output, topology)

        val hasActiveHotspot = topology.activeHotspotServers.isNotEmpty()
        val simpleQueues = runCatching {
            client.runApiCommand(input, output, listOf("/queue/simple/print", "=.proplist=.id,disabled,comment"))
        }.getOrDefault(emptyList())
        val queueTrees = runCatching {
            client.runApiCommand(input, output, listOf("/queue/tree/print", "=.proplist=.id,disabled"))
        }.getOrDefault(emptyList())
        val hasQueues = simpleQueues.any { it["disabled"] != "true" && it["comment"] != SmartEngineerLogic.UNIFIED_COMMENT } ||
            queueTrees.any { it["disabled"] != "true" }

        val report = RouterHealthAuditReport(
            routerHost = client.routerHostLabel(),
            boardName = boardName,
            routerOsVersionRaw = versionRaw,
            majorVersion = majorVersion,
            cpuLoadPercent = cpuLoad,
            ramUsedPercent = ramUsedPercent,
            ramUsedMb = ramUsedBytes / (1024f * 1024f),
            ramTotalMb = totalMemBytes / (1024f * 1024f),
            uptime = uptime,
            totalHotspotUsers = hotspotUsers.size,
            activeHotspotUsers = activeUsers.size,
            exhaustedHotspotUsersCount = exhaustedUserIds.size,
            exhaustedUserIds = exhaustedUserIds,
            ntpEnabled = ntpEnabled,
            ntpStatus = ntpStatus,
            routerClockDate = clockDate,
            routerClockTime = clockTime,
            routerTimeZone = clockTz,
            isClockInvalid1970 = isClock1970,
            insecureEnabledServices = openInsecureServices,
            rogueDhcpServers = rogueDhcpList,
            foreignSubnetIps = foreignIps,
            localSubnets = localCidrs,
            excludedWanInterfaces = topology.excludedWanInterfaces.sorted(),
            hasActiveHotspotServer = hasActiveHotspot,
            hasActiveSimpleOrTreeQueues = hasQueues
        )
        return report to topology.interfaces
    }

    private data class RouterTopologyContext(
        val interfaces: List<RouterInterfaceOption>,
        val excludedWanInterfaces: Set<String>,
        val allowedLanInterfaces: Set<String>,
        val dhcpServerInterfaces: List<String>,
        val activeHotspotServers: List<Map<String, String>>
    )

    private fun discoverNetworkTopology(
        input: InputStream,
        output: OutputStream
    ): RouterTopologyContext {
        val ifacesRaw = runCatching {
            client.runApiCommand(input, output, listOf("/interface/print", "=.proplist=name,type,running,mac-address,comment,disabled"))
        }.getOrDefault(emptyList())

        val dhcpClients = runCatching {
            client.runApiCommand(input, output, listOf("/ip/dhcp-client/print", "=.proplist=interface,disabled,gateway"))
        }.getOrDefault(emptyList())

        val defaultRoutes = runCatching {
            client.runApiCommand(input, output, listOf("/ip/route/print", "=.proplist=dst-address,gateway,immediate-gw,disabled"))
        }.getOrDefault(emptyList())

        val wanIfaces = mutableSetOf<String>()
        for (clientRow in dhcpClients) {
            if (clientRow["disabled"] == "true") continue
            clientRow["interface"]?.takeIf(String::isNotBlank)?.let { wanIfaces.add(it) }
        }
        for (route in defaultRoutes) {
            if (route["disabled"] == "true") continue
            val dst = route["dst-address"].orEmpty()
            if (dst == "0.0.0.0/0" || dst.isBlank()) {
                SmartEngineerLogic.extractInterfaceFromRouteGateway(route["immediate-gw"])?.let { wanIfaces.add(it) }
                SmartEngineerLogic.extractInterfaceFromRouteGateway(route["gateway"])?.let { wanIfaces.add(it) }
            }
        }
        for (iface in ifacesRaw) {
            val name = iface["name"].orEmpty()
            if (SmartEngineerLogic.isWanOrUplinkInterface(
                    interfaceName = name,
                    detectedWanInterfaces = wanIfaces,
                    interfaceComment = iface["comment"].orEmpty(),
                    interfaceType = iface["type"].orEmpty()
                )
            ) {
                if (name.isNotBlank()) wanIfaces.add(name)
            }
        }

        val dhcpServers = runCatching {
            client.runApiCommand(input, output, listOf("/ip/dhcp-server/print", "=.proplist=name,interface,disabled"))
        }.getOrDefault(emptyList())
        val dhcpServerIfaces = dhcpServers
            .filter { it["disabled"] != "true" }
            .mapNotNull { it["interface"]?.takeIf(String::isNotBlank) }
            .filter { !SmartEngineerLogic.isWanOrUplinkInterface(it, wanIfaces) }
            .distinct()

        val hotspotServers = runCatching {
            client.runApiCommand(input, output, listOf("/ip/hotspot/print", "=.proplist=name,interface,disabled"))
        }.getOrDefault(emptyList()).filter { it["disabled"] != "true" }

        val lanSet = mutableSetOf<String>()
        lanSet.addAll(dhcpServerIfaces)
        hotspotServers.mapNotNull { it["interface"]?.takeIf(String::isNotBlank) }
            .filter { !SmartEngineerLogic.isWanOrUplinkInterface(it, wanIfaces) }
            .forEach { lanSet.add(it) }

        for (iface in ifacesRaw) {
            if (iface["disabled"] == "true") continue
            val name = iface["name"].orEmpty()
            val type = iface["type"].orEmpty().lowercase()
            if (name.isNotBlank() && !SmartEngineerLogic.isWanOrUplinkInterface(name, wanIfaces) &&
                (type == "bridge" || name.contains("lan", ignoreCase = true) || name.contains("hotspot", ignoreCase = true))
            ) {
                lanSet.add(name)
            }
        }

        val interfaceOptions = ifacesRaw.mapNotNull { iface ->
            val name = iface["name"]?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            RouterInterfaceOption(
                name = name,
                type = iface["type"].orEmpty().ifBlank { "ether" },
                running = iface["running"] == "true",
                macAddress = iface["mac-address"].orEmpty()
            )
        }

        return RouterTopologyContext(
            interfaces = interfaceOptions,
            excludedWanInterfaces = wanIfaces,
            allowedLanInterfaces = lanSet,
            dhcpServerInterfaces = dhcpServerIfaces,
            activeHotspotServers = hotspotServers
        )
    }

    private fun scanRogueDhcpAndForeignIps(
        input: InputStream,
        output: OutputStream,
        topology: RouterTopologyContext
    ): Triple<List<RogueIpFinding>, List<RogueIpFinding>, List<String>> {
        val alerts = runCatching {
            client.runApiCommand(input, output, listOf("/ip/dhcp-server/alert/print"))
        }.getOrDefault(emptyList())

        val rogueDhcpFindings = mutableListOf<RogueIpFinding>()
        for (alert in alerts) {
            val unknownServerMac = alert["unknown-server"]?.takeIf(String::isNotBlank)
                ?: alert["rogue-dhcp"]?.takeIf(String::isNotBlank)
                ?: continue
            val iface = alert["interface"].orEmpty().ifBlank { "LAN" }
            val detectedIp = alert["address"].orEmpty().ifBlank { "خادم DHCP مجهول" }
            rogueDhcpFindings.add(
                RogueIpFinding(
                    ipAddress = detectedIp,
                    macAddress = unknownServerMac,
                    interfaceName = iface,
                    source = "Rogue DHCP Alert",
                    reason = "تم رصد خادم DHCP غريب (unknown-server: $unknownServerMac) يوزع عناوين على $iface",
                    validServerMac = alert["valid-server"].orEmpty()
                )
            )
        }

        // Only collect LAN subnets (exclude WAN / Starlink / PPPoE-out / LTE interfaces)
        val ipAddresses = runCatching {
            client.runApiCommand(input, output, listOf("/ip/address/print", "=.proplist=address,interface,disabled,invalid"))
        }.getOrDefault(emptyList())
        val localLanCidrs = ipAddresses
            .filter { row ->
                val iface = row["interface"].orEmpty()
                row["disabled"] != "true" &&
                    row["invalid"] != "true" &&
                    !SmartEngineerLogic.isWanOrUplinkInterface(iface, topology.excludedWanInterfaces) &&
                    (topology.allowedLanInterfaces.isEmpty() || topology.allowedLanInterfaces.any { it.equals(iface, ignoreCase = true) })
            }
            .mapNotNull { it["address"]?.takeIf { cidr -> SmartEngineerLogic.parseIpv4Cidr(cidr) != null } }
            .distinct()

        val arpRows = runCatching {
            client.runApiCommand(input, output, listOf("/ip/arp/print", "=.proplist=address,mac-address,interface,invalid"))
        }.getOrDefault(emptyList())

        val foreignArpFindings = SmartEngineerLogic.filterLanArpForeignIps(
            arpRows = arpRows,
            excludedWanInterfaces = topology.excludedWanInterfaces,
            allowedLanInterfaces = topology.allowedLanInterfaces,
            localLanCidrs = localLanCidrs
        )

        return Triple(rogueDhcpFindings, foreignArpFindings, localLanCidrs)
    }

    private fun runAntiBufferbloatInternal(
        input: InputStream,
        output: OutputStream,
        majorVersion: RouterOsMajorVersion,
        toolTitle: String,
        logs: MutableList<SmartEngineerExecutionLogEntry>
    ) {
        val topology = discoverNetworkTopology(input, output)
        val queueTypeName = if (majorVersion == RouterOsMajorVersion.V6) "SamSmartEng-sfq" else "SamSmartEng-fq-codel"
        val existingQueueTypes = runCatching {
            client.runApiCommand(input, output, listOf("/queue/type/print", "=.proplist=.id,name,kind"))
        }.getOrDefault(emptyList())

        val alreadyExists = existingQueueTypes.any { it["name"] == queueTypeName }
        val createTypeCmd = SmartEngineerLogic.buildAntiBufferbloatQueueTypeCommand(majorVersion)
        if (alreadyExists) {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = createTypeCmd.joinToString(" "),
                    success = true,
                    messageAr = "نوع الطابور ($queueTypeName) موجود مسبقاً على الراوتر."
                )
            )
        } else {
            val added = executeTracked(input, output, toolTitle, createTypeCmd, logs) {
                if (majorVersion == RouterOsMajorVersion.V6) {
                    "RouterOS v6 لا يدعم fq-codel مباشرة؛ تم إنشاء طابور SFQ Anti-Bufferbloat بنجاح."
                } else {
                    "تم إنشاء طابور FQ_CODEL على RouterOS v7 بنجاح."
                }
            }
            if (!added && majorVersion != RouterOsMajorVersion.V6) {
                val sfqCmd = SmartEngineerLogic.buildAntiBufferbloatQueueTypeCommand(RouterOsMajorVersion.V6)
                executeTracked(input, output, toolTitle, sfqCmd, logs) {
                    "تم تطبيق طابور SFQ كبديل آمن بعد تعذر FQ_CODEL على هذه النسخة."
                }
            }
        }

        val effectiveQueueType = runCatching {
            client.runApiCommand(input, output, listOf("/queue/type/print", "=.proplist=name"))
                .firstOrNull { it["name"] == "SamSmartEng-fq-codel" || it["name"] == "SamSmartEng-sfq" }
                ?.get("name")
        }.getOrNull() ?: queueTypeName

        val existingSimpleQueues = runCatching {
            client.runApiCommand(input, output, listOf("/queue/simple/print", "=.proplist=.id,name,target,queue,comment,disabled"))
        }.getOrDefault(emptyList())

        // Conflict guard: avoid placing a blanket LAN Simple Queue above Hotspot dynamic queues or existing Queues
        val nonSamActiveQueues = existingSimpleQueues.filter {
            it["disabled"] != "true" && it["comment"] != SmartEngineerLogic.UNIFIED_COMMENT
        }
        if (topology.activeHotspotServers.isNotEmpty() || nonSamActiveQueues.isNotEmpty()) {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/queue/simple (conflict-check skipped)",
                    success = true,
                    messageAr = "تم إنشاء نوع الطابور ($effectiveQueueType) بنجاح؛ وتم تخطي إضافة Simple Queue شامل لأن الراوتر يحتوي على خادم Hotspot أو طوابير سرعة قائمة لتجنب التعارض."
                )
            )
            return
        }

        val ipRows = runCatching {
            client.runApiCommand(input, output, listOf("/ip/address/print", "=.proplist=address,interface,disabled"))
        }.getOrDefault(emptyList())
        val targetLan = ipRows.firstOrNull { row ->
            val iface = row["interface"].orEmpty()
            row["disabled"] != "true" &&
                !SmartEngineerLogic.isWanOrUplinkInterface(iface, topology.excludedWanInterfaces) &&
                SmartEngineerLogic.parseIpv4Cidr(row["address"].orEmpty()) != null
        }?.get("address")

        val smartQueueName = "SamSmartEng-AntiBufferbloat"
        val existingSmartQueue = existingSimpleQueues.firstOrNull {
            it["name"] == smartQueueName || it["comment"] == SmartEngineerLogic.UNIFIED_COMMENT
        }
        if (existingSmartQueue != null) {
            val id = existingSmartQueue[".id"].orEmpty()
            val setCmd = listOf(
                "/queue/simple/set",
                "=.id=$id",
                "=queue=$effectiveQueueType/$effectiveQueueType",
                "=comment=${SmartEngineerLogic.UNIFIED_COMMENT}"
            )
            executeTracked(input, output, toolTitle, setCmd, logs) {
                "تم تحديث طابور مكافحة البنق ($smartQueueName) بنوع $effectiveQueueType."
            }
        } else if (!targetLan.isNullOrBlank()) {
            val addQueueCmd = listOf(
                "/queue/simple/add",
                "=name=$smartQueueName",
                "=target=$targetLan",
                "=max-limit=0/0",
                "=queue=$effectiveQueueType/$effectiveQueueType",
                "=comment=${SmartEngineerLogic.UNIFIED_COMMENT}"
            )
            executeTracked(input, output, toolTitle, addQueueCmd, logs) {
                "تم تفعيل طابور تحسين البنق على الشبكة المحلية ($targetLan) بنوع $effectiveQueueType بوسم ${SmartEngineerLogic.UNIFIED_COMMENT}."
            }
        }
    }

    private fun runDatabaseCleanerInternal(
        input: InputStream,
        output: OutputStream,
        toolTitle: String,
        logs: MutableList<SmartEngineerExecutionLogEntry>
    ) {
        val activeSessions = runCatching {
            client.runApiCommand(input, output, listOf("/ip/hotspot/active/print", "=.proplist=user,mac-address"))
        }.getOrDefault(emptyList())
        val activeUsernames = activeSessions.mapNotNull { it["user"]?.takeIf(String::isNotBlank) }.toSet()
        val activeMacs = activeSessions.mapNotNull { it["mac-address"]?.takeIf(String::isNotBlank) }.toSet()

        val users = client.runApiCommand(
            input,
            output,
            listOf(
                "/ip/hotspot/user/print",
                "=.proplist=.id,name,bytes-in,bytes-out,limit-bytes-out,limit-bytes-total,uptime,limit-uptime,disabled,comment"
            )
        )
        val exhaustedUsers = users.filter { SmartEngineerLogic.isExhaustedHotspotUser(it, activeUsernames) }
        var removedUsers = 0
        for (u in exhaustedUsers) {
            val id = u[".id"].orEmpty()
            if (id.isBlank()) continue
            val ok = runCatching {
                client.runApiCommand(input, output, listOf("/ip/hotspot/user/remove", "=.id=$id"))
            }.isSuccess
            if (ok) removedUsers++
        }
        logs.add(
            logEntry(
                toolTitle = toolTitle,
                command = "/ip/hotspot/user/remove (exhausted=${exhaustedUsers.size})",
                success = true,
                messageAr = if (exhaustedUsers.isEmpty()) {
                    "لا توجد كروت منتهية عالقة في قاعدة بيانات الهوتسبوت."
                } else {
                    "تم حذف $removedUsers من أصل ${exhaustedUsers.size} كرت منتهي فقط مع حماية ${activeUsernames.size} متصل نشط."
                }
            )
        )

        val cookies = runCatching {
            client.runApiCommand(input, output, listOf("/ip/hotspot/cookie/print", "=.proplist=.id,user,mac-address"))
        }.getOrDefault(emptyList())
        val idleCookies = cookies.filter { row ->
            val user = row["user"].orEmpty()
            val mac = row["mac-address"].orEmpty()
            user !in activeUsernames && mac !in activeMacs
        }
        var removedCookies = 0
        for (c in idleCookies) {
            val id = c[".id"].orEmpty()
            if (id.isBlank()) continue
            if (runCatching { client.runApiCommand(input, output, listOf("/ip/hotspot/cookie/remove", "=.id=$id")) }.isSuccess) {
                removedCookies++
            }
        }
        logs.add(
            logEntry(
                toolTitle = toolTitle,
                command = "/ip/hotspot/cookie/remove (idle=${idleCookies.size})",
                success = true,
                messageAr = "تم تنظيف $removedCookies من ملفات تعريف الارتباط الخاملة (Cookies)."
            )
        )

        val hosts = runCatching {
            client.runApiCommand(input, output, listOf("/ip/hotspot/host/print", "=.proplist=.id,mac-address,authorized,bypassed"))
        }.getOrDefault(emptyList())
        val idleHosts = hosts.filter { row ->
            val mac = row["mac-address"].orEmpty()
            val authorized = row["authorized"] == "true"
            val bypassed = row["bypassed"] == "true"
            !authorized && !bypassed && mac !in activeMacs
        }
        var removedHosts = 0
        for (h in idleHosts) {
            val id = h[".id"].orEmpty()
            if (id.isBlank()) continue
            if (runCatching { client.runApiCommand(input, output, listOf("/ip/hotspot/host/remove", "=.id=$id")) }.isSuccess) {
                removedHosts++
            }
        }
        logs.add(
            logEntry(
                toolTitle = toolTitle,
                command = "/ip/hotspot/host/remove (idle=${idleHosts.size})",
                success = true,
                messageAr = "تم مسح $removedHosts جهاز خامل من جدول Hotspot Hosts دون قطع أي اتصال نشط."
            )
        )
    }

    private fun runRogueDhcpRadarInternal(
        input: InputStream,
        output: OutputStream,
        toolTitle: String,
        logs: MutableList<SmartEngineerExecutionLogEntry>
    ) {
        val topology = discoverNetworkTopology(input, output)
        val existingAlerts = runCatching {
            client.runApiCommand(input, output, listOf("/ip/dhcp-server/alert/print", "=.proplist=.id,interface,disabled,valid-server,unknown-server"))
        }.getOrDefault(emptyList())
        val monitoredIfaces = existingAlerts.mapNotNull { it["interface"] }.toSet()

        // Activate /ip/dhcp-server/alert ONLY on interfaces defined in /ip/dhcp-server/print
        if (topology.dhcpServerInterfaces.isEmpty()) {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/ip/dhcp-server/print",
                    success = true,
                    messageAr = "لا توجد خوادم DHCP فعالة على الشبكة المحلية لتفعيل تنبيه Rogue DHCP عليها (تم استبعاد منافذ WAN/Starlink بالكامل)."
                )
            )
        } else {
            val ifaceMacByName = topology.interfaces.associate { it.name to it.macAddress }
            for (ifaceName in topology.dhcpServerInterfaces) {
                val safeIface = SmartEngineerLogic.sanitizeAsciiIdentifier(ifaceName)
                val mac = ifaceMacByName[ifaceName].orEmpty()
                if (ifaceName in monitoredIfaces) {
                    val existingId = existingAlerts.firstOrNull { it["interface"] == ifaceName }?.get(".id").orEmpty()
                    if (existingId.isNotBlank()) {
                        executeTracked(
                            input,
                            output,
                            toolTitle,
                            listOf("/ip/dhcp-server/alert/set", "=.id=$existingId", "=disabled=no"),
                            logs
                        ) {
                            "رادار DHCP Alert مفعّل مسبقاً على واجهة خادم DHCP ($safeIface)."
                        }
                    }
                } else {
                    val cmd = mutableListOf(
                        "/ip/dhcp-server/alert/add",
                        "=interface=$safeIface",
                        "=alert-timeout=5m",
                        "=disabled=no",
                        "=comment=${SmartEngineerLogic.UNIFIED_COMMENT}"
                    )
                    if (mac.isNotBlank()) {
                        cmd.add("=valid-server=$mac")
                    }
                    executeTracked(input, output, toolTitle, cmd, logs) {
                        "تم تفعيل تنبيه Rogue DHCP Alert على واجهة خادم DHCP ($safeIface) بوسم ${SmartEngineerLogic.UNIFIED_COMMENT}."
                    }
                }
            }
        }

        val (rogueDhcp, foreignLanIps, localCidrs) = scanRogueDhcpAndForeignIps(input, output, topology)
        val rogueDetails = if (rogueDhcp.isNotEmpty()) {
            " • خوادم DHCP غريبة: " + rogueDhcp.joinToString(" | ") { "${it.macAddress} (${it.interfaceName})" }
        } else {
            ""
        }
        logs.add(
            logEntry(
                toolTitle = toolTitle,
                command = "/ip/dhcp-server/alert/print & LAN /ip/arp/print (WAN excluded: ${topology.excludedWanInterfaces.joinToString(", ").ifBlank { "none" }})",
                success = true,
                messageAr = "نتيجة الرادار الداخلي (${localCidrs.joinToString(", ").ifBlank { "LAN" }}): ${rogueDhcp.size} خادم Rogue DHCP و ${foreignLanIps.size} عنوان IP غريب داخلي$rogueDetails."
            )
        )
    }

    private fun runFastTrackDnsTurboInternal(
        input: InputStream,
        output: OutputStream,
        majorVersion: RouterOsMajorVersion,
        totalMemoryBytes: Long,
        toolTitle: String,
        logs: MutableList<SmartEngineerExecutionLogEntry>
    ) {
        val topology = discoverNetworkTopology(input, output)
        val cacheKib = SmartEngineerLogic.selectRecommendedDnsCacheKib(totalMemoryBytes)
        val dnsSetCmd = listOf(
            "/ip/dns/set",
            "=allow-remote-requests=yes",
            "=cache-size=${cacheKib}KiB"
        )
        val dnsUpdated = executeTracked(input, output, toolTitle, dnsSetCmd, logs) {
            "تم رفع ذاكرة كاش DNS إلى ${cacheKib}KiB وتفعيل خدمة الاستعلامات المحلية."
        }
        if (!dnsUpdated) {
            executeTracked(
                input,
                output,
                toolTitle,
                listOf("/ip/dns/set", "=allow-remote-requests=yes", "=cache-size=4096KiB"),
                logs
            ) {
                "تم ضبط كاش DNS على 4096KiB كقيمة آمنة لذاكرة الراوتر."
            }
        }

        val existingFilter = runCatching {
            client.runApiCommand(input, output, listOf("/ip/firewall/filter/print", "=.proplist=.id,chain,action,protocol,dst-port,in-interface,src-address-list,comment,disabled"))
        }.getOrDefault(emptyList())

        val simpleQueues = runCatching {
            client.runApiCommand(input, output, listOf("/queue/simple/print", "=.proplist=.id,disabled,comment"))
        }.getOrDefault(emptyList())
        val queueTrees = runCatching {
            client.runApiCommand(input, output, listOf("/queue/tree/print", "=.proplist=.id,disabled"))
        }.getOrDefault(emptyList())

        val hasActiveQueues = simpleQueues.any { it["disabled"] != "true" && it["comment"] != SmartEngineerLogic.UNIFIED_COMMENT } ||
            queueTrees.any { it["disabled"] != "true" }
        val hasActiveFastTrackAlready = existingFilter.any {
            it["disabled"] != "true" && it["action"] == "fasttrack-connection"
        }

        // Critical MikroTik Hotspot / Queue Safety Check: FastTrack bypasses Hotspot & Queues!
        if (topology.activeHotspotServers.isNotEmpty() || hasActiveQueues) {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/ip/firewall/filter fasttrack-connection (conflict-check skipped)",
                    success = true,
                    messageAr = "تم تخطي قاعدة FastTrack لتفادي تعارضها مع خادم Hotspot أو طوابير السرعة (Queues) الحالية — تم الاكتفاء بتسريع وحماية DNS."
                )
            )
        } else if (hasActiveFastTrackAlready) {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/ip/firewall/filter/add (fasttrack-connection)",
                    success = true,
                    messageAr = "قاعدة FastTrack مفعلة مسبقاً في الفايروول."
                )
            )
        } else {
            val fastTrackCmd = mutableListOf(
                "/ip/firewall/filter/add",
                "=chain=forward",
                "=action=fasttrack-connection",
                "=connection-state=established,related",
                "=comment=${SmartEngineerLogic.UNIFIED_COMMENT}"
            )
            if (majorVersion != RouterOsMajorVersion.V6) {
                fastTrackCmd.add("=hw-offload=yes")
            }
            if (existingFilter.isNotEmpty()) {
                fastTrackCmd.add("=place-before=0")
            }
            val ftAdded = executeTracked(input, output, toolTitle, fastTrackCmd, logs) {
                "تم تفعيل قاعدة FastTrack في الفايروول بوسم ${SmartEngineerLogic.UNIFIED_COMMENT}."
            }
            if (!ftAdded && fastTrackCmd.any { it.startsWith("=hw-offload") || it.startsWith("=place-before") }) {
                val safeFt = listOf(
                    "/ip/firewall/filter/add",
                    "=chain=forward",
                    "=action=fasttrack-connection",
                    "=connection-state=established,related",
                    "=comment=${SmartEngineerLogic.UNIFIED_COMMENT}"
                )
                executeTracked(input, output, toolTitle, safeFt, logs) {
                    "تم تفعيل FastTrack بالصيغة المتوافقة مع إصدار الراوتر."
                }
            }

            val hasForwardAccept = existingFilter.any {
                it["chain"] == "forward" && it["action"] == "accept" && it["comment"] == SmartEngineerLogic.UNIFIED_COMMENT
            }
            if (!hasForwardAccept) {
                executeTracked(
                    input,
                    output,
                    toolTitle,
                    listOf(
                        "/ip/firewall/filter/add",
                        "=chain=forward",
                        "=action=accept",
                        "=connection-state=established,related",
                        "=comment=${SmartEngineerLogic.UNIFIED_COMMENT}"
                    ),
                    logs
                ) {
                    "تمت إضافة قاعدة تمرير الاتصالات القائمة (Established/Related) المكملة لـ FastTrack."
                }
            }
        }

        // Protect ONLY WAN interfaces from external DNS Amplification (never touch LAN/Hotspot)
        val wanIfaces = topology.excludedWanInterfaces.ifEmpty { detectFallbackWanInterfaces(input, output) }
        for (wan in wanIfaces) {
            val safeWan = SmartEngineerLogic.sanitizeAsciiIdentifier(wan)
            val udpExists = existingFilter.any {
                it["chain"] == "input" && it["protocol"] == "udp" && it["dst-port"] == "53" &&
                    it["in-interface"] == safeWan && it["action"] == "drop"
            }
            if (!udpExists) {
                executeTracked(
                    input,
                    output,
                    toolTitle,
                    listOf(
                        "/ip/firewall/filter/add",
                        "=chain=input",
                        "=protocol=udp",
                        "=dst-port=53",
                        "=in-interface=$safeWan",
                        "=action=drop",
                        "=comment=${SmartEngineerLogic.UNIFIED_COMMENT}"
                    ),
                    logs
                ) {
                    "تم حظر استعلامات DNS الخارجية (UDP/53) على منفذ WAN ($safeWan) بوسم ${SmartEngineerLogic.UNIFIED_COMMENT}."
                }
            }
            val tcpExists = existingFilter.any {
                it["chain"] == "input" && it["protocol"] == "tcp" && it["dst-port"] == "53" &&
                    it["in-interface"] == safeWan && it["action"] == "drop"
            }
            if (!tcpExists) {
                executeTracked(
                    input,
                    output,
                    toolTitle,
                    listOf(
                        "/ip/firewall/filter/add",
                        "=chain=input",
                        "=protocol=tcp",
                        "=dst-port=53",
                        "=in-interface=$safeWan",
                        "=action=drop",
                        "=comment=${SmartEngineerLogic.UNIFIED_COMMENT}"
                    ),
                    logs
                ) {
                    "تم حظر استعلامات DNS الخارجية (TCP/53) على منفذ WAN ($safeWan) بوسم ${SmartEngineerLogic.UNIFIED_COMMENT}."
                }
            }
        }
    }

    private fun runStealthPortGuardInternal(
        input: InputStream,
        output: OutputStream,
        toolTitle: String,
        logs: MutableList<SmartEngineerExecutionLogEntry>
    ) {
        disableInsecureServicesInternal(input, output, toolTitle, logs)

        val existingFilter = runCatching {
            client.runApiCommand(input, output, listOf("/ip/firewall/filter/print", "=.proplist=.id,chain,action,address-list,src-address-list,comment"))
        }.getOrDefault(emptyList())

        val hasPsdRule = existingFilter.any {
            it["chain"] == "input" && it["action"] == "add-src-to-address-list" && it["address-list"] == "SamPortScanners"
        }
        if (!hasPsdRule) {
            executeTracked(
                input,
                output,
                toolTitle,
                listOf(
                    "/ip/firewall/filter/add",
                    "=chain=input",
                    "=protocol=tcp",
                    "=psd=21,3s,3,1",
                    "=action=add-src-to-address-list",
                    "=address-list=SamPortScanners",
                    "=address-list-timeout=1d",
                    "=comment=${SmartEngineerLogic.UNIFIED_COMMENT}"
                ),
                logs
            ) {
                "تم تفعيل مصيدة كشف فحص المنافذ (PSD) بوسم ${SmartEngineerLogic.UNIFIED_COMMENT}."
            }
        } else {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/ip/firewall/filter/add (PSD)",
                    success = true,
                    messageAr = "مصيدة كشف فحص المنافذ مفعلة مسبقاً."
                )
            )
        }

        val hasDropAttackersRule = existingFilter.any {
            it["chain"] == "input" && it["action"] == "drop" && it["src-address-list"] == "SamPortScanners"
        }
        if (!hasDropAttackersRule) {
            executeTracked(
                input,
                output,
                toolTitle,
                listOf(
                    "/ip/firewall/filter/add",
                    "=chain=input",
                    "=src-address-list=SamPortScanners",
                    "=action=drop",
                    "=comment=${SmartEngineerLogic.UNIFIED_COMMENT}"
                ),
                logs
            ) {
                "تم تفعيل قاعدة الحظر التلقائي للمهاجمين (SamPortScanners) بوسم ${SmartEngineerLogic.UNIFIED_COMMENT}."
            }
        } else {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/ip/firewall/filter/add (DropAttackers)",
                    success = true,
                    messageAr = "قاعدة حظر المهاجمين مفعلة مسبقاً."
                )
            )
        }
    }

    private fun disableInsecureServicesInternal(
        input: InputStream,
        output: OutputStream,
        toolTitle: String,
        logs: MutableList<SmartEngineerExecutionLogEntry>
    ) {
        val services = client.runApiCommand(input, output, listOf("/ip/service/print"))
        var disabledAny = false
        for (svc in services) {
            val name = svc["name"].orEmpty().lowercase()
            val id = svc[".id"].orEmpty()
            val alreadyDisabled = svc["disabled"] == "true"
            // Strictly disable ONLY telnet and ftp — never touch www, api, or winbox
            if (name in insecureServices && id.isNotBlank() && !alreadyDisabled) {
                disabledAny = true
                executeTracked(
                    input,
                    output,
                    toolTitle,
                    listOf("/ip/service/set", "=.id=$id", "=disabled=yes"),
                    logs
                ) {
                    "تم تعطيل المنفذ غير المشفر ($name) فقط مع الإبقاء على api و www و winbox."
                }
            }
        }
        if (!disabledAny) {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/ip/service/set (numbers=telnet,ftp disabled=yes)",
                    success = true,
                    messageAr = "منافذ telnet و ftp معطلة مسبقاً (الخدمات الأساسية api و www و winbox محمية)."
                )
            )
        }
    }

    private fun runNtpAutoSyncInternal(
        input: InputStream,
        output: OutputStream,
        majorVersion: RouterOsMajorVersion,
        toolTitle: String,
        logs: MutableList<SmartEngineerExecutionLogEntry>
    ) {
        val tzName = SmartEngineerLogic.sanitizeAsciiIdentifier(detectPreferredTimezone(), "Asia/Aden")
        executeTracked(
            input,
            output,
            toolTitle,
            listOf("/system/clock/set", "=time-zone-name=$tzName"),
            logs
        ) {
            "تم ضبط المنطقة الزمنية للراوتر على ($tzName)."
        }

        val resolvedIps = if (majorVersion == RouterOsMajorVersion.V6) {
            SmartEngineerLogic.resolveNtpServerIpsSafe()
        } else {
            emptyList()
        }
        val ntpCmd = SmartEngineerLogic.buildNtpClientSetCommand(majorVersion, resolvedIps)
        executeTracked(input, output, toolTitle, ntpCmd, logs) {
            if (majorVersion == RouterOsMajorVersion.V6) {
                "تم تفعيل مزامنة NTP (RouterOS v6) بالخوادم: ${resolvedIps.joinToString(", ")}."
            } else {
                "تم تفعيل مزامنة NTP السحابية (RouterOS v7) على pool.ntp.org و time.google.com."
            }
        }
    }

    private fun runMultiWanPccInternal(
        input: InputStream,
        output: OutputStream,
        majorVersion: RouterOsMajorVersion,
        wan1: String,
        wan2: String,
        toolTitle: String,
        logs: MutableList<SmartEngineerExecutionLogEntry>
    ) {
        val routes = runCatching {
            client.runApiCommand(input, output, listOf("/ip/route/print"))
        }.getOrDefault(emptyList())
        val dhcpClients = runCatching {
            client.runApiCommand(input, output, listOf("/ip/dhcp-client/print"))
        }.getOrDefault(emptyList())

        val gw1 = resolveGatewayForInterface(wan1, routes, dhcpClients)
        val gw2 = resolveGatewayForInterface(wan2, routes, dhcpClients)

        val existingTables = if (majorVersion != RouterOsMajorVersion.V6) {
            runCatching {
                client.runApiCommand(input, output, listOf("/routing/table/print", "=.proplist=name"))
                    .mapNotNull { it["name"] }
                    .toSet()
            }.getOrDefault(emptySet())
        } else emptySet()

        val existingMangle = runCatching {
            client.runApiCommand(input, output, listOf("/ip/firewall/mangle/print", "=.proplist=chain,action,in-interface,per-connection-classifier,connection-mark,new-connection-mark,new-routing-mark,comment"))
        }.getOrDefault(emptyList())

        val existingNat = runCatching {
            client.runApiCommand(input, output, listOf("/ip/firewall/nat/print", "=.proplist=chain,action,out-interface,comment"))
        }.getOrDefault(emptyList())

        val commands = SmartEngineerLogic.buildMultiWanCommands(
            majorVersion = majorVersion,
            wan1 = wan1,
            wan2 = wan2,
            gateway1 = gw1,
            gateway2 = gw2
        )

        for (cmd in commands) {
            val path = cmd.firstOrNull().orEmpty()
            val nameVal = cmd.firstOrNull { it.startsWith("=name=") }?.removePrefix("=name=")
            val alreadyPresent = when {
                path.startsWith("/routing/table/add") && nameVal != null -> nameVal in existingTables
                path.startsWith("/ip/firewall/mangle/add") -> matchesExistingMangleRule(cmd, existingMangle)
                path.startsWith("/ip/firewall/nat/add") -> matchesExistingNatRule(cmd, existingNat)
                path.startsWith("/ip/route/add") -> matchesExistingRouteRule(cmd, routes)
                else -> false
            }

            if (alreadyPresent) {
                logs.add(
                    logEntry(
                        toolTitle = toolTitle,
                        command = cmd.joinToString(" "),
                        success = true,
                        messageAr = "تم تخطي القاعدة ($path) لأنها مضافة مسبقاً."
                    )
                )
            } else {
                executeTracked(input, output, toolTitle, cmd, logs) {
                    "تم تطبيق قاعدة الموازنة ($path) بنجاح بوسم ${SmartEngineerLogic.UNIFIED_COMMENT} (GW1=$gw1, GW2=$gw2)."
                }
            }
        }
    }

    private fun matchesExistingMangleRule(cmd: List<String>, existing: List<Map<String, String>>): Boolean {
        val params = cmd.drop(1).mapNotNull { w ->
            val clean = w.removePrefix("=")
            val eq = clean.indexOf('=')
            if (eq > 0) clean.substring(0, eq) to clean.substring(eq + 1) else null
        }.toMap()
        return existing.any { row ->
            row["chain"] == params["chain"] &&
                row["action"] == params["action"] &&
                (params["in-interface"] == null || row["in-interface"] == params["in-interface"]) &&
                (params["per-connection-classifier"] == null || row["per-connection-classifier"] == params["per-connection-classifier"]) &&
                (params["connection-mark"] == null || row["connection-mark"] == params["connection-mark"]) &&
                (params["new-connection-mark"] == null || row["new-connection-mark"] == params["new-connection-mark"]) &&
                (params["new-routing-mark"] == null || row["new-routing-mark"] == params["new-routing-mark"])
        }
    }

    private fun matchesExistingNatRule(cmd: List<String>, existing: List<Map<String, String>>): Boolean {
        val outIface = cmd.firstOrNull { it.startsWith("=out-interface=") }?.removePrefix("=out-interface=")
        return existing.any { row ->
            row["chain"] == "srcnat" && row["action"] == "masquerade" && row["out-interface"] == outIface
        }
    }

    private fun matchesExistingRouteRule(cmd: List<String>, existing: List<Map<String, String>>): Boolean {
        val gw = cmd.firstOrNull { it.startsWith("=gateway=") }?.removePrefix("=gateway=")
        val dist = cmd.firstOrNull { it.startsWith("=distance=") }?.removePrefix("=distance=")
        val table = cmd.firstOrNull { it.startsWith("=routing-table=") || it.startsWith("=routing-mark=") }
            ?.substringAfter('=')
        return existing.any { row ->
            row["comment"] == SmartEngineerLogic.UNIFIED_COMMENT &&
                row["gateway"] == gw &&
                row["distance"] == dist &&
                (table == null || row["routing-table"] == table || row["routing-mark"] == table)
        }
    }

    private fun resolveGatewayForInterface(
        ifaceName: String,
        routes: List<Map<String, String>>,
        dhcpClients: List<Map<String, String>>
    ): String {
        val dhcpGw = dhcpClients.firstOrNull {
            it["interface"] == ifaceName && !it["gateway"].isNullOrBlank()
        }?.get("gateway")
        if (!dhcpGw.isNullOrBlank()) return dhcpGw

        val routeGw = routes.firstOrNull { row ->
            val gw = row["gateway"].orEmpty()
            val dst = row["dst-address"].orEmpty()
            (dst == "0.0.0.0/0" || dst.isBlank()) &&
                (gw.endsWith("%$ifaceName") || row["immediate-gw"].orEmpty().contains(ifaceName))
        }?.get("gateway")
        if (!routeGw.isNullOrBlank()) return routeGw

        return SmartEngineerLogic.sanitizeAsciiIdentifier(ifaceName)
    }

    private fun detectFallbackWanInterfaces(
        input: InputStream,
        output: OutputStream
    ): List<String> {
        val ifaces = runCatching {
            client.runApiCommand(input, output, listOf("/interface/print", "=.proplist=name,type,disabled,comment"))
        }.getOrDefault(emptyList())
        return ifaces.filter { row ->
            row["disabled"] != "true" &&
                SmartEngineerLogic.isWanOrUplinkInterface(
                    interfaceName = row["name"].orEmpty(),
                    interfaceComment = row["comment"].orEmpty(),
                    interfaceType = row["type"].orEmpty()
                )
        }.mapNotNull { it["name"] }.distinct()
    }

    private fun detectPreferredTimezone(): String {
        val ipApiTz = runCatching {
            val conn = URL("https://ipwho.is/?fields=timezone").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 1200
                conn.readTimeout = 1500
                conn.requestMethod = "GET"
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    val tzValue = json.optJSONObject("timezone")?.optString("id", "")
                        ?.takeIf { it.isNotBlank() }
                        ?: json.optString("timezone", "")
                    tzValue.takeIf {
                        it.contains("/") && it.all { ch -> ch.code in 0x20..0x7E }
                    }
                } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()

        if (!ipApiTz.isNullOrBlank()) return ipApiTz

        val deviceTz = TimeZone.getDefault().id
        if (deviceTz.contains("/") && deviceTz.all { it.code in 0x20..0x7E } && !deviceTz.startsWith("Etc/")) {
            return deviceTz
        }
        return "Asia/Aden"
    }

    private fun executeTracked(
        input: InputStream,
        output: OutputStream,
        toolTitle: String,
        command: List<String>,
        logs: MutableList<SmartEngineerExecutionLogEntry>,
        onSuccessMsg: () -> String
    ): Boolean {
        val asciiValid = command.all { word -> word.all { it.code in 0x20..0x7E } }
        if (!asciiValid) {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = command.joinToString(" "),
                    success = false,
                    messageAr = "تم إيقاف الأمر لأن أحد معاملاته يحتوي على محارف غير ASCII."
                )
            )
            return false
        }
        return try {
            client.runApiCommand(input, output, command)
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = command.joinToString(" "),
                    success = true,
                    messageAr = onSuccessMsg()
                )
            )
            true
        } catch (e: Exception) {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = command.joinToString(" "),
                    success = false,
                    messageAr = e.message ?: "تعذر تنفيذ الأمر على الراوتر."
                )
            )
            false
        }
    }

    private fun logEntry(
        toolTitle: String,
        command: String,
        success: Boolean,
        messageAr: String
    ): SmartEngineerExecutionLogEntry {
        return SmartEngineerExecutionLogEntry(
            id = UUID.randomUUID().toString(),
            timestampMillis = System.currentTimeMillis(),
            toolTitle = toolTitle,
            commandText = command,
            success = success,
            messageAr = messageAr
        )
    }
}
