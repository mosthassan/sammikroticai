package com.example.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DeviceThermostat
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material.icons.rounded.Engineering
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.NetworkRepository
import com.example.ui.components.CardQuotaAndExpiredDetailsCard
import com.example.ui.components.LiveInternetTrafficCard
import com.example.ui.components.MkCardsLiveTelemetryQuadRow
import com.example.ui.components.NetworkConsultationCard
import com.example.ui.components.RemoteAccessSettingsCard
import com.example.ui.components.shouldShowNetworkConsultationCard
import com.example.ui.theme.AiGeminiPurple
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SamAccentCyan
import com.example.ui.theme.SamAccentGreen
import com.example.ui.theme.SamPrimaryBlue
import com.example.ui.theme.SamSecondaryBlue
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.viewmodel.AppViewModel

data class ServiceGridItem(
    val title: String,
    val icon: ImageVector,
    val iconColor: Color,
    val iconBgColor: Color,
    val tag: String,
    val onClick: () -> Unit
)

/**
 * Unified MikroTik & Network Operations Workspace with 3 clean top sub-tabs:
 * 0 -> العمليات والأدوات (Live router telemetry, traffic, hotspot quota, 8 compact MikroTik tools)
 * 1 -> الشبكة والأجهزة (Network devices, subnets/ranges, JSON backup, live monitoring)
 * 2 -> الطيف والحماية (2.4G/5G WiFi Spectrum inspector + MikroTik hardening scripts)
 *
 * Cloud backups (.rsc / Firebase) and subscription cards live cleanly in AppSettingsScreen.
 */
@Composable
fun MikrotikOperationsScreen(
    networkRepository: NetworkRepository,
    viewModel: AppViewModel,
    onNavigateToDeviceMonitor: () -> Unit,
    onNavigateToCardStudio: () -> Unit,
    onNavigateToQuickCardGenerator: () -> Unit = onNavigateToCardStudio,
    onNavigateToWifiSpectrum: () -> Unit = {},
    onNavigateToAiAssistant: () -> Unit,
    onNavigateToCloudSync: () -> Unit = {},
    onNavigateToRouterLogin: () -> Unit = {},
    onNavigateToHotspotUsers: () -> Unit = {},
    onNavigateToUserManagerUsers: () -> Unit = {},
    onNavigateToSmartEngineer: () -> Unit = {},
    onNavigateToTerminal: () -> Unit = {},
    onNavigateToRouterLogs: () -> Unit = {},
    onNavigateToSubscription: () -> Unit = {},
    initialSubTab: Int = 0,
    initialSpectrumDeviceId: String? = null,
    onSubTabChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var activeSubTab by rememberSaveable { mutableIntStateOf(initialSubTab.coerceIn(0, 2)) }
    var selectedSpectrumDeviceId by rememberSaveable { mutableStateOf(initialSpectrumDeviceId) }

    LaunchedEffect(initialSpectrumDeviceId) {
        if (!initialSpectrumDeviceId.isNullOrBlank()) {
            selectedSpectrumDeviceId = initialSpectrumDeviceId
        }
    }

    LaunchedEffect(initialSubTab) {
        val coerced = initialSubTab.coerceIn(0, 2)
        if (coerced != activeSubTab) {
            activeSubTab = coerced
        }
    }

    DisposableEffect(Unit) {
        viewModel.setRouterTrafficMonitoringActive(true)
        onDispose {
            viewModel.setRouterTrafficMonitoringActive(false)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CyberDarkCanvas)
    ) {
        // 3-Segment Top Sub-Tab Bar inside MikroTik Workspace
        Surface(
            color = CyberDarkSurface,
            border = BorderStroke(1.dp, CyberBorder.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MikrotikTopSubTabChip(
                    label = "العمليات",
                    icon = Icons.Default.Router,
                    selected = activeSubTab == 0,
                    onClick = {
                        activeSubTab = 0
                        onSubTabChanged(0)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mikrotik_subtab_operations")
                )
                MikrotikTopSubTabChip(
                    label = "الشبكة والأجهزة",
                    icon = Icons.Default.Lan,
                    selected = activeSubTab == 1,
                    onClick = {
                        activeSubTab = 1
                        onSubTabChanged(1)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mikrotik_subtab_network")
                )
                MikrotikTopSubTabChip(
                    label = "الطيف والحماية",
                    icon = Icons.Default.WifiTethering,
                    selected = activeSubTab == 2,
                    onClick = {
                        activeSubTab = 2
                        onSubTabChanged(2)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mikrotik_subtab_spectrum")
                )
            }
        }

        Crossfade(
            targetState = activeSubTab,
            animationSpec = tween(durationMillis = 200),
            label = "mikrotik_subtab_crossfade",
            modifier = Modifier.weight(1f)
        ) { tab ->
            when (tab) {
                0 -> MikrotikOperationsOverviewContent(
                    networkRepository = networkRepository,
                    viewModel = viewModel,
                    onNavigateToDeviceMonitor = onNavigateToDeviceMonitor,
                    onNavigateToCardStudio = onNavigateToCardStudio,
                    onNavigateToQuickCardGenerator = onNavigateToQuickCardGenerator,
                    onNavigateToAiAssistant = onNavigateToAiAssistant,
                    onNavigateToRouterLogin = onNavigateToRouterLogin,
                    onNavigateToHotspotUsers = onNavigateToHotspotUsers,
                    onNavigateToUserManagerUsers = onNavigateToUserManagerUsers,
                    onNavigateToSmartEngineer = onNavigateToSmartEngineer,
                    onNavigateToTerminal = onNavigateToTerminal,
                    onNavigateToRouterLogs = onNavigateToRouterLogs,
                    onNavigateToSubscription = onNavigateToSubscription
                )
                1 -> MikrotikNetworkAndDevicesTab(
                    networkRepository = networkRepository,
                    viewModel = viewModel,
                    onNavigateToDeviceMonitor = onNavigateToDeviceMonitor,
                    onOpenSpectrumForDevice = { devId ->
                        selectedSpectrumDeviceId = devId
                        activeSubTab = 2
                        onSubTabChanged(2)
                    }
                )
                else -> MikrotikSpectrumAndSecurityTab(
                    networkRepository = networkRepository,
                    onNavigateToSubscription = onNavigateToSubscription,
                    initialDeviceId = selectedSpectrumDeviceId
                )
            }
        }
    }
}

@Composable
private fun MikrotikTopSubTabChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) BrandCyanPrimary.copy(alpha = 0.16f) else CyberDarkCardElevated,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) BrandCyanPrimary.copy(alpha = 0.7f) else CyberBorder
        ),
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) BrandCyanPrimary else TextSecondaryDark,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) BrandCyanPrimary else TextSecondaryDark,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MikrotikOperationsOverviewContent(
    networkRepository: NetworkRepository,
    viewModel: AppViewModel,
    onNavigateToDeviceMonitor: () -> Unit,
    onNavigateToCardStudio: () -> Unit,
    onNavigateToQuickCardGenerator: () -> Unit,
    onNavigateToAiAssistant: () -> Unit,
    onNavigateToRouterLogin: () -> Unit,
    onNavigateToHotspotUsers: () -> Unit,
    onNavigateToUserManagerUsers: () -> Unit,
    onNavigateToSmartEngineer: () -> Unit,
    onNavigateToTerminal: () -> Unit,
    onNavigateToRouterLogs: () -> Unit,
    onNavigateToSubscription: () -> Unit
) {
    val telemetry by networkRepository.telemetry.collectAsState()
    val activeRouter by viewModel.activeRouterProfile.collectAsState()
    val activeRole by viewModel.activeRole.collectAsState()
    val liveInterfaces by viewModel.liveInterfaces.collectAsState()
    val selectedIface by viewModel.selectedInterfaceTraffic.collectAsState()
    val cardQuota by viewModel.cardQuotaTelemetry.collectAsState()
    val isLiveConnected by viewModel.isRouterLiveConnected.collectAsState()
    val subscriptionSettings by viewModel.subscriptionSettings.collectAsState()
    val subscriptionStatus by viewModel.subscriptionStatus.collectAsState()
    val networkConfig by networkRepository.config.collectAsState()
    val networkDevices by networkRepository.devices.collectAsState()

    // Focused 8 MikroTik operational tools in a compact 2-column grid (zero non-MikroTik clutter)
    val services = buildList {
        add(
            ServiceGridItem(
                title = "بوابة الراوترات",
                icon = Icons.Default.VpnKey,
                iconColor = SemanticWarningAmber,
                iconBgColor = SemanticWarningAmber.copy(alpha = 0.14f),
                tag = "service_router_login",
                onClick = onNavigateToRouterLogin
            )
        )
        if (com.example.data.auth.RoleAccessPolicy.canAccessRouterOsTerminal(activeRole)) {
            add(
                ServiceGridItem(
                    title = "تيرمينال RouterOS",
                    icon = Icons.Default.Terminal,
                    iconColor = Color(0xFF34D399),
                    iconBgColor = Color(0xFF34D399).copy(alpha = 0.14f),
                    tag = "service_router_terminal",
                    onClick = onNavigateToTerminal
                )
            )
        }
        if (com.example.data.auth.RoleAccessPolicy.canAccessRouterOsSettings(activeRole)) {
            add(
                ServiceGridItem(
                    title = "سجلات الميكروتك",
                    icon = Icons.Default.ListAlt,
                    iconColor = Color(0xFF60A5FA),
                    iconBgColor = Color(0xFF60A5FA).copy(alpha = 0.14f),
                    tag = "service_router_logs",
                    onClick = onNavigateToRouterLogs
                )
            )
        }
        add(
            ServiceGridItem(
                title = "توليد كروت سريع",
                icon = Icons.Default.Bolt,
                iconColor = MikroTikCyan,
                iconBgColor = MikroTikCyan.copy(alpha = 0.14f),
                tag = "service_card_generator",
                onClick = onNavigateToQuickCardGenerator
            )
        )
        add(
            ServiceGridItem(
                title = "استوديو الكروت",
                icon = Icons.Default.Style,
                iconColor = SamSecondaryBlue,
                iconBgColor = SamSecondaryBlue.copy(alpha = 0.14f),
                tag = "service_card_studio",
                onClick = onNavigateToCardStudio
            )
        )
        add(
            ServiceGridItem(
                title = "مستخدمو الهوتسبوت",
                icon = Icons.Default.People,
                iconColor = Color(0xFF38BDF8),
                iconBgColor = Color(0xFF38BDF8).copy(alpha = 0.14f),
                tag = "service_user_manager",
                onClick = onNavigateToHotspotUsers
            )
        )
        add(
            ServiceGridItem(
                title = "مستخدمو اليوزرمانجر",
                icon = Icons.Default.Security,
                iconColor = SamAccentCyan,
                iconBgColor = SamAccentCyan.copy(alpha = 0.14f),
                tag = "service_router_user_manager",
                onClick = onNavigateToUserManagerUsers
            )
        )
        add(
            ServiceGridItem(
                title = "مراقبة الأجهزة",
                icon = Icons.Default.Router,
                iconColor = MikroTikCyan,
                iconBgColor = MikroTikCyan.copy(alpha = 0.14f),
                tag = "service_device_monitor",
                onClick = onNavigateToDeviceMonitor
            )
        )
        add(
            ServiceGridItem(
                title = "مساعد سام الذكي",
                icon = Icons.Default.AutoAwesome,
                iconColor = AiGeminiPurple,
                iconBgColor = AiGeminiPurple.copy(alpha = 0.14f),
                tag = "service_ai_assistant",
                onClick = onNavigateToAiAssistant
            )
        )
        add(
            ServiceGridItem(
                title = "مهندس سام الذكي",
                icon = Icons.Rounded.Engineering,
                iconColor = StatusOnline,
                iconBgColor = StatusOnline.copy(alpha = 0.14f),
                tag = "service_smart_engineer",
                onClick = onNavigateToSmartEngineer
            )
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Unified Executive Router Telemetry Card
        item {
            val currentRouter = activeRouter
            val routerTitleLabel = currentRouter?.name?.takeIf { it.isNotBlank() }
                ?: currentRouter?.host?.takeIf { it.isNotBlank() }
                ?: currentRouter?.cloudRouterId?.takeIf { it.isNotBlank() }
                ?: "غير مربوط"
            val routerApiPort = currentRouter?.apiPort?.takeIf { it in 1..65535 } ?: 8728
            val isCloudMode = currentRouter?.hasCloudRelayConfig == true &&
                currentRouter.connectionType == com.example.data.network.RouterConnectionType.CLOUD
            val routeSubtitle = when {
                isLiveConnected && isCloudMode ->
                    "متصل سحابياً (API $routerApiPort) • ${telemetry.totalDiscoveredDevices} أجهزة"
                isLiveConnected ->
                    "قراءة حية (API $routerApiPort) • ${telemetry.totalDiscoveredDevices} أجهزة"
                else ->
                    "غير متصل بالراوتر • ${telemetry.totalDiscoveredDevices} أجهزة"
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("banner_active_router_telemetry"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SamPrimaryBlue),
                border = BorderStroke(1.dp, SamAccentCyan.copy(alpha = 0.45f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(SamPrimaryBlue, Color(0xFF0A1F44))
                            )
                        )
                        .padding(12.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(SamSecondaryBlue.copy(alpha = 0.35f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Router,
                                        contentDescription = null,
                                        tint = SamAccentCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = routerTitleLabel,
                                        color = Color.White,
                                        fontFamily = InterFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = routeSubtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isLiveConnected) StatusOnline else SemanticWarningAmber,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(
                                    onClick = { viewModel.refreshRealRouterData() },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "تحديث القياسات من الراوتر",
                                        tint = if (isLiveConnected) SamAccentGreen else SemanticWarningAmber,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MikroTikCyan,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onNavigateToRouterLogin() }
                                        .testTag("btn_switch_router_home")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SwapHoriz,
                                            contentDescription = "تبديل الراوتر",
                                            tint = Color(0xFF03252E),
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "تبديل الراوتر",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF03252E),
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = Color(0xFF0E2654),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, SamSecondaryBlue.copy(alpha = 0.45f)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Schedule, contentDescription = null, tint = SamAccentCyan, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "التشغيل ${telemetry.uptime}",
                                        color = Color(0xFFF1F5F9),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Surface(
                                color = Color(0xFF0E2654),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, SamSecondaryBlue.copy(alpha = 0.45f)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Speed, contentDescription = null, tint = SamAccentCyan, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "الإصدار ${telemetry.routerOsVersion}",
                                        color = Color(0xFFF1F5F9),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = Color(0xFF0E2654),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, SamSecondaryBlue.copy(alpha = 0.45f)),
                                modifier = Modifier.weight(0.45f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Memory, contentDescription = null, tint = SamAccentCyan, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "المعالج ${telemetry.cpuLoadPercent}%",
                                        color = Color(0xFFF1F5F9),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            Surface(
                                color = Color(0xFF0E2654),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, SamSecondaryBlue.copy(alpha = 0.45f)),
                                modifier = Modifier.weight(0.55f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.DeviceThermostat, contentDescription = null, tint = Color(0xFFF87171), modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "الحرارة ${telemetry.temperatureCelsius}°",
                                            color = Color(0xFFF1F5F9),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    if (telemetry.needsCoolingFanAlert) {
                                        Surface(
                                            color = Color(0xFF163D82),
                                            shape = RoundedCornerShape(4.dp),
                                            border = BorderStroke(0.5.dp, SamAccentCyan.copy(alpha = 0.6f))
                                        ) {
                                            Text(
                                                text = "تفعيل التبريد",
                                                color = SamAccentCyan,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = Color(0xFF0E2654),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, SamSecondaryBlue.copy(alpha = 0.45f)),
                                modifier = Modifier.weight(0.45f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.People, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "النشطون ${telemetry.activeUsersCount}",
                                        color = Color(0xFFF1F5F9),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            Surface(
                                color = Color(0xFF0E2654),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, SamSecondaryBlue.copy(alpha = 0.45f)),
                                modifier = Modifier.weight(0.55f)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("الذاكرة", fontSize = 10.sp, color = Color(0xFFCBD5E1))
                                        val safeRamMb = if (telemetry.memoryUsedMb.isFinite() && telemetry.memoryUsedMb >= 0f) {
                                            telemetry.memoryUsedMb
                                        } else {
                                            0f
                                        }
                                        val formattedRam = String.format(java.util.Locale.US, "%.1f MB", safeRamMb)
                                        Text(
                                            text = formattedRam,
                                            fontSize = 10.sp,
                                            color = Color(0xFFF1F5F9),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(3.dp))
                                    LinearProgressIndicator(
                                        progress = { telemetry.memoryUsageRatio },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp)),
                                        color = SamAccentGreen,
                                        trackColor = Color(0xFF1E3A6E)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Compact 2-Column Operational Tools Grid (placed prominently for fast access & low scrolling)
        item {
            Text(
                text = "أدوات الميكروتك السريعة",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.ExtraBold,
                color = TextPrimaryDark
            )
            Spacer(modifier = Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                services.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowItems.forEach { item ->
                            CompactServiceGridTile(
                                item = item,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowItems.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // 2b. Engineering Consultation Card (NETWORK_OWNER only, dynamically enabled)
        if (shouldShowNetworkConsultationCard(activeRole, subscriptionSettings)) {
            item {
                NetworkConsultationCard(
                    networkName = networkConfig.networkName,
                    devicesCount = networkDevices.size,
                    planLabelAr = subscriptionStatus.badgeLabelAr,
                    consultationWhatsAppNumber = subscriptionSettings.consultationWhatsAppNumber
                )
            }
        }

        // 3. Live Internet Speedometer & Traffic Waveform Card
        item {
            LiveInternetTrafficCard(
                interfaceTraffic = selectedIface,
                allInterfaces = liveInterfaces,
                onSelectInterface = { viewModel.selectTrafficInterface(it) },
                isLiveConnected = isLiveConnected,
                onRefreshFromRouter = { viewModel.refreshRealRouterData() }
            )
        }

        // 4. Live Telemetry Quad Row (المتصلين الآن, البرودباند, يوزرات الهوتسبوت, والمانجر)
        item {
            MkCardsLiveTelemetryQuadRow(
                telemetry = cardQuota,
                onHotspotUsersClick = onNavigateToHotspotUsers,
                onUserManagerUsersClick = onNavigateToUserManagerUsers
            )
        }

        // 5. Card Quota Telemetry & Expired Cards Breakdown
        item {
            CardQuotaAndExpiredDetailsCard(
                telemetry = cardQuota
            )
        }

        // 6. Owner Remote Access Pairing Card (Starlink / NAT Cloud Relay)
        if (com.example.data.auth.RoleAccessPolicy.canAccessRouterOsSettings(activeRole)) {
            item {
                RemoteAccessSettingsCard(
                    activeRouter = activeRouter,
                    profilesRepository = viewModel.routerProfilesRepository,
                    onOpenSubscription = onNavigateToSubscription
                )
            }
        }
    }
}

@Composable
private fun CompactServiceGridTile(
    item: ServiceGridItem,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CyberDarkCardElevated,
        border = BorderStroke(1.dp, CyberBorder),
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable { item.onClick() }
            .testTag(item.tag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(item.iconBgColor)
                    .border(BorderStroke(1.dp, item.iconColor.copy(alpha = 0.35f)), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = item.title,
                    tint = item.iconColor,
                    modifier = Modifier.size(19.dp)
                )
            }
            Text(
                text = item.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimaryDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = TextMutedDark,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun OperationStatCard(
    title: String,
    value: String,
    subtitle: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, CyberBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(title, fontSize = 12.sp, color = TextSecondaryDark, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                fontSize = 18.sp,
                color = accentColor,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(subtitle, fontSize = 10.sp, color = TextMutedDark)
        }
    }
}

@Composable
fun ServiceGridCard(
    item: ServiceGridItem,
    modifier: Modifier = Modifier
) {
    CompactServiceGridTile(item = item, modifier = modifier)
}
