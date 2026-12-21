package com.example.data.network.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.annotation.Keep
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.wifi.remote.PrivateIpGuard
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

@Keep
enum class NetworkTransportKind {
    CELLULAR_ONLY,
    WIFI_OR_LAN,
    VPN_OR_OTHER,
    OFFLINE,
    UNKNOWN
}

@Keep
enum class ResolvedRouteKind {
    DIRECT_LAN,
    CLOUD_RELAY
}

@Keep
data class ResolvedRouterRoute(
    val kind: ResolvedRouteKind,
    val host: String,
    val port: Int,
    val cloudTarget: CloudTunnelTarget? = null,
    val reasonArabic: String = ""
)

fun interface NetworkTransportDetector {
    fun detectCurrentTransport(): Pair<NetworkTransportKind, String>
}

fun interface LanReachabilityProber {
    fun isReachable(host: String, port: Int, timeoutMs: Int): Boolean
}

/**
 * Inspects Android [ConnectivityManager] to determine whether the phone is currently on
 * cellular-only data (where local LAN IPs are unreachable) or Wi-Fi/Ethernet.
 * Also registers a single lifecycle-safe [ConnectivityManager.NetworkCallback] that invalidates
 * cached routes and closes stale tunnels when the active network changes.
 */
class AndroidNetworkTransportDetector(context: Context) : NetworkTransportDetector {

    private val appContext: Context = context.applicationContext ?: context
    private val callbackRegistered = AtomicBoolean(false)

    @Volatile
    private var lastObservedTransport: NetworkTransportKind = NetworkTransportKind.UNKNOWN

    fun ensureNetworkCallbackRegistered(onTransportChanged: () -> Unit) {
        if (!callbackRegistered.compareAndSet(false, true)) return
        runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    handleNetworkChange(cm, onTransportChanged)
                }

                override fun onLost(network: Network) {
                    onTransportChanged()
                    ActiveTunnelRegistry.closeAllActiveTunnels("network_lost")
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    handleNetworkChange(cm, onTransportChanged)
                }
            })
        }
    }

    private fun handleNetworkChange(cm: ConnectivityManager, onTransportChanged: () -> Unit) {
        val (kind, _) = classify(cm)
        val previous = lastObservedTransport
        lastObservedTransport = kind
        if (previous != NetworkTransportKind.UNKNOWN && previous != kind) {
            onTransportChanged()
            ActiveTunnelRegistry.closeAllActiveTunnels("network_switched")
        }
    }

    override fun detectCurrentTransport(): Pair<NetworkTransportKind, String> {
        val cm = runCatching {
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        }.getOrNull() ?: return NetworkTransportKind.UNKNOWN to "no_cm"
        return classify(cm)
    }

    private fun classify(cm: ConnectivityManager): Pair<NetworkTransportKind, String> {
        val activeNetwork = runCatching { cm.activeNetwork }.getOrNull()
            ?: return NetworkTransportKind.OFFLINE to "offline"
        val caps = runCatching { cm.getNetworkCapabilities(activeNetwork) }.getOrNull()
            ?: return NetworkTransportKind.UNKNOWN to "net_${activeNetwork}_no_caps"

        val hasWifiOrEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val hasVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val hasCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)

        val kind = when {
            hasWifiOrEth -> NetworkTransportKind.WIFI_OR_LAN
            hasVpn -> NetworkTransportKind.VPN_OR_OTHER
            hasCellular -> NetworkTransportKind.CELLULAR_ONLY
            else -> NetworkTransportKind.UNKNOWN
        }
        return kind to "${activeNetwork}_${kind.name}"
    }
}

object TcpLanReachabilityProber : LanReachabilityProber {
    override fun isReachable(host: String, port: Int, timeoutMs: Int): Boolean {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty() || port !in 1..65535) return false
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(cleanHost, port), timeoutMs.coerceAtLeast(250))
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Intelligent route selector for MikroTik routers and behind-router LAN devices:
 * - Instant Cellular Fast-Path: skips LAN TCP probes completely (0 ms) on 4G/5G-only networks
 *   when cloud relay is configured.
 * - Explicit CLOUD profile Fast-Path: skips LAN probes when [RouterConnectionType.CLOUD] is active.
 * - Wi-Fi / LAN Auto-Failover: probes LAN with a bounded 1.2s timeout, caches the result per
 *   `(profileId, targetPort, networkKey)` for [cacheTtlMs], and seamlessly fails over to Cloud Relay
 *   when outside the local network.
 */
class SmartAutoRouteResolver(
    private val transportDetector: NetworkTransportDetector,
    private val lanProber: LanReachabilityProber = TcpLanReachabilityProber,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS
) {

    private data class CacheKey(
        val profileId: String,
        val port: Int,
        val networkKey: String
    )

    private data class CacheEntry(
        val route: ResolvedRouterRoute,
        val cachedAtMs: Long
    )

    private val routeCache = ConcurrentHashMap<CacheKey, CacheEntry>()

    fun clearCache() {
        routeCache.clear()
    }

    fun isCellularOnly(): Boolean {
        return transportDetector.detectCurrentTransport().first == NetworkTransportKind.CELLULAR_ONLY
    }

    fun isCachedCloudRoute(
        profile: RouterConnectionProfile,
        targetPortOverride: Int? = null
    ): Boolean {
        val port = (targetPortOverride ?: profile.apiPort).takeIf { it in 1..65535 } ?: 8728
        val (_, netKey) = transportDetector.detectCurrentTransport()
        val entry = routeCache[CacheKey(profile.id, port, netKey)] ?: return false
        val age = clockMs() - entry.cachedAtMs
        return age in 0..cacheTtlMs && entry.route.kind == ResolvedRouteKind.CLOUD_RELAY
    }

    fun resolveForRouter(
        profile: RouterConnectionProfile,
        targetPortOverride: Int? = null,
        connectMode: com.example.data.network.RouterConnectMode = com.example.data.network.RouterConnectMode.AUTO
    ): ResolvedRouterRoute {
        val port = (targetPortOverride ?: profile.apiPort).takeIf { it in 1..65535 } ?: 8728
        val lanHost = profile.effectiveLanHost

        // 0. Manual explicit path overrides (bypass cache so user choice always takes effect immediately)
        when (connectMode) {
            com.example.data.network.RouterConnectMode.LOCAL_ONLY -> {
                val targetHost = lanHost.ifBlank { profile.host.trim() }
                return ResolvedRouterRoute(
                    kind = ResolvedRouteKind.DIRECT_LAN,
                    host = targetHost,
                    port = port,
                    cloudTarget = null,
                    reasonArabic = "اتصال يدوي مباشر عبر الشبكة المحلية (LAN)"
                )
            }
            com.example.data.network.RouterConnectMode.CLOUD_ONLY -> {
                return buildCloudRoute(
                    profile = profile,
                    targetHost = CloudTunnelTarget.ROUTER_SELF_HOST,
                    targetPort = port,
                    tlsUnwrapLan = false,
                    reasonArabic = "اتصال يدوي عبر كلاود SamMikrotik"
                )
            }
            com.example.data.network.RouterConnectMode.AUTO,
            com.example.data.network.RouterConnectMode.AUTO_PREFER_LAN -> Unit
        }

        // 1. Explicit CLOUD connection mode skips LAN probing in standard AUTO mode,
        //    whereas AUTO_PREFER_LAN probes LAN first on dual routers before falling back to Cloud Relay.
        val skipLanForExplicitCloud = connectMode == com.example.data.network.RouterConnectMode.AUTO &&
            profile.connectionType == RouterConnectionType.CLOUD &&
            profile.hasCloudRelayConfig
        if (skipLanForExplicitCloud) {
            return buildCloudRoute(
                profile = profile,
                targetHost = CloudTunnelTarget.ROUTER_SELF_HOST,
                targetPort = port,
                tlsUnwrapLan = false,
                reasonArabic = "وضع كلاود SamMikrotik مفعّل"
            )
        }

        val (transport, netKey) = transportDetector.detectCurrentTransport()

        // 2. Cellular Fast-Path: zero wasted LAN timeout when phone is strictly on 4G/5G
        if (transport == NetworkTransportKind.CELLULAR_ONLY && profile.hasCloudRelayConfig) {
            return buildCloudRoute(
                profile = profile,
                targetHost = CloudTunnelTarget.ROUTER_SELF_HOST,
                targetPort = port,
                tlsUnwrapLan = false,
                reasonArabic = "تخطي المسار المحلي تلقائياً على بيانات الجوال"
            )
        }

        val key = CacheKey(profile.id, port, netKey)
        val now = clockMs()
        val cached = routeCache[key]
        if (cached != null && (now - cached.cachedAtMs) in 0..cacheTtlMs) {
            return cached.route
        }

        // 3. Wi-Fi / Ethernet / Unknown: probe LAN first with bounded 1.2s timeout
        if (lanHost.isNotBlank()) {
            val lanReachable = lanProber.isReachable(lanHost, port, LAN_PROBE_TIMEOUT_MS)
            if (lanReachable) {
                val direct = ResolvedRouterRoute(
                    kind = ResolvedRouteKind.DIRECT_LAN,
                    host = lanHost,
                    port = port,
                    cloudTarget = null,
                    reasonArabic = "اتصال مباشر عبر الشبكة المحلية"
                )
                routeCache[key] = CacheEntry(direct, now)
                return direct
            }
            if (profile.hasCloudRelayConfig) {
                val cloud = buildCloudRoute(
                    profile = profile,
                    targetHost = CloudTunnelTarget.ROUTER_SELF_HOST,
                    targetPort = port,
                    tlsUnwrapLan = false,
                    reasonArabic = "تحويل تلقائي إلى النفق السحابي بعد تعذر الشبكة المحلية"
                )
                routeCache[key] = CacheEntry(cloud, now)
                return cloud
            }
        }

        // 4. Cloud configured with blank LAN host
        if (profile.hasCloudRelayConfig) {
            val cloud = buildCloudRoute(
                profile = profile,
                targetHost = CloudTunnelTarget.ROUTER_SELF_HOST,
                targetPort = port,
                tlsUnwrapLan = false,
                reasonArabic = "الاتصال عبر النفق السحابي"
            )
            routeCache[key] = CacheEntry(cloud, now)
            return cloud
        }

        // 5. Legacy fallback
        return ResolvedRouterRoute(
            kind = ResolvedRouteKind.DIRECT_LAN,
            host = profile.host.trim(),
            port = port,
            cloudTarget = null,
            reasonArabic = "مسار مباشر افتراضي"
        )
    }

    fun resolveForLanDevice(
        mainRouterProfile: RouterConnectionProfile?,
        deviceIp: String,
        devicePort: Int,
        tlsUnwrapLan: Boolean = false
    ): ResolvedRouterRoute {
        val safeIp = PrivateIpGuard.requirePrivateIpv4(deviceIp)
        val safePort = PrivateIpGuard.requireValidPort(devicePort, 80)

        if (mainRouterProfile?.hasCloudRelayConfig == true) {
            val routerRoute = resolveForRouter(mainRouterProfile)
            if (routerRoute.kind == ResolvedRouteKind.CLOUD_RELAY) {
                return buildCloudRoute(
                    profile = mainRouterProfile,
                    targetHost = safeIp,
                    targetPort = safePort,
                    tlsUnwrapLan = tlsUnwrapLan,
                    reasonArabic = "تمرير عبر نفق الراوتر إلى الجهاز ($safeIp:$safePort)"
                )
            }
        }

        return ResolvedRouterRoute(
            kind = ResolvedRouteKind.DIRECT_LAN,
            host = safeIp,
            port = safePort,
            cloudTarget = null,
            reasonArabic = "اتصال مباشر بالجهاز في الشبكة المحلية"
        )
    }

    fun shouldUseCloudTunnel(mainRouterProfile: RouterConnectionProfile?): Boolean {
        if (mainRouterProfile == null || !mainRouterProfile.hasCloudRelayConfig) return false
        return resolveForRouter(mainRouterProfile).kind == ResolvedRouteKind.CLOUD_RELAY
    }

    private fun buildCloudRoute(
        profile: RouterConnectionProfile,
        targetHost: String,
        targetPort: Int,
        tlsUnwrapLan: Boolean,
        reasonArabic: String
    ): ResolvedRouterRoute {
        val applyRouterSslPin = targetHost.equals(CloudTunnelTarget.ROUTER_SELF_HOST, ignoreCase = true) &&
            targetPort == API_SSL_PORT
        return ResolvedRouterRoute(
            kind = ResolvedRouteKind.CLOUD_RELAY,
            host = profile.host.trim(),
            port = targetPort,
            cloudTarget = CloudTunnelTarget(
                routerId = profile.cloudRouterId.trim(),
                relayEndpoint = profile.cloudRelayEndpoint.trim(),
                targetHost = targetHost,
                targetPort = targetPort,
                tlsUnwrapLan = tlsUnwrapLan,
                routerTlsCertSha256 = if (applyRouterSslPin) profile.routerTlsCertSha256.trim() else "",
                supportPass = profile.cloudSupportPass.trim()
            ),
            reasonArabic = reasonArabic
        )
    }

    companion object {
        const val API_SSL_PORT = 8729
        const val LAN_PROBE_TIMEOUT_MS = 1_200
        const val DEFAULT_CACHE_TTL_MS = 60_000L

        @Volatile
        private var defaultInstance: SmartAutoRouteResolver? = null

        fun default(context: Context): SmartAutoRouteResolver {
            val existing = defaultInstance
            if (existing != null) return existing
            return synchronized(this) {
                defaultInstance ?: run {
                    val detector = AndroidNetworkTransportDetector(context)
                    val resolver = SmartAutoRouteResolver(transportDetector = detector)
                    detector.ensureNetworkCallbackRegistered { resolver.clearCache() }
                    resolver.also { defaultInstance = it }
                }
            }
        }

        fun clearDefaultCache() {
            defaultInstance?.clearCache()
        }
    }
}
