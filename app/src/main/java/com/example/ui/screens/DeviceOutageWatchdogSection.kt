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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.NotificationsPaused
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WifiOff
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
import com.example.data.network.NetworkDevice
import com.example.data.notifications.LocalNotificationDispatcher
import com.example.domain.network.DeviceOutageWatchdog
import com.example.domain.network.MonitoredTargetState
import com.example.domain.network.OutageWatchdogConfig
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
    val accentColor = when {
        !config.enabled -> TextMutedDark
        summary.activeOutageCount > 0 -> StatusOffline
        summary.suspectedCount > 0 -> StatusWarning
        else -> StatusOnline
    }

    val statusBadgeText = when {
        !config.enabled -> "متوقف"
        summary.activeOutageCount > 0 -> "${summary.activeOutageCount} انقطاع"
        summary.suspectedCount > 0 -> "تحقق (${summary.suspectedCount})"
        else -> "مراقبة نشطة"
    }

    val iconVector = when {
        !config.enabled -> Icons.Default.NotificationsPaused
        summary.activeOutageCount > 0 -> Icons.Default.WifiOff
        else -> Icons.Default.NotificationsActive
    }

    val subtitleText = when {
        !config.enabled ->
            "تنبيهات انقطاع الراوترات والأكسسات متوقفة • اضغط للتفعيل"
        summary.isCheckingNow ->
            "جاري فحص البنية التحتية وعزل عناوين المشتركين..."
        summary.lastRunAtEpochMs == 0L ->
            "مُفعل • يعزل عناوين المشتركين تلقائياً (بانتظار أول فحص)"
        else -> buildString {
            append("بنية تحتية: ${summary.watchedInfraCount}")
            append(" • مستثنى مشتركين: ${summary.excludedSubscriberCount}")
            if (summary.suspectedCount > 0) {
                append(" • قيد التأكيد: ${summary.suspectedCount}")
            }
        }
    }

    Surface(
        color = CyberDarkCardElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (summary.activeOutageCount > 0 && config.enabled) {
                StatusOffline.copy(alpha = 0.65f)
            } else {
                CyberBorder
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
                    contentDescription = "حارس انقطاع البنية التحتية",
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
                        text = "حارس انقطاع البنية التحتية",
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
                    color = if (summary.activeOutageCount > 0 && config.enabled) {
                        StatusOffline.copy(alpha = 0.9f)
                    } else {
                        TextSecondaryDark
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
                                text = "إعدادات تنبيهات انقطاع الشبكة",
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
                            text = "عزل ذكي بين البنية التحتية والمشتركين",
                            color = MikroTikCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "يتم فحص الأجهزة المحفوظة (الراوترات، الأكسسات، السويتشات) وجيران الميكروتك الموثقين فقط، مع استثناء عناوين جلسات Hotspot وتأجيرات DHCP وهواتف ARP تلقائياً، وتعليق العدّاد عند انقطاع الراوتر الرئيسي أو ارتفاع CPU عن 85%.",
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
                            title = "إشعار عند عودة الجهاز للعمل",
                            subtitle = "إرسال إشعار بعودة الاتصال مع حساب مدة الانقطاع",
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

                items(devices, key = { it.id }) { dev ->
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
