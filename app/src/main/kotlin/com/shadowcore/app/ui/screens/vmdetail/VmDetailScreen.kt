package com.shadowcore.app.ui.screens.vmdetail

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shadowcore.app.domain.model.VeCategory
import com.shadowcore.app.domain.model.VeProfile
import com.shadowcore.app.domain.model.VeState
import com.shadowcore.app.ui.components.AndroidVersionBadge
import com.shadowcore.app.ui.components.ResourceBar
import com.shadowcore.app.ui.components.StatusIndicator
import com.shadowcore.app.ui.theme.VeError
import com.shadowcore.app.ui.theme.VePaused
import com.shadowcore.app.ui.theme.VeRunning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VmDetailScreen(
    onBack: () -> Unit,
    onNavigateToConsole: (String) -> Unit,
    onNavigateToImageManager: () -> Unit = {},
    onNavigateToActivation: () -> Unit = {},
    viewModel: VmDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showDeleteDialog by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val json = viewModel.buildExportJson() ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(json)
                    }
                }
            }
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let { snackbarHostState.showSnackbar(it); viewModel.clearMessage() }
    }
    LaunchedEffect(state.isDeleted) { if (state.isDeleted) onBack() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(state.profile?.name ?: "Environment Details") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                    }
                },
                actions = {
                    if (state.profile != null) {
                        IconButton(onClick = viewModel::openEditDialog) {
                            Icon(Icons.Rounded.Edit, "Edit environment")
                        }
                        IconButton(
                            onClick = {
                                val fileName = (state.profile?.name ?: "shadowcore_ve")
                                    .lowercase()
                                    .replace(Regex("[^a-z0-9]+"), "_") + ".json"
                                exportLauncher.launch(fileName)
                            }
                        ) {
                            Icon(Icons.Rounded.IosShare, "Export profile JSON")
                        }
                    }
                },
            )
        },
    ) { padding ->
        val profile = state.profile
        if (state.isLoading || profile == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Status Header Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                shape = MaterialTheme.shapes.large,
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(profile.category.icon, null, Modifier.size(32.dp), tint = profile.category.gradientStart)
                        Column(Modifier.weight(1f)) {
                            Text(profile.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AndroidVersionBadge(version = profile.androidVersion)
                                Text("• ${state.installedAppCount} apps", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        StatusIndicator(state = profile.state, size = 14.dp)
                    }

                    if (profile.state is VeState.Error) {
                        Spacer(Modifier.height(10.dp))
                        Card(
                            colors = CardDefaults.cardColors(containerColor = VeError.copy(alpha = 0.12f)),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.ErrorOutline, null, tint = VeError, modifier = Modifier.size(18.dp))
                                Text(profile.state.message, color = VeError, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    if (profile.state is VeState.Running) {
                        Spacer(Modifier.height(10.dp))
                        Card(
                            onClick = { onNavigateToConsole(profile.id) },
                            colors = CardDefaults.cardColors(containerColor = VeRunning.copy(alpha = 0.12f)),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(Icons.Rounded.Terminal, null, tint = VeRunning, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Environment is running — tap to open", fontWeight = FontWeight.SemiBold, color = VeRunning, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    ResourceBar(label = "RAM (Allocated)", usedText = "${profile.usedRamMb}MB", totalText = "${profile.allocatedRamMb}MB", progress = profile.ramUsagePercent)
                    Spacer(Modifier.height(8.dp))
                    val effectiveStorageMb = maxOf(profile.usedStorageMb, state.diskUsageMb)
                    ResourceBar(
                        label = "Storage (On Disk)",
                        usedText = "${effectiveStorageMb}MB",
                        totalText = "%.1fGB".format(profile.allocatedStorageGb),
                        progress = if (profile.allocatedStorageMb > 0) effectiveStorageMb.toFloat() / profile.allocatedStorageMb else 0f,
                    )
                }
            }

            // Contextual readiness notices
            if (!state.isImageReady) {
                Card(
                    onClick = onNavigateToImageManager,
                    colors = CardDefaults.cardColors(containerColor = VePaused.copy(alpha = 0.12f)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Download, null, tint = VePaused)
                        Column(Modifier.weight(1f)) {
                            Text("${profile.androidVersion.displayName} image not installed", style = MaterialTheme.typography.titleSmall, color = VePaused)
                            Text("Tap to import a local rootfs / .img archive.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Rounded.ChevronRight, null, tint = VePaused)
                    }
                }
            }

            state.readiness?.let { readiness ->
                if (readiness.hasAvfService && !readiness.hasManageVmPermission) {
                    Card(
                        onClick = onNavigateToActivation,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Security, null)
                            Column(Modifier.weight(1f)) {
                                Text("AVF detected — permission required", style = MaterialTheme.typography.titleSmall)
                                Text("Tap to configure Shizuku or grant MANAGE_VIRTUAL_MACHINE via ADB.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            // Primary Action Row
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (profile.state.canStart) {
                    Button(
                        onClick = { onNavigateToConsole(profile.id) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null)
                        Spacer(Modifier.width(4.dp))
                        Text("Start")
                    }
                }
                if (profile.state is VeState.Running) {
                    Button(
                        onClick = { onNavigateToConsole(profile.id) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = VeRunning),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null)
                        Spacer(Modifier.width(4.dp))
                        Text("Open")
                    }
                }
                if (profile.state.canStop) {
                    OutlinedButton(onClick = viewModel::stopVe, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Stop, null)
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                }
            }

            // AVF Pre-flight Checklist
            state.preflightReport?.let { preflight ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("AVF Pre-flight Check", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${preflight.passCount} pass • ${preflight.warnCount} warn • ${preflight.failCount} fail",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (preflight.canBoot) VeRunning else VeError,
                            )
                        }
                        HorizontalDivider()
                        preflight.checks.forEach { item ->
                            val tint = when (item.status) {
                                com.shadowcore.app.engine.avf.PreflightStatus.PASS -> VeRunning
                                com.shadowcore.app.engine.avf.PreflightStatus.WARN -> VePaused
                                com.shadowcore.app.engine.avf.PreflightStatus.FAIL -> VeError
                            }
                            val symbol = when (item.status) {
                                com.shadowcore.app.engine.avf.PreflightStatus.PASS -> "✓"
                                com.shadowcore.app.engine.avf.PreflightStatus.WARN -> "!"
                                com.shadowcore.app.engine.avf.PreflightStatus.FAIL -> "✗"
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(symbol, color = tint, fontWeight = FontWeight.Bold)
                                Column(Modifier.weight(1f)) {
                                    Text(item.title, style = MaterialTheme.typography.labelLarge)
                                    Text(item.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            // Configuration
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Configuration", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = viewModel::previewVmConfig) {
                            Text("View VM Config JSON")
                        }
                    }
                    HorizontalDivider()
                    SettingRow("Network Isolation", if (profile.isNetworkIsolated) "Enabled (net=false)" else "Disabled (net=true)")
                    SettingRow("Guest Root Access", if (profile.hasRootAccess) "Enabled in config" else "Disabled")
                    SettingRow("Category", profile.category.displayName)
                    SettingRow("Host Tier", profile.executionTier.displayName)
                    SettingRow("Android Version", profile.androidVersion.fullDisplayName)
                    SettingRow("Snapshot", if (profile.hasSnapshot) "Saved" else "None")
                }
            }

            // Snapshots & Clone
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Snapshots & Cloning", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    HorizontalDivider()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = viewModel::createSnapshot, enabled = !state.isSnapshotting) {
                            Icon(Icons.Rounded.Save, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.isSnapshotting) "Working…" else "Save Snapshot")
                        }
                        if (profile.hasSnapshot) {
                            OutlinedButton(onClick = viewModel::restoreSnapshot, enabled = !state.isSnapshotting) {
                                Icon(Icons.Rounded.Restore, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Restore")
                            }
                            TextButton(onClick = viewModel::deleteSnapshot) {
                                Text("Delete Snapshot")
                            }
                        }
                        OutlinedButton(onClick = viewModel::cloneVe) {
                            Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Clone")
                        }
                    }
                }
            }

            // Maintenance
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Maintenance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    HorizontalDivider()
                    TextButton(onClick = viewModel::repairVe, enabled = !state.isRepairing, modifier = Modifier.fillMaxWidth()) {
                        if (state.isRepairing) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Build, null)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(if (state.isRepairing) "Repairing…" else "Repair Environment")
                    }
                    TextButton(
                        onClick = { showDeleteDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(Icons.Rounded.Delete, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Delete Environment")
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (state.showEditDialog && state.profile != null) {
        EditProfileDialog(
            profile = state.profile!!,
            onDismiss = viewModel::dismissEditDialog,
            onSave = viewModel::saveProfileEdits,
        )
    }

    state.vmConfigPreview?.let { json ->
        AlertDialog(
            onDismissRequest = viewModel::dismissVmConfigPreview,
            title = { Text("AVF vm_config.json") },
            text = {
                Text(
                    text = json,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissVmConfigPreview) { Text("Close") }
            },
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete Environment?") },
            text = { Text("This will permanently delete \"${state.profile?.name}\", its data, and any saved snapshot.") },
            confirmButton = {
                TextButton(onClick = { showDeleteDialog = false; viewModel.deleteVe() }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { showDeleteDialog = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditProfileDialog(
    profile: VeProfile,
    onDismiss: () -> Unit,
    onSave: (String, VeCategory, Int, Int, Boolean, Boolean) -> Unit,
) {
    var name by remember(profile.id) { mutableStateOf(profile.name) }
    var category by remember(profile.id) { mutableStateOf(profile.category) }
    var ramMb by remember(profile.id) { mutableIntStateOf(profile.allocatedRamMb) }
    var storageMb by remember(profile.id) { mutableIntStateOf(profile.allocatedStorageMb) }
    var netIso by remember(profile.id) { mutableStateOf(profile.isNetworkIsolated) }
    var rootAccess by remember(profile.id) { mutableStateOf(profile.hasRootAccess) }

    val ramOptions = listOf(512, 1024, 1536, 2048, 3072, 4096, 6144, 8192)
    val storageOptions = listOf(4096, 8192, 12288, 16384, 24576, 32768)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Environment") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Environment Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Category", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VeCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.displayName) },
                        )
                    }
                }
                Text("RAM: ${ramMb} MB", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = ramOptions.indexOfFirst { it >= ramMb }.coerceAtLeast(0).toFloat(),
                    onValueChange = { ramMb = ramOptions[it.toInt().coerceIn(ramOptions.indices)] },
                    valueRange = 0f..(ramOptions.lastIndex).toFloat(),
                    steps = ramOptions.size - 2,
                )
                Text("Storage Quota: ${storageMb / 1024} GB", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = storageOptions.indexOfFirst { it >= storageMb }.coerceAtLeast(0).toFloat(),
                    onValueChange = { storageMb = storageOptions[it.toInt().coerceIn(storageOptions.indices)] },
                    valueRange = 0f..(storageOptions.lastIndex).toFloat(),
                    steps = storageOptions.size - 2,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Network Isolation")
                    Switch(checked = netIso, onCheckedChange = { netIso = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Guest Root Access")
                    Switch(checked = rootAccess, onCheckedChange = { rootAccess = it })
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(name, category, ramMb, storageMb, netIso, rootAccess) }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun SettingRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}
