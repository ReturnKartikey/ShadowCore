package com.shadowcore.app.engine.avf

import android.content.Context
import android.util.Log
import com.shadowcore.app.engine.BootEvent
import com.shadowcore.app.engine.ContainerEngine
import com.shadowcore.app.engine.InstalledApp
import com.shadowcore.app.engine.RootfsValidator
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [ContainerEngine] implementation that drives Android's native AVF binary
 * (`/apex/com.android.virt/bin/vm run <vm_config.json>`) through Shizuku's
 * privileged [AvfShellBridge] and streams live stdout/stderr to the Runtime Console.
 */
@Singleton
class AvfVmEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val shellBridge: AvfShellBridge,
) : ContainerEngine {

    companion object {
        private const val TAG = "AvfVmEngine"
        private const val VMS_DIR = "vms"
        private const val CONFIG_FILE = "vm_config.json"
        private const val EARLY_EXIT_CHECK_MS = 1_500L
    }

    override val engineName: String = "AVF Shizuku Runner"
    override val isRealVirtualization: Boolean = true

    /** Wired by [com.shadowcore.app.engine.ContainerManager] so VM output appears live in UI. */
    @Volatile
    var onLogLine: ((veId: String, line: String) -> Unit)? = null

    private val runningContainers = ConcurrentHashMap.newKeySet<String>()

    override fun boot(veId: String, imagePath: String): Flow<BootEvent> = flow {
        emit(BootEvent.Initializing)
        emitLog(veId, "[AVF] Connecting to Shizuku UserService…")

        val capsResult = shellBridge.probeCapabilities()
        val caps = capsResult.getOrElse { err ->
            val msg = "Shizuku AVF bridge unavailable: ${err.message}"
            emitLog(veId, "[AVF] ERROR: $msg")
            emit(BootEvent.Error(msg, err))
            return@flow
        }

        emitLog(veId, "[AVF] Connected as ${caps.privilegeLabel} • SELinux=${caps.selinuxMode}")
        emitLog(
            veId,
            "[AVF] vm=${caps.vmBinaryExists} kvm=${caps.kvmExists} gunyah=${caps.gunyahExists} gzvm=${caps.gzvmExists}"
        )

        if (!caps.vmBinaryExists) {
            val msg = "AVF binary not found at ${caps.vmBinaryPath} on this device."
            emitLog(veId, "[AVF] ERROR: $msg")
            emit(BootEvent.Error(msg))
            return@flow
        }

        emit(BootEvent.LoadingFramework)
        val inspection = RootfsValidator.inspect(File(imagePath))
        if (!inspection.isRawVmImage) {
            val msg = "No raw VM disk image (system.img / rootfs.img / rootfs.qcow2) found in $imagePath. Import one in Guest OS Images first."
            emitLog(veId, "[AVF] ERROR: $msg")
            emit(BootEvent.Error(msg))
            return@flow
        }

        val configFile = vmConfigFile(veId)
        if (!configFile.exists()) {
            val msg = "Missing vm_config.json at ${configFile.absolutePath}."
            emitLog(veId, "[AVF] ERROR: $msg")
            emit(BootEvent.Error(msg))
            return@flow
        }

        emit(BootEvent.StartingServices)
        emitLog(veId, "[AVF] Launching ${configFile.absolutePath}")

        val earlyExit = CompletableDeferred<Int>()
        val startResult = shellBridge.startVm(
            veId = veId,
            configPath = configFile.absolutePath,
            onLine = { line, isErr ->
                val prefix = if (isErr) "[vm:err]" else "[vm:out]"
                emitLog(veId, "$prefix $line")
            },
            onExit = { code ->
                runningContainers.remove(veId)
                emitLog(veId, "[AVF] VM process exited with code $code")
                if (!earlyExit.isCompleted) earlyExit.complete(code)
            },
        )

        startResult.onFailure { err ->
            val msg = "Failed to launch AVF VM: ${err.message}"
            emitLog(veId, "[AVF] ERROR: $msg")
            emit(BootEvent.Error(msg, err))
            return@flow
        }

        // Wait briefly to catch immediate launch failures (e.g., OEM hypervisor denial or invalid config).
        val exitedEarlyCode = withTimeoutOrNull(EARLY_EXIT_CHECK_MS) { earlyExit.await() }
        if (exitedEarlyCode != null) {
            val msg = "AVF VM exited immediately (code=$exitedEarlyCode). Check Runtime Console for details."
            emit(BootEvent.Error(msg))
            return@flow
        }

        runningContainers.add(veId)
        emit(BootEvent.Ready)
        Log.i(TAG, "AVF VM $veId running")
    }.flowOn(Dispatchers.IO)

    override suspend fun stop(veId: String) {
        emitLog(veId, "[AVF] Stopping VM process…")
        shellBridge.stopVm(veId)
        runningContainers.remove(veId)
    }

    override fun isRunning(veId: String): Boolean =
        veId in runningContainers || shellBridge.isVmRunning(veId)

    override suspend fun installApp(veId: String, apkPath: String): Result<String> =
        Result.failure(
            UnsupportedOperationException(
                "AVF runs a standalone VM disk image. Install APKs from inside the guest OS or via adb over the VM network."
            )
        )

    override suspend fun uninstallApp(veId: String, packageName: String): Result<Unit> =
        Result.failure(
            UnsupportedOperationException("Uninstall apps from inside the running AVF guest OS.")
        )

    override suspend fun listInstalledApps(veId: String): List<InstalledApp> = emptyList()

    override suspend fun launchApp(veId: String, packageName: String): Result<Unit> =
        Result.failure(
            UnsupportedOperationException("Direct host-to-guest app launching is not yet bridged for AVF VMs.")
        )

    override suspend fun sendConsoleInput(veId: String, line: String): Result<Unit> {
        if (line.isBlank()) return Result.success(Unit)
        emitLog(veId, "> $line")
        return shellBridge.sendInput(veId, line).mapCatching { sent ->
            if (!sent) throw IllegalStateException("VM stdin is not available (process may have exited).")
        }
    }

    override suspend fun repair(veId: String): Result<Unit> = runCatching {
        stop(veId)
        Unit
    }

    private fun vmConfigFile(veId: String): File {
        val safeId = veId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(File(File(context.filesDir, VMS_DIR), safeId), CONFIG_FILE)
    }

    private fun emitLog(veId: String, line: String) {
        onLogLine?.invoke(veId, line)
    }
}
