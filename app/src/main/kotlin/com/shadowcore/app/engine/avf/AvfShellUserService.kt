package com.shadowcore.app.engine.avf

import android.content.Context
import android.os.Process as AndroidProcess
import android.util.Log
import com.shadowcore.app.engine.AvfVmConfigBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Privileged Shizuku `UserService` running under ADB shell (uid 2000) or root (uid 0).
 *
 * Uses strict argument arrays via [ProcessBuilder] (no shell string concatenation)
 * and terminates cleanly when Shizuku calls [destroy].
 */
class AvfShellUserService(
    @Suppress("unused") private val context: Context?,
) : IAvfShellService.Stub() {

    constructor() : this(null)

    companion object {
        private const val TAG = "AvfShellUserService"
        private const val PROBE_TIMEOUT_SEC = 5L
        private const val MAX_OUTPUT_CHARS = 8_000
        private const val MAX_INPUT_LENGTH = 2_048
        private val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")

        fun isValidPackageName(packageName: String): Boolean =
            PACKAGE_REGEX.matches(packageName)

        fun isValidConfigPath(configPath: String): Boolean {
            if (configPath.isBlank()) return false
            if (!configPath.endsWith(".json", ignoreCase = true)) return false
            if (configPath.contains('\u0000')) return false
            return configPath.startsWith("/")
        }
    }

    private val runningProcesses = ConcurrentHashMap<String, Process>()

    override fun probeCapabilities(): String {
        val vmBinary = File(AvfVmConfigBuilder.AVF_VM_BINARY)
        val vmBinaryExists = vmBinary.exists()

        val listOutput = if (vmBinaryExists) {
            runBoundedCommand(listOf(AvfVmConfigBuilder.AVF_VM_BINARY, "list"))
        } else {
            CommandResult(-1, "AVF binary not found at ${AvfVmConfigBuilder.AVF_VM_BINARY}")
        }

        val capabilityOutput = if (vmBinaryExists) {
            runBoundedCommand(listOf(AvfVmConfigBuilder.AVF_VM_BINARY, "capability"))
        } else {
            CommandResult(-1, "")
        }

        val selinuxOutput = runBoundedCommand(listOf("getenforce"))

        return JSONObject()
            .put("uid", AndroidProcess.myUid())
            .put("vmBinaryExists", vmBinaryExists)
            .put("vmBinaryPath", AvfVmConfigBuilder.AVF_VM_BINARY)
            .put("kvmExists", File("/dev/kvm").exists())
            .put("gunyahExists", File("/dev/gunyah").exists())
            .put("gzvmExists", File("/dev/gzvm").exists())
            .put("selinuxMode", selinuxOutput.output.trim().ifBlank { "unknown" })
            .put("vmListExitCode", listOutput.exitCode)
            .put("vmListOutput", listOutput.output)
            .put("vmCapabilityExitCode", capabilityOutput.exitCode)
            .put("vmCapabilityOutput", capabilityOutput.output)
            .toString()
    }

    override fun grantManageVmPermission(packageName: String?): Boolean {
        if (packageName.isNullOrBlank() || !isValidPackageName(packageName)) {
            Log.w(TAG, "Rejected invalid packageName: $packageName")
            return false
        }
        val result = runBoundedCommand(
            listOf("pm", "grant", packageName, AvfVmConfigBuilder.MANAGE_VM_PERMISSION)
        )
        Log.i(TAG, "pm grant exit=${result.exitCode}: ${result.output}")
        return result.exitCode == 0
    }

    override fun startVm(veId: String?, configPath: String?, listener: IAvfOutputListener?): Int {
        if (veId.isNullOrBlank() || configPath.isNullOrBlank()) {
            safeLine(listener, "ERROR: Missing veId or configPath", isError = true)
            return -1
        }
        if (!isValidConfigPath(configPath)) {
            safeLine(listener, "ERROR: Invalid VM config path: $configPath", isError = true)
            return -2
        }

        val vmBinary = File(AvfVmConfigBuilder.AVF_VM_BINARY)
        if (!vmBinary.exists()) {
            safeLine(listener, "ERROR: AVF binary missing at ${vmBinary.absolutePath}", isError = true)
            return -3
        }

        val configFile = File(configPath)
        if (!configFile.exists() || !configFile.isFile) {
            safeLine(listener, "ERROR: VM config file not found: $configPath", isError = true)
            return -4
        }

        // Stop any stale process for the same VE ID before spawning a fresh one.
        stopVm(veId)

        return try {
            val process = ProcessBuilder(
                listOf(AvfVmConfigBuilder.AVF_VM_BINARY, "run", configFile.absolutePath)
            ).start()

            runningProcesses[veId] = process
            safeLine(listener, "Spawned: ${vmBinary.absolutePath} run ${configFile.absolutePath}", isError = false)

            val finishedReaders = AtomicInteger(0)
            val finishCheck = {
                if (finishedReaders.incrementAndGet() == 2) {
                    val code = runCatching { process.waitFor() }.getOrDefault(-1)
                    runningProcesses.remove(veId, process)
                    runCatching { listener?.onExit(code) }
                }
            }

            streamAsync(process.inputStream, isError = false, listener = listener, name = "avf-out-$veId", onDone = finishCheck)
            streamAsync(process.errorStream, isError = true, listener = listener, name = "avf-err-$veId", onDone = finishCheck)

            0
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start AVF VM $veId", e)
            safeLine(listener, "ERROR: ${e.message ?: "Failed to spawn vm binary"}", isError = true)
            runCatching { listener?.onExit(-5) }
            -5
        }
    }

    override fun stopVm(veId: String?): Boolean {
        if (veId.isNullOrBlank()) return false
        val process = runningProcesses.remove(veId) ?: return false
        return runCatching {
            process.destroy()
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly()
            }
            true
        }.getOrDefault(false)
    }

    override fun isVmRunning(veId: String?): Boolean {
        if (veId.isNullOrBlank()) return false
        val process = runningProcesses[veId] ?: return false
        return if (process.isAlive) {
            true
        } else {
            runningProcesses.remove(veId, process)
            false
        }
    }

    override fun getRunningVmIds(): String {
        val array = JSONArray()
        runningProcesses.entries.removeIf { !it.value.isAlive }
        runningProcesses.keys.forEach { array.put(it) }
        return array.toString()
    }

    override fun sendInput(veId: String?, line: String?): Boolean {
        if (veId.isNullOrBlank() || line == null) return false
        if (line.length > MAX_INPUT_LENGTH || line.contains('\u0000')) return false
        val process = runningProcesses[veId] ?: return false
        if (!process.isAlive) {
            runningProcesses.remove(veId, process)
            return false
        }
        return runCatching {
            val writer = process.outputStream
            val payload = (line.replace("\r", "") + "\n").toByteArray(Charsets.UTF_8)
            synchronized(process) {
                writer.write(payload)
                writer.flush()
            }
            true
        }.onFailure { e ->
            Log.w(TAG, "Failed to write stdin for $veId: ${e.message}")
        }.getOrDefault(false)
    }

    override fun stopAllVms(): Int {
        val ids = runningProcesses.keys.toList()
        var stopped = 0
        ids.forEach { id ->
            if (stopVm(id)) stopped++
        }
        return stopped
    }

    override fun destroy() {
        Log.i(TAG, "Destroying AvfShellUserService — terminating ${runningProcesses.size} VM process(es)")
        runningProcesses.keys.toList().forEach { stopVm(it) }
        exitProcess(0)
    }

    // ── Private helpers ───────────────────────────────────────────────────

    private data class CommandResult(val exitCode: Int, val output: String)

    private fun runBoundedCommand(command: List<String>): CommandResult {
        return try {
            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()

            val sb = StringBuilder()
            val readerThread = thread(isDaemon = true, name = "avf-cmd-read") {
                runCatching {
                    process.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            if (sb.length < MAX_OUTPUT_CHARS) {
                                sb.appendLine(line)
                            }
                        }
                    }
                }
            }

            val finished = process.waitFor(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(500)
                return CommandResult(-1, "Command timed out after ${PROBE_TIMEOUT_SEC}s")
            }
            readerThread.join(1000)
            CommandResult(process.exitValue(), sb.toString().trim())
        } catch (e: Exception) {
            CommandResult(-1, e.message ?: "Command failed")
        }
    }

    private fun streamAsync(
        stream: InputStream,
        isError: Boolean,
        listener: IAvfOutputListener?,
        name: String,
        onDone: () -> Unit,
    ) {
        thread(isDaemon = true, name = name) {
            try {
                stream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> safeLine(listener, line, isError) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Stream reader ended for $name: ${e.message}")
            } finally {
                onDone()
            }
        }
    }

    private fun safeLine(listener: IAvfOutputListener?, line: String, isError: Boolean) {
        runCatching { listener?.onLine(line, isError) }
    }
}
