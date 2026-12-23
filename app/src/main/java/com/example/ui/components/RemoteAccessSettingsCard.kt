package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterProfilesRepository
import com.example.data.network.remote.CloudProvisioningResult
import com.example.data.network.remote.CloudProvisioningStep
import com.example.data.network.remote.CloudTunnelProtocol
import com.example.data.network.remote.CloudUnpairResult
import com.example.data.network.remote.RemoteAccessProvisioner
import com.example.data.network.remote.SmartAutoRouteResolver
import com.example.domain.subscription.SubscriptionLimits
import com.example.util.LicenseManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.BrandCyanContainer
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import com.example.data.network.remote.CloudHttpStatusException
import com.example.data.network.remote.ManualProvisioningScriptResult
import com.example.util.WhatsAppDispatcher
import kotlinx.coroutines.launch

/**
 * Owner card for one-click cloud remote access pairing ("الوصول عن بُعد (خلف Starlink / NAT)")
 * using WireGuard (RouterOS v7) or SSTP (RouterOS v6) + SamMikrotik Cloud Relay.
 */
@Composable
fun RemoteAccessSettingsCard(
    activeRouter: RouterConnectionProfile?,
    profilesRepository: RouterProfilesRepository,
    onOpenSubscription: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provisioner = remember(context) { RemoteAccessProvisioner.createDefault(context) }
    val resolver = remember(context) { SmartAutoRouteResolver.default(context) }
    val licenseManager = remember(context) { LicenseManager.getInstance(context) }
    val subscriptionStatus by licenseManager.subscriptionStatus.collectAsStateWithLifecycle()
    val hasRemoteAccess = remember(subscriptionStatus, licenseManager.currentUserEmail) {
        licenseManager.hasRemoteRouterAccess()
    }

    var relayEndpointInput by rememberSaveable(activeRouter?.id) {
        mutableStateOf(
            activeRouter?.cloudRelayEndpoint?.ifBlank {
                RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT
            } ?: RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT
        )
    }
    var isProvisioning by remember { mutableStateOf(false) }
    var isVerifying by remember { mutableStateOf(false) }
    var isUnpairing by remember { mutableStateOf(false) }
    var currentStep by remember { mutableStateOf<CloudProvisioningStep?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var upgradePromptMessage by remember { mutableStateOf<String?>(null) }
    var showUnpairConfirmDialog by remember { mutableStateOf(false) }
    var showManualScriptDialog by remember { mutableStateOf(false) }
    var statusRefreshKey by remember { mutableStateOf(0) }

    val isPaired = activeRouter?.hasCloudRelayConfig == true
    val protocolLabel = remember(activeRouter?.cloudTunnelProtocol) {
        activeRouter?.cloudTunnelProtocol?.takeIf { it.isNotBlank() }?.let {
            CloudTunnelProtocol.fromWire(it).labelArabic
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_remote_access_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(
            width = 1.dp,
            color = if (isPaired) StatusOnline.copy(alpha = 0.45f) else CyberBorder
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(if (isPaired) StatusOnlineBg else BrandCyanContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPaired) Icons.Default.CloudDone else Icons.Default.Cloud,
                            contentDescription = null,
                            tint = if (isPaired) StatusOnline else MikroTikCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "الوصول عن بُعد (خلف Starlink / NAT)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimaryDark
                        )
                        Text(
                            text = if (activeRouter != null) {
                                val rLabel = activeRouter.name.ifBlank { activeRouter.host.ifBlank { activeRouter.cloudRouterId } }
                                "الراوتر النشط: $rLabel"
                            } else {
                                "يتيح إدارة الراوتر والأكسسات خارج الشبكة بدون Static IP"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondaryDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val badgeBg = when {
                    isPaired -> StatusOnlineBg
                    !hasRemoteAccess -> BrandCyanContainer
                    else -> StatusWarningBg
                }
                val badgeAccent = when {
                    isPaired -> StatusOnline
                    !hasRemoteAccess -> BrandCyanPrimary
                    else -> SemanticWarningAmber
                }
                val badgeLabel = when {
                    isPaired -> "مفعّل سحابياً"
                    !hasRemoteAccess -> "حصري Pro Max"
                    else -> "غير مفعّل"
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeBg,
                    border = BorderStroke(1.dp, badgeAccent.copy(alpha = 0.5f)),
                    modifier = Modifier.testTag("remote_access_status_badge")
                ) {
                    Text(
                        text = badgeLabel,
                        color = badgeAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (!hasRemoteAccess) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = BrandCyanContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("remote_access_pro_max_notice")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.WorkspacePremium,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = SubscriptionLimits.REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            if (activeRouter == null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CyberDarkSurface,
                    border = BorderStroke(1.dp, CyberBorder)
                ) {
                    Text(
                        text = "اتصل بالراوتر محلياً (عبر Wi-Fi) للربط التلقائي بضغطة واحدة، أو ولّد سكربت يدوي للصقه مباشرة في WinBox إذا كنت بعيداً عن الشبكة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondaryDark,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                OutlinedButton(
                    onClick = {
                        if (!licenseManager.hasRemoteRouterAccess()) {
                            upgradePromptMessage = SubscriptionLimits.REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR
                        } else {
                            showManualScriptDialog = true
                        }
                    },
                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_remote_manual_script_open")
                ) {
                    Icon(
                        imageVector = Icons.Default.Terminal,
                        contentDescription = null,
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "بعيد عن الشبكة؟ توليد سكربت يدوي (WinBox)",
                        color = BrandCyanPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            } else {
                // Relay endpoint input (kept dynamic for multi-VPS failover/custom relay)
                OutlinedTextField(
                    value = relayEndpointInput,
                    onValueChange = { relayEndpointInput = it },
                    enabled = !isProvisioning && !isUnpairing && !isPaired,
                    label = { Text("عنوان خادم بوابة الكلاود (wss://)", color = TextSecondaryDark) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MikroTikCyan,
                        unfocusedBorderColor = CyberBorder,
                        disabledBorderColor = CyberBorder.copy(alpha = 0.5f),
                        focusedTextColor = TextPrimaryDark,
                        unfocusedTextColor = TextPrimaryDark,
                        disabledTextColor = TextSecondaryDark
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_remote_relay_endpoint")
                )

                if (isPaired) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CyberDarkSurface,
                        border = BorderStroke(1.dp, StatusOnline.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = protocolLabel ?: "نفق سحابي آمن",
                                    color = BrandCyanPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = "نطاق النفق: 100.96.x.x",
                                    color = TextMutedDark,
                                    fontSize = 11.sp
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "معرّف الراوتر السحابي:",
                                        fontSize = 11.sp,
                                        color = TextSecondaryDark
                                    )
                                    Text(
                                        text = activeRouter.cloudRouterId,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimaryDark,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("Cloud Router ID", activeRouter.cloudRouterId))
                                        Toast.makeText(context, "تم نسخ المعرّف السحابي", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "نسخ المعرّف",
                                        tint = BrandCyanPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            enabled = !isVerifying && !isUnpairing,
                            onClick = {
                                if (!licenseManager.hasRemoteRouterAccess()) {
                                    upgradePromptMessage = SubscriptionLimits.REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR
                                    return@Button
                                }
                                scope.launch {
                                    isVerifying = true
                                    errorMessage = null
                                    statusMessage = null
                                    val probePort = activeRouter.apiPort.takeIf { it in 1..65535 }
                                        ?: RemoteAccessProvisioner.DEFAULT_CLOUD_API_PORT
                                    val status = provisioner.verifyCloudStatus(
                                        routerId = activeRouter.cloudRouterId,
                                        relayEndpoint = activeRouter.cloudRelayEndpoint,
                                        probePort = probePort
                                    )
                                    isVerifying = false
                                    if (status.isSubscriptionRequired402) {
                                        upgradePromptMessage = status.errorMessage
                                            ?: SubscriptionLimits.REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR
                                    } else if (status.isOnline) {
                                        val latText = status.latencyMs?.let { " (${it}ms)" }.orEmpty()
                                        statusMessage = "✅ الاتصال السحابي بالراوتر نشط وجاهز$latText"
                                        statusRefreshKey++
                                    } else {
                                        errorMessage = status.errorMessage
                                            ?: RemoteAccessProvisioner.formatCloudTunnelErrorArabic(
                                                rawError = null,
                                                targetPort = probePort
                                            )
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MikroTikPrimary,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 46.dp)
                                .testTag("btn_remote_verify")
                        ) {
                            if (isVerifying) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("فحص الاتصال", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }

                        OutlinedButton(
                            enabled = !isVerifying && !isUnpairing,
                            onClick = { showUnpairConfirmDialog = true },
                            border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 46.dp)
                                .testTag("btn_remote_unpair")
                        ) {
                            if (isUnpairing) {
                                CircularProgressIndicator(
                                    color = SemanticExpenseRed,
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("إلغاء الربط", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = SemanticExpenseRed)
                            }
                        }
                    }

                    RemoteAccessEngineerWinboxSection(
                        activeRouter = activeRouter,
                        provisioner = provisioner,
                        hasRemoteAccess = hasRemoteAccess,
                        statusRefreshKey = statusRefreshKey,
                        onRequireUpgrade = {
                            upgradePromptMessage = SubscriptionLimits.REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR
                        },
                        onStatusMessage = { msg ->
                            statusMessage = msg
                            if (msg != null) errorMessage = null
                        },
                        onErrorMessage = { err ->
                            errorMessage = err
                            if (err != null) statusMessage = null
                        }
                    )
                } else {
                    Text(
                        text = "يكتشف المعالج إصدار RouterOS تلقائياً (WireGuard لـ v7 أو SSTP لـ v6) ويفعّل عزل الجدار الناري + فتح الأكسسات عن بُعد بضغطة واحدة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondaryDark
                    )

                    AnimatedVisibility(visible = isProvisioning && currentStep != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = BrandCyanContainer.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = MikroTikCyan,
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = currentStep?.labelArabic.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimaryDark,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Button(
                        enabled = !isProvisioning,
                        onClick = {
                            if (!licenseManager.hasRemoteRouterAccess()) {
                                upgradePromptMessage = SubscriptionLimits.REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR
                                return@Button
                            }
                            scope.launch {
                                isProvisioning = true
                                errorMessage = null
                                statusMessage = null
                                currentStep = CloudProvisioningStep.DETECTING_ROUTER
                                val result = provisioner.provisionOneClick(
                                    profile = activeRouter,
                                    relayEndpoint = relayEndpointInput,
                                    profilesRepository = profilesRepository,
                                    resolver = resolver,
                                    onStep = { step -> currentStep = step }
                                )
                                isProvisioning = false
                                currentStep = null
                                when (result) {
                                    is CloudProvisioningResult.Success -> {
                                        val proto = CloudTunnelProtocol.fromWire(result.pairResponse.protocol).labelArabic
                                        if (result.isCloudOnlineNow) {
                                            statusMessage = "✅ تم التفعيل بنجاح ($proto) — النفق نشط الآن (${result.cloudLatencyMs ?: "--"}ms)"
                                            errorMessage = null
                                        } else {
                                            statusMessage = null
                                            val detail = result.cloudStatusError
                                                ?: RemoteAccessProvisioner.formatCloudTunnelErrorArabic(
                                                    rawError = null,
                                                    targetPort = activeRouter.apiPort.takeIf { it in 1..65535 }
                                                        ?: RemoteAccessProvisioner.DEFAULT_CLOUD_API_PORT
                                                )
                                            errorMessage = "تم حفظ الإعدادات وتطبيق أوامر الراوتر ($proto)، لكن النفق غير مستجيب حتى الآن:\n$detail"
                                        }
                                    }
                                    is CloudProvisioningResult.SubscriptionRequired402 -> {
                                        upgradePromptMessage = result.messageArabic
                                    }
                                    is CloudProvisioningResult.Error -> {
                                        errorMessage = result.messageArabic
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MikroTikPrimary,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("btn_remote_activate_now")
                    ) {
                        Icon(
                            if (hasRemoteAccess) Icons.Default.RocketLaunch else Icons.Default.WorkspacePremium,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (hasRemoteAccess) "تفعيل الآن (ضغطة واحدة)" else "الترقية إلى الباقة الشاملة Pro Max",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }

                    OutlinedButton(
                        enabled = !isProvisioning,
                        onClick = {
                            if (!licenseManager.hasRemoteRouterAccess()) {
                                upgradePromptMessage = SubscriptionLimits.REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR
                            } else {
                                showManualScriptDialog = true
                            }
                        },
                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("btn_remote_manual_script_open")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Terminal,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "بعيد عن الشبكة؟ توليد سكربت يدوي (WinBox)",
                            color = BrandCyanPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            statusMessage?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = StatusOnlineBg,
                    border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        color = StatusOnline,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            errorMessage?.let { err ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = StatusOfflineBg,
                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = err,
                        color = SemanticExpenseRed,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }
    }

    if (showUnpairConfirmDialog && activeRouter != null) {
        AlertDialog(
            onDismissRequest = { showUnpairConfirmDialog = false },
            containerColor = CyberDarkCardElevated,
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.CloudOff, contentDescription = null, tint = SemanticExpenseRed)
                    Text(
                        text = "إلغاء ربط الوصول عن بُعد",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimaryDark
                    )
                }
            },
            text = {
                Text(
                    text = "سيتم حذف الراوتر (${activeRouter.name.ifBlank { activeRouter.host }}) من بوابة كلاود SamMikrotik وتنظيف قواعد النفق على الراوتر عند توفر الاتصال المحلي. هل تريد المتابعة؟",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondaryDark
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showUnpairConfirmDialog = false
                        scope.launch {
                            isUnpairing = true
                            errorMessage = null
                            statusMessage = null
                            val res = provisioner.unpairRouter(
                                profile = activeRouter,
                                profilesRepository = profilesRepository,
                                resolver = resolver
                            )
                            isUnpairing = false
                            when (res) {
                                is CloudUnpairResult.Success -> {
                                    statusMessage = if (res.routerCleaned) {
                                        "تم إلغاء الربط السحابي وتنظيف إعدادات الراوتر بنجاح."
                                    } else {
                                        "تم إلغاء الربط السحابي من البوابة والملف المحلي."
                                    }
                                }
                                is CloudUnpairResult.SubscriptionRequired402 -> {
                                    upgradePromptMessage = res.messageArabic
                                }
                                is CloudUnpairResult.Error -> {
                                    errorMessage = res.messageArabic
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed)
                ) {
                    Text("إلغاء الربط", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showUnpairConfirmDialog = false }) {
                    Text("تراجع", color = TextSecondaryDark)
                }
            }
        )
    }

    upgradePromptMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { upgradePromptMessage = null },
            containerColor = CyberDarkCardElevated,
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.WorkspacePremium, contentDescription = null, tint = SemanticWarningAmber)
                    Text(
                        text = "الباقة الشاملة Pro Max مطلوبة",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimaryDark
                    )
                }
            },
            text = {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondaryDark
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        upgradePromptMessage = null
                        onOpenSubscription()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = BrandCyanPrimary,
                        contentColor = Color(0xFF03252E)
                    )
                ) {
                    Text("ترقية إلى Pro Max", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { upgradePromptMessage = null }) {
                    Text("لاحقاً", color = TextSecondaryDark)
                }
            }
        )
    }

    if (showManualScriptDialog) {
        OwnerManualScriptDialog(
            initialRouterName = activeRouter?.name.orEmpty(),
            relayEndpoint = relayEndpointInput,
            provisioner = provisioner,
            onDismiss = { showManualScriptDialog = false },
            onRequireUpgrade = { msg ->
                showManualScriptDialog = false
                upgradePromptMessage = msg
            }
        )
    }
}

@Composable
private fun OwnerManualScriptDialog(
    initialRouterName: String,
    relayEndpoint: String,
    provisioner: RemoteAccessProvisioner,
    onDismiss: () -> Unit,
    onRequireUpgrade: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var routerName by rememberSaveable { mutableStateOf(initialRouterName) }
    var selectedProtocol by rememberSaveable { mutableStateOf(CloudTunnelProtocol.SSTP) }
    var isGenerating by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ManualProvisioningScriptResult?>(null) }

    AlertDialog(
        onDismissRequest = { if (!isGenerating) onDismiss() },
        containerColor = CyberDarkCardElevated,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Terminal, contentDescription = null, tint = BrandCyanPrimary)
                Text(
                    text = "توليد سكربت يدوي (WinBox)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimaryDark
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "اختر إصدار RouterOS ثم الصق السكربت الناتج دفعة واحدة في New Terminal داخل WinBox.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondaryDark
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedProtocol == CloudTunnelProtocol.SSTP,
                        onClick = { selectedProtocol = CloudTunnelProtocol.SSTP },
                        enabled = !isGenerating,
                        label = { Text("RouterOS v6 (SSTP)", fontSize = 11.sp, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BrandCyanPrimary.copy(alpha = 0.22f),
                            selectedLabelColor = BrandCyanPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("chip_owner_manual_v6")
                    )
                    FilterChip(
                        selected = selectedProtocol == CloudTunnelProtocol.WIREGUARD,
                        onClick = { selectedProtocol = CloudTunnelProtocol.WIREGUARD },
                        enabled = !isGenerating,
                        label = { Text("RouterOS v7 (WG)", fontSize = 11.sp, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BrandCyanPrimary.copy(alpha = 0.22f),
                            selectedLabelColor = BrandCyanPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("chip_owner_manual_v7")
                    )
                }

                OutlinedTextField(
                    value = routerName,
                    onValueChange = { routerName = it },
                    enabled = !isGenerating,
                    label = { Text("اسم الراوتر / الشبكة", color = TextSecondaryDark) },
                    placeholder = { Text("مثال: الراوتر الرئيسي") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MikroTikCyan,
                        unfocusedBorderColor = CyberBorder,
                        focusedTextColor = TextPrimaryDark,
                        unfocusedTextColor = TextPrimaryDark
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_owner_manual_router_name")
                )

                Button(
                    enabled = !isGenerating,
                    onClick = {
                        scope.launch {
                            isGenerating = true
                            errorMsg = null
                            val res = provisioner.generateManualScriptForOwner(
                                relayWsEndpoint = relayEndpoint,
                                routerName = routerName,
                                protocol = selectedProtocol
                            )
                            isGenerating = false
                            res.onSuccess { generated ->
                                result = generated
                            }.onFailure { err ->
                                if (err is CloudHttpStatusException && err.httpCode == 402) {
                                    onRequireUpgrade(err.message ?: SubscriptionLimits.REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR)
                                } else {
                                    errorMsg = err.message ?: "تعذر توليد السكربت حالياً."
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MikroTikPrimary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_owner_manual_generate")
                ) {
                    if (isGenerating) {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("جاري التوليد والتسجيل...", fontWeight = FontWeight.Bold)
                    } else {
                        Icon(Icons.Default.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("توليد السكربت الجاهز", fontWeight = FontWeight.Bold)
                    }
                }

                errorMsg?.let { err ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = StatusOfflineBg,
                        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = err,
                            color = SemanticExpenseRed,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                result?.let { generated ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = CyberDarkSurface,
                        border = BorderStroke(1.dp, StatusOnline.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("card_owner_manual_result")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "معرّف الراوتر (Router ID):",
                                        fontSize = 11.sp,
                                        color = TextSecondaryDark
                                    )
                                    Text(
                                        text = generated.routerId,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = StatusOnline
                                    )
                                    if (generated.tunnelIp.isNotBlank()) {
                                        Text(
                                            text = "IP النفق: ${generated.tunnelIp} • ${generated.protocol.labelArabic}",
                                            fontSize = 11.sp,
                                            color = BrandCyanPrimary
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("Cloud Router ID", generated.routerId))
                                        Toast.makeText(context, "تم نسخ Router ID", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.testTag("btn_copy_manual_router_id")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "نسخ معرّف الراوتر",
                                        tint = BrandCyanPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF0A111A),
                                border = BorderStroke(1.dp, CyberBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = generated.routerOsScript,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = Color(0xFFD6F4FF),
                                    modifier = Modifier
                                        .padding(10.dp)
                                        .testTag("text_manual_routeros_script")
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("SamMikrotik Script", generated.routerOsScript))
                                        Toast.makeText(context, "تم نسخ السكربت — الصقه في WinBox Terminal", Toast.LENGTH_LONG).show()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = BrandCyanPrimary,
                                        contentColor = Color(0xFF03252E)
                                    ),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_copy_manual_script")
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("نسخ السكربت", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }

                                OutlinedButton(
                                    onClick = {
                                        val shareText = buildString {
                                            appendLine("سكربت تفعيل الوصول عن بُعد — SamMikrotik")
                                            appendLine("الراوتر: ${generated.routerName.ifBlank { "MikroTik" }}")
                                            appendLine("النوع: ${generated.protocol.labelArabic}")
                                            appendLine("Router ID: ${generated.routerId}")
                                            if (generated.tunnelIp.isNotBlank()) {
                                                appendLine("Tunnel IP: ${generated.tunnelIp}")
                                            }
                                            appendLine()
                                            appendLine("الصق الأوامر التالية في New Terminal داخل WinBox:")
                                            appendLine(generated.routerOsScript)
                                        }
                                        WhatsAppDispatcher.sendTextMessage(
                                            context = context,
                                            phoneNumber = "",
                                            message = shareText,
                                            pickerTitleAr = "مشاركة سكربت الوصول عن بُعد"
                                        )
                                    },
                                    border = BorderStroke(1.dp, SemanticIncomeGreen),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_share_manual_script_whatsapp")
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, tint = SemanticIncomeGreen, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("واتساب", color = SemanticIncomeGreen, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isGenerating,
                onClick = onDismiss
            ) {
                Text("إغلاق", color = BrandCyanPrimary, fontWeight = FontWeight.Bold)
            }
        }
    )
}
