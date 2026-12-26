package com.shadowcore.app.data.repository

import com.shadowcore.app.data.local.dao.VeProfileDao
import com.shadowcore.app.data.local.entity.VeProfileEntity
import com.shadowcore.app.domain.model.AndroidVersion
import com.shadowcore.app.domain.model.CapabilityTier
import com.shadowcore.app.domain.model.VeCategory
import com.shadowcore.app.domain.model.VeProfile
import com.shadowcore.app.domain.model.VeState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VeRepositoryImplTest {

    private class FakeVeProfileDao : VeProfileDao {
        private val items = MutableStateFlow<Map<String, VeProfileEntity>>(emptyMap())

        override fun getAllProfiles(): Flow<List<VeProfileEntity>> =
            items.map { it.values.sortedByDescending(VeProfileEntity::lastUsedAt) }

        override fun getProfileById(id: String): Flow<VeProfileEntity?> =
            items.map { it[id] }

        override suspend fun getProfileCount(): Int = items.value.size

        override suspend fun insertProfile(profile: VeProfileEntity) {
            items.value = items.value + (profile.id to profile)
        }

        override suspend fun updateProfile(profile: VeProfileEntity) {
            items.value = items.value + (profile.id to profile)
        }

        override suspend fun deleteProfile(id: String) {
            items.value = items.value - id
        }

        override suspend fun deleteAllProfiles() {
            items.value = emptyMap()
        }

        override fun getActiveProfiles(): Flow<List<VeProfileEntity>> =
            items.map { map ->
                map.values.filter { it.state in setOf("RUNNING", "PAUSED", "STARTING") }
            }

        override suspend fun stopAllRunningProfiles() {
            items.value = items.value.mapValues { (_, entity) ->
                if (entity.state == "RUNNING" || entity.state == "STARTING") {
                    entity.copy(state = "STOPPED", usedRamMb = 0)
                } else entity
            }
        }
    }

    @Test
    fun createUpdateAndDelete_roundTripDomainModelAccurately() = runTest {
        val repository = VeRepositoryImpl(FakeVeProfileDao())
        val original = VeProfile(
            id = "ve-42",
            name = "Sandbox Lab",
            androidVersion = AndroidVersion.TIRAMISU_13,
            category = VeCategory.PRIVACY,
            state = VeState.Error("network down"),
            allocatedRamMb = 4096,
            allocatedStorageMb = 16384,
            isNetworkIsolated = true,
            hasRootAccess = false,
            executionTier = CapabilityTier.TIER_2_AVF,
            lastUsedAt = 123456L,
        )

        repository.createVeProfile(original)
        assertEquals(1, repository.getVeProfileCount())
        assertEquals(original, repository.getVeProfileById("ve-42").first())

        val running = original.copy(state = VeState.Running, usedRamMb = 1024, lastUsedAt = 999999L)
        repository.updateVeProfile(running)
        assertEquals(running, repository.getVeProfileById("ve-42").first())

        repository.deleteVeProfile("ve-42")
        assertNull(repository.getVeProfileById("ve-42").first())
    }

    @Test
    fun unknownEnumStrings_fallBackSafely() = runTest {
        val dao = FakeVeProfileDao()
        dao.insertProfile(
            VeProfileEntity(
                id = "legacy-1",
                name = "Legacy",
                androidVersion = "UNKNOWN_VERSION",
                category = "UNKNOWN_CAT",
                state = "ERROR",
                errorMessage = "bad state",
                executionTier = "UNKNOWN_TIER",
            )
        )
        val repository = VeRepositoryImpl(dao)
        val mapped = repository.getVeProfileById("legacy-1").first()!!

        assertEquals(AndroidVersion.R_11, mapped.androidVersion)
        assertEquals(VeCategory.PERSONAL, mapped.category)
        assertEquals(CapabilityTier.TIER_1_CONTAINER, mapped.executionTier)
        assertEquals(VeState.Error("bad state"), mapped.state)
    }

    @Test
    fun getAllVeProfiles_ordersByLastUsedDescendingAndDeleteAllClears() = runTest {
        val repository = VeRepositoryImpl(FakeVeProfileDao())
        repository.createVeProfile(
            VeProfile("a", "Older", AndroidVersion.R_11, VeCategory.PERSONAL, lastUsedAt = 100L)
        )
        repository.createVeProfile(
            VeProfile("b", "Newer", AndroidVersion.TIRAMISU_13, VeCategory.WORK, lastUsedAt = 500L)
        )

        val list = repository.getAllVeProfiles().first()
        assertEquals(listOf("b", "a"), list.map { it.id })

        repository.deleteAllVeProfiles()
        assertEquals(0, repository.getVeProfileCount())
    }
}
