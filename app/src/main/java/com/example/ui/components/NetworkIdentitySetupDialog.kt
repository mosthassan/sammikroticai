package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.model.CurrencyCode
import com.example.core.model.RateZone
import com.example.ui.theme.BrandCyanContainer
import com.example.ui.theme.BrandCyanPrimary

/**
 * Clean first-launch onboarding dialog shown to a brand-new Network Owner
 * so they configure their own network identity (name, owner, support phone,
 * base currency, and rate zone) instead of seeing any developer defaults.
 */
@Composable
fun NetworkIdentitySetupDialog(
    initialOwnerName: String = "",
    initialNetworkName: String = "",
    initialSupportPhone: String = "",
    initialCurrency: CurrencyCode = CurrencyCode.YER,
    initialRateZone: RateZone = RateZone.SANAA,
    onDismiss: () -> Unit,
    onSave: (
        networkName: String,
        ownerName: String,
        supportPhone: String,
        baseCurrency: CurrencyCode,
        rateZone: RateZone
    ) -> Unit
) {
    var networkName by rememberSaveable { mutableStateOf(initialNetworkName) }
    var ownerName by rememberSaveable { mutableStateOf(initialOwnerName) }
    var supportPhone by rememberSaveable { mutableStateOf(initialSupportPhone) }
    var selectedCurrency by rememberSaveable { mutableStateOf(initialCurrency) }
    var selectedRateZone by rememberSaveable { mutableStateOf(initialRateZone) }
    var showNameError by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = BrandCyanContainer,
                    border = BorderStroke(1.dp, BrandCyanPrimary.copy(alpha = 0.5f))
                ) {
                    Icon(
                        imageVector = Icons.Default.Router,
                        contentDescription = "إعداد هوية الشبكة",
                        tint = BrandCyanPrimary,
                        modifier = Modifier
                            .padding(8.dp)
                            .size(22.dp)
                    )
                }
                Column {
                    Text(
                        text = "إعداد هوية شبكتك",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "حساب جديد ومستقل تماماً بأرصدة صفرية",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "أدخل اسم شبكتك وبيانات التواصل ليظهر في الفواتير وكشوفات الحساب وتصاميم الكروت تلقائياً.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = networkName,
                    onValueChange = {
                        networkName = it
                        if (showNameError && it.isNotBlank()) showNameError = false
                    },
                    label = { Text("اسم الشبكة *") },
                    placeholder = { Text("مثال: شبكة النور للإنترنت اللاسلكي") },
                    leadingIcon = {
                        Icon(Icons.Default.Business, contentDescription = null)
                    },
                    isError = showNameError,
                    supportingText = if (showNameError) {
                        { Text("يرجى إدخال اسم شبكتك للمتابعة") }
                    } else null,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_network_name_input")
                )

                OutlinedTextField(
                    value = ownerName,
                    onValueChange = { ownerName = it },
                    label = { Text("اسم المالك / المدير") },
                    placeholder = { Text("الاسم الذي يظهر في التوقيع والتقارير") },
                    leadingIcon = {
                        Icon(Icons.Default.Person, contentDescription = null)
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_owner_name_input")
                )

                OutlinedTextField(
                    value = supportPhone,
                    onValueChange = { supportPhone = it },
                    label = { Text("رقم الدعم الفني / الواتساب (اختياري)") },
                    placeholder = { Text("يظهر على الكروت والفواتير") },
                    leadingIcon = {
                        Icon(Icons.Default.Phone, contentDescription = null)
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_support_phone_input")
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "العملة الأساسية للنظام",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            CurrencyCode.YER to "ريال يمني",
                            CurrencyCode.SAR to "سعودي",
                            CurrencyCode.USD to "دولار"
                        ).forEach { (code, label) ->
                            FilterChip(
                                selected = selectedCurrency == code,
                                onClick = { selectedCurrency = code },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BrandCyanPrimary.copy(alpha = 0.22f),
                                    selectedLabelColor = BrandCyanPrimary
                                ),
                                modifier = Modifier.testTag("onboarding_currency_${code.name.lowercase()}")
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "نطاق تسعير الصرف",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            RateZone.SANAA to "صنعاء",
                            RateZone.ADEN to "عدن"
                        ).forEach { (zone, label) ->
                            FilterChip(
                                selected = selectedRateZone == zone,
                                onClick = { selectedRateZone = zone },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BrandCyanPrimary.copy(alpha = 0.22f),
                                    selectedLabelColor = BrandCyanPrimary
                                ),
                                modifier = Modifier.testTag("onboarding_zone_${zone.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = networkName.trim()
                    if (trimmed.isBlank()) {
                        showNameError = true
                    } else {
                        onSave(
                            trimmed,
                            ownerName.trim(),
                            supportPhone.trim(),
                            selectedCurrency,
                            selectedRateZone
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("onboarding_save_identity_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("حفظ والبدء الآن", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("onboarding_skip_identity_btn")
            ) {
                Text("لاحقاً")
            }
        }
    )
}
