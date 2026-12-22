package com.shadowcore.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeReadinessReportTest {

    @Test
    fun report_identifiesAvfPermissionBlockerClearly() {
        val report = RuntimeReadinessReport(
            supportedAbis = listOf("arm64-v8a"),
            hasAvfService = true,
            hasAvfBinary = true,
            hasManageVmPermission = false,
            hasKvmDevice = false,
            hasGunyahDevice = false,
            hasGenieZoneDevice = false,
            hasBinderDevice = true,
            guestRuntimeBinaries = emptyList(),
            hasNativeGuestRuntime = false,
            readyImageVersions = emptyList(),
            totalRamMb = 12000,
            availableRamMb = 5000,
            availableStorageMb = 40000L,
        )

        assertEquals("AVF Detected (Permission Required)", report.summaryLabel)
        assertTrue(report.blockers.any { it.contains("MANAGE_VIRTUAL_MACHINE") })
        assertTrue(report.blockers.any { it.contains("No guest Android OS image") })
    }

    @Test
    fun report_identifiesReadyFullOsRootfs() {
        val report = RuntimeReadinessReport(
            supportedAbis = listOf("arm64-v8a"),
            hasAvfService = false,
            hasAvfBinary = false,
            hasManageVmPermission = false,
            hasKvmDevice = false,
            hasGunyahDevice = false,
            hasGenieZoneDevice = false,
            hasBinderDevice = true,
            guestRuntimeBinaries = listOf("libshadowvm.so"),
            hasNativeGuestRuntime = true,
            readyImageVersions = listOf("13"),
            totalRamMb = 12000,
            availableRamMb = 5000,
            availableStorageMb = 40000L,
        )

        assertEquals("Full-OS Rootfs Runtime Ready", report.summaryLabel)
        assertTrue(report.canAttemptFullOsRootfs)
    }
}
