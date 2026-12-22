package com.shadowcore.app.engine

import android.content.Context
import android.util.Log
import java.lang.reflect.Proxy

/**
 * Manages the initialization lifecycle of the BlackBox virtual engine.
 *
 * BlackBox requires:
 * 1. `doAttachBaseContext()` inside `Application.attachBaseContext()`
 * 2. `doCreate()` inside `Application.onCreate()`
 *
 * Note: In BlackBox forks, `ClientConfiguration` is typically an abstract class
 * rather than an interface, so `java.lang.reflect.Proxy` cannot subclass it.
 * When integrating the real `BCore` AAR in Phase B, replace this reflection
 * initializer with a direct typed `ClientConfiguration` subclass.
 */
object BlackBoxInitializer {

    private const val TAG = "BlackBoxInit"
    private const val CORE_CLASS = "top.niunaijun.blackbox.BlackBoxCore"
    private const val CLIENT_CONFIG_CLASS = "top.niunaijun.blackbox.BlackBoxCore\$ClientConfiguration"

    var isInitialized: Boolean = false
        private set

    fun doAttachBaseContext(base: Context) {
        if (!BlackBoxContainerEngine.isAvailable()) {
            Log.i(TAG, "BlackBox SDK not on classpath — running in Sandbox Demo Mode")
            return
        }

        try {
            val coreClass = Class.forName(CORE_CLASS)
            val coreInstance = coreClass.getMethod("get").invoke(null)
            val configClass = Class.forName(CLIENT_CONFIG_CLASS)

            // Only use JDK Proxy if this fork declares ClientConfiguration as an interface.
            val attached = if (configClass.isInterface) {
                val configProxy = Proxy.newProxyInstance(
                    configClass.classLoader,
                    arrayOf(configClass),
                ) { _, method, _ ->
                    when (method.name) {
                        "getHostPackageName" -> base.packageName
                        "isHideRoot" -> true
                        "isHideXposed" -> true
                        "isEnableDaemonService" -> false
                        else -> null
                    }
                }
                coreInstance.javaClass
                    .getMethod("doAttachBaseContext", Context::class.java, configClass)
                    .invoke(coreInstance, base, configProxy)
                true
            } else {
                // Avoid throwing IllegalArgumentException from Proxy on an abstract class.
                runCatching {
                    coreInstance.javaClass
                        .getMethod("doAttachBaseContext", Context::class.java)
                        .invoke(coreInstance, base)
                    true
                }.getOrElse {
                    Log.w(
                        TAG,
                        "BlackBoxCore.ClientConfiguration is an abstract class. " +
                            "Replace BlackBoxInitializer with a typed ClientConfiguration subclass in Phase B."
                    )
                    false
                }
            }

            if (attached) {
                Log.i(TAG, "BlackBox attachBaseContext succeeded")
            }
        } catch (e: Exception) {
            Log.e(TAG, "BlackBox attachBaseContext failed — engine will remain uninitialized", e)
        }
    }

    fun doCreate() {
        if (!BlackBoxContainerEngine.isAvailable()) return

        try {
            val coreClass = Class.forName(CORE_CLASS)
            val coreInstance = coreClass.getMethod("get").invoke(null)
            coreInstance.javaClass.getMethod("doCreate").invoke(coreInstance)
            isInitialized = true
            Log.i(TAG, "BlackBox doCreate succeeded — engine initialized")
        } catch (e: Exception) {
            Log.e(TAG, "BlackBox doCreate failed", e)
            isInitialized = false
        }
    }
}
