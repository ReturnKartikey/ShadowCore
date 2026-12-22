package com.shadowcore.app.ui.screens.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shadowcore.app.domain.model.CapabilityTier
import com.shadowcore.app.domain.model.VeState
import com.shadowcore.app.ui.components.VmCard
import com.shadowcore.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onNavigateToCreate: () -> Unit,
    onNavigateToDetail: (String) -> Unit,
    onNavigateToConsole: (String) -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToActivation: () -> Unit = {},
    onNavigateToImageManager: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val json = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                if (!json.isNullOrBlank()) {
                    viewModel.importProfilesJson(json)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshReadiness()
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let {
            snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Short)
            viewModel.clearError()
        }
    }
    LaunchedEffect(state.successMessage) {
        state.successMessage?.let {
            snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Short)
            viewModel.clearSuccess()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LargeTopAppBar(
                title = {
                    Column {
                        Text("ShadowCore", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = state.readiness?.summaryLabel ?: state.capabilityTier.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            color = when {
                                state.isRealVirtualization -> VeRunning
                                state.readiness?.hasAvfService == true -> TierAvf
                                else -> when (state.capabilityTier) {
                                    CapabilityTier.TIER_0_UNSUPPORTED -> TierUnsupported
                                    CapabilityTier.TIER_1_CONTAINER -> TierContainer
                                    CapabilityTier.TIER_2_AVF -> TierAvf
                                    CapabilityTier.TIER_3_HARDWARE_ACCELERATED -> TierHardware
                                }
                            },
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) }) {
                        Icon(Icons.Rounded.FileOpen, contentDescription = "Import profile JSON")
                    }
                    IconButton(onClick = onNavigateToActivation) {
                        Icon(Icons.Rounded.Security, contentDescription = "Activate Shizuku")
                    }
                    IconButton(onClick = onNavigateToImageManager) {
                        Icon(Icons.Rounded.Download, contentDescription = "Guest OS Images")
                    }
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNavigateToCreate,
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                text = { Text("New Environment") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            )
        },
    ) { padding ->
        if (state.isLoading) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else if (state.veProfiles.isEmpty()) {
            EmptyState(
                onCreateClick = onNavigateToCreate,
                onImportRomClick = onNavigateToImageManager,
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            val runningCount = state.veProfiles.count { it.state is VeState.Running }
            val displayedProfiles = state.filteredProfiles

            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    OverviewDashboardCard(
                        totalCount = state.veProfiles.size,
                        runningCount = runningCount,
                        readyRomCount = state.readiness?.readyImageVersions?.size ?: 0,
                        isRealEngine = state.isRealVirtualization,
                    )
                }

                if (state.veProfiles.size > 1) {
                    item {
                        OutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = viewModel::updateSearchQuery,
                            placeholder = { Text("Search environments…") },
                            leadingIcon = { Icon(Icons.Rounded.Search, null) },
                            trailingIcon = {
                                if (state.searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                        Icon(Icons.Rounded.Close, "Clear search")
                                    }
                                }
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                items(
                    items = displayedProfiles,
                    key = { it.id },
                ) { profile ->
                    VmCard(
                        profile = profile,
                        onClick = {
                            if (profile.state is VeState.Running) {
                                onNavigateToConsole(profile.id)
                            } else {
                                onNavigateToDetail(profile.id)
                            }
                        },
                        onQuickStart = { onNavigateToConsole(profile.id) },
                        onQuickStop = { viewModel.stopVe(profile.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
                item { Spacer(modifier = Modifier.height(80.dp)) }
            }
        }
    }
}

@Composable
private fun OverviewDashboardCard(
    totalCount: Int,
    runningCount: Int,
    readyRomCount: Int,
    isRealEngine: Boolean,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "VIRTUAL ENVIRONMENTS",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    letterSpacing = 0.5.sp,
                )
                Text(
                    text = "$totalCount configured • $readyRomCount ROM(s) ready",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (isRealEngine) "Real execution backend active" else "Preview mode — see Settings for runtime blockers",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isRealEngine) VeRunning else VePaused,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        if (runningCount > 0) VeRunning.copy(alpha = 0.15f)
                        else MaterialTheme.colorScheme.surfaceContainer
                    )
                    .border(
                        1.dp,
                        if (runningCount > 0) VeRunning.copy(alpha = 0.4f) else Color.Transparent,
                        RoundedCornerShape(20.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                if (runningCount > 0) {
                    val pulse = rememberInfiniteTransition(label = "pulse").animateFloat(
                        initialValue = 0.4f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
                        label = "p"
                    )
                    Box(
                        modifier = Modifier.size(8.dp).clip(CircleShape).background(VeRunning.copy(alpha = pulse.value))
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = if (runningCount > 0) "$runningCount Active" else "All Stopped",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (runningCount > 0) VeRunning else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EmptyState(
    onCreateClick: () -> Unit,
    onImportRomClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Memory,
            contentDescription = null,
            modifier = Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
        )
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "No Virtual Environments Yet",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Create an environment profile (Android 9, 11, 13, or 15) and import a guest rootfs or VM image to prepare it for boot.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onImportRomClick) {
                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Guest Images")
            }
            Button(onClick = onCreateClick) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("New Environment")
            }
        }
    }
}
