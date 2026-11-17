package com.example.ui.components

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.LockClock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.util.AppLockManager
import com.example.util.LockTimeoutOption

/**
 * Settings card for Smart Biometric & Device Credential App Lock configuration.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BiometricSecuritySettingsCard(
    appLockManager: AppLockManager,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isAppLockEnabled by appLockManager.isAppLockEnabled.collectAsState()
    val lockTimeoutSeconds by appLockManager.lockTimeoutSeconds.collectAsState()
    val requireSensitiveActions by appLockManager.requireBiometricForSensitiveActions.collectAsState()

    var timeoutMenuExpanded by remember { mutableStateOf(false) }
    var capabilityWarning by remember { mutableStateOf<String?>(null) }
    var showOpenSecuritySettingsHint by remember { mutableStateOf(false) }

    val selectedTimeoutOption = remember(lockTimeoutSeconds) {
        LockTimeoutOption.fromSeconds(lockTimeoutSeconds)
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_biometric_security_card"),
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        border = BorderStroke(
            width = 1.dp,
            color = if (isAppLockEnabled) BrandCyanPrimary.copy(alpha = 0.5f) else CyberBorder
        ),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Card Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = BrandCyanPrimary.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.35f)),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Fingerprint,
                                contentDescription = null,
                                tint = BrandCyanPrimary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "الأمان وقفل البصمة",
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.5.sp
                        )
                        Text(
                            text = "حماية التطبيق بالبصمة أو رمز قفل الهاتف",
                            color = TextSecondaryDark,
                            fontSize = 11.5.sp
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isAppLockEnabled) StatusOnline.copy(alpha = 0.14f) else TextMutedDark.copy(alpha = 0.15f),
                    border = BorderStroke(
                        1.dp,
                        if (isAppLockEnabled) StatusOnline.copy(alpha = 0.45f) else CyberBorder
                    )
                ) {
                    Text(
                        text = if (isAppLockEnabled) "مفعّل ✓" else "معطّل",
                        color = if (isAppLockEnabled) StatusOnline else TextSecondaryDark,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.5.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))

            // 1. Toggle App Lock (checks BiometricManager.canAuthenticate first)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "قفل التطبيق بالبصمة أو رمز الجهاز",
                        color = TextPrimaryDark,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    Text(
                        text = "يطلب التحقق تلقائياً عند العودة للتطبيق بعد انتهاء المهلة",
                        color = TextSecondaryDark,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                Switch(
                    checked = isAppLockEnabled,
                    onCheckedChange = { enable ->
                        if (enable) {
                            val capability = appLockManager.checkBiometricCapability(context)
                            if (capability == BiometricManager.BIOMETRIC_SUCCESS) {
                                capabilityWarning = null
                                showOpenSecuritySettingsHint = false
                                appLockManager.setAppLockEnabled(true)
                                Toast.makeText(
                                    context,
                                    "تم تفعيل قفل البصمة وحماية الخصوصية بنجاح",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                capabilityWarning = appLockManager.unavailableReasonArabic(capability)
                                showOpenSecuritySettingsHint =
                                    capability == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
                            }
                        } else {
                            capabilityWarning = null
                            showOpenSecuritySettingsHint = false
                            appLockManager.setAppLockEnabled(false)
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF041428),
                        checkedTrackColor = MikroTikCyan
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("switch_app_lock_enabled")
                )
            }

            // Availability warning banner if device has no enrolled biometric or screen lock
            AnimatedVisibility(visible = !capabilityWarning.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SemanticExpenseRed.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = SemanticExpenseRed,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = capabilityWarning.orEmpty(),
                                color = Color(0xFFFDA4AF),
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (showOpenSecuritySettingsHint) {
                            TextButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                        )
                                    }
                                },
                                modifier = Modifier.align(Alignment.End)
                            ) {
                                Text(
                                    text = "فتح إعدادات الأمان بالجهاز",
                                    color = MikroTikCyan,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.5.sp
                                )
                            }
                        }
                    }
                }
            }

            // 2. Grace period / auto-lock timeout dropdown
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.LockClock,
                        contentDescription = null,
                        tint = MikroTikCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "مؤقت القفل التلقائي",
                        color = TextPrimaryDark,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                ExposedDropdownMenuBox(
                    expanded = timeoutMenuExpanded,
                    onExpandedChange = { timeoutMenuExpanded = it },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = selectedTimeoutOption.labelAr,
                        onValueChange = {},
                        readOnly = true,
                        trailingIcon = {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = timeoutMenuExpanded)
                        },
                        modifier = Modifier
                            .menuAnchor()
                            .fillMaxWidth()
                            .testTag("dropdown_lock_timeout"),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark,
                            focusedContainerColor = CyberDarkSurface,
                            unfocusedContainerColor = CyberDarkSurface
                        )
                    )
                    ExposedDropdownMenu(
                        expanded = timeoutMenuExpanded,
                        onDismissRequest = { timeoutMenuExpanded = false }
                    ) {
                        LockTimeoutOption.entries.forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = option.labelAr,
                                        fontWeight = if (option.seconds == lockTimeoutSeconds) {
                                            FontWeight.Bold
                                        } else {
                                            FontWeight.Normal
                                        }
                                    )
                                },
                                onClick = {
                                    appLockManager.setLockTimeoutSeconds(option.seconds)
                                    timeoutMenuExpanded = false
                                },
                                modifier = Modifier.testTag("timeout_option_${option.seconds}")
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = CyberBorder.copy(alpha = 0.45f))

            // 3. Sensitive actions protection toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f).padding(end = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = null,
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(18.dp).padding(top = 2.dp)
                    )
                    Column {
                        Text(
                            text = "تأمين العمليات الحساسة بالبصمة",
                            color = TextPrimaryDark,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "طلب البصمة عند عرض كلمات مرور الراوتر أو تصدير النسخ الاحتياطية",
                            color = TextSecondaryDark,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                }
                Switch(
                    checked = requireSensitiveActions,
                    onCheckedChange = { enable ->
                        if (enable) {
                            val capability = appLockManager.checkBiometricCapability(context)
                            if (capability == BiometricManager.BIOMETRIC_SUCCESS) {
                                capabilityWarning = null
                                showOpenSecuritySettingsHint = false
                                appLockManager.setRequireBiometricForSensitiveActions(true)
                            } else {
                                capabilityWarning = appLockManager.unavailableReasonArabic(capability)
                                showOpenSecuritySettingsHint =
                                    capability == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED
                            }
                        } else {
                            appLockManager.setRequireBiometricForSensitiveActions(false)
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF041428),
                        checkedTrackColor = MikroTikCyan
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("switch_sensitive_actions_biometric")
                )
            }

            // Recent Apps Privacy Indicator (FLAG_SECURE)
            AnimatedVisibility(visible = isAppLockEnabled) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SemanticIncomeGreen.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("badge_flag_secure_active")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VisibilityOff,
                            contentDescription = null,
                            tint = SemanticIncomeGreen,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "إخفاء محتوى الشاشة في قائمة المهام (FLAG_SECURE) مفعّل تلقائياً",
                            color = SemanticIncomeGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
