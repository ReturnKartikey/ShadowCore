package com.shadowcore.app.engine

import com.shadowcore.app.engine.avf.AvfVmEngine
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.ConcurrentHashMap

/**
 * Runtime-adaptive [ContainerEngine] that selects the best available backend dynamically:
 * 1. [BlackBoxContainerEngine] when the `BCore` AAR is present
 * 2. [AvfVmEngine] when Shizuku permission is active
 * 3. [StubContainerEngine] otherwise (Preview / Sandbox Demo Mode)
 *
 * Tracks which engine started each `veId` so `stop()`/`installApp()`/`launchApp()`
 * always route to the engine owning that running container even if Shizuku state changes.
 */
class AdaptiveContainerEngine(
    private val blackBoxProvider: () -> ContainerEngine,
    private val avfVmEngine: ContainerEngine,
    private val stubEngine: ContainerEngine,
    private val isBlackBoxAvailable: () -> Boolean = { BlackBoxContainerEngine.isAvailable() },
    private val isShizukuGranted: () -> Boolean,
) : ContainerEngine {

    private val activeEngineByVeId = ConcurrentHashMap<String, ContainerEngine>()
    private val cachedBlackBox: ContainerEngine by lazy { blackBoxProvider() }

    private fun resolvePreferredEngine(): ContainerEngine = when {
        isBlackBoxAvailable() -> cachedBlackBox
        isShizukuGranted() -> avfVmEngine
        else -> stubEngine
    }

    private fun engineFor(veId: String): ContainerEngine =
        activeEngineByVeId[veId] ?: resolvePreferredEngine()

    override val engineName: String
        get() = resolvePreferredEngine().engineName

    override val isRealVirtualization: Boolean
        get() = resolvePreferredEngine().isRealVirtualization

    fun setLogSink(sink: (veId: String, line: String) -> Unit) {
        if (avfVmEngine is AvfVmEngine) {
            avfVmEngine.onLogLine = sink
        }
    }

    override fun boot(veId: String, imagePath: String): Flow<BootEvent> {
        val chosen = resolvePreferredEngine()
        activeEngineByVeId[veId] = chosen
        return chosen.boot(veId, imagePath)
    }

    override suspend fun stop(veId: String) {
        val owner = activeEngineByVeId.remove(veId) ?: resolvePreferredEngine()
        owner.stop(veId)
    }

    override fun isRunning(veId: String): Boolean = engineFor(veId).isRunning(veId)

    override suspend fun installApp(veId: String, apkPath: String): Result<String> =
        engineFor(veId).installApp(veId, apkPath)

    override suspend fun uninstallApp(veId: String, packageName: String): Result<Unit> =
        engineFor(veId).uninstallApp(veId, packageName)

    override suspend fun listInstalledApps(veId: String): List<InstalledApp> =
        engineFor(veId).listInstalledApps(veId)

    override suspend fun launchApp(veId: String, packageName: String): Result<Unit> =
        engineFor(veId).launchApp(veId, packageName)

    override suspend fun sendConsoleInput(veId: String, line: String): Result<Unit> =
        engineFor(veId).sendConsoleInput(veId, line)

    override suspend fun repair(veId: String): Result<Unit> {
        val owner = activeEngineByVeId.remove(veId) ?: resolvePreferredEngine()
        return owner.repair(veId)
    }

    override suspend fun deleteContainerData(veId: String): Result<Unit> {
        val owner = activeEngineByVeId.remove(veId)
        val primary = owner?.deleteContainerData(veId) ?: Result.success(Unit)
        if (owner !== stubEngine) {
            stubEngine.deleteContainerData(veId)
        }
        return primary
    }
}
