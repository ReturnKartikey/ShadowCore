package com.shadowcore.app.ui.screens.activation

import android.content.Context
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shadowcore.app.engine.ActivationState
import com.shadowcore.app.engine.ShizukuManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ActivationUiState(
    val devOptionsEnabled: Boolean = false,
    val wirelessDebuggingEnabled: Boolean = false,
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuPermissionGranted: Boolean = false,
    val activationState: ActivationState = ActivationState.NotStarted,
)

@HiltViewModel
class ActivationViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val shizukuManager: ShizukuManager,
) : ViewModel() {

    private val _state = MutableStateFlow(ActivationUiState())
    val state: StateFlow<ActivationUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            shizukuManager.activationState.collect { activation ->
                _state.update { it.copy(activationState = activation) }
            }
        }
        viewModelScope.launch {
            shizukuManager.isShizukuAvailable.collect { available ->
                _state.update { it.copy(shizukuRunning = available) }
            }
        }
        viewModelScope.launch {
            shizukuManager.isShizukuGranted.collect { granted ->
                _state.update { it.copy(shizukuPermissionGranted = granted) }
            }
        }
        refreshAll()
    }

    fun refreshAll() {
        val devEnabled = runCatching {
            Settings.Global.getInt(
                context.contentResolver,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                0
            ) == 1
        }.getOrDefault(false)

        val wirelessEnabled = shizukuManager.isWirelessDebuggingEnabled(context)
        val installed = shizukuManager.isShizukuAppInstalled()

        _state.update {
            it.copy(
                devOptionsEnabled = devEnabled,
                wirelessDebuggingEnabled = wirelessEnabled,
                shizukuInstalled = installed,
            )
        }
        shizukuManager.checkShizukuStatus()
    }

    fun checkDeveloperOptions() = refreshAll()
    fun checkWirelessDebugging() = refreshAll()
    fun checkShizukuInstalled() = refreshAll()
    fun checkShizukuRunning() = refreshAll()

    fun requestShizukuPermission() {
        shizukuManager.requestPermission()
    }
}
