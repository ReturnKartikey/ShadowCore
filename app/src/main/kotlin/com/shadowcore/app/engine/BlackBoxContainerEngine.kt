package com.shadowcore.app.engine

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [ContainerEngine] implementation backed by BlackBoxCore (via reflection until
 * the typed `BCore` AAR adapter is wired in Phase B).
 *
 * Maps each ShadowCore `veId` to a persistent, unique BlackBox `userId` so
 * separate virtual environments remain isolated from one another.
 */
@Singleton
class BlackBoxContainerEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : ContainerEngine {

    companion object {
        private const val TAG = "BlackBoxEngine"
        private const val BLACKBOX_CORE_CLASS = "top.niunaijun.blackbox.BlackBoxCore"
        private const val USER_MAP_FILE = "blackbox_user_map.json"

        fun isAvailable(): Boolean {
            return try {
                Class.forName(BLACKBOX_CORE_CLASS)
                true
            } catch (_: ClassNotFoundException) {
                false
            }
        }
    }

    override val engineName: String = "BlackBox Native Virtualization"
    override val isRealVirtualization: Boolean = true

    private val coreInstance: Any? by lazy {
        try {
            val coreClass = Class.forName(BLACKBOX_CORE_CLASS)
            val getMethod = coreClass.getMethod("get")
            getMethod.invoke(null)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get BlackBoxCore instance", e)
            null
        }
    }

    private val bootedContainers = ConcurrentHashMap.newKeySet<String>()
    private val userMapLock = Any()
    private val userMapFile: File by lazy { File(context.filesDir, USER_MAP_FILE) }

    override fun boot(veId: String, imagePath: String): Flow<BootEvent> = flow {
        Log.i(TAG, "Booting container $veId (BlackBox engine, userId=${getOrAssignUserId(veId)})")

        if (coreInstance == null) {
            emit(BootEvent.Error("BlackBox SDK not available. Link the BCore AAR first."))
            return@flow
        }

        try {
            emit(BootEvent.Initializing)
            delay(250)

            emit(BootEvent.LoadingFramework)
            // BlackBox hooks are installed during Application.attachBaseContext().
            delay(300)

            emit(BootEvent.StartingServices)
            // Ensure virtual user exists if supported by this BlackBox fork
            getOrAssignUserId(veId)
            delay(250)

            bootedContainers.add(veId)
            emit(BootEvent.Ready)
            Log.i(TAG, "Container $veId booted successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Boot failed for container $veId", e)
            emit(BootEvent.Error("Boot failed: ${e.message}", e))
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun stop(veId: String) {
        val userId = getOrAssignUserId(veId)
        Log.i(TAG, "Stopping container $veId (userId=$userId)")
        withContext(Dispatchers.IO) {
            try {
                val apps = listInstalledApps(veId)
                apps.forEach { app ->
                    invokeVoid("killProcess", app.packageName, userId)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error killing processes during stop for $veId", e)
            }
        }
        bootedContainers.remove(veId)
    }

    override fun isRunning(veId: String): Boolean = veId in bootedContainers

    override suspend fun installApp(veId: String, apkPath: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val apkFile = File(apkPath)
                if (!apkFile.exists()) {
                    return@withContext Result.failure(
                        IllegalArgumentException("APK file not found: $apkPath")
                    )
                }

                val userId = getOrAssignUserId(veId)
                Log.i(TAG, "Installing APK: $apkPath into container $veId (userId=$userId)")

                val result = invoke(
                    "installPackageAsUser",
                    arrayOf(File::class.java, Int::class.javaPrimitiveType!!),
                    apkFile, userId
                ) ?: return@withContext Result.failure(Exception("BlackBoxCore returned null"))

                val successField = result.javaClass.getField("success")
                val success = successField.getBoolean(result)

                if (success) {
                    val pkgField = result.javaClass.getField("packageName")
                    val packageName = pkgField.get(result) as? String ?: "unknown"
                    Log.i(TAG, "Installed successfully: $packageName (userId=$userId)")
                    Result.success(packageName)
                } else {
                    val msgField = result.javaClass.getField("msg")
                    val msg = msgField.get(result) as? String ?: "Unknown error"
                    Log.e(TAG, "Install failed: $msg")
                    Result.failure(Exception("Install failed: $msg"))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Install exception", e)
                Result.failure(e)
            }
        }

    override suspend fun uninstallApp(veId: String, packageName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val userId = getOrAssignUserId(veId)
                Log.i(TAG, "Uninstalling $packageName from container $veId (userId=$userId)")
                invokeVoid(
                    "uninstallPackageAsUser",
                    arrayOf(String::class.java, Int::class.javaPrimitiveType!!),
                    packageName, userId
                )
                Result.success(Unit)
            } catch (e: Exception) {
                Log.e(TAG, "Uninstall failed", e)
                Result.failure(e)
            }
        }

    override suspend fun listInstalledApps(veId: String): List<InstalledApp> =
        withContext(Dispatchers.IO) {
            try {
                val userId = getOrAssignUserId(veId)
                @Suppress("UNCHECKED_CAST")
                val appInfoList = invoke(
                    "getInstalledApplications",
                    arrayOf(Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!),
                    0, userId
                ) as? List<ApplicationInfo> ?: emptyList()

                appInfoList.map { info ->
                    val versionName = fetchVersionName(info.packageName, userId)
                    InstalledApp(
                        packageName = info.packageName,
                        appName = runCatching { info.loadLabel(context.packageManager).toString() }
                            .getOrDefault(info.packageName),
                        icon = runCatching { info.loadIcon(context.packageManager) }.getOrNull(),
                        versionName = versionName,
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "listInstalledApps failed", e)
                emptyList()
            }
        }

    override suspend fun launchApp(veId: String, packageName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val userId = getOrAssignUserId(veId)
                Log.i(TAG, "Launching app: $packageName (userId=$userId)")
                val result = invoke(
                    "launchApk",
                    arrayOf(String::class.java, Int::class.javaPrimitiveType!!),
                    packageName, userId
                )
                val launched = when (result) {
                    is Boolean -> result
                    null -> false
                    else -> true
                }
                if (launched) {
                    Result.success(Unit)
                } else {
                    Result.failure(IllegalStateException("BlackBox failed to launch $packageName"))
                }
            } catch (e: Exception) {
                Log.e(TAG, "launchApp failed for $packageName", e)
                Result.failure(e)
            }
        }

    override suspend fun deleteContainerData(veId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val userId = getAssignedUserId(veId) ?: return@runCatching Unit
                runCatching {
                    invokeVoid(
                        "deleteUser",
                        arrayOf(Int::class.javaPrimitiveType!!),
                        userId
                    )
                }
                removeUserMapping(veId)
                bootedContainers.remove(veId)
                Unit
            }
        }

    fun isInstalled(veId: String, packageName: String): Boolean {
        return try {
            val userId = getOrAssignUserId(veId)
            invoke(
                "isInstalled",
                arrayOf(String::class.java, Int::class.javaPrimitiveType!!),
                packageName, userId
            ) as? Boolean ?: false
        } catch (_: Exception) {
            false
        }
    }

    // ── Per-VE userId persistence ─────────────────────────────────────────

    private fun getAssignedUserId(veId: String): Int? = synchronized(userMapLock) {
        val map = loadUserMap()
        if (map.has(veId)) map.getInt(veId) else null
    }

    private fun getOrAssignUserId(veId: String): Int = synchronized(userMapLock) {
        val map = loadUserMap()
        if (map.has(veId)) {
            return map.getInt(veId)
        }
        val usedIds = buildSet {
            val keys = map.keys()
            while (keys.hasNext()) {
                add(map.getInt(keys.next()))
            }
        }
        var candidate = 0
        while (candidate in usedIds) candidate++
        map.put(veId, candidate)
        saveUserMap(map)
        candidate
    }

    private fun removeUserMapping(veId: String) = synchronized(userMapLock) {
        val map = loadUserMap()
        if (map.has(veId)) {
            map.remove(veId)
            saveUserMap(map)
        }
    }

    private fun loadUserMap(): JSONObject {
        if (!userMapFile.exists()) return JSONObject()
        return runCatching { JSONObject(userMapFile.readText()) }.getOrDefault(JSONObject())
    }

    private fun saveUserMap(map: JSONObject) {
        userMapFile.parentFile?.mkdirs()
        userMapFile.writeText(map.toString())
    }

    // ── Reflection helpers ────────────────────────────────────────────────

    private fun fetchVersionName(packageName: String, userId: Int): String {
        return runCatching {
            val pkgInfo = invoke(
                "getPackageInfo",
                arrayOf(String::class.java, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!),
                packageName, 0, userId
            ) as? PackageInfo
            pkgInfo?.versionName.orEmpty()
        }.getOrDefault("")
    }

    private fun invoke(
        methodName: String,
        paramTypes: Array<Class<*>> = emptyArray(),
        vararg args: Any?,
    ): Any? {
        val core = coreInstance ?: throw IllegalStateException("BlackBoxCore not initialized")
        val method = core.javaClass.getMethod(methodName, *paramTypes)
        return method.invoke(core, *args)
    }

    private fun invokeVoid(
        methodName: String,
        paramTypes: Array<Class<*>> = emptyArray(),
        vararg args: Any?,
    ) {
        invoke(methodName, paramTypes, *args)
    }

    private fun invokeVoid(methodName: String, stringArg: String, intArg: Int) {
        invokeVoid(
            methodName,
            arrayOf(String::class.java, Int::class.javaPrimitiveType!!),
            stringArg, intArg
        )
    }
}
