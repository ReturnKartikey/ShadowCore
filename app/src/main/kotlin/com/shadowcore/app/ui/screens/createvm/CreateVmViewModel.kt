package com.shadowcore.app.ui.screens.createvm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shadowcore.app.domain.model.*
import com.shadowcore.app.domain.usecase.CreateVeUseCase
import com.shadowcore.app.engine.ImageManager
import com.shadowcore.app.vm.VmCapabilityChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class CreateVmUiState(
    val name: String = "",
    val selectedVersion: AndroidVersion = AndroidVersion.R_11,
    val selectedCategory: VeCategory = VeCategory.PERSONAL,
    val allocatedRamMb: Int = 2048,
    val allocatedStorageMb: Int = 8192,
    val isNetworkIsolated: Boolean = false,
    val hasRootAccess: Boolean = false,
    val capabilityTier: CapabilityTier = CapabilityTier.TIER_1_CONTAINER,
    val hostTotalRamMb: Int = 0,
    val hostAvailableStorageMb: Long = 0L,
    val readyImageVersions: Set<String> = emptySet(),
    val isCreating: Boolean = false,
    val errorMessage: String? = null,
    val isCreated: Boolean = false,
) {
    val exceedsRecommendedRam: Boolean
        get() = hostTotalRamMb > 0 && allocatedRamMb > (hostTotalRamMb * 0.65f)

    val exceedsFreeStorage: Boolean
        get() = hostAvailableStorageMb > 0L && allocatedStorageMb.toLong() > hostAvailableStorageMb
}

@HiltViewModel
class CreateVmViewModel @Inject constructor(
    private val createVeUseCase: CreateVeUseCase,
    private val capabilityChecker: VmCapabilityChecker,
    private val imageManager: ImageManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CreateVmUiState())
    val uiState: StateFlow<CreateVmUiState> = _uiState.asStateFlow()

    init {
        val report = capabilityChecker.capabilityReport
        _uiState.update {
            it.copy(
                capabilityTier = report.tier,
                hostTotalRamMb = report.totalRamMb,
                hostAvailableStorageMb = report.availableStorageMb,
                readyImageVersions = imageManager.getDownloadedImages().toSet(),
            )
        }
    }

    fun updateName(name: String) { _uiState.update { it.copy(name = name, errorMessage = null) } }
    fun selectVersion(v: AndroidVersion) { _uiState.update { it.copy(selectedVersion = v) } }
    fun selectCategory(c: VeCategory) { _uiState.update { it.copy(selectedCategory = c) } }
    fun updateRam(mb: Int) { _uiState.update { it.copy(allocatedRamMb = mb) } }
    fun updateStorage(mb: Int) { _uiState.update { it.copy(allocatedStorageMb = mb) } }
    fun toggleNetworkIsolation() { _uiState.update { it.copy(isNetworkIsolated = !it.isNetworkIsolated) } }
    fun toggleRootAccess() { _uiState.update { it.copy(hasRootAccess = !it.hasRootAccess) } }

    fun applyPreset(preset: String) {
        when (preset) {
            "light" -> _uiState.update {
                it.copy(allocatedRamMb = 1024, allocatedStorageMb = 4096, selectedCategory = VeCategory.PERSONAL, isNetworkIsolated = false, hasRootAccess = false)
            }
            "balanced" -> _uiState.update {
                it.copy(allocatedRamMb = 2048, allocatedStorageMb = 8192, selectedCategory = VeCategory.WORK, isNetworkIsolated = false, hasRootAccess = false)
            }
            "gaming" -> _uiState.update {
                it.copy(allocatedRamMb = 4096, allocatedStorageMb = 16384, selectedCategory = VeCategory.GAMING, isNetworkIsolated = false, hasRootAccess = false)
            }
            "privacy" -> _uiState.update {
                it.copy(allocatedRamMb = 2048, allocatedStorageMb = 8192, selectedCategory = VeCategory.PRIVACY, isNetworkIsolated = true, hasRootAccess = false)
            }
        }
    }

    fun createVe() {
        val state = _uiState.value
        if (state.name.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Please enter an environment name") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isCreating = true, errorMessage = null) }

            val profile = VeProfile(
                id = UUID.randomUUID().toString(),
                name = state.name.trim(),
                androidVersion = state.selectedVersion,
                category = state.selectedCategory,
                allocatedRamMb = state.allocatedRamMb,
                allocatedStorageMb = state.allocatedStorageMb,
                isNetworkIsolated = state.isNetworkIsolated,
                hasRootAccess = state.hasRootAccess,
                executionTier = state.capabilityTier,
            )

            when (val result = createVeUseCase(profile)) {
                is CreateVeUseCase.Result.Success ->
                    _uiState.update { it.copy(isCreating = false, isCreated = true) }
                is CreateVeUseCase.Result.Error ->
                    _uiState.update { it.copy(isCreating = false, errorMessage = result.message) }
            }
        }
    }
}
