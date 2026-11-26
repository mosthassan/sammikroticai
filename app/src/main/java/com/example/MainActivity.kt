package com.example

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import com.example.ui.theme.BrandCyanContainer
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.theme.TopBarThemePickerButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.inspector.ChartOfAccountsScreen
import com.example.ui.inspector.HealthCheckScreen
import com.example.ui.inspector.InspectorViewModel
import com.example.ui.inspector.JournalBrowserScreen
import com.example.ui.inspector.TrialBalanceScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.PackagesStockScreen
import com.example.ui.screens.PartiesScreen
import com.example.ui.screens.PurchasesAssetsScreen
import com.example.ui.screens.ReportsScreen
import com.example.ui.screens.SalesScreen
import com.example.ui.screens.VouchersScreen
import com.example.ui.screens.CardsAndPackagesMainScreen
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.IconButton
import androidx.compose.material3.rememberModalBottomSheetState
import com.example.data.sync.SyncState
import com.example.ui.screens.CloudSyncSheet
import com.example.ui.screens.NetworkHubScreen
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.SamMikrotikTheme
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import androidx.compose.material.icons.filled.AutoAwesome
import com.example.data.auth.AgentPermissions
import com.example.data.auth.AppUserRole
import com.example.data.auth.RoleAccessPolicy
import com.example.ui.ai.AIAssistantScreen
import com.example.ui.screens.PosMerchantPortalScreen
import com.example.ui.screens.TeamAccessCodesScreen
import com.example.ui.viewmodel.AppViewModel

object AppBrand {
    const val NAME = "SAM MikroTik"
    const val NAME_AR = "سام ميكروتك"
    const val DASHBOARD_TITLE = "SAM MikroTik • نظام إدارة الشبكات"
    const val TAGLINE = "منصة إدارة متكاملة لشركات ومزودي خدمات الإنترنت"
}

sealed class MainTab(val title: String, val icon: ImageVector, val tag: String) {
    object Operations : MainTab("الميكروتك", Icons.Default.Router, "tab_operations")
    object Dashboard : MainTab("المالية", Icons.Default.Dashboard, "tab_dashboard")
    object Sales : MainTab("المبيعات", Icons.Default.Receipt, "tab_sales")
    object Vouchers : MainTab("السندات", Icons.Default.AccountBalanceWallet, "tab_vouchers")
    object Purchases : MainTab("المشتريات", Icons.Default.ShoppingCart, "tab_purchases")
    object Parties : MainTab("العملاء والبقالات", Icons.Default.Store, "tab_parties")
    object CardsAndPackages : MainTab("الكروت والباقات", Icons.Default.Style, "tab_cards_packages")
    object NetworkHub : MainTab("الشبكة", Icons.Default.Settings, "tab_network_hub")
    object Reports : MainTab("التقارير", Icons.Default.Assessment, "tab_reports")
    object Audit : MainTab("الرقابة", Icons.Default.Security, "tab_audit")

    companion object {
        val all = listOf(Operations, Dashboard, Sales, Vouchers, Purchases, Parties, CardsAndPackages, NetworkHub, Reports, Audit)

        fun visibleTabsForRole(
            role: AppUserRole,
            permissions: AgentPermissions = AgentPermissions()
        ): List<Pair<Int, MainTab>> {
            return when (role) {
                AppUserRole.NETWORK_OWNER -> all.mapIndexed { index, tab -> index to tab }
                AppUserRole.DISTRIBUTOR_AGENT -> buildList {
                    add(2 to Sales)
                    if (RoleAccessPolicy.canCollectReceipts(role, permissions) ||
                        RoleAccessPolicy.canCreateDisbursements(role, permissions)
                    ) {
                        add(3 to Vouchers)
                    }
                    if (RoleAccessPolicy.canViewAssignedStock(role, permissions)) {
                        add(6 to CardsAndPackages)
                    }
                    add(5 to Parties)
                }
                AppUserRole.POS_MERCHANT -> emptyList()
            }
        }

        fun displayTitleForRole(tab: MainTab, role: AppUserRole): String {
            if (role == AppUserRole.DISTRIBUTOR_AGENT) {
                return when (tab) {
                    CardsAndPackages -> "مخزن الكروت"
                    Parties -> "نقاط البيع"
                    else -> tab.title
                }
            }
            return tab.title
        }
    }
}

class MainActivity : FragmentActivity() {
    private val appViewModel: AppViewModel by viewModels()
    private val pendingDeepLinkTarget = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private val pendingNotificationId = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    private fun extractNotificationDeepLink(intent: android.content.Intent?) {
        val target = intent?.getStringExtra(com.example.data.notifications.NotificationChannels.EXTRA_DEEP_LINK_TARGET)
        val notifId = intent?.getStringExtra(com.example.data.notifications.NotificationChannels.EXTRA_NOTIFICATION_ID)
        if (!notifId.isNullOrBlank()) {
            pendingNotificationId.value = notifId
        }
        if (!target.isNullOrBlank()) {
            pendingDeepLinkTarget.value = target
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractNotificationDeepLink(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == com.example.data.auth.AuthManager.RC_GOOGLE_SIGN_IN) {
            val task = com.google.android.gms.auth.api.signin.GoogleSignIn.getSignedInAccountFromIntent(data)
            appViewModel.handleLegacyGoogleSignInResult(task)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        com.example.core.firebase.configureAppCheck(this, intent)

        val previousCrashReport = com.example.util.StartupCrashGuard.getPendingCrashReport(this)
        if (previousCrashReport != null) {
            setContent {
                SamMikrotikTheme {
                    com.example.ui.screens.StartupRecoveryScreen(
                        report = previousCrashReport,
                        onRetryLaunch = { recreate() }
                    )
                }
            }
            return
        }

        runCatching { com.example.core.firebase.FirebaseInitializer.ensureInitialized(this) }
        runCatching { com.example.data.notifications.LocalNotificationDispatcher.ensureNotificationChannels(this) }
        runCatching { com.example.data.analytics.AnalyticsTracker.logAppOpened(this) }
        extractNotificationDeepLink(intent)

        val resolvedAppViewModel = runCatching { this.appViewModel }.getOrElse { err ->
            com.example.util.StartupCrashGuard.recordCrash(this, err, "MAIN_ACTIVITY_VIEWMODEL_INIT")
            val report = com.example.util.StartupCrashGuard.getPendingCrashReport(this)
                ?: com.example.util.StartupCrashReport(
                    stage = "MAIN_ACTIVITY_VIEWMODEL_INIT",
                    exceptionClass = err.javaClass.name,
                    message = err.message ?: "تعذر تهيئة بيانات التطبيق عند الإقلاع",
                    stackTrace = err.stackTraceToString().take(3500),
                    timestampEpochMs = System.currentTimeMillis()
                )
            setContent {
                SamMikrotikTheme {
                    com.example.ui.screens.StartupRecoveryScreen(
                        report = report,
                        onRetryLaunch = { recreate() }
                    )
                }
            }
            return
        }

        setContent {
            val currentThemeMode by resolvedAppViewModel.themeMode.collectAsState()
            SamMikrotikTheme(themeMode = currentThemeMode) {
                val appViewModel: AppViewModel = resolvedAppViewModel
                val inspectorViewModel: InspectorViewModel = viewModel()
                val snackbarHostState = remember { SnackbarHostState() }

                var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
                var vouchersInitialTab by rememberSaveable { mutableIntStateOf(0) }
                var networkHubInitialTab by rememberSaveable { mutableIntStateOf(0) }
                val invariantResult by appViewModel.invariantResult.collectAsState()
                val syncState by appViewModel.syncState.collectAsState()
                val currentUser by appViewModel.currentUser.collectAsState()
                val activeRole by appViewModel.activeRole.collectAsState()
                val activeAgentPermissions by appViewModel.activeAgentPermissions.collectAsState()
                val pendingPosInboxCount by appViewModel.pendingPosInboxCount.collectAsState()
                val unreadNotificationsCount by appViewModel.unreadNotificationsCount.collectAsState()
                val deepLinkTarget by this@MainActivity.pendingDeepLinkTarget.collectAsState()
                val deepLinkNotificationId by this@MainActivity.pendingNotificationId.collectAsState()

                val visibleTabs = remember(activeRole, activeAgentPermissions) {
                    MainTab.visibleTabsForRole(activeRole, activeAgentPermissions)
                }

                var showCloudSyncSheet by rememberSaveable { mutableStateOf(false) }
                var showAiAssistant by rememberSaveable { mutableStateOf(false) }
                var pendingAiAssistantPrompt by rememberSaveable { mutableStateOf<String?>(null) }
                var showSubscriptionScreen by rememberSaveable { mutableStateOf(false) }
                var showAdminDashboard by rememberSaveable { mutableStateOf(false) }
                var showTeamAccessCodesScreen by rememberSaveable { mutableStateOf(false) }
                var teamAccessCodesInitialTab by rememberSaveable { mutableIntStateOf(0) }
                var showPosInboxScreen by rememberSaveable { mutableStateOf(false) }
                var posInboxInitialTab by rememberSaveable { mutableIntStateOf(0) }
                var showNotificationCenter by rememberSaveable { mutableStateOf(false) }
                var showResellerPortal by rememberSaveable { mutableStateOf(false) }
                var showCardStudio by rememberSaveable { mutableStateOf(false) }
                var showQuickCardGeneratorScreen by rememberSaveable { mutableStateOf(false) }
                var showDeviceMonitorScreen by rememberSaveable { mutableStateOf(false) }
                var showHotspotUsersScreen by rememberSaveable { mutableStateOf(false) }
                var showSmartEngineerScreen by rememberSaveable { mutableStateOf(false) }
                var showRouterTerminalScreen by rememberSaveable { mutableStateOf(false) }
                var showRouterLoginScreen by rememberSaveable { mutableStateOf(false) }
                var isRouterSessionLoggedIn by rememberSaveable {
                    mutableStateOf(appViewModel.isOnboardingComplete.value && appViewModel.currentUser.value != null)
                }
                var showSplashScreen by rememberSaveable { mutableStateOf(true) }

                val handleNotificationDeepLink: (String) -> Unit = { target ->
                    showNotificationCenter = false
                    when (target) {
                        com.example.data.notifications.NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS -> {
                            posInboxInitialTab = 0
                            showPosInboxScreen = true
                        }
                        com.example.data.notifications.NotificationChannels.DEEP_LINK_POS_INBOX_TICKETS -> {
                            posInboxInitialTab = 1
                            showPosInboxScreen = true
                        }
                        com.example.data.notifications.NotificationChannels.DEEP_LINK_CARDS_STOCK -> {
                            selectedTabIndex = 6
                        }
                        com.example.data.notifications.NotificationChannels.DEEP_LINK_SUBSCRIPTION -> {
                            showSubscriptionScreen = true
                        }
                        com.example.data.notifications.NotificationChannels.DEEP_LINK_DEVICE_MONITOR -> {
                            showDeviceMonitorScreen = true
                        }
                        else -> {
                            showNotificationCenter = true
                        }
                    }
                }

                LaunchedEffect(deepLinkTarget, deepLinkNotificationId) {
                    val notifId = deepLinkNotificationId
                    if (!notifId.isNullOrBlank()) {
                        appViewModel.markNotificationRead(notifId)
                        this@MainActivity.pendingNotificationId.value = null
                    }
                    val target = deepLinkTarget
                    if (!target.isNullOrBlank()) {
                        showSplashScreen = false
                        handleNotificationDeepLink(target)
                        this@MainActivity.pendingDeepLinkTarget.value = null
                    }
                }
                var skipSplashAnimation by rememberSaveable { mutableStateOf(false) }
                var showCloudAccountMenuDialog by rememberSaveable { mutableStateOf(false) }
                val syncSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

                val appLockManager = remember {
                    com.example.util.AppLockManager.getInstance(this@MainActivity).also {
                        it.registerLifecycleObserver()
                    }
                }
                val isAppLockEnabled by appLockManager.isAppLockEnabled.collectAsState()
                val isAppLocked by appLockManager.isLocked.collectAsState()

                LaunchedEffect(isAppLockEnabled) {
                    if (isAppLockEnabled) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }

                val triggerAccountSwitchToSplash: () -> Unit = {
                    appViewModel.logoutAndReturnToRoleGateway {
                        showCloudAccountMenuDialog = false
                        showRouterLoginScreen = false
                        showSmartEngineerScreen = false
                        showRouterTerminalScreen = false
                        pendingAiAssistantPrompt = null
                        isRouterSessionLoggedIn = false
                        skipSplashAnimation = true
                        showSplashScreen = true
                    }
                }

                // Ensure selectedTabIndex is always valid for the current role & revoke owner-only terminal
                LaunchedEffect(activeRole, visibleTabs) {
                    if (!RoleAccessPolicy.canAccessRouterOsTerminal(activeRole)) {
                        showRouterTerminalScreen = false
                    }
                    if (activeRole == AppUserRole.DISTRIBUTOR_AGENT) {
                        val allowedIndices = visibleTabs.map { it.first }
                        if (selectedTabIndex !in allowedIndices) {
                            selectedTabIndex = allowedIndices.firstOrNull() ?: 2
                        }
                    }
                }

                // Listen for business feedback messages
                LaunchedEffect(appViewModel) {
                    appViewModel.userMessage.collect { msg ->
                        snackbarHostState.showSnackbar(msg)
                    }
                }

                // Keep dynamic subscription pricing & transfer methods fresh
                LaunchedEffect(currentUser?.uid) {
                    appViewModel.refreshDynamicSubscriptionSettings()
                }

                // Handle system back navigation (navigate back to first visible tab if on sub-screens)
                val homeTabIndex = if (activeRole == AppUserRole.DISTRIBUTOR_AGENT) {
                    visibleTabs.firstOrNull()?.first ?: 2
                } else 0
                if (selectedTabIndex != homeTabIndex) {
                    BackHandler {
                        selectedTabIndex = homeTabIndex
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (showSplashScreen) {
                    com.example.ui.screens.SplashScreen(
                        viewModel = appViewModel,
                        skipAnimation = skipSplashAnimation,
                        onSplashFinished = {
                            showSplashScreen = false
                            skipSplashAnimation = false
                        },
                        onRoleCompleted = { role ->
                            showSplashScreen = false
                            skipSplashAnimation = false
                            when (role) {
                                AppUserRole.NETWORK_OWNER -> {
                                    isRouterSessionLoggedIn = true
                                    selectedTabIndex = 1 // Open Owner Financial/Operations workspace directly
                                }
                                AppUserRole.DISTRIBUTOR_AGENT -> {
                                    showRouterLoginScreen = false
                                    selectedTabIndex = 2
                                }
                                AppUserRole.POS_MERCHANT -> {
                                    showRouterLoginScreen = false
                                }
                            }
                        }
                    )
                } else if (showRouterLoginScreen || (activeRole == AppUserRole.NETWORK_OWNER && selectedTabIndex == 0 && !isRouterSessionLoggedIn)) {
                    BackHandler(enabled = isRouterSessionLoggedIn || selectedTabIndex != 0 || activeRole != AppUserRole.NETWORK_OWNER) {
                        showRouterLoginScreen = false
                        if (!isRouterSessionLoggedIn && activeRole == AppUserRole.NETWORK_OWNER) {
                            selectedTabIndex = 1
                        }
                    }
                    com.example.ui.screens.RouterLoginScreen(
                        repository = appViewModel.routerProfilesRepository,
                        viewModel = appViewModel,
                        onLoginSuccess = { profile ->
                            isRouterSessionLoggedIn = true
                            showRouterLoginScreen = false
                            selectedTabIndex = 0
                        },
                        onOfflineEnter = {
                            isRouterSessionLoggedIn = true
                            showRouterLoginScreen = false
                            selectedTabIndex = if (appViewModel.activeRole.value == AppUserRole.DISTRIBUTOR_AGENT) 2 else 1
                        },
                        onSwitchAccountOrRole = triggerAccountSwitchToSplash
                    )
                } else if (activeRole == AppUserRole.POS_MERCHANT) {
                    PosMerchantPortalScreen(
                        viewModel = appViewModel,
                        onSwitchOrLogoutRole = triggerAccountSwitchToSplash
                    )
                } else if (showNotificationCenter) {
                    com.example.ui.screens.NotificationCenterScreen(
                        viewModel = appViewModel,
                        onBack = { showNotificationCenter = false },
                        onDeepLink = handleNotificationDeepLink
                    )
                } else if (showResellerPortal) {
                    com.example.ui.screens.ResellerPortalScreen(
                        viewModel = appViewModel,
                        onBack = { showResellerPortal = false }
                    )
                } else if (showPosInboxScreen && (activeRole == AppUserRole.NETWORK_OWNER || activeRole == AppUserRole.DISTRIBUTOR_AGENT)) {
                    com.example.ui.screens.PosInboxScreen(
                        viewModel = appViewModel,
                        initialTab = posInboxInitialTab,
                        onBack = { showPosInboxScreen = false }
                    )
                } else if (showTeamAccessCodesScreen && RoleAccessPolicy.canAccessTeamAndCodesManager(activeRole)) {
                    TeamAccessCodesScreen(
                        viewModel = appViewModel,
                        initialTab = teamAccessCodesInitialTab,
                        onBack = { showTeamAccessCodesScreen = false },
                        onPreviewRoleActivated = {
                            showTeamAccessCodesScreen = false
                        }
                    )
                } else if (showAdminDashboard && RoleAccessPolicy.canAccessRouterOsSettings(activeRole)) {
                    com.example.ui.screens.AdminDashboardScreen(
                        viewModel = appViewModel,
                        onNavigateBack = { showAdminDashboard = false },
                        onOpenTeamAccessCodes = {
                            showAdminDashboard = false
                            teamAccessCodesInitialTab = 0
                            showTeamAccessCodesScreen = true
                        }
                    )
                } else if (showSubscriptionScreen && RoleAccessPolicy.canAccessRouterOsSettings(activeRole)) {
                    com.example.ui.screens.SubscriptionScreen(
                        viewModel = appViewModel,
                        onNavigateBack = { showSubscriptionScreen = false },
                        onNavigateToAdmin = {
                            showSubscriptionScreen = false
                            showAdminDashboard = true
                        }
                    )
                } else if (showAiAssistant && RoleAccessPolicy.canAccessRouterOsSettings(activeRole)) {
                    AIAssistantScreen(
                        onNavigateBack = { showAiAssistant = false },
                        initialPrompt = pendingAiAssistantPrompt,
                        onInitialPromptConsumed = { pendingAiAssistantPrompt = null }
                    )
                } else if (showRouterTerminalScreen && RoleAccessPolicy.canAccessRouterOsTerminal(activeRole)) {
                    com.example.ui.terminal.RouterTerminalScreen(
                        onNavigateBack = { showRouterTerminalScreen = false },
                        onAnalyzeErrorWithSamAi = { sanitizedPrompt ->
                            showRouterTerminalScreen = false
                            pendingAiAssistantPrompt = sanitizedPrompt
                            showAiAssistant = true
                        }
                    )
                } else if (showCardStudio && RoleAccessPolicy.canAccessCardStudioGeneration(activeRole)) {
                    com.example.ui.cardstudio.CardStudioScreen(
                        onNavigateBack = { showCardStudio = false }
                    )
                } else if (showQuickCardGeneratorScreen && RoleAccessPolicy.canAccessCardStudioGeneration(activeRole)) {
                    val cardStudioViewModel: com.example.ui.cardstudio.CardStudioViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
                    com.example.ui.screens.QuickCardGeneratorScreen(
                        viewModel = cardStudioViewModel,
                        onNavigateBack = { showQuickCardGeneratorScreen = false },
                        onNavigateToCardStudio = {
                            showQuickCardGeneratorScreen = false
                            selectedTabIndex = 6 // Tab: الكروت والباقات
                        },
                        appViewModel = appViewModel
                    )
                } else if (showDeviceMonitorScreen && RoleAccessPolicy.canAccessRouterOsSettings(activeRole)) {
                    com.example.ui.screens.NetworkDevicesScreen(
                        networkRepository = appViewModel.networkRepository,
                        onNavigateBack = { showDeviceMonitorScreen = false }
                    )
                } else if (showHotspotUsersScreen && RoleAccessPolicy.canAccessRouterOsSettings(activeRole)) {
                    com.example.ui.screens.HotspotUsersScreen(
                        viewModel = appViewModel,
                        onNavigateBack = { showHotspotUsersScreen = false }
                    )
                } else if (showSmartEngineerScreen && RoleAccessPolicy.canAccessRouterOsSettings(activeRole)) {
                    com.example.ui.screens.SmartEngineerScreen(
                        viewModel = appViewModel,
                        onNavigateBack = { showSmartEngineerScreen = false }
                    )
                } else {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        topBar = {
                            TopAppBar(
                                title = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Image(
                                            painter = painterResource(id = R.drawable.app_logo),
                                            contentDescription = AppBrand.NAME,
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .border(1.dp, BrandCyanPrimary.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                        )
                                        Column {
                                            Text(
                                                text = AppBrand.NAME,
                                                style = MaterialTheme.typography.titleMedium.copy(
                                                    fontFamily = InterFontFamily
                                                ),
                                                fontWeight = FontWeight.ExtraBold,
                                                color = TextPrimaryDark
                                            )
                                            Text(
                                                text = "${AppBrand.NAME_AR} • ${MainTab.displayTitleForRole(MainTab.all[selectedTabIndex.coerceIn(0, MainTab.all.lastIndex)], activeRole)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = BrandCyanPrimary
                                            )
                                        }
                                    }
                                },
                                actions = {
                                    // Notification Center Bell Badge
                                    Surface(
                                        color = if (unreadNotificationsCount > 0) BrandCyanPrimary.copy(alpha = 0.16f) else CyberDarkCardElevated,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (unreadNotificationsCount > 0) BrandCyanPrimary.copy(alpha = 0.65f) else CyberBorder
                                        ),
                                        modifier = Modifier
                                            .padding(end = 4.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { showNotificationCenter = true }
                                            .testTag("top_bar_notifications_btn")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Notifications,
                                                contentDescription = "مركز الإشعارات",
                                                tint = if (unreadNotificationsCount > 0) BrandCyanPrimary else TextPrimaryDark,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            if (unreadNotificationsCount > 0) {
                                                Text(
                                                    text = if (unreadNotificationsCount > 99) "99+" else "$unreadNotificationsCount",
                                                    color = SemanticExpenseRed,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    fontSize = 11.sp
                                                )
                                            }
                                        }
                                    }

                                    // POS Orders & Support Inbox Notification Badge (Owner & Distributor)
                                    Surface(
                                        color = if (pendingPosInboxCount > 0) SemanticIncomeGreen.copy(alpha = 0.16f) else CyberDarkCardElevated,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (pendingPosInboxCount > 0) SemanticIncomeGreen.copy(alpha = 0.6f) else CyberBorder
                                        ),
                                        modifier = Modifier
                                            .padding(end = 4.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                posInboxInitialTab = 0
                                                showPosInboxScreen = true
                                            }
                                            .testTag("top_bar_pos_inbox_btn")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Inbox,
                                                contentDescription = "صندوق طلبات الكروت وبلاغات النقاط",
                                                tint = if (pendingPosInboxCount > 0) SemanticIncomeGreen else BrandCyanPrimary,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            if (pendingPosInboxCount > 0) {
                                                Text(
                                                    text = "$pendingPosInboxCount",
                                                    color = SemanticIncomeGreen,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    fontSize = 11.sp
                                                )
                                            }
                                        }
                                    }

                                    TopBarThemePickerButton(
                                        currentMode = currentThemeMode,
                                        onSelectMode = { appViewModel.setThemeMode(it) }
                                    )

                                    if (activeRole == AppUserRole.DISTRIBUTOR_AGENT) {
                                        val agentLabel = currentUser?.agentName?.takeIf { it.isNotBlank() }
                                            ?: currentUser?.displayName?.takeIf { it.isNotBlank() }
                                            ?: "الموزع"
                                        Surface(
                                            color = BrandCyanPrimary.copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.6f)),
                                            modifier = Modifier
                                                .padding(end = 6.dp)
                                                .testTag("top_bar_agent_mode_badge")
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = "وضع الوكيل الميداني: $agentLabel",
                                                    color = BrandCyanPrimary,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 11.sp
                                                )
                                            }
                                        }
                                        Surface(
                                            color = CyberDarkCardElevated,
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, CyberBorder),
                                            modifier = Modifier
                                                .padding(end = 6.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    showCloudAccountMenuDialog = true
                                                }
                                                .testTag("top_bar_switch_role_btn")
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.SwapHoriz,
                                                    contentDescription = "تبديل الحساب أو تسجيل الخروج",
                                                    tint = TextPrimaryDark,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Text(
                                                    text = "تبديل الحساب / خروج",
                                                    color = TextPrimaryDark,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    } else {
                                        val isBalanced = invariantResult?.isValid ?: true
                                        val badgeColor = if (isBalanced) SemanticIncomeGreen else SemanticExpenseRed
                                        Surface(
                                            color = badgeColor.copy(alpha = 0.12f),
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f)),
                                            modifier = Modifier
                                                .padding(end = 4.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { selectedTabIndex = MainTab.all.indexOf(MainTab.Audit) /* Jump to Audit tab */ }
                                                .testTag("top_bar_invariant_badge")
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (isBalanced) Icons.Default.CheckCircle else Icons.Default.Warning,
                                                    contentDescription = null,
                                                    tint = badgeColor,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = if (isBalanced) "IFRS متزن" else "خلل",
                                                    color = badgeColor,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 10.5.sp
                                                )
                                            }
                                        }

                                        val activeRouter by appViewModel.activeRouterProfile.collectAsState()
                                        Surface(
                                            color = BrandCyanContainer,
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.5f)),
                                            modifier = Modifier
                                                .padding(end = 4.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { showRouterLoginScreen = true }
                                                .testTag("top_bar_router_pill")
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Router,
                                                    contentDescription = "Router",
                                                    tint = BrandCyanPrimary,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Text(
                                                    text = activeRouter?.name ?: "10.0.0.1",
                                                    color = TextPrimaryDark,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 10.5.sp
                                                )
                                            }
                                        }

                                        IconButton(
                                            onClick = {
                                                teamAccessCodesInitialTab = 0
                                                showTeamAccessCodesScreen = true
                                            },
                                            modifier = Modifier.testTag("top_bar_team_codes_btn")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Groups,
                                                contentDescription = "إدارة الوكلاء وأكواد نقاط البيع",
                                                tint = BrandCyanPrimary,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }

                                        val isAdmin by appViewModel.isAdmin.collectAsState()
                                        if (isAdmin) {
                                            IconButton(
                                                onClick = { showAdminDashboard = true },
                                                modifier = Modifier.testTag("top_bar_admin_dashboard_btn")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.AdminPanelSettings,
                                                    contentDescription = "لوحة تحكم المسؤول",
                                                    tint = Color(0xFFFFD700),
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }

                                        val subStatus by appViewModel.subscriptionStatus.collectAsState()
                                        val isProActive = subStatus.isPro && !subStatus.isExpired
                                        IconButton(
                                            onClick = { showSubscriptionScreen = true },
                                            modifier = Modifier.testTag("top_bar_subscription_btn")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.WorkspacePremium,
                                                contentDescription = "الاشتراك والتفعيل",
                                                tint = if (isProActive) Color(0xFFFFD700) else BrandCyanPrimary,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }

                                        IconButton(
                                            onClick = { showAiAssistant = true },
                                            modifier = Modifier.testTag("top_bar_ai_assistant_btn")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AutoAwesome,
                                                contentDescription = "مساعد سام الذكي",
                                                tint = BrandCyanPrimary,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }

                                        IconButton(
                                            onClick = { showCloudAccountMenuDialog = true },
                                            modifier = Modifier.testTag("top_bar_cloud_account_btn")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.SwapHoriz,
                                                contentDescription = "الحساب السحابي النشط وتبديل الحساب",
                                                tint = BrandCyanPrimary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                },
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = CyberDarkSurface
                                )
                            )
                        },
                        bottomBar = {
                            Surface(
                                color = CyberDarkSurface,
                                tonalElevation = 6.dp,
                                shadowElevation = 12.dp,
                                border = BorderStroke(1.dp, CyberBorder.copy(alpha = 0.7f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .windowInsetsPadding(WindowInsets.navigationBars)
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    visibleTabs.forEach { (index, tab) ->
                                        val isSelected = selectedTabIndex == index
                                        val tabTitle = MainTab.displayTitleForRole(tab, activeRole)
                                        Surface(
                                            onClick = { selectedTabIndex = index },
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (isSelected) BrandCyanPrimary.copy(alpha = 0.15f) else Color.Transparent,
                                            border = if (isSelected) BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.6f)) else null,
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag(tab.tag)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = tab.icon,
                                                    contentDescription = tabTitle,
                                                    tint = if (isSelected) BrandCyanPrimary else TextSecondaryDark,
                                                    modifier = Modifier.size(19.dp)
                                                )
                                                Text(
                                                    text = tabTitle,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (isSelected) BrandCyanPrimary else TextSecondaryDark
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                ) { innerPadding ->
                    val modifier = Modifier.padding(innerPadding)
                    when (selectedTabIndex) {
                        0 -> com.example.ui.screens.MikrotikOperationsScreen(
                            networkRepository = appViewModel.networkRepository,
                            viewModel = appViewModel,
                            onNavigateToDeviceMonitor = { showDeviceMonitorScreen = true },
                            onNavigateToQuickCardGenerator = { showQuickCardGeneratorScreen = true },
                            onNavigateToCardStudio = { selectedTabIndex = 6 },
                            onNavigateToWifiSpectrum = {
                                networkHubInitialTab = 5
                                selectedTabIndex = 7
                            },
                            onNavigateToAiAssistant = { showAiAssistant = true },
                            onNavigateToCloudSync = { showCloudSyncSheet = true },
                            onNavigateToRouterLogin = { showRouterLoginScreen = true },
                            onNavigateToHotspotUsers = { showHotspotUsersScreen = true },
                            onNavigateToSmartEngineer = { showSmartEngineerScreen = true },
                            onNavigateToTerminal = {
                                if (RoleAccessPolicy.canAccessRouterOsTerminal(activeRole)) {
                                    showRouterTerminalScreen = true
                                }
                            },
                            onNavigateToSubscription = { showSubscriptionScreen = true },
                            modifier = modifier
                        )
                        1 -> DashboardScreen(
                            viewModel = appViewModel,
                            onNavigateToQuickSale = { selectedTabIndex = 2 },
                            onNavigateToSales = { selectedTabIndex = 2 },
                            onNavigateToReceipts = {
                                vouchersInitialTab = 0
                                selectedTabIndex = 3
                            },
                            onNavigateToPayments = {
                                vouchersInitialTab = 1
                                selectedTabIndex = 3
                            },
                            onNavigateToReports = { selectedTabIndex = 8 },
                            onNavigateToWifiSpectrum = {
                                networkHubInitialTab = 5
                                selectedTabIndex = 7
                            },
                            onNavigateToAiAssistant = { showAiAssistant = true },
                            onNavigateToTerminal = {
                                if (RoleAccessPolicy.canAccessRouterOsTerminal(activeRole)) {
                                    showRouterTerminalScreen = true
                                }
                            },
                            onNavigateToCardStudio = { selectedTabIndex = 6 },
                            onOpenPosInbox = { tab ->
                                posInboxInitialTab = tab
                                showPosInboxScreen = true
                            },
                            onNavigateToSubscription = { showSubscriptionScreen = true },
                            onOpenNotifications = { showNotificationCenter = true },
                            onOpenResellerPortal = { showResellerPortal = true },
                            modifier = modifier
                        )
                        2 -> SalesScreen(
                            viewModel = appViewModel,
                            onOpenPosInbox = { tab ->
                                posInboxInitialTab = tab
                                showPosInboxScreen = true
                            },
                            onNavigateToSubscription = { showSubscriptionScreen = true },
                            modifier = modifier
                        )
                        3 -> VouchersScreen(viewModel = appViewModel, initialTab = vouchersInitialTab, modifier = modifier)
                        4 -> if (RoleAccessPolicy.canAccessPurchasesAndAssets(activeRole)) {
                            PurchasesAssetsScreen(viewModel = appViewModel, modifier = modifier)
                        } else {
                            SalesScreen(
                                viewModel = appViewModel,
                                onOpenPosInbox = { tab ->
                                    posInboxInitialTab = tab
                                    showPosInboxScreen = true
                                },
                                onNavigateToSubscription = { showSubscriptionScreen = true },
                                modifier = modifier
                            )
                        }
                        5 -> PartiesScreen(
                            viewModel = appViewModel,
                            onOpenTeamAccessCodes = { initialTab ->
                                teamAccessCodesInitialTab = initialTab
                                showTeamAccessCodesScreen = true
                            },
                            modifier = modifier
                        )
                        6 -> CardsAndPackagesMainScreen(viewModel = appViewModel, modifier = modifier)
                        7 -> if (RoleAccessPolicy.canAccessRouterOsSettings(activeRole)) {
                            NetworkHubScreen(
                                networkRepository = appViewModel.networkRepository,
                                viewModel = appViewModel,
                                initialTab = networkHubInitialTab,
                                onNavigateToSubscription = { showSubscriptionScreen = true },
                                onNavigateToCardStudio = { selectedTabIndex = 6 },
                                modifier = modifier
                            )
                        } else {
                            SalesScreen(
                                viewModel = appViewModel,
                                onNavigateToSubscription = { showSubscriptionScreen = true },
                                modifier = modifier
                            )
                        }
                        8 -> if (RoleAccessPolicy.canAccessNetProfitReports(activeRole)) {
                            ReportsScreen(viewModel = appViewModel, modifier = modifier)
                        } else {
                            SalesScreen(
                                viewModel = appViewModel,
                                onNavigateToSubscription = { showSubscriptionScreen = true },
                                modifier = modifier
                            )
                        }
                        9 -> if (RoleAccessPolicy.canAccessAuditAndInspection(activeRole)) {
                            AuditScreen(inspectorViewModel = inspectorViewModel, modifier = modifier)
                        } else {
                            SalesScreen(
                                viewModel = appViewModel,
                                onNavigateToSubscription = { showSubscriptionScreen = true },
                                modifier = modifier
                            )
                        }
                    }
                }
            }

                if (showCloudSyncSheet) {
                    CloudSyncSheet(
                        viewModel = appViewModel,
                        sheetState = syncSheetState,
                        onDismissRequest = { showCloudSyncSheet = false }
                    )
                }

                // Freemium Limit Alert Dialog (with 48h emergency invoice extension & dynamic reason)
                val showLimitDialog by appViewModel.showSubscriptionLimitDialog.collectAsState()
                val limitReason by appViewModel.subscriptionLimitReason.collectAsState()
                val dialogSubStatus by appViewModel.subscriptionStatus.collectAsState()
                if (showLimitDialog) {
                    val dialogTitle = when (limitReason) {
                        "DEVICE" -> "بلغت حد الأجهزة في الباقة المجانية"
                        "AGENT" -> "بلغت حد الوكلاء المسموح به"
                        else -> "بلغت الحد الشهري للفواتير (150/شهر)"
                    }
                    val dialogBody = when (limitReason) {
                        "DEVICE" -> com.example.domain.subscription.SubscriptionLimits.DEVICE_LIMIT_EXCEEDED_MESSAGE_AR
                        "AGENT" -> com.example.domain.subscription.SubscriptionLimits.AGENT_LIMIT_EXCEEDED_MESSAGE_AR
                        else -> com.example.domain.subscription.SubscriptionLimits.LIMIT_EXCEEDED_MESSAGE_AR
                    }
                    val canUseEmergency = limitReason == "INVOICE" &&
                        !dialogSubStatus.hasUsedEmergencyExtensionThisMonth &&
                        !dialogSubStatus.isPro

                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { appViewModel.dismissSubscriptionLimitDialog() },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = SemanticExpenseRed
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(dialogTitle, fontWeight = FontWeight.Bold)
                            }
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    text = dialogBody,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                if (canUseEmergency) {
                                    androidx.compose.material3.Button(
                                        onClick = { appViewModel.activateEmergencyInvoiceExtension() },
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("dialog_btn_emergency_extension")
                                    ) {
                                        Text(
                                            text = "تفعيل تمديد طوارئ 48 ساعة مجاناً",
                                            color = Color.Black,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = StatusOnlineBg,
                                    border = BorderStroke(1.dp, Color(0xFF25D366)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            val hwId = appViewModel.licenseManager.hardwareDeviceId
                                            com.example.util.WhatsAppDispatcher.sendTextMessage(
                                                context = this@MainActivity,
                                                phoneNumber = com.example.domain.subscription.SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER,
                                                message = com.example.domain.subscription.SubscriptionLimits.buildActivationWhatsAppMessage(hwId)
                                            )
                                        }
                                        .testTag("dialog_whatsapp_activation_row")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_whatsapp),
                                            contentDescription = "واتساب للتفعيل",
                                            tint = Color(0xFF25D366),
                                            modifier = Modifier.size(26.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = "للتفعيل راسلنا وتساب على الرقم 770446040",
                                                color = Color(0xFF25D366),
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp
                                            )
                                            Text(
                                                text = "انقر هنا لفتح المحادثة ومراسلتنا مباشرة",
                                                color = TextSecondaryDark,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            androidx.compose.material3.Button(
                                onClick = {
                                    appViewModel.dismissSubscriptionLimitDialog()
                                    showSubscriptionScreen = true
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD700)),
                                modifier = Modifier.testTag("dialog_btn_upgrade_now")
                            ) {
                                Text("عرض باقات الترقية", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                androidx.compose.material3.TextButton(
                                    onClick = {
                                        val hwId = appViewModel.licenseManager.hardwareDeviceId
                                        com.example.util.WhatsAppDispatcher.sendTextMessage(
                                            context = this@MainActivity,
                                            phoneNumber = com.example.domain.subscription.SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER,
                                            message = com.example.domain.subscription.SubscriptionLimits.buildActivationWhatsAppMessage(hwId)
                                        )
                                    },
                                    modifier = Modifier.testTag("dialog_btn_whatsapp_direct")
                                ) {
                                    Text("واتساب 770446040", color = Color(0xFF25D366), fontWeight = FontWeight.Bold)
                                }
                                androidx.compose.material3.TextButton(
                                    onClick = { appViewModel.dismissSubscriptionLimitDialog() }
                                ) {
                                    Text("إغلاق")
                                }
                            }
                        }
                    )
                }

                // Prompt to restore if remote cloud backup exists on empty/fresh app
                val pendingRestore by appViewModel.pendingCloudRestorePrompt.collectAsState()
                pendingRestore?.let { backup ->
                    val dateStr = if (backup.timestamp > 0L) {
                        com.example.util.TransactionDateUtils.formatDateTime(backup.timestamp)
                    } else "غير محدد"

                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { appViewModel.dismissCloudRestorePrompt() },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.CloudDone,
                                    contentDescription = null,
                                    tint = BrandCyanPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("استعادة النسخة الاحتياطية السحابية", fontWeight = FontWeight.Bold)
                            }
                        },
                        text = {
                            Column {
                                Text(
                                    text = "تم العثور على نسخة احتياطية سحابية سابقة لحسابك (${backup.userEmail}) بتاريخ $dateStr تحتوي على ${backup.documentsCount} مستنداً و ${backup.journalLinesCount} قيداً و ${backup.networkDevicesCount} جهازاً و ${backup.currencyRatesCount} سعر صرف و ${backup.cardTemplatesCount} قالب تصميم كروت.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "هل ترغب في استعادة بياناتك السحابية بالكامل الآن ومطابقتها محلياً في عملية ذرية واحدة؟",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        confirmButton = {
                            androidx.compose.material3.Button(
                                onClick = { appViewModel.restorePendingCloudBackup() },
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                modifier = Modifier.testTag("btn_confirm_restore_cloud")
                            ) {
                                Text("استعادة من السحابة الآن")
                            }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(
                                onClick = { appViewModel.dismissCloudRestorePrompt() },
                                modifier = Modifier.testTag("btn_dismiss_restore_cloud")
                            ) {
                                Text("تخطي والبدء بحساب فارغ")
                            }
                        }
                    )
                }

                // Alert when automatic cloud pull is halted to protect newer local accounting data
                val pendingSyncConflict by appViewModel.pendingSyncOverwriteConflictPrompt.collectAsState()
                pendingSyncConflict?.let { conflict ->
                    val cloudDateStr = if (conflict.remoteMeta.timestamp > 0L) {
                        com.example.util.TransactionDateUtils.formatDateTime(conflict.remoteMeta.timestamp)
                    } else "غير محدد"
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { appViewModel.dismissSyncConflictPrompt() },
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = "تنبيه حماية البيانات المحلية",
                                    tint = SemanticExpenseRed
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("تنبيه تعارض المزامنة السحابية", fontWeight = FontWeight.Bold)
                            }
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "تم إيقاف السحب السحابي التلقائي لحماية بياناتك المحلية من الفقدان؛ حيث توجد ${conflict.localReport.newerDocumentsCount} فواتير/مستندات و ${conflict.localReport.newerJournalEntriesCount} قيود يومية أُنشئت محلياً بعد آخر مزامنة.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "النسخة السحابية المتاحة (${conflict.remoteMeta.userEmail}) بتاريخ $cloudDateStr تحتوي على ${conflict.remoteMeta.documentsCount} مستنداً و ${conflict.remoteMeta.journalLinesCount} قيداً.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "يرجى اختيار ما إذا كنت تريد استبدال قاعدة البيانات المحلية بالنسخة السحابية، أو رفع بياناتك المحلية إلى السحابة.",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        },
                        confirmButton = {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                horizontalAlignment = Alignment.End
                            ) {
                                androidx.compose.material3.Button(
                                    onClick = { appViewModel.pushLocalChangesInsteadOfPull() },
                                    colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("btn_sync_conflict_push_local")
                                ) {
                                    Text("رفع بياناتي المحلية للسحابة", fontWeight = FontWeight.Bold)
                                }
                                androidx.compose.material3.Button(
                                    onClick = { appViewModel.confirmOverwriteLocalWithCloudBackup() },
                                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("btn_sync_conflict_confirm_overwrite")
                                ) {
                                    Text("استبدال المحلي بالسحابة (تأكيد)", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(
                                onClick = { appViewModel.dismissSyncConflictPrompt() },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("btn_sync_conflict_dismiss")
                            ) {
                                Text("إلغاء والإبقاء على المحلي")
                            }
                        }
                    )
                }

                if (showCloudAccountMenuDialog) {
                    val activeEmail = currentUser?.email?.takeIf {
                        it.isNotBlank() && !it.endsWith("@sammikrotik.local")
                    } ?: "غير مرتبط ببريد خارجي"
                    val boundCodeLabel = currentUser?.accessCode?.takeIf { it.isNotBlank() }
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { showCloudAccountMenuDialog = false },
                        title = {
                            Text(
                                text = "الحساب السحابي النشط: $activeEmail • تبديل الحساب / خروج",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "الصفة الحالية: ${activeRole.badgeAr}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "البريد السحابي: $activeEmail",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (boundCodeLabel != null) {
                                    Text(
                                        text = "الكود المرتبط: $boundCodeLabel",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = BrandCyanPrimary
                                    )
                                }
                                Text(
                                    text = "يمكنك تسجيل الخروج أو تبديل الحساب للعودة إلى بوابة اختيار الدور على شاشة البداية.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        confirmButton = {
                            androidx.compose.material3.Button(
                                onClick = triggerAccountSwitchToSplash,
                                colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed),
                                modifier = Modifier.testTag("btn_confirm_logout_switch_account")
                            ) {
                                Text("تسجيل الخروج / تبديل الحساب", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(
                                onClick = { showCloudAccountMenuDialog = false }
                            ) {
                                Text("إغلاق")
                            }
                        }
                    )
                }
                if (!showSplashScreen && isAppLocked) {
                    com.example.ui.screens.AppLockScreen(
                        appLockManager = appLockManager
                    )
                }
            }
            }
        }
    }
}



/**
 * Audit & Inspector Host screen with direct access to Core Double-Entry accounting verification tools.
 */
@Composable
private fun AuditScreen(
    inspectorViewModel: InspectorViewModel,
    modifier: Modifier = Modifier
) {
    var auditSubTab by rememberSaveable { mutableIntStateOf(0) }

    Column(modifier = modifier.fillMaxSize()) {
        ScrollableTabRow(
            selectedTabIndex = auditSubTab,
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            edgePadding = 8.dp
        ) {
            Tab(
                selected = auditSubTab == 0,
                onClick = { auditSubTab = 0 },
                text = { Text("السلامة والاتزان", fontWeight = FontWeight.Bold) },
                icon = { Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.testTag("audit_subtab_health")
            )
            Tab(
                selected = auditSubTab == 1,
                onClick = { auditSubTab = 1 },
                text = { Text("دليل الحسابات الموحد", fontWeight = FontWeight.Bold) },
                icon = { Icon(Icons.Default.AccountTree, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.testTag("audit_subtab_accounts")
            )
            Tab(
                selected = auditSubTab == 2,
                onClick = { auditSubTab = 2 },
                text = { Text("دفتر اليومية العام", fontWeight = FontWeight.Bold) },
                icon = { Icon(Icons.Default.Book, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.testTag("audit_subtab_journal")
            )
            Tab(
                selected = auditSubTab == 3,
                onClick = { auditSubTab = 3 },
                text = { Text("ميزان المراجعة", fontWeight = FontWeight.Bold) },
                icon = { Icon(Icons.Default.AccountBalance, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.testTag("audit_subtab_trial_balance")
            )
        }

        Box(modifier = Modifier.fillMaxSize()) {
            when (auditSubTab) {
                0 -> HealthCheckScreen(inspectorViewModel)
                1 -> ChartOfAccountsScreen(inspectorViewModel)
                2 -> JournalBrowserScreen(inspectorViewModel)
                3 -> TrialBalanceScreen(inspectorViewModel)
            }
        }
    }
}
