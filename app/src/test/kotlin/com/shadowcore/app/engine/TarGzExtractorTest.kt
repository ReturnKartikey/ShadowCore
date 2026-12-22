package com.shadowcore.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPOutputStream

class TarGzExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractTarGz_supportsUstarPrefixLongLinkAndBlocksPathTraversal() {
        val archive = tempFolder.newFile("test.tar.gz")
        val destDir = tempFolder.newFolder("out")

        val longName = "system/framework/" + "a".repeat(120) + ".jar"
        val tarBytes = ByteArrayOutputStream().apply {
            // 1) Normal file using POSIX ustar prefix
            writeTarEntry(
                name = "build.prop",
                prefix = "system",
                typeFlag = '0',
                content = "ro.build.version.release=13\n".toByteArray(Charsets.UTF_8),
            )
            // 2) GNU LongLink entry
            writeTarEntry(
                name = "././@LongLink",
                typeFlag = 'L',
                content = (longName + "\u0000").toByteArray(Charsets.UTF_8),
            )
            writeTarEntry(
                name = longName.take(99),
                typeFlag = '0',
                content = "jar-bytes".toByteArray(Charsets.UTF_8),
            )
            // 3) Malicious path-traversal entry
            writeTarEntry(
                name = "../evil.txt",
                typeFlag = '0',
                content = "nope".toByteArray(Charsets.UTF_8),
            )
            // End-of-archive zero blocks
            write(ByteArray(1024))
        }.toByteArray()

        GZIPOutputStream(FileOutputStream(archive)).use { it.write(tarBytes) }

        assertTrue(TarGzExtractor.isGzipFile(archive))
        val skipped = TarGzExtractor.extractTarGz(archive, destDir)

        assertEquals(listOf("../evil.txt"), skipped)
        assertEquals("ro.build.version.release=13\n", File(destDir, "system/build.prop").readText())
        assertEquals("jar-bytes", File(destDir, longName).readText())
        assertFalse(File(destDir.parentFile, "evil.txt").exists())
    }

    @Test
    fun computeSha256_matchesKnownDigest() {
        val file = tempFolder.newFile("hello.txt")
        file.writeText("hello", Charsets.UTF_8)
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            TarGzExtractor.computeSha256(file),
        )
    }

    private fun ByteArrayOutputStream.writeTarEntry(
        name: String,
        typeFlag: Char,
        content: ByteArray,
        prefix: String = "",
        mode: String = "0000644",
    ) {
        val header = ByteArray(512)
        name.toByteArray(Charsets.UTF_8).copyInto(header, destinationOffset = 0, endIndex = minOf(name.length, 100))
        mode.toByteArray(Charsets.UTF_8).copyInto(header, destinationOffset = 100)
        val sizeOctal = content.size.toString(8).padStart(11, '0')
        sizeOctal.toByteArray(Charsets.UTF_8).copyInto(header, destinationOffset = 124)
        header[156] = typeFlag.code.toByte()
        "ustar\u0000".toByteArray(Charsets.UTF_8).copyInto(header, destinationOffset = 257)
        if (prefix.isNotEmpty()) {
            prefix.toByteArray(Charsets.UTF_8).copyInto(header, destinationOffset = 345, endIndex = minOf(prefix.length, 155))
        }
        write(header)
        if (content.isNotEmpty()) {
            write(content)
            val pad = (512 - (content.size % 512)) % 512
            if (pad > 0) write(ByteArray(pad))
        }
    }
}
