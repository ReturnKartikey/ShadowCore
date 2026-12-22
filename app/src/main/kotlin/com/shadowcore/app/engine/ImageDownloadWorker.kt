package com.shadowcore.app.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.shadowcore.app.R
import kotlinx.coroutines.flow.collect
import java.util.concurrent.TimeUnit

/**
 * WorkManager worker that runs system image downloads reliably in the background,
 * surviving screen rotation or leaving the Image Manager screen.
 */
class ImageDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_VERSION = "version"
        const val KEY_API_LEVEL = "api_level"
        const val KEY_DISPLAY_NAME = "display_name"
        const val KEY_CODE_NAME = "code_name"
        const val KEY_URL = "url"
        const val KEY_SIZE_MB = "size_mb"
        const val KEY_SHA256 = "sha256"
        const val KEY_STATUS = "status"
        const val KEY_PROGRESS = "progress"
        const val KEY_ERROR = "error"

        private const val CHANNEL_ID = "shadowcore_image_downloads"
        private const val NOTIFICATION_BASE_ID = 2000

        fun workName(version: String): String = "image_download_$version"

        fun enqueue(context: Context, image: SystemImage) {
            val request = OneTimeWorkRequestBuilder<ImageDownloadWorker>()
                .setInputData(
                    workDataOf(
                        KEY_VERSION to image.version,
                        KEY_API_LEVEL to image.apiLevel,
                        KEY_DISPLAY_NAME to image.displayName,
                        KEY_CODE_NAME to image.codeName,
                        KEY_URL to image.downloadUrl,
                        KEY_SIZE_MB to image.downloadSizeMb,
                        KEY_SHA256 to image.sha256,
                    )
                )
                .setBackoffCriteria(
                    androidx.work.BackoffPolicy.EXPONENTIAL,
                    30,
                    TimeUnit.SECONDS
                )
                .addTag(workName(image.version))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                workName(image.version),
                androidx.work.ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context, version: String) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(version))
        }
    }

    override suspend fun doWork(): Result {
        val version = inputData.getString(KEY_VERSION) ?: return Result.failure()
        val displayName = inputData.getString(KEY_DISPLAY_NAME) ?: "Android $version"
        val image = SystemImage(
            version = version,
            apiLevel = inputData.getInt(KEY_API_LEVEL, 0),
            displayName = displayName,
            codeName = inputData.getString(KEY_CODE_NAME).orEmpty(),
            downloadUrl = inputData.getString(KEY_URL).orEmpty(),
            downloadSizeMb = inputData.getInt(KEY_SIZE_MB, 0),
            sha256 = inputData.getString(KEY_SHA256).orEmpty(),
        )

        ensureChannel()
        setForeground(createForegroundInfo(version, displayName, 0, indeterminate = true))

        val manager = ImageManager(applicationContext)
        var finalError: String? = null

        manager.downloadImage(image).collect { progress ->
            val pct = (progress.progressPercent * 100).toInt().coerceIn(0, 100)
            setProgress(
                workDataOf(
                    KEY_VERSION to version,
                    KEY_STATUS to progress.status.name,
                    KEY_PROGRESS to progress.progressPercent,
                    KEY_ERROR to progress.errorMessage,
                )
            )
            when (progress.status) {
                ImageStatus.DOWNLOADING ->
                    setForeground(createForegroundInfo(version, "Downloading $displayName", pct, pct == 0))
                ImageStatus.EXTRACTING ->
                    setForeground(createForegroundInfo(version, "Extracting $displayName", 100, indeterminate = true))
                ImageStatus.ERROR -> finalError = progress.errorMessage ?: "Download failed"
                else -> Unit
            }
        }

        return if (finalError == null && manager.isImageReady(version)) {
            Result.success(workDataOf(KEY_VERSION to version, KEY_STATUS to ImageStatus.READY.name))
        } else {
            Result.failure(
                Data.Builder()
                    .putString(KEY_VERSION, version)
                    .putString(KEY_STATUS, ImageStatus.ERROR.name)
                    .putString(KEY_ERROR, finalError ?: "Image verification failed")
                    .build()
            )
        }
    }

    private fun ensureChannel() {
        val manager = applicationContext.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "System Image Downloads",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Background downloads for ShadowCore guest OS images"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun createForegroundInfo(
        version: String,
        title: String,
        progressPct: Int,
        indeterminate: Boolean,
    ): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(if (indeterminate) "Working…" else "$progressPct%")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setProgress(100, progressPct, indeterminate)
            .build()
        return ForegroundInfo(NOTIFICATION_BASE_ID + version.hashCode().and(0xFF), notification)
    }
}
