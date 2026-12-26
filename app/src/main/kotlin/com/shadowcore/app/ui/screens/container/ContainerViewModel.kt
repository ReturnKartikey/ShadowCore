package com.shadowcore.app.ui.screens.container

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shadowcore.app.domain.repository.VeRepository
import com.shadowcore.app.engine.BootEvent
import com.shadowcore.app.engine.ContainerManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject

data class ContainerUiState(
    val veId: String = "",
    val veName: String = "Virtual Environment",
    val androidVersion: String = "Android",
    val engineName: String = "",
    val isRealVirtualization: Boolean = false,
    val isBooting: Boolean = false,
    val isRunning: Boolean = false,
    val bootPhase: String = "",
    val bootProgress: Float = 0f,
    val installedApps: List<VirtualApp> = emptyList(),
    val appSearchQuery: String = "",
    val bootLogs: List<String> = emptyList(),
    val showConsole: Boolean = false,
    val isInstalling: Boolean = false,
    val installingAppName: String? = null,
    val selectedAppForDetail: VirtualApp? = null,
    val errorMessage: String? = null,
    val successMessage: String? = null,
) {
    val filteredApps: List<VirtualApp>
        get() = if (appSearchQuery.isBlank()) installedApps
        else installedApps.filter {
            it.appName.contains(appSearchQuery, ignoreCase = true) ||
                it.packageName.contains(appSearchQuery, ignoreCase = true)
        }
}

@HiltViewModel
class ContainerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val containerManager: ContainerManager,
    private val veRepository: VeRepository,
) : ViewModel() {

    companion object {
        private const val TAG = "ContainerViewModel"
    }

    private val veId: String = savedStateHandle["veId"] ?: ""

    private val _state = MutableStateFlow(
        ContainerUiState(
            veId = veId,
            engineName = containerManager.engineName,
            isRealVirtualization = containerManager.isRealVirtualization,
        )
    )
    val state: StateFlow<ContainerUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val profile = veRepository.getVeProfileById(veId).first()
            if (profile != null) {
                _state.update {
                    it.copy(
                        veName = profile.name,
                        androidVersion = profile.androidVersion.displayName,
                    )
                }
            }
        }

        viewModelScope.launch {
            containerManager.bootLogs.collect { logMap ->
                _state.update { it.copy(bootLogs = logMap[veId].orEmpty()) }
            }
        }

        viewModelScope.launch {
            kotlinx.coroutines.delay(200)
            startContainer()
        }
    }

    fun startContainer() {
        if (_state.value.isBooting || _state.value.isRunning) return

        viewModelScope.launch {
            val isReal = containerManager.isRealVirtualization
            _state.update {
                it.copy(
                    engineName = containerManager.engineName,
                    isRealVirtualization = isReal,
                    showConsole = if (isReal) true else it.showConsole,
                    isBooting = true,
                    bootProgress = 0f,
                    errorMessage = null,
                )
            }

            containerManager.startContainer(veId)
                .collect { event ->
                    when (event) {
                        is BootEvent.Initializing -> {
                            _state.update {
                                it.copy(bootPhase = "Initializing runtime & VM config…", bootProgress = 0.2f)
                            }
                        }
                        is BootEvent.LoadingFramework -> {
                            _state.update {
                                it.copy(bootPhase = "Preparing guest environment…", bootProgress = 0.55f)
                            }
                        }
                        is BootEvent.StartingServices -> {
                            _state.update {
                                it.copy(bootPhase = "Starting virtual services…", bootProgress = 0.85f)
                            }
                        }
                        is BootEvent.Ready -> {
                            _state.update {
                                it.copy(
                                    isBooting = false,
                                    isRunning = true,
                                    bootPhase = "",
                                    bootProgress = 1f,
                                )
                            }
                            refreshInstalledApps()
                        }
                        is BootEvent.Error -> {
                            Log.e(TAG, "Boot error: ${event.message}", event.cause)
                            _state.update {
                                it.copy(
                                    isBooting = false,
                                    isRunning = false,
                                    bootPhase = "",
                                    errorMessage = event.message,
                                )
                            }
                        }
                    }
                }
        }
    }

    fun stopContainer() {
        viewModelScope.launch {
            runCatching { containerManager.stopContainer(veId) }
                .onFailure { Log.e(TAG, "Stop failed", it) }
            _state.update {
                it.copy(
                    isRunning = false,
                    isBooting = false,
                    installedApps = emptyList(),
                    successMessage = "Container stopped",
                )
            }
        }
    }

    fun toggleConsole() {
        _state.update { it.copy(showConsole = !it.showConsole) }
    }

    fun clearLogs() {
        containerManager.clearBootLogs(veId)
    }

    fun sendConsoleCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            containerManager.sendConsoleInput(veId, trimmed)
                .onFailure { err ->
                    _state.update { it.copy(errorMessage = err.message ?: "Unable to send input") }
                }
        }
    }

    fun updateAppSearchQuery(query: String) {
        _state.update { it.copy(appSearchQuery = query) }
    }

    fun installApkFromUri(uri: Uri, context: Context) {
        viewModelScope.launch {
            _state.update { it.copy(isInstalling = true, installingAppName = "Reading APK…") }

            val tempFile = withContext(Dispatchers.IO) {
                try {
                    val file = File(context.cacheDir, "install_${System.currentTimeMillis()}.apk")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(file).use { output -> input.copyTo(output) }
                    }
                    file
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to copy APK stream", e)
                    null
                }
            }

            if (tempFile == null || !tempFile.exists() || tempFile.length() == 0L) {
                tempFile?.delete()
                _state.update {
                    it.copy(isInstalling = false, installingAppName = null, errorMessage = "Could not read selected file")
                }
                return@launch
            }

            val pm = context.packageManager
            val packageInfo = withContext(Dispatchers.IO) {
                pm.getPackageArchiveInfo(tempFile.absolutePath, 0)
            }
            if (packageInfo == null) {
                tempFile.delete()
                _state.update {
                    it.copy(isInstalling = false, installingAppName = null, errorMessage = "Selected file is not a valid Android APK")
                }
                return@launch
            }

            val appLabel = runCatching {
                packageInfo.applicationInfo?.let { appInfo ->
                    appInfo.sourceDir = tempFile.absolutePath
                    appInfo.publicSourceDir = tempFile.absolutePath
                    appInfo.loadLabel(pm).toString()
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: packageInfo.packageName

            _state.update { it.copy(installingAppName = "Installing $appLabel…") }

            val installResult = withContext(Dispatchers.IO) {
                containerManager.installApp(veId, tempFile.absolutePath)
            }

            tempFile.delete()

            installResult
                .onSuccess {
                    _state.update {
                        it.copy(
                            isInstalling = false,
                            installingAppName = null,
                            successMessage = if (it.isRealVirtualization) "Installed $appLabel"
                            else "Added $appLabel (demo metadata & icon persisted)",
                        )
                    }
                    refreshInstalledApps()
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isInstalling = false,
                            installingAppName = null,
                            errorMessage = "Failed to install $appLabel: ${error.message ?: "Unknown error"}",
                        )
                    }
                }
        }
    }

    fun uninstallApp(packageName: String) {
        viewModelScope.launch {
            containerManager.uninstallApp(veId, packageName)
                .onSuccess {
                    _state.update {
                        it.copy(selectedAppForDetail = null, successMessage = "Uninstalled $packageName")
                    }
                    refreshInstalledApps()
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(errorMessage = "Failed to uninstall $packageName: ${error.message}")
                    }
                }
        }
    }

    fun selectApp(app: VirtualApp?) {
        _state.update { it.copy(selectedAppForDetail = app) }
    }

    fun launchApp(packageName: String) {
        viewModelScope.launch {
            containerManager.launchApp(veId, packageName)
                .onSuccess { _state.update { it.copy(successMessage = "Launched $packageName") } }
                .onFailure { error ->
                    _state.update { it.copy(errorMessage = error.message ?: "Failed to launch $packageName") }
                }
        }
    }

    fun clearError() { _state.update { it.copy(errorMessage = null) } }
    fun clearSuccess() { _state.update { it.copy(successMessage = null) } }

    fun onVirtualBack() {
        if (_state.value.showConsole) {
            _state.update { it.copy(showConsole = false) }
        } else if (_state.value.selectedAppForDetail != null) {
            _state.update { it.copy(selectedAppForDetail = null) }
        }
    }

    fun onVirtualHome() {
        _state.update { it.copy(selectedAppForDetail = null, showConsole = false) }
    }

    fun onVirtualRecents() {
        _state.update {
            it.copy(errorMessage = "Virtual recents requires an active native guest SurfaceFlinger/ActivityManager.")
        }
    }

    private fun refreshInstalledApps() {
        viewModelScope.launch {
            runCatching { containerManager.listInstalledApps(veId) }
                .onSuccess { apps ->
                    _state.update {
                        it.copy(
                            installedApps = apps.map { app ->
                                VirtualApp(
                                    packageName = app.packageName,
                                    appName = app.appName,
                                    versionName = app.versionName,
                                    isSystemApp = app.packageName.startsWith("com.android."),
                                    icon = app.icon,
                                )
                            }
                        )
                    }
                }
                .onFailure { e ->
                    Log.e(TAG, "Failed to load installed apps", e)
                    _state.update { it.copy(errorMessage = "Failed to load installed apps") }
                }
        }
    }
}
