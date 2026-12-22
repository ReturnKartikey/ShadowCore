package com.shadowcore.app.domain.usecase

import com.shadowcore.app.engine.ContainerManager
import javax.inject.Inject

/**
 * Stops a running virtual environment via [ContainerManager].
 */
class StopVeUseCase @Inject constructor(
    private val containerManager: ContainerManager,
) {
    suspend operator fun invoke(veId: String): Result<Unit> = runCatching {
        containerManager.stopContainer(veId)
    }
}
