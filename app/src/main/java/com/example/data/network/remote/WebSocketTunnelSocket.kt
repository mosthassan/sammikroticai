package com.example.data.network.remote

import android.content.Context
import androidx.annotation.Keep
import com.example.data.wifi.remote.PrivateIpGuard
import com.example.data.wifi.remote.RemoteSecretSanitizer
import com.example.util.LicenseManager
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Target specification for a WebSocket Cloud Relay tunnel session.
 * Supports reaching either the router itself ([ROUTER_SELF_HOST]:8728/8729) or
 * any RFC1918 LAN device behind the router (`targetHost:targetPort`), with
 * optional server/router-side TLS unwrapping ([tlsUnwrapLan]) for HTTPS-only LAN APs.
 */
@Keep
data class CloudTunnelTarget(
    val routerId: String,
    val relayEndpoint: String,
    val targetHost: String = ROUTER_SELF_HOST,
    val targetPort: Int = 8728,
    val tlsUnwrapLan: Boolean = false,
    val routerTlsCertSha256: String = "",
    val supportPass: String = ""
) {
    companion object {
        const val ROUTER_SELF_HOST = "ROUTER_SELF"
    }
}

@Keep
data class CloudTunnelAuthHeaders(
    val firebaseIdToken: String = "",
    val appCheckToken: String = "",
    val rsaLicenseToken: String = "",
    val deviceId: String = ""
) {
    fun sensitiveTokens(): List<String> = listOfNotNull(
        firebaseIdToken.takeIf { it.isNotBlank() },
        appCheckToken.takeIf { it.isNotBlank() },
        rsaLicenseToken.takeIf { it.isNotBlank() }
    )
}

fun interface CloudTunnelAuthProvider {
    fun resolveAuthHeadersBlocking(): CloudTunnelAuthHeaders
}

/**
 * Resolves Firebase ID Token, Firebase App Check token, hardware device ID, and
 * optional RSA-signed offline license token cleanly on background I/O threads.
 */
class FirebaseCloudTunnelAuthProvider(
    private val contextProvider: () -> Context?
) : CloudTunnelAuthProvider {

    private var uidFetcher: ((hasFirebase: Boolean) -> String)? = null
    private var idTokenFetcher: ((hasFirebase: Boolean) -> String)? = null
    private var appCheckTokenFetcher: ((hasFirebase: Boolean) -> String)? = null
    private var clockMs: () -> Long = { System.currentTimeMillis() }

    internal constructor(
        contextProvider: () -> Context?,
        uidFetcher: ((hasFirebase: Boolean) -> String)?,
        idTokenFetcher: ((hasFirebase: Boolean) -> String)?,
        appCheckTokenFetcher: ((hasFirebase: Boolean) -> String)?,
        clockMs: () -> Long = { System.currentTimeMillis() }
    ) : this(contextProvider) {
        this.uidFetcher = uidFetcher
        this.idTokenFetcher = idTokenFetcher
        this.appCheckTokenFetcher = appCheckTokenFetcher
        this.clockMs = clockMs
    }

    private val cacheLock = Any()
    @Volatile
    private var cachedUid: String = ""
    @Volatile
    private var cachedHeaders: CloudTunnelAuthHeaders? = null
    @Volatile
    private var cachedAtMs: Long = 0L

    override fun resolveAuthHeadersBlocking(): CloudTunnelAuthHeaders {
        val ctx = runCatching { contextProvider() }.getOrNull()
        val hasFirebase = if (ctx != null) {
            runCatching { FirebaseApp.getApps(ctx).isNotEmpty() }.getOrDefault(false)
        } else {
            runCatching { FirebaseApp.getInstance(); true }.getOrDefault(false)
        }
        val currentUid = uidFetcher?.invoke(hasFirebase) ?: if (hasFirebase) {
            runCatching { FirebaseAuth.getInstance().currentUser?.uid.orEmpty() }.getOrDefault("")
        } else ""

        val nowMs = clockMs()
        synchronized(cacheLock) {
            val existing = cachedHeaders
            if (existing != null &&
                cachedUid == currentUid &&
                existing.firebaseIdToken.isNotBlank() &&
                existing.appCheckToken.isNotBlank() &&
                (nowMs - cachedAtMs) in 0 until TOKEN_CACHE_TTL_MS
            ) {
                return existing
            }
        }

        val idToken = idTokenFetcher?.invoke(hasFirebase) ?: if (hasFirebase) {
            runCatching {
                val user = FirebaseAuth.getInstance().currentUser ?: return@runCatching ""
                Tasks.await(user.getIdToken(false), 3_000L, TimeUnit.MILLISECONDS)?.token.orEmpty()
            }.getOrDefault("")
        } else ""

        val appCheckToken = appCheckTokenFetcher?.invoke(hasFirebase) ?: if (hasFirebase) {
            runCatching {
                Tasks.await(
                    FirebaseAppCheck.getInstance().getAppCheckToken(false),
                    2_000L,
                    TimeUnit.MILLISECONDS
                )?.token.orEmpty()
            }.getOrDefault("")
        } else ""

        var deviceId = ""
        var rsaLicenseToken = ""
        if (ctx != null) {
            runCatching {
                val lm = LicenseManager.getInstance(ctx)
                deviceId = lm.hardwareDeviceId
                val key = lm.subscriptionStatus.value.activationKey?.trim().orEmpty()
                if (key.contains('.') && !key.startsWith("VOUCHER:", ignoreCase = true)) {
                    rsaLicenseToken = key
                }
            }
        }

        val fresh = CloudTunnelAuthHeaders(
            firebaseIdToken = idToken,
            appCheckToken = appCheckToken,
            rsaLicenseToken = rsaLicenseToken,
            deviceId = deviceId
        )
        if (idToken.isNotBlank() && appCheckToken.isNotBlank()) {
            synchronized(cacheLock) {
                cachedUid = currentUid
                cachedHeaders = fresh
                cachedAtMs = clockMs()
            }
        }
        return fresh
    }

    companion object {
        private const val TOKEN_CACHE_TTL_MS = 60_000L
    }
}

/**
 * Validates Cloud Relay endpoints and tunnel target hosts/ports before opening any WebSocket.
 */
object CloudTunnelEndpointValidator {

    private val BLOCKED_TARGET_PORTS = setOf(25, 465, 587)
    private val SAFE_ROUTER_ID_REGEX = Regex("^[a-zA-Z0-9._:-]{1,128}$")

    fun validateRelayEndpoint(raw: String, allowLocalTestWs: Boolean = false): String {
        val clean = raw.trim().trimEnd('/')
        require(clean.isNotEmpty()) { "عنوان خادم التتابع السحابي (Relay Endpoint) غير مضبوط." }
        require(clean.none { it.isWhitespace() || it.code < 32 }) {
            "عنوان خادم التتابع السحابي يحتوي على محارف غير صالحة."
        }
        val uri = runCatching { URI(clean) }.getOrNull()
            ?: throw SecurityException("صيغة عنوان خادم التتابع السحابي غير صالحة.")
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        val host = uri.host?.trim()?.lowercase(Locale.ROOT).orEmpty()
        require(host.isNotBlank()) { "عنوان خادم التتابع السحابي لا يحتوي على اسم نطاق صالح." }

        val isLocalTestHost = host == "127.0.0.1" || host == "localhost"
        val schemeAllowed = when (scheme) {
            "wss" -> true
            "ws" -> allowLocalTestWs && isLocalTestHost
            else -> false
        }
        if (!schemeAllowed) {
            throw SecurityException("يُسمح فقط باتصالات WebSocket المشفرة (wss://) للخادم السحابي.")
        }
        return clean
    }

    fun validateTunnelTarget(targetHost: String, targetPort: Int) {
        val cleanHost = targetHost.trim()
        val isRouterSelf = cleanHost.isEmpty() || cleanHost.equals(CloudTunnelTarget.ROUTER_SELF_HOST, ignoreCase = true)
        if (!isRouterSelf) {
            PrivateIpGuard.requirePrivateIpv4(cleanHost)
        }
        if (targetPort !in 1..65535) {
            throw SecurityException("منفذ الهدف غير صالح ($targetPort).")
        }
        if (targetPort in BLOCKED_TARGET_PORTS) {
            throw SecurityException("تم رفض المنفذ ($targetPort) أمنياً.")
        }
    }

    fun buildTunnelWebSocketUrl(
        target: CloudTunnelTarget,
        allowLocalTestWs: Boolean = false
    ): String {
        val baseEndpoint = validateRelayEndpoint(target.relayEndpoint, allowLocalTestWs = allowLocalTestWs)
        val cleanRouterId = target.routerId.trim()
        require(SAFE_ROUTER_ID_REGEX.matches(cleanRouterId)) {
            "معرّف الراوتر السحابي غير صالح."
        }
        validateTunnelTarget(target.targetHost, target.targetPort)

        val encodedRouterId = URLEncoder.encode(cleanRouterId, "UTF-8").replace("+", "%20")
        val normalizedHost = target.targetHost.trim()
            .ifBlank { CloudTunnelTarget.ROUTER_SELF_HOST }
        val encodedHost = URLEncoder.encode(normalizedHost, "UTF-8").replace("+", "%20")

        val sb = StringBuilder(baseEndpoint)
            .append("/v1/tunnel/")
            .append(encodedRouterId)
            .append("?targetHost=").append(encodedHost)
            .append("&targetPort=").append(target.targetPort)
            .append("&tlsUnwrapLan=").append(target.tlsUnwrapLan)

        val certHash = target.routerTlsCertSha256.trim()
        if (certHash.isNotBlank()) {
            val encodedCert = URLEncoder.encode(certHash, "UTF-8").replace("+", "%20")
            sb.append("&certSha256=").append(encodedCert)
        }
        return sb.toString()
    }
}

/**
 * Global registry of active [WebSocketTunnelSocket] instances so network transitions or
 * tenant sign-out can tear down stale half-open tunnels immediately.
 */
object ActiveTunnelRegistry {

    private val activeSockets: MutableSet<WebSocketTunnelSocket> =
        Collections.newSetFromMap(ConcurrentHashMap<WebSocketTunnelSocket, Boolean>())

    fun register(socket: WebSocketTunnelSocket) {
        activeSockets.add(socket)
    }

    fun unregister(socket: WebSocketTunnelSocket) {
        activeSockets.remove(socket)
    }

    fun activeCount(): Int = activeSockets.size

    fun closeAllActiveTunnels(reason: String = "reset") {
        val snapshot = activeSockets.toList()
        snapshot.forEach { sock ->
            runCatching { sock.closeWithReason(reason) }
        }
    }
}

/**
 * Resilient [java.net.Socket] implementation backed by an OkHttp [WebSocket] binary stream
 * to the SamMikrotik Cloud Relay gateway.
 *
 * Designed specifically for unstable cellular (3G/4G/5G) connections:
 * - Zero `PipedInputStream`: uses a bounded [LinkedBlockingQueue] with explicit `soTimeout` enforcement.
 * - Bounded inbound (1 MB) and outbound (512 KB) backpressure guards to prevent OOM or UI/thread stalls.
 * - 15-second OkHttp WebSocket heartbeat pings to detect half-open cellular drops promptly.
 * - Idempotent atomic [close] that wakes any blocked reader thread immediately without leaking threads.
 */
class WebSocketTunnelSocket(
    private val target: CloudTunnelTarget,
    private val authProvider: CloudTunnelAuthProvider,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    initialReadTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val writeTimeoutMs: Int = DEFAULT_WRITE_TIMEOUT_MS,
    private val webSocketFactory: WebSocket.Factory? = null,
    private val allowLocalTestWs: Boolean = false
) : Socket() {

    private sealed interface InboundChunk {
        data class Data(val bytes: ByteArray) : InboundChunk
        data object Eof : InboundChunk
        data class Error(val cause: IOException) : InboundChunk
    }

    private val soTimeoutMs = AtomicInteger(initialReadTimeoutMs.coerceAtLeast(0))
    private val connected = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val inputShutdown = AtomicBoolean(false)
    private val outputShutdown = AtomicBoolean(false)

    private val inboundQueue = LinkedBlockingQueue<InboundChunk>(MAX_INBOUND_QUEUE_FRAMES)
    private val queuedInboundBytes = AtomicInteger(0)

    private val connectLatch = CountDownLatch(1)
    @Volatile
    private var connectFailure: Throwable? = null
    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var cachedAuthTokens: List<String> = emptyList()

    private val tunnelInputStream = TunnelInputStream()
    private val tunnelOutputStream = TunnelOutputStream()

    fun connectBlocking(): WebSocketTunnelSocket {
        if (closed.get()) {
            throw SocketException("تم إغلاق النفق قبل بدء الاتصال.")
        }
        if (connected.get()) {
            return this
        }

        val url = CloudTunnelEndpointValidator.buildTunnelWebSocketUrl(
            target = target,
            allowLocalTestWs = allowLocalTestWs
        )
        val auth = authProvider.resolveAuthHeadersBlocking()
        val cleanSupportPass = target.supportPass.trim()
        cachedAuthTokens = auth.sensitiveTokens() + listOfNotNull(cleanSupportPass.takeIf { it.isNotBlank() })

        val requestBuilder = Request.Builder().url(url)
        if (auth.firebaseIdToken.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${auth.firebaseIdToken}")
        }
        if (auth.appCheckToken.isNotBlank()) {
            requestBuilder.header("X-Firebase-AppCheck", auth.appCheckToken)
        }
        if (auth.rsaLicenseToken.isNotBlank()) {
            requestBuilder.header("X-Sam-License-Token", auth.rsaLicenseToken)
        }
        if (auth.deviceId.isNotBlank()) {
            requestBuilder.header("X-Sam-Device-Id", auth.deviceId)
        }
        if (cleanSupportPass.isNotBlank()) {
            requestBuilder.header("X-Sam-Support-Pass", cleanSupportPass)
        }

        val factory = webSocketFactory ?: defaultClient(connectTimeoutMs)
        ActiveTunnelRegistry.register(this)

        val ws = try {
            factory.newWebSocket(requestBuilder.build(), TunnelSocketListener())
        } catch (t: Throwable) {
            ActiveTunnelRegistry.unregister(this)
            closeWithReason("ws_create_failed")
            throw IOException(sanitizeMessage(t, "تعذر بدء اتصال النفق السحابي."), t)
        }
        webSocket = ws

        connectFailure?.let { err ->
            closeWithReason("connect_error")
            if (err is IOException) throw err
            throw IOException(sanitizeMessage(err, "فشل المصادقة أو فتح النفق السحابي."), err)
        }

        if (closed.get()) {
            runCatching { ws.cancel() }
            ActiveTunnelRegistry.unregister(this)
            throw SocketException("تم إلغاء الاتصال بالنفق السحابي.")
        }

        val timeoutMs = connectTimeoutMs.coerceAtLeast(500).toLong()
        val awaited = try {
            connectLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            closeWithReason("connect_interrupted")
            throw InterruptedIOException("تمت مقاطعة اتصال النفق السحابي.")
        }

        if (!awaited) {
            closeWithReason("connect_timeout")
            throw SocketTimeoutException("انتهت مهلة الاتصال ببوابة كلاود SamMikrotik.")
        }

        val err = connectFailure
        if (err != null) {
            closeWithReason("connect_error")
            if (err is IOException) throw err
            throw IOException(sanitizeMessage(err, "فشل المصادقة أو فتح النفق السحابي."), err)
        }

        if (!connected.get() || closed.get()) {
            closeWithReason("connect_aborted")
            throw SocketException("انقطع اتصال النفق السحابي قبل اكتمال المصافحة.")
        }

        return this
    }

    override fun getInputStream(): InputStream {
        if (closed.get()) throw SocketException("Socket is closed")
        return tunnelInputStream
    }

    override fun getOutputStream(): OutputStream {
        if (closed.get()) throw SocketException("Socket is closed")
        return tunnelOutputStream
    }

    override fun setSoTimeout(timeout: Int) {
        require(timeout >= 0) { "timeout can't be negative" }
        soTimeoutMs.set(timeout)
    }

    override fun getSoTimeout(): Int = soTimeoutMs.get()

    override fun isConnected(): Boolean = connected.get() && !closed.get()

    override fun isClosed(): Boolean = closed.get()

    override fun isInputShutdown(): Boolean = inputShutdown.get() || closed.get()

    override fun isOutputShutdown(): Boolean = outputShutdown.get() || closed.get()

    override fun shutdownInput() {
        inputShutdown.set(true)
        enqueueControlSignal(InboundChunk.Eof)
    }

    override fun shutdownOutput() {
        outputShutdown.set(true)
        runCatching { webSocket?.close(1000, "shutdown_output") }
    }

    override fun close() {
        closeWithReason("socket_closed")
    }

    internal fun closeWithReason(reason: String) {
        if (!closed.compareAndSet(false, true)) return
        connected.set(false)
        inputShutdown.set(true)
        outputShutdown.set(true)
        ActiveTunnelRegistry.unregister(this)

        val ws = webSocket
        webSocket = null
        if (ws != null) {
            val closedCleanly = runCatching { ws.close(1000, reason.take(64)) }.getOrDefault(false)
            if (!closedCleanly) {
                runCatching { ws.cancel() }
            }
        }
        connectLatch.countDown()
        enqueueControlSignal(InboundChunk.Eof)
    }

    private fun enqueueControlSignal(signal: InboundChunk) {
        if (!inboundQueue.offer(signal)) {
            inboundQueue.clear()
            queuedInboundBytes.set(0)
            inboundQueue.offer(signal)
        }
    }

    private fun sanitizeMessage(t: Throwable?, fallback: String): String {
        val raw = t?.message?.trim().orEmpty()
        if (raw.isEmpty()) return fallback
        return RemoteSecretSanitizer.redactSecrets(
            rawText = raw,
            sensitiveTokens = cachedAuthTokens,
            redactIpAddresses = false
        ).take(260)
    }

    private inner class TunnelSocketListener : WebSocketListener() {

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (closed.get()) {
                runCatching { webSocket.close(1000, "already_closed") }
                connectLatch.countDown()
                return
            }
            connected.set(true)
            connectLatch.countDown()
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (closed.get() || inputShutdown.get()) return
            val payload = bytes.toByteArray()
            if (payload.isEmpty()) return

            val newTotal = queuedInboundBytes.addAndGet(payload.size)
            if (newTotal > MAX_INBOUND_BUFFER_BYTES || !inboundQueue.offer(InboundChunk.Data(payload))) {
                queuedInboundBytes.addAndGet(-payload.size)
                runCatching { webSocket.close(1008, "backpressure_limit") }
                enqueueControlSignal(
                    InboundChunk.Error(
                        IOException("تجاوز تدفق البيانات الحد الآمن للذاكرة المؤقتة (Backpressure).")
                    )
                )
                closed.set(true)
                connected.set(false)
                ActiveTunnelRegistry.unregister(this@WebSocketTunnelSocket)
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (closed.get() || inputShutdown.get()) return
            val payload = text.toByteArray(StandardCharsets.UTF_8)
            if (payload.isEmpty()) return
            val newTotal = queuedInboundBytes.addAndGet(payload.size)
            if (newTotal > MAX_INBOUND_BUFFER_BYTES || !inboundQueue.offer(InboundChunk.Data(payload))) {
                queuedInboundBytes.addAndGet(-payload.size)
                runCatching { webSocket.close(1008, "backpressure_limit") }
                enqueueControlSignal(
                    InboundChunk.Error(IOException("تجاوز تدفق البيانات الحد الآمن للذاكرة المؤقتة."))
                )
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            runCatching { webSocket.close(1000, reason.take(64)) }
            connected.set(false)
            enqueueControlSignal(InboundChunk.Eof)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            connected.set(false)
            closed.set(true)
            ActiveTunnelRegistry.unregister(this@WebSocketTunnelSocket)
            connectLatch.countDown()
            enqueueControlSignal(InboundChunk.Eof)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val httpCode = response?.code
            val rawServerBody = runCatching { response?.body?.string()?.take(320) }.getOrNull().orEmpty()
            val sanitizedBody = RemoteSecretSanitizer.redactSecrets(
                rawText = RemoteAccessProvisioner.parseServerErrorMessage(rawServerBody).orEmpty(),
                sensitiveTokens = cachedAuthTokens,
                redactIpAddresses = false
            )
            val sanitizedExceptionMsg = sanitizeMessage(t, "")
            val detail = when (httpCode) {
                401 -> sanitizedBody.ifBlank { "رفضت البوابة السحابية المصادقة (401): تحقق من تسجيل الدخول." }
                403 -> sanitizedBody.ifBlank { "رفضت البوابة السحابية الوصول (403): تحقق من صلاحية الحساب أو ارتباط الجهاز." }
                402 -> sanitizedBody.ifBlank { "ميزة الوصول السحابي عن بُعد حصرية لمشتركي الباقة الشاملة Pro Max فقط (402)." }
                404 -> "الراوتر غير مسجل أو غير متصل حالياً بالنفق السحابي (404)."
                502, 503, 504 -> RemoteAccessProvisioner.formatCloudTunnelErrorArabic(
                    rawError = sanitizedBody.ifBlank { sanitizedExceptionMsg },
                    httpCode = httpCode,
                    targetPort = target.targetPort
                )
                else -> {
                    val combined = listOf(sanitizedExceptionMsg, sanitizedBody)
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                    RemoteAccessProvisioner.formatCloudTunnelErrorArabic(
                        rawError = combined.ifBlank { "انقطع الاتصال بالنفق السحابي." },
                        httpCode = httpCode,
                        targetPort = target.targetPort
                    )
                }
            }
            val ioEx = if (t is SocketTimeoutException) {
                SocketTimeoutException(detail)
            } else {
                IOException(detail, t)
            }

            if (!connected.get()) {
                connectFailure = ioEx
                connectLatch.countDown()
            } else {
                enqueueControlSignal(InboundChunk.Error(ioEx))
            }
            connected.set(false)
            closed.set(true)
            ActiveTunnelRegistry.unregister(this@WebSocketTunnelSocket)
        }
    }

    private inner class TunnelInputStream : InputStream() {
        private var currentChunk: ByteArray? = null
        private var currentOffset: Int = 0
        private var eofReached: Boolean = false
        private val singleByte = ByteArray(1)

        override fun read(): Int {
            val n = read(singleByte, 0, 1)
            return if (n == -1) -1 else (singleByte[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (off < 0 || len < 0 || len > b.size - off) {
                throw IndexOutOfBoundsException("Invalid offset/length for read")
            }
            if (len == 0) return 0
            if (eofReached) return -1

            while (true) {
                val active = currentChunk
                if (active != null && currentOffset < active.size) {
                    val available = active.size - currentOffset
                    val toCopy = minOf(len, available)
                    System.arraycopy(active, currentOffset, b, off, toCopy)
                    currentOffset += toCopy
                    if (currentOffset >= active.size) {
                        currentChunk = null
                        currentOffset = 0
                    }
                    return toCopy
                }

                if (inputShutdown.get() && inboundQueue.isEmpty()) {
                    eofReached = true
                    return -1
                }

                val timeout = soTimeoutMs.get()
                val nextChunk = try {
                    if (timeout > 0) {
                        inboundQueue.poll(timeout.toLong(), TimeUnit.MILLISECONDS)
                            ?: throw SocketTimeoutException("انتهت مهلة انتظار القراءة من النفق السحابي (${timeout}ms).")
                    } else {
                        inboundQueue.take()
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("تم إيقاف القراءة من النفق السحابي.")
                }

                when (nextChunk) {
                    is InboundChunk.Data -> {
                        queuedInboundBytes.addAndGet(-nextChunk.bytes.size).coerceAtLeast(0)
                        if (nextChunk.bytes.isNotEmpty()) {
                            currentChunk = nextChunk.bytes
                            currentOffset = 0
                        }
                    }
                    InboundChunk.Eof -> {
                        eofReached = true
                        return -1
                    }
                    is InboundChunk.Error -> {
                        eofReached = true
                        throw nextChunk.cause
                    }
                }
            }
        }

        override fun available(): Int {
            val activeRemaining = currentChunk?.let { it.size - currentOffset } ?: 0
            return activeRemaining + queuedInboundBytes.get().coerceAtLeast(0)
        }

        override fun close() {
            shutdownInput()
        }
    }

    private inner class TunnelOutputStream : OutputStream() {
        private val singleByte = ByteArray(1)

        override fun write(b: Int) {
            singleByte[0] = b.toByte()
            write(singleByte, 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (off < 0 || len < 0 || len > b.size - off) {
                throw IndexOutOfBoundsException("Invalid offset/length for write")
            }
            if (closed.get() || outputShutdown.get()) {
                throw SocketException("لا يمكن الإرسال لأن النفق السحابي مغلق.")
            }
            val ws = webSocket ?: throw SocketException("النفق السحابي غير متصل.")
            if (len == 0) return

            var cursor = off
            val end = off + len
            while (cursor < end) {
                if (closed.get() || outputShutdown.get()) {
                    throw SocketException("انقطع النفق السحابي أثناء الإرسال.")
                }

                awaitOutboundWindow(ws)

                val chunkLen = minOf(MAX_FRAME_BYTES, end - cursor)
                val sent = ws.send(b.toByteString(cursor, chunkLen))
                if (!sent) {
                    closeWithReason("send_failed")
                    throw IOException("تعذر إرسال البيانات عبر النفق السحابي (انقطع الاتصال).")
                }
                cursor += chunkLen
            }
        }

        private fun awaitOutboundWindow(ws: WebSocket) {
            if (ws.queueSize() <= MAX_OUTBOUND_QUEUE_BYTES) return
            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(writeTimeoutMs.coerceAtLeast(500).toLong())
            while (ws.queueSize() > MAX_OUTBOUND_QUEUE_BYTES) {
                if (closed.get() || outputShutdown.get()) {
                    throw SocketException("انقطع النفق السحابي أثناء انتظار الإرسال.")
                }
                if (System.nanoTime() >= deadlineNanos) {
                    throw SocketTimeoutException("انتهت مهلة الإرسال عبر النفق السحابي بسبب بطء الشبكة.")
                }
                try {
                    Thread.sleep(OUTBOUND_BACKPRESSURE_POLL_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("تم إيقاف الإرسال عبر النفق السحابي.")
                }
            }
        }

        override fun flush() {
            if (closed.get() || outputShutdown.get()) return
            webSocket?.let { awaitOutboundWindow(it) }
        }

        override fun close() {
            shutdownOutput()
        }
    }

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 8_000
        const val DEFAULT_READ_TIMEOUT_MS = 15_000
        const val DEFAULT_WRITE_TIMEOUT_MS = 10_000
        const val MAX_FRAME_BYTES = 16 * 1024
        const val MAX_INBOUND_BUFFER_BYTES = 1 * 1024 * 1024
        const val MAX_OUTBOUND_QUEUE_BYTES = 512 * 1024L
        private const val MAX_INBOUND_QUEUE_FRAMES = 512
        private const val OUTBOUND_BACKPRESSURE_POLL_MS = 20L
        private const val WS_HEARTBEAT_INTERVAL_SEC = 15L

        @Volatile
        private var sharedOkHttpClient: OkHttpClient? = null

        private fun defaultClient(connectTimeoutMs: Int): OkHttpClient {
            val base = sharedOkHttpClient ?: synchronized(this) {
                sharedOkHttpClient ?: OkHttpClient.Builder()
                    .pingInterval(WS_HEARTBEAT_INTERVAL_SEC, TimeUnit.SECONDS)
                    .readTimeout(0L, TimeUnit.MILLISECONDS)
                    .writeTimeout(DEFAULT_WRITE_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
                    .retryOnConnectionFailure(false)
                    .build()
                    .also { sharedOkHttpClient = it }
            }
            val safeConnect = connectTimeoutMs.coerceAtLeast(500).toLong()
            return if (base.connectTimeoutMillis.toLong() == safeConnect) {
                base
            } else {
                base.newBuilder()
                    .connectTimeout(safeConnect, TimeUnit.MILLISECONDS)
                    .build()
            }
        }
    }
}
