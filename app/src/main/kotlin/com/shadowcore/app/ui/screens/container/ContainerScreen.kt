package com.shadowcore.app.ui.screens.container

import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.graphics.drawable.toBitmap
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shadowcore.app.ui.theme.VeError
import com.shadowcore.app.ui.theme.VePaused
import com.shadowcore.app.ui.theme.VeRunning

/**
 * Full-screen container surface hosting the virtual environment launcher,
 * live boot/runtime log console, APK installer, and virtual navigation bar.
 * Uses Material 3 tokens from ShadowCoreTheme (supports Light/Dark/Auto).
 */
@Composable
fun ContainerScreen(
    onBack: () -> Unit,
    viewModel: ContainerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val apkPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { viewModel.installApkFromUri(it, context) }
    }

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
        containerColor = MaterialTheme.colorScheme.background,
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            VirtualStatusBar(
                androidVersion = state.androidVersion,
                isRunning = state.isRunning,
                showConsole = state.showConsole,
                onBack = onBack,
                onToggleConsole = viewModel::toggleConsole,
                onStop = viewModel::stopContainer,
            )

            AnimatedVisibility(visible = state.showConsole) {
                BootConsolePanel(
                    logs = state.bootLogs,
                    isInputEnabled = state.isRunning && state.isRealVirtualization,
                    onSendCommand = viewModel::sendConsoleCommand,
                    onClear = viewModel::clearLogs,
                    onClose = viewModel::toggleConsole,
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when {
                    state.isBooting -> {
                        BootingOverlay(
                            bootPhase = state.bootPhase,
                            bootProgress = state.bootProgress,
                        )
                    }
                    state.isRunning -> {
                        VirtualLauncher(
                            veName = state.veName,
                            isRealVirtualization = state.isRealVirtualization,
                            installedApps = state.filteredApps,
                            searchQuery = state.appSearchQuery,
                            onSearchQueryChange = viewModel::updateAppSearchQuery,
                            onAppClick = { viewModel.launchApp(it) },
                            onAppLongClick = { viewModel.selectApp(it) },
                            onInstallApp = {
                                apkPickerLauncher.launch(
                                    arrayOf(
                                        "application/vnd.android.package-archive",
                                        "application/octet-stream",
                                    )
                                )
                            },
                        )
                    }
                    else -> {
                        StoppedOverlay(onStart = { viewModel.startContainer() })
                    }
                }

                if (state.isInstalling) {
                    InstallingModal(taskName = state.installingAppName ?: "Installing APK…")
                }

                state.selectedAppForDetail?.let { app ->
                    AppOptionsDialog(
                        app = app,
                        onDismiss = { viewModel.selectApp(null) },
                        onLaunch = {
                            viewModel.selectApp(null)
                            viewModel.launchApp(app.packageName)
                        },
                        onUninstall = { viewModel.uninstallApp(app.packageName) },
                    )
                }
            }

            VirtualNavBar(
                onBack = { viewModel.onVirtualBack() },
                onHome = { viewModel.onVirtualHome() },
                onRecents = { viewModel.onVirtualRecents() },
                isRunning = state.isRunning,
            )
        }
    }
}

@Composable
private fun VirtualStatusBar(
    androidVersion: String,
    isRunning: Boolean,
    showConsole: Boolean,
    onBack: () -> Unit,
    onToggleConsole: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, tonalElevation = 2.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Exit Container", modifier = Modifier.size(18.dp))
            }

            if (isRunning) {
                val pulseAnim = rememberInfiniteTransition(label = "statusPulse")
                val alpha by pulseAnim.animateFloat(
                    initialValue = 0.4f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
                    label = "statusAlpha",
                )
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(VeRunning.copy(alpha = alpha)),
                )
                Spacer(Modifier.width(6.dp))
            }

            Text(
                text = "ShadowCore • $androidVersion",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            IconButton(onClick = onToggleConsole, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Rounded.Terminal,
                    contentDescription = "Toggle boot console",
                    tint = if (showConsole) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }

            if (isRunning) {
                IconButton(onClick = onStop, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.StopCircle, "Stop container", tint = VeError, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun BootConsolePanel(
    logs: List<String>,
    isInputEnabled: Boolean,
    onSendCommand: (String) -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
) {
    var inputText by remember { mutableStateOf("") }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 140.dp, max = 230.dp),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "RUNTIME CONSOLE (${logs.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClear, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("Clear", fontSize = 11.sp)
                }
                IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, "Close console", modifier = Modifier.size(16.dp))
                }
            }
            Box(Modifier.weight(1f, fill = false).heightIn(max = 120.dp)) {
                if (logs.isEmpty()) {
                    Text(
                        "No log entries yet.",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(logs) { line ->
                            Text(
                                text = line,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    enabled = isInputEnabled,
                    singleLine = true,
                    placeholder = {
                        Text(
                            if (isInputEnabled) "Send command to VM stdin…" else "Interactive stdin requires running AVF VM",
                            fontSize = 11.sp,
                        )
                    },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    modifier = Modifier.weight(1f),
                )
                FilledTonalIconButton(
                    enabled = isInputEnabled && inputText.isNotBlank(),
                    onClick = {
                        val cmd = inputText
                        inputText = ""
                        onSendCommand(cmd)
                    },
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Send, "Send command", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun VirtualLauncher(
    veName: String,
    isRealVirtualization: Boolean,
    installedApps: List<VirtualApp>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onAppClick: (String) -> Unit,
    onAppLongClick: (VirtualApp) -> Unit,
    onInstallApp: () -> Unit,
) {
    val systemApps = installedApps.filter { it.isSystemApp }
    val userApps = installedApps.filter { !it.isSystemApp }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    veName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${installedApps.size} apps • Long press for options",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.width(8.dp))

            FilledTonalButton(onClick = onInstallApp, shape = MaterialTheme.shapes.medium) {
                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Install APK")
            }
        }

        if (!isRealVirtualization) {
            Surface(
                color = VePaused.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, VePaused.copy(alpha = 0.35f)),
                shape = MaterialTheme.shapes.medium,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Info, null, tint = VePaused, modifier = Modifier.size(16.dp))
                    Text(
                        text = "Preview Mode — APKs are parsed and persisted locally, but executing a full guest Android OS requires a native VM runtime + guest ROM image.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = { Text("Search apps…") },
            leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(Icons.Rounded.Close, "Clear search", Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth(),
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.weight(1f),
        ) {
            if (userApps.isNotEmpty()) {
                item(span = { GridItemSpan(4) }) {
                    SectionHeader("Installed APKs (${userApps.size})")
                }
                items(userApps, key = { it.packageName }) { app ->
                    AppGridItem(
                        label = app.appName,
                        icon = Icons.Rounded.Android,
                        iconDrawable = app.icon,
                        onClick = { onAppClick(app.packageName) },
                        onLongClick = { onAppLongClick(app) },
                        badge = "APK",
                    )
                }
            } else if (searchQuery.isBlank()) {
                item(span = { GridItemSpan(4) }) {
                    SectionHeader("Get Started")
                }
                item {
                    AppGridItem(
                        label = "Install APK",
                        icon = Icons.Rounded.Add,
                        onClick = onInstallApp,
                        isSpecial = true,
                    )
                }
            }

            if (systemApps.isNotEmpty()) {
                item(span = { GridItemSpan(4) }) {
                    SectionHeader(if (isRealVirtualization) "System Apps" else "Sample System Apps")
                }
                items(systemApps, key = { it.packageName }) { app ->
                    AppGridItem(
                        label = app.appName,
                        icon = when (app.packageName) {
                            "com.android.settings" -> Icons.Rounded.Settings
                            "com.android.calculator2" -> Icons.Rounded.Calculate
                            "com.android.contacts" -> Icons.Rounded.Contacts
                            "com.android.deskclock" -> Icons.Rounded.Schedule
                            else -> Icons.Rounded.Apps
                        },
                        iconDrawable = app.icon,
                        onClick = { onAppClick(app.packageName) },
                        onLongClick = { onAppLongClick(app) },
                    )
                }
            }

            if (installedApps.isEmpty() && searchQuery.isNotBlank()) {
                item(span = { GridItemSpan(4) }) {
                    Text(
                        "No apps match \"$searchQuery\".",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppGridItem(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    isSpecial: Boolean = false,
    badge: String? = null,
    iconDrawable: Drawable? = null,
) {
    val iconBitmap = remember(iconDrawable) {
        iconDrawable?.let { runCatching { it.toBitmap(width = 96, height = 96).asImageBitmap() }.getOrNull() }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    if (isSpecial) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHigh
                )
                .border(
                    1.dp,
                    if (isSpecial) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(16.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = label,
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)),
                )
            } else {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = if (isSpecial) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
            }

            if (badge != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.align(Alignment.TopEnd).padding(3.dp),
                ) {
                    Text(
                        badge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun InstallingModal(taskName: String) {
    Dialog(onDismissRequest = {}) {
        Card(
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator(strokeWidth = 3.dp, modifier = Modifier.size(44.dp))
                Text("ShadowCore Installer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(taskName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun AppOptionsDialog(
    app: VirtualApp,
    onDismiss: () -> Unit,
    onLaunch: () -> Unit,
    onUninstall: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(app.appName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Package: ${app.packageName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (app.versionName.isNotEmpty()) {
                    Text("Version: ${app.versionName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    if (app.isSystemApp) "Type: System / sample entry" else "Type: Imported APK",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = onLaunch) { Text("Launch") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!app.isSystemApp) {
                    TextButton(
                        onClick = onUninstall,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Uninstall") }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}

@Composable
private fun BootingOverlay(bootPhase: String, bootProgress: Float) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(32.dp),
        ) {
            val rotation by rememberInfiniteTransition(label = "bootSpin").animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing)),
                label = "bootRotation",
            )
            Icon(
                Icons.Rounded.Memory,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp).graphicsLayer { rotationZ = rotation },
            )
            Text("Booting Virtual Environment", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(bootPhase, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            LinearProgressIndicator(
                progress = { bootProgress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(0.7f),
            )
        }
    }
}

@Composable
private fun StoppedOverlay(onStart: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(Icons.Rounded.PowerSettingsNew, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(64.dp))
            Text("Virtual Environment Stopped", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onStart) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Start")
            }
        }
    }
}

@Composable
private fun VirtualNavBar(
    onBack: () -> Unit,
    onHome: () -> Unit,
    onRecents: () -> Unit,
    isRunning: Boolean,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, tonalElevation = 2.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, enabled = isRunning) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Virtual Back", modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = onHome, enabled = isRunning) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .border(2.dp, LocalContentColor.current.copy(alpha = if (isRunning) 0.8f else 0.3f), CircleShape),
                )
            }
            IconButton(onClick = onRecents, enabled = isRunning) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .border(2.dp, LocalContentColor.current.copy(alpha = if (isRunning) 0.8f else 0.3f), RoundedCornerShape(4.dp)),
                )
            }
        }
    }
}

data class VirtualApp(
    val packageName: String,
    val appName: String,
    val versionName: String = "",
    val isSystemApp: Boolean = false,
    val icon: Drawable? = null,
)
