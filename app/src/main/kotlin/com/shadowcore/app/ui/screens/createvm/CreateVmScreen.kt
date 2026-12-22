package com.shadowcore.app.ui.screens.createvm

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shadowcore.app.domain.model.AndroidVersion
import com.shadowcore.app.domain.model.VeCategory
import com.shadowcore.app.ui.theme.VePaused
import com.shadowcore.app.ui.theme.VeRunning

private val RAM_OPTIONS = listOf(512, 1024, 1536, 2048, 3072, 4096, 6144, 8192)
private val STORAGE_OPTIONS = listOf(4096, 8192, 12288, 16384, 24576, 32768)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CreateVmScreen(
    onBack: () -> Unit,
    viewModel: CreateVmViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(state.isCreated) {
        if (state.isCreated) onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Create Virtual Environment", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Spacer(Modifier.height(2.dp))

            // Name input
            OutlinedTextField(
                value = state.name,
                onValueChange = viewModel::updateName,
                label = { Text("Environment Name") },
                placeholder = { Text("e.g., Work Phone, Android 13 Lab") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                isError = state.errorMessage != null && state.name.isBlank(),
            )

            // Quick Presets
            Text("Quick Presets", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = { viewModel.applyPreset("light") }, label = { Text("Light (1GB / 4GB)") })
                AssistChip(onClick = { viewModel.applyPreset("balanced") }, label = { Text("Balanced (2GB / 8GB)") })
                AssistChip(onClick = { viewModel.applyPreset("gaming") }, label = { Text("Gaming (4GB / 16GB)") })
                AssistChip(onClick = { viewModel.applyPreset("privacy") }, label = { Text("Privacy (Offline)") })
            }

            // Android Version Selection
            Text("Guest Android Version", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AndroidVersion.entries.forEach { version ->
                    val isSelected = state.selectedVersion == version
                    val isImageReady = version.versionNumber in state.readyImageVersions
                    val bgColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHigh
                    val borderColor = if (isSelected) MaterialTheme.colorScheme.primary
                    else Color.Transparent

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(MaterialTheme.shapes.medium)
                            .border(2.dp, borderColor, MaterialTheme.shapes.medium)
                            .background(bgColor)
                            .clickable { viewModel.selectVersion(version) }
                            .padding(vertical = 12.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(version.displayName, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        Text(version.codeName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (isImageReady) "Ready" else "No ROM",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isImageReady) VeRunning else VePaused,
                        )
                    }
                }
            }

            // Category Selection
            Text("Category", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VeCategory.entries.forEach { category ->
                    val isSelected = state.selectedCategory == category
                    FilterChip(
                        selected = isSelected,
                        onClick = { viewModel.selectCategory(category) },
                        label = { Text(category.displayName) },
                        leadingIcon = { Icon(category.icon, null, Modifier.size(16.dp)) },
                    )
                }
            }

            // Discrete RAM Slider
            val ramIndex = RAM_OPTIONS.indexOfFirst { it >= state.allocatedRamMb }.coerceAtLeast(0)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("RAM Allocation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${state.allocatedRamMb} MB" + if (state.hostTotalRamMb > 0) " / ${state.hostTotalRamMb} MB host" else "",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (state.exceedsRecommendedRam) VePaused else MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = ramIndex.toFloat(),
                    onValueChange = { viewModel.updateRam(RAM_OPTIONS[it.toInt().coerceIn(RAM_OPTIONS.indices)]) },
                    valueRange = 0f..(RAM_OPTIONS.lastIndex).toFloat(),
                    steps = RAM_OPTIONS.size - 2,
                )
                if (state.exceedsRecommendedRam) {
                    Text(
                        "Warning: exceeds 65% of host RAM and may trigger low-memory kills.",
                        style = MaterialTheme.typography.labelSmall,
                        color = VePaused,
                    )
                }
            }

            // Discrete Storage Slider
            val storageIndex = STORAGE_OPTIONS.indexOfFirst { it >= state.allocatedStorageMb }.coerceAtLeast(0)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Storage Quota", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${state.allocatedStorageMb / 1024} GB" + if (state.hostAvailableStorageMb > 0L) " / ${state.hostAvailableStorageMb / 1024} GB free" else "",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (state.exceedsFreeStorage) VePaused else MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = storageIndex.toFloat(),
                    onValueChange = { viewModel.updateStorage(STORAGE_OPTIONS[it.toInt().coerceIn(STORAGE_OPTIONS.indices)]) },
                    valueRange = 0f..(STORAGE_OPTIONS.lastIndex).toFloat(),
                    steps = STORAGE_OPTIONS.size - 2,
                )
                if (state.exceedsFreeStorage) {
                    Text(
                        "Warning: quota exceeds currently free device storage.",
                        style = MaterialTheme.typography.labelSmall,
                        color = VePaused,
                    )
                }
            }

            // Toggles
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Network Isolation", style = MaterialTheme.typography.titleSmall)
                    Text("Sets network=false in VM runtime config", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = state.isNetworkIsolated, onCheckedChange = { viewModel.toggleNetworkIsolation() })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Guest Root Access", style = MaterialTheme.typography.titleSmall)
                    Text("Marks guest image config for sandboxed root (host stays safe)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = state.hasRootAccess, onCheckedChange = { viewModel.toggleRootAccess() })
            }

            state.errorMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Button(
                onClick = viewModel::createVe,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                enabled = !state.isCreating,
            ) {
                if (state.isCreating) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Create Virtual Environment", fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(modifier = Modifier.height(28.dp))
        }
    }
}
