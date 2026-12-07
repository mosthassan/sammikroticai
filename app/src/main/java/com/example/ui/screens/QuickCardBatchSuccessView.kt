package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.CurrencyCode
import com.example.core.model.Money
import com.example.data.card.CardBatch
import com.example.data.wallet.CardGenerationDestinationMode
import com.example.data.wallet.DigitalWalletGenerationSummary
import com.example.data.wallet.WalletHolderRole
import com.example.ui.cardstudio.CompletedBatchSummary
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.util.ExternalWalletFileExporter

/**
 * Full-screen Batch Success Summary replacing the input form immediately upon completion
 * of batch generation / router injection / export.
 *
 * Prevents accidental double-submission by hiding the generation form until the user
 * explicitly taps "بدء توليد دفعة جديدة".
 */
@Composable
fun QuickCardBatchSuccessView(
    summary: CompletedBatchSummary,
    isGeneratingPdf: Boolean,
    onSaveCsv: (CardBatch) -> Unit,
    onShareCsv: (CardBatch) -> Unit,
    onSaveTxt: (CardBatch) -> Unit,
    onShareTxt: (CardBatch) -> Unit,
    onPrintPdf: (CardBatch) -> Unit,
    onSavePdf: ((CardBatch) -> Unit)? = null,
    onShareRsc: (CardBatch) -> Unit,
    onOpenCardStudio: () -> Unit,
    onSendWalletWhatsApp: (DigitalWalletGenerationSummary) -> Unit,
    onStartNewBatch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val batch = summary.batch
    val shortBatchId = ExternalWalletFileExporter.formatBatchShortId(batch)
    val packageName = batch.templateSnapshot.targetPackageName.ifBlank { batch.profileName }
    val isExternalWallet = summary.destinationMode == CardGenerationDestinationMode.EXTERNAL_WALLET
    val isInternalWallet = summary.destinationMode == CardGenerationDestinationMode.DIGITAL_WALLET

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("batch_success_view"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ==========================================
        // 1. Hero Success Banner & Batch Metadata
        // ==========================================
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.5.dp, SemanticIncomeGreen.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(SemanticIncomeGreen.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "نجاح التوليد",
                        tint = SemanticIncomeGreen,
                        modifier = Modifier.size(40.dp)
                    )
                }

                Text(
                    text = when {
                        isInternalWallet -> "تم التوليد والحقن وتغذية المحفظة بنجاح"
                        isExternalWallet && summary.injectedToRouter -> "تم الحقن بالراوتر وتجهيز ملف المحفظة الخارجية"
                        isExternalWallet -> "تم توليد دفعة المحفظة الخارجية بنجاح"
                        summary.injectedToRouter -> "تم توليد الدفعة وحقنها في الميكروتك بنجاح"
                        else -> "تم توليد دفعة الكروت بنجاح"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )

                // Destination & Injection Status Pills
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = when {
                            isExternalWallet -> Color(0xFF3B1F5E)
                            isInternalWallet -> Color(0xFF064E3B)
                            else -> Color(0xFF0F2B48)
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            1.dp,
                            when {
                                isExternalWallet -> Color(0xFFA855F7)
                                isInternalWallet -> SemanticIncomeGreen
                                else -> BrandCyanPrimary
                            }
                        )
                    ) {
                        Text(
                            text = when (summary.destinationMode) {
                                CardGenerationDestinationMode.PRINT_PDF -> "وجهة: طباعة PDF"
                                CardGenerationDestinationMode.DIGITAL_WALLET -> "وجهة: محفظة رقمية داخلية"
                                CardGenerationDestinationMode.EXTERNAL_WALLET -> "وجهة: محفظة خارجية (CSV/TXT)"
                            },
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    Surface(
                        color = if (summary.injectedToRouter) {
                            SemanticIncomeGreen.copy(alpha = 0.18f)
                        } else {
                            SemanticWarningAmber.copy(alpha = 0.16f)
                        },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = if (summary.injectedToRouter) {
                                "تم الحقن (${summary.injectedCount.coerceAtLeast(batch.cardCount)} كرت)"
                            } else {
                                "توليد محلي (بانتظار الحقن)"
                            },
                            color = if (summary.injectedToRouter) SemanticIncomeGreen else SemanticWarningAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                // Batch Details Summary Grid
                Surface(
                    color = Color(0xFF0F172A),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0xFF1E293B)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SummaryDetailRow(
                            label = "رقم الدفعة (Batch ID):",
                            value = "#${batch.batchNumber} ($shortBatchId)",
                            valueColor = BrandCyanPrimary,
                            isMonospace = true
                        )
                        SummaryDetailRow(
                            label = "الباقة والبروفايل:",
                            value = "$packageName • ${batch.profileName}",
                            valueColor = Color.White
                        )
                        SummaryDetailRow(
                            label = "عدد الكروت المنجزة:",
                            value = "${batch.cardCount} كرت",
                            valueColor = SemanticIncomeGreen
                        )
                        SummaryDetailRow(
                            label = "معيار التوليد الأمني:",
                            value = "تشفير SecureRandom • ${batch.usernameLength} خانات",
                            valueColor = Color(0xFFCBD5E1)
                        )
                    }
                }
            }
        }

        // ==========================================
        // 2. Internal Digital Wallet Breakdown (if applicable)
        // ==========================================
        val walletSummary = summary.walletSummary
        if (walletSummary != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.45f))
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
                            imageVector = Icons.Default.AccountBalanceWallet,
                            contentDescription = null,
                            tint = SemanticIncomeGreen,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "تفاصيل تغذية المحفظة الرقمية",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    SummaryDetailRow(
                        label = "المستلم:",
                        value = "${walletSummary.recipientName} (${walletSummary.recipientRole.labelAr})",
                        valueColor = Color.White
                    )

                    if (walletSummary.recipientRole != WalletHolderRole.ADMIN && walletSummary.wholesaleUnitPriceMinor > 0L) {
                        SummaryDetailRow(
                            label = "سعر الجملة للكرت:",
                            value = Money(walletSummary.wholesaleUnitPriceMinor, CurrencyCode.FUNCTIONAL).format(),
                            valueColor = Color(0xFFCBD5E1)
                        )
                        SummaryDetailRow(
                            label = "الإجمالي المحاسبي (${walletSummary.paymentMode.labelAr}):",
                            value = Money(walletSummary.totalWholesaleAmountMinor, CurrencyCode.FUNCTIONAL).format(),
                            valueColor = SemanticIncomeGreen
                        )
                    }

                    if (walletSummary.isQueuedOffline) {
                        Surface(
                            color = SemanticWarningAmber.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "تم حفظ الكروت في طابور المزامنة المحلي وسيتم رفعها تلقائياً للسحابة فور عودة الاتصال بالإنترنت.",
                                color = SemanticWarningAmber,
                                fontSize = 11.5.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    Button(
                        onClick = { onSendWalletWhatsApp(walletSummary) },
                        colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("btn_success_whatsapp")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            tint = Color.Black,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "إشعار المستلم عبر واتساب",
                            color = Color.Black,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.5.sp
                        )
                    }
                }
            }
        }

        // ==========================================
        // 3. External Wallet Export Actions (CSV UTF-8 BOM & TXT)
        // ==========================================
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(
                width = if (isExternalWallet) 1.5.dp else 1.dp,
                color = if (isExternalWallet) BrandCyanPrimary.copy(alpha = 0.7f) else Color(0xFF1E293B)
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.TableChart,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "تصدير ملفات المحفظة الخارجية",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = "متوافق مع Excel والمحافظ الإلكترونية ومنصات الدفع",
                                fontSize = 10.5.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    }
                }

                // CSV Block (Save + Instant Share)
                Surface(
                    color = Color(0xFF0F172A),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFF1E293B)),
                    modifier = Modifier.fillMaxWidth()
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
                            Text(
                                text = "ملف CSV قياسي (UTF-8 BOM)",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            if (summary.csvExported) {
                                Text(
                                    text = "تم التصدير ✓",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SemanticIncomeGreen
                                )
                            }
                        }
                        Text(
                            text = "الأعمدة: Voucher_Code, Password, Profile, Price, Batch_ID, Created_At",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF94A3B8),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onSaveCsv(batch) },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("btn_success_save_csv")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "حفظ CSV بالجهاز",
                                    tint = Color.Black,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("حفظ بالجهاز", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }

                            OutlinedButton(
                                onClick = { onShareCsv(batch) },
                                border = BorderStroke(1.dp, BrandCyanPrimary),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("btn_success_share_csv")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = "مشاركة CSV فورية",
                                    tint = BrandCyanPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("مشاركة فورية", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }

                // TXT Block (Save + Instant Share)
                Surface(
                    color = Color(0xFF0F172A),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFF1E293B)),
                    modifier = Modifier.fillMaxWidth()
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Description,
                                    contentDescription = null,
                                    tint = Color(0xFFA78BFA),
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "ملف TXT نصي (كود واحد في كل سطر)",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                            if (summary.txtExported) {
                                Text(
                                    text = "تم التصدير ✓",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SemanticIncomeGreen
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onSaveTxt(batch) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                                border = BorderStroke(1.dp, Color(0xFFA78BFA)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("btn_success_save_txt")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "حفظ TXT بالجهاز",
                                    tint = Color(0xFFA78BFA),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("حفظ بالجهاز", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }

                            OutlinedButton(
                                onClick = { onShareTxt(batch) },
                                border = BorderStroke(1.dp, Color(0xFFA78BFA)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("btn_success_share_txt")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = "مشاركة TXT فورية",
                                    tint = Color(0xFFA78BFA),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("مشاركة فورية", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        // ==========================================
        // 4. Print PDF & RouterOS Script Quick Actions
        // ==========================================
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CyberDarkCardElevated),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, Color(0xFF1E293B))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "إجراءات سريعة للدفعة #${batch.batchNumber}:",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!isExternalWallet) {
                        Button(
                            onClick = { onPrintPdf(batch) },
                            enabled = !isGeneratingPdf,
                            colors = ButtonDefaults.buttonColors(containerColor = SemanticIncomeGreen),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("btn_success_print_pdf")
                        ) {
                            if (isGeneratingPdf) {
                                CircularProgressIndicator(
                                    color = Color.Black,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Print,
                                    contentDescription = "طباعة PDF",
                                    tint = Color.Black,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isGeneratingPdf) "جاري التجهيز..." else "طباعة PDF",
                                color = Color.Black,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                        if (onSavePdf != null) {
                            OutlinedButton(
                                onClick = { onSavePdf(batch) },
                                enabled = !isGeneratingPdf,
                                border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.7f)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("btn_success_save_pdf")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "حفظ PDF بالجهاز",
                                    tint = SemanticIncomeGreen,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("حفظ PDF", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }

                    Button(
                        onClick = { onShareRsc(batch) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
                        border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("btn_success_share_rsc")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "مشاركة سكربت RSC",
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("سكربت RSC", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }

                if (summary.destinationMode == CardGenerationDestinationMode.PRINT_PDF) {
                    OutlinedButton(
                        onClick = onOpenCardStudio,
                        border = BorderStroke(1.dp, Color(0xFF334155)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("btn_success_open_studio")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Palette,
                            contentDescription = null,
                            tint = BrandCyanPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("فتح الدفعة في استوديو الطباعة والتصميم", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                    }
                }
            }
        }

        // External Wallet Anti-Double-Sale Protection Notice
        if (isExternalWallet) {
            Surface(
                color = SemanticWarningAmber.copy(alpha = 0.12f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = SemanticWarningAmber,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "تم تمييز هذه الدفعة بوسم «محفظة خارجية» في سجل الدفعات لمنع طباعتها ورقياً أو بيعها مرتين بالخطأ.",
                        color = SemanticWarningAmber,
                        fontSize = 11.5.sp
                    )
                }
            }
        } else {
            Surface(
                color = Color(0xFF0F172A),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Color(0xFF1E293B)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = null,
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "تم إغلاق نموذج التوليد مؤقتاً لمنع التكرار بالخطأ. اضغط الزر أدناه فقط عند رغبتك بتوليد دفعة جديدة.",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp
                    )
                }
            }
        }

        // ==========================================
        // 5. Primary Conscious Action: Start New Batch
        // ==========================================
        Button(
            onClick = onStartNewBatch,
            colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("btn_start_new_batch")
        ) {
            Icon(
                imageVector = Icons.Default.AddCircleOutline,
                contentDescription = null,
                tint = Color.Black,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "بدء توليد دفعة جديدة",
                color = Color.Black,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 15.sp
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun SummaryDetailRow(
    label: String,
    value: String,
    valueColor: Color,
    isMonospace: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = Color(0xFF94A3B8)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.Default,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
