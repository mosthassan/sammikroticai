package com.example.domain.ai

import androidx.annotation.Keep
import com.example.data.network.MikrotikApiClient
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.UserManagerRouterOsProtocol
import com.example.data.network.UserManagerVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

@Keep
data class LiveRouterContextSnapshot(
    val profileId: String,
    val routerLabel: String,
    val boardName: String,
    val routerOsVersion: String,
    val cpuLoadPercent: Int,
    val ramUsedPercent: Int,
    val uptime: String,
    val activeHotspotUsers: Int,
    val totalHotspotUsers: Int,
    val blockedMacCount: Int,
    val walledGardenCount: Int,
    val capturedAtEpochMs: Long,
    val totalUserManagerUsers: Int = 0
) {
    val isHighLoad: Boolean
        get() = cpuLoadPercent >= 85 || ramUsedPercent >= 90

    /**
     * Strictly non-PII diagnostic summary injected into Firebase AI Logic prompts.
     * Never contains IP addresses, MAC addresses, router passwords, or subscriber voucher codes.
     */
    fun toSanitizedPromptSummary(): String {
        val status = if (isHighLoad) "تحذير ضغط مرتفع" else "مستقر"
        val userManagerSegment = if (totalUserManagerUsers > 0) {
            " | مستخدمو اليوزرمانجر: $totalUserManagerUsers"
        } else {
            ""
        }
        return """
            - حالة الراوتر المتصل الآن: $status
            - نوع البورد / النظام: $boardName (RouterOS $routerOsVersion)
            - ضغط المعالج: $cpuLoadPercent% | استهلاك الذاكرة: $ramUsedPercent% | مدة التشغيل: $uptime
            - المتصلون النشطون حالياً: $activeHotspotUsers من أصل $totalHotspotUsers مستخدم هوتسبوت$userManagerSegment
            - قواعد الحظر (IP-Binding blocked): $blockedMacCount | المواقع المجانية (Walled Garden): $walledGardenCount
        """.trimIndent()
    }
}

/**
 * Lightweight, short-TTL Live Router Context Collector.
 * Captures strictly read-only telemetry for AI context awareness and invalidates on writes.
 */
object LiveRouterContextCollector {

    private const val CACHE_TTL_MS = 45_000L
    private val cache = ConcurrentHashMap<String, LiveRouterContextSnapshot>()

    fun invalidate(profileId: String?) {
        if (profileId.isNullOrBlank()) {
            cache.clear()
        } else {
            cache.remove(profileId)
        }
    }

    suspend fun getOrFetchContext(
        profile: RouterConnectionProfile?,
        forceRefresh: Boolean = false
    ): Result<LiveRouterContextSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val target = profile?.takeIf { it.host.isNotBlank() }
                ?: throw IllegalStateException("لا يوجد راوتر نشط متصل حالياً.")

            val now = System.currentTimeMillis()
            val cached = cache[target.id]
            if (!forceRefresh && cached != null && (now - cached.capturedAtEpochMs) < CACHE_TTL_MS) {
                return@runCatching cached
            }

            val client = MikrotikApiClient(
                host = target.host.trim(),
                apiPort = target.apiPort.takeIf { it > 0 } ?: 8728,
                httpPort = target.webPort.takeIf { it > 0 } ?: 80,
                username = target.username.ifBlank { "admin" },
                password = target.password
            )

            val snapshot = client.withAuthenticatedApiSocket(readTimeoutMs = 5_000) { input, output ->
                val res = client.runApiCommand(input, output, listOf("/system/resource/print"))
                    .firstOrNull().orEmpty()
                val versionRaw = res["version"].orEmpty()
                val cpuLoad = res["cpu-load"]?.toIntOrNull() ?: 0
                val totalMem = res["total-memory"]?.toLongOrNull() ?: 0L
                val freeMem = res["free-memory"]?.toLongOrNull() ?: 0L
                val ramPct = if (totalMem > 0L) {
                    (((totalMem - freeMem).coerceAtLeast(0L) * 100L) / totalMem).toInt()
                } else 0

                // CPU Guard: if CPU > 85%, skip heavy secondary table queries
                val activeCount: Int
                val totalUsersCount: Int
                val totalUmUsersCount: Int
                val blockedCount: Int
                val walledCount: Int
                if (cpuLoad > 85) {
                    activeCount = 0
                    totalUsersCount = 0
                    totalUmUsersCount = 0
                    blockedCount = 0
                    walledCount = 0
                } else {
                    activeCount = runCatching {
                        client.runApiCommand(input, output, listOf("/ip/hotspot/active/print", ".proplist=.id")).size
                    }.getOrDefault(0)
                    totalUsersCount = runCatching {
                        client.runApiCommand(input, output, listOf("/ip/hotspot/user/print", ".proplist=.id")).size
                    }.getOrDefault(0)
                    totalUmUsersCount = runCatching {
                        val guessed = UserManagerRouterOsProtocol.detectVersion(versionRaw)
                        val primaryCmd = if (guessed == UserManagerVersion.V7) {
                            listOf("/user-manager/user/print", "=.proplist=.id")
                        } else {
                            listOf("/tool/user-manager/user/print", "=.proplist=.id")
                        }
                        runCatching { client.runApiCommand(input, output, primaryCmd).size }.getOrElse {
                            val fallbackCmd = if (guessed == UserManagerVersion.V7) {
                                listOf("/tool/user-manager/user/print", "=.proplist=.id")
                            } else {
                                listOf("/user-manager/user/print", "=.proplist=.id")
                            }
                            client.runApiCommand(input, output, fallbackCmd).size
                        }
                    }.getOrDefault(0)
                    blockedCount = runCatching {
                        client.runApiCommand(
                            input,
                            output,
                            listOf("/ip/hotspot/ip-binding/print", "?=type=blocked", ".proplist=.id")
                        ).size
                    }.getOrDefault(0)
                    walledCount = runCatching {
                        client.runApiCommand(input, output, listOf("/ip/hotspot/walled-garden/print", ".proplist=.id")).size
                    }.getOrDefault(0)
                }

                LiveRouterContextSnapshot(
                    profileId = target.id,
                    routerLabel = target.name.ifBlank { "Router" },
                    boardName = res["board-name"].orEmpty().ifBlank { res["platform"].orEmpty().ifBlank { "MikroTik" } },
                    routerOsVersion = versionRaw.ifBlank { "-" },
                    cpuLoadPercent = cpuLoad,
                    ramUsedPercent = ramPct,
                    uptime = res["uptime"].orEmpty().ifBlank { "-" },
                    activeHotspotUsers = activeCount,
                    totalHotspotUsers = totalUsersCount,
                    blockedMacCount = blockedCount,
                    walledGardenCount = walledCount,
                    capturedAtEpochMs = System.currentTimeMillis(),
                    totalUserManagerUsers = totalUmUsersCount
                )
            }

            cache[target.id] = snapshot
            snapshot
        }
    }
}
