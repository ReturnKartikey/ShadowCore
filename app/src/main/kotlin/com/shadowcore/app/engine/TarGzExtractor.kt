package com.shadowcore.app.engine

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Pure JVM helper for SHA-256 hashing and safe `tar.gz` extraction
 * (POSIX `ustar` prefix, GNU `@LongLink`, executable mode bits, and traversal defense).
 */
object TarGzExtractor {

    private const val BUFFER_SIZE = 16 * 1024

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buffer = ByteArray(BUFFER_SIZE)
            var bytesRead: Int
            while (fis.read(buffer).also { bytesRead = it } != -1) {
                digest.update(buffer, 0, bytesRead)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun isGzipFile(file: File): Boolean = runCatching {
        FileInputStream(file).use { fis ->
            val magic = ByteArray(2)
            fis.read(magic) == 2 && magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte()
        }
    }.getOrDefault(false)

    /**
     * Extracts [archive] into [destDir] and returns the list of skipped unsafe entry names.
     */
    fun extractTarGz(archive: File, destDir: File): List<String> {
        destDir.mkdirs()
        val destCanonical = destDir.canonicalPath
        val skippedEntries = mutableListOf<String>()

        GZIPInputStream(BufferedInputStream(FileInputStream(archive), BUFFER_SIZE)).use { gzipIn ->
            val headerBuffer = ByteArray(512)
            var pendingLongName: String? = null
            var pendingLongLink: String? = null

            while (true) {
                val readHeader = readFully(gzipIn, headerBuffer)
                if (readHeader < 512) break
                if (headerBuffer.all { it == 0.toByte() }) break

                val rawName = readNullTerminatedAscii(headerBuffer, 0, 100)
                val ustarPrefix = readNullTerminatedAscii(headerBuffer, 345, 155)
                val modeStr = readNullTerminatedAscii(headerBuffer, 100, 8)
                val sizeStr = readNullTerminatedAscii(headerBuffer, 124, 12)
                val typeFlag = headerBuffer[156].toInt().toChar()
                val rawLinkName = readNullTerminatedAscii(headerBuffer, 157, 100)

                val fileSize = sizeStr.toLongOrNull(8) ?: 0L
                val mode = modeStr.toIntOrNull(8) ?: 0

                if (typeFlag == 'L' || typeFlag == 'K') {
                    val data = readExactBytes(gzipIn, fileSize)
                    skipTarPadding(gzipIn, fileSize)
                    val decoded = String(data, Charsets.UTF_8).trimEnd('\u0000')
                    if (typeFlag == 'L') pendingLongName = decoded else pendingLongLink = decoded
                    continue
                }

                val entryName = pendingLongName ?: if (ustarPrefix.isNotEmpty()) {
                    "$ustarPrefix/$rawName"
                } else {
                    rawName
                }
                val linkTarget = pendingLongLink ?: rawLinkName
                pendingLongName = null
                pendingLongLink = null

                val normalizedRelative = entryName.removePrefix("./").trimStart('/')
                if (entryName.isEmpty() || normalizedRelative.isEmpty()) {
                    skipBytesWithPadding(gzipIn, fileSize)
                    continue
                }

                val outFile = File(destDir, normalizedRelative)
                val outCanonical = outFile.canonicalPath
                if (outCanonical != destCanonical && !outCanonical.startsWith("$destCanonical${File.separator}")) {
                    skippedEntries.add(entryName)
                    skipBytesWithPadding(gzipIn, fileSize)
                    continue
                }

                when (typeFlag) {
                    '5' -> {
                        outFile.mkdirs()
                        skipBytesWithPadding(gzipIn, fileSize)
                    }
                    '0', '\u0000' -> {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var remaining = fileSize
                            val buf = ByteArray(BUFFER_SIZE)
                            while (remaining > 0L) {
                                val toRead = minOf(remaining, buf.size.toLong()).toInt()
                                val read = gzipIn.read(buf, 0, toRead)
                                if (read == -1) break
                                fos.write(buf, 0, read)
                                remaining -= read
                            }
                        }
                        skipTarPadding(gzipIn, fileSize)
                        if ((mode and 0b001_001_001) != 0) {
                            outFile.setExecutable(true, false)
                        }
                    }
                    '2' -> {
                        outFile.parentFile?.mkdirs()
                        runCatching {
                            val resolved = File(outFile.parentFile, linkTarget).canonicalPath
                            if (resolved == destCanonical || resolved.startsWith("$destCanonical${File.separator}")) {
                                Files.deleteIfExists(outFile.toPath())
                                Files.createSymbolicLink(outFile.toPath(), Paths.get(linkTarget))
                            } else {
                                skippedEntries.add("$entryName -> $linkTarget")
                            }
                        }
                        skipBytesWithPadding(gzipIn, fileSize)
                    }
                    else -> skipBytesWithPadding(gzipIn, fileSize)
                }
            }
        }
        return skippedEntries
    }

    private fun readNullTerminatedAscii(buffer: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val limit = (offset + length).coerceAtMost(buffer.size)
        while (end < limit && buffer[end] != 0.toByte()) end++
        return String(buffer, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Int {
        var totalRead = 0
        while (totalRead < buffer.size) {
            val read = input.read(buffer, totalRead, buffer.size - totalRead)
            if (read == -1) break
            totalRead += read
        }
        return totalRead
    }

    private fun readExactBytes(input: InputStream, count: Long): ByteArray {
        require(count in 0..10_000_000L) { "Tar metadata block too large: $count" }
        val bytes = ByteArray(count.toInt())
        readFully(input, bytes)
        return bytes
    }

    private fun skipTarPadding(input: InputStream, fileSize: Long) {
        val padding = (512L - (fileSize % 512L)) % 512L
        skipRawBytes(input, padding)
    }

    private fun skipBytesWithPadding(input: InputStream, fileSize: Long) {
        skipRawBytes(input, fileSize)
        skipTarPadding(input, fileSize)
    }

    private fun skipRawBytes(input: InputStream, count: Long) {
        var remaining = count
        val buf = ByteArray(BUFFER_SIZE)
        while (remaining > 0L) {
            val toRead = minOf(remaining, buf.size.toLong()).toInt()
            val read = input.read(buf, 0, toRead)
            if (read == -1) break
            remaining -= read
        }
    }
}
