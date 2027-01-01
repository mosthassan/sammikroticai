package com.example.ui.screens

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.NotificationsPaused
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.network.NetworkDevice
import com.example.data.network.RouterProfilesRepository
import com.example.data.network.remote.CloudWatchdogConfigResult
import com.example.data.network.remote.CloudWatchdogProvisioner
import com.example.data.notifications.LocalNotificationDispatcher
import com.example.domain.network.DegradationRootCause
import com.example.domain.network.DeviceOutageWatchdog
import com.example.domain.network.DeviceRfStatusSnapshot
import com.example.domain.network.MonitoredTargetState
import com.example.domain.network.OutageWatchdogConfig
import com.example.domain.network.RfDegradationWatchdog
import com.example.domain.network.WatchdogRuntimeSummary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.util.LicenseManager
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun OutageWatchdogStatusCard(
    config: OutageWatchdogConfig,
    summary: WatchdogRuntimeSummary,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        RfDegradationWatchdog.ensureLoaded(context)
    }
    val rfEnabled by RfDegradationWatchdog.rfMonitoringEnabled.collectAsStateWithLifecycle()
    val rfStatuses by RfDegradationWatchdog.deviceStatuses.collectAsStateWithLifecycle()
    val rfDegradedCount = remember(rfEnabled, rfStatuses) {
        if (!rfEnabled) 0 else rfStatuses.values.count { it.isDegraded }
    }

    val accentColor = when {
        !config.enabled -> TextMutedDark
        summary.activeOutageCount > 0 -> StatusOffline
        rfDegradedCount > 0 || summary.suspectedCount > 0 -> StatusWarning
        else -> StatusOnline
    }

    val statusBadgeText = when {
        !config.enabled -> "متوقف"
        summary.activeOutageCount > 0 -> "${summary.activeOutageCount} انقطاع"
        rfDegradedCount > 0 -> "$rfDegradedCount تشويش RF"
        summary.suspectedCount > 0 -> "تحقق (${summary.suspectedCount})"
        else -> "مراقبة نشطة"
    }

    val iconVector = when {
        !config.enabled -> Icons.Default.NotificationsPaused
        summary.activeOutageCount > 0 -> Icons.Default.WifiOff
        rfDegradedCount > 0 -> Icons.Default.Sensors
        else -> Icons.Default.NotificationsActive
    }

    val subtitleText = when {
        !config.enabled ->
            "تنبيهات انقطاع وتشويش الراوترات والأكسسات متوقفة • اضغط للتفعيل"
        summary.isCheckingNow ->
            "جاري فحص البنية التحتية وجودة الإشارة اللاسلكية..."
        summary.lastRunAtEpochMs == 0L ->
            "مُفعل • يعزل المشتركين تلقائياً ويراقب جودة الإشارة (بانتظار أول فحص)"
        else -> buildString {
            append("بنية تحتية: ${summary.watchedInfraCount}")
            append(" • مستثنى مشتركين: ${summary.excludedSubscriberCount}")
            if (rfDegradedCount > 0) {
                append(" • روابط مشوّشة: $rfDegradedCount")
            } else if (summary.suspectedCount > 0) {
                append(" • قيد التأكيد: ${summary.suspectedCount}")
            }
        }
    }

    Surface(
        color = CyberDarkCardElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                summary.activeOutageCount > 0 && config.enabled -> StatusOffline.copy(alpha = 0.65f)
                rfDegradedCount > 0 && config.enabled -> StatusWarning.copy(alpha = 0.6f)
                else -> CyberBorder
            }
        ),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpenSettings)
            .testTag("card_outage_watchdog_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = iconVector,
                    contentDescription = "حارس انقطاع وتشويش البنية التحتية",
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "حارس الشبكة والتشويش",
                        color = TextPrimaryDark,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        color = accentColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(0.5.dp, accentColor.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = statusBadgeText,
                            color = accentColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = subtitleText,
                    color = when {
                        summary.activeOutageCount > 0 && config.enabled -> StatusOffline.copy(alpha = 0.9f)
                        rfDegradedCount > 0 && config.enabled -> StatusWarning.copy(alpha = 0.95f)
                        else -> TextSecondaryDark
                    },
                    fontSize = 11.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            if (summary.isCheckingNow) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = MikroTikCyan,
                    strokeWidth = 2.dp
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = "إعدادات التنبيهات",
                    tint = MikroTikCyan,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DeviceOutageWatchdogSheet(
    config: OutageWatchdogConfig,
    summary: WatchdogRuntimeSummary,
    targetStates: Map<String, MonitoredTargetState>,
    devices: List<NetworkDevice>,
    onRunManualCheck: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(Unit) {
        RfDegradationWatchdog.ensureLoaded(context)
    }
    val rfMonitoringEnabled by RfDegradationWatchdog.rfMonitoringEnabled.collectAsStateWithLifecycle()
    val cloudWatchdogEnabled by RfDegradationWatchdog.cloudWatchdogEnabled.collectAsStateWithLifecycle()
    val rfStatuses by RfDegradationWatchdog.deviceStatuses.collectAsStateWithLifecycle()

    val licenseManager = remember(context) { LicenseManager.getInstance(context) }
    val subscriptionStatus by licenseManager.subscriptionStatus.collectAsStateWithLifecycle()
    val hasProMaxAccess = remember(subscriptionStatus, licenseManager.currentUserEmail) {
        licenseManager.hasRemoteRouterAccess()
    }
    val activeProfile = remember(context) {
        runCatching { RouterProfilesRepository.getInstance(context).resolveActiveProfile() }.getOrNull()
    }
    var isConfiguringCloudWatchdog by remember { mutableStateOf(false) }
    var cloudWatchdogFeedback by remember { mutableStateOf<String?>(null) }

    val sortedRfStatuses = remember(rfStatuses) {
        rfStatuses.values.sortedWith(
            compareByDescending<DeviceRfStatusSnapshot> { it.isDegraded }
                .thenBy { it.healthScore }
                .thenBy { it.deviceName }
        )
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        DeviceOutageWatchdog.updateConfig(context) { it.copy(enabled = true) }
        val toastMsg = if (isGranted) {
            "تم تفعيل حارس انقطاع البنية التحتية وإشعارات النظام"
        } else {
            "تم تفعيل المراقبة؛ ستظهر التنبيهات داخل مركز الإشعارات بالتطبيق"
        }
        Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CyberDarkSurface,
        contentColor = TextPrimaryDark
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MikroTikCyan.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                tint = MikroTikCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "إعدادات حارس الشبكة والتشويش",
                                color = TextPrimaryDark,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val lastRunFormatted = if (summary.lastRunAtEpochMs > 0L) {
                                SimpleDateFormat("hh:mm:ss a", Locale("ar")).format(Date(summary.lastRunAtEpochMs))
                            } else {
                                "لم يُفحص بعد"
                            }
                            Text(
                                text = "آخر فحص: $lastRunFormatted",
                                color = TextMutedDark,
                                fontSize = 11.sp,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("btn_close_watchdog_sheet")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = TextSecondaryDark)
                    }
                }
            }

            // Isolation guarantee info box
            item {
                Surface(
                    color = Color(0xFF0C243C),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "عزل ذكي بين البنية التحتية والمشتركين + فحص RF سلبي آمن",
                            color = MikroTikCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "يتم فحص الأجهزة المحفوظة وجيران الميكروتك فقط مع استثناء المشتركين تلقائياً. مراقبة جودة الإشارة (RF) تقرأ مؤشرات الضجيج وCCQ بشكل سلبي 100% دون أي مسح قاطع للاتصال.",
                            color = TextSecondaryDark,
                            fontSize = 11.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }

            if (!summary.lastError.isNullOrBlank()) {
                item {
                    Surface(
                        color = SemanticExpenseRed.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.WarningAmber,
                                contentDescription = null,
                                tint = StatusWarning,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = summary.lastError,
                                color = TextPrimaryDark,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }

            // Switches
            item {
                Surface(
                    color = CyberDarkCardElevated,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                        WatchdogSwitchRow(
                            title = "تفعيل مراقبة وتنبيهات الانقطاع",
                            subtitle = "تشغيل المراقب الدوري للبنية التحتية",
                            checked = config.enabled,
                            testTag = "switch_watchdog_enabled",
                            onCheckedChange = { wantEnable ->
                                if (wantEnable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    !LocalNotificationDispatcher.hasNotificationPermission(context)
                                ) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    DeviceOutageWatchdog.updateConfig(context) { it.copy(enabled = wantEnable) }
                                }
                            }
                        )
                        HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                        WatchdogSwitchRow(
                            title = "مراقبة التشويش وجودة الارتباط (RF)",
                            subtitle = "رصد استباقي لارتفاع الضجيج وانخفاض CCQ وتذبذب زمن الاستجابة بدون قطع",
                            checked = rfMonitoringEnabled,
                            enabled = config.enabled,
                            testTag = "switch_rf_watchdog_enabled",
                            onCheckedChange = { checked ->
                                RfDegradationWatchdog.setRfMonitoringEnabled(context, checked)
                            }
                        )
                        HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                        WatchdogSwitchRow(
                            title = "فحص بالخلفية عبر WorkManager",
                            subtitle = "فحص تلقائي موفّر للبطارية كل 15 دقيقة عند توفر الشبكة",
                            checked = config.backgroundWorkerEnabled,
                            enabled = config.enabled,
                            testTag = "switch_watchdog_background",
                            onCheckedChange = { checked ->
                                DeviceOutageWatchdog.updateConfig(context) {
                                    it.copy(backgroundWorkerEnabled = checked)
                                }
                            }
                        )
                        HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                        WatchdogSwitchRow(
                            title = "تضمين جيران الميكروتك التلقائي (MNDP)",
                            subtitle = "مراقبة الراوترات والأكسسات المجاورة غير المسجلة يدوياً",
                            checked = config.includeNeighbors,
                            enabled = config.enabled,
                            testTag = "switch_watchdog_neighbors",
                            onCheckedChange = { checked ->
                                DeviceOutageWatchdog.updateConfig(context) {
                                    it.copy(includeNeighbors = checked)
                                }
                            }
                        )
                        HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                        WatchdogSwitchRow(
                            title = "إشعار عند عودة الجهاز أو تحسن الإشارة",
                            subtitle = "إرسال إشعار بعودة الاتصال أو استقرار القناة بعد التشويش",
                            checked = config.notifyOnRecovery,
                            enabled = config.enabled,
                            testTag = "switch_watchdog_recovery",
                            onCheckedChange = { checked ->
                                DeviceOutageWatchdog.updateConfig(context) {
                                    it.copy(notifyOnRecovery = checked)
                                }
                            }
                        )
                    }
                }
            }

            // Pro Max 24/7 Cloud Watchdog Card
            item {
                Surface(
                    color = Color(0xFF101F33),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        if (cloudWatchdogEnabled) MikroTikCyan.copy(alpha = 0.6f) else CyberBorder
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_cloud_watchdog_247")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (cloudWatchdogEnabled) Icons.Default.CloudDone else Icons.Default.Cloud,
                                    contentDescription = null,
                                    tint = MikroTikCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "المراقبة السحابية 24/7",
                                            color = TextPrimaryDark,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Surface(
                                            color = StatusWarning.copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(5.dp),
                                            border = BorderStroke(0.5.dp, StatusWarning.copy(alpha = 0.5f))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.WorkspacePremium,
                                                    contentDescription = null,
                                                    tint = StatusWarning,
                                                    modifier = Modifier.size(11.dp)
                                                )
                                                Text(
                                                    text = "Pro Max",
                                                    color = StatusWarning,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = "فحص مستمر كل 3 دقائق عبر خادم الكلاود وإشعار FCM فوري حتى عند إغلاق الهاتف، باستخدام حساب قراءة فقط (sam-watchdog-ro).",
                                        color = TextSecondaryDark,
                                        fontSize = 10.sp,
                                        lineHeight = 15.sp
                                    )
                                }
                            }

                            if (hasProMaxAccess && activeProfile?.hasCloudRelayConfig == true) {
                                if (isConfiguringCloudWatchdog) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        color = MikroTikCyan,
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Switch(
                                        checked = cloudWatchdogEnabled,
                                        onCheckedChange = { wantEnable ->
                                            scope.launch {
                                                isConfiguringCloudWatchdog = true
                                                cloudWatchdogFeedback = null
                                                val res = if (wantEnable) {
                                                    CloudWatchdogProvisioner.enableCloudWatchdog(
                                                        context = context,
                                                        profile = activeProfile,
                                                        devices = devices
                                                    )
                                                } else {
                                                    CloudWatchdogProvisioner.disableCloudWatchdog(
                                                        context = context,
                                                        profile = activeProfile
                                                    )
                                                }
                                                isConfiguringCloudWatchdog = false
                                                when (res) {
                                                    is CloudWatchdogConfigResult.Success -> {
                                                        cloudWatchdogFeedback = res.messageArabic
                                                        Toast.makeText(context, res.messageArabic, Toast.LENGTH_LONG).show()
                                                    }
                                                    is CloudWatchdogConfigResult.SubscriptionRequired -> {
                                                        cloudWatchdogFeedback = res.messageArabic
                                                    }
                                                    is CloudWatchdogConfigResult.Error -> {
                                                        cloudWatchdogFeedback = res.messageArabic
                                                    }
                                                }
                                            }
                                        },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = MikroTikCyan
                                        ),
                                        modifier = Modifier.testTag("switch_cloud_watchdog_247")
                                    )
                                }
                            }
                        }

                        if (!hasProMaxAccess) {
                            Text(
                                text = "متاحة حصرياً لمشتركي الباقة الشاملة Pro Max مع نفق كلاود SamMikrotik.",
                                color = StatusWarning,
                                fontSize = 10.sp
                            )
                        } else if (activeProfile?.hasCloudRelayConfig != true) {
                            Text(
                                text = "قم بربط الراوتر عبر كلاود SamMikrotik أولاً لتفعيل المراقبة السحابية 24/7.",
                                color = TextMutedDark,
                                fontSize = 10.sp
                            )
                        }
                        if (!cloudWatchdogFeedback.isNullOrBlank()) {
                            Text(
                                text = cloudWatchdogFeedback!!,
                                color = if (cloudWatchdogEnabled) StatusOnline else StatusWarning,
                                fontSize = 10.sp,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }
            }

            // Link Health & 24h Pattern Section
            if (sortedRfStatuses.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "صحة الروابط اللاسلكية ونمط 24 ساعة (${sortedRfStatuses.size})",
                        color = MikroTikCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("rf_link_health_section")
                    )
                }

                itemsIndexed(sortedRfStatuses, key = { index, item -> safeLazyKey("rf_${item.deviceId}", index) }) { _, rfStatus ->
                    RfLinkHealthCard(
                        status = rfStatus,
                        onToggleMute = {
                            RfDegradationWatchdog.toggleDeviceMute(context, rfStatus.deviceId)
                        }
                    )
                }
            }

            // Sensitivity (Failure Threshold)
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "حساسية التأكيد (لمنع التنبيهات الكاذبة عند تذبذب الإشارة)",
                        color = TextSecondaryDark,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val thresholds = listOf(
                            2 to "فشلان متتاليان (سريع)",
                            3 to "3 فحوصات متتالية (موصى به)"
                        )
                        thresholds.forEach { (value, label) ->
                            val selected = config.failureThreshold == value
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    DeviceOutageWatchdog.updateConfig(context) {
                                        it.copy(failureThreshold = value)
                                    }
                                },
                                label = { Text(label, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MikroTikCyan.copy(alpha = 0.2f),
                                    selectedLabelColor = MikroTikCyan,
                                    containerColor = CyberDarkCardElevated,
                                    labelColor = TextSecondaryDark
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("chip_threshold_$value")
                            )
                        }
                    }
                }
            }

            // Foreground Polling Interval
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "فترة الفحص أثناء فتح التطبيق",
                        color = TextSecondaryDark,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(1 to "1 دقيقة", 2 to "دقيقتان", 5 to "5 دقائق").forEach { (mins, label) ->
                            val selected = config.foregroundIntervalMinutes == mins
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    DeviceOutageWatchdog.updateConfig(context) {
                                        it.copy(foregroundIntervalMinutes = mins)
                                    }
                                },
                                label = { Text(label, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MikroTikCyan.copy(alpha = 0.2f),
                                    selectedLabelColor = MikroTikCyan,
                                    containerColor = CyberDarkCardElevated,
                                    labelColor = TextSecondaryDark
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("chip_interval_$mins")
                            )
                        }
                    }
                }
            }

            // Run manual check button
            item {
                Button(
                    onClick = onRunManualCheck,
                    enabled = !summary.isCheckingNow,
                    colors = ButtonDefaults.buttonColors(containerColor = MikroTikPrimary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_run_outage_check_now")
                ) {
                    if (summary.isCheckingNow) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("جاري فحص البنية التحتية...", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    } else {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("فحص البنية التحتية الآن", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }

            // Per-device mute list (only saved infrastructure devices)
            if (devices.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "كتم تنبيهات أجهزة محددة (${devices.size})",
                        color = TextSecondaryDark,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                itemsIndexed(devices, key = { index, item -> safeLazyKey(item.id, index) }) { _, dev ->
                    val targetKey = "dev_${dev.id}"
                    val isMuted = targetKey in config.mutedTargetKeys || dev.ipAddress.trim() in config.mutedTargetKeys
                    val st = targetStates[targetKey]
                    val stateBadge = when {
                        isMuted -> "مكتوم" to TextMutedDark
                        st?.isOutageActive == true -> "منقطع" to StatusOffline
                        (st?.consecutiveFailures ?: 0) > 0 ->
                            "تحقق (${st?.consecutiveFailures}/${config.failureThreshold})" to StatusWarning
                        st != null -> "مستقر" to StatusOnline
                        else -> "مسجل" to TextSecondaryDark
                    }

                    Surface(
                        color = CyberDarkCardElevated,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, CyberBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(stateBadge.second)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = dev.name.ifBlank { dev.ipAddress },
                                    color = TextPrimaryDark,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${dev.ipAddress} • ${stateBadge.first}",
                                    color = stateBadge.second,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    style = TextStyle(fontFeatureSettings = "tnum")
                                )
                            }
                            IconButton(
                                onClick = { DeviceOutageWatchdog.toggleMuteTarget(context, targetKey) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("btn_mute_device_${dev.id}")
                            ) {
                                Icon(
                                    imageVector = if (isMuted) Icons.Default.NotificationsOff else Icons.Default.Notifications,
                                    contentDescription = if (isMuted) "إلغاء كتم التنبيهات" else "كتم تنبيهات هذا الجهاز",
                                    tint = if (isMuted) StatusWarning else MikroTikCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(18.dp)) }
        }
    }
}

@Composable
private fun RfLinkHealthCard(
    status: DeviceRfStatusSnapshot,
    onToggleMute: () -> Unit
) {
    val scoreColor = when {
        status.healthScore >= 80 -> StatusOnline
        status.healthScore >= 55 -> StatusWarning
        else -> StatusOffline
    }
    val metricsLine = buildString {
        status.noiseFloorDbm?.let { append("NF ${it}dBm") }
        status.txCcqPercent?.let {
            if (isNotEmpty()) append(" • ")
            append("CCQ $it%")
        }
        status.rttAvgMs?.let {
            if (isNotEmpty()) append(" • ")
            append("RTT ${it.toInt()}ms")
        }
        status.connectedClientsCount?.let {
            if (isNotEmpty()) append(" • ")
            append("عملاء $it")
        }
        if (isEmpty()) append("بانتظار قراءة مؤشرات الإشارة")
    }

    Surface(
        color = CyberDarkCardElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (status.isDegraded) scoreColor.copy(alpha = 0.55f) else CyberBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("card_rf_health_${status.deviceId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = scoreColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, scoreColor.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "${status.healthScore}",
                        color = scoreColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = status.deviceName.ifBlank { status.deviceIp },
                        color = TextPrimaryDark,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = status.rootCause?.labelAr ?: "مستقر",
                            color = if (status.rootCause == null) StatusOnline else scoreColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (status.isMuted) {
                            Text(
                                text = "• مكتوم",
                                color = TextMutedDark,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("btn_mute_rf_device_${status.deviceId}")
                ) {
                    Icon(
                        imageVector = if (status.isMuted) Icons.Default.NotificationsOff else Icons.Default.Sensors,
                        contentDescription = if (status.isMuted) "إلغاء كتم تنبيهات التشويش" else "كتم تنبيهات التشويش لمدة 6 ساعات",
                        tint = if (status.isMuted) StatusWarning else MikroTikCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Text(
                text = metricsLine,
                color = TextSecondaryDark,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            // 24-Hour Degradation Pattern Mini-Bar
            val counts = status.hourlyDegradationCounts
            val maxCount = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
            if (counts.size == 24) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(18.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        counts.forEach { count ->
                            val fraction = if (count <= 0) 0.14f else (count.toFloat() / maxCount.toFloat()).coerceIn(0.28f, 1f)
                            val barColor = when {
                                count <= 0 -> CyberBorder.copy(alpha = 0.55f)
                                count >= 3 -> StatusOffline
                                else -> StatusWarning
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height((18f * fraction).dp)
                                    .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                                    .background(barColor)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("00:00", color = TextMutedDark, fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                        Text(
                            text = status.peakHourHintArabic ?: "نمط 24 ساعة (مستقر)",
                            color = if (status.peakHourHintArabic != null) StatusWarning else TextMutedDark,
                            fontSize = 9.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text("23:00", color = TextMutedDark, fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchdogSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) TextPrimaryDark else TextMutedDark,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                color = TextMutedDark,
                fontSize = 10.sp,
                lineHeight = 14.sp
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MikroTikCyan
            ),
            modifier = Modifier.testTag(testTag)
        )
    }
}
