package com.shadowcore.app.domain.usecase

import com.shadowcore.app.engine.BootEvent
import com.shadowcore.app.engine.ContainerManager
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/**
 * Starts a virtual environment via [ContainerManager] so boot events and Room state
 * stay driven by the real active backend instead of a fake simulation.
 */
class StartVeUseCase @Inject constructor(
    private val containerManager: ContainerManager,
) {
    operator fun invoke(veId: String): Flow<BootEvent> = containerManager.startContainer(veId)
}
