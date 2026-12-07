package com.example.ui.cardstudio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.card.CardBatch
import com.example.data.card.CardBatchExportDestination
import com.example.data.card.CardInjectionStatus
import com.example.data.card.PrintPageFormat
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.PaymentRed
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.StatusOnline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Modular Batch History Sheet with chunked 20-page PDF printing,
 * accidental double-print guard for External Wallet batches, .rsc export, and deletion.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardBatchHistorySheet(
    batches: List<CardBatch>,
    selectedPrintFormat: PrintPageFormat,
    isGeneratingPdf: Boolean,
    pdfProgress: Pair<Int, Int>?,
    onExportBatchPdf: (CardBatch) -> Unit,
    onSaveBatchPdf: ((CardBatch) -> Unit)? = null,
    onShareBatchScript: (CardBatch) -> Unit,
    onDeleteBatch: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pendingExternalWalletPrint by remember { mutableStateOf<Pair<CardBatch, Boolean>?>(null) }
    var pendingDeleteBatch by remember { mutableStateOf<CardBatch?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("card_batch_history_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "سجل الدفعات والطباعة (${batches.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "تنسيق الطباعة النشط: ${selectedPrintFormat.displayNameAr}",
                        style = MaterialTheme.typography.labelSmall,
                        color = BrandCyanPrimary
                    )
                }
            }

            if (isGeneratingPdf && pdfProgress != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = BrandCyanPrimary.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "جاري تجهيز ملف PDF بدقة 300 DPI... صفحة ${pdfProgress.first} من ${pdfProgress.second}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandCyanPrimary,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (batches.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "لا توجد دفعات كروت مولّدة بعد",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "اضغط على «توليد وطباعة دفعة بهذا التصميم» لإنشاء أول دفعة كروت مشفّرة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                ) {
                    items(batches, key = { it.id }) { batch ->
                        BatchHistoryRowCard(
                            batch = batch,
                            isGeneratingPdf = isGeneratingPdf,
                            onPrintClick = {
                                if (batch.exportDestination == CardBatchExportDestination.EXTERNAL_WALLET) {
                                    pendingExternalWalletPrint = batch to false
                                } else {
                                    onExportBatchPdf(batch)
                                }
                            },
                            onSavePdfClick = if (onSaveBatchPdf != null) {
                                {
                                    if (batch.exportDestination == CardBatchExportDestination.EXTERNAL_WALLET) {
                                        pendingExternalWalletPrint = batch to true
                                    } else {
                                        onSaveBatchPdf(batch)
                                    }
                                }
                            } else null,
                            onShareScriptClick = { onShareBatchScript(batch) },
                            onDeleteClick = { pendingDeleteBatch = batch }
                        )
                    }
                }
            }
        }
    }

    // Accidental Double-Print Warning for External Digital Wallet Batches
    pendingExternalWalletPrint?.let { (walletBatch, isSaveToDevice) ->
        AlertDialog(
            onDismissRequest = { pendingExternalWalletPrint = null },
            icon = {
                Icon(Icons.Default.Warning, contentDescription = null, tint = SemanticWarningAmber)
            },
            title = { Text("تنبيه: دفعة محفظة رقمية خارجية", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "هذه الدفعة (#${walletBatch.batchNumber}) مصدّرة كملف محفظة خارجية (CSV/TXT). " +
                        "طباعتها ورقياً قد تتسبب في بيع نفس الكود مرتين. هل تريد المتابعة وتصدير PDF؟"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (isSaveToDevice) {
                            onSaveBatchPdf?.invoke(walletBatch)
                        } else {
                            onExportBatchPdf(walletBatch)
                        }
                        pendingExternalWalletPrint = null
                    }
                ) {
                    Text("متابعة", color = SemanticWarningAmber, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalWalletPrint = null }) {
                    Text("إلغاء")
                }
            }
        )
    }

    pendingDeleteBatch?.let { toDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteBatch = null },
            title = { Text("حذف الدفعة #${toDelete.batchNumber}؟", fontWeight = FontWeight.Bold) },
            text = {
                Text("سيتم حذف سجل الدفعة محلياً فقط، ولا يُحذف أي كرت تم حقنه مسبقاً في الميكروتك.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteBatch(toDelete.id)
                        pendingDeleteBatch = null
                    }
                ) {
                    Text("حذف", color = PaymentRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteBatch = null }) {
                    Text("إلغاء")
                }
            }
        )
    }
}

@Composable
private fun BatchHistoryRowCard(
    batch: CardBatch,
    isGeneratingPdf: Boolean,
    onPrintClick: () -> Unit,
    onSavePdfClick: (() -> Unit)?,
    onShareScriptClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val dateStr = remember(batch.createdAt) {
        SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date(batch.createdAt))
    }
    val isExternalWallet = batch.exportDestination == CardBatchExportDestination.EXTERNAL_WALLET
    val isInjected = batch.injectionStatus == CardInjectionStatus.INJECTED

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (isExternalWallet) SemanticWarningAmber.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("batch_history_item_${batch.batchNumber}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = batch.displayTitle.ifBlank { "دفعة #${batch.batchNumber}" },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${batch.cardCount} كرت • ${batch.profileName.ifBlank { "افتراضي" }} • $dateStr",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDeleteClick,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "حذف الدفعة",
                        tint = PaymentRed
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isInjected) StatusOnline.copy(alpha = 0.16f) else SemanticWarningAmber.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = if (isInjected) "محقونة بالراوتر" else "غير محقونة بعد",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isInjected) StatusOnline else SemanticWarningAmber,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isExternalWallet) SemanticWarningAmber.copy(alpha = 0.2f) else BrandCyanPrimary.copy(alpha = 0.15f)
                ) {
                    Text(
                        text = batch.exportDestination.labelAr,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isExternalWallet) SemanticWarningAmber else BrandCyanPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onPrintClick,
                    enabled = !isGeneratingPdf,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_batch_export_pdf_${batch.batchNumber}")
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("طباعة / مشاركة", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
                if (onSavePdfClick != null) {
                    OutlinedButton(
                        onClick = onSavePdfClick,
                        enabled = !isGeneratingPdf,
                        modifier = Modifier
                            .weight(0.9f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_batch_save_pdf_${batch.batchNumber}")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("حفظ PDF", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
                OutlinedButton(
                    onClick = onShareScriptClick,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_batch_share_rsc_${batch.batchNumber}")
                ) {
                    Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("RSC", fontSize = 12.sp)
                }
            }
        }
    }
}
