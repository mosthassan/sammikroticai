package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.core.model.Money
import com.example.core.model.RateZone
import com.example.data.local.entity.DocumentEntity
import com.example.data.local.entity.JournalEntryEntity
import com.example.data.local.entity.JournalLineEntity
import com.example.data.local.entity.TreasuryAccountEntity
import com.example.ui.components.AmountSemanticType
import com.example.ui.components.AmountText
import com.example.ui.components.StatusChip
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.EquityBlue
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import java.math.BigInteger

internal data class ExchangeTransferDocMeta(
    val sourceTreasuryId: String?,
    val sourceTreasuryName: String,
    val sourceAmountMinor: Long,
    val sourceCurrency: CurrencyCode,
    val destTreasuryId: String?,
    val destTreasuryName: String,
    val destAmountMinor: Long,
    val destCurrency: CurrencyCode,
    val isSameCurrencyTransfer: Boolean,
    val derivedRateDisplay: String?
)

internal fun resolveExchangeTransferMetaMap(
    documents: List<DocumentEntity>,
    entries: List<JournalEntryEntity>,
    lines: List<JournalLineEntity>,
    treasuryMap: Map<String, TreasuryAccountEntity>
): Map<String, ExchangeTransferDocMeta> {
    val entriesByDocId = entries.groupBy { it.docId }
    val linesByEntryId = lines.groupBy { it.entryId }
    val result = HashMap<String, ExchangeTransferDocMeta>()

    for (doc in documents) {
        if (doc.type != "CURRENCY_EXCHANGE" && doc.type != "TREASURY_TRANSFER") continue
        val normalEntry = entriesByDocId[doc.id]?.firstOrNull { it.type == "NORMAL" }
            ?: entriesByDocId[doc.id]?.firstOrNull()
        val entryLines = normalEntry?.let { linesByEntryId[it.id] }.orEmpty()

        val destLine = entryLines.firstOrNull { it.baseDebitMinor > 0L && !it.treasuryId.isNullOrBlank() }
        val sourceLine = entryLines.firstOrNull { it.baseCreditMinor > 0L && !it.treasuryId.isNullOrBlank() }

        val srcTreasuryId = sourceLine?.treasuryId
        val dstTreasuryId = destLine?.treasuryId
        val srcTreasuryName = srcTreasuryId?.let { treasuryMap[it]?.name } ?: "الصندوق المصدر"
        val dstTreasuryName = dstTreasuryId?.let { treasuryMap[it]?.name } ?: "الصندوق الوجهة"

        val srcAmountMinor = sourceLine?.origMinor ?: doc.totalMinor
        val srcCurrency = CurrencyCode.fromString(sourceLine?.currency ?: doc.currency)
        val dstAmountMinor = destLine?.origMinor ?: doc.totalMinor
        val dstCurrency = CurrencyCode.fromString(destLine?.currency ?: doc.currency)

        val isTransfer = doc.type == "TREASURY_TRANSFER" || srcCurrency == dstCurrency
        val derivedRate = if (!isTransfer) {
            formatDerivedExchangeRateText(
                sourceAmountMinor = srcAmountMinor,
                sourceCurrency = srcCurrency,
                destAmountMinor = dstAmountMinor,
                destCurrency = dstCurrency
            )
        } else {
            null
        }

        result[doc.id] = ExchangeTransferDocMeta(
            sourceTreasuryId = srcTreasuryId,
            sourceTreasuryName = srcTreasuryName,
            sourceAmountMinor = srcAmountMinor,
            sourceCurrency = srcCurrency,
            destTreasuryId = dstTreasuryId,
            destTreasuryName = dstTreasuryName,
            destAmountMinor = dstAmountMinor,
            destCurrency = dstCurrency,
            isSameCurrencyTransfer = isTransfer,
            derivedRateDisplay = derivedRate
        )
    }
    return result
}

/**
 * Computes human-readable derived FX ratio strictly via BigInteger / Long arithmetic (no Float/Double).
 * Both currencies have scale = 2 (enforced by Money), so minor ratios equal major ratios.
 */
internal fun formatDerivedExchangeRateText(
    sourceAmountMinor: Long,
    sourceCurrency: CurrencyCode,
    destAmountMinor: Long,
    destCurrency: CurrencyCode
): String? {
    if (sourceAmountMinor <= 0L || destAmountMinor <= 0L || sourceCurrency == destCurrency) return null

    val scale = BigInteger.valueOf(ExchangeRate.SCALE_MICROS)
    val srcBig = BigInteger.valueOf(sourceAmountMinor)
    val dstBig = BigInteger.valueOf(destAmountMinor)

    val (unitCurrency, quoteCurrency, rateMicros) = when {
        sourceCurrency == CurrencyCode.FUNCTIONAL && destCurrency != CurrencyCode.FUNCTIONAL -> {
            val ratio = srcBig.multiply(scale).divide(dstBig).toLong()
            Triple(destCurrency, sourceCurrency, ratio)
        }
        destCurrency == CurrencyCode.FUNCTIONAL && sourceCurrency != CurrencyCode.FUNCTIONAL -> {
            val ratio = dstBig.multiply(scale).divide(srcBig).toLong()
            Triple(sourceCurrency, destCurrency, ratio)
        }
        destAmountMinor >= sourceAmountMinor -> {
            val ratio = dstBig.multiply(scale).divide(srcBig).toLong()
            Triple(sourceCurrency, destCurrency, ratio)
        }
        else -> {
            val ratio = srcBig.multiply(scale).divide(dstBig).toLong()
            Triple(destCurrency, sourceCurrency, ratio)
        }
    }

    if (rateMicros <= 0L) return null
    return "1 ${unitCurrency.name} = ${ExchangeRate.formatRateMicros(rateMicros)} ${quoteCurrency.name}"
}

internal fun sanitizeDecimalAmountInput(raw: String): String {
    val sb = StringBuilder()
    var hasDot = false
    var decimals = 0
    for (ch in raw) {
        val mapped = when (ch) {
            in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
            '٫' -> '.'
            else -> ch
        }
        if (mapped in '0'..'9') {
            if (!hasDot || decimals < 2) {
                sb.append(mapped)
                if (hasDot) decimals++
            }
        } else if (mapped == '.' && !hasDot) {
            if (sb.isEmpty()) sb.append('0')
            sb.append('.')
            hasDot = true
        }
    }
    return sb.toString()
}

@Composable
internal fun ExchangeTransferVoucherCard(
    voucher: DocumentEntity,
    meta: ExchangeTransferDocMeta,
    onClick: () -> Unit
) {
    val isExchange = voucher.type == "CURRENCY_EXCHANGE"
    val badgeColor = if (isExchange) MikroTikCyan else EquityBlue
    val badgeLabel = if (isExchange) "مصارفة" else "تحويل"

    Card(
        colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(BorderStroke(1.dp, CyberBorder), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("voucher_item_${voucher.docNumber}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = badgeColor.copy(alpha = 0.18f)
                    ) {
                        Text(
                            text = badgeLabel,
                            color = badgeColor,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "سند #${voucher.docNumber}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = TextPrimaryDark
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusChip(status = voucher.status)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = com.example.util.TransactionDateUtils.formatEpochDay(voucher.dateEpochDay),
                        fontSize = 11.sp,
                        color = TextSecondaryDark,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "من: ${meta.sourceTreasuryName}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = TextSecondaryDark
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "إلى: ${meta.destTreasuryName}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimaryDark
                    )
                }

                if (meta.derivedRateDisplay != null) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "سعر الصرف: ${meta.derivedRateDisplay}",
                        fontSize = 11.sp,
                        color = MikroTikCyan,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (voucher.notes.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = voucher.notes,
                        fontSize = 11.sp,
                        color = TextMutedDark,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(horizontalAlignment = Alignment.End) {
                if (isExchange) {
                    Text(
                        text = "- ${Money(meta.sourceAmountMinor, meta.sourceCurrency).format()}",
                        color = SemanticExpenseRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "+ ${Money(meta.destAmountMinor, meta.destCurrency).format()}",
                        color = MikroTikCyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                } else {
                    AmountText(
                        money = Money(meta.sourceAmountMinor, meta.sourceCurrency),
                        semanticType = AmountSemanticType.NEUTRAL,
                        fontSize = 15,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "تحويل 1:1",
                        fontSize = 10.sp,
                        color = EquityBlue,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
internal fun ExchangeTransferDetailDialog(
    voucher: DocumentEntity,
    meta: ExchangeTransferDocMeta,
    onDismiss: () -> Unit,
    onVoidClick: (DocumentEntity) -> Unit
) {
    val isExchange = voucher.type == "CURRENCY_EXCHANGE"
    val accentColor = if (isExchange) MikroTikCyan else EquityBlue

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isExchange) Icons.Default.CurrencyExchange else Icons.Default.SwapHoriz,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "${if (isExchange) "عملية مصارفة" else "تحويل صناديق"} #${voucher.docNumber}",
                    fontWeight = FontWeight.Bold,
                    color = TextPrimaryDark
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp)),
                    color = CyberDarkCardElevated
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("الصندوق المصدر (من):", color = TextSecondaryDark, fontSize = 12.sp)
                            Text(
                                meta.sourceTreasuryName,
                                color = TextPrimaryDark,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("المبلغ المصروف:", color = TextSecondaryDark, fontSize = 12.sp)
                            Text(
                                Money(meta.sourceAmountMinor, meta.sourceCurrency).format(),
                                color = SemanticExpenseRed,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        HorizontalDivider(color = CyberBorder.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("الصندوق الوجهة (إلى):", color = TextSecondaryDark, fontSize = 12.sp)
                            Text(
                                meta.destTreasuryName,
                                color = TextPrimaryDark,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("المبلغ المستلم:", color = TextSecondaryDark, fontSize = 12.sp)
                            Text(
                                Money(meta.destAmountMinor, meta.destCurrency).format(),
                                color = accentColor,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        if (isExchange && meta.derivedRateDisplay != null) {
                            HorizontalDivider(color = CyberBorder.copy(alpha = 0.5f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("سعر الصرف المحتسب:", color = TextSecondaryDark, fontSize = 12.sp)
                                Text(
                                    meta.derivedRateDisplay,
                                    color = MikroTikCyan,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("التاريخ:", color = TextSecondaryDark, fontSize = 12.sp)
                            Text(
                                com.example.util.TransactionDateUtils.formatEpochDay(voucher.dateEpochDay),
                                color = TextPrimaryDark,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("الحالة في الأستاذ:", color = TextSecondaryDark, fontSize = 12.sp)
                            StatusChip(status = voucher.status)
                        }
                    }
                }

                if (voucher.notes.isNotBlank()) {
                    Text("البيان: ${voucher.notes}", fontSize = 12.sp, color = TextSecondaryDark)
                }

                if (voucher.status != "VOIDED") {
                    HorizontalDivider(color = CyberBorder)
                    OutlinedButton(
                        onClick = { onVoidClick(voucher) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SemanticExpenseRed),
                        border = BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("btn_void_exchange_voucher")
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("إلغاء السند بقيد عكسي (IFRS)")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = CyberDarkCardElevated),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("إغلاق", color = TextPrimaryDark)
            }
        },
        containerColor = CyberDarkSurface
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExchangeTransferFormContent(
    treasuries: List<TreasuryAccountEntity>,
    treasuryBalances: Map<String, Long>,
    inheritedZone: RateZone,
    sourceAmountText: String,
    onSourceAmountChange: (String) -> Unit,
    destAmountText: String,
    onDestAmountChange: (String) -> Unit,
    notes: String,
    onNotesChange: (String) -> Unit,
    onSubmitExchange: (
        sourceTreasuryId: String,
        sourceAmountMinor: Long,
        destTreasuryId: String,
        destAmountMinor: Long,
        rateZone: RateZone,
        notes: String,
        onError: (String) -> Unit
    ) -> Unit
) {
    if (treasuries.size < 2) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .border(BorderStroke(1.dp, StatusWarning.copy(alpha = 0.5f)), RoundedCornerShape(14.dp)),
            color = StatusWarning.copy(alpha = 0.12f)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.WarningAmber, contentDescription = null, tint = StatusWarning)
                Text(
                    text = "يلزم وجود صندوقين مختلفين على الأقل في النظام لإجراء عملية مصارفة أو تحويل بين الصناديق.",
                    color = TextPrimaryDark,
                    fontSize = 13.sp
                )
            }
        }
        Spacer(modifier = Modifier.height(18.dp))
        return
    }

    var sourceTreasuryId by remember(treasuries) {
        mutableStateOf(
            treasuries.firstOrNull { (treasuryBalances[it.id] ?: 0L) > 0L }?.id
                ?: treasuries.first().id
        )
    }
    var destTreasuryId by remember(treasuries) {
        mutableStateOf(
            treasuries.firstOrNull { it.id != sourceTreasuryId }?.id ?: treasuries.last().id
        )
    }

    LaunchedEffect(treasuries) {
        if (treasuries.none { it.id == sourceTreasuryId }) {
            sourceTreasuryId = treasuries.first().id
        }
        if (treasuries.none { it.id == destTreasuryId } || destTreasuryId == sourceTreasuryId) {
            destTreasuryId = treasuries.firstOrNull { it.id != sourceTreasuryId }?.id ?: sourceTreasuryId
        }
    }

    var sourceDropdownExpanded by remember { mutableStateOf(false) }
    var destDropdownExpanded by remember { mutableStateOf(false) }
    var submissionError by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }

    val sourceTreasury = treasuries.firstOrNull { it.id == sourceTreasuryId } ?: treasuries.first()
    val destTreasury = treasuries.firstOrNull { it.id == destTreasuryId }
        ?: treasuries.firstOrNull { it.id != sourceTreasury.id }
        ?: treasuries.last()

    val sourceCurrency = CurrencyCode.fromString(sourceTreasury.currency)
    val destCurrency = CurrencyCode.fromString(destTreasury.currency)
    val isSameCurrencyTransfer = sourceCurrency == destCurrency
    val themeColor = if (isSameCurrencyTransfer) EquityBlue else MikroTikCyan

    val sourceBalanceMinor = treasuryBalances[sourceTreasury.id]
    val destBalanceMinor = treasuryBalances[destTreasury.id]

    val sourceAmountMinor = remember(sourceAmountText, sourceCurrency) {
        Money.parseFromUserInput(sourceAmountText, sourceCurrency)?.minor ?: 0L
    }
    val destAmountMinor = remember(destAmountText, destCurrency, isSameCurrencyTransfer, sourceAmountMinor) {
        if (isSameCurrencyTransfer) {
            sourceAmountMinor
        } else {
            Money.parseFromUserInput(destAmountText, destCurrency)?.minor ?: 0L
        }
    }

    val derivedRatePreview = remember(sourceAmountMinor, sourceCurrency, destAmountMinor, destCurrency, isSameCurrencyTransfer) {
        if (isSameCurrencyTransfer) null
        else formatDerivedExchangeRateText(
            sourceAmountMinor = sourceAmountMinor,
            sourceCurrency = sourceCurrency,
            destAmountMinor = destAmountMinor,
            destCurrency = destCurrency
        )
    }

    val exceedsSourceBalance = sourceBalanceMinor != null && sourceAmountMinor > 0L && sourceAmountMinor > sourceBalanceMinor
    val isValidToSubmit = !isSubmitting &&
        sourceTreasury.id != destTreasury.id &&
        sourceAmountMinor > 0L &&
        destAmountMinor > 0L &&
        !exceedsSourceBalance &&
        (!isSameCurrencyTransfer || sourceAmountMinor == destAmountMinor)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Mode Detection Badge
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .border(BorderStroke(1.dp, themeColor.copy(alpha = 0.4f)), RoundedCornerShape(12.dp)),
            color = themeColor.copy(alpha = 0.12f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (isSameCurrencyTransfer) Icons.Default.SwapHoriz else Icons.Default.CurrencyExchange,
                        contentDescription = null,
                        tint = themeColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isSameCurrencyTransfer) "تحويل بين صناديق نفس العملة (1:1)" else "مصارفة عملات (تحديد المبلغين)",
                        color = TextPrimaryDark,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
                Text(
                    text = if (isSameCurrencyTransfer) sourceCurrency.name else "${sourceCurrency.name} ← ${destCurrency.name}",
                    color = themeColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // Source Treasury Dropdown
        ExposedDropdownMenuBox(
            expanded = sourceDropdownExpanded,
            onExpandedChange = { sourceDropdownExpanded = it },
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = "${sourceTreasury.name} (${sourceTreasury.currency})",
                onValueChange = {},
                readOnly = true,
                label = { Text("من: الصندوق المصدر") },
                supportingText = sourceBalanceMinor?.let { bal ->
                    {
                        Text(
                            text = "الرصيد المتاح: ${Money(bal, sourceCurrency).format()}",
                            color = if (bal > 0L) SemanticIncomeGreen else SemanticExpenseRed,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                },
                leadingIcon = {
                    Icon(Icons.Default.AccountBalance, contentDescription = null, tint = SemanticExpenseRed)
                },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = sourceDropdownExpanded) },
                modifier = Modifier
                    .menuAnchor()
                    .fillMaxWidth()
                    .testTag("dropdown_exchange_source_treasury"),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = themeColor,
                    unfocusedBorderColor = CyberBorder,
                    focusedTextColor = TextPrimaryDark,
                    unfocusedTextColor = TextPrimaryDark,
                    focusedContainerColor = CyberDarkCardElevated,
                    unfocusedContainerColor = CyberDarkCardElevated
                )
            )
            ExposedDropdownMenu(
                expanded = sourceDropdownExpanded,
                onDismissRequest = { sourceDropdownExpanded = false }
            ) {
                treasuries.forEach { tr ->
                    val bal = treasuryBalances[tr.id]
                    val cur = CurrencyCode.fromString(tr.currency)
                    DropdownMenuItem(
                        text = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(tr.name, color = TextPrimaryDark, fontWeight = FontWeight.SemiBold)
                                    if (bal != null) {
                                        Text(
                                            text = "الرصيد: ${Money(bal, cur).format()}",
                                            fontSize = 11.sp,
                                            color = if (bal > 0L) TextSecondaryDark else SemanticExpenseRed,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                                Text(tr.currency, color = themeColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        },
                        onClick = {
                            val previousSource = sourceTreasuryId
                            sourceTreasuryId = tr.id
                            if (destTreasuryId == tr.id) {
                                destTreasuryId = previousSource.takeIf { it != tr.id }
                                    ?: treasuries.first { it.id != tr.id }.id
                            }
                            submissionError = null
                            sourceDropdownExpanded = false
                        }
                    )
                }
            }
        }

        // Quick Swap Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .border(BorderStroke(1.dp, themeColor.copy(alpha = 0.4f)), RoundedCornerShape(20.dp))
                    .clickable {
                        val oldSrc = sourceTreasury.id
                        val oldDst = destTreasury.id
                        sourceTreasuryId = oldDst
                        destTreasuryId = oldSrc
                        val oldSrcAmt = sourceAmountText
                        if (!isSameCurrencyTransfer && destAmountText.isNotBlank()) {
                            onSourceAmountChange(destAmountText)
                            onDestAmountChange(oldSrcAmt)
                        }
                        submissionError = null
                    },
                color = CyberDarkCanvas
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SwapVert,
                        contentDescription = "تبديل الصندوقين",
                        tint = themeColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "عكس الاتجاه (تبديل الصندوقين)",
                        color = themeColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Destination Treasury Dropdown
        ExposedDropdownMenuBox(
            expanded = destDropdownExpanded,
            onExpandedChange = { destDropdownExpanded = it },
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = "${destTreasury.name} (${destTreasury.currency})",
                onValueChange = {},
                readOnly = true,
                label = { Text("إلى: الصندوق الوجهة (المستلم)") },
                supportingText = destBalanceMinor?.let { bal ->
                    {
                        Text(
                            text = "الرصيد الحالي: ${Money(bal, destCurrency).format()}",
                            color = TextSecondaryDark,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                },
                leadingIcon = {
                    Icon(Icons.Default.AccountBalance, contentDescription = null, tint = themeColor)
                },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = destDropdownExpanded) },
                modifier = Modifier
                    .menuAnchor()
                    .fillMaxWidth()
                    .testTag("dropdown_exchange_dest_treasury"),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = themeColor,
                    unfocusedBorderColor = CyberBorder,
                    focusedTextColor = TextPrimaryDark,
                    unfocusedTextColor = TextPrimaryDark,
                    focusedContainerColor = CyberDarkCardElevated,
                    unfocusedContainerColor = CyberDarkCardElevated
                )
            )
            ExposedDropdownMenu(
                expanded = destDropdownExpanded,
                onDismissRequest = { destDropdownExpanded = false }
            ) {
                treasuries.filter { it.id != sourceTreasury.id }.forEach { tr ->
                    val bal = treasuryBalances[tr.id]
                    val cur = CurrencyCode.fromString(tr.currency)
                    DropdownMenuItem(
                        text = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(tr.name, color = TextPrimaryDark, fontWeight = FontWeight.SemiBold)
                                    if (bal != null) {
                                        Text(
                                            text = "الرصيد: ${Money(bal, cur).format()}",
                                            fontSize = 11.sp,
                                            color = TextSecondaryDark,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                                Text(tr.currency, color = themeColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        },
                        onClick = {
                            destTreasuryId = tr.id
                            submissionError = null
                            destDropdownExpanded = false
                        }
                    )
                }
            }
        }

        // Source Amount Input
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = sourceAmountText,
                onValueChange = {
                    onSourceAmountChange(sanitizeDecimalAmountInput(it))
                    submissionError = null
                },
                label = {
                    Text(
                        if (isSameCurrencyTransfer) "المبلغ المحوّل (${sourceCurrency.symbol})"
                        else "المبلغ المصروف من المصدر (${sourceCurrency.symbol})"
                    )
                },
                placeholder = { Text("0.00") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                isError = exceedsSourceBalance,
                trailingIcon = {
                    if (sourceAmountMinor > 0L) {
                        Text(
                            text = Money(sourceAmountMinor, sourceCurrency).format(),
                            color = if (exceedsSourceBalance) SemanticExpenseRed else SemanticExpenseRed,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_exchange_source_amount"),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = themeColor,
                    unfocusedBorderColor = CyberBorder,
                    errorBorderColor = SemanticExpenseRed,
                    focusedTextColor = TextPrimaryDark,
                    unfocusedTextColor = TextPrimaryDark,
                    focusedContainerColor = CyberDarkCardElevated,
                    unfocusedContainerColor = CyberDarkCardElevated
                )
            )

            val quickSourceAmounts = remember(sourceCurrency) {
                when (sourceCurrency) {
                    CurrencyCode.USD, CurrencyCode.SAR -> listOf("50", "100", "200", "500", "1000", "5000")
                    else -> listOf("5000", "10000", "20000", "50000", "100000", "250000")
                }
            }

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(quickSourceAmounts) { amt ->
                    val amtInt = amt.toInt()
                    val label = if (amtInt >= 1000) "${amtInt / 1000}k" else amt
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                onSourceAmountChange(amt)
                                submissionError = null
                            }
                            .border(BorderStroke(1.dp, themeColor.copy(alpha = 0.35f)), RoundedCornerShape(10.dp)),
                        color = themeColor.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = "+$label ${sourceCurrency.name}",
                            color = TextPrimaryDark,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (exceedsSourceBalance && sourceBalanceMinor != null) {
                Text(
                    text = "المبلغ يتجاوز الرصيد المتاح في الصندوق المصدر (${Money(sourceBalanceMinor, sourceCurrency).format()})",
                    color = SemanticExpenseRed,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Destination Amount Input (Cross-Currency) OR 1:1 Transfer Mirror
        if (isSameCurrencyTransfer) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(BorderStroke(1.dp, EquityBlue.copy(alpha = 0.35f)), RoundedCornerShape(12.dp)),
                color = CyberDarkCardElevated
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "المبلغ المستلم في الصندوق الوجهة:",
                        color = TextSecondaryDark,
                        fontSize = 12.sp
                    )
                    Text(
                        text = Money(sourceAmountMinor, destCurrency).format(),
                        color = EquityBlue,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = destAmountText,
                    onValueChange = {
                        onDestAmountChange(sanitizeDecimalAmountInput(it))
                        submissionError = null
                    },
                    label = { Text("المبلغ المستلم في الوجهة (${destCurrency.symbol})") },
                    placeholder = { Text("0.00") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    trailingIcon = {
                        if (destAmountMinor > 0L) {
                            Text(
                                text = Money(destAmountMinor, destCurrency).format(),
                                color = MikroTikCyan,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(end = 12.dp)
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_exchange_dest_amount"),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MikroTikCyan,
                        unfocusedBorderColor = CyberBorder,
                        focusedTextColor = TextPrimaryDark,
                        unfocusedTextColor = TextPrimaryDark,
                        focusedContainerColor = CyberDarkCardElevated,
                        unfocusedContainerColor = CyberDarkCardElevated
                    )
                )

                val quickDestAmounts = remember(destCurrency) {
                    when (destCurrency) {
                        CurrencyCode.USD, CurrencyCode.SAR -> listOf("50", "100", "200", "500", "1000", "5000")
                        else -> listOf("5000", "10000", "20000", "50000", "100000", "250000")
                    }
                }

                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(quickDestAmounts) { amt ->
                        val amtInt = amt.toInt()
                        val label = if (amtInt >= 1000) "${amtInt / 1000}k" else amt
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    onDestAmountChange(amt)
                                    submissionError = null
                                }
                                .border(BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.35f)), RoundedCornerShape(10.dp)),
                            color = MikroTikCyan.copy(alpha = 0.12f)
                        ) {
                            Text(
                                text = "+$label ${destCurrency.name}",
                                color = TextPrimaryDark,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        // Auto-Calculated Derived Rate Preview Card
        if (derivedRatePreview != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.45f)), RoundedCornerShape(12.dp)),
                color = CyberDarkCardElevated
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "سعر الصرف المحتسب تلقائياً:",
                            color = TextSecondaryDark,
                            fontSize = 11.sp
                        )
                        Text(
                            text = derivedRatePreview,
                            color = MikroTikCyan,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (sourceCurrency != CurrencyCode.FUNCTIONAL && destCurrency != CurrencyCode.FUNCTIONAL) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "نطاق تقييم الأساس المحاسبي (YER):",
                                color = TextMutedDark,
                                fontSize = 10.sp
                            )
                            Text(
                                text = if (inheritedZone == RateZone.SANAA) "نطاق صنعاء" else "نطاق عدن",
                                color = if (inheritedZone == RateZone.SANAA) MikroTikCyan else StatusWarning,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // Notes / Description Field
        OutlinedTextField(
            value = notes,
            onValueChange = onNotesChange,
            label = { Text("البيان والملاحظات (مثال: مصارفة دولار للخزينة، تحويل عهدة)") },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = themeColor,
                unfocusedBorderColor = CyberBorder,
                focusedTextColor = TextPrimaryDark,
                unfocusedTextColor = TextPrimaryDark,
                focusedContainerColor = CyberDarkCardElevated,
                unfocusedContainerColor = CyberDarkCardElevated
            ),
            maxLines = 2
        )

        // Inline Ledger Validation Error Banner
        submissionError?.let { err ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .border(BorderStroke(1.dp, SemanticExpenseRed.copy(alpha = 0.5f)), RoundedCornerShape(10.dp)),
                color = SemanticExpenseRed.copy(alpha = 0.14f)
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = SemanticExpenseRed,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = err,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Button(
            onClick = {
                if (isValidToSubmit) {
                    submissionError = null
                    isSubmitting = true
                    onSubmitExchange(
                        sourceTreasury.id,
                        sourceAmountMinor,
                        destTreasury.id,
                        destAmountMinor,
                        inheritedZone,
                        notes
                    ) { errorMsg ->
                        isSubmitting = false
                        submissionError = errorMsg
                    }
                }
            },
            enabled = isValidToSubmit,
            colors = ButtonDefaults.buttonColors(
                containerColor = themeColor,
                disabledContainerColor = CyberDarkCardElevated
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("btn_post_exchange_voucher")
        ) {
            if (isSubmitting) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp)
                )
            } else {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (isSameCurrencyTransfer) {
                    "ترحيل التحويل بين الصناديق في الأستاذ العام"
                } else {
                    "ترحيل عملية المصارفة في الأستاذ العام"
                },
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
        }

        Spacer(modifier = Modifier.height(18.dp))
    }
}
