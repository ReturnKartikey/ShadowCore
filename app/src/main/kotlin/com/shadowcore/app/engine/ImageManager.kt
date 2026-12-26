package com.shadowcore.app.engine

import android.content.Context
import android.net.Uri
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages downloading, importing, verifying, extracting, inspecting, and deleting
 * guest Android OS system images under `{app_internal}/images/{version}/`.
 */
@Singleton
class ImageManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    companion object {
        private const val TAG = "ImageManager"
        private const val IMAGES_DIR = "images"
        private const val ARCHIVE_SUFFIX = "-system.tar.gz"
        private const val BUFFER_SIZE = 16 * 1024
        private const val READY_MARKER = ".ready"
        private const val MAX_REDIRECTS = 5
    }

    private val imageDir = File(context.filesDir, IMAGES_DIR).apply { mkdirs() }

    fun downloadImage(image: SystemImage): Flow<ImageDownloadProgress> = flow {
        val version = image.version
        val versionDir = File(imageDir, version)

        if (isImageReady(version)) {
            Log.i(TAG, "Image $version is already ready at ${versionDir.absolutePath}")
            emit(ImageDownloadProgress(version, ImageStatus.READY))
            return@flow
        }

        val archiveFile = File(imageDir, "$version$ARCHIVE_SUFFIX.part")
        var connection: HttpURLConnection? = null

        try {
            if (image.downloadUrl.isBlank() || image.sha256.isBlank()) {
                throw ImageDownloadException(
                    "System image ${image.displayName} is not published yet. Use \"Import Local ROM\" to load a rootfs archive or .img file."
                )
            }

            require(image.downloadUrl.startsWith("https://", ignoreCase = true)) {
                "Only HTTPS image URLs are allowed."
            }

            emit(ImageDownloadProgress(version, ImageStatus.DOWNLOADING))
            Log.i(TAG, "Starting download of image $version from ${image.downloadUrl}")

            val existingBytes = if (archiveFile.exists()) archiveFile.length() else 0L
            connection = openFollowingRedirects(image.downloadUrl, existingBytes)

            val responseCode = connection.responseCode
            val isResume = responseCode == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L
            if (responseCode != HttpURLConnection.HTTP_OK && !isResume) {
                throw ImageDownloadException("HTTP $responseCode: ${connection.responseMessage}")
            }

            val startOffset = if (isResume) existingBytes else 0L
            val contentLength = connection.contentLengthLong
            val totalBytes = if (contentLength > 0L) startOffset + contentLength else -1L
            var downloadedBytes = startOffset

            connection.inputStream.buffered(BUFFER_SIZE).use { input ->
                FileOutputStream(archiveFile, isResume).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, bytesRead)
                        downloadedBytes += bytesRead
                        emit(
                            ImageDownloadProgress(
                                version = version,
                                status = ImageStatus.DOWNLOADING,
                                downloadedBytes = downloadedBytes,
                                totalBytes = totalBytes.coerceAtLeast(0L),
                            )
                        )
                    }
                }
            }

            emit(
                ImageDownloadProgress(
                    version = version,
                    status = ImageStatus.DOWNLOADED,
                    downloadedBytes = downloadedBytes,
                    totalBytes = totalBytes.coerceAtLeast(0L),
                )
            )

            currentCoroutineContext().ensureActive()
            val actualHash = TarGzExtractor.computeSha256(archiveFile)
            if (!actualHash.equals(image.sha256, ignoreCase = true)) {
                archiveFile.delete()
                throw ImageVerificationException(
                    "SHA-256 mismatch: expected=${image.sha256}, actual=$actualHash"
                )
            }

            emit(ImageDownloadProgress(version, ImageStatus.EXTRACTING))
            replaceDirectoryAtomically(versionDir) { stagingDir ->
                val skipped = TarGzExtractor.extractTarGz(archiveFile, stagingDir)
                if (skipped.isNotEmpty()) {
                    Log.w(TAG, "Skipped unsafe tar entries: $skipped")
                }
                File(stagingDir, READY_MARKER).createNewFile()
            }

            archiveFile.delete()
            emit(ImageDownloadProgress(version, ImageStatus.READY))
        } catch (e: CancellationException) {
            Log.i(TAG, "Download cancelled for image $version")
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to download/extract image $version", e)
            archiveFile.delete()
            File(imageDir, "$version.staging").deleteRecursively()
            emit(
                ImageDownloadProgress(
                    version = version,
                    status = ImageStatus.ERROR,
                    errorMessage = e.message ?: "Unknown error",
                )
            )
        } finally {
            connection?.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    suspend fun importLocalImage(
        version: String,
        uri: Uri,
        fileNameHint: String? = null,
        expectedSha256: String? = null,
    ): Result<RootfsInspection> = withContext(Dispatchers.IO) {
        runCatching {
            val lowerName = fileNameHint.orEmpty().lowercase()
            val isTarGz = lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz")
            val isImgGz = lowerName.endsWith(".img.gz") || lowerName.endsWith(".qcow2.gz")
            val isRawImage = lowerName.endsWith(".img") || lowerName.endsWith(".qcow2")
            val tempFile = File(context.cacheDir, "import_${version}_${System.currentTimeMillis()}.tmp")

            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output, BUFFER_SIZE)
                    }
                } ?: throw IllegalArgumentException("Could not open selected image file.")

                require(tempFile.exists() && tempFile.length() > 0L) {
                    "Selected image file is empty."
                }

                val trimmedExpected = expectedSha256?.trim().orEmpty()
                if (trimmedExpected.isNotEmpty()) {
                    val actualHash = TarGzExtractor.computeSha256(tempFile)
                    if (!actualHash.equals(trimmedExpected, ignoreCase = true)) {
                        throw ImageVerificationException(
                            "SHA-256 mismatch: expected=$trimmedExpected, actual=$actualHash"
                        )
                    }
                }

                val versionDir = File(imageDir, version)
                val detected = DiskImageFormatDetector.detect(tempFile)
                replaceDirectoryAtomically(versionDir) { stagingDir ->
                    when {
                        isImgGz -> {
                            val targetName = if (lowerName.endsWith(".qcow2.gz")) "rootfs.qcow2" else "system.img"
                            decompressGzipFile(tempFile, File(stagingDir, targetName))
                        }
                        isTarGz || detected == DiskImageFormat.GZIP_COMPRESSED -> {
                            val skipped = TarGzExtractor.extractTarGz(tempFile, stagingDir)
                            if (skipped.isNotEmpty()) {
                                Log.w(TAG, "Skipped unsafe tar entries during import: $skipped")
                            }
                        }
                        isRawImage ||
                            detected == DiskImageFormat.RAW_EXT4 ||
                            detected == DiskImageFormat.QCOW2 ||
                            detected == DiskImageFormat.ANDROID_SPARSE -> {
                            val targetName = if (lowerName.endsWith(".qcow2") || detected == DiskImageFormat.QCOW2) {
                                "rootfs.qcow2"
                            } else {
                                "system.img"
                            }
                            tempFile.copyTo(File(stagingDir, targetName), overwrite = true)
                        }
                        else -> {
                            throw IllegalArgumentException(
                                "Unsupported image format (${detected.label}). Select a .tar.gz/.tgz rootfs, .img.gz/.qcow2.gz, or .img/.qcow2 disk image."
                            )
                        }
                    }
                    File(stagingDir, READY_MARKER).createNewFile()
                }

                RootfsValidator.inspect(versionDir)
            } finally {
                tempFile.delete()
            }
        }
    }

    private fun decompressGzipFile(source: File, dest: File) {
        java.util.zip.GZIPInputStream(source.inputStream().buffered(BUFFER_SIZE)).use { gzipIn ->
            FileOutputStream(dest).use { output ->
                gzipIn.copyTo(output, BUFFER_SIZE)
            }
        }
    }

    fun isImageReady(version: String): Boolean {
        val versionDir = File(imageDir, version)
        return versionDir.exists() && File(versionDir, READY_MARKER).exists()
    }

    fun getImagePath(version: String): File? {
        val dir = File(imageDir, version)
        return if (isImageReady(version)) dir else null
    }

    fun inspectImage(version: String): RootfsInspection =
        RootfsValidator.inspect(File(imageDir, version))

    fun getTotalUsedStorageBytes(): Long = RootfsValidator.calculateDirectorySizeBytes(imageDir)

    fun getInstalledImageSizeBytes(version: String): Long =
        RootfsValidator.calculateDirectorySizeBytes(File(imageDir, version))

    fun deleteImage(version: String) {
        val versionDir = File(imageDir, version)
        if (versionDir.exists()) versionDir.deleteRecursively()
        File(imageDir, "$version.staging").deleteRecursively()
        File(imageDir, "$version$ARCHIVE_SUFFIX").delete()
        File(imageDir, "$version$ARCHIVE_SUFFIX.part").delete()
    }

    fun getDownloadedImages(): List<String> {
        if (!imageDir.exists()) return emptyList()
        return imageDir.listFiles()
            ?.filter { it.isDirectory && File(it, READY_MARKER).exists() }
            ?.map { it.name }
            ?: emptyList()
    }

    suspend fun verifyImage(version: String, expectedSha256: String): Boolean =
        withContext(Dispatchers.IO) {
            val archiveFile = File(imageDir, "$version$ARCHIVE_SUFFIX")
            if (!archiveFile.exists()) return@withContext false
            TarGzExtractor.computeSha256(archiveFile).equals(expectedSha256, ignoreCase = true)
        }

    private fun openFollowingRedirects(urlString: String, rangeStart: Long): HttpURLConnection {
        var currentUrl = urlString
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 30_000
                readTimeout = 30_000
                if (rangeStart > 0L) setRequestProperty("Range", "bytes=$rangeStart-")
                connect()
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw ImageDownloadException("Redirect missing Location header (HTTP $code)")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
                require(currentUrl.startsWith("https://", ignoreCase = true)) {
                    "Refusing redirect to non-HTTPS URL: $currentUrl"
                }
            } else {
                return conn
            }
        }
        throw ImageDownloadException("Too many HTTP redirects (>$MAX_REDIRECTS)")
    }

    private fun replaceDirectoryAtomically(targetDir: File, populate: (File) -> Unit) {
        val stagingDir = File(targetDir.parentFile, "${targetDir.name}.staging")
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        stagingDir.mkdirs()
        try {
            populate(stagingDir)
            if (targetDir.exists()) targetDir.deleteRecursively()
            if (!stagingDir.renameTo(targetDir)) {
                stagingDir.copyRecursively(targetDir, overwrite = true)
                stagingDir.deleteRecursively()
            }
        } catch (e: Exception) {
            stagingDir.deleteRecursively()
            throw e
        }
    }
}

class ImageDownloadException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

class ImageVerificationException(message: String) :
    RuntimeException(message)
