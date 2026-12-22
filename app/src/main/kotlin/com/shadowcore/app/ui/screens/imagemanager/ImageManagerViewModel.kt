package com.shadowcore.app.ui.screens.imagemanager

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.shadowcore.app.engine.ImageDownloadWorker
import com.shadowcore.app.engine.ImageManager
import com.shadowcore.app.engine.ImageRegistry
import com.shadowcore.app.engine.ImageStatus
import com.shadowcore.app.engine.RootfsInspection
import com.shadowcore.app.engine.SystemImage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ImageItemState(
    val image: SystemImage,
    val status: ImageStatus = ImageStatus.NOT_DOWNLOADED,
    val downloadProgress: Float = 0f,
    val installedSizeMb: Long = 0L,
    val inspection: RootfsInspection? = null,
    val errorMessage: String? = null,
) {
    val isRemotePublished: Boolean
        get() = image.downloadUrl.isNotBlank() && image.sha256.isNotBlank()
}

data class ImageManagerUiState(
    val images: List<ImageItemState> = emptyList(),
    val usedStorageMb: Long = 0L,
    val availableStorageMb: Long = 0L,
    val downloadedCount: Int = 0,
    val importingVersion: String? = null,
    val message: String? = null,
)

@HiltViewModel
class ImageManagerViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val imageManager: ImageManager,
    private val imageRegistry: ImageRegistry,
) : ViewModel() {

    private val _state = MutableStateFlow(ImageManagerUiState())
    val state: StateFlow<ImageManagerUiState> = _state.asStateFlow()

    init {
        loadImages()
        observeWorkManagerDownloads()
    }

    fun loadImages() {
        val downloadedVersions = imageManager.getDownloadedImages()

        val imageStates = imageRegistry.availableImages.map { image ->
            val isReady = image.version in downloadedVersions
            val inspection = if (isReady) imageManager.inspectImage(image.version) else null
            ImageItemState(
                image = image,
                status = if (isReady) ImageStatus.READY else ImageStatus.NOT_DOWNLOADED,
                installedSizeMb = if (isReady) imageManager.getInstalledImageSizeBytes(image.version) / (1024L * 1024L) else 0L,
                inspection = inspection,
            )
        }

        val usedMb = imageManager.getTotalUsedStorageBytes() / (1024L * 1024L)

        _state.update {
            it.copy(
                images = imageStates,
                usedStorageMb = usedMb,
                availableStorageMb = getAvailableStorageMb(),
                downloadedCount = downloadedVersions.size,
            )
        }
    }

    fun downloadImage(image: SystemImage) {
        if (image.downloadUrl.isBlank() || image.sha256.isBlank()) {
            _state.update {
                it.copy(
                    message = "${image.displayName} is not hosted yet — use Import Local ROM to load a .tar.gz or .img file."
                )
            }
            return
        }
        ImageDownloadWorker.enqueue(context, image)
        _state.update { current ->
            current.copy(
                images = current.images.map { item ->
                    if (item.image.version == image.version) {
                        item.copy(status = ImageStatus.DOWNLOADING, downloadProgress = 0f, errorMessage = null)
                    } else item
                }
            )
        }
    }

    fun importLocalImage(version: String, uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(importingVersion = version, message = null) }
            val fileName = resolveDisplayName(uri)
            imageManager.importLocalImage(version, uri, fileName)
                .onSuccess { inspection ->
                    loadImages()
                    val summary = when {
                        inspection.isValidAndroidRootfs ->
                            "Imported Android ${inspection.androidRelease ?: version} rootfs (${inspection.sizeMb} MB)"
                        inspection.isRawVmImage ->
                            "Imported raw VM disk image (${inspection.sizeMb} MB)"
                        else ->
                            "Imported archive, missing: ${inspection.missingComponents.joinToString()}"
                    }
                    _state.update { it.copy(importingVersion = null, message = summary) }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            importingVersion = null,
                            message = "Import failed: ${error.message ?: "Unknown error"}",
                        )
                    }
                }
        }
    }

    fun deleteImage(version: String) {
        cancelDownload(version)
        imageManager.deleteImage(version)
        loadImages()
        _state.update { it.copy(message = "Deleted Android $version image") }
    }

    fun cancelDownload(version: String) {
        ImageDownloadWorker.cancel(context, version)
        imageManager.deleteImage(version)
        _state.update { state ->
            state.copy(
                images = state.images.map { item ->
                    if (item.image.version == version) {
                        item.copy(
                            status = ImageStatus.NOT_DOWNLOADED,
                            downloadProgress = 0f,
                            errorMessage = null,
                        )
                    } else item
                }
            )
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    private fun observeWorkManagerDownloads() {
        val workManager = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
        imageRegistry.availableImages.forEach { image ->
            viewModelScope.launch {
                workManager.getWorkInfosForUniqueWorkFlow(ImageDownloadWorker.workName(image.version))
                    .collect { infos ->
                        val info = infos.firstOrNull() ?: return@collect
                        when (info.state) {
                            WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING -> {
                                val statusName = info.progress.getString(ImageDownloadWorker.KEY_STATUS)
                                val parsed = statusName?.let { runCatching { ImageStatus.valueOf(it) }.getOrNull() }
                                    ?: ImageStatus.DOWNLOADING
                                val progress = info.progress.getFloat(ImageDownloadWorker.KEY_PROGRESS, 0f)
                                _state.update { current ->
                                    current.copy(
                                        images = current.images.map { item ->
                                            if (item.image.version == image.version) {
                                                item.copy(status = parsed, downloadProgress = progress, errorMessage = null)
                                            } else item
                                        }
                                    )
                                }
                            }
                            WorkInfo.State.SUCCEEDED -> loadImages()
                            WorkInfo.State.FAILED -> {
                                val err = info.outputData.getString(ImageDownloadWorker.KEY_ERROR) ?: "Download failed"
                                _state.update { current ->
                                    current.copy(
                                        images = current.images.map { item ->
                                            if (item.image.version == image.version) {
                                                item.copy(status = ImageStatus.ERROR, errorMessage = err)
                                            } else item
                                        },
                                        message = err,
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun getAvailableStorageMb(): Long = try {
        val stat = StatFs(android.os.Environment.getDataDirectory().path)
        stat.availableBytes / (1024 * 1024)
    } catch (_: Exception) {
        0L
    }
}
