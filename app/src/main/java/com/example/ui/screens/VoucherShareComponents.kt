package com.example.ui.screens

import android.content.Context
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.CurrencyCode
import com.example.core.model.Money
import com.example.data.local.entity.DocumentEntity
import com.example.data.local.entity.JournalEntryEntity
import com.example.data.local.entity.JournalLineEntity
import com.example.data.local.entity.OrganizationEntity
import com.example.data.local.entity.PartyEntity
import com.example.data.local.entity.TreasuryAccountEntity
import com.example.data.network.NetworkConfig
import com.example.data.network.NetworkRepository
import com.example.ui.components.AmountSemanticType
import com.example.ui.components.AmountText
import com.example.ui.components.StatusChip
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikNavyLight
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.util.TransactionDateUtils
import com.example.util.WhatsAppDispatcher

internal data class VoucherNetworkIdentity(
    val networkName: String,
    val supportPhone: String,
    val contactLine: String,
    val location: String
)

/**
 * Resolves the active tenant's network identity (name, phone, location) exclusively from
 * the current user's NetworkConfig, Room OrganizationEntity, and saved tenant preferences.
 */
internal fun resolveVoucherNetworkIdentity(
    context: Context,
    networkConfig: NetworkConfig?,
    organization: OrganizationEntity?
): VoucherNetworkIdentity {
    val (savedName, savedPhone) = runCatching {
        NetworkRepository.readSavedNetworkIdentity(context)
    }.getOrDefault("" to "")

    val name = networkConfig?.networkName?.trim().orEmpty()
        .ifBlank { organization?.name?.trim().orEmpty() }
        .ifBlank { savedName.trim() }

    val phone = networkConfig?.supportPhone?.trim().orEmpty()
        .ifBlank { networkConfig?.supportWhatsapp?.trim().orEmpty() }
        .ifBlank { savedPhone.trim() }

    val location = networkConfig?.location?.trim().orEmpty()

    val contactParts = buildList {
        if (phone.isNotBlank()) add("هاتف: $phone")
        if (location.isNotBlank()) add(location)
    }

    return VoucherNetworkIdentity(
        networkName = name,
        supportPhone = phone,
        contactLine = contactParts.joinToString(" | "),
        location = location
    )
}

/**
 * Read-only lookup resolving the treasury account name for each RECEIPT_VOUCHER / PAYMENT_VOUCHER
 * directly from its posted NORMAL journal lines (without touching Room schema).
 */
internal fun resolveVoucherTreasuryNameMap(
    documents: List<DocumentEntity>,
    entries: List<JournalEntryEntity>,
    lines: List<JournalLineEntity>,
    treasuryMap: Map<String, TreasuryAccountEntity>
): Map<String, String> {
    val entriesByDocId = entries.groupBy { it.docId }
    val linesByEntryId = lines.groupBy { it.entryId }
    val result = HashMap<String, String>()

    for (doc in documents) {
        if (doc.type != "RECEIPT_VOUCHER" && doc.type != "PAYMENT_VOUCHER") continue
        val normalEntry = entriesByDocId[doc.id]?.firstOrNull { it.type == "NORMAL" }
            ?: entriesByDocId[doc.id]?.firstOrNull()
        val entryLines = normalEntry?.let { linesByEntryId[it.id] }.orEmpty()
        val treasuryId = entryLines.firstOrNull { !it.treasuryId.isNullOrBlank() }?.treasuryId
        val name = treasuryId?.let { treasuryMap[it]?.name }
        if (!name.isNullOrBlank()) {
            result[doc.id] = name
        }
    }
    return result
}

/**
 * Expandable Voucher Item Card matching the exact Sales Invoice UX:
 * tapping the card reveals the Instant Actions Row [عرض] [PDF] [واتساب] [إلغاء].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpandableVoucherItemCard(
    voucher: DocumentEntity,
    partyName: String,
    treasuryName: String?,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onViewClick: () -> Unit,
    onPdfClick: () -> Unit,
    onWhatsAppClick: () -> Unit,
    onVoidClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isReceipt = voucher.type == "RECEIPT_VOUCHER"
    val isVoided = voucher.status == "VOIDED"
    val accentColor = when {
        isVoided -> SemanticExpenseRed
        isReceipt -> SemanticIncomeGreen
        else -> SemanticExpenseRed
    }
    val formattedCode = WhatsAppDispatcher.formatVoucherCode(voucher)

    Card(
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (isExpanded) 1.4.dp else 1.dp,
            color = if (isExpanded) accentColor.copy(alpha = 0.55f) else CyberBorder
        ),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .testTag("voucher_item_${voucher.docNumber}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            // Header Row (Click to expand/collapse instant actions)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (isExpanded) "طي الإجراءات" else "عرض إجراءات المشاركة والـ PDF",
                    tint = if (isExpanded) MikroTikCyan else TextSecondaryDark,
                    modifier = Modifier.size(20.dp)
                )

                Spacer(modifier = Modifier.width(6.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isReceipt) SemanticIncomeGreen.copy(alpha = 0.18f) else SemanticExpenseRed.copy(alpha = 0.18f)
                        ) {
                            Text(
                                text = if (isReceipt) "قبض" else "صرف",
                                color = if (isReceipt) SemanticIncomeGreen else SemanticExpenseRed,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Surface(
                            color = MikroTikNavyLight,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = formattedCode,
                                fontSize = 9.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = MikroTikCyan,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                        StatusChip(status = voucher.status)
                    }

                    Spacer(modifier = Modifier.height(5.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "الطرف: $partyName",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimaryDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = TransactionDateUtils.formatEpochDay(voucher.dateEpochDay),
                            fontSize = 10.5.sp,
                            color = TextSecondaryDark,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    if (!treasuryName.isNullOrBlank() || voucher.notes.isNotBlank()) {
                        Spacer(modifier = Modifier.height(3.dp))
                        val subtitle = buildList {
                            if (!treasuryName.isNullOrBlank()) add("الصندوق: $treasuryName")
                            if (voucher.notes.isNotBlank()) add(voucher.notes.trim())
                        }.joinToString(" • ")
                        Text(
                            text = subtitle,
                            fontSize = 11.sp,
                            color = TextMutedDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                AmountText(
                    money = Money(voucher.totalMinor, CurrencyCode.fromString(voucher.currency)),
                    semanticType = if (isReceipt) AmountSemanticType.INCOME else AmountSemanticType.EXPENSE,
                    fontSize = 14,
                    fontWeight = FontWeight.Bold
                )
            }

            // Expanded Instant Actions Row (mirrors SalesInvoicesScreen)
            if (isExpanded) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = CyberBorder.copy(alpha = 0.7f))
                Spacer(modifier = Modifier.height(10.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    VoucherActionChip(
                        icon = Icons.Default.Visibility,
                        label = "عرض",
                        tint = MikroTikCyan,
                        onClick = onViewClick,
                        tag = "btn_view_voucher_${voucher.docNumber}"
                    )

                    VoucherActionChip(
                        icon = Icons.Default.PictureAsPdf,
                        label = "PDF",
                        tint = Color(0xFFFF5252),
                        onClick = onPdfClick,
                        tag = "btn_pdf_voucher_${voucher.docNumber}"
                    )

                    VoucherActionChip(
                        icon = Icons.Default.Send,
                        label = "واتساب",
                        tint = Color(0xFF25D366),
                        onClick = onWhatsAppClick,
                        tag = "btn_whatsapp_voucher_${voucher.docNumber}"
                    )

                    if (!isVoided) {
                        VoucherActionChip(
                            icon = Icons.Default.Delete,
                            label = "إلغاء",
                            tint = SemanticExpenseRed,
                            onClick = onVoidClick,
                            tag = "btn_void_voucher_${voucher.docNumber}"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoucherActionChip(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    tag: String
) {
    Surface(
        color = tint.copy(alpha = 0.13f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.45f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = tint
            )
        }
    }
}

/**
 * Unified Voucher Send & Share Dialog:
 * - Opens automatically immediately after issuing a Receipt/Payment voucher (`isJustIssued = true`)
 * - Also opens from the [واتساب] action on any voucher card or detail dialog (`isJustIssued = false`)
 * - Uses the exact Sales Invoice dispatch flow (Text / PDF via WhatsApp Official, Business, or System Share)
 *   stamped with the active user's network identity.
 */
@Composable
internal fun VoucherWhatsAppDispatchDialog(
    voucher: DocumentEntity,
    party: PartyEntity?,
    treasuryName: String?,
    identity: VoucherNetworkIdentity,
    isJustIssued: Boolean,
    onSendText: (targetPhone: String) -> Unit,
    onSendPdfViaWhatsApp: (targetPhone: String) -> Unit,
    onPreviewPdf: (targetPhone: String) -> Unit,
    onDismiss: () -> Unit
) {
    val isReceipt = voucher.type == "RECEIPT_VOUCHER"
    val formattedCode = WhatsAppDispatcher.formatVoucherCode(voucher)
    val accentColor = if (isReceipt) SemanticIncomeGreen else SemanticExpenseRed
    val currency = CurrencyCode.fromString(voucher.currency)
    val formattedAmount = Money(voucher.totalMinor, currency).format()
    val partyName = party?.name?.ifBlank { "طرف عام" } ?: "طرف عام"

    var targetPhone by remember(voucher.id, party?.phone) {
        mutableStateOf(party?.phone.orEmpty())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CyberDarkSurface,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(
                            if (isJustIssued) accentColor.copy(alpha = 0.2f)
                            else Color(0xFF25D366).copy(alpha = 0.18f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isJustIssued) Icons.Default.CheckCircle else Icons.Default.Send,
                        contentDescription = null,
                        tint = if (isJustIssued) accentColor else Color(0xFF25D366),
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = if (isJustIssued) {
                            if (isReceipt) "تم إصدار سند القبض بنجاح" else "تم إصدار سند الصرف بنجاح"
                        } else {
                            if (isReceipt) "إرسال سند القبض عبر واتساب" else "إرسال سند الصرف عبر واتساب"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = TextPrimaryDark
                    )
                    Text(
                        text = "$formattedCode • $formattedAmount",
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = accentColor
                    )
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                // Summary Strip
                Surface(
                    color = CyberDarkCardElevated,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CyberBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("الطرف:", fontSize = 12.sp, color = TextSecondaryDark)
                            Text(
                                text = partyName,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimaryDark
                            )
                        }
                        if (!treasuryName.isNullOrBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Default.AccountBalance,
                                        contentDescription = null,
                                        tint = MikroTikCyan,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("الصندوق:", fontSize = 11.5.sp, color = TextSecondaryDark)
                                }
                                Text(
                                    text = treasuryName,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextPrimaryDark
                                )
                            }
                        }
                        if (identity.networkName.isNotBlank()) {
                            HorizontalDivider(color = CyberBorder.copy(alpha = 0.6f))
                            Text(
                                text = buildString {
                                    append("هوية المستند: ${identity.networkName}")
                                    if (identity.supportPhone.isNotBlank()) {
                                        append(" • ${identity.supportPhone}")
                                    }
                                },
                                fontSize = 11.sp,
                                color = MikroTikCyan,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // Editable Phone Input (same as Sales Invoices WhatsApp dialog)
                OutlinedTextField(
                    value = targetPhone,
                    onValueChange = { targetPhone = it },
                    label = { Text("رقم هاتف العميل / المستفيد") },
                    placeholder = { Text("77xxxxxxx أو +96777xxxxxxx") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF25D366),
                        unfocusedBorderColor = CyberBorder,
                        focusedTextColor = TextPrimaryDark,
                        unfocusedTextColor = TextPrimaryDark,
                        focusedContainerColor = CyberDarkCardElevated,
                        unfocusedContainerColor = CyberDarkCardElevated
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_voucher_whatsapp_phone")
                )

                Text(
                    text = "اختر طريقة إرسال أو مشاركة السند:",
                    fontSize = 12.sp,
                    color = TextSecondaryDark,
                    fontWeight = FontWeight.Medium
                )

                // Primary Action 1: Send Formatted Text via WhatsApp / Share Picker
                Button(
                    onClick = { onSendText(targetPhone) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366)),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_voucher_send_whatsapp_text")
                ) {
                    Icon(
                        Icons.Default.Send,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "إرسال نص السند عبر واتساب",
                        color = Color.Black,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }

                // Primary Action 2: Send Branded PDF via WhatsApp / Share Picker
                Button(
                    onClick = { onSendPdfViaWhatsApp(targetPhone) },
                    colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_voucher_send_whatsapp_pdf")
                ) {
                    Icon(
                        Icons.Default.PictureAsPdf,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "إرسال مستند PDF عبر واتساب",
                        color = Color.Black,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }

                // Secondary Action 3: Preview / Print / Share PDF via Any App
                OutlinedButton(
                    onClick = { onPreviewPdf(targetPhone) },
                    border = BorderStroke(1.dp, CyberBorder),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_voucher_preview_pdf")
                ) {
                    Icon(
                        Icons.Default.Visibility,
                        contentDescription = null,
                        tint = TextPrimaryDark,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "معاينة / مشاركة PDF عبر تطبيق آخر",
                        color = TextPrimaryDark,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.5.sp
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_voucher_share_dismiss")
            ) {
                Text(
                    text = if (isJustIssued) "تم / إغلاق" else "إلغاء",
                    color = TextSecondaryDark,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    )
}
