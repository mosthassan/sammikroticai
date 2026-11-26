package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeviceThermostat
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.rounded.Engineering
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material.icons.filled.WorkspacePremium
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.NetworkRepository
import com.example.ui.components.CardQuotaAndExpiredDetailsCard
import com.example.ui.components.LiveInternetTrafficCard
import com.example.ui.components.MkCardsLiveTelemetryQuadRow
import com.example.ui.theme.AiGeminiPurple
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SamAccentCyan
import com.example.ui.theme.SamAccentGreen
import com.example.ui.theme.SamPrimaryBlue
import com.example.ui.theme.SamSecondaryBlue
import com.example.ui.theme.SemanticIncomeGreen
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
 * Dedicated MikroTik Telecom Operations Hub (Matching MkCards Screenshot 4).
 * Separates MikroTik field engineering and network operations from the accounting ledger.
 */
@Composable
fun MikrotikOperationsScreen(
    networkRepository: NetworkRepository,
    viewModel: AppViewModel,
    onNavigateToDeviceMonitor: () -> Unit,
    onNavigateToCardStudio: () -> Unit,
    onNavigateToQuickCardGenerator: () -> Unit = onNavigateToCardStudio,
    onNavigateToWifiSpectrum: () -> Unit,
    onNavigateToAiAssistant: () -> Unit,
    onNavigateToCloudSync: () -> Unit,
    onNavigateToRouterLogin: () -> Unit = {},
    onNavigateToHotspotUsers: () -> Unit = {},
    onNavigateToSmartEngineer: () -> Unit = {},
    onNavigateToTerminal: () -> Unit = {},
    onNavigateToSubscription: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val telemetry by networkRepository.telemetry.collectAsState()
    val devices by networkRepository.devices.collectAsState()
    val activeRouter by viewModel.activeRouterProfile.collectAsState()
    val activeRole by viewModel.activeRole.collectAsState()
    val liveInterfaces by viewModel.liveInterfaces.collectAsState()
    val selectedIface by viewModel.selectedInterfaceTraffic.collectAsState()
    val cardQuota by viewModel.cardQuotaTelemetry.collectAsState()
    val isLiveConnected by viewModel.isRouterLiveConnected.collectAsState()
    val subscriptionStatus by viewModel.subscriptionStatus.collectAsState()
    val routerCloudBackupMeta by viewModel.routerCloudBackupMeta.collectAsState()
    val isRouterCloudBackupBusy by viewModel.isRouterCloudBackupBusy.collectAsState()
    val routerCloudBackupStatus by viewModel.routerCloudBackupStatus.collectAsState()
    val routerCloudBackupError by viewModel.routerCloudBackupError.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current

    androidx.compose.runtime.LaunchedEffect(activeRouter?.id) {
        viewModel.refreshRouterCloudBackupMeta()
    }

    DisposableEffect(Unit) {
        viewModel.setRouterTrafficMonitoringActive(true)
        onDispose {
            viewModel.setRouterTrafficMonitoringActive(false)
        }
    }

    val services = buildList {
        add(
            ServiceGridItem(
                title = "بوابة تسجيل ودخول الراوترات",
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
        add(
            ServiceGridItem(
                title = "مراقبة الأجهزة والـ ARP",
                icon = Icons.Default.Router,
                iconColor = MikroTikCyan,
                iconBgColor = MikroTikCyan.copy(alpha = 0.14f),
                tag = "service_device_monitor",
                onClick = onNavigateToDeviceMonitor
            )
        )
        add(
            ServiceGridItem(
                title = "تصاميم واستوديو الكروت",
                icon = Icons.Default.Style,
                iconColor = SamSecondaryBlue,
                iconBgColor = SamSecondaryBlue.copy(alpha = 0.14f),
                tag = "service_card_studio",
                onClick = onNavigateToCardStudio
            )
        )
        add(
            ServiceGridItem(
                title = "طيف وقنوات WiFi الميداني",
                icon = Icons.Default.WifiTethering,
                iconColor = Color(0xFF6366F1),
                iconBgColor = Color(0xFF6366F1).copy(alpha = 0.14f),
                tag = "service_wifi_spectrum",
                onClick = onNavigateToWifiSpectrum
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
                title = "توليد الكروت ⚡",
                icon = Icons.Default.Bolt,
                iconColor = MikroTikCyan,
                iconBgColor = MikroTikCyan.copy(alpha = 0.14f),
                tag = "service_card_generator",
                onClick = onNavigateToQuickCardGenerator
            )
        )
        add(
            ServiceGridItem(
                title = "نظام اليوزرمجر (UserManager)",
                icon = Icons.Default.People,
                iconColor = SamSecondaryBlue,
                iconBgColor = SamSecondaryBlue.copy(alpha = 0.14f),
                tag = "service_user_manager",
                onClick = onNavigateToCardStudio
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
        add(
            ServiceGridItem(
                title = "النسخ الاحتياطي السحابي",
                icon = Icons.Default.CloudUpload,
                iconColor = Color(0xFF0D9488),
                iconBgColor = Color(0xFF0D9488).copy(alpha = 0.14f),
                tag = "service_backup",
                onClick = onNavigateToCloudSync
            )
        )
        add(
            ServiceGridItem(
                title = "سجل الأنشطة الحديثة",
                icon = Icons.Default.History,
                iconColor = Color(0xFFEC4899),
                iconBgColor = Color(0xFFEC4899).copy(alpha = 0.14f),
                tag = "service_activity_log",
                onClick = onNavigateToDeviceMonitor
            )
        )
        add(
            ServiceGridItem(
                title = "الاشتراك والباقات",
                icon = Icons.Default.WorkspacePremium,
                iconColor = Color(0xFFFFD700),
                iconBgColor = Color(0xFFFFD700).copy(alpha = 0.16f),
                tag = "service_subscription_plans",
                onClick = onNavigateToSubscription
            )
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(CyberDarkCanvas)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Unified Executive Router Telemetry Card (Merging Screenshot 1 hardware card into the upper section of Screenshot 2)
        item {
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
                                colors = listOf(
                                    SamPrimaryBlue,
                                    Color(0xFF0A1F44)
                                )
                            )
                        )
                        .padding(12.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // ROW 1: Router IP & Icon | Live Status / Devices Badge | Refresh ↻ | Switch Router Button (NO Cloud)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Router IP and Icon
                            Row(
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
                                Column {
                                    Text(
                                        text = if (activeRouter != null) activeRouter?.host ?: "10.0.0.1" else "10.0.0.1",
                                        color = Color.White,
                                        fontFamily = InterFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp
                                    )
                                    Text(
                                        text = if (isLiveConnected) "قراءة حية (API 8728)" else "غير متصل",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isLiveConnected) StatusOnline else SemanticWarningAmber,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            // Connected devices badge
                            Surface(
                                color = Color(0xFF123166),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, SamAccentCyan.copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = "${telemetry.totalDiscoveredDevices} الأجهزة المتصلة",
                                    color = Color(0xFFE0F2FE),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }

                            // Actions: Refresh + Switch Router (NO Cloud Icon)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                IconButton(
                                    onClick = { viewModel.refreshRealRouterData() },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "تحديث القياسات من الراوتر",
                                        tint = if (isLiveConnected) SamAccentGreen else SemanticWarningAmber,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0xFF123166),
                                    border = BorderStroke(1.dp, SamAccentCyan.copy(alpha = 0.4f)),
                                    modifier = Modifier.clickable { onNavigateToRouterLogin() }
                                ) {
                                    Text(
                                        text = "تبديل ▾",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFE0F2FE),
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        // ROW 2: Uptime (مدة التشغيل) & RouterOS Version (إصدار الراوتر)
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
                                        text = "مدة التشغيل ${telemetry.uptime}",
                                        color = Color(0xFFF1F5F9),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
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
                                        text = "إصدار الراوتر ${telemetry.routerOsVersion}",
                                        color = Color(0xFFF1F5F9),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        // ROW 3: CPU Load % & Temperature with Cooling Fan Warning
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
                                                text = "تفعيل مروحة التبريد",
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

                        // ROW 4: Memory (RAM) Progress Bar & Active Users (المستخدمون النشطون - Pointed by red arrow in Screenshot 1!)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Active Users Count (المستخدمون النشطون)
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
                                        text = "المستخدمون النشطون ${telemetry.activeUsersCount}",
                                        color = Color(0xFFF1F5F9),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            // RAM usage progress bar with clean MB formatting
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
                                        val formattedRam = String.format(java.util.Locale.US, "%.1f MB / 1 GB", telemetry.memoryUsedMb)
                                        Text(
                                            text = formattedRam,
                                            fontSize = 10.sp,
                                            color = Color(0xFFF1F5F9),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(3.dp))
                                    LinearProgressIndicator(
                                        progress = { (telemetry.memoryUsedMb / telemetry.memoryTotalMb).coerceIn(0f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp)),
                                        color = SamAccentGreen,
                                        trackColor = Color(0xFF1E3A6E),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 1. Live Internet Speedometer & Traffic Waveform Cards (Matching MkCards Screenshot 2)
        item {
            LiveInternetTrafficCard(
                interfaceTraffic = selectedIface,
                allInterfaces = liveInterfaces,
                onSelectInterface = { viewModel.selectTrafficInterface(it) },
                isLiveConnected = isLiveConnected,
                onRefreshFromRouter = { viewModel.refreshRealRouterData() }
            )
        }

        // 2. MkCards Live Telemetry Quad Row (المتصلين الآن, البروباند, يوزرات الهوتسبوت, والمانجر)
        item {
            MkCardsLiveTelemetryQuadRow(
                telemetry = cardQuota,
                onHotspotUsersClick = onNavigateToHotspotUsers
            )
        }

        // 3. Card Quota Telemetry & Expired Cards Breakdown (الكروت المنتهية الصلاحية والميجا بدقة)
        item {
            CardQuotaAndExpiredDetailsCard(
                telemetry = cardQuota
            )
        }

        // 3.2. Encrypted MikroTik RouterOS Configuration & Vouchers Cloud Backup (Overwrite Latest)
        item {
            com.example.ui.components.RouterCloudBackupCard(
                backupMeta = routerCloudBackupMeta,
                activeRouterName = activeRouter?.let { it.name.ifBlank { it.host } },
                isBusy = isRouterCloudBackupBusy,
                statusMessage = routerCloudBackupStatus,
                errorMessage = routerCloudBackupError,
                onBackupNow = { viewModel.backupActiveRouterToCloud() },
                onExportRsc = { viewModel.exportDecryptedRouterBackupRsc(context) },
                darkSurfaceStyle = true
            )
        }

        // 3. Live Announcement Banner
        item {
            Surface(
                color = Color(0xFF1E293B),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Color(0xFF334155)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("📢🔥", fontSize = 14.sp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "استوديو الكروت الذكي ومساعد الذكاء الاصطناعي مفعّلان وجاهزان",
                            color = TextPrimaryDark,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Surface(
                        color = Color(0xFF92400E),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.clickable { onNavigateToCardStudio() }
                    ) {
                        Text(
                            text = "عرض",
                            color = Color(0xFFFEF3C7),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // 3.5. Featured Subscription & Plans Highlight Card
        item {
            val isPaidActive = subscriptionStatus.isPro && !subscriptionStatus.isExpired
            val badgeText = subscriptionStatus.badgeLabelAr
            val badgeColor = when {
                subscriptionStatus.isGracePeriod -> SemanticWarningAmber
                isPaidActive -> Color(0xFFFFD700)
                else -> BrandCyanPrimary
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigateToSubscription() }
                    .testTag("card_hub_subscription_plans"),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isPaidActive) Color(0xFF192218) else Color(0xFF161E2E)
                ),
                border = BorderStroke(1.2.dp, badgeColor.copy(alpha = 0.7f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(badgeColor.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.WorkspacePremium,
                                contentDescription = "الاشتراك والباقات",
                                tint = badgeColor,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "الاشتراك والباقات",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = if (isPaidActive) {
                                    "${subscriptionStatus.tier.titleAr} مفعّلة"
                                } else {
                                    "ابدأ تجربة Pro المجانية 7 أيام أو اختر باقتك"
                                },
                                color = TextSecondaryDark,
                                fontSize = 11.sp
                            )
                        }
                    }

                    Surface(
                        color = badgeColor.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.75f))
                    ) {
                        Text(
                            text = badgeText,
                            color = badgeColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // 4. Section Title: "الخدمات"
        item {
            Text(
                text = "الخدمات الميدانية والتشغيلية",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = TextPrimaryDark
            )
        }

        // 5. Services Grid (MkCards Services Grid with clean icons)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val chunked = services.chunked(3)
                chunked.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { item ->
                            ServiceGridCard(
                                item = item,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowItems.size < 3) {
                            repeat(3 - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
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
    Card(
        modifier = modifier
            .testTag(item.tag)
            .clickable { item.onClick() },
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, CyberBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(item.iconBgColor)
                    .border(BorderStroke(1.dp, item.iconColor.copy(alpha = 0.4f)), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = item.title,
                    tint = item.iconColor,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = item.title,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimaryDark,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 2,
                lineHeight = 15.sp
            )
        }
    }
}
