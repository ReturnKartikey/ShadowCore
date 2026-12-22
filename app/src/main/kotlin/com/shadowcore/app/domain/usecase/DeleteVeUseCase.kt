package com.shadowcore.app.domain.usecase

import com.shadowcore.app.domain.repository.VeRepository
import com.shadowcore.app.engine.ContainerManager
import javax.inject.Inject

/**
 * Deletes a virtual environment profile and all persistent container/snapshot files.
 */
class DeleteVeUseCase @Inject constructor(
    private val veRepository: VeRepository,
    private val containerManager: ContainerManager,
) {
    sealed class Result {
        data object Success : Result()
        data class Error(val message: String) : Result()
    }

    suspend operator fun invoke(veId: String): Result {
        return try {
            containerManager.deleteContainer(veId)
            veRepository.deleteVeProfile(veId)
            Result.Success
        } catch (e: Exception) {
            Result.Error(e.message ?: "Failed to delete virtual environment")
        }
    }
}
