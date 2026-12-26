package com.shadowcore.app.ui.screens.vmdetail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.shadowcore.app.data.ProfileSerializer
import com.shadowcore.app.domain.model.VeCategory
import com.shadowcore.app.domain.model.VeProfile
import com.shadowcore.app.domain.repository.VeRepository
import com.shadowcore.app.domain.usecase.UpdateVeUseCase
import com.shadowcore.app.engine.BootEvent
import com.shadowcore.app.engine.ContainerManager
import com.shadowcore.app.engine.ImageManager
import com.shadowcore.app.engine.RuntimeCapabilityProbe
import com.shadowcore.app.engine.RuntimeReadinessReport
import com.shadowcore.app.engine.ShizukuManager
import com.shadowcore.app.engine.avf.AvfPreflightChecker
import com.shadowcore.app.engine.avf.AvfPreflightReport
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class VmDetailUiState(
    val profile: VeProfile? = null,
    val isLoading: Boolean = true,
    val message: String? = null,
    val isDeleted: Boolean = false,
    val isStarting: Boolean = false,
    val isRepairing: Boolean = false,
    val isSnapshotting: Boolean = false,
    val installedAppCount: Int = 0,
    val diskUsageMb: Int = 0,
    val isImageReady: Boolean = false,
    val readiness: RuntimeReadinessReport? = null,
    val preflightReport: AvfPreflightReport? = null,
    val showEditDialog: Boolean = false,
    val vmConfigPreview: String? = null,
    val clonedVeId: String? = null,
)

@HiltViewModel
class VmDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val veRepository: VeRepository,
    private val updateVeUseCase: UpdateVeUseCase,
    private val containerManager: ContainerManager,
    private val imageManager: ImageManager,
    private val runtimeProbe: RuntimeCapabilityProbe,
    private val shizukuManager: ShizukuManager,
) : ViewModel() {

    private val veId: String = savedStateHandle["veId"] ?: ""
    private val _uiState = MutableStateFlow(VmDetailUiState())
    val uiState: StateFlow<VmDetailUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            veRepository.getVeProfileById(veId).collect { profile ->
                val isImgReady = profile != null && imageManager.isImageReady(profile.androidVersion.versionNumber)
                val readiness = runCatching { runtimeProbe.probe() }.getOrNull()
                val preflight = profile?.let { p ->
                    val inspection = if (isImgReady) imageManager.inspectImage(p.androidVersion.versionNumber) else null
                    val cfgText = runCatching {
                        containerManager.getVmConfigFile(veId).takeIf { it.exists() }?.readText()
                    }.getOrNull()
                    AvfPreflightChecker.evaluate(
                        profile = p,
                        readiness = readiness,
                        inspection = inspection,
                        configJsonText = cfgText,
                        isShizukuGranted = shizukuManager.isShizukuGranted.value,
                    )
                }
                _uiState.update {
                    it.copy(
                        profile = profile,
                        isLoading = false,
                        isImageReady = isImgReady,
                        readiness = readiness,
                        preflightReport = preflight,
                    )
                }
                if (profile != null) {
                    refreshStats()
                }
            }
        }
    }

    private fun refreshStats() = viewModelScope.launch {
        val apps = runCatching { containerManager.listInstalledApps(veId) }.getOrDefault(emptyList())
        val diskMb = runCatching { containerManager.getContainerDiskUsageMb(veId) }.getOrDefault(0)
        _uiState.update { it.copy(installedAppCount = apps.size, diskUsageMb = diskMb) }
    }

    fun startVe() = viewModelScope.launch {
        _uiState.update { it.copy(isStarting = true) }
        try {
            containerManager.startContainer(veId).collect { event ->
                when (event) {
                    is BootEvent.Ready -> {
                        _uiState.update { it.copy(message = "Environment is now running", isStarting = false) }
                        refreshStats()
                    }
                    is BootEvent.Error -> {
                        _uiState.update { it.copy(message = event.message, isStarting = false) }
                    }
                    else -> Unit
                }
            }
        } catch (e: Exception) {
            _uiState.update { it.copy(message = e.message ?: "Failed to start", isStarting = false) }
        }
    }

    fun stopVe() = viewModelScope.launch {
        runCatching { containerManager.stopContainer(veId) }
            .onSuccess { _uiState.update { it.copy(message = "Environment stopped") } }
            .onFailure { _uiState.update { it.copy(message = "Failed to stop environment") } }
    }

    fun pauseVe() = viewModelScope.launch {
        _uiState.update { it.copy(message = "Pause/Resume requires a live native guest hypervisor runtime") }
    }

    fun repairVe() = viewModelScope.launch {
        _uiState.update { it.copy(isRepairing = true) }
        containerManager.repairContainer(veId)
            .onSuccess { summary ->
                refreshStats()
                _uiState.update { it.copy(isRepairing = false, message = summary) }
            }
            .onFailure { error ->
                _uiState.update { it.copy(isRepairing = false, message = "Repair failed: ${error.message}") }
            }
    }

    fun createSnapshot() = viewModelScope.launch {
        _uiState.update { it.copy(isSnapshotting = true) }
        containerManager.createSnapshot(veId)
            .onSuccess { msg -> _uiState.update { it.copy(isSnapshotting = false, message = msg) } }
            .onFailure { err -> _uiState.update { it.copy(isSnapshotting = false, message = "Snapshot failed: ${err.message}") } }
    }

    fun restoreSnapshot() = viewModelScope.launch {
        _uiState.update { it.copy(isSnapshotting = true) }
        containerManager.restoreSnapshot(veId)
            .onSuccess { msg ->
                refreshStats()
                _uiState.update { it.copy(isSnapshotting = false, message = msg) }
            }
            .onFailure { err -> _uiState.update { it.copy(isSnapshotting = false, message = "Restore failed: ${err.message}") } }
    }

    fun deleteSnapshot() = viewModelScope.launch {
        containerManager.deleteSnapshot(veId)
            .onSuccess { _uiState.update { it.copy(message = "Snapshot deleted") } }
            .onFailure { err -> _uiState.update { it.copy(message = "Failed to delete snapshot: ${err.message}") } }
    }

    fun cloneVe() = viewModelScope.launch {
        containerManager.cloneContainerProfile(veId)
            .onSuccess { cloned ->
                _uiState.update {
                    it.copy(
                        message = "Cloned as \"${cloned.name}\"",
                        clonedVeId = cloned.id,
                    )
                }
            }
            .onFailure { err -> _uiState.update { it.copy(message = "Clone failed: ${err.message}") } }
    }

    fun clearClonedVeId() {
        _uiState.update { it.copy(clonedVeId = null) }
    }

    fun openEditDialog() {
        _uiState.update { it.copy(showEditDialog = true) }
    }

    fun dismissEditDialog() {
        _uiState.update { it.copy(showEditDialog = false) }
    }

    fun saveProfileEdits(
        name: String,
        category: VeCategory,
        allocatedRamMb: Int,
        allocatedStorageMb: Int,
        isNetworkIsolated: Boolean,
        hasRootAccess: Boolean,
    ) = viewModelScope.launch {
        val current = _uiState.value.profile ?: return@launch
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(message = "Name cannot be empty") }
            return@launch
        }
        val updated = current.copy(
            name = trimmed,
            category = category,
            allocatedRamMb = allocatedRamMb,
            allocatedStorageMb = allocatedStorageMb,
            isNetworkIsolated = isNetworkIsolated,
            hasRootAccess = hasRootAccess,
        )
        when (val result = updateVeUseCase(updated)) {
            is UpdateVeUseCase.Result.Success -> {
                _uiState.update { it.copy(showEditDialog = false, message = "Environment updated") }
            }
            is UpdateVeUseCase.Result.Error -> {
                _uiState.update { it.copy(message = result.message) }
            }
        }
    }

    fun previewVmConfig() = viewModelScope.launch {
        val profile = _uiState.value.profile ?: return@launch
        val imagePath = imageManager.getImagePath(profile.androidVersion.versionNumber)?.absolutePath
            ?: "/data/user/0/com.shadowcore.app/files/images/${profile.androidVersion.versionNumber}"
        val file = containerManager.prepareVmRuntimeConfig(profile, imagePath)
        _uiState.update { it.copy(vmConfigPreview = runCatching { file.readText() }.getOrNull()) }
    }

    fun dismissVmConfigPreview() {
        _uiState.update { it.copy(vmConfigPreview = null) }
    }

    fun buildExportJson(): String? {
        val profile = _uiState.value.profile ?: return null
        return ProfileSerializer.exportProfiles(listOf(profile))
    }

    fun deleteVe() = viewModelScope.launch {
        runCatching { containerManager.deleteContainer(veId) }
        veRepository.deleteVeProfile(veId)
        _uiState.update { it.copy(isDeleted = true) }
    }

    fun clearMessage() { _uiState.update { it.copy(message = null) } }
}
