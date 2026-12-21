package com.example.data.network.remote

import android.content.Context
import com.example.SamMikrotikApp
import com.example.data.network.MikrotikApiClient
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.wifi.remote.LanHttpTransport
import com.example.data.wifi.remote.PrivateIpGuard
import com.example.data.wifi.remote.PrivateLanHttpClient
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Unified factory constructing [MikrotikApiClient] and [LanHttpTransport] instances
 * with lazy, Dispatchers.IO-safe Smart Auto-Route switching (`DIRECT_LAN` vs `CLOUD_RELAY`).
 *
 * Guarantees zero network I/O on the caller's thread when building clients.
 */
object MikrotikClientFactory {

    private const val API_SSL_PORT = 8729

    private val activeSessionConnectModeByRouterId =
        java.util.concurrent.ConcurrentHashMap<String, com.example.data.network.RouterConnectMode>()

    fun setActiveSessionConnectMode(
        routerId: String,
        mode: com.example.data.network.RouterConnectMode
    ) {
        val cleanId = routerId.trim()
        if (cleanId.isEmpty()) return
        if (mode == com.example.data.network.RouterConnectMode.AUTO) {
            activeSessionConnectModeByRouterId.remove(cleanId)
        } else {
            activeSessionConnectModeByRouterId[cleanId] = mode
        }
    }

    fun getActiveSessionConnectMode(routerId: String): com.example.data.network.RouterConnectMode? {
        val cleanId = routerId.trim()
        if (cleanId.isEmpty()) return null
        return activeSessionConnectModeByRouterId[cleanId]
    }

    fun clearActiveSessionConnectModes(exceptRouterId: String? = null) {
        val keep = exceptRouterId?.trim()?.takeIf { it.isNotEmpty() }
        if (keep == null) {
            activeSessionConnectModeByRouterId.clear()
        } else {
            activeSessionConnectModeByRouterId.keys.removeAll { it != keep }
        }
    }

    private fun safeAppContext(explicit: Context?): Context? {
        if (explicit != null) return explicit.applicationContext ?: explicit
        return runCatching { SamMikrotikApp.instance }.getOrNull()
    }

    private fun defaultResolver(context: Context?): SmartAutoRouteResolver {
        val appCtx = safeAppContext(context)
        return if (appCtx != null) {
            SmartAutoRouteResolver.default(appCtx)
        } else {
            SmartAutoRouteResolver(
                transportDetector = { NetworkTransportKind.UNKNOWN to "headless" }
            )
        }
    }

    private fun defaultAuthProvider(context: Context?): CloudTunnelAuthProvider {
        val appCtx = safeAppContext(context)
        return FirebaseCloudTunnelAuthProvider { appCtx }
    }

    fun openDirectSocket(
        host: String,
        port: Int,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): Socket {
        if (port == API_SSL_PORT) {
            val sslSocket = SSLSocketFactory.getDefault().createSocket() as SSLSocket
            try {
                sslSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)
                sslSocket.soTimeout = readTimeoutMs
                sslSocket.startHandshake()
                return sslSocket
            } catch (e: Exception) {
                runCatching { sslSocket.close() }
                throw e
            }
        }
        return Socket().apply {
            connect(InetSocketAddress(host, port), connectTimeoutMs)
            soTimeout = readTimeoutMs
        }
    }

    fun createForProfile(
        profile: RouterConnectionProfile,
        context: Context? = null,
        resolverOverride: SmartAutoRouteResolver? = null,
        authProviderOverride: CloudTunnelAuthProvider? = null,
        connectMode: com.example.data.network.RouterConnectMode = com.example.data.network.RouterConnectMode.AUTO
    ): MikrotikApiClient {
        val cleanHost = profile.host.trim()
        val apiPort = profile.apiPort.takeIf { it in 1..65535 } ?: 8728
        val httpPort = profile.webPort.takeIf { it in 1..65535 } ?: 80
        val username = profile.username.ifBlank { "admin" }

        val effectiveConnectMode = if (connectMode == com.example.data.network.RouterConnectMode.AUTO) {
            getActiveSessionConnectMode(profile.id) ?: com.example.data.network.RouterConnectMode.AUTO
        } else {
            connectMode
        }

        if (effectiveConnectMode == com.example.data.network.RouterConnectMode.LOCAL_ONLY) {
            val directLanHost = profile.effectiveLanHost.ifBlank { cleanHost }
            return MikrotikApiClient(
                host = directLanHost,
                apiPort = apiPort,
                httpPort = httpPort,
                username = username,
                password = profile.password,
                isCloudTunneled = false
            )
        }

        if (!profile.hasCloudRelayConfig) {
            if (effectiveConnectMode == com.example.data.network.RouterConnectMode.CLOUD_ONLY) {
                return MikrotikApiClient(
                    host = cleanHost,
                    apiPort = apiPort,
                    httpPort = httpPort,
                    username = username,
                    password = profile.password,
                    isCloudTunneled = true,
                    customSocketOpener = { _, _ ->
                        throw IllegalStateException("هذا الراوتر غير مرتبط ببوابة كلاود SamMikrotik.")
                    }
                )
            }
            return MikrotikApiClient(
                host = cleanHost,
                apiPort = apiPort,
                httpPort = httpPort,
                username = username,
                password = profile.password
            )
        }

        val appCtx = safeAppContext(context)
        val resolver = resolverOverride ?: defaultResolver(appCtx)
        val authProvider = authProviderOverride ?: defaultAuthProvider(appCtx)
        val explicitCloudOnly = effectiveConnectMode == com.example.data.network.RouterConnectMode.CLOUD_ONLY ||
            (effectiveConnectMode == com.example.data.network.RouterConnectMode.AUTO && profile.connectionType == RouterConnectionType.CLOUD) ||
            profile.linkMode == com.example.data.network.RouterLinkMode.CLOUD_ONLY
        val cloudRouteAttempted = java.util.concurrent.atomic.AtomicBoolean(explicitCloudOnly)

        return MikrotikApiClient(
            host = cleanHost.ifBlank { profile.cloudRouterId.trim() },
            apiPort = apiPort,
            httpPort = httpPort,
            username = username,
            password = profile.password,
            isCloudTunneled = explicitCloudOnly,
            cloudRouteAttemptedFlag = cloudRouteAttempted,
            customSocketOpener = { connectMs, readMs ->
                val route = resolver.resolveForRouter(
                    profile = profile,
                    targetPortOverride = apiPort,
                    connectMode = effectiveConnectMode
                )
                if (route.kind == ResolvedRouteKind.CLOUD_RELAY && route.cloudTarget != null) {
                    // Block local HTTP Basic Auth REST fallback if Cloud Relay fails (public Wi-Fi protection).
                    cloudRouteAttempted.set(true)
                    WebSocketTunnelSocket(
                        target = route.cloudTarget,
                        authProvider = authProvider,
                        connectTimeoutMs = connectMs,
                        initialReadTimeoutMs = readMs
                    ).connectBlocking()
                } else {
                    cloudRouteAttempted.set(false)
                    openDirectSocket(
                        host = route.host,
                        port = route.port,
                        connectTimeoutMs = connectMs,
                        readTimeoutMs = readMs
                    )
                }
            }
        )
    }

    fun createForLanDevice(
        deviceIp: String,
        apiPort: Int = 8728,
        httpPort: Int = 80,
        username: String = "admin",
        password: String = "",
        mainRouterProfile: RouterConnectionProfile?,
        context: Context? = null,
        resolverOverride: SmartAutoRouteResolver? = null,
        authProviderOverride: CloudTunnelAuthProvider? = null
    ): MikrotikApiClient {
        val safeIp = PrivateIpGuard.requirePrivateIpv4(deviceIp)
        val safeApiPort = PrivateIpGuard.requireValidPort(apiPort, 8728)
        val safeHttpPort = PrivateIpGuard.requireValidPort(httpPort, 80)

        if (mainRouterProfile == null || !mainRouterProfile.hasCloudRelayConfig) {
            return MikrotikApiClient(
                host = safeIp,
                apiPort = safeApiPort,
                httpPort = safeHttpPort,
                username = username,
                password = password
            )
        }

        val appCtx = safeAppContext(context)
        val resolver = resolverOverride ?: defaultResolver(appCtx)
        val authProvider = authProviderOverride ?: defaultAuthProvider(appCtx)

        return MikrotikApiClient(
            host = safeIp,
            apiPort = safeApiPort,
            httpPort = safeHttpPort,
            username = username,
            password = password,
            isCloudTunneled = mainRouterProfile.connectionType == RouterConnectionType.CLOUD,
            customSocketOpener = { connectMs, readMs ->
                val route = resolver.resolveForLanDevice(
                    mainRouterProfile = mainRouterProfile,
                    deviceIp = safeIp,
                    devicePort = safeApiPort,
                    tlsUnwrapLan = safeApiPort == API_SSL_PORT
                )
                if (route.kind == ResolvedRouteKind.CLOUD_RELAY && route.cloudTarget != null) {
                    WebSocketTunnelSocket(
                        target = route.cloudTarget,
                        authProvider = authProvider,
                        connectTimeoutMs = connectMs,
                        initialReadTimeoutMs = readMs
                    ).connectBlocking()
                } else {
                    openDirectSocket(
                        host = safeIp,
                        port = safeApiPort,
                        connectTimeoutMs = connectMs,
                        readTimeoutMs = readMs
                    )
                }
            }
        )
    }

    fun resolveLanHttpTransport(
        mainRouterProfile: RouterConnectionProfile?,
        context: Context? = null,
        resolverOverride: SmartAutoRouteResolver? = null,
        authProviderOverride: CloudTunnelAuthProvider? = null
    ): LanHttpTransport {
        if (mainRouterProfile == null || !mainRouterProfile.hasCloudRelayConfig) {
            return PrivateLanHttpClient
        }
        val appCtx = safeAppContext(context)
        val resolver = resolverOverride ?: defaultResolver(appCtx)
        val authProvider = authProviderOverride ?: defaultAuthProvider(appCtx)
        return SmartLanHttpTransport(
            mainRouterProfile = mainRouterProfile,
            resolver = resolver,
            authProvider = authProvider
        )
    }
}
