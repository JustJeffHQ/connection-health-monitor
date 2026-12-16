package com.justjeffhq.chm

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.abs
import kotlin.math.roundToLong

data class PingResult(
    val pingMs: Long,
    val jitterMs: Long?,
    val packetLossPct: Int,
    val hostUsed: String,
    val isTimeout: Boolean
)

class LatencyWindowTracker(private val maxWindowSamples: Int = 60) {

    private val lock = Any()
    private val history = ArrayDeque<Long>(maxWindowSamples)
    private var lastValidPingMs: Long? = null
    private var smoothedJitter: Double = 0.0
    private var validSampleCount: Int = 0

    fun reset() = synchronized(lock) {
        history.clear()
        lastValidPingMs = null
        smoothedJitter = 0.0
        validSampleCount = 0
    }

    fun recordSample(pingMs: Long, hostUsed: String): PingResult = synchronized(lock) {
        if (history.size >= maxWindowSamples) {
            history.removeFirst()
        }
        history.addLast(pingMs)

        val totalSamples = history.size
        val failedSamples = history.count { it < 0L }
        val lossPct = if (totalSamples > 0) {
            ((failedSamples * 100.0) / totalSamples).roundToLong().toInt()
        } else {
            0
        }

        if (pingMs < 0L) {
            return PingResult(
                pingMs = -1L,
                jitterMs = if (validSampleCount >= 2) smoothedJitter.roundToLong() else null,
                packetLossPct = lossPct,
                hostUsed = hostUsed,
                isTimeout = true
            )
        }

        val prev = lastValidPingMs
        if (prev != null) {
            val delta = abs(pingMs - prev).toDouble()
            smoothedJitter = if (validSampleCount == 1) {
                delta
            } else {
                smoothedJitter + (delta - smoothedJitter) / 4.0
            }
        }

        lastValidPingMs = pingMs
        validSampleCount++

        return PingResult(
            pingMs = pingMs,
            jitterMs = if (validSampleCount >= 2) smoothedJitter.roundToLong() else null,
            packetLossPct = lossPct,
            hostUsed = hostUsed,
            isTimeout = false
        )
    }
}

object LatencyProber {

    private val DEFAULT_ENDPOINTS = listOf(
        "1.1.1.1" to 443,
        "8.8.8.8" to 443
    )

    private const val CONNECT_TIMEOUT_MS = 1_500

    suspend fun measureTcpLatency(
        tracker: LatencyWindowTracker? = null,
        endpoints: List<Pair<String, Int>> = DEFAULT_ENDPOINTS,
        timeoutMs: Int = CONNECT_TIMEOUT_MS
    ): PingResult = withContext(Dispatchers.IO) {
        for ((host, port) in endpoints) {
            val rtt = singleTcpHandshake(host, port, timeoutMs)
            if (rtt >= 0L) {
                return@withContext tracker?.recordSample(rtt, host)
                    ?: PingResult(
                        pingMs = rtt,
                        jitterMs = null,
                        packetLossPct = 0,
                        hostUsed = host,
                        isTimeout = false
                    )
            }
        }

        val fallbackHost = endpoints.firstOrNull()?.first ?: "unknown"
        tracker?.recordSample(-1L, fallbackHost)
            ?: PingResult(
                pingMs = -1L,
                jitterMs = null,
                packetLossPct = 100,
                hostUsed = fallbackHost,
                isTimeout = true
            )
    }

    suspend fun measureBurstLatency(
        samples: Int = 4,
        host: String = "1.1.1.1",
        port: Int = 443,
        timeoutMs: Int = CONNECT_TIMEOUT_MS
    ): PingResult = withContext(Dispatchers.IO) {
        val burstTracker = LatencyWindowTracker(maxWindowSamples = samples)
        val validRtts = mutableListOf<Long>()
        var lastResult: PingResult? = null

        repeat(samples.coerceIn(2, 6)) {
            val rtt = singleTcpHandshake(host, port, timeoutMs)
            if (rtt >= 0L) validRtts.add(rtt)
            lastResult = burstTracker.recordSample(rtt, host)
        }

        if (validRtts.isEmpty()) {
            return@withContext PingResult(
                pingMs = -1L,
                jitterMs = null,
                packetLossPct = 100,
                hostUsed = host,
                isTimeout = true
            )
        }

        validRtts.sort()
        val median = validRtts[validRtts.size / 2]

        PingResult(
            pingMs = median,
            jitterMs = lastResult?.jitterMs,
            packetLossPct = lastResult?.packetLossPct ?: 0,
            hostUsed = host,
            isTimeout = false
        )
    }

    private fun singleTcpHandshake(host: String, port: Int, timeoutMs: Int): Long {
        val socket = Socket()
        return try {
            val address = InetSocketAddress(host, port)
            val startMs = SystemClock.elapsedRealtime()
            socket.connect(address, timeoutMs)
            val elapsed = SystemClock.elapsedRealtime() - startMs
            elapsed.coerceAtLeast(1L)
        } catch (_: Exception) {
            -1L
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }
}
