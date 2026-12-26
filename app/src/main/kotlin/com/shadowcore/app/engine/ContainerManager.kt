package com.shadowcore.app.engine

import android.content.Context
import android.content.Intent
import android.util.Log
import com.shadowcore.app.domain.model.VeProfile
import com.shadowcore.app.domain.model.VeState
import com.shadowcore.app.domain.repository.VeRepository
import com.shadowcore.app.vm.VmService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class ContainerInstance(
    val veId: String,
    val imagePath: String,
    val state: StateFlow<ContainerState>,
)

enum class ContainerState {
    BOOTING,
    RUNNING,
    STOPPING,
    STOPPED,
    ERROR,
}

/**
 * Orchestrates container lifecycle, Room profile sync, foreground service management,
 * live boot console logs, AVF config generation, snapshots, cloning, and disk telemetry.
 */
@Singleton
class ContainerManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val engine: ContainerEngine,
    private val veRepository: VeRepository,
    private val imageManager: ImageManager,
) {
    companion object {
        private const val TAG = "ContainerManager"
        const val MAX_CONCURRENT_CONTAINERS = 3
        private const val MAX_LOG_LINES = 80
        private const val VMS_DIR = "vms"
        private const val SNAPSHOTS_DIR = "snapshots"
        private const val STUB_DIR = "stub_containers"
    }

    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    private val activeContainers = ConcurrentHashMap<String, ContainerInstance>()
    private val stateFlows = ConcurrentHashMap<String, MutableStateFlow<ContainerState>>()

    private val _runningContainers = MutableStateFlow<Map<String, ContainerInstance>>(emptyMap())
    val runningContainers: StateFlow<Map<String, ContainerInstance>> =
        _runningContainers.asStateFlow()

    private val _bootLogs = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val bootLogs: StateFlow<Map<String, List<String>>> = _bootLogs.asStateFlow()

    val engineName: String get() = engine.engineName
    val isRealVirtualization: Boolean get() = engine.isRealVirtualization

    init {
        if (engine is AdaptiveContainerEngine) {
            engine.setLogSink(::appendBootLog)
        }
    }

    fun startContainer(veId: String): Flow<BootEvent> = flow {
        val profile = runCatching { veRepository.getVeProfileById(veId).first() }.getOrNull()
        val versionDirName = profile?.androidVersion?.versionNumber ?: "default"
        val resolvedPath = imageManager.getImagePath(versionDirName)?.absolutePath
            ?: File(context.filesDir, "images/$versionDirName").absolutePath

        if (profile != null) {
            val configFile = prepareVmRuntimeConfig(profile, resolvedPath)
            appendBootLog(veId, "Prepared VM config: ${configFile.name} (net=${!profile.isNetworkIsolated}, root=${profile.hasRootAccess}, ram=${profile.allocatedRamMb}MB)")
            val inspection = imageManager.inspectImage(versionDirName)
            if (inspection.isReadyForBoot) {
                appendBootLog(veId, "Guest image verified: Android ${inspection.androidRelease ?: versionDirName} (${inspection.sizeMb} MB)")
            } else {
                appendBootLog(veId, "No guest OS image installed for Android $versionDirName — continuing with ${engine.engineName}")
            }
        }

        startContainer(veId, resolvedPath).collect { emit(it) }
    }

    fun startContainer(veId: String, imagePath: String): Flow<BootEvent> {
        val existing = activeContainers[veId]
        if (existing != null) {
            return when (existing.state.value) {
                ContainerState.RUNNING -> flowOf(BootEvent.Ready)
                ContainerState.BOOTING -> flow {
                    emit(BootEvent.Initializing)
                    val terminal = existing.state.first {
                        it == ContainerState.RUNNING ||
                            it == ContainerState.ERROR ||
                            it == ContainerState.STOPPED
                    }
                    when (terminal) {
                        ContainerState.RUNNING -> emit(BootEvent.Ready)
                        ContainerState.ERROR -> emit(BootEvent.Error("Container $veId failed to boot"))
                        ContainerState.STOPPED -> emit(BootEvent.Error("Container $veId was stopped"))
                        else -> Unit
                    }
                }
                else -> flowOf(BootEvent.Error("Container $veId is currently ${existing.state.value.name.lowercase()}"))
            }
        }

        if (activeContainers.size >= MAX_CONCURRENT_CONTAINERS) {
            return flowOf(
                BootEvent.Error("Maximum of $MAX_CONCURRENT_CONTAINERS concurrent containers reached.")
            )
        }

        val stateFlow = MutableStateFlow(ContainerState.BOOTING)
        val instance = ContainerInstance(
            veId = veId,
            imagePath = imagePath,
            state = stateFlow.asStateFlow(),
        )

        val raced = activeContainers.putIfAbsent(veId, instance)
        if (raced != null) {
            return startContainer(veId, imagePath)
        }

        stateFlows[veId] = stateFlow
        publishContainerSnapshot()
        syncForegroundService()
        appendBootLog(veId, "Boot requested on backend: ${engine.engineName}")

        return engine.boot(veId, imagePath)
            .onEach { event ->
                when (event) {
                    is BootEvent.Initializing -> {
                        stateFlow.value = ContainerState.BOOTING
                        appendBootLog(veId, "Phase 1/3: Initializing container runtime…")
                        updateProfileState(veId, VeState.Starting)
                    }
                    is BootEvent.LoadingFramework -> {
                        appendBootLog(veId, "Phase 2/3: Loading environment framework…")
                    }
                    is BootEvent.StartingServices -> {
                        appendBootLog(veId, "Phase 3/3: Starting virtual services…")
                    }
                    is BootEvent.Ready -> {
                        stateFlow.value = ContainerState.RUNNING
                        val diskMb = getContainerDiskUsageMb(veId)
                        appendBootLog(veId, "Ready. Local container footprint: ${diskMb} MB")
                        updateProfileState(
                            veId = veId,
                            newState = VeState.Running,
                            touchLastUsed = true,
                            usedStorageMb = diskMb,
                        )
                    }
                    is BootEvent.Error -> {
                        stateFlow.value = ContainerState.ERROR
                        activeContainers.remove(veId)
                        stateFlows.remove(veId)
                        appendBootLog(veId, "ERROR: ${event.message}")
                        updateProfileState(veId, VeState.Error(event.message))
                        syncForegroundService()
                    }
                }
                publishContainerSnapshot()
            }
            .onCompletion { throwable ->
                if (throwable != null && throwable !is CancellationException) {
                    stateFlow.value = ContainerState.ERROR
                    activeContainers.remove(veId)
                    stateFlows.remove(veId)
                    appendBootLog(veId, "FATAL: ${throwable.message ?: "Boot flow aborted"}")
                    updateProfileState(veId, VeState.Error(throwable.message ?: "Boot failed"))
                    publishContainerSnapshot()
                    syncForegroundService()
                } else if (throwable is CancellationException && stateFlow.value == ContainerState.BOOTING) {
                    stateFlow.value = ContainerState.STOPPED
                    activeContainers.remove(veId)
                    stateFlows.remove(veId)
                    appendBootLog(veId, "Boot cancelled.")
                    updateProfileState(veId, VeState.Stopped)
                    publishContainerSnapshot()
                    syncForegroundService()
                }
            }
            .catch { e ->
                if (e is CancellationException) throw e
                emit(BootEvent.Error("Boot flow exception: ${e.message}", e))
            }
    }

    suspend fun stopContainer(veId: String) {
        val stateFlow = stateFlows[veId]
        stateFlow?.value = ContainerState.STOPPING
        publishContainerSnapshot()

        try {
            if (activeContainers.containsKey(veId) || engine.isRunning(veId)) {
                Log.i(TAG, "Stopping container $veId")
                engine.stop(veId)
                appendBootLog(veId, "Container stopped cleanly.")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping container $veId", e)
            appendBootLog(veId, "Stop warning: ${e.message}")
        } finally {
            stateFlow?.value = ContainerState.STOPPED
            activeContainers.remove(veId)
            stateFlows.remove(veId)
            updateProfileState(veId, VeState.Stopped, resetRam = true, usedStorageMb = getContainerDiskUsageMb(veId))
            publishContainerSnapshot()
            syncForegroundService()
        }
    }

    suspend fun stopAllContainers() {
        val ids = activeContainers.keys.toList()
        ids.forEach { veId -> stopContainer(veId) }
        syncForegroundService()
    }

    suspend fun repairContainer(veId: String): Result<String> = withContext(ioDispatcher) {
        runCatching {
            if (activeContainers.containsKey(veId) || engine.isRunning(veId)) {
                stopContainer(veId)
            }
            var cleanedBytes = 0L
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.name.startsWith("install_") && file.name.endsWith(".apk")) {
                    cleanedBytes += file.length()
                    file.delete()
                }
            }
            engine.repair(veId).getOrThrow()
            val diskMb = getContainerDiskUsageMb(veId)
            updateProfileState(veId, VeState.Stopped, resetRam = true, usedStorageMb = diskMb)
            appendBootLog(veId, "Container repaired and reset.")

            if (cleanedBytes > 0) {
                val cleanedMb = "%.1f".format(cleanedBytes / (1024f * 1024f))
                "Environment repaired (freed $cleanedMb MB temp cache)"
            } else {
                "Environment verified and reset"
            }
        }
    }

    suspend fun createSnapshot(veId: String): Result<String> = withContext(ioDispatcher) {
        runCatching {
            val profile = veRepository.getVeProfileById(veId).first()
                ?: throw IllegalArgumentException("Environment not found.")
            if (isContainerRunning(veId)) {
                stopContainer(veId)
            }
            val snapDir = snapshotDir(veId)
            if (snapDir.exists()) snapDir.deleteRecursively()
            snapDir.mkdirs()

            val vmDir = vmDataDir(veId)
            val stubDir = stubDataDir(veId)
            if (vmDir.exists()) vmDir.copyRecursively(File(snapDir, "vm"), overwrite = true)
            if (stubDir.exists()) stubDir.copyRecursively(File(snapDir, "stub"), overwrite = true)

            val sizeBytes = RootfsValidator.calculateDirectorySizeBytes(snapDir)
            veRepository.updateVeProfile(
                profile.copy(
                    snapshotPath = snapDir.absolutePath,
                    lastUsedAt = System.currentTimeMillis(),
                )
            )
            val mb = "%.1f".format(sizeBytes / (1024f * 1024f))
            "Snapshot saved ($mb MB)"
        }
    }

    suspend fun restoreSnapshot(veId: String): Result<String> = withContext(ioDispatcher) {
        runCatching {
            val profile = veRepository.getVeProfileById(veId).first()
                ?: throw IllegalArgumentException("Environment not found.")
            val snapPath = profile.snapshotPath
                ?: throw IllegalStateException("No snapshot exists for this environment.")
            val snapDir = File(snapPath)
            require(snapDir.exists()) { "Snapshot files are missing on disk." }

            if (isContainerRunning(veId)) {
                stopContainer(veId)
            }

            val savedVm = File(snapDir, "vm")
            val savedStub = File(snapDir, "stub")
            val vmDir = vmDataDir(veId)
            val stubDir = stubDataDir(veId)

            if (vmDir.exists()) vmDir.deleteRecursively()
            if (stubDir.exists()) stubDir.deleteRecursively()
            if (savedVm.exists()) savedVm.copyRecursively(vmDir, overwrite = true)
            if (savedStub.exists()) savedStub.copyRecursively(stubDir, overwrite = true)

            val diskMb = getContainerDiskUsageMb(veId)
            updateProfileState(veId, VeState.Stopped, resetRam = true, usedStorageMb = diskMb)
            "Snapshot restored cleanly"
        }
    }

    suspend fun deleteSnapshot(veId: String): Result<Unit> = withContext(ioDispatcher) {
        runCatching {
            val profile = veRepository.getVeProfileById(veId).first()
            snapshotDir(veId).deleteRecursively()
            if (profile != null) {
                veRepository.updateVeProfile(profile.copy(snapshotPath = null))
            }
            Unit
        }
    }

    suspend fun cloneContainerProfile(sourceVeId: String): Result<VeProfile> = withContext(ioDispatcher) {
        runCatching {
            val source = veRepository.getVeProfileById(sourceVeId).first()
                ?: throw IllegalArgumentException("Source environment not found.")
            val newId = UUID.randomUUID().toString()
            val cloned = source.copy(
                id = newId,
                name = "${source.name} Copy",
                state = VeState.Stopped,
                usedRamMb = 0,
                createdAt = System.currentTimeMillis(),
                lastUsedAt = 0L,
                snapshotPath = null,
            )

            val srcVm = vmDataDir(sourceVeId)
            val srcStub = stubDataDir(sourceVeId)
            if (srcVm.exists()) srcVm.copyRecursively(vmDataDir(newId), overwrite = true)
            if (srcStub.exists()) srcStub.copyRecursively(stubDataDir(newId), overwrite = true)

            val finalProfile = cloned.copy(usedStorageMb = getContainerDiskUsageMb(newId))
            veRepository.createVeProfile(finalProfile)
            finalProfile
        }
    }

    suspend fun prepareVmRuntimeConfig(profile: VeProfile, imagePath: String): File =
        withContext(ioDispatcher) {
            val dir = vmDataDir(profile.id).apply { mkdirs() }
            val diskImage = sequenceOf("system.img", "rootfs.img", "rootfs.qcow2")
                .map { File(imagePath, it) }
                .firstOrNull { it.exists() }
                ?.absolutePath ?: File(imagePath, "system.img").absolutePath

            val configJson = AvfVmConfigBuilder.buildConfigJson(
                profile = profile,
                diskImagePath = diskImage,
                kernelPath = File(imagePath, "kernel").takeIf { it.exists() }?.absolutePath,
                initrdPath = File(imagePath, "initrd.img").takeIf { it.exists() }?.absolutePath,
            )
            File(dir, "vm_config.json").apply {
                writeText(configJson.toString(2))
            }
        }

    fun getVmConfigFile(veId: String): File = File(vmDataDir(veId), "vm_config.json")

    suspend fun getContainerDiskUsageMb(veId: String): Int = withContext(ioDispatcher) {
        val bytes = RootfsValidator.calculateDirectorySizeBytes(vmDataDir(veId)) +
            RootfsValidator.calculateDirectorySizeBytes(stubDataDir(veId))
        (bytes / (1024L * 1024L)).toInt()
    }

    suspend fun deleteContainer(veId: String) {
        stopContainer(veId)
        engine.deleteContainerData(veId)
        withContext(ioDispatcher) {
            vmDataDir(veId).deleteRecursively()
            snapshotDir(veId).deleteRecursively()
        }
        _bootLogs.value = _bootLogs.value - veId
    }

    fun getRunningContainerIds(): Set<String> = activeContainers.keys.toSet()

    fun getContainer(veId: String): ContainerInstance? = activeContainers[veId]

    fun isContainerRunning(veId: String): Boolean =
        activeContainers[veId]?.state?.value == ContainerState.RUNNING || engine.isRunning(veId)

    suspend fun installApp(veId: String, apkPath: String): Result<String> {
        if (!activeContainers.containsKey(veId)) {
            return Result.failure(
                IllegalStateException("Container $veId is not running. Start it before installing apps.")
            )
        }
        return engine.installApp(veId, apkPath).onSuccess {
            val diskMb = getContainerDiskUsageMb(veId)
            updateProfileState(veId, VeState.Running, usedStorageMb = diskMb)
        }
    }

    suspend fun uninstallApp(veId: String, packageName: String): Result<Unit> {
        if (!activeContainers.containsKey(veId)) {
            return Result.failure(IllegalStateException("Container $veId is not running."))
        }
        return engine.uninstallApp(veId, packageName).onSuccess {
            val diskMb = getContainerDiskUsageMb(veId)
            updateProfileState(veId, VeState.Running, usedStorageMb = diskMb)
        }
    }

    suspend fun listInstalledApps(veId: String): List<InstalledApp> =
        engine.listInstalledApps(veId)

    suspend fun launchApp(veId: String, packageName: String): Result<Unit> {
        if (!activeContainers.containsKey(veId)) {
            return Result.failure(IllegalStateException("Container $veId is not running."))
        }
        appendBootLog(veId, "Launch requested: $packageName")
        return engine.launchApp(veId, packageName)
            .onFailure { err -> appendBootLog(veId, "Launch blocked: ${err.message}") }
    }

    suspend fun sendConsoleInput(veId: String, line: String): Result<Unit> {
        if (!activeContainers.containsKey(veId)) {
            return Result.failure(IllegalStateException("Container $veId is not running."))
        }
        return engine.sendConsoleInput(veId, line)
            .onFailure { err -> appendBootLog(veId, "stdin error: ${err.message}") }
    }

    fun clearBootLogs(veId: String) {
        _bootLogs.value = _bootLogs.value - veId
    }

    // ── Private helpers ───────────────────────────────────────────────────

    private fun safeId(veId: String): String = veId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    private fun vmDataDir(veId: String): File = File(File(context.filesDir, VMS_DIR), safeId(veId))
    private fun stubDataDir(veId: String): File = File(File(context.filesDir, STUB_DIR), safeId(veId))
    private fun snapshotDir(veId: String): File = File(File(context.filesDir, SNAPSHOTS_DIR), safeId(veId))

    private fun appendBootLog(veId: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "[$ts] $message"
        val current = _bootLogs.value[veId].orEmpty()
        val updated = (current + line).takeLast(MAX_LOG_LINES)
        _bootLogs.value = _bootLogs.value + (veId to updated)
    }

    private suspend fun updateProfileState(
        veId: String,
        newState: VeState,
        touchLastUsed: Boolean = false,
        resetRam: Boolean = false,
        usedStorageMb: Int? = null,
    ) {
        runCatching {
            val profile = veRepository.getVeProfileById(veId).first() ?: return
            val updated = profile.copy(
                state = newState,
                lastUsedAt = if (touchLastUsed) System.currentTimeMillis() else profile.lastUsedAt,
                usedRamMb = if (resetRam) 0 else profile.usedRamMb,
                usedStorageMb = usedStorageMb ?: profile.usedStorageMb,
            )
            veRepository.updateVeProfile(updated)
        }.onFailure { e ->
            Log.w(TAG, "Failed to sync VE $veId state=$newState to Room", e)
        }
    }

    private fun publishContainerSnapshot() {
        _runningContainers.value = activeContainers.toMap()
    }

    private fun syncForegroundService() {
        val count = activeContainers.size
        runCatching {
            if (count > 0) {
                val intent = Intent(context, VmService::class.java).apply {
                    putExtra(VmService.EXTRA_CONTAINER_COUNT, count)
                }
                context.startForegroundService(intent)
            } else {
                context.stopService(Intent(context, VmService::class.java))
            }
        }.onFailure { e ->
            Log.w(TAG, "Unable to sync VmService (count=$count): ${e.message}")
        }
    }
}
