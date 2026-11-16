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
    private val insecureServices = setOf("telnet", "ftp", "www")

    suspend fun runHealthAudit(): Result<Pair<RouterHealthAuditReport, List<RouterInterfaceOption>>> =
        withContext(Dispatchers.IO) {
            runCatching {
                client.withAuthenticatedApiSocket { input, output ->
                    buildAuditAndInterfaces(input, output)
                }
            }
        }

    suspend fun autoFixAuditIssues(
        report: RouterHealthAuditReport
    ): Result<Pair<RouterHealthAuditReport, List<SmartEngineerExecutionLogEntry>>> =
        withContext(Dispatchers.IO) {
            runCatching {
                client.withAuthenticatedApiSocket { input, output ->
                    val logs = mutableListOf<SmartEngineerExecutionLogEntry>()
                    val title = "الإصلاح التلقائي لمشاكل الفحص"

                    if (report.exhaustedHotspotUsersCount > 0) {
                        runDatabaseCleanerInternal(input, output, title, logs)
                    }
                    if (report.isClockInvalid1970 || !report.ntpEnabled) {
                        runNtpAutoSyncInternal(input, output, report.majorVersion, title, logs)
                    }
                    if (report.insecureEnabledServices.isNotEmpty()) {
                        disableInsecureServicesInternal(input, output, title, logs)
                    }
                    if (logs.isEmpty()) {
                        logs.add(
                            logEntry(
                                toolTitle = title,
                                command = "/system/resource/print",
                                success = true,
                                messageAr = "لم يتم العثور على مشاكل قابلة للإصلاح التلقائي؛ الراوتر في حالة سليمة."
                            )
                        )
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

        val services = runCatching {
            client.runApiCommand(input, output, listOf("/ip/service/print"))
        }.getOrDefault(emptyList())
        val openInsecureServices = services.filter { svc ->
            val name = svc["name"].orEmpty().lowercase()
            val disabled = svc["disabled"] == "true"
            val invalid = svc["invalid"] == "true"
            name in insecureServices && !disabled && !invalid
        }.mapNotNull { it["name"] }.sorted()

        val (rogueDhcpList, foreignIps, localCidrs) = scanRogueDhcpAndForeignIps(input, output)

        val ifacesRaw = runCatching {
            client.runApiCommand(input, output, listOf("/interface/print", "=.proplist=name,type,running,mac-address"))
        }.getOrDefault(emptyList())
        val interfaces = ifacesRaw.mapNotNull { iface ->
            val name = iface["name"]?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            RouterInterfaceOption(
                name = name,
                type = iface["type"].orEmpty().ifBlank { "ether" },
                running = iface["running"] == "true",
                macAddress = iface["mac-address"].orEmpty()
            )
        }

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
            localSubnets = localCidrs
        )
        return report to interfaces
    }

    private fun scanRogueDhcpAndForeignIps(
        input: InputStream,
        output: OutputStream
    ): Triple<List<RogueIpFinding>, List<RogueIpFinding>, List<String>> {
        val alerts = runCatching {
            client.runApiCommand(input, output, listOf("/ip/dhcp-server/alert/print"))
        }.getOrDefault(emptyList())
        val rogueDhcpFindings = mutableListOf<RogueIpFinding>()
        for (alert in alerts) {
            val unknownServer = alert["unknown-server"]?.takeIf(String::isNotBlank)
                ?: alert["rogue-dhcp"]?.takeIf(String::isNotBlank)
                ?: continue
            rogueDhcpFindings.add(
                RogueIpFinding(
                    ipAddress = alert["address"].orEmpty().ifBlank { "DHCP غير مصرح" },
                    macAddress = unknownServer,
                    interfaceName = alert["interface"].orEmpty().ifBlank { "LAN" },
                    source = "Rogue DHCP Alert",
                    reason = "تم رصد خادم DHCP غريب يوزع عناوين على المنفذ ${alert["interface"].orEmpty()}"
                )
            )
        }

        val ipAddresses = runCatching {
            client.runApiCommand(input, output, listOf("/ip/address/print", "=.proplist=address,interface,disabled,invalid"))
        }.getOrDefault(emptyList())
        val localCidrs = ipAddresses
            .filter { it["disabled"] != "true" && it["invalid"] != "true" }
            .mapNotNull { it["address"]?.takeIf { cidr -> SmartEngineerLogic.parseIpv4Cidr(cidr) != null } }
            .distinct()

        val foreignFindings = mutableListOf<RogueIpFinding>()
        val seenKeys = mutableSetOf<String>()

        if (localCidrs.isNotEmpty()) {
            val arpRows = runCatching {
                client.runApiCommand(input, output, listOf("/ip/arp/print", "=.proplist=address,mac-address,interface,invalid"))
            }.getOrDefault(emptyList())
            for (row in arpRows) {
                if (row["invalid"] == "true") continue
                val ip = row["address"].orEmpty().trim()
                if (ip.isEmpty() || SmartEngineerLogic.isIgnorableSystemIpv4(ip)) continue
                if (!SmartEngineerLogic.isIpInAnySubnet(ip, localCidrs)) {
                    val mac = row["mac-address"].orEmpty()
                    val key = "$ip|$mac"
                    if (seenKeys.add(key)) {
                        foreignFindings.add(
                            RogueIpFinding(
                                ipAddress = ip,
                                macAddress = mac.ifBlank { "غير متوفر" },
                                interfaceName = row["interface"].orEmpty().ifBlank { "ARP" },
                                source = "ARP Table",
                                reason = "عنوان IP خارج نطاقات الشبكة المعرّفة في الراوتر"
                            )
                        )
                    }
                }
            }

            val hostRows = runCatching {
                client.runApiCommand(input, output, listOf("/ip/hotspot/host/print", "=.proplist=address,mac-address,server"))
            }.getOrDefault(emptyList())
            for (row in hostRows) {
                val ip = row["address"].orEmpty().trim()
                if (ip.isEmpty() || SmartEngineerLogic.isIgnorableSystemIpv4(ip)) continue
                if (!SmartEngineerLogic.isIpInAnySubnet(ip, localCidrs)) {
                    val mac = row["mac-address"].orEmpty()
                    val key = "$ip|$mac"
                    if (seenKeys.add(key)) {
                        foreignFindings.add(
                            RogueIpFinding(
                                ipAddress = ip,
                                macAddress = mac.ifBlank { "غير متوفر" },
                                interfaceName = row["server"].orEmpty().ifBlank { "Hotspot" },
                                source = "Hotspot Host",
                                reason = "جهاز متصل في الهوتسبوت بآيبي غريب خارج السابنت"
                            )
                        )
                    }
                }
            }
        }
        return Triple(rogueDhcpFindings, foreignFindings, localCidrs)
    }

    private fun runAntiBufferbloatInternal(
        input: InputStream,
        output: OutputStream,
        majorVersion: RouterOsMajorVersion,
        toolTitle: String,
        logs: MutableList<SmartEngineerExecutionLogEntry>
    ) {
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
                // Safe fallback if router firmware lacks fq-codel module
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

        // Detect LAN subnets to bind an anti-bufferbloat simple queue without capping speed
        val ipRows = runCatching {
            client.runApiCommand(input, output, listOf("/ip/address/print", "=.proplist=address,interface,disabled"))
        }.getOrDefault(emptyList())
        val existingSimpleQueues = runCatching {
            client.runApiCommand(input, output, listOf("/queue/simple/print", "=.proplist=.id,name,target,queue"))
        }.getOrDefault(emptyList())

        val targetLan = ipRows.firstOrNull { row ->
            val iface = row["interface"].orEmpty().lowercase()
            row["disabled"] != "true" && !iface.contains("wan") && SmartEngineerLogic.parseIpv4Cidr(row["address"].orEmpty()) != null
        }?.get("address")

        val smartQueueName = "SamSmartEng-AntiBufferbloat"
        val existingSmartQueue = existingSimpleQueues.firstOrNull { it["name"] == smartQueueName }
        if (existingSmartQueue != null) {
            val id = existingSmartQueue[".id"].orEmpty()
            val setCmd = listOf(
                "/queue/simple/set",
                "=.id=$id",
                "=queue=$effectiveQueueType/$effectiveQueueType"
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
                "=comment=SamSmartEng-AntiBufferbloat"
            )
            executeTracked(input, output, toolTitle, addQueueCmd, logs) {
                "تم تفعيل طابور تحسين البنق على الشبكة المحلية ($targetLan) بنوع $effectiveQueueType."
            }
        } else {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/queue/simple/add",
                    success = true,
                    messageAr = "تم تجهيز نوع الطابور ($effectiveQueueType) ويمكن ربطه ببروفايلات السرعة."
                )
            )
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
                    "تم حذف $removedUsers من أصل ${exhaustedUsers.size} كرت منتهي مع حماية ${activeUsernames.size} متصل نشط."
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
        val ifaces = runCatching {
            client.runApiCommand(input, output, listOf("/interface/print", "=.proplist=name,type,mac-address,disabled"))
        }.getOrDefault(emptyList())
        val existingAlerts = runCatching {
            client.runApiCommand(input, output, listOf("/ip/dhcp-server/alert/print", "=.proplist=.id,interface,disabled"))
        }.getOrDefault(emptyList())

        val monitoredIfaces = existingAlerts.mapNotNull { it["interface"] }.toSet()
        val lanCandidates = ifaces.filter { row ->
            val name = row["name"].orEmpty()
            val type = row["type"].orEmpty().lowercase()
            val disabled = row["disabled"] == "true"
            !disabled && name.isNotBlank() &&
                !name.contains("wan", ignoreCase = true) &&
                (type == "bridge" || name.contains("lan", ignoreCase = true) || name.contains("hotspot", ignoreCase = true))
        }.ifEmpty {
            ifaces.filter {
                val name = it["name"].orEmpty()
                it["disabled"] != "true" && name.isNotBlank() &&
                    !name.contains("wan", ignoreCase = true) && name != "ether1"
            }.take(2)
        }

        for (iface in lanCandidates) {
            val ifaceName = iface["name"].orEmpty()
            val safeIface = SmartEngineerLogic.sanitizeAsciiIdentifier(ifaceName)
            val mac = iface["mac-address"].orEmpty()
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
                        "رادار DHCP Alert مفعّل مسبقاً على المنفذ ($safeIface)."
                    }
                }
            } else {
                val cmd = mutableListOf(
                    "/ip/dhcp-server/alert/add",
                    "=interface=$safeIface",
                    "=alert-timeout=5m",
                    "=disabled=no",
                    "=comment=SamSmartEng-RogueDHCP"
                )
                if (mac.isNotBlank()) {
                    cmd.add("=valid-server=$mac")
                }
                executeTracked(input, output, toolTitle, cmd, logs) {
                    "تم تفعيل تنبيه Rogue DHCP Alert على المنفذ ($safeIface)."
                }
            }
        }

        val (rogueDhcp, foreignIps, localCidrs) = scanRogueDhcpAndForeignIps(input, output)
        logs.add(
            logEntry(
                toolTitle = toolTitle,
                command = "/ip/dhcp-server/alert/print & /ip/arp/print",
                success = true,
                messageAr = "نتائج الفحص: ${rogueDhcp.size} خادم DHCP غريب، ${foreignIps.size} عنوان IP خارج النطاق (${localCidrs.joinToString(", ").ifBlank { "لا توجد نطاقات" }})."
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
            client.runApiCommand(input, output, listOf("/ip/firewall/filter/print", "=.proplist=.id,comment,action"))
        }.getOrDefault(emptyList())
        val existingComments = existingFilter.mapNotNull { it["comment"] }.toSet()

        if ("SamSmartEng-FastTrack" !in existingComments) {
            val fastTrackCmd = mutableListOf(
                "/ip/firewall/filter/add",
                "=chain=forward",
                "=action=fasttrack-connection",
                "=connection-state=established,related",
                "=comment=SamSmartEng-FastTrack"
            )
            if (majorVersion != RouterOsMajorVersion.V6) {
                fastTrackCmd.add("=hw-offload=yes")
            }
            if (existingFilter.isNotEmpty()) {
                fastTrackCmd.add("=place-before=0")
            }
            val ftAdded = executeTracked(input, output, toolTitle, fastTrackCmd, logs) {
                "تم تفعيل قاعدة FastTrack في الفايروول لتخفيف الحمل عن المعالج."
            }
            if (!ftAdded && fastTrackCmd.any { it.startsWith("=hw-offload") || it.startsWith("=place-before") }) {
                val safeFt = listOf(
                    "/ip/firewall/filter/add",
                    "=chain=forward",
                    "=action=fasttrack-connection",
                    "=connection-state=established,related",
                    "=comment=SamSmartEng-FastTrack"
                )
                executeTracked(input, output, toolTitle, safeFt, logs) {
                    "تم تفعيل FastTrack بالصيغة المتوافقة مع إصدار الراوتر."
                }
            }
        } else {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/ip/firewall/filter/add (SamSmartEng-FastTrack)",
                    success = true,
                    messageAr = "قاعدة FastTrack مفعلة مسبقاً في الفايروول."
                )
            )
        }

        if ("SamSmartEng-FastTrack-Accept" !in existingComments) {
            executeTracked(
                input,
                output,
                toolTitle,
                listOf(
                    "/ip/firewall/filter/add",
                    "=chain=forward",
                    "=action=accept",
                    "=connection-state=established,related",
                    "=comment=SamSmartEng-FastTrack-Accept"
                ),
                logs
            ) {
                "تمت إضافة قاعدة تمرير الاتصالات القائمة (Established/Related) المكملة لـ FastTrack."
            }
        }

        // Protect WAN from external DNS Amplification attacks
        val wanIfaces = detectWanInterfaces(input, output)
        for (wan in wanIfaces) {
            val safeWan = SmartEngineerLogic.sanitizeAsciiIdentifier(wan)
            val udpComment = "SamSmartEng-DropWanDnsUdp-$safeWan"
            if (udpComment !in existingComments) {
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
                        "=comment=$udpComment"
                    ),
                    logs
                ) {
                    "تم حظر استعلامات DNS الخارجية (UDP/53) على المنفذ ($safeWan)."
                }
            }
            val tcpComment = "SamSmartEng-DropWanDnsTcp-$safeWan"
            if (tcpComment !in existingComments) {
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
                        "=comment=$tcpComment"
                    ),
                    logs
                ) {
                    "تم حظر استعلامات DNS الخارجية (TCP/53) على المنفذ ($safeWan)."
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
            client.runApiCommand(input, output, listOf("/ip/firewall/filter/print", "=.proplist=.id,comment"))
        }.getOrDefault(emptyList())
        val existingComments = existingFilter.mapNotNull { it["comment"] }.toSet()

        if ("SamSmartEng-PSD" !in existingComments) {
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
                    "=comment=SamSmartEng-PSD"
                ),
                logs
            ) {
                "تم تفعيل مصيدة كشف فحص المنافذ (Port Scan Detection)."
            }
        } else {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/ip/firewall/filter/add (SamSmartEng-PSD)",
                    success = true,
                    messageAr = "مصيدة كشف فحص المنافذ مفعلة مسبقاً."
                )
            )
        }

        if ("SamSmartEng-DropAttackers" !in existingComments) {
            executeTracked(
                input,
                output,
                toolTitle,
                listOf(
                    "/ip/firewall/filter/add",
                    "=chain=input",
                    "=src-address-list=SamPortScanners",
                    "=action=drop",
                    "=comment=SamSmartEng-DropAttackers"
                ),
                logs
            ) {
                "تم تفعيل قاعدة الحظر التلقائي للمهاجمين (SamPortScanners)."
            }
        } else {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/ip/firewall/filter/add (SamSmartEng-DropAttackers)",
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
            if (name in insecureServices && id.isNotBlank() && !alreadyDisabled) {
                disabledAny = true
                executeTracked(
                    input,
                    output,
                    toolTitle,
                    listOf("/ip/service/set", "=.id=$id", "=disabled=yes"),
                    logs
                ) {
                    "تم تعطيل منفذ الخدمة غير الآمن ($name) بنجاح."
                }
            }
        }
        if (!disabledAny) {
            logs.add(
                logEntry(
                    toolTitle = toolTitle,
                    command = "/ip/service/set (telnet,ftp,www disabled=yes)",
                    success = true,
                    messageAr = "منافذ Telnet و FTP و WWW معطلة مسبقاً."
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

        val existingMangleComments = runCatching {
            client.runApiCommand(input, output, listOf("/ip/firewall/mangle/print", "=.proplist=comment"))
                .mapNotNull { it["comment"] }
                .toSet()
        }.getOrDefault(emptySet())

        val existingNatComments = runCatching {
            client.runApiCommand(input, output, listOf("/ip/firewall/nat/print", "=.proplist=comment"))
                .mapNotNull { it["comment"] }
                .toSet()
        }.getOrDefault(emptySet())

        val existingRouteComments = routes.mapNotNull { it["comment"] }.toSet()

        val commands = SmartEngineerLogic.buildMultiWanCommands(
            majorVersion = majorVersion,
            wan1 = wan1,
            wan2 = wan2,
            gateway1 = gw1,
            gateway2 = gw2
        )

        for (cmd in commands) {
            val path = cmd.firstOrNull().orEmpty()
            val commentVal = cmd.firstOrNull { it.startsWith("=comment=") }?.removePrefix("=comment=")
            val nameVal = cmd.firstOrNull { it.startsWith("=name=") }?.removePrefix("=name=")

            val alreadyPresent = when {
                path.startsWith("/routing/table/add") && nameVal != null -> nameVal in existingTables
                path.startsWith("/ip/firewall/mangle/add") && commentVal != null -> commentVal in existingMangleComments
                path.startsWith("/ip/firewall/nat/add") && commentVal != null -> commentVal in existingNatComments
                path.startsWith("/ip/route/add") && commentVal != null -> commentVal in existingRouteComments
                else -> false
            }

            if (alreadyPresent) {
                logs.add(
                    logEntry(
                        toolTitle = toolTitle,
                        command = cmd.joinToString(" "),
                        success = true,
                        messageAr = "تم تخطي القاعدة (${commentVal ?: nameVal}) لأنها مضافة مسبقاً."
                    )
                )
            } else {
                executeTracked(input, output, toolTitle, cmd, logs) {
                    "تم تطبيق قاعدة الموازنة (${commentVal ?: nameVal ?: path}) بنجاح (GW1=$gw1, GW2=$gw2)."
                }
            }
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

        // Works directly on PPPoE / point-to-point WAN interfaces, or user can refine gateway in Winbox if static Ethernet
        return SmartEngineerLogic.sanitizeAsciiIdentifier(ifaceName)
    }

    private fun detectWanInterfaces(
        input: InputStream,
        output: OutputStream
    ): List<String> {
        val ifaces = runCatching {
            client.runApiCommand(input, output, listOf("/interface/print", "=.proplist=name,type,disabled"))
        }.getOrDefault(emptyList())
        val wanNamed = ifaces.filter { row ->
            val name = row["name"].orEmpty()
            val type = row["type"].orEmpty().lowercase()
            row["disabled"] != "true" && name.isNotBlank() &&
                (name.contains("wan", ignoreCase = true) || type.contains("pppoe"))
        }.mapNotNull { it["name"] }

        if (wanNamed.isNotEmpty()) return wanNamed.distinct()

        val ether1 = ifaces.firstOrNull { it["name"] == "ether1" && it["disabled"] != "true" }?.get("name")
        return listOfNotNull(ether1)
    }

    private fun detectPreferredTimezone(): String {
        val ipApiTz = runCatching {
            val conn = URL("http://ip-api.com/json/?fields=timezone").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 1200
                conn.readTimeout = 1500
                conn.requestMethod = "GET"
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    JSONObject(body).optString("timezone", "").takeIf {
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
