package com.justjeffhq.chm

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun HandoffWatchCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val watchState by HandoffWatchdogService.state.collectAsState()

    // Isolation toggles (locked while watchdog is actively running)
    var memEnabled by remember { mutableStateOf(true) }
    var netEnabled by remember { mutableStateOf(true) }
    var thermEnabled by remember { mutableStateOf(true) }

    val activeEval = watchState.currentEvaluation
    val activeTier = activeEval?.overallTier
    val isUltraBlueLive = watchState.isRunning && activeTier == StabilityTier.ULTRA_BLUE
    val isUltraBlueLocked = !watchState.isRunning &&
        watchState.peakTier == StabilityTier.ULTRA_BLUE &&
        watchState.lowestTier == StabilityTier.ULTRA_BLUE &&
        watchState.finalReport != null

    val highlightUltraBlue = isUltraBlueLive || isUltraBlueLocked

    val targetBorderColor = when {
        highlightUltraBlue -> Color(StabilityTier.ULTRA_BLUE.accentHex)
        activeTier != null -> Color(activeTier.accentHex).copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val animatedBorderColor by animateColorAsState(
        targetValue = targetBorderColor,
        animationSpec = tween(durationMillis = 300),
        label = "cardBorderColor"
    )

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (highlightUltraBlue) {
                Color(0xFF071B29)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        border = BorderStroke(
            width = if (highlightUltraBlue) 2.dp else 1.dp,
            color = animatedBorderColor
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + Live Tier Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "60s Handoff Watchdog",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (watchState.isRunning) {
                            "Sampling live telemetry (${watchState.elapsedSec}s / 60s)"
                        } else {
                            "Monitors RAM, ping/jitter & thermals across launches"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                TierStatusBadge(
                    tier = activeTier,
                    isRunning = watchState.isRunning,
                    isLockedUltraBlue = isUltraBlueLocked
                )
            }

            // Ultra Blue Special Emphasis Callout
            if (highlightUltraBlue) {
                UltraBlueBanner(
                    isLocked = isUltraBlueLocked,
                    limitingReason = activeEval?.limitingReason
                        ?: "Zero-drop stability verified across full 60s window"
                )
            } else if (activeEval != null) {
                // Standard status callout for Green / Orange / Red
                TierDetailBanner(evaluation = activeEval)
            }

            // Progress Bar while active
            if (watchState.isRunning) {
                LinearProgressIndicator(
                    progress = { (watchState.elapsedSec / 60f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = activeTier?.let { Color(it.accentHex) }
                        ?: MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            // Monitor Isolation Chips (Mem / Net / Therm)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = memEnabled,
                    onClick = { if (!watchState.isRunning) memEnabled = !memEnabled },
                    enabled = !watchState.isRunning,
                    label = { Text("Mem") }
                )
                FilterChip(
                    selected = netEnabled,
                    onClick = { if (!watchState.isRunning) netEnabled = !netEnabled },
                    enabled = !watchState.isRunning,
                    label = { Text("Net") }
                )
                FilterChip(
                    selected = thermEnabled,
                    onClick = { if (!watchState.isRunning) thermEnabled = !thermEnabled },
                    enabled = !watchState.isRunning,
                    label = { Text("Therm") }
                )
            }

            // Peak / Lowest Tier Strip once a run starts or finishes
            if (watchState.peakTier != null && watchState.lowestTier != null) {
                PeakLowestStrip(
                    peak = watchState.peakTier!!,
                    lowest = watchState.lowestTier!!
                )
            }

            // Start / Stop Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        startWatchdogService(context, memEnabled, netEnabled, thermEnabled)
                    },
                    enabled = !watchState.isRunning && (memEnabled || netEnabled || thermEnabled),
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(StabilityTier.ULTRA_BLUE.accentHex),
                        contentColor = Color(0xFF00141F)
                    )
                ) {
                    Text(
                        text = if (watchState.finalReport != null) "Run Again (60s)" else "Start 60s Watch",
                        fontWeight = FontWeight.Bold
                    )
                }

                if (watchState.isRunning) {
                    OutlinedButton(
                        onClick = { stopWatchdogService(context) },
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(1.dp, Color(StabilityTier.RED.accentHex)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = Color(StabilityTier.RED.accentHex)
                        )
                    ) {
                        Text("Stop", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Live Event Timeline
            if (watchState.events.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = "Timeline Events (${watchState.events.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    watchState.events.forEach { event ->
                        EventTimelineRow(event = event)
                    }
                }
            }

            // Completed Report Box + Copy Button
            watchState.finalReport?.let { reportText ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "60s Handoff Watch Report",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Handoff Watch Report", reportText))
                            Toast.makeText(context, "Report copied to clipboard", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Text("Copy Report")
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = reportText,
                        modifier = Modifier.padding(12.dp),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun TierStatusBadge(
    tier: StabilityTier?,
    isRunning: Boolean,
    isLockedUltraBlue: Boolean
) {
    val displayTier = when {
        isLockedUltraBlue -> StabilityTier.ULTRA_BLUE
        tier != null -> tier
        else -> null
    }

    val accent = displayTier?.let { Color(it.accentHex) } ?: MaterialTheme.colorScheme.outline
    val bg = displayTier?.let { Color(it.containerHex) } ?: MaterialTheme.colorScheme.surfaceVariant
    val label = when {
        isLockedUltraBlue -> "ULTRA BLUE LOCKED"
        displayTier != null -> displayTier.badge
        isRunning -> "PROBING..."
        else -> "IDLE"
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
        border = BorderStroke(1.dp, accent)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = label,
                color = accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.6.sp
            )
        }
    }
}

@Composable
private fun UltraBlueBanner(
    isLocked: Boolean,
    limitingReason: String
) {
    val ultraBlue = Color(StabilityTier.ULTRA_BLUE.accentHex)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(StabilityTier.ULTRA_BLUE.containerHex),
        border = BorderStroke(1.dp, ultraBlue.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = if (isLocked) {
                    "ULTRA BLUE VERIFIED — ROCK-SOLID SESSION"
                } else {
                    "ULTRA BLUE ACTIVE — PEAK STABILITY"
                },
                color = ultraBlue,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.4.sp
            )
            Text(
                text = limitingReason,
                color = Color(0xFFD6F2FF),
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun TierDetailBanner(evaluation: TierEvaluation) {
    val tier = evaluation.overallTier
    val accent = Color(tier.accentHex)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(tier.containerHex),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "${tier.badge} — ${tier.title}",
                color = accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = evaluation.limitingReason,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun PeakLowestStrip(
    peak: StabilityTier,
    lowest: StabilityTier
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(8.dp),
            color = Color(peak.containerHex).copy(alpha = 0.7f)
        ) {
            Text(
                text = "Peak: ${peak.badge}",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                color = Color(peak.accentHex),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Surface(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(8.dp),
            color = Color(lowest.containerHex).copy(alpha = 0.7f)
        ) {
            Text(
                text = "Lowest: ${lowest.badge}",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                color = Color(lowest.accentHex),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun EventTimelineRow(event: WatchEvent) {
    val dotColor = when (event.severity) {
        EventSeverity.INFO -> Color(StabilityTier.ULTRA_BLUE.accentHex)
        EventSeverity.WARNING -> Color(StabilityTier.ORANGE.accentHex)
        EventSeverity.CRITICAL -> Color(StabilityTier.RED.accentHex)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .padding(top = 5.dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = "[+${event.offsetSec}s] [${event.category}] ${event.message}",
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun startWatchdogService(
    context: Context,
    mem: Boolean,
    net: Boolean,
    therm: Boolean
) {
    val intent = Intent(context, HandoffWatchdogService::class.java).apply {
        action = HandoffWatchdogService.ACTION_START
        putExtra(HandoffWatchdogService.EXTRA_MEM, mem)
        putExtra(HandoffWatchdogService.EXTRA_NET, net)
        putExtra(HandoffWatchdogService.EXTRA_THERM, therm)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
    } else {
        context.startService(intent)
    }
}

private fun stopWatchdogService(context: Context) {
    val intent = Intent(context, HandoffWatchdogService::class.java).apply {
        action = HandoffWatchdogService.ACTION_STOP
    }
    context.startService(intent)
}
