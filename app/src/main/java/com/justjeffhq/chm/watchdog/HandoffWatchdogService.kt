package com.justjeffhq.chm

import com.justjeffhq.chm.*
import android.app.ActivityManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.roundToLong

enum class EventSeverity { INFO, WARNING, CRITICAL }

data class WatchEvent(
    val offsetSec: Int,
    val category: String,
    val message: String,
    val severity: EventSeverity = EventSeverity.INFO
)

data class WatchdogUiState(
    val isRunning: Boolean = false,
    val elapsedSec: Int = 0,
    val currentEvaluation: TierEvaluation? = null,
    val peakTier: StabilityTier? = null,
    val lowestTier: StabilityTier? = null,
    val events: List<WatchEvent> = emptyList(),
    val finalReport: String? = null
)

class HandoffWatchdogService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watchJob: Job? = null

    // Stateful rolling jitter & packet-loss tracker for the active 60s window
    private val latencyTracker = LatencyWindowTracker(maxWindowSamples = 60)

    // Session summary accumulators
    private var currentTier: StabilityTier? = null
    private var peakTier: StabilityTier? = null
    private var lowestTier: StabilityTier? = null
    private var lowestFreeRamMb: Long = Long.MAX_VALUE
    private var endingFreeRamMb: Long = 0L
    private var ultraBlueTicks: Int = 0
    private var totalTicks: Int = 0
    private val validPings = mutableListOf<Long>()
    private var maxJitterMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopWatchdog(completedFullWindow = false)
            ACTION_START, null -> {
                val monitorMem = intent?.getBooleanExtra(EXTRA_MEM, true) ?: true
                val monitorNet = intent?.getBooleanExtra(EXTRA_NET, true) ?: true
                val monitorTherm = intent?.getBooleanExtra(EXTRA_THERM, true) ?: true
                startWatchdog(monitorMem, monitorNet, monitorTherm)
            }
        }
        return START_NOT_STICKY
    }

    private fun startWatchdog(monitorMem: Boolean, monitorNet: Boolean, monitorTherm: Boolean) {
        watchJob?.cancel()

        // Reset session trackers
        latencyTracker.reset()
        currentTier = null
        peakTier = null
        lowestTier = null
        lowestFreeRamMb = Long.MAX_VALUE
        endingFreeRamMb = 0L
        ultraBlueTicks = 0
        totalTicks = 0
        validPings.clear()
        maxJitterMs = 0L

        val eventLog = mutableListOf<WatchEvent>()
        val startMs = SystemClock.elapsedRealtime()

        _state.update {
            WatchdogUiState(
                isRunning = true,
                elapsedSec = 0,
                events = emptyList(),
                finalReport = null
            )
        }

        watchJob = serviceScope.launch {
            for (sec in 0..WINDOW_SECONDS) {
                if (!isActive) break

                val metrics = collectMetrics(monitorMem, monitorNet, monitorTherm)
                val evaluation = StabilityEvaluator.evaluate(metrics)
                val tier = evaluation.overallTier

                totalTicks++
                if (tier == StabilityTier.ULTRA_BLUE) ultraBlueTicks++

                // Update Peak (lowest rank number) & Lowest (highest rank number)
                if (peakTier == null || tier.rank < peakTier!!.rank) peakTier = tier
                if (lowestTier == null || tier.rank > lowestTier!!.rank) lowestTier = tier

                // Track RAM & ping stats for summary header
                metrics.availMemMb?.let { freeMb ->
                    if (freeMb < lowestFreeRamMb) lowestFreeRamMb = freeMb
                    endingFreeRamMb = freeMb
                }
                metrics.pingMs?.takeIf { it >= 0L }?.let { validPings.add(it) }

                // Baseline logs at +0s
                if (sec == 0) {
                    eventLog.add(
                        WatchEvent(
                            offsetSec = 0,
                            category = "Baseline Tier",
                            message = "Started in ${tier.badge} (${tier.title}) - ${evaluation.limitingReason}",
                            severity = severityFor(tier)
                        )
                    )
                    metrics.availMemMb?.let { freeMb ->
                        eventLog.add(
                            WatchEvent(
                                offsetSec = 0,
                                category = "Memory / LMK",
                                message = "Baseline RAM: $freeMb MB free - System LMK threshold: ${metrics.lmkThresholdMb} MB."
                            )
                        )
                    }
                    if (monitorNet) {
                        val netMsg = if (metrics.isConnected) {
                            "Network Connected - Active internet route verified (${metrics.pingMs ?: -1}ms)."
                        } else {
                            "Network Disconnected - No active internet route."
                        }
                        eventLog.add(
                            WatchEvent(
                                offsetSec = 0,
                                category = "Network Handover",
                                message = netMsg,
                                severity = if (metrics.isConnected) EventSeverity.INFO else EventSeverity.CRITICAL
                            )
                        )
                    }
                    currentTier = tier
                } else if (currentTier != null && tier != currentTier) {
                    // Emit event ONLY when overall StabilityTier changes
                    val direction = if (tier.rank > currentTier!!.rank) "Dropped" else "Recovered"
                    eventLog.add(
                        WatchEvent(
                            offsetSec = sec,
                            category = "Tier Shift",
                            message = "$direction from ${currentTier!!.badge} to ${tier.badge} (${evaluation.limitingReason})",
                            severity = severityFor(tier)
                        )
                    )
                    currentTier = tier
                }

                _state.update {
                    it.copy(
                        elapsedSec = sec,
                        currentEvaluation = evaluation,
                        peakTier = peakTier,
                        lowestTier = lowestTier,
                        events = eventLog.toList()
                    )
                }

                if (sec < WINDOW_SECONDS) {
                    val nextTickTarget = startMs + ((sec + 1) * 1_000L)
                    val sleepMs = (nextTickTarget - SystemClock.elapsedRealtime()).coerceAtLeast(50L)
                    delay(sleepMs)
                }
            }

            val report = buildReport(monitorMem, monitorNet, monitorTherm, eventLog)
            _state.update {
                it.copy(
                    isRunning = false,
                    finalReport = report
                )
            }
            stopSelf()
        }
    }

    private suspend fun collectMetrics(
        monitorMem: Boolean,
        monitorNet: Boolean,
        monitorTherm: Boolean
    ): HealthMetrics {
        // 1. Memory / LMK
        var availMemMb: Long? = null
        var lmkThresholdMb = 127L
        if (monitorMem) {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            availMemMb = memInfo.availMem / (1024L * 1024L)
            lmkThresholdMb = memInfo.threshold / (1024L * 1024L)
        }

        // 2. Network + Rolling Jitter Probe
        val isConnected = checkInternetConnected()
        var pingMs: Long? = null
        var jitterMs: Long? = null
        var packetLossPct = 0

        if (monitorNet) {
            if (isConnected) {
                val probe = LatencyProber.measureTcpLatency(tracker = latencyTracker)
                pingMs = probe.pingMs
                jitterMs = probe.jitterMs
                packetLossPct = probe.packetLossPct
                if (jitterMs != null && jitterMs > maxJitterMs) {
                    maxJitterMs = jitterMs
                }
            } else {
                val probe = latencyTracker.recordSample(-1L, "offline")
                pingMs = -1L
                jitterMs = probe.jitterMs
                packetLossPct = probe.packetLossPct
            }
        }

        // 3. Thermals
        var thermalStatus: Int? = null
        if (monitorTherm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            thermalStatus = pm.currentThermalStatus
        }

        return HealthMetrics(
            isConnected = isConnected,
            pingMs = pingMs,
            jitterMs = jitterMs,
            packetLossPct = packetLossPct,
            availMemMb = availMemMb,
            lmkThresholdMb = lmkThresholdMb,
            thermalStatus = thermalStatus
        )
    }

    private fun checkInternetConnected(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun severityFor(tier: StabilityTier): EventSeverity = when (tier) {
        StabilityTier.ULTRA_BLUE, StabilityTier.GREEN -> EventSeverity.INFO
        StabilityTier.ORANGE -> EventSeverity.WARNING
        StabilityTier.RED -> EventSeverity.CRITICAL
    }

    private fun buildReport(
        mem: Boolean,
        net: Boolean,
        therm: Boolean,
        events: List<WatchEvent>
    ): String = buildString {
        val peak = peakTier?.badge ?: "N/A"
        val lowest = lowestTier?.badge ?: "N/A"
        val isPureUltraBlue = peakTier == StabilityTier.ULTRA_BLUE && lowestTier == StabilityTier.ULTRA_BLUE

        appendLine("=== 60s Handoff Watch Report ===")
        if (isPureUltraBlue) {
            appendLine("VERDICT: [ULTRA BLUE LOCKED] Rock-solid across all ${totalTicks}s")
        } else {
            appendLine("Stability Summary: Peak=$peak | Lowest=$lowest | UltraBlue=${ultraBlueTicks}/${totalTicks}s")
        }
        appendLine("Monitors: Mem=$mem, Net=$net, Therm=$therm")

        if (mem && lowestFreeRamMb != Long.MAX_VALUE) {
            appendLine("RAM Summary: Lowest=${lowestFreeRamMb} MB free | Ending=${endingFreeRamMb} MB free")
        }
        if (net) {
            val avgPing = if (validPings.isNotEmpty()) "${validPings.average().roundToLong()}ms" else "N/A"
            appendLine("Net Summary: AvgPing=$avgPing | MaxJitter=${maxJitterMs}ms")
        }

        appendLine("Events logged: ${events.size}")
        appendLine("--------------------------------")
        events.forEach { ev ->
            appendLine("[+${ev.offsetSec}s] [${ev.category}] ${ev.message}")
        }
    }.trimEnd()

    private fun stopWatchdog(completedFullWindow: Boolean) {
        watchJob?.cancel()
        if (!completedFullWindow && _state.value.isRunning) {
            val partial = buildReport(
                mem = true,
                net = true,
                therm = true,
                events = _state.value.events
            )
            _state.update { it.copy(isRunning = false, finalReport = partial) }
        }
        stopSelf()
    }

    override fun onDestroy() {
        watchJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.justjeffhq.chm.ACTION_START_WATCHDOG"
        const val ACTION_STOP = "com.justjeffhq.chm.ACTION_STOP_WATCHDOG"
        const val EXTRA_MEM = "extra_mem"
        const val EXTRA_NET = "extra_net"
        const val EXTRA_THERM = "extra_therm"
        private const val WINDOW_SECONDS = 60

        private val _state = MutableStateFlow(WatchdogUiState())
        val state: StateFlow<WatchdogUiState> = _state.asStateFlow()
    }
}
