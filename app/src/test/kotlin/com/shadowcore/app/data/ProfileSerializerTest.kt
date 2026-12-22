package com.shadowcore.app.data

import com.shadowcore.app.domain.model.AndroidVersion
import com.shadowcore.app.domain.model.CapabilityTier
import com.shadowcore.app.domain.model.VeCategory
import com.shadowcore.app.domain.model.VeProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSerializerTest {

    @Test
    fun exportAndImport_roundTripsProfilesWithFreshIds() {
        val source = listOf(
            VeProfile(
                id = "orig-1",
                name = "Work Android 15",
                androidVersion = AndroidVersion.VANILLA_ICE_CREAM_15,
                category = VeCategory.WORK,
                allocatedRamMb = 4096,
                allocatedStorageMb = 16384,
                isNetworkIsolated = true,
                hasRootAccess = false,
                executionTier = CapabilityTier.TIER_2_AVF,
            )
        )

        val json = ProfileSerializer.exportProfiles(source)
        val result = ProfileSerializer.importProfiles(json)
        assertTrue(result.isSuccess)
        val imported = result.getOrThrow()
        assertEquals(1, imported.size)
        assertNotEquals("orig-1", imported[0].id)
        assertEquals("Work Android 15", imported[0].name)
        assertEquals(AndroidVersion.VANILLA_ICE_CREAM_15, imported[0].androidVersion)
        assertEquals(VeCategory.WORK, imported[0].category)
        assertTrue(imported[0].isNetworkIsolated)
        assertEquals(4096, imported[0].allocatedRamMb)
    }

    @Test
    fun importProfiles_rejectsUnsupportedSchemaVersion() {
        val json = """{"schemaVersion":99,"profiles":[]}"""
        val result = ProfileSerializer.importProfiles(json)
        assertTrue(result.isFailure)
    }
}
