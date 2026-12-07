package com.example.data.network

import androidx.annotation.Keep

@Keep
enum class UserManagerVersion(val majorInt: Int, val labelAr: String) {
    V7(7, "RouterOS v7 (User Manager الحديث)"),
    V6(6, "RouterOS v6 (User Manager الكلاسيكي)")
}

@Keep
enum class UserManagerUserStatus(val labelArabic: String) {
    ACTIVE("نشط"),
    UNUSED("جديد / غير مستخدم"),
    EXPIRED("منتهي / معطل")
}

@Keep
data class UserManagerProfileOption(
    val id: String = "",
    val name: String,
    val price: String = "",
    val validity: String = "",
    val startsWhen: String = ""
)

@Keep
data class UserManagerUser(
    val id: String,
    val username: String,
    val profile: String = "بدون باقة",
    val profileState: String = "",
    val customer: String = "",
    val sharedUsers: String = "",
    val uptimeSeconds: Long = 0L,
    val bytesIn: Long = 0L,
    val bytesOut: Long = 0L,
    val disabled: Boolean = false,
    val comment: String = "",
    val isOnline: Boolean = false,
    val version: UserManagerVersion = UserManagerVersion.V7
) {
    val totalBytesUsed: Long
        get() = if (bytesIn < 0L || bytesOut < 0L || Long.MAX_VALUE - bytesIn < bytesOut) {
            Long.MAX_VALUE
        } else {
            bytesIn + bytesOut
        }

    val status: UserManagerUserStatus
        get() {
            val stateLower = profileState.lowercase()
            val isExplicitlyUsedOrExpired = stateLower == "used" ||
                stateLower == "expired" ||
                comment.contains("expired", ignoreCase = true) ||
                comment.contains("منتهي", ignoreCase = true)
            return when {
                isOnline -> UserManagerUserStatus.ACTIVE
                disabled || isExplicitlyUsedOrExpired -> UserManagerUserStatus.EXPIRED
                stateLower.contains("running") || uptimeSeconds > 0L || totalBytesUsed > 0L -> UserManagerUserStatus.ACTIVE
                else -> UserManagerUserStatus.UNUSED
            }
        }
}

/**
 * Pure, unit-testable MikroTik User Manager protocol engine supporting both
 * RouterOS v7 (`/user-manager`) and RouterOS v6 (`/tool/user-manager`).
 */
object UserManagerRouterOsProtocol {

    fun detectVersion(versionRaw: String?): UserManagerVersion {
        val clean = versionRaw?.trim().orEmpty()
        val major = clean.substringBefore('.').filter { it.isDigit() }.toIntOrNull()
        return if (major != null && major < 7) UserManagerVersion.V6 else UserManagerVersion.V7
    }

    fun resolveV6CustomerName(
        customerRows: List<Map<String, String>>,
        preferredCustomer: String = "admin"
    ): String {
        val preferred = preferredCustomer.trim().ifBlank { "admin" }
        val activeLogins = customerRows
            .filter { it["disabled"] != "true" }
            .mapNotNull { it["login"]?.trim()?.takeIf(String::isNotBlank) }
        val allLogins = customerRows
            .mapNotNull { it["login"]?.trim()?.takeIf(String::isNotBlank) }

        return activeLogins.firstOrNull { it.equals(preferred, ignoreCase = true) }
            ?: allLogins.firstOrNull { it.equals(preferred, ignoreCase = true) }
            ?: activeLogins.firstOrNull()
            ?: allLogins.firstOrNull()
            ?: preferred
    }

    fun buildV7UserAddWords(
        username: String,
        password: String,
        comment: String,
        groupName: String? = null
    ): List<String> = buildList {
        add("/user-manager/user/add")
        add("=name=$username")
        add("=password=$password")
        if (!groupName.isNullOrBlank()) {
            add("=group=${groupName.trim()}")
        }
        add("=comment=$comment")
    }

    fun buildV7UserProfileAddWords(
        username: String,
        profileName: String
    ): List<String> = listOf(
        "/user-manager/user-profile/add",
        "=user=$username",
        "=profile=$profileName"
    )

    fun buildV6UserAddWords(
        username: String,
        password: String,
        customer: String,
        comment: String
    ): List<String> = listOf(
        "/tool/user-manager/user/add",
        "=username=$username",
        "=password=$password",
        "=customer=${customer.trim().ifBlank { "admin" }}",
        "=comment=$comment"
    )

    fun buildV6ActivateProfileWords(
        userIdOrName: String,
        customer: String,
        profileName: String
    ): List<String> = listOf(
        "/tool/user-manager/user/create-and-activate-profile",
        "=numbers=$userIdOrName",
        "=customer=${customer.trim().ifBlank { "admin" }}",
        "=profile=$profileName"
    )

    fun hasV7ProfileBinding(
        userProfileRows: List<Map<String, String>>,
        username: String,
        profileName: String
    ): Boolean {
        return userProfileRows.any { row ->
            row["user"] == username &&
                row["profile"].equals(profileName, ignoreCase = true)
        }
    }

    fun parseV7Users(
        userRows: List<Map<String, String>>,
        userProfileRows: List<Map<String, String>>,
        sessionRows: List<Map<String, String>>,
        hotspotActiveUsernames: Set<String>
    ): List<UserManagerUser> {
        val profilesByUser = userProfileRows.groupBy { it["user"].orEmpty() }
        val sessionsByUser = sessionRows.groupBy { it["user"].orEmpty() }

        return userRows.map { row ->
            val username = row["name"].orEmpty().ifBlank { row["username"].orEmpty() }
            val userProfiles = profilesByUser[username].orEmpty()
            val primaryProfileRow = userProfiles.firstOrNull {
                val state = it["state"].orEmpty().lowercase()
                state.contains("running") || state == "waiting"
            } ?: userProfiles.firstOrNull()

            val profileNames = userProfiles
                .mapNotNull { it["profile"]?.trim()?.takeIf(String::isNotBlank) }
                .distinct()
            val profileLabel = if (profileNames.isNotEmpty()) {
                profileNames.joinToString(" + ")
            } else {
                "بدون باقة"
            }
            val profileState = when {
                userProfiles.any { it["state"].orEmpty().contains("running", ignoreCase = true) } -> "running-active"
                userProfiles.any { it["state"].equals("waiting", ignoreCase = true) } -> "waiting"
                userProfiles.isNotEmpty() && userProfiles.all { it["state"].equals("used", ignoreCase = true) } -> "used"
                else -> primaryProfileRow?.get("state").orEmpty()
            }

            val userSessions = sessionsByUser[username].orEmpty()
            val sessionActive = userSessions.any { it["active"] == "true" }
            val totalUp = userSessions.fold(0L) { acc, s ->
                val v = parseNonNegativeLong(s["upload"] ?: s["bytes-in"])
                if (Long.MAX_VALUE - acc < v) Long.MAX_VALUE else acc + v
            }
            val totalDown = userSessions.fold(0L) { acc, s ->
                val v = parseNonNegativeLong(s["download"] ?: s["bytes-out"])
                if (Long.MAX_VALUE - acc < v) Long.MAX_VALUE else acc + v
            }
            val totalUptime = userSessions.fold(0L) { acc, s ->
                acc + parseRouterOsDurationSeconds(s["uptime"])
            }

            UserManagerUser(
                id = row[".id"].orEmpty(),
                username = username,
                profile = profileLabel,
                profileState = profileState,
                customer = row["group"].orEmpty(),
                sharedUsers = row["shared-users"].orEmpty(),
                uptimeSeconds = totalUptime,
                bytesIn = totalUp,
                bytesOut = totalDown,
                disabled = row["disabled"] == "true",
                comment = row["comment"].orEmpty(),
                isOnline = sessionActive || username in hotspotActiveUsernames,
                version = UserManagerVersion.V7
            )
        }
    }

    fun parseV6Users(
        userRows: List<Map<String, String>>,
        sessionRows: List<Map<String, String>>,
        hotspotActiveUsernames: Set<String>
    ): List<UserManagerUser> {
        val sessionsByUser = sessionRows.groupBy { it["user"].orEmpty() }
        return userRows.map { row ->
            val username = row["username"].orEmpty().ifBlank { row["name"].orEmpty() }
            val actualProfile = row["actual-profile"].orEmpty().trim()
            val userSessions = sessionsByUser[username].orEmpty()
            val sessionActive = userSessions.any { it["active"] == "true" || it["till-time"].isNullOrBlank() }

            val downloadUsed = parseNonNegativeLong(row["download-used"]).takeIf { it > 0L }
                ?: userSessions.fold(0L) { acc, s ->
                    val v = parseNonNegativeLong(s["download"])
                    if (Long.MAX_VALUE - acc < v) Long.MAX_VALUE else acc + v
                }
            val uploadUsed = parseNonNegativeLong(row["upload-used"]).takeIf { it > 0L }
                ?: userSessions.fold(0L) { acc, s ->
                    val v = parseNonNegativeLong(s["upload"])
                    if (Long.MAX_VALUE - acc < v) Long.MAX_VALUE else acc + v
                }
            val uptimeUsed = parseRouterOsDurationSeconds(row["uptime-used"]).takeIf { it > 0L }
                ?: userSessions.fold(0L) { acc, s -> acc + parseRouterOsDurationSeconds(s["uptime"]) }

            val disabled = row["disabled"] == "true"
            val stateHint = when {
                actualProfile.isNotBlank() && uptimeUsed > 0L -> "running-active"
                actualProfile.isNotBlank() -> "waiting"
                uptimeUsed > 0L || downloadUsed > 0L || uploadUsed > 0L -> "used"
                else -> ""
            }

            UserManagerUser(
                id = row[".id"].orEmpty(),
                username = username,
                profile = actualProfile.ifBlank { "بدون باقة" },
                profileState = stateHint,
                customer = row["customer"].orEmpty(),
                sharedUsers = row["shared-users"].orEmpty(),
                uptimeSeconds = uptimeUsed,
                bytesIn = uploadUsed,
                bytesOut = downloadUsed,
                disabled = disabled,
                comment = row["comment"].orEmpty(),
                isOnline = sessionActive || username in hotspotActiveUsernames,
                version = UserManagerVersion.V6
            )
        }
    }
}
