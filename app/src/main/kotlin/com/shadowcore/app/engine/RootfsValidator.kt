package com.shadowcore.app.engine

import java.io.File

/**
 * Result of inspecting an extracted Android guest rootfs directory or raw VM image.
 */
data class RootfsInspection(
    val rootDir: File,
    val isValidAndroidRootfs: Boolean,
    val isRawVmImage: Boolean,
    val androidRelease: String?,
    val sdkLevel: Int?,
    val cpuAbi: String?,
    val buildDisplayId: String?,
    val sizeBytes: Long,
    val missingComponents: List<String>,
    val diskImageFormat: DiskImageFormat? = null,
) {
    val isReadyForBoot: Boolean get() = isValidAndroidRootfs || isRawVmImage
    val sizeMb: Long get() = sizeBytes / (1024L * 1024L)
}

/**
 * Validates guest Android OS rootfs directories and parses `build.prop` metadata.
 *
 * Supports both:
 * 1. Full Android container rootfs layout (`init`, `system/build.prop`, `system/framework`, `system/bin/app_process*`)
 * 2. AVF / QEMU raw VM disk image layout (`system.img`, `rootfs.img`, `rootfs.qcow2`, or `kernel`)
 */
object RootfsValidator {

    private val RAW_IMAGE_NAMES = setOf(
        "system.img",
        "rootfs.img",
        "rootfs.qcow2",
        "android.img",
        "vm_disk.img",
    )

    fun inspect(dir: File): RootfsInspection {
        if (!dir.exists() || !dir.isDirectory) {
            return RootfsInspection(
                rootDir = dir,
                isValidAndroidRootfs = false,
                isRawVmImage = false,
                androidRelease = null,
                sdkLevel = null,
                cpuAbi = null,
                buildDisplayId = null,
                sizeBytes = 0L,
                missingComponents = listOf("Image directory does not exist"),
            )
        }

        val sizeBytes = calculateDirectorySizeBytes(dir)
        val rawImageFile = dir.listFiles()?.firstOrNull { file ->
            file.isFile && file.length() > 0L && file.name.lowercase() in RAW_IMAGE_NAMES
        }
        val hasRawImage = rawImageFile != null
        val detectedFormat = rawImageFile?.let { DiskImageFormatDetector.detect(it) }

        val buildPropFile = sequenceOf(
            File(dir, "system/build.prop"),
            File(dir, "system/system/build.prop"),
            File(dir, "build.prop"),
        ).firstOrNull { it.isFile }

        val props = if (buildPropFile != null) parseBuildProp(buildPropFile) else emptyMap()

        val missing = mutableListOf<String>()
        if (buildPropFile == null) {
            missing.add("system/build.prop")
        }

        val hasInit = File(dir, "init").exists() ||
            File(dir, "system/bin/init").exists() ||
            File(dir, "system/system/bin/init").exists()
        if (!hasInit) {
            missing.add("init binary")
        }

        val hasAppProcess = File(dir, "system/bin/app_process64").exists() ||
            File(dir, "system/bin/app_process").exists() ||
            File(dir, "system/system/bin/app_process64").exists() ||
            File(dir, "system/system/bin/app_process").exists()
        if (!hasAppProcess) {
            missing.add("system/bin/app_process")
        }

        val hasFramework = File(dir, "system/framework").isDirectory ||
            File(dir, "system/system/framework").isDirectory
        if (!hasFramework) {
            missing.add("system/framework")
        }

        val validRootfs = missing.isEmpty()

        return RootfsInspection(
            rootDir = dir,
            isValidAndroidRootfs = validRootfs,
            isRawVmImage = hasRawImage,
            androidRelease = props["ro.build.version.release"] ?: props["ro.system.build.version.release"],
            sdkLevel = (props["ro.build.version.sdk"] ?: props["ro.system.build.version.sdk"])?.toIntOrNull(),
            cpuAbi = props["ro.product.cpu.abi"] ?: props["ro.system.product.cpu.abilist"]?.substringBefore(","),
            buildDisplayId = props["ro.build.display.id"] ?: props["ro.system.build.id"],
            sizeBytes = sizeBytes,
            missingComponents = if (hasRawImage && !validRootfs) emptyList() else missing,
            diskImageFormat = detectedFormat,
        )
    }

    fun parseBuildProp(file: File): Map<String, String> =
        if (!file.isFile) emptyMap() else parseBuildPropText(file.readText())

    fun parseBuildPropText(content: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val eqIndex = line.indexOf('=')
            if (eqIndex <= 0) return@forEach
            val key = line.substring(0, eqIndex).trim()
            val value = line.substring(eqIndex + 1).trim()
            if (key.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    fun calculateDirectorySizeBytes(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        dir.listFiles()?.forEach { child ->
            total += if (child.isDirectory) calculateDirectorySizeBytes(child) else child.length()
        }
        return total
    }
}
