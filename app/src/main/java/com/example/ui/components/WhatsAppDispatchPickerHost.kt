package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.BusinessCenter
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.util.InstalledWhatsAppApps
import com.example.util.WhatsAppDispatchTarget
import com.example.util.WhatsAppDispatcher

/**
 * Global Material 3 Bottom Sheet host mounted once in `MainActivity`.
 * Intercepts all `WhatsAppDispatcher.sendTextMessage` & `sendDocument` requests when the user
 * has not locked a single target (or explicitly requested the picker), letting them choose freely
 * between Official WhatsApp, WhatsApp Business, System Share, or Copy — with a "Remember choice" toggle.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsAppDispatchPickerHost() {
    val context = LocalContext.current
    val pendingRequest by WhatsAppDispatcher.pendingRequest.collectAsState()

    LaunchedEffect(context) {
        WhatsAppDispatcher.getPreferredTarget(context)
    }

    DisposableEffect(Unit) {
        WhatsAppDispatcher.setUiPickerHostAttached(true)
        onDispose {
            WhatsAppDispatcher.setUiPickerHostAttached(false)
        }
    }

    val request = pendingRequest ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var rememberChoice by remember(request.requestId) { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = { WhatsAppDispatcher.cancelPendingRequest(request) },
        sheetState = sheetState,
        containerColor = CyberDarkSurface,
        contentColor = TextPrimaryDark,
        modifier = Modifier.testTag("whatsapp_dispatch_picker_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = request.titleAr,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimaryDark
                )
                if (!request.subtitleAr.isNullOrBlank()) {
                    Text(
                        text = request.subtitleAr,
                        style = MaterialTheme.typography.bodySmall,
                        color = BrandCyanPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (request.phoneNumber.isNotBlank()) {
                    Text(
                        text = "رقم المستلم: ${WhatsAppDispatcher.sanitizePhoneNumber(request.phoneNumber)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondaryDark
                    )
                }
            }

            if (!request.installedApps.hasAnyWhatsApp) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SemanticWarningAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = null,
                            tint = SemanticWarningAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "لم يُعثر على تطبيق واتساب مثبّت في هذا الجهاز. يمكنك المشاركة عبر أي تطبيق آخر أو نسخ الرسالة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SemanticWarningAmber
                        )
                    }
                }
            }

            if (request.installedApps.hasOfficial) {
                WhatsAppTargetOptionCard(
                    title = "واتساب الرسمي",
                    subtitle = "إرسال مباشر عبر حساب واتساب الشخصي",
                    badgeText = "مثبّت",
                    icon = Icons.AutoMirrored.Filled.Chat,
                    accentColor = SemanticIncomeGreen,
                    testTag = "whatsapp_picker_option_official",
                    onClick = {
                        WhatsAppDispatcher.completePendingRequest(
                            context = context,
                            request = request,
                            selectedTarget = WhatsAppDispatchTarget.WHATSAPP_OFFICIAL,
                            rememberChoice = rememberChoice
                        )
                    }
                )
            }

            if (request.installedApps.hasBusiness) {
                WhatsAppTargetOptionCard(
                    title = "واتساب الأعمال (Business)",
                    subtitle = "إرسال مباشر عبر حساب واتساب للأعمال",
                    badgeText = "أعمال",
                    icon = Icons.Default.BusinessCenter,
                    accentColor = Color(0xFF14B8A6),
                    testTag = "whatsapp_picker_option_business",
                    onClick = {
                        WhatsAppDispatcher.completePendingRequest(
                            context = context,
                            request = request,
                            selectedTarget = WhatsAppDispatchTarget.WHATSAPP_BUSINESS,
                            rememberChoice = rememberChoice
                        )
                    }
                )
            }

            WhatsAppTargetOptionCard(
                title = "مشاركة عبر تطبيق آخر",
                subtitle = "فتح قائمة المشاركة (تيليجرام، رسائل SMS، أو أي تطبيق)",
                badgeText = null,
                icon = Icons.Default.Share,
                accentColor = BrandCyanPrimary,
                testTag = "whatsapp_picker_option_system_share",
                onClick = {
                    WhatsAppDispatcher.completePendingRequest(
                        context = context,
                        request = request,
                        selectedTarget = WhatsAppDispatchTarget.SYSTEM_SHARE,
                        rememberChoice = rememberChoice
                    )
                }
            )

            if (!request.isDocument && !request.textMessage.isNullOrBlank()) {
                WhatsAppTargetOptionCard(
                    title = "نسخ الرسالة فقط",
                    subtitle = "نسخ النص للحافظة للصقه يدوياً في أي محادثة",
                    badgeText = null,
                    icon = Icons.Default.ContentCopy,
                    accentColor = SemanticWarningAmber,
                    testTag = "whatsapp_picker_option_copy",
                    onClick = {
                        WhatsAppDispatcher.completePendingRequest(
                            context = context,
                            request = request,
                            selectedTarget = WhatsAppDispatchTarget.COPY_ONLY,
                            rememberChoice = false
                        )
                    }
                )
            }

            HorizontalDivider(color = CyberBorder.copy(alpha = 0.7f))

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CyberDarkCardElevated,
                border = BorderStroke(1.dp, CyberBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { rememberChoice = !rememberChoice }
                    .testTag("whatsapp_picker_remember_row")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "حفظ اختياري كخيار افتراضي دائماً",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimaryDark
                        )
                        Text(
                            text = "يمكنك تغييره في أي وقت من شريط تطبيق الإرسال في المحفظة",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondaryDark
                        )
                    }
                    Switch(
                        checked = rememberChoice,
                        onCheckedChange = { rememberChoice = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF03252E),
                            checkedTrackColor = BrandCyanPrimary
                        ),
                        modifier = Modifier.testTag("whatsapp_picker_remember_switch")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = { WhatsAppDispatcher.cancelPendingRequest(request) },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("whatsapp_picker_cancel_btn")
                ) {
                    Text(
                        text = "إلغاء",
                        color = TextSecondaryDark,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun WhatsAppTargetOptionCard(
    title: String,
    subtitle: String,
    badgeText: String?,
    icon: ImageVector,
    accentColor: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CyberDarkCardElevated,
        border = BorderStroke(1.2.dp, accentColor.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = accentColor.copy(alpha = 0.18f),
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = accentColor,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimaryDark
                    )
                    if (!badgeText.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = accentColor.copy(alpha = 0.2f)
                        ) {
                            Text(
                                text = badgeText,
                                color = accentColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondaryDark
                )
            }
        }
    }
}

/**
 * Reusable dialog allowing the merchant to change or reset their preferred WhatsApp/Share target anytime
 * (launched from the POS Wallet header chip).
 */
@Composable
fun WhatsAppPreferenceSelectorDialog(
    currentPreference: WhatsAppDispatchTarget,
    installedApps: InstalledWhatsAppApps,
    onSelectPreference: (WhatsAppDispatchTarget) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        titleContentColor = TextPrimaryDark,
        textContentColor = TextPrimaryDark,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "تفضيل تطبيق إرسال واتساب",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "اختر التطبيق الافتراضي أو اجعل التطبيق يسألك عند كل إرسال",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondaryDark
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("whatsapp_pref_selector_dialog")
            ) {
                WhatsAppDispatchTarget.persistablePreferences.forEach { option ->
                    val available = installedApps.isTargetAvailable(option)
                    val isSelected = currentPreference == option
                    val accent = when (option) {
                        WhatsAppDispatchTarget.WHATSAPP_OFFICIAL -> SemanticIncomeGreen
                        WhatsAppDispatchTarget.WHATSAPP_BUSINESS -> Color(0xFF14B8A6)
                        WhatsAppDispatchTarget.SYSTEM_SHARE -> BrandCyanPrimary
                        else -> SemanticWarningAmber
                    }
                    val icon = when (option) {
                        WhatsAppDispatchTarget.WHATSAPP_OFFICIAL -> Icons.AutoMirrored.Filled.Chat
                        WhatsAppDispatchTarget.WHATSAPP_BUSINESS -> Icons.Default.BusinessCenter
                        WhatsAppDispatchTarget.SYSTEM_SHARE -> Icons.Default.Share
                        else -> Icons.Default.HelpOutline
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) accent.copy(alpha = 0.16f) else CyberDarkCardElevated,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) accent else CyberBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = available) {
                                onSelectPreference(option)
                                onDismiss()
                            }
                            .testTag("whatsapp_pref_option_${option.code}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = option.labelAr,
                                tint = if (available) accent else TextSecondaryDark.copy(alpha = 0.5f),
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.labelAr,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (available) TextPrimaryDark else TextSecondaryDark.copy(alpha = 0.55f)
                                )
                                if (!available) {
                                    Text(
                                        text = "غير مثبّت على هذا الجهاز",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondaryDark.copy(alpha = 0.65f)
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (isSelected) accent else TextSecondaryDark.copy(alpha = 0.6f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("whatsapp_pref_close_btn")
            ) {
                Text("إغلاق", color = BrandCyanPrimary, fontWeight = FontWeight.Bold)
            }
        }
    )
}
