package com.example.domain.network

import androidx.annotation.Keep
import com.example.domain.ai.AiPiiSanitizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Backup file category stored directly on the MikroTik router filesystem.
 */
@Keep
enum class RouterBackupCategory(val labelAr: String, val extension: String) {
    SYSTEM_BACKUP("نسخة النظام (.backup)", ".backup"),
    RSC_SCRIPT("سكربت نصي (.rsc)", ".rsc"),
    USER_MANAGER("User Manager", ".umb")
}

@Keep
enum class RouterBackupTab(val labelAr: String) {
    SYSTEM("النظام"),
    USER_MANAGER("User Manager")
}

@Keep
data class RouterBackupFile(
    val id: String,
    val fullName: String,
    val displayName: String,
    val storageRoot: String,
    val category: RouterBackupCategory,
    val sizeBytes: Long,
    val creationTime: String,
    val fileType: String
) {
    val tab: RouterBackupTab
        get() = if (category == RouterBackupCategory.USER_MANAGER) {
            RouterBackupTab.USER_MANAGER
        } else {
            RouterBackupTab.SYSTEM
        }
}

@Keep
data class RouterStorageLocation(
    val id: String,
    val pathPrefix: String,
    val labelAr: String,
    val freeSpaceBytes: Long? = null,
    val totalSpaceBytes: Long? = null
) {
    val freePercent: Int?
        get() {
            val free = freeSpaceBytes ?: return null
            val total = totalSpaceBytes ?: return null
            if (total <= 0L) return null
            return ((free.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
        }

    /** Flags disks with < 5 MB free or < 10% remaining space. */
    val isLowSpace: Boolean
        get() {
            val free = freeSpaceBytes ?: return false
            if (free < LOW_SPACE_BYTES_THRESHOLD) return true
            val pct = freePercent
            return pct != null && pct < LOW_SPACE_PERCENT_THRESHOLD
        }

    companion object {
        const val LOW_SPACE_BYTES_THRESHOLD = 5L * 1024L * 1024L // 5 MB
        const val LOW_SPACE_PERCENT_THRESHOLD = 10
    }
}

@Keep
data class RouterBackupInventory(
    val routerIdentity: String,
    val routerOsVersion: String,
    val backups: List<RouterBackupFile>,
    val storageLocations: List<RouterStorageLocation>,
    val fetchedAtEpochMs: Long = System.currentTimeMillis()
)

@Keep
enum class RouterLogSeverity(val labelAr: String) {
    CRITICAL("حرج"),
    ERROR("الأخطاء"),
    WARNING("التحذيرات"),
    INFO("معلومات")
}

@Keep
enum class RouterLogDomain(val labelAr: String) {
    ALL("الكل"),
    HOTSPOT("Hotspot"),
    DHCP("DHCP"),
    SYSTEM("System"),
    FIREWALL("Firewall"),
    WIRELESS("Wireless"),
    ACCOUNT("Account"),
    OTHER("أخرى")
}

@Keep
data class RouterLogEntry(
    val id: String,
    val rawTime: String,
    val relativeTimeAr: String,
    val cleanTopics: List<String>,
    val severity: RouterLogSeverity,
    val domain: RouterLogDomain,
    val message: String
)

@Keep
data class RouterLogsSnapshot(
    val entries: List<RouterLogEntry>,
    val totalOnRouter: Int,
    val cpuLoadPercent: Int,
    val uptime: String,
    val routerOsVersion: String,
    val routerIdentity: String,
    val loadedLimit: Int,
    val hasMoreOlderLogs: Boolean,
    val fetchedAtEpochMs: Long = System.currentTimeMillis()
)

/**
 * Pure, unit-testable parser & safety validator for MikroTik On-Router Backups and Storage Disks.
 */
object RouterBackupParser {

    const val RESTORE_CONFIRMATION_KEYWORD = "أوافق"

    private val invalidFileNameChars = Regex("[^A-Za-z0-9._-]")
    private val knownStorageRoots = setOf("flash", "sata1", "sata2", "usb1", "usb2", "disk1", "disk2", "nvme1", "sd1")

    fun isRestoreConfirmationValid(typedText: String): Boolean {
        return typedText.trim() == RESTORE_CONFIRMATION_KEYWORD
    }

    fun sanitizeBackupName(raw: String, fallbackPrefix: String = "RouterBackup"): String {
        val strippedPath = raw.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .removeSuffix(".backup")
            .removeSuffix(".rsc")
            .removeSuffix(".umb")
            .removeSuffix(".sqlite")
            .replace("..", "")
        val cleaned = strippedPath
            .replace(' ', '_')
            .replace(invalidFileNameChars, "")
            .trim('.', '-', '_')
            .take(48)
        return cleaned.ifBlank { fallbackPrefix }
    }

    fun buildFullTargetPath(diskPrefix: String, cleanName: String): String {
        val normalizedPrefix = diskPrefix.trim().trim('/')
        return if (normalizedPrefix.isBlank()) {
            cleanName
        } else {
            "$normalizedPrefix/$cleanName"
        }
    }

    fun buildDefaultBackupName(
        networkName: String?,
        category: RouterBackupCategory,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val asciiPrefix = networkName
            ?.trim()
            ?.replace(Regex("[^A-Za-z0-9]"), "")
            ?.take(14)
            ?.ifBlank { null }
            ?: "Router"
        val suffix = when (category) {
            RouterBackupCategory.SYSTEM_BACKUP -> "Backup"
            RouterBackupCategory.RSC_SCRIPT -> "Export"
            RouterBackupCategory.USER_MANAGER -> "UserMan"
        }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date(nowMillis))
        return "${asciiPrefix}_${suffix}_$stamp"
    }

    fun formatFileSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            else -> "$safe B"
        }
    }

    fun parseBackupFiles(fileRows: List<Map<String, String>>): List<RouterBackupFile> {
        return fileRows.mapNotNull { row ->
            val fullName = row["name"]?.trim().orEmpty()
            if (fullName.isBlank()) return@mapNotNull null

            val fileType = row["type"]?.trim().orEmpty()
            if (fileType.equals("directory", ignoreCase = true) || fileType.equals("disk", ignoreCase = true)) {
                return@mapNotNull null
            }

            val lowerName = fullName.lowercase(Locale.ROOT)
            val lowerType = fileType.lowercase(Locale.ROOT)
            val category = when {
                lowerName.endsWith(".backup") || lowerType == "backup" -> RouterBackupCategory.SYSTEM_BACKUP
                lowerName.endsWith(".rsc") || lowerType == "script" -> RouterBackupCategory.RSC_SCRIPT
                lowerName.endsWith(".umb") ||
                    lowerName.endsWith(".sqlite") ||
                    lowerType.contains("user-manager") ||
                    (lowerName.contains("userman") && !lowerName.endsWith(".txt")) -> RouterBackupCategory.USER_MANAGER
                else -> return@mapNotNull null
            }

            val storageRoot = if (fullName.contains('/')) {
                fullName.substringBefore('/').trim()
            } else {
                ""
            }
            val displayName = fullName.substringAfterLast('/').ifBlank { fullName }
            val sizeBytes = row["size"]?.trim()?.toLongOrNull() ?: 0L
            val creationTime = row["creation-time"]?.trim().orEmpty().ifBlank { "-" }
            val id = row[".id"]?.trim().orEmpty().ifBlank { fullName }

            RouterBackupFile(
                id = id,
                fullName = fullName,
                displayName = displayName,
                storageRoot = storageRoot,
                category = category,
                sizeBytes = sizeBytes,
                creationTime = creationTime,
                fileType = fileType
            )
        }.sortedWith(
            compareByDescending<RouterBackupFile> { it.creationTime }
                .thenByDescending { it.fullName }
        )
    }

    fun parseStorageLocations(
        resourceRow: Map<String, String>?,
        diskRows: List<Map<String, String>>,
        fileRows: List<Map<String, String>>
    ): List<RouterStorageLocation> {
        val result = linkedMapOf<String, RouterStorageLocation>()

        val internalFree = resourceRow?.get("free-hdd-space")?.trim()?.toLongOrNull()
        val internalTotal = resourceRow?.get("total-hdd-space")?.trim()?.toLongOrNull()
        result[""] = RouterStorageLocation(
            id = "internal",
            pathPrefix = "",
            labelAr = "الذاكرة الداخلية للراوتر",
            freeSpaceBytes = internalFree,
            totalSpaceBytes = internalTotal
        )

        // Parse mounted external disks from /disk/print
        diskRows.forEach { row ->
            val mounted = row["mounted"]?.trim()?.lowercase(Locale.ROOT)
            if (mounted == "false" || mounted == "no") return@forEach

            val slotName = (row["slot"] ?: row["name"] ?: row["mount-point"])
                ?.trim()
                ?.trim('/')
                .orEmpty()
            if (slotName.isBlank()) return@forEach

            val freeBytes = row["free"]?.trim()?.toLongOrNull()
            val totalBytes = row["size"]?.trim()?.toLongOrNull()
            val labelPrefix = when {
                slotName.startsWith("sata", ignoreCase = true) -> "قرص SATA ($slotName)"
                slotName.startsWith("usb", ignoreCase = true) -> "قرص USB ($slotName)"
                slotName.startsWith("nvme", ignoreCase = true) -> "قرص NVMe ($slotName)"
                slotName.equals("flash", ignoreCase = true) -> "ذاكرة Flash (flash)"
                else -> "قرص خارجي ($slotName)"
            }
            result[slotName.lowercase(Locale.ROOT)] = RouterStorageLocation(
                id = slotName.lowercase(Locale.ROOT),
                pathPrefix = slotName,
                labelAr = labelPrefix,
                freeSpaceBytes = freeBytes,
                totalSpaceBytes = totalBytes
            )
        }

        // Also infer external roots visible in /file/print (e.g., sata1/, usb1/, flash/)
        fileRows.forEach { row ->
            val name = row["name"]?.trim().orEmpty()
            val type = row["type"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val candidateRoot = when {
                type == "disk" -> name.trim('/')
                name.contains('/') -> name.substringBefore('/').trim()
                else -> ""
            }
            if (candidateRoot.isBlank()) return@forEach
            val key = candidateRoot.lowercase(Locale.ROOT)
            val isRecognizedDisk = type == "disk" ||
                knownStorageRoots.contains(key) ||
                key.startsWith("sata") ||
                key.startsWith("usb") ||
                key.startsWith("disk") ||
                key.startsWith("nvme")

            if (isRecognizedDisk && !result.containsKey(key)) {
                val label = when {
                    key.startsWith("sata") -> "قرص SATA ($candidateRoot)"
                    key.startsWith("usb") -> "قرص USB ($candidateRoot)"
                    key == "flash" -> "ذاكرة Flash ($candidateRoot)"
                    else -> "قرص ($candidateRoot)"
                }
                result[key] = RouterStorageLocation(
                    id = key,
                    pathPrefix = candidateRoot,
                    labelAr = label,
                    freeSpaceBytes = if (key == "flash") internalFree else null,
                    totalSpaceBytes = if (key == "flash") internalTotal else null
                )
            }
        }

        return result.values.toList()
    }
}

/**
 * Pure, unit-testable parser & classifier for MikroTik /log/print entries.
 */
object RouterLogsParser {

    const val DEFAULT_LIVE_LOG_LIMIT = 250
    const val EXTENDED_LOG_LIMIT = 1000

    private val knownTopicTokens = setOf(
        "system", "info", "account", "hotspot", "debug", "dhcp", "firewall",
        "wireless", "wifi", "caps", "critical", "error", "warning", "script",
        "interface", "ppp", "pppoe", "l2tp", "pptp", "ipsec", "wireguard",
        "dns", "ntp", "route", "bgp", "ospf", "radius", "fetch", "backup",
        "certificate", "health", "watchdog", "bridge", "vlan", "arp", "smb", "ssh", "api"
    )

    private val hhmmssRegex = Regex("^(\\d{2}):(\\d{2}):(\\d{2})$")

    fun parseTopics(rawTopics: String): List<String> {
        if (rawTopics.isBlank()) return emptyList()
        return rawTopics
            .split(',')
            .mapNotNull { raw ->
                var cleaned = raw.trim()
                    .trimStart('>', '<', '•', '|', '-')
                    .replace(Regex("[^A-Za-z0-9_-]"), "")
                    .lowercase(Locale.ROOT)
                if (cleaned.isBlank()) return@mapNotNull null

                // Strip stray trailing suffix artifacts seen on malformed topic strings (e.g., "account5", "infoe")
                if (!knownTopicTokens.contains(cleaned)) {
                    val matchedKnown = knownTopicTokens.firstOrNull { token ->
                        cleaned.startsWith(token) && cleaned.length <= token.length + 2
                    }
                    if (matchedKnown != null) {
                        cleaned = matchedKnown
                    }
                }
                cleaned
            }
            .distinct()
    }

    fun classifySeverity(topics: List<String>, message: String): RouterLogSeverity {
        val msgLower = message.lowercase(Locale.ROOT)
        return when {
            topics.any { it == "critical" } ||
                msgLower.contains("kernel panic") ||
                msgLower.contains("out of memory") ||
                msgLower.contains("rebooted without proper shutdown") -> RouterLogSeverity.CRITICAL
            topics.any { it == "error" } ||
                msgLower.contains("login failure") ||
                msgLower.contains("authentication failed") ||
                msgLower.contains("link down") ||
                msgLower.contains("failed") -> RouterLogSeverity.ERROR
            topics.any { it == "warning" } ||
                msgLower.contains("warning") ||
                msgLower.contains("timeout") ||
                msgLower.contains("conflict") -> RouterLogSeverity.WARNING
            else -> RouterLogSeverity.INFO
        }
    }

    fun classifyDomain(topics: List<String>, message: String): RouterLogDomain {
        val msgLower = message.lowercase(Locale.ROOT)
        return when {
            topics.any { it == "hotspot" || it == "radius" } || msgLower.contains("hotspot") -> RouterLogDomain.HOTSPOT
            topics.any { it == "dhcp" } || msgLower.contains("dhcp") -> RouterLogDomain.DHCP
            topics.any { it == "firewall" } || msgLower.contains("firewall") -> RouterLogDomain.FIREWALL
            topics.any { it == "wireless" || it == "wifi" || it == "caps" } -> RouterLogDomain.WIRELESS
            topics.any { it == "account" } || msgLower.contains("logged in") || msgLower.contains("logged out") -> RouterLogDomain.ACCOUNT
            topics.any { it == "system" || it == "interface" || it == "health" || it == "script" || it == "watchdog" } -> RouterLogDomain.SYSTEM
            else -> RouterLogDomain.OTHER
        }
    }

    fun formatRelativeTime(rawTime: String, nowMillis: Long = System.currentTimeMillis()): String {
        val trimmed = rawTime.trim()
        if (trimmed.isBlank()) return "الآن"

        val match = hhmmssRegex.matchEntire(trimmed)
        if (match != null) {
            val h = match.groupValues[1].toIntOrNull() ?: return trimmed
            val m = match.groupValues[2].toIntOrNull() ?: return trimmed
            val s = match.groupValues[3].toIntOrNull() ?: return trimmed

            val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
            val nowSeconds = cal.get(Calendar.HOUR_OF_DAY) * 3600 +
                cal.get(Calendar.MINUTE) * 60 +
                cal.get(Calendar.SECOND)
            val logSeconds = h * 3600 + m * 60 + s
            var diffSec = nowSeconds - logSeconds
            if (diffSec < -43200) diffSec += 86400 // crossed midnight
            if (diffSec < 0) return trimmed

            return when {
                diffSec < 5 -> "منذ لحظات"
                diffSec < 60 -> "منذ $diffSec ثانية"
                diffSec < 3600 -> "منذ ${diffSec / 60} دقيقة"
                diffSec < 86400 -> "منذ ${diffSec / 3600} ساعة"
                else -> trimmed
            }
        }
        return trimmed
    }

    fun parseLogRows(
        rows: List<Map<String, String>>,
        maxEntries: Int = DEFAULT_LIVE_LOG_LIMIT,
        nowMillis: Long = System.currentTimeMillis()
    ): Pair<List<RouterLogEntry>, Boolean> {
        val safeLimit = maxEntries.coerceAtLeast(1)
        val hasMore = rows.size > safeLimit
        // RouterOS /log/print returns oldest -> newest; take last N and reverse to newest-first
        val slice = if (rows.size > safeLimit) rows.takeLast(safeLimit) else rows
        val parsed = slice.asReversed().mapIndexed { idx, row ->
            val rawTime = row["time"]?.trim().orEmpty()
            val message = row["message"]?.trim().orEmpty()
            val topics = parseTopics(row["topics"].orEmpty())
            val severity = classifySeverity(topics, message)
            val domain = classifyDomain(topics, message)
            val id = row[".id"]?.trim().orEmpty().ifBlank { "log_${idx}_${abs(message.hashCode())}" }

            RouterLogEntry(
                id = id,
                rawTime = rawTime,
                relativeTimeAr = formatRelativeTime(rawTime, nowMillis),
                cleanTopics = topics,
                severity = severity,
                domain = domain,
                message = message
            )
        }
        return parsed to hasMore
    }

    fun filterLogs(
        entries: List<RouterLogEntry>,
        query: String,
        severityFilter: RouterLogSeverity?,
        domainFilter: RouterLogDomain
    ): List<RouterLogEntry> {
        val q = query.trim().lowercase(Locale.ROOT)
        return entries.filter { entry ->
            val matchesSeverity = severityFilter == null || entry.severity == severityFilter
            val matchesDomain = domainFilter == RouterLogDomain.ALL || entry.domain == domainFilter
            val matchesQuery = q.isBlank() ||
                entry.message.lowercase(Locale.ROOT).contains(q) ||
                entry.rawTime.lowercase(Locale.ROOT).contains(q) ||
                entry.cleanTopics.any { it.contains(q) }
            matchesSeverity && matchesDomain && matchesQuery
        }
    }

    fun buildSanitizedSamAiPrompt(entry: RouterLogEntry, routerName: String): String {
        val sanitizedMessage = AiPiiSanitizer.sanitize(entry.message)
        val sanitizedRouter = AiPiiSanitizer.sanitize(routerName).ifBlank { "MikroTik" }
        val topicsJoined = entry.cleanTopics.joinToString(", ").ifBlank { entry.domain.labelAr }
        return buildString {
            appendLine("حلّل سجل MikroTik التالي واشرح سببه والحل العملي المقترح باختصار:")
            appendLine("- الراوتر: $sanitizedRouter")
            appendLine("- التصنيف: ${entry.severity.labelAr} ($topicsJoined)")
            appendLine("- التوقيت: ${entry.rawTime.ifBlank { "الآن" }}")
            append("- نص السجل: $sanitizedMessage")
        }
    }
}
