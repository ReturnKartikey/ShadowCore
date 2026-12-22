package com.shadowcore.app.engine

import com.shadowcore.app.domain.model.VeProfile
import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds Android Virtualization Framework (AVF) custom VM configs compatible with
 * `/apex/com.android.virt/bin/vm run <config.json>`.
 *
 * Also documents the exact privilege grant commands needed on Android 14–16 devices.
 */
object AvfVmConfigBuilder {

    const val AVF_VM_BINARY = "/apex/com.android.virt/bin/vm"
    const val MANAGE_VM_PERMISSION = "android.permission.MANAGE_VIRTUAL_MACHINE"

    fun buildConfigJson(
        profile: VeProfile,
        diskImagePath: String,
        kernelPath: String? = null,
        initrdPath: String? = null,
        cpuCount: Int = 2,
        isProtected: Boolean = false,
    ): JSONObject {
        val safeCpus = cpuCount.coerceIn(1, 8)
        val safeRamMb = profile.allocatedRamMb.coerceIn(512, 8192)

        val disks = JSONArray().apply {
            put(
                JSONObject()
                    .put("image", diskImagePath)
                    .put("writable", true)
            )
        }

        val root = JSONObject()
            .put("name", sanitizeVmName(profile.name, profile.id))
            .put("memory_mib", safeRamMb)
            .put("cpu_topology", "one_to_one")
            .put("num_cpus", safeCpus)
            .put("protected", isProtected)
            .put("disks", disks)
            .put("network", !profile.isNetworkIsolated)
            .put(
                "shadowcore_meta",
                JSONObject()
                    .put("ve_id", profile.id)
                    .put("android_version", profile.androidVersion.versionNumber)
                    .put("api_level", profile.androidVersion.apiLevel)
                    .put("storage_quota_mb", profile.allocatedStorageMb)
                    .put("network_isolated", profile.isNetworkIsolated)
                    .put("guest_root_enabled", profile.hasRootAccess)
            )

        if (!kernelPath.isNullOrBlank()) {
            root.put("kernel", kernelPath)
        }
        if (!initrdPath.isNullOrBlank()) {
            root.put("initrd", initrdPath)
        }

        return root
    }

    fun buildLaunchCommand(configPath: String): String =
        "$AVF_VM_BINARY run $configPath"

    fun buildAdbGrantCommand(applicationId: String): String =
        "adb shell pm grant $applicationId $MANAGE_VM_PERMISSION"

    private fun sanitizeVmName(name: String, fallbackId: String): String {
        val cleaned = name.lowercase().replace(Regex("[^a-z0-9_-]+"), "_").trim('_')
        return if (cleaned.isNotEmpty()) cleaned.take(32) else "ve_${fallbackId.take(8)}"
    }
}
