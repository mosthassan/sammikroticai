package com.example.ui.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.network.MikrotikApiClient
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterProfilesRepository
import com.example.domain.network.RouterBackupCategory
import com.example.domain.network.RouterBackupFile
import com.example.domain.network.RouterBackupInventory
import com.example.domain.network.RouterBackupParser
import com.example.domain.network.RouterStorageLocation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RouterBackupUiState(
    val activeRouterLabel: String = "",
    val hasActiveRouter: Boolean = false,
    val isLoading: Boolean = false,
    val isActionBusy: Boolean = false,
    val busyMessage: String? = null,
    val inventory: RouterBackupInventory? = null,
    val errorMessage: String? = null,
    val statusMessage: String? = null
) {
    val backups: List<RouterBackupFile> get() = inventory?.backups.orEmpty()
    val storageLocations: List<RouterStorageLocation>
        get() = inventory?.storageLocations?.takeIf { it.isNotEmpty() }
            ?: listOf(
                RouterStorageLocation(
                    id = "internal",
                    pathPrefix = "",
                    labelAr = "الذاكرة الداخلية للراوتر"
                )
            )
}

class RouterBackupManagerViewModel(application: Application) : AndroidViewModel(application) {

    private val routerProfilesRepository = RouterProfilesRepository.getInstance(application)

    private val _uiState = MutableStateFlow(RouterBackupUiState())
    val uiState: StateFlow<RouterBackupUiState> = _uiState.asStateFlow()

    init {
        refreshInventory()
    }

    private fun resolveActiveProfile(): RouterConnectionProfile? {
        return routerProfilesRepository.resolveActiveProfile()
            ?: routerProfilesRepository.profiles.value.firstOrNull()
    }

    private fun buildClient(profile: RouterConnectionProfile): MikrotikApiClient {
        return MikrotikApiClient(
            host = profile.host.trim(),
            apiPort = profile.apiPort.takeIf { it > 0 } ?: 8728,
            httpPort = profile.webPort.takeIf { it > 0 } ?: 80,
            username = profile.username.ifBlank { "admin" },
            password = profile.password
        )
    }

    fun clearBannerMessages() {
        _uiState.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    fun refreshInventory() {
        val profile = resolveActiveProfile()
        if (profile == null || profile.host.isBlank()) {
            _uiState.update {
                it.copy(
                    hasActiveRouter = false,
                    activeRouterLabel = "",
                    isLoading = false,
                    errorMessage = "لا يوجد راوتر مربوط حالياً. يرجى تسجيل الدخول إلى الراوتر أولاً."
                )
            }
            return
        }

        val label = profile.name.takeIf { it.isNotBlank() && it != profile.host }
            ?.let { "$it (${profile.host})" }
            ?: profile.host

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    hasActiveRouter = true,
                    activeRouterLabel = label,
                    isLoading = true,
                    errorMessage = null
                )
            }
            val result = buildClient(profile).fetchRouterBackupsAndStorage()
            result.fold(
                onSuccess = { inv ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            inventory = inv,
                            errorMessage = null
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = err.message ?: "تعذر قراءة ملفات النسخ الاحتياطي من الراوتر."
                        )
                    }
                }
            )
        }
    }

    fun createBackup(
        category: RouterBackupCategory,
        rawName: String,
        storagePrefix: String,
        password: String? = null,
        dontEncrypt: Boolean = true,
        showSensitiveRsc: Boolean = false
    ) {
        val profile = resolveActiveProfile()
        if (profile == null || profile.host.isBlank()) {
            _uiState.update { it.copy(errorMessage = "لا يوجد راوتر متصل لتنفيذ النسخ الاحتياطي.") }
            return
        }

        val cleanName = RouterBackupParser.sanitizeBackupName(
            raw = rawName,
            fallbackPrefix = RouterBackupParser.buildDefaultBackupName(null, category)
        )
        val fullTargetNoExt = RouterBackupParser.buildFullTargetPath(storagePrefix, cleanName)
        val busyText = when (category) {
            RouterBackupCategory.SYSTEM_BACKUP -> "جاري إنشاء نسخة النظام (.backup)..."
            RouterBackupCategory.USER_MANAGER -> "جاري حفظ قاعدة بيانات User Manager..."
            RouterBackupCategory.RSC_SCRIPT -> "جاري تصدير ملف الإعدادات (.rsc)..."
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isActionBusy = true,
                    busyMessage = busyText,
                    errorMessage = null,
                    statusMessage = null
                )
            }
            val client = buildClient(profile)
            val result = when (category) {
                RouterBackupCategory.SYSTEM_BACKUP ->
                    client.createRouterSystemBackup(
                        targetPathNoExt = fullTargetNoExt,
                        password = password,
                        dontEncrypt = dontEncrypt
                    )
                RouterBackupCategory.USER_MANAGER ->
                    client.createUserManagerBackup(targetPathNoExt = fullTargetNoExt)
                RouterBackupCategory.RSC_SCRIPT ->
                    client.exportRouterRscToFile(
                        targetPathNoExt = fullTargetNoExt,
                        showSensitive = showSensitiveRsc
                    )
            }

            result.fold(
                onSuccess = { createdFile ->
                    _uiState.update {
                        it.copy(
                            isActionBusy = false,
                            busyMessage = null,
                            statusMessage = "تم إنشاء النسخة بنجاح: $createdFile"
                        )
                    }
                    refreshInventory()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isActionBusy = false,
                            busyMessage = null,
                            errorMessage = err.message ?: "فشل إنشاء النسخة الاحتياطية على الراوتر."
                        )
                    }
                }
            )
        }
    }

    fun restoreBackup(file: RouterBackupFile, password: String? = null) {
        val profile = resolveActiveProfile()
        if (profile == null || profile.host.isBlank()) {
            _uiState.update { it.copy(errorMessage = "لا يوجد راوتر متصل لتنفيذ الاستعادة.") }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isActionBusy = true,
                    busyMessage = "جاري تنفيذ الاستعادة على الراوتر...",
                    errorMessage = null,
                    statusMessage = null
                )
            }
            val result = buildClient(profile).restoreRouterBackup(file = file, password = password)
            result.fold(
                onSuccess = { msg ->
                    _uiState.update {
                        it.copy(
                            isActionBusy = false,
                            busyMessage = null,
                            statusMessage = msg
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isActionBusy = false,
                            busyMessage = null,
                            errorMessage = err.message ?: "تعذرت استعادة النسخة من الراوتر."
                        )
                    }
                }
            )
        }
    }

    fun deleteBackup(file: RouterBackupFile) {
        val profile = resolveActiveProfile()
        if (profile == null || profile.host.isBlank()) {
            _uiState.update { it.copy(errorMessage = "لا يوجد راوتر متصل لحذف النسخة.") }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isActionBusy = true,
                    busyMessage = "جاري حذف النسخة (${file.displayName})...",
                    errorMessage = null,
                    statusMessage = null
                )
            }
            val result = buildClient(profile).deleteRouterFile(fileId = file.id, fullName = file.fullName)
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            isActionBusy = false,
                            busyMessage = null,
                            statusMessage = "تم حذف النسخة ${file.displayName} من الراوتر."
                        )
                    }
                    refreshInventory()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isActionBusy = false,
                            busyMessage = null,
                            errorMessage = err.message ?: "تعذر حذف الملف من الراوتر."
                        )
                    }
                }
            )
        }
    }
}
