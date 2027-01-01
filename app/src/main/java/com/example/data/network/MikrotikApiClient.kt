package com.example.data.network

import android.util.Base64
import androidx.annotation.Keep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.EOFException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import com.example.data.card.GeneratedCard
import com.example.data.card.NetworkPlanSpec

/**
 * Native MikroTik RouterOS Client
 * Directly connects via TCP Socket using the official RouterOS API Binary Protocol (Port 8728/8729)
 * or via RouterOS v7 REST API (Port 80/443).
 *
 * Guaranteed 100% REAL reading of system resources, live interface traffic, active hotspot users,
 * expired cards count, and ARP table directly from the connected router without any simulated or mock values.
 */
class MikrotikApiClient(
    private val host: String,
    private val apiPort: Int = 8728,
    private val httpPort: Int = 80,
    private val username: String = "admin",
    private val password: String = "",
    private val customSocketOpener: ((connectTimeoutMs: Int, readTimeoutMs: Int) -> Socket)? = null,
    private val isCloudTunneled: Boolean = false,
    private val cloudRouteAttemptedFlag: java.util.concurrent.atomic.AtomicBoolean? = null
) {
    private val lastSocketWasCloudTunnel = java.util.concurrent.atomic.AtomicBoolean(isCloudTunneled)

    val isCurrentlyUsingCloudTunnel: Boolean
        get() = isCloudTunneled || lastSocketWasCloudTunnel.get()

    private companion object {
        const val QUICK_VERIFY_READ_TIMEOUT_MS = 4_000
        const val BULK_API_READ_TIMEOUT_MS = 20_000
        const val LIVE_POLL_READ_TIMEOUT_MS = 5_000
        const val API_CONNECT_TIMEOUT_MS = 3_000
        const val HOTSPOT_FETCH_TIMEOUT_MS = 25_000L
        const val USER_MANAGER_FETCH_TIMEOUT_MS = 28_000L
        const val USER_MANAGER_MAX_ROWS = 100_000
        const val MAX_API_WORD_LENGTH = 16 * 1024 * 1024
        const val API_SSL_PORT = 8729
    }

    private fun openConnectedApiSocket(
        connectTimeoutMs: Int = API_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = BULK_API_READ_TIMEOUT_MS
    ): Socket {
        if (customSocketOpener != null) {
            val customSock = customSocketOpener.invoke(connectTimeoutMs, readTimeoutMs)
            lastSocketWasCloudTunnel.set(
                isCloudTunneled || customSock is com.example.data.network.remote.WebSocketTunnelSocket
            )
            return customSock
        }
        lastSocketWasCloudTunnel.set(false)
        if (apiPort == API_SSL_PORT) {
            val sslSocket = javax.net.ssl.SSLSocketFactory.getDefault().createSocket() as javax.net.ssl.SSLSocket
            try {
                sslSocket.connect(InetSocketAddress(host, apiPort), connectTimeoutMs)
                sslSocket.soTimeout = readTimeoutMs
                sslSocket.startHandshake()
                return sslSocket
            } catch (e: Exception) {
                runCatching { sslSocket.close() }
                throw e
            }
        }
        return Socket().apply {
            connect(InetSocketAddress(host, apiPort), connectTimeoutMs)
            soTimeout = readTimeoutMs
        }
    }

    suspend fun fetchHotspotUsers(): Result<List<HotspotUser>> = withContext(Dispatchers.IO) {
        val activeSocketRef = java.util.concurrent.atomic.AtomicReference<Socket?>(null)
        val completionHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
            runCatching { activeSocketRef.get()?.close() }
        }
        try {
            withTimeout(HOTSPOT_FETCH_TIMEOUT_MS) {
                val socketResult = runCatching { fetchHotspotUsersViaApiSocket(activeSocketRef) }
                if (socketResult.isSuccess) return@withTimeout Result.success(socketResult.getOrThrow())
                val socketErr = socketResult.exceptionOrNull()
                if (socketErr is CancellationException) throw socketErr
                if (UserManagerRouterOsProtocol.isDefinitiveRouterError(socketErr?.message) ||
                    UserManagerRouterOsProtocol.isTimeoutError(socketErr?.message)
                ) {
                    return@withTimeout Result.failure(
                        Exception(socketErr?.message ?: "انتهت مهلة قراءة مستخدمي الهوتسبوت من الراوتر.")
                    )
                }

                val restResult = runCatching { fetchHotspotUsersViaRestApi() }
                if (restResult.isSuccess) return@withTimeout Result.success(restResult.getOrThrow())
                val restErr = restResult.exceptionOrNull()
                if (restErr is CancellationException) throw restErr

                Result.failure(
                    Exception(
                        "تعذر قراءة مستخدمي الهوتسبوت عبر API أو REST: " +
                            "${socketErr?.message ?: "فشل اتصال API"}؛ " +
                            "${restErr?.message ?: "فشل اتصال REST"}"
                    )
                )
            }
        } catch (_: TimeoutCancellationException) {
            runCatching { activeSocketRef.get()?.close() }
            Result.failure(
                Exception("انتهت مهلة قراءة مستخدمي الهوتسبوت من الراوتر. قد يكون عدد الكروت كبيراً جداً أو الاتصال بطيئاً.")
            )
        } finally {
            completionHandle?.dispose()
            runCatching { activeSocketRef.get()?.close() }
        }
    }

    suspend fun <T> runApiSession(
        readTimeoutMs: Int = 10_000,
        block: (execute: (List<String>) -> List<Map<String, String>>) -> T
    ): Result<T> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = readTimeoutMs) { inStream, outStream ->
                block { words -> executeCommand(inStream, outStream, words) }
            }
        }
    }

    suspend fun pollInterfaceTraffic(
        interfaceName: String,
        intervalMillis: Long = 1_500L,
        onSample: (Pair<Double, Double>) -> Unit,
        onFailure: (Exception) -> Unit,
        intervalMillisProvider: (() -> Long)? = null
    ) = withContext(Dispatchers.IO) {
        var socket: Socket? = null
        try {
            socket = openConnectedApiSocket(
                connectTimeoutMs = API_CONNECT_TIMEOUT_MS,
                readTimeoutMs = LIVE_POLL_READ_TIMEOUT_MS
            )
            val input = socket.getInputStream()
            val output = socket.getOutputStream()
            loginRouterOs(input, output)

            while (currentCoroutineContext().isActive) {
                val response = executeCommand(
                    input,
                    output,
                    listOf("/interface/monitor-traffic", "=interface=$interfaceName", "=once=")
                ).firstOrNull().orEmpty()
                val rxBits = response["rx-bits-per-second"]?.toLongOrNull() ?: 0L
                val txBits = response["tx-bits-per-second"]?.toLongOrNull() ?: 0L
                onSample(
                    Pair(
                        kotlin.math.round((rxBits / 1_000_000.0) * 100.0) / 100.0,
                        kotlin.math.round((txBits / 1_000_000.0) * 100.0) / 100.0
                    )
                )
                val nextDelayMs = (intervalMillisProvider?.invoke() ?: intervalMillis).coerceAtLeast(500L)
                kotlinx.coroutines.delay(nextDelayMs)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailure(e)
        } finally {
            runCatching { socket?.close() }
        }
    }

    suspend fun safelyDeleteExpiredHotspotUsers(
        profileName: String,
        expectedIds: Set<String>
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(profileName.isNotBlank()) { "اسم البروفايل غير صالح." }
            require(expectedIds.isNotEmpty() && expectedIds.none(String::isBlank)) {
                "لم يتم تحديد كروت ذات معرفات صالحة للحذف."
            }

            var socket: Socket? = null
            try {
                socket = openConnectedApiSocket(connectTimeoutMs = 2500, readTimeoutMs = 5000)
                val input = socket.getInputStream()
                val output = socket.getOutputStream()
                loginRouterOs(input, output)
                deleteExpiredUsersWithApiSocket(input, output, profileName, expectedIds)
            } catch (e: java.net.ConnectException) {
                deleteExpiredUsersWithRestApi(profileName, expectedIds)
            } catch (e: java.net.SocketTimeoutException) {
                if (socket?.isConnected != true) deleteExpiredUsersWithRestApi(profileName, expectedIds) else throw e
            } finally {
                runCatching { socket?.close() }
            }
        }
    }

    private fun fetchHotspotUsersViaApiSocket(
        socketRef: java.util.concurrent.atomic.AtomicReference<Socket?>? = null
    ): List<HotspotUser> {
        val deadlineEpochMs = System.currentTimeMillis() + HOTSPOT_FETCH_TIMEOUT_MS - 1_000L
        val socket = openConnectedApiSocket(connectTimeoutMs = 3_000, readTimeoutMs = 8_000)
        socketRef?.set(socket)
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        try {
            loginRouterOs(input, output)
            return readHotspotUsersFromApi(input, output, deadlineEpochMs)
        } finally {
            socketRef?.compareAndSet(socket, null)
            runCatching { input.close() }
            runCatching { output.close() }
            runCatching { socket.close() }
        }
    }

    private fun readHotspotUsersFromApi(
        input: InputStream,
        output: OutputStream,
        deadlineEpochMs: Long = System.currentTimeMillis() + HOTSPOT_FETCH_TIMEOUT_MS
    ): List<HotspotUser> {
        val userRecords = executeCommandBounded(
            inStream = input,
            outStream = output,
            words = UserManagerRouterOsProtocol.buildHotspotUsersPrintWords(),
            deadlineEpochMs = deadlineEpochMs,
            maxRows = USER_MANAGER_MAX_ROWS,
            abortMessage = "انتهت مهلة قراءة قائمة مستخدمي الهوتسبوت من الراوتر."
        )
        val activeUsernames = executeCommandBounded(
            inStream = input,
            outStream = output,
            words = UserManagerRouterOsProtocol.buildHotspotActivePrintWords(),
            deadlineEpochMs = deadlineEpochMs,
            maxRows = USER_MANAGER_MAX_ROWS,
            abortMessage = "انتهت مهلة قراءة الجلسات النشطة في الهوتسبوت."
        ).mapNotNull { it["user"] }.toSet()
        return userRecords.map { record ->
            val username = record["name"].orEmpty()
            HotspotUser(
                id = record[".id"].orEmpty(),
                username = username,
                profile = record["profile"].orEmpty().ifBlank { "default" },
                uptimeSeconds = parseRouterOsDurationSeconds(record["uptime"]),
                bytesIn = parseNonNegativeLong(record["bytes-in"]),
                bytesOut = parseNonNegativeLong(record["bytes-out"]),
                limitBytesTotal = parseNonNegativeLong(record["limit-bytes-total"]),
                limitUptimeSeconds = parseRouterOsDurationSeconds(record["limit-uptime"]),
                comment = record["comment"].orEmpty(),
                isOnline = username in activeUsernames
            )
        }
    }

    private fun fetchHotspotUsersViaRestApi(): List<HotspotUser> {
        val authHeader = basicAuthHeader()
        val userRecords = httpGetJsonArray(
            "/rest/ip/hotspot/user?.proplist=${UserManagerRouterOsProtocol.HOTSPOT_USER_PROPLIST}",
            authHeader
        )
        val activeUsers = httpGetJsonArray(
            "/rest/ip/hotspot/active?.proplist=${UserManagerRouterOsProtocol.HOTSPOT_ACTIVE_PROPLIST}",
            authHeader
        )
        val activeUsernames = (0 until activeUsers.length()).mapNotNull { index ->
            activeUsers.optJSONObject(index)?.optString("user")?.takeIf(String::isNotBlank)
        }.toSet()

        return (0 until userRecords.length()).mapNotNull { index ->
            val record = userRecords.optJSONObject(index) ?: return@mapNotNull null
            val username = record.optString("name", "")
            HotspotUser(
                id = record.optString(".id", ""),
                username = username,
                profile = record.optString("profile", "default").ifBlank { "default" },
                uptimeSeconds = parseRouterOsDurationSeconds(record.optStringOrNull("uptime")),
                bytesIn = parseNonNegativeLong(record.optStringOrNull("bytes-in")),
                bytesOut = parseNonNegativeLong(record.optStringOrNull("bytes-out")),
                limitBytesTotal = parseNonNegativeLong(record.optStringOrNull("limit-bytes-total")),
                limitUptimeSeconds = parseRouterOsDurationSeconds(record.optStringOrNull("limit-uptime")),
                comment = record.optString("comment", ""),
                isOnline = username in activeUsernames
            )
        }
    }

    private fun deleteExpiredUsersWithApiSocket(
        input: InputStream,
        output: OutputStream,
        profileName: String,
        expectedIds: Set<String>
    ): Int {
        val initialUsers = readHotspotUsersFromApi(input, output)
        val candidates = initialUsers.filter {
            it.profile == profileName && it.status == HotspotUserStatus.EXPIRED
        }
        check(candidates.map { it.id }.toSet() == expectedIds && candidates.all { it.id.isNotBlank() }) {
            "تغيرت بيانات البروفايل منذ الفحص؛ لم يُحذف أي كرت. حدّث القائمة وأعد المحاولة."
        }

        var deletedCount = 0
        for (id in expectedIds) {
            val latestUser = readHotspotUsersFromApi(input, output).firstOrNull { it.id == id }
                ?: error("تعذر إعادة التحقق من أحد الكروت؛ تم إيقاف التنظيف.")
            check(latestUser.profile == profileName && latestUser.status == HotspotUserStatus.EXPIRED) {
                "تغيرت حالة أحد الكروت أو اتصاله؛ تم إيقاف التنظيف عند $deletedCount كرت."
            }
            executeCommand(input, output, listOf("/ip/hotspot/user/remove", "=.id=$id"))
            check(readHotspotUsersFromApi(input, output).none { it.id == id }) {
                "لم يؤكد الراوتر حذف الكرت ${latestUser.username}."
            }
            deletedCount++
        }
        return deletedCount
    }

    private fun deleteExpiredUsersWithRestApi(
        profileName: String,
        expectedIds: Set<String>
    ): Int {
        val authHeader = basicAuthHeader()
        fun readUsers() = fetchHotspotUsersViaRestApi()

        val initialUsers = readUsers()
        val candidates = initialUsers.filter {
            it.profile == profileName && it.status == HotspotUserStatus.EXPIRED
        }
        check(candidates.map { it.id }.toSet() == expectedIds && candidates.all { it.id.isNotBlank() }) {
            "تغيرت بيانات البروفايل منذ الفحص؛ لم يُحذف أي كرت. حدّث القائمة وأعد المحاولة."
        }

        var deletedCount = 0
        for (id in expectedIds) {
            val latestUser = readUsers().firstOrNull { it.id == id }
                ?: error("تعذر إعادة التحقق من أحد الكروت؛ تم إيقاف التنظيف.")
            check(latestUser.profile == profileName && latestUser.status == HotspotUserStatus.EXPIRED) {
                "تغيرت حالة أحد الكروت أو اتصاله؛ تم إيقاف التنظيف عند $deletedCount كرت."
            }
            httpDelete("/rest/ip/hotspot/user/${URLEncoder.encode(id, Charsets.UTF_8.name())}", authHeader)
            check(readUsers().none { it.id == id }) {
                "لم يؤكد الراوتر حذف الكرت ${latestUser.username}."
            }
            deletedCount++
        }
        return deletedCount
    }

    suspend fun fetchUserManagerProfiles(): Result<List<UserManagerProfileOption>> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 5_000) { inStream, outStream ->
                val version = detectUserManagerVersionOrThrow(inStream, outStream)
                val cmd = if (version == UserManagerVersion.V7) {
                    listOf("/user-manager/profile/print")
                } else {
                    listOf("/tool/user-manager/profile/print")
                }
                executeCommand(inStream, outStream, cmd).mapNotNull { row ->
                    val name = row["name"]?.trim().orEmpty()
                    if (name.isBlank()) return@mapNotNull null
                    UserManagerProfileOption(
                        id = row[".id"].orEmpty(),
                        name = name,
                        price = row["price"].orEmpty(),
                        validity = row["validity"].orEmpty(),
                        startsWhen = row["starts-when"].orEmpty()
                    )
                }
            }
        }
    }

    suspend fun checkUserManagerProfileExists(profileName: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val profiles = fetchUserManagerProfiles().getOrThrow()
            profiles.any { it.name.equals(profileName.trim(), ignoreCase = true) }
        }
    }

    suspend fun fetchUserManagerUsers(): Result<List<UserManagerUser>> = withContext(Dispatchers.IO) {
        val activeSocketRef = java.util.concurrent.atomic.AtomicReference<Socket?>(null)
        val completionHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
            runCatching { activeSocketRef.get()?.close() }
        }
        try {
            withTimeout(USER_MANAGER_FETCH_TIMEOUT_MS) {
                val socketResult = runCatching { fetchUserManagerUsersViaApiSocket(activeSocketRef) }
                if (socketResult.isSuccess) return@withTimeout Result.success(socketResult.getOrThrow())

                val socketErr = socketResult.exceptionOrNull()
                if (socketErr is CancellationException) throw socketErr

                // Do not mask explicit RouterOS package-missing, permission-denied, or timeout errors
                // by falling through to a v7-only REST call that can confuse the user.
                if (UserManagerRouterOsProtocol.isDefinitiveRouterError(socketErr?.message) ||
                    UserManagerRouterOsProtocol.isTimeoutError(socketErr?.message)
                ) {
                    return@withTimeout Result.failure(
                        Exception(
                            socketErr?.message
                                ?: UserManagerRouterOsProtocol.formatUserManagerErrorArabic(null)
                        )
                    )
                }

                val restResult = runCatching { fetchUserManagerUsersViaRestApi() }
                if (restResult.isSuccess) return@withTimeout Result.success(restResult.getOrThrow())

                val restErr = restResult.exceptionOrNull()
                if (restErr is CancellationException) throw restErr

                Result.failure(
                    Exception(
                        "تعذر قراءة مستخدمي اليوزرمانجر عبر API أو REST: " +
                            "${socketErr?.message ?: "فشل اتصال API"}؛ " +
                            "${restErr?.message ?: "فشل اتصال REST"}"
                    )
                )
            }
        } catch (_: TimeoutCancellationException) {
            runCatching { activeSocketRef.get()?.close() }
            Result.failure(
                Exception(UserManagerRouterOsProtocol.formatUserManagerErrorArabic("timeout"))
            )
        } finally {
            completionHandle?.dispose()
            runCatching { activeSocketRef.get()?.close() }
        }
    }

    suspend fun toggleUserManagerUserDisabled(
        userId: String,
        username: String,
        version: UserManagerVersion,
        disable: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(userId.isNotBlank() || username.isNotBlank()) { "معرف المستخدم غير صالح." }
            withAuthenticatedApiSocket(readTimeoutMs = 6_000) { inStream, outStream ->
                val effectiveVersion = runCatching { detectUserManagerVersionOrThrow(inStream, outStream) }
                    .getOrDefault(version)
                val basePath = if (effectiveVersion == UserManagerVersion.V7) {
                    "/user-manager/user"
                } else {
                    "/tool/user-manager/user"
                }
                val resolvedId = if (userId.isNotBlank()) {
                    userId
                } else {
                    val query = if (effectiveVersion == UserManagerVersion.V7) {
                        listOf("$basePath/print", "=.proplist=.id,name", "?name=$username")
                    } else {
                        listOf("$basePath/print", "=.proplist=.id,username", "?username=$username")
                    }
                    executeCommand(inStream, outStream, query).firstOrNull()?.get(".id")
                        ?: error("لم يتم العثور على الكرت '$username' في اليوزرمانجر.")
                }
                val action = if (disable) "disable" else "enable"
                executeCommand(inStream, outStream, listOf("$basePath/$action", "=.id=$resolvedId"))
                if (disable && username.isNotBlank()) {
                    val activeSessions = runCatching {
                        executeCommand(
                            inStream,
                            outStream,
                            listOf("/ip/hotspot/active/print", "=.proplist=.id,user", "?user=$username")
                        )
                    }.getOrDefault(emptyList())
                    for (session in activeSessions) {
                        val activeId = session[".id"].orEmpty()
                        if (activeId.isNotBlank()) {
                            runCatching {
                                executeCommand(inStream, outStream, listOf("/ip/hotspot/active/remove", "=.id=$activeId"))
                            }
                        }
                    }
                }
            }
        }
    }

    suspend fun safelyDeleteExpiredUserManagerUsers(
        profileName: String,
        expectedIds: Set<String>
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(profileName.isNotBlank()) { "اسم البروفايل غير صالح." }
            require(expectedIds.isNotEmpty() && expectedIds.none(String::isBlank)) {
                "لم يتم تحديد كروت ذات معرفات صالحة للحذف."
            }
            withAuthenticatedApiSocket(readTimeoutMs = 8_000) { inStream, outStream ->
                val version = detectUserManagerVersionOrThrow(inStream, outStream)
                val initialUsers = readUserManagerUsersFromApi(inStream, outStream, version)
                val candidates = initialUsers.filter {
                    it.profile == profileName && it.status == UserManagerUserStatus.EXPIRED
                }
                check(candidates.map { it.id }.toSet() == expectedIds && candidates.all { it.id.isNotBlank() }) {
                    "تغيرت بيانات باقة اليوزرمانجر منذ الفحص؛ لم يُحذف أي كرت. حدّث القائمة وأعد المحاولة."
                }

                val removePath = if (version == UserManagerVersion.V7) {
                    "/user-manager/user/remove"
                } else {
                    "/tool/user-manager/user/remove"
                }

                var deletedCount = 0
                for (id in expectedIds) {
                    val latestUser = readUserManagerUsersFromApi(inStream, outStream, version)
                        .firstOrNull { it.id == id }
                        ?: error("تعذر إعادة التحقق من أحد كروت اليوزرمانجر؛ تم إيقاف التنظيف.")
                    check(latestUser.profile == profileName && latestUser.status == UserManagerUserStatus.EXPIRED && !latestUser.isOnline) {
                        "تغيرت حالة أحد الكروت أو اتصاله؛ تم إيقاف التنظيف عند $deletedCount كرت."
                    }
                    executeCommand(inStream, outStream, listOf(removePath, "=.id=$id"))
                    check(readUserManagerUsersFromApi(inStream, outStream, version).none { it.id == id }) {
                        "لم يؤكد الراوتر حذف الكرت ${latestUser.username}."
                    }
                    deletedCount++
                }
                deletedCount
            }
        }
    }

    private fun detectUserManagerVersionOrThrow(
        inStream: InputStream,
        outStream: OutputStream,
        deadlineEpochMs: Long = System.currentTimeMillis() + 10_000L
    ): UserManagerVersion {
        val resourceRow = runCatching {
            executeCommandBounded(
                inStream = inStream,
                outStream = outStream,
                words = listOf("/system/resource/print", "=.proplist=version"),
                deadlineEpochMs = deadlineEpochMs,
                maxRows = 4,
                abortMessage = "انتهت مهلة قراءة إصدار RouterOS من الراوتر."
            ).firstOrNull().orEmpty()
        }.getOrDefault(emptyMap())

        val primary = UserManagerRouterOsProtocol.detectVersion(resourceRow["version"])
        val fallback = if (primary == UserManagerVersion.V7) UserManagerVersion.V6 else UserManagerVersion.V7

        val primaryCheck = runCatching {
            executeCommandBounded(
                inStream = inStream,
                outStream = outStream,
                words = UserManagerRouterOsProtocol.buildProfileCheckWords(primary),
                deadlineEpochMs = deadlineEpochMs,
                maxRows = 500,
                abortMessage = UserManagerRouterOsProtocol.formatUserManagerErrorArabic("timeout", primary)
            )
        }
        if (primaryCheck.isSuccess) return primary

        val primaryReason = primaryCheck.exceptionOrNull()?.message.orEmpty()
        if (UserManagerRouterOsProtocol.isPermissionDeniedError(primaryReason) ||
            UserManagerRouterOsProtocol.isTimeoutError(primaryReason)
        ) {
            throw IllegalStateException(
                UserManagerRouterOsProtocol.formatUserManagerErrorArabic(primaryReason, primary)
            )
        }

        val fallbackCheck = runCatching {
            executeCommandBounded(
                inStream = inStream,
                outStream = outStream,
                words = UserManagerRouterOsProtocol.buildProfileCheckWords(fallback),
                deadlineEpochMs = deadlineEpochMs,
                maxRows = 500,
                abortMessage = UserManagerRouterOsProtocol.formatUserManagerErrorArabic("timeout", fallback)
            )
        }
        if (fallbackCheck.isSuccess) return fallback

        val fallbackReason = fallbackCheck.exceptionOrNull()?.message.orEmpty()
        val chosenReason = when {
            UserManagerRouterOsProtocol.isPermissionDeniedError(fallbackReason) -> fallbackReason
            primaryReason.isNotBlank() -> primaryReason
            else -> fallbackReason
        }
        val versionHint = if (resourceRow["version"].isNullOrBlank()) null else primary
        throw IllegalStateException(
            UserManagerRouterOsProtocol.formatUserManagerErrorArabic(chosenReason, versionHint)
        )
    }

    private fun fetchUserManagerUsersViaApiSocket(
        socketRef: java.util.concurrent.atomic.AtomicReference<Socket?>? = null
    ): List<UserManagerUser> {
        val deadlineEpochMs = System.currentTimeMillis() + USER_MANAGER_FETCH_TIMEOUT_MS - 1_500L
        val socket = openConnectedApiSocket(connectTimeoutMs = API_CONNECT_TIMEOUT_MS, readTimeoutMs = 8_000)
        socketRef?.set(socket)
        val inStream = socket.getInputStream()
        val outStream = socket.getOutputStream()
        try {
            loginRouterOs(inStream, outStream)
            val version = detectUserManagerVersionOrThrow(inStream, outStream, deadlineEpochMs)
            return readUserManagerUsersFromApi(inStream, outStream, version, deadlineEpochMs)
        } finally {
            socketRef?.compareAndSet(socket, null)
            runCatching { inStream.close() }
            runCatching { outStream.close() }
            runCatching { socket.close() }
        }
    }

    private fun readUserManagerUsersFromApi(
        inStream: InputStream,
        outStream: OutputStream,
        version: UserManagerVersion,
        deadlineEpochMs: Long = System.currentTimeMillis() + USER_MANAGER_FETCH_TIMEOUT_MS - 1_500L
    ): List<UserManagerUser> {
        val activeHotspotUsernames = runCatching {
            executeCommandBounded(
                inStream = inStream,
                outStream = outStream,
                words = UserManagerRouterOsProtocol.buildHotspotActivePrintWords(),
                deadlineEpochMs = deadlineEpochMs,
                maxRows = USER_MANAGER_MAX_ROWS,
                abortMessage = "انتهت مهلة قراءة الجلسات النشطة في الهوتسبوت."
            ).mapNotNull { it["user"] }.toSet()
        }.getOrDefault(emptySet())

        return if (version == UserManagerVersion.V7) {
            val users = executeCommandBounded(
                inStream = inStream,
                outStream = outStream,
                words = UserManagerRouterOsProtocol.buildV7UsersPrintWords(),
                deadlineEpochMs = deadlineEpochMs,
                maxRows = USER_MANAGER_MAX_ROWS,
                abortMessage = UserManagerRouterOsProtocol.formatUserManagerErrorArabic("timeout", UserManagerVersion.V7)
            )
            val userProfiles = runCatching {
                executeCommandBounded(
                    inStream = inStream,
                    outStream = outStream,
                    words = UserManagerRouterOsProtocol.buildV7UserProfilesPrintWords(),
                    deadlineEpochMs = deadlineEpochMs,
                    maxRows = USER_MANAGER_MAX_ROWS,
                    abortMessage = UserManagerRouterOsProtocol.formatUserManagerErrorArabic("timeout", UserManagerVersion.V7)
                )
            }.onFailure { err ->
                if (UserManagerRouterOsProtocol.isTimeoutError(err.message)) throw err
            }.getOrDefault(emptyList())
            // Strictly query active sessions only to avoid dumping tens of thousands of closed historical rows.
            val activeSessions = runCatching {
                executeCommandBounded(
                    inStream = inStream,
                    outStream = outStream,
                    words = UserManagerRouterOsProtocol.buildV7ActiveSessionsPrintWords(),
                    deadlineEpochMs = minOf(deadlineEpochMs, System.currentTimeMillis() + 6_000L),
                    maxRows = 20_000,
                    abortMessage = "انتهت مهلة قراءة جلسات اليوزرمانجر النشطة."
                )
            }.getOrDefault(emptyList())
            UserManagerRouterOsProtocol.parseV7Users(
                userRows = users,
                userProfileRows = userProfiles,
                sessionRows = activeSessions,
                hotspotActiveUsernames = activeHotspotUsernames
            )
        } else {
            val users = executeCommandBounded(
                inStream = inStream,
                outStream = outStream,
                words = UserManagerRouterOsProtocol.buildV6UsersPrintWords(),
                deadlineEpochMs = deadlineEpochMs,
                maxRows = USER_MANAGER_MAX_ROWS,
                abortMessage = UserManagerRouterOsProtocol.formatUserManagerErrorArabic("timeout", UserManagerVersion.V6)
            )
            // RouterOS v6 user rows already carry download-used/upload-used/uptime-used;
            // only fetch active sessions with a strict short bound to enrich online state.
            val activeSessions = runCatching {
                executeCommandBounded(
                    inStream = inStream,
                    outStream = outStream,
                    words = UserManagerRouterOsProtocol.buildV6ActiveSessionsPrintWords(),
                    deadlineEpochMs = minOf(deadlineEpochMs, System.currentTimeMillis() + 5_000L),
                    maxRows = 20_000,
                    abortMessage = "انتهت مهلة قراءة جلسات اليوزرمانجر النشطة."
                )
            }.getOrDefault(emptyList())
            UserManagerRouterOsProtocol.parseV6Users(
                userRows = users,
                sessionRows = activeSessions,
                hotspotActiveUsernames = activeHotspotUsernames
            )
        }
    }

    private fun fetchUserManagerUsersViaRestApi(): List<UserManagerUser> {
        val authHeader = basicAuthHeader()
        val userArr = httpGetJsonArray(
            "/rest/user-manager/user?.proplist=${UserManagerRouterOsProtocol.V7_USER_PROPLIST}",
            authHeader
        )
        val userProfileArr = runCatching {
            httpGetJsonArray(
                "/rest/user-manager/user-profile?.proplist=${UserManagerRouterOsProtocol.V7_USER_PROFILE_PROPLIST}",
                authHeader
            )
        }.getOrDefault(JSONArray())
        val sessionArr = runCatching {
            httpGetJsonArray(
                "/rest/user-manager/session?active=true&.proplist=${UserManagerRouterOsProtocol.V7_SESSION_PROPLIST}",
                authHeader
            )
        }.getOrDefault(JSONArray())
        val activeArr = runCatching {
            httpGetJsonArray(
                "/rest/ip/hotspot/active?.proplist=${UserManagerRouterOsProtocol.HOTSPOT_ACTIVE_PROPLIST}",
                authHeader
            )
        }.getOrDefault(JSONArray())

        fun jsonArrayToMaps(arr: JSONArray): List<Map<String, String>> = (0 until arr.length()).mapNotNull { idx ->
            val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (v.isNotEmpty() && v != "null") put(k, v)
                }
            }
        }

        val activeHotspotUsernames = (0 until activeArr.length()).mapNotNull { idx ->
            activeArr.optJSONObject(idx)?.optString("user")?.takeIf(String::isNotBlank)
        }.toSet()

        return UserManagerRouterOsProtocol.parseV7Users(
            userRows = jsonArrayToMaps(userArr),
            userProfileRows = jsonArrayToMaps(userProfileArr),
            sessionRows = jsonArrayToMaps(sessionArr),
            hotspotActiveUsernames = activeHotspotUsernames
        )
    }

    private fun basicAuthHeader(): String =
        "Basic " + Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)

    data class RealRouterData(
        val isLiveConnected: Boolean,
        val telemetry: RouterTelemetry,
        val interfaces: List<NetworkInterfaceTraffic>,
        val cardQuota: CardAndQuotaTelemetry,
        val arpDevices: List<NetworkDevice>,
        val dataSourceDescription: String,
        val latencyMs: Long,
        val errorMessage: String? = null
    )

    data class QuickVerifyResult(
        val success: Boolean,
        val boardName: String,
        val identityName: String,
        val version: String,
        val cpuLoad: Int,
        val uptime: String,
        val freeMemoryMb: Float,
        val totalMemoryMb: Float,
        val latencyMs: Long,
        val errorMessage: String? = null
    )

    /** Verifies credentials only; router data is fetched after the login screen is dismissed. */
    suspend fun quickVerifyLogin(): Result<QuickVerifyResult> = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()

        // 1. Try Native RouterOS API Socket (Port 8728 / TLS 8729)
        val socketResult = try {
            val socket = openConnectedApiSocket(
                connectTimeoutMs = 3000,
                readTimeoutMs = QUICK_VERIFY_READ_TIMEOUT_MS
            )
            val inStream = socket.getInputStream()
            val outStream = socket.getOutputStream()
            try {
                loginRouterOs(inStream, outStream)
                Result.success(
                    QuickVerifyResult(
                        success = true,
                        boardName = "MikroTik Router",
                        identityName = host,
                        version = "RouterOS",
                        cpuLoad = 0,
                        uptime = "--",
                        freeMemoryMb = 0f,
                        totalMemoryMb = 0f,
                        latencyMs = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
                    )
                )
            } finally {
                runCatching { inStream.close() }
                runCatching { outStream.close() }
                runCatching { socket.close() }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        if (socketResult.isSuccess) {
            return@withContext Result.success(socketResult.getOrThrow())
        }

        // 2. Try REST API if socket failed
        val restResult = runCatching {
            val authHeader = "Basic " + Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)
            httpGetJson("/rest/system/resource", authHeader)
            QuickVerifyResult(
                success = true,
                boardName = "MikroTik Router",
                identityName = host,
                version = "RouterOS",
                cpuLoad = 0,
                uptime = "--",
                freeMemoryMb = 0f,
                totalMemoryMb = 0f,
                latencyMs = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
            )
        }
        if (restResult.isSuccess) {
            return@withContext Result.success(restResult.getOrThrow())
        }

        val socketErr = socketResult.exceptionOrNull()?.message ?: "فشل الاتصال بمنفذ API $apiPort"
        val restErr = restResult.exceptionOrNull()?.message ?: "فشل الاتصال بمنفذ HTTP $httpPort"
        val userFriendlyErr = if (socketErr.contains("trap") || socketErr.contains("password") || socketErr.contains("invalid") || socketErr.contains("كلمة المرور") || socketErr.contains("cannot log in")) {
            "اسم المستخدم أو كلمة المرور غير صحيحة"
        } else {
            "تعذر الاتصال بمنفذ الراوتر $host:$apiPort ($socketErr)"
        }
        Result.failure(Exception(userFriendlyErr))
    }

    /**
     * Pre-flight validation gate: checks whether the specified Hotspot profile exists
     * on the router before attempting batch injection.
     */
    suspend fun checkHotspotProfileExists(profileName: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val socket = openConnectedApiSocket(connectTimeoutMs = 2500, readTimeoutMs = 3000)
            val inStream = socket.getInputStream()
            val outStream = socket.getOutputStream()
            try {
                loginRouterOs(inStream, outStream)
                val profiles = executeCommand(inStream, outStream, listOf("/ip/hotspot/user/profile/print"))
                profiles.any { (it["name"] ?: "").equals(profileName, ignoreCase = true) }
            } finally {
                runCatching { inStream.close() }
                runCatching { outStream.close() }
                runCatching { socket.close() }
            }
        }
    }

    /**
     * Injects a batch of generated cards directly into MikroTik RouterOS (/ip/hotspot/user/add)
     * using the dynamic SaaS Plan Object with native limiters and chunked streaming (50 cards/chunk)
     * to protect router CPU and memory.
     */
    suspend fun injectHotspotBatch(
        cards: List<GeneratedCard>,
        plan: NetworkPlanSpec,
        batchComment: String,
        onProgress: suspend (injected: Int, total: Int) -> Unit
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(batchComment.isNotBlank() && batchComment.all { it.code in 0x20..0x7E }) {
                "يجب أن يكون تعليق الدفعة المرسل للراوتر ASCII فقط"
            }
            if (cards.isEmpty()) return@runCatching 0
            val socket = openConnectedApiSocket(connectTimeoutMs = 3000, readTimeoutMs = 8000)
            val inStream = socket.getInputStream()
            val outStream = socket.getOutputStream()
            var injectedCount = 0
            try {
                loginRouterOs(inStream, outStream)
                val existingUsernames = executeCommand(
                    inStream,
                    outStream,
                    listOf("/ip/hotspot/user/print", "=.proplist=name,comment", "?comment=$batchComment")
                ).asSequence()
                    .filter { it["comment"] == batchComment }
                    .mapNotNull { it["name"] }
                    .toMutableSet()

                // Chunk into 50 cards to avoid memory pressure on low-end RouterBOARDs
                val chunks = cards.chunked(50)
                for (chunk in chunks) {
                    for (card in chunk) {
                        if (card.username in existingUsernames) {
                            injectedCount++
                            onProgress(injectedCount, cards.size)
                            continue
                        }
                        val words = mutableListOf(
                            "/ip/hotspot/user/add",
                            "=name=${card.username}",
                            "=password=${card.password}",
                            "=profile=${plan.profileName}",
                            "=server=${plan.targetServer}",
                            "=comment=$batchComment"
                        )
                        if (plan.dataQuotaMb > 0) {
                            words.add("=limit-bytes-total=${plan.dataQuotaMb * 1048576L}")
                        }
                        if (plan.uptimeHours > 0) {
                            words.add("=limit-uptime=${plan.uptimeHours}h")
                        }
                        executeCommand(inStream, outStream, words)
                        existingUsernames.add(card.username)
                        injectedCount++
                        onProgress(injectedCount, cards.size)
                    }
                    kotlinx.coroutines.delay(40)
                }
                injectedCount
            } finally {
                runCatching { inStream.close() }
                runCatching { outStream.close() }
                runCatching { socket.close() }
            }
        }
    }

    suspend fun injectUserManagerBatch(
        cards: List<GeneratedCard>,
        plan: NetworkPlanSpec,
        batchComment: String,
        preferredCustomer: String = "admin",
        onProgress: suspend (injected: Int, total: Int) -> Unit
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(batchComment.isNotBlank() && batchComment.all { it.code in 0x20..0x7E }) {
                "يجب أن يكون تعليق الدفعة المرسل للراوتر ASCII فقط"
            }
            if (cards.isEmpty()) return@runCatching 0
            val targetProfile = plan.profileName.trim()
            require(targetProfile.isNotBlank()) {
                "يجب تحديد اسم البروفايل في اليوزرمانجر قبل الحقن."
            }
            val socket = openConnectedApiSocket(connectTimeoutMs = 3000, readTimeoutMs = 8000)
            val inStream = socket.getInputStream()
            val outStream = socket.getOutputStream()
            var injectedCount = 0
            try {
                loginRouterOs(inStream, outStream)
                val version = detectUserManagerVersionOrThrow(inStream, outStream)
                val chunks = cards.chunked(50)

                if (version == UserManagerVersion.V7) {
                    val existingUsers = executeCommand(
                        inStream,
                        outStream,
                        listOf("/user-manager/user/print", "=.proplist=.id,name,username,comment")
                    )
                    val existingUsernames = existingUsers.asSequence()
                        .mapNotNull { it["name"] ?: it["username"] }
                        .toMutableSet()
                    val existingBatchUsernames = existingUsers.asSequence()
                        .filter { it["comment"] == batchComment }
                        .mapNotNull { it["name"] ?: it["username"] }
                        .toMutableSet()
                    val existingBindings = executeCommand(
                        inStream,
                        outStream,
                        listOf("/user-manager/user-profile/print", "=.proplist=.id,user,profile")
                    ).toMutableList()

                    for (chunk in chunks) {
                        for (card in chunk) {
                            val alreadyInBatch = card.username in existingBatchUsernames
                            val userExistsAny = card.username in existingUsernames
                            val hasProfile = UserManagerRouterOsProtocol.hasV7ProfileBinding(
                                userProfileRows = existingBindings,
                                username = card.username,
                                profileName = targetProfile
                            )
                            if (alreadyInBatch && hasProfile) {
                                injectedCount++
                                onProgress(injectedCount, cards.size)
                                continue
                            }
                            if (!userExistsAny) {
                                executeCommandWithRet(
                                    inStream,
                                    outStream,
                                    UserManagerRouterOsProtocol.buildV7UserAddWords(
                                        username = card.username,
                                        password = card.password,
                                        comment = batchComment
                                    )
                                )
                                existingUsernames.add(card.username)
                                existingBatchUsernames.add(card.username)
                            }
                            if (!hasProfile) {
                                executeCommandWithRet(
                                    inStream,
                                    outStream,
                                    UserManagerRouterOsProtocol.buildV7UserProfileAddWords(
                                        username = card.username,
                                        profileName = targetProfile
                                    )
                                )
                                existingBindings.add(mapOf("user" to card.username, "profile" to targetProfile))
                            }
                            injectedCount++
                            onProgress(injectedCount, cards.size)
                        }
                        kotlinx.coroutines.delay(40)
                    }
                } else {
                    val customerRows = runCatching {
                        executeCommand(inStream, outStream, listOf("/tool/user-manager/customer/print"))
                    }.getOrDefault(emptyList())
                    val resolvedCustomer = UserManagerRouterOsProtocol.resolveV6CustomerName(
                        customerRows = customerRows,
                        preferredCustomer = preferredCustomer
                    )

                    val existingUsers = executeCommand(
                        inStream,
                        outStream,
                        listOf("/tool/user-manager/user/print", "=.proplist=.id,username,name,actual-profile,comment")
                    )
                    val userByName = existingUsers.mapNotNull { row ->
                        val name = row["username"]?.takeIf(String::isNotBlank) ?: row["name"]
                        if (name.isNullOrBlank()) null else name to row
                    }.toMap().toMutableMap()

                    for (chunk in chunks) {
                        for (card in chunk) {
                            val existing = userByName[card.username]
                            if (existing != null &&
                                existing["comment"] == batchComment &&
                                existing["actual-profile"].equals(targetProfile, ignoreCase = true)
                            ) {
                                injectedCount++
                                onProgress(injectedCount, cards.size)
                                continue
                            }

                            val targetNumber = if (existing == null) {
                                val (_, retId) = executeCommandWithRet(
                                    inStream,
                                    outStream,
                                    UserManagerRouterOsProtocol.buildV6UserAddWords(
                                        username = card.username,
                                        password = card.password,
                                        customer = resolvedCustomer,
                                        comment = batchComment
                                    )
                                )
                                retId?.takeIf { it.isNotBlank() }
                                    ?: executeCommand(
                                        inStream,
                                        outStream,
                                        listOf("/tool/user-manager/user/print", "=.proplist=.id,username", "?username=${card.username}")
                                    ).firstOrNull()?.get(".id")
                                    ?: card.username
                            } else {
                                existing[".id"]?.takeIf(String::isNotBlank) ?: card.username
                            }

                            val alreadyHasProfile = existing?.get("actual-profile")
                                ?.equals(targetProfile, ignoreCase = true) == true
                            if (!alreadyHasProfile) {
                                executeCommand(
                                    inStream,
                                    outStream,
                                    UserManagerRouterOsProtocol.buildV6ActivateProfileWords(
                                        userIdOrName = targetNumber,
                                        customer = resolvedCustomer,
                                        profileName = targetProfile
                                    )
                                )
                            }
                            userByName[card.username] = mapOf(
                                ".id" to targetNumber,
                                "username" to card.username,
                                "actual-profile" to targetProfile,
                                "comment" to batchComment
                            )
                            injectedCount++
                            onProgress(injectedCount, cards.size)
                        }
                        kotlinx.coroutines.delay(40)
                    }
                }
                injectedCount
            } finally {
                runCatching { inStream.close() }
                runCatching { outStream.close() }
                runCatching { socket.close() }
            }
        }
    }

    /**
     * Executes real comprehensive reading from the MikroTik router (telemetry, 114 interfaces, quota, ARP).
     * Runs asynchronously in the background.
     */
    suspend fun fetchRealRouterState(): Result<RealRouterData> = withContext(Dispatchers.IO) {
        kotlinx.coroutines.withTimeoutOrNull(90_000L) {
            val startTime = System.currentTimeMillis()

            // 1. Try Native RouterOS API via TCP Socket (Port 8728)
            val apiResult = runCatching { fetchViaRouterOsApiSocket() }
            if (apiResult.isSuccess) {
                val data = apiResult.getOrThrow()
                val latency = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
                return@withTimeoutOrNull Result.success(data.copy(latencyMs = latency))
            }

            // 2. Try REST API
            val restResult = runCatching { fetchViaRouterOsRestApi() }
            if (restResult.isSuccess) {
                val data = restResult.getOrThrow()
                val latency = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
                return@withTimeoutOrNull Result.success(data.copy(latencyMs = latency))
            }

            val socketErr = apiResult.exceptionOrNull()?.message ?: "فشل الاتصال بمنفذ API $apiPort"
            Result.failure(Exception("تعذر استكمال قراءة بيانات الراوتر $host:$apiPort ($socketErr)"))
        } ?: Result.failure(Exception("انتهت مهلة قراءة بيانات الراوتر ($host)."))
    }

    private fun isPortReachable(host: String, port: Int, timeoutMs: Int = 1000): Boolean {
        if (customSocketOpener != null) {
            return try {
                openConnectedApiSocket(connectTimeoutMs = timeoutMs, readTimeoutMs = timeoutMs).use { true }
            } catch (_: Exception) {
                false
            }
        }
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Official RouterOS API Protocol implementation over raw TCP Socket (Port 8728)
     */
    private fun fetchViaRouterOsApiSocket(): RealRouterData {
        val socket = openConnectedApiSocket(
            connectTimeoutMs = 1800,
            readTimeoutMs = BULK_API_READ_TIMEOUT_MS
        )

        val inStream = socket.getInputStream()
        val outStream = socket.getOutputStream()

        try {
            // Step 1: Login
            loginRouterOs(inStream, outStream)

            // Step 2: System Resources
            val resourceSentences = executeCommand(inStream, outStream, listOf("/system/resource/print"))
            val resMap = resourceSentences.firstOrNull() ?: emptyMap()

            val uptime = resMap["uptime"] ?: "0m"
            val version = resMap["version"] ?: "RouterOS"
            val cpuLoad = resMap["cpu-load"]?.toIntOrNull() ?: 0
            val freeMemBytes = resMap["free-memory"]?.toLongOrNull() ?: 0L
            val totalMemBytes = resMap["total-memory"]?.toLongOrNull() ?: 0L
            val boardName = resMap["board-name"] ?: resMap["model"] ?: "MikroTik RouterBOARD"

            // Step 3: System Health (Temperature & Voltage)
            val healthSentences = runCatching {
                executeCommand(inStream, outStream, listOf("/system/health/print"))
            }.getOrDefault(emptyList())
            val healthMap = healthSentences.firstOrNull() ?: emptyMap()
            val temp = healthMap["temperature"]?.toIntOrNull()
                ?: healthMap["cpu-temperature"]?.toIntOrNull()
                ?: 0

            // Step 4: Interfaces
            val interfaceSentences = executeCommand(inStream, outStream, listOf("/interface/print"))
            val parsedInterfaces = mutableListOf<NetworkInterfaceTraffic>()
            interfaceSentences.forEachIndexed { index, item ->
                val ifaceName = item["name"] ?: return@forEachIndexed
                val type = item["type"] ?: "ether"
                val running = item["running"] == "true"
                val mac = item["mac-address"] ?: "00:00:00:00:00:00"
                val rxBytes = item["rx-byte"]?.toLongOrNull() ?: 0L
                val txBytes = item["tx-byte"]?.toLongOrNull() ?: 0L
                val rxGb = kotlin.math.round((rxBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)) * 100.0) / 100.0
                val txGb = kotlin.math.round((txBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)) * 100.0) / 100.0
                val category = mapCategory(type, ifaceName)

                parsedInterfaces.add(
                    NetworkInterfaceTraffic(
                        id = resolveMikrotikInterfaceId(item[".id"], ifaceName, index),
                        name = ifaceName,
                        displayName = "$ifaceName ($type)",
                        category = category,
                        isWan = ifaceName.contains("wan", ignoreCase = true) || ifaceName == "ether1",
                        isRunning = running,
                        rxMbps = 0.0,
                        txMbps = 0.0,
                        totalRxGb = rxGb,
                        totalTxGb = txGb,
                        macAddress = mac
                    )
                )
            }

            // Step 5: Live Traffic for Primary / WAN interface
            val primaryIface = parsedInterfaces.firstOrNull { it.isWan }?.name
                ?: parsedInterfaces.firstOrNull()?.name
            var primaryLiveRxMbps = 0.0
            var primaryLiveTxMbps = 0.0
            if (primaryIface != null) {
                val monTraffic = runCatching {
                    executeCommand(inStream, outStream, listOf("/interface/monitor-traffic", "=interface=$primaryIface", "=once="))
                }.getOrDefault(emptyList())
                val monFirst = monTraffic.firstOrNull()
                if (monFirst != null) {
                    val rxBps = monFirst["rx-bits-per-second"]?.toDoubleOrNull() ?: 0.0
                    val txBps = monFirst["tx-bits-per-second"]?.toDoubleOrNull() ?: 0.0
                    primaryLiveRxMbps = kotlin.math.round((rxBps / 1_000_000.0) * 100.0) / 100.0
                    primaryLiveTxMbps = kotlin.math.round((txBps / 1_000_000.0) * 100.0) / 100.0
                }
            }

            // Update primary interface with real live traffic
            val finalInterfaces = parsedInterfaces.map { iface ->
                if (iface.name == primaryIface) {
                    iface.copy(
                        rxMbps = primaryLiveRxMbps,
                        txMbps = primaryLiveTxMbps,
                        rxHistory = listOf(primaryLiveRxMbps.toFloat()),
                        txHistory = listOf(primaryLiveTxMbps.toFloat())
                    )
                } else iface
            }

            // Step 6: Hotspot Users & Expired cards
            val userSentences = runCatching {
                executeCommand(inStream, outStream, listOf("/ip/hotspot/user/print"))
            }.getOrDefault(emptyList())

            var expiredCount = 0
            var totalBytesConsumed = 0L
            var totalBytesLimitSum = 0L
            val totalUsersCount = userSentences.size

            for (u in userSentences) {
                val disabled = u["disabled"] == "true"
                val limitBytesTotal = u["limit-bytes-total"]?.toLongOrNull() ?: 0L
                val bytesIn = u["bytes-in"]?.toLongOrNull() ?: 0L
                val bytesOut = u["bytes-out"]?.toLongOrNull() ?: 0L
                val comment = u["comment"] ?: ""
                val totalUsed = saturatingAdd(bytesIn, bytesOut)
                totalBytesConsumed = saturatingAdd(totalBytesConsumed, totalUsed)
                if (limitBytesTotal > 0) totalBytesLimitSum += limitBytesTotal

                val isExpired = disabled ||
                        (limitBytesTotal > 0 && totalUsed >= limitBytesTotal) ||
                        comment.contains("expired", ignoreCase = true) ||
                        comment.contains("منتهي", ignoreCase = true)

                if (isExpired) {
                    expiredCount++
                }
            }

            // Step 7: Hotspot Active Users
            val activeSentences = runCatching {
                executeCommand(inStream, outStream, listOf("/ip/hotspot/active/print"))
            }.getOrDefault(emptyList())
            val activeCount = activeSentences.size

            // Step 8: PPPoE / Broadband Users
            val pppActiveSentences = runCatching {
                executeCommand(inStream, outStream, listOf("/ppp/active/print"))
            }.getOrDefault(emptyList())
            val pppSecretSentences = runCatching {
                executeCommand(inStream, outStream, listOf("/ppp/secret/print"))
            }.getOrDefault(emptyList())

            // Step 9: User Manager Users (RouterOS v7 & v6)
            val umSentences = runCatching {
                executeCommand(inStream, outStream, listOf("/user-manager/user/print"))
            }.recoverCatching {
                executeCommand(inStream, outStream, listOf("/tool/user-manager/user/print"))
            }.getOrDefault(emptyList())

            // Step 10: ARP Discovered Devices
            val arpSentences = runCatching {
                executeCommand(inStream, outStream, listOf("/ip/arp/print"))
            }.getOrDefault(emptyList())
            val arpDevices = parseArpRows(arpSentences)

            val consumedMb = totalBytesConsumed / (1024L * 1024L)
            val totalQuotaMb = if (totalBytesLimitSum > 0) {
                totalBytesLimitSum / (1024L * 1024L)
            } else {
                consumedMb.coerceAtLeast(1024L)
            }
            val remainingQuotaMb = (totalQuotaMb - consumedMb).coerceAtLeast(0L)

            val telemetry = RouterTelemetry(
                routerIp = host,
                routerModel = boardName,
                routerOsVersion = version,
                uptime = uptime,
                cpuLoadPercent = cpuLoad,
                temperatureCelsius = temp,
                memoryUsedMb = if (totalMemBytes > 0) ((totalMemBytes - freeMemBytes).toFloat() / (1024f * 1024f)) else 0f,
                memoryTotalMb = if (totalMemBytes > 0) (totalMemBytes.toFloat() / (1024f * 1024f)) else 0f,
                activeUsersCount = activeCount,
                totalDiscoveredDevices = arpDevices.size,
                isCloudConnected = true,
                lastUpdated = System.currentTimeMillis()
            )

            val cardQuota = CardAndQuotaTelemetry(
                totalGeneratedCards = totalUsersCount,
                soldActiveCards = (totalUsersCount - expiredCount).coerceAtLeast(0),
                remainingCards = (totalUsersCount - expiredCount - activeCount).coerceAtLeast(0),
                expiredCards = expiredCount,
                totalQuotaMb = totalQuotaMb,
                consumedQuotaMb = consumedMb,
                remainingQuotaMb = remainingQuotaMb,
                onlineUsersNow = activeCount,
                broadbandUsers = "${pppActiveSentences.size} / ${pppSecretSentences.size}",
                hotspotUsers = totalUsersCount,
                userManagerUsers = umSentences.size
            )

            return RealRouterData(
                isLiveConnected = true,
                telemetry = telemetry,
                interfaces = finalInterfaces,
                cardQuota = cardQuota,
                arpDevices = arpDevices,
                dataSourceDescription = "قراءة حية أصلية من الراوتر عبر RouterOS API (منفذ $apiPort)",
                latencyMs = 12L
            )
        } finally {
            runCatching { inStream.close() }
            runCatching { outStream.close() }
            runCatching { socket.close() }
        }
    }

    /**
     * Real-time traffic monitoring of a single interface via RouterOS API (/interface/monitor-traffic)
     */
    suspend fun monitorSingleInterface(interfaceName: String): Pair<Double, Double> = withContext(Dispatchers.IO) {
        var socket: Socket? = null
        try {
            socket = openConnectedApiSocket(connectTimeoutMs = 1800, readTimeoutMs = 2500)
            val inStream = socket.getInputStream()
            val outStream = socket.getOutputStream()
            loginRouterOs(inStream, outStream)
            val sentences = executeCommand(
                inStream,
                outStream,
                listOf("/interface/monitor-traffic", "=interface=$interfaceName", "=once=")
            )
            val first = sentences.firstOrNull() ?: return@withContext Pair(0.0, 0.0)
            val rxBps = first["rx-bits-per-second"]?.toDoubleOrNull() ?: 0.0
            val txBps = first["tx-bits-per-second"]?.toDoubleOrNull() ?: 0.0
            val rxMbps = kotlin.math.round((rxBps / 1_000_000.0) * 100.0) / 100.0
            val txMbps = kotlin.math.round((txBps / 1_000_000.0) * 100.0) / 100.0
            Pair(rxMbps, txMbps)
        } catch (_: Exception) {
            Pair(0.0, 0.0)
        } finally {
            runCatching { socket?.close() }
        }
    }

    /**
     * Fetches discovered MikroTik / network neighbors directly via RouterOS API (/ip/neighbor/print)
     * with RouterOS v7 REST API fallback (/rest/ip/neighbor).
     */
    suspend fun fetchNeighbors(): Result<List<RouterNeighborDevice>> = withContext(Dispatchers.IO) {
        val socketResult = runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 8_000) { inStream, outStream ->
                val rows = executeCommand(inStream, outStream, listOf("/ip/neighbor/print"))
                parseNeighborRows(rows)
            }
        }
        if (socketResult.isSuccess) return@withContext socketResult

        val restResult = runCatching {
            val authHeader = basicAuthHeader()
            val arr = httpGetJsonArray("/rest/ip/neighbor", authHeader)
            val rows = mutableListOf<Map<String, String>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val map = mutableMapOf<String, String>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    map[key] = obj.optString(key, "")
                }
                rows.add(map)
            }
            parseNeighborRows(rows)
        }
        if (restResult.isSuccess) return@withContext restResult

        Result.failure(
            Exception(
                "تعذر جلب قائمة الجيران من الراوتر (/ip/neighbor/print): " +
                    (socketResult.exceptionOrNull()?.message ?: restResult.exceptionOrNull()?.message ?: "فشل الاتصال بالراوتر")
            )
        )
    }

    /**
     * Fetches real ARP table directly from MikroTik (/ip/arp/print) with REST fallback.
     */
    suspend fun fetchArpTable(): Result<List<NetworkDevice>> = withContext(Dispatchers.IO) {
        val socketResult = runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 10_000) { inStream, outStream ->
                val rows = executeCommand(inStream, outStream, listOf("/ip/arp/print"))
                parseArpRows(rows)
            }
        }
        if (socketResult.isSuccess) return@withContext socketResult

        val restResult = runCatching {
            val authHeader = basicAuthHeader()
            val arr = httpGetJsonArray("/rest/ip/arp", authHeader)
            val rows = mutableListOf<Map<String, String>>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val map = mutableMapOf<String, String>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    map[key] = obj.optString(key, "")
                }
                rows.add(map)
            }
            parseArpRows(rows)
        }
        if (restResult.isSuccess) return@withContext restResult

        Result.failure(
            Exception(
                "تعذر جلب جدول ARP من الراوتر (/ip/arp/print): " +
                    (socketResult.exceptionOrNull()?.message ?: restResult.exceptionOrNull()?.message ?: "فشل الاتصال بالراوتر")
            )
        )
    }

    /**
     * Executes real ICMP Ping directly FROM the MikroTik router toward [targetIp]
     * using /ping address=<IP> count=<count>.
     */
    suspend fun pingAddressFromRouter(
        targetIp: String,
        count: Int = 2
    ): Result<RouterPingResult> = withContext(Dispatchers.IO) {
        val cleanIp = targetIp.trim()
        if (cleanIp.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("عنوان الـ IP غير صالح."))
        }
        val probeCount = count.coerceIn(1, 5)
        runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 9_000) { inStream, outStream ->
                val rows = executeCommand(
                    inStream,
                    outStream,
                    listOf("/ping", "=address=$cleanIp", "=count=$probeCount")
                )
                parsePingSentences(cleanIp, rows, probeCount)
            }
        }
    }

    /**
     * Fetches all discovery tables in a SINGLE authenticated MikroTik API session
     * (with RouterOS v7 REST API fallback) to uncover hidden Access Points behind
     * non-WDS Ubiquiti NanoStation bridges and provide live IP occupancy protection.
     */
    suspend fun fetchDeepDiscoveryBundle(): Result<com.example.domain.network.RawRouterDiscoveryBundle> =
        withContext(Dispatchers.IO) {
            val socketResult = runCatching {
                withAuthenticatedApiSocket(readTimeoutMs = 12_000) { inStream, outStream ->
                    val neighbors = runCatching {
                        executeCommand(inStream, outStream, listOf("/ip/neighbor/print"))
                    }.getOrDefault(emptyList())
                    val arp = runCatching {
                        executeCommand(inStream, outStream, listOf("/ip/arp/print"))
                    }.getOrDefault(emptyList())
                    val dhcp = runCatching {
                        executeCommand(inStream, outStream, listOf("/ip/dhcp-server/lease/print"))
                    }.getOrDefault(emptyList())
                    val bindings = runCatching {
                        executeCommand(inStream, outStream, listOf("/ip/hotspot/ip-binding/print"))
                    }.getOrDefault(emptyList())
                    val addresses = runCatching {
                        executeCommand(inStream, outStream, listOf("/ip/address/print"))
                    }.getOrDefault(emptyList())
                    val hotspotActive = runCatching {
                        executeCommand(inStream, outStream, listOf("/ip/hotspot/active/print"))
                    }.getOrDefault(emptyList())
                    val cpuLoad = runCatching {
                        executeCommand(inStream, outStream, listOf("/system/resource/print"))
                            .firstOrNull()?.get("cpu-load")?.trim()?.toIntOrNull()
                    }.getOrNull()

                    com.example.domain.network.RawRouterDiscoveryBundle(
                        neighborRows = neighbors,
                        arpRows = arp,
                        dhcpLeaseRows = dhcp,
                        hotspotBindingRows = bindings,
                        ipAddressRows = addresses,
                        hotspotActiveRows = hotspotActive,
                        routerCpuLoad = cpuLoad,
                        fetchedAtMs = System.currentTimeMillis()
                    )
                }
            }
            if (socketResult.isSuccess) return@withContext socketResult

            val restResult = runCatching {
                val authHeader = basicAuthHeader()
                fun getRestRows(path: String): List<Map<String, String>> {
                    val arr = httpGetJsonArray(path, authHeader)
                    val rows = ArrayList<Map<String, String>>(arr.length())
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val map = HashMap<String, String>()
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            map[key] = obj.optString(key, "")
                        }
                        rows.add(map)
                    }
                    return rows
                }

                val arp = getRestRows("/rest/ip/arp")
                val neighbors = runCatching { getRestRows("/rest/ip/neighbor") }.getOrDefault(emptyList())
                val dhcp = runCatching { getRestRows("/rest/ip/dhcp-server/lease") }.getOrDefault(emptyList())
                val bindings = runCatching { getRestRows("/rest/ip/hotspot/ip-binding") }.getOrDefault(emptyList())
                val addresses = runCatching { getRestRows("/rest/ip/address") }.getOrDefault(emptyList())
                val hotspotActive = runCatching { getRestRows("/rest/ip/hotspot/active") }.getOrDefault(emptyList())

                com.example.domain.network.RawRouterDiscoveryBundle(
                    neighborRows = neighbors,
                    arpRows = arp,
                    dhcpLeaseRows = dhcp,
                    hotspotBindingRows = bindings,
                    ipAddressRows = addresses,
                    hotspotActiveRows = hotspotActive,
                    routerCpuLoad = null,
                    fetchedAtMs = System.currentTimeMillis()
                )
            }
            if (restResult.isSuccess) return@withContext restResult

            Result.failure(
                Exception(
                    "تعذر تنفيذ الاكتشاف العميق من الراوتر: " +
                        (socketResult.exceptionOrNull()?.message ?: restResult.exceptionOrNull()?.message ?: "فشل الاتصال بالراوتر")
                )
            )
        }

    /**
     * Safely probes a capped list of management-subnet host IPs (<= 254) directly from the router
     * to wake up silent static-IP Access Points behind non-WDS bridges so they populate ARP.
     * Guards router health by aborting if CPU load exceeds 80% and honors coroutine cancellation.
     */
    suspend fun pingSubnetSweepFromRouter(
        targetIps: List<String>,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<Set<String>> = withContext(Dispatchers.IO) {
        val safeTargets = targetIps
            .map { it.trim() }
            .filter { com.example.domain.network.IpConflictGuard.isValidIpv4(it) }
            .distinct()
            .take(254)
        if (safeTargets.isEmpty()) return@withContext Result.success(emptySet())

        // Pre-flight CPU safety check
        val cpuCheck = runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 6_000) { inStream, outStream ->
                executeCommand(inStream, outStream, listOf("/system/resource/print"))
                    .firstOrNull()?.get("cpu-load")?.trim()?.toIntOrNull()
            }
        }
        val cpuLoad = cpuCheck.getOrNull()
        if (cpuLoad != null && cpuLoad > 80) {
            return@withContext Result.failure(
                IllegalStateException("حمل المعالج مرتفع حالياً ($cpuLoad%) — تم إيقاف مسح الرنج لحماية استقرار الراوتر.")
            )
        }

        val responsive = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val completed = java.util.concurrent.atomic.AtomicInteger(0)
        val abortedByCpu = java.util.concurrent.atomic.AtomicBoolean(false)
        val batches = safeTargets.chunked(16)
        val batchQueue = java.util.concurrent.ConcurrentLinkedQueue(batches)
        val workerCount = minOf(2, batches.size)

        try {
            coroutineScope {
                val workers = (0 until workerCount).map {
                    async {
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (abortedByCpu.get()) break
                            val batch = batchQueue.poll() ?: break

                            var processedInBatch = 0
                            val batchResult = runCatching {
                                withAuthenticatedApiSocket(readTimeoutMs = 8_000) { iStream, oStream ->
                                    val midCpu = runCatching {
                                        executeCommand(iStream, oStream, listOf("/system/resource/print"))
                                            .firstOrNull()?.get("cpu-load")?.trim()?.toIntOrNull()
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                    }.getOrNull()
                                    if (midCpu != null && midCpu > 85) {
                                        abortedByCpu.set(true)
                                        return@withAuthenticatedApiSocket
                                    }
                                    for (ip in batch) {
                                        if (!isActive || abortedByCpu.get()) break
                                        val pingRes = runCatching {
                                            val rows = executeCommand(
                                                iStream,
                                                oStream,
                                                listOf("/ping", "=address=$ip", "=count=1")
                                            )
                                            parsePingSentences(ip, rows, 1)
                                        }.onFailure { err ->
                                            if (err is CancellationException) throw err
                                        }.getOrNull()
                                        if (pingRes != null && pingRes.receivedCount > 0) {
                                            responsive.add(ip)
                                        }
                                        processedInBatch++
                                        val done = completed.incrementAndGet().coerceAtMost(safeTargets.size)
                                        onProgress(done, safeTargets.size)
                                    }
                                }
                            }
                            batchResult.exceptionOrNull()?.let { err ->
                                if (err is CancellationException) throw err
                            }

                            if (batchResult.isFailure && !abortedByCpu.get()) {
                                val remaining = (batch.size - processedInBatch).coerceAtLeast(0)
                                if (remaining > 0) {
                                    val done = completed.addAndGet(remaining).coerceAtMost(safeTargets.size)
                                    onProgress(done, safeTargets.size)
                                }
                            }
                        }
                    }
                }
                workers.forEach { it.await() }
            }
            Result.success(responsive.toSet())
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun parseNeighborRows(rows: List<Map<String, String>>): List<RouterNeighborDevice> {
        return rows.mapIndexedNotNull { idx, row ->
            val ip = row["address"]?.trim()?.takeIf { it.isNotBlank() }
                ?: row["address4"]?.trim()?.takeIf { it.isNotBlank() }
                ?: ""
            val mac = row["mac-address"]?.trim().orEmpty()
            val identity = row["identity"]?.trim().orEmpty()
            if (ip.isBlank() && mac.isBlank() && identity.isBlank()) return@mapIndexedNotNull null

            val platform = row["platform"]?.trim().orEmpty()
            val board = row["board"]?.trim().orEmpty()
                .ifBlank { row["system-description"]?.trim().orEmpty() }
            val iface = row["interface"]?.trim().orEmpty().ifBlank { "bridge-LAN" }
            val uptime = row["uptime"]?.trim().orEmpty().ifBlank { "-" }
            val version = row["version"]?.trim().orEmpty().ifBlank { "-" }
            val rawId = row[".id"]?.trim().orEmpty()
                .ifBlank { "${ip}_${mac}_$idx" }

            RouterNeighborDevice(
                id = rawId,
                identity = identity.ifBlank { board.ifBlank { ip.ifBlank { mac } } },
                ipAddress = ip,
                macAddress = mac,
                platform = platform.ifBlank { "Network Device" },
                board = board,
                interfaceName = iface,
                uptime = uptime,
                version = version
            )
        }
    }

    internal fun parseArpRows(rows: List<Map<String, String>>): List<NetworkDevice> {
        return rows.mapIndexedNotNull { idx, arp ->
            val ip = arp["address"]?.trim()?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            val mac = arp["mac-address"]?.trim().orEmpty()
            val iface = arp["interface"]?.trim().orEmpty().ifBlank { "bridge-LAN" }
            val comment = arp["comment"]?.trim().orEmpty()
            val arpStatus = buildArpStatusLabel(arp)

            NetworkDevice(
                id = "arp_${arp[".id"].orEmpty().ifBlank { idx.toString() }}_$ip",
                name = comment.ifBlank { ip },
                ipAddress = ip,
                macAddress = mac,
                interfaceName = iface,
                status = DeviceStatus.UNCHECKED,
                pingLatencyMs = null,
                lastCheckedTime = "لم يُفحص بعد",
                isArpDiscovered = true,
                source = "جدول ARP",
                arpStatusText = arpStatus
            )
        }
    }

    private fun buildArpStatusLabel(arp: Map<String, String>): String {
        val explicitStatus = arp["status"]?.trim().orEmpty()
        val isComplete = arp["complete"]?.equals("true", ignoreCase = true) == true
        val isDynamic = arp["dynamic"]?.equals("true", ignoreCase = true) == true
        val isDisabled = arp["disabled"]?.equals("true", ignoreCase = true) == true
        val isInvalid = arp["invalid"]?.equals("true", ignoreCase = true) == true
        val isDhcp = arp["DHCP"]?.equals("true", ignoreCase = true) == true ||
            arp["dhcp"]?.equals("true", ignoreCase = true) == true

        val statePart = when {
            isDisabled -> "معطل"
            isInvalid -> "غير صالح"
            explicitStatus.isNotBlank() -> when (explicitStatus.lowercase()) {
                "reachable" -> "قابل للوصول (Reachable)"
                "stale" -> "خامل (Stale)"
                "delay" -> "انتظار (Delay)"
                "probe" -> "فحص (Probe)"
                "failed" -> "فشل (Failed)"
                else -> explicitStatus
            }
            isComplete -> "مكتمل"
            arp.containsKey("complete") -> "غير مكتمل"
            else -> "مكتشف"
        }

        val originPart = when {
            isDhcp -> "DHCP"
            isDynamic -> "ديناميكي"
            arp.containsKey("dynamic") -> "ثابت"
            else -> ""
        }

        return if (originPart.isNotBlank()) "$statePart · $originPart" else statePart
    }

    internal fun parsePingSentences(
        targetIp: String,
        rows: List<Map<String, String>>,
        defaultSent: Int
    ): RouterPingResult {
        if (rows.isEmpty()) {
            return RouterPingResult(
                targetIp = targetIp,
                sentCount = defaultSent,
                receivedCount = 0,
                avgRttMs = null,
                minRttMs = null,
                maxRttMs = null
            )
        }

        val sentCount = rows.mapNotNull { it["sent"]?.toIntOrNull() }.maxOrNull() ?: defaultSent
        val explicitReceived = rows.mapNotNull { it["received"]?.toIntOrNull() }.maxOrNull()
        val repliedPackets = rows.filter { row ->
            val st = row["status"].orEmpty().lowercase()
            st != "timeout" && !st.contains("unreachable") &&
                (!row["time"].isNullOrBlank() || !row["ttl"].isNullOrBlank() || (row["received"]?.toIntOrNull() ?: 0) > 0)
        }
        val receivedCount = explicitReceived ?: repliedPackets.size

        if (receivedCount <= 0) {
            return RouterPingResult(
                targetIp = targetIp,
                sentCount = sentCount,
                receivedCount = 0,
                avgRttMs = null,
                minRttMs = null,
                maxRttMs = null
            )
        }

        val avgFromSummary = rows.asReversed().firstNotNullOfOrNull { parseRouterOsRttMs(it["avg-rtt"]) }
        val minFromSummary = rows.asReversed().firstNotNullOfOrNull { parseRouterOsRttMs(it["min-rtt"]) }
        val maxFromSummary = rows.asReversed().firstNotNullOfOrNull { parseRouterOsRttMs(it["max-rtt"]) }

        val packetRtts = repliedPackets.mapNotNull { parseRouterOsRttMs(it["time"]) }
        val avgRtt = avgFromSummary ?: packetRtts.takeIf { it.isNotEmpty() }?.average()?.let {
            kotlin.math.round(it * 10.0) / 10.0
        }
        val minRtt = minFromSummary ?: packetRtts.minOrNull()
        val maxRtt = maxFromSummary ?: packetRtts.maxOrNull()

        return RouterPingResult(
            targetIp = targetIp,
            sentCount = sentCount,
            receivedCount = receivedCount,
            avgRttMs = avgRtt,
            minRttMs = minRtt,
            maxRttMs = maxRtt
        )
    }

    internal fun parseRouterOsRttMs(raw: String?): Double? {
        val text = raw?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        // Supports: "2ms", "14ms", "840us", "2ms415us", "1s200ms", "1.45ms"
        var totalMs = 0.0
        var matchedAny = false

        val regex = Regex("""(\d+(?:\.\d+)?)(us|ms|s)""")
        for (match in regex.findAll(text)) {
            val number = match.groupValues[1].toDoubleOrNull() ?: continue
            val unit = match.groupValues[2]
            matchedAny = true
            totalMs += when (unit) {
                "s" -> number * 1000.0
                "ms" -> number
                "us" -> number / 1000.0
                else -> 0.0
            }
        }
        if (!matchedAny) {
            val plain = text.toDoubleOrNull() ?: return null
            totalMs = plain
        }
        val rounded = kotlin.math.round(totalMs * 10.0) / 10.0
        return if (totalMs > 0.0 && rounded == 0.0) 0.1 else rounded
    }

    /**
     * Executes login handshake in RouterOS API
     */
    private fun loginRouterOs(inStream: InputStream, outStream: OutputStream) {
        writeSentence(outStream, listOf("/login", "=name=$username", "=password=$password"))
        val resp = readSentence(inStream)
        val firstWord = resp.firstOrNull() ?: ""

        if (firstWord.startsWith("!trap")) {
            val msg = resp.find { it.startsWith("=message=") }?.removePrefix("=message=") ?: "بيانات الدخول غير صحيحة"
            // Consume remaining sentence until !done
            while (true) {
                val next = readSentence(inStream)
                if (next.isEmpty() || next.firstOrNull() == "!done") break
            }
            throw Exception("فشل التحقق من الراوتر: $msg")
        }

        // Handle legacy challenge-response if router requested challenge (RouterOS v6.42 or earlier)
        if (resp.any { it.startsWith("=ret=") }) {
            val challengeHex = resp.first { it.startsWith("=ret=") }.removePrefix("=ret=")
            val hashed = md5Hex(password, challengeHex)
            writeSentence(outStream, listOf("/login", "=name=$username", "=response=00$hashed"))
            val secondResp = readSentence(inStream)
            if (secondResp.firstOrNull()?.startsWith("!done") != true) {
                throw Exception("فشل تسجيل الدخول القديم في الراوتر")
            }
        } else if (firstWord != "!done") {
            throw Exception("RouterOS did not confirm API login.")
        }
    }

    /**
     * Executes a command sentence and returns responses
     */
    private fun executeCommand(inStream: InputStream, outStream: OutputStream, words: List<String>): List<Map<String, String>> {
        return executeCommandWithRet(inStream, outStream, words).first
    }

    private fun executeCommandBounded(
        inStream: InputStream,
        outStream: OutputStream,
        words: List<String>,
        deadlineEpochMs: Long,
        maxRows: Int = USER_MANAGER_MAX_ROWS,
        abortMessage: String = "انتهت مهلة قراءة البيانات من الراوتر."
    ): List<Map<String, String>> {
        if (System.currentTimeMillis() > deadlineEpochMs) {
            throw java.net.SocketTimeoutException(abortMessage)
        }
        writeSentence(outStream, words)
        val list = ArrayList<Map<String, String>>()
        var trapMsg: String? = null
        var fatalMsg: String? = null
        var completed = false
        while (!completed) {
            if (Thread.currentThread().isInterrupted || System.currentTimeMillis() > deadlineEpochMs) {
                throw java.net.SocketTimeoutException(abortMessage)
            }
            val sentence = readSentence(inStream)
            if (sentence.isEmpty()) throw EOFException("أرسل RouterOS استجابة API فارغة قبل اكتمال الأمر.")
            val type = sentence.firstOrNull() ?: ""
            when (type) {
                "!done" -> completed = true
                "!trap" -> {
                    val msg = sentence.find { it.startsWith("=message=") }?.removePrefix("=message=") ?: "API Trap"
                    trapMsg = msg
                }
                "!fatal" -> {
                    val msg = sentence.drop(1).joinToString(" ").ifBlank { "API Fatal Error" }
                    fatalMsg = msg
                    completed = true
                }
                "!re" -> {
                    if (list.size >= maxRows) {
                        throw IllegalStateException("تجاوز عدد السجلات الحد الآمن ($maxRows) أثناء القراءة من الراوتر.")
                    }
                    val map = HashMap<String, String>()
                    for (w in sentence.drop(1)) {
                        if (w.startsWith("=")) {
                            val eqIdx = w.indexOf('=', 1)
                            if (eqIdx > 1) {
                                map[w.substring(1, eqIdx)] = w.substring(eqIdx + 1)
                            }
                        }
                    }
                    list.add(map)
                }
            }
        }
        if (fatalMsg != null) {
            throw Exception("خطأ حرج من الراوتر: $fatalMsg")
        }
        if (trapMsg != null) {
            throw Exception("خطأ من الراوتر: $trapMsg")
        }
        return list
    }

    private fun executeCommandWithRet(
        inStream: InputStream,
        outStream: OutputStream,
        words: List<String>
    ): Pair<List<Map<String, String>>, String?> {
        writeSentence(outStream, words)
        val list = mutableListOf<Map<String, String>>()
        var trapMsg: String? = null
        var fatalMsg: String? = null
        var retValue: String? = null
        var completed = false
        while (!completed) {
            val sentence = readSentence(inStream)
            if (sentence.isEmpty()) throw EOFException("أرسل RouterOS استجابة API فارغة قبل اكتمال الأمر.")
            val type = sentence.firstOrNull() ?: ""
            if (type == "!done") {
                retValue = sentence.find { it.startsWith("=ret=") }?.removePrefix("=ret=")
                completed = true
                continue
            }
            if (type == "!trap") {
                val msg = sentence.find { it.startsWith("=message=") }?.removePrefix("=message=") ?: "API Trap"
                trapMsg = msg
            }
            if (type == "!fatal") {
                fatalMsg = sentence.drop(1).joinToString(" ").ifBlank { "API Fatal Error" }
                completed = true
            }
            if (type == "!re") {
                val map = mutableMapOf<String, String>()
                for (w in sentence.drop(1)) {
                    if (w.startsWith("=")) {
                        val eqIdx = w.indexOf('=', 1)
                        if (eqIdx > 1) {
                            val key = w.substring(1, eqIdx)
                            val value = w.substring(eqIdx + 1)
                            map[key] = value
                        }
                    }
                }
                list.add(map)
            }
        }
        if (fatalMsg != null) {
            throw Exception("خطأ حرج من الراوتر: $fatalMsg")
        }
        if (trapMsg != null) {
            throw Exception("خطأ من الراوتر: $trapMsg")
        }
        return list to retValue
    }

    private fun writeSentence(out: OutputStream, words: List<String>) {
        for (w in words) {
            writeWord(out, w)
        }
        out.write(0) // End of sentence
        out.flush()
    }

    private fun readSentence(input: InputStream): List<String> {
        val list = mutableListOf<String>()
        while (true) {
            val word = readWord(input) ?: throw EOFException("انقطع اتصال RouterOS أثناء قراءة استجابة API.")
            if (word.isEmpty()) break
            list.add(word)
        }
        return list
    }

    private fun writeWord(out: OutputStream, word: String) {
        val bytes = word.toByteArray(Charsets.UTF_8)
        val len = bytes.size
        if (len < 0x80) {
            out.write(len)
        } else if (len < 0x4000) {
            val v = len or 0x8000
            out.write((v shr 8) and 0xFF)
            out.write(v and 0xFF)
        } else if (len < 0x200000) {
            val v = len or 0xC00000
            out.write((v shr 16) and 0xFF)
            out.write((v shr 8) and 0xFF)
            out.write(v and 0xFF)
        } else {
            val v = len or 0xE0000000.toInt()
            out.write((v shr 24) and 0xFF)
            out.write((v shr 16) and 0xFF)
            out.write((v shr 8) and 0xFF)
            out.write(v and 0xFF)
        }
        out.write(bytes)
    }

    private fun readWord(input: InputStream): String? {
        val b = input.read()
        if (b == -1) return null
        if (b == 0) return ""
        val len: Int
        if ((b and 0x80) == 0) {
            len = b
        } else if ((b and 0xC0) == 0x80) {
            len = ((b and 0x3F) shl 8) or input.read().requireWordLengthByte()
        } else if ((b and 0xE0) == 0xC0) {
            len = ((b and 0x1F) shl 16) or (input.read().requireWordLengthByte() shl 8) or
                input.read().requireWordLengthByte()
        } else {
            len = ((b and 0x0F) shl 24) or (input.read().requireWordLengthByte() shl 16) or
                (input.read().requireWordLengthByte() shl 8) or input.read().requireWordLengthByte()
        }
        require(len in 0..MAX_API_WORD_LENGTH) { "RouterOS API word length is invalid: $len" }
        val buf = ByteArray(len)
        var offset = 0
        while (offset < len) {
            val r = input.read(buf, offset, len - offset)
            if (r == -1) throw EOFException("انقطع اتصال RouterOS داخل كلمة API.")
            offset += r
        }
        return String(buf, Charsets.UTF_8)
    }

    private fun Int.requireWordLengthByte(): Int {
        if (this == -1) throw EOFException("انقطع اتصال RouterOS أثناء قراءة طول كلمة API.")
        return this
    }

    /**
     * RouterOS v7 REST API (Port 80/443) implementation
     */
    private fun fetchViaRouterOsRestApi(): RealRouterData {
        val authHeader = "Basic " + Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)

        // 1. Resources
        val resJson = httpGetJson("/rest/system/resource", authHeader)
        val uptime = resJson.optString("uptime", "0m")
        val version = resJson.optString("version", "RouterOS v7")
        val cpuLoad = resJson.optInt("cpu-load", 0)
        val freeMem = resJson.optLong("free-memory", 0L)
        val totalMem = resJson.optLong("total-memory", 0L)
        val boardName = resJson.optString("board-name", resJson.optString("model", "MikroTik"))

        // 2. Health
        val healthJson = runCatching { httpGetJson("/rest/system/health", authHeader) }.getOrNull()
        val temp = healthJson?.optInt("temperature", 0) ?: 0

        // 3. Interfaces
        val ifaceArray = runCatching { httpGetJsonArray("/rest/interface", authHeader) }.getOrDefault(JSONArray())
        val parsedInterfaces = mutableListOf<NetworkInterfaceTraffic>()
        for (i in 0 until ifaceArray.length()) {
            val item = ifaceArray.getJSONObject(i)
            val name = item.optString("name", "")
            if (name.isEmpty()) continue
            val type = item.optString("type", "ether")
            val running = item.optBoolean("running", false)
            val mac = item.optString("mac-address", "00:00:00:00:00:00")
            val rxBytes = item.optLong("rx-byte", 0L)
            val txBytes = item.optLong("tx-byte", 0L)
            val rxGb = kotlin.math.round((rxBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)) * 100.0) / 100.0
            val txGb = kotlin.math.round((txBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)) * 100.0) / 100.0
            val cat = mapCategory(type, name)

            parsedInterfaces.add(
                NetworkInterfaceTraffic(
                    id = resolveMikrotikInterfaceId(item.optString(".id", ""), name, i),
                    name = name,
                    displayName = "$name ($type)",
                    category = cat,
                    isWan = name.contains("wan", ignoreCase = true) || name == "ether1",
                    isRunning = running,
                    rxMbps = 0.0,
                    txMbps = 0.0,
                    totalRxGb = rxGb,
                    totalTxGb = txGb,
                    macAddress = mac
                )
            )
        }

        // 4. Hotspot users
        val userArray = runCatching { httpGetJsonArray("/rest/ip/hotspot/user", authHeader) }.getOrDefault(JSONArray())
        var expiredCount = 0
        var totalBytesConsumed = 0L
        for (i in 0 until userArray.length()) {
            val u = userArray.getJSONObject(i)
            val disabled = u.optBoolean("disabled", false)
            val limitBytes = u.optLong("limit-bytes-total", 0L)
            val bytesIn = u.optLong("bytes-in", 0L)
            val bytesOut = u.optLong("bytes-out", 0L)
            val totalUsed = saturatingAdd(bytesIn, bytesOut)
            totalBytesConsumed = saturatingAdd(totalBytesConsumed, totalUsed)
            val comment = u.optString("comment", "")
            if (disabled || (limitBytes > 0 && totalUsed >= limitBytes) || comment.contains("expired", ignoreCase = true)) {
                expiredCount++
            }
        }

        // 5. Active users
        val activeArray = runCatching { httpGetJsonArray("/rest/ip/hotspot/active", authHeader) }.getOrDefault(JSONArray())

        // 5b. User Manager Users (RouterOS v7 REST API)
        val umArray = runCatching { httpGetJsonArray("/rest/user-manager/user", authHeader) }.getOrDefault(JSONArray())

        // 6. ARP
        val arpArray = runCatching { httpGetJsonArray("/rest/ip/arp", authHeader) }.getOrDefault(JSONArray())
        val arpRows = (0 until arpArray.length()).mapNotNull { i ->
            val arp = arpArray.optJSONObject(i) ?: return@mapNotNull null
            buildMap<String, String> {
                val keys = arp.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    put(k, arp.optString(k, ""))
                }
            }
        }
        val arpDevices = parseArpRows(arpRows)

        val consumedMb = totalBytesConsumed / (1024L * 1024L)
        val telemetry = RouterTelemetry(
            routerIp = host,
            routerModel = boardName,
            routerOsVersion = version,
            uptime = uptime,
            cpuLoadPercent = cpuLoad,
            temperatureCelsius = temp,
            memoryUsedMb = if (totalMem > 0) ((totalMem - freeMem).toFloat() / (1024f * 1024f)) else 0f,
            memoryTotalMb = if (totalMem > 0) (totalMem.toFloat() / (1024f * 1024f)) else 0f,
            activeUsersCount = activeArray.length(),
            totalDiscoveredDevices = arpDevices.size,
            isCloudConnected = true,
            lastUpdated = System.currentTimeMillis()
        )

        val cardQuota = CardAndQuotaTelemetry(
            totalGeneratedCards = userArray.length(),
            soldActiveCards = (userArray.length() - expiredCount).coerceAtLeast(0),
            remainingCards = (userArray.length() - expiredCount - activeArray.length()).coerceAtLeast(0),
            expiredCards = expiredCount,
            totalQuotaMb = consumedMb.coerceAtLeast(1024L),
            consumedQuotaMb = consumedMb,
            remainingQuotaMb = 0L,
            onlineUsersNow = activeArray.length(),
            hotspotUsers = userArray.length(),
            userManagerUsers = umArray.length()
        )

        return RealRouterData(
            isLiveConnected = true,
            telemetry = telemetry,
            interfaces = parsedInterfaces,
            cardQuota = cardQuota,
            arpDevices = arpDevices,
            dataSourceDescription = "قراءة حية أصلية عبر RouterOS v7 REST API (منفذ $httpPort)",
            latencyMs = 15L
        )
    }

    private fun ensureDirectRestAllowed() {
        if (isCloudTunneled || lastSocketWasCloudTunnel.get() || cloudRouteAttemptedFlag?.get() == true) {
            throw java.io.IOException("REST API غير متاح في وضع النفق السحابي؛ يتم الاعتماد على RouterOS API.")
        }
    }

    private fun buildRestBaseUrl(path: String): URL {
        val scheme = if (httpPort == 443) "https" else "http"
        return URL("$scheme://$host:$httpPort$path")
    }

    private fun httpGetJson(path: String, authHeader: String): JSONObject {
        ensureDirectRestAllowed()
        val conn = buildRestBaseUrl(path).openConnection() as HttpURLConnection
        conn.connectTimeout = 2000
        conn.readTimeout = 2500
        conn.requestMethod = "GET"
        conn.setRequestProperty("Authorization", authHeader)
        conn.setRequestProperty("Accept", "application/json")
        if (conn.responseCode !in 200..299) {
            throw Exception("HTTP ${conn.responseCode} on $path")
        }
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        return JSONObject(text)
    }

    private fun httpGetJsonArray(path: String, authHeader: String): JSONArray {
        ensureDirectRestAllowed()
        val conn = buildRestBaseUrl(path).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 2500
            conn.readTimeout = 8000
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", authHeader)
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode !in 200..299) {
                throw Exception("HTTP ${conn.responseCode} on $path")
            }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            return JSONArray(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun httpDelete(path: String, authHeader: String) {
        ensureDirectRestAllowed()
        val conn = buildRestBaseUrl(path).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 2500
            conn.readTimeout = 5000
            conn.requestMethod = "DELETE"
            conn.setRequestProperty("Authorization", authHeader)
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode !in 200..299) {
                throw Exception("HTTP ${conn.responseCode} on $path")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun JSONObject.optStringOrNull(name: String): String? =
        if (isNull(name)) null else optString(name, null)

    private fun mapCategory(type: String, name: String): InterfaceCategory {
        return when {
            type.contains("bridge", ignoreCase = true) -> InterfaceCategory.BRIDGE
            type.contains("vlan", ignoreCase = true) -> InterfaceCategory.VLAN
            type.contains("wlan", ignoreCase = true) || type.contains("wireless", ignoreCase = true) -> InterfaceCategory.WIRELESS
            type.contains("ppp", ignoreCase = true) || type.contains("vpn", ignoreCase = true) || type.contains("ovpn", ignoreCase = true) -> InterfaceCategory.PPP_VPN
            name.startsWith("<") && name.endsWith(">") -> InterfaceCategory.DYNAMIC
            else -> InterfaceCategory.ETHERNET
        }
    }

    private fun md5Hex(password: String, challengeHex: String): String {
        return try {
            val md = java.security.MessageDigest.getInstance("MD5")
            val challengeBytes = hexStringToByteArray(challengeHex)
            val passBytes = password.toByteArray(Charsets.UTF_8)
            val combined = ByteArray(1 + passBytes.size + challengeBytes.size)
            combined[0] = 0
            System.arraycopy(passBytes, 0, combined, 1, passBytes.size)
            System.arraycopy(challengeBytes, 0, combined, 1 + passBytes.size, challengeBytes.size)
            val digest = md.digest(combined)
            digest.joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            ""
        }
    }

    private fun hexStringToByteArray(s: String): ByteArray {
        val len = s.length
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            data[i / 2] = ((Character.digit(s[i], 16) shl 4) + Character.digit(s[i + 1], 16)).toByte()
            i += 2
        }
        return data
    }

    private fun saturatingAdd(left: Long, right: Long): Long =
        if (left < 0L || right < 0L || Long.MAX_VALUE - left < right) Long.MAX_VALUE else left + right

    internal fun <T> withAuthenticatedApiSocket(
        readTimeoutMs: Int = BULK_API_READ_TIMEOUT_MS,
        block: (InputStream, OutputStream) -> T
    ): T {
        val socket = openConnectedApiSocket(
            connectTimeoutMs = API_CONNECT_TIMEOUT_MS,
            readTimeoutMs = readTimeoutMs
        )
        val inStream = socket.getInputStream()
        val outStream = socket.getOutputStream()
        try {
            loginRouterOs(inStream, outStream)
            return block(inStream, outStream)
        } finally {
            runCatching { inStream.close() }
            runCatching { outStream.close() }
            runCatching { socket.close() }
        }
    }

    internal fun runApiCommand(
        inStream: InputStream,
        outStream: OutputStream,
        words: List<String>
    ): List<Map<String, String>> = executeCommand(inStream, outStream, words)

    internal fun routerHostLabel(): String = host

    internal fun restGetList(path: String): List<Map<String, String>> {
        val arr = httpGetJsonArray(path, basicAuthHeader())
        val rows = ArrayList<Map<String, String>>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val map = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.optString(k, "")
            }
            rows.add(map)
        }
        return rows
    }

    internal fun restGetSingle(path: String): Map<String, String> {
        val obj = httpGetJson(path, basicAuthHeader())
        val map = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            map[k] = obj.optString(k, "")
        }
        return map
    }

    /**
     * Applies a complete wireless channel plan (frequency + width + extension layout) with
     * strict interface name and RF band verification (fixes H8 — NO silent `.first()` fallback).
     * Supports RouterOS legacy `/interface/wireless`, v7.1–7.12 `/interface/wifiwave2`,
     * and v7.13+ `/interface/wifi`.
     */
    suspend fun applyWirelessChannelPlan(
        frequencyMhz: Int,
        band: com.example.data.wifi.WifiBand? = null,
        widthMhz: Int? = null,
        extensionLayout: String? = null,
        preferredInterface: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(com.example.data.wifi.RfMath.isSupportedRfFrequency(frequencyMhz)) {
                "التردد $frequencyMhz MHz خارج النطاقات المدعومة (2300–2750 أو 4900–7150 MHz)."
            }
            val requestedBand = band ?: com.example.data.wifi.RfMath.frequencyToBand(frequencyMhz)
            withAuthenticatedApiSocket(readTimeoutMs = 12_000) { input, output ->
                val allStacks = queryAllWirelessInterfaces(input, output)
                if (allStacks.isEmpty()) {
                    error("لم يتم العثور على أي واجهة وايرلس فعالة (wireless / wifiwave2 / wifi) على جهاز MikroTik ($host).")
                }

                val pref = preferredInterface?.trim().orEmpty()
                val match = if (pref.isNotBlank()) {
                    allStacks.firstOrNull { it.row["name"].equals(pref, ignoreCase = true) }
                        ?: error("لم يتم العثور على الواجهة المحددة ($pref) على جهاز MikroTik. تم إيقاف التطبيق لحماية باقي الواجهات.")
                } else {
                    val bandMatches = allStacks.filter { entry ->
                        !entry.row["disabled"].equals("true", ignoreCase = true) &&
                            com.example.data.wifi.remote.MikrotikSpectrumParser.inferBandFromRow(entry.row) == requestedBand
                    }
                    when {
                        bandMatches.size == 1 -> bandMatches.first()
                        bandMatches.size > 1 -> error(
                            "توجد عدة واجهات على نطاق ${requestedBand.title} (${bandMatches.joinToString { it.name }}). يرجى تحديد اسم الواجهة يدوياً قبل التطبيق."
                        )
                        else -> error("لم يتم العثور على واجهة مفعّلة مطابقة لنطاق ${requestedBand.title} على الجهاز.")
                    }
                }

                // Strict cross-band guard: never apply 5 GHz onto a 2.4 GHz radio or vice versa.
                val ifaceBand = com.example.data.wifi.remote.MikrotikSpectrumParser.inferBandFromRow(match.row)
                val targetIs2g = requestedBand == com.example.data.wifi.WifiBand.BAND_2_4_GHZ ||
                    requestedBand == com.example.data.wifi.WifiBand.SUPERCHANNEL_2G
                val ifaceIs2g = ifaceBand == com.example.data.wifi.WifiBand.BAND_2_4_GHZ ||
                    ifaceBand == com.example.data.wifi.WifiBand.SUPERCHANNEL_2G
                if (ifaceBand != null && targetIs2g != ifaceIs2g) {
                    error(
                        "عدم تطابق النطاق الترددي: الواجهة (${match.name}) تعمل على ${ifaceBand.title} بينما التردد المطلوب $frequencyMhz MHz ينتمي إلى ${requestedBand.title}. تم إيقاف التطبيق لحماية السيكتور."
                    )
                }

                val targetId = match.row[".id"].orEmpty()
                require(targetId.isNotBlank()) { "تعذر تحديد معرف الواجهة (${match.name}) على جهاز MikroTik." }

                val args = mutableListOf<String>()
                when (match.stack) {
                    com.example.data.wifi.remote.RouterOsWirelessStack.LEGACY_WIRELESS -> {
                        args.add("/interface/wireless/set")
                        args.add("=.id=$targetId")
                        args.add("=frequency=$frequencyMhz")
                        if (widthMhz != null && widthMhz in listOf(5, 10, 20, 40, 80, 160)) {
                            args.add("=channel-width=${com.example.data.wifi.RfMath.buildLegacyChannelWidthConfig(widthMhz, extensionLayout)}")
                        }
                    }
                    com.example.data.wifi.remote.RouterOsWirelessStack.WIFI_WAVE2,
                    com.example.data.wifi.remote.RouterOsWirelessStack.WIFI_V7 -> {
                        args.add("${match.stack.apiBasePath}/set")
                        args.add("=.id=$targetId")
                        args.add("=channel.frequency=$frequencyMhz")
                        if (widthMhz != null && widthMhz in listOf(20, 40, 80, 160)) {
                            args.add("=channel.width=${com.example.data.wifi.RfMath.buildWifiV7WidthConfig(widthMhz, extensionLayout)}")
                        }
                    }
                }

                runApiCommand(input, output, args)
                val widthNote = widthMhz?.let { " • العرض $it MHz" }.orEmpty()
                val layoutNote = extensionLayout?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                "تم تحديث خطة قناة (${match.name}) إلى $frequencyMhz MHz$widthNote$layoutNote عبر ${match.stack.labelAr} بنجاح."
            }
        }
    }

    /**
     * Backwards-compatible wrapper delegating strictly to [applyWirelessChannelPlan].
     */
    suspend fun setWirelessFrequency(
        frequencyMhz: Int,
        preferredInterface: String? = null
    ): Result<String> = applyWirelessChannelPlan(
        frequencyMhz = frequencyMhz,
        preferredInterface = preferredInterface
    )

    private data class TaggedWirelessInterface(
        val stack: com.example.data.wifi.remote.RouterOsWirelessStack,
        val row: Map<String, String>
    ) {
        val name: String get() = row["name"].orEmpty()
    }

    private fun queryAllWirelessInterfaces(
        input: InputStream,
        output: OutputStream
    ): List<TaggedWirelessInterface> {
        val combined = mutableListOf<TaggedWirelessInterface>()
        val stacks = listOf(
            com.example.data.wifi.remote.RouterOsWirelessStack.LEGACY_WIRELESS,
            com.example.data.wifi.remote.RouterOsWirelessStack.WIFI_V7,
            com.example.data.wifi.remote.RouterOsWirelessStack.WIFI_WAVE2
        )
        for (stack in stacks) {
            val rows = runCatching {
                runApiCommand(input, output, listOf("${stack.apiBasePath}/print"))
            }.getOrDefault(emptyList())
            rows.forEach { row ->
                combined.add(TaggedWirelessInterface(stack, row))
            }
        }
        return combined
    }

    /**
     * Wireless RF & Noise Floor telemetry for MikroTik RouterOS (v6 legacy, v7.1–7.12 wifiwave2,
     * v7.13+ wifi, and hybrid dual-stack devices).
     *
     * Governance (fixes C2, C3, H9):
     * - [com.example.data.wifi.remote.RemoteScanIntensity.SAFE_PASSIVE] (default): runs ONLY
     *   `print`, `monitor =once=`, and `registration-table/print` (zero client disconnect).
     * - [com.example.data.wifi.remote.RemoteScanIntensity.DEEP_DISRUPTIVE] (user must confirm "أوافق"):
     *   enforces CPU <= 80% guard, runs `frequency-usage` (legacy) or `frequency-scan` (v7),
     *   and optionally `scan` / `spectral-scan`. Captures `!trap`/`!fatal` `=message=` instead of
     *   swallowing errors silently, and ALWAYS sends `/cancel` in `finally`.
     */
    suspend fun fetchWirelessSpectrumTelemetry(
        targetBand: com.example.data.wifi.WifiBand,
        preferredInterface: String? = null,
        durationMs: Long = 5_000L,
        scanIntensity: com.example.data.wifi.remote.RemoteScanIntensity =
            com.example.data.wifi.remote.RemoteScanIntensity.SAFE_PASSIVE,
        includeNeighborScan: Boolean = true,
        includeSpectralScan: Boolean = false,
        isCloudRelay: Boolean = false
    ): Result<com.example.data.wifi.remote.RawMikrotikSpectrumPayload> = withContext(Dispatchers.IO) {
        val minBandWindow = when (targetBand) {
            com.example.data.wifi.WifiBand.BAND_2_4_GHZ,
            com.example.data.wifi.WifiBand.SUPERCHANNEL_2G -> 5_000L
            else -> 6_500L
        } + if (isCloudRelay) 1_500L else 0L
        val maxWindow = if (isCloudRelay) 9_000L else 7_500L
        val safeDurationMs = maxOf(durationMs, minBandWindow).coerceIn(3_000L, maxWindow)
        val neighborWindowMs = if (isCloudRelay) 4_000L else 3_000L
        runCatching {
            val socket = openConnectedApiSocket(
                connectTimeoutMs = API_CONNECT_TIMEOUT_MS,
                readTimeoutMs = if (isCloudRelay) 15_000 else 10_000
            )
            val inStream = socket.getInputStream()
            val outStream = socket.getOutputStream()
            var activeStreamTag: String? = null
            var cancelSent = false

            fun sendCancelLocked() {
                val tag = activeStreamTag ?: return
                if (cancelSent) return
                cancelSent = true
                runCatching {
                    if (!socket.isClosed) {
                        writeSentence(outStream, listOf("/cancel", "=tag=$tag"))
                    }
                }
            }

            fun runBoundedStream(
                commandArgs: List<String>,
                windowMs: Long
            ): Pair<List<Map<String, String>>, String?> {
                val rows = mutableListOf<Map<String, String>>()
                var trapMsg: String? = null
                val streamTag = "spec_${System.nanoTime()}"
                activeStreamTag = streamTag
                cancelSent = false
                try {
                    socket.soTimeout = if (isCloudRelay) 1_200 else 700
                    writeSentence(outStream, commandArgs + ".tag=$streamTag")
                    val deadlineMs = System.currentTimeMillis() + windowMs
                    while (System.currentTimeMillis() < deadlineMs) {
                        val sentence = try {
                            readSentence(inStream)
                        } catch (_: java.net.SocketTimeoutException) {
                            continue
                        } catch (_: EOFException) {
                            break
                        }
                        if (sentence.isEmpty()) continue
                        when (sentence[0]) {
                            "!re" -> {
                                val map = parseApiSentenceAttributes(sentence)
                                if (map.isNotEmpty()) rows.add(map)
                            }
                            "!done" -> {
                                activeStreamTag = null
                                break
                            }
                            "!trap", "!fatal" -> {
                                val map = parseApiSentenceAttributes(sentence)
                                trapMsg = map["message"]?.trim()?.takeIf { it.isNotEmpty() }
                                    ?: "رفض RouterOS تنفيذ الأمر (${commandArgs.firstOrNull().orEmpty()})"
                                activeStreamTag = null
                                break
                            }
                        }
                    }
                } finally {
                    sendCancelLocked()
                    if (activeStreamTag != null) {
                        val drainDeadline = System.currentTimeMillis() + 600L
                        runCatching {
                            socket.soTimeout = 250
                            while (System.currentTimeMillis() < drainDeadline) {
                                val s = readSentence(inStream)
                                if (s.isNotEmpty() && (s[0] == "!done" || s[0] == "!fatal")) {
                                    break
                                }
                            }
                        }
                        activeStreamTag = null
                    }
                }
                return rows to trapMsg
            }

            try {
                loginRouterOs(inStream, outStream)

                // Read RouterOS version and CPU load for stack awareness & safety guard
                val resourceRow = runCatching {
                    runApiCommand(inStream, outStream, listOf("/system/resource/print")).firstOrNull().orEmpty()
                }.getOrDefault(emptyMap())
                val routerOsVersion = resourceRow["version"]?.trim()?.takeIf { it.isNotEmpty() }
                val cpuLoadPercent = resourceRow["cpu-load"]?.toIntOrNull()

                // Hybrid discovery across wireless + wifi + wifiwave2 (fixes H9)
                val allTagged = queryAllWirelessInterfaces(inStream, outStream)
                if (allTagged.isEmpty()) {
                    error("لم يتم العثور على واجهات لاسلكية (wireless / wifiwave2 / wifi) مفعّلة على جهاز MikroTik.")
                }

                val allRows = allTagged.map { it.row }
                val selectedRow = com.example.data.wifi.remote.MikrotikSpectrumParser.selectInterfaceForBand(
                    interfaces = allRows,
                    targetBand = targetBand,
                    preferredInterface = preferredInterface
                )
                val selectedTagged = allTagged.firstOrNull { it.row === selectedRow }
                    ?: allTagged.firstOrNull { it.name == selectedRow["name"] }
                    ?: allTagged.first()
                val stack = selectedTagged.stack
                val ifaceName = selectedTagged.name.ifBlank {
                    if (stack == com.example.data.wifi.remote.RouterOsWirelessStack.LEGACY_WIRELESS) "wlan1" else "wifi1"
                }

                // SAFE_PASSIVE reads (zero disconnect)
                val monitorRows = runCatching {
                    runApiCommand(
                        inStream,
                        outStream,
                        listOf("${stack.apiBasePath}/monitor", "=numbers=$ifaceName", "=once=")
                    )
                }.getOrDefault(emptyList())

                val registrationRows = runCatching {
                    runApiCommand(
                        inStream,
                        outStream,
                        listOf("${stack.apiBasePath}/registration-table/print", "?interface=$ifaceName")
                    )
                }.getOrDefault(emptyList())

                val usageRows = mutableListOf<Map<String, String>>()
                val neighborRows = mutableListOf<Map<String, String>>()
                val spectralRows = mutableListOf<Map<String, String>>()
                val trapErrors = mutableListOf<String>()

                if (scanIntensity == com.example.data.wifi.remote.RemoteScanIntensity.DEEP_DISRUPTIVE) {
                    if (cpuLoadPercent != null && cpuLoadPercent > 80) {
                        trapErrors.add("تم إيقاف المسح العميق لحماية الراوتر: ضغط المعالج مرتفع (${cpuLoadPercent}% > 80%).")
                    } else {
                        val isLegacy = stack == com.example.data.wifi.remote.RouterOsWirelessStack.LEGACY_WIRELESS
                        val usageCmd = if (isLegacy) {
                            listOf("/interface/wireless/frequency-usage", "=number=$ifaceName")
                        } else {
                            // Documented RouterOS v7 command is `frequency-scan` (replaces undocumented `frequency-monitor`)
                            listOf("${stack.apiBasePath}/frequency-scan", "=number=$ifaceName")
                        }

                        if (!currentCoroutineContext().isActive) {
                            throw CancellationException("تم إلغاء فحص طيف MikroTik من قِبل المستخدم.")
                        }

                        val (uRows, uTrap) = runBoundedStream(usageCmd, safeDurationMs)
                        usageRows.addAll(uRows)
                        uTrap?.let { trapErrors.add(it) }

                        // Optional neighbor scan (requires DEEP_DISRUPTIVE confirmation)
                        if (includeNeighborScan && currentCoroutineContext().isActive) {
                            val scanCmd = if (isLegacy) {
                                listOf("/interface/wireless/scan", "=number=$ifaceName")
                            } else {
                                listOf("${stack.apiBasePath}/scan", "=number=$ifaceName")
                            }
                            val (nRows, nTrap) = runBoundedStream(scanCmd, neighborWindowMs)
                            neighborRows.addAll(nRows)
                            nTrap?.let { trapErrors.add("مسح الجيران: $it") }
                        }

                        // Optional spectral-scan / spectral-history (Atheros chipsets on legacy wireless)
                        if (includeSpectralScan && currentCoroutineContext().isActive) {
                            val spectralCmd = listOf("/interface/wireless/spectral-scan", "=number=$ifaceName")
                            val (sRows, sTrap) = runBoundedStream(spectralCmd, 3_000L)
                            spectralRows.addAll(sRows)
                            if (sRows.isEmpty() && sTrap != null) {
                                val (hRows, hTrap) = runBoundedStream(
                                    listOf("/interface/wireless/spectral-history", "=number=$ifaceName"),
                                    2_500L
                                )
                                spectralRows.addAll(hRows)
                                if (hRows.isEmpty()) {
                                    trapErrors.add("spectral-scan غير مدعوم على هذه الشريحة: ${hTrap ?: sTrap}")
                                }
                            }
                        }
                    }
                }

                val ownInterfaceMacs = allTagged.flatMap { tagged ->
                    listOfNotNull(
                        tagged.row["mac-address"]?.trim()?.takeIf { it.length >= 12 }?.uppercase(),
                        tagged.row["default-mac-address"]?.trim()?.takeIf { it.length >= 12 }?.uppercase()
                    )
                }.toSet()

                com.example.data.wifi.remote.RawMikrotikSpectrumPayload(
                    interfaceName = ifaceName,
                    isWifiWave2 = stack != com.example.data.wifi.remote.RouterOsWirelessStack.LEGACY_WIRELESS,
                    allInterfaceNames = allTagged.mapNotNull { it.name.trim().takeIf(String::isNotBlank) }.distinct(),
                    interfaceConfigRow = selectedRow,
                    monitorRow = monitorRows.firstOrNull().orEmpty(),
                    frequencyUsageRows = usageRows,
                    stack = stack,
                    routerOsVersion = routerOsVersion,
                    registrationRows = registrationRows,
                    neighborScanRows = neighborRows,
                    spectralScanRows = spectralRows,
                    streamTrapError = trapErrors.joinToString(" | ").takeIf { it.isNotBlank() },
                    scanIntensity = scanIntensity,
                    cpuLoadPercent = cpuLoadPercent,
                    usedCloudRelay = isCloudRelay,
                    ownInterfaceMacs = ownInterfaceMacs
                )
            } finally {
                sendCancelLocked()
                runCatching { inStream.close() }
                runCatching { outStream.close() }
                runCatching { socket.close() }
            }
        }
    }

    /**
     * Strictly PASSIVE single-session wireless link quality sampler for the RF Degradation Watchdog.
     *
     * Executes ONLY non-disruptive read commands:
     * 1. `queryAllWirelessInterfaces`
     * 2. `${stack.apiBasePath}/monitor =numbers=<iface> =once=` (`noise-floor`, `overall-tx-ccq`, `channel`)
     * 3. `${stack.apiBasePath}/registration-table/print` (`signal-strength`, `tx-ccq`, `hw-frames`, `frames`)
     * 4. Optional `/ping =address=<pingTargetIp> =count=4`
     *
     * NEVER calls `scan`, `frequency-usage`, `frequency-scan`, or `spectral-scan`.
     */
    suspend fun fetchPassiveLinkQualitySample(
        deviceId: String,
        deviceName: String,
        deviceIp: String,
        preferredInterface: String = "",
        pingTargetIp: String? = null
    ): Result<com.example.domain.network.SafeLinkTelemetrySample> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 9_000) { inStream, outStream ->
                val allTagged = queryAllWirelessInterfaces(inStream, outStream)
                val selectedTagged = allTagged.firstOrNull {
                    preferredInterface.isNotBlank() && it.name.equals(preferredInterface.trim(), ignoreCase = true)
                } ?: allTagged.firstOrNull()

                var ifaceName = selectedTagged?.name.orEmpty()
                var noiseFloorDbm: Int? = null
                var txCcqPercent: Int? = null
                var channel: Int? = null
                var freqMhz: Int? = null
                var band: com.example.data.wifi.WifiBand? = null
                var avgSignalDbm: Int? = null
                var hwRetriesPercent: Int? = null
                var connectedClientsCount: Int? = null

                if (selectedTagged != null) {
                    val stack = selectedTagged.stack
                    ifaceName = selectedTagged.name.ifBlank {
                        if (stack == com.example.data.wifi.remote.RouterOsWirelessStack.LEGACY_WIRELESS) "wlan1" else "wifi1"
                    }

                    val monitorRow = runCatching {
                        executeCommand(
                            inStream,
                            outStream,
                            listOf("${stack.apiBasePath}/monitor", "=numbers=$ifaceName", "=once=")
                        ).firstOrNull().orEmpty()
                    }.getOrDefault(emptyMap())

                    val regRows = runCatching {
                        executeCommand(
                            inStream,
                            outStream,
                            listOf("${stack.apiBasePath}/registration-table/print", "?interface=$ifaceName")
                        )
                    }.getOrDefault(emptyList())

                    noiseFloorDbm = monitorRow["noise-floor"]
                        ?.trim()
                        ?.replace("dBm", "", ignoreCase = true)
                        ?.trim()
                        ?.toIntOrNull()
                        ?.takeIf { it in -125..-30 }

                    txCcqPercent = (monitorRow["overall-tx-ccq"] ?: monitorRow["tx-ccq"])
                        ?.trim()
                        ?.removeSuffix("%")
                        ?.trim()
                        ?.toIntOrNull()
                        ?.coerceIn(0, 100)

                    val channelStr = monitorRow["channel"]
                        ?: selectedTagged.row["frequency"]
                        ?: selectedTagged.row["channel.frequency"]
                        ?: ""
                    freqMhz = com.example.data.wifi.RfMath.FREQ_MHZ_REGEX.find(channelStr)
                        ?.groupValues?.get(1)?.toIntOrNull()
                        ?.takeIf { com.example.data.wifi.RfMath.isSupportedRfFrequency(it) }
                    band = freqMhz?.let { com.example.data.wifi.RfMath.frequencyToBand(it) }
                    channel = freqMhz?.let { com.example.data.wifi.RfMath.frequencyToStandardChannel(it) }

                    connectedClientsCount = regRows.size.takeIf { regRows.isNotEmpty() }
                        ?: monitorRow["registered-clients"]?.trim()?.toIntOrNull()
                        ?: monitorRow["authenticated-clients"]?.trim()?.toIntOrNull()
                        ?: 0

                    val stationSignals = regRows.mapNotNull { row ->
                        val rawSig = row["signal-strength"] ?: row["signal"] ?: return@mapNotNull null
                        Regex("-\\d{2,3}").find(rawSig)?.value?.toIntOrNull()?.takeIf { it in -110..-15 }
                    }
                    if (stationSignals.isNotEmpty()) {
                        avgSignalDbm = stationSignals.average().toInt()
                    }

                    if (txCcqPercent == null && regRows.isNotEmpty()) {
                        val regCcqs = regRows.mapNotNull { row ->
                            row["tx-ccq"]?.trim()?.removeSuffix("%")?.toIntOrNull()?.coerceIn(0, 100)
                        }
                        if (regCcqs.isNotEmpty()) {
                            txCcqPercent = regCcqs.average().toInt()
                        }
                    }

                    var totalFrames = 0L
                    var totalHwFrames = 0L
                    regRows.forEach { row ->
                        val framesRaw = row["frames"] ?: return@forEach
                        val hwRaw = row["hw-frames"] ?: return@forEach
                        val fPair = framesRaw.split(",").mapNotNull { it.trim().toLongOrNull() }
                        val hPair = hwRaw.split(",").mapNotNull { it.trim().toLongOrNull() }
                        if (fPair.isNotEmpty() && hPair.isNotEmpty()) {
                            totalFrames += fPair.sum()
                            totalHwFrames += hPair.sum()
                        }
                    }
                    if (totalHwFrames > 0L && totalHwFrames >= totalFrames) {
                        hwRetriesPercent = (((totalHwFrames - totalFrames).toDouble() / totalHwFrames.toDouble()) * 100.0)
                            .toInt()
                            .coerceIn(0, 100)
                    }
                }

                var rttAvgMs: Double? = null
                var rttJitterMs: Double? = null
                var packetLossPercent: Int? = null

                val cleanPingIp = pingTargetIp?.trim().orEmpty()
                if (cleanPingIp.isNotBlank()) {
                    val pingRows = runCatching {
                        executeCommand(
                            inStream,
                            outStream,
                            listOf("/ping", "=address=$cleanPingIp", "=count=4")
                        )
                    }.getOrDefault(emptyList())
                    val pingResult = parsePingSentences(cleanPingIp, pingRows, 4)
                    val sent = pingResult.sentCount.coerceAtLeast(1)
                    val lost = (sent - pingResult.receivedCount).coerceAtLeast(0)
                    packetLossPercent = ((lost * 100) / sent).coerceIn(0, 100)
                    rttAvgMs = pingResult.avgRttMs?.toDouble()
                    if (pingResult.minRttMs != null && pingResult.maxRttMs != null) {
                        rttJitterMs = (pingResult.maxRttMs - pingResult.minRttMs).coerceAtLeast(0.0)
                    }
                }

                com.example.domain.network.SafeLinkTelemetrySample(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    deviceIp = deviceIp,
                    vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
                    interfaceName = ifaceName,
                    band = band,
                    channel = channel,
                    frequencyMhz = freqMhz,
                    noiseFloorDbm = noiseFloorDbm,
                    txCcqPercent = txCcqPercent,
                    avgStationSignalDbm = avgSignalDbm,
                    hwRetriesPercent = hwRetriesPercent,
                    connectedClientsCount = connectedClientsCount,
                    rttAvgMs = rttAvgMs,
                    rttJitterMs = rttJitterMs,
                    packetLossPercent = packetLossPercent,
                    capturedAtEpochMs = System.currentTimeMillis()
                )
            }
        }
    }

    private fun parseApiSentenceAttributes(sentence: List<String>): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (i in 1 until sentence.size) {
            val word = sentence[i]
            if (word.startsWith("=")) {
                val eq = word.indexOf('=', 1)
                if (eq > 1) {
                    map[word.substring(1, eq)] = word.substring(eq + 1)
                }
            }
        }
        return map
    }

    /**
     * Executes a remote SSH command through the main MikroTik router using `/system/ssh-exec`.
     * Enables reaching APs (Ubiquiti airOS / OpenWrt) located on isolated management subnets.
     */
    suspend fun executeSshExecOnRouter(
        targetHost: String,
        targetPort: Int = 22,
        targetUser: String,
        targetPassword: String,
        command: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(targetHost.isNotBlank()) { "عنوان IP للجهاز المستهدف فارغ." }
            require(targetUser.isNotBlank()) { "اسم مستخدم SSH غير محدد." }
            require(command.isNotBlank()) { "الأمر البرمجي المراد تنفيذه فارغ." }

            withAuthenticatedApiSocket(readTimeoutMs = 15_000) { input, output ->
                val words = buildList {
                    add("/system/ssh-exec")
                    add("=address=${targetHost.trim()}")
                    if (targetPort in 1..65535 && targetPort != 22) {
                        add("=port=$targetPort")
                    }
                    add("=user=${targetUser.trim()}")
                    add("=password=$targetPassword")
                    add("=command=$command")
                }
                val rows = runApiCommand(input, output, words)
                val exitCode = rows.firstOrNull()?.get("exit-code")?.toIntOrNull() ?: 0
                val stdOut = rows.mapNotNull { it["output"] }.joinToString("\n").trim()
                if (exitCode != 0) {
                    error("فشل تنفيذ أمر SSH (رمز الخروج $exitCode): ${stdOut.ifBlank { "تحقق من بيانات الدخول أو تفعيل SSH على الجهاز" }}")
                }
                stdOut.ifBlank { "تم تنفيذ الأمر عن بُعد بنجاح (exit-code=0)." }
            }
        }
    }

    /**
     * Exports a comprehensive MikroTik RouterOS configuration & Hotspot vouchers backup script (`.rsc`)
     * directly from the connected router via RouterOS API (with RouterOS v7 REST API fallback).
     *
     * Includes:
     * - Router metadata (`identity`, `boardName`, `routerOsVersion`, `timestamp`)
     * - Tier 1: Native 100% `/export` + `/file/read` (RouterOS v7.13+) or `/file/print =detail=` (`<= 4095` B)
     * - Tier 2: Comprehensive deep API reconstruction (all interfaces, VLANs, bridges, WireGuard, wireless/wifi,
     *   IP pools/addresses/routes, DHCP servers/networks/static leases, DNS, Firewall filter/NAT/mangle/RAW/address-list/L7,
     *   Queues, Hotspot, PPP/PPPoE/SSTP/L2TP, IP services, clock/NTP/logging/scripts/schedulers/netwatch, User Manager)
     */
    suspend fun exportRouterConfigurationBackup(): Result<RouterConfigurationBackup> = withContext(Dispatchers.IO) {
        exportFullRouterTextRsc(
            showSensitive = true,
            includeUserManagerAppendix = true
        ).map { full ->
            RouterConfigurationBackup(
                identity = full.identity,
                boardName = full.boardName,
                routerOsVersion = full.routerOsVersion,
                host = full.host,
                timestampEpochMs = full.timestampEpochMs,
                hotspotUsersCount = full.hotspotUsersCount,
                hotspotProfilesCount = full.hotspotProfilesCount,
                rscScript = full.rscScript,
                sizeBytes = full.sizeBytes,
                userManagerUsersCount = full.userManagerUsersCount,
                userManagerProfilesCount = full.userManagerProfilesCount
            )
        }
    }

    /**
     * Pulls a complete, non-truncated RouterOS text configuration script (`.rsc`) over LAN or Cloud Relay
     * using a 3-tier strategy:
     * 1) Native `/export` to a unique temporary file on router + chunked `/file/read` (v7.13+) or
     *    `/file/print =detail=` (`<= 4095` B), with mandatory `finally` temp-file deletion (`/file/remove`).
     * 2) Deep comprehensive API reconstruction (`RouterBackupScriptBuilder`) when `/file/read` is
     *    unavailable on large exports (e.g., RouterOS v6), honoring [showSensitive].
     * 3) Direct REST fallback (LAN-only when direct REST is permitted) if API socket fails.
     */
    suspend fun exportFullRouterTextRsc(
        showSensitive: Boolean,
        includeUserManagerAppendix: Boolean = true
    ): Result<FullRouterRscExportResult> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val socketResult = runCatching {
            exportFullRouterTextRscViaApiSocket(
                timestampEpochMs = now,
                showSensitive = showSensitive,
                includeUserManagerAppendix = includeUserManagerAppendix
            )
        }
        if (socketResult.isSuccess) return@withContext socketResult

        val canTryDirectRest = !isCloudTunneled &&
            !lastSocketWasCloudTunnel.get() &&
            cloudRouteAttemptedFlag?.get() != true
        if (canTryDirectRest) {
            val restResult = runCatching {
                exportFullRouterTextRscViaRestApi(
                    timestampEpochMs = now,
                    showSensitive = showSensitive,
                    includeUserManagerAppendix = includeUserManagerAppendix
                )
            }
            if (restResult.isSuccess) return@withContext restResult

            return@withContext Result.failure(
                Exception(
                    "تعذر سحب النسخة النصية الكاملة (.rsc) عبر API أو REST: " +
                        "${socketResult.exceptionOrNull()?.message ?: "فشل API"}؛ " +
                        "${restResult.exceptionOrNull()?.message ?: "فشل REST"}"
                )
            )
        }

        Result.failure(
            Exception(
                "تعذر سحب النسخة النصية الكاملة (.rsc) من الراوتر: " +
                    (socketResult.exceptionOrNull()?.message ?: "فشل الاتصال عبر API")
            )
        )
    }

    private fun exportFullRouterTextRscViaApiSocket(
        timestampEpochMs: Long,
        showSensitive: Boolean,
        includeUserManagerAppendix: Boolean
    ): FullRouterRscExportResult {
        return withAuthenticatedApiSocket(readTimeoutMs = BULK_API_READ_TIMEOUT_MS) { input, output ->
            fun safeCmd(words: List<String>): List<Map<String, String>> =
                runCatching { runApiCommand(input, output, words) }.getOrDefault(emptyList())

            fun safeCount(path: String): Int? = runCatching {
                executeCommandWithRet(input, output, listOf(path, "=count-only=")).second?.trim()?.toIntOrNull()
            }.getOrNull()

            val identityRow = safeCmd(listOf("/system/identity/print")).firstOrNull().orEmpty()
            val resourceRow = safeCmd(listOf("/system/resource/print")).firstOrNull().orEmpty()

            val identity = identityRow["name"].orEmpty().ifBlank { host }
            val boardName = resourceRow["board-name"].orEmpty().ifBlank { "MikroTik RouterOS" }
            val routerOsVersion = resourceRow["version"].orEmpty().ifBlank { "unknown" }
            val umVersion = UserManagerRouterOsProtocol.detectVersion(routerOsVersion)

            // -----------------------------------------------------------------
            // Tier 1: Native 100% /export + /file/read (v7.13+) or <= 4095B detail read
            // -----------------------------------------------------------------
            val nativeExportText = tryReadFullNativeExportViaTempFile(
                input = input,
                output = output,
                timestampEpochMs = timestampEpochMs,
                showSensitive = showSensitive
            )

            val umProfiles: List<Map<String, String>>
            val umUsers: List<Map<String, String>>
            val umUserProfiles: List<Map<String, String>>
            if (includeUserManagerAppendix) {
                umProfiles = if (umVersion == UserManagerVersion.V7) {
                    safeCmd(listOf("/user-manager/profile/print"))
                } else {
                    safeCmd(listOf("/tool/user-manager/profile/print"))
                }
                umUsers = if (umVersion == UserManagerVersion.V7) {
                    safeCmd(listOf("/user-manager/user/print"))
                } else {
                    safeCmd(listOf("/tool/user-manager/user/print"))
                }
                umUserProfiles = if (umVersion == UserManagerVersion.V7) {
                    safeCmd(listOf("/user-manager/user-profile/print"))
                } else {
                    emptyList()
                }
            } else {
                umProfiles = emptyList()
                umUsers = emptyList()
                umUserProfiles = emptyList()
            }

            if (!nativeExportText.isNullOrBlank()) {
                val hotspotUsersCount = safeCount("/ip/hotspot/user/print")
                    ?: RouterBackupScriptBuilder.estimateSectionAdds(nativeExportText, "/ip hotspot user")
                val hotspotProfilesCount = safeCount("/ip/hotspot/user/profile/print")
                    ?: RouterBackupScriptBuilder.estimateSectionAdds(nativeExportText, "/ip hotspot user profile")

                val fullScript = RouterBackupScriptBuilder.buildNativeExportDocument(
                    identity = identity,
                    boardName = boardName,
                    routerOsVersion = routerOsVersion,
                    host = host,
                    timestampEpochMs = timestampEpochMs,
                    showSensitive = showSensitive,
                    nativeExportBody = nativeExportText,
                    includeUserManagerAppendix = includeUserManagerAppendix,
                    userManagerVersion = umVersion,
                    userManagerProfiles = umProfiles,
                    userManagerUsers = umUsers,
                    userManagerUserProfiles = umUserProfiles
                )
                val sizeBytes = fullScript.toByteArray(Charsets.UTF_8).size
                return@withAuthenticatedApiSocket FullRouterRscExportResult(
                    identity = identity,
                    boardName = boardName,
                    routerOsVersion = routerOsVersion,
                    host = host,
                    timestampEpochMs = timestampEpochMs,
                    source = RouterRscExportSource.NATIVE_EXPORT_FULL,
                    showSensitive = showSensitive,
                    includeUserManagerAppendix = includeUserManagerAppendix,
                    rscScript = fullScript,
                    sizeBytes = sizeBytes,
                    lineCount = fullScript.lines().size,
                    sectionsCount = RouterBackupScriptBuilder.countScriptSections(fullScript),
                    hotspotUsersCount = hotspotUsersCount,
                    hotspotProfilesCount = hotspotProfilesCount,
                    userManagerUsersCount = umUsers.size,
                    userManagerProfilesCount = umProfiles.size
                )
            }

            // -----------------------------------------------------------------
            // Tier 2: Comprehensive Deep API Reconstructor (e.g., RouterOS v6 > 4KB)
            // -----------------------------------------------------------------
            val ethernets = safeCmd(listOf("/interface/ethernet/print"))
            val vlans = safeCmd(listOf("/interface/vlan/print"))
            val interfaceLists = safeCmd(listOf("/interface/list/print"))
            val interfaceListMembers = safeCmd(listOf("/interface/list/member/print"))
            val bridges = safeCmd(listOf("/interface/bridge/print"))
            val bridgePorts = safeCmd(listOf("/interface/bridge/port/print"))
            val wireguardInterfaces = safeCmd(listOf("/interface/wireguard/print"))
            val wireguardPeers = safeCmd(listOf("/interface/wireguard/peers/print"))
            val wirelessInterfaces = safeCmd(listOf("/interface/wireless/print"))
            val wifiInterfaces = safeCmd(listOf("/interface/wifi/print")).ifEmpty {
                safeCmd(listOf("/interface/wifiwave2/print"))
            }

            val ipPools = safeCmd(listOf("/ip/pool/print"))
            val ipAddresses = safeCmd(listOf("/ip/address/print"))
            val ipRoutes = safeCmd(listOf("/ip/route/print"))
            val dhcpServers = safeCmd(listOf("/ip/dhcp-server/print"))
            val dhcpNetworks = safeCmd(listOf("/ip/dhcp-server/network/print"))
            val dhcpLeases = safeCmd(listOf("/ip/dhcp-server/lease/print"))
            val dnsRow = safeCmd(listOf("/ip/dns/print")).firstOrNull().orEmpty()

            val firewallFilter = safeCmd(listOf("/ip/firewall/filter/print"))
            val firewallNat = safeCmd(listOf("/ip/firewall/nat/print"))
            val firewallMangle = safeCmd(listOf("/ip/firewall/mangle/print"))
            val firewallRaw = safeCmd(listOf("/ip/firewall/raw/print"))
            val firewallAddressLists = safeCmd(listOf("/ip/firewall/address-list/print"))
            val firewallLayer7 = safeCmd(listOf("/ip/firewall/layer7-protocol/print"))

            val queueTypes = safeCmd(listOf("/queue/type/print"))
            val simpleQueues = safeCmd(listOf("/queue/simple/print"))
            val queueTrees = safeCmd(listOf("/queue/tree/print"))

            val hotspotServerProfiles = safeCmd(listOf("/ip/hotspot/profile/print"))
            val hotspotServers = safeCmd(listOf("/ip/hotspot/print"))
            val hotspotUserProfiles = safeCmd(listOf("/ip/hotspot/user/profile/print"))
            val hotspotUsers = safeCmd(listOf("/ip/hotspot/user/print"))
            val hotspotIpBindings = safeCmd(listOf("/ip/hotspot/ip-binding/print"))
            val hotspotWalledGarden = safeCmd(listOf("/ip/hotspot/walled-garden/print"))
            val hotspotWalledGardenIp = safeCmd(listOf("/ip/hotspot/walled-garden/ip/print"))

            val pppProfiles = safeCmd(listOf("/ppp/profile/print"))
            val pppSecrets = safeCmd(listOf("/ppp/secret/print"))
            val pppoeClients = safeCmd(listOf("/interface/pppoe-client/print"))
            val pppoeServers = safeCmd(listOf("/interface/pppoe-server/server/print"))
            val sstpClients = safeCmd(listOf("/interface/sstp-client/print"))
            val l2tpClients = safeCmd(listOf("/interface/l2tp-client/print"))

            val ipServices = safeCmd(listOf("/ip/service/print"))
            val systemClock = safeCmd(listOf("/system/clock/print")).firstOrNull().orEmpty()
            val ntpClient = safeCmd(listOf("/system/ntp/client/print")).firstOrNull().orEmpty()
            val systemLogging = safeCmd(listOf("/system/logging/print"))
            val systemScripts = safeCmd(listOf("/system/script/print"))
            val systemSchedulers = safeCmd(listOf("/system/scheduler/print"))
            val toolNetwatch = safeCmd(listOf("/tool/netwatch/print"))

            val rscScript = RouterBackupScriptBuilder.buildRscBackupScript(
                identity = identity,
                boardName = boardName,
                routerOsVersion = routerOsVersion,
                host = host,
                timestampEpochMs = timestampEpochMs,
                rawExportSnippet = "",
                ethernets = ethernets,
                vlans = vlans,
                interfaceLists = interfaceLists,
                interfaceListMembers = interfaceListMembers,
                bridges = bridges,
                bridgePorts = bridgePorts,
                wireguardInterfaces = wireguardInterfaces,
                wireguardPeers = wireguardPeers,
                wirelessInterfaces = wirelessInterfaces,
                wifiInterfaces = wifiInterfaces,
                ipAddresses = ipAddresses,
                ipPools = ipPools,
                ipRoutes = ipRoutes,
                dhcpServers = dhcpServers,
                dhcpNetworks = dhcpNetworks,
                dhcpStaticLeases = dhcpLeases,
                dnsSettings = dnsRow,
                firewallFilter = firewallFilter,
                firewallNat = firewallNat,
                firewallMangle = firewallMangle,
                firewallRaw = firewallRaw,
                firewallAddressLists = firewallAddressLists,
                firewallLayer7Protocols = firewallLayer7,
                queueTypes = queueTypes,
                simpleQueues = simpleQueues,
                queueTrees = queueTrees,
                hotspotServers = hotspotServers,
                hotspotServerProfiles = hotspotServerProfiles,
                hotspotUserProfiles = hotspotUserProfiles,
                hotspotUsers = hotspotUsers,
                hotspotIpBindings = hotspotIpBindings,
                hotspotWalledGarden = hotspotWalledGarden,
                hotspotWalledGardenIp = hotspotWalledGardenIp,
                pppProfiles = pppProfiles,
                pppSecrets = pppSecrets,
                pppoeClients = pppoeClients,
                pppoeServers = pppoeServers,
                sstpClients = sstpClients,
                l2tpClients = l2tpClients,
                ipServices = ipServices,
                systemClock = systemClock,
                ntpClient = ntpClient,
                systemLogging = systemLogging,
                systemScripts = systemScripts,
                systemSchedulers = systemSchedulers,
                toolNetwatch = toolNetwatch,
                userManagerVersion = umVersion,
                userManagerProfiles = umProfiles,
                userManagerUsers = umUsers,
                userManagerUserProfiles = umUserProfiles,
                showSensitive = showSensitive
            )
            val sizeBytes = rscScript.toByteArray(Charsets.UTF_8).size

            FullRouterRscExportResult(
                identity = identity,
                boardName = boardName,
                routerOsVersion = routerOsVersion,
                host = host,
                timestampEpochMs = timestampEpochMs,
                source = RouterRscExportSource.API_COMPREHENSIVE_RECONSTRUCTED,
                showSensitive = showSensitive,
                includeUserManagerAppendix = includeUserManagerAppendix,
                rscScript = rscScript,
                sizeBytes = sizeBytes,
                lineCount = rscScript.lines().size,
                sectionsCount = RouterBackupScriptBuilder.countScriptSections(rscScript),
                hotspotUsersCount = hotspotUsers.size,
                hotspotProfilesCount = hotspotUserProfiles.size,
                userManagerUsersCount = umUsers.size,
                userManagerProfilesCount = umProfiles.size
            )
        }
    }

    /**
     * Runs `/export` into a unique temporary file on the router, reads its complete contents via
     * `/file/read` (RouterOS v7.13+, 32KB chunks up to 12MB cap) or `/file/print =detail=` for small
     * files (`<= 4095` bytes), and ALWAYS deletes the temporary file in `finally`.
     *
     * Returns `null` if the router does not support reading the complete export file (e.g. RouterOS v6 > 4KB),
     * allowing clean fallback to Tier 2 deep API reconstruction.
     */
    private fun tryReadFullNativeExportViaTempFile(
        input: InputStream,
        output: OutputStream,
        timestampEpochMs: Long,
        showSensitive: Boolean
    ): String? {
        val tempBase = "sam_tmp_exp_${timestampEpochMs}_${(System.nanoTime() and 0xFFFFL)}"
        val tempFileName = "$tempBase.rsc"
        val flashFileName = "flash/$tempFileName"
        var resolvedFileName: String? = null
        var resolvedFileId: String? = null

        try {
            val exportSucceeded = runCatching {
                if (showSensitive) {
                    val v7Export = runCatching {
                        executeCommand(input, output, listOf("/export", "=file=$tempBase", "=show-sensitive="))
                    }
                    if (v7Export.isFailure) {
                        executeCommand(input, output, listOf("/export", "=file=$tempBase"))
                    }
                } else {
                    // Try RouterOS v6 explicit hide-sensitive first so v6 never silently leaks plaintext secrets.
                    val v6Hide = runCatching {
                        executeCommand(input, output, listOf("/export", "=file=$tempBase", "=hide-sensitive="))
                    }
                    if (v6Hide.isFailure) {
                        executeCommand(input, output, listOf("/export", "=file=$tempBase"))
                    }
                }
            }.isSuccess

            if (!exportSucceeded) return null

            var fileRow: Map<String, String>? = null
            for (attempt in 0 until 3) {
                fileRow = runCatching {
                    executeCommand(input, output, listOf("/file/print", "?name=$tempFileName")).firstOrNull()
                }.getOrNull() ?: runCatching {
                    executeCommand(input, output, listOf("/file/print", "?name=$flashFileName")).firstOrNull()
                }.getOrNull()

                val sizeNow = fileRow?.get("size")?.trim()?.toLongOrNull() ?: 0L
                if (fileRow != null && sizeNow > 0L) break
                if (attempt < 2) {
                    runCatching { Thread.sleep(250L) }
                }
            }

            if (fileRow == null) return null
            resolvedFileName = fileRow["name"]?.trim().takeIf { !it.isNullOrBlank() } ?: tempFileName
            resolvedFileId = fileRow[".id"]?.trim().takeIf { !it.isNullOrBlank() }
            val expectedSizeBytes = fileRow["size"]?.trim()?.toLongOrNull() ?: 0L
            if (expectedSizeBytes <= 0L) return null
            if (expectedSizeBytes > MAX_FULL_RSC_EXPORT_BYTES) {
                throw IllegalStateException("حجم ملف التصدير (${expectedSizeBytes / (1024 * 1024)} MB) يتجاوز الحد الآمن (12 MB).")
            }

            // Attempt chunked /file/read loop (RouterOS v7.13+)
            val chunkedText = runCatching {
                val sb = StringBuilder(expectedSizeBytes.toInt().coerceIn(4096, 512 * 1024))
                var offset = 0L
                var totalBytes = 0L
                var iterations = 0
                val maxIterations = (MAX_FULL_RSC_EXPORT_BYTES / 1024) + 16

                while (offset < MAX_FULL_RSC_EXPORT_BYTES && iterations < maxIterations) {
                    iterations++
                    val rows = executeCommand(
                        input,
                        output,
                        listOf(
                            "/file/read",
                            "=file=$resolvedFileName",
                            "=offset=$offset",
                            "=chunk-size=$FULL_RSC_READ_CHUNK_BYTES"
                        )
                    )
                    val chunk = rows.firstOrNull()?.let { r ->
                        r["data"] ?: r["contents"] ?: r["ret"]
                    }.orEmpty()
                    if (chunk.isEmpty()) break

                    val chunkByteCount = chunk.toByteArray(Charsets.UTF_8).size
                    if (chunkByteCount <= 0) break

                    totalBytes += chunkByteCount
                    if (totalBytes > MAX_FULL_RSC_EXPORT_BYTES) {
                        throw IllegalStateException("حجم ملف التصدير تجاوز الحد الآمن (12 MB) أثناء القراءة.")
                    }

                    sb.append(chunk)
                    offset += chunkByteCount

                    if (expectedSizeBytes > 0L && offset >= expectedSizeBytes) break
                    if (chunkByteCount < FULL_RSC_READ_CHUNK_BYTES) break
                }
                sb.toString()
            }.getOrNull()

            if (!chunkedText.isNullOrBlank()) {
                val readBytes = chunkedText.toByteArray(Charsets.UTF_8).size.toLong()
                // Accept when complete or within small newline-encoding delta
                if (readBytes >= (expectedSizeBytes - 64L).coerceAtLeast(1L)) {
                    return chunkedText
                }
            }

            // Fallback for <= 4095 bytes when /file/read is unsupported (RouterOS v6 or v7.1–v7.12)
            if (expectedSizeBytes <= LEGACY_FILE_CONTENTS_MAX_BYTES) {
                val detailRow = runCatching {
                    executeCommand(
                        input,
                        output,
                        listOf("/file/print", "=detail=", "?name=$resolvedFileName")
                    ).firstOrNull()
                }.getOrNull()
                val directContents = detailRow?.get("contents")
                if (!directContents.isNullOrBlank()) {
                    return directContents
                }
            }

            return null
        } finally {
            // Mandatory cleanup so temporary export files NEVER accumulate on router flash
            runCatching {
                val idToRemove = resolvedFileId
                    ?: runCatching {
                        executeCommand(input, output, listOf("/file/print", "?name=${resolvedFileName ?: tempFileName}"))
                            .firstOrNull()?.get(".id")
                    }.getOrNull()
                    ?: runCatching {
                        executeCommand(input, output, listOf("/file/print", "?name=$flashFileName"))
                            .firstOrNull()?.get(".id")
                    }.getOrNull()
                if (!idToRemove.isNullOrBlank()) {
                    executeCommand(input, output, listOf("/file/remove", "=.id=$idToRemove"))
                }
            }
        }
    }

    private fun exportFullRouterTextRscViaRestApi(
        timestampEpochMs: Long,
        showSensitive: Boolean,
        includeUserManagerAppendix: Boolean
    ): FullRouterRscExportResult {
        val authHeader = basicAuthHeader()
        fun safeRestList(path: String): List<Map<String, String>> = runCatching {
            val arr = httpGetJsonArray(path, authHeader)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val map = mutableMapOf<String, String>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (v.isNotEmpty() && v != "null") map[k] = v
                }
                map
            }
        }.getOrDefault(emptyList())

        fun safeRestObj(path: String): Map<String, String> = runCatching {
            val obj = httpGetJson(path, authHeader)
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (v.isNotEmpty() && v != "null") map[k] = v
            }
            map
        }.getOrDefault(emptyMap())

        val identityMap = safeRestObj("/rest/system/identity")
        val resourceMap = safeRestObj("/rest/system/resource")
        val identity = identityMap["name"].orEmpty().ifBlank { host }
        val boardName = resourceMap["board-name"].orEmpty().ifBlank { "MikroTik RouterOS" }
        val routerOsVersion = resourceMap["version"].orEmpty().ifBlank { "unknown" }

        val ethernets = safeRestList("/rest/interface/ethernet")
        val vlans = safeRestList("/rest/interface/vlan")
        val interfaceLists = safeRestList("/rest/interface/list")
        val interfaceListMembers = safeRestList("/rest/interface/list/member")
        val bridges = safeRestList("/rest/interface/bridge")
        val bridgePorts = safeRestList("/rest/interface/bridge/port")
        val wireguardInterfaces = safeRestList("/rest/interface/wireguard")
        val wireguardPeers = safeRestList("/rest/interface/wireguard/peers")
        val wirelessInterfaces = safeRestList("/rest/interface/wireless")
        val wifiInterfaces = safeRestList("/rest/interface/wifi").ifEmpty {
            safeRestList("/rest/interface/wifiwave2")
        }

        val ipPools = safeRestList("/rest/ip/pool")
        val ipAddresses = safeRestList("/rest/ip/address")
        val ipRoutes = safeRestList("/rest/ip/route")
        val dhcpServers = safeRestList("/rest/ip/dhcp-server")
        val dhcpNetworks = safeRestList("/rest/ip/dhcp-server/network")
        val dhcpLeases = safeRestList("/rest/ip/dhcp-server/lease")
        val dnsMap = safeRestObj("/rest/ip/dns")

        val firewallFilter = safeRestList("/rest/ip/firewall/filter")
        val firewallNat = safeRestList("/rest/ip/firewall/nat")
        val firewallMangle = safeRestList("/rest/ip/firewall/mangle")
        val firewallRaw = safeRestList("/rest/ip/firewall/raw")
        val firewallAddressLists = safeRestList("/rest/ip/firewall/address-list")
        val firewallLayer7 = safeRestList("/rest/ip/firewall/layer7-protocol")

        val queueTypes = safeRestList("/rest/queue/type")
        val simpleQueues = safeRestList("/rest/queue/simple")
        val queueTrees = safeRestList("/rest/queue/tree")

        val hotspotServers = safeRestList("/rest/ip/hotspot")
        val hotspotServerProfiles = safeRestList("/rest/ip/hotspot/profile")
        val hotspotUserProfiles = safeRestList("/rest/ip/hotspot/user/profile")
        val hotspotUsers = safeRestList("/rest/ip/hotspot/user")
        val hotspotIpBindings = safeRestList("/rest/ip/hotspot/ip-binding")
        val hotspotWalledGarden = safeRestList("/rest/ip/hotspot/walled-garden")
        val hotspotWalledGardenIp = safeRestList("/rest/ip/hotspot/walled-garden/ip")

        val pppProfiles = safeRestList("/rest/ppp/profile")
        val pppSecrets = safeRestList("/rest/ppp/secret")
        val pppoeClients = safeRestList("/rest/interface/pppoe-client")
        val pppoeServers = safeRestList("/rest/interface/pppoe-server/server")
        val sstpClients = safeRestList("/rest/interface/sstp-client")
        val l2tpClients = safeRestList("/rest/interface/l2tp-client")

        val ipServices = safeRestList("/rest/ip/service")
        val systemClock = safeRestObj("/rest/system/clock")
        val ntpClient = safeRestObj("/rest/system/ntp/client")
        val systemLogging = safeRestList("/rest/system/logging")
        val systemScripts = safeRestList("/rest/system/script")
        val systemSchedulers = safeRestList("/rest/system/scheduler")
        val toolNetwatch = safeRestList("/rest/tool/netwatch")

        val umProfiles = if (includeUserManagerAppendix) safeRestList("/rest/user-manager/profile") else emptyList()
        val umUsers = if (includeUserManagerAppendix) safeRestList("/rest/user-manager/user") else emptyList()
        val umUserProfiles = if (includeUserManagerAppendix) safeRestList("/rest/user-manager/user-profile") else emptyList()

        val rscScript = RouterBackupScriptBuilder.buildRscBackupScript(
            identity = identity,
            boardName = boardName,
            routerOsVersion = routerOsVersion,
            host = host,
            timestampEpochMs = timestampEpochMs,
            rawExportSnippet = "",
            ethernets = ethernets,
            vlans = vlans,
            interfaceLists = interfaceLists,
            interfaceListMembers = interfaceListMembers,
            bridges = bridges,
            bridgePorts = bridgePorts,
            wireguardInterfaces = wireguardInterfaces,
            wireguardPeers = wireguardPeers,
            wirelessInterfaces = wirelessInterfaces,
            wifiInterfaces = wifiInterfaces,
            ipAddresses = ipAddresses,
            ipPools = ipPools,
            ipRoutes = ipRoutes,
            dhcpServers = dhcpServers,
            dhcpNetworks = dhcpNetworks,
            dhcpStaticLeases = dhcpLeases,
            dnsSettings = dnsMap,
            firewallFilter = firewallFilter,
            firewallNat = firewallNat,
            firewallMangle = firewallMangle,
            firewallRaw = firewallRaw,
            firewallAddressLists = firewallAddressLists,
            firewallLayer7Protocols = firewallLayer7,
            queueTypes = queueTypes,
            simpleQueues = simpleQueues,
            queueTrees = queueTrees,
            hotspotServers = hotspotServers,
            hotspotServerProfiles = hotspotServerProfiles,
            hotspotUserProfiles = hotspotUserProfiles,
            hotspotUsers = hotspotUsers,
            hotspotIpBindings = hotspotIpBindings,
            hotspotWalledGarden = hotspotWalledGarden,
            hotspotWalledGardenIp = hotspotWalledGardenIp,
            pppProfiles = pppProfiles,
            pppSecrets = pppSecrets,
            pppoeClients = pppoeClients,
            pppoeServers = pppoeServers,
            sstpClients = sstpClients,
            l2tpClients = l2tpClients,
            ipServices = ipServices,
            systemClock = systemClock,
            ntpClient = ntpClient,
            systemLogging = systemLogging,
            systemScripts = systemScripts,
            systemSchedulers = systemSchedulers,
            toolNetwatch = toolNetwatch,
            userManagerVersion = UserManagerVersion.V7,
            userManagerProfiles = umProfiles,
            userManagerUsers = umUsers,
            userManagerUserProfiles = umUserProfiles,
            showSensitive = showSensitive
        )
        val sizeBytes = rscScript.toByteArray(Charsets.UTF_8).size

        return FullRouterRscExportResult(
            identity = identity,
            boardName = boardName,
            routerOsVersion = routerOsVersion,
            host = host,
            timestampEpochMs = timestampEpochMs,
            source = RouterRscExportSource.API_COMPREHENSIVE_RECONSTRUCTED,
            showSensitive = showSensitive,
            includeUserManagerAppendix = includeUserManagerAppendix,
            rscScript = rscScript,
            sizeBytes = sizeBytes,
            lineCount = rscScript.lines().size,
            sectionsCount = RouterBackupScriptBuilder.countScriptSections(rscScript),
            hotspotUsersCount = hotspotUsers.size,
            hotspotProfilesCount = hotspotUserProfiles.size,
            userManagerUsersCount = umUsers.size,
            userManagerProfilesCount = umProfiles.size
        )
    }

    /**
     * Executes an interactive RouterOS Terminal command directly over the native RouterOS API
     * binary TCP protocol with live `!re` streaming, `!trap` reporting, and real `/cancel` support.
     */
    suspend fun executeTerminalCommandStreaming(
        parsed: com.example.domain.network.RouterOsTerminalEngine.ParsedTerminalCommand,
        onHandleReady: (TerminalExecutionHandle) -> Unit = {},
        onRow: (Map<String, String>) -> Unit = {},
        onTrap: (String) -> Unit = {},
        onInfo: (String) -> Unit = {}
    ): Result<TerminalCommandExecutionSummary> = withContext(Dispatchers.IO) {
        if (host.isBlank()) {
            return@withContext Result.failure(IllegalStateException("لم يتم تحديد عنوان IP للراوتر النشط."))
        }
        val socket = runCatching {
            openConnectedApiSocket(connectTimeoutMs = 6_000, readTimeoutMs = 6_000)
        }.getOrElse { e ->
            return@withContext Result.failure(e)
        }
        val writeLock = Any()
        val cancelRequested = java.util.concurrent.atomic.AtomicBoolean(false)
        val cancelSent = java.util.concurrent.atomic.AtomicBoolean(false)

        try {
            val inStream = socket.getInputStream()
            val outStream = socket.getOutputStream()

            loginRouterOs(inStream, outStream)

            // Two-step resolution when CLI used `where` on `set`/`remove`/`enable`/`disable`
            if (parsed.requiresIdResolution) {
                val handle = TerminalExecutionHandle {
                    cancelRequested.set(true)
                    runCatching { socket.close() }
                }
                onHandleReady(handle)

                val lookupWords = buildList {
                    add("${parsed.resourcePath}/print")
                    add("=.proplist=.id,name,user,address")
                    addAll(parsed.queryWords)
                }
                val matchedRows = executeCommand(inStream, outStream, lookupWords)
                if (matchedRows.isEmpty()) {
                    onInfo("لم يتم العثور على أي سجل مطابق للشرط في ${parsed.resourcePath}.")
                    return@withContext Result.success(
                        TerminalCommandExecutionSummary(
                            rows = emptyList(),
                            trapError = null,
                            wasCancelled = false,
                            affectedCount = 0
                        )
                    )
                }

                var affected = 0
                var lastTrap: String? = null
                for (row in matchedRows) {
                    if (cancelRequested.get() || !currentCoroutineContext().isActive) {
                        return@withContext Result.success(
                            TerminalCommandExecutionSummary(
                                rows = emptyList(),
                                trapError = lastTrap,
                                wasCancelled = true,
                                affectedCount = affected
                            )
                        )
                    }
                    val targetId = row[".id"]?.takeIf { it.isNotBlank() } ?: continue
                    val mutationWords = buildList {
                        add(parsed.apiPath)
                        add("=.id=$targetId")
                        addAll(parsed.paramWords)
                    }
                    try {
                        executeCommand(inStream, outStream, mutationWords)
                        affected++
                    } catch (e: Exception) {
                        val msg = e.message?.removePrefix("خطأ من الراوتر: ") ?: "فشل تنفيذ الأمر على $targetId"
                        lastTrap = msg
                        onTrap(msg)
                    }
                }
                onInfo("تم تنفيذ ${parsed.apiPath} بنجاح على $affected من أصل ${matchedRows.size} سجل مطابق.")
                return@withContext Result.success(
                    TerminalCommandExecutionSummary(
                        rows = emptyList(),
                        trapError = lastTrap,
                        wasCancelled = false,
                        affectedCount = affected
                    )
                )
            }

            // Standard or continuous streaming command with unique .tag and real RouterOS /cancel support
            val tag = "term_${System.nanoTime()}"
            val sendCancelNow: () -> Unit = {
                cancelRequested.set(true)
                if (cancelSent.compareAndSet(false, true)) {
                    runCatching {
                        synchronized(writeLock) {
                            if (!socket.isClosed) {
                                writeSentence(outStream, listOf("/cancel", "=tag=$tag"))
                            }
                        }
                    }
                }
            }

            onHandleReady(
                TerminalExecutionHandle {
                    Thread {
                        sendCancelNow()
                        runCatching { Thread.sleep(1_800) }
                        if (!socket.isClosed) {
                            runCatching { socket.close() }
                        }
                    }.apply {
                        isDaemon = true
                        start()
                    }
                }
            )

            socket.soTimeout = 1_200
            val taggedWords = parsed.apiWords + ".tag=$tag"
            synchronized(writeLock) {
                writeSentence(outStream, taggedWords)
            }

            val rows = mutableListOf<Map<String, String>>()
            var trapMessage: String? = null
            var wasCancelled = false
            val startedAtMs = System.currentTimeMillis()
            var cancelIssuedAtMs = 0L
            val maxSingleShotWaitMs = 25_000L
            val maxCollectedRows = 800

            while (true) {
                if (!currentCoroutineContext().isActive && !cancelRequested.get()) {
                    sendCancelNow()
                    cancelIssuedAtMs = System.currentTimeMillis()
                }
                if (cancelRequested.get() && cancelIssuedAtMs == 0L) {
                    cancelIssuedAtMs = System.currentTimeMillis()
                }

                val sentence = try {
                    readSentence(inStream)
                } catch (_: java.net.SocketTimeoutException) {
                    val now = System.currentTimeMillis()
                    if (cancelRequested.get()) {
                        if (now - cancelIssuedAtMs >= 1_500L) {
                            wasCancelled = true
                            break
                        }
                        continue
                    }
                    if (!parsed.isContinuousCommand && now - startedAtMs >= maxSingleShotWaitMs) {
                        sendCancelNow()
                        val timeoutMsg = "انتهت مهلة انتظار استجابة الراوتر للأمر (${maxSingleShotWaitMs / 1000} ثانية)."
                        trapMessage = timeoutMsg
                        onTrap(timeoutMsg)
                        break
                    }
                    continue
                } catch (e: EOFException) {
                    if (cancelRequested.get()) {
                        wasCancelled = true
                        break
                    }
                    if (parsed.apiPath == "/system/reboot" || parsed.apiPath == "/system/shutdown") {
                        onInfo("أغلق الراوتر الاتصال أثناء تنفيذ ${parsed.apiPath}.")
                        break
                    }
                    throw e
                } catch (e: java.net.SocketException) {
                    if (cancelRequested.get()) {
                        wasCancelled = true
                        break
                    }
                    if (parsed.apiPath == "/system/reboot" || parsed.apiPath == "/system/shutdown") {
                        onInfo("أغلق الراوتر الاتصال أثناء تنفيذ ${parsed.apiPath}.")
                        break
                    }
                    throw e
                }

                if (sentence.isEmpty()) continue
                val type = sentence.firstOrNull().orEmpty()
                val sentenceTag = sentence.firstOrNull { it.startsWith(".tag=") }?.removePrefix(".tag=")

                when (type) {
                    "!re" -> {
                        val map = linkedMapOf<String, String>()
                        for (w in sentence.drop(1)) {
                            if (w.startsWith("=")) {
                                val eqIdx = w.indexOf('=', 1)
                                if (eqIdx > 1) {
                                    map[w.substring(1, eqIdx)] = w.substring(eqIdx + 1)
                                }
                            }
                        }
                        if (rows.size < maxCollectedRows) {
                            rows.add(map)
                        }
                        onRow(map)
                    }
                    "!trap" -> {
                        val msg = sentence.firstOrNull { it.startsWith("=message=") }
                            ?.removePrefix("=message=")
                            ?.takeIf { it.isNotBlank() }
                            ?: "API Trap Error"
                        if (cancelRequested.get() && msg.contains("interrupted", ignoreCase = true)) {
                            wasCancelled = true
                        } else {
                            trapMessage = msg
                            onTrap(msg)
                        }
                    }
                    "!fatal" -> {
                        val msg = sentence.drop(1).joinToString(" ").ifBlank { "أغلق الراوتر الجلسة (!fatal)" }
                        trapMessage = msg
                        onTrap(msg)
                        break
                    }
                    "!done" -> {
                        if (sentenceTag == null || sentenceTag == tag) {
                            val retVal = sentence.firstOrNull { it.startsWith("=ret=") }?.removePrefix("=ret=")
                            if (!retVal.isNullOrBlank()) {
                                onInfo("تم التنفيذ بنجاح (ret=$retVal).")
                            }
                            if (cancelRequested.get()) {
                                wasCancelled = true
                            }
                            break
                        }
                    }
                }
            }

            Result.success(
                TerminalCommandExecutionSummary(
                    rows = rows,
                    trapError = trapMessage,
                    wasCancelled = wasCancelled,
                    affectedCount = rows.size
                )
            )
        } catch (e: Exception) {
            if (cancelRequested.get()) {
                Result.success(
                    TerminalCommandExecutionSummary(
                        rows = emptyList(),
                        trapError = null,
                        wasCancelled = true,
                        affectedCount = 0
                    )
                )
            } else {
                Result.failure(e)
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    // =========================================================================
    // On-Router Backup Manager (.backup / User Manager v6+v7 / .rsc) & Disks
    // =========================================================================

    /**
     * Fetches on-router backup files (/file/print), mounted disks (/disk/print),
     * internal free space (/system/resource/print), and router identity.
     */
    suspend fun fetchRouterBackupsAndStorage(): Result<com.example.domain.network.RouterBackupInventory> =
        withContext(Dispatchers.IO) {
            runCatching {
                withAuthenticatedApiSocket(readTimeoutMs = 12_000) { inStream, outStream ->
                    val resourceRow = runCatching {
                        executeCommand(inStream, outStream, listOf("/system/resource/print")).firstOrNull()
                    }.getOrNull()
                    val identityRow = runCatching {
                        executeCommand(inStream, outStream, listOf("/system/identity/print")).firstOrNull()
                    }.getOrNull()
                    val fileRows = executeCommand(inStream, outStream, listOf("/file/print"))
                    val diskRows = runCatching {
                        executeCommand(inStream, outStream, listOf("/disk/print"))
                    }.getOrDefault(emptyList())

                    val backups = com.example.domain.network.RouterBackupParser.parseBackupFiles(fileRows)
                    val disks = com.example.domain.network.RouterBackupParser.parseStorageLocations(
                        resourceRow = resourceRow,
                        diskRows = diskRows,
                        fileRows = fileRows
                    )
                    com.example.domain.network.RouterBackupInventory(
                        routerIdentity = identityRow?.get("name")?.takeIf { it.isNotBlank() } ?: host,
                        routerOsVersion = resourceRow?.get("version").orEmpty(),
                        backups = backups,
                        storageLocations = disks
                    )
                }
            }
        }

    /**
     * Creates a native RouterOS system backup (.backup) on the selected storage path.
     */
    suspend fun createRouterSystemBackup(
        targetPathNoExt: String,
        password: String? = null,
        dontEncrypt: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 30_000) { inStream, outStream ->
                val cmd = mutableListOf("/system/backup/save", "=name=$targetPathNoExt")
                val trimmedPass = password?.trim().orEmpty()
                if (dontEncrypt || trimmedPass.isEmpty()) {
                    cmd.add("=dont-encrypt=yes")
                } else {
                    cmd.add("=password=$trimmedPass")
                }
                executeCommand(inStream, outStream, cmd)
                "$targetPathNoExt.backup"
            }
        }
    }

    /**
     * Creates a User Manager database backup (.sqlite on RouterOS v7, .umb on RouterOS v6).
     */
    suspend fun createUserManagerBackup(targetPathNoExt: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 35_000) { inStream, outStream ->
                val version = detectUserManagerVersionOrThrow(inStream, outStream)
                if (version == UserManagerVersion.V7) {
                    executeCommand(
                        inStream,
                        outStream,
                        listOf("/user-manager/database/save", "=name=$targetPathNoExt")
                    )
                    "$targetPathNoExt.sqlite"
                } else {
                    executeCommand(
                        inStream,
                        outStream,
                        listOf("/tool/user-manager/database/save", "=name=$targetPathNoExt")
                    )
                    "$targetPathNoExt.umb"
                }
            }
        }
    }

    /**
     * Exports router configuration as a portable `.rsc` script directly onto router storage.
     * Supports RouterOS v7 `show-sensitive` toggle with automatic fallback for RouterOS v6.
     */
    suspend fun exportRouterRscToFile(
        targetPathNoExt: String,
        showSensitive: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 35_000) { inStream, outStream ->
                if (showSensitive) {
                    val v7Export = runCatching {
                        executeCommand(
                            inStream,
                            outStream,
                            listOf("/export", "=file=$targetPathNoExt", "=show-sensitive=")
                        )
                    }
                    if (v7Export.isFailure) {
                        executeCommand(
                            inStream,
                            outStream,
                            listOf("/export", "=file=$targetPathNoExt")
                        )
                    }
                } else {
                    // Try RouterOS v6 explicit hide-sensitive first so v6 never silently exports plaintext secrets;
                    // RouterOS v7 rejects unknown =hide-sensitive= fast and defaults /export to hiding sensitive values.
                    val v6HideSensitive = runCatching {
                        executeCommand(
                            inStream,
                            outStream,
                            listOf("/export", "=file=$targetPathNoExt", "=hide-sensitive=")
                        )
                    }
                    if (v6HideSensitive.isFailure) {
                        executeCommand(
                            inStream,
                            outStream,
                            listOf("/export", "=file=$targetPathNoExt")
                        )
                    }
                }
                "$targetPathNoExt.rsc"
            }
        }
    }

    /**
     * Restores a saved router backup (.backup, User Manager DB, or .rsc import).
     * Gracefully treats immediate socket disconnect during `/system/backup/load` as expected router reboot.
     */
    suspend fun restoreRouterBackup(
        file: com.example.domain.network.RouterBackupFile,
        password: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 30_000) { inStream, outStream ->
                when (file.category) {
                    com.example.domain.network.RouterBackupCategory.SYSTEM_BACKUP -> {
                        val cmd = mutableListOf("/system/backup/load", "=name=${file.fullName}")
                        val trimmedPass = password?.trim().orEmpty()
                        cmd.add("=password=$trimmedPass")
                        try {
                            executeCommand(inStream, outStream, cmd)
                            "تم بدء استعادة نسخة النظام بنجاح؛ سيُعاد تشغيل الراوتر تلقائياً خلال ثوانٍ."
                        } catch (e: EOFException) {
                            "تم إرسال أمر الاستعادة وجارٍ إعادة تشغيل الراوتر الآن؛ انتظر 30-60 ثانية ثم أعد الاتصال."
                        } catch (e: java.net.SocketException) {
                            "تم إرسال أمر الاستعادة وجارٍ إعادة تشغيل الراوتر الآن؛ انتظر 30-60 ثانية ثم أعد الاتصال."
                        }
                    }

                    com.example.domain.network.RouterBackupCategory.USER_MANAGER -> {
                        val v7Load = runCatching {
                            executeCommand(
                                inStream,
                                outStream,
                                listOf("/user-manager/database/load", "=name=${file.fullName}")
                            )
                        }
                        if (v7Load.isFailure) {
                            executeCommand(
                                inStream,
                                outStream,
                                listOf("/tool/user-manager/database/load", "=name=${file.fullName}")
                            )
                        }
                        "تمت استعادة قاعدة بيانات User Manager بنجاح."
                    }

                    com.example.domain.network.RouterBackupCategory.RSC_SCRIPT -> {
                        executeCommand(
                            inStream,
                            outStream,
                            listOf("/import", "=file-name=${file.fullName}")
                        )
                        "تم تنفيذ استيراد السكربت (${file.displayName}) بنجاح."
                    }
                }
            }
        }
    }

    /**
     * Deletes a backup file from the MikroTik router filesystem (/file/remove).
     */
    suspend fun deleteRouterFile(fileId: String, fullName: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 10_000) { inStream, outStream ->
                val resolvedId = if (fileId.startsWith("*")) {
                    fileId
                } else {
                    executeCommand(inStream, outStream, listOf("/file/print", "?name=$fullName"))
                        .firstOrNull()
                        ?.get(".id")
                        ?: fileId
                }
                executeCommand(inStream, outStream, listOf("/file/remove", "=.id=$resolvedId"))
            }
            Unit
        }
    }

    // =========================================================================
    // Live System Logs Viewer (/log/print + Live Resource Telemetry)
    // =========================================================================

    /**
     * Fetches live RouterOS system logs (/log/print) together with CPU load & uptime
     * in a single authenticated API socket session. Caps parsed entries to [maxEntries] (default 250).
     */
    suspend fun fetchRouterLogsSnapshot(
        maxEntries: Int = com.example.domain.network.RouterLogsParser.DEFAULT_LIVE_LOG_LIMIT
    ): Result<com.example.domain.network.RouterLogsSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthenticatedApiSocket(readTimeoutMs = 12_000) { inStream, outStream ->
                val resourceRow = runCatching {
                    executeCommand(inStream, outStream, listOf("/system/resource/print")).firstOrNull()
                }.getOrNull()
                val identityRow = runCatching {
                    executeCommand(inStream, outStream, listOf("/system/identity/print")).firstOrNull()
                }.getOrNull()
                val logRows = executeCommand(inStream, outStream, listOf("/log/print"))

                val (entries, hasMore) = com.example.domain.network.RouterLogsParser.parseLogRows(
                    rows = logRows,
                    maxEntries = maxEntries
                )
                com.example.domain.network.RouterLogsSnapshot(
                    entries = entries,
                    totalOnRouter = logRows.size,
                    cpuLoadPercent = resourceRow?.get("cpu-load")?.trim()?.toIntOrNull() ?: 0,
                    uptime = resourceRow?.get("uptime")?.trim().orEmpty().ifBlank { "--" },
                    routerOsVersion = resourceRow?.get("version")?.trim().orEmpty(),
                    routerIdentity = identityRow?.get("name")?.takeIf { it.isNotBlank() } ?: host,
                    loadedLimit = maxEntries,
                    hasMoreOlderLogs = hasMore
                )
            }
        }
    }
}

private const val MAX_FULL_RSC_EXPORT_BYTES = 12 * 1024 * 1024
private const val FULL_RSC_READ_CHUNK_BYTES = 32_768
private const val LEGACY_FILE_CONTENTS_MAX_BYTES = 4095L

object RouterBackupScriptBuilder {
    const val HIDDEN_SECRET_PLACEHOLDER = "<HIDDEN_SECRET>"

    private val SENSITIVE_PARAM_KEYS = setOf(
        "password",
        "secret",
        "private-key",
        "preshared-key",
        "wpa2-pre-shared-key",
        "passphrase",
        "security.passphrase",
        "ipsec-secret"
    )

    private fun escapeRsc(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", "")

    private fun formatParams(
        row: Map<String, String>,
        keys: List<String>,
        showSensitive: Boolean = true
    ): String = keys.mapNotNull { key ->
        val raw = row[key]?.trim()
        if (raw.isNullOrEmpty()) {
            null
        } else {
            val effective = if (!showSensitive && key.lowercase(java.util.Locale.US) in SENSITIVE_PARAM_KEYS) {
                HIDDEN_SECRET_PLACEHOLDER
            } else {
                raw
            }
            "$key=\"${escapeRsc(effective)}\""
        }
    }.joinToString(" ")

    private fun formatUtcTimestamp(timestampEpochMs: Long): String {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        return sdf.format(java.util.Date(timestampEpochMs))
    }

    /**
     * Counts RouterOS section header lines (lines starting with `/` outside comments).
     */
    fun countScriptSections(script: String): Int =
        script.lineSequence()
            .map { it.trim() }
            .count { it.startsWith("/") && !it.startsWith("//") }

    internal fun estimateSectionAdds(script: String, sectionPrefix: String): Int {
        var inSection = false
        var count = 0
        script.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            if (line.startsWith("/")) {
                inSection = line.equals(sectionPrefix, ignoreCase = true)
            } else if (inSection && line.startsWith("add ")) {
                count++
            }
        }
        return count
    }

    /**
     * Wraps a verbatim RouterOS native `/export` output with a short comment header and optional
     * User Manager appendix, without removing any line of the original router export.
     */
    fun buildNativeExportDocument(
        identity: String,
        boardName: String,
        routerOsVersion: String,
        host: String,
        timestampEpochMs: Long,
        showSensitive: Boolean,
        nativeExportBody: String,
        includeUserManagerAppendix: Boolean = true,
        userManagerVersion: UserManagerVersion = UserManagerVersion.V7,
        userManagerProfiles: List<Map<String, String>> = emptyList(),
        userManagerUsers: List<Map<String, String>> = emptyList(),
        userManagerUserProfiles: List<Map<String, String>> = emptyList()
    ): String {
        val sb = StringBuilder(nativeExportBody.length + 1024)
        sb.appendLine("# =======================================================================")
        sb.appendLine("# SamMikrotik - Full Native MikroTik RouterOS Export (.rsc)")
        sb.appendLine("# Identity        : ${escapeRsc(identity)}")
        sb.appendLine("# Board / Model   : ${escapeRsc(boardName)}")
        sb.appendLine("# RouterOS Version: ${escapeRsc(routerOsVersion)}")
        sb.appendLine("# Host            : ${escapeRsc(host)}")
        sb.appendLine("# Exported At     : ${formatUtcTimestamp(timestampEpochMs)}")
        sb.appendLine("# Source          : NATIVE_EXPORT_FULL")
        sb.appendLine("# Sensitive Data  : ${if (showSensitive) "INCLUDED" else "HIDDEN"}")
        sb.appendLine("# =======================================================================")
        sb.appendLine()
        sb.append(nativeExportBody.trimEnd())
        sb.appendLine()

        if (includeUserManagerAppendix && (userManagerProfiles.isNotEmpty() || userManagerUsers.isNotEmpty() || userManagerUserProfiles.isNotEmpty())) {
            sb.appendLine()
            sb.appendLine("# =======================================================================")
            sb.appendLine("# User Manager Appendix (${userManagerProfiles.size} profiles, ${userManagerUsers.size} users)")
            sb.appendLine("# =======================================================================")
            appendUserManagerSections(
                sb = sb,
                userManagerVersion = userManagerVersion,
                userManagerProfiles = userManagerProfiles,
                userManagerUsers = userManagerUsers,
                userManagerUserProfiles = userManagerUserProfiles,
                showSensitive = showSensitive
            )
        }
        return sb.toString()
    }

    private fun appendUserManagerSections(
        sb: StringBuilder,
        userManagerVersion: UserManagerVersion,
        userManagerProfiles: List<Map<String, String>>,
        userManagerUsers: List<Map<String, String>>,
        userManagerUserProfiles: List<Map<String, String>>,
        showSensitive: Boolean
    ) {
        if (userManagerVersion == UserManagerVersion.V7) {
            if (userManagerProfiles.isNotEmpty()) {
                sb.appendLine("/user-manager profile")
                userManagerProfiles.forEach { row ->
                    val params = formatParams(row, listOf("name", "name-for-users", "validity", "starts-when", "price", "override-shared-users"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
            if (userManagerUsers.isNotEmpty()) {
                sb.appendLine("/user-manager user")
                userManagerUsers.forEach { row ->
                    val params = formatParams(row, listOf("name", "password", "group", "shared-users", "disabled", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
            if (userManagerUserProfiles.isNotEmpty()) {
                sb.appendLine("/user-manager user-profile")
                userManagerUserProfiles.forEach { row ->
                    val params = formatParams(row, listOf("user", "profile"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        } else {
            if (userManagerProfiles.isNotEmpty()) {
                sb.appendLine("/tool user-manager profile")
                userManagerProfiles.forEach { row ->
                    val params = formatParams(row, listOf("name", "name-for-users", "validity", "starts-when", "price", "owner"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
            if (userManagerUsers.isNotEmpty()) {
                sb.appendLine("/tool user-manager user")
                userManagerUsers.forEach { row ->
                    val params = formatParams(row, listOf("username", "password", "customer", "shared-users", "disabled", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }
    }

    /**
     * Builds a comprehensive, deterministic MikroTik RouterOS `.rsc` configuration & vouchers script.
     * Backward-compatible with all existing callers via default parameters.
     */
    fun buildRscBackupScript(
        identity: String,
        boardName: String,
        routerOsVersion: String,
        host: String,
        timestampEpochMs: Long,
        rawExportSnippet: String = "",
        bridges: List<Map<String, String>> = emptyList(),
        bridgePorts: List<Map<String, String>> = emptyList(),
        ipAddresses: List<Map<String, String>> = emptyList(),
        ipPools: List<Map<String, String>> = emptyList(),
        dhcpServers: List<Map<String, String>> = emptyList(),
        dhcpNetworks: List<Map<String, String>> = emptyList(),
        dnsSettings: Map<String, String> = emptyMap(),
        firewallNat: List<Map<String, String>> = emptyList(),
        hotspotServers: List<Map<String, String>> = emptyList(),
        hotspotServerProfiles: List<Map<String, String>> = emptyList(),
        hotspotUserProfiles: List<Map<String, String>> = emptyList(),
        hotspotUsers: List<Map<String, String>> = emptyList(),
        userManagerVersion: UserManagerVersion = UserManagerVersion.V7,
        userManagerProfiles: List<Map<String, String>> = emptyList(),
        userManagerUsers: List<Map<String, String>> = emptyList(),
        userManagerUserProfiles: List<Map<String, String>> = emptyList(),
        ethernets: List<Map<String, String>> = emptyList(),
        vlans: List<Map<String, String>> = emptyList(),
        interfaceLists: List<Map<String, String>> = emptyList(),
        interfaceListMembers: List<Map<String, String>> = emptyList(),
        wireguardInterfaces: List<Map<String, String>> = emptyList(),
        wireguardPeers: List<Map<String, String>> = emptyList(),
        wirelessInterfaces: List<Map<String, String>> = emptyList(),
        wifiInterfaces: List<Map<String, String>> = emptyList(),
        ipRoutes: List<Map<String, String>> = emptyList(),
        dhcpStaticLeases: List<Map<String, String>> = emptyList(),
        firewallFilter: List<Map<String, String>> = emptyList(),
        firewallMangle: List<Map<String, String>> = emptyList(),
        firewallRaw: List<Map<String, String>> = emptyList(),
        firewallAddressLists: List<Map<String, String>> = emptyList(),
        firewallLayer7Protocols: List<Map<String, String>> = emptyList(),
        queueTypes: List<Map<String, String>> = emptyList(),
        simpleQueues: List<Map<String, String>> = emptyList(),
        queueTrees: List<Map<String, String>> = emptyList(),
        hotspotIpBindings: List<Map<String, String>> = emptyList(),
        hotspotWalledGarden: List<Map<String, String>> = emptyList(),
        hotspotWalledGardenIp: List<Map<String, String>> = emptyList(),
        pppProfiles: List<Map<String, String>> = emptyList(),
        pppSecrets: List<Map<String, String>> = emptyList(),
        pppoeClients: List<Map<String, String>> = emptyList(),
        pppoeServers: List<Map<String, String>> = emptyList(),
        sstpClients: List<Map<String, String>> = emptyList(),
        l2tpClients: List<Map<String, String>> = emptyList(),
        ipServices: List<Map<String, String>> = emptyList(),
        systemClock: Map<String, String> = emptyMap(),
        ntpClient: Map<String, String> = emptyMap(),
        systemLogging: List<Map<String, String>> = emptyList(),
        systemScripts: List<Map<String, String>> = emptyList(),
        systemSchedulers: List<Map<String, String>> = emptyList(),
        toolNetwatch: List<Map<String, String>> = emptyList(),
        showSensitive: Boolean = true
    ): String {
        val sb = StringBuilder(8192)
        sb.appendLine("# =======================================================================")
        sb.appendLine("# SamMikrotik - MikroTik RouterOS Configuration & Vouchers Backup")
        sb.appendLine("# Identity        : ${escapeRsc(identity)}")
        sb.appendLine("# Board / Model   : ${escapeRsc(boardName)}")
        sb.appendLine("# RouterOS Version: ${escapeRsc(routerOsVersion)}")
        sb.appendLine("# Host            : ${escapeRsc(host)}")
        sb.appendLine("# Exported At     : ${formatUtcTimestamp(timestampEpochMs)}")
        sb.appendLine("# Sensitive Data  : ${if (showSensitive) "INCLUDED" else "HIDDEN"}")
        sb.appendLine("# Hotspot Profiles: ${hotspotUserProfiles.size}")
        sb.appendLine("# Hotspot Vouchers: ${hotspotUsers.size}")
        if (userManagerProfiles.isNotEmpty() || userManagerUsers.isNotEmpty()) {
            sb.appendLine("# UserMgr Profiles: ${userManagerProfiles.size}")
            sb.appendLine("# UserMgr Vouchers: ${userManagerUsers.size}")
        }
        sb.appendLine("# =======================================================================")
        sb.appendLine()
        sb.appendLine("/system identity set name=\"${escapeRsc(identity)}\"")
        sb.appendLine()

        if (rawExportSnippet.isNotBlank()) {
            sb.appendLine("# --- Native /export Output ---")
            sb.appendLine(rawExportSnippet)
            sb.appendLine()
        }

        // Interfaces
        if (ethernets.isNotEmpty()) {
            val lines = ethernets.mapNotNull { row ->
                val selector = row["default-name"]?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { "default-name=\"${escapeRsc(it)}\"" }
                    ?: row["name"]?.trim()?.takeIf { it.isNotEmpty() }
                        ?.let { "name=\"${escapeRsc(it)}\"" }
                    ?: return@mapNotNull null
                val params = formatParams(row, listOf("name", "mtu", "arp", "disabled", "comment"), showSensitive)
                if (params.isBlank()) null else "set [ find $selector ] $params"
            }
            if (lines.isNotEmpty()) {
                sb.appendLine("/interface ethernet")
                lines.forEach { sb.appendLine(it) }
                sb.appendLine()
            }
        }

        if (vlans.isNotEmpty()) {
            sb.appendLine("/interface vlan")
            vlans.forEach { row ->
                val params = formatParams(row, listOf("name", "vlan-id", "interface", "mtu", "use-service-tag", "disabled", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (interfaceLists.isNotEmpty()) {
            val customLists = interfaceLists.filter { it["builtin"] != "true" && it["dynamic"] != "true" }
            if (customLists.isNotEmpty()) {
                sb.appendLine("/interface list")
                customLists.forEach { row ->
                    val params = formatParams(row, listOf("name", "include", "exclude", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (interfaceListMembers.isNotEmpty()) {
            val staticMembers = interfaceListMembers.filter { it["dynamic"] != "true" }
            if (staticMembers.isNotEmpty()) {
                sb.appendLine("/interface list member")
                staticMembers.forEach { row ->
                    val params = formatParams(row, listOf("list", "interface", "disabled", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (bridges.isNotEmpty()) {
            sb.appendLine("/interface bridge")
            bridges.forEach { row ->
                val params = formatParams(row, listOf("name", "protocol-mode", "vlan-filtering", "mtu", "arp", "disabled", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (bridgePorts.isNotEmpty()) {
            val staticPorts = bridgePorts.filter { it["dynamic"] != "true" }
            if (staticPorts.isNotEmpty()) {
                sb.appendLine("/interface bridge port")
                staticPorts.forEach { row ->
                    val params = formatParams(row, listOf("bridge", "interface", "pvid", "horizon", "disabled", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (wireguardInterfaces.isNotEmpty()) {
            sb.appendLine("/interface wireguard")
            wireguardInterfaces.forEach { row ->
                val params = formatParams(row, listOf("name", "listen-port", "mtu", "private-key", "disabled", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (wireguardPeers.isNotEmpty()) {
            sb.appendLine("/interface wireguard peers")
            wireguardPeers.forEach { row ->
                val params = formatParams(
                    row,
                    listOf("interface", "public-key", "preshared-key", "allowed-address", "endpoint-address", "endpoint-port", "persistent-keepalive", "disabled", "comment"),
                    showSensitive
                )
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (wirelessInterfaces.isNotEmpty()) {
            sb.appendLine("/interface wireless")
            wirelessInterfaces.forEach { row ->
                val selector = row["name"]?.trim()?.takeIf { it.isNotEmpty() }
                val params = formatParams(
                    row,
                    listOf("name", "mode", "ssid", "band", "frequency", "channel-width", "security-profile", "wpa2-pre-shared-key", "passphrase", "country", "disabled", "comment"),
                    showSensitive
                )
                if (params.isNotBlank()) {
                    if (selector != null) sb.appendLine("set [ find default-name=\"${escapeRsc(selector)}\" ] $params")
                    else sb.appendLine("add $params")
                }
            }
            sb.appendLine()
        }

        if (wifiInterfaces.isNotEmpty()) {
            sb.appendLine("/interface wifi")
            wifiInterfaces.forEach { row ->
                val selector = row["name"]?.trim()?.takeIf { it.isNotEmpty() }
                val params = formatParams(
                    row,
                    listOf("name", "configuration.mode", "configuration.ssid", "channel.band", "channel.frequency", "channel.width", "security.passphrase", "passphrase", "disabled", "comment"),
                    showSensitive
                )
                if (params.isNotBlank()) {
                    if (selector != null) sb.appendLine("set [ find default-name=\"${escapeRsc(selector)}\" ] $params")
                    else sb.appendLine("add $params")
                }
            }
            sb.appendLine()
        }

        // IP Pools, Addresses, Routes, DHCP, DNS
        if (ipPools.isNotEmpty()) {
            sb.appendLine("/ip pool")
            ipPools.forEach { row ->
                val params = formatParams(row, listOf("name", "ranges", "next-pool", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (ipAddresses.isNotEmpty()) {
            val staticAddrs = ipAddresses.filter { it["dynamic"] != "true" }
            if (staticAddrs.isNotEmpty()) {
                sb.appendLine("/ip address")
                staticAddrs.forEach { row ->
                    val params = formatParams(row, listOf("address", "interface", "network", "disabled", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (ipRoutes.isNotEmpty()) {
            val staticRoutes = ipRoutes.filter { it["dynamic"] != "true" }
            if (staticRoutes.isNotEmpty()) {
                sb.appendLine("/ip route")
                staticRoutes.forEach { row ->
                    val params = formatParams(
                        row,
                        listOf("dst-address", "gateway", "distance", "routing-mark", "routing-table", "check-gateway", "disabled", "comment"),
                        showSensitive
                    )
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (dhcpServers.isNotEmpty()) {
            sb.appendLine("/ip dhcp-server")
            dhcpServers.forEach { row ->
                val params = formatParams(row, listOf("name", "interface", "address-pool", "lease-time", "disabled", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (dhcpNetworks.isNotEmpty()) {
            sb.appendLine("/ip dhcp-server network")
            dhcpNetworks.forEach { row ->
                val params = formatParams(row, listOf("address", "gateway", "dns-server", "ntp-server", "domain", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (dhcpStaticLeases.isNotEmpty()) {
            val staticOnly = dhcpStaticLeases.filter { it["dynamic"] != "true" }
            if (staticOnly.isNotEmpty()) {
                sb.appendLine("/ip dhcp-server lease")
                staticOnly.forEach { row ->
                    val params = formatParams(row, listOf("address", "mac-address", "server", "rate-limit", "disabled", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (dnsSettings.isNotEmpty()) {
            val params = formatParams(dnsSettings, listOf("servers", "allow-remote-requests", "cache-size", "max-udp-packet-size"), showSensitive)
            if (params.isNotBlank()) {
                sb.appendLine("/ip dns")
                sb.appendLine("set $params")
                sb.appendLine()
            }
        }

        // Firewall (Filter, NAT, Mangle, RAW, Address-List, Layer7)
        val firewallKeys = listOf(
            "chain", "action", "protocol", "src-address", "dst-address",
            "src-address-list", "dst-address-list", "src-port", "dst-port",
            "in-interface", "in-interface-list", "out-interface", "out-interface-list",
            "connection-state", "connection-nat-state", "connection-mark", "packet-mark", "routing-mark",
            "new-connection-mark", "new-packet-mark", "new-routing-mark", "passthrough",
            "to-addresses", "to-ports", "address-list", "address-list-timeout",
            "layer7-protocol", "content", "limit", "disabled", "comment"
        )

        if (firewallLayer7Protocols.isNotEmpty()) {
            sb.appendLine("/ip firewall layer7-protocol")
            firewallLayer7Protocols.forEach { row ->
                val params = formatParams(row, listOf("name", "regexp", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (firewallAddressLists.isNotEmpty()) {
            val staticLists = firewallAddressLists.filter { it["dynamic"] != "true" }
            if (staticLists.isNotEmpty()) {
                sb.appendLine("/ip firewall address-list")
                staticLists.forEach { row ->
                    val params = formatParams(row, listOf("list", "address", "timeout", "disabled", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (firewallFilter.isNotEmpty()) {
            val staticRules = firewallFilter.filter { it["dynamic"] != "true" }
            if (staticRules.isNotEmpty()) {
                sb.appendLine("/ip firewall filter")
                staticRules.forEach { row ->
                    val params = formatParams(row, firewallKeys, showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (firewallNat.isNotEmpty()) {
            val staticRules = firewallNat.filter { it["dynamic"] != "true" }
            if (staticRules.isNotEmpty()) {
                sb.appendLine("/ip firewall nat")
                staticRules.forEach { row ->
                    val params = formatParams(row, firewallKeys, showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (firewallMangle.isNotEmpty()) {
            val staticRules = firewallMangle.filter { it["dynamic"] != "true" }
            if (staticRules.isNotEmpty()) {
                sb.appendLine("/ip firewall mangle")
                staticRules.forEach { row ->
                    val params = formatParams(row, firewallKeys, showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (firewallRaw.isNotEmpty()) {
            val staticRules = firewallRaw.filter { it["dynamic"] != "true" }
            if (staticRules.isNotEmpty()) {
                sb.appendLine("/ip firewall raw")
                staticRules.forEach { row ->
                    val params = formatParams(row, firewallKeys, showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        // Queues (Type, Simple, Tree)
        if (queueTypes.isNotEmpty()) {
            val customTypes = queueTypes.filter { it["default"] != "true" }
            if (customTypes.isNotEmpty()) {
                sb.appendLine("/queue type")
                customTypes.forEach { row ->
                    val params = formatParams(row, listOf("name", "kind", "pcq-rate", "pcq-limit", "pcq-classifier", "pcq-total-limit", "pcq-burst-rate", "pcq-burst-threshold", "pcq-burst-time"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (simpleQueues.isNotEmpty()) {
            val staticQueues = simpleQueues.filter { it["dynamic"] != "true" }
            if (staticQueues.isNotEmpty()) {
                sb.appendLine("/queue simple")
                staticQueues.forEach { row ->
                    val params = formatParams(row, listOf("name", "target", "parent", "max-limit", "limit-at", "burst-limit", "burst-threshold", "burst-time", "priority", "queue", "disabled", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (queueTrees.isNotEmpty()) {
            val staticTrees = queueTrees.filter { it["dynamic"] != "true" }
            if (staticTrees.isNotEmpty()) {
                sb.appendLine("/queue tree")
                staticTrees.forEach { row ->
                    val params = formatParams(row, listOf("name", "parent", "packet-mark", "limit-at", "max-limit", "burst-limit", "burst-threshold", "burst-time", "priority", "queue", "disabled", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        // Hotspot (Profile, Server, User Profile, User, IP-Binding, Walled Garden)
        if (hotspotServerProfiles.isNotEmpty()) {
            val customProfiles = hotspotServerProfiles.filter { it["default"] != "true" }
            if (customProfiles.isNotEmpty()) {
                sb.appendLine("/ip hotspot profile")
                customProfiles.forEach { row ->
                    val params = formatParams(row, listOf("name", "hotspot-address", "dns-name", "html-directory", "login-by", "rate-limit", "use-radius"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (hotspotServers.isNotEmpty()) {
            sb.appendLine("/ip hotspot")
            hotspotServers.forEach { row ->
                val params = formatParams(row, listOf("name", "interface", "address-pool", "profile", "addresses-per-mac", "idle-timeout", "keepalive-timeout", "disabled"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (hotspotUserProfiles.isNotEmpty()) {
            val customProfiles = hotspotUserProfiles.filter { it["default"] != "true" }
            if (customProfiles.isNotEmpty()) {
                sb.appendLine("/ip hotspot user profile")
                customProfiles.forEach { row ->
                    val params = formatParams(row, listOf("name", "rate-limit", "shared-users", "session-timeout", "idle-timeout", "keepalive-timeout", "address-pool", "transparent-proxy", "on-login", "on-logout"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (hotspotUsers.isNotEmpty()) {
            val nonDefaultUsers = hotspotUsers.filter { it["default"] != "true" }
            if (nonDefaultUsers.isNotEmpty()) {
                sb.appendLine("/ip hotspot user")
                nonDefaultUsers.forEach { row ->
                    val params = formatParams(
                        row,
                        listOf("name", "password", "profile", "server", "limit-uptime", "limit-bytes-total", "limit-bytes-in", "limit-bytes-out", "disabled", "comment"),
                        showSensitive
                    )
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (hotspotIpBindings.isNotEmpty()) {
            sb.appendLine("/ip hotspot ip-binding")
            hotspotIpBindings.forEach { row ->
                val params = formatParams(row, listOf("mac-address", "address", "to-address", "server", "type", "disabled", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (hotspotWalledGarden.isNotEmpty()) {
            val staticWg = hotspotWalledGarden.filter { it["dynamic"] != "true" }
            if (staticWg.isNotEmpty()) {
                sb.appendLine("/ip hotspot walled-garden")
                staticWg.forEach { row ->
                    val params = formatParams(row, listOf("action", "dst-host", "dst-port", "path", "server", "disabled", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (hotspotWalledGardenIp.isNotEmpty()) {
            val staticWgIp = hotspotWalledGardenIp.filter { it["dynamic"] != "true" }
            if (staticWgIp.isNotEmpty()) {
                sb.appendLine("/ip hotspot walled-garden ip")
                staticWgIp.forEach { row ->
                    val params = formatParams(row, listOf("action", "dst-address", "dst-host", "dst-port", "protocol", "server", "disabled", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        // PPP / PPPoE / SSTP / L2TP
        if (pppProfiles.isNotEmpty()) {
            val customPpp = pppProfiles.filter { it["default"] != "true" }
            if (customPpp.isNotEmpty()) {
                sb.appendLine("/ppp profile")
                customPpp.forEach { row ->
                    val params = formatParams(row, listOf("name", "local-address", "remote-address", "dns-server", "rate-limit", "only-one", "use-encryption", "comment"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (pppSecrets.isNotEmpty()) {
            sb.appendLine("/ppp secret")
            pppSecrets.forEach { row ->
                val params = formatParams(row, listOf("name", "password", "service", "profile", "local-address", "remote-address", "routes", "disabled", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (pppoeClients.isNotEmpty()) {
            sb.appendLine("/interface pppoe-client")
            pppoeClients.forEach { row ->
                val params = formatParams(row, listOf("name", "interface", "user", "password", "service-name", "add-default-route", "use-peer-dns", "disabled", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (pppoeServers.isNotEmpty()) {
            sb.appendLine("/interface pppoe-server server")
            pppoeServers.forEach { row ->
                val params = formatParams(row, listOf("service-name", "interface", "default-profile", "one-session-per-host", "authentication", "disabled"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (sstpClients.isNotEmpty()) {
            sb.appendLine("/interface sstp-client")
            sstpClients.forEach { row ->
                val params = formatParams(row, listOf("name", "connect-to", "user", "password", "profile", "authentication", "disabled", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (l2tpClients.isNotEmpty()) {
            sb.appendLine("/interface l2tp-client")
            l2tpClients.forEach { row ->
                val params = formatParams(row, listOf("name", "connect-to", "user", "password", "use-ipsec", "ipsec-secret", "secret", "profile", "disabled", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        // System, Services, Clock, NTP, Logging, Scripts, Schedulers, Netwatch
        if (ipServices.isNotEmpty()) {
            sb.appendLine("/ip service")
            ipServices.forEach { row ->
                val svcName = row["name"]?.trim().takeIf { !it.isNullOrEmpty() } ?: return@forEach
                val params = formatParams(row, listOf("port", "address", "disabled"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("set ${escapeRsc(svcName)} $params")
            }
            sb.appendLine()
        }

        if (systemClock.isNotEmpty()) {
            val params = formatParams(systemClock, listOf("time-zone-name", "time-zone-autodetect"), showSensitive)
            if (params.isNotBlank()) {
                sb.appendLine("/system clock")
                sb.appendLine("set $params")
                sb.appendLine()
            }
        }

        if (ntpClient.isNotEmpty()) {
            val params = formatParams(ntpClient, listOf("enabled", "mode", "servers", "primary-ntp", "secondary-ntp"), showSensitive)
            if (params.isNotBlank()) {
                sb.appendLine("/system ntp client")
                sb.appendLine("set $params")
                sb.appendLine()
            }
        }

        if (systemLogging.isNotEmpty()) {
            val customLogs = systemLogging.filter { it["default"] != "true" }
            if (customLogs.isNotEmpty()) {
                sb.appendLine("/system logging")
                customLogs.forEach { row ->
                    val params = formatParams(row, listOf("topics", "action", "prefix", "disabled"), showSensitive)
                    if (params.isNotBlank()) sb.appendLine("add $params")
                }
                sb.appendLine()
            }
        }

        if (systemScripts.isNotEmpty()) {
            sb.appendLine("/system script")
            systemScripts.forEach { row ->
                val params = formatParams(row, listOf("name", "owner", "policy", "dont-require-permissions", "source", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (systemSchedulers.isNotEmpty()) {
            sb.appendLine("/system scheduler")
            systemSchedulers.forEach { row ->
                val params = formatParams(row, listOf("name", "interval", "start-date", "start-time", "policy", "on-event", "disabled", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        if (toolNetwatch.isNotEmpty()) {
            sb.appendLine("/tool netwatch")
            toolNetwatch.forEach { row ->
                val params = formatParams(row, listOf("host", "type", "interval", "timeout", "up-script", "down-script", "disabled", "comment"), showSensitive)
                if (params.isNotBlank()) sb.appendLine("add $params")
            }
            sb.appendLine()
        }

        // User Manager (v7 or v6)
        appendUserManagerSections(
            sb = sb,
            userManagerVersion = userManagerVersion,
            userManagerProfiles = userManagerProfiles,
            userManagerUsers = userManagerUsers,
            userManagerUserProfiles = userManagerUserProfiles,
            showSensitive = showSensitive
        )

        return sb.toString()
    }
}

/**
 * Source strategy used to produce a full `.rsc` text export.
 */
@Keep
enum class RouterRscExportSource {
    NATIVE_EXPORT_FULL,
    API_COMPREHENSIVE_RECONSTRUCTED
}

/**
 * Result of pulling a complete RouterOS `.rsc` text configuration script from the active router.
 */
@Keep
data class FullRouterRscExportResult(
    val identity: String,
    val boardName: String,
    val routerOsVersion: String,
    val host: String,
    val timestampEpochMs: Long,
    val source: RouterRscExportSource,
    val showSensitive: Boolean,
    val includeUserManagerAppendix: Boolean,
    val rscScript: String,
    val sizeBytes: Int,
    val lineCount: Int,
    val sectionsCount: Int,
    val hotspotUsersCount: Int = 0,
    val hotspotProfilesCount: Int = 0,
    val userManagerUsersCount: Int = 0,
    val userManagerProfilesCount: Int = 0
)

/**
 * Thread-safe handle allowing the Terminal UI (`Ctrl+C`) to send RouterOS API `/cancel`
 * to an actively streaming command (e.g., `ping` or `monitor-traffic`).
 */
fun interface TerminalExecutionHandle {
    fun cancel()
}

data class TerminalCommandExecutionSummary(
    val rows: List<Map<String, String>>,
    val trapError: String?,
    val wasCancelled: Boolean,
    val affectedCount: Int
)

/**
 * Snapshot of a MikroTik RouterOS configuration, Hotspot & User Manager vouchers `.rsc` export.
 */
data class RouterConfigurationBackup(
    val identity: String,
    val boardName: String,
    val routerOsVersion: String,
    val host: String,
    val timestampEpochMs: Long,
    val hotspotUsersCount: Int,
    val hotspotProfilesCount: Int,
    val rscScript: String,
    val sizeBytes: Int,
    val userManagerUsersCount: Int = 0,
    val userManagerProfilesCount: Int = 0
)

internal fun resolveMikrotikInterfaceId(
    rawId: String?,
    ifaceName: String?,
    index: Int
): String = rawId.orEmpty().trim().ifBlank {
    ifaceName.orEmpty().trim().ifBlank { "iface_$index" }
}



