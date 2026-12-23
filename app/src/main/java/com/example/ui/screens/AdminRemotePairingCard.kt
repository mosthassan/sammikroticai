package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.remote.CloudTunnelProtocol
import com.example.data.network.remote.ManualProvisioningScriptResult
import com.example.data.network.remote.RemoteAccessProvisioner
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.StatusOfflineBg
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextSecondaryDark
import com.example.util.WhatsAppDispatcher
import kotlinx.coroutines.launch

/**
 * Super Admin card for pairing a Pro Max customer's MikroTik router directly on the
 * SamMikrotik Cloud Relay (`POST /v1/admin/pair`) and generating a 1-step WinBox script
 * for RouterOS v6 (SSTP) or RouterOS v7 (WireGuard with ephemeral in-memory keypair).
 */
@Composable
fun AdminRemotePairingCard(
    prefilledEmail: String,
    prefilledUid: String,
    prefilledRouterName: String,
    prefillTriggerKey: Int,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val provisioner = remember(context) { RemoteAccessProvisioner.createDefault(context) }

    var targetEmail by rememberSaveable { mutableStateOf("") }
    var targetUid by rememberSaveable { mutableStateOf("") }
    var routerName by rememberSaveable { mutableStateOf("") }
    var selectedProtocol by rememberSaveable { mutableStateOf(CloudTunnelProtocol.SSTP) }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pairResult by remember { mutableStateOf<ManualProvisioningScriptResult?>(null) }

    LaunchedEffect(prefillTriggerKey) {
        if (prefillTriggerKey > 0) {
            targetEmail = prefilledEmail.trim()
            targetUid = prefilledUid.trim()
            routerName = prefilledRouterName.trim()
            errorMessage = null
            pairResult = null
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("card_admin_remote_pairing"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CyberDarkSurface),
        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CloudDone,
                    contentDescription = null,
                    tint = BrandCyanPrimary,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "تفعيل وصول عن بُعد لعميل (RouterOS v6 / v7)",
                        fontWeight = FontWeight.Bold,
                        color = BrandCyanPrimary,
                        fontSize = 14.sp
                    )
                    Text(
                        text = "يسجّل الراوتر مباشرة على بوابة الكلاود لصالح عميل Pro Max ويولّد سكربت WinBox جاهز بخطوة واحدة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.LightGray,
                        fontSize = 11.sp
                    )
                }
            }

            OutlinedTextField(
                value = targetEmail,
                onValueChange = {
                    targetEmail = it
                    // Clear prefilled UID when admin manually edits the email so the server resolves the new email.
                    targetUid = ""
                },
                enabled = !isSubmitting,
                label = { Text("بريد العميل (Google Email)") },
                placeholder = { Text("customer@gmail.com") },
                singleLine = true,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Email,
                        contentDescription = null,
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BrandCyanPrimary,
                    unfocusedBorderColor = CyberBorder,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_admin_pair_email")
            )

            OutlinedTextField(
                value = routerName,
                onValueChange = { routerName = it },
                enabled = !isSubmitting,
                label = { Text("اسم الشبكة / الراوتر") },
                placeholder = { Text("مثال: شبكة الأمل الرئيسية") },
                singleLine = true,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Router,
                        contentDescription = null,
                        tint = Color(0xFFFFD700),
                        modifier = Modifier.size(18.dp)
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color(0xFFFFD700),
                    unfocusedBorderColor = CyberBorder,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_admin_pair_router_name")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedProtocol == CloudTunnelProtocol.SSTP,
                    onClick = { selectedProtocol = CloudTunnelProtocol.SSTP },
                    enabled = !isSubmitting,
                    label = {
                        Text(
                            text = "RouterOS v6 (SSTP)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandCyanPrimary.copy(alpha = 0.22f),
                        selectedLabelColor = BrandCyanPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("chip_admin_pair_v6_sstp")
                )
                FilterChip(
                    selected = selectedProtocol == CloudTunnelProtocol.WIREGUARD,
                    onClick = { selectedProtocol = CloudTunnelProtocol.WIREGUARD },
                    enabled = !isSubmitting,
                    label = {
                        Text(
                            text = "RouterOS v7 (WireGuard)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFFFFD700).copy(alpha = 0.22f),
                        selectedLabelColor = Color(0xFFFFD700)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("chip_admin_pair_v7_wg")
                )
            }

            Button(
                enabled = !isSubmitting && (targetEmail.isNotBlank() || targetUid.isNotBlank()),
                onClick = {
                    scope.launch {
                        isSubmitting = true
                        errorMessage = null
                        pairResult = null
                        val res = provisioner.adminPairRouterForCustomer(
                            relayWsEndpoint = RemoteAccessProvisioner.DEFAULT_CLOUD_RELAY_ENDPOINT,
                            targetEmail = targetEmail,
                            targetUid = targetUid,
                            routerName = routerName,
                            protocol = selectedProtocol
                        )
                        isSubmitting = false
                        res.onSuccess { generated ->
                            pairResult = generated
                            Toast.makeText(
                                context,
                                "تم تفعيل الراوتر ${generated.routerId} على السيرفر بنجاح",
                                Toast.LENGTH_LONG
                            ).show()
                        }.onFailure { err ->
                            errorMessage = err.message ?: "تعذر تفعيل الوصول عن بُعد للعميل."
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = BrandCyanPrimary,
                    contentColor = Color.Black
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("btn_admin_pair_generate")
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        color = Color.Black,
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("جاري التفعيل على السيرفر...", fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Default.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("توليد وتفعيل الحساب على السيرفر", fontWeight = FontWeight.Bold)
                }
            }

            errorMessage?.let { err ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = StatusOfflineBg,
                    border = BorderStroke(1.dp, SemanticExpenseRed),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_admin_pair_error")
                ) {
                    Text(
                        text = err,
                        color = SemanticExpenseRed,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            pairResult?.let { generated ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CyberDarkCanvas,
                    border = BorderStroke(1.2.dp, SemanticIncomeGreen.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_admin_pair_result")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "تم التفعيل بنجاح • ${generated.protocol.labelArabic}",
                                    color = StatusOnline,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = "Router ID: ${generated.routerId}",
                                    fontFamily = FontFamily.Monospace,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp
                                )
                                if (generated.tunnelIp.isNotBlank()) {
                                    Text(
                                        text = "Tunnel IP: ${generated.tunnelIp}",
                                        fontFamily = FontFamily.Monospace,
                                        color = BrandCyanPrimary,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Cloud Router ID", generated.routerId))
                                    Toast.makeText(context, "تم نسخ Router ID", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.testTag("btn_admin_pair_copy_id")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "نسخ معرّف الراوتر",
                                    tint = BrandCyanPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF0A111A),
                            border = BorderStroke(1.dp, CyberBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = generated.routerOsScript,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = Color(0xFFD6F4FF),
                                modifier = Modifier
                                    .padding(10.dp)
                                    .testTag("text_admin_pair_script")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("SamMikrotik Script", generated.routerOsScript))
                                    Toast.makeText(context, "تم نسخ سكربت العميل", Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = BrandCyanPrimary,
                                    contentColor = Color.Black
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_admin_pair_copy_script")
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("نسخ السكربت", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }

                            OutlinedButton(
                                onClick = {
                                    val shareMsg = buildString {
                                        appendLine("تم تفعيل الوصول عن بُعد لراوترك عبر كلاود SamMikrotik")
                                        appendLine("اسم الشبكة: ${generated.routerName.ifBlank { "MikroTik" }}")
                                        appendLine("البروتوكول: ${generated.protocol.labelArabic}")
                                        appendLine("Router ID: ${generated.routerId}")
                                        if (generated.tunnelIp.isNotBlank()) {
                                            appendLine("Tunnel IP: ${generated.tunnelIp}")
                                        }
                                        appendLine()
                                        appendLine("افتح WinBox -> New Terminal والصق الأوامر التالية دفعة واحدة:")
                                        appendLine(generated.routerOsScript)
                                    }
                                    WhatsAppDispatcher.sendTextMessage(
                                        context = context,
                                        phoneNumber = "",
                                        message = shareMsg,
                                        pickerTitleAr = "إرسال سكربت الوصول عن بُعد للعميل"
                                    )
                                },
                                border = BorderStroke(1.dp, SemanticIncomeGreen),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_admin_pair_share_whatsapp")
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, tint = SemanticIncomeGreen, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("إرسال للعميل عبر واتساب", color = SemanticIncomeGreen, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                        }

                        Text(
                            text = "ملاحظة: لا يتم حفظ المفتاح الخاص لـ WireGuard على الخادم إطلاقاً؛ احتفظ بنسخة للعميل قبل إغلاق البطاقة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondaryDark,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }
    }
}
