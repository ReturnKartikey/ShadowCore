package com.shadowcore.app.ui.screens.activation

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shadowcore.app.engine.ActivationState
import com.shadowcore.app.ui.theme.VeError
import com.shadowcore.app.ui.theme.VeRunning

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivationScreen(
    onBack: () -> Unit,
    onActivated: () -> Unit,
    viewModel: ActivationViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Automatically re-check statuses when returning from Settings or Shizuku
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAll()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val openDeveloperSettings: () -> Unit = {
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        runCatching { context.startActivity(devIntent) }
            .onFailure {
                runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
            }
    }

    val openShizukuDownload: () -> Unit = {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
            )
        }
    }

    val openShizukuApp: () -> Unit = {
        val launchIntent = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        if (launchIntent != null) {
            runCatching { context.startActivity(launchIntent) }
        } else {
            openShizukuDownload()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Activate Shizuku", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refreshAll) {
                        Icon(Icons.Rounded.Refresh, "Refresh status")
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
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ElevatedCard(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Security, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                    Text("Privileged Access Without Root", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Shizuku grants ADB-level shell access (for AVF commands and system checks) over Wireless Debugging or USB ADB. Status refreshes automatically when you return.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            ActivationStepCard(
                stepNumber = 1,
                title = "Developer Options",
                description = "Settings → About Phone → Tap Build Number 7 times.",
                icon = Icons.Rounded.DeveloperMode,
                isCompleted = state.devOptionsEnabled || state.shizukuRunning,
                isActive = !state.devOptionsEnabled && !state.shizukuRunning,
                actionText = "Open Settings",
                onAction = openDeveloperSettings,
            )

            ActivationStepCard(
                stepNumber = 2,
                title = "Wireless Debugging (or USB ADB)",
                description = "Enable Wireless Debugging while on Wi-Fi, or start Shizuku via USB ADB.",
                icon = Icons.Rounded.Wifi,
                isCompleted = state.wirelessDebuggingEnabled || state.shizukuRunning,
                isActive = state.devOptionsEnabled && !state.wirelessDebuggingEnabled && !state.shizukuRunning,
                actionText = "Open Developer Options",
                onAction = openDeveloperSettings,
            )

            ActivationStepCard(
                stepNumber = 3,
                title = "Install Shizuku",
                description = "Install Shizuku from Play Store or shizuku.rikka.app.",
                icon = Icons.Rounded.InstallMobile,
                isCompleted = state.shizukuInstalled,
                isActive = !state.shizukuInstalled,
                actionText = "Get Shizuku",
                onAction = openShizukuDownload,
            )

            ActivationStepCard(
                stepNumber = 4,
                title = "Start Shizuku Service",
                description = "Open Shizuku and start it via Wireless Debugging pairing or ADB.",
                icon = Icons.Rounded.PlayArrow,
                isCompleted = state.shizukuRunning,
                isActive = state.shizukuInstalled && !state.shizukuRunning,
                actionText = "Open Shizuku",
                onAction = openShizukuApp,
            )

            ActivationStepCard(
                stepNumber = 5,
                title = "Grant Permission",
                description = "Allow ShadowCore to bind to the Shizuku service.",
                icon = Icons.Rounded.VerifiedUser,
                isCompleted = state.shizukuPermissionGranted || state.activationState is ActivationState.Activated,
                isActive = state.shizukuRunning && !state.shizukuPermissionGranted,
                actionText = "Grant Access",
                onAction = viewModel::requestShizukuPermission,
            )

            if (state.activationState is ActivationState.Error) {
                val msg = (state.activationState as ActivationState.Error).message
                Text(msg, style = MaterialTheme.typography.bodySmall, color = VeError)
            } else if (state.activationState is ActivationState.PermissionDenied) {
                Text(
                    "Shizuku permission was denied. Tap Grant Access or enable ShadowCore inside Shizuku.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VeError,
                )
            }

            AnimatedVisibility(
                visible = state.activationState is ActivationState.Activated,
                enter = fadeIn() + expandVertically(),
            ) {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = VeRunning.copy(alpha = 0.12f)),
                    border = BorderStroke(1.dp, VeRunning.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = VeRunning, modifier = Modifier.size(44.dp))
                        Text("ShadowCore Activated!", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = VeRunning)
                        Text(
                            "Shizuku binder is active and permission is granted.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Button(onClick = onActivated) {
                            Text("Continue")
                        }
                    }
                }
            }

            Text(
                "Note: Wireless Debugging Shizuku permissions reset after device reboot.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun ActivationStepCard(
    stepNumber: Int,
    title: String,
    description: String,
    icon: ImageVector,
    isCompleted: Boolean,
    isActive: Boolean,
    actionText: String,
    onAction: () -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = when {
            isCompleted -> BorderStroke(1.dp, VeRunning.copy(alpha = 0.45f))
            isActive -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
            else -> null
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (isCompleted) VeRunning.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isCompleted) {
                            Icon(Icons.Rounded.Check, null, tint = VeRunning, modifier = Modifier.size(20.dp))
                        } else {
                            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text("Step $stepNumber • $title", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!isCompleted) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (isActive) {
                        Button(onClick = onAction) { Text(actionText) }
                    } else {
                        OutlinedButton(onClick = onAction) { Text(actionText) }
                    }
                }
            }
        }
    }
}
