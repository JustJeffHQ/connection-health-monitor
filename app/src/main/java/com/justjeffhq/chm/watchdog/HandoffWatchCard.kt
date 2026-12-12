package com.justjeffhq.connectionhealthmonitor.watchdog

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun HandoffWatchCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val state by WatchdogRepository.state.collectAsState()

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Foreground service still runs even if user denies notification banner
        HandoffWatchdogService.start(context, state.config)
    }

    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "60s Handoff Watchdog",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (state.isRunning) {
                    Badge { Text("${state.secondsRemaining}s left") }
                }
            }

            // Isolation Toggles (locked while service is active)
            Text(
                text = "Isolate Monitors",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.config.trackMemory,
                    onClick = { WatchdogRepository.updateConfig { it.copy(trackMemory = !it.trackMemory) } },
                    enabled = !state.isRunning,
                    label = { Text("Memory") }
                )
                FilterChip(
                    selected = state.config.trackNetwork,
                    onClick = { WatchdogRepository.updateConfig { it.copy(trackNetwork = !it.trackNetwork) } },
                    enabled = !state.isRunning,
                    label = { Text("Network") }
                )
                FilterChip(
                    selected = state.config.trackThermals,
                    onClick = { WatchdogRepository.updateConfig { it.copy(trackThermals = !it.trackThermals) } },
                    enabled = !state.isRunning,
                    label = { Text("Thermals") }
                )
            }

            // Start / Stop Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!state.isRunning) {
                    Button(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                HandoffWatchdogService.start(context, state.config)
                            }
                        },
                        enabled = state.config.hasAnyEnabled,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Start 60s Watch")
                    }
                } else {
                    OutlinedButton(
                        onClick = { HandoffWatchdogService.stop(context) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Text("Stop Watch")
                    }
                }

                if (state.events.isNotEmpty() && !state.isRunning) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(WatchdogRepository.formatPlainTextReport()))
                        }
                    ) {
                        Text("Copy Log")
                    }
                }
            }

            // Timeline Log
            if (state.events.isNotEmpty() || state.completedNaturally) {
                HorizontalDivider()
                if (state.events.isEmpty()) {
                    Text(
                        text = "Clean handoff: no drops or pressure spikes detected.",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    state.events.forEach { event ->
                        Text(
                            text = "[+${event.elapsedSeconds}s] ${event.category.label}: ${event.title}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = when (event.severity) {
                                EventSeverity.CRITICAL -> MaterialTheme.colorScheme.error
                                EventSeverity.WARNING -> MaterialTheme.colorScheme.tertiary
                                EventSeverity.INFO -> MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                }
            }
        }
    }
}
