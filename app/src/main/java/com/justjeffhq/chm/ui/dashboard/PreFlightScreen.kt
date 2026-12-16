package com.justjeffhq.chm

import com.justjeffhq.chm.*
import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PreFlightSnapshot(
    val isProbing: Boolean = true,
    val metrics: HealthMetrics? = null,
    val evaluation: TierEvaluation? = null
)

@Composable
fun PreFlightScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf(PreFlightSnapshot(isProbing = true)) }

    suspend fun runPreFlightCheck() {
        snapshot = snapshot.copy(isProbing = true)
        val newSnapshot = collectPreFlightSnapshot(context)
        snapshot = newSnapshot
    }

    // Run automatic burst check when screen opens
    LaunchedEffect(Unit) {
        runPreFlightCheck()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Static Pre-Launch Verdict Banner (Ultra Blue -> Red)
        OverallBanner(
            snapshot = snapshot,
            onRefresh = {
                scope.launch { runPreFlightCheck() }
            }
        )

        // 2. Quick Telemetry Breakdown Pills (Ping/Jitter, RAM Headroom, Thermals)
        snapshot.metrics?.let { m ->
            PreFlightMetricsRow(
                metrics = m,
                evaluation = snapshot.evaluation
            )
        }

        // 3. 60s Handoff Watchdog Card
        HandoffWatchCard()
    }
}

@Composable
fun OverallBanner(
    snapshot: PreFlightSnapshot,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eval = snapshot.evaluation
    val tier = eval?.overallTier
    val isUltraBlue = tier == StabilityTier.ULTRA_BLUE

    val accentColor = tier?.let { Color(it.accentHex) } ?: MaterialTheme.colorScheme.primary
    val containerColor = when {
        isUltraBlue -> Color(0xFF071B29)
        tier != null -> Color(tier.containerHex)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(
            width = if (isUltraBlue) 2.dp else 1.dp,
            color = if (isUltraBlue) accentColor else accentColor.copy(alpha = 0.65f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Text(
                        text = when {
                            snapshot.isProbing && tier == null -> "PROBING DEVICE..."
                            isUltraBlue -> "ULTRA BLUE — ROCK-SOLID"
                            tier != null -> "${tier.badge} — ${tier.title.uppercase()}"
                            else -> "CHECKING..."
                        },
                        color = accentColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.6.sp
                    )
                }

                OutlinedButton(
                    onClick = onRefresh,
                    enabled = !snapshot.isProbing,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = accentColor)
                ) {
                    Text(
                        text = if (snapshot.isProbing) "Testing..." else "Re-Check",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (snapshot.isProbing && eval == null) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape),
                    color = accentColor
                )
                Text(
                    text = "Running 4-packet TCP burst probe, RAM headroom & thermal check...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (eval != null && tier != null) {
                Text(
                    text = tier.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isUltraBlue) Color(0xFFE1F5FE) else MaterialTheme.colorScheme.onSurface
                )

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.25f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = eval.limitingReason,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        fontSize = 12.sp,
                        color = if (isUltraBlue) Color(0xFFB3E5FC) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun PreFlightMetricsRow(
    metrics: HealthMetrics,
    evaluation: TierEvaluation?
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Network Card
        val netValue = when {
            !metrics.isConnected -> "Offline"
            metrics.pingMs == null || metrics.pingMs < 0L -> "Timeout"
            metrics.jitterMs != null -> "${metrics.pingMs}ms (±${metrics.jitterMs}ms)"
            else -> "${metrics.pingMs}ms"
        }
        MetricMiniTile(
            label = "Net Burst",
            value = netValue,
            tier = evaluation?.networkTier,
            modifier = Modifier.weight(1f)
        )

        // Memory Headroom Card
        val memValue = metrics.ramHeadroomMb?.let { "+${it} MB" } ?: "N/A"
        MetricMiniTile(
            label = "RAM Headroom",
            value = memValue,
            tier = evaluation?.memoryTier,
            modifier = Modifier.weight(1f)
        )

        // Thermal Card
        val thermValue = when (metrics.thermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "Cool"
            PowerManager.THERMAL_STATUS_LIGHT -> "Light"
            PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
            null -> "N/A"
            else -> "Throttling"
        }
        MetricMiniTile(
            label = "Thermals",
            value = thermValue,
            tier = evaluation?.thermalTier,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MetricMiniTile(
    label: String,
    value: String,
    tier: StabilityTier?,
    modifier: Modifier = Modifier
) {
    val accent = tier?.let { Color(it.accentHex) } ?: MaterialTheme.colorScheme.outline
    val bg = tier?.let { Color(it.containerHex).copy(alpha = 0.65f) }
        ?: MaterialTheme.colorScheme.surfaceContainerLow

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = accent
            )
        }
    }
}

private suspend fun collectPreFlightSnapshot(context: Context): PreFlightSnapshot =
    withContext(Dispatchers.Default) {
        // 1. RAM & System LMK Threshold
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val availMemMb = memInfo.availMem / (1024L * 1024L)
        val lmkThresholdMb = memInfo.threshold / (1024L * 1024L)

        // 2. Connectivity & 4-Sample Burst Latency/Jitter
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val isConnected = caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

        val burstResult = if (isConnected) {
            LatencyProber.measureBurstLatency(samples = 4)
        } else {
            null
        }

        // 3. Thermal Status (Android 10+ / API 29+)
        val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.currentThermalStatus
        } else {
            PowerManager.THERMAL_STATUS_NONE
        }

        val metrics = HealthMetrics(
            isConnected = isConnected,
            pingMs = burstResult?.pingMs ?: if (isConnected) -1L else null,
            jitterMs = burstResult?.jitterMs,
            packetLossPct = burstResult?.packetLossPct ?: if (isConnected) 100 else 0,
            availMemMb = availMemMb,
            lmkThresholdMb = lmkThresholdMb,
            thermalStatus = thermalStatus
        )

        val evaluation = StabilityEvaluator.evaluate(metrics)

        PreFlightSnapshot(
            isProbing = false,
            metrics = metrics,
            evaluation = evaluation
        )
    }
