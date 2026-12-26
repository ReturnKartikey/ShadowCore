package com.shadowcore.app.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shadowcore.app.domain.model.CapabilityTier
import com.shadowcore.app.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onNavigateToPremium: () -> Unit = {},
    onNavigateToActivation: () -> Unit = {},
    onNavigateToImageManager: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let {
            snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Short)
            viewModel.clearSnackbarMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refreshDiagnostics) {
                        Icon(Icons.Rounded.Refresh, "Refresh diagnostics")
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Virtualization Engine & Full-OS Runtime Readiness
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Memory, null, tint = MaterialTheme.colorScheme.primary)
                        Text("Full-OS Runtime Diagnostics", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider()

                    SettingInfoRow("Active Backend", state.engineName, if (state.isRealVirtualization) VeRunning else VePaused)
                    SettingInfoRow("Execution Mode", if (state.isRealVirtualization) "Real Virtualization" else "Preview / Sandbox Only")

                    state.readinessReport?.let { readiness ->
                        SettingInfoRow("Status", readiness.summaryLabel)
                        SettingInfoRow("ABIs", readiness.supportedAbis.joinToString())
                        SettingInfoRow("AVF Binary", if (readiness.hasAvfBinary) "✓ Present" else "✗ Missing")
                        SettingInfoRow("MANAGE_VM Perm", if (readiness.hasManageVmPermission) "✓ Granted" else "✗ Not granted")
                        SettingInfoRow("/dev/kvm", if (readiness.hasKvmDevice) "✓ Readable" else "✗ Blocked/absent")
                        SettingInfoRow("/dev/gunyah", if (readiness.hasGunyahDevice) "✓ Readable" else "✗ Blocked/absent")
                        SettingInfoRow("/dev/binder", if (readiness.hasBinderDevice) "✓ Present" else "✗ Absent")
                        SettingInfoRow("Guest Runtimes", if (readiness.guestRuntimeBinaries.isEmpty()) "None bundled" else readiness.guestRuntimeBinaries.joinToString())
                        SettingInfoRow("Ready ROMs", "${readiness.readyImageVersions.size} installed")

                        if (readiness.blockers.isNotEmpty()) {
                            HorizontalDivider(Modifier.padding(vertical = 4.dp))
                            Text("Remaining Blockers", style = MaterialTheme.typography.labelLarge, color = VePaused)
                            readiness.blockers.forEach { blocker ->
                                Text("• $blocker", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }

                        if (readiness.hasAvfService && !readiness.hasManageVmPermission) {
                            Spacer(Modifier.height(4.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        state.adbGrantCommand,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("ADB command", state.adbGrantCommand))
                                            viewModel.notifyCopied("ADB command")
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, "Copy ADB command", Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = onNavigateToActivation, modifier = Modifier.weight(1f)) {
                            Text("Shizuku")
                        }
                        OutlinedButton(onClick = onNavigateToImageManager, modifier = Modifier.weight(1f)) {
                            Text("Guest ROMs")
                        }
                    }

                    HorizontalDivider(Modifier.padding(vertical = 4.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = viewModel::probeAvfViaShizuku,
                            enabled = state.isShizukuGranted && !state.isProbingAvf,
                            modifier = Modifier.weight(1f),
                        ) {
                            if (state.isProbingAvf) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (state.isProbingAvf) "Probing…" else "Probe AVF")
                        }

                        if (state.readinessReport?.hasManageVmPermission != true) {
                            FilledTonalButton(
                                onClick = viewModel::grantManageVmViaShizuku,
                                enabled = state.isShizukuGranted && !state.isGrantingVmPermission,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (state.isGrantingVmPermission) "Granting…" else "Grant VM Perm")
                            }
                        }
                    }

                    state.liveAvfCapabilities?.let { caps ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("LIVE SHIZUKU PROBE (${caps.privilegeLabel})", style = MaterialTheme.typography.labelSmall, color = VeRunning)
                                Text(
                                    "vm=${caps.vmBinaryExists} • kvm=${caps.kvmExists} • gunyah=${caps.gunyahExists} • gzvm=${caps.gzvmExists} • selinux=${caps.selinuxMode}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                )
                                if (caps.vmCapabilityOutput.isNotBlank()) {
                                    Text("vm capability: ${caps.vmCapabilityOutput}", fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                }
                                if (caps.vmListOutput.isNotBlank()) {
                                    Text("vm list: ${caps.vmListOutput}", fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                }
                                if (state.runningAvfVmIds.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            "Active PIDs: ${state.runningAvfVmIds.joinToString()}",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                            color = VePaused,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TextButton(onClick = viewModel::stopAllAvfVms) {
                                            Text("Stop All", color = VeError)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Device Capability
            state.capabilityReport?.let { report ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Security, null, tint = MaterialTheme.colorScheme.secondary)
                            Text("Device Hardware", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        HorizontalDivider()

                        val tierColor = when (report.tier) {
                            CapabilityTier.TIER_0_UNSUPPORTED -> TierUnsupported
                            CapabilityTier.TIER_1_CONTAINER -> TierContainer
                            CapabilityTier.TIER_2_AVF -> TierAvf
                            CapabilityTier.TIER_3_HARDWARE_ACCELERATED -> TierHardware
                        }

                        SettingInfoRow("Tier", report.tier.displayName, tierColor)
                        SettingInfoRow("Device", report.deviceModel)
                        SettingInfoRow("Android API", "${report.androidVersion}")
                        SettingInfoRow("RAM", "${report.availableRamMb}MB / ${report.totalRamMb}MB")
                        SettingInfoRow("Free Storage", "%.1f GB".format(report.availableStorageMb / 1024f))
                    }
                }
            }

            // Storage & Maintenance
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.CleaningServices, null, tint = VePaused)
                        Text("Storage & Maintenance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider()
                    SettingInfoRow("Temporary Cache", state.cacheSizeMb)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        OutlinedButton(onClick = viewModel::clearCache) { Text("Clear Cache") }
                    }
                }
            }

            // Appearance
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    listOf(0 to "Auto (System)", 1 to "Light", 2 to "Dark").forEach { (mode, label) ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = state.themeMode == mode, onClick = { viewModel.setThemeMode(mode) })
                            Text(label, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }

            // About
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("About", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    HorizontalDivider()
                    SettingInfoRow("Version", state.appVersion)
                    Text(
                        "ShadowCore — Full-OS Android Virtualization Manager.\nZero ads. Zero tracking. Open architecture.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onNavigateToPremium) {
                        Text("Optional Supporter Unlock (Play Billing)")
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingInfoRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = valueColor)
    }
}
