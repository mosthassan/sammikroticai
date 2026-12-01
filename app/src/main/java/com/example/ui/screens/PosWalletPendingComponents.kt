package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.wallet.PendingWalletVoucherDispatch
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.SemanticWarningAmber
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.util.WhatsAppDispatchTarget

/**
 * Sticky amber banner displayed at the top of `PosWalletScreen` whenever a voucher is
 * temporarily reserved awaiting explicit merchant confirmation after returning from WhatsApp.
 */
@Composable
fun PendingVoucherReservationBanner(
    pending: PendingWalletVoucherDispatch,
    isConfirming: Boolean,
    onConfirmSale: () -> Unit,
    onCancelRollback: () -> Unit,
    onResendChangeApp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val targetLabel = pending.dispatchTargetCode
        ?.let { WhatsAppDispatchTarget.fromCode(it).shortLabelAr }
        ?: "واتساب"

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2B1E05)),
        border = BorderStroke(1.5.dp, SemanticWarningAmber),
        modifier = modifier
            .fillMaxWidth()
            .testTag("pos_wallet_pending_banner")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.HourglassTop,
                        contentDescription = null,
                        tint = SemanticWarningAmber,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "كرت محجوز مؤقتاً — لم يُخصم بعد",
                        color = SemanticWarningAmber,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.5.sp
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SemanticWarningAmber.copy(alpha = 0.2f)
                ) {
                    Text(
                        text = targetLabel,
                        color = SemanticWarningAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color.Black.copy(alpha = 0.35f),
                border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = pending.code,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 21.sp,
                        color = Color.White,
                        letterSpacing = 2.sp
                    )
                    Text(
                        text = buildString {
                            append("${pending.profileName} • ${pending.price} ريال")
                            if (pending.customerPhone.isNotBlank()) {
                                append(" • ${pending.customerPhone}")
                            }
                        },
                        color = Color(0xFFFDE68A),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Text(
                text = "أكّد البيع لخصم الكرت نهائياً من المحفظة، أو تراجع إذا لم تُرسله للعميل ليبقى متاحاً في رصيدك.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFFEF3C7)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onConfirmSale,
                    enabled = !isConfirming,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SemanticIncomeGreen,
                        contentColor = Color(0xFF03252E)
                    ),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1.3f)
                        .minimumInteractiveComponentSize()
                        .testTag("pos_wallet_pending_confirm_btn")
                ) {
                    if (isConfirming) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF03252E)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("جاري الخصم...", fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp)
                    } else {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("تأكيد البيع والخصم", fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp)
                    }
                }

                OutlinedButton(
                    onClick = onCancelRollback,
                    enabled = !isConfirming,
                    border = BorderStroke(1.2.dp, SemanticExpenseRed.copy(alpha = 0.85f)),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("pos_wallet_pending_cancel_btn")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Undo,
                        contentDescription = null,
                        tint = SemanticExpenseRed,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "تراجع (إرجاع)",
                        color = SemanticExpenseRed,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp
                    )
                }
            }

            OutlinedButton(
                onClick = onResendChangeApp,
                enabled = !isConfirming,
                border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.7f)),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("pos_wallet_pending_resend_btn")
            ) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = null,
                    tint = BrandCyanPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "إعادة إرسال الكرت / تغيير تطبيق واتساب",
                    color = BrandCyanPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp
                )
            }
        }
    }
}

/**
 * Automatic return-from-WhatsApp confirmation dialog asking the POS merchant whether the card
 * was actually sent to the customer before committing the atomic cloud deduction.
 */
@Composable
fun PendingVoucherConfirmationDialog(
    pending: PendingWalletVoucherDispatch,
    isConfirming: Boolean,
    onConfirmSale: () -> Unit,
    onCancelRollback: () -> Unit,
    onResendChangeApp: () -> Unit,
    onDismissKeepPending: () -> Unit
) {
    val targetLabel = pending.dispatchTargetCode
        ?.let { WhatsAppDispatchTarget.fromCode(it).labelAr }
        ?: "واتساب"

    AlertDialog(
        onDismissRequest = {
            if (!isConfirming) onDismissKeepPending()
        },
        containerColor = CyberDarkSurface,
        titleContentColor = TextPrimaryDark,
        textContentColor = TextPrimaryDark,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.HourglassTop,
                    contentDescription = null,
                    tint = SemanticWarningAmber,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = "هل تم إرسال الكرت للعميل؟",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pos_wallet_confirm_dialog"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Black.copy(alpha = 0.4f),
                    border = BorderStroke(1.dp, SemanticWarningAmber.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = pending.code,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 22.sp,
                            color = Color.White,
                            letterSpacing = 2.sp
                        )
                        if (pending.password.isNotBlank() && pending.password != pending.code) {
                            Text(
                                text = "كلمة المرور: ${pending.password}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = BrandCyanPrimary
                            )
                        }
                        Text(
                            text = "${pending.profileName} • ${pending.price} ريال",
                            style = MaterialTheme.typography.labelMedium,
                            color = SemanticWarningAmber,
                            fontWeight = FontWeight.Bold
                        )
                        if (pending.customerPhone.isNotBlank()) {
                            Text(
                                text = "رقم الزبون: ${pending.customerPhone}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondaryDark
                            )
                        }
                        Text(
                            text = "تطبيق الإرسال: $targetLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondaryDark
                        )
                    }
                }

                Text(
                    text = "الكرت لا يزال محفوظاً في محفظتك ولم يُخصم بعد. إذا أتممت إرساله للعميل اضغط «تأكيد البيع وخصم الكرت»، وإذا تراجعت اضغط «تراجع» ليعود فوراً للرصيد المتاح.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondaryDark
                )

                Spacer(Modifier.height(2.dp))

                Button(
                    onClick = onConfirmSale,
                    enabled = !isConfirming,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SemanticIncomeGreen,
                        contentColor = Color(0xFF03252E)
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("pos_wallet_dialog_confirm_sale_btn")
                ) {
                    if (isConfirming) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF03252E)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("جاري خصم الكرت سحابياً...", fontWeight = FontWeight.ExtraBold)
                    } else {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("نعم، تم الإرسال — خصم الكرت الآن", fontWeight = FontWeight.ExtraBold)
                    }
                }

                OutlinedButton(
                    onClick = onCancelRollback,
                    enabled = !isConfirming,
                    border = BorderStroke(1.2.dp, SemanticExpenseRed.copy(alpha = 0.85f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("pos_wallet_dialog_cancel_sale_btn")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Undo,
                        contentDescription = null,
                        tint = SemanticExpenseRed,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "تراجع — لم أرسله (إبقاءه متاحاً)",
                        color = SemanticExpenseRed,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                TextButton(
                    onClick = onResendChangeApp,
                    enabled = !isConfirming,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("pos_wallet_dialog_resend_btn")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        tint = BrandCyanPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "إعادة الإرسال / اختيار تطبيق واتساب آخر",
                        color = BrandCyanPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismissKeepPending,
                enabled = !isConfirming,
                modifier = Modifier.testTag("pos_wallet_dialog_later_btn")
            ) {
                Text("إخفاء مؤقتاً (يبقى محجوزاً)", color = TextSecondaryDark, fontSize = 12.sp)
            }
        }
    )
}
