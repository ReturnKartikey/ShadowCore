package com.shadowcore.app.ui.screens.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shadowcore.app.BuildConfig
import com.shadowcore.app.data.preferences.AppPreferences
import com.shadowcore.app.engine.AvfVmConfigBuilder
import com.shadowcore.app.engine.ContainerManager
import com.shadowcore.app.engine.RuntimeCapabilityProbe
import com.shadowcore.app.engine.RuntimeReadinessReport
import com.shadowcore.app.vm.CapabilityReport
import com.shadowcore.app.vm.VmCapabilityChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class SettingsUiState(
    val themeMode: Int = 0,
    val capabilityReport: CapabilityReport? = null,
    val readinessReport: RuntimeReadinessReport? = null,
    val adbGrantCommand: String = "",
    val appVersion: String = BuildConfig.VERSION_NAME,
    val engineName: String = "Sandbox Demo Mode",
    val isRealVirtualization: Boolean = false,
    val cacheSizeMb: String = "0.00 MB",
    val snackbarMessage: String? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val capabilityChecker: VmCapabilityChecker,
    private val appPreferences: AppPreferences,
    private val containerManager: ContainerManager,
    private val runtimeProbe: RuntimeCapabilityProbe,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            capabilityReport = capabilityChecker.capabilityReport,
            readinessReport = runCatching { runtimeProbe.probe() }.getOrNull(),
            adbGrantCommand = AvfVmConfigBuilder.buildAdbGrantCommand(context.packageName),
            isRealVirtualization = containerManager.isRealVirtualization,
            engineName = containerManager.engineName,
        )
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            appPreferences.themeMode.collect { mode ->
                _uiState.update { it.copy(themeMode = mode) }
            }
        }
        calculateCacheSize()
    }

    fun refreshDiagnostics() {
        _uiState.update {
            it.copy(
                capabilityReport = capabilityChecker.capabilityReport,
                readinessReport = runCatching { runtimeProbe.probe() }.getOrNull(),
            )
        }
        calculateCacheSize()
    }

    fun setThemeMode(mode: Int) {
        viewModelScope.launch {
            appPreferences.setThemeMode(mode)
        }
    }

    fun calculateCacheSize() {
        viewModelScope.launch {
            val sizeBytes = withContext(Dispatchers.IO) { getDirSize(context.cacheDir) }
            val sizeMb = String.format("%.2f MB", sizeBytes / (1024f * 1024f))
            _uiState.update { it.copy(cacheSizeMb = sizeMb) }
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    context.cacheDir.deleteRecursively()
                    context.cacheDir.mkdirs()
                }
            }
            calculateCacheSize()
            _uiState.update { it.copy(snackbarMessage = "Cache cleared successfully") }
        }
    }

    fun notifyCopied(label: String) {
        _uiState.update { it.copy(snackbarMessage = "Copied $label") }
    }

    fun clearSnackbarMessage() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun getDirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var bytes = 0L
        dir.listFiles()?.forEach { file ->
            bytes += if (file.isDirectory) getDirSize(file) else file.length()
        }
        return bytes
    }
}
