package com.shadowcore.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RootfsValidatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseBuildPropText_ignoresCommentsAndBlankLines() {
        val text = """
            # Sample build prop
            
            ro.build.version.release=13
            ro.build.version.sdk = 33
            ro.product.cpu.abi=arm64-v8a
            invalid_line_without_equals
        """.trimIndent()

        val props = RootfsValidator.parseBuildPropText(text)
        assertEquals("13", props["ro.build.version.release"])
        assertEquals("33", props["ro.build.version.sdk"])
        assertEquals("arm64-v8a", props["ro.product.cpu.abi"])
        assertEquals(3, props.size)
    }

    @Test
    fun inspect_detectsValidFullAndroidRootfs() {
        val root = tempFolder.newFolder("android13")
        File(root, "system/bin").mkdirs()
        File(root, "system/framework").mkdirs()
        File(root, "init").writeText("init")
        File(root, "system/bin/app_process64").writeText("ap")
        File(root, "system/build.prop").writeText(
            """
            ro.build.version.release=13
            ro.build.version.sdk=33
            ro.product.cpu.abi=arm64-v8a
            ro.build.display.id=TQ3A.230901
            """.trimIndent()
        )

        val result = RootfsValidator.inspect(root)
        assertTrue(result.isValidAndroidRootfs)
        assertTrue(result.isReadyForBoot)
        assertEquals("13", result.androidRelease)
        assertEquals(33, result.sdkLevel)
        assertEquals("arm64-v8a", result.cpuAbi)
        assertTrue(result.missingComponents.isEmpty())
    }

    @Test
    fun inspect_detectsRawVmDiskImage() {
        val root = tempFolder.newFolder("avf15")
        File(root, "system.img").writeBytes(ByteArray(1024))

        val result = RootfsValidator.inspect(root)
        assertFalse(result.isValidAndroidRootfs)
        assertTrue(result.isRawVmImage)
        assertTrue(result.isReadyForBoot)
        assertEquals(1024L, result.sizeBytes)
    }

    @Test
    fun inspect_reportsMissingPartsOnEmptyDir() {
        val root = tempFolder.newFolder("empty")
        val result = RootfsValidator.inspect(root)
        assertFalse(result.isReadyForBoot)
        assertTrue(result.missingComponents.contains("system/build.prop"))
        assertTrue(result.missingComponents.contains("init binary"))
    }
}
