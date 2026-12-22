package com.shadowcore.app.engine

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fallback [ContainerEngine] used when no real virtualization SDK (e.g., BlackBox)
 * is bundled in the build.
 *
 * Clearly identifies itself as a sandbox demo backend:
 * - Simulates boot/stop transitions so the UI and lifecycle can be tested end-to-end
 * - Validates and persists installed APK metadata, copied APKs, and icons per `veId`
 *   under internal storage so entries survive app restarts
 * - Reports honestly when real app execution is unavailable
 */
@Singleton
class StubContainerEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : ContainerEngine {

    companion object {
        private const val TAG = "StubContainerEngine"
        private const val STORAGE_DIR = "stub_containers"
        private const val MANIFEST_FILE = "apps.json"
        private const val APKS_DIR = "apks"
    }

    override val engineName: String = "Sandbox Demo Mode (No Engine AAR)"
    override val isRealVirtualization: Boolean = false

    private val runningContainers = ConcurrentHashMap.newKeySet<String>()
    private val storageRoot: File by lazy {
        File(context.filesDir, STORAGE_DIR).apply { mkdirs() }
    }

    override fun boot(veId: String, imagePath: String): Flow<BootEvent> = flow {
        Log.i(TAG, "Demo boot for container $veId (imagePath=$imagePath)")

        emit(BootEvent.Initializing)
        delay(400)

        emit(BootEvent.LoadingFramework)
        delay(600)

        emit(BootEvent.StartingServices)
        delay(450)

        containerDir(veId).mkdirs()
        runningContainers.add(veId)
        emit(BootEvent.Ready)
        Log.i(TAG, "Demo container $veId ready")
    }.flowOn(Dispatchers.IO)

    override suspend fun stop(veId: String) {
        Log.i(TAG, "Stopping demo container $veId")
        runningContainers.remove(veId)
    }

    override fun isRunning(veId: String): Boolean = veId in runningContainers

    override suspend fun installApp(veId: String, apkPath: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val sourceApk = File(apkPath)
                require(sourceApk.exists() && sourceApk.length() > 0L) {
                    "APK file is missing or empty."
                }

                val pm = context.packageManager
                val packageInfo = pm.getPackageArchiveInfo(sourceApk.absolutePath, 0)
                    ?: throw IllegalArgumentException("Selected file is not a valid Android APK.")

                val packageName = packageInfo.packageName
                    ?: throw IllegalArgumentException("APK manifest is missing a package name.")

                val appLabel = runCatching {
                    packageInfo.applicationInfo?.let { info ->
                        info.sourceDir = sourceApk.absolutePath
                        info.publicSourceDir = sourceApk.absolutePath
                        info.loadLabel(pm).toString()
                    }
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: packageName

                val versionName = packageInfo.versionName ?: "1.0.0"

                val apksDir = File(containerDir(veId), APKS_DIR).apply { mkdirs() }
                val storedApk = File(apksDir, "$packageName.apk")
                sourceApk.copyTo(storedApk, overwrite = true)

                val records = loadStoredApps(veId).toMutableList()
                records.removeAll { it.packageName == packageName }
                records.add(
                    StoredAppRecord(
                        packageName = packageName,
                        appName = appLabel,
                        versionName = versionName,
                        apkPath = storedApk.absolutePath,
                    )
                )
                saveStoredApps(veId, records)

                Log.i(TAG, "Persisted demo APK $appLabel ($packageName) v$versionName in $veId")
                packageName
            }
        }

    override suspend fun uninstallApp(veId: String, packageName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val records = loadStoredApps(veId).toMutableList()
                val removed = records.filter { it.packageName == packageName }
                records.removeAll { it.packageName == packageName }
                removed.forEach { record ->
                    File(record.apkPath).takeIf { it.exists() }?.delete()
                }
                saveStoredApps(veId, records)
                Unit
            }
        }

    override suspend fun listInstalledApps(veId: String): List<InstalledApp> =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val systemApps = defaultSystemApps()
            val userApps = loadStoredApps(veId).map { record ->
                InstalledApp(
                    packageName = record.packageName,
                    appName = record.appName,
                    icon = loadApkIcon(pm, record.apkPath),
                    versionName = record.versionName,
                )
            }
            systemApps + userApps
        }

    override suspend fun launchApp(veId: String, packageName: String): Result<Unit> {
        return Result.failure(
            UnsupportedOperationException(
                "Sandbox Demo Mode cannot execute $packageName. Build & link BlackBox (BCore) in Phase B to launch real apps."
            )
        )
    }

    override suspend fun repair(veId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            // Re-verify persisted records and drop entries whose APK files disappeared
            val validRecords = loadStoredApps(veId).filter { File(it.apkPath).exists() }
            saveStoredApps(veId, validRecords)
            Unit
        }
    }

    override suspend fun deleteContainerData(veId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                runningContainers.remove(veId)
                val dir = containerDir(veId)
                if (dir.exists()) {
                    dir.deleteRecursively()
                }
                Unit
            }
        }

    // ── Private helpers ───────────────────────────────────────────────────

    private data class StoredAppRecord(
        val packageName: String,
        val appName: String,
        val versionName: String,
        val apkPath: String,
    )

    private fun containerDir(veId: String): File {
        val safeId = veId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(storageRoot, safeId)
    }

    private fun manifestFile(veId: String): File = File(containerDir(veId), MANIFEST_FILE)

    private fun loadStoredApps(veId: String): List<StoredAppRecord> {
        val file = manifestFile(veId)
        if (!file.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText())
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        StoredAppRecord(
                            packageName = obj.getString("packageName"),
                            appName = obj.getString("appName"),
                            versionName = obj.optString("versionName", ""),
                            apkPath = obj.getString("apkPath"),
                        )
                    )
                }
            }
        }.onFailure { e ->
            Log.w(TAG, "Failed to read stored apps for $veId", e)
        }.getOrDefault(emptyList())
    }

    private fun saveStoredApps(veId: String, records: List<StoredAppRecord>) {
        val dir = containerDir(veId).apply { mkdirs() }
        val array = JSONArray()
        records.forEach { record ->
            array.put(
                JSONObject()
                    .put("packageName", record.packageName)
                    .put("appName", record.appName)
                    .put("versionName", record.versionName)
                    .put("apkPath", record.apkPath)
            )
        }
        File(dir, MANIFEST_FILE).writeText(array.toString())
    }

    private fun loadApkIcon(pm: PackageManager, apkPath: String): Drawable? {
        val apkFile = File(apkPath)
        if (!apkFile.exists()) return null
        return runCatching {
            val info = pm.getPackageArchiveInfo(apkFile.absolutePath, 0) ?: return null
            val appInfo = info.applicationInfo ?: return null
            appInfo.sourceDir = apkFile.absolutePath
            appInfo.publicSourceDir = apkFile.absolutePath
            appInfo.loadIcon(pm)
        }.getOrNull()
    }

    private fun defaultSystemApps(): List<InstalledApp> = listOf(
        InstalledApp("com.android.settings", "Settings", null, "Demo"),
        InstalledApp("com.android.calculator2", "Calculator", null, "Demo"),
        InstalledApp("com.android.contacts", "Contacts", null, "Demo"),
        InstalledApp("com.android.deskclock", "Clock", null, "Demo"),
    )
}
