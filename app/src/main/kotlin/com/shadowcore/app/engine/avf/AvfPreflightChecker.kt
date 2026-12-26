package com.shadowcore.app.engine.avf

import com.shadowcore.app.domain.model.VeProfile
import com.shadowcore.app.engine.DiskImageFormat
import com.shadowcore.app.engine.RootfsInspection
import com.shadowcore.app.engine.RuntimeReadinessReport
import org.json.JSONObject

enum class PreflightStatus { PASS, WARN, FAIL }

data class PreflightCheckItem(
    val title: String,
    val status: PreflightStatus,
    val detail: String,
)

data class AvfPreflightReport(
    val checks: List<PreflightCheckItem>,
) {
    val canBoot: Boolean get() = checks.none { it.status == PreflightStatus.FAIL }
    val passCount: Int get() = checks.count { it.status == PreflightStatus.PASS }
    val failCount: Int get() = checks.count { it.status == PreflightStatus.FAIL }
    val warnCount: Int get() = checks.count { it.status == PreflightStatus.WARN }
}

/**
 * Pure-Kotlin pre-flight evaluator verifying all prerequisites before invoking
 * `/apex/com.android.virt/bin/vm run <vm_config.json>`.
 */
object AvfPreflightChecker {

    fun evaluate(
        profile: VeProfile,
        readiness: RuntimeReadinessReport?,
        inspection: RootfsInspection?,
        configJsonText: String?,
        isShizukuGranted: Boolean,
    ): AvfPreflightReport {
        val checks = mutableListOf<PreflightCheckItem>()

        // 1. AVF service & binary
        val hasAvf = readiness?.hasAvfService == true
        val hasBinary = readiness?.hasAvfBinary == true
        checks += when {
            hasAvf && hasBinary -> PreflightCheckItem("AVF Subsystem", PreflightStatus.PASS, "VirtualMachineManager & /apex/com.android.virt/bin/vm present")
            hasAvf -> PreflightCheckItem("AVF Subsystem", PreflightStatus.WARN, "VirtualMachineManager detected, but /apex/com.android.virt/bin/vm not readable from app sandbox")
            else -> PreflightCheckItem("AVF Subsystem", PreflightStatus.FAIL, "AVF is not available on this device")
        }

        // 2. Privilege (Shizuku or MANAGE_VIRTUAL_MACHINE)
        val hasPerm = readiness?.hasManageVmPermission == true
        checks += when {
            hasPerm -> PreflightCheckItem("VM Permission", PreflightStatus.PASS, "MANAGE_VIRTUAL_MACHINE granted")
            isShizukuGranted -> PreflightCheckItem("VM Permission", PreflightStatus.WARN, "Shizuku granted — can run vm binary or grant MANAGE_VIRTUAL_MACHINE")
            else -> PreflightCheckItem("VM Permission", PreflightStatus.FAIL, "Grant Shizuku access or run adb shell pm grant … MANAGE_VIRTUAL_MACHINE")
        }

        // 3. Disk image format
        checks += when {
            inspection == null || !inspection.isReadyForBoot ->
                PreflightCheckItem("Guest Disk Image", PreflightStatus.FAIL, "No Android ${profile.androidVersion.versionNumber} image installed")
            inspection.diskImageFormat == DiskImageFormat.ANDROID_SPARSE ->
                PreflightCheckItem("Guest Disk Image", PreflightStatus.FAIL, "Image is Android sparse format — convert with simg2img before AVF boot")
            inspection.isRawVmImage ->
                PreflightCheckItem("Guest Disk Image", PreflightStatus.PASS, "${inspection.diskImageFormat?.label ?: "Disk image"} (${inspection.sizeMb} MB)")
            inspection.isValidAndroidRootfs ->
                PreflightCheckItem("Guest Disk Image", PreflightStatus.WARN, "Extracted rootfs (${inspection.sizeMb} MB) — suited for userspace container runtime, not raw AVF disk")
            else ->
                PreflightCheckItem("Guest Disk Image", PreflightStatus.FAIL, "Incomplete image")
        }

        // 4. vm_config.json validity
        checks += if (configJsonText.isNullOrBlank()) {
            PreflightCheckItem("VM Config JSON", PreflightStatus.WARN, "Not generated yet (created automatically on Start)")
        } else {
            runCatching {
                val obj = JSONObject(configJsonText)
                val mem = obj.optInt("memory_mib", 0)
                val disks = obj.optJSONArray("disks")
                if (mem >= 512 && disks != null && disks.length() > 0) {
                    PreflightCheckItem("VM Config JSON", PreflightStatus.PASS, "Valid JSON (memory=${mem}MB, net=${obj.optBoolean("network", true)})")
                } else {
                    PreflightCheckItem("VM Config JSON", PreflightStatus.FAIL, "Config missing memory_mib or disks entry")
                }
            }.getOrElse { err ->
                PreflightCheckItem("VM Config JSON", PreflightStatus.FAIL, "Invalid JSON: ${err.message}")
            }
        }

        // 5. Host RAM headroom
        val totalRam = readiness?.totalRamMb ?: 0
        checks += when {
            totalRam <= 0 -> PreflightCheckItem("Host RAM", PreflightStatus.WARN, "Host RAM unknown")
            profile.allocatedRamMb > (totalRam * 0.65f) ->
                PreflightCheckItem("Host RAM", PreflightStatus.WARN, "Allocating ${profile.allocatedRamMb}MB exceeds 65% of ${totalRam}MB host RAM")
            else ->
                PreflightCheckItem("Host RAM", PreflightStatus.PASS, "${profile.allocatedRamMb}MB allocated within ${totalRam}MB host RAM")
        }

        // 6. Free storage check
        val freeStorage = readiness?.availableStorageMb ?: 0L
        checks += when {
            freeStorage <= 0L -> PreflightCheckItem("Free Storage", PreflightStatus.WARN, "Free storage unknown")
            freeStorage < 1024L -> PreflightCheckItem("Free Storage", PreflightStatus.FAIL, "Less than 1 GB free storage remaining")
            profile.allocatedStorageMb.toLong() > freeStorage ->
                PreflightCheckItem("Free Storage", PreflightStatus.WARN, "Quota (${profile.allocatedStorageMb / 1024}GB) exceeds free space (${freeStorage / 1024}GB)")
            else ->
                PreflightCheckItem("Free Storage", PreflightStatus.PASS, "${freeStorage / 1024}GB free")
        }

        return AvfPreflightReport(checks)
    }
}
