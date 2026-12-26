package com.shadowcore.app.engine.avf

import com.shadowcore.app.domain.model.AndroidVersion
import com.shadowcore.app.domain.model.VeCategory
import com.shadowcore.app.domain.model.VeProfile
import com.shadowcore.app.engine.DiskImageFormat
import com.shadowcore.app.engine.RootfsInspection
import com.shadowcore.app.engine.RuntimeReadinessReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AvfPreflightCheckerTest {

    private val profile = VeProfile(
        id = "ve-1",
        name = "AVF Test",
        androidVersion = AndroidVersion.VANILLA_ICE_CREAM_15,
        category = VeCategory.PERSONAL,
        allocatedRamMb = 2048,
        allocatedStorageMb = 8192,
    )

    private val readyHost = RuntimeReadinessReport(
        supportedAbis = listOf("arm64-v8a"),
        hasAvfService = true,
        hasAvfBinary = true,
        hasManageVmPermission = true,
        hasKvmDevice = false,
        hasGunyahDevice = true,
        hasGenieZoneDevice = false,
        hasBinderDevice = true,
        guestRuntimeBinaries = emptyList(),
        hasNativeGuestRuntime = false,
        readyImageVersions = listOf("15"),
        totalRamMb = 12000,
        availableRamMb = 6000,
        availableStorageMb = 40000L,
    )

    @Test
    fun evaluate_passesWithValidRawExt4AndConfig() {
        val inspection = RootfsInspection(
            rootDir = File("/tmp/15"),
            isValidAndroidRootfs = false,
            isRawVmImage = true,
            androidRelease = null,
            sdkLevel = null,
            cpuAbi = null,
            buildDisplayId = null,
            sizeBytes = 500L * 1024 * 1024,
            missingComponents = emptyList(),
            diskImageFormat = DiskImageFormat.RAW_EXT4,
        )
        val cfg = """{"memory_mib":2048,"network":true,"disks":[{"image":"/tmp/15/system.img"}]}"""

        val report = AvfPreflightChecker.evaluate(profile, readyHost, inspection, cfg, isShizukuGranted = true)
        assertTrue(report.canBoot)
        assertEquals(0, report.failCount)
        assertEquals(6, report.passCount)
    }

    @Test
    fun evaluate_failsOnSparseImageAndMissingPermission() {
        val sparseInspection = RootfsInspection(
            rootDir = File("/tmp/15"),
            isValidAndroidRootfs = false,
            isRawVmImage = true,
            androidRelease = null,
            sdkLevel = null,
            cpuAbi = null,
            buildDisplayId = null,
            sizeBytes = 1024L,
            missingComponents = emptyList(),
            diskImageFormat = DiskImageFormat.ANDROID_SPARSE,
        )
        val ungrantedHost = readyHost.copy(hasManageVmPermission = false)

        val report = AvfPreflightChecker.evaluate(profile, ungrantedHost, sparseInspection, "{bad", isShizukuGranted = false)
        assertFalse(report.canBoot)
        assertTrue(report.checks.any { it.title == "VM Permission" && it.status == PreflightStatus.FAIL })
        assertTrue(report.checks.any { it.title == "Guest Disk Image" && it.detail.contains("simg2img") })
        assertTrue(report.checks.any { it.title == "VM Config JSON" && it.status == PreflightStatus.FAIL })
    }
}
