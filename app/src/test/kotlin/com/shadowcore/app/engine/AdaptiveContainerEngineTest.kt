package com.shadowcore.app.engine

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveContainerEngineTest {

    private class FakeEngine(
        override val engineName: String,
        override val isRealVirtualization: Boolean,
    ) : ContainerEngine {
        var bootCount = 0
        var stopCount = 0

        override fun boot(veId: String, imagePath: String): Flow<BootEvent> {
            bootCount++
            return flowOf(BootEvent.Ready)
        }

        override suspend fun stop(veId: String) {
            stopCount++
        }

        override fun isRunning(veId: String): Boolean = bootCount > stopCount
        override suspend fun installApp(veId: String, apkPath: String) = Result.success("ok")
        override suspend fun uninstallApp(veId: String, packageName: String) = Result.success(Unit)
        override suspend fun listInstalledApps(veId: String) = emptyList<InstalledApp>()
    }

    @Test
    fun selectsBestEngineAndRoutesStopToBootOwner() = runTest {
        var bbAvailable = false
        var shizukuGranted = false

        val fakeBb = FakeEngine("BlackBox", true)
        val fakeAvf = FakeEngine("AVF", true)
        val fakeStub = FakeEngine("Stub", false)

        val adaptive = AdaptiveContainerEngine(
            blackBoxProvider = { fakeBb },
            avfVmEngine = fakeAvf,
            stubEngine = fakeStub,
            isBlackBoxAvailable = { bbAvailable },
            isShizukuGranted = { shizukuGranted },
        )

        assertEquals("Stub", adaptive.engineName)
        assertFalse(adaptive.isRealVirtualization)

        shizukuGranted = true
        assertEquals("AVF", adaptive.engineName)
        assertTrue(adaptive.isRealVirtualization)

        // Boot VE under AVF, then simulate Shizuku disconnecting before stop()
        assertEquals(BootEvent.Ready, adaptive.boot("ve-1", "/tmp/img").first())
        assertEquals(1, fakeAvf.bootCount)

        shizukuGranted = false
        assertEquals("Stub", adaptive.engineName)
        adaptive.stop("ve-1")
        assertEquals(1, fakeAvf.stopCount)
        assertEquals(0, fakeStub.stopCount)

        // BlackBox takes highest priority when available
        bbAvailable = true
        assertEquals("BlackBox", adaptive.engineName)
    }
}
