package com.justjeffhq.chm

import android.os.Build
import android.os.PowerManager

/**
 * 4-Tier Pre-Flight & Handoff Stability Rating.
 * Ordered from most stable (rank 1) to danger zone (rank 4).
 */
enum class StabilityTier(
    val rank: Int,
    val badge: String,
    val title: String,
    val subtitle: String,
    val accentHex: Long,
    val containerHex: Long
) {
    ULTRA_BLUE(
        rank = 1,
        badge = "ULTRA BLUE",
        title = "Rock-Solid",
        subtitle = "Zero-drop headroom for traders, gamers & critical handoffs",
        accentHex = 0xFF00B0FF,
        containerHex = 0xFF0A2538
    ),
    GREEN(
        rank = 2,
        badge = "GREEN",
        title = "Optimal",
        subtitle = "Strong stability for gaming, offerwalls & smooth launches",
        accentHex = 0xFF00E676,
        containerHex = 0xFF0D2B1D
    ),
    ORANGE(
        rank = 3,
        badge = "ORANGE",
        title = "Manageable",
        subtitle = "Okay for everyday use — close heavy background apps first",
        accentHex = 0xFFFF9100,
        containerHex = 0xFF332008
    ),
    RED(
        rank = 4,
        badge = "RED",
        title = "Danger Zone",
        subtitle = "Do not launch — high risk of LMK kill, lag spike, or timeout",
        accentHex = 0xFFFF1744,
        containerHex = 0xFF360B14
    );

    companion object {
        fun worstOf(vararg tiers: StabilityTier): StabilityTier =
            tiers.maxByOrNull { it.rank } ?: RED
    }
}

data class HealthMetrics(
    val isConnected: Boolean = true,
    val pingMs: Long? = null,
    val jitterMs: Long? = null,
    val packetLossPct: Int = 0,
    val availMemMb: Long? = null,
    val lmkThresholdMb: Long = 127L,
    val thermalStatus: Int? = null
) {
    val ramHeadroomMb: Long?
        get() = availMemMb?.minus(lmkThresholdMb)
}

data class TierEvaluation(
    val overallTier: StabilityTier,
    val networkTier: StabilityTier?,
    val memoryTier: StabilityTier?,
    val thermalTier: StabilityTier?,
    val limitingReason: String
)

object StabilityEvaluator {

    private const val PING_ULTRA_BLUE_MAX_MS = 45L
    private const val PING_GREEN_MAX_MS = 90L
    private const val PING_ORANGE_MAX_MS = 160L

    private const val HEADROOM_ULTRA_BLUE_MIN_MB = 800L
    private const val HEADROOM_GREEN_MIN_MB = 450L
    private const val HEADROOM_ORANGE_MIN_MB = 150L

    fun evaluate(metrics: HealthMetrics): TierEvaluation {
        val netTier = evaluateNetwork(
            isConnected = metrics.isConnected,
            pingMs = metrics.pingMs,
            jitterMs = metrics.jitterMs,
            packetLossPct = metrics.packetLossPct
        )
        val memTier = evaluateMemory(metrics.ramHeadroomMb)
        val thermTier = evaluateThermals(metrics.thermalStatus)

        val activeTiers = listOfNotNull(netTier, memTier, thermTier)
        val overall = if (activeTiers.isEmpty()) {
            StabilityTier.GREEN
        } else {
            activeTiers.maxBy { it.rank }
        }

        val reason = buildLimitingReason(overall, netTier, memTier, thermTier, metrics)

        return TierEvaluation(
            overallTier = overall,
            networkTier = netTier,
            memoryTier = memTier,
            thermalTier = thermTier,
            limitingReason = reason
        )
    }

    private fun evaluateNetwork(
        isConnected: Boolean,
        pingMs: Long?,
        jitterMs: Long?,
        packetLossPct: Int
    ): StabilityTier? {
        if (!isConnected) return StabilityTier.RED
        if (pingMs == null) return null

        val pingTier = when {
            pingMs < 0L -> StabilityTier.RED
            pingMs <= PING_ULTRA_BLUE_MAX_MS -> StabilityTier.ULTRA_BLUE
            pingMs <= PING_GREEN_MAX_MS -> StabilityTier.GREEN
            pingMs <= PING_ORANGE_MAX_MS -> StabilityTier.ORANGE
            else -> StabilityTier.RED
        }

        val jitterTier = when {
            jitterMs == null -> StabilityTier.ULTRA_BLUE
            jitterMs <= 12L -> StabilityTier.ULTRA_BLUE
            jitterMs <= 25L -> StabilityTier.GREEN
            jitterMs <= 50L -> StabilityTier.ORANGE
            else -> StabilityTier.RED
        }

        val lossTier = when {
            packetLossPct == 0 -> StabilityTier.ULTRA_BLUE
            packetLossPct <= 2 -> StabilityTier.GREEN
            packetLossPct <= 5 -> StabilityTier.ORANGE
            else -> StabilityTier.RED
        }

        return StabilityTier.worstOf(pingTier, jitterTier, lossTier)
    }

    private fun evaluateMemory(headroomMb: Long?): StabilityTier? {
        if (headroomMb == null) return null

        return when {
            headroomMb >= HEADROOM_ULTRA_BLUE_MIN_MB -> StabilityTier.ULTRA_BLUE
            headroomMb >= HEADROOM_GREEN_MIN_MB -> StabilityTier.GREEN
            headroomMb >= HEADROOM_ORANGE_MIN_MB -> StabilityTier.ORANGE
            else -> StabilityTier.RED
        }
    }

    private fun evaluateThermals(thermalStatus: Int?): StabilityTier? {
        if (thermalStatus == null) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return StabilityTier.ULTRA_BLUE

        return when (thermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> StabilityTier.ULTRA_BLUE
            PowerManager.THERMAL_STATUS_LIGHT -> StabilityTier.GREEN
            PowerManager.THERMAL_STATUS_MODERATE -> StabilityTier.ORANGE
            PowerManager.THERMAL_STATUS_SEVERE,
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> StabilityTier.RED
            else -> StabilityTier.GREEN
        }
    }

    private fun buildLimitingReason(
        overall: StabilityTier,
        netTier: StabilityTier?,
        memTier: StabilityTier?,
        thermTier: StabilityTier?,
        m: HealthMetrics
    ): String {
        if (overall == StabilityTier.ULTRA_BLUE) {
            val parts = buildList {
                m.pingMs?.let { add("${it}ms ping") }
                m.jitterMs?.let { add("${it}ms jitter") }
                m.ramHeadroomMb?.let { add("+${it}MB RAM headroom") }
                if (m.thermalStatus != null) add("cool thermals")
            }
            return if (parts.isEmpty()) "All active checks rock-solid"
            else "Rock-solid (${parts.joinToString(", ")})"
        }

        val bottlenecks = buildList {
            if (!m.isConnected) {
                add("Network offline")
            } else if (netTier == overall && m.pingMs != null) {
                when {
                    m.pingMs < 0 -> add("Ping timeout")
                    m.packetLossPct > 0 -> add("Packet loss ${m.packetLossPct}%")
                    m.jitterMs != null && m.jitterMs > 12L -> add("Jitter ${m.jitterMs}ms")
                    else -> add("Latency ${m.pingMs}ms")
                }
            }

            if (memTier == overall && m.ramHeadroomMb != null) {
                add("RAM headroom +${m.ramHeadroomMb}MB above LMK")
            }

            if (thermTier == overall && m.thermalStatus != null) {
                add("Thermal status ${thermalLabel(m.thermalStatus)}")
            }
        }

        return bottlenecks.joinToString(" • ").ifEmpty { overall.subtitle }
    }

    private fun thermalLabel(status: Int): String = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> "NONE"
        PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
        PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
        PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
        PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
        else -> "UNKNOWN"
    }
}
