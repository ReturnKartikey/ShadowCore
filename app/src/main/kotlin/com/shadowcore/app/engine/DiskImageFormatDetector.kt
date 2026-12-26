package com.shadowcore.app.engine

import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile

enum class DiskImageFormat(val label: String, val isDirectlyBootableByAvf: Boolean) {
    RAW_EXT4("Raw ext4 filesystem", true),
    QCOW2("QEMU qcow2 image", true),
    ANDROID_SPARSE("Android sparse image (needs simg2img)", false),
    GZIP_COMPRESSED("Gzip archive (.tar.gz / .img.gz)", false),
    UNKNOWN("Unknown binary / raw disk", false),
}

/**
 * Identifies guest disk image formats by inspecting binary magic headers
 * instead of trusting filename extensions alone.
 */
object DiskImageFormatDetector {

    private const val SPARSE_MAGIC = 0x3AFF26ED // Little-endian 0xED26FF3A on disk
    private const val EXT4_SUPER_OFFSET = 1024L
    private const val EXT4_MAGIC_OFFSET_IN_SB = 0x38L // 56 -> byte offset 1080
    private const val EXT4_MAGIC = 0xEF53

    fun detect(file: File): DiskImageFormat {
        if (!file.isFile || file.length() < 4L) return DiskImageFormat.UNKNOWN

        val header = ByteArray(4)
        val read = runCatching {
            FileInputStream(file).use { it.read(header) }
        }.getOrDefault(0)
        if (read < 2) return DiskImageFormat.UNKNOWN

        // Gzip magic: 1F 8B
        if (header[0] == 0x1F.toByte() && header[1] == 0x8B.toByte()) {
            return DiskImageFormat.GZIP_COMPRESSED
        }

        if (read >= 4) {
            // QCOW2 magic: 'Q', 'F', 'I', 0xFB
            if (header[0] == 0x51.toByte() &&
                header[1] == 0x46.toByte() &&
                header[2] == 0x49.toByte() &&
                header[3] == 0xFB.toByte()
            ) {
                return DiskImageFormat.QCOW2
            }

            // Android sparse magic: ED 26 FF 3A (little-endian 0x3AFF26ED)
            val leMagic = (header[0].toInt() and 0xFF) or
                ((header[1].toInt() and 0xFF) shl 8) or
                ((header[2].toInt() and 0xFF) shl 16) or
                ((header[3].toInt() and 0xFF) shl 24)
            if (leMagic == 0xED26FF3A.toInt() || leMagic == SPARSE_MAGIC) {
                return DiskImageFormat.ANDROID_SPARSE
            }
        }

        // ext2/ext3/ext4 superblock magic 0xEF53 (LE) at offset 1080
        if (file.length() >= EXT4_SUPER_OFFSET + EXT4_MAGIC_OFFSET_IN_SB + 2) {
            val extMagic = runCatching {
                RandomAccessFile(file, "r").use { raf ->
                    raf.seek(EXT4_SUPER_OFFSET + EXT4_MAGIC_OFFSET_IN_SB)
                    val b0 = raf.read()
                    val b1 = raf.read()
                    if (b0 < 0 || b1 < 0) -1 else (b0 or (b1 shl 8))
                }
            }.getOrDefault(-1)
            if (extMagic == EXT4_MAGIC) {
                return DiskImageFormat.RAW_EXT4
            }
        }

        return DiskImageFormat.UNKNOWN
    }
}
