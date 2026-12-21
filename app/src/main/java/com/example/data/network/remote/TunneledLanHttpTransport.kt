package com.example.data.network.remote

import com.example.data.network.RouterConnectionProfile
import com.example.data.wifi.remote.LanHttpRequest
import com.example.data.wifi.remote.LanHttpResponse
import com.example.data.wifi.remote.LanHttpTransport
import com.example.data.wifi.remote.PrivateIpGuard
import com.example.data.wifi.remote.PrivateLanHttpClient
import java.net.Socket

/**
 * Marker interface allowing spectrum adapters to identify whether the HTTP transport
 * actually traversed a Cloud Relay tunnel.
 */
interface TunnelAwareLanHttpTransport : LanHttpTransport {
    val lastRequestUsedCloudTunnel: Boolean
}

/**
 * HTTP/1.1 [LanHttpTransport] routed through a Cloud Relay [WebSocketTunnelSocket]
 * to any RFC1918 LAN device (`targetHost:targetPort`) behind the customer's MikroTik router.
 *
 * Enables remote OpenWrt `/ubus` (including devices without `dropbear` SSH) and
 * Ubiquiti airOS `status.cgi` / `survey.json.cgi` scans over the encrypted cloud tunnel,
 * with `tlsUnwrapLan = request.useHttps` so self-signed airOS 8 HTTPS certs are unwrapped
 * cleanly at the LAN tunnel leg without any `TrustAllCerts` on Android.
 */
class TunneledLanHttpTransport(
    private val socketOpener: (
        targetHost: String,
        targetPort: Int,
        tlsUnwrapLan: Boolean,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ) -> Socket
) : TunnelAwareLanHttpTransport {

    @Volatile
    override var lastRequestUsedCloudTunnel: Boolean = true
        private set

    override fun execute(request: LanHttpRequest): LanHttpResponse {
        val safeHost = PrivateIpGuard.requirePrivateIpv4(request.host)
        val safePort = PrivateIpGuard.requireValidPort(
            request.port,
            if (request.useHttps) 443 else 80
        )
        lastRequestUsedCloudTunnel = true
        val socket = socketOpener(
            safeHost,
            safePort,
            request.useHttps,
            request.connectTimeoutMs,
            request.readTimeoutMs
        )
        return PrivateLanHttpClient.executeOverConnectedSocket(
            request = request,
            socket = socket,
            safeHost = safeHost,
            safePort = safePort
        )
    }

    companion object {
        fun forCloudProfile(
            profile: RouterConnectionProfile,
            authProvider: CloudTunnelAuthProvider
        ): TunneledLanHttpTransport {
            return TunneledLanHttpTransport { targetHost, targetPort, tlsUnwrapLan, connectTimeoutMs, readTimeoutMs ->
                WebSocketTunnelSocket(
                    target = CloudTunnelTarget(
                        routerId = profile.cloudRouterId.trim(),
                        relayEndpoint = profile.cloudRelayEndpoint.trim(),
                        targetHost = targetHost,
                        targetPort = targetPort,
                        tlsUnwrapLan = tlsUnwrapLan,
                        routerTlsCertSha256 = profile.routerTlsCertSha256.trim(),
                        supportPass = profile.cloudSupportPass.trim()
                    ),
                    authProvider = authProvider,
                    connectTimeoutMs = connectTimeoutMs,
                    initialReadTimeoutMs = readTimeoutMs
                ).connectBlocking()
            }
        }
    }
}

/**
 * Smart [LanHttpTransport] that selects [PrivateLanHttpClient] on direct LAN networks
 * and automatically routes through [TunneledLanHttpTransport] when on Cellular or outside LAN.
 */
class SmartLanHttpTransport(
    private val mainRouterProfile: RouterConnectionProfile,
    private val resolver: SmartAutoRouteResolver,
    private val authProvider: CloudTunnelAuthProvider
) : TunnelAwareLanHttpTransport {

    @Volatile
    override var lastRequestUsedCloudTunnel: Boolean = false
        private set

    private val tunneledTransport = TunneledLanHttpTransport.forCloudProfile(
        profile = mainRouterProfile,
        authProvider = authProvider
    )

    override fun execute(request: LanHttpRequest): LanHttpResponse {
        val safeHost = PrivateIpGuard.requirePrivateIpv4(request.host)
        val safePort = PrivateIpGuard.requireValidPort(
            request.port,
            if (request.useHttps) 443 else 80
        )
        val route = resolver.resolveForLanDevice(
            mainRouterProfile = mainRouterProfile,
            deviceIp = safeHost,
            devicePort = safePort,
            tlsUnwrapLan = request.useHttps
        )
        return if (route.kind == ResolvedRouteKind.CLOUD_RELAY) {
            lastRequestUsedCloudTunnel = true
            tunneledTransport.execute(request)
        } else {
            lastRequestUsedCloudTunnel = false
            PrivateLanHttpClient.execute(request)
        }
    }
}
