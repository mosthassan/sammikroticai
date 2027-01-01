package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.DeviceSaveResult
import com.example.data.network.DeviceStatus
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterNeighborDevice
import com.example.data.network.VlanTelemetrySnapshot
import com.example.domain.network.DeviceOutageWatchdog
import com.example.domain.network.DeviceSortOption
import com.example.domain.network.DeviceSortingAndSearch
import com.example.domain.network.NetworkDeviceCatalog
import com.example.ui.components.AddEditDeviceDialog
import com.example.ui.components.DeviceCloudSyncStatusBar
import com.example.ui.components.DeviceItemCard
import com.example.ui.components.DeviceJsonBackupDialog
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkDevicesScreen(
    networkRepository: NetworkRepository,
    onNavigateBack: (() -> Unit)? = null,
    onOpenSpectrumForDevice: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val devices by networkRepository.devices.collectAsState()
    val arpDevices by networkRepository.arpDiscoveredDevices.collectAsState()
    val neighbors by networkRepository.neighbors.collectAsState()
    val deepDiscoverySnapshot by networkRepository.deepDiscoverySnapshot.collectAsState()
    val pingSweepProgress by networkRepository.pingSweepProgress.collectAsState()
    val cloudSyncState by networkRepository.cloudSyncState.collectAsState()
    val configuredSubnets by networkRepository.subnets.collectAsState()
    val networkConfig by networkRepository.config.collectAsState()
    val activeRouterHost by networkRepository.activeRouterHost.collectAsState()
    val isRouterReachable by networkRepository.isRouterReachable.collectAsState()
    val lastSyncTimeText by networkRepository.lastSyncTimeText.collectAsState()
    val pingProgress by networkRepository.pingProgress.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var selectedStatusFilter by remember { mutableStateOf<DeviceStatus?>(null) }
    var selectedSortOption by remember { mutableStateOf(DeviceSortOption.IP_ASC) }
    var showSortMenu by remember { mutableStateOf(false) }
    var activeSubTab by remember { mutableIntStateOf(0) } // 0: Monitored, 1: Deep Discovery, 2: Neighbors, 3: VLANs
    var isPingingAll by remember { mutableStateOf(false) }

    var isLoadingDeep by remember { mutableStateOf(false) }
    var deepErrorMessage by remember { mutableStateOf<String?>(null) }
    var isLoadingNeighbors by remember { mutableStateOf(false) }
    var neighborsErrorMessage by remember { mutableStateOf<String?>(null) }
    var vlanSnapshot by remember { mutableStateOf<VlanTelemetrySnapshot?>(networkRepository.getCachedVlanTelemetryIfFresh()) }
    var isLoadingVlans by remember { mutableStateOf(false) }
    var vlansErrorMessage by remember { mutableStateOf<String?>(null) }

    var isAddingDevice by remember { mutableStateOf(false) }
    var deviceToEdit by remember { mutableStateOf<NetworkDevice?>(null) }
    var isCloningDevice by remember { mutableStateOf(false) }
    var isPreFilledNewDevice by remember { mutableStateOf(false) }
    var deviceToDelete by remember { mutableStateOf<NetworkDevice?>(null) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var showLimitDialog by remember { mutableStateOf(false) }
    var showWatchdogSheet by remember { mutableStateOf(false) }
    val licenseManager = remember { com.example.util.LicenseManager.getInstance(context) }

    val watchdogConfig by DeviceOutageWatchdog.config.collectAsState()
    val watchdogSummary by DeviceOutageWatchdog.summary.collectAsState()
    val watchdogTargetStates by DeviceOutageWatchdog.targetStates.collectAsState()

    LaunchedEffect(Unit) {
        DeviceOutageWatchdog.ensureLoaded(context)
    }

    if (onNavigateBack != null) {
        BackHandler { onNavigateBack() }
    }

    fun triggerRefreshNeighbors() {
        if (isLoadingNeighbors) return
        scope.launch {
            isLoadingNeighbors = true
            neighborsErrorMessage = null
            val res = networkRepository.refreshNeighborsFromRouter()
            res.onFailure { err ->
                neighborsErrorMessage = err.localizedMessage ?: "تعذر جلب قائمة الجيران من الراوتر"
            }
            isLoadingNeighbors = false
        }
    }

    fun triggerRefreshDeepDiscovery() {
        if (isLoadingDeep) return
        scope.launch {
            isLoadingDeep = true
            isLoadingNeighbors = true
            deepErrorMessage = null
            neighborsErrorMessage = null
            val res = networkRepository.refreshDeepDiscovery()
            res.onFailure { err ->
                val msg = err.localizedMessage ?: "تعذر تنفيذ الاكتشاف العميق من الراوتر"
                deepErrorMessage = msg
                neighborsErrorMessage = msg
            }
            isLoadingDeep = false
            isLoadingNeighbors = false
        }
    }

    fun triggerRefreshVlans(forceRefresh: Boolean = false) {
        if (isLoadingVlans) return
        scope.launch {
            isLoadingVlans = true
            vlansErrorMessage = null
            networkRepository.fetchVlanTelemetry(forceRefresh = forceRefresh)
                .onSuccess { snap ->
                    vlanSnapshot = snap
                }
                .onFailure { err ->
                    vlansErrorMessage = err.localizedMessage ?: "تعذر جلب بيانات الفيلانات من الراوتر"
                }
            isLoadingVlans = false
        }
    }

    fun triggerRefreshDiscovery() {
        triggerRefreshDeepDiscovery()
        if (activeSubTab == 3) {
            triggerRefreshVlans(forceRefresh = true)
        }
    }

    LaunchedEffect(Unit) {
        triggerRefreshDeepDiscovery()
    }

    LaunchedEffect(activeSubTab) {
        if ((activeSubTab == 1 || activeSubTab == 2) && deepDiscoverySnapshot == null && !isLoadingDeep) {
            triggerRefreshDeepDiscovery()
        } else if (activeSubTab == 3) {
            triggerRefreshVlans(forceRefresh = false)
        }
    }

    val totalCount = devices.size
    val onlineCount = remember(devices) { devices.count { it.status == DeviceStatus.ONLINE } }
    val warningCount = remember(devices) { devices.count { it.status == DeviceStatus.WARNING } }
    val offlineCount = remember(devices) { devices.count { it.status == DeviceStatus.OFFLINE } }
    val uncheckedCount = remember(devices) { devices.count { it.status == DeviceStatus.UNCHECKED } }

    val filteredDevices = remember(devices, searchQuery, selectedStatusFilter, selectedSortOption) {
        DeviceSortingAndSearch.filterAndSortNetworkDevices(
            devices = devices,
            query = searchQuery,
            statusFilter = selectedStatusFilter,
            sortOption = selectedSortOption
        )
    }

    val filteredArp = remember(arpDevices, searchQuery, selectedSortOption) {
        DeviceSortingAndSearch.filterAndSortNetworkDevices(
            devices = arpDevices,
            query = searchQuery,
            sortOption = selectedSortOption
        )
    }

    val filteredNeighbors = remember(neighbors, searchQuery, selectedSortOption) {
        val matched = neighbors.filter { n ->
            searchQuery.isBlank() ||
                n.identity.contains(searchQuery, ignoreCase = true) ||
                n.ipAddress.contains(searchQuery, ignoreCase = true) ||
                n.macAddress.contains(searchQuery, ignoreCase = true) ||
                n.platform.contains(searchQuery, ignoreCase = true) ||
                n.board.contains(searchQuery, ignoreCase = true) ||
                n.interfaceName.contains(searchQuery, ignoreCase = true)
        }
        DeviceSortingAndSearch.sortNeighbors(matched, selectedSortOption)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CyberDarkCanvas)
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        // Top Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                if (onNavigateBack != null) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("btn_back_network_devices")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع",
                            tint = Color.White
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0F1E36)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Router,
                        contentDescription = null,
                        tint = MikroTikCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "مراقبة الأجهزة",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimaryDark
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(Icons.Default.WifiTethering, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(14.dp))
                    }
                    Text(
                        text = "الراوتر النشط: ${activeRouterHost.ifBlank { "غير محدد" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondaryDark,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { triggerRefreshDiscovery() },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("btn_refresh_devices_discovery")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "تحديث الجيران و ARP من الراوتر",
                        tint = MikroTikCyan
                    )
                }

                val syncColor = when {
                    cloudSyncState.isSyncing -> MikroTikCyan
                    cloudSyncState.isCloudSynced -> StatusOnline
                    else -> TextSecondaryDark
                }
                Surface(
                    color = Color(0xFF0C243C),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, syncColor.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .clickable(enabled = !cloudSyncState.isSyncing) {
                            scope.launch {
                                networkRepository.syncDevicesToCloudNow()
                                    .onSuccess { msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    }
                                    .onFailure { err ->
                                        Toast.makeText(context, err.localizedMessage ?: "تعذرت المزامنة السحابية", Toast.LENGTH_LONG).show()
                                    }
                            }
                        }
                        .testTag("btn_cloud_sync_devices")
                ) {
                    Text(
                        text = if (cloudSyncState.isSyncing) "مزامنة..." else if (cloudSyncState.isCloudSynced) "سحابي ✓" else "مزامنة",
                        color = syncColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                val pillColor = when (isRouterReachable) {
                    true -> StatusOnline
                    false -> SemanticExpenseRed
                    null -> MikroTikCyan
                }
                val pillLabel = when (isRouterReachable) {
                    true -> "متصل"
                    false -> "غير متصل"
                    null -> "جاهز"
                }

                Surface(
                    color = Color(0xFF0C243C),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, pillColor.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(pillColor))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(pillLabel, color = TextPrimaryDark, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        DeviceCloudSyncStatusBar(
            cloudSyncState = cloudSyncState,
            isRouterReachable = isRouterReachable,
            activeRouterHost = activeRouterHost,
            lastSyncTimeText = lastSyncTimeText,
            onRetrySync = {
                scope.launch { networkRepository.syncDevicesToCloudNow() }
            }
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Search Bar + Quick Numeric IPv4 Sort Menu
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .weight(1f)
                    .testTag("search_device_input"),
                placeholder = {
                    Text(
                        "بحث بالاسم، IP، الموديل، MAC، أو البرج",
                        color = TextMutedDark,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(20.dp))
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.testTag("btn_clear_device_search")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "مسح", tint = TextMutedDark, modifier = Modifier.size(18.dp))
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = CyberDarkCardElevated,
                    unfocusedContainerColor = CyberDarkCardElevated,
                    focusedBorderColor = MikroTikCyan,
                    unfocusedBorderColor = CyberBorder,
                    focusedTextColor = TextPrimaryDark,
                    unfocusedTextColor = TextPrimaryDark
                ),
                singleLine = true
            )

            Box {
                Surface(
                    color = CyberDarkCardElevated,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .heightIn(min = 52.dp)
                        .clickable { showSortMenu = true }
                        .testTag("btn_sort_network_devices")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SwapVert,
                            contentDescription = "فرز الأجهزة",
                            tint = MikroTikCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = selectedSortOption.shortLabelAr,
                            color = TextPrimaryDark,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Icon(
                            imageVector = Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = TextSecondaryDark,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false },
                    containerColor = CyberDarkCardElevated
                ) {
                    DeviceSortOption.entries.forEach { option ->
                        val active = option == selectedSortOption
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.labelAr,
                                    color = if (active) MikroTikCyan else TextPrimaryDark,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 12.sp
                                )
                            },
                            trailingIcon = {
                                if (active) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = MikroTikCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            },
                            onClick = {
                                selectedSortOption = option
                                showSortMenu = false
                            }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Status Summary Counters Row: [الكل] [متصل] [بلا رد] [خطأ] [لم يُفحص]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusCounterChip(
                label = "الكل",
                count = totalCount,
                color = MikroTikCyan,
                isSelected = selectedStatusFilter == null,
                onClick = { selectedStatusFilter = null },
                modifier = Modifier.weight(1f)
            )
            StatusCounterChip(
                label = "متصل",
                count = onlineCount,
                color = StatusOnline,
                isSelected = selectedStatusFilter == DeviceStatus.ONLINE,
                onClick = { selectedStatusFilter = if (selectedStatusFilter == DeviceStatus.ONLINE) null else DeviceStatus.ONLINE },
                modifier = Modifier.weight(1f)
            )
            StatusCounterChip(
                label = "بلا رد",
                count = warningCount,
                color = SemanticExpenseRed,
                isSelected = selectedStatusFilter == DeviceStatus.WARNING,
                onClick = { selectedStatusFilter = if (selectedStatusFilter == DeviceStatus.WARNING) null else DeviceStatus.WARNING },
                modifier = Modifier.weight(1f)
            )
            StatusCounterChip(
                label = "خطأ",
                count = offlineCount,
                color = StatusOffline,
                isSelected = selectedStatusFilter == DeviceStatus.OFFLINE,
                onClick = { selectedStatusFilter = if (selectedStatusFilter == DeviceStatus.OFFLINE) null else DeviceStatus.OFFLINE },
                modifier = Modifier.weight(1f)
            )
            StatusCounterChip(
                label = "لم يُفحص",
                count = uncheckedCount,
                color = Color(0xFF94A3B8),
                isSelected = selectedStatusFilter == DeviceStatus.UNCHECKED,
                onClick = { selectedStatusFilter = if (selectedStatusFilter == DeviceStatus.UNCHECKED) null else DeviceStatus.UNCHECKED },
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutageWatchdogStatusCard(
            config = watchdogConfig,
            summary = watchdogSummary,
            onOpenSettings = { showWatchdogSheet = true }
        )

        Spacer(modifier = Modifier.height(8.dp))

        // 4 Tabs: Monitored Devices | ARP Discovered | Neighbors | VLANs & APs
        TabRow(
            selectedTabIndex = activeSubTab,
            containerColor = CyberDarkCardElevated,
            contentColor = Color.White,
            indicator = { tabPositions ->
                TabRowDefaults.SecondaryIndicator(
                    Modifier.tabIndicatorOffset(tabPositions[activeSubTab]),
                    color = MikroTikCyan,
                    height = 2.5.dp
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .border(BorderStroke(1.dp, CyberBorder), RoundedCornerShape(10.dp))
        ) {
            Tab(
                selected = activeSubTab == 0,
                onClick = { activeSubTab = 0 },
                modifier = Modifier.testTag("tab_monitored_devices"),
                text = {
                    Text(
                        "الأجهزة\n(${filteredDevices.size})",
                        fontWeight = if (activeSubTab == 0) FontWeight.Bold else FontWeight.Medium,
                        color = if (activeSubTab == 0) MikroTikCyan else TextSecondaryDark,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2
                    )
                }
            )
            Tab(
                selected = activeSubTab == 1,
                onClick = { activeSubTab = 1 },
                modifier = Modifier.testTag("tab_deep_discovery"),
                text = {
                    val badgeCount = deepDiscoverySnapshot?.infraCandidateCount ?: arpDevices.size
                    Text(
                        "اكتشاف عميق\n($badgeCount)",
                        fontWeight = if (activeSubTab == 1) FontWeight.Bold else FontWeight.Medium,
                        color = if (activeSubTab == 1) MikroTikCyan else TextSecondaryDark,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2
                    )
                }
            )
            Tab(
                selected = activeSubTab == 2,
                onClick = { activeSubTab = 2 },
                modifier = Modifier.testTag("tab_network_neighbors"),
                text = {
                    Text(
                        "الجيران\n(${neighbors.size})",
                        fontWeight = if (activeSubTab == 2) FontWeight.Bold else FontWeight.Medium,
                        color = if (activeSubTab == 2) MikroTikCyan else TextSecondaryDark,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2
                    )
                }
            )
            Tab(
                selected = activeSubTab == 3,
                onClick = { activeSubTab = 3 },
                modifier = Modifier.testTag("tab_vlan_monitor"),
                text = {
                    Text(
                        "الفيلانات والأكسسات\n(${vlanSnapshot?.vlans?.size ?: 0})",
                        fontWeight = if (activeSubTab == 3) FontWeight.Bold else FontWeight.Medium,
                        color = if (activeSubTab == 3) Color(0xFFA855F7) else TextSecondaryDark,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2
                    )
                }
            )
        }

        if (isPingingAll ||
            (activeSubTab == 1 && isLoadingDeep) ||
            (activeSubTab == 2 && isLoadingNeighbors) ||
            (activeSubTab == 3 && isLoadingVlans)
        ) {
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                color = MikroTikCyan,
                trackColor = Color(0xFF0F1E36)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Main List Content
        Box(modifier = Modifier.weight(1f)) {
            when (activeSubTab) {
                0 -> {
                    if (filteredDevices.isEmpty()) {
                        EmptyDevicesPlaceholder(
                            icon = Icons.Default.Router,
                            message = "لا توجد أجهزة مطابقة للتصفية"
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 8.dp)
                        ) {
                            itemsIndexed(filteredDevices, key = { index, item -> safeLazyKey(item.id, index) }) { _, dev ->
                                DeviceItemCard(
                                    device = dev,
                                    onEdit = { deviceToEdit = dev; isCloningDevice = false },
                                    onClone = {
                                        if (!licenseManager.canCreateDevice(devices.size)) {
                                            showLimitDialog = true
                                        } else {
                                            deviceToEdit = dev
                                            isCloningDevice = true
                                        }
                                    },
                                    onDelete = { deviceToDelete = dev },
                                    onPing = {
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
                                    onOpenInBrowser = {
                                        RemoteDeviceBrowserLauncher.openDevice(
                                            context = context,
                                            deviceName = dev.name,
                                            ipAddress = dev.ipAddress,
                                            webPort = dev.webManagementPort,
                                            username = dev.credentials,
                                            password = dev.password
                                        )
                                    },
                                    onOpenSpectrum = onOpenSpectrumForDevice?.let { cb -> { cb(dev.id) } }
                                )
                            }
                        }
                    }
                }

                1 -> {
                    DeepDiscoveryTabSection(
                        snapshot = deepDiscoverySnapshot,
                        isLoading = isLoadingDeep,
                        errorMessage = deepErrorMessage,
                        searchQuery = searchQuery,
                        configuredSubnets = configuredSubnets,
                        approvedSubnet = networkConfig.approvedSubnet,
                        pingSweepProgress = pingSweepProgress,
                        onRefresh = { triggerRefreshDeepDiscovery() },
                        onStartPingSweep = { cidr ->
                            scope.launch {
                                val res = networkRepository.runManagementSubnetPingSweep(cidr)
                                res.onSuccess { snap ->
                                    Toast.makeText(
                                        context,
                                        "اكتمل مسح الرنج: ${snap.infraCandidateCount} جهاز بنية تحتية • ${snap.hiddenBehindNanoCount} خلف نانو",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }.onFailure { err ->
                                    Toast.makeText(
                                        context,
                                        err.localizedMessage ?: "تعذر تنفيذ مسح الرنج",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        },
                        onCancelPingSweep = { networkRepository.cancelPingSweep() },
                        onDocumentCandidate = { candidate ->
                            if (!licenseManager.canCreateDevice(devices.size)) {
                                showLimitDialog = true
                            } else {
                                deviceToEdit = candidate.toPreFilledNetworkDevice()
                                isCloningDevice = false
                                isPreFilledNewDevice = true
                                isAddingDevice = true
                            }
                        },
                        onOpenInBrowser = { ip ->
                            RemoteDeviceBrowserLauncher.openDevice(
                                context = context,
                                deviceName = ip,
                                ipAddress = ip
                            )
                        }
                    )
                }

                2 -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        DiscoveryHeaderBar(
                            icon = Icons.Default.Sensors,
                            text = if (isLoadingNeighbors) {
                                "جاري جلب جيران الشبكة من الراوتر (/ip/neighbor/print)..."
                            } else {
                                "${filteredNeighbors.size} جهاز مجاور مكتشف عبر /ip/neighbor/print"
                            },
                            onRefresh = { triggerRefreshNeighbors() }
                        )

                        if (neighborsErrorMessage != null) {
                            DiscoveryErrorBanner(
                                message = neighborsErrorMessage.orEmpty(),
                                onRetry = { triggerRefreshNeighbors() }
                            )
                        }

                        if (filteredNeighbors.isEmpty() && !isLoadingNeighbors) {
                            EmptyDevicesPlaceholder(
                                icon = Icons.Default.Sensors,
                                message = "لم يتم اكتشاف جيران عبر Neighbor Discovery حالياً. اضغط تحديث للفحص من الراوتر."
                            )
                        } else {
                            val annotatedNeighbors = remember(filteredNeighbors, devices) {
                                NetworkDeviceCatalog.annotateNeighbors(filteredNeighbors, devices)
                            }
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 8.dp)
                            ) {
                                itemsIndexed(annotatedNeighbors, key = { index, item -> safeLazyKey(item.neighbor.id, index) }) { _, annotated ->
                                    val neighbor = annotated.neighbor
                                    val registeredDevice = annotated.registeredDevice
                                    NeighborDiscoveredCard(
                                        neighbor = neighbor,
                                        isAlreadyMonitored = annotated.isRegistered,
                                        registeredDevice = registeredDevice,
                                        onAddToMonitor = {
                                            scope.launch {
                                                when (val result = networkRepository.importFromNeighbor(neighbor)) {
                                                    is DeviceSaveResult.Success -> {
                                                        val toastText = if (registeredDevice != null) {
                                                            "تم تحديث الحالة الحية للجهاز (${result.device.name}) دون فقدان بياناته"
                                                        } else {
                                                            "تمت إضافة (${neighbor.identity}) إلى الأجهزة المراقبة بنجاح"
                                                        }
                                                        Toast.makeText(
                                                            context,
                                                            toastText,
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                    is DeviceSaveResult.IpConflict -> {
                                                        Toast.makeText(
                                                            context,
                                                            "تنبيه تضارب IP: العنوان ${neighbor.ipAddress} مسجل مسبقاً (${result.conflictingDevice.name})",
                                                            Toast.LENGTH_LONG
                                                        ).show()
                                                    }
                                                    is DeviceSaveResult.LimitReached -> {
                                                        showLimitDialog = true
                                                    }
                                                }
                                            }
                                        },
                                        onOpenInBrowser = {
                                            if (neighbor.ipAddress.isBlank()) {
                                                Toast.makeText(context, "لا يملك هذا الجهاز عنوان IP لفتحه بالمتصفح", Toast.LENGTH_SHORT).show()
                                            } else {
                                                RemoteDeviceBrowserLauncher.openDevice(
                                                    context = context,
                                                    deviceName = neighbor.identity.ifBlank { neighbor.ipAddress },
                                                    ipAddress = neighbor.ipAddress
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    VlanMonitorTabSection(
                        snapshot = vlanSnapshot,
                        isLoading = isLoadingVlans,
                        errorMessage = vlansErrorMessage,
                        searchQuery = searchQuery,
                        networkRepository = networkRepository,
                        onRefreshRequested = { force -> triggerRefreshVlans(forceRefresh = force) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Bottom Action Dock with navigationBarsPadding()
        Surface(
            color = CyberDarkSurface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, CyberBorder),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .testTag("network_devices_bottom_dock")
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = if (isPingingAll) MikroTikCyan else StatusOnline,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        val progress = pingProgress
                        Text(
                            text = when {
                                isPingingAll && progress != null -> "جاري الفحص عبر الراوتر (${progress.first}/${progress.second})..."
                                isPingingAll -> "جاري فحص جميع الأجهزة..."
                                else -> "جاهز للفحص الفعلي"
                            },
                            color = if (isPingingAll) MikroTikCyan else StatusOnline,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Text(
                        text = "آخر فحص: $lastSyncTimeText",
                        color = TextMutedDark,
                        fontSize = 10.sp
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (!isPingingAll) {
                                isPingingAll = true
                                scope.launch {
                                    val summary = networkRepository.pingAllDevices()
                                    isPingingAll = false
                                    val msg = if (summary.routerError != null) {
                                        summary.routerError
                                    } else {
                                        "اكتمل الفحص: ${summary.onlineCount} متصل • ${summary.noResponseCount} بلا رد • ${summary.errorCount} خطأ"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        enabled = !isPingingAll && devices.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F766E)),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_ping_all_devices")
                    ) {
                        Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("فحص الجميع", fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = { showBackupDialog = true },
                        border = BorderStroke(1.dp, CyberBorder),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_import_export_devices")
                    ) {
                        Icon(Icons.Default.SwapVert, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("استيراد الأجهزة", color = TextPrimaryDark, fontSize = 11.sp, maxLines = 1)
                    }

                    Button(
                        onClick = {
                            if (!licenseManager.canCreateDevice(devices.size)) {
                                showLimitDialog = true
                            } else {
                                deviceToEdit = null
                                isCloningDevice = false
                                isAddingDevice = true
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MikroTikPrimary),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_add_device_main")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("إضافة جهاز", fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
    }

    // Dialogs
    if (isAddingDevice || deviceToEdit != null) {
        val availableSubnetCidrs = remember(deepDiscoverySnapshot, configuredSubnets, networkConfig) {
            buildList {
                deepDiscoverySnapshot?.routerSubnets?.forEach { add(it) }
                configuredSubnets.map { it.cidr.trim() }.filter { it.contains("/") }.forEach { add(it) }
                if (networkConfig.approvedSubnet.contains("/")) add(networkConfig.approvedSubnet.trim())
            }.distinct()
        }
        AddEditDeviceDialog(
            device = deviceToEdit,
            isCloning = isCloningDevice,
            isPreFilledNew = isPreFilledNewDevice,
            existingDevices = devices,
            liveRouterOccupancy = deepDiscoverySnapshot?.liveOccupancyByIp.orEmpty(),
            availableSubnets = availableSubnetCidrs,
            onDismiss = {
                isAddingDevice = false
                deviceToEdit = null
                isCloningDevice = false
                isPreFilledNewDevice = false
            },
            onSave = { updated ->
                scope.launch {
                    when (val result = networkRepository.addOrUpdateDevice(updated)) {
                        is DeviceSaveResult.Success -> {
                            isAddingDevice = false
                            deviceToEdit = null
                            isCloningDevice = false
                            isPreFilledNewDevice = false
                            Toast.makeText(context, "تم حفظ وتوثيق الجهاز (${updated.name}) بنجاح", Toast.LENGTH_SHORT).show()
                        }
                        is DeviceSaveResult.IpConflict -> {
                            Toast.makeText(context, "خطأ: عنوان الـ IP مستخدم مسبقاً (${result.conflictingDevice.name})", Toast.LENGTH_LONG).show()
                        }
                        is DeviceSaveResult.LimitReached -> {
                            showLimitDialog = true
                        }
                    }
                }
            }
        )
    }

    if (deviceToDelete != null) {
        AlertDialog(
            onDismissRequest = { deviceToDelete = null },
            title = { Text("تأكيد حذف الجهاز") },
            text = { Text("هل أنت متأكد من حذف الجهاز (${deviceToDelete?.name}) من قائمة المراقبة؟") },
            confirmButton = {
                Button(
                    onClick = {
                        val id = deviceToDelete?.id
                        if (id != null) {
                            scope.launch { networkRepository.deleteDevice(id) }
                        }
                        deviceToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed)
                ) {
                    Text("حذف")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { deviceToDelete = null }) {
                    Text("إلغاء")
                }
            }
        )
    }

    if (showBackupDialog) {
        DeviceJsonBackupDialog(
            devices = devices,
            onImport = { json ->
                scope.launch {
                    networkRepository.importDevicesFromJson(json)
                }
            },
            onImportWithReport = { json ->
                networkRepository.importDevicesFromJsonWithReport(json)
            },
            onDismissRequest = { showBackupDialog = false }
        )
    }

    if (showLimitDialog) {
        AlertDialog(
            onDismissRequest = { showLimitDialog = false },
            title = { Text("حد الخطة المجانية", fontWeight = FontWeight.Bold) },
            text = { Text(com.example.domain.subscription.SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR) },
            confirmButton = {
                Button(onClick = { showLimitDialog = false }) {
                    Text("حسناً")
                }
            }
        )
    }

    if (showWatchdogSheet) {
        DeviceOutageWatchdogSheet(
            config = watchdogConfig,
            summary = watchdogSummary,
            targetStates = watchdogTargetStates,
            devices = devices,
            onRunManualCheck = {
                scope.launch {
                    val result = DeviceOutageWatchdog.runWatchdogCycle(context, forceManual = true)
                    val msg = result.lastError ?: "اكتمل فحص البنية التحتية: ${result.watchedInfraCount} جهاز مراقب • ${result.activeOutageCount} انقطاع"
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { showWatchdogSheet = false }
        )
    }
}

@Composable
private fun DiscoveryHeaderBar(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    onRefresh: () -> Unit
) {
    Surface(
        color = Color(0xFF0C243C),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Color(0xFF1E3A5F)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(icon, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = text,
                    color = TextPrimaryDark,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.size(36.dp)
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
}

@Composable
private fun DiscoveryErrorBanner(
    message: String,
    onRetry: () -> Unit
) {
    Surface(
        color = SemanticExpenseRed.copy(alpha = 0.14f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = message,
                    color = TextPrimaryDark,
                    fontSize = 11.sp
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            OutlinedButton(
                onClick = onRetry,
                border = BorderStroke(1.dp, SemanticExpenseRed),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("إعادة المحاولة", color = SemanticExpenseRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun EmptyDevicesPlaceholder(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    message: String
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(24.dp)
        ) {
            Icon(icon, contentDescription = null, tint = TextMutedDark, modifier = Modifier.size(46.dp))
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message,
                color = TextSecondaryDark,
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun StatusCounterChip(
    label: String,
    count: Int,
    color: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (isSelected) color.copy(alpha = 0.2f) else CyberDarkCardElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (isSelected) color else CyberBorder),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = count.toString(),
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = if (isSelected) color else TextPrimaryDark
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                fontSize = 10.sp,
                color = if (isSelected) color else TextSecondaryDark,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
fun ArpDiscoveredCard(
    device: NetworkDevice,
    isAlreadyMonitored: Boolean,
    onAddToList: () -> Unit,
    onOpenInBrowser: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, CyberBorder),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = device.name,
                    color = TextPrimaryDark,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f)
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (device.arpStatusText.isNotBlank()) {
                        Surface(
                            color = StatusOnline.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, StatusOnline.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = device.arpStatusText,
                                color = StatusOnline,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Surface(
                        color = Color(0xFF0F1E36),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, Color(0xFF1E3A5F))
                    ) {
                        Text(
                            text = device.interfaceName,
                            color = MikroTikCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                color = Color(0xFF0F172A),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, Color(0xFF1E293B)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "IP: ${device.ipAddress}",
                        color = MikroTikCyan,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "MAC: ${device.macAddress.ifBlank { "-" }}",
                            color = TextSecondaryDark,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        if (device.macAddress.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(device.macAddress))
                                    Toast.makeText(context, "تم نسخ MAC: ${device.macAddress}", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "نسخ MAC", tint = MikroTikCyan, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenInBrowser,
                    border = BorderStroke(1.dp, Color(0xFF0369A1)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(0.45f)
                        .heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Language, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("فتح بالمتصفح", fontSize = 11.sp, color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                }

                Button(
                    onClick = onAddToList,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isAlreadyMonitored) Color(0xFF334155) else Color(0xFF0284C7)
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(0.55f)
                        .heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = if (isAlreadyMonitored) Icons.Default.CheckCircle else Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (isAlreadyMonitored) "مضاف مسبقاً" else "إضافة للمراقبة",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun NeighborDiscoveredCard(
    neighbor: RouterNeighborDevice,
    isAlreadyMonitored: Boolean,
    registeredDevice: NetworkDevice? = null,
    onAddToMonitor: () -> Unit,
    onOpenInBrowser: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("neighbor_card_${neighbor.id}"),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(
            width = 1.dp,
            color = if (isAlreadyMonitored) StatusOnline.copy(alpha = 0.45f) else CyberBorder
        ),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Identity + Registered Badge + Interface Badge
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
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MikroTikCyan.copy(alpha = 0.14f))
                            .border(BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.35f)), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Sensors, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = neighbor.identity,
                                color = TextPrimaryDark,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (isAlreadyMonitored) {
                                Surface(
                                    color = StatusOnline.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, StatusOnline.copy(alpha = 0.55f)),
                                    modifier = Modifier.testTag("badge_neighbor_registered_${neighbor.id}")
                                ) {
                                    Text(
                                        text = "مسجَّل",
                                        color = StatusOnline,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        if (registeredDevice != null && registeredDevice.name.isNotBlank() && registeredDevice.name != neighbor.identity) {
                            Text(
                                text = "محفوظ باسم: ${registeredDevice.name}",
                                color = StatusOnline,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val modelText = listOf(neighbor.platform, neighbor.board)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        if (modelText.isNotBlank()) {
                            Text(
                                text = modelText,
                                color = TextSecondaryDark,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    color = Color(0xFF0F1E36),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, Color(0xFF1E3A5F))
                ) {
                    Text(
                        text = neighbor.interfaceName,
                        color = MikroTikCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // IP & MAC box with quick copy buttons
            Surface(
                color = Color(0xFF0F172A),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Color(0xFF1E293B)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("IP: ", color = TextSecondaryDark, fontSize = 11.sp)
                            Text(
                                text = neighbor.ipAddress.ifBlank { "بدون IP" },
                                color = MikroTikCyan,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                        if (neighbor.ipAddress.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(neighbor.ipAddress))
                                    Toast.makeText(context, "تم نسخ IP: ${neighbor.ipAddress}", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "نسخ IP", tint = MikroTikCyan, modifier = Modifier.size(15.dp))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("MAC: ", color = TextSecondaryDark, fontSize = 11.sp)
                            Text(
                                text = neighbor.macAddress.ifBlank { "-" },
                                color = TextPrimaryDark,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                        }
                        if (neighbor.macAddress.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(neighbor.macAddress))
                                    Toast.makeText(context, "تم نسخ MAC: ${neighbor.macAddress}", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "نسخ MAC", tint = MikroTikCyan, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Uptime & Version metadata row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Schedule, contentDescription = null, tint = TextMutedDark, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "التشغيل: ${neighbor.uptime}",
                        color = TextSecondaryDark,
                        fontSize = 10.sp
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Memory, contentDescription = null, tint = TextMutedDark, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "النظام: ${neighbor.version}",
                        color = TextSecondaryDark,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Actions: Open in Browser | Add to Monitored Devices
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenInBrowser,
                    enabled = neighbor.ipAddress.isNotBlank(),
                    border = BorderStroke(1.dp, Color(0xFF0369A1)),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(0.45f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_neighbor_open_browser_${neighbor.id}")
                ) {
                    Icon(Icons.Default.Language, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("فتح بالمتصفح", fontSize = 11.sp, color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                }

                Button(
                    onClick = onAddToMonitor,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isAlreadyMonitored) Color(0xFF0F766E) else Color(0xFF0284C7)
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(0.55f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_neighbor_add_monitor_${neighbor.id}")
                ) {
                    Icon(
                        imageVector = if (isAlreadyMonitored) Icons.Default.Refresh else Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (isAlreadyMonitored) "تحديث الحالة الحية" else "إضافة للمراقبة",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
