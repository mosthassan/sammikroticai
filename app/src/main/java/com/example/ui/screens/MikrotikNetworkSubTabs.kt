package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.DeviceSaveResult
import com.example.data.network.DeviceStatus
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.SubnetRange
import com.example.ui.components.AddEditDeviceDialog
import com.example.ui.components.DeviceJsonBackupDialog
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.viewmodel.AppViewModel
import kotlinx.coroutines.launch

/**
 * Integrated "الشبكة والأجهزة" sub-tab inside MikrotikOperationsScreen.
 * Consolidates Network Devices, Subnets/Ranges, IP Conflict Guard, JSON Backup,
 * and quick access to Live Device Monitoring & Deep Discovery.
 */
@Composable
internal fun MikrotikNetworkAndDevicesTab(
    networkRepository: NetworkRepository,
    viewModel: AppViewModel,
    onNavigateToDeviceMonitor: () -> Unit,
    onOpenSpectrumForDevice: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val devices by networkRepository.devices.collectAsState()
    val subnets by networkRepository.subnets.collectAsState()
    val deepSnapshot by networkRepository.deepDiscoverySnapshot.collectAsState()
    val cloudSyncState by networkRepository.cloudSyncState.collectAsState()
    val isRouterReachable by networkRepository.isRouterReachable.collectAsState()
    val activeRouterHost by networkRepository.activeRouterHost.collectAsState()
    val lastSyncTimeText by networkRepository.lastSyncTimeText.collectAsState()
    val licenseManager = remember { viewModel.licenseManager }

    var activeSection by rememberSaveable { mutableIntStateOf(0) } // 0: Devices, 1: Subnets
    var showDeviceBackupDialog by remember { mutableStateOf(false) }
    var deviceToEdit by remember { mutableStateOf<NetworkDevice?>(null) }
    var isCloningDevice by remember { mutableStateOf(false) }
    var isAddingDevice by remember { mutableStateOf(false) }
    var subnetToEdit by remember { mutableStateOf<SubnetRange?>(null) }
    var isAddingSubnet by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CyberDarkCanvas)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        // Segmented pill switcher + quick Live Monitor shortcut
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SubSectionPill(
                label = "الأجهزة (${devices.size})",
                icon = Icons.Default.Router,
                selected = activeSection == 0,
                onClick = { activeSection = 0 },
                modifier = Modifier
                    .weight(1f)
                    .testTag("mikrotik_net_pill_devices")
            )
            SubSectionPill(
                label = "الرنجات (${subnets.size})",
                icon = Icons.Default.Lan,
                selected = activeSection == 1,
                onClick = { activeSection = 1 },
                modifier = Modifier
                    .weight(1f)
                    .testTag("mikrotik_net_pill_subnets")
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = StatusOnline.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, StatusOnline.copy(alpha = 0.45f)),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onNavigateToDeviceMonitor() }
                    .testTag("mikrotik_net_btn_live_monitor")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.MonitorHeart,
                        contentDescription = "فحص ومراقبة الأجهزة الحية",
                        tint = StatusOnline,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "مراقبة حية",
                        color = StatusOnline,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Box(modifier = Modifier.weight(1f)) {
            if (activeSection == 0) {
                NetworkDevicesTab(
                    devices = devices,
                    isPro = licenseManager.isPro(),
                    onAddDevice = {
                        if (!licenseManager.canCreateDevice(devices.size)) {
                            viewModel.showSubscriptionLimitDialog.value = true
                        } else {
                            deviceToEdit = null
                            isCloningDevice = false
                            isAddingDevice = true
                        }
                    },
                    onEditDevice = {
                        deviceToEdit = it
                        isCloningDevice = false
                    },
                    onCloneDevice = {
                        if (!licenseManager.canCreateDevice(devices.size)) {
                            viewModel.showSubscriptionLimitDialog.value = true
                        } else {
                            deviceToEdit = it
                            isCloningDevice = true
                        }
                    },
                    onDeleteDevice = { deviceId ->
                        scope.launch { networkRepository.deleteDevice(deviceId) }
                    },
                    onOpenBackup = { showDeviceBackupDialog = true },
                    onPingDevice = { dev ->
                        scope.launch {
                            val updated = networkRepository.pingDevice(dev)
                            val feedback = when (updated.status) {
                                DeviceStatus.ONLINE -> {
                                    val lat = updated.pingLatencyMs
                                    val latText = when {
                                        lat == null -> "متصل"
                                        lat <= 0.0 -> "< 1 ms"
                                        lat % 1.0 == 0.0 -> "${lat.toInt()} ms"
                                        else -> "$lat ms"
                                    }
                                    "متصل ${updated.name}: استجابة $latText"
                                }
                                DeviceStatus.WARNING -> "بلا رد من ${updated.name} (انتهت مهلة Ping من الراوتر)"
                                DeviceStatus.OFFLINE -> "تعذر تنفيذ Ping من الراوتر نحو ${updated.ipAddress}"
                                DeviceStatus.UNCHECKED -> "لم يُفحص"
                            }
                            Toast.makeText(context, feedback, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onOpenDeviceInBrowser = { dev ->
                        RemoteDeviceBrowserLauncher.openDevice(
                            context = context,
                            deviceName = dev.name,
                            ipAddress = dev.ipAddress,
                            webPort = dev.webManagementPort,
                            username = dev.credentials,
                            password = dev.password
                        )
                    },
                    cloudSyncState = cloudSyncState,
                    isRouterReachable = isRouterReachable,
                    activeRouterHost = activeRouterHost,
                    lastSyncTimeText = lastSyncTimeText,
                    onRetrySync = {
                        scope.launch { networkRepository.syncDevicesToCloudNow() }
                    },
                    onOpenSpectrumDevice = onOpenSpectrumForDevice
                )
            } else {
                NetworkSubnetsTab(
                    subnets = subnets,
                    onAddSubnet = { isAddingSubnet = true },
                    onEditSubnet = { subnetToEdit = it },
                    onDeleteSubnet = { subnetId ->
                        scope.launch { networkRepository.deleteSubnet(subnetId) }
                    }
                )
            }
        }
    }

    if (showDeviceBackupDialog) {
        DeviceJsonBackupDialog(
            devices = devices,
            onImport = { json ->
                scope.launch { networkRepository.importDevicesFromJson(json) }
            },
            onImportWithReport = { json ->
                networkRepository.importDevicesFromJsonWithReport(json)
            },
            onDismissRequest = { showDeviceBackupDialog = false }
        )
    }

    if (isAddingDevice || deviceToEdit != null) {
        val hubSubnets = remember(deepSnapshot, subnets) {
            buildList {
                deepSnapshot?.routerSubnets?.forEach { add(it) }
                subnets.map { it.cidr.trim() }.filter { it.contains("/") }.forEach { add(it) }
            }.distinct()
        }
        AddEditDeviceDialog(
            device = deviceToEdit,
            isCloning = isCloningDevice,
            existingDevices = devices,
            liveRouterOccupancy = deepSnapshot?.liveOccupancyByIp.orEmpty(),
            availableSubnets = hubSubnets,
            onSave = { savedDevice ->
                scope.launch {
                    val result = networkRepository.addOrUpdateDevice(savedDevice)
                    when (result) {
                        is DeviceSaveResult.Success -> {
                            val wasCloning = isCloningDevice
                            isAddingDevice = false
                            deviceToEdit = null
                            isCloningDevice = false
                            val msg = if (wasCloning) {
                                "تم تكرار وحفظ الجهاز '${savedDevice.name}' بنجاح"
                            } else {
                                "تم حفظ الجهاز '${savedDevice.name}' بنجاح"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                        is DeviceSaveResult.IpConflict -> {
                            Toast.makeText(
                                context,
                                "تعذر الحفظ: الآي بي مستخدم مسبقاً للجهاز '${result.conflictingDevice.name}' بموقع '${result.conflictingDevice.towerLocation}'",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        is DeviceSaveResult.LimitReached -> {
                            isAddingDevice = false
                            deviceToEdit = null
                            isCloningDevice = false
                            viewModel.showSubscriptionLimitDialog.value = true
                        }
                    }
                }
            },
            onDismiss = {
                isAddingDevice = false
                deviceToEdit = null
                isCloningDevice = false
            }
        )
    }

    if (isAddingSubnet || subnetToEdit != null) {
        SubnetEditDialog(
            subnet = subnetToEdit,
            onSave = { savedSubnet ->
                scope.launch {
                    networkRepository.addOrUpdateSubnet(savedSubnet)
                    isAddingSubnet = false
                    subnetToEdit = null
                }
            },
            onDismiss = {
                isAddingSubnet = false
                subnetToEdit = null
            }
        )
    }
}

/**
 * Integrated "الطيف والحماية" sub-tab inside MikrotikOperationsScreen.
 * Houses the 2.4G/5G WiFi Spectrum Inspector alongside MikroTik Network Hardening.
 */
@Composable
internal fun MikrotikSpectrumAndSecurityTab(
    networkRepository: NetworkRepository,
    onNavigateToSubscription: () -> Unit,
    initialDeviceId: String? = null,
    modifier: Modifier = Modifier
) {
    val config by networkRepository.config.collectAsState()
    var activeSection by rememberSaveable { mutableIntStateOf(0) } // 0: WiFi Spectrum, 1: Network Security

    LaunchedEffect(initialDeviceId) {
        if (!initialDeviceId.isNullOrBlank()) {
            activeSection = 0
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CyberDarkCanvas)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SubSectionPill(
                label = "طيف وقنوات WiFi",
                icon = Icons.Default.WifiTethering,
                selected = activeSection == 0,
                onClick = { activeSection = 0 },
                modifier = Modifier
                    .weight(1f)
                    .testTag("mikrotik_spec_pill_wifi")
            )
            SubSectionPill(
                label = "حماية الشبكة",
                icon = Icons.Default.Security,
                selected = activeSection == 1,
                onClick = { activeSection = 1 },
                modifier = Modifier
                    .weight(1f)
                    .testTag("mikrotik_spec_pill_security")
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Box(modifier = Modifier.weight(1f)) {
            if (activeSection == 0) {
                com.example.ui.wifi.WifiSpectrumScreen(
                    onNavigateToSubscription = onNavigateToSubscription,
                    initialDeviceId = initialDeviceId
                )
            } else {
                NetworkSecurityTab(config = config)
            }
        }
    }
}

@Composable
private fun SubSectionPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (selected) MikroTikCyan else TextSecondaryDark
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) BrandCyanPrimary.copy(alpha = 0.16f) else CyberDarkCardElevated,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) BrandCyanPrimary.copy(alpha = 0.6f) else CyberBorder
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) TextPrimaryDark else TextSecondaryDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
