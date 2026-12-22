package com.shadowcore.app.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shadowcore.app.data.ProfileSerializer
import com.shadowcore.app.domain.model.CapabilityTier
import com.shadowcore.app.domain.model.VeProfile
import com.shadowcore.app.domain.usecase.CreateVeUseCase
import com.shadowcore.app.domain.usecase.GetVeProfilesUseCase
import com.shadowcore.app.engine.BootEvent
import com.shadowcore.app.engine.ContainerManager
import com.shadowcore.app.engine.RuntimeCapabilityProbe
import com.shadowcore.app.engine.RuntimeReadinessReport
import com.shadowcore.app.vm.VmCapabilityChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUiState(
    val veProfiles: List<VeProfile> = emptyList(),
    val searchQuery: String = "",
    val isLoading: Boolean = true,
    val capabilityTier: CapabilityTier = CapabilityTier.TIER_0_UNSUPPORTED,
    val engineName: String = "",
    val isRealVirtualization: Boolean = false,
    val readiness: RuntimeReadinessReport? = null,
    val errorMessage: String? = null,
    val successMessage: String? = null,
) {
    val filteredProfiles: List<VeProfile>
        get() = if (searchQuery.isBlank()) veProfiles
        else veProfiles.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
                it.androidVersion.displayName.contains(searchQuery, ignoreCase = true) ||
                it.category.displayName.contains(searchQuery, ignoreCase = true)
        }
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val getVeProfiles: GetVeProfilesUseCase,
    private val createVeUseCase: CreateVeUseCase,
    private val containerManager: ContainerManager,
    private val capabilityChecker: VmCapabilityChecker,
    private val runtimeProbe: RuntimeCapabilityProbe,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        refreshReadiness()
        viewModelScope.launch {
            getVeProfiles().collect { profiles ->
                _uiState.update {
                    it.copy(veProfiles = profiles, isLoading = false)
                }
            }
        }
    }

    fun refreshReadiness() {
        _uiState.update {
            it.copy(
                capabilityTier = capabilityChecker.capabilityTier,
                engineName = containerManager.engineName,
                isRealVirtualization = containerManager.isRealVirtualization,
                readiness = runCatching { runtimeProbe.probe() }.getOrNull(),
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun startVe(veId: String) {
        viewModelScope.launch {
            try {
                containerManager.startContainer(veId).collect { event ->
                    when (event) {
                        is BootEvent.Ready -> {
                            _uiState.update { it.copy(successMessage = "Virtual environment started") }
                        }
                        is BootEvent.Error -> {
                            _uiState.update { it.copy(errorMessage = event.message) }
                        }
                        else -> Unit
                    }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "Failed to start") }
            }
        }
    }

    fun stopVe(veId: String) {
        viewModelScope.launch {
            try {
                containerManager.stopContainer(veId)
                _uiState.update { it.copy(successMessage = "Virtual environment stopped") }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "Failed to stop") }
            }
        }
    }

    fun importProfilesJson(jsonText: String) {
        viewModelScope.launch {
            ProfileSerializer.importProfiles(jsonText)
                .onSuccess { imported ->
                    var count = 0
                    imported.forEach { profile ->
                        if (createVeUseCase(profile) is CreateVeUseCase.Result.Success) {
                            count++
                        }
                    }
                    _uiState.update {
                        it.copy(successMessage = "Imported $count environment profile(s)")
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(errorMessage = "Import failed: ${err.message}")
                    }
                }
        }
    }

    fun clearError() { _uiState.update { it.copy(errorMessage = null) } }
    fun clearSuccess() { _uiState.update { it.copy(successMessage = null) } }
}
