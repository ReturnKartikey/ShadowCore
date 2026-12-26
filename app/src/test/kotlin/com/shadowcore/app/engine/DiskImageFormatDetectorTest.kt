package com.shadowcore.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.RandomAccessFile

class DiskImageFormatDetectorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun detect_identifiesGzipQcow2SparseAndExt4() {
        val gz = tempFolder.newFile("rom.img.gz").apply {
            writeBytes(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00))
        }
        assertEquals(DiskImageFormat.GZIP_COMPRESSED, DiskImageFormatDetector.detect(gz))

        val qcow2 = tempFolder.newFile("disk.qcow2").apply {
            writeBytes(byteArrayOf(0x51, 0x46, 0x49, 0xFB.toByte(), 0x00, 0x00))
        }
        assertEquals(DiskImageFormat.QCOW2, DiskImageFormatDetector.detect(qcow2))
        assertTrue(DiskImageFormat.QCOW2.isDirectlyBootableByAvf)

        val sparse = tempFolder.newFile("system_sparse.img").apply {
            writeBytes(byteArrayOf(0x3A, 0xFF.toByte(), 0x26, 0xED.toByte(), 0x01, 0x00))
        }
        assertEquals(DiskImageFormat.ANDROID_SPARSE, DiskImageFormatDetector.detect(sparse))
        assertFalse(DiskImageFormat.ANDROID_SPARSE.isDirectlyBootableByAvf)

        val ext4 = tempFolder.newFile("system_raw.img")
        RandomAccessFile(ext4, "rw").use { raf ->
            raf.setLength(2048L)
            raf.seek(1024L + 0x38L)
            raf.write(byteArrayOf(0x53, 0xEF.toByte())) // 0xEF53 little-endian
        }
        assertEquals(DiskImageFormat.RAW_EXT4, DiskImageFormatDetector.detect(ext4))
        assertTrue(DiskImageFormat.RAW_EXT4.isDirectlyBootableByAvf)
    }

    @Test
    fun detect_returnsUnknownForTinyOrPlainFiles() {
        val plain = tempFolder.newFile("notes.txt").apply { writeText("hello world") }
        assertEquals(DiskImageFormat.UNKNOWN, DiskImageFormatDetector.detect(plain))
    }
}
