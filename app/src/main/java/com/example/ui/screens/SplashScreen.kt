package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.auth.AccessCodeEntry
import com.example.data.auth.AppUserRole
import com.example.data.auth.EmailIdentityResolution
import com.example.data.auth.UserSession
import com.example.ui.theme.BrandCyanOnPrimary
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SamAccentCyan
import com.example.ui.theme.SamAccentGreen
import com.example.ui.theme.SamDarkBackground
import com.example.ui.theme.SamPrimaryBlue
import com.example.ui.theme.SamSecondaryBlue
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.viewmodel.AppViewModel
import kotlinx.coroutines.delay

/**
 * Deterministic routing outcome for the Splash Role Selection Gateway & Persistent Auto-Login.
 */
enum class SplashGatewayDestination {
    SHOW_ROLE_SELECTION_GATEWAY,
    AUTO_ROUTE_OWNER,
    AUTO_ROUTE_AGENT,
    AUTO_ROUTE_POS
}

fun resolveSplashGatewayDestination(
    isOnboardingComplete: Boolean,
    currentUser: UserSession?,
    activeRole: AppUserRole
): SplashGatewayDestination {
    if (!isOnboardingComplete || currentUser == null) {
        return SplashGatewayDestination.SHOW_ROLE_SELECTION_GATEWAY
    }
    return when (activeRole) {
        AppUserRole.NETWORK_OWNER -> SplashGatewayDestination.AUTO_ROUTE_OWNER
        AppUserRole.DISTRIBUTOR_AGENT -> SplashGatewayDestination.AUTO_ROUTE_AGENT
        AppUserRole.POS_MERCHANT -> SplashGatewayDestination.AUTO_ROUTE_POS
    }
}

/**
 * Splash Screen & First-Time Role Selection Gateway (`بوابة اختيار الدور والهوية السحابية`).
 *
 * - When an authenticated session is already persisted (`!isFirstTimeOrLoggedOut`):
 *   Automatically routes the user straight to their active workspace (`NETWORK_OWNER`, `DISTRIBUTOR_AGENT`, or `POS_MERCHANT`)
 *   once the initialization animation finishes.
 * - When no session is active (`isFirstTimeOrLoggedOut`):
 *   Smoothly reveals the 3 role selection cards at the bottom of the screen and guides the user through
 *   first-time Email Binding + Cloud Identity Recovery (`users_by_email/{sanitizedEmail}`).
 */
@Composable
fun SplashScreen(
    onSplashFinished: () -> Unit,
    viewModel: AppViewModel? = null,
    skipAnimation: Boolean = false,
    onRoleCompleted: (AppUserRole) -> Unit = { onSplashFinished() },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isOnboardingComplete by if (viewModel != null) {
        viewModel.isOnboardingComplete.collectAsState()
    } else {
        remember { mutableStateOf(true) }
    }
    val currentUser by if (viewModel != null) {
        viewModel.currentUser.collectAsState()
    } else {
        remember { mutableStateOf<UserSession?>(null) }
    }
    val activeRole by if (viewModel != null) {
        viewModel.activeRole.collectAsState()
    } else {
        remember { mutableStateOf(AppUserRole.NETWORK_OWNER) }
    }
    val savedAccessCodes by if (viewModel != null) {
        viewModel.accessCodes.collectAsState()
    } else {
        remember { mutableStateOf<List<AccessCodeEntry>>(emptyList()) }
    }

    val isFirstTimeOrLoggedOut = viewModel != null && (!isOnboardingComplete || currentUser == null)

    val scale = remember { Animatable(if (skipAnimation) 1f else 0.85f) }
    val alpha = remember { Animatable(if (skipAnimation) 1f else 0f) }
    val textAlpha = remember { Animatable(if (skipAnimation) 1f else 0f) }
    val progress = remember { Animatable(if (skipAnimation) 1f else 0f) }

    var isInitComplete by rememberSaveable { mutableStateOf(skipAnimation) }
    var selectedGatewayRole by rememberSaveable { mutableStateOf<AppUserRole?>(null) }

    // Onboarding inputs
    var emailInput by rememberSaveable { mutableStateOf("") }
    var displayNameInput by rememberSaveable { mutableStateOf("") }
    var agentCodeInput by rememberSaveable { mutableStateOf("") }
    var agentPinInput by rememberSaveable { mutableStateOf("") }
    var posCodeInput by rememberSaveable { mutableStateOf("") }
    var gatewayError by rememberSaveable { mutableStateOf<String?>(null) }
    var gatewayNotice by rememberSaveable { mutableStateOf<String?>(null) }
    var showSigningDiagnosticsSheet by rememberSaveable { mutableStateOf(false) }
    var signingDiagnosticsReport by remember {
        mutableStateOf<com.example.util.SigningDiagnosticsReport?>(null)
    }
    val openSigningDiagnostics: () -> Unit = {
        signingDiagnosticsReport = viewModel?.refreshSigningDiagnostics()
            ?: com.example.util.AppSignatureDiagnosticsHelper.collectDiagnostics(context)
        showSigningDiagnosticsSheet = true
    }

    val infiniteTransition = rememberInfiniteTransition(label = "pulse_glow")
    val glowScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glowScale"
    )

    LaunchedEffect(skipAnimation) {
        if (!skipAnimation) {
            scale.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing)
            )
        }
    }

    LaunchedEffect(skipAnimation) {
        if (!skipAnimation) {
            alpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 550, easing = LinearEasing)
            )
            textAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing)
            )
        }
    }

    LaunchedEffect(skipAnimation, isFirstTimeOrLoggedOut) {
        if (!skipAnimation) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 1500, easing = FastOutSlowInEasing)
            )
            delay(120)
        }
        isInitComplete = true
        val destination = resolveSplashGatewayDestination(
            isOnboardingComplete = isOnboardingComplete,
            currentUser = currentUser,
            activeRole = activeRole
        )
        if (viewModel == null || destination != SplashGatewayDestination.SHOW_ROLE_SELECTION_GATEWAY) {
            onRoleCompleted(activeRole)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        SamDarkBackground,
                        SamPrimaryBlue,
                        Color(0xFF071D3D)
                    )
                )
            )
            .testTag("screen_splash"),
        contentAlignment = Alignment.Center
    ) {
        // Decorative background blur circles
        Box(
            modifier = Modifier
                .size(260.dp)
                .scale(glowScale)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            SamAccentCyan.copy(alpha = 0.28f),
                            SamAccentGreen.copy(alpha = 0.16f),
                            Color.Transparent
                        )
                    ),
                    shape = CircleShape
                )
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp)
        ) {
            // Logo Container with sleek neon border
            Surface(
                modifier = Modifier
                    .size(if (isInitComplete && isFirstTimeOrLoggedOut) 96.dp else 136.dp)
                    .scale(scale.value)
                    .alpha(alpha.value)
                    .testTag("splash_logo_surface"),
                shape = RoundedCornerShape(28.dp),
                color = Color.Black,
                border = BorderStroke(
                    width = 2.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            SamAccentCyan,
                            SamAccentGreen,
                            SamSecondaryBlue
                        )
                    )
                ),
                shadowElevation = 18.dp
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.app_logo),
                        contentDescription = "شعار SAM MikroTik الرسمي",
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(26.dp)),
                        contentScale = ContentScale.Fit
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // App Name & Tagline
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.alpha(textAlpha.value)
            ) {
                Text(
                    text = "SAM MikroTik",
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = InterFontFamily,
                        fontSize = if (isInitComplete && isFirstTimeOrLoggedOut) 25.sp else 30.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp
                    ),
                    color = Color.White
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "منصة إدارة متكاملة لشركات ومزودي خدمات الإنترنت",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = Color(0xFF7DD3FC),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SplashPill(text = "إدارة ميكروتك ⚡")
                    SplashPill(text = "معايير IFRS 📊")
                    SplashPill(text = "كروت ذكية 🎨")
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            // Smooth Progress Indicator while initializing
            if (!isInitComplete) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(180.dp)
                        .alpha(textAlpha.value)
                ) {
                    LinearProgressIndicator(
                        progress = { if (progress.value.isFinite()) progress.value.coerceIn(0f, 1f) else 0f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = SamAccentCyan,
                        trackColor = Color(0xFF1E293B)
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "جاري تهيئة النظام والمزامنة...",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = Color(0xFF94A3B8)
                    )
                }
            }

            // First-Time Role Selection Gateway (shown when no session is saved)
            AnimatedVisibility(
                visible = isInitComplete && isFirstTimeOrLoggedOut,
                enter = fadeIn(tween(400)) + expandVertically(tween(400)),
                exit = fadeOut(tween(250)) + shrinkVertically(tween(250))
            ) {
                if (selectedGatewayRole == null) {
                    SplashRoleSelectionGatewayCards(
                        onSelectRole = { role ->
                            selectedGatewayRole = role
                            gatewayError = null
                            gatewayNotice = null
                        },
                        onQuickCloudEmailRecover = {
                            if (viewModel != null) {
                                viewModel.signInWithGoogleForRoleGateway(
                                    context = context,
                                    selectedRole = null,
                                    onResult = { resolution ->
                                        when (resolution) {
                                            is EmailIdentityResolution.RestoredFromCloud -> {
                                                onRoleCompleted(resolution.session.role)
                                            }
                                            is EmailIdentityResolution.NewOwnerSessionCreated -> {
                                                onRoleCompleted(AppUserRole.NETWORK_OWNER)
                                            }
                                            is EmailIdentityResolution.NewPosSessionCreated -> {
                                                onRoleCompleted(AppUserRole.POS_MERCHANT)
                                            }
                                            is EmailIdentityResolution.RequiresRoleCode -> {
                                                selectedGatewayRole = resolution.role
                                                emailInput = resolution.email
                                            }
                                        }
                                    },
                                    onError = { err ->
                                        gatewayError = err
                                    }
                                )
                            }
                        },
                        errorMessage = gatewayError,
                        onOpenSigningDiagnostics = openSigningDiagnostics
                    )
                } else {
                    SplashRoleEmailOnboardingCard(
                        role = selectedGatewayRole ?: AppUserRole.NETWORK_OWNER,
                        emailInput = emailInput,
                        onEmailChange = {
                            emailInput = it
                            gatewayError = null
                        },
                        displayNameInput = displayNameInput,
                        onDisplayNameChange = {
                            displayNameInput = it
                            gatewayError = null
                        },
                        agentCodeInput = agentCodeInput,
                        onAgentCodeChange = {
                            agentCodeInput = it.uppercase()
                            gatewayError = null
                        },
                        agentPinInput = agentPinInput,
                        onAgentPinChange = {
                            agentPinInput = it
                            gatewayError = null
                        },
                        posCodeInput = posCodeInput,
                        onPosCodeChange = {
                            posCodeInput = it.uppercase()
                            gatewayError = null
                        },
                        availableAgentCodes = savedAccessCodes.filter {
                            it.role == AppUserRole.DISTRIBUTOR_AGENT && it.isActive
                        },
                        availablePosCodes = savedAccessCodes.filter {
                            it.role == AppUserRole.POS_MERCHANT && it.isActive
                        },
                        errorMessage = gatewayError,
                        noticeMessage = gatewayNotice,
                        onBackToRoles = {
                            selectedGatewayRole = null
                            gatewayError = null
                            gatewayNotice = null
                        },
                        onGoogleOneTapRecoverOrBind = {
                            val role = selectedGatewayRole ?: AppUserRole.NETWORK_OWNER
                            gatewayError = null
                            gatewayNotice = null
                            viewModel?.signInWithGoogleForRoleGateway(
                                context = context,
                                selectedRole = role,
                                onResult = { resolution ->
                                    when (resolution) {
                                        is EmailIdentityResolution.RestoredFromCloud -> {
                                            onRoleCompleted(resolution.session.role)
                                        }
                                        is EmailIdentityResolution.NewOwnerSessionCreated -> {
                                            onRoleCompleted(AppUserRole.NETWORK_OWNER)
                                        }
                                        is EmailIdentityResolution.NewPosSessionCreated -> {
                                            onRoleCompleted(AppUserRole.POS_MERCHANT)
                                        }
                                        is EmailIdentityResolution.RequiresRoleCode -> {
                                            emailInput = resolution.email
                                            val currentFbUid = runCatching {
                                                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
                                            }.getOrNull().orEmpty().ifBlank { "غير متوفر" }
                                            gatewayError = buildString {
                                                appendLine("❌ البريد (${resolution.email}) غير مفوّض بعد في السحابة.")
                                                appendLine("• المسار المفحوص: global_role_directory/${resolution.email}")
                                                appendLine("• نتيجة الخادم: NOT_FOUND (Source.SERVER)")
                                                appendLine("• جلسة FirebaseAuth UID: $currentFbUid")
                                                appendLine("• الإصدار: Build ${com.example.data.sync.CLOUD_AUTH_BUILD_VERSION}")
                                                append("اطلب من مالك الشبكة إضافة هذا البريد في شاشة إدارة الوكلاء ونقاط البيع.")
                                            }
                                        }
                                    }
                                },
                                onError = { err ->
                                    gatewayError = err
                                }
                            )
                        },
                        onCheckEmailCloudRecovery = {
                            val cleanEmail = emailInput.trim()
                            if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
                                gatewayError = "يرجى إدخال البريد الإلكتروني أولاً للتحقق السحابي"
                                return@SplashRoleEmailOnboardingCard
                            }
                            viewModel?.recoverOrBindEmailIdentity(
                                email = cleanEmail,
                                displayName = displayNameInput.trim(),
                                selectedRole = selectedGatewayRole,
                                onResult = { resolution ->
                                    when (resolution) {
                                        is EmailIdentityResolution.RestoredFromCloud -> {
                                            onRoleCompleted(resolution.session.role)
                                        }
                                        is EmailIdentityResolution.NewOwnerSessionCreated -> {
                                            onRoleCompleted(AppUserRole.NETWORK_OWNER)
                                        }
                                        is EmailIdentityResolution.NewPosSessionCreated -> {
                                            onRoleCompleted(AppUserRole.POS_MERCHANT)
                                        }
                                        is EmailIdentityResolution.RequiresRoleCode -> {
                                            gatewayNotice = "لا يوجد كود مرتبط سابقاً بهذا البريد. أدخل كود الدور أدناه لربطه لأول مرة."
                                        }
                                    }
                                },
                                onError = { err ->
                                    gatewayError = err
                                }
                            )
                        },
                        onSubmitRoleOnboarding = { isCodeFallbackExpanded ->
                            val role = selectedGatewayRole ?: AppUserRole.NETWORK_OWNER
                            val cleanEmail = emailInput.trim()
                            when (role) {
                                AppUserRole.NETWORK_OWNER -> {
                                    if (cleanEmail.isNotBlank() && !cleanEmail.contains("@")) {
                                        gatewayError = "يرجى إدخال بريد إلكتروني صحيح أو المتابعة المباشرة"
                                        return@SplashRoleEmailOnboardingCard
                                    }
                                    if (cleanEmail.isNotBlank()) {
                                        viewModel?.recoverOrBindEmailIdentity(
                                            email = cleanEmail,
                                            displayName = displayNameInput.trim(),
                                            selectedRole = AppUserRole.NETWORK_OWNER,
                                            onResult = {
                                                onRoleCompleted(AppUserRole.NETWORK_OWNER)
                                            },
                                            onError = { err ->
                                                gatewayError = err
                                            }
                                        )
                                    } else {
                                        viewModel?.completeOwnerOnboarding(
                                            email = "",
                                            displayName = displayNameInput.trim()
                                        ) {
                                            onRoleCompleted(AppUserRole.NETWORK_OWNER)
                                        } ?: onRoleCompleted(AppUserRole.NETWORK_OWNER)
                                    }
                                }
                                AppUserRole.DISTRIBUTOR_AGENT -> {
                                    if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
                                        gatewayError = "يرجى إدخال البريد الإلكتروني لربط حساب الوكيل"
                                        return@SplashRoleEmailOnboardingCard
                                    }
                                    if (!isCodeFallbackExpanded) {
                                        viewModel?.recoverOrBindEmailIdentity(
                                            email = cleanEmail,
                                            displayName = "",
                                            selectedRole = AppUserRole.DISTRIBUTOR_AGENT,
                                            onResult = { resolution ->
                                                when (resolution) {
                                                    is EmailIdentityResolution.RestoredFromCloud -> {
                                                        onRoleCompleted(resolution.session.role)
                                                    }
                                                    else -> {
                                                        gatewayNotice = null
                                                        gatewayError = "هذا البريد غير مفوّض بعد. اطلب من مالك الشبكة إضافة بريدك في شاشة إدارة الوكلاء"
                                                    }
                                                }
                                            },
                                            onError = { err -> gatewayError = err }
                                        )
                                    } else {
                                        viewModel?.loginWithAgentInviteCode(
                                            codeInput = agentCodeInput,
                                            nameOrPinInput = agentPinInput,
                                            emailInput = cleanEmail,
                                            onSuccess = {
                                                onRoleCompleted(AppUserRole.DISTRIBUTOR_AGENT)
                                            },
                                            onError = { err ->
                                                gatewayError = err
                                            }
                                        )
                                    }
                                }
                                AppUserRole.POS_MERCHANT -> {
                                    if (!isCodeFallbackExpanded && (cleanEmail.isBlank() || !cleanEmail.contains("@"))) {
                                        gatewayError = "يرجى إدخال البريد الإلكتروني لربط بوابة نقطة البيع"
                                        return@SplashRoleEmailOnboardingCard
                                    }
                                    if (!isCodeFallbackExpanded) {
                                        viewModel?.recoverOrBindEmailIdentity(
                                            email = cleanEmail,
                                            displayName = displayNameInput.trim(),
                                            selectedRole = AppUserRole.POS_MERCHANT,
                                            onResult = { resolution ->
                                                when (resolution) {
                                                    is EmailIdentityResolution.RestoredFromCloud -> {
                                                        onRoleCompleted(resolution.session.role)
                                                    }
                                                    is EmailIdentityResolution.NewPosSessionCreated -> {
                                                        onRoleCompleted(AppUserRole.POS_MERCHANT)
                                                    }
                                                    else -> {
                                                        gatewayNotice = null
                                                        gatewayError = "تعذر فتح بوابة نقطة البيع لهذا البريد."
                                                    }
                                                }
                                            },
                                            onError = { err -> gatewayError = err }
                                        )
                                    } else {
                                        viewModel?.loginWithPosTransparencyCode(
                                            codeInput = posCodeInput,
                                            emailInput = cleanEmail,
                                            onSuccess = {
                                                onRoleCompleted(AppUserRole.POS_MERCHANT)
                                            },
                                            onError = { err ->
                                                gatewayError = err
                                            }
                                        )
                                    }
                                }
                            }
                        },
                        onOpenSigningDiagnostics = openSigningDiagnostics
                    )
                }
            }
        }

        val activeDiagnostics = signingDiagnosticsReport
        if (showSigningDiagnosticsSheet && activeDiagnostics != null) {
            com.example.ui.components.SigningDiagnosticsSheet(
                report = activeDiagnostics,
                onRefresh = { openSigningDiagnostics() },
                onDismiss = { showSigningDiagnosticsSheet = false }
            )
        }
    }
}

@Composable
private fun SplashRoleSelectionGatewayCards(
    onSelectRole: (AppUserRole) -> Unit,
    onQuickCloudEmailRecover: () -> Unit,
    errorMessage: String?,
    onOpenSigningDiagnostics: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("splash_role_gateway_container"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "اختر صفتك للدخول وتخصيص بيئة العمل (تُحفظ تلقائياً):",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            textAlign = TextAlign.Center
        )

        // Role 1: NETWORK_OWNER
        SplashRoleGatewayCard(
            title = "👑 مالك الشبكة",
            subtitle = "إدارة الميكروتك والنظام المحاسبي الشامل",
            accentColor = BrandCyanPrimary,
            icon = Icons.Default.Router,
            tag = "splash_role_card_owner",
            onClick = { onSelectRole(AppUserRole.NETWORK_OWNER) }
        )

        // Role 2: DISTRIBUTOR_AGENT
        SplashRoleGatewayCard(
            title = "🚚 وكيل / موزع ميداني",
            subtitle = "إدارة التوزيع والفواتير والتحصيل",
            accentColor = Color(0xFF38BDF8),
            icon = Icons.Default.LocalShipping,
            tag = "splash_role_card_agent",
            onClick = { onSelectRole(AppUserRole.DISTRIBUTOR_AGENT) }
        )

        // Role 3: POS_MERCHANT
        SplashRoleGatewayCard(
            title = "🏪 نقطة بيع / بقالة",
            subtitle = "بوابة الشفافية الرقمية وكشف الحساب",
            accentColor = SemanticIncomeGreen,
            icon = Icons.Default.Storefront,
            tag = "splash_role_card_pos",
            onClick = { onSelectRole(AppUserRole.POS_MERCHANT) }
        )

        if (!errorMessage.isNullOrBlank()) {
            val isShaOrGoogleError = errorMessage.contains("SHA-1", ignoreCase = true) ||
                errorMessage.contains("Error 10", ignoreCase = true) ||
                errorMessage.contains("12500") ||
                errorMessage.contains("Google", ignoreCase = true)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = SemanticExpenseRed.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = errorMessage,
                        color = SemanticExpenseRed,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center
                    )
                    if (isShaOrGoogleError) {
                        OutlinedButton(
                            onClick = onOpenSigningDiagnostics,
                            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.7f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("splash_gateway_open_sha1_diagnostics_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fingerprint,
                                contentDescription = null,
                                tint = BrandCyanPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "فحص بصمة التطبيق (SHA-1) وإعدادات الربط",
                                color = BrandCyanPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }

        // Returning user quick cloud recovery button
        OutlinedButton(
            onClick = onQuickCloudEmailRecover,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.5f)),
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .testTag("splash_quick_google_recover_btn")
        ) {
            Icon(
                imageVector = Icons.Default.AccountCircle,
                contentDescription = null,
                tint = BrandCyanPrimary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "حساب مسجل سابقاً؟ استرجاع الهوية السحابية عبر Google",
                color = Color(0xFFA5F3FC),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun SplashRoleGatewayCard(
    title: String,
    subtitle: String,
    accentColor: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tag: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .testTag(tag),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(0xFF0B192C).copy(alpha = 0.92f)
        ),
        border = BorderStroke(1.2.dp, accentColor.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = accentColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8)
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SplashRoleEmailOnboardingCard(
    role: AppUserRole,
    emailInput: String,
    onEmailChange: (String) -> Unit,
    displayNameInput: String,
    onDisplayNameChange: (String) -> Unit,
    agentCodeInput: String,
    onAgentCodeChange: (String) -> Unit,
    agentPinInput: String,
    onAgentPinChange: (String) -> Unit,
    posCodeInput: String,
    onPosCodeChange: (String) -> Unit,
    availableAgentCodes: List<AccessCodeEntry>,
    availablePosCodes: List<AccessCodeEntry>,
    errorMessage: String?,
    noticeMessage: String?,
    onBackToRoles: () -> Unit,
    onGoogleOneTapRecoverOrBind: () -> Unit,
    onCheckEmailCloudRecovery: () -> Unit,
    onSubmitRoleOnboarding: (Boolean) -> Unit,
    onOpenSigningDiagnostics: () -> Unit
) {
    val accentColor = when (role) {
        AppUserRole.NETWORK_OWNER -> BrandCyanPrimary
        AppUserRole.DISTRIBUTOR_AGENT -> Color(0xFF38BDF8)
        AppUserRole.POS_MERCHANT -> SemanticIncomeGreen
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("splash_role_onboarding_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(1.2.dp, accentColor.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header row with back button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (role) {
                            AppUserRole.NETWORK_OWNER -> "👑 إعداد حساب مالك الشبكة"
                            AppUserRole.DISTRIBUTOR_AGENT -> "🚚 دخول الوكيل / الموزع الميداني"
                            AppUserRole.POS_MERCHANT -> "🏪 دخول نقطة البيع / البقالة"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark
                    )
                    Text(
                        text = "يربط البريد الإلكتروني هويتك وصلاحياتك سحابياً لاسترجاعها تلقائياً على أي هاتف",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondaryDark
                    )
                }
                TextButton(
                    onClick = onBackToRoles,
                    modifier = Modifier.testTag("splash_back_to_roles_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("تغيير الدور", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            HorizontalDivider(color = CyberBorder)

            if (role == AppUserRole.DISTRIBUTOR_AGENT || role == AppUserRole.POS_MERCHANT) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = accentColor.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (role == AppUserRole.DISTRIBUTOR_AGENT) {
                                "☁️ الدخول الموحّد للوكيل الميداني عبر حساب Google"
                            } else {
                                "🏪 دخول مباشر لبوابة الشفافية الرقمية (نقطة البيع)"
                            },
                            color = accentColor,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = if (role == AppUserRole.DISTRIBUTOR_AGENT) {
                                "اختر حساب Google الذي أضافه مالك الشبكة لك. سيقوم النظام بمصادقة Firebase وقراءة صلاحياتك مباشرة من الخادم السحابي دون الحاجة لإدخال أي كود يدوي."
                            } else {
                                "سجّل دخولك مباشرة بأي حساب Google دون اشتراط تسجيل مسبق. بعد الدخول يمكنك ربط شبكة أو عدة شبكات بسهولة عبر أكواد الشفافية (POS-XXXXXX)."
                            },
                            color = TextSecondaryDark,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp
                        )
                    }
                }

                Button(
                    onClick = onGoogleOneTapRecoverOrBind,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accentColor,
                        contentColor = BrandCyanOnPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("splash_role_google_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.AccountCircle,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "تسجيل الدخول بحساب Google (مصادقة Firebase السحابية)",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.5.sp
                    )
                }
            } else {
                // NETWORK_OWNER onboarding
                OutlinedButton(
                    onClick = onGoogleOneTapRecoverOrBind,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .testTag("splash_role_google_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.AccountCircle,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "اختيار حساب Google بنقرة (ربط أو استرجاع تلقائي)",
                        color = accentColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = emailInput,
                        onValueChange = onEmailChange,
                        label = { Text("البريد الإلكتروني للهوية السحابية") },
                        placeholder = { Text("user@gmail.com") },
                        singleLine = true,
                        leadingIcon = {
                            Icon(Icons.Default.Email, contentDescription = null, tint = accentColor)
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = accentColor,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("splash_email_input")
                    )

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = accentColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .height(54.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onCheckEmailCloudRecovery() }
                            .testTag("splash_check_email_recovery_btn")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudDone,
                                contentDescription = "استرجاع تلقائي",
                                tint = accentColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "فحص السحابة",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = accentColor
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = displayNameInput,
                    onValueChange = onDisplayNameChange,
                    label = { Text("اسم الشبكة أو المالك (اختياري)") },
                    placeholder = { Text("مثال: شبكة المجد اللاسلكية") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accentColor,
                        unfocusedBorderColor = CyberBorder,
                        focusedTextColor = TextPrimaryDark,
                        unfocusedTextColor = TextPrimaryDark
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("splash_owner_name_input")
                )
            }

            if (!noticeMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accentColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = noticeMessage,
                        color = accentColor,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                val isShaOrGoogleError = errorMessage.contains("SHA-1", ignoreCase = true) ||
                    errorMessage.contains("Error 10", ignoreCase = true) ||
                    errorMessage.contains("12500") ||
                    errorMessage.contains("Google", ignoreCase = true)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SemanticExpenseRed.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("splash_role_error_box")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = errorMessage,
                            color = SemanticExpenseRed,
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (isShaOrGoogleError) {
                            OutlinedButton(
                                onClick = onOpenSigningDiagnostics,
                                border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.7f)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("splash_onboarding_open_sha1_diagnostics_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Fingerprint,
                                    contentDescription = null,
                                    tint = BrandCyanPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "فحص بصمة التطبيق (SHA-1) وإعدادات الربط",
                                    color = BrandCyanPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }

            if (role == AppUserRole.NETWORK_OWNER) {
                Button(
                    onClick = { onSubmitRoleOnboarding(false) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accentColor,
                        contentColor = BrandCyanOnPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("splash_submit_role_onboarding_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "حفظ الهوية والمتابعة لإعداد الميكروتك",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp
                    )
                }
            }

            // Diagnostic Build & Server Direct Read Indicator + Live SHA-1 Checker
            TextButton(
                onClick = onOpenSigningDiagnostics,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("splash_diagnostic_build_badge")
            ) {
                Icon(
                    imageVector = Icons.Default.Fingerprint,
                    contentDescription = null,
                    tint = BrandCyanPrimary.copy(alpha = 0.85f),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Build ${com.example.data.sync.CLOUD_AUTH_BUILD_VERSION} • FirebaseAuth • فحص بصمة SHA-1",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondaryDark.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun SplashPill(text: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF0F254A),
        border = BorderStroke(0.8.dp, SamAccentCyan.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFE0F2FE),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}
