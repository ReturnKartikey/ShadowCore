package com.shadowcore.app.ui.screens.imagemanager

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shadowcore.app.engine.ImageStatus
import com.shadowcore.app.ui.theme.VeDownloading
import com.shadowcore.app.ui.theme.VeError
import com.shadowcore.app.ui.theme.VePaused
import com.shadowcore.app.ui.theme.VeRunning

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageManagerScreen(
    onBack: () -> Unit,
    viewModel: ImageManagerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingImportVersion by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val targetVersion = pendingImportVersion
        pendingImportVersion = null
        if (uri != null && targetVersion != null) {
            viewModel.importLocalImage(targetVersion, uri)
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Long)
            viewModel.clearMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Guest OS Images", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Import local rootfs / .img or download published images",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            item {
                StorageInfoCard(
                    usedMb = state.usedStorageMb,
                    availableMb = state.availableStorageMb,
                    downloadedCount = state.downloadedCount,
                )
            }

            items(state.images, key = { it.image.version }) { itemState ->
                SystemImageCard(
                    item = itemState,
                    isImporting = state.importingVersion == itemState.image.version,
                    onDownload = { viewModel.downloadImage(itemState.image) },
                    onImport = {
                        pendingImportVersion = itemState.image.version
                        importLauncher.launch(arrayOf("*/*"))
                    },
                    onDelete = { viewModel.deleteImage(itemState.image.version) },
                    onCancel = { viewModel.cancelDownload(itemState.image.version) },
                )
            }
        }
    }
}

@Composable
private fun StorageInfoCard(
    usedMb: Long,
    availableMb: Long,
    downloadedCount: Int,
) {
    ElevatedCard(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "LOCAL IMAGE STORAGE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "$downloadedCount ready • ${usedMb} MB used",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                "%.1f GB free".format(availableMb / 1024f),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun SystemImageCard(
    item: ImageItemState,
    isImporting: Boolean,
    onDownload: () -> Unit,
    onImport: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val image = item.image
    val statusColor = when (item.status) {
        ImageStatus.READY -> if (item.inspection?.isReadyForBoot == true) VeRunning else VePaused
        ImageStatus.DOWNLOADING, ImageStatus.DOWNLOADED, ImageStatus.EXTRACTING -> VeDownloading
        ImageStatus.ERROR -> VeError
        ImageStatus.NOT_DOWNLOADED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${image.displayName} (${image.codeName})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "API ${image.apiLevel} • Est. ${image.downloadSizeMb} MB" +
                            if (item.installedSizeMb > 0L) " • On disk: ${item.installedSizeMb} MB" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                AssistChip(
                    onClick = {},
                    label = {
                        Text(
                            when {
                                isImporting -> "Importing…"
                                item.status == ImageStatus.READY && item.inspection?.isValidAndroidRootfs == true -> "Valid Rootfs"
                                item.status == ImageStatus.READY && item.inspection?.isRawVmImage == true -> "Disk Image"
                                item.status == ImageStatus.READY -> "Incomplete"
                                item.status == ImageStatus.DOWNLOADING -> "Downloading"
                                item.status == ImageStatus.EXTRACTING -> "Extracting"
                                item.status == ImageStatus.ERROR -> "Error"
                                item.isRemotePublished -> "Available"
                                else -> "Local Only"
                            },
                            color = statusColor,
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                )
            }

            if (isImporting || item.status == ImageStatus.DOWNLOADING || item.status == ImageStatus.EXTRACTING) {
                if (item.status == ImageStatus.DOWNLOADING && item.downloadProgress > 0f) {
                    LinearProgressIndicator(
                        progress = { item.downloadProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            item.errorMessage?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = VeError,
                )
            }

            item.inspection?.let { inspection ->
                if (inspection.diskImageFormat == com.shadowcore.app.engine.DiskImageFormat.ANDROID_SPARSE) {
                    Text(
                        text = "Detected: ${inspection.diskImageFormat.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = VePaused,
                    )
                } else if (!inspection.isReadyForBoot && inspection.missingComponents.isNotEmpty()) {
                    Text(
                        text = "Missing: ${inspection.missingComponents.joinToString()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = VePaused,
                    )
                } else if (inspection.diskImageFormat != null) {
                    Text(
                        text = "Format: ${inspection.diskImageFormat.label} (${inspection.sizeMb} MB)",
                        style = MaterialTheme.typography.bodySmall,
                        color = VeRunning,
                    )
                } else if (inspection.androidRelease != null) {
                    Text(
                        text = "Detected Android ${inspection.androidRelease} (API ${inspection.sdkLevel ?: "?"}) • ABI ${inspection.cpuAbi ?: "unknown"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = VeRunning,
                    )
                }
            }

            if (!item.isRemotePublished && item.status == ImageStatus.NOT_DOWNLOADED) {
                Text(
                    text = "No official remote asset published yet. Import a local .tar.gz/.tgz rootfs or .img/.qcow2 disk image.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                when {
                    item.status == ImageStatus.DOWNLOADING || item.status == ImageStatus.EXTRACTING -> {
                        OutlinedButton(onClick = onCancel) {
                            Icon(Icons.Rounded.Close, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Cancel")
                        }
                    }
                    item.status == ImageStatus.READY -> {
                        OutlinedButton(onClick = onImport, enabled = !isImporting) {
                            Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Replace")
                        }
                        TextButton(
                            onClick = onDelete,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) {
                            Icon(Icons.Rounded.Delete, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Delete")
                        }
                    }
                    else -> {
                        OutlinedButton(onClick = onImport, enabled = !isImporting) {
                            Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Import Local ROM")
                        }
                        if (item.isRemotePublished) {
                            Button(onClick = onDownload, enabled = !isImporting) {
                                Icon(Icons.Rounded.Download, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Download")
                            }
                        }
                    }
                }
            }
        }
    }
}
