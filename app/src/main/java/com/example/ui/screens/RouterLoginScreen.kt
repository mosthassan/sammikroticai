package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import com.example.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.minimumInteractiveComponentSize
import com.example.data.network.ConnectionTestResult
import com.example.data.network.DiscoveredRouter
import com.example.data.network.DeviceStatus
import com.example.data.network.RouterConnectMode
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.network.RouterDiscoveryClient
import com.example.data.network.RouterLinkFilter
import com.example.data.network.RouterLinkMode
import com.example.data.network.RouterProfileDeduplicator
import com.example.data.network.RouterProfilesRepository
import com.example.data.network.remote.CloudTunnelEndpointValidator
import com.example.data.network.remote.RemoteAccessProvisioner
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.data.auth.AppUserRole
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.viewmodel.AppViewModel
import kotlinx.coroutines.launch

/**
 * Router Login & Multi-Router Connection Portal (Matching MKCards v2.0.1 Screenshot 1 & 2).
 * Allows network engineers to manage multiple routers, test connection probes to port 8728,
 * quick-connect via lightning button, or enter the application in offline mode.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouterLoginScreen(
    repository: RouterProfilesRepository,
    viewModel: AppViewModel,
    onLoginSuccess: (RouterConnectionProfile) -> Unit,
    onOfflineEnter: () -> Unit,
    onSwitchAccountOrRole: (() -> Unit)? = null,
    onOpenSubscription: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val appLockManager = remember(context) { com.example.util.AppLockManager.getInstance(context) }
    val scope = rememberCoroutineScope()
    val profiles by repository.profiles.collectAsState()
    val activeProfile by repository.activeProfile.collectAsState()
    val currentUser by viewModel.currentUser.collectAsState()

    var selectedTab by rememberSaveable {
        mutableIntStateOf(if (repository.profiles.value.isNotEmpty()) 1 else 0)
    }
    var isCreatingNewProfile by rememberSaveable { mutableStateOf(false) }
    var selectedProfileId by rememberSaveable {
        mutableStateOf(activeProfile?.id ?: profiles.firstOrNull()?.id ?: "")
    }

    // Credentials Form State
    var editingProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    var connectionType by rememberSaveable { mutableStateOf(RouterConnectionType.IP) }
    var hostInput by rememberSaveable { mutableStateOf("") }
    var portInput by rememberSaveable { mutableStateOf("8728") }
    var usernameInput by rememberSaveable { mutableStateOf("") }
    var passwordInput by rememberSaveable { mutableStateOf("") }
    var isPasswordVisible by rememberSaveable { mutableStateOf(false) }
    var rememberPassword by rememberSaveable { mutableStateOf(true) }
    var syncDbOnLogin by rememberSaveable { mutableStateOf(true) }
    var ignoreSessionsOnSync by rememberSaveable { mutableStateOf(false) }
    var isAdvancedExpanded by rememberSaveable { mutableStateOf(false) }
    var customRouterName by rememberSaveable { mutableStateOf("") }
    var radiusHostInput by rememberSaveable { mutableStateOf("") }
    var routerMacInput by rememberSaveable { mutableStateOf("") }
    var cloudRelayEndpointInput by rememberSaveable {
        mutableStateOf(RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT)
    }
    var cloudLanFallbackInput by rememberSaveable { mutableStateOf("") }
    var cloudSupportPassInput by remember { mutableStateOf("") }
    var draftCloudRouterIdInput by rememberSaveable { mutableStateOf("") }
    var editingCloudProtocol by rememberSaveable { mutableStateOf("") }
    var editingCertSha256 by rememberSaveable { mutableStateOf("") }
    var cloudUpgradeDialogMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var discoveredRouters by remember { mutableStateOf<List<DiscoveredRouter>>(emptyList()) }
    var isScanningRouters by remember { mutableStateOf(false) }
    var discoveryError by remember { mutableStateOf<String?>(null) }

    // Test connection probe feedback
    var isTestingConnection by rememberSaveable { mutableStateOf(false) }
    var connectionTestResult by remember { mutableStateOf<ConnectionTestResult?>(null) }

    // Authentication and real connection feedback states
    var isAuthenticatingWithRouter by remember { mutableStateOf(false) }
    var isRefreshingAll by remember { mutableStateOf(false) }
    var authJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var authErrorTitle by remember { mutableStateOf<String?>(null) }
    var authErrorMessage by remember { mutableStateOf<String?>(null) }

    suspend fun completeLogin(profile: RouterConnectionProfile) {
        viewModel.switchToNetworkOwnerRole()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            onLoginSuccess(profile)
        }
    }

    // Backup restore dialog
    var showRestoreBackupDialog by rememberSaveable { mutableStateOf(false) }
    var restoreBackupText by rememberSaveable { mutableStateOf("") }
    var restoreError by rememberSaveable { mutableStateOf<String?>(null) }

    // Delete confirmation dialog
    var profileToDelete by remember { mutableStateOf<RouterConnectionProfile?>(null) }

    fun loadProfileIntoForm(profile: RouterConnectionProfile) {
        isCreatingNewProfile = false
        editingProfileId = profile.id
        connectionType = profile.connectionType
        hostInput = if (profile.connectionType == RouterConnectionType.CLOUD) {
            profile.cloudRouterId.ifBlank { profile.host }
        } else {
            profile.host
        }
        portInput = profile.apiPort.toString()
        usernameInput = profile.username
        passwordInput = profile.password
        rememberPassword = profile.isRememberPassword
        syncDbOnLogin = profile.syncDatabaseOnLogin
        ignoreSessionsOnSync = profile.ignoreSessionsOnSync
        customRouterName = profile.name
        radiusHostInput = profile.radiusHost
        routerMacInput = profile.routerMac
        cloudRelayEndpointInput = profile.cloudRelayEndpoint.ifBlank {
            RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT
        }
        cloudLanFallbackInput = profile.effectiveLanHost
        cloudSupportPassInput = ""
        draftCloudRouterIdInput = profile.cloudRouterId
        editingCloudProtocol = profile.cloudTunnelProtocol
        editingCertSha256 = profile.routerTlsCertSha256
        isPasswordVisible = false
        selectedTab = 0
    }

    fun resetForm(markNew: Boolean = true) {
        isCreatingNewProfile = markNew
        editingProfileId = null
        connectionType = RouterConnectionType.IP
        hostInput = ""
        portInput = "8728"
        usernameInput = ""
        passwordInput = ""
        rememberPassword = true
        syncDbOnLogin = true
        ignoreSessionsOnSync = false
        isAdvancedExpanded = false
        isPasswordVisible = false
        customRouterName = ""
        radiusHostInput = ""
        routerMacInput = ""
        cloudRelayEndpointInput = RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT
        cloudLanFallbackInput = ""
        cloudSupportPassInput = ""
        draftCloudRouterIdInput = ""
        editingCloudProtocol = ""
        editingCertSha256 = ""
        connectionTestResult = null
    }

    LaunchedEffect(selectedTab, profiles, activeProfile) {
        if (selectedTab == 0 && !isCreatingNewProfile && editingProfileId == null && hostInput.isBlank()) {
            val savedTarget = activeProfile ?: profiles.firstOrNull()
            if (savedTarget != null) {
                loadProfileIntoForm(savedTarget)
            }
        }
    }

    fun connectDiscoveredRouter(router: DiscoveredRouter) {
        val savedProfile = profiles.firstOrNull { it.host.equals(router.ipAddress, ignoreCase = true) }
        if (savedProfile != null) {
            selectedProfileId = savedProfile.id
            authJob?.cancel()
            authJob = scope.launch {
                try {
                    isAuthenticatingWithRouter = true
                    authErrorTitle = null
                    authErrorMessage = null
                    val profileWithMac = savedProfile.copy(routerMac = router.macAddress)
                    repository.saveProfile(profileWithMac)
                    val discoveredConnectMode = if (profileWithMac.linkMode == RouterLinkMode.DUAL) {
                        RouterConnectMode.AUTO_PREFER_LAN
                    } else {
                        RouterConnectMode.LOCAL_ONLY
                    }
                    val result = viewModel.verifyAndConnectRouter(
                        profileWithMac,
                        connectMode = discoveredConnectMode
                    )
                    if (result.isSuccess) {
                        completeLogin(profileWithMac)
                    } else {
                        authErrorTitle = "تعذر الاتصال بالراوتر (${router.identity})"
                        authErrorMessage = result.exceptionOrNull()?.message ?: "فشل الاتصال بالراوتر"
                    }
                } finally {
                    isAuthenticatingWithRouter = false
                }
            }
        } else {
            resetForm()
            hostInput = router.ipAddress
            customRouterName = router.identity
            routerMacInput = router.macAddress
            usernameInput = "admin"
            passwordInput = ""
            selectedTab = 0
        }
    }

    fun scanForRouters() {
        scope.launch {
            isScanningRouters = true
            discoveryError = null
            RouterDiscoveryClient(context).discover().fold(
                onSuccess = { discoveredRouters = it },
                onFailure = {
                    discoveryError = it.message ?: "تعذر اكتشاف أجهزة الشبكة."
                }
            )
            isScanningRouters = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CyberDarkCanvas)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .padding(14.dp)
        ) {
            // 1. Top Branded Header (Matching MkCards Header v2.0.1)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("router_login_header_card"),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF0F3A47)),
                border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Right side (RTL title & version)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.Black,
                            border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.5f)),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.app_logo),
                                contentDescription = "شعار سام ميكروتك الرسمي",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Fit
                            )
                        }
                        Column {
                            Text(
                                text = "سام ميكروتك",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimaryDark
                            )
                            val activeEmailLabel = currentUser?.email?.takeIf {
                                it.isNotBlank() && !it.endsWith("@sammikrotik.local")
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF134E5E)
                            ) {
                                Text(
                                    text = if (activeEmailLabel != null) "👑 $activeEmailLabel" else "v2.0.1 • بوابة اتصال الميكروتك",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MikroTikCyan,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    // Left side toggles: Switch Account/Role, Language & Theme
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onSwitchAccountOrRole != null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF174C5B),
                                border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSwitchAccountOrRole() }
                                    .testTag("router_login_switch_account_btn")
                            ) {
                                Text(
                                    text = "تبديل الحساب / خروج",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MikroTikCyan,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                Toast.makeText(context, "اللغة الحالية: العربية", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF174C5B))
                                .testTag("btn_lang_toggle")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = "Language",
                                tint = TextPrimaryDark,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                Toast.makeText(context, "الوضع الليلي عالي التباين مفعل", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF174C5B))
                                .testTag("btn_theme_toggle")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Nightlight,
                                contentDescription = "Theme",
                                tint = SemanticWarningAmber,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 2. Login, saved routers, and local discovery tabs (Exclusively for NETWORK_OWNER)
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = CyberDarkCardElevated,
                contentColor = MikroTikCyan,
                indicator = { tabPositions ->
                    TabRowDefaults.SecondaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                        color = MikroTikCyan,
                        height = 3.dp
                    )
                },
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, CyberBorder, RoundedCornerShape(14.dp))
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            text = "بيانات الدخول",
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 14.sp
                        )
                    },
                    icon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Login,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    selectedContentColor = MikroTikCyan,
                    unselectedContentColor = TextMutedDark,
                    modifier = Modifier.testTag("tab_login_credentials")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            text = "الراوترات المسجّلة",
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 14.sp
                        )
                    },
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Router,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    selectedContentColor = MikroTikCyan,
                    unselectedContentColor = TextMutedDark,
                    modifier = Modifier.testTag("tab_saved_routers")
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = {
                        selectedTab = 2
                        if (discoveredRouters.isEmpty() && !isScanningRouters) scanForRouters()
                    },
                    text = {
                        Text(
                            text = "الأجهزة المكتشفة",
                            fontWeight = if (selectedTab == 2) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 14.sp
                        )
                    },
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Wifi,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    selectedContentColor = MikroTikCyan,
                    unselectedContentColor = TextMutedDark,
                    modifier = Modifier.testTag("tab_discovered_routers")
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 3. Tab Body
            Box(modifier = Modifier.weight(1f)) {
                if (selectedTab == 1) {
                    // TAB 1: الراوترات المسجلة
                    SavedRoutersTabContent(
                        profiles = profiles,
                        selectedProfileId = selectedProfileId,
                        onSelectProfile = { selectedProfileId = it },
                        onQuickConnect = { profile, connectMode ->
                            if (connectMode == RouterConnectMode.CLOUD_ONLY &&
                                !com.example.util.LicenseManager.getInstance(context).hasRemoteRouterAccess()
                            ) {
                                cloudUpgradeDialogMessage = com.example.domain.subscription.SubscriptionLimits.REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR
                                return@SavedRoutersTabContent
                            }
                            authJob?.cancel()
                            authJob = scope.launch {
                                try {
                                    isAuthenticatingWithRouter = true
                                    authErrorMessage = null
                                    authErrorTitle = null
                                    val res = viewModel.verifyAndConnectRouter(profile, connectMode = connectMode)
                                    if (res.isSuccess) {
                                        val modeDoneMsg = when (connectMode) {
                                            RouterConnectMode.LOCAL_ONLY -> "تم الاتصال المحلي بالراوتر بنجاح"
                                            RouterConnectMode.CLOUD_ONLY -> "تم الاتصال عن بُعد عبر الكلاود بنجاح"
                                            else -> "تم الاتصال الحقيقي بالراوتر بنجاح"
                                        }
                                        Toast.makeText(context, modeDoneMsg, Toast.LENGTH_SHORT).show()
                                        completeLogin(profile)
                                    } else {
                                        val msg = res.exceptionOrNull()?.message ?: "فشل الاتصال بالراوتر"
                                        if (msg.contains("402")) {
                                            cloudUpgradeDialogMessage = msg
                                        } else {
                                            authErrorTitle = "تعذر الاتصال بالراوتر (${profile.name.ifBlank { profile.host }})"
                                            authErrorMessage = msg
                                        }
                                    }
                                } finally {
                                    isAuthenticatingWithRouter = false
                                }
                            }
                        },
                        onEditProfile = { profile ->
                            loadProfileIntoForm(profile)
                        },
                        onDeleteProfile = { profile ->
                            profileToDelete = profile
                        },
                        onAddNew = {
                            resetForm()
                            selectedTab = 0
                        },
                        onRefreshAll = {
                            if (isRefreshingAll) return@SavedRoutersTabContent
                            scope.launch {
                                isRefreshingAll = true
                                try {
                                    val provisioner = RemoteAccessProvisioner.createDefault(context)
                                    val hasRemoteLicense = com.example.util.LicenseManager.getInstance(context).hasRemoteRouterAccess()
                                    for (p in profiles) {
                                        val res = when (p.linkMode) {
                                            RouterLinkMode.CLOUD_ONLY -> {
                                                if (!hasRemoteLicense) {
                                                    ConnectionTestResult(false, 0L, "")
                                                } else {
                                                    val status = provisioner.verifyCloudStatus(
                                                        routerId = p.cloudRouterId,
                                                        relayEndpoint = p.cloudRelayEndpoint,
                                                        probePort = p.apiPort
                                                    )
                                                    ConnectionTestResult(
                                                        success = status.isOnline,
                                                        latencyMs = status.latencyMs ?: 0L,
                                                        message = status.errorMessage ?: ""
                                                    )
                                                }
                                            }
                                            RouterLinkMode.DUAL -> {
                                                val lanRes = repository.testConnection(p.effectiveLanHost, p.apiPort)
                                                if (lanRes.success || !hasRemoteLicense) {
                                                    lanRes
                                                } else {
                                                    val status = provisioner.verifyCloudStatus(
                                                        routerId = p.cloudRouterId,
                                                        relayEndpoint = p.cloudRelayEndpoint,
                                                        probePort = p.apiPort
                                                    )
                                                    ConnectionTestResult(
                                                        success = status.isOnline,
                                                        latencyMs = status.latencyMs ?: 0L,
                                                        message = status.errorMessage ?: ""
                                                    )
                                                }
                                            }
                                            RouterLinkMode.LOCAL_ONLY -> {
                                                repository.testConnection(p.effectiveLanHost.ifBlank { p.host }, p.apiPort)
                                            }
                                        }
                                        repository.saveProfile(
                                            p.copy(
                                                lastLatencyMs = if (res.success) res.latencyMs else null,
                                                status = if (res.success) DeviceStatus.ONLINE else DeviceStatus.OFFLINE
                                            )
                                        )
                                    }
                                    Toast.makeText(context, "تم تحديث استجابة الراوترات", Toast.LENGTH_SHORT).show()
                                } finally {
                                    isRefreshingAll = false
                                }
                            }
                        },
                        onLoginSelected = {
                            val target = profiles.find { it.id == selectedProfileId } ?: profiles.firstOrNull()
                            if (target != null) {
                                authJob?.cancel()
                                authJob = scope.launch {
                                    try {
                                        isAuthenticatingWithRouter = true
                                        authErrorMessage = null
                                        authErrorTitle = null
                                        val res = viewModel.verifyAndConnectRouter(
                                            target,
                                            connectMode = RouterConnectMode.AUTO_PREFER_LAN
                                        )
                                        if (res.isSuccess) {
                                            Toast.makeText(context, "تم الاتصال الحقيقي بالراوتر بنجاح", Toast.LENGTH_SHORT).show()
                                            completeLogin(target)
                                        } else {
                                            val msg = res.exceptionOrNull()?.message ?: "فشل الاتصال بالراوتر"
                                            if (msg.contains("402")) {
                                                cloudUpgradeDialogMessage = msg
                                            } else {
                                                authErrorTitle = "تعذر تسجيل الدخول للراوتر (${target.name.ifBlank { target.host }})"
                                                authErrorMessage = msg
                                            }
                                        }
                                    } finally {
                                        isAuthenticatingWithRouter = false
                                    }
                                }
                            } else {
                                Toast.makeText(context, "يرجى اختيار راوتر أولاً", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onOfflineEnter = {
                            viewModel.switchToNetworkOwnerRole()
                            onOfflineEnter()
                        },
                        onRestoreBackup = {
                            restoreBackupText = ""
                            restoreError = null
                            showRestoreBackupDialog = true
                        }
                    )
                } else if (selectedTab == 0) {
                    // TAB 0: بيانات الدخول
                    val editingProfile = remember(editingProfileId, profiles) {
                        editingProfileId?.let { id -> profiles.find { it.id == id } }
                    }
                    LoginCredentialsTabContent(
                        editingProfileId = editingProfileId,
                        editingProfile = editingProfile,
                        connectionType = connectionType,
                        onConnectionTypeChange = { newType ->
                            val previousType = connectionType
                            if (newType != previousType) {
                                when {
                                    previousType != RouterConnectionType.CLOUD && newType == RouterConnectionType.CLOUD -> {
                                        // Preserve current LAN/Domain host before loading the Cloud Router ID.
                                        if (hostInput.isNotBlank()) {
                                            cloudLanFallbackInput = hostInput.trim()
                                        }
                                        hostInput = draftCloudRouterIdInput.ifBlank {
                                            editingProfile?.cloudRouterId.orEmpty()
                                        }
                                    }
                                    previousType == RouterConnectionType.CLOUD && newType != RouterConnectionType.CLOUD -> {
                                        // Preserve current Cloud Router ID before restoring LAN/Domain host.
                                        if (hostInput.isNotBlank()) {
                                            draftCloudRouterIdInput = hostInput.trim()
                                        }
                                        hostInput = cloudLanFallbackInput.ifBlank {
                                            editingProfile?.effectiveLanHost.orEmpty()
                                        }
                                    }
                                }
                                connectionType = newType
                            }
                            connectionTestResult = null
                        },
                        hostInput = hostInput,
                        onHostChange = {
                            hostInput = it
                            if (connectionType == RouterConnectionType.CLOUD) {
                                draftCloudRouterIdInput = it
                            } else {
                                cloudLanFallbackInput = it
                            }
                            connectionTestResult = null
                        },
                        cloudRelayEndpointInput = cloudRelayEndpointInput,
                        onCloudRelayEndpointChange = {
                            cloudRelayEndpointInput = it
                            connectionTestResult = null
                        },
                        cloudLanFallbackInput = cloudLanFallbackInput,
                        onCloudLanFallbackChange = { cloudLanFallbackInput = it },
                        cloudSupportPassInput = cloudSupportPassInput,
                        onCloudSupportPassChange = {
                            cloudSupportPassInput = it
                            connectionTestResult = null
                        },
                        portInput = portInput,
                        onPortChange = {
                            portInput = it
                            connectionTestResult = null
                        },
                        usernameInput = usernameInput,
                        onUsernameChange = { usernameInput = it },
                        passwordInput = passwordInput,
                        onPasswordChange = { passwordInput = it },
                        isPasswordVisible = isPasswordVisible,
                        onTogglePasswordVisibility = {
                            if (isPasswordVisible) {
                                isPasswordVisible = false
                            } else if (passwordInput.isNotEmpty()) {
                                appLockManager.runWithSensitiveActionAuth(
                                    context = context,
                                    title = "عرض كلمة مرور الراوتر",
                                    subtitle = "تحقق بالبصمة أو رمز قفل الهاتف لإظهار كلمة المرور",
                                    onError = { err ->
                                        Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                    },
                                    onAuthorized = {
                                        isPasswordVisible = true
                                    }
                                )
                            } else {
                                isPasswordVisible = true
                            }
                        },
                        rememberPassword = rememberPassword,
                        onRememberPasswordChange = { rememberPassword = it },
                        syncDbOnLogin = syncDbOnLogin,
                        onSyncDbChange = { syncDbOnLogin = it },
                        ignoreSessionsOnSync = ignoreSessionsOnSync,
                        onIgnoreSessionsChange = { ignoreSessionsOnSync = it },
                        isAdvancedExpanded = isAdvancedExpanded,
                        onToggleAdvanced = { isAdvancedExpanded = !isAdvancedExpanded },
                        customRouterName = customRouterName,
                        onCustomRouterNameChange = { customRouterName = it },
                        routerMac = routerMacInput,
                        radiusHostInput = radiusHostInput,
                        onRadiusHostChange = { radiusHostInput = it },
                        isTestingConnection = isTestingConnection,
                        connectionTestResult = connectionTestResult,
                        onTestConnection = {
                            scope.launch {
                                isTestingConnection = true
                                val port = portInput.toIntOrNull() ?: RemoteAccessProvisioner.DEFAULT_CLOUD_API_PORT
                                if (connectionType == RouterConnectionType.CLOUD) {
                                    val cleanSupportPass = cloudSupportPassInput.trim()
                                    if (cleanSupportPass.isBlank() &&
                                        !com.example.util.LicenseManager.getInstance(context).hasRemoteRouterAccess()
                                    ) {
                                        val msg = com.example.domain.subscription.SubscriptionLimits.REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR
                                        cloudUpgradeDialogMessage = msg
                                        connectionTestResult = ConnectionTestResult(
                                            success = false,
                                            latencyMs = 0L,
                                            message = msg,
                                            errorCode = "402"
                                        )
                                        isTestingConnection = false
                                        return@launch
                                    }
                                    val provisioner = RemoteAccessProvisioner.createDefault(context)
                                    val status = provisioner.verifyCloudStatus(
                                        routerId = hostInput.trim(),
                                        relayEndpoint = cloudRelayEndpointInput.trim(),
                                        probePort = port,
                                        supportPass = cleanSupportPass
                                    )
                                    if (status.isSubscriptionRequired402) {
                                        val msg = status.errorMessage
                                            ?: com.example.domain.subscription.SubscriptionLimits.REMOTE_ACCESS_PRO_MAX_ONLY_MESSAGE_AR
                                        cloudUpgradeDialogMessage = msg
                                        connectionTestResult = ConnectionTestResult(
                                            success = false,
                                            latencyMs = 0L,
                                            message = msg,
                                            errorCode = "402"
                                        )
                                    } else if (status.isOnline) {
                                        val lat = status.latencyMs ?: 1L
                                        connectionTestResult = ConnectionTestResult(
                                            success = true,
                                            latencyMs = lat,
                                            message = "✅ الراوتر متصل ببوابة كلاود SamMikrotik وجاهز (${lat}ms)"
                                        )
                                    } else {
                                        connectionTestResult = ConnectionTestResult(
                                            success = false,
                                            latencyMs = 0L,
                                            message = status.errorMessage
                                                ?: RemoteAccessProvisioner.formatCloudTunnelErrorArabic(
                                                    rawError = null,
                                                    targetPort = port
                                                )
                                        )
                                    }
                                } else {
                                    val res = repository.testConnection(hostInput.trim(), port)
                                    connectionTestResult = res
                                }
                                isTestingConnection = false
                            }
                        },
                        onLoginAndSave = {
                            if (hostInput.isBlank()) {
                                val emptyPrompt = if (connectionType == RouterConnectionType.CLOUD) {
                                    "يرجى إدخال معرّف الراوتر السحابي (Cloud Router ID)"
                                } else {
                                    "يرجى كتابة عنوان الراوتر أو الرابط"
                                }
                                Toast.makeText(context, emptyPrompt, Toast.LENGTH_SHORT).show()
                                return@LoginCredentialsTabContent
                            }
                            val port = portInput.toIntOrNull() ?: RemoteAccessProvisioner.DEFAULT_CLOUD_API_PORT
                            val candidateUser = usernameInput.trim().ifEmpty { "admin" }
                            val candidateMatchProbe = if (connectionType == RouterConnectionType.CLOUD) {
                                val cleanId = hostInput.trim()
                                val cleanLan = cloudLanFallbackInput.trim()
                                RouterConnectionProfile(
                                    id = editingProfileId.orEmpty(),
                                    connectionType = RouterConnectionType.CLOUD,
                                    host = cleanLan.ifBlank { cleanId },
                                    apiPort = port,
                                    username = candidateUser,
                                    cloudRouterId = cleanId
                                )
                            } else {
                                RouterConnectionProfile(
                                    id = editingProfileId.orEmpty(),
                                    connectionType = connectionType,
                                    host = hostInput.trim(),
                                    apiPort = port,
                                    username = candidateUser
                                )
                            }
                            val matchedExisting = editingProfileId?.let { id -> profiles.find { it.id == id } }
                                ?: profiles.find { RouterProfileDeduplicator.areSameRouter(it, candidateMatchProbe) }
                            val resolvedProfileId = matchedExisting?.id ?: java.util.UUID.randomUUID().toString()
                            val nameToUse = if (customRouterName.isNotBlank()) customRouterName.trim() else hostInput.trim()

                            val profile = if (connectionType == RouterConnectionType.CLOUD) {
                                val validatedRelay = try {
                                    CloudTunnelEndpointValidator.validateRelayEndpoint(cloudRelayEndpointInput.trim())
                                } catch (e: Exception) {
                                    Toast.makeText(
                                        context,
                                        e.message ?: "رابط بوابة كلاود SamMikrotik غير صالح (يجب أن يبدأ بـ wss://)",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    return@LoginCredentialsTabContent
                                }
                                val cleanRouterId = hostInput.trim()
                                val cleanLanFallback = cloudLanFallbackInput.trim()
                                    .ifBlank { matchedExisting?.effectiveLanHost.orEmpty() }
                                RouterConnectionProfile(
                                    id = resolvedProfileId,
                                    name = nameToUse,
                                    connectionType = RouterConnectionType.CLOUD,
                                    host = cleanLanFallback.ifBlank { cleanRouterId },
                                    routerMac = routerMacInput.ifBlank { matchedExisting?.routerMac.orEmpty() },
                                    apiPort = port,
                                    username = candidateUser,
                                    password = passwordInput,
                                    isRememberPassword = rememberPassword,
                                    syncDatabaseOnLogin = syncDbOnLogin,
                                    ignoreSessionsOnSync = ignoreSessionsOnSync,
                                    radiusHost = radiusHostInput.trim(),
                                    isActive = false,
                                    lastLatencyMs = matchedExisting?.lastLatencyMs,
                                    status = matchedExisting?.status ?: DeviceStatus.UNCHECKED,
                                    lastConnectedAt = matchedExisting?.lastConnectedAt,
                                    cloudRouterId = cleanRouterId,
                                    cloudRelayEndpoint = validatedRelay,
                                    cloudTunnelEnabled = true,
                                    cloudTunnelProtocol = editingCloudProtocol.ifBlank {
                                        matchedExisting?.cloudTunnelProtocol.orEmpty()
                                    },
                                    routerTlsCertSha256 = editingCertSha256.ifBlank {
                                        matchedExisting?.routerTlsCertSha256.orEmpty()
                                    }
                                )
                            } else {
                                RouterConnectionProfile(
                                    id = resolvedProfileId,
                                    name = nameToUse,
                                    connectionType = connectionType,
                                    host = hostInput.trim(),
                                    routerMac = routerMacInput.ifBlank { matchedExisting?.routerMac.orEmpty() },
                                    apiPort = port,
                                    username = candidateUser,
                                    password = passwordInput,
                                    isRememberPassword = rememberPassword,
                                    syncDatabaseOnLogin = syncDbOnLogin,
                                    ignoreSessionsOnSync = ignoreSessionsOnSync,
                                    radiusHost = radiusHostInput.trim(),
                                    isActive = false,
                                    lastLatencyMs = matchedExisting?.lastLatencyMs,
                                    status = matchedExisting?.status ?: DeviceStatus.UNCHECKED,
                                    lastConnectedAt = matchedExisting?.lastConnectedAt,
                                    cloudRouterId = matchedExisting?.cloudRouterId.orEmpty(),
                                    cloudRelayEndpoint = matchedExisting?.cloudRelayEndpoint.orEmpty(),
                                    cloudTunnelEnabled = matchedExisting?.cloudTunnelEnabled ?: false,
                                    cloudTunnelProtocol = matchedExisting?.cloudTunnelProtocol.orEmpty(),
                                    routerTlsCertSha256 = matchedExisting?.routerTlsCertSha256.orEmpty()
                                )
                            }
                            authJob?.cancel()
                            authJob = scope.launch {
                                try {
                                    isAuthenticatingWithRouter = true
                                    authErrorMessage = null
                                    authErrorTitle = null
                                    val savedProfile = repository.saveAndMergeProfile(profile)
                                    val connectMode = if (connectionType == RouterConnectionType.CLOUD && savedProfile.linkMode == RouterLinkMode.DUAL) {
                                        RouterConnectMode.AUTO_PREFER_LAN
                                    } else {
                                        RouterConnectMode.AUTO
                                    }
                                    val connectProfile = savedProfile.copy(
                                        password = profile.password,
                                        cloudSupportPass = cloudSupportPassInput.trim()
                                    )
                                    val res = viewModel.verifyAndConnectRouter(connectProfile, connectMode = connectMode)
                                    if (res.isSuccess) {
                                        Toast.makeText(context, "تم حفظ بيانات الراوتر والاتصال الحقيقي بنجاح", Toast.LENGTH_SHORT).show()
                                        completeLogin(connectProfile)
                                    } else {
                                        val msg = res.exceptionOrNull()?.message ?: "فشل الاتصال بمنفذ الراوتر"
                                        if (msg.contains("402")) {
                                            cloudUpgradeDialogMessage = msg
                                        } else {
                                            authErrorTitle = "فشل الاتصال بالراوتر (${savedProfile.effectiveLanHost.ifBlank { savedProfile.host }}:$port)"
                                            authErrorMessage = msg
                                        }
                                    }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    authErrorTitle = "تعذر إكمال تسجيل الدخول"
                                    authErrorMessage = e.message ?: "حدث خطأ أثناء حفظ بيانات الراوتر أو تفعيل الجلسة."
                                } finally {
                                    isAuthenticatingWithRouter = false
                                }
                            }
                        },
                        onOfflineEnter = {
                            viewModel.switchToNetworkOwnerRole()
                            onOfflineEnter()
                        },
                        onStartNewRouter = {
                            resetForm(markNew = true)
                        },
                        onCancel = {
                            resetForm(markNew = true)
                            selectedTab = if (profiles.isNotEmpty()) 1 else 0
                        }
                    )
                } else {
                    DiscoveredRoutersTabContent(
                        routers = discoveredRouters,
                        isScanning = isScanningRouters,
                        errorMessage = discoveryError,
                        isConnecting = isAuthenticatingWithRouter,
                        onScanAgain = ::scanForRouters,
                        onSelectRouter = ::connectDiscoveredRouter
                    )
                }
            }
        }
    }

    // Delete Confirmation Dialog
    profileToDelete?.let { profile ->
        AlertDialog(
            onDismissRequest = { profileToDelete = null },
            title = {
                Text(
                    text = "حذف ملف تعريف الراوتر",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimaryDark
                )
            },
            text = {
                Text(
                    text = "هل أنت متأكد من رغبتك في حذف بيانات الراوتر (${profile.name} - ${profile.host}) من هذا الجهاز؟",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondaryDark
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            repository.deleteProfile(profile.id)
                            profileToDelete = null
                            Toast.makeText(context, "تم حذف الراوتر", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticExpenseRed)
                ) {
                    Text("حذف")
                }
            },
            dismissButton = {
                TextButton(onClick = { profileToDelete = null }) {
                    Text("إلغاء", color = TextSecondaryDark)
                }
            },
            containerColor = CyberDarkCardElevated
        )
    }

    // Restore Backup Dialog
    if (showRestoreBackupDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreBackupDialog = false },
            title = {
                Text(
                    text = "استرجاع نسخة مشفرة للراوترات",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimaryDark
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "الصق النص المشفر لملف النسخ الاحتياطي لاسترجاع كافة الراوترات المحفوظة:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondaryDark
                    )
                    OutlinedTextField(
                        value = restoreBackupText,
                        onValueChange = {
                            restoreBackupText = it
                            restoreError = null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .testTag("input_restore_backup"),
                        placeholder = { Text("الصق كود JSON أو النص المشفر هنا...", color = TextMutedDark) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark
                        )
                    )
                    restoreError?.let { err ->
                        Text(text = err, color = SemanticExpenseRed, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (restoreBackupText.isBlank()) {
                            restoreError = "يرجى لصق بيانات النسخة الاحتياطية"
                            return@Button
                        }
                        scope.launch {
                            val success = repository.restoreEncryptedBackup(restoreBackupText.trim())
                            if (success) {
                                showRestoreBackupDialog = false
                                Toast.makeText(context, "تم استرجاع قائمة الراوترات بنجاح!", Toast.LENGTH_LONG).show()
                            } else {
                                restoreError = "فشل في قراءة أو فك تشفير النسخة. تأكد من صحة النص."
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan)
                ) {
                    Text("استرجاع الآن", color = Color(0xFF03252E), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreBackupDialog = false }) {
                    Text("إلغاء", color = TextSecondaryDark)
                }
            },
            containerColor = CyberDarkCardElevated
        )
    }

    // Live Authentication Progress Dialog
    if (isAuthenticatingWithRouter) {
        AlertDialog(
            onDismissRequest = {
                authJob?.cancel()
                isAuthenticatingWithRouter = false
            },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        color = MikroTikCyan,
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.5.dp
                    )
                    Text(
                        text = "جاري الاتصال والتحقق من الراوتر...",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimaryDark
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "يتم التحقق من بيانات الدخول عبر RouterOS API. تُحمّل بيانات الراوتر بعد فتح لوحة التحكم.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondaryDark
                    )
                    Text(
                        text = "💡 إذا كنت تعمل في بيئة اختبار سحابية أو الراوتر غير متاح على نفس شبكتك حالياً، يمكنك النقر على 'دخول بدون اتصال'.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MikroTikCyan
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        authJob?.cancel()
                        isAuthenticatingWithRouter = false
                        onOfflineEnter()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan)
                ) {
                    Text("دخول بدون اتصال (Offline) ⚡", color = Color(0xFF03252E), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        authJob?.cancel()
                        isAuthenticatingWithRouter = false
                    }
                ) {
                    Text("إلغاء", color = TextSecondaryDark)
                }
            },
            containerColor = CyberDarkCardElevated
        )
    }

    // Authentication Failure Alert Dialog
    authErrorMessage?.let { errMsg ->
        AlertDialog(
            onDismissRequest = {
                authErrorMessage = null
                authErrorTitle = null
            },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = null,
                        tint = SemanticExpenseRed,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = authErrorTitle ?: "فشل الاتصال بالراوتر",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimaryDark
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = errMsg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = SemanticExpenseRed,
                        fontWeight = FontWeight.SemiBold
                    )
                    HorizontalDivider(color = CyberBorder)
                    Text(
                        text = "🔒 سياسة الأمان والبيانات الحقيقية:\n• إذا كان هاتفك متصلاً بالراوتر مباشرة تأكد من تفعيل خدمة API عبر: /ip service enable api\n• أو يمكنك الدخول بوضع عدم الاتصال لاستعراض الشاشات والبيانات وتصميم الكروت بدون عائق.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondaryDark
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        authErrorMessage = null
                        authErrorTitle = null
                        onOfflineEnter()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan)
                ) {
                    Text("الدخول بوضع عدم الاتصال 🚀", color = Color(0xFF03252E), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        authErrorMessage = null
                        authErrorTitle = null
                    }
                ) {
                    Text("إغلاق", color = TextSecondaryDark)
                }
            },
            containerColor = CyberDarkCardElevated
        )
    }

    cloudUpgradeDialogMessage?.let { upgradeMsg ->
        AlertDialog(
            onDismissRequest = { cloudUpgradeDialogMessage = null },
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
                    text = upgradeMsg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondaryDark
                )
            },
            confirmButton = {
                if (onOpenSubscription != null) {
                    Button(
                        onClick = {
                            cloudUpgradeDialogMessage = null
                            onOpenSubscription()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MikroTikCyan,
                            contentColor = Color(0xFF03252E)
                        )
                    ) {
                        Text("ترقية إلى Pro Max", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = {
                            cloudUpgradeDialogMessage = null
                            onOfflineEnter()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan)
                    ) {
                        Text("الدخول بدون اتصال", color = Color(0xFF03252E), fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { cloudUpgradeDialogMessage = null }) {
                    Text("إغلاق", color = TextSecondaryDark)
                }
            }
        )
    }
}

/**
 * Tab 0: Saved Routers List & Quick Connect Action
 */
@Composable
private fun SavedRoutersTabContent(
    profiles: List<RouterConnectionProfile>,
    selectedProfileId: String,
    onSelectProfile: (String) -> Unit,
    onQuickConnect: (RouterConnectionProfile, RouterConnectMode) -> Unit,
    onEditProfile: (RouterConnectionProfile) -> Unit,
    onDeleteProfile: (RouterConnectionProfile) -> Unit,
    onAddNew: () -> Unit,
    onRefreshAll: () -> Unit,
    onLoginSelected: () -> Unit,
    onOfflineEnter: () -> Unit,
    onRestoreBackup: () -> Unit
) {
    var activeFilter by rememberSaveable { mutableStateOf(RouterLinkFilter.ALL) }
    val filteredProfiles = remember(profiles, activeFilter) {
        profiles.filter { activeFilter.matches(it) }
    }
    LaunchedEffect(activeFilter, filteredProfiles) {
        if (filteredProfiles.isNotEmpty() && filteredProfiles.none { it.id == selectedProfileId }) {
            onSelectProfile(filteredProfiles.first().id)
        }
    }
    val localCount = remember(profiles) { profiles.count { RouterLinkFilter.LOCAL.matches(it) } }
    val cloudCount = remember(profiles) { profiles.count { RouterLinkFilter.CLOUD.matches(it) } }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Toolbar with Add and Refresh icons (48dp compliant touch targets)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "الراوترات المسجّلة (${filteredProfiles.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = TextPrimaryDark
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(
                    onClick = onAddNew,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(CyberDarkCardElevated)
                        .border(1.dp, CyberBorder, RoundedCornerShape(10.dp))
                        .testTag("btn_add_router")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "إضافة راوتر جديد",
                        tint = MikroTikCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onRefreshAll,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(CyberDarkCardElevated)
                        .border(1.dp, CyberBorder, RoundedCornerShape(10.dp))
                        .testTag("btn_refresh_routers")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "تحديث حالة الاتصال",
                        tint = TextSecondaryDark,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Quick Filter Chips: الكل | محلي (LAN) | عن بُعد (Cloud)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val filterOptions = listOf(
                Triple(RouterLinkFilter.ALL, profiles.size, MikroTikCyan),
                Triple(RouterLinkFilter.LOCAL, localCount, Color(0xFF10B981)),
                Triple(RouterLinkFilter.CLOUD, cloudCount, Color(0xFF38BDF8))
            )
            filterOptions.forEach { (filter, count, accent) ->
                val selected = activeFilter == filter
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) accent.copy(alpha = 0.20f) else CyberDarkCardElevated,
                    border = BorderStroke(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) accent else CyberBorder
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { activeFilter = filter }
                        .testTag("filter_routers_${filter.name}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp)
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${filter.labelArabic} ($count)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) accent else TextSecondaryDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Router Cards List
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (profiles.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Router,
                                contentDescription = null,
                                tint = TextMutedDark,
                                modifier = Modifier.size(48.dp)
                            )
                            Text(
                                text = "لا يوجد راوترات مسجلة حالياً",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondaryDark
                            )
                            Button(
                                onClick = onAddNew,
                                colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan)
                            ) {
                                Text("إضافة أول راوتر الآن", color = Color(0xFF03252E), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else if (filteredProfiles.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                        border = BorderStroke(1.dp, CyberBorder)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "لا توجد راوترات مطابقة للفلتر الحالي (${activeFilter.labelArabic})",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondaryDark,
                                textAlign = TextAlign.Center
                            )
                            TextButton(onClick = { activeFilter = RouterLinkFilter.ALL }) {
                                Text("عرض الكل", color = MikroTikCyan, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else {
                items(filteredProfiles, key = { it.id }) { profile ->
                    val isSelected = profile.id == selectedProfileId
                    RouterCardItem(
                        profile = profile,
                        isSelected = isSelected,
                        onCardClick = { onSelectProfile(profile.id) },
                        onQuickConnect = { mode -> onQuickConnect(profile, mode) },
                        onEdit = { onEditProfile(profile) },
                        onDelete = { onDeleteProfile(profile) }
                    )
                }
            }
        }

        // Bottom Action Buttons (Matching Screenshot 1)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Primary: تسجيل الدخول
                Button(
                    onClick = onLoginSelected,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("btn_login_connect"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0D5E72))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "تسجيل الدخول",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimaryDark
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Login,
                            contentDescription = null,
                            tint = TextPrimaryDark,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Secondary: الدخول للبرنامج (Offline)
                OutlinedButton(
                    onClick = onOfflineEnter,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("btn_offline_enter"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CyberBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = CyberDarkCardElevated,
                        contentColor = TextPrimaryDark
                    )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "الدخول للبرنامج",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimaryDark
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = TextSecondaryDark,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Restore Backup Button
            OutlinedButton(
                onClick = onRestoreBackup,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .testTag("btn_restore_encrypted_backup"),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CyberBorder),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = CyberDarkSurface,
                    contentColor = MikroTikCyan
                )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.UploadFile,
                        contentDescription = null,
                        tint = MikroTikCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "استرجاع نسخة مشفرة",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MikroTikCyan
                    )
                }
            }
        }
    }
}

/**
 * Single Router Card Item with ⚡ Lightning Bolt quick connect
 */
@Composable
private fun RouterCardItem(
    profile: RouterConnectionProfile,
    isSelected: Boolean,
    onCardClick: () -> Unit,
    onQuickConnect: (RouterConnectMode) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val linkMode = profile.linkMode
    val linkAccent = when (linkMode) {
        RouterLinkMode.LOCAL_ONLY -> Color(0xFF10B981) // Green/teal
        RouterLinkMode.CLOUD_ONLY -> Color(0xFF38BDF8) // Blue/cyan
        RouterLinkMode.DUAL -> Color(0xFFA78BFA)       // Calm purple
    }
    val linkIcon = when (linkMode) {
        RouterLinkMode.LOCAL_ONLY -> Icons.Default.Lan
        RouterLinkMode.CLOUD_ONLY -> Icons.Default.Cloud
        RouterLinkMode.DUAL -> Icons.Default.Sync
    }
    var routeMenuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCardClick() }
            .testTag("router_profile_card_${profile.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) Color(0xFF0C2B34) else CyberDarkCardElevated
        ),
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MikroTikCyan else CyberBorder
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header row: Router Name + Link Mode Badge + Status Chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = profile.name.ifBlank { profile.effectiveLanHost.ifBlank { profile.host } },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimaryDark,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = linkAccent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, linkAccent.copy(alpha = 0.45f)),
                        modifier = Modifier.testTag("badge_link_mode_${profile.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = linkIcon,
                                contentDescription = null,
                                tint = linkAccent,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = linkMode.labelArabic,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = linkAccent,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Status chip
                val statusColor = when (profile.status) {
                    DeviceStatus.ONLINE -> StatusOnline
                    DeviceStatus.WARNING -> SemanticWarningAmber
                    DeviceStatus.OFFLINE -> SemanticExpenseRed
                    DeviceStatus.UNCHECKED -> Color(0xFF94A3B8)
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = statusColor.copy(alpha = 0.15f)
                ) {
                    Text(
                        text = if (profile.lastLatencyMs != null) "${profile.status.labelArabic} • ${profile.lastLatencyMs}ms" else profile.status.labelArabic,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Explicit Connection Path Row
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = CyberDarkSurface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = linkIcon,
                        contentDescription = null,
                        tint = linkAccent,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = profile.connectionPathLabelAr(),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondaryDark,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Username & Saved Indicator Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = CyberDarkSurface
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            tint = Color(0xFF60A5FA),
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = profile.username.ifBlank { "admin" },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (profile.isRememberPassword && profile.password.isNotBlank()) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = "بيانات الدخول محفوظة",
                                tint = StatusOnline,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
                if (profile.isRememberPassword && profile.password.isNotBlank()) {
                    Text(
                        text = "محفوظ تلقائياً",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusOnline
                    )
                }
            }

            // Bottom action row: Delete, Edit, and Quick Connect (+ Manual Route Switch for DUAL)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "حذف الراوتر",
                            tint = SemanticExpenseRed.copy(alpha = 0.85f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "تعديل الراوتر",
                            tint = MikroTikCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Quick Connect Button + Optional Manual Route Picker for DUAL routers
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (linkMode == RouterLinkMode.DUAL) {
                        Box {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = CyberDarkSurface,
                                border = BorderStroke(1.dp, linkAccent.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { routeMenuExpanded = true }
                                    .testTag("btn_route_menu_${profile.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .heightIn(min = 38.dp)
                                        .padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "المسار",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = linkAccent
                                    )
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = "اختيار مسار الاتصال يدوياً",
                                        tint = linkAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = routeMenuExpanded,
                                onDismissRequest = { routeMenuExpanded = false },
                                containerColor = CyberDarkCardElevated
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "دخول محلي",
                                            color = TextPrimaryDark,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Lan,
                                            contentDescription = null,
                                            tint = Color(0xFF10B981)
                                        )
                                    },
                                    onClick = {
                                        routeMenuExpanded = false
                                        onQuickConnect(RouterConnectMode.LOCAL_ONLY)
                                    },
                                    modifier = Modifier.testTag("menu_connect_local_${profile.id}")
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "دخول عن بُعد",
                                            color = TextPrimaryDark,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Cloud,
                                            contentDescription = null,
                                            tint = Color(0xFF38BDF8)
                                        )
                                    },
                                    onClick = {
                                        routeMenuExpanded = false
                                        onQuickConnect(RouterConnectMode.CLOUD_ONLY)
                                    },
                                    modifier = Modifier.testTag("menu_connect_cloud_${profile.id}")
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF1E3A44),
                        border = BorderStroke(1.5.dp, SemanticWarningAmber),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onQuickConnect(RouterConnectMode.AUTO_PREFER_LAN) }
                            .testTag("btn_quick_connect_${profile.id}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .heightIn(min = 38.dp)
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = "اتصال سريع",
                                tint = SemanticWarningAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "اتصال سريع",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = SemanticWarningAmber
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoveredRoutersTabContent(
    routers: List<DiscoveredRouter>,
    isScanning: Boolean,
    errorMessage: String?,
    isConnecting: Boolean,
    onScanAgain: () -> Unit,
    onSelectRouter: (DiscoveredRouter) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(
            onClick = onScanAgain,
            enabled = !isScanning,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF065F46)),
            shape = RoundedCornerShape(12.dp)
        ) {
            if (isScanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = Color.White,
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(8.dp))
            } else {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(if (isScanning) "جاري البحث عن أجهزة..." else "بحث عن أجهزة")
        }

        Text(
            "يتم استقبال إعلانات MNDP على المنفذ 5678. يجب أن يكون الهاتف والراوتر على الشبكة المحلية نفسها.",
            color = TextMutedDark,
            style = MaterialTheme.typography.bodySmall
        )

        if (errorMessage != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = SemanticExpenseRed.copy(alpha = 0.13f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.45f))
            ) {
                Text(errorMessage, color = TextPrimaryDark, modifier = Modifier.padding(12.dp))
            }
        }

        if (!isScanning && routers.isEmpty() && errorMessage == null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = CyberDarkCardElevated,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CyberBorder)
            ) {
                Text(
                    "لم يتم العثور على راوترات MikroTik. تحقق من اتصال Wi-Fi وتفعيل Neighbor Discovery على الراوتر.",
                    color = TextSecondaryDark,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(routers, key = { it.ipAddress }) { router ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isConnecting) { onSelectRouter(router) },
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    border = BorderStroke(1.dp, CyberBorder),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    router.identity,
                                    color = TextPrimaryDark,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text("${router.ipAddress}  •  ${router.macAddress.ifBlank { "MAC غير متاح" }}", color = TextSecondaryDark, fontSize = 12.sp)
                            }
                            Button(
                                enabled = !isConnecting,
                                onClick = { onSelectRouter(router) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E7490)),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                if (isConnecting) {
                                    CircularProgressIndicator(Modifier.size(15.dp), color = Color.White, strokeWidth = 2.dp)
                                } else {
                                    Text("اتصال", color = Color.White)
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (router.boardName.isNotBlank()) {
                                Text("الطراز: ${router.boardName}", color = Color(0xFF6EE7B7), fontSize = 11.sp)
                            }
                            if (router.routerOsVersion.isNotBlank()) {
                                Text("RouterOS: ${router.routerOsVersion}", color = Color(0xFF7DD3FC), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Tab 1: Login Credentials Form (Matching MkCards Screenshot 2)
 */
@Composable
private fun LoginCredentialsTabContent(
    editingProfileId: String?,
    editingProfile: RouterConnectionProfile?,
    connectionType: RouterConnectionType,
    onConnectionTypeChange: (RouterConnectionType) -> Unit,
    hostInput: String,
    onHostChange: (String) -> Unit,
    cloudRelayEndpointInput: String,
    onCloudRelayEndpointChange: (String) -> Unit,
    cloudLanFallbackInput: String,
    onCloudLanFallbackChange: (String) -> Unit,
    cloudSupportPassInput: String,
    onCloudSupportPassChange: (String) -> Unit,
    portInput: String,
    onPortChange: (String) -> Unit,
    usernameInput: String,
    onUsernameChange: (String) -> Unit,
    passwordInput: String,
    onPasswordChange: (String) -> Unit,
    isPasswordVisible: Boolean,
    onTogglePasswordVisibility: () -> Unit,
    rememberPassword: Boolean,
    onRememberPasswordChange: (Boolean) -> Unit,
    syncDbOnLogin: Boolean,
    onSyncDbChange: (Boolean) -> Unit,
    ignoreSessionsOnSync: Boolean,
    onIgnoreSessionsChange: (Boolean) -> Unit,
    isAdvancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    customRouterName: String,
    onCustomRouterNameChange: (String) -> Unit,
    routerMac: String,
    radiusHostInput: String,
    onRadiusHostChange: (String) -> Unit,
    isTestingConnection: Boolean,
    connectionTestResult: ConnectionTestResult?,
    onTestConnection: () -> Unit,
    onLoginAndSave: () -> Unit,
    onOfflineEnter: () -> Unit,
    onStartNewRouter: () -> Unit,
    onCancel: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Binding Status Bar at the top of Credentials Tab
        item {
            val statusAccent = when (editingProfile?.linkMode) {
                RouterLinkMode.DUAL -> Color(0xFFA78BFA)
                RouterLinkMode.CLOUD_ONLY -> Color(0xFF38BDF8)
                RouterLinkMode.LOCAL_ONLY -> Color(0xFF10B981)
                null -> MikroTikCyan
            }
            val statusIcon = when (editingProfile?.linkMode) {
                RouterLinkMode.DUAL -> Icons.Default.Sync
                RouterLinkMode.CLOUD_ONLY -> Icons.Default.Cloud
                RouterLinkMode.LOCAL_ONLY -> Icons.Default.Lan
                null -> Icons.Default.Router
            }
            val statusText = editingProfile?.credentialsBindingStatusAr()
                ?: "حالة الربط: راوتر جديد (غير محفوظ بعد)"

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = statusAccent.copy(alpha = 0.13f),
                border = BorderStroke(1.dp, statusAccent.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("credentials_binding_status_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = statusIcon,
                            contentDescription = null,
                            tint = statusAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelMedium,
                                color = TextPrimaryDark,
                                fontWeight = FontWeight.Bold
                            )
                            if (editingProfile != null) {
                                Text(
                                    text = editingProfile.connectionPathLabelAr(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = statusAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    if (editingProfileId != null) {
                        TextButton(
                            onClick = onStartNewRouter,
                            modifier = Modifier.testTag("btn_clear_form_new_router")
                        ) {
                            Text("+ إضافة راوتر جديد", color = MikroTikCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        // 1. Connection Mode Selector Chips (IP, Domain, Cloud)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RouterConnectionType.values().forEach { type ->
                    val isChipSelected = type == connectionType
                    val chipBg = if (isChipSelected) Color(0xFF0E5B6E) else CyberDarkCardElevated
                    val chipText = if (isChipSelected) TextPrimaryDark else TextSecondaryDark
                    val chipBorder = if (isChipSelected) MikroTikCyan else CyberBorder

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onConnectionTypeChange(type) }
                            .testTag("chip_conn_type_${type.name}"),
                        shape = RoundedCornerShape(12.dp),
                        color = chipBg,
                        border = BorderStroke(1.dp, chipBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = when (type) {
                                    RouterConnectionType.IP -> Icons.Default.Lan
                                    RouterConnectionType.DOMAIN -> Icons.Default.Language
                                    RouterConnectionType.CLOUD -> Icons.Default.Cloud
                                },
                                contentDescription = null,
                                tint = if (isChipSelected) MikroTikCyan else TextMutedDark,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = type.labelArabic,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isChipSelected) FontWeight.Bold else FontWeight.Normal,
                                color = chipText,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // 2. Host and Port Fields
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Port field (e.g. 8728)
                OutlinedTextField(
                    value = portInput,
                    onValueChange = onPortChange,
                    modifier = Modifier
                        .width(95.dp)
                        .testTag("input_port"),
                    label = { Text("بورت", color = TextSecondaryDark) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MikroTikCyan,
                        unfocusedBorderColor = CyberBorder,
                        focusedTextColor = TextPrimaryDark,
                        unfocusedTextColor = TextPrimaryDark
                    ),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true
                )

                // Host field (IP, Domain, or Cloud ID)
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = onHostChange,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("input_host"),
                    label = {
                        Text(
                            text = when (connectionType) {
                                RouterConnectionType.IP -> "عنوان IP للراوتر"
                                RouterConnectionType.DOMAIN -> "رابط Domain أو DDNS"
                                RouterConnectionType.CLOUD -> "معرّف الراوتر السحابي (Cloud Router ID)"
                            },
                            color = TextSecondaryDark
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = when (connectionType) {
                                RouterConnectionType.IP -> Icons.Default.Lan
                                RouterConnectionType.DOMAIN -> Icons.Default.Language
                                RouterConnectionType.CLOUD -> Icons.Default.Cloud
                            },
                            contentDescription = null,
                            tint = MikroTikCyan
                        )
                    },
                    trailingIcon = {
                        if (hostInput.isNotEmpty()) {
                            IconButton(onClick = { onHostChange("") }) {
                                Icon(imageVector = Icons.Default.Close, contentDescription = "Clear", tint = TextMutedDark)
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MikroTikCyan,
                        unfocusedBorderColor = CyberBorder,
                        focusedTextColor = TextPrimaryDark,
                        unfocusedTextColor = TextPrimaryDark
                    ),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true
                )
            }
        }

        // Quick IP Presets for fast entry, or Cloud Relay fields
        if (connectionType == RouterConnectionType.IP) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("10.0.0.1", "192.168.88.1", "10.10.1.1", "192.168.1.1").forEach { preset ->
                        Surface(
                            modifier = Modifier
                                .clickable { onHostChange(preset) }
                                .padding(vertical = 2.dp),
                            shape = RoundedCornerShape(8.dp),
                            color = CyberDarkSurface,
                            border = BorderStroke(1.dp, CyberBorder)
                        ) {
                            Text(
                                text = preset,
                                style = MaterialTheme.typography.labelSmall,
                                color = MikroTikCyan,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        } else if (connectionType == RouterConnectionType.CLOUD) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = cloudRelayEndpointInput,
                        onValueChange = onCloudRelayEndpointChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_cloud_relay_endpoint"),
                        label = { Text("رابط بوابة كلاود SamMikrotik (wss://...)", color = TextSecondaryDark) },
                        leadingIcon = {
                            Icon(imageVector = Icons.Default.Cloud, contentDescription = null, tint = MikroTikCyan)
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark
                        ),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = cloudLanFallbackInput,
                        onValueChange = onCloudLanFallbackChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_cloud_lan_fallback"),
                        label = { Text("عنوان LAN محلي اختياري للتبديل التلقائي", color = TextSecondaryDark) },
                        placeholder = { Text("مثال: 192.168.88.1", color = TextMutedDark) },
                        leadingIcon = {
                            Icon(imageVector = Icons.Default.Lan, contentDescription = null, tint = TextSecondaryDark)
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark
                        ),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = cloudSupportPassInput,
                        onValueChange = onCloudSupportPassChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_cloud_support_pass"),
                        label = { Text("كود تصريح فني (اختياري)", color = TextSecondaryDark) },
                        placeholder = { Text("مثال: ENG-XXXX-XXXX", color = TextMutedDark) },
                        leadingIcon = {
                            Icon(imageVector = Icons.Default.Key, contentDescription = null, tint = MikroTikCyan)
                        },
                        supportingText = {
                            Text(
                                text = "للفنيين فقط: يُستخدم لهذه الجلسة فقط ولا يُحفظ على الجهاز.",
                                color = TextMutedDark,
                                fontSize = 11.sp
                            )
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark
                        ),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true
                    )

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = CyberDarkSurface,
                        border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "للحصول على المعرّف السحابي تلقائياً: سجّل دخولاً محلياً مرة واحدة ثم فعّل بطاقة «الوصول عن بُعد (خلف Starlink / NAT)» في الإعدادات أو شاشة الميكروتك.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondaryDark,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }

        // 3. Username Field
        item {
            OutlinedTextField(
                value = usernameInput,
                onValueChange = onUsernameChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_username"),
                label = { Text("اسم المستخدم", color = TextSecondaryDark) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = Color(0xFF60A5FA)
                    )
                },
                trailingIcon = {
                    if (usernameInput.isNotEmpty()) {
                        IconButton(onClick = { onUsernameChange("") }) {
                            Icon(imageVector = Icons.Default.Close, contentDescription = "Clear", tint = TextMutedDark)
                        }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MikroTikCyan,
                    unfocusedBorderColor = CyberBorder,
                    focusedTextColor = TextPrimaryDark,
                    unfocusedTextColor = TextPrimaryDark
                ),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )
        }

        if (routerMac.isNotBlank()) {
            item {
                Text(
                    "MAC المكتشف: $routerMac",
                    color = Color(0xFF6EE7B7),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                )
            }
        }

        // 4. Password Field with Visibility Toggle
        item {
            OutlinedTextField(
                value = passwordInput,
                onValueChange = onPasswordChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_password"),
                label = { Text("كلمة المرور", color = TextSecondaryDark) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = SemanticWarningAmber
                    )
                },
                trailingIcon = {
                    IconButton(onClick = onTogglePasswordVisibility) {
                        Icon(
                            imageVector = if (isPasswordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Toggle password visibility",
                            tint = TextSecondaryDark
                        )
                    }
                },
                visualTransformation = if (isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MikroTikCyan,
                    unfocusedBorderColor = CyberBorder,
                    focusedTextColor = TextPrimaryDark,
                    unfocusedTextColor = TextPrimaryDark
                ),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )
        }

        // 5. Prominent Save Credentials Option directly above Login button
        item {
            OptionCheckCard(
                title = "حفظ بيانات الدخول وكلمة المرور تلقائياً (مشفرة)",
                icon = Icons.Default.Lock,
                iconTint = SemanticWarningAmber,
                checked = rememberPassword,
                onCheckedChange = onRememberPasswordChange,
                testTag = "check_remember_password"
            )
        }

        // 6. Primary Login & Connect Button
        item {
            Button(
                onClick = onLoginAndSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("btn_submit_login"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E5B6E))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (editingProfileId != null) "حفظ التعديلات والاتصال" else "تسجيل الدخول والاتصال بالراوتر",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimaryDark
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Login,
                        contentDescription = null,
                        tint = TextPrimaryDark
                    )
                }
            }
        }

        // 6. Action Row: اختبار الاتصال & معرف حسابي
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // اختبار الاتصال
                OutlinedButton(
                    onClick = onTestConnection,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("btn_test_connection"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = CyberDarkCardElevated,
                        contentColor = MikroTikCyan
                    )
                ) {
                    if (isTestingConnection) {
                        CircularProgressIndicator(
                            color = MikroTikCyan,
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(imageVector = Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(text = "اختبار الاتصال", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // معرف حسابي
                OutlinedButton(
                    onClick = { /* Display account ID */ },
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("btn_account_id"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CyberBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = CyberDarkCardElevated,
                        contentColor = TextSecondaryDark
                    )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(imageVector = Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(text = "معرف حسابي")
                    }
                }
            }
        }

        // Probe Test Result Banner
        connectionTestResult?.let { res ->
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = if (res.success) SemanticIncomeGreen.copy(alpha = 0.15f) else SemanticExpenseRed.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, if (res.success) SemanticIncomeGreen else SemanticExpenseRed)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (res.success) Icons.Default.Check else Icons.Default.Close,
                            contentDescription = null,
                            tint = if (res.success) SemanticIncomeGreen else SemanticExpenseRed
                        )
                        Text(
                            text = res.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (res.success) SemanticIncomeGreen else SemanticExpenseRed,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // 7. Checkboxes: المزامنة
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Checkbox 2: دخول بعمل مزامنة لقاعدة البيانات
                OptionCheckCard(
                    title = "دخول بعمل مزامنه لقاعدة البيانات",
                    icon = Icons.Default.Sync,
                    iconTint = MikroTikCyan,
                    checked = syncDbOnLogin,
                    onCheckedChange = onSyncDbChange,
                    testTag = "check_sync_db"
                )

                // Checkbox 3: مزامنة بـ (تجاهل الجلسات والمبيعات)
                OptionCheckCard(
                    title = "مزامنة بـ (تجاهل الجلسات والمبيعات لتسريع الفتح)",
                    icon = Icons.Default.Bolt,
                    iconTint = Color(0xFFF59E0B),
                    checked = ignoreSessionsOnSync,
                    onCheckedChange = onIgnoreSessionsChange,
                    testTag = "check_ignore_sessions"
                )

                // Switch: متقدم
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleAdvanced() },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                    border = BorderStroke(1.dp, CyberBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = MikroTikCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "خيارات متقدمة",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimaryDark
                            )
                        }
                        Switch(
                            checked = isAdvancedExpanded,
                            onCheckedChange = { onToggleAdvanced() },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF03252E),
                                checkedTrackColor = MikroTikCyan
                            )
                        )
                    }
                }

                // Advanced Fields (Expanded)
                AnimatedVisibility(
                    visible = isAdvancedExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = customRouterName,
                            onValueChange = onCustomRouterNameChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_router_name"),
                            label = { Text("اسم الراوتر التوضيحي (اختياري)", color = TextSecondaryDark) },
                            placeholder = { Text("مثال: راوتر البرج الرئيسي", color = TextMutedDark) },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MikroTikCyan,
                                unfocusedBorderColor = CyberBorder,
                                focusedTextColor = TextPrimaryDark,
                                unfocusedTextColor = TextPrimaryDark
                            ),
                            shape = RoundedCornerShape(12.dp),
                            singleLine = true
                        )

                        OutlinedTextField(
                            value = radiusHostInput,
                            onValueChange = onRadiusHostChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_radius_host"),
                            label = { Text("عنوان RADIUS Server (اختياري)", color = TextSecondaryDark) },
                            placeholder = { Text("مثال: 10.0.0.254", color = TextMutedDark) },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MikroTikCyan,
                                unfocusedBorderColor = CyberBorder,
                                focusedTextColor = TextPrimaryDark,
                                unfocusedTextColor = TextPrimaryDark
                            ),
                            shape = RoundedCornerShape(12.dp),
                            singleLine = true
                        )
                    }
                }
            }
        }

        // 8. Offline Mode and Cancel Bottom Actions
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onOfflineEnter,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CyberBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = CyberDarkSurface,
                        contentColor = TextPrimaryDark
                    )
                ) {
                    Text("الدخول بدون اتصال")
                }

                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("العودة للقائمة", color = TextSecondaryDark)
                }
            }
        }
    }
}

/**
 * Reusable Card with Checkbox for connection options
 */
@Composable
private fun OptionCheckCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .testTag(testTag),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.dp, if (checked) MikroTikCyan.copy(alpha = 0.5f) else CyberBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimaryDark,
                    fontWeight = FontWeight.Medium
                )
            }
            Checkbox(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = CheckboxDefaults.colors(
                    checkedColor = MikroTikCyan,
                    checkmarkColor = Color(0xFF03252E),
                    uncheckedColor = TextMutedDark
                )
            )
        }
    }
}

@Composable
private fun DistributorAgentCodeLoginCard(
    inviteCode: String,
    onInviteCodeChange: (String) -> Unit,
    agentNameOrPin: String,
    onAgentNameOrPinChange: (String) -> Unit,
    errorMessage: String?,
    availableAgentCodes: List<com.example.data.auth.AccessCodeEntry>,
    onLoginClick: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agent_login_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MikroTikCyan.copy(alpha = 0.16f),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = null,
                                    tint = MikroTikCyan
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "🚚 بوابة دخول الوكيل / الموزع الميداني",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimaryDark
                            )
                            Text(
                                text = "أدخل كود الدعوة الممنوح لك من مالك الشبكة لمباشرة التوزيع والتحصيل",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondaryDark
                            )
                        }
                    }

                    HorizontalDivider(color = CyberBorder)

                    OutlinedTextField(
                        value = inviteCode,
                        onValueChange = onInviteCodeChange,
                        label = { Text("كود دعوة الوكيل (Invite Code)") },
                        placeholder = { Text("AGT-XXXX أو AGT-XXXX-XXXX") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("agent_invite_code_input")
                    )

                    OutlinedTextField(
                        value = agentNameOrPin,
                        onValueChange = onAgentNameOrPinChange,
                        label = { Text("اسم الوكيل أو رمز التحقق (PIN)") },
                        placeholder = { Text("اختياري ما لم يحدد المالك رمز PIN") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("agent_pin_input")
                    )

                    if (!errorMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = SemanticExpenseRed.copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = errorMessage,
                                color = SemanticExpenseRed,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    Button(
                        onClick = onLoginClick,
                        colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan, contentColor = Color(0xFF03252E)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("btn_agent_code_login")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("دخول بوضع الوكيل الميداني", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }

                    if (availableAgentCodes.isNotEmpty()) {
                        HorizontalDivider(color = CyberBorder)
                        Text(
                            text = "أكواد الوكلاء المحفوظة على هذا الجهاز (للاختبار السريع):",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondaryDark
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            availableAgentCodes.take(3).forEach { entry ->
                                OutlinedButton(
                                    onClick = {
                                        onInviteCodeChange(entry.code)
                                        onAgentNameOrPinChange("")
                                    },
                                    border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.5f))
                                ) {
                                    Text("${entry.agentName} (${entry.code})", color = MikroTikCyan, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PosMerchantTransparencyLoginCard(
    posCode: String,
    onPosCodeChange: (String) -> Unit,
    errorMessage: String?,
    availablePosCodes: List<com.example.data.auth.AccessCodeEntry>,
    onLoginClick: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pos_login_card"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = SemanticIncomeGreen.copy(alpha = 0.16f),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = SemanticIncomeGreen
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "🏪 بوابة الشفافية الرقمية لنقطة البيع (البقالة)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimaryDark
                            )
                            Text(
                                text = "دخول فوري بدون تعقيد لمتابعة كشف الحساب والفواتير والدفعات لحظياً (قراءة فقط)",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondaryDark
                            )
                        }
                    }

                    HorizontalDivider(color = CyberBorder)

                    OutlinedTextField(
                        value = posCode,
                        onValueChange = onPosCodeChange,
                        label = { Text("كود الشفافية الرقمية (POS-XXXXXX)") },
                        placeholder = { Text("POS-XXXXXX") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SemanticIncomeGreen,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pos_transparency_code_input")
                    )

                    if (!errorMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = SemanticExpenseRed.copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = errorMessage,
                                color = SemanticExpenseRed,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    Button(
                        onClick = onLoginClick,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SemanticIncomeGreen,
                            contentColor = Color(0xFF03252E)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("btn_pos_code_login")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("فتح كشف الحساب وبوابة نقطة البيع", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }

                    if (availablePosCodes.isNotEmpty()) {
                        HorizontalDivider(color = CyberBorder)
                        Text(
                            text = "أكواد نقاط البيع المتاحة على هذا الجهاز (للاختبار السريع):",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondaryDark
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            availablePosCodes.take(3).forEach { entry ->
                                OutlinedButton(
                                    onClick = { onPosCodeChange(entry.code) },
                                    border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.5f))
                                ) {
                                    Text("${entry.partyName} (${entry.code})", color = SemanticIncomeGreen, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

