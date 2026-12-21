package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.remote.RemoteAccessProvisioner
import com.example.data.network.remote.SupportPassResult
import com.example.data.network.remote.WinboxSessionResult
import com.example.ui.theme.BrandCyanContainer
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusOnlineBg
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.util.WhatsAppDispatcher
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_AUTHORIZED_ENGINEERS = 3

/**
 * Owner-only controls inside RemoteAccessSettingsCard for:
 * 1. Temporary support pass (ENG-XXXX-XXXX, 1/6/24h, instant revocation).
 * 2. Permanent authorized engineer Google emails (max 3).
 * 3. Temporary laptop WinBox TCP bridge (winbox.samtecai.com:<port>).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemoteAccessEngineerWinboxSection(
    activeRouter: RouterConnectionProfile,
    provisioner: RemoteAccessProvisioner,
    hasRemoteAccess: Boolean,
    statusRefreshKey: Int,
    onRequireUpgrade: () -> Unit,
    onStatusMessage: (String?) -> Unit,
    onErrorMessage: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val routerId = activeRouter.cloudRouterId.trim()
    val relayEndpoint = activeRouter.cloudRelayEndpoint.ifBlank {
        RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT
    }
    val routerLabel = activeRouter.name.ifBlank { activeRouter.host.ifBlank { routerId } }

    var selectedPassTtlHours by remember(routerId) { mutableIntStateOf(6) }
    var activePassResult by remember(routerId) { mutableStateOf<SupportPassResult?>(null) }
    var activePassExpiresAtMs by remember(routerId) { mutableStateOf(0L) }
    var isBusyPass by remember(routerId) { mutableStateOf(false) }

    var engineerEmails by remember(routerId) { mutableStateOf<List<String>>(emptyList()) }
    var newEngineerEmail by remember(routerId) { mutableStateOf("") }
    var isBusyEngineers by remember(routerId) { mutableStateOf(false) }

    var selectedWinboxTtlMin by remember(routerId) { mutableIntStateOf(60) }
    var activeWinboxSession by remember(routerId) { mutableStateOf<WinboxSessionResult?>(null) }
    var isBusyWinbox by remember(routerId) { mutableStateOf(false) }

    // Fetch current engineer emails, pass expiry, and active WinBox session on mount/refresh
    LaunchedEffect(routerId, relayEndpoint, statusRefreshKey) {
        if (routerId.isBlank() || !hasRemoteAccess) return@LaunchedEffect
        val probePort = activeRouter.apiPort.takeIf { it in 1..65535 }
            ?: RemoteAccessProvisioner.DEFAULT_CLOUD_API_PORT
        runCatching {
            val status = provisioner.verifyCloudStatus(
                routerId = routerId,
                relayEndpoint = relayEndpoint,
                probePort = probePort
            )
            if (!status.isSubscriptionRequired402) {
                engineerEmails = status.authorizedEngineerEmails
                activePassExpiresAtMs = status.supportPassExpiresAtEpochMs
                activeWinboxSession = status.activeWinboxSession
            }
        }
    }

    fun copyText(label: String, value: String, toastAr: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(context, toastAr, Toast.LENGTH_SHORT).show()
    }

    fun formatExpiry(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        val sdf = SimpleDateFormat("yyyy/MM/dd hh:mm a", Locale("ar"))
        return sdf.format(Date(epochMs))
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HorizontalDivider(color = CyberBorder.copy(alpha = 0.7f))

        // 1. Temporary Support Pass
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = CyberDarkSurface,
            border = BorderStroke(1.dp, CyberBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("section_support_pass")
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(BrandCyanContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "تصريح فني مؤقت",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimaryDark
                        )
                        Text(
                            text = "يتيح لفني الدعم الاتصال بالراوتر دون تقييد جهازك وبانتهاء تلقائي",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondaryDark
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(1, 6, 24).forEach { hours ->
                        FilterChip(
                            selected = selectedPassTtlHours == hours,
                            onClick = { selectedPassTtlHours = hours },
                            label = { Text("$hours ساعة", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = BrandCyanContainer,
                                selectedLabelColor = BrandCyanPrimary
                            ),
                            modifier = Modifier.testTag("chip_pass_ttl_${hours}h")
                        )
                    }
                }

                val currentCode = activePassResult?.code.orEmpty()
                val shownExpiry = activePassResult?.expiresAtEpochMs ?: activePassExpiresAtMs
                if (shownExpiry > System.currentTimeMillis()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = StatusOnlineBg,
                        border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (currentCode.isNotBlank()) {
                                Text(
                                    text = currentCode,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = StatusOnline,
                                    modifier = Modifier.testTag("text_active_support_pass")
                                )
                            } else {
                                Text(
                                    text = "يوجد تصريح دعم فعّال حالياً (الكود مخفي لأسباب أمنية)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StatusOnline
                                )
                            }
                            Text(
                                text = "ينتهي في: ${formatExpiry(shownExpiry)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondaryDark
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (currentCode.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = {
                                            copyText("Support Pass", currentCode, "تم نسخ كود التصريح")
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("btn_copy_support_pass")
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("نسخ", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val msg = buildString {
                                                appendLine("تصريح دعم فني مؤقت - SamMikrotik")
                                                appendLine("الراوتر: $routerLabel")
                                                appendLine("Cloud Router ID: $routerId")
                                                appendLine("كود التصريح: $currentCode")
                                                appendLine("ينتهي في: ${formatExpiry(shownExpiry)}")
                                            }
                                            WhatsAppDispatcher.sendTextMessage(
                                                context = context,
                                                phoneNumber = "",
                                                message = msg,
                                                pickerTitleAr = "مشاركة تصريح الدعم الفني"
                                            )
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("btn_share_support_pass")
                                    ) {
                                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("واتساب", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        enabled = !isBusyPass,
                        onClick = {
                            if (!hasRemoteAccess) {
                                onRequireUpgrade()
                                return@Button
                            }
                            scope.launch {
                                isBusyPass = true
                                onErrorMessage(null)
                                onStatusMessage(null)
                                provisioner.createSupportPass(
                                    routerId = routerId,
                                    relayEndpoint = relayEndpoint,
                                    ttlHours = selectedPassTtlHours
                                ).onSuccess { res ->
                                    activePassResult = res
                                    activePassExpiresAtMs = res.expiresAtEpochMs
                                    onStatusMessage("تم إصدار تصريح الدعم المؤقت بنجاح.")
                                }.onFailure { err ->
                                    onErrorMessage(err.message ?: "تعذر إنشاء تصريح الدعم.")
                                }
                                isBusyPass = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MikroTikPrimary,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_create_support_pass")
                    ) {
                        if (isBusyPass) {
                            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text("إصدار تصريح", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (shownExpiry > System.currentTimeMillis()) {
                        OutlinedButton(
                            enabled = !isBusyPass,
                            onClick = {
                                scope.launch {
                                    isBusyPass = true
                                    onErrorMessage(null)
                                    provisioner.revokeSupportPass(
                                        routerId = routerId,
                                        relayEndpoint = relayEndpoint
                                    ).onSuccess {
                                        activePassResult = null
                                        activePassExpiresAtMs = 0L
                                        onStatusMessage("تم إلغاء تصريح الدعم الفوري.")
                                    }.onFailure { err ->
                                        onErrorMessage(err.message ?: "تعذر إلغاء التصريح.")
                                    }
                                    isBusyPass = false
                                }
                            },
                            border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("btn_revoke_support_pass")
                        ) {
                            Text("إلغاء فوري", fontSize = 12.sp, color = SemanticExpenseRed, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // 2. Permanent Authorized Engineers (max 3 Google emails)
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = CyberDarkSurface,
            border = BorderStroke(1.dp, CyberBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("section_authorized_engineers")
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(BrandCyanContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Engineering,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "مهندسو الصيانة الدائمون (${engineerEmails.size}/$MAX_AUTHORIZED_ENGINEERS)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimaryDark
                        )
                        Text(
                            text = "حسابات Google موثّقة يُسمح لها بالدخول الدائم لهذا الراوتر فقط",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondaryDark
                        )
                    }
                }

                engineerEmails.forEach { email ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.04f))
                            .padding(start = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = email,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimaryDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            enabled = !isBusyEngineers,
                            onClick = {
                                val nextList = engineerEmails.filterNot { it.equals(email, ignoreCase = true) }
                                scope.launch {
                                    isBusyEngineers = true
                                    onErrorMessage(null)
                                    provisioner.updateAuthorizedEngineers(routerId, relayEndpoint, nextList)
                                        .onSuccess { updated ->
                                            engineerEmails = updated
                                            onStatusMessage("تم تحديث قائمة مهندسي الصيانة.")
                                        }
                                        .onFailure { err ->
                                            onErrorMessage(err.message ?: "تعذر حذف المهندس.")
                                        }
                                    isBusyEngineers = false
                                }
                            },
                            modifier = Modifier.testTag("btn_remove_engineer")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "إزالة مهندس",
                                tint = SemanticExpenseRed,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                if (engineerEmails.size < MAX_AUTHORIZED_ENGINEERS) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = newEngineerEmail,
                            onValueChange = { newEngineerEmail = it },
                            enabled = !isBusyEngineers,
                            placeholder = { Text("engineer@gmail.com", color = TextMutedDark, fontSize = 12.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MikroTikCyan,
                                unfocusedBorderColor = CyberBorder,
                                focusedTextColor = TextPrimaryDark,
                                unfocusedTextColor = TextPrimaryDark
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("input_engineer_email")
                        )
                        Button(
                            enabled = !isBusyEngineers && newEngineerEmail.isNotBlank(),
                            onClick = {
                                if (!hasRemoteAccess) {
                                    onRequireUpgrade()
                                    return@Button
                                }
                                val cleanEmail = newEngineerEmail.trim().lowercase(Locale.US)
                                if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
                                    onErrorMessage("يرجى إدخال بريد إلكتروني صحيح.")
                                    return@Button
                                }
                                val nextList = (engineerEmails + cleanEmail).distinct().take(MAX_AUTHORIZED_ENGINEERS)
                                scope.launch {
                                    isBusyEngineers = true
                                    onErrorMessage(null)
                                    provisioner.updateAuthorizedEngineers(routerId, relayEndpoint, nextList)
                                        .onSuccess { updated ->
                                            engineerEmails = updated
                                            newEngineerEmail = ""
                                            onStatusMessage("تمت إضافة المهندس المعتمد بنجاح.")
                                        }
                                        .onFailure { err ->
                                            onErrorMessage(err.message ?: "تعذر إضافة المهندس.")
                                        }
                                    isBusyEngineers = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BrandCyanPrimary,
                                contentColor = Color(0xFF03252E)
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("btn_add_engineer")
                        ) {
                            if (isBusyEngineers) {
                                CircularProgressIndicator(color = Color(0xFF03252E), modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Add, contentDescription = "إضافة", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // 3. Temporary Laptop WinBox Bridge
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = CyberDarkSurface,
            border = BorderStroke(1.dp, CyberBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("section_winbox_bridge")
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(BrandCyanContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Computer,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "جلسة WinBox مؤقتة للكمبيوتر",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimaryDark
                        )
                        Text(
                            text = "رابط مؤقت مقفول بأول IP يتصل به وبانتهاء تلقائي بعد المدة",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondaryDark
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(15 to "15د", 30 to "30د", 60 to "ساعة", 180 to "3 ساعات").forEach { (mins, label) ->
                        FilterChip(
                            selected = selectedWinboxTtlMin == mins,
                            onClick = { selectedWinboxTtlMin = mins },
                            label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = BrandCyanContainer,
                                selectedLabelColor = BrandCyanPrimary
                            ),
                            modifier = Modifier.testTag("chip_winbox_ttl_${mins}m")
                        )
                    }
                }

                val session = activeWinboxSession
                if (session != null && session.expiresAtEpochMs > System.currentTimeMillis()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = StatusOnlineBg,
                        border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = session.winboxAddress,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = StatusOnline,
                                modifier = Modifier.testTag("text_winbox_address")
                            )
                            Text(
                                text = "ينتهي في: ${formatExpiry(session.expiresAtEpochMs)}" +
                                    if (session.lockedClientIp.isNotBlank()) " • مقفول على IP: ${session.lockedClientIp}" else " • بانتظار أول اتصال",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondaryDark
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        copyText("WinBox Address", session.winboxAddress, "تم نسخ عنوان WinBox")
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_copy_winbox_address")
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("نسخ", fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val msg = buildString {
                                            appendLine("رابط WinBox مؤقت - SamMikrotik")
                                            appendLine("الراوتر: $routerLabel")
                                            appendLine("Connect To: ${session.winboxAddress}")
                                            appendLine("ينتهي في: ${formatExpiry(session.expiresAtEpochMs)}")
                                            appendLine("ملاحظة: يُقفل الرابط تلقائياً على أول جهاز يتصل به.")
                                        }
                                        WhatsAppDispatcher.sendTextMessage(
                                            context = context,
                                            phoneNumber = "",
                                            message = msg,
                                            pickerTitleAr = "مشاركة رابط WinBox المؤقت"
                                        )
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_share_winbox_address")
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("واتساب", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        enabled = !isBusyWinbox,
                        onClick = {
                            if (!hasRemoteAccess) {
                                onRequireUpgrade()
                                return@Button
                            }
                            scope.launch {
                                isBusyWinbox = true
                                onErrorMessage(null)
                                onStatusMessage(null)
                                provisioner.openWinboxSession(
                                    routerId = routerId,
                                    relayEndpoint = relayEndpoint,
                                    ttlMinutes = selectedWinboxTtlMin
                                ).onSuccess { res ->
                                    activeWinboxSession = res
                                    onStatusMessage("تم فتح جلسة WinBox المؤقتة بنجاح.")
                                }.onFailure { err ->
                                    onErrorMessage(err.message ?: "تعذر فتح جلسة WinBox.")
                                }
                                isBusyWinbox = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SemanticWarningAmber,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_open_winbox_session")
                    ) {
                        if (isBusyWinbox) {
                            CircularProgressIndicator(color = Color.Black, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text("فتح جلسة WinBox", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (session != null && session.expiresAtEpochMs > System.currentTimeMillis()) {
                        OutlinedButton(
                            enabled = !isBusyWinbox,
                            onClick = {
                                scope.launch {
                                    isBusyWinbox = true
                                    onErrorMessage(null)
                                    provisioner.closeWinboxSession(
                                        routerId = routerId,
                                        relayEndpoint = relayEndpoint
                                    ).onSuccess {
                                        activeWinboxSession = null
                                        onStatusMessage("تم إغلاق جلسة WinBox المؤقتة.")
                                    }.onFailure { err ->
                                        onErrorMessage(err.message ?: "تعذر إغلاق جلسة WinBox.")
                                    }
                                    isBusyWinbox = false
                                }
                            },
                            border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("btn_close_winbox_session")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, tint = SemanticExpenseRed, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("إغلاق", fontSize = 12.sp, color = SemanticExpenseRed, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
