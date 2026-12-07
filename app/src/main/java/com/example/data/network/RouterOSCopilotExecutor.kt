package com.example.data.network

import com.example.domain.ai.CopilotActionType
import com.example.domain.ai.CopilotCommandPlan
import com.example.domain.network.VlanTelemetryService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.net.SocketException
import java.util.Locale

data class CopilotExecutionReport(
    val routerLabel: String,
    val summaryArabic: String,
    val detailsMarkdown: String
)

object RouterOSCopilotExecutor {

    suspend fun execute(
        profile: RouterConnectionProfile,
        plan: CopilotCommandPlan
    ): Result<CopilotExecutionReport> = withContext(Dispatchers.IO) {
        runCatching {
            val host = profile.host.trim()
            require(host.isNotBlank()) {
                "عنوان الراوتر غير مضبوط في الملف النشط. يرجى ضبط اتصال الراوتر من بوابة الراوترات أولاً."
            }

            val client = MikrotikApiClient(
                host = host,
                apiPort = profile.apiPort.takeIf { it > 0 } ?: 8728,
                httpPort = profile.webPort.takeIf { it > 0 } ?: 80,
                username = profile.username.ifBlank { "admin" },
                password = profile.password
            )

            val routerLabel = if (profile.name.isNotBlank() && profile.name != host) {
                "${profile.name} ($host)"
            } else {
                host
            }

            when (plan.actionType) {
                CopilotActionType.DISABLE_HOTSPOT_USER -> executeDisableUser(client, routerLabel, plan)
                CopilotActionType.ENABLE_HOTSPOT_USER -> executeEnableUser(client, routerLabel, plan)
                CopilotActionType.CHECK_HOTSPOT_USER_BALANCE -> executeCheckUserBalance(client, routerLabel, plan)
                CopilotActionType.ADD_WALLED_GARDEN -> executeAddWalledGarden(client, routerLabel, plan)
                CopilotActionType.REMOVE_WALLED_GARDEN -> executeRemoveWalledGarden(client, routerLabel, plan)
                CopilotActionType.LIST_WALLED_GARDEN -> executeListWalledGarden(client, routerLabel)
                CopilotActionType.TOP_BANDWIDTH_CONSUMERS -> executeTopConsumers(client, routerLabel, plan.topCount)
                CopilotActionType.SYSTEM_RESOURCE_HEALTH -> executeSystemHealth(client, routerLabel)
                CopilotActionType.LIST_ACTIVE_USERS_SUMMARY -> executeActiveUsersSummary(client, routerLabel)
                CopilotActionType.LOOKUP_MAC_OWNER -> executeLookupMac(client, routerLabel, plan)
                CopilotActionType.BLOCK_MAC_ADDRESS -> executeBlockMac(client, routerLabel, plan)
                CopilotActionType.UNBLOCK_MAC_ADDRESS -> executeUnblockMac(client, routerLabel, plan)
                CopilotActionType.REBOOT_ROUTER -> executeRebootRouter(client, routerLabel)
                CopilotActionType.ROUTER_FULL_AUDIT -> executeFullRouterAudit(client, routerLabel)
                CopilotActionType.VLAN_STATUS_OVERVIEW -> executeVlanOverview(profile, routerLabel, plan.vlanFilter)
            }
        }
    }

    private fun findUserManagerRecords(
        client: MikrotikApiClient,
        input: java.io.InputStream,
        output: java.io.OutputStream,
        code: String
    ): Pair<UserManagerVersion, List<Map<String, String>>>? {
        val v7 = runCatching {
            client.runApiCommand(input, output, listOf("/user-manager/user/print", "?=name=$code"))
        }.getOrNull().orEmpty()
        if (v7.isNotEmpty()) return UserManagerVersion.V7 to v7

        val v6 = runCatching {
            client.runApiCommand(input, output, listOf("/tool/user-manager/user/print", "?=username=$code"))
        }.getOrNull().orEmpty()
        if (v6.isNotEmpty()) return UserManagerVersion.V6 to v6

        return null
    }

    private fun executeDisableUser(
        client: MikrotikApiClient,
        routerLabel: String,
        plan: CopilotCommandPlan
    ): CopilotExecutionReport {
        val code = plan.voucherCode?.trim().orEmpty()
        require(code.isNotBlank()) { "رمز الكرت غير محدد." }

        val (targetSystemLabel, disabledCount, kickedCount) = client.withAuthenticatedApiSocket { input, output ->
            val users = client.runApiCommand(
                input,
                output,
                listOf("/ip/hotspot/user/print", "?=name=$code")
            )
            var systemLabel = "الهوتسبوت"
            var disabled = 0
            if (users.isNotEmpty()) {
                for (u in users) {
                    val id = u[".id"].orEmpty()
                    if (id.isNotBlank()) {
                        client.runApiCommand(input, output, listOf("/ip/hotspot/user/disable", "=.id=$id"))
                        disabled++
                    }
                }
            } else {
                val umMatch = findUserManagerRecords(client, input, output, code)
                    ?: throw IllegalStateException("لم يتم العثور على الكرت `$code` في الهوتسبوت أو اليوزرمانجر.")
                val (umVer, umUsers) = umMatch
                systemLabel = if (umVer == UserManagerVersion.V7) "اليوزرمانجر v7" else "اليوزرمانجر v6"
                val disablePath = if (umVer == UserManagerVersion.V7) {
                    "/user-manager/user/disable"
                } else {
                    "/tool/user-manager/user/disable"
                }
                for (u in umUsers) {
                    val id = u[".id"].orEmpty()
                    if (id.isNotBlank()) {
                        client.runApiCommand(input, output, listOf(disablePath, "=.id=$id"))
                        disabled++
                    }
                }
            }
            val activeSessions = runCatching {
                client.runApiCommand(
                    input,
                    output,
                    listOf("/ip/hotspot/active/print", "?=user=$code")
                )
            }.getOrDefault(emptyList())
            var kicked = 0
            for (session in activeSessions) {
                val activeId = session[".id"].orEmpty()
                if (activeId.isNotBlank()) {
                    client.runApiCommand(input, output, listOf("/ip/hotspot/active/remove", "=.id=$activeId"))
                    kicked++
                }
            }
            Triple(systemLabel, disabled, kicked)
        }

        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = "تم إيقاف الكرت $code ($targetSystemLabel) وفصل جلساته بنجاح.",
            detailsMarkdown = """
                * **الكرت:** `$code`
                * **النظام:** $targetSystemLabel
                * **حالة الحساب:** معطل (`disabled=yes`) — تم تحديث $disabledCount سجل
                * **الجلسات المفصولة:** $kickedCount جلسة نشطة
            """.trimIndent()
        )
    }

    private fun executeEnableUser(
        client: MikrotikApiClient,
        routerLabel: String,
        plan: CopilotCommandPlan
    ): CopilotExecutionReport {
        val code = plan.voucherCode?.trim().orEmpty()
        require(code.isNotBlank()) { "رمز الكرت غير محدد." }

        val (targetSystemLabel, enabledCount) = client.withAuthenticatedApiSocket { input, output ->
            val users = client.runApiCommand(
                input,
                output,
                listOf("/ip/hotspot/user/print", "?=name=$code")
            )
            if (users.isNotEmpty()) {
                var enabled = 0
                for (u in users) {
                    val id = u[".id"].orEmpty()
                    if (id.isNotBlank()) {
                        client.runApiCommand(input, output, listOf("/ip/hotspot/user/enable", "=.id=$id"))
                        enabled++
                    }
                }
                "الهوتسبوت" to enabled
            } else {
                val umMatch = findUserManagerRecords(client, input, output, code)
                    ?: throw IllegalStateException("لم يتم العثور على الكرت `$code` في الهوتسبوت أو اليوزرمانجر.")
                val (umVer, umUsers) = umMatch
                val enablePath = if (umVer == UserManagerVersion.V7) {
                    "/user-manager/user/enable"
                } else {
                    "/tool/user-manager/user/enable"
                }
                var enabled = 0
                for (u in umUsers) {
                    val id = u[".id"].orEmpty()
                    if (id.isNotBlank()) {
                        client.runApiCommand(input, output, listOf(enablePath, "=.id=$id"))
                        enabled++
                    }
                }
                val label = if (umVer == UserManagerVersion.V7) "اليوزرمانجر v7" else "اليوزرمانجر v6"
                label to enabled
            }
        }

        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = "تم تفعيل الكرت $code ($targetSystemLabel) بنجاح.",
            detailsMarkdown = """
                * **الكرت:** `$code`
                * **النظام:** $targetSystemLabel
                * **حالة الحساب:** مفعل ونشط (`disabled=no`) — تم تحديث $enabledCount سجل
            """.trimIndent()
        )
    }

    private fun executeCheckUserBalance(
        client: MikrotikApiClient,
        routerLabel: String,
        plan: CopilotCommandPlan
    ): CopilotExecutionReport {
        val code = plan.voucherCode?.trim().orEmpty()
        require(code.isNotBlank()) { "رمز الكرت غير محدد." }

        return client.withAuthenticatedApiSocket { input, output ->
            val users = client.runApiCommand(
                input,
                output,
                listOf("/ip/hotspot/user/print", "?=name=$code")
            )
            val activeSessions = runCatching {
                client.runApiCommand(
                    input,
                    output,
                    listOf("/ip/hotspot/active/print", "?=user=$code")
                )
            }.getOrDefault(emptyList())
            val activeSession = activeSessions.firstOrNull()

            val userRecord = users.firstOrNull()
            if (userRecord == null) {
                val umMatch = findUserManagerRecords(client, input, output, code)
                    ?: throw IllegalStateException("لم يتم العثور على الكرت `$code` في الراوتر (الهوتسبوت أو اليوزرمانجر).")
                val (umVer, umUsers) = umMatch
                val activeUsernames = activeSessions.mapNotNull { it["user"] }.toSet()
                val parsed = if (umVer == UserManagerVersion.V7) {
                    val profiles = runCatching {
                        client.runApiCommand(input, output, listOf("/user-manager/user-profile/print", "?=user=$code"))
                    }.getOrDefault(emptyList())
                    val sessions = runCatching {
                        client.runApiCommand(input, output, listOf("/user-manager/session/print", "?=user=$code"))
                    }.getOrDefault(emptyList())
                    UserManagerRouterOsProtocol.parseV7Users(umUsers, profiles, sessions, activeUsernames).first()
                } else {
                    val sessions = runCatching {
                        client.runApiCommand(input, output, listOf("/tool/user-manager/session/print", "?=user=$code"))
                    }.getOrDefault(emptyList())
                    UserManagerRouterOsProtocol.parseV6Users(umUsers, sessions, activeUsernames).first()
                }
                val sysLabel = if (umVer == UserManagerVersion.V7) "اليوزرمانجر v7" else "اليوزرمانجر v6"
                val umStateText = when {
                    parsed.disabled -> "موقوف / معطل"
                    activeSession != null -> "متصل الآن (${activeSession["address"].orEmpty()})"
                    parsed.profileState.isNotBlank() -> "${parsed.status.labelArabic} (${parsed.profileState})"
                    else -> parsed.status.labelArabic
                }
                val activeLine = if (activeSession != null) {
                    val aIn = activeSession["bytes-in"]?.toLongOrNull() ?: 0L
                    val aOut = activeSession["bytes-out"]?.toLongOrNull() ?: 0L
                    "\n* **الجلسة الحالية:** IP `${activeSession["address"].orEmpty()}` • MAC `${activeSession["mac-address"].orEmpty()}` • استهلاك الجلسة `${formatBytes(aIn + aOut)}`"
                } else ""

                return@withAuthenticatedApiSocket CopilotExecutionReport(
                    routerLabel = routerLabel,
                    summaryArabic = "تفاصيل رصيد وحالة الكرت $code ($sysLabel)",
                    detailsMarkdown = """
                        * **الكرت:** `$code`
                        * **النظام:** $sysLabel
                        * **الحالة:** $umStateText
                        * **الباقة (Profile):** `${parsed.profile}`
                        * **إجمالي الاستهلاك المسجل:** ${formatBytes(parsed.totalBytesUsed)} (تنزيل ${formatBytes(parsed.bytesOut)} / رفع ${formatBytes(parsed.bytesIn)})
                        * **مدة الاستخدام:** ${parsed.uptimeSeconds}s$activeLine
                    """.trimIndent()
                )
            }

            val isDisabled = userRecord["disabled"] == "true"
            val profile = userRecord["profile"].orEmpty().ifBlank { "default" }
            val userUptime = userRecord["uptime"].orEmpty().ifBlank { "0s" }
            val limitUptime = userRecord["limit-uptime"].orEmpty()
            val bytesIn = userRecord["bytes-in"]?.toLongOrNull() ?: 0L
            val bytesOut = userRecord["bytes-out"]?.toLongOrNull() ?: 0L
            val activeIn = activeSession?.get("bytes-in")?.toLongOrNull() ?: 0L
            val activeOut = activeSession?.get("bytes-out")?.toLongOrNull() ?: 0L
            val totalUsedBytes = bytesIn + bytesOut
            val limitBytesTotal = userRecord["limit-bytes-total"]?.toLongOrNull() ?: 0L

            val stateText = when {
                isDisabled -> "موقوف / معطل"
                activeSession != null -> "متصل الآن (${activeSession["address"].orEmpty()})"
                else -> "مفعّل (غير متصل حالياً)"
            }

            val quotaRemainingText = if (limitBytesTotal > 0L) {
                val rem = (limitBytesTotal - totalUsedBytes).coerceAtLeast(0L)
                "${formatBytes(rem)} من أصل ${formatBytes(limitBytesTotal)}"
            } else {
                "غير محدد بسقف بيانات (مفتوح أو حسب الباقة)"
            }

            val uptimeText = if (limitUptime.isNotBlank()) {
                "$userUptime / الحد: $limitUptime"
            } else {
                userUptime
            }

            val activeLine = if (activeSession != null) {
                "\n* **الجلسة الحالية:** IP `${activeSession["address"].orEmpty()}` • MAC `${activeSession["mac-address"].orEmpty()}` • استهلاك الجلسة `${formatBytes(activeIn + activeOut)}`"
            } else ""

            CopilotExecutionReport(
                routerLabel = routerLabel,
                summaryArabic = "تفاصيل رصيد وحالة الكرت $code",
                detailsMarkdown = """
                    * **الكرت:** `$code`
                    * **الحالة:** $stateText
                    * **الباقة (Profile):** `$profile`
                    * **إجمالي الاستهلاك المسجل:** ${formatBytes(totalUsedBytes)} (تنزيل ${formatBytes(bytesOut)} / رفع ${formatBytes(bytesIn)})
                    * **الرصيد المتبقي للبيانات:** $quotaRemainingText
                    * **مدة الاستخدام:** $uptimeText$activeLine
                """.trimIndent()
            )
        }
    }

    private fun executeAddWalledGarden(
        client: MikrotikApiClient,
        routerLabel: String,
        plan: CopilotCommandPlan
    ): CopilotExecutionReport {
        val dstHost = plan.dstHostPattern?.trim().orEmpty()
        val displayDomain = plan.displayDomain ?: dstHost
        require(dstHost.isNotBlank()) { "النطاق المطلوب فتحه غير محدد." }

        val alreadyExists = client.withAuthenticatedApiSocket { input, output ->
            val existing = client.runApiCommand(input, output, listOf("/ip/hotspot/walled-garden/print"))
            val match = existing.firstOrNull { entry ->
                entry["dst-host"].equals(dstHost, ignoreCase = true) &&
                    entry["action"].equals("allow", ignoreCase = true)
            }
            if (match != null) {
                val id = match[".id"].orEmpty()
                if (match["disabled"] == "true" && id.isNotBlank()) {
                    client.runApiCommand(input, output, listOf("/ip/hotspot/walled-garden/enable", "=.id=$id"))
                    false
                } else {
                    true
                }
            } else {
                client.runApiCommand(
                    input,
                    output,
                    listOf(
                        "/ip/hotspot/walled-garden/add",
                        "=dst-host=$dstHost",
                        "=action=allow",
                        "=comment=SamCopilot"
                    )
                )
                false
            }
        }

        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = if (alreadyExists) {
                "الموقع $displayDomain مفتوح مسبقاً في القائمة المجانية."
            } else {
                "تم فتح الموقع $displayDomain مجاناً في Walled Garden."
            },
            detailsMarkdown = """
                * **النطاق المسموح (`dst-host`):** `$dstHost`
                * **الإجراء:** `allow` (يعمل بدون كرت هوتسبوت)
                * **الوسم:** `SamCopilot`
            """.trimIndent()
        )
    }

    private fun executeRemoveWalledGarden(
        client: MikrotikApiClient,
        routerLabel: String,
        plan: CopilotCommandPlan
    ): CopilotExecutionReport {
        val dstHost = plan.dstHostPattern?.trim().orEmpty()
        val displayDomain = plan.displayDomain?.trim().orEmpty().ifBlank { dstHost.trim('*') }
        val cleanTarget = displayDomain.lowercase(Locale.ROOT)
        require(cleanTarget.isNotBlank()) { "النطاق المطلوب إزالته غير محدد." }

        val removedCount = client.withAuthenticatedApiSocket { input, output ->
            val existing = client.runApiCommand(input, output, listOf("/ip/hotspot/walled-garden/print"))
            val targets = existing.filter { entry ->
                isWalledGardenHostMatch(
                    entryDstHost = entry["dst-host"].orEmpty(),
                    expectedDstHostPattern = dstHost,
                    cleanDomain = cleanTarget
                )
            }
            if (targets.isEmpty()) {
                throw IllegalStateException("لم يتم العثور على النطاق `$displayDomain` ضمن قائمة Walled Garden.")
            }
            var count = 0
            for (entry in targets) {
                val id = entry[".id"].orEmpty()
                if (id.isNotBlank()) {
                    client.runApiCommand(input, output, listOf("/ip/hotspot/walled-garden/remove", "=.id=$id"))
                    count++
                }
            }
            count
        }

        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = "تمت إزالة الموقع $displayDomain من المواقع المجانية.",
            detailsMarkdown = """
                * **النطاق المحذوف:** `$displayDomain`
                * **عدد القواعد المحذوفة:** $removedCount قاعدة من Walled Garden
            """.trimIndent()
        )
    }

    private fun executeListWalledGarden(
        client: MikrotikApiClient,
        routerLabel: String
    ): CopilotExecutionReport {
        val entries = client.withAuthenticatedApiSocket { input, output ->
            client.runApiCommand(input, output, listOf("/ip/hotspot/walled-garden/print"))
        }
        if (entries.isEmpty()) {
            return CopilotExecutionReport(
                routerLabel = routerLabel,
                summaryArabic = "قائمة Walled Garden فارغة حالياً.",
                detailsMarkdown = "لا توجد مواقع مضافة في قائمة الوصول المجاني بدون كرت."
            )
        }
        val rows = entries.take(25).joinToString("\n") { entry ->
            val host = entry["dst-host"].orEmpty().ifBlank { "*" }
            val action = entry["action"].orEmpty().ifBlank { "allow" }
            val state = if (entry["disabled"] == "true") "معطل" else "مفعل"
            "| `$host` | $action | $state |"
        }
        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = "تم جلب ${entries.size} قاعدة في قائمة المواقع المجانية.",
            detailsMarkdown = """
                | النطاق | الإجراء | الحالة |
                |---|---|---|
                $rows
            """.trimIndent()
        )
    }

    private fun executeTopConsumers(
        client: MikrotikApiClient,
        routerLabel: String,
        topCount: Int
    ): CopilotExecutionReport {
        val active = client.withAuthenticatedApiSocket { input, output ->
            client.runApiCommand(input, output, listOf("/ip/hotspot/active/print"))
        }

        if (active.isEmpty()) {
            return CopilotExecutionReport(
                routerLabel = routerLabel,
                summaryArabic = "لا يوجد متصلون نشطون في الهوتسبوت حالياً.",
                detailsMarkdown = "عدد الجلسات النشطة الآن: **0**"
            )
        }

        val sorted = active.map { row ->
            val bytesIn = row["bytes-in"]?.toLongOrNull() ?: 0L
            val bytesOut = row["bytes-out"]?.toLongOrNull() ?: 0L
            val total = bytesIn + bytesOut
            ActiveConsumerRow(
                user = row["user"].orEmpty().ifBlank { "غير معروف" },
                address = row["address"].orEmpty().ifBlank { "-" },
                mac = row["mac-address"].orEmpty().ifBlank { "-" },
                uptime = row["uptime"].orEmpty().ifBlank { "0s" },
                totalBytes = total
            )
        }.sortedByDescending { it.totalBytes }.take(topCount)

        val tableRows = sorted.mapIndexed { idx, item ->
            "| ${idx + 1} | `${item.user}` | **${formatBytes(item.totalBytes)}** | `${item.address}` | ${item.uptime} |"
        }.joinToString("\n")

        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = "أعلى ${sorted.size} متصلين استهلاكاً (من أصل ${active.size} متصل نشط):",
            detailsMarkdown = """
                | # | الكرت | الاستهلاك | IP | المدة |
                |---|---|---|---|---|
                $tableRows
            """.trimIndent()
        )
    }

    private fun executeSystemHealth(
        client: MikrotikApiClient,
        routerLabel: String
    ): CopilotExecutionReport {
        val res = client.withAuthenticatedApiSocket { input, output ->
            client.runApiCommand(input, output, listOf("/system/resource/print")).firstOrNull().orEmpty()
        }
        val board = res["board-name"].orEmpty().ifBlank { res["platform"].orEmpty().ifBlank { "MikroTik" } }
        val version = res["version"].orEmpty().ifBlank { "-" }
        val uptime = res["uptime"].orEmpty().ifBlank { "-" }
        val cpuLoad = res["cpu-load"]?.toIntOrNull() ?: 0
        val cpuCount = res["cpu-count"]?.toIntOrNull() ?: 1
        val totalMem = res["total-memory"]?.toLongOrNull() ?: 0L
        val freeMem = res["free-memory"]?.toLongOrNull() ?: 0L
        val usedMem = (totalMem - freeMem).coerceAtLeast(0L)
        val memPercent = if (totalMem > 0L) ((usedMem * 100L) / totalMem).toInt() else 0

        val statusBadge = when {
            cpuLoad >= 85 || memPercent >= 90 -> "ضغط مرتفع ⚠️"
            cpuLoad >= 60 -> "ضغط متوسط"
            else -> "حالة ممتازة ومستقرة ✅"
        }

        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = "حالة الراوتر: $statusBadge",
            detailsMarkdown = """
                * **الموديل:** $board (RouterOS `$version`)
                * **ضغط المعالج (CPU):** **$cpuLoad%** ($cpuCount أنوية)
                * **الذاكرة (RAM):** مستخدم ${formatBytes(usedMem)} من ${formatBytes(totalMem)} (**$memPercent%**)
                * **مدة التشغيل (Uptime):** `$uptime`
            """.trimIndent()
        )
    }

    private fun executeActiveUsersSummary(
        client: MikrotikApiClient,
        routerLabel: String
    ): CopilotExecutionReport {
        val active = client.withAuthenticatedApiSocket { input, output ->
            client.runApiCommand(input, output, listOf("/ip/hotspot/active/print"))
        }
        val totalBytes = active.sumOf {
            (it["bytes-in"]?.toLongOrNull() ?: 0L) + (it["bytes-out"]?.toLongOrNull() ?: 0L)
        }
        val previewList = active.take(8).joinToString("\n") { row ->
            val user = row["user"].orEmpty().ifBlank { "-" }
            val ip = row["address"].orEmpty().ifBlank { "-" }
            val bytes = (row["bytes-in"]?.toLongOrNull() ?: 0L) + (itBytesOut(row))
            "- `$user` • `$ip` • ${formatBytes(bytes)}"
        }
        val extraLine = if (active.size > 8) "\n* ... و${active.size - 8} متصلين آخرين." else ""
        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = "المتصلون النشطون حالياً: ${active.size} مشترك",
            detailsMarkdown = if (active.isEmpty()) {
                "لا توجد جلسات هوتسبوت نشطة حالياً."
            } else {
                """
                * **إجمالي المتصلين:** **${active.size}**
                * **إجمالي استهلاك الجلسات النشطة:** ${formatBytes(totalBytes)}
                
                $previewList$extraLine
                """.trimIndent()
            }
        )
    }

    private fun executeLookupMac(
        client: MikrotikApiClient,
        routerLabel: String,
        plan: CopilotCommandPlan
    ): CopilotExecutionReport {
        val mac = plan.macAddress?.trim()?.uppercase(Locale.ROOT).orEmpty()
        require(mac.isNotBlank()) { "عنوان الماك غير محدد." }

        return client.withAuthenticatedApiSocket { input, output ->
            val leases = client.runApiCommand(
                input,
                output,
                listOf("/ip/dhcp-server/lease/print", "?=mac-address=$mac")
            )
            val active = client.runApiCommand(
                input,
                output,
                listOf("/ip/hotspot/active/print", "?=mac-address=$mac")
            )
            val bindings = client.runApiCommand(
                input,
                output,
                listOf("/ip/hotspot/ip-binding/print", "?=mac-address=$mac")
            )

            val lease = leases.firstOrNull()
            val session = active.firstOrNull()
            val binding = bindings.firstOrNull()

            if (lease == null && session == null && binding == null) {
                CopilotExecutionReport(
                    routerLabel = routerLabel,
                    summaryArabic = "لم يُعثر على سجل حالي للماك $mac.",
                    detailsMarkdown = "لا يوجد عقد DHCP أو جلسة Hotspot أو IP-Binding نشطة لهذا الماك `$mac` في الوقت الحالي."
                )
            } else {
                val hostName = lease?.get("host-name").orEmpty().ifBlank { "غير معروف" }
                val comment = lease?.get("comment").orEmpty().ifBlank { binding?.get("comment").orEmpty() }
                val ip = session?.get("address") ?: lease?.get("address").orEmpty().ifBlank { "-" }
                val hotspotUser = session?.get("user").orEmpty().ifBlank { "غير متصل بهوتسبوت حالياً" }
                val bindingType = binding?.get("type").orEmpty().ifBlank { "عادي" }
                val used = if (session != null) {
                    formatBytes((session["bytes-in"]?.toLongOrNull() ?: 0L) + (session["bytes-out"]?.toLongOrNull() ?: 0L))
                } else "-"

                val commentLine = if (comment.isNotBlank()) "\n* **ملاحظة المسجل:** $comment" else ""

                CopilotExecutionReport(
                    routerLabel = routerLabel,
                    summaryArabic = "تم العثور على بيانات الماك $mac",
                    detailsMarkdown = """
                        * **عنوان MAC:** `$mac`
                        * **اسم الجهاز (Host Name):** `$hostName`
                        * **عنوان IP:** `$ip`
                        * **الكرت المتصل حالياً:** `$hotspotUser`
                        * **استهلاك الجلسة:** $used
                        * **حالة IP-Binding:** `$bindingType`$commentLine
                    """.trimIndent()
                )
            }
        }
    }

    private fun executeBlockMac(
        client: MikrotikApiClient,
        routerLabel: String,
        plan: CopilotCommandPlan
    ): CopilotExecutionReport {
        val mac = plan.macAddress?.trim()?.uppercase(Locale.ROOT).orEmpty()
        require(mac.isNotBlank()) { "عنوان الماك غير محدد." }

        val (alreadyBlocked, kicked) = client.withAuthenticatedApiSocket { input, output ->
            val existing = client.runApiCommand(
                input,
                output,
                listOf("/ip/hotspot/ip-binding/print", "?=mac-address=$mac")
            )
            val blockedEntry = existing.firstOrNull { it["type"] == "blocked" }
            val wasBlocked = if (blockedEntry != null) {
                val id = blockedEntry[".id"].orEmpty()
                if (blockedEntry["disabled"] == "true" && id.isNotBlank()) {
                    client.runApiCommand(input, output, listOf("/ip/hotspot/ip-binding/enable", "=.id=$id"))
                    false
                } else {
                    true
                }
            } else {
                client.runApiCommand(
                    input,
                    output,
                    listOf(
                        "/ip/hotspot/ip-binding/add",
                        "=mac-address=$mac",
                        "=type=blocked",
                        "=comment=SamCopilot"
                    )
                )
                false
            }

            val activeSessions = client.runApiCommand(
                input,
                output,
                listOf("/ip/hotspot/active/print", "?=mac-address=$mac")
            )
            var kickedCount = 0
            for (s in activeSessions) {
                val id = s[".id"].orEmpty()
                if (id.isNotBlank()) {
                    client.runApiCommand(input, output, listOf("/ip/hotspot/active/remove", "=.id=$id"))
                    kickedCount++
                }
            }
            wasBlocked to kickedCount
        }

        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = if (alreadyBlocked) {
                "الماك $mac محظور مسبقاً؛ تم تأكيد فصل أي جلسة نشطة."
            } else {
                "تم حظر الماك $mac وفصل اتصاله بنجاح."
            },
            detailsMarkdown = """
                * **العنوان المحظور:** `$mac`
                * **النوع:** `blocked` (IP Binding)
                * **الجلسات المفصولة فوراً:** $kicked
            """.trimIndent()
        )
    }

    private fun executeUnblockMac(
        client: MikrotikApiClient,
        routerLabel: String,
        plan: CopilotCommandPlan
    ): CopilotExecutionReport {
        val mac = plan.macAddress?.trim()?.uppercase(Locale.ROOT).orEmpty()
        require(mac.isNotBlank()) { "عنوان الماك غير محدد." }

        val removedCount = client.withAuthenticatedApiSocket { input, output ->
            val existing = client.runApiCommand(
                input,
                output,
                listOf("/ip/hotspot/ip-binding/print", "?=mac-address=$mac")
            )
            val blocked = existing.filter { it["type"] == "blocked" }.ifEmpty { existing }
            if (blocked.isEmpty()) {
                throw IllegalStateException("لا توجد قاعدة حظر مسجلة لعنوان الماك `$mac`.")
            }
            var count = 0
            for (entry in blocked) {
                val id = entry[".id"].orEmpty()
                if (id.isNotBlank()) {
                    client.runApiCommand(input, output, listOf("/ip/hotspot/ip-binding/remove", "=.id=$id"))
                    count++
                }
            }
            count
        }

        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = "تم فك الحظر عن الماك $mac بنجاح.",
            detailsMarkdown = """
                * **العنوان:** `$mac`
                * **عدد قواعد الحظر المزالة:** $removedCount
            """.trimIndent()
        )
    }

    private fun executeRebootRouter(
        client: MikrotikApiClient,
        routerLabel: String
    ): CopilotExecutionReport {
        try {
            client.withAuthenticatedApiSocket(readTimeoutMs = 4_000) { input, output ->
                client.runApiCommand(input, output, listOf("/system/reboot"))
            }
        } catch (_: EOFException) {
            // Expected when RouterOS immediately drops sockets on reboot
        } catch (_: SocketException) {
            // Expected when RouterOS resets the connection during reboot
        }

        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = "تم إرسال أمر إعادة تشغيل الراوتر بنجاح.",
            detailsMarkdown = "بدأ الراوتر الآن بإعادة التشغيل. سيعود للاتصال تلقائياً خلال 30 إلى 60 ثانية."
        )
    }

    private suspend fun executeFullRouterAudit(
        client: MikrotikApiClient,
        routerLabel: String
    ): CopilotExecutionReport {
        val service = MikrotikSmartEngineerService(client)
        val (report, _) = service.runHealthAudit().getOrThrow()

        val issuesCount = buildList {
            if (report.exhaustedHotspotUsersCount > 0) add("كروت منتهية: ${report.exhaustedHotspotUsersCount}")
            if (report.insecureEnabledServices.isNotEmpty()) add("خدمات مفتوحة غير مشفرة: ${report.insecureEnabledServices.joinToString(", ")}")
            if (report.isClockInvalid1970 || !report.ntpEnabled) add("مزامنة الوقت (NTP) غير مضبوطة")
            if (report.rogueDhcpServers.isNotEmpty()) add("خوادم DHCP دخيلة مكتشفة: ${report.rogueDhcpServers.size}")
            if (report.foreignSubnetIps.isNotEmpty()) add("عناوين دخيلة خارج الشبكة المحلية: ${report.foreignSubnetIps.size}")
        }

        val summary = if (issuesCount.isEmpty()) {
            "الفحص الشامل مكتمل: الشبكة مستقرة ولا توجد مشاكل أمنية واضحة ✅"
        } else {
            "الفحص الشامل مكتمل: تم رصد ${issuesCount.size} ملاحظات تحتاج انتباهك ⚠️"
        }

        val insecureText = if (report.insecureEnabledServices.isEmpty()) "آمنة (مغلقة)" else report.insecureEnabledServices.joinToString(", ")
        val timeText = if (report.isClockInvalid1970) "غير مضبوطة (1970) ⚠️" else "${report.routerClockDate} ${report.routerClockTime} (${if (report.ntpEnabled) "NTP مفعل" else "NTP معطل"})"

        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = summary,
            detailsMarkdown = """
                * **البورد والإصدار:** ${report.boardName} (`${report.routerOsVersionRaw}`)
                * **المعالج والذاكرة:** CPU **${report.cpuLoadPercent}%** • RAM **${report.ramUsedPercent}%**
                * **المتصلون / الكروت:** ${report.activeHotspotUsers} متصل نشط من أصل ${report.totalHotspotUsers} (منتهية قابلة للتنظيف: **${report.exhaustedHotspotUsersCount}**)
                * **الخدمات غير الآمنة (Telnet/FTP):** $insecureText
                * **حالة الوقت والتاريخ:** $timeText
                * **رادار DHCP والشبكات الدخيلة:** ${report.rogueDhcpServers.size} DHCP دخيل • ${report.foreignSubnetIps.size} عنوان غريب
            """.trimIndent()
        )
    }

    private suspend fun executeVlanOverview(
        profile: RouterConnectionProfile,
        routerLabel: String,
        vlanFilter: String?
    ): CopilotExecutionReport {
        val snapshot = VlanTelemetryService.getOrFetchSnapshot(
            profile = profile,
            forceRefresh = false
        ).getOrThrow()

        if (snapshot.vlans.isEmpty()) {
            return CopilotExecutionReport(
                routerLabel = routerLabel,
                summaryArabic = "لا توجد واجهات VLAN مهيأة على هذا الراوتر حالياً.",
                detailsMarkdown = "لم يتم العثور على واجهات من نوع `vlan` في `/interface/vlan`."
            )
        }

        val cacheNote = if (snapshot.fromCache) {
            "الكاش الذكي (25ث لحماية المعالج • CPU ${snapshot.cpuLoadPercent}%)"
        } else {
            "تحديث مباشر الآن من الراوتر (CPU ${snapshot.cpuLoadPercent}%)"
        }

        val cleanFilter = vlanFilter?.trim()?.takeIf { it.isNotBlank() }
        val matchedVlans = if (cleanFilter != null) {
            snapshot.vlans.filter { v ->
                v.vlanId.toString() == cleanFilter ||
                    v.name.contains(cleanFilter, ignoreCase = true) ||
                    v.comment.contains(cleanFilter, ignoreCase = true) ||
                    (v.linkedAccessPointName?.contains(cleanFilter, ignoreCase = true) == true)
            }
        } else {
            snapshot.vlans
        }

        if (cleanFilter != null && matchedVlans.isEmpty()) {
            val available = snapshot.vlans.take(10).joinToString("، ") { "${it.name} (VLAN ${it.vlanId})" }
            return CopilotExecutionReport(
                routerLabel = routerLabel,
                summaryArabic = "لم يتم العثور على فيلان يطابق «$cleanFilter».",
                detailsMarkdown = """
                    * **الفيلانات المتاحة حالياً (${snapshot.vlans.size}):** $available
                    * **مصدر القراءة:** $cacheNote
                """.trimIndent()
            )
        }

        if (cleanFilter != null && matchedVlans.size == 1) {
            val v = matchedVlans.first()
            val statusText = when {
                v.isDisabled -> "معطل (Disabled)"
                v.isRunning -> "يعمل بنشاط ✅"
                else -> "غير متصل (No Link) ⚠️"
            }
            val apText = v.linkedAccessPointName?.let { ap ->
                if (!v.linkedAccessPointIp.isNullOrBlank()) "$ap (`${v.linkedAccessPointIp}`)" else ap
            } ?: "غير مربوط بجهاز أكسس"

            val liveLine = if (v.liveDownloadMbps > 0.0 || v.liveUploadMbps > 0.0) {
                "\n* **آخر سرعة لحظية مقاسة:** سحب ${String.format(Locale.US, "%.2f", v.liveDownloadMbps)} Mbps • رفع ${String.format(Locale.US, "%.2f", v.liveUploadMbps)} Mbps"
            } else ""

            val clientRows = v.connectedClients.take(10).joinToString("\n") { c ->
                val ipLabel = c.ipAddress.ifBlank { "-" }
                val macLabel = c.macAddress.ifBlank { "-" }
                val usage = if (c.totalBytes > 0L) formatBytes(c.totalBytes) else "-"
                "| `${c.displayName}` | `$ipLabel` | `$macLabel` | ${c.source.labelArabic} | $usage |"
            }
            val clientsSection = if (v.connectedClients.isEmpty()) {
                "* لا يوجد متصلون مرصودون حالياً داخل هذا الفيلان."
            } else {
                val extra = if (v.connectedClients.size > 10) "\n\n* ... و${v.connectedClients.size - 10} متصلين آخرين (مخفيون للاختصار)." else ""
                """
                **أبرز المتصلين حالياً (${v.connectedClients.size} بدون تكرار MAC):**
                
                | المشترك / الجهاز | IP | MAC | المصدر | الاستهلاك |
                |---|---|---|---|---|
                $clientRows$extra
                """.trimIndent()
            }

            val modeBreakdown = if (v.hasHotspotServer) {
                "Hotspot نشط حصرياً: ${v.hotspotClientCount}" +
                    if (v.waitingDhcpClients.isNotEmpty()) " • أجهزة DHCP بالانتظار (غير نشطة): ${v.waitingDhcpClients.size}" else ""
            } else {
                "بث مباشر نشط لحظياً: ${v.dhcpArpClientCount}" +
                    if (v.waitingDhcpClients.isNotEmpty()) " • أجهزة DHCP بالانتظار (غير نشطة): ${v.waitingDhcpClients.size}" else ""
            }

            return CopilotExecutionReport(
                routerLabel = routerLabel,
                summaryArabic = "حالة الفيلان ${v.name} (VLAN ${v.vlanId}): ${v.totalConnectedCount} متصل فعلي",
                detailsMarkdown = """
                    * **الواجهة والمنفذ الأب:** `${v.name}` (VLAN **${v.vlanId}** على `${v.parentInterface}`)
                    * **الحالة التشغيلية:** $statusText • **آخر تشغيل للرابط:** `${v.lastLinkUpTime}` • **الانقطاعات:** ${v.linkDowns}
                    * **الأكسس بوينت المرتبط:** $apText
                    * **المتصلون الفعليون:** **${v.totalConnectedCount}** ($modeBreakdown)
                    * **السحب والرفع التراكمي:** سحب (TX) **${formatBytes(v.downloadBytes)}** • رفع (RX) **${formatBytes(v.uploadBytes)}**$liveLine
                    * **مصدر القراءة:** $cacheNote
                    
                    $clientsSection
                """.trimIndent()
            )
        }

        val ranked = matchedVlans.sortedWith(
            compareByDescending<VlanTelemetryCard> { it.totalTrafficBytes }
                .thenByDescending { it.totalConnectedCount }
        )
        val topLoadVlan = ranked.maxByOrNull { it.totalTrafficBytes }
        val topClientsVlan = ranked.maxByOrNull { it.totalConnectedCount }

        val tableRows = ranked.take(15).joinToString("\n") { v ->
            val stateIcon = when {
                v.isDisabled -> "معطل"
                v.isRunning -> "نشط ✅"
                else -> "لا رابط ⚠️"
            }
            val apName = v.linkedAccessPointName?.takeIf { it.isNotBlank() } ?: "-"
            "| `${v.name}` (${v.vlanId}) | $stateIcon | **${v.totalConnectedCount}** | ${formatBytes(v.downloadBytes)} | ${formatBytes(v.uploadBytes)} | $apName |"
        }

        val extraVlanNote = if (ranked.size > 15) "\n* ... و${ranked.size - 15} فيلانات أخرى." else ""
        val topLoadLine = topLoadVlan?.let {
            "* **أكثر فيلان عليه ضغط سحب:** `${it.name}` (VLAN **${it.vlanId}**) بإجمالي **${formatBytes(it.totalTrafficBytes)}** (${it.totalConnectedCount} متصل فعلي)"
        }.orEmpty()
        val topClientsLine = topClientsVlan?.let {
            "* **أكثر فيلان بعدد المتصلين:** `${it.name}` (**${it.totalConnectedCount}** متصل فعلي نشط)"
        }.orEmpty()
        val waitingNote = if (snapshot.totalWaitingDhcpCount > 0) {
            " • بالانتظار DHCP غير نشط (غير محسوب): ${snapshot.totalWaitingDhcpCount}"
        } else ""

        return CopilotExecutionReport(
            routerLabel = routerLabel,
            summaryArabic = "تقرير ${ranked.size} فيلان: ${snapshot.runningVlansCount} نشط • ${snapshot.totalUniqueClients} متصل فعلي",
            detailsMarkdown = """
                * **الإجمالي:** **${ranked.size}** فيلان (${snapshot.runningVlansCount} نشط) • **${snapshot.totalUniqueClients}** متصل فعلي نشط (بدون تكرار MAC)$waitingNote
                * **إجمالي السحب / الرفع:** سحب **${formatBytes(snapshot.totalDownloadBytes)}** • رفع **${formatBytes(snapshot.totalUploadBytes)}**
                $topLoadLine
                $topClientsLine
                * **مصدر القراءة:** $cacheNote
                
                | الفيلان (ID) | الحالة | المتصلون | السحب (TX) | الرفع (RX) | الأكسس المرتبط |
                |---|---|---|---|---|---|
                $tableRows$extraVlanNote
            """.trimIndent()
        )
    }

    private fun itBytesOut(row: Map<String, String>): Long =
        row["bytes-out"]?.toLongOrNull() ?: 0L

    private fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", safe / 1_073_741_824.0)
            safe >= 1_048_576L -> String.format(Locale.US, "%.1f MB", safe / 1_048_576.0)
            safe >= 1_024L -> String.format(Locale.US, "%.1f KB", safe / 1_024.0)
            else -> "$safe B"
        }
    }

    internal fun isWalledGardenHostMatch(
        entryDstHost: String,
        expectedDstHostPattern: String,
        cleanDomain: String
    ): Boolean {
        val cleanNormalized = cleanDomain.trim().lowercase(Locale.ROOT).trim('*').trimStart('.')
        if (cleanNormalized.isBlank()) return false
        val dstHostLower = expectedDstHostPattern.trim().lowercase(Locale.ROOT)
        val hostVal = entryDstHost.trim().lowercase(Locale.ROOT)
        if (hostVal.isBlank()) return false
        val normalizedEntry = hostVal.trim('*').trimStart('.')
        return (dstHostLower.isNotBlank() && hostVal == dstHostLower) ||
            normalizedEntry == cleanNormalized ||
            normalizedEntry.endsWith(".$cleanNormalized")
    }

    private data class ActiveConsumerRow(
        val user: String,
        val address: String,
        val mac: String,
        val uptime: String,
        val totalBytes: Long
    )
}
