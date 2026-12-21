package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.PersistableBundle
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.annotation.Keep
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.network.RouterProfilesRepository
import com.example.data.network.remote.CloudTunnelTarget
import com.example.data.network.remote.FirebaseCloudTunnelAuthProvider
import com.example.data.network.remote.LocalLoopbackDeviceProxy
import com.example.data.network.remote.LocalLoopbackProxyRegistry
import com.example.data.network.remote.ResolvedRouteKind
import com.example.data.network.remote.SmartAutoRouteResolver
import com.example.data.network.remote.WebSocketTunnelSocket
import com.example.data.wifi.remote.PrivateIpGuard
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.UUID

@Keep
data class RemoteWebSessionRequest(
    val sessionId: String = UUID.randomUUID().toString(),
    val deviceName: String,
    val targetIp: String,
    val targetPort: Int,
    val useHttpsOnLan: Boolean,
    val username: String = "",
    val password: String = "",
    val mainRouterProfile: RouterConnectionProfile
)

/**
 * Unified launcher for opening LAN devices (OpenWrt LuCI, Ubiquiti airOS, MikroTik WebFig)
 * in the browser:
 * - On direct LAN: opens the device URL via system browser (`Intent.ACTION_VIEW`).
 * - When outside LAN / on Cellular / Cloud mode: opens [RemoteDeviceWebScreen] backed by
 *   an ephemeral `127.0.0.1` loopback proxy over the Cloud Relay WebSocket tunnel.
 */
object RemoteDeviceBrowserLauncher {

    private val launcherScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _activeRequest = MutableStateFlow<RemoteWebSessionRequest?>(null)
    val activeRequest: StateFlow<RemoteWebSessionRequest?> = _activeRequest.asStateFlow()

    fun openDevice(
        context: Context,
        deviceName: String,
        ipAddress: String,
        webPort: Int = 80,
        username: String = "",
        password: String = "",
        mainRouterProfile: RouterConnectionProfile? = null,
        forceCloudWeb: Boolean = false,
        useHttps: Boolean = (webPort == 443)
    ) {
        val cleanIp = ipAddress.trim()
        val safePort = PrivateIpGuard.requireValidPort(webPort, 80)
        val scheme = if (useHttps) "https" else "http"
        val portSuffix = if ((!useHttps && safePort != 80) || (useHttps && safePort != 443)) ":$safePort" else ""
        val fallbackUrl = "$scheme://$cleanIp$portSuffix"

        val appCtx = context.applicationContext ?: context
        val profile = mainRouterProfile ?: runCatching {
            RouterProfilesRepository.getInstance(appCtx).resolveActiveProfile()
        }.getOrNull()

        val canUseCloud = profile != null &&
            profile.hasCloudRelayConfig &&
            PrivateIpGuard.isPrivateRfc1918Ipv4(cleanIp)

        if (!canUseCloud || profile == null) {
            launchSystemBrowser(context, fallbackUrl)
            return
        }

        val resolver = SmartAutoRouteResolver.default(appCtx)
        val immediateCloud = forceCloudWeb ||
            profile.connectionType == RouterConnectionType.CLOUD ||
            resolver.isCellularOnly() ||
            resolver.isCachedCloudRoute(profile)

        if (immediateCloud) {
            _activeRequest.value = RemoteWebSessionRequest(
                deviceName = deviceName.ifBlank { cleanIp },
                targetIp = cleanIp,
                targetPort = safePort,
                useHttpsOnLan = useHttps,
                username = username.trim(),
                password = password,
                mainRouterProfile = profile
            )
            return
        }

        // On Wi-Fi without a cached decision, probe LAN off the main thread first
        launcherScope.launch {
            val route = withContext(Dispatchers.IO) {
                resolver.resolveForLanDevice(
                    mainRouterProfile = profile,
                    deviceIp = cleanIp,
                    devicePort = safePort,
                    tlsUnwrapLan = useHttps
                )
            }
            if (route.kind == ResolvedRouteKind.CLOUD_RELAY) {
                _activeRequest.value = RemoteWebSessionRequest(
                    deviceName = deviceName.ifBlank { cleanIp },
                    targetIp = cleanIp,
                    targetPort = safePort,
                    useHttpsOnLan = useHttps,
                    username = username.trim(),
                    password = password,
                    mainRouterProfile = profile
                )
            } else {
                launchSystemBrowser(context, fallbackUrl)
            }
        }
    }

    fun openDeviceUrl(
        context: Context,
        rawUrl: String,
        deviceName: String = ""
    ) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return
        val uri = runCatching { URI(trimmed) }.getOrNull()
        val host = uri?.host?.trim().orEmpty()
        if (PrivateIpGuard.isPrivateRfc1918Ipv4(host)) {
            val useHttps = uri?.scheme.equals("https", ignoreCase = true)
            val port = uri?.port?.takeIf { it in 1..65535 } ?: if (useHttps) 443 else 80
            openDevice(
                context = context,
                deviceName = deviceName.ifBlank { host },
                ipAddress = host,
                webPort = port,
                useHttps = useHttps
            )
        } else {
            launchSystemBrowser(context, trimmed)
        }
    }

    fun dismiss() {
        _activeRequest.value = null
        LocalLoopbackProxyRegistry.closeAll()
    }

    private fun launchSystemBrowser(context: Context, url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, "تعذر فتح المتصفح للعنوان: $url", Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * Global Compose host mounted once in `MainActivity` to render [RemoteDeviceWebScreen]
 * whenever a remote tunneled device web UI session is requested.
 */
@Composable
fun RemoteDeviceWebHost() {
    val request by RemoteDeviceBrowserLauncher.activeRequest.collectAsState()
    val active = request ?: return

    Dialog(
        onDismissRequest = { RemoteDeviceBrowserLauncher.dismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        RemoteDeviceWebScreen(
            request = active,
            onClose = { RemoteDeviceBrowserLauncher.dismiss() }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun RemoteDeviceWebScreen(
    request: RemoteWebSessionRequest,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }

    var proxyInstance by remember(request.sessionId) { mutableStateOf<LocalLoopbackDeviceProxy?>(null) }
    var launchUrl by remember(request.sessionId) { mutableStateOf<String?>(null) }
    var startupError by remember(request.sessionId) { mutableStateOf<String?>(null) }
    var retryCounter by remember(request.sessionId) { mutableIntStateOf(0) }
    var loadProgress by remember(request.sessionId) { mutableIntStateOf(0) }
    var webViewRef by remember(request.sessionId) { mutableStateOf<WebView?>(null) }
    var canGoBack by remember(request.sessionId) { mutableStateOf(false) }
    var canGoForward by remember(request.sessionId) { mutableStateOf(false) }

    LaunchedEffect(request.sessionId, retryCounter) {
        startupError = null
        launchUrl = null
        val oldProxy = proxyInstance
        proxyInstance = null
        if (oldProxy != null) {
            withContext(Dispatchers.IO) { runCatching { oldProxy.close() } }
        }

        val authProvider = FirebaseCloudTunnelAuthProvider { appContext }
        val result = withContext(Dispatchers.IO) {
            runCatching {
                LocalLoopbackDeviceProxy(
                    targetIp = request.targetIp,
                    targetPort = request.targetPort,
                    useHttpsOnLan = request.useHttpsOnLan
                ) { connectTimeoutMs, readTimeoutMs ->
                    WebSocketTunnelSocket(
                        target = CloudTunnelTarget(
                            routerId = request.mainRouterProfile.cloudRouterId.trim(),
                            relayEndpoint = request.mainRouterProfile.cloudRelayEndpoint.trim(),
                            targetHost = request.targetIp,
                            targetPort = request.targetPort,
                            tlsUnwrapLan = request.useHttpsOnLan,
                            routerTlsCertSha256 = request.mainRouterProfile.routerTlsCertSha256.trim(),
                            supportPass = request.mainRouterProfile.cloudSupportPass.trim()
                        ),
                        authProvider = authProvider,
                        connectTimeoutMs = connectTimeoutMs,
                        initialReadTimeoutMs = readTimeoutMs
                    ).connectBlocking()
                }
            }
        }
        result.fold(
            onSuccess = { proxy ->
                proxyInstance = proxy
                launchUrl = proxy.launchUrl
            },
            onFailure = { err ->
                startupError = err.message ?: "تعذر تشغيل البروكسي المحلي للاتصال بالجهاز عبر النفق."
            }
        )
    }

    DisposableEffect(request.sessionId) {
        onDispose {
            val wv = webViewRef
            webViewRef = null
            if (wv != null) {
                runCatching { wv.stopLoading() }
                runCatching { wv.loadUrl("about:blank") }
                runCatching { wv.clearHistory() }
                runCatching { wv.clearCache(true) }
                runCatching { wv.clearFormData() }
                runCatching { wv.destroy() }
            }
            val proxy = proxyInstance
            proxyInstance = null
            if (proxy != null) {
                runCatching {
                    val cm = CookieManager.getInstance()
                    cm.setCookie(
                        "http://127.0.0.1:${proxy.localPort}",
                        "${LocalLoopbackDeviceProxy.AUTH_COOKIE_NAME}=; Max-Age=0; Path=/"
                    )
                    cm.flush()
                }
                CoroutineScope(Dispatchers.IO).launch {
                    runCatching { proxy.close() }
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CyberDarkCanvas)
            .systemBarsPadding()
            .testTag("remote_device_web_screen")
    ) {
        // Top security & navigation toolbar
        Surface(
            color = CyberDarkSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.testTag("btn_close_remote_web")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "إغلاق",
                                tint = TextPrimaryDark
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = request.deviceName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimaryDark,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = SemanticIncomeGreen,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "نفق كلاود آمن • ${request.targetIp}:${request.targetPort}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MikroTikCyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { webViewRef?.goBack() },
                            enabled = canGoBack
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "رجوع",
                                tint = if (canGoBack) TextPrimaryDark else TextMutedDark,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { webViewRef?.goForward() },
                            enabled = canGoForward
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "تقدم",
                                tint = if (canGoForward) TextPrimaryDark else TextMutedDark,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { webViewRef?.reload() },
                            enabled = launchUrl != null
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "تحديث",
                                tint = MikroTikCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Quick encrypted credential copy bar (never renders plaintext password)
                if (request.username.isNotBlank() || request.password.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (request.username.isNotBlank()) {
                            QuickCopyChip(
                                label = "نسخ المستخدم (${request.username})",
                                onClick = {
                                    copyRemoteCredentialToClipboard(context, "اسم المستخدم", request.username)
                                }
                            )
                        }
                        if (request.password.isNotBlank()) {
                            QuickCopyChip(
                                label = "نسخ كلمة المرور",
                                onClick = {
                                    copyRemoteCredentialToClipboard(context, "كلمة مرور الجهاز", request.password, isSensitive = true)
                                }
                            )
                        }
                    }
                }

                if (loadProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { com.example.ui.components.safeProgressRatio(loadProgress, 100) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = MikroTikCyan,
                        trackColor = CyberDarkCardElevated
                    )
                }
                HorizontalDivider(color = CyberBorder)
            }
        }

        // Main WebView or status body
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(CyberDarkCanvas),
            contentAlignment = Alignment.Center
        ) {
            val activeUrl = launchUrl
            val activeProxy = proxyInstance
            when {
                startupError != null -> {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "تعذر فتح لوحة الجهاز عن بُعد",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = SemanticExpenseRed
                        )
                        Text(
                            text = startupError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondaryDark
                        )
                        Button(
                            onClick = { retryCounter++ },
                            colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan)
                        ) {
                            Text("إعادة المحاولة", color = Color(0xFF03252E), fontWeight = FontWeight.Bold)
                        }
                    }
                }

                activeUrl == null || activeProxy == null -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(color = MikroTikCyan)
                        Text(
                            text = "جاري تجهيز النفق المحلي الآمن نحو ${request.targetIp}...",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondaryDark
                        )
                    }
                }

                else -> {
                    val expectedPort = activeProxy.localPort
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    @Suppress("DEPRECATION")
                                    savePassword = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        req: WebResourceRequest?
                                    ): Boolean {
                                        val targetUri = req?.url ?: return true
                                        val allowed = targetUri.scheme.equals("http", ignoreCase = true) &&
                                            targetUri.host == "127.0.0.1" &&
                                            targetUri.port == expectedPort
                                        return !allowed
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        req: WebResourceRequest?
                                    ): WebResourceResponse? {
                                        val targetUri = req?.url ?: return blockedSubresourceResponse()
                                        val isLoopbackProxy = targetUri.scheme.equals("http", ignoreCase = true) &&
                                            targetUri.host == "127.0.0.1" &&
                                            targetUri.port == expectedPort
                                        val isInlineData = targetUri.scheme.equals("data", ignoreCase = true) ||
                                            targetUri.scheme.equals("blob", ignoreCase = true) ||
                                            targetUri.scheme.equals("about", ignoreCase = true)
                                        return if (isLoopbackProxy || isInlineData) {
                                            super.shouldInterceptRequest(view, req)
                                        } else {
                                            blockedSubresourceResponse()
                                        }
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        canGoBack = view?.canGoBack() == true
                                        canGoForward = view?.canGoForward() == true
                                    }

                                    override fun onReceivedSslError(
                                        view: WebView?,
                                        handler: SslErrorHandler?,
                                        error: SslError?
                                    ) {
                                        // Google Play compliance: NEVER call handler.proceed()
                                        handler?.cancel()
                                    }
                                }
                                webViewRef = this
                                loadUrl(activeUrl)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickCopyChip(
    label: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = CyberDarkCardElevated,
        border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.45f)),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ContentCopy,
                contentDescription = null,
                tint = MikroTikCyan,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimaryDark,
                maxLines = 1
            )
        }
    }
}

private fun copyRemoteCredentialToClipboard(
    context: Context,
    label: String,
    text: String,
    isSensitive: Boolean = false
) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, text)
    if (isSensitive) {
        val sensitiveKey = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ClipDescription.EXTRA_IS_SENSITIVE
        } else {
            "android.content.extra.IS_SENSITIVE"
        }
        clip.description.extras = PersistableBundle().apply {
            putBoolean(sensitiveKey, true)
        }
    }
    cm.setPrimaryClip(clip)
    Toast.makeText(context, "تم نسخ $label", Toast.LENGTH_SHORT).show()
}

private fun blockedSubresourceResponse(): WebResourceResponse {
    return WebResourceResponse(
        "text/plain",
        "utf-8",
        403,
        "Forbidden",
        mapOf("Cache-Control" to "no-store"),
        ByteArrayInputStream(ByteArray(0))
    )
}
