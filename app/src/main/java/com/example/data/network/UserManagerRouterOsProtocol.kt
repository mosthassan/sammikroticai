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

@Keep
data class ProfileFilterCounts(
    val allCount: Int,
    val countByProfile: Map<String, Int>
)

/**
 * Pure, unit-testable MikroTik User Manager protocol engine supporting both
 * RouterOS v7 (`/user-manager`) and RouterOS v6 (`/tool/user-manager`).
 */
object UserManagerRouterOsProtocol {

    const val HOTSPOT_USER_PROPLIST =
        ".id,name,profile,uptime,bytes-in,bytes-out,limit-bytes-total,limit-uptime,comment"
    const val HOTSPOT_ACTIVE_PROPLIST = "user"

    const val V7_PROFILE_CHECK_PROPLIST = ".id,name"
    const val V7_USER_PROPLIST = ".id,name,username,group,shared-users,disabled,comment"
    const val V7_USER_PROFILE_PROPLIST = ".id,user,profile,state"
    const val V7_SESSION_PROPLIST = "user,active,uptime,upload,download"

    const val V6_PROFILE_CHECK_PROPLIST = ".id,name"
    const val V6_USER_PROPLIST =
        ".id,username,name,customer,actual-profile,shared-users,download-used,upload-used,uptime-used,disabled,comment"
    const val V6_SESSION_PROPLIST = "user,active,till-time,uptime,upload,download"

    fun buildHotspotUsersPrintWords(): List<String> = listOf(
        "/ip/hotspot/user/print",
        "=.proplist=$HOTSPOT_USER_PROPLIST"
    )

    fun buildHotspotActivePrintWords(): List<String> = listOf(
        "/ip/hotspot/active/print",
        "=.proplist=$HOTSPOT_ACTIVE_PROPLIST"
    )

    fun buildProfileCheckWords(version: UserManagerVersion): List<String> =
        if (version == UserManagerVersion.V7) {
            listOf("/user-manager/profile/print", "=.proplist=$V7_PROFILE_CHECK_PROPLIST")
        } else {
            listOf("/tool/user-manager/profile/print", "=.proplist=$V6_PROFILE_CHECK_PROPLIST")
        }

    fun buildV7UsersPrintWords(): List<String> = listOf(
        "/user-manager/user/print",
        "=.proplist=$V7_USER_PROPLIST"
    )

    fun buildV7UserProfilesPrintWords(): List<String> = listOf(
        "/user-manager/user-profile/print",
        "=.proplist=$V7_USER_PROFILE_PROPLIST"
    )

    fun buildV7ActiveSessionsPrintWords(): List<String> = listOf(
        "/user-manager/session/print",
        "?active=true",
        "=.proplist=$V7_SESSION_PROPLIST"
    )

    fun buildV6UsersPrintWords(): List<String> = listOf(
        "/tool/user-manager/user/print",
        "=.proplist=$V6_USER_PROPLIST"
    )

    fun buildV6ActiveSessionsPrintWords(): List<String> = listOf(
        "/tool/user-manager/session/print",
        "?active=true",
        "=.proplist=$V6_SESSION_PROPLIST"
    )

    fun isPackageMissingError(rawMessage: String?): Boolean {
        val msg = rawMessage?.lowercase().orEmpty()
        return msg.contains("no such command") ||
            msg.contains("bad command") ||
            msg.contains("unknown command") ||
            msg.contains("package is not installed")
    }

    fun isPermissionDeniedError(rawMessage: String?): Boolean {
        val msg = rawMessage?.lowercase().orEmpty()
        return msg.contains("not enough permissions") ||
            msg.contains("permission denied") ||
            msg.contains("insufficient permissions") ||
            msg.contains("access denied")
    }

    fun isTimeoutError(rawMessage: String?): Boolean {
        val msg = rawMessage?.lowercase().orEmpty()
        return msg.contains("timeout") ||
            msg.contains("timed out") ||
            rawMessage.orEmpty().contains("انتهت المهلة")
    }

    fun isDefinitiveRouterError(rawMessage: String?): Boolean =
        isPackageMissingError(rawMessage) || isPermissionDeniedError(rawMessage)

    fun formatUserManagerErrorArabic(
        rawMessage: String?,
        versionHint: UserManagerVersion? = null
    ): String {
        val versionSuffix = when (versionHint) {
            UserManagerVersion.V7 -> " (RouterOS v7)"
            UserManagerVersion.V6 -> " (RouterOS v6)"
            null -> ""
        }
        val clean = rawMessage?.trim().orEmpty()
        return when {
            isPackageMissingError(clean) ->
                "حزمة User Manager غير مثبّتة أو غير مفعّلة على هذا الراوتر$versionSuffix."
            isPermissionDeniedError(clean) ->
                "حساب الاتصال بالراوتر لا يملك صلاحيات كافية لقراءة بيانات User Manager$versionSuffix."
            isTimeoutError(clean) ->
                "انتهت مهلة قراءة بيانات User Manager من الراوتر$versionSuffix. قد يكون عدد الجلسات أو الكروت كبيراً جداً أو الاتصال بطيئاً."
            clean.isNotBlank() ->
                "تعذر قراءة مستخدمي اليوزرمانجر من الراوتر$versionSuffix: $clean"
            else ->
                "تعذر قراءة مستخدمي اليوزرمانجر من الراوتر$versionSuffix."
        }
    }

    fun computeProfileCounts(
        availableProfiles: List<String>,
        matchingItemsProfiles: List<String>
    ): ProfileFilterCounts {
        val counts = HashMap<String, Int>(availableProfiles.size * 2 + 1)
        for (profile in availableProfiles) {
            counts[profile] = 0
        }
        for (profile in matchingItemsProfiles) {
            counts[profile] = (counts[profile] ?: 0) + 1
        }
        return ProfileFilterCounts(
            allCount = matchingItemsProfiles.size,
            countByProfile = counts
        )
    }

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
            val sessionActive = userSessions.any {
                it["active"] == "true" || (it.containsKey("till-time") && it["till-time"].isNullOrBlank())
            }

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
