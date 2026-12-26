package com.shadowcore.app.engine.avf

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import com.shadowcore.app.BuildConfig
import com.shadowcore.app.engine.ShizukuManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

sealed class AvfBridgeState {
    data object Disconnected : AvfBridgeState()
    data object Connecting : AvfBridgeState()
    data class Connected(val service: IAvfShellService) : AvfBridgeState()
    data class Error(val message: String) : AvfBridgeState()
}

/**
 * Typed client bridge binding [AvfShellUserService] via Shizuku 13.1.5 `bindUserService`.
 */
@Singleton
class AvfShellBridge @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val shizukuManager: ShizukuManager,
) {
    companion object {
        private const val TAG = "AvfShellBridge"
        private const val SERVICE_TAG = "shadowcore_avf_shell"
        private const val SERVICE_VERSION = 1
        private const val DEFAULT_CONNECT_TIMEOUT_MS = 6_000L
    }

    private val _state = MutableStateFlow<AvfBridgeState>(AvfBridgeState.Disconnected)
    val state: StateFlow<AvfBridgeState> = _state.asStateFlow()

    private val bindMutex = Mutex()
    private var pendingConnection: CompletableDeferred<IAvfShellService>? = null
    private var currentService: IAvfShellService? = null

    /** Keeps strong references to active AIDL callback stubs so GC cannot reclaim them mid-boot. */
    private val activeListeners = ConcurrentHashMap<String, IAvfOutputListener.Stub>()

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, AvfShellUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("avf_shell")
            .debuggable(BuildConfig.DEBUG)
            .tag(SERVICE_TAG)
            .version(SERVICE_VERSION)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) {
                val err = "Shizuku returned a dead binder for AvfShellUserService."
                Log.e(TAG, err)
                _state.value = AvfBridgeState.Error(err)
                pendingConnection?.completeExceptionally(IllegalStateException(err))
                pendingConnection = null
                return
            }

            val service = IAvfShellService.Stub.asInterface(binder)
            currentService = service
            _state.value = AvfBridgeState.Connected(service)
            Log.i(TAG, "Connected to AvfShellUserService")
            pendingConnection?.complete(service)
            pendingConnection = null
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.w(TAG, "Disconnected from AvfShellUserService")
            currentService = null
            activeListeners.clear()
            _state.value = AvfBridgeState.Disconnected
            pendingConnection?.completeExceptionally(
                IllegalStateException("AvfShellUserService disconnected")
            )
            pendingConnection = null
        }
    }

    suspend fun ensureConnected(timeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS): Result<IAvfShellService> =
        bindMutex.withLock {
            currentService?.takeIf { it.asBinder().pingBinder() }?.let {
                return@withLock Result.success(it)
            }

            if (!shizukuManager.isShizukuAvailable.value && !runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
                val msg = "Shizuku service is not running."
                _state.value = AvfBridgeState.Error(msg)
                return@withLock Result.failure(IllegalStateException(msg))
            }

            if (!shizukuManager.isShizukuGranted.value) {
                shizukuManager.checkShizukuStatus()
                if (!shizukuManager.isShizukuGranted.value) {
                    val msg = "Shizuku permission has not been granted yet."
                    _state.value = AvfBridgeState.Error(msg)
                    return@withLock Result.failure(IllegalStateException(msg))
                }
            }

            val deferred = CompletableDeferred<IAvfShellService>()
            pendingConnection = deferred
            _state.value = AvfBridgeState.Connecting

            val bound = runCatching {
                Shizuku.bindUserService(userServiceArgs, serviceConnection)
            }
            if (bound.isFailure) {
                pendingConnection = null
                val ex = bound.exceptionOrNull() ?: IllegalStateException("bindUserService failed")
                _state.value = AvfBridgeState.Error(ex.message ?: "bindUserService failed")
                return@withLock Result.failure(ex)
            }

            val service = withTimeoutOrNull(timeoutMs) { deferred.await() }
            if (service == null) {
                pendingConnection = null
                val msg = "Timed out waiting for Shizuku UserService (${timeoutMs}ms)."
                _state.value = AvfBridgeState.Error(msg)
                Result.failure(IllegalStateException(msg))
            } else {
                Result.success(service)
            }
        }

    fun disconnect() {
        runCatching {
            Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
        }.onFailure { e ->
            Log.w(TAG, "unbindUserService warning: ${e.message}")
        }
        currentService = null
        activeListeners.clear()
        _state.value = AvfBridgeState.Disconnected
    }

    suspend fun probeCapabilities(): Result<AvfLiveCapabilities> = withContext(Dispatchers.IO) {
        ensureConnected().mapCatching { service ->
            val rawJson = service.probeCapabilities()
            AvfLiveCapabilities.parseJson(rawJson).getOrThrow()
        }
    }

    suspend fun grantManageVmPermission(packageName: String = context.packageName): Result<Boolean> =
        withContext(Dispatchers.IO) {
            ensureConnected().mapCatching { service ->
                service.grantManageVmPermission(packageName)
            }
        }

    suspend fun startVm(
        veId: String,
        configPath: String,
        onLine: (line: String, isError: Boolean) -> Unit,
        onExit: (exitCode: Int) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        ensureConnected().mapCatching { service ->
            val listener = object : IAvfOutputListener.Stub() {
                override fun onLine(line: String?, isError: Boolean) {
                    if (line != null) onLine(line, isError)
                }

                override fun onExit(exitCode: Int) {
                    activeListeners.remove(veId)
                    onExit(exitCode)
                }
            }
            activeListeners[veId] = listener

            val spawnCode = service.startVm(veId, configPath, listener)
            if (spawnCode != 0) {
                activeListeners.remove(veId)
                throw IllegalStateException("AVF vm binary failed to start (code=$spawnCode)")
            }
        }
    }

    suspend fun stopVm(veId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        activeListeners.remove(veId)
        val service = currentService?.takeIf { it.asBinder().pingBinder() }
            ?: return@withContext Result.success(false)
        runCatching { service.stopVm(veId) }
    }

    suspend fun sendInput(veId: String, line: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val service = currentService?.takeIf { it.asBinder().pingBinder() }
            ?: return@withContext Result.failure(IllegalStateException("AVF Shizuku service not connected."))
        runCatching { service.sendInput(veId, line) }
    }

    suspend fun stopAllVms(): Result<Int> = withContext(Dispatchers.IO) {
        activeListeners.clear()
        val service = currentService?.takeIf { it.asBinder().pingBinder() }
            ?: return@withContext Result.success(0)
        runCatching { service.stopAllVms() }
    }

    suspend fun getRunningVmIds(): Result<List<String>> = withContext(Dispatchers.IO) {
        val service = currentService?.takeIf { it.asBinder().pingBinder() }
            ?: return@withContext Result.success(emptyList())
        runCatching {
            val array = org.json.JSONArray(service.runningVmIds)
            buildList {
                for (i in 0 until array.length()) add(array.getString(i))
            }
        }
    }

    fun isVmRunning(veId: String): Boolean {
        val service = currentService?.takeIf { it.asBinder().pingBinder() } ?: return false
        return runCatching { service.isVmRunning(veId) }.getOrDefault(false)
    }
}
