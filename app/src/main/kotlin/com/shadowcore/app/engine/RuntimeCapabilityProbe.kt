package com.shadowcore.app.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.shadowcore.app.vm.VmCapabilityChecker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Snapshot of real full-OS virtualization prerequisites available on the current host device.
 */
data class RuntimeReadinessReport(
    val supportedAbis: List<String>,
    val hasAvfService: Boolean,
    val hasAvfBinary: Boolean,
    val hasManageVmPermission: Boolean,
    val hasKvmDevice: Boolean,
    val hasGunyahDevice: Boolean,
    val hasGenieZoneDevice: Boolean,
    val hasBinderDevice: Boolean,
    val guestRuntimeBinaries: List<String>,
    val hasNativeGuestRuntime: Boolean,
    val readyImageVersions: List<String>,
    val totalRamMb: Int,
    val availableRamMb: Int,
    val availableStorageMb: Long,
) {
    val canAttemptAvfVm: Boolean
        get() = hasAvfService && (hasAvfBinary || hasManageVmPermission)

    val canAttemptFullOsRootfs: Boolean
        get() = hasNativeGuestRuntime && readyImageVersions.isNotEmpty()

    val summaryLabel: String
        get() = when {
            canAttemptFullOsRootfs -> "Full-OS Rootfs Runtime Ready"
            canAttemptAvfVm && readyImageVersions.isNotEmpty() -> "AVF Ready (Custom VM)"
            hasAvfService && !hasManageVmPermission -> "AVF Detected (Permission Required)"
            hasNativeGuestRuntime -> "Runtime Found (Import ROM Image)"
            else -> "Preview / Sandbox Mode (Missing Runtime & ROM)"
        }

    val blockers: List<String>
        get() = buildList {
            if (!hasNativeGuestRuntime && !canAttemptAvfVm) {
                add("No native guest VM runtime bundled (libshadowvm.so / proot / qemu / crosvm).")
            }
            if (hasAvfService && !hasManageVmPermission) {
                add("MANAGE_VIRTUAL_MACHINE not granted (system API — requires ADB grant or Shizuku).")
            }
            if (readyImageVersions.isEmpty()) {
                add("No guest Android OS image installed yet (import or download a rootfs/system.img).")
            }
            if (!hasKvmDevice && !hasGunyahDevice && !hasGenieZoneDevice) {
                add("No raw hypervisor node (/dev/kvm, /dev/gunyah, /dev/gzvm) readable from app sandbox.")
            }
        }
}

/**
 * Probes host kernel nodes, AVF availability, bundled native runtimes, and installed guest images.
 */
@Singleton
class RuntimeCapabilityProbe @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val capabilityChecker: VmCapabilityChecker,
    private val imageManager: ImageManager,
) {
    private val candidateRuntimeNames = listOf(
        "libshadowvm.so",
        "libproot.so",
        "libqemu_arm.so",
        "libqemu-system-aarch64.so",
        "libcrosvm.so",
    )

    fun probe(): RuntimeReadinessReport {
        val nativeLibDir = context.applicationInfo.nativeLibraryDir?.let(::File)
        val userRuntimeDir = File(context.filesDir, "runtime")

        val foundBinaries = candidateRuntimeNames.filter { name ->
            (nativeLibDir != null && File(nativeLibDir, name).exists()) ||
                File(userRuntimeDir, name).exists()
        }

        val hasManageVm = ContextCompat.checkSelfPermission(
            context,
            AvfVmConfigBuilder.MANAGE_VM_PERMISSION
        ) == PackageManager.PERMISSION_GRANTED

        val report = capabilityChecker.capabilityReport

        return RuntimeReadinessReport(
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            hasAvfService = report.hasAvf,
            hasAvfBinary = File(AvfVmConfigBuilder.AVF_VM_BINARY).exists(),
            hasManageVmPermission = hasManageVm,
            hasKvmDevice = isReadableNode("/dev/kvm"),
            hasGunyahDevice = isReadableNode("/dev/gunyah"),
            hasGenieZoneDevice = isReadableNode("/dev/gzvm"),
            hasBinderDevice = File("/dev/binder").exists(),
            guestRuntimeBinaries = foundBinaries,
            hasNativeGuestRuntime = foundBinaries.isNotEmpty(),
            readyImageVersions = imageManager.getDownloadedImages(),
            totalRamMb = report.totalRamMb,
            availableRamMb = report.availableRamMb,
            availableStorageMb = report.availableStorageMb,
        )
    }

    private fun isReadableNode(path: String): Boolean = try {
        val node = File(path)
        node.exists() && node.canRead()
    } catch (_: SecurityException) {
        false
    }
}
