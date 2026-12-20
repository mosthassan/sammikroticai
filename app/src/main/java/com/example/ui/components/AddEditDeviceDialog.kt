package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.network.DeviceStatus
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.ui.theme.CyberBorder
import com.example.ui.theme.CyberDarkCardElevated
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.MikroTikCyan
import com.example.ui.theme.MikroTikPrimary
import com.example.ui.theme.SemanticExpenseRed
import com.example.ui.theme.SemanticIncomeGreen
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextMutedDark
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.TextSecondaryDark
import com.example.ui.viewmodel.NetworkDeviceViewModel
import kotlinx.coroutines.delay
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditDeviceDialog(
    device: NetworkDevice? = null,
    isCloning: Boolean = false,
    isPreFilledNew: Boolean = false,
    existingDevices: List<NetworkDevice> = emptyList(),
    liveRouterOccupancy: Map<String, com.example.domain.network.LiveRouterIpOccupancy> = emptyMap(),
    availableSubnets: List<String> = emptyList(),
    viewModel: NetworkDeviceViewModel? = null,
    onSave: (NetworkDevice) -> Unit,
    onDismiss: () -> Unit
) {
    val isEditingExisting = device != null && !isCloning && !isPreFilledNew

    val initialName = remember(device, isCloning, isPreFilledNew) {
        when {
            device != null && isCloning -> "${device.name.trim()} - نسخة"
            device != null -> device.name
            else -> ""
        }
    }

    val initialIp = remember(device, isCloning) {
        if (isCloning) "" else device?.ipAddress.orEmpty()
    }

    val defaultSubnet = remember(device, availableSubnets) {
        device?.subnet?.takeIf { it.isNotBlank() }
            ?: availableSubnets.firstOrNull()
            ?: "10.10.1.0/24"
    }

    var name by remember { mutableStateOf(initialName) }
    var ip by remember { mutableStateOf(initialIp) }
    var model by remember { mutableStateOf(device?.model ?: "MikroTik RouterBOARD") }
    var deviceType by remember { mutableStateOf(device?.deviceType ?: DeviceType.ACCESS_POINT) }
    var vendor by remember { mutableStateOf(device?.vendor ?: DeviceVendorProtocol.MIKROTIK_ROUTEROS) }
    var userManuallyPickedVendor by remember { mutableStateOf(isEditingExisting) }
    var managementPortText by remember { mutableStateOf(device?.managementPort?.toString() ?: vendor.defaultPort.toString()) }
    var webManagementPortText by remember { mutableStateOf((device?.webManagementPort ?: 80).toString()) }
    val (initialUplinkPort, initialWirelessInterface) = remember(device) {
        if (device == null) {
            "" to ""
        } else {
            com.example.domain.wifi.WirelessInterfaceSanitizer.migrateLegacyInterfaceName(
                interfaceName = device.interfaceName,
                uplinkPort = device.uplinkPort,
                wirelessInterface = device.wirelessInterface
            )
        }
    }
    var uplinkPort by remember { mutableStateOf(initialUplinkPort) }
    var wirelessInterface by remember { mutableStateOf(initialWirelessInterface) }
    var subnet by remember { mutableStateOf(defaultSubnet) }
    var credentials by remember { mutableStateOf(device?.credentials ?: "admin") }
    var password by remember { mutableStateOf(device?.password.orEmpty()) }
    var isPasswordVisible by remember { mutableStateOf(false) }
    var showPasswordRevealConfirm by remember { mutableStateOf(false) }
    var towerLocation by remember { mutableStateOf(device?.towerLocation ?: "") }
    var macAddress by remember { mutableStateOf(if (isCloning) "" else device?.macAddress.orEmpty()) }
    val detectedOuiVendor = remember(macAddress) {
        com.example.data.network.OuiVendorLookup.lookupVendor(macAddress)
            .takeIf { it != com.example.data.network.OuiVendorLookup.UNKNOWN_VENDOR_AR }
    }
    val suggestedVendorProtocol = remember(macAddress, model) {
        com.example.data.network.OuiVendorLookup.suggestVendorProtocol(macAddress, model)
    }
    LaunchedEffect(suggestedVendorProtocol) {
        if (!userManuallyPickedVendor && suggestedVendorProtocol != null && suggestedVendorProtocol != vendor) {
            vendor = suggestedVendorProtocol
            managementPortText = suggestedVendorProtocol.defaultPort.toString()
        }
    }
    var frequency by remember { mutableStateOf(device?.frequency ?: "5500 MHz") }
    var notes by remember { mutableStateOf(device?.notes.orEmpty()) }
    var status by remember {
        mutableStateOf(
            if (isCloning || !isEditingExisting) DeviceStatus.UNCHECKED else (device?.status ?: DeviceStatus.UNCHECKED)
        )
    }
    var suggestErrorHint by remember { mutableStateOf<String?>(null) }

    // Real-Time Dual-Layer IP Conflict & Live Router Occupancy State
    var conflictingDevice by remember { mutableStateOf<NetworkDevice?>(null) }
    var liveOccupancyWarning by remember { mutableStateOf<com.example.domain.network.LiveRouterIpOccupancy?>(null) }
    var isCheckingIp by remember { mutableStateOf(false) }
    var isIpFormatValid by remember { mutableStateOf(false) }

    // Exclude current device ID only when truly editing an existing saved device
    val deviceIdToExclude = if (isEditingExisting) device?.id else null

    // Reactive 200ms debounced dual-layer IP conflict validation
    LaunchedEffect(ip, existingDevices, liveRouterOccupancy) {
        isCheckingIp = true
        suggestErrorHint = null
        delay(200)
        val cleanIp = ip.trim()
        val formatValid = com.example.domain.network.IpConflictGuard.isValidIpv4(cleanIp)
        isIpFormatValid = formatValid

        if (cleanIp.isBlank() || !formatValid) {
            conflictingDevice = null
            liveOccupancyWarning = null
        } else {
            val localConflict = if (viewModel != null) {
                viewModel.checkIpConflict(cleanIp, deviceIdToExclude)
            } else {
                existingDevices.firstOrNull { d ->
                    (deviceIdToExclude == null || d.id != deviceIdToExclude) &&
                        d.ipAddress.trim().equals(cleanIp, ignoreCase = true)
                }
            }
            conflictingDevice = localConflict
            liveOccupancyWarning = if (localConflict == null) {
                val occ = liveRouterOccupancy[cleanIp]
                val isSameAsPreFilledTarget = isPreFilledNew && cleanIp.equals(initialIp.trim(), ignoreCase = true)
                if (occ != null && !isSameAsPreFilledTarget) occ else null
            } else {
                null
            }
        }
        isCheckingIp = false
    }

    val hasConflict = conflictingDevice != null
    val isRouterSelfConflict = liveOccupancyWarning?.isRouterSelfIp == true
    val isWirelessInterfaceValid = wirelessInterface.isBlank() ||
        com.example.domain.wifi.WirelessInterfaceSanitizer.isValidWirelessInterfaceName(wirelessInterface)
    val isFormValid = name.isNotBlank() && ip.isNotBlank() && isIpFormatValid &&
        !hasConflict && !isRouterSelfConflict && isWirelessInterfaceValid

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 760.dp)
                .clip(RoundedCornerShape(22.dp))
                .border(BorderStroke(1.dp, CyberBorder), RoundedCornerShape(22.dp)),
            color = CyberDarkSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
            ) {
                // Header Bar (Pinned)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CyberDarkCardElevated)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isCloning -> Color(0xFF10B981).copy(alpha = 0.2f)
                                        device != null -> MikroTikPrimary.copy(alpha = 0.2f)
                                        else -> MikroTikCyan.copy(alpha = 0.2f)
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = when {
                                    isCloning -> Icons.Default.ContentCopy
                                    device != null -> Icons.Default.Edit
                                    else -> Icons.Default.Router
                                },
                                contentDescription = null,
                                tint = if (isCloning) Color(0xFF10B981) else MikroTikCyan,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = when {
                                    isCloning -> "تكرار وإضافة جهاز من نسخة"
                                    isPreFilledNew -> "توثيق جهاز مكتشف من الراوتر"
                                    isEditingExisting -> "تعديل مواصفات الجهاز"
                                    else -> "إضافة جهاز شبكة جديد"
                                },
                                color = TextPrimaryDark,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                text = when {
                                    isCloning -> "تم نسخ الإعدادات الفنية، يرجى تعيين آي بي فريد"
                                    isPreFilledNew -> "تحقق من الموقع والمنفذ ثم احفظ لتوثيق الـ IP"
                                    else -> "فحص مباشر للتعارضات مع السجل والراوتر الحي"
                                },
                                color = TextSecondaryDark,
                                fontSize = 11.sp
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("btn_close_device_dialog")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = TextSecondaryDark)
                    }
                }

                HorizontalDivider(color = CyberBorder)

                // Form Scrollable Body
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // 1. Device Name
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("اسم الجهاز أو الستيشن (مطلوب)") },
                        leadingIcon = { Icon(Icons.Default.Router, contentDescription = null, tint = MikroTikCyan) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_device_name"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark,
                            focusedContainerColor = CyberDarkCardElevated,
                            unfocusedContainerColor = CyberDarkCardElevated
                        ),
                        singleLine = true
                    )

                    // 2. IP Address with Dual-Layer Real-Time Conflict Detection + Next Free IP Suggester
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = ip,
                            onValueChange = { ip = it },
                            label = { Text("عنوان الآي بي (IP Address)") },
                            placeholder = { Text("مثال: 10.10.1.20", color = TextMutedDark, fontSize = 12.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                            isError = hasConflict || isRouterSelfConflict,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_device_ip"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = when {
                                    hasConflict || isRouterSelfConflict -> SemanticExpenseRed
                                    liveOccupancyWarning != null -> Color(0xFFF59E0B)
                                    isIpFormatValid -> SemanticIncomeGreen
                                    else -> MikroTikCyan
                                },
                                unfocusedBorderColor = when {
                                    hasConflict || isRouterSelfConflict -> SemanticExpenseRed
                                    liveOccupancyWarning != null -> Color(0xFFF59E0B)
                                    else -> CyberBorder
                                },
                                errorBorderColor = SemanticExpenseRed,
                                focusedTextColor = TextPrimaryDark,
                                unfocusedTextColor = TextPrimaryDark,
                                focusedContainerColor = CyberDarkCardElevated,
                                unfocusedContainerColor = CyberDarkCardElevated
                            ),
                            trailingIcon = {
                                when {
                                    hasConflict || isRouterSelfConflict -> Icon(Icons.Default.Warning, contentDescription = "تعارض", tint = SemanticExpenseRed)
                                    liveOccupancyWarning != null -> Icon(Icons.Default.Warning, contentDescription = "مشغول بالراوتر", tint = Color(0xFFF59E0B))
                                    isIpFormatValid && ip.isNotBlank() -> Icon(Icons.Default.CheckCircle, contentDescription = "صحيح", tint = SemanticIncomeGreen)
                                }
                            },
                            singleLine = true
                        )

                        // One-Tap Next Free IP Suggester Row
                        if (!isPreFilledNew) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = MikroTikCyan.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, MikroTikCyan.copy(alpha = 0.55f)),
                                    modifier = Modifier
                                        .clickable {
                                            val candidateCidr = subnet.trim().takeIf { it.contains("/") }
                                                ?: availableSubnets.firstOrNull()
                                                ?: "10.10.1.0/24"
                                            val suggested = com.example.domain.network.IpConflictGuard.suggestNextFreeIp(
                                                subnetCidr = candidateCidr,
                                                registeredDevices = existingDevices,
                                                liveOccupancy = liveRouterOccupancy
                                            )
                                            if (suggested != null) {
                                                ip = suggested
                                                suggestErrorHint = null
                                            } else {
                                                suggestErrorHint = "لا يوجد عنوان شاغر متاح ضمن الرنج ($candidateCidr)"
                                            }
                                        }
                                        .testTag("btn_suggest_next_free_ip")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(Icons.Default.Lan, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(14.dp))
                                        Text(
                                            text = "اقترح أول IP فارغ في الرنج",
                                            color = MikroTikCyan,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                if (liveRouterOccupancy.isNotEmpty()) {
                                    Text(
                                        text = "مقترن بـ ${liveRouterOccupancy.size} IP حي",
                                        color = TextMutedDark,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }

                        suggestErrorHint?.let { err ->
                            Text(text = err, color = SemanticExpenseRed, fontSize = 11.sp)
                        }

                        // Layer 1: Hard Registered IP Conflict Banner
                        AnimatedVisibility(visible = hasConflict, enter = fadeIn(), exit = fadeOut()) {
                            conflictingDevice?.let { conflict ->
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 2.dp)
                                        .testTag("banner_ip_conflict"),
                                    colors = CardDefaults.cardColors(containerColor = SemanticExpenseRed.copy(alpha = 0.15f)),
                                    border = BorderStroke(1.dp, SemanticExpenseRed),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Warning,
                                            contentDescription = null,
                                            tint = SemanticExpenseRed,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = "تعارض مؤكد: الـ IP مستخدم مسبقاً للجهاز (${conflict.name}) • الموقع: ${conflict.location} • المنفذ: ${conflict.interfaceName.ifBlank { "-" }}",
                                            color = SemanticExpenseRed,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }
                        }

                        // Layer 2: Live Router Occupancy Warning / Self-IP Block Banner
                        AnimatedVisibility(visible = !hasConflict && liveOccupancyWarning != null, enter = fadeIn(), exit = fadeOut()) {
                            liveOccupancyWarning?.let { occ ->
                                val bannerColor = if (occ.isRouterSelfIp) SemanticExpenseRed else Color(0xFFF59E0B)
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 2.dp)
                                        .testTag("banner_live_router_ip_occupied"),
                                    colors = CardDefaults.cardColors(containerColor = bannerColor.copy(alpha = 0.15f)),
                                    border = BorderStroke(1.dp, bannerColor),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Warning,
                                            contentDescription = null,
                                            tint = bannerColor,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = if (occ.isRouterSelfIp) {
                                                "ممنوع الاستخدام: ${occ.buildArabicDescription()}"
                                            } else {
                                                "تنبيه من الراوتر الحي: هذا الـ IP مستخدم حالياً على الشبكة (${occ.buildArabicDescription()}). تأكد أنه نفس الجهاز قبل الحفظ."
                                            },
                                            color = bannerColor,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }
                        }

                        // Success Indicator for Valid and Unique IP
                        AnimatedVisibility(
                            visible = !hasConflict && liveOccupancyWarning == null && isIpFormatValid && ip.isNotBlank(),
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                    .testTag("indicator_ip_valid"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = SemanticIncomeGreen, modifier = Modifier.size(14.dp))
                                Text(
                                    text = if (isPreFilledNew) {
                                        "عنوان الـ IP مكتشف وجاهز للتوثيق دون تكرار"
                                    } else {
                                        "عنوان الـ IP متاح وفريد (غير مسجل وغير مشغول بالراوتر)"
                                    },
                                    color = SemanticIncomeGreen,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    // 3. Model & Management Port
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = model,
                            onValueChange = { model = it },
                            label = { Text("موديل الجهاز (Model)") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.3f)
                                .testTag("input_device_model"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MikroTikCyan,
                                unfocusedBorderColor = CyberBorder,
                                focusedTextColor = TextPrimaryDark,
                                unfocusedTextColor = TextPrimaryDark,
                                focusedContainerColor = CyberDarkCardElevated,
                                unfocusedContainerColor = CyberDarkCardElevated
                            ),
                            singleLine = true
                        )

                        OutlinedTextField(
                            value = managementPortText,
                            onValueChange = { managementPortText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("المنفذ (Port)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(0.9f)
                                .testTag("input_device_port"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MikroTikCyan,
                                unfocusedBorderColor = CyberBorder,
                                focusedTextColor = TextPrimaryDark,
                                unfocusedTextColor = TextPrimaryDark,
                                focusedContainerColor = CyberDarkCardElevated,
                                unfocusedContainerColor = CyberDarkCardElevated
                            ),
                            singleLine = true
                        )
                    }

                    // 3.5. Vendor / Protocol Selector (auto-adjusts default port)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "نوع النظام / البروتوكول (Vendor / Protocol):",
                            color = TextSecondaryDark,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(DeviceVendorProtocol.entries) { protocol ->
                                val isSelected = protocol == vendor
                                Surface(
                                    color = if (isSelected) MikroTikCyan.copy(alpha = 0.22f) else CyberDarkCardElevated,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, if (isSelected) MikroTikCyan else CyberBorder),
                                    modifier = Modifier
                                        .clickable {
                                            userManuallyPickedVendor = true
                                            vendor = protocol
                                            managementPortText = protocol.defaultPort.toString()
                                        }
                                        .testTag("vendor_chip_${protocol.name.lowercase()}")
                                ) {
                                    Text(
                                        text = "${protocol.labelArabic} (${protocol.defaultPort})",
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSelected) MikroTikCyan else TextSecondaryDark,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }

                        if (suggestedVendorProtocol != null) {
                            val ouiLabel = detectedOuiVendor?.let { "الشركة المصنّعة: $it • " }.orEmpty()
                            Surface(
                                color = SemanticIncomeGreen.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, SemanticIncomeGreen.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        vendor = suggestedVendorProtocol
                                        managementPortText = suggestedVendorProtocol.defaultPort.toString()
                                        userManuallyPickedVendor = true
                                    }
                                    .testTag("badge_oui_vendor_suggestion")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${ouiLabel}اقتراح تلقائي عبر OUI: ${suggestedVendorProtocol.labelArabic}",
                                        color = SemanticIncomeGreen,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (vendor != suggestedVendorProtocol) {
                                        Text(
                                            text = "تطبيق",
                                            color = MikroTikCyan,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }

                        if (vendor == DeviceVendorProtocol.OPENWRT_KASDA ||
                            vendor == DeviceVendorProtocol.UBIQUITI_AIROS ||
                            vendor == DeviceVendorProtocol.GENERIC_WEB
                        ) {
                            OutlinedTextField(
                                value = webManagementPortText,
                                onValueChange = { webManagementPortText = it.filter { ch -> ch.isDigit() } },
                                label = { Text("منفذ واجهة الويب للفحص عن بُعد (HTTP Port - الافتراضي 80)") },
                                placeholder = { Text("80", color = TextMutedDark, fontSize = 12.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("input_device_web_port"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MikroTikCyan,
                                    unfocusedBorderColor = CyberBorder,
                                    focusedTextColor = TextPrimaryDark,
                                    unfocusedTextColor = TextPrimaryDark,
                                    focusedContainerColor = CyberDarkCardElevated,
                                    unfocusedContainerColor = CyberDarkCardElevated
                                ),
                                singleLine = true
                            )
                        }
                    }

                    // 4. Subnet & Credentials
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = subnet,
                            onValueChange = { subnet = it },
                            label = { Text("السبنت (Subnet)") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("input_device_subnet"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MikroTikCyan,
                                unfocusedBorderColor = CyberBorder,
                                focusedTextColor = TextPrimaryDark,
                                unfocusedTextColor = TextPrimaryDark,
                                focusedContainerColor = CyberDarkCardElevated,
                                unfocusedContainerColor = CyberDarkCardElevated
                            ),
                            singleLine = true
                        )

                        OutlinedTextField(
                            value = credentials,
                            onValueChange = { credentials = it },
                            label = { Text("المستخدم (Username)") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("input_device_credentials"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MikroTikCyan,
                                unfocusedBorderColor = CyberBorder,
                                focusedTextColor = TextPrimaryDark,
                                unfocusedTextColor = TextPrimaryDark,
                                focusedContainerColor = CyberDarkCardElevated,
                                unfocusedContainerColor = CyberDarkCardElevated
                            ),
                            singleLine = true
                        )
                    }

                    // 4.5. Encrypted Password Field (masked by default; verified before reveal)
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("كلمة المرور المشفرة (Password - SSH / API)") },
                        placeholder = { Text("تُحفظ مشفرة بـ AES-256 عبر Keystore", color = TextMutedDark, fontSize = 11.sp) },
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(18.dp)) },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    if (isPasswordVisible) {
                                        isPasswordVisible = false
                                    } else if (password.isNotBlank()) {
                                        showPasswordRevealConfirm = true
                                    } else {
                                        isPasswordVisible = true
                                    }
                                },
                                modifier = Modifier.testTag("btn_toggle_password_visibility")
                            ) {
                                Icon(
                                    imageVector = if (isPasswordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (isPasswordVisible) "إخفاء كلمة المرور" else "عرض كلمة المرور",
                                    tint = MikroTikCyan
                                )
                            }
                        },
                        visualTransformation = if (isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_device_password"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark,
                            focusedContainerColor = CyberDarkCardElevated,
                            unfocusedContainerColor = CyberDarkCardElevated
                        ),
                        singleLine = true
                    )

                    // 5. Device Type Selector
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("نوع الجهاز ودوره:", color = TextSecondaryDark, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(DeviceType.values()) { t ->
                                val isSelected = t == deviceType
                                Surface(
                                    color = if (isSelected) MikroTikCyan.copy(alpha = 0.2f) else CyberDarkCardElevated,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, if (isSelected) MikroTikCyan else CyberBorder),
                                    modifier = Modifier.clickable { deviceType = t }
                                ) {
                                    Text(
                                        text = t.labelArabic,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSelected) MikroTikCyan else TextSecondaryDark,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    // 6. Location / Tower & Frequency
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = towerLocation,
                            onValueChange = { towerLocation = it },
                            label = { Text("موقع البرج / المحطة") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("input_device_location"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MikroTikCyan,
                                unfocusedBorderColor = CyberBorder,
                                focusedTextColor = TextPrimaryDark,
                                unfocusedTextColor = TextPrimaryDark,
                                focusedContainerColor = CyberDarkCardElevated,
                                unfocusedContainerColor = CyberDarkCardElevated
                            ),
                            singleLine = true
                        )

                        OutlinedTextField(
                            value = frequency,
                            onValueChange = { frequency = it },
                            label = { Text("التردد والقناة") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("input_device_frequency"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MikroTikCyan,
                                unfocusedBorderColor = CyberBorder,
                                focusedTextColor = TextPrimaryDark,
                                unfocusedTextColor = TextPrimaryDark,
                                focusedContainerColor = CyberDarkCardElevated,
                                unfocusedContainerColor = CyberDarkCardElevated
                            ),
                            singleLine = true
                        )
                    }

                    // 6.5. Physical Router Uplink Port (display only) & Optional Wireless Interface (validated)
                    OutlinedTextField(
                        value = uplinkPort,
                        onValueChange = { uplinkPort = it },
                        label = { Text("منفذ الراوتر (للعرض فقط)") },
                        placeholder = { Text("مثال: ether9 أو sfp1 أو vlan10", color = TextMutedDark, fontSize = 11.sp) },
                        leadingIcon = { Icon(Icons.Default.Lan, contentDescription = null, tint = MikroTikCyan, modifier = Modifier.size(18.dp)) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_device_uplink_port"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark,
                            focusedContainerColor = CyberDarkCardElevated,
                            unfocusedContainerColor = CyberDarkCardElevated
                        ),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = wirelessInterface,
                        onValueChange = { wirelessInterface = it },
                        label = { Text("الواجهة اللاسلكية داخل الجهاز (اختياري)") },
                        placeholder = { Text("مثال: ath0 أو wlan1 أو wifi1 أو radio0 (اتركه فارغاً للاكتشاف التلقائي)", color = TextMutedDark, fontSize = 11.sp) },
                        leadingIcon = { Icon(Icons.Default.SettingsInputAntenna, contentDescription = null, tint = if (isWirelessInterfaceValid) MikroTikCyan else SemanticExpenseRed, modifier = Modifier.size(18.dp)) },
                        isError = !isWirelessInterfaceValid,
                        supportingText = if (!isWirelessInterfaceValid) {
                            {
                                Text(
                                    text = "اسم الواجهة اللاسلكية غير صالح (يُمنع الفواصل أو المسافات أو منافذ السلك مثل ether/bridge).",
                                    color = SemanticExpenseRed,
                                    fontSize = 10.sp
                                )
                            }
                        } else null,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_device_wireless_interface"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = if (isWirelessInterfaceValid) MikroTikCyan else SemanticExpenseRed,
                            unfocusedBorderColor = if (isWirelessInterfaceValid) CyberBorder else SemanticExpenseRed,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark,
                            focusedContainerColor = CyberDarkCardElevated,
                            unfocusedContainerColor = CyberDarkCardElevated
                        ),
                        singleLine = true
                    )

                    // 7. MAC Address & Configuration Notes
                    OutlinedTextField(
                        value = macAddress,
                        onValueChange = { macAddress = it },
                        label = { Text("عنوان الماك (MAC Address - اختياري)") },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_device_mac"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark,
                            focusedContainerColor = CyberDarkCardElevated,
                            unfocusedContainerColor = CyberDarkCardElevated
                        ),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("ملاحظات التثبيت والإعداد") },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_device_notes"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MikroTikCyan,
                            unfocusedBorderColor = CyberBorder,
                            focusedTextColor = TextPrimaryDark,
                            unfocusedTextColor = TextPrimaryDark,
                            focusedContainerColor = CyberDarkCardElevated,
                            unfocusedContainerColor = CyberDarkCardElevated
                        )
                    )
                }

                HorizontalDivider(color = CyberBorder)

                // Action Submit Button
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CyberDarkCardElevated)
                        .padding(16.dp)
                ) {
                    Button(
                        onClick = {
                            if (isFormValid) {
                                val existingDevice = if (isEditingExisting) device else null
                                val targetId = existingDevice?.id ?: UUID.randomUUID().toString()
                                val isNewOrIpChanged = existingDevice == null || !existingDevice.ipAddress.trim().equals(ip.trim(), ignoreCase = true)
                                val cleanUplink = com.example.domain.wifi.WirelessInterfaceSanitizer
                                    .extractDisplayUplinkPort(uplinkPort)
                                val cleanWireless = com.example.domain.wifi.WirelessInterfaceSanitizer
                                    .pick(wirelessInterface)
                                    .orEmpty()
                                val draftDevice = NetworkDevice(
                                    id = targetId,
                                    name = name.trim(),
                                    ipAddress = ip.trim(),
                                    deviceType = deviceType,
                                    vendor = vendor,
                                    model = model.trim(),
                                    managementPort = managementPortText.toIntOrNull() ?: vendor.defaultPort,
                                    subnet = subnet.trim(),
                                    credentials = credentials.trim(),
                                    password = password,
                                    macAddress = macAddress.trim(),
                                    towerLocation = towerLocation.trim(),
                                    interfaceName = cleanUplink.ifBlank { cleanWireless },
                                    uplinkPort = cleanUplink,
                                    wirelessInterface = cleanWireless,
                                    frequency = frequency.trim(),
                                    channelWidth = device?.channelWidth ?: "20/40 MHz",
                                    webManagementPort = webManagementPortText.toIntOrNull()?.takeIf { it in 1..65535 } ?: (device?.webManagementPort ?: 80),
                                    status = if (isNewOrIpChanged) DeviceStatus.UNCHECKED else status,
                                    pingLatencyMs = if (isNewOrIpChanged) null else device?.pingLatencyMs,
                                    lastCheckedTime = if (isNewOrIpChanged) "لم يُفحص بعد" else (device?.lastCheckedTime ?: "لم يُفحص بعد"),
                                    source = device?.source ?: "يدوي",
                                    notes = notes.trim(),
                                    updatedAtEpochMs = System.currentTimeMillis(),
                                    userEditedFields = device?.userEditedFields.orEmpty()
                                )
                                val savedDevice = draftDevice.copy(
                                    userEditedFields = com.example.domain.network.DeviceIdentityResolver.computeUserEditedFields(
                                        previous = if (isEditingExisting) device else null,
                                        edited = draftDevice
                                    )
                                )
                                onSave(savedDevice)
                            }
                        },
                        enabled = isFormValid,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isCloning) Color(0xFF10B981) else MikroTikPrimary,
                            disabledContainerColor = CyberDarkSurface
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("btn_save_device")
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                hasConflict -> "يوجد تعارض في الـ IP - لا يمكن الحفظ"
                                isRouterSelfConflict -> "عنوان IP خاص بالراوتر - لا يمكن الحفظ"
                                isCloning -> "تثبيت الجهاز المكرر"
                                isPreFilledNew -> "توثيق وحفظ الجهاز"
                                isEditingExisting -> "حفظ التعديلات"
                                else -> "حفظ وتثبيت الجهاز"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }

    if (showPasswordRevealConfirm) {
        AlertDialog(
            onDismissRequest = { showPasswordRevealConfirm = false },
            containerColor = CyberDarkSurface,
            title = {
                Text(
                    text = "تأكيد عرض كلمة المرور",
                    color = TextPrimaryDark,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            },
            text = {
                Text(
                    text = "كلمة المرور محفوظة بشكل مشفر. هل تريد عرضها كنص صريح مؤقتاً للتحقق منها؟",
                    color = TextSecondaryDark,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        isPasswordVisible = true
                        showPasswordRevealConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MikroTikCyan)
                ) {
                    Text("تأكيد العرض", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasswordRevealConfirm = false }) {
                    Text("إلغاء", color = TextSecondaryDark)
                }
            }
        )
    }
}
