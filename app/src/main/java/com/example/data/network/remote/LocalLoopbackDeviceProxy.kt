package com.example.data.network.remote

import com.example.data.wifi.remote.PrivateIpGuard
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

object LocalLoopbackProxyRegistry {
    private val proxies: MutableSet<LocalLoopbackDeviceProxy> =
        Collections.newSetFromMap(ConcurrentHashMap<LocalLoopbackDeviceProxy, Boolean>())

    fun register(proxy: LocalLoopbackDeviceProxy) {
        proxies.add(proxy)
    }

    fun unregister(proxy: LocalLoopbackDeviceProxy) {
        proxies.remove(proxy)
    }

    fun activeCount(): Int = proxies.size

    fun closeAll() {
        proxies.toList().forEach { proxy ->
            runCatching { proxy.close() }
        }
    }
}

/**
 * Ephemeral HTTP loopback proxy bound strictly to `127.0.0.1:<randomPort>` that tunnels
 * WebView requests for remote LAN devices (OpenWrt LuCI, Ubiquiti airOS, MikroTik WebFig)
 * through a Cloud Relay [WebSocketTunnelSocket].
 *
 * Security controls:
 * - Loopback-only (`127.0.0.1`), random ephemeral port, protected by a 128-bit cryptographic
 *   bootstrap token exchanged once for an `HttpOnly; SameSite=Strict` session cookie.
 * - Unauthenticated local probes are rejected with `403 Forbidden` before opening any upstream socket.
 * - Strict RFC1918 target enforcement and external redirect blocking.
 * - Strips internal proxy auth cookie before forwarding to the LAN device, and strips `Secure`
 *   on loopback `Set-Cookie` headers when unwrapping airOS 8 HTTPS over the tunnel.
 */
class LocalLoopbackDeviceProxy(
    targetIp: String,
    targetPort: Int,
    private val useHttpsOnLan: Boolean = targetPort == 443,
    private val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    private val upstreamSocketOpener: (connectTimeoutMs: Int, readTimeoutMs: Int) -> Socket
) : Closeable {

    val safeTargetIp: String = PrivateIpGuard.requirePrivateIpv4(targetIp)
    val safeTargetPort: Int = PrivateIpGuard.requireValidPort(targetPort, if (useHttpsOnLan) 443 else 80)

    private val serverSocket: ServerSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    val localPort: Int = serverSocket.localPort
    val bootstrapToken: String = generateBootstrapToken()
    val launchUrl: String
        get() = "http://127.0.0.1:$localPort/?$BOOT_PARAM=$bootstrapToken"

    private val closed = AtomicBoolean(false)
    private val bootstrapConsumed = AtomicBoolean(false)
    private val lastActivityMs = AtomicLong(System.currentTimeMillis())
    private val trackedSockets: MutableSet<Socket> =
        Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())
    private val upstreamSemaphore = java.util.concurrent.Semaphore(MAX_CONCURRENT_UPSTREAMS)
    private val idlePoolLock = Any()
    private val idleUpstreams = ArrayDeque<PooledUpstream>()

    private class PooledUpstream(
        val socket: Socket,
        val input: BufferedInputStream,
        val output: OutputStream,
        val returnedAtMs: Long
    ) {
        fun closeQuietly() {
            runCatching { socket.close() }
        }
    }

    private val threadSeq = AtomicInteger(0)
    private val workerPool = Executors.newFixedThreadPool(MAX_WORKER_THREADS, ThreadFactory { r ->
        Thread(r, "sam-loopback-proxy-${threadSeq.incrementAndGet()}").apply { isDaemon = true }
    })
    private val idleScheduler: ScheduledExecutorService? = if (idleTimeoutMs > 0L) {
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "sam-loopback-watchdog").apply { isDaemon = true }
        }
    } else null

    private val acceptThread: Thread

    init {
        LocalLoopbackProxyRegistry.register(this)

        acceptThread = Thread({
            while (!closed.get() && !serverSocket.isClosed) {
                val clientSocket = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                if (closed.get()) {
                    runCatching { clientSocket.close() }
                    break
                }
                lastActivityMs.set(System.currentTimeMillis())
                trackedSockets.add(clientSocket)
                try {
                    workerPool.execute { handleClientConnection(clientSocket) }
                } catch (_: Exception) {
                    trackedSockets.remove(clientSocket)
                    runCatching { clientSocket.close() }
                }
            }
        }, "sam-loopback-accept-$localPort").apply {
            isDaemon = true
            start()
        }

        idleScheduler?.scheduleWithFixedDelay({
            val idle = System.currentTimeMillis() - lastActivityMs.get()
            if (idle > idleTimeoutMs) {
                close()
            }
        }, idleTimeoutMs.coerceAtMost(30_000L), idleTimeoutMs.coerceAtMost(30_000L), TimeUnit.MILLISECONDS)
    }

    fun isClosed(): Boolean = closed.get()

    private fun handleClientConnection(clientSocket: Socket) {
        var clientOutForError: OutputStream? = null
        var wroteResponseHeaders = false
        try {
            clientSocket.soTimeout = CLIENT_READ_TIMEOUT_MS
            val clientIn = BufferedInputStream(clientSocket.getInputStream(), 8192)
            val clientOut = clientSocket.getOutputStream()
            clientOutForError = clientOut

            val requestLine = readAsciiLine(clientIn) ?: return
            val parts = requestLine.trim().split(Regex("\\s+"))
            if (parts.size < 2) {
                sendSimpleResponse(clientOut, 400, "Bad Request", "Invalid HTTP request line")
                wroteResponseHeaders = true
                return
            }
            val method = parts[0].uppercase(Locale.ROOT)
            val rawTarget = parts[1]
            val httpVersion = parts.getOrElse(2) { "HTTP/1.1" }

            val requestHeaders = mutableListOf<Pair<String, String>>()
            var totalHeaderBytes = requestLine.length
            while (true) {
                val line = readAsciiLine(clientIn) ?: break
                if (line.isEmpty()) break
                totalHeaderBytes += line.length + 2
                if (totalHeaderBytes > MAX_HEADER_BYTES || requestHeaders.size >= MAX_HEADER_COUNT) {
                    sendSimpleResponse(clientOut, 431, "Request Header Fields Too Large", "Headers too large")
                    wroteResponseHeaders = true
                    return
                }
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim()
                    val value = line.substring(colon + 1).trim()
                    requestHeaders.add(name to value)
                }
            }

            lastActivityMs.set(System.currentTimeMillis())

            // 0. Host header pinning to block DNS rebinding attacks
            val hostHeader = requestHeaders
                .firstOrNull { it.first.equals("Host", ignoreCase = true) }
                ?.second?.trim()?.lowercase(Locale.ROOT)
            val expectedHost = "127.0.0.1:$localPort"
            if (hostHeader != null && hostHeader != expectedHost && hostHeader != "127.0.0.1") {
                sendSimpleResponse(clientOut, 403, "Forbidden", "Invalid Host header")
                wroteResponseHeaders = true
                return
            }

            // 1. Strict one-time bootstrap / cookie authentication gate
            val bootCheck = inspectBootstrapParam(rawTarget)
            if (bootCheck.hasParam) {
                if (!constantTimeEquals(bootCheck.tokenValue, bootstrapToken)) {
                    sendSimpleResponse(clientOut, 403, "Forbidden", "Invalid session token")
                    wroteResponseHeaders = true
                    return
                }
                if (!bootstrapConsumed.compareAndSet(false, true)) {
                    sendSimpleResponse(clientOut, 403, "Forbidden", "Bootstrap token already used")
                    wroteResponseHeaders = true
                    return
                }
                val rawCleanLoc = bootCheck.strippedTarget.ifBlank { "/" }
                val cleanLocation = if (rawCleanLoc.startsWith("//") || !rawCleanLoc.startsWith("/")) {
                    "/"
                } else {
                    rawCleanLoc
                }
                val redirectHeaders = buildString {
                    append("HTTP/1.1 302 Found\r\n")
                    append("Location: ").append(cleanLocation).append("\r\n")
                    append("Set-Cookie: ").append(AUTH_COOKIE_NAME).append('=').append(bootstrapToken)
                        .append("; Path=/; HttpOnly; SameSite=Strict\r\n")
                    append("Cache-Control: no-store\r\n")
                    append("Content-Length: 0\r\n")
                    append("Connection: close\r\n\r\n")
                }
                clientOut.write(redirectHeaders.toByteArray(StandardCharsets.ISO_8859_1))
                clientOut.flush()
                wroteResponseHeaders = true
                return
            }

            val cookieHeaderValue = requestHeaders
                .filter { it.first.equals("Cookie", ignoreCase = true) }
                .joinToString("; ") { it.second }
            if (!hasValidProxyAuthCookie(cookieHeaderValue, bootstrapToken)) {
                sendSimpleResponse(clientOut, 403, "Forbidden", "Missing loopback proxy authorization")
                wroteResponseHeaders = true
                return
            }

            // 2. Acquire bounded upstream concurrency permit (stays safely below server MAX_SESSIONS_PER_USER)
            if (!upstreamSemaphore.tryAcquire(UPSTREAM_CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)) {
                sendSimpleResponse(clientOut, 503, "Service Unavailable", "Too many concurrent tunnel requests")
                wroteResponseHeaders = true
                return
            }
            var currentUpstream: PooledUpstream? = null
            var returnToPool = false
            try {
                val targetHostHeader = if ((!useHttpsOnLan && safeTargetPort == 80) || (useHttpsOnLan && safeTargetPort == 443)) {
                    safeTargetIp
                } else {
                    "$safeTargetIp:$safeTargetPort"
                }
                val targetOrigin = "${if (useHttpsOnLan) "https" else "http"}://$targetHostHeader"
                val localOrigin = "http://127.0.0.1:$localPort"

                val isWebSocketUpgrade = requestHeaders.any {
                    it.first.equals("Upgrade", ignoreCase = true) && it.second.equals("websocket", ignoreCase = true)
                }

                val contentLength = requestHeaders
                    .firstOrNull { it.first.equals("Content-Length", ignoreCase = true) }
                    ?.second?.toLongOrNull()
                val isChunkedReq = requestHeaders.any {
                    it.first.equals("Transfer-Encoding", ignoreCase = true) &&
                        it.second.contains("chunked", ignoreCase = true)
                }

                val hasRequestBody = isChunkedReq || (contentLength != null && contentLength > 0L)
                // Buffer small request bodies only when needed? No, simply disable stale-pool retry for requests with a body
                val allowStaleRetry = !hasRequestBody && !isWebSocketUpgrade

                val forwardedReqBuilder = StringBuilder(512)
                forwardedReqBuilder.append(method).append(' ').append(rawTarget).append(' ').append(httpVersion).append("\r\n")
                forwardedReqBuilder.append("Host: ").append(targetHostHeader).append("\r\n")

                for ((rawName, rawVal) in requestHeaders) {
                    val lower = rawName.lowercase(Locale.ROOT)
                    when {
                        lower == "host" -> continue
                        lower == "connection" && !isWebSocketUpgrade -> continue
                        lower == "content-length" && isChunkedReq -> continue // RFC 7230: strip Content-Length when Transfer-Encoding: chunked
                        lower == "accept-encoding" -> continue // keep uncompressed or let device decide cleanly
                        lower == "cookie" -> {
                            val sanitizedCookie = stripAuthCookie(rawVal)
                            if (sanitizedCookie.isNotEmpty()) {
                                forwardedReqBuilder.append("Cookie: ").append(sanitizedCookie).append("\r\n")
                            }
                        }
                        lower == "origin" -> {
                            val rewritten = rewriteOriginPrefix(rawVal, localOrigin, targetOrigin)
                            forwardedReqBuilder.append("Origin: ").append(rewritten).append("\r\n")
                        }
                        lower == "referer" -> {
                            val rewritten = rewriteOriginPrefix(rawVal, localOrigin, targetOrigin)
                            forwardedReqBuilder.append("Referer: ").append(rewritten).append("\r\n")
                        }
                        else -> {
                            forwardedReqBuilder.append(rawName).append(": ").append(rawVal).append("\r\n")
                        }
                    }
                }
                if (!isWebSocketUpgrade) {
                    forwardedReqBuilder.append("Connection: keep-alive\r\n")
                }
                forwardedReqBuilder.append("\r\n")
                val headerBytes = forwardedReqBuilder.toString().toByteArray(StandardCharsets.ISO_8859_1)

                var statusLine: String? = null
                var attempt = 0
                while (true) {
                    val pooled = if (!isWebSocketUpgrade && attempt == 0) pollIdleUpstream() else null
                    val fromPool = pooled != null
                    val activeUpstream = pooled ?: openFreshUpstream()
                    currentUpstream = activeUpstream
                    try {
                        activeUpstream.output.write(headerBytes)
                        if (isChunkedReq) {
                            copyChunkedStream(clientIn, activeUpstream.output)
                        } else if (contentLength != null && contentLength > 0L) {
                            copyFixedBytes(clientIn, activeUpstream.output, contentLength)
                        }
                        activeUpstream.output.flush()

                        // 3. Read upstream status line
                        statusLine = readAsciiLine(activeUpstream.input)
                        if (statusLine == null) {
                            if (fromPool && allowStaleRetry && attempt == 0) {
                                closeUpstream(activeUpstream)
                                currentUpstream = null
                                attempt++
                                continue
                            }
                            throw EOFException("أغلق الجهاز البعيد الاتصال دون إرسال استجابة HTTP.")
                        }
                        break
                    } catch (ioe: IOException) {
                        closeUpstream(activeUpstream)
                        currentUpstream = null
                        if (fromPool && allowStaleRetry && attempt == 0) {
                            attempt++
                            continue
                        }
                        throw ioe
                    }
                }

                val safeUpstream = currentUpstream!!
                val statusCode = parseStatusCode(statusLine!!)

                val responseHeaders = mutableListOf<Pair<String, String>>()
                while (true) {
                    val line = readAsciiLine(safeUpstream.input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        responseHeaders.add(
                            line.substring(0, colon).trim() to line.substring(colon + 1).trim()
                        )
                    }
                }

                lastActivityMs.set(System.currentTimeMillis())

                // Enforce RFC1918 redirect containment
                val locationHeader = responseHeaders.firstOrNull { it.first.equals("Location", ignoreCase = true) }?.second
                if (statusCode in 300..399 && !locationHeader.isNullOrBlank()) {
                    if (!PrivateIpGuard.isAllowedRedirectLocation(locationHeader, safeTargetIp)) {
                        sendSimpleResponse(clientOut, 403, "Forbidden", "Blocked external redirect from device")
                        wroteResponseHeaders = true
                        return
                    }
                }

                val respBuilder = StringBuilder(512)
                respBuilder.append(statusLine).append("\r\n")
                val isSwitchingProtocols = statusCode == 101

                val isChunkedRespHeader = responseHeaders.any {
                    it.first.equals("Transfer-Encoding", ignoreCase = true) &&
                        it.second.contains("chunked", ignoreCase = true)
                }
                val upstreamWantsClose = responseHeaders.any {
                    it.first.equals("Connection", ignoreCase = true) &&
                        it.second.contains("close", ignoreCase = true)
                }
                val isHttp10 = statusLine.startsWith("HTTP/1.0", ignoreCase = true)
                val upstreamExplicitKeepAlive = responseHeaders.any {
                    it.first.equals("Connection", ignoreCase = true) &&
                        it.second.contains("keep-alive", ignoreCase = true)
                }

                for ((rawName, rawVal) in responseHeaders) {
                    val lower = rawName.lowercase(Locale.ROOT)
                    when {
                        lower == "connection" && !isSwitchingProtocols -> continue
                        lower == "content-length" && isChunkedRespHeader -> continue
                        lower == "location" -> {
                            val rewrittenLoc = rewriteResponseLocation(rawVal, safeTargetIp, safeTargetPort, localPort)
                            respBuilder.append("Location: ").append(rewrittenLoc).append("\r\n")
                        }
                        lower == "set-cookie" -> {
                            val sanitizedSetCookie = stripSecureCookieAttribute(rawVal)
                            respBuilder.append("Set-Cookie: ").append(sanitizedSetCookie).append("\r\n")
                        }
                        else -> {
                            respBuilder.append(rawName).append(": ").append(rawVal).append("\r\n")
                        }
                    }
                }
                if (!isSwitchingProtocols) {
                    respBuilder.append("Connection: close\r\n")
                }
                respBuilder.append("\r\n")

                clientOut.write(respBuilder.toString().toByteArray(StandardCharsets.ISO_8859_1))
                wroteResponseHeaders = true

                if (isSwitchingProtocols) {
                    clientOut.flush()
                    runCatching { clientSocket.soTimeout = 0 }
                    runCatching { safeUpstream.socket.soTimeout = 0 }
                    relayBidirectionalUpgrade(clientIn, clientOut, safeUpstream.input, safeUpstream.output)
                    return
                }

                val hasBody = method != "HEAD" && statusCode != 204 && statusCode != 304 && statusCode !in 100..199
                val respContentLength = responseHeaders
                    .firstOrNull { it.first.equals("Content-Length", ignoreCase = true) }
                    ?.second?.toLongOrNull()

                val isFramedBody = !hasBody || isChunkedRespHeader || (respContentLength != null && respContentLength >= 0L)

                if (hasBody) {
                    when {
                        isChunkedRespHeader -> copyChunkedStream(safeUpstream.input, clientOut)
                        respContentLength != null && respContentLength >= 0L -> copyFixedBytes(safeUpstream.input, clientOut, respContentLength)
                        else -> copyUntilEof(safeUpstream.input, clientOut)
                    }
                }
                clientOut.flush()

                val canReuseUpstream = !closed.get() &&
                    !isSwitchingProtocols &&
                    isFramedBody &&
                    !upstreamWantsClose &&
                    (!isHttp10 || upstreamExplicitKeepAlive) &&
                    !safeUpstream.socket.isClosed &&
                    !safeUpstream.socket.isInputShutdown &&
                    !safeUpstream.socket.isOutputShutdown

                if (canReuseUpstream) {
                    returnToPool = offerIdleUpstream(safeUpstream)
                }
            } finally {
                val upstreamToClose = currentUpstream
                if (upstreamToClose != null && !returnToPool) {
                    closeUpstream(upstreamToClose)
                }
                upstreamSemaphore.release()
            }
        } catch (err: Exception) {
            if (!wroteResponseHeaders && clientOutForError != null && !clientSocket.isClosed) {
                runCatching {
                    sendBadGatewayHtml(
                        out = clientOutForError,
                        target = "$safeTargetIp:$safeTargetPort",
                        reason = err.message ?: err.javaClass.simpleName
                    )
                }
            }
        } finally {
            trackedSockets.remove(clientSocket)
            runCatching { clientSocket.close() }
        }
    }

    private fun openFreshUpstream(): PooledUpstream {
        val socket = upstreamSocketOpener(UPSTREAM_CONNECT_TIMEOUT_MS, UPSTREAM_READ_TIMEOUT_MS)
        trackedSockets.add(socket)
        socket.soTimeout = UPSTREAM_READ_TIMEOUT_MS
        return PooledUpstream(
            socket = socket,
            input = BufferedInputStream(socket.getInputStream(), 8192),
            output = socket.getOutputStream(),
            returnedAtMs = System.currentTimeMillis()
        )
    }

    private fun pollIdleUpstream(): PooledUpstream? {
        val now = System.currentTimeMillis()
        synchronized(idlePoolLock) {
            while (idleUpstreams.isNotEmpty()) {
                val candidate = idleUpstreams.removeFirst()
                val expired = (now - candidate.returnedAtMs) > UPSTREAM_POOL_IDLE_TTL_MS
                val invalid = candidate.socket.isClosed ||
                    candidate.socket.isInputShutdown ||
                    candidate.socket.isOutputShutdown
                if (!expired && !invalid) {
                    return candidate
                }
                closeUpstream(candidate)
            }
        }
        return null
    }

    private fun offerIdleUpstream(upstream: PooledUpstream): Boolean {
        if (closed.get()) return false
        val refreshed = PooledUpstream(
            socket = upstream.socket,
            input = upstream.input,
            output = upstream.output,
            returnedAtMs = System.currentTimeMillis()
        )
        synchronized(idlePoolLock) {
            while (idleUpstreams.size >= MAX_CONCURRENT_UPSTREAMS) {
                val evicted = idleUpstreams.removeFirst()
                closeUpstream(evicted)
            }
            idleUpstreams.addLast(refreshed)
        }
        return true
    }

    private fun closeUpstream(upstream: PooledUpstream) {
        trackedSockets.remove(upstream.socket)
        upstream.closeQuietly()
    }

    private fun relayBidirectionalUpgrade(
        clientIn: InputStream,
        clientOut: OutputStream,
        upstreamIn: InputStream,
        upstreamOut: OutputStream
    ) {
        val reverseThread = Thread(
            { runCatching { copyUntilEof(clientIn, upstreamOut) } },
            "sam-loopback-ws-rev-${threadSeq.incrementAndGet()}"
        ).apply {
            isDaemon = true
            start()
        }
        try {
            runCatching { copyUntilEof(upstreamIn, clientOut) }
        } finally {
            reverseThread.interrupt()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        LocalLoopbackProxyRegistry.unregister(this)
        runCatching { serverSocket.close() }
        synchronized(idlePoolLock) {
            idleUpstreams.forEach { it.closeQuietly() }
            idleUpstreams.clear()
        }
        trackedSockets.toList().forEach { sock ->
            runCatching { sock.close() }
        }
        trackedSockets.clear()
        runCatching { acceptThread.interrupt() }
        runCatching { idleScheduler?.shutdownNow() }
        runCatching { workerPool.shutdownNow() }
    }

    private data class BootstrapParamResult(
        val hasParam: Boolean,
        val tokenValue: String,
        val strippedTarget: String
    )

    companion object {
        const val BOOT_PARAM = "__sam_boot"
        const val AUTH_COOKIE_NAME = "__sam_proxy_auth"
        const val DEFAULT_IDLE_TIMEOUT_MS = 10 * 60 * 1000L
        private const val MAX_WORKER_THREADS = 8
        private const val MAX_CONCURRENT_UPSTREAMS = 3
        private const val CLIENT_READ_TIMEOUT_MS = 20_000
        private const val UPSTREAM_CONNECT_TIMEOUT_MS = 8_000
        private const val UPSTREAM_READ_TIMEOUT_MS = 20_000
        private const val UPSTREAM_POOL_IDLE_TTL_MS = 25_000L
        private const val MAX_HEADER_BYTES = 32 * 1024
        private const val MAX_HEADER_COUNT = 128
        private val secureRandom = SecureRandom()

        private fun generateBootstrapToken(): String {
            val bytes = ByteArray(16)
            secureRandom.nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        internal fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.isEmpty() || b.isEmpty()) return false
            return MessageDigest.isEqual(
                a.toByteArray(StandardCharsets.UTF_8),
                b.toByteArray(StandardCharsets.UTF_8)
            )
        }

        private fun inspectBootstrapParam(rawTarget: String): BootstrapParamResult {
            val qIdx = rawTarget.indexOf('?')
            if (qIdx < 0) return BootstrapParamResult(false, "", rawTarget)
            val path = rawTarget.substring(0, qIdx)
            val query = rawTarget.substring(qIdx + 1)
            val keptParams = mutableListOf<String>()
            var foundToken = ""
            var found = false
            for (pair in query.split('&')) {
                if (pair.isEmpty()) continue
                val eq = pair.indexOf('=')
                val key = if (eq >= 0) pair.substring(0, eq) else pair
                val value = if (eq >= 0) pair.substring(eq + 1) else ""
                if (key == BOOT_PARAM) {
                    found = true
                    foundToken = value
                } else {
                    keptParams.add(pair)
                }
            }
            val stripped = if (keptParams.isEmpty()) path else "$path?${keptParams.joinToString("&")}"
            return BootstrapParamResult(found, foundToken, stripped)
        }

        internal fun hasValidProxyAuthCookie(cookieHeader: String, expectedToken: String): Boolean {
            if (cookieHeader.isBlank()) return false
            for (part in cookieHeader.split(';')) {
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val name = trimmed.substring(0, eq).trim()
                    val value = trimmed.substring(eq + 1).trim()
                    if (name == AUTH_COOKIE_NAME && constantTimeEquals(value, expectedToken)) {
                        return true
                    }
                }
            }
            return false
        }

        internal fun stripAuthCookie(cookieHeader: String): String {
            return cookieHeader.split(';')
                .map { it.trim() }
                .filter { pair ->
                    pair.isNotEmpty() && !pair.startsWith("$AUTH_COOKIE_NAME=")
                }
                .joinToString("; ")
        }

        internal fun stripSecureCookieAttribute(setCookieHeader: String): String {
            return setCookieHeader.split(';')
                .map { it.trim() }
                .filter { attr ->
                    attr.isNotEmpty() && !attr.equals("Secure", ignoreCase = true)
                }
                .joinToString("; ")
        }

        internal fun rewriteOriginPrefix(value: String, localOrigin: String, targetOrigin: String): String {
            val trimmed = value.trim()
            return if (trimmed.startsWith(localOrigin, ignoreCase = true)) {
                targetOrigin + trimmed.substring(localOrigin.length)
            } else {
                trimmed
            }
        }

        internal fun rewriteResponseLocation(
            location: String,
            targetIp: String,
            targetPort: Int,
            localPort: Int
        ): String {
            val trimmed = location.trim()
            if (trimmed.startsWith("/") && !trimmed.startsWith("//")) {
                return trimmed
            }
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
            val host = uri.host?.trim().orEmpty()
            if (host.equals(targetIp, ignoreCase = true)) {
                val uriPort = uri.port
                val portMatches = uriPort == -1 || uriPort == targetPort
                if (portMatches) {
                    val rawPath = uri.rawPath.orEmpty().ifEmpty { "/" }
                    val rawQuery = uri.rawQuery?.let { "?$it" }.orEmpty()
                    val rawFragment = uri.rawFragment?.let { "#$it" }.orEmpty()
                    return "http://127.0.0.1:$localPort$rawPath$rawQuery$rawFragment"
                }
            }
            return trimmed
        }

        private fun sendSimpleResponse(out: OutputStream, code: Int, reason: String, body: String) {
            val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
            val resp = "HTTP/1.1 $code $reason\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Length: ${bodyBytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            out.write(resp.toByteArray(StandardCharsets.ISO_8859_1))
            out.write(bodyBytes)
            out.flush()
        }

        private fun escapeHtml(raw: String): String = raw
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

        private fun sendBadGatewayHtml(out: OutputStream, target: String, reason: String) {
            val safeTarget = escapeHtml(target)
            val safeReason = escapeHtml(reason.take(280))
            val html = """
                <!DOCTYPE html><html lang="ar" dir="rtl"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <style>
                body{background:#0b1220;color:#e5eef7;font-family:sans-serif;padding:24px;line-height:1.6}
                .card{background:#131f33;border:1px solid #243652;border-radius:14px;padding:18px;max-width:460px;margin:24px auto}
                h2{color:#ff6b6b;margin:0 0 8px;font-size:18px}
                code{display:block;background:#09101d;color:#7dd3fc;padding:10px;border-radius:8px;direction:ltr;text-align:left;word-break:break-word;margin-top:10px;font-size:12px}
                p{color:#b6c7dc;font-size:14px;margin:8px 0}
                </style></head><body><div class="card">
                <h2>تعذر الوصول إلى الجهاز عبر النفق</h2>
                <p>الهدف المطلوب: <b>$safeTarget</b></p>
                <p>تحقق من أن الجهاز يعمل ويستجيب للـ Ping من داخل راوتر الميكروتك، وأن منفذ الويب صحيح.</p>
                <code>$safeReason</code>
                </div></body></html>
            """.trimIndent()
            val bodyBytes = html.toByteArray(StandardCharsets.UTF_8)
            val resp = "HTTP/1.1 502 Bad Gateway\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Cache-Control: no-store\r\n" +
                "Content-Length: ${bodyBytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            out.write(resp.toByteArray(StandardCharsets.ISO_8859_1))
            out.write(bodyBytes)
            out.flush()
        }

        private fun parseStatusCode(statusLine: String): Int {
            val parts = statusLine.trim().split(Regex("\\s+"))
            return parts.getOrNull(1)?.toIntOrNull() ?: 0
        }

        private fun readAsciiLine(input: InputStream): String? {
            val out = ByteArrayOutputStream(128)
            var prevCr = false
            while (true) {
                val b = input.read()
                if (b == -1) {
                    return if (out.size() == 0) null else String(out.toByteArray(), StandardCharsets.ISO_8859_1)
                }
                if (b == '\n'.code) {
                    val bytes = out.toByteArray()
                    val end = if (prevCr && bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) {
                        bytes.size - 1
                    } else {
                        bytes.size
                    }
                    return String(bytes, 0, end, StandardCharsets.ISO_8859_1)
                }
                prevCr = (b == '\r'.code)
                if (out.size() < MAX_HEADER_BYTES) {
                    out.write(b)
                }
            }
        }

        private fun copyFixedBytes(input: InputStream, output: OutputStream, totalBytes: Long) {
            val buf = ByteArray(8192)
            var remaining = totalBytes
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val read = input.read(buf, 0, toRead)
                if (read <= 0) break
                output.write(buf, 0, read)
                remaining -= read
            }
            output.flush()
        }

        private fun copyUntilEof(input: InputStream, output: OutputStream) {
            val buf = ByteArray(8192)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                output.write(buf, 0, read)
                output.flush()
            }
        }

        private fun copyChunkedStream(input: InputStream, output: OutputStream) {
            val buf = ByteArray(8192)
            while (true) {
                val sizeLine = readAsciiLine(input) ?: break
                output.write((sizeLine + "\r\n").toByteArray(StandardCharsets.ISO_8859_1))
                val hex = sizeLine.substringBefore(';').trim()
                val chunkSize = hex.toIntOrNull(16) ?: break
                if (chunkSize == 0) {
                    while (true) {
                        val trailer = readAsciiLine(input) ?: break
                        output.write((trailer + "\r\n").toByteArray(StandardCharsets.ISO_8859_1))
                        if (trailer.isEmpty()) break
                    }
                    output.flush()
                    break
                }
                var remaining = chunkSize
                while (remaining > 0) {
                    val read = input.read(buf, 0, minOf(buf.size, remaining))
                    if (read <= 0) throw IOException("Unexpected EOF in chunked stream")
                    output.write(buf, 0, read)
                    remaining -= read
                }
                // Consume CRLF after chunk payload
                readAsciiLine(input)
                output.write("\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                output.flush()
            }
        }
    }
}
