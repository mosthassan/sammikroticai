package com.example.data.network

import java.net.InetAddress

enum class RouterOsMajorVersion(val labelAr: String) {
    V6("RouterOS v6"),
    V7("RouterOS v7"),
    UNKNOWN("RouterOS");

    companion object {
        fun parse(rawVersion: String?): RouterOsMajorVersion {
            val clean = rawVersion.orEmpty().trim()
            val match = Regex("""(?:^|\bv|v\s*)(\d+)(?:\.\d+)?""", RegexOption.IGNORE_CASE).find(clean)
            val major = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            return when (major) {
                6 -> V6
                7 -> V7
                else -> UNKNOWN
            }
        }
    }
}

enum class AuditSeverity {
    HEALTHY,
    WARNING,
    CRITICAL
}

data class AuditMetricItem(
    val id: String,
    val title: String,
    val summary: String,
    val detail: String,
    val severity: AuditSeverity,
    val isFixable: Boolean = false
)

data class RogueIpFinding(
    val ipAddress: String,
    val macAddress: String,
    val interfaceName: String,
    val source: String,
    val reason: String
)

data class RouterInterfaceOption(
    val name: String,
    val type: String,
    val running: Boolean,
    val macAddress: String = ""
)

data class RouterHealthAuditReport(
    val routerHost: String,
    val boardName: String,
    val routerOsVersionRaw: String,
    val majorVersion: RouterOsMajorVersion,
    val cpuLoadPercent: Int,
    val ramUsedPercent: Int,
    val ramUsedMb: Float,
    val ramTotalMb: Float,
    val uptime: String,
    val totalHotspotUsers: Int,
    val activeHotspotUsers: Int,
    val exhaustedHotspotUsersCount: Int,
    val exhaustedUserIds: List<String>,
    val ntpEnabled: Boolean,
    val ntpStatus: String,
    val routerClockDate: String,
    val routerClockTime: String,
    val routerTimeZone: String,
    val isClockInvalid1970: Boolean,
    val insecureEnabledServices: List<String>,
    val rogueDhcpServers: List<RogueIpFinding>,
    val foreignSubnetIps: List<RogueIpFinding>,
    val localSubnets: List<String>,
    val auditedAtMillis: Long = System.currentTimeMillis()
) {
    val hasAutoFixableIssues: Boolean
        get() = exhaustedHotspotUsersCount > 0 ||
            isClockInvalid1970 ||
            !ntpEnabled ||
            insecureEnabledServices.isNotEmpty()

    val overallSeverity: AuditSeverity
        get() = when {
            cpuLoadPercent >= 85 || ramUsedPercent >= 90 || isClockInvalid1970 ||
                insecureEnabledServices.isNotEmpty() || rogueDhcpServers.isNotEmpty() -> AuditSeverity.CRITICAL
            exhaustedHotspotUsersCount > 0 || !ntpEnabled || foreignSubnetIps.isNotEmpty() ||
                cpuLoadPercent >= 65 -> AuditSeverity.WARNING
            else -> AuditSeverity.HEALTHY
        }

    fun toMetricItems(): List<AuditMetricItem> {
        val resourceSeverity = when {
            cpuLoadPercent >= 85 || ramUsedPercent >= 90 -> AuditSeverity.CRITICAL
            cpuLoadPercent >= 65 || ramUsedPercent >= 75 -> AuditSeverity.WARNING
            else -> AuditSeverity.HEALTHY
        }
        val staleSeverity = when {
            exhaustedHotspotUsersCount >= 100 -> AuditSeverity.CRITICAL
            exhaustedHotspotUsersCount > 0 -> AuditSeverity.WARNING
            else -> AuditSeverity.HEALTHY
        }
        val timeSeverity = when {
            isClockInvalid1970 -> AuditSeverity.CRITICAL
            !ntpEnabled -> AuditSeverity.WARNING
            else -> AuditSeverity.HEALTHY
        }
        val serviceSeverity = if (insecureEnabledServices.isEmpty()) AuditSeverity.HEALTHY else AuditSeverity.CRITICAL

        return listOf(
            AuditMetricItem(
                id = "cpu_ram",
                title = "المعالج والذاكرة والتشغيل",
                summary = "CPU $cpuLoadPercent% • RAM $ramUsedPercent%",
                detail = "مدة التشغيل: $uptime • ${ramUsedMb.toInt()} / ${ramTotalMb.toInt()} MB",
                severity = resourceSeverity
            ),
            AuditMetricItem(
                id = "stale_cards",
                title = "الكروت المنتهية العالقة",
                summary = if (exhaustedHotspotUsersCount == 0) "القاعدة نظيفة (0 كرت عالق)" else "$exhaustedHotspotUsersCount كرت منتهي عالق",
                detail = "إجمالي الكروت: $totalHotspotUsers • المتصلون الآن: $activeHotspotUsers",
                severity = staleSeverity,
                isFixable = exhaustedHotspotUsersCount > 0
            ),
            AuditMetricItem(
                id = "ntp_clock",
                title = "مزامنة الوقت والساعة (NTP)",
                summary = when {
                    isClockInvalid1970 -> "الساعة متوقفة عند 1970!"
                    ntpEnabled -> "NTP مفعّل ($routerTimeZone)"
                    else -> "مزامنة NTP معطلة"
                },
                detail = "تاريخ الراوتر: $routerClockDate $routerClockTime • الحالة: ${ntpStatus.ifBlank { if (ntpEnabled) "مفعل" else "متوقف" }}",
                severity = timeSeverity,
                isFixable = isClockInvalid1970 || !ntpEnabled
            ),
            AuditMetricItem(
                id = "service_ports",
                title = "أمان منافذ الخدمات",
                summary = if (insecureEnabledServices.isEmpty()) {
                    "جميع المنافذ غير الآمنة مغلقة"
                } else {
                    "منافذ مفتوحة: ${insecureEnabledServices.joinToString(", ")}"
                },
                detail = if (insecureEnabledServices.isEmpty()) {
                    "منافذ Telnet و FTP و WWW معطلة بأمان."
                } else {
                    "يوصى بتعطيل المنافذ غير المشفرة فوراً لحماية الراوتر."
                },
                severity = serviceSeverity,
                isFixable = insecureEnabledServices.isNotEmpty()
            )
        )
    }
}

enum class SmartEngineerToolType(
    val titleAr: String,
    val subtitleEn: String,
    val problemDescAr: String,
    val actionSummaryAr: String,
    val tag: String,
    val requiresWizard: Boolean = false
) {
    ANTI_BUFFERBLOAT(
        titleAr = "قاهر ارتفاع البنق والألعاب",
        subtitleEn = "Anti-Bufferbloat FQ_CODEL",
        problemDescAr = "عند التحميل الكثيف يرتفع البنق وتتقطع المكالمات والألعاب بسبب امتلاء طوابير التوجيه.",
        actionSummaryAr = "تفعيل طابور FQ_CODEL (أو SFQ على v6) لتوزيع الحزم بإنصاف وتثبيت البنق.",
        tag = "tool_anti_bufferbloat"
    ),
    DATABASE_CLEANER(
        titleAr = "تنظيف وتسريع قاعدة بيانات الراوتر",
        subtitleEn = "Database Bloat Cleaner",
        problemDescAr = "تراكم الكروت المنتهية وملفات تعريف الارتباط (Cookies) يبطئ الراوتر ويهدر الذاكرة.",
        actionSummaryAr = "حذف الكروت المستنفدة بالكامل والكوكيز والهوست الخامل دون فصل أي متصل نشط.",
        tag = "tool_database_cleaner"
    ),
    ROGUE_DHCP_RADAR(
        titleAr = "رادار كشف الآيبيهات الغريبة",
        subtitleEn = "Rogue DHCP & Subnet Radar",
        problemDescAr = "توصيل راوتر مقلوب بمنفذ LAN يوزع DHCP خاطئ أو وجود أجهزة بآيبيهات خارج النطاق.",
        actionSummaryAr = "تفعيل تنبيه DHCP Alert على منافذ الشبكة ورصد كل عنوان غريب خارج نطاق السابنت.",
        tag = "tool_rogue_dhcp_radar"
    ),
    FASTTRACK_DNS_TURBO(
        titleAr = "تيربو التصفح وحماية المعالج",
        subtitleEn = "FastTrack & DNS Turbo",
        problemDescAr = "ضغط حزم الفايروول واستغلال منفذ DNS من الخارج يرفع حرارة وحمل المعالج.",
        actionSummaryAr = "تفعيل FastTrack + توسيع ذاكرة DNS وإغلاق استعلامات DNS القادمة من الـ WAN.",
        tag = "tool_fasttrack_dns_turbo"
    ),
    STEALTH_PORT_GUARD(
        titleAr = "الحارس الصامت ضد الاختراق",
        subtitleEn = "Stealth Port Guard & PSD",
        problemDescAr = "محاولات الفحص والتخمين على Telnet و FTP و WWW تعرض الراوتر للاختراق.",
        actionSummaryAr = "إغلاق المنافذ الضعيفة وتفعيل مصيدة Port Scan Detection وحظر المهاجمين.",
        tag = "tool_stealth_port_guard"
    ),
    NTP_AUTO_SYNC(
        titleAr = "ضبط الوقت السحابي التلقائي",
        subtitleEn = "NTP Auto-Sync & Timezone",
        problemDescAr = "إعادة تشغيل الراوتر دون بطارية تعيد التاريخ إلى 1970 وتتعطل صلاحيات الكروت والسجلات.",
        actionSummaryAr = "ضبط المنطقة الزمنية تلقائياً وتفعيل خوادم NTP المتوافقة مع RouterOS v6/v7.",
        tag = "tool_ntp_auto_sync"
    ),
    MULTI_WAN_PCC(
        titleAr = "معالج الموازنة بين الخطوط",
        subtitleEn = "Multi-WAN PCC & Failover",
        problemDescAr = "إعداد دمج خطين (PCC) والتحويل التلقائي عند الانقطاع معقد يدوياً وعرضة للأخطاء.",
        actionSummaryAr = "اختيار WAN1 و WAN2 وتوليد قواعد Mangle PCC و NAT والمسارات بفحص Ping.",
        tag = "tool_multi_wan_pcc",
        requiresWizard = true
    )
}

data class SmartEngineerExecutionLogEntry(
    val id: String,
    val timestampMillis: Long = System.currentTimeMillis(),
    val toolTitle: String,
    val commandText: String,
    val success: Boolean,
    val messageAr: String
)

data class MultiWanPccSetupResult(
    val wan1: String,
    val wan2: String,
    val wan1Gateway: String,
    val wan2Gateway: String,
    val logs: List<SmartEngineerExecutionLogEntry>
)

data class SmartEngineerExecutionResult(
    val tool: SmartEngineerToolType,
    val success: Boolean,
    val summaryAr: String,
    val logs: List<SmartEngineerExecutionLogEntry>,
    val updatedAudit: RouterHealthAuditReport? = null
)

object SmartEngineerLogic {
    fun isExhaustedHotspotUser(
        record: Map<String, String>,
        activeUsernames: Set<String>
    ): Boolean {
        val id = record[".id"].orEmpty().trim()
        val name = record["name"].orEmpty().trim()
        if (id.isEmpty() || name.isEmpty() || name == "default-trial") return false
        if (name in activeUsernames) return false

        val bytesOut = record["bytes-out"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val bytesIn = record["bytes-in"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val limitBytesOut = record["limit-bytes-out"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val limitBytesTotal = record["limit-bytes-total"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val uptimeSec = parseRouterOsDurationSeconds(record["uptime"])
        val limitUptimeSec = parseRouterOsDurationSeconds(record["limit-uptime"])
        val disabled = record["disabled"] == "true"
        val comment = record["comment"].orEmpty()

        val usedTotal = if (Long.MAX_VALUE - bytesIn < bytesOut) Long.MAX_VALUE else bytesIn + bytesOut
        val outExhausted = limitBytesOut > 0L && bytesOut >= limitBytesOut
        val totalExhausted = limitBytesTotal > 0L && usedTotal >= limitBytesTotal
        val uptimeExhausted = limitUptimeSec > 0L && uptimeSec >= limitUptimeSec
        val markedExpired = comment.contains("expired", ignoreCase = true) ||
            comment.contains("منتهي", ignoreCase = true)

        return outExhausted || totalExhausted || uptimeExhausted || disabled || markedExpired
    }

    fun parseRouterOsDurationSeconds(duration: String?): Long {
        if (duration.isNullOrBlank()) return 0L
        var total = 0L
        val regex = Regex("""(\d+)([wdhms])""", RegexOption.IGNORE_CASE)
        for (match in regex.findAll(duration)) {
            val value = match.groupValues[1].toLongOrNull() ?: 0L
            when (match.groupValues[2].lowercase()) {
                "w" -> total += value * 7L * 24L * 3600L
                "d" -> total += value * 24L * 3600L
                "h" -> total += value * 3600L
                "m" -> total += value * 60L
                "s" -> total += value
            }
        }
        return total
    }

    fun detectInvalid1970Clock(clockDate: String): Boolean {
        val clean = clockDate.trim()
        if (clean.isBlank()) return false
        return clean.contains("1970")
    }

    fun parseIpv4ToLong(ip: String): Long? {
        val clean = ip.trim().substringBefore('/')
        val parts = clean.split('.')
        if (parts.size != 4) return null
        var acc = 0L
        for (part in parts) {
            val octet = part.toLongOrNull() ?: return null
            if (octet !in 0L..255L) return null
            acc = (acc shl 8) or octet
        }
        return acc
    }

    fun parseIpv4Cidr(cidr: String): Pair<Long, Long>? {
        val clean = cidr.trim()
        val slashIdx = clean.indexOf('/')
        if (slashIdx <= 0) return null
        val ipLong = parseIpv4ToLong(clean.substring(0, slashIdx)) ?: return null
        val prefix = clean.substring(slashIdx + 1).toIntOrNull() ?: return null
        if (prefix !in 0..32) return null
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        return (ipLong and mask) to mask
    }

    fun isIpInAnySubnet(ip: String, localCidrs: List<String>): Boolean {
        val ipLong = parseIpv4ToLong(ip) ?: return true
        if (localCidrs.isEmpty()) return true
        for (cidr in localCidrs) {
            val parsed = parseIpv4Cidr(cidr) ?: continue
            val (network, mask) = parsed
            if ((ipLong and mask) == network) return true
        }
        return false
    }

    fun isIgnorableSystemIpv4(ip: String): Boolean {
        val ipLong = parseIpv4ToLong(ip) ?: return true
        if (ipLong == 0L || ipLong == 0xFFFFFFFFL) return true
        // Multicast 224.0.0.0/4
        val firstOctet = (ipLong ushr 24) and 0xFFL
        if (firstOctet in 224L..239L) return true
        return false
    }

    fun selectRecommendedDnsCacheKib(totalMemoryBytes: Long): Int {
        val totalMb = totalMemoryBytes / (1024L * 1024L)
        return when {
            totalMb in 1L..64L -> 4096
            totalMb in 65L..128L -> 8192
            else -> 16384
        }
    }

    fun buildAntiBufferbloatQueueTypeCommand(majorVersion: RouterOsMajorVersion): List<String> {
        return if (majorVersion == RouterOsMajorVersion.V6) {
            listOf(
                "/queue/type/add",
                "=name=SamSmartEng-sfq",
                "=kind=sfq",
                "=sfq-perturb=5"
            )
        } else {
            listOf(
                "/queue/type/add",
                "=name=SamSmartEng-fq-codel",
                "=kind=fq-codel",
                "=fq-codel-ecn=yes",
                "=fq-codel-interval=100ms",
                "=fq-codel-quantum=1514",
                "=fq-codel-target=5ms"
            )
        }
    }

    fun buildNtpClientSetCommand(
        majorVersion: RouterOsMajorVersion,
        resolvedIpv4Servers: List<String>
    ): List<String> {
        return if (majorVersion == RouterOsMajorVersion.V6) {
            val primary = resolvedIpv4Servers.getOrNull(0)?.takeIf { parseIpv4ToLong(it) != null }
                ?: "216.239.35.0"
            val secondary = resolvedIpv4Servers.getOrNull(1)?.takeIf { parseIpv4ToLong(it) != null }
                ?: "162.159.200.1"
            listOf(
                "/system/ntp/client/set",
                "=enabled=yes",
                "=mode=unicast",
                "=primary-ntp=$primary",
                "=secondary-ntp=$secondary"
            )
        } else {
            listOf(
                "/system/ntp/client/set",
                "=enabled=yes",
                "=servers=pool.ntp.org,time.google.com"
            )
        }
    }

    fun resolveNtpServerIpsSafe(hostnames: List<String> = listOf("pool.ntp.org", "time.google.com")): List<String> {
        val resolved = mutableListOf<String>()
        for (host in hostnames) {
            runCatching {
                val addr = InetAddress.getAllByName(host)
                    .firstOrNull { it is java.net.Inet4Address }
                    ?.hostAddress
                if (!addr.isNullOrBlank()) resolved.add(addr)
            }
        }
        if (resolved.isEmpty()) {
            resolved.add("216.239.35.0")
            resolved.add("162.159.200.1")
        }
        return resolved
    }

    fun sanitizeAsciiIdentifier(raw: String, fallback: String = "iface"): String {
        val cleaned = raw.trim().filter { it.code in 0x20..0x7E }
        return cleaned.ifBlank { fallback }
    }

    fun buildMultiWanCommands(
        majorVersion: RouterOsMajorVersion,
        wan1: String,
        wan2: String,
        gateway1: String,
        gateway2: String
    ): List<List<String>> {
        val safeWan1 = sanitizeAsciiIdentifier(wan1, "WAN1")
        val safeWan2 = sanitizeAsciiIdentifier(wan2, "WAN2")
        val safeGw1 = sanitizeAsciiIdentifier(gateway1, safeWan1)
        val safeGw2 = sanitizeAsciiIdentifier(gateway2, safeWan2)
        val routeMarkField = if (majorVersion == RouterOsMajorVersion.V6) "=routing-mark=" else "=routing-table="

        val commands = mutableListOf<List<String>>()
        if (majorVersion != RouterOsMajorVersion.V6) {
            commands.add(listOf("/routing/table/add", "=name=to_WAN1", "=fib="))
            commands.add(listOf("/routing/table/add", "=name=to_WAN2", "=fib="))
        }

        // Accept traffic destined to connected WAN networks cleanly before PCC
        commands.add(
            listOf(
                "/ip/firewall/mangle/add",
                "=chain=prerouting",
                "=dst-address-type=local",
                "=action=accept",
                "=comment=SamSmartEng-PCC-AcceptLocal"
            )
        )
        // Mark incoming connections to reply via same WAN
        commands.add(
            listOf(
                "/ip/firewall/mangle/add",
                "=chain=prerouting",
                "=in-interface=$safeWan1",
                "=connection-mark=no-mark",
                "=action=mark-connection",
                "=new-connection-mark=WAN1_conn",
                "=passthrough=yes",
                "=comment=SamSmartEng-PCC-In1"
            )
        )
        commands.add(
            listOf(
                "/ip/firewall/mangle/add",
                "=chain=prerouting",
                "=in-interface=$safeWan2",
                "=connection-mark=no-mark",
                "=action=mark-connection",
                "=new-connection-mark=WAN2_conn",
                "=passthrough=yes",
                "=comment=SamSmartEng-PCC-In2"
            )
        )
        // PCC 2/0 and 2/1 classifiers for outbound traffic
        commands.add(
            listOf(
                "/ip/firewall/mangle/add",
                "=chain=prerouting",
                "=connection-mark=no-mark",
                "=dst-address-type=!local",
                "=per-connection-classifier=both-addresses-and-ports:2/0",
                "=action=mark-connection",
                "=new-connection-mark=WAN1_conn",
                "=passthrough=yes",
                "=comment=SamSmartEng-PCC-Class1"
            )
        )
        commands.add(
            listOf(
                "/ip/firewall/mangle/add",
                "=chain=prerouting",
                "=connection-mark=no-mark",
                "=dst-address-type=!local",
                "=per-connection-classifier=both-addresses-and-ports:2/1",
                "=action=mark-connection",
                "=new-connection-mark=WAN2_conn",
                "=passthrough=yes",
                "=comment=SamSmartEng-PCC-Class2"
            )
        )
        // Routing mark rules
        commands.add(
            listOf(
                "/ip/firewall/mangle/add",
                "=chain=prerouting",
                "=connection-mark=WAN1_conn",
                "=action=mark-routing",
                "=new-routing-mark=to_WAN1",
                "=passthrough=yes",
                "=comment=SamSmartEng-PCC-Route1"
            )
        )
        commands.add(
            listOf(
                "/ip/firewall/mangle/add",
                "=chain=prerouting",
                "=connection-mark=WAN2_conn",
                "=action=mark-routing",
                "=new-routing-mark=to_WAN2",
                "=passthrough=yes",
                "=comment=SamSmartEng-PCC-Route2"
            )
        )
        // Output chain routing marks
        commands.add(
            listOf(
                "/ip/firewall/mangle/add",
                "=chain=output",
                "=connection-mark=WAN1_conn",
                "=action=mark-routing",
                "=new-routing-mark=to_WAN1",
                "=passthrough=yes",
                "=comment=SamSmartEng-PCC-Out1"
            )
        )
        commands.add(
            listOf(
                "/ip/firewall/mangle/add",
                "=chain=output",
                "=connection-mark=WAN2_conn",
                "=action=mark-routing",
                "=new-routing-mark=to_WAN2",
                "=passthrough=yes",
                "=comment=SamSmartEng-PCC-Out2"
            )
        )
        // NAT masquerade
        commands.add(
            listOf(
                "/ip/firewall/nat/add",
                "=chain=srcnat",
                "=out-interface=$safeWan1",
                "=action=masquerade",
                "=comment=SamSmartEng-NAT-WAN1"
            )
        )
        commands.add(
            listOf(
                "/ip/firewall/nat/add",
                "=chain=srcnat",
                "=out-interface=$safeWan2",
                "=action=masquerade",
                "=comment=SamSmartEng-NAT-WAN2"
            )
        )
        // Routes with Failover (check-gateway=ping)
        commands.add(
            listOf(
                "/ip/route/add",
                "=dst-address=0.0.0.0/0",
                "=gateway=$safeGw1",
                "=distance=1",
                "=check-gateway=ping",
                "${routeMarkField}to_WAN1",
                "=comment=SamSmartEng-Route-WAN1-Primary"
            )
        )
        commands.add(
            listOf(
                "/ip/route/add",
                "=dst-address=0.0.0.0/0",
                "=gateway=$safeGw2",
                "=distance=2",
                "=check-gateway=ping",
                "${routeMarkField}to_WAN1",
                "=comment=SamSmartEng-Route-WAN1-Backup"
            )
        )
        commands.add(
            listOf(
                "/ip/route/add",
                "=dst-address=0.0.0.0/0",
                "=gateway=$safeGw2",
                "=distance=1",
                "=check-gateway=ping",
                "${routeMarkField}to_WAN2",
                "=comment=SamSmartEng-Route-WAN2-Primary"
            )
        )
        commands.add(
            listOf(
                "/ip/route/add",
                "=dst-address=0.0.0.0/0",
                "=gateway=$safeGw1",
                "=distance=2",
                "=check-gateway=ping",
                "${routeMarkField}to_WAN2",
                "=comment=SamSmartEng-Route-WAN2-Backup"
            )
        )
        commands.add(
            listOf(
                "/ip/route/add",
                "=dst-address=0.0.0.0/0",
                "=gateway=$safeGw1",
                "=distance=1",
                "=check-gateway=ping",
                "=comment=SamSmartEng-Main-WAN1"
            )
        )
        commands.add(
            listOf(
                "/ip/route/add",
                "=dst-address=0.0.0.0/0",
                "=gateway=$safeGw2",
                "=distance=2",
                "=check-gateway=ping",
                "=comment=SamSmartEng-Main-WAN2"
            )
        )
        return commands
    }
}
