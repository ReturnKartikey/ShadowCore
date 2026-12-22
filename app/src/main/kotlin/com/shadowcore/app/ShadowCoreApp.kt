package com.shadowcore.app

import android.app.Application
import android.content.Context
import android.util.Log
import com.shadowcore.app.billing.BillingManager
import com.shadowcore.app.data.local.dao.VeProfileDao
import com.shadowcore.app.engine.BlackBoxInitializer
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class ShadowCoreApp : Application() {

    @Inject
    lateinit var billingManager: BillingManager

    @Inject
    lateinit var veProfileDao: VeProfileDao

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * BlackBox hooks must be attached before Hilt creates its graph if a
     * BlackBox `BCore` AAR is present in the build.
     */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        BlackBoxInitializer.doAttachBaseContext(base)
    }

    override fun onCreate() {
        super.onCreate()
        BlackBoxInitializer.doCreate()
        billingManager.initialize()

        // Reconcile orphaned RUNNING/STARTING rows left over if the OS killed our process.
        appScope.launch {
            runCatching {
                veProfileDao.stopAllRunningProfiles()
            }.onFailure { e ->
                Log.w("ShadowCoreApp", "Failed to reconcile orphaned VE states", e)
            }
        }

        Log.i("ShadowCoreApp", "App initialized — BlackBox: ${BlackBoxInitializer.isInitialized}")
    }

    override fun onTerminate() {
        // Note: onTerminate() is only called in emulators, not on production Android devices.
        billingManager.destroy()
        super.onTerminate()
    }
}
