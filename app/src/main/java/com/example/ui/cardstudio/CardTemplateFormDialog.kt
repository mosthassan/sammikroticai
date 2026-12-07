package com.example.ui.cardstudio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.card.CardTemplate
import com.example.data.card.CardThemePreset
import com.example.data.card.profileName
import com.example.data.card.quotaMb
import com.example.data.card.uptimeHours
import com.example.data.local.entity.CardPackageEntity
import com.example.data.network.NetworkRepository
import com.example.ui.theme.BrandCyanPrimary

/**
 * Dialog to create a brand-new card template or edit an existing template's metadata
 * and convert/assign its linked package without affecting any other template.
 */
@Composable
fun CardTemplateFormDialog(
    existingTemplate: CardTemplate?,
    availablePackages: List<CardPackageEntity>,
    onConfirmCreate: (
        name: String,
        priceText: String,
        quotaText: String,
        validityText: String,
        networkName: String,
        supportPhone: String,
        profile: String,
        targetPackageName: String,
        themePreset: CardThemePreset
    ) -> Unit,
    onConfirmEdit: (
        templateId: String,
        name: String,
        priceText: String,
        quotaText: String,
        validityText: String,
        networkName: String,
        supportPhone: String,
        profile: String,
        targetPackageName: String
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val isEditMode = existingTemplate != null
    val context = LocalContext.current
    val savedIdentity = remember(context) {
        NetworkRepository.readSavedNetworkIdentity(context)
    }

    var selectedPkgId by remember(existingTemplate?.id) {
        val matched = if (existingTemplate != null) {
            availablePackages.firstOrNull { pkg ->
                (existingTemplate.targetPackageName.isNotBlank() &&
                    pkg.name.equals(existingTemplate.targetPackageName, ignoreCase = true)) ||
                    (existingTemplate.targetPackageProfile.isNotBlank() &&
                        pkg.profileName.equals(existingTemplate.targetPackageProfile, ignoreCase = true))
            }?.id
        } else null
        mutableStateOf(matched)
    }

    var nameInput by remember(existingTemplate?.id) {
        mutableStateOf(existingTemplate?.name.orEmpty())
    }
    var lastAutoPkgName by remember(existingTemplate?.id) {
        mutableStateOf<String?>(null)
    }
    var networkNameInput by remember(existingTemplate?.id) {
        mutableStateOf(existingTemplate?.networkName?.ifBlank { savedIdentity.first } ?: savedIdentity.first)
    }
    var supportPhoneInput by remember(existingTemplate?.id) {
        mutableStateOf(existingTemplate?.supportPhone?.ifBlank { savedIdentity.second } ?: savedIdentity.second)
    }
    var priceInput by remember(existingTemplate?.id) {
        mutableStateOf(existingTemplate?.priceText.orEmpty())
    }
    var quotaInput by remember(existingTemplate?.id) {
        mutableStateOf(existingTemplate?.quotaText.orEmpty())
    }
    var validityInput by remember(existingTemplate?.id) {
        mutableStateOf(existingTemplate?.validityText.orEmpty())
    }
    var profileInput by remember(existingTemplate?.id) {
        mutableStateOf(existingTemplate?.targetPackageProfile.orEmpty())
    }
    var targetPkgNameInput by remember(existingTemplate?.id) {
        mutableStateOf(existingTemplate?.targetPackageName.orEmpty())
    }
    var selectedThemePreset by remember(existingTemplate?.id) {
        mutableStateOf(existingTemplate?.themePreset ?: CardThemePreset.CYBER_NEON)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("card_template_form_dialog"),
        icon = {
            Icon(
                imageVector = if (isEditMode) Icons.Default.Edit else Icons.Default.AddCircleOutline,
                contentDescription = null,
                tint = BrandCyanPrimary
            )
        },
        title = {
            Text(
                text = if (isEditMode) "تعديل بيانات القالب" else "إضافة قالب جديد",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (isEditMode) {
                        "تعديل الاسم والبيانات أو تحويل هذا القالب لباقة أخرى بشكل مستقل تماماً عن باقي القوالب."
                    } else {
                        "أنشئ قالباً مستقلاً واربِطه بأي باقة أو صمّمه بحرية."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("اسم القالب") },
                    placeholder = { Text("مثال: قالب فئة 200 ريال") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_template_form_name")
                )

                if (availablePackages.isNotEmpty()) {
                    Text(
                        text = "ربط / تحويل إلى باقة:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = selectedPkgId == null,
                            onClick = {
                                selectedPkgId = null
                                targetPkgNameInput = ""
                                profileInput = ""
                            },
                            label = { Text("مخصص (بدون ربط)", fontSize = 11.5.sp) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("chip_template_pkg_custom")
                        )
                        availablePackages.forEach { pkg ->
                            val isSelected = selectedPkgId == pkg.id
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    selectedPkgId = pkg.id
                                    targetPkgNameInput = pkg.name
                                    profileInput = pkg.profileName
                                    priceInput = "${pkg.retailPriceMinor / 100L} ر.ي"
                                    val q = pkg.quotaMb
                                    quotaInput = if (q > 0) "$q ميجا" else "سعة مفتوحة"
                                    val u = pkg.uptimeHours
                                    validityInput = if (u > 0) "$u ساعة" else "وقت مفتوح"
                                    val autoSuggestion = "قالب ${pkg.name}"
                                    if (!isEditMode && (nameInput.isBlank() || nameInput == lastAutoPkgName)) {
                                        nameInput = autoSuggestion
                                        lastAutoPkgName = autoSuggestion
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.LocalOffer,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                },
                                label = { Text(pkg.name, fontSize = 11.5.sp) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("chip_template_pkg_${pkg.id.take(8)}")
                            )
                        }
                    }
                }

                if (!isEditMode) {
                    Text(
                        text = "السمة التصميمية المبدئية:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CardThemePreset.entries.forEach { preset ->
                            FilterChip(
                                selected = selectedThemePreset == preset,
                                onClick = { selectedThemePreset = preset },
                                label = { Text(preset.displayNameAr, fontSize = 11.sp) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("chip_new_tpl_preset_${preset.name.lowercase()}")
                            )
                        }
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = priceInput,
                        onValueChange = { priceInput = it },
                        label = { Text("السعر") },
                        placeholder = { Text("200 ر.ي") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("input_template_form_price")
                    )
                    OutlinedTextField(
                        value = quotaInput,
                        onValueChange = { quotaInput = it },
                        label = { Text("الرصيد / السعة") },
                        placeholder = { Text("1 جيجا") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("input_template_form_quota")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = validityInput,
                        onValueChange = { validityInput = it },
                        label = { Text("الصلاحية") },
                        placeholder = { Text("7 أيام") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("input_template_form_validity")
                    )
                    OutlinedTextField(
                        value = profileInput,
                        onValueChange = { profileInput = it },
                        label = { Text("اسم البروفايل") },
                        placeholder = { Text("pkg_200") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("input_template_form_profile")
                    )
                }

                OutlinedTextField(
                    value = networkNameInput,
                    onValueChange = { networkNameInput = it },
                    label = { Text("اسم الشبكة") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_template_form_network")
                )

                OutlinedTextField(
                    value = supportPhoneInput,
                    onValueChange = { supportPhoneInput = it },
                    label = { Text("هاتف الدعم") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_template_form_phone")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val resolvedName = nameInput.trim().ifBlank {
                        targetPkgNameInput.trim().takeIf { it.isNotBlank() }?.let { "قالب $it" }
                            ?: existingTemplate?.name
                            ?: "قالب كروت جديد"
                    }
                    if (existingTemplate != null) {
                        onConfirmEdit(
                            existingTemplate.id,
                            resolvedName,
                            priceInput.trim(),
                            quotaInput.trim(),
                            validityInput.trim(),
                            networkNameInput.trim(),
                            supportPhoneInput.trim(),
                            profileInput.trim(),
                            targetPkgNameInput.trim()
                        )
                    } else {
                        onConfirmCreate(
                            resolvedName,
                            priceInput.trim(),
                            quotaInput.trim(),
                            validityInput.trim(),
                            networkNameInput.trim(),
                            supportPhoneInput.trim(),
                            profileInput.trim(),
                            targetPkgNameInput.trim(),
                            selectedThemePreset
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = BrandCyanPrimary),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_confirm_template_form")
            ) {
                Text(
                    text = if (isEditMode) "حفظ التعديلات" else "إنشاء القالب",
                    color = Color.Black,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_cancel_template_form")
            ) {
                Text("إلغاء")
            }
        }
    )
}
