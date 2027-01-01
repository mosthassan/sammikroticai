package com.example.ui.wifi

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiFind
import com.example.data.network.NetworkDevice
import com.example.data.network.OuiVendorLookup
import com.example.data.wifi.ScanState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.network.DeviceSaveResult
import com.example.data.wifi.ChannelChangeRecord
import com.example.data.wifi.ChannelRating
import com.example.data.wifi.EvaluationReadiness
import com.example.data.wifi.NeighborApFilter
import com.example.data.wifi.NeighborApSort
import com.example.data.wifi.RegulatoryDomainPolicy
import com.example.data.wifi.ScanRefreshInterval
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import com.example.data.wifi.WifiSecurityType
import com.example.data.wifi.remote.RemoteScanIntensity
import com.example.data.wifi.remote.SpectrumScanSource
import com.example.ui.components.AddEditDeviceDialog
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import kotlinx.coroutines.launch

@Composable
fun WifiSpectrumScreen(
    viewModel: WifiSpectrumViewModel = viewModel(),
    initialDeviceId: String? = null,
    onNavigateToSubscription: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
    val licenseManager = remember { com.example.util.LicenseManager.getInstance(context) }
    val subscriptionStatus by licenseManager.subscriptionStatus.collectAsState()
    val isPro = subscriptionStatus.isPro && !subscriptionStatus.isExpired

    val uiState by viewModel.uiState.collectAsState()
    val allNetworkDevices by viewModel.networkDevices.collectAsState()
    val cloudSyncState by viewModel.cloudSyncState.collectAsState()
    val isRouterReachable by viewModel.isRouterReachable.collectAsState()
    val activeRouterHost by viewModel.activeRouterHost.collectAsState()
    val lastSyncTimeText by viewModel.lastSyncTimeText.collectAsState()
    val configuredSubnets by viewModel.configuredSubnets.collectAsState()
    val deepSnapshot by viewModel.deepDiscoverySnapshot.collectAsState()
    val scope = rememberCoroutineScope()
    var showIntervalMenu by remember { mutableStateOf(false) }
    var deviceToQuickEdit by remember { mutableStateOf<NetworkDevice?>(null) }
    var showChannelHistorySheet by remember { mutableStateOf(false) }
    var pendingRollbackRecord by remember { mutableStateOf<ChannelChangeRecord?>(null) }

    val isRemoteMode = uiState.scanSource == SpectrumScanSource.REMOTE_DEVICE && uiState.canUseRemoteSpectrum
    val activeReferenceChannel = remember(isRemoteMode, uiState.remoteNoiseFloor, uiState.currentConnection) {
        if (isRemoteMode) {
            uiState.remoteNoiseFloor?.currentChannel
        } else {
            uiState.currentConnection.takeIf { it.isConnected && it.channel > 0 }?.channel
        }
    }
    val remainingFreeScans = if (isPro) Int.MAX_VALUE else licenseManager.remainingFreeSpectrumScans()
    val isBlurLocked = !isRemoteMode && !isPro && remainingFreeScans <= 0 && !uiState.isScanning

    // Runtime Permission Launcher for FINE_LOCATION and NEARBY_WIFI_DEVICES
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineLocationGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val nearbyGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions[Manifest.permission.NEARBY_WIFI_DEVICES] == true
        } else {
            true
        }

        if (fineLocationGranted || nearbyGranted) {
            viewModel.onPermissionsGranted()
        }
    }

    LaunchedEffect(isPro) {
        viewModel.refreshSubscriptionQuotaState()
        viewModel.refreshSectors()
    }

    LaunchedEffect(initialDeviceId) {
        if (!initialDeviceId.isNullOrBlank()) {
            viewModel.focusRemoteTargetByIdOrIp(initialDeviceId, switchToRemoteMode = true)
        }
    }

    Box(modifier = modifier.fillMaxSize().background(CyberDarkCanvas)) {
        val contentModifier = if (isBlurLocked) {
            Modifier.fillMaxSize().blur(12.dp)
        } else {
            Modifier.fillMaxSize()
        }
    LazyColumn(
        modifier = contentModifier
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 0. Smart Source Switcher (Local Phone vs Remote Network Device — NETWORK_OWNER only)
        if (uiState.canUseRemoteSpectrum) {
            item {
                SpectrumSourceSwitcherCard(
                    selectedSource = uiState.scanSource,
                    canUseRemoteSpectrum = uiState.canUseRemoteSpectrum,
                    onSelectSource = { viewModel.setScanSource(it) }
                )
            }
            if (isRemoteMode) {
                item {
                    com.example.ui.components.DeviceCloudSyncStatusBar(
                        cloudSyncState = cloudSyncState,
                        isRouterReachable = isRouterReachable,
                        activeRouterHost = activeRouterHost,
                        lastSyncTimeText = lastSyncTimeText,
                        onRetrySync = {
                            viewModel.triggerCloudSync { res ->
                                res.onSuccess { msg ->
                                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    android.widget.Toast.makeText(
                                        context,
                                        err.localizedMessage ?: "تعذرت المزامنة السحابية",
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    )
                }
            }
        }

        // 0.25 Unified Spectrum & Radio Health Overview Hero Card
        item {
            SpectrumOverviewHeroCard(
                scanSource = uiState.scanSource,
                selectedBand = uiState.selectedBand,
                selectedWidthMhz = uiState.selectedChannelWidthMhz,
                recommendation = uiState.recommendation,
                remoteNoiseFloor = if (isRemoteMode) uiState.remoteNoiseFloor else null,
                currentConnection = uiState.currentConnection,
                availableRemoteInterfaces = if (isRemoteMode) uiState.availableRemoteInterfaces else emptyList(),
                selectedRemoteInterface = uiState.selectedRemoteInterface,
                detectedApCount = uiState.filteredAccessPoints.size,
                canApplyOrManageHistory = uiState.canUseRemoteSpectrum,
                latestRollbackCandidate = uiState.latestRollbackCandidate,
                historyCount = uiState.channelChangeHistory.size,
                onSelectInterface = { viewModel.selectRemoteInterface(it) },
                onQuickApplyRecommended = { ch, freqMhz ->
                    viewModel.requestApplyChannel(ch, freqMhz)
                },
                onOpenHistory = { showChannelHistorySheet = true },
                onRequestQuickRollback = { record -> pendingRollbackRecord = record }
            )
        }

        // 0.30 Phase 5: Automatic Passive Post-Channel-Change Verification Card (90s & 5m)
        uiState.postChangeVerification?.let { verification ->
            item {
                val accent = when (verification.verdict) {
                    com.example.domain.network.PostChangeVerdict.IMPROVED -> SemanticIncomeGreen
                    com.example.domain.network.PostChangeVerdict.DEGRADED_ROLLBACK_RECOMMENDED -> SemanticExpenseRed
                    com.example.domain.network.PostChangeVerdict.STABLE_ACCEPTABLE -> BrandCyanPrimary
                    com.example.domain.network.PostChangeVerdict.PENDING -> Color(0xFFF59E0B)
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = accent.copy(alpha = 0.13f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_post_change_verification")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = verification.titleAr,
                                color = accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { viewModel.dismissPostChangeVerification() },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_dismiss_post_change_verification")
                            ) {
                                Text("إغلاق", color = Color.LightGray, fontSize = 11.sp)
                            }
                        }
                        Text(
                            text = verification.checkStageLabelAr,
                            color = BrandCyanPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = verification.summaryAr,
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                        val rb = verification.rollbackRecord
                        if (verification.verdict == com.example.domain.network.PostChangeVerdict.DEGRADED_ROLLBACK_RECOMMENDED &&
                            rb != null && rb.previousChannel != null
                        ) {
                            Button(
                                onClick = { pendingRollbackRecord = rb },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SemanticExpenseRed,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(9.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_post_change_instant_rollback")
                            ) {
                                Text(
                                    text = "تراجع فوري للقناة السابقة (CH ${rb.previousChannel})",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // 0.35 Honest Data Provenance & Regulatory Domain Selector
        item {
            SpectrumProvenanceBanner(
                scanSource = uiState.scanSource,
                scanIntensity = uiState.remoteScanIntensity,
                readiness = uiState.evaluationReadiness,
                regulatoryResolution = uiState.regulatoryResolution,
                remoteNoiseFloor = if (isRemoteMode) uiState.remoteNoiseFloor else null,
                snapshotAgeSeconds = uiState.snapshotAgeSeconds,
                isSnapshotExpired = uiState.isCachedSnapshotExpired
            )
        }
        item {
            RegulatoryDomainSelectorRow(
                selectedPreference = uiState.regulatoryPreference,
                resolution = uiState.regulatoryResolution,
                onSelectPreference = { viewModel.setRegulatoryPreference(it) }
            )
        }

        // 0.5. Remote Device Selector & Real Noise Floor Card when Remote Mode is active
        if (isRemoteMode) {
            item {
                RemoteDeviceSelectorCard(
                    targets = uiState.filteredRemoteTargets,
                    allTargetsCount = uiState.remoteTargets.size,
                    selectedTarget = uiState.selectedRemoteTarget,
                    selectedBand = uiState.selectedBand,
                    isScanning = uiState.isRemoteScanning,
                    errorMessage = uiState.remoteErrorMessage,
                    searchQuery = uiState.remoteTargetSearchQuery,
                    onSearchQueryChange = { viewModel.updateRemoteTargetSearchQuery(it) },
                    selectedVendorFilter = uiState.remoteTargetVendorFilter,
                    onVendorFilterChange = { viewModel.setRemoteTargetVendorFilter(it) },
                    sortOption = uiState.remoteTargetSortOption,
                    onSortOptionChange = { viewModel.setRemoteTargetSortOption(it) },
                    onClearFilters = { viewModel.clearRemoteTargetFilters() },
                    onSelectTarget = { viewModel.selectRemoteTarget(it) },
                    onEditTarget = { target ->
                        target.sourceDevice?.let { src ->
                            deviceToQuickEdit = allNetworkDevices.firstOrNull { it.id == src.id } ?: src
                        }
                    },
                    onRefreshTargets = { viewModel.refreshSectors() },
                    onStartScan = { viewModel.performRemoteScan() },
                    onCancelScan = { viewModel.cancelRemoteScan() },
                    onRequestDeepScan = { viewModel.requestDeepDisruptiveScan() }
                )
            }

            uiState.remoteNoiseFloor?.let { noiseSnapshot ->
                item {
                    RemoteNoiseFloorCard(snapshot = noiseSnapshot)
                }
            }
        }

        if (!isRemoteMode && !isPro) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wifi_free_scans_banner"),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF172235)),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFD700).copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "فحوصات مجانية متبقية: $remainingFreeScans من 3",
                                color = Color(0xFFFFD700),
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            Text(
                                text = "اشترك في Pro لفتح المسح التلقائي المستمر بلا قيود",
                                color = Color.LightGray,
                                fontSize = 11.sp
                            )
                        }
                        OutlinedButton(
                            onClick = onNavigateToSubscription,
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFD700)),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("ترقية", color = Color(0xFFFFD700), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        // 1. Permission Warning Banner if missing (Local Phone Mode only)
        if (!isRemoteMode && (!uiState.hasPermissions || uiState.scanState is ScanState.NoPermission)) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wifi_permission_banner"),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF2E1A05)),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFB300))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = Color(0xFFFFB300),
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "صلاحيات المسح اللاسلكي مطلوبة",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFFB300)
                            )
                            Text(
                                text = "يتطلب أندرويد إذن الموقع الدقيق أو الأجهزة القريبة لفحص ترددات وقنوات الـ WiFi المحيطة.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 11.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                val perms = mutableListOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    perms.add(Manifest.permission.NEARBY_WIFI_DEVICES)
                                }
                                permissionLauncher.launch(perms.toTypedArray())
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFB300)),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.testTag("btn_grant_wifi_permissions")
                        ) {
                            Text("منح الصلاحية", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // 1.5. WiFi Disabled Banner (Local Phone Mode only)
        if (!isRemoteMode && (uiState.scanState is ScanState.WifiDisabled || !uiState.isWifiEnabled)) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wifi_disabled_banner"),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF2E1A05)),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFB300))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = Color(0xFFFFB300),
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "محول Wi-Fi غير مفعل",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFFB300)
                            )
                            Text(
                                text = "يرجى تشغيل Wi-Fi من إعدادات الجهاز لتمكين الماسح اللاسلكي من التقاط الإشارات الحقيقية.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }

        // 1.55 Location Services Disabled Banner (Local Phone Mode only — M5)
        if (!isRemoteMode && (!uiState.isLocationEnabled || uiState.scanState is ScanState.LocationServicesDisabled)) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wifi_location_disabled_banner"),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF2E1A05)),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFB300))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = Color(0xFFFFB300),
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "خدمات الموقع (GPS) متوقفة",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFFB300)
                            )
                            Text(
                                text = "يشترط أندرويد تفعيل الموقع لقراءة نتائج فحص شبكات الـ Wi-Fi المحيطة.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 11.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFB300)),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("btn_open_location_settings")
                        ) {
                            Text("تشغيل", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // 1.58 Android Scan Throttle Notice Banner (4 scans / 120s)
        val throttledState = uiState.scanState as? ScanState.Throttled
        if (!isRemoteMode && (throttledState != null || uiState.throttleWaitSeconds > 0)) {
            val waitSec = throttledState?.retryAfterSeconds ?: uiState.throttleWaitSeconds
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wifi_throttled_banner"),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF172235)),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.7f))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Timer,
                            contentDescription = "تقييد أندرويد",
                            tint = Color(0xFFF59E0B),
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "تم تقييد المسح مؤقتاً من نظام أندرويد (4 مسحات / دقيقتين). يُعرض آخر مسح محفوظ — المحاولة التالية بعد ~${waitSec} ثانية.",
                            color = Color(0xFFFFD54F),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // 1.6. Error Banner if ScanState.Error
        val errorState = uiState.scanState as? ScanState.Error
        if (errorState != null) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wifi_error_banner"),
                    colors = CardDefaults.cardColors(containerColor = SemanticExpenseRed.copy(alpha = 0.15f)),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, SemanticExpenseRed)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = SemanticExpenseRed,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "خطأ فحص الترددات: ${errorState.message}",
                            color = SemanticExpenseRed,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 2. Control Bar (Band Toggles, Scan Button, Auto-refresh Interval)
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                shape = RoundedCornerShape(14.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.25f))
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 2.4 GHz vs 5.0 GHz Toggle Chips (disable unsupported band for selected remote device)
                        val remoteSupportedBands = if (isRemoteMode) uiState.supportedBandsForSelectedTarget else emptySet()
                        val is24Enabled = remoteSupportedBands.isEmpty() || WifiBand.BAND_2_4_GHZ in remoteSupportedBands
                        val is5Enabled = remoteSupportedBands.isEmpty() || WifiBand.BAND_5_GHZ in remoteSupportedBands
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = uiState.selectedBand == WifiBand.BAND_2_4_GHZ,
                                enabled = is24Enabled,
                                onClick = { viewModel.setSelectedBand(WifiBand.BAND_2_4_GHZ) },
                                label = { Text("نطاق 2.4 GHz", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BrandCyanPrimary,
                                    selectedLabelColor = Color.Black
                                ),
                                modifier = Modifier.testTag("chip_band_24ghz")
                            )

                            FilterChip(
                                selected = uiState.selectedBand == WifiBand.BAND_5_GHZ,
                                enabled = is5Enabled,
                                onClick = { viewModel.setSelectedBand(WifiBand.BAND_5_GHZ) },
                                label = { Text("نطاق 5.0 GHz", fontWeight = FontWeight.Bold, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BrandCyanPrimary,
                                    selectedLabelColor = Color.Black
                                ),
                                modifier = Modifier.testTag("chip_band_5ghz")
                            )
                        }

                        // Right side: Auto-refresh interval dropdown + Scan trigger
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                OutlinedButton(
                                    onClick = { showIntervalMenu = true },
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.height(36.dp)
                                ) {
                                    Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(uiState.refreshInterval.label, fontSize = 11.sp)
                                }

                                DropdownMenu(
                                    expanded = showIntervalMenu,
                                    onDismissRequest = { showIntervalMenu = false }
                                ) {
                                    ScanRefreshInterval.entries.forEach { interval ->
                                        DropdownMenuItem(
                                            text = { Text(interval.label) },
                                            onClick = {
                                                viewModel.setRefreshInterval(interval)
                                                showIntervalMenu = false
                                            }
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Button(
                                onClick = { viewModel.performScan() },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                shape = RoundedCornerShape(8.dp),
                                enabled = !uiState.isScanning,
                                modifier = Modifier
                                    .height(36.dp)
                                    .testTag("btn_trigger_wifi_scan")
                            ) {
                                if (uiState.isScanning) {
                                    CircularProgressIndicator(
                                        color = Color.Black,
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.Black)
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("مسح", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Telemetry summary counts
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "تم رصد ${uiState.filteredAccessPoints.size} شبكة في نطاق ${uiState.selectedBand.title}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "إجمالي الشبكات: ${uiState.allAccessPoints.size}",
                            style = MaterialTheme.typography.bodySmall,
                            color = BrandCyanPrimary
                        )
                    }

                    // Sub-Tabs Navigation Row (matching WiFi Analyzer bottom bar: Channel Rating, Channel Graph, Live Meter, APs)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        WifiSpectrumViewTab.entries.forEach { tab ->
                            val isTabSelected = uiState.selectedViewTab == tab
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isTabSelected) BrandCyanPrimary.copy(alpha = 0.2f) else CyberDarkSurface,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isTabSelected) BrandCyanPrimary else Color.White.copy(alpha = 0.1f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { viewModel.selectViewTab(tab) }
                                    .testTag("tab_wifi_${tab.name.lowercase()}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = when (tab) {
                                            WifiSpectrumViewTab.CHANNEL_RATING -> Icons.Default.Star
                                            WifiSpectrumViewTab.CHANNEL_GRAPH -> Icons.Default.Sensors
                                            WifiSpectrumViewTab.TIME_GRAPH -> Icons.Default.Speed
                                            WifiSpectrumViewTab.ACCESS_POINTS -> Icons.Default.WifiFind
                                        },
                                        contentDescription = tab.titleAr,
                                        tint = if (isTabSelected) BrandCyanPrimary else Color.LightGray,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = tab.titleAr,
                                        fontSize = 10.sp,
                                        fontWeight = if (isTabSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isTabSelected) BrandCyanPrimary else Color.LightGray,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // View 1: Channel Rating View (Arabic localized + 1-Tap Apply + AI RF Advisor + Heatmap + Width Selector)
        if (uiState.selectedViewTab == WifiSpectrumViewTab.CHANNEL_RATING) {
            item {
                WifiChannelRatingView(
                    recommendation = uiState.recommendation,
                    currentConnection = uiState.currentConnection,
                    isScanThrottlingEnabled = uiState.isScanThrottlingEnabled,
                    selectedBand = uiState.selectedBand,
                    onApplyChannelClick = { ch, freqMhz ->
                        viewModel.requestApplyChannel(ch, freqMhz)
                    },
                    onAiAdvisorClick = {
                        viewModel.analyzeSpectrumWithAi()
                    },
                    targetWidthMhz = uiState.selectedChannelWidthMhz,
                    onSelectWidthMhz = { width -> viewModel.setChannelWidthMhz(width) },
                    remoteCurrentChannel = if (isRemoteMode) uiState.remoteNoiseFloor?.currentChannel else null,
                    inspectedChannel = uiState.inspectedChannel,
                    onChannelInspected = { ch -> viewModel.setInspectedChannel(ch) },
                    isRemoteMode = isRemoteMode
                )
            }
        }

        // View 2: Channel Recommendation & Honest 3-Mode Spectrum Graph
        if (uiState.selectedViewTab == WifiSpectrumViewTab.CHANNEL_GRAPH) {
            uiState.recommendation?.let { rec ->
                val isRecReady = rec.readiness == EvaluationReadiness.READY_FULL_SCAN
                val recColor = when {
                    !isRecReady -> Color(0xFFF59E0B)
                    rec.rating == ChannelRating.EXCELLENT -> SemanticIncomeGreen
                    rec.rating == ChannelRating.GOOD -> BrandCyanPrimary
                    rec.rating == ChannelRating.MODERATE -> Color(0xFFFFB300)
                    else -> SemanticExpenseRed
                }
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("card_channel_recommendation"),
                        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(1.5.dp, recColor)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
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
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(recColor.copy(alpha = 0.15f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Tune,
                                            contentDescription = null,
                                            tint = recColor,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = "محرك التوصية الفيزيائي بالقناة",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "${rec.regulatoryBadgeAr} • ${rec.readiness.labelAr}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 10.sp
                                        )
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = recColor.copy(alpha = 0.15f),
                                    border = androidx.compose.foundation.BorderStroke(1.5.dp, recColor)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = if (isRecReady) "القناة الأفضل" else "غير مكتمل",
                                            fontSize = 9.sp,
                                            color = recColor
                                        )
                                        Text(
                                            text = if (isRecReady) "CH ${rec.recommendedChannel}" else "--",
                                            fontWeight = FontWeight.Black,
                                            fontSize = 15.sp,
                                            color = recColor
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                text = rec.rationale,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }
            }

            item {
                val activeGraphMode = resolveSpectrumGraphMode(
                    occupancySamples = if (isRemoteMode) uiState.occupancySamples else emptyList(),
                    spectralSamples = if (isRemoteMode) uiState.spectralSamples else emptyList()
                )
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Sensors,
                                contentDescription = null,
                                tint = BrandCyanPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = activeGraphMode.titleAr,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = activeGraphMode.axisLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    WifiSpectrumGraph(
                        accessPoints = uiState.filteredAccessPoints,
                        band = uiState.selectedBand,
                        recommendation = uiState.recommendation,
                        selectedAp = uiState.selectedApForMeter,
                        noiseFloorDbm = if (isRemoteMode) uiState.remoteNoiseFloor?.noiseFloorDbm else null,
                        currentChannel = activeReferenceChannel,
                        inspectedChannel = uiState.inspectedChannel,
                        selectedChannelWidthMhz = uiState.selectedChannelWidthMhz,
                        occupancySamples = if (isRemoteMode) uiState.occupancySamples else emptyList(),
                        spectralSamples = if (isRemoteMode) uiState.spectralSamples else emptyList(),
                        regulatoryResolution = uiState.regulatoryResolution,
                        onSelectChannel = { ch -> viewModel.setInspectedChannel(ch) },
                        modifier = Modifier.testTag("wifi_spectrum_canvas")
                    )
                }
            }
        }

        // View 3: Live Technician Signal Meter
        if (uiState.selectedViewTab == WifiSpectrumViewTab.TIME_GRAPH) {
            item {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = null,
                                tint = BrandCyanPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "مقياس الإشارة المباشر لضبط الهوائيات (Live Alignment Meter)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    WifiLiveSignalMeter(
                        selectedAp = uiState.selectedApForMeter,
                        signalHistory = uiState.signalHistory,
                        minRssi = uiState.minRssiDbm,
                        maxRssi = uiState.maxRssiDbm,
                        avgRssi = uiState.avgRssiDbm,
                        modifier = Modifier.testTag("wifi_live_signal_meter")
                    )
                }
            }
        }

        // View 4 or General Search Bar & Detected APs List
        if (uiState.selectedViewTab == WifiSpectrumViewTab.ACCESS_POINTS || uiState.selectedViewTab == WifiSpectrumViewTab.CHANNEL_RATING) {

        // 6. Search Bar, Interference Filters, Sort Pills & AP Scan List
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.WifiFind,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "قائمة نقاط البث المكتشفة (${uiState.filteredAccessPoints.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (uiState.canUseRemoteSpectrum) {
                        OutlinedButton(
                            onClick = { showChannelHistorySheet = true },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.45f)),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .testTag("btn_ap_header_history")
                        ) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = null,
                                tint = BrandCyanPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "سجل القنوات (${uiState.channelChangeHistory.size})",
                                color = BrandCyanPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = { viewModel.setSearchQuery(it) },
                    placeholder = { Text("بحث باسم الشبكة (SSID) أو BSSID أو القناة...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = BrandCyanPrimary) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BrandCyanPrimary,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                        focusedContainerColor = CyberDarkCardElevated,
                        unfocusedContainerColor = CyberDarkCardElevated
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_search_wifi_aps")
                )

                // Quick Interference & Channel Width Filter Pills
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("row_neighbor_ap_filters")
                ) {
                    items(NeighborApFilter.entries, key = { it.name }) { filterOption ->
                        CompactFilterPill(
                            label = filterOption.labelAr,
                            selected = uiState.neighborFilter == filterOption,
                            onClick = { viewModel.setNeighborFilter(filterOption) },
                            testTagName = "chip_ap_filter_${filterOption.name.lowercase()}"
                        )
                    }
                }

                // Neighbor AP Sort Pills
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("row_neighbor_ap_sort")
                ) {
                    item {
                        Icon(
                            imageVector = Icons.Default.FilterList,
                            contentDescription = "ترتيب",
                            tint = Color.LightGray,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    items(NeighborApSort.entries, key = { it.name }) { sortOption ->
                        CompactFilterPill(
                            label = sortOption.labelAr,
                            selected = uiState.neighborSort == sortOption,
                            onClick = { viewModel.setNeighborSort(sortOption) },
                            testTagName = "chip_ap_sort_${sortOption.name.lowercase()}"
                        )
                    }
                }
            }
        }

        // Items: Detected Access Points or Explicit Empty State
        if (uiState.filteredAccessPoints.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wifi_empty_state_card"),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.2f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.WifiFind,
                            contentDescription = null,
                            tint = BrandCyanPrimary.copy(alpha = 0.6f),
                            modifier = Modifier.size(42.dp)
                        )
                        Text(
                            text = if (uiState.searchQuery.isNotBlank())
                                "لا توجد شبكات مطابقة لعبارة البحث \"${uiState.searchQuery}\""
                            else if (uiState.neighborFilter != NeighborApFilter.ALL)
                                "لا توجد شبكات ضمن فلتر \"${uiState.neighborFilter.labelAr}\""
                            else
                                "لم يتم العثور على أي شبكات لاسلكية محيطة في نطاق ${uiState.selectedBand.title}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "لا يتم توليد أي شبكات وهمية أو مصطنعة. تظهر الشبكات فقط عند التقاطها فعلياً من عتاد الجهاز.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        if (uiState.neighborFilter != NeighborApFilter.ALL) {
                            OutlinedButton(
                                onClick = { viewModel.setNeighborFilter(NeighborApFilter.ALL) },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, BrandCyanPrimary)
                            ) {
                                Text("عرض جميع الشبكات", color = BrandCyanPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Button(
                                onClick = { viewModel.performScan() },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.testTag("btn_empty_rescan")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("إعادة الفحص المباشر", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        } else {
            itemsIndexed(
                items = uiState.filteredAccessPoints,
                key = { index, item -> safeLazyKey("${item.bssid}_${item.frequencyMhz}", index) }
            ) { _, ap ->
                val isOccupancyMarker = WifiFrequencyHelper.isMikrotikOccupancyMarker(ap)
                val vendorName = if (!isOccupancyMarker) {
                    OuiVendorLookup.lookupVendor(ap.bssid).takeIf { it != OuiVendorLookup.UNKNOWN_VENDOR_AR }
                } else null
                val interferenceRelation = WifiSpectrumViewModel.classifyApInterference(
                    ap = ap,
                    referenceChannel = activeReferenceChannel,
                    referenceWidthMhz = uiState.selectedChannelWidthMhz
                )
                AccessPointCard(
                    ap = ap,
                    isSelected = uiState.selectedApForMeter?.bssid == ap.bssid && uiState.selectedApForMeter?.frequencyMhz == ap.frequencyMhz,
                    vendorName = vendorName,
                    interferenceRelation = interferenceRelation,
                    isMikrotikOccupancyMarker = isOccupancyMarker,
                    onSelectForMeter = { viewModel.selectApForMeter(ap) }
                )
            }
            }
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (isBlurLocked) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(24.dp)
                .testTag("wifi_spectrum_locked_container"),
            contentAlignment = Alignment.Center
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFFFFD700))
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFFFFD700).copy(alpha = 0.16f),
                        modifier = Modifier.size(64.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = Color(0xFFFFD700),
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "استهلكت الفحوصات المجانية (3/3)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFFFD700)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = com.example.domain.subscription.SubscriptionLimits.WIFI_SPECTRUM_LOCKED_MESSAGE_AR,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.LightGray,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    if (!subscriptionStatus.hasUsedTrial) {
                        Button(
                            onClick = {
                                licenseManager.startProTrial()
                                viewModel.refreshSubscriptionQuotaState()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("start_trial_wifi_btn")
                        ) {
                            Text(
                                text = "تفعيل تجربة Pro المجانية (7 أيام)",
                                color = Color.Black,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    Button(
                        onClick = onNavigateToSubscription,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD700)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("upgrade_pro_wifi_btn")
                    ) {
                        Text(
                            text = "ترقية الاشتراك وفتح المحلل الآن",
                            color = Color.Black,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            val hwId = licenseManager.hardwareDeviceId
                            val msg = com.example.domain.subscription.SubscriptionLimits.buildActivationWhatsAppMessage(hwId)
                            com.example.util.WhatsAppDispatcher.sendTextMessage(
                                context = context,
                                phoneNumber = com.example.domain.subscription.SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER,
                                message = msg
                            )
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF25D366)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF25D366)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .testTag("whatsapp_activate_wifi_btn")
                    ) {
                        Icon(
                            painter = androidx.compose.ui.res.painterResource(id = com.example.R.drawable.ic_whatsapp),
                            contentDescription = "واتساب",
                            tint = Color.Unspecified,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "راسلنا وتساب على الرقم 770446040",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }

    // 1. Sector Picker Dialog (LOCAL_PHONE mode only — filtered strictly by SectorBandCompat)
    val pickerTarget = uiState.showSectorPickerForApply
    if (pickerTarget != null) {
        val (targetCh, targetFreq) = pickerTarget
        val targetBand = com.example.data.wifi.RfMath.frequencyToBand(targetFreq)
        val compatibleSectors = remember(uiState.availableSectors, targetBand) {
            uiState.availableSectors.filter { sector ->
                com.example.domain.wifi.SectorBandCompat.supports(sector, targetBand)
            }
        }
        val filteredOutCount = (uiState.availableSectors.size - compatibleSectors.size).coerceAtLeast(0)
        AlertDialog(
            onDismissRequest = { viewModel.dismissSectorPicker() },
            containerColor = CyberDarkSurface,
            title = {
                Column {
                    Text(
                        text = "اختر السيكتور لتطبيق القناة $targetCh",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "التردد الجديد: $targetFreq MHz (${targetBand.title}) • الأجهزة المتوافقة مع النطاق",
                        color = BrandCyanPrimary,
                        fontSize = 11.sp
                    )
                }
            },
            text = {
                if (compatibleSectors.isEmpty()) {
                    val emptyMsg = if (filteredOutCount > 0) {
                        "لا توجد أجهزة متوافقة مع نطاق ${targetBand.title} (تم استبعاد $filteredOutCount جهاز على نطاق مختلف لحماية الروابط)."
                    } else {
                        "لا توجد أجهزة مسجلة بدور (سيكتور بث AP) حالياً. أضف سيكتورك من شاشة إدارة الأجهزة أولاً."
                    }
                    Text(
                        text = emptyMsg,
                        color = Color.LightGray,
                        fontSize = 13.sp
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        compatibleSectors.forEach { sector ->
                            val isScannedTarget = uiState.remoteNoiseFloor != null && (
                                uiState.selectedRemoteTarget?.sourceDevice?.id == sector.id ||
                                    uiState.selectedRemoteTarget?.ipAddress?.trim() == sector.ipAddress.trim()
                                )
                            val measuredFreqMhz = uiState.remoteNoiseFloor?.currentFrequencyMhz
                            val currentFreqDisplay = if (isScannedTarget && measuredFreqMhz != null) {
                                "$measuredFreqMhz MHz (مقاس حياً)"
                            } else {
                                sector.frequency.ifBlank { "غير محدد" }
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = CyberDarkCardElevated,
                                border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        viewModel.selectSectorFromPicker(sector)
                                    }
                                    .testTag("sector_option_${sector.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Router,
                                            contentDescription = null,
                                            tint = BrandCyanPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = sector.name,
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${sector.ipAddress} • ${sector.vendor.labelArabic} (Port ${sector.managementPort})",
                                                color = Color.LightGray,
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                            Text(
                                                text = "التردد الحالي: $currentFreqDisplay",
                                                color = BrandCyanPrimary,
                                                fontSize = 10.sp
                                            )
                                        }
                                    }
                                    Icon(
                                        imageVector = Icons.Default.Bolt,
                                        contentDescription = null,
                                        tint = SemanticIncomeGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                        if (filteredOutCount > 0) {
                            Text(
                                text = "تم إخفاء $filteredOutCount جهاز يعمل على نطاق تردد مختلف غير متوافق مع ${targetBand.title}.",
                                color = Color(0xFFFFB300),
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissSectorPicker() }) {
                    Text("إغلاق", color = Color.LightGray)
                }
            }
        )
    }

    // 2. Short Direct Confirmation Dialog (used directly in REMOTE_DEVICE mode or after picking a sector in LOCAL_PHONE)
    val confirmPayload = uiState.pendingApplyConfirm
    if (confirmPayload != null) {
        val confirmSector = confirmPayload.device
        val targetCh = confirmPayload.channel
        val targetFreq = confirmPayload.frequencyMhz
        val freqTransitionLine = if (confirmPayload.currentFrequencyMhz != null) {
            "التردد: من ${confirmPayload.currentFrequencyMhz} MHz ⟵ إلى $targetFreq MHz (CH $targetCh)"
        } else {
            "القناة الجديدة: CH $targetCh ($targetFreq MHz)"
        }
        val ifaceLabel = confirmPayload.wirelessInterface.ifBlank { "اكتشاف تلقائي" }
        AlertDialog(
            onDismissRequest = { viewModel.dismissApplyConfirm() },
            containerColor = CyberDarkSurface,
            modifier = Modifier.testTag("dialog_confirm_apply_channel"),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = Color(0xFFFFB300),
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "تأكيد تغيير تردد السيكتور",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "سيُعاد تشغيل الراديو ~5 ثوانٍ وقد ينقطع المشتركون مؤقتاً عند تطبيق التردد الجديد على (${confirmSector.name}).",
                        color = Color(0xFFFFB300),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = "الجهاز: ${confirmSector.name} (${confirmSector.ipAddress})\n" +
                            "النظام: ${confirmSector.vendor.labelArabic}\n" +
                            "الواجهة اللاسلكية: $ifaceLabel\n" +
                            freqTransitionLine,
                        color = Color.LightGray,
                        fontSize = 12.sp
                    )
                    val applyWarning = RegulatoryDomainPolicy.buildApplyWarningArabic(
                        primaryFreqMhz = targetFreq,
                        band = com.example.data.wifi.RfMath.frequencyToBand(targetFreq),
                        widthMhz = uiState.selectedChannelWidthMhz,
                        resolution = uiState.regulatoryResolution
                    )
                    if (!applyWarning.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFFF59E0B).copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.55f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Radar,
                                    contentDescription = null,
                                    tint = Color(0xFFF59E0B),
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = applyWarning,
                                    color = Color(0xFFF59E0B),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.applyChannelToSector(confirmSector, targetCh, targetFreq)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_confirm_apply_channel")
                ) {
                    Text("تأكيد التطبيق الآن", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewModel.dismissApplyConfirm() },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("إلغاء", color = Color.LightGray)
                }
            }
        )
    }

    // 3. Channel Apply Execution / Success / Web + Clipboard Fallback Dialog
    when (val applyState = uiState.channelApplyState) {
        ChannelApplyUiState.Idle -> Unit
        is ChannelApplyUiState.Applying -> {
            AlertDialog(
                onDismissRequest = {},
                containerColor = CyberDarkSurface,
                title = {
                    Text(
                        text = "جاري تطبيق التردد عن بُعد...",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            color = BrandCyanPrimary,
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.5.dp
                        )
                        Text(
                            text = "إرسال القناة ${applyState.channel} (${applyState.frequencyMhz} MHz) إلى ${applyState.deviceName}...",
                            color = Color.LightGray,
                            fontSize = 12.sp
                        )
                    }
                },
                confirmButton = {}
            )
        }
        is ChannelApplyUiState.Success -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissChannelApplyState() },
                containerColor = CyberDarkSurface,
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = SemanticIncomeGreen,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "تم تحديث القناة بنجاح",
                            color = SemanticIncomeGreen,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                },
                text = {
                    Text(
                        text = applyState.messageArabic,
                        color = Color.White,
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { viewModel.dismissChannelApplyState() },
                        colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen)
                    ) {
                        Text("ممتاز", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
        is ChannelApplyUiState.WebFallback -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissChannelApplyState() },
                containerColor = CyberDarkSurface,
                title = {
                    Text(
                        text = "تطبيق عبر المتصفح (وضع احتياطي)",
                        color = Color(0xFFFFB300),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                },
                text = {
                    Text(
                        text = applyState.reasonArabic,
                        color = Color.LightGray,
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(applyState.frequencyCopyText))
                            Toast.makeText(
                                context,
                                "تم نسخ التردد (${applyState.frequencyCopyText} MHz) إلى الحافظة",
                                Toast.LENGTH_SHORT
                            ).show()
                            com.example.ui.screens.RemoteDeviceBrowserLauncher.openDeviceUrl(
                                context = context,
                                rawUrl = applyState.webUrl
                            )
                            viewModel.dismissChannelApplyState()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                        modifier = Modifier.testTag("btn_open_web_fallback")
                    ) {
                        Icon(Icons.Default.Language, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("فتح المتصفح ونسخ التردد", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.dismissChannelApplyState() }) {
                        Text("إغلاق", color = Color.LightGray)
                    }
                }
            )
        }
        is ChannelApplyUiState.Error -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissChannelApplyState() },
                containerColor = CyberDarkSurface,
                title = {
                    Text(
                        text = "تعذر التطبيق التلقائي",
                        color = SemanticExpenseRed,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                },
                text = {
                    Text(
                        text = applyState.messageArabic,
                        color = Color.LightGray,
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(applyState.frequencyCopyText))
                            Toast.makeText(
                                context,
                                "تم نسخ التردد (${applyState.frequencyCopyText} MHz) إلى الحافظة",
                                Toast.LENGTH_SHORT
                            ).show()
                            com.example.ui.screens.RemoteDeviceBrowserLauncher.openDeviceUrl(
                                context = context,
                                rawUrl = applyState.webUrl
                            )
                            viewModel.dismissChannelApplyState()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary)
                    ) {
                        Text("فتح المتصفح ونسخ التردد", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.dismissChannelApplyState() }) {
                        Text("إغلاق", color = Color.LightGray)
                    }
                }
            )
        }
    }

    // 4. AI RF Advisor Dialog
    when (val aiState = uiState.aiRfAdvisorState) {
        AiRfAdvisorUiState.Idle -> Unit
        AiRfAdvisorUiState.Loading -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissAiRfAdvisor() },
                containerColor = CyberDarkSurface,
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("مستشار الترددات بالذكاء الاصطناعي", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(color = BrandCyanPrimary, modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        Text("جاري تحليل طيف الترددات وحساب التداخلات...", color = Color.LightGray, fontSize = 12.sp)
                    }
                },
                confirmButton = {}
            )
        }
        is AiRfAdvisorUiState.Success -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissAiRfAdvisor() },
                containerColor = CyberDarkSurface,
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = BrandCyanPrimary, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("توصية مستشار الذكاء الاصطناعي 🤖", color = BrandCyanPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = aiState.adviceArabic,
                            color = Color.White,
                            fontSize = 13.sp,
                            lineHeight = 20.sp
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { viewModel.dismissAiRfAdvisor() },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary)
                    ) {
                        Text("حسناً", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
        is AiRfAdvisorUiState.Error -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissAiRfAdvisor() },
                containerColor = CyberDarkSurface,
                title = {
                    Text("تعذر التحليل بالذكاء الاصطناعي", color = SemanticExpenseRed, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                },
                text = {
                    Text(aiState.messageArabic, color = Color.LightGray, fontSize = 13.sp)
                },
                confirmButton = {
                    Button(
                        onClick = { viewModel.analyzeSpectrumWithAi() },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary)
                    ) {
                        Text("إعادة المحاولة", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.dismissAiRfAdvisor() }) {
                        Text("إغلاق", color = Color.LightGray)
                    }
                }
            )
        }
    }
    }

    // 5. Quick Edit Dialog for Selected Remote Device
    deviceToQuickEdit?.let { editingDevice ->
        val quickEditSubnets = remember(deepSnapshot, configuredSubnets) {
            buildList {
                deepSnapshot?.routerSubnets?.forEach { add(it) }
                configuredSubnets.map { it.cidr.trim() }.filter { it.contains("/") }.forEach { add(it) }
            }.distinct()
        }
        AddEditDeviceDialog(
            device = editingDevice,
            isCloning = false,
            existingDevices = allNetworkDevices,
            liveRouterOccupancy = deepSnapshot?.liveOccupancyByIp.orEmpty(),
            availableSubnets = quickEditSubnets,
            onSave = { updatedDevice ->
                scope.launch {
                    when (val res = viewModel.saveEditedRemoteDevice(updatedDevice)) {
                        is DeviceSaveResult.Success -> {
                            deviceToQuickEdit = null
                            Toast.makeText(
                                context,
                                "تم تحديث الجهاز '${updatedDevice.name}' ومزامنة قائمة الفحص فوراً",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        is DeviceSaveResult.IpConflict -> {
                            Toast.makeText(
                                context,
                                "تعذر الحفظ: الـ IP مستخدم للجهاز '${res.conflictingDevice.name}'",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        is DeviceSaveResult.LimitReached -> {
                            deviceToQuickEdit = null
                            onNavigateToSubscription()
                        }
                    }
                }
            },
            onDismiss = { deviceToQuickEdit = null }
        )
    }

    // 6. Channel Change History Sheet
    if (showChannelHistorySheet) {
        ChannelChangeHistorySheet(
            records = uiState.channelChangeHistory,
            onDismiss = { showChannelHistorySheet = false },
            onRequestRollback = { rec ->
                showChannelHistorySheet = false
                pendingRollbackRecord = rec
            }
        )
    }

    // 7. Safe Rollback Confirmation Dialog (PrivateIpGuard + DFS notice)
    pendingRollbackRecord?.let { rollbackRec ->
        SafeRollbackConfirmDialog(
            record = rollbackRec,
            onConfirmRollback = {
                val targetRec = rollbackRec
                pendingRollbackRecord = null
                viewModel.rollbackChannelChange(targetRec)
            },
            onDismiss = { pendingRollbackRecord = null }
        )
    }

    // 8. Disruptive Deep Spectrum Scan Confirmation Gate (requires typing "أوافق")
    if (uiState.showDisruptiveScanConfirmDialog) {
        val target = uiState.selectedRemoteTarget
        DisruptiveSpectrumScanConfirmDialog(
            targetName = target?.displayName ?: "الجهاز المحدد",
            interfaceName = uiState.selectedRemoteInterface.ifBlank { target?.preferredInterface.orEmpty() },
            vendor = target?.vendor ?: com.example.data.network.DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            initialIncludeNeighborScan = uiState.includeNeighborScan,
            initialIncludeSpectralScan = uiState.includeSpectralScan,
            onConfirm = { includeNeighbor, includeSpectral ->
                viewModel.confirmDeepDisruptiveScan(
                    includeNeighborScan = includeNeighbor,
                    includeSpectralScan = includeSpectral
                )
            },
            onDismiss = { viewModel.dismissDeepDisruptiveScanDialog() }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccessPointCard(
    ap: WifiAccessPoint,
    isSelected: Boolean,
    vendorName: String?,
    interferenceRelation: WifiSpectrumViewModel.Companion.ApInterferenceRelation,
    isMikrotikOccupancyMarker: Boolean,
    onSelectForMeter: () -> Unit
) {
    val signalColor = when {
        ap.rssiDbm >= -55 -> SemanticIncomeGreen
        ap.rssiDbm >= -70 -> BrandCyanPrimary
        ap.rssiDbm >= -82 -> Color(0xFFFFB300)
        else -> SemanticExpenseRed
    }
    val borderColor = when {
        isSelected -> signalColor
        isMikrotikOccupancyMarker -> Color(0xFFF59E0B).copy(alpha = 0.45f)
        else -> BrandCyanPrimary.copy(alpha = 0.15f)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelectForMeter() }
            .testTag("card_ap_${ap.bssid.replace(":", "")}"),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) CyberDarkCardElevated.copy(alpha = 0.9f) else CyberDarkCardElevated
        ),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (isMikrotikOccupancyMarker) Color(0xFFF59E0B).copy(alpha = 0.15f)
                                else signalColor.copy(alpha = 0.15f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isMikrotikOccupancyMarker) Icons.Default.Sensors else Icons.Default.Wifi,
                            contentDescription = null,
                            tint = if (isMikrotikOccupancyMarker) Color(0xFFF59E0B) else signalColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = ap.displaySsid,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = if (ap.securityType == WifiSecurityType.OPEN) Icons.Default.LockOpen else Icons.Default.Lock,
                                contentDescription = null,
                                tint = if (ap.securityType == WifiSecurityType.OPEN) Color(0xFFFFB300) else BrandCyanPrimary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Text(
                            text = if (vendorName != null) "${ap.bssid} • $vendorName" else ap.bssid,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // RSSI & Signal Indicator (fixes L6 & M8)
                Column(horizontalAlignment = Alignment.End) {
                    if (ap.hasMeasuredRssi) {
                        Text(
                            text = "${ap.rssiDbm} dBm",
                            fontWeight = FontWeight.Black,
                            fontSize = 14.sp,
                            color = signalColor
                        )
                        Text(
                            text = "${ap.signalPercent}% مؤشر إشارة",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = "إشارة غير متوفرة",
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = Color.LightGray
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Wrapping Badges + Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    ApBadge(text = "القناة ${ap.channel}", color = BrandCyanPrimary)
                    ApBadge(text = "${ap.frequencyMhz} MHz", color = Color(0xFF80D8FF))
                    ApBadge(text = "${ap.channelWidthMhz} MHz", color = Color(0xFFB388FF))
                    if (ap.isStale) {
                        ApBadge(text = "قديمة (${(ap.ageMs / 1000L)}ث)", color = SemanticExpenseRed)
                    }
                    if (isMikrotikOccupancyMarker) {
                        ApBadge(text = "قياس إشغال MikroTik", color = Color(0xFFF59E0B))
                    } else {
                        ApBadge(text = ap.securityType.displayName, color = Color(0xFFFFAB40))
                    }
                    if (!vendorName.isNullOrBlank()) {
                        ApBadge(text = vendorName, color = Color(0xFF4DD0E1))
                    }
                    if (interferenceRelation == WifiSpectrumViewModel.Companion.ApInterferenceRelation.CO_CHANNEL) {
                        ApBadge(text = interferenceRelation.labelAr, color = SemanticExpenseRed)
                    } else if (interferenceRelation == WifiSpectrumViewModel.Companion.ApInterferenceRelation.ADJACENT) {
                        ApBadge(text = interferenceRelation.labelAr, color = Color(0xFFF59E0B))
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Button(
                    onClick = onSelectForMeter,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isSelected) signalColor else CyberDarkSurface
                    ),
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = 32.dp)
                        .testTag("btn_select_meter_${ap.bssid.replace(":", "")}")
                ) {
                    Text(
                        text = if (isSelected) "الموجه نشط" else "توجيه الإشارة",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) Color.Black else BrandCyanPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun ApBadge(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = color.copy(alpha = 0.12f),
        border = androidx.compose.foundation.BorderStroke(0.5.dp, color.copy(alpha = 0.4f))
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
