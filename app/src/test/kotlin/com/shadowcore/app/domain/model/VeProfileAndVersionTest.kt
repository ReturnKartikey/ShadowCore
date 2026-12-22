package com.shadowcore.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VeProfileAndVersionTest {

    @Test
    fun androidVersion_versionNumberMatchesExpected() {
        assertEquals("9", AndroidVersion.PIE_9.versionNumber)
        assertEquals("11", AndroidVersion.R_11.versionNumber)
        assertEquals("13", AndroidVersion.TIRAMISU_13.versionNumber)
        assertEquals("15", AndroidVersion.VANILLA_ICE_CREAM_15.versionNumber)
    }

    @Test
    fun veProfile_usagePercentagesHandleZeroAndNormalValues() {
        val zeroProfile = VeProfile(
            id = "ve-0",
            name = "Empty",
            androidVersion = AndroidVersion.R_11,
            category = VeCategory.PERSONAL,
            allocatedRamMb = 0,
            allocatedStorageMb = 0,
            usedRamMb = 100,
            usedStorageMb = 500,
        )
        assertEquals(0f, zeroProfile.ramUsagePercent, 0.0001f)
        assertEquals(0f, zeroProfile.storageUsagePercent, 0.0001f)

        val activeProfile = VeProfile(
            id = "ve-1",
            name = "Work",
            androidVersion = AndroidVersion.VANILLA_ICE_CREAM_15,
            category = VeCategory.WORK,
            allocatedRamMb = 2048,
            allocatedStorageMb = 8192,
            usedRamMb = 512,
            usedStorageMb = 2048,
        )
        assertEquals(0.25f, activeProfile.ramUsagePercent, 0.0001f)
        assertEquals(0.25f, activeProfile.storageUsagePercent, 0.0001f)
        assertEquals(8f, activeProfile.allocatedStorageGb, 0.0001f)
        assertEquals(2f, activeProfile.usedStorageGb, 0.0001f)
    }

    @Test
    fun veState_transitionGuardsAreConsistent() {
        assertTrue(VeState.Stopped.canStart)
        assertFalse(VeState.Stopped.canStop)
        assertFalse(VeState.Stopped.canPause)

        assertFalse(VeState.Running.canStart)
        assertTrue(VeState.Running.canStop)
        assertTrue(VeState.Running.canPause)
        assertTrue(VeState.Running.isActive)

        assertTrue(VeState.Error("boom").canStart)
        assertFalse(VeState.Error("boom").canStop)
        assertFalse(VeState.Error("boom").isActive)
    }
}
