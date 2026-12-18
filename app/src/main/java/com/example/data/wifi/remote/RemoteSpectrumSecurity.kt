package com.example.data.wifi.remote

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Strict security guard for Remote Spectrum & Noise Analysis:
 * 1. Allows ONLY literal IPv4 addresses inside RFC1918 private ranges:
 *    - 10.0.0.0/8
 *    - 172.16.0.0/12
 *    - 192.168.0.0/16
 *    Rejects public IPs, hostnames/DNS names, IPv6, loopback (127.0.0.0/8),
 *    link-local (169.254.0.0/16), CGNAT (100.64.0.0/10), and multicast/reserved ranges.
 * 2. Validates wireless interface identifiers strictly against `^[a-zA-Z0-9._-]+$`
 *    before they can ever be interpolated into remote read-only diagnostic commands.
 * 3. Validates HTTP redirect `Location` headers so traffic can never escape RFC1918.
 */
object PrivateIpGuard {

    private const val MAX_INTERFACE_NAME_LENGTH = 32
    private val SAFE_INTERFACE_NAME_REGEX = Regex("^[a-zA-Z0-9._-]+$")
    private val IPV4_OCTET_REGEX = Regex("^(0|[1-9][0-9]{0,2})$")

    /**
     * Returns true ONLY if [host] is a strict literal IPv4 address within RFC1918 private space.
     * Rejects leading zeros (octal ambiguity), whitespace, brackets, ports, hostnames, and IPv6.
     */
    fun isPrivateRfc1918Ipv4(host: String?): Boolean {
        val clean = host?.trim().orEmpty()
        if (clean.isEmpty() || clean.length > 15) return false
        val parts = clean.split('.')
        if (parts.size != 4) return false

        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (!IPV4_OCTET_REGEX.matches(part)) return false
            val value = part.toIntOrNull() ?: return false
            if (value !in 0..255) return false
            octets[i] = value
        }

        val o0 = octets[0]
        val o1 = octets[1]
        return when {
            o0 == 10 -> true // 10.0.0.0/8
            o0 == 172 && o1 in 16..31 -> true // 172.16.0.0/12
            o0 == 192 && o1 == 168 -> true // 192.168.0.0/16
            else -> false
        }
    }

    /**
     * Validates that [host] is a strict RFC1918 IPv4 address or throws [SecurityException].
     */
    fun requirePrivateIpv4(host: String?): String {
        val clean = host?.trim().orEmpty()
        if (!isPrivateRfc1918Ipv4(clean)) {
            throw SecurityException(
                "تم رفض الاتصال أمنياً: يُسمح بفحص الطيف عن بُعد فقط لعناوين الشبكة المحلية الخاصة (RFC1918: 10.x / 172.16-31.x / 192.168.x)."
            )
        }
        return clean
    }

    /**
     * Validates an HTTP `Location` header to guarantee redirects never escape the RFC1918 LAN.
     */
    fun isAllowedRedirectLocation(location: String?, currentPrivateHost: String): Boolean {
        val raw = location?.trim().orEmpty()
        if (raw.isEmpty()) return false
        if (raw.startsWith("/") && !raw.startsWith("//")) {
            return isPrivateRfc1918Ipv4(currentPrivateHost)
        }
        val uri = runCatching { URI(raw) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        if (scheme != "http" && scheme != "https") return false
        val targetHost = uri.host?.trim().orEmpty()
        return isPrivateRfc1918Ipv4(targetHost)
    }

    /**
     * Strict allowlist validation for wireless interface names (`<dev>`) used in read-only commands
     * such as `iwinfo` / `iwlist` via MikroTik `executeSshExecOnRouter`.
     */
    fun isValidWirelessInterfaceName(name: String?): Boolean {
        val clean = name?.trim().orEmpty()
        if (clean.isEmpty() || clean.length > MAX_INTERFACE_NAME_LENGTH) return false
        if (clean == "." || clean == ".." || clean.contains("..")) return false
        return SAFE_INTERFACE_NAME_REGEX.matches(clean)
    }

    /**
     * Validates and returns a safe wireless interface name or throws [SecurityException].
     */
    fun requireSafeInterfaceName(name: String?): String {
        val clean = name?.trim().orEmpty()
        if (!isValidWirelessInterfaceName(clean)) {
            throw SecurityException(
                "اسم الواجهة اللاسلكية غير صالح أمنياً (يُسمح فقط بالحروف والأرقام والرموز . _ -)."
            )
        }
        return clean
    }

    /**
     * Validates TCP port range.
     */
    fun requireValidPort(port: Int, defaultPort: Int = 80): Int {
        return if (port in 1..65535) port else defaultPort
    }
}

/**
 * Redacts passwords, session tokens, cookies, and private management IPs from
 * error messages, diagnostics, and AI prompts so zero secrets ever leak.
 */
object RemoteSecretSanitizer {

    private val KEY_VALUE_SECRET_REGEX = Regex(
        pattern = """(?i)(password|passwd|pwd|ubus_rpc_session|airos_sessionid|sysauth|cookie|set-cookie|authorization|token|secret)\s*([:=])\s*("[^"]*"|'[^']*'|[^\s,;&}]+)""",
    )
    private val JSON_SECRET_REGEX = Regex(
        pattern = """(?i)"(password|passwd|pwd|ubus_rpc_session|session|token|cookie|authorization)"\s*:\s*"[^"]*""""
    )
    private val IPV4_REGEX = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")

    fun redactSecrets(
        rawText: String,
        sensitiveTokens: Collection<String> = emptyList(),
        redactIpAddresses: Boolean = false
    ): String {
        if (rawText.isEmpty()) return ""
        var sanitized = rawText
        sensitiveTokens
            .asSequence()
            .map { it.trim() }
            .filter { it.length >= 2 }
            .sortedByDescending { it.length }
            .forEach { secret ->
                sanitized = sanitized.replace(secret, "<REDACTED>")
            }
        sanitized = JSON_SECRET_REGEX.replace(sanitized) { match ->
            "\"${match.groupValues[1]}\":\"<REDACTED>\""
        }
        sanitized = KEY_VALUE_SECRET_REGEX.replace(sanitized) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}<REDACTED>"
        }
        if (redactIpAddresses) {
            sanitized = IPV4_REGEX.replace(sanitized, "<PRIVATE_IP>")
        }
        return sanitized
    }

    fun sanitizeErrorMessage(
        throwable: Throwable,
        sensitiveTokens: Collection<String> = emptyList()
    ): String {
        val raw = throwable.message?.trim().orEmpty()
        if (raw.isEmpty()) return "تعذر إكمال الفحص عن بُعد للراوتر أو جهاز البث."
        return redactSecrets(raw, sensitiveTokens = sensitiveTokens, redactIpAddresses = false)
            .take(260)
    }

    /**
     * Best-effort overwrite of an in-memory character buffer holding sensitive credentials.
     */
    fun wipeChars(chars: CharArray?) {
        if (chars != null) {
            chars.fill('\u0000')
        }
    }
}

/**
 * Lightweight immutable HTTP request/response models for RFC1918 LAN communication.
 */
data class LanHttpRequest(
    val host: String,
    val port: Int = 80,
    val useHttps: Boolean = false,
    val method: String = "GET",
    val path: String = "/",
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val connectTimeoutMs: Int = 5_000,
    val readTimeoutMs: Int = 8_000
)

data class LanHttpResponse(
    val statusCode: Int,
    val headers: Map<String, List<String>>,
    val body: String
) {
    fun firstHeaderIgnoreCase(name: String): String? {
        return headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value?.firstOrNull()
    }

    fun allHeadersIgnoreCase(name: String): List<String> {
        return headers.entries
            .filter { it.key.equals(name, ignoreCase = true) }
            .flatMap { it.value }
    }

    fun extractCookies(): Map<String, String> {
        val cookies = LinkedHashMap<String, String>()
        allHeadersIgnoreCase("Set-Cookie").forEach { rawCookie ->
            val firstPair = rawCookie.substringBefore(';').trim()
            val eqIdx = firstPair.indexOf('=')
            if (eqIdx > 0) {
                val key = firstPair.substring(0, eqIdx).trim()
                val value = firstPair.substring(eqIdx + 1).trim()
                if (key.isNotEmpty()) {
                    cookies[key] = value
                }
            }
        }
        return cookies
    }
}

interface LanHttpTransport {
    fun execute(request: LanHttpRequest): LanHttpResponse
}

/**
 * Pure Kotlin / Android SDK HTTP/1.1 client restricted exclusively to RFC1918 Private LAN IPs.
 *
 * Google Play Security Compliance:
 * - ZERO custom TrustManager / TrustAllCerts.
 * - ZERO permissive HostnameVerifier.
 * - HTTPS uses strictly the platform's default [SSLSocketFactory] (system CA store + default hostname verification).
 * - HTTP is gated by [PrivateIpGuard.requirePrivateIpv4] BEFORE opening any TCP socket.
 * - Never auto-follows redirects; validates any `Location` header against [PrivateIpGuard].
 * - Enforces short connect/read timeouts and a 2 MB response size cap to protect app responsiveness.
 */
object PrivateLanHttpClient : LanHttpTransport {

    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024 // 2 MB cap
    private const val MAX_HEADER_LINE_BYTES = 16 * 1024

    override fun execute(request: LanHttpRequest): LanHttpResponse {
        val safeHost = PrivateIpGuard.requirePrivateIpv4(request.host)
        val safePort = PrivateIpGuard.requireValidPort(request.port, if (request.useHttps) 443 else 80)

        val socket: Socket = if (request.useHttps) {
            val sslSocket = SSLSocketFactory.getDefault().createSocket() as SSLSocket
            sslSocket.connect(InetSocketAddress(safeHost, safePort), request.connectTimeoutMs)
            sslSocket.soTimeout = request.readTimeoutMs
            // Enforce strict standard HTTPS hostname/IP identity verification (no custom TrustManager)
            val params = sslSocket.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            sslSocket.sslParameters = params
            sslSocket.startHandshake()
            sslSocket
        } else {
            Socket().apply {
                connect(InetSocketAddress(safeHost, safePort), request.connectTimeoutMs)
                soTimeout = request.readTimeoutMs
            }
        }

        return executeOverConnectedSocket(
            request = request,
            socket = socket,
            safeHost = safeHost,
            safePort = safePort
        )
    }

    /**
     * Shared HTTP/1.1 wire exchange over an already-connected [Socket] (either direct LAN
     * or tunneled via [com.example.data.network.remote.TunneledLanHttpTransport]).
     * Enforces RFC1918 redirect containment and 2 MB response size cap.
     */
    internal fun executeOverConnectedSocket(
        request: LanHttpRequest,
        socket: Socket,
        safeHost: String,
        safePort: Int
    ): LanHttpResponse {
        val safePath = sanitizeHttpPath(request.path)
        val safeMethod = request.method.trim().uppercase(Locale.ROOT).also {
            require(it == "GET" || it == "POST") { "طريقة HTTP غير مدعومة للفحص: $it" }
        }

        return socket.use { sock ->
            sock.soTimeout = request.readTimeoutMs.coerceAtLeast(500)
            val out = sock.getOutputStream()
            val bodyBytes = request.body?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
            val hostHeader = if ((!request.useHttps && safePort == 80) || (request.useHttps && safePort == 443)) {
                safeHost
            } else {
                "$safeHost:$safePort"
            }

            val reqBuilder = StringBuilder(256)
            reqBuilder.append(safeMethod).append(' ').append(safePath).append(" HTTP/1.1\r\n")
            reqBuilder.append("Host: ").append(hostHeader).append("\r\n")
            reqBuilder.append("Connection: close\r\n")
            reqBuilder.append("Accept-Encoding: identity\r\n")
            reqBuilder.append("User-Agent: SamMikrotik-Spectrum/1.0\r\n")
            request.headers.forEach { (k, v) ->
                val cleanK = k.replace("\r", "").replace("\n", "").trim()
                val cleanV = v.replace("\r", "").replace("\n", "").trim()
                if (cleanK.isNotEmpty() && !cleanK.equals("Host", true) && !cleanK.equals("Connection", true) && !cleanK.equals("Content-Length", true)) {
                    reqBuilder.append(cleanK).append(": ").append(cleanV).append("\r\n")
                }
            }
            if (safeMethod == "POST" || bodyBytes.isNotEmpty()) {
                reqBuilder.append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            }
            reqBuilder.append("\r\n")

            out.write(reqBuilder.toString().toByteArray(StandardCharsets.ISO_8859_1))
            if (bodyBytes.isNotEmpty()) {
                out.write(bodyBytes)
            }
            out.flush()

            val input = BufferedInputStream(sock.getInputStream(), 8192)
            val statusLine = readAsciiLine(input)
                ?: throw EOFException("أغلق الجهاز الاتصال دون إرسال استجابة HTTP.")
            val statusCode = parseStatusCode(statusLine)

            val responseHeaders = LinkedHashMap<String, MutableList<String>>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val headerName = line.substring(0, colon).trim()
                    val headerValue = line.substring(colon + 1).trim()
                    responseHeaders.getOrPut(headerName) { mutableListOf() }.add(headerValue)
                }
            }

            // Guard redirect headers so caller cannot be redirected outside RFC1918
            val location = responseHeaders.entries
                .firstOrNull { it.key.equals("Location", ignoreCase = true) }
                ?.value?.firstOrNull()
            if (statusCode in 300..399 && !location.isNullOrBlank()) {
                if (!PrivateIpGuard.isAllowedRedirectLocation(location, safeHost)) {
                    throw SecurityException("تم رفض إعادة توجيه HTTP نحو عنوان خارج الشبكة المحلية الخاصة.")
                }
            }

            val transferEncoding = responseHeaders.entries
                .firstOrNull { it.key.equals("Transfer-Encoding", ignoreCase = true) }
                ?.value?.joinToString(",")
                .orEmpty()
            val contentLength = responseHeaders.entries
                .firstOrNull { it.key.equals("Content-Length", ignoreCase = true) }
                ?.value?.firstOrNull()?.toIntOrNull()

            val rawBody = when {
                transferEncoding.contains("chunked", ignoreCase = true) -> readChunkedBody(input)
                contentLength != null && contentLength >= 0 -> readFixedLengthBody(input, contentLength)
                else -> readUntilEofBody(input)
            }

            LanHttpResponse(
                statusCode = statusCode,
                headers = responseHeaders,
                body = String(rawBody, StandardCharsets.UTF_8)
            )
        }
    }

    private fun sanitizeHttpPath(rawPath: String): String {
        val cleaned = rawPath.trim().replace("\r", "").replace("\n", "")
        if (cleaned.isEmpty()) return "/"
        return if (cleaned.startsWith("/")) cleaned else "/$cleaned"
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
            if (out.size() < MAX_HEADER_LINE_BYTES) {
                out.write(b)
            }
        }
    }

    private fun readFixedLengthBody(input: InputStream, contentLength: Int): ByteArray {
        val capped = contentLength.coerceAtMost(MAX_RESPONSE_BYTES)
        val out = ByteArrayOutputStream(capped.coerceAtMost(65_536))
        val buffer = ByteArray(8192)
        var remaining = capped
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read <= 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    private fun readUntilEofBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream(4096)
        val buffer = ByteArray(8192)
        var total = 0
        while (total < MAX_RESPONSE_BYTES) {
            val toRead = minOf(buffer.size, MAX_RESPONSE_BYTES - total)
            val read = input.read(buffer, 0, toRead)
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private fun readChunkedBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream(4096)
        var total = 0
        val buffer = ByteArray(8192)
        while (total < MAX_RESPONSE_BYTES) {
            val sizeLine = readAsciiLine(input) ?: break
            val hex = sizeLine.substringBefore(';').trim()
            if (hex.isEmpty()) continue
            val chunkSize = hex.toIntOrNull(16) ?: break
            if (chunkSize <= 0) break

            var remaining = chunkSize
            while (remaining > 0) {
                val toRead = minOf(buffer.size, remaining)
                val read = input.read(buffer, 0, toRead)
                if (read <= 0) break
                val allowed = minOf(read, MAX_RESPONSE_BYTES - total)
                if (allowed > 0) {
                    out.write(buffer, 0, allowed)
                    total += allowed
                }
                remaining -= read
            }
            // Consume trailing CRLF after chunk payload
            readAsciiLine(input)
        }
        return out.toByteArray()
    }
}
