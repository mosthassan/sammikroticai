package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.components.safeLazyKey
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.HotspotUser
import com.example.data.network.HotspotUserStatus
import com.example.data.network.UserManagerRouterOsProtocol
import com.example.data.network.UserManagerUser
import com.example.data.network.UserManagerUserStatus
import com.example.data.network.UserManagerVersion
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.viewmodel.AppViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

enum class RouterUsersMode {
    HOTSPOT,
    USER_MANAGER
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HotspotUsersScreen(
    viewModel: AppViewModel,
    onNavigateBack: () -> Unit,
    initialMode: RouterUsersMode = RouterUsersMode.HOTSPOT,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onNavigateBack)

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val activeProfile by viewModel.activeRouterProfile.collectAsState()

    var activeMode by rememberSaveable(initialMode) { mutableStateOf(initialMode) }

    var hotspotUsers by remember { mutableStateOf<List<HotspotUser>>(emptyList()) }
    var userManagerUsers by remember { mutableStateOf<List<UserManagerUser>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var isDeleting by remember { mutableStateOf(false) }
    var togglingUserKey by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedStatusFilter by remember { mutableStateOf<HotspotUserStatus?>(null) }
    var selectedProfileFilter by remember { mutableStateOf<String?>(null) }
    var showCleanupConfirmDialog by remember { mutableStateOf(false) }
    var activeLoadJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            activeLoadJob?.cancel()
            activeLoadJob = null
        }
    }

    fun reloadUsers(targetMode: RouterUsersMode = activeMode) {
        activeLoadJob?.cancel()
        isLoading = true
        errorMessage = null
        val job = scope.launch {
            try {
                when (targetMode) {
                    RouterUsersMode.HOTSPOT -> {
                        val timedResult = withTimeoutOrNull(32_000L) {
                            viewModel.fetchHotspotUsers()
                        }
                        if (targetMode != activeMode) return@launch
                        when {
                            timedResult == null -> {
                                errorMessage = "انتهت مهلة قراءة مستخدمي الهوتسبوت من الراوتر. يرجى إعادة المحاولة."
                            }
                            timedResult.isSuccess -> {
                                hotspotUsers = timedResult.getOrThrow()
                            }
                            else -> {
                                errorMessage = timedResult.exceptionOrNull()?.message
                                    ?: "تعذر جلب مستخدمي الهوتسبوت من الراوتر."
                            }
                        }
                    }
                    RouterUsersMode.USER_MANAGER -> {
                        val timedResult = withTimeoutOrNull(32_000L) {
                            viewModel.fetchUserManagerUsers()
                        }
                        if (targetMode != activeMode) return@launch
                        when {
                            timedResult == null -> {
                                errorMessage = UserManagerRouterOsProtocol.formatUserManagerErrorArabic("timeout")
                            }
                            timedResult.isSuccess -> {
                                userManagerUsers = timedResult.getOrThrow()
                            }
                            else -> {
                                errorMessage = timedResult.exceptionOrNull()?.message
                                    ?: "تعذر جلب مستخدمي اليوزرمانجر من الراوتر."
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (targetMode == activeMode) {
                    errorMessage = e.message ?: "تعذر قراءة بيانات المستخدمين من الراوتر."
                }
            } finally {
                if (targetMode == activeMode) {
                    isLoading = false
                }
            }
        }
        activeLoadJob = job
    }

    LaunchedEffect(activeProfile?.id, activeMode) {
        selectedProfileFilter = null
        reloadUsers(activeMode)
    }

    val isUserManagerMode = activeMode == RouterUsersMode.USER_MANAGER

    val availableProfiles = remember(activeMode, hotspotUsers, userManagerUsers) {
        if (isUserManagerMode) {
            userManagerUsers.map { it.profile }.distinct().sorted()
        } else {
            hotspotUsers.map { it.profile }.distinct().sorted()
        }
    }

    val umSelectedStatus: UserManagerUserStatus? = when (selectedStatusFilter) {
        HotspotUserStatus.ACTIVE -> UserManagerUserStatus.ACTIVE
        HotspotUserStatus.UNUSED -> UserManagerUserStatus.UNUSED
        HotspotUserStatus.EXPIRED -> UserManagerUserStatus.EXPIRED
        null -> null
    }

    val statusAndSearchHotspotUsers = remember(hotspotUsers, searchQuery, selectedStatusFilter) {
        hotspotUsers.filter { user ->
            val matchesQuery = searchQuery.isBlank() ||
                user.username.contains(searchQuery, ignoreCase = true) ||
                user.profile.contains(searchQuery, ignoreCase = true) ||
                user.comment.contains(searchQuery, ignoreCase = true)
            val matchesStatus = selectedStatusFilter == null || user.status == selectedStatusFilter
            matchesQuery && matchesStatus
        }
    }

    val filteredHotspotUsers = remember(statusAndSearchHotspotUsers, selectedProfileFilter) {
        if (selectedProfileFilter == null) {
            statusAndSearchHotspotUsers
        } else {
            statusAndSearchHotspotUsers.filter { it.profile == selectedProfileFilter }
        }
    }

    val statusAndSearchUserManagerUsers = remember(userManagerUsers, searchQuery, umSelectedStatus) {
        userManagerUsers.filter { user ->
            val matchesQuery = searchQuery.isBlank() ||
                user.username.contains(searchQuery, ignoreCase = true) ||
                user.profile.contains(searchQuery, ignoreCase = true) ||
                user.comment.contains(searchQuery, ignoreCase = true) ||
                user.customer.contains(searchQuery, ignoreCase = true)
            val matchesStatus = umSelectedStatus == null || user.status == umSelectedStatus
            matchesQuery && matchesStatus
        }
    }

    val filteredUserManagerUsers = remember(statusAndSearchUserManagerUsers, selectedProfileFilter) {
        if (selectedProfileFilter == null) {
            statusAndSearchUserManagerUsers
        } else {
            statusAndSearchUserManagerUsers.filter { it.profile == selectedProfileFilter }
        }
    }

    val profileFilterCounts = remember(
        activeMode,
        availableProfiles,
        statusAndSearchHotspotUsers,
        statusAndSearchUserManagerUsers
    ) {
        val matchingProfiles = if (isUserManagerMode) {
            statusAndSearchUserManagerUsers.map { it.profile }
        } else {
            statusAndSearchHotspotUsers.map { it.profile }
        }
        UserManagerRouterOsProtocol.computeProfileCounts(availableProfiles, matchingProfiles)
    }

    val totalCount = if (isUserManagerMode) userManagerUsers.size else hotspotUsers.size
    val activeCount = remember(activeMode, hotspotUsers, userManagerUsers) {
        if (isUserManagerMode) userManagerUsers.count { it.status == UserManagerUserStatus.ACTIVE }
        else hotspotUsers.count { it.status == HotspotUserStatus.ACTIVE }
    }
    val unusedCount = remember(activeMode, hotspotUsers, userManagerUsers) {
        if (isUserManagerMode) userManagerUsers.count { it.status == UserManagerUserStatus.UNUSED }
        else hotspotUsers.count { it.status == HotspotUserStatus.UNUSED }
    }
    val expiredCount = remember(activeMode, hotspotUsers, userManagerUsers) {
        if (isUserManagerMode) userManagerUsers.count { it.status == UserManagerUserStatus.EXPIRED }
        else hotspotUsers.count { it.status == HotspotUserStatus.EXPIRED }
    }

    val cleanupProfileTarget = remember(activeMode, selectedProfileFilter, hotspotUsers, userManagerUsers) {
        if (isUserManagerMode) {
            selectedProfileFilter ?: userManagerUsers.firstOrNull { it.status == UserManagerUserStatus.EXPIRED }?.profile
        } else {
            selectedProfileFilter ?: hotspotUsers.firstOrNull { it.status == HotspotUserStatus.EXPIRED }?.profile
        }
    }

    val expiredIdsInTargetProfile = remember(activeMode, hotspotUsers, userManagerUsers, cleanupProfileTarget) {
        if (cleanupProfileTarget == null) {
            emptySet()
        } else if (isUserManagerMode) {
            userManagerUsers.filter {
                it.profile == cleanupProfileTarget &&
                    it.status == UserManagerUserStatus.EXPIRED &&
                    it.id.isNotBlank()
            }.map { it.id }.toSet()
        } else {
            hotspotUsers.filter {
                it.profile == cleanupProfileTarget &&
                    it.status == HotspotUserStatus.EXPIRED &&
                    it.id.isNotBlank()
            }.map { it.id }.toSet()
        }
    }

    if (showCleanupConfirmDialog && cleanupProfileTarget != null) {
        AlertDialog(
            onDismissRequest = { if (!isDeleting) showCleanupConfirmDialog = false },
            containerColor = CyberDarkSurface,
            title = {
                Text(
                    text = if (isUserManagerMode) "تنظيف كروت اليوزرمانجر المنتهية" else "تأكيد تنظيف الكروت المنتهية",
                    color = TextPrimaryDark,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = if (isUserManagerMode) {
                        "سيتم حذف ${expiredIdsInTargetProfile.size} حساب منتهي من البروفايل ($cleanupProfileTarget) في اليوزرمانجر بعد التحقق المباشر من الراوتر."
                    } else {
                        "سيتم حذف ${expiredIdsInTargetProfile.size} كرت منتهي من البروفايل ($cleanupProfileTarget) على الراوتر بعد التحقق المباشر من حالتها."
                    },
                    color = TextSecondaryDark
                )
            },
            confirmButton = {
                Button(
                    enabled = !isDeleting,
                    onClick = {
                        scope.launch {
                            isDeleting = true
                            val result = if (isUserManagerMode) {
                                viewModel.safelyDeleteExpiredUserManagerUsers(
                                    profileName = cleanupProfileTarget,
                                    expectedIds = expiredIdsInTargetProfile
                                )
                            } else {
                                viewModel.safelyDeleteExpiredHotspotUsers(
                                    profileName = cleanupProfileTarget,
                                    expectedIds = expiredIdsInTargetProfile
                                )
                            }
                            isDeleting = false
                            showCleanupConfirmDialog = false
                            result.fold(
                                onSuccess = { deleted ->
                                    snackbarHostState.showSnackbar("تم حذف $deleted كرت منتهي بنجاح.")
                                    reloadUsers()
                                },
                                onFailure = { err ->
                                    snackbarHostState.showSnackbar(err.message ?: "فشل حذف الكروت المنتهية.")
                                }
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed)
                ) {
                    Text(if (isDeleting) "جاري الحذف..." else "تأكيد الحذف", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isDeleting,
                    onClick = { showCleanupConfirmDialog = false }
                ) {
                    Text("إلغاء", color = TextSecondaryDark)
                }
            }
        )
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(CyberDarkCanvas),
        containerColor = CyberDarkCanvas,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = if (isUserManagerMode) "مستخدمو اليوزرمانجر" else "مستخدمو الهوتسبوت",
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = activeProfile?.let { "${it.name} (${it.host})" } ?: "غير متصل براوتر",
                            color = MikroTikCyan,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("hotspot_users_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "رجوع",
                            tint = TextPrimaryDark
                        )
                    }
                },
                actions = {
                    if (expiredIdsInTargetProfile.isNotEmpty() && !isLoading) {
                        IconButton(
                            onClick = { showCleanupConfirmDialog = true },
                            enabled = !isDeleting,
                            modifier = Modifier.testTag("hotspot_users_cleanup_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = "حذف الكروت المنتهية",
                                tint = SemanticExpenseRed
                            )
                        }
                    }
                    IconButton(
                        onClick = { reloadUsers() },
                        enabled = !isLoading,
                        modifier = Modifier.testTag("hotspot_users_refresh_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "تحديث",
                            tint = MikroTikCyan
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = CyberDarkSurface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // System mode switcher: Hotspot vs User Manager
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ModeSwitchTabChip(
                    label = "الهوتسبوت (Hotspot)",
                    icon = Icons.Default.Wifi,
                    selected = !isUserManagerMode,
                    onClick = {
                        if (activeMode != RouterUsersMode.HOTSPOT) {
                            errorMessage = null
                            isLoading = true
                            activeMode = RouterUsersMode.HOTSPOT
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("router_users_tab_hotspot")
                )
                ModeSwitchTabChip(
                    label = "اليوزرمانجر (UserMgr)",
                    icon = Icons.Default.Security,
                    selected = isUserManagerMode,
                    onClick = {
                        if (activeMode != RouterUsersMode.USER_MANAGER) {
                            errorMessage = null
                            isLoading = true
                            activeMode = RouterUsersMode.USER_MANAGER
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("router_users_tab_user_manager")
                )
            }

            // Summary Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HotspotSummaryChip("الإجمالي", totalCount, MikroTikCyan, Modifier.weight(1f))
                HotspotSummaryChip("نشط", activeCount, SemanticIncomeGreen, Modifier.weight(1f))
                HotspotSummaryChip("جديد", unusedCount, SemanticWarningAmber, Modifier.weight(1f))
                HotspotSummaryChip("منتهي", expiredCount, SemanticExpenseRed, Modifier.weight(1f))
            }

            // Search bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = if (isUserManagerMode) "ابحث باسم المستخدم أو الباقة أو العميل..." else "ابحث باسم المستخدم أو البروفايل...",
                        color = TextMutedDark
                    )
                },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = MikroTikCyan) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hotspot_users_search_input"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MikroTikCyan,
                    unfocusedBorderColor = CyberBorder,
                    focusedTextColor = TextPrimaryDark,
                    unfocusedTextColor = TextPrimaryDark,
                    focusedContainerColor = CyberDarkSurface,
                    unfocusedContainerColor = CyberDarkSurface
                ),
                shape = RoundedCornerShape(12.dp)
            )

            // Status filter chips
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = selectedStatusFilter == null,
                        onClick = { selectedStatusFilter = null },
                        label = { Text("الكل") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MikroTikPrimary,
                            selectedLabelColor = Color.White,
                            containerColor = CyberDarkSurface,
                            labelColor = TextSecondaryDark
                        )
                    )
                }
                items(HotspotUserStatus.entries) { status ->
                    FilterChip(
                        selected = selectedStatusFilter == status,
                        onClick = {
                            selectedStatusFilter = if (selectedStatusFilter == status) null else status
                        },
                        label = { Text(status.labelArabic) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MikroTikPrimary,
                            selectedLabelColor = Color.White,
                            containerColor = CyberDarkSurface,
                            labelColor = TextSecondaryDark
                        )
                    )
                }
            }

            // Profile filter chips with dynamic counts matching active status & search filters
            if (availableProfiles.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.testTag("router_users_profile_chips_row")
                ) {
                    item(key = "__all_profiles__") {
                        ProfileCountFilterChip(
                            label = "كل الباقات",
                            count = profileFilterCounts.allCount,
                            selected = selectedProfileFilter == null,
                            onClick = { selectedProfileFilter = null },
                            modifier = Modifier.testTag("router_users_profile_chip_all")
                        )
                    }
                    itemsIndexed(availableProfiles, key = { index, profileName -> safeLazyKey(profileName, index) }) { _, profileName ->
                        val profileCount = profileFilterCounts.countByProfile[profileName] ?: 0
                        ProfileCountFilterChip(
                            label = profileName,
                            count = profileCount,
                            selected = selectedProfileFilter == profileName,
                            onClick = {
                                selectedProfileFilter = if (selectedProfileFilter == profileName) null else profileName
                            },
                            modifier = Modifier.testTag("router_users_profile_chip_$profileName")
                        )
                    }
                }
            }

            val isListEmpty = if (isUserManagerMode) {
                filteredUserManagerUsers.isEmpty()
            } else {
                filteredHotspotUsers.isEmpty()
            }

            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = MikroTikCyan)
                            Text(
                                text = if (isUserManagerMode) {
                                    "جاري قراءة مستخدمي اليوزرمانجر من الراوتر..."
                                } else {
                                    "جاري قراءة مستخدمي الهوتسبوت من الراوتر..."
                                },
                                color = TextSecondaryDark
                            )
                        }
                    }
                }

                errorMessage != null -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = SemanticExpenseRed.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.4f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = errorMessage.orEmpty(),
                                color = TextPrimaryDark,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            OutlinedButton(
                                onClick = { reloadUsers() },
                                border = BorderStroke(1.dp, MikroTikCyan),
                                modifier = Modifier.testTag("hotspot_users_retry_btn")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, tint = MikroTikCyan)
                                Spacer(Modifier.width(6.dp))
                                Text("إعادة المحاولة", color = MikroTikCyan)
                            }
                        }
                    }
                }

                isListEmpty -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isUserManagerMode) {
                                "لا توجد حسابات يوزرمانجر مطابقة للبحث الحالي."
                            } else {
                                "لا توجد حسابات هوتسبوت مطابقة للبحث الحالي."
                            },
                            color = TextSecondaryDark
                        )
                    }
                }

                isUserManagerMode -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(filteredUserManagerUsers, key = { index, umUser -> safeLazyKey(umUser.id.ifBlank { umUser.username }, index) }) { _, umUser ->
                            val rowKey = umUser.id.ifBlank { umUser.username }
                            val isBusy = togglingUserKey == rowKey
                            UserManagerUserCard(
                                user = umUser,
                                isBusy = isBusy,
                                onToggleDisabled = {
                                    scope.launch {
                                        togglingUserKey = rowKey
                                        val nextDisable = !umUser.disabled
                                        val result = viewModel.toggleUserManagerUserDisabled(
                                            userId = umUser.id,
                                            username = umUser.username,
                                            version = umUser.version,
                                            disable = nextDisable
                                        )
                                        togglingUserKey = null
                                        result.fold(
                                            onSuccess = {
                                                val msg = if (nextDisable) {
                                                    "تم تعطيل الحساب '${umUser.username}' وقطع الجلسة النشطة إن وجدت."
                                                } else {
                                                    "تم تفعيل الحساب '${umUser.username}' بنجاح."
                                                }
                                                snackbarHostState.showSnackbar(msg)
                                                reloadUsers(RouterUsersMode.USER_MANAGER)
                                            },
                                            onFailure = { err ->
                                                snackbarHostState.showSnackbar(err.message ?: "تعذر تحديث حالة الحساب.")
                                            }
                                        )
                                    }
                                }
                            )
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(filteredHotspotUsers, key = { index, user -> safeLazyKey(user.id.ifBlank { user.username }, index) }) { _, user ->
                            HotspotUserCard(user = user)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeSwitchTabChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selected) BrandCyanPrimary.copy(alpha = 0.16f) else CyberDarkSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (selected) BrandCyanPrimary else CyberBorder),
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
                tint = if (selected) BrandCyanPrimary else TextSecondaryDark,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = if (selected) BrandCyanPrimary else TextSecondaryDark,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ProfileCountFilterChip(
    label: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.secondary
    val selectedBg = Color(0xFF0E7490)
    val badgeBg = if (selected) {
        Color.White.copy(alpha = 0.22f)
    } else if (count > 0) {
        MikroTikCyan.copy(alpha = 0.14f)
    } else {
        CyberBorder.copy(alpha = 0.4f)
    }
    val badgeText = when {
        selected -> Color.White
        count > 0 -> MikroTikCyan
        else -> TextMutedDark
    }
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        label = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                )
                Surface(
                    color = badgeBg,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = count.toString(),
                        color = badgeText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = selectedBg,
            selectedLabelColor = Color.White,
            containerColor = CyberDarkSurface,
            labelColor = if (count > 0) TextSecondaryDark else TextMutedDark
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = if (count > 0) CyberBorder else accent.copy(alpha = 0.12f),
            selectedBorderColor = MikroTikCyan
        )
    )
}

@Composable
private fun HotspotSummaryChip(
    label: String,
    count: Int,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = CyberDarkCardElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = count.toString(),
                color = accent,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 18.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = label,
                color = TextSecondaryDark,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HotspotUserCard(user: HotspotUser) {
    val statusColor = when (user.status) {
        HotspotUserStatus.ACTIVE -> SemanticIncomeGreen
        HotspotUserStatus.UNUSED -> SemanticWarningAmber
        HotspotUserStatus.EXPIRED -> SemanticExpenseRed
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, CyberBorder),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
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
                    Icon(
                        imageVector = if (user.isOnline) Icons.Default.Wifi else Icons.Default.Person,
                        contentDescription = null,
                        tint = if (user.isOnline) SemanticIncomeGreen else MikroTikCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = user.username.ifBlank { "(بدون اسم)" },
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "البروفايل: ${user.profile}",
                            color = TextSecondaryDark,
                            fontSize = 12.sp
                        )
                    }
                }

                Surface(
                    color = statusColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = if (user.isOnline) "متصل الآن" else user.status.labelArabic,
                        color = statusColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "الاستهلاك: ${formatBytesShort(user.totalBytesUsed)}",
                    color = TextSecondaryDark,
                    fontSize = 12.sp
                )
                Text(
                    text = "المدة: ${formatDurationShort(user.uptimeSeconds)}",
                    color = TextSecondaryDark,
                    fontSize = 12.sp
                )
            }

            if (user.comment.isNotBlank()) {
                Text(
                    text = user.comment,
                    color = TextMutedDark,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun UserManagerUserCard(
    user: UserManagerUser,
    isBusy: Boolean,
    onToggleDisabled: () -> Unit
) {
    val statusColor = when (user.status) {
        UserManagerUserStatus.ACTIVE -> SemanticIncomeGreen
        UserManagerUserStatus.UNUSED -> SemanticWarningAmber
        UserManagerUserStatus.EXPIRED -> SemanticExpenseRed
    }
    val profileStateLabel = when (user.profileState.lowercase()) {
        "running-active" -> "مفعّل وقيد التشغيل"
        "waiting" -> "في انتظار التفعيل"
        "used" -> "الباقة مستهلكة"
        "expired" -> "منتهية الصلاحية"
        else -> ""
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, CyberBorder),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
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
                    Icon(
                        imageVector = if (user.isOnline) Icons.Default.Wifi else Icons.Default.Security,
                        contentDescription = null,
                        tint = if (user.isOnline) SemanticIncomeGreen else MikroTikCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = user.username.ifBlank { "(بدون اسم)" },
                                color = TextPrimaryDark,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Surface(
                                color = BrandCyanPrimary.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = if (user.version == UserManagerVersion.V7) "v7" else "v6",
                                    color = BrandCyanPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        Text(
                            text = buildString {
                                append("الباقة: ${user.profile}")
                                if (profileStateLabel.isNotBlank()) append(" ($profileStateLabel)")
                            },
                            color = TextSecondaryDark,
                            fontSize = 12.sp
                        )
                    }
                }

                Surface(
                    color = statusColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = when {
                            user.isOnline -> "متصل الآن"
                            user.disabled -> "معطل"
                            else -> user.status.labelArabic
                        },
                        color = statusColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "الاستهلاك: ${formatBytesShort(user.totalBytesUsed)} • المدة: ${formatDurationShort(user.uptimeSeconds)}",
                        color = TextSecondaryDark,
                        fontSize = 12.sp
                    )
                    if (user.customer.isNotBlank()) {
                        Text(
                            text = if (user.version == UserManagerVersion.V6) "العميل: ${user.customer}" else "المجموعة: ${user.customer}",
                            color = TextMutedDark,
                            fontSize = 11.sp
                        )
                    }
                }

                OutlinedButton(
                    onClick = onToggleDisabled,
                    enabled = !isBusy,
                    border = BorderStroke(
                        1.dp,
                        if (user.disabled) SemanticIncomeGreen.copy(alpha = 0.6f) else SemanticWarningAmber.copy(alpha = 0.6f)
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MikroTikCyan
                        )
                    } else {
                        Icon(
                            imageVector = if (user.disabled) Icons.Default.CheckCircle else Icons.Default.Block,
                            contentDescription = if (user.disabled) "تفعيل الحساب" else "تعطيل الحساب",
                            tint = if (user.disabled) SemanticIncomeGreen else SemanticWarningAmber,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (user.disabled) "تفعيل" else "تعطيل",
                        color = if (user.disabled) SemanticIncomeGreen else SemanticWarningAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (user.comment.isNotBlank()) {
                Text(
                    text = user.comment,
                    color = TextMutedDark,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun formatBytesShort(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else {
        String.format(Locale.US, "%.1f MB", mb)
    }
}

private fun formatDurationShort(seconds: Long): String {
    if (seconds <= 0L) return "0s"
    val hours = seconds / 3600L
    val minutes = (seconds % 3600L) / 60L
    val secs = seconds % 60L
    return when {
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m ${secs}s"
        else -> "${secs}s"
    }
}
