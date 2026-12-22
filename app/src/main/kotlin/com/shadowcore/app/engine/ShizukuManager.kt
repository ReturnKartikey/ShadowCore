package com.shadowcore.app.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages the Shizuku activation lifecycle using the direct `rikka.shizuku.Shizuku` SDK.
 *
 * Registers binder and permission-result listeners so activation state updates
 * immediately when Shizuku starts, stops, or the user grants/denies permission.
 */
@Singleton
class ShizukuManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    companion object {
        private const val TAG = "ShizukuManager"
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val REQUEST_CODE = 42_000
    }

    private val _isShizukuAvailable = MutableStateFlow(false)
    val isShizukuAvailable: StateFlow<Boolean> = _isShizukuAvailable.asStateFlow()

    private val _isShizukuGranted = MutableStateFlow(false)
    val isShizukuGranted: StateFlow<Boolean> = _isShizukuGranted.asStateFlow()

    private val _activationState = MutableStateFlow<ActivationState>(ActivationState.NotStarted)
    val activationState: StateFlow<ActivationState> = _activationState.asStateFlow()

    private var listenersRegistered = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        Log.i(TAG, "Shizuku binder received")
        _isShizukuAvailable.value = true
        checkShizukuStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        Log.w(TAG, "Shizuku binder died")
        _isShizukuAvailable.value = false
        _isShizukuGranted.value = false
        _activationState.value = ActivationState.ShizukuNotRunning
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            onPermissionResult(requestCode, grantResult)
        }

    init {
        registerListeners()
    }

    fun registerListeners() {
        if (listenersRegistered) return
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
            listenersRegistered = true
        }.onFailure { e ->
            Log.w(TAG, "Failed to register Shizuku listeners", e)
        }
    }

    fun unregisterListeners() {
        if (!listenersRegistered) return
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
            listenersRegistered = false
        }.onFailure { e ->
            Log.w(TAG, "Failed to unregister Shizuku listeners", e)
        }
    }

    fun checkShizukuStatus() {
        _activationState.value = ActivationState.CheckingShizuku

        if (!isShizukuAppInstalled()) {
            _isShizukuAvailable.value = false
            _isShizukuGranted.value = false
            _activationState.value = ActivationState.ShizukuNotInstalled
            return
        }

        // Check binder BEFORE Wireless Debugging so USB-ADB and root-started Shizuku work cleanly.
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        _isShizukuAvailable.value = binderAlive
        if (!binderAlive) {
            _isShizukuGranted.value = false
            _activationState.value = if (!isWirelessDebuggingEnabled(context)) {
                ActivationState.WirelessDebuggingDisabled
            } else {
                ActivationState.ShizukuNotRunning
            }
            return
        }

        val hasPermission = hasShizukuPermission()
        _isShizukuGranted.value = hasPermission
        _activationState.value = if (hasPermission) {
            ActivationState.Activated
        } else {
            ActivationState.RequestingPermission
        }
    }

    fun isShizukuAppInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun requestPermission() {
        registerListeners()
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            _activationState.value = ActivationState.ShizukuNotRunning
            return
        }

        if (runCatching { Shizuku.isPreV11() }.getOrDefault(false)) {
            _activationState.value = ActivationState.Error("Shizuku version is too old. Please update Shizuku.")
            return
        }

        if (hasShizukuPermission()) {
            _isShizukuGranted.value = true
            _activationState.value = ActivationState.Activated
            return
        }

        if (runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)) {
            _activationState.value = ActivationState.PermissionDenied
            return
        }

        _activationState.value = ActivationState.RequestingPermission
        runCatching {
            Shizuku.requestPermission(REQUEST_CODE)
        }.onFailure { e ->
            Log.e(TAG, "Failed to request Shizuku permission", e)
            _activationState.value = ActivationState.Error("Failed to request permission: ${e.message}")
        }
    }

    fun onPermissionResult(requestCode: Int, grantResult: Int) {
        if (requestCode != REQUEST_CODE) return
        val granted = grantResult == PackageManager.PERMISSION_GRANTED
        _isShizukuGranted.value = granted
        _activationState.value = if (granted) {
            ActivationState.Activated
        } else {
            ActivationState.PermissionDenied
        }
    }

    fun isWirelessDebuggingEnabled(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1
            } else {
                true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read Wireless Debugging setting", e)
            false
        }
    }

    private fun hasShizukuPermission(): Boolean = runCatching {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
}
