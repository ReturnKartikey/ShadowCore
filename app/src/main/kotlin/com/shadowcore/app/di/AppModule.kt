package com.shadowcore.app.di

import android.content.Context
import androidx.room.Room
import com.shadowcore.app.data.local.ShadowCoreDatabase
import com.shadowcore.app.data.local.dao.VeProfileDao
import com.shadowcore.app.data.repository.BillingRepositoryImpl
import com.shadowcore.app.data.repository.VeRepositoryImpl
import com.shadowcore.app.domain.repository.BillingRepository
import com.shadowcore.app.domain.repository.VeRepository
import com.shadowcore.app.engine.AdaptiveContainerEngine
import com.shadowcore.app.engine.BlackBoxContainerEngine
import com.shadowcore.app.engine.ContainerEngine
import com.shadowcore.app.engine.ShizukuManager
import com.shadowcore.app.engine.StubContainerEngine
import com.shadowcore.app.engine.avf.AvfVmEngine
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ShadowCoreDatabase {
        return Room.databaseBuilder(
            context,
            ShadowCoreDatabase::class.java,
            ShadowCoreDatabase.DATABASE_NAME
        )
            .addMigrations(ShadowCoreDatabase.MIGRATION_1_2)
            .build()
    }

    @Provides
    fun provideVeProfileDao(db: ShadowCoreDatabase): VeProfileDao {
        return db.veProfileDao()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindVeRepository(impl: VeRepositoryImpl): VeRepository

    @Binds
    @Singleton
    abstract fun bindBillingRepository(impl: BillingRepositoryImpl): BillingRepository
}

/**
 * Provides a runtime-adaptive [ContainerEngine]:
 * 1. [BlackBoxContainerEngine] if the `BCore` AAR is on the classpath
 * 2. [AvfVmEngine] when Shizuku permission is active
 * 3. [StubContainerEngine] otherwise (Preview / Sandbox Demo Mode)
 */
@Module
@InstallIn(SingletonComponent::class)
object EngineModule {

    @Provides
    @Singleton
    fun provideContainerEngine(
        @ApplicationContext context: Context,
        avfVmEngine: AvfVmEngine,
        stubEngine: StubContainerEngine,
        shizukuManager: ShizukuManager,
    ): ContainerEngine {
        return AdaptiveContainerEngine(
            blackBoxProvider = { BlackBoxContainerEngine(context) },
            avfVmEngine = avfVmEngine,
            stubEngine = stubEngine,
            isShizukuGranted = { shizukuManager.isShizukuGranted.value },
        )
    }
}
