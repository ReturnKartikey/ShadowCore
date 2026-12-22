package com.shadowcore.app.engine

import com.shadowcore.app.domain.model.AndroidVersion
import com.shadowcore.app.domain.model.VeCategory
import com.shadowcore.app.domain.model.VeProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvfVmConfigBuilderTest {

    @Test
    fun buildConfigJson_respectsIsolationRootAndClampsResources() {
        val profile = VeProfile(
            id = "ve-abc-123",
            name = "Offline Lab!!",
            androidVersion = AndroidVersion.TIRAMISU_13,
            category = VeCategory.PRIVACY,
            allocatedRamMb = 16384, // Should clamp to 8192
            allocatedStorageMb = 8192,
            isNetworkIsolated = true,
            hasRootAccess = true,
        )

        val json = AvfVmConfigBuilder.buildConfigJson(
            profile = profile,
            diskImagePath = "/data/files/images/13/system.img",
            kernelPath = "/data/files/images/13/kernel",
            cpuCount = 16, // Should clamp to 8
        )

        assertEquals("offline_lab", json.getString("name"))
        assertEquals(8192, json.getInt("memory_mib"))
        assertEquals(8, json.getInt("num_cpus"))
        assertFalse(json.getBoolean("network"))
        assertEquals("/data/files/images/13/kernel", json.getString("kernel"))
        assertTrue(json.getJSONObject("shadowcore_meta").getBoolean("guest_root_enabled"))
        assertEquals(33, json.getJSONObject("shadowcore_meta").getInt("api_level"))
    }

    @Test
    fun buildAdbGrantCommand_formatsExpectedPermission() {
        val cmd = AvfVmConfigBuilder.buildAdbGrantCommand("com.shadowcore.app.debug")
        assertEquals(
            "adb shell pm grant com.shadowcore.app.debug android.permission.MANAGE_VIRTUAL_MACHINE",
            cmd
        )
    }
}
