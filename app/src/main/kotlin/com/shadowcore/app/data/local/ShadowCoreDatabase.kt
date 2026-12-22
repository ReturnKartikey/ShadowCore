package com.shadowcore.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.shadowcore.app.data.local.dao.VeProfileDao
import com.shadowcore.app.data.local.entity.VeProfileEntity

/**
 * Room database for ShadowCore.
 * Stores virtual environment profiles and configuration.
 */
@Database(
    entities = [VeProfileEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class ShadowCoreDatabase : RoomDatabase() {
    abstract fun veProfileDao(): VeProfileDao

    companion object {
        const val DATABASE_NAME = "shadowcore_db"

        /**
         * Preserves existing user profiles when migrating from schema v1 (`vm_profiles`)
         * to v2 (`ve_profiles`), where all 16 columns are identical.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `vm_profiles` RENAME TO `ve_profiles`")
            }
        }
    }
}
