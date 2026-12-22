package com.shadowcore.app.data

import com.shadowcore.app.domain.model.AndroidVersion
import com.shadowcore.app.domain.model.CapabilityTier
import com.shadowcore.app.domain.model.VeCategory
import com.shadowcore.app.domain.model.VeProfile
import com.shadowcore.app.domain.model.VeState
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Exports and imports [VeProfile] definitions as versioned JSON for backup/sharing.
 */
object ProfileSerializer {

    private const val SCHEMA_VERSION = 1

    fun exportProfiles(profiles: List<VeProfile>): String {
        val array = JSONArray()
        profiles.forEach { profile ->
            array.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("name", profile.name)
                    .put("androidVersion", profile.androidVersion.name)
                    .put("category", profile.category.name)
                    .put("allocatedRamMb", profile.allocatedRamMb)
                    .put("allocatedStorageMb", profile.allocatedStorageMb)
                    .put("isNetworkIsolated", profile.isNetworkIsolated)
                    .put("hasRootAccess", profile.hasRootAccess)
                    .put("executionTier", profile.executionTier.name)
                    .put("createdAt", profile.createdAt)
            )
        }
        return JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("profiles", array)
            .toString(2)
    }

    fun importProfiles(jsonText: String): Result<List<VeProfile>> = runCatching {
        val root = JSONObject(jsonText)
        val version = root.optInt("schemaVersion", 0)
        require(version == SCHEMA_VERSION) {
            "Unsupported profile export version: $version"
        }
        val array = root.getJSONArray("profiles")
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val name = obj.optString("name").trim()
                require(name.isNotEmpty()) { "Profile at index $i is missing a name." }

                val androidVersion = runCatching {
                    AndroidVersion.valueOf(obj.getString("androidVersion"))
                }.getOrDefault(AndroidVersion.R_11)

                val category = runCatching {
                    VeCategory.valueOf(obj.getString("category"))
                }.getOrDefault(VeCategory.PERSONAL)

                val tier = runCatching {
                    CapabilityTier.valueOf(obj.optString("executionTier", CapabilityTier.TIER_1_CONTAINER.name))
                }.getOrDefault(CapabilityTier.TIER_1_CONTAINER)

                val ramMb = obj.optInt("allocatedRamMb", 2048).coerceIn(512, 8192)
                val storageMb = obj.optInt("allocatedStorageMb", 8192).coerceIn(2048, 65536)

                add(
                    VeProfile(
                        id = UUID.randomUUID().toString(),
                        name = name,
                        androidVersion = androidVersion,
                        category = category,
                        state = VeState.Stopped,
                        allocatedRamMb = ramMb,
                        allocatedStorageMb = storageMb,
                        isNetworkIsolated = obj.optBoolean("isNetworkIsolated", false),
                        hasRootAccess = obj.optBoolean("hasRootAccess", false),
                        createdAt = System.currentTimeMillis(),
                        lastUsedAt = 0L,
                        executionTier = tier,
                    )
                )
            }
        }
    }
}
